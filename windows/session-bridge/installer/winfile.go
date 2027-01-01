//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"io"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
)

const (
	fullFileMask             = uint32(0x1f01ff)
	fileDeleteChild          = uint32(0x40)
	protectedStateSDDL       = "O:BAG:BAD:P(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)"
	protectedProgramSDDL     = "O:BAG:BAD:P(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)(A;OICI;GRGX;;;BU)"
	protectedStateFileSDDL   = "O:BAG:BAD:P(A;;FA;;;SY)(A;;FA;;;BA)"
	protectedProgramFileSDDL = "O:BAG:BAD:P(A;;FA;;;SY)(A;;FA;;;BA)(A;;GRGX;;;BU)"
	sidSystem                = "S-1-5-18"
	sidAdmins                = "S-1-5-32-544"
	sidUsers                 = "S-1-5-32-545"
	sidTrustedInstaller      = "S-1-5-80-956008885-3418522649-1831038044-1853292631-2271478464"
)

func localPath(path string) bool {
	return filepath.IsAbs(path) && !strings.HasPrefix(path, `\\`) && filepath.Clean(path) == path && len(path) < 32760 && len(filepath.VolumeName(path)) == 2
}
func noReparseExisting(path string) bool {
	if !localPath(path) {
		return false
	}
	for cur := path; ; cur = filepath.Dir(cur) {
		p, e := windows.UTF16PtrFromString(cur)
		if e != nil {
			return false
		}
		a, e := windows.GetFileAttributes(p)
		if e != nil || a&windows.FILE_ATTRIBUTE_REPARSE_POINT != 0 {
			return false
		}
		if filepath.Dir(cur) == cur {
			return true
		}
	}
}
func absentPath(path string) bool {
	if !localPath(path) || !noReparseExisting(filepath.Dir(path)) {
		return false
	}
	p, e := windows.UTF16PtrFromString(path)
	if e != nil {
		return false
	}
	_, e = windows.GetFileAttributes(p)
	return errors.Is(e, windows.ERROR_FILE_NOT_FOUND)
}
func exactHandlePath(h windows.Handle, path string) bool {
	buf := make([]uint16, 32768)
	n, e := windows.GetFinalPathNameByHandle(h, &buf[0], uint32(len(buf)), 0)
	if e != nil || n == 0 || int(n) >= len(buf) {
		return false
	}
	s := windows.UTF16ToString(buf[:n])
	if !strings.HasPrefix(s, `\\?\`) {
		return false
	}
	s = strings.TrimPrefix(s, `\\?\`)
	return localPath(s) && strings.EqualFold(path, s)
}
func identity(h windows.Handle, path string, directory bool) (Identity, error) {
	var info windows.ByHandleFileInformation
	if windows.GetFileInformationByHandle(h, &info) != nil || info.FileAttributes&windows.FILE_ATTRIBUTE_REPARSE_POINT != 0 || ((info.FileAttributes&windows.FILE_ATTRIBUTE_DIRECTORY) != 0) != directory || !exactHandlePath(h, path) {
		return Identity{}, ErrDenied
	}
	if !directory && info.NumberOfLinks != 1 {
		return Identity{}, ErrDenied
	}
	id := Identity{info.VolumeSerialNumber, uint64(info.FileIndexHigh)<<32 | uint64(info.FileIndexLow)}
	if !id.valid() {
		return Identity{}, ErrDenied
	}
	return id, nil
}
func openHandle(path string, directory, readBody bool) (windows.Handle, Identity, error) {
	if !noReparseExisting(path) {
		return windows.InvalidHandle, Identity{}, ErrDenied
	}
	p, e := windows.UTF16PtrFromString(path)
	if e != nil {
		return windows.InvalidHandle, Identity{}, ErrDenied
	}
	bits := uint32(windows.FILE_READ_ATTRIBUTES | windows.READ_CONTROL)
	if readBody {
		bits |= windows.GENERIC_READ
	}
	flags := uint32(windows.FILE_FLAG_OPEN_REPARSE_POINT)
	if directory {
		flags |= windows.FILE_FLAG_BACKUP_SEMANTICS
	}
	// Keep the actual object stable during proof/copy: refuse write and delete sharing.
	h, e := windows.CreateFile(p, bits, windows.FILE_SHARE_READ, nil, windows.OPEN_EXISTING, flags, 0)
	if e != nil {
		return windows.InvalidHandle, Identity{}, ErrDenied
	}
	id, e := identity(h, path, directory)
	if e != nil {
		windows.CloseHandle(h)
		return windows.InvalidHandle, Identity{}, e
	}
	return h, id, nil
}
func aclInfo(h windows.Handle) (*windows.SECURITY_DESCRIPTOR, *windows.ACL, string, error) {
	sd, e := windows.GetSecurityInfo(h, windows.SE_FILE_OBJECT, windows.OWNER_SECURITY_INFORMATION|windows.DACL_SECURITY_INFORMATION)
	if e != nil || sd == nil || !sd.IsValid() {
		return nil, nil, "", ErrDenied
	}
	owner, _, e := sd.Owner()
	if e != nil || owner == nil {
		return nil, nil, "", ErrDenied
	}
	dacl, _, e := sd.DACL()
	if e != nil || dacl == nil || dacl.AceCount > 128 {
		return nil, nil, "", ErrDenied
	}
	return sd, dacl, owner.String(), nil
}
func aceSID(a *windows.ACCESS_ALLOWED_ACE) string {
	if a == nil || a.Header.AceSize < 12 {
		return ""
	}
	s := (*windows.SID)(unsafe.Pointer(&a.SidStart))
	if !s.IsValid() || s.Len() > int(a.Header.AceSize)-8 {
		return ""
	}
	return s.String()
}
func trustedOwner(s string) bool { return s == sidSystem || s == sidAdmins || s == sidTrustedInstaller }
func protectedACL(h windows.Handle, directory, readUsers bool) bool {
	sd, dacl, owner, e := aclInfo(h)
	if e != nil || !(owner == sidSystem || owner == sidAdmins) {
		return false
	}
	ctrl, _, e := sd.Control()
	if e != nil || ctrl&windows.SE_DACL_PROTECTED == 0 {
		return false
	}
	want := uint16(2)
	if readUsers {
		want = 3
	}
	if dacl.AceCount != want {
		return false
	}
	seen := map[string]bool{}
	for i := uint32(0); i < uint32(dacl.AceCount); i++ {
		var ace *windows.ACCESS_ALLOWED_ACE
		if windows.GetAce(dacl, i, &ace) != nil || ace == nil || ace.Header.AceType != windows.ACCESS_ALLOWED_ACE_TYPE {
			return false
		}
		expectedFlags := uint8(0)
		if directory {
			expectedFlags = 0x03
		}
		if ace.Header.AceFlags != expectedFlags {
			return false
		}
		sid := aceSID(ace)
		if seen[sid] {
			return false
		}
		seen[sid] = true
		mask := uint32(ace.Mask)
		switch sid {
		case sidSystem, sidAdmins:
			if mask != fullFileMask && mask != windows.GENERIC_ALL {
				return false
			}
		case sidUsers:
			if !readUsers {
				return false
			}
			if mask != windows.FILE_GENERIC_READ|windows.FILE_GENERIC_EXECUTE && mask != windows.GENERIC_READ|windows.GENERIC_EXECUTE {
				return false
			}
		default:
			return false
		}
	}
	return seen[sidSystem] && seen[sidAdmins] && (!readUsers || seen[sidUsers])
}

// Parent roots may have standard Windows system/inherited ACLs. Do not try to
// repair or relax them. Reject any untrusted direct write/delete-child or
// security-descriptor grants. ProgramData may permit creating new children if
// the existing child cannot be deleted or reconfigured by ordinary users.
func safeParentACL(h windows.Handle, allowCreate bool) bool {
	_, acl, owner, e := aclInfo(h)
	if e != nil || !trustedOwner(owner) {
		return false
	}
	danger := uint32(windows.DELETE|windows.WRITE_DAC|windows.WRITE_OWNER|windows.GENERIC_ALL|windows.GENERIC_WRITE|windows.FILE_WRITE_ATTRIBUTES|windows.FILE_WRITE_EA) | fileDeleteChild
	if !allowCreate {
		danger |= uint32(windows.FILE_WRITE_DATA | windows.FILE_APPEND_DATA | windows.FILE_WRITE_ATTRIBUTES | windows.FILE_WRITE_EA)
	}
	for i := uint32(0); i < uint32(acl.AceCount); i++ {
		var ace *windows.ACCESS_ALLOWED_ACE
		if windows.GetAce(acl, i, &ace) != nil || ace == nil {
			return false
		}
		if ace.Header.AceFlags&0x08 != 0 {
			continue
		} // inherit-only does not grant current-object access
		if ace.Header.AceType == windows.ACCESS_DENIED_ACE_TYPE {
			continue
		}
		if ace.Header.AceType != windows.ACCESS_ALLOWED_ACE_TYPE {
			return false
		}
		sid := aceSID(ace)
		if sid == "" {
			return false
		}
		if !trustedOwner(sid) && uint32(ace.Mask)&danger != 0 {
			return false
		}
	}
	return true
}
func openProtectedDir(path string, readUsers bool) (windows.Handle, Identity, error) {
	h, id, e := openHandle(path, true, false)
	if e != nil {
		return h, id, e
	}
	if !protectedACL(h, true, readUsers) {
		windows.CloseHandle(h)
		return windows.InvalidHandle, Identity{}, ErrDenied
	}
	return h, id, nil
}
func attrs(dir, readUsers bool) (*windows.SecurityAttributes, error) {
	s := protectedProgramFileSDDL
	if dir {
		s = protectedProgramSDDL
	}
	if !readUsers {
		if dir {
			s = protectedStateSDDL
		} else {
			s = protectedStateFileSDDL
		}
	}
	sd, e := windows.SecurityDescriptorFromString(s)
	if e != nil {
		return nil, e
	}
	return &windows.SecurityAttributes{Length: uint32(unsafe.Sizeof(windows.SecurityAttributes{})), SecurityDescriptor: sd}, nil
}
func createProtectedDir(path string, readUsers bool) (Identity, error) {
	if !absentPath(path) {
		return Identity{}, ErrDenied
	}
	p, e := windows.UTF16PtrFromString(path)
	if e != nil {
		return Identity{}, ErrDenied
	}
	sa, e := attrs(true, readUsers)
	if e != nil {
		return Identity{}, ErrDenied
	}
	e = windows.CreateDirectory(p, sa)
	runtime.KeepAlive(sa)
	if e != nil {
		return Identity{}, ErrDenied
	}
	h, id, e := openProtectedDir(path, readUsers)
	if e != nil {
		return Identity{}, e
	}
	windows.CloseHandle(h)
	return id, nil
}
func newProtectedFile(path string, readUsers bool) (*os.File, Identity, error) {
	if !absentPath(path) {
		return nil, Identity{}, ErrDenied
	}
	p, e := windows.UTF16PtrFromString(path)
	if e != nil {
		return nil, Identity{}, ErrDenied
	}
	sa, e := attrs(false, readUsers)
	if e != nil {
		return nil, Identity{}, ErrDenied
	}
	h, e := windows.CreateFile(p, windows.GENERIC_READ|windows.GENERIC_WRITE|windows.READ_CONTROL, windows.FILE_SHARE_READ, sa, windows.CREATE_NEW, windows.FILE_ATTRIBUTE_NORMAL|windows.FILE_FLAG_OPEN_REPARSE_POINT, 0)
	runtime.KeepAlive(sa)
	if e != nil {
		return nil, Identity{}, ErrDenied
	}
	id, e := identity(h, path, false)
	if e != nil || !protectedACL(h, false, readUsers) {
		windows.CloseHandle(h)
		return nil, Identity{}, ErrDenied
	}
	return os.NewFile(uintptr(h), path), id, nil
}
func openFile(path string, protected, readUsers bool) (*os.File, Identity, error) {
	h, id, e := openHandle(path, false, true)
	if e != nil {
		return nil, Identity{}, e
	}
	if protected && !protectedACL(h, false, readUsers) {
		windows.CloseHandle(h)
		return nil, Identity{}, ErrDenied
	}
	return os.NewFile(uintptr(h), path), id, nil
}
func hashFile(f *os.File, bytes int64) (string, error) {
	if bytes <= 0 || bytes > 200<<20 {
		return "", ErrDenied
	}
	if _, e := f.Seek(0, io.SeekStart); e != nil {
		return "", ErrDenied
	}
	h := sha256.New()
	n, e := io.Copy(h, io.LimitReader(f, bytes+1))
	if e != nil || n != bytes {
		return "", ErrDenied
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}
func readLimited(f *os.File, max int64) ([]byte, error) {
	if _, e := f.Seek(0, io.SeekStart); e != nil {
		return nil, ErrDenied
	}
	b, e := io.ReadAll(io.LimitReader(f, max+1))
	if e != nil || len(b) == 0 || int64(len(b)) > max {
		return nil, ErrDenied
	}
	return b, nil
}
func verifyRecord(f *os.File, r FileRecord) bool {
	h, e := hashFile(f, r.Bytes)
	return e == nil && h == r.SHA256
}
func copyExact(src *os.File, dst string, r FileRecord) (Identity, error) {
	if !verifyRecord(src, r) {
		return Identity{}, ErrDenied
	}
	if _, e := src.Seek(0, io.SeekStart); e != nil {
		return Identity{}, ErrDenied
	}
	f, id, e := newProtectedFile(dst, true)
	if e != nil {
		return Identity{}, e
	}
	defer f.Close()
	n, e := io.Copy(f, io.LimitReader(src, r.Bytes+1))
	if e != nil || n != r.Bytes || f.Sync() != nil || !verifyRecord(f, r) {
		return Identity{}, ErrDenied
	}
	return id, nil
}
func writeExact(path string, data []byte, readUsers bool) error {
	f, _, e := newProtectedFile(path, readUsers)
	if e != nil {
		return e
	}
	defer f.Close()
	n, e := f.Write(data)
	if e != nil || n != len(data) || f.Sync() != nil {
		return ErrDenied
	}
	out, e := readLimited(f, int64(len(data)))
	if e != nil || !strings.EqualFold(digest(out), digest(data)) {
		return ErrDenied
	}
	return nil
}
func moveExactDir(from, to string, want Identity, readUsers bool) error {
	if !absentPath(to) {
		return ErrDenied
	}
	h, id, e := openProtectedDir(from, readUsers)
	if e != nil {
		return e
	}
	windows.CloseHandle(h)
	if id != want {
		return ErrDenied
	}
	a, e := windows.UTF16PtrFromString(from)
	if e != nil {
		return ErrDenied
	}
	b, e := windows.UTF16PtrFromString(to)
	if e != nil {
		return ErrDenied
	}
	if windows.MoveFileEx(a, b, windows.MOVEFILE_WRITE_THROUGH) != nil {
		return ErrDenied
	}
	h, id, e = openProtectedDir(to, readUsers)
	if e != nil {
		return e
	}
	windows.CloseHandle(h)
	if id != want || !absentPath(from) {
		return ErrDenied
	}
	return nil
}
func deleteOwnedFile(path string, r InstalledFile) error {
	f, id, e := openFile(path, true, true)
	if e != nil {
		return e
	}
	ok := id == r.Identity && verifyRecord(f, r.FileRecord)
	f.Close()
	if !ok {
		return ErrDenied
	}
	p, e := windows.UTF16PtrFromString(path)
	if e != nil || windows.DeleteFile(p) != nil || !absentPath(path) {
		return ErrDenied
	}
	return nil
}
func authValid(f *os.File, path string) bool {
	p, e := windows.UTF16PtrFromString(path)
	if e != nil {
		return false
	}
	info := windows.WinTrustFileInfo{Size: uint32(unsafe.Sizeof(windows.WinTrustFileInfo{})), FilePath: p, File: windows.Handle(f.Fd())}
	data := windows.WinTrustData{Size: uint32(unsafe.Sizeof(windows.WinTrustData{})), UIChoice: windows.WTD_UI_NONE, RevocationChecks: windows.WTD_REVOKE_WHOLECHAIN, UnionChoice: windows.WTD_CHOICE_FILE, FileOrCatalogOrBlobOrSgnrOrCert: unsafe.Pointer(&info), StateAction: windows.WTD_STATEACTION_VERIFY, ProvFlags: windows.WTD_CACHE_ONLY_URL_RETRIEVAL | windows.WTD_REVOCATION_CHECK_CHAIN_EXCLUDE_ROOT | windows.WTD_DISABLE_MD2_MD4, UIContext: windows.WTD_UICONTEXT_INSTALL}
	e = windows.WinVerifyTrustEx(windows.HWND(0), &windows.WINTRUST_ACTION_GENERIC_VERIFY_V2, &data)
	data.StateAction = windows.WTD_STATEACTION_CLOSE
	_ = windows.WinVerifyTrustEx(windows.HWND(0), &windows.WINTRUST_ACTION_GENERIC_VERIFY_V2, &data)
	runtime.KeepAlive(f)
	runtime.KeepAlive(info)
	return e == nil
}
