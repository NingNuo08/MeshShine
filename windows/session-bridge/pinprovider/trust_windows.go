// SPDX-License-Identifier: BSD-3-Clause
//go:build windows && amd64

package pinprovider

import (
	"crypto/sha256"
	"encoding/hex"
	"io"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
	"meshshine.local/windows-session/installer"
	"meshshine.local/windows-session/pinplan"
)

const maxImageSize int64 = 512 << 20
const trustedInstallerSID = "S-1-5-80-956008885-3418522649-1831038044-1853292631-2271478464"

var denied = pinplan.ErrDenied

type lockedImage struct {
	handle    windows.Handle
	path      string
	directory bool
	ancestor  bool
}
type nativeSource struct {
	path  string
	files []lockedImage
	owned *installer.OwnedCoreEvidence
}

var _ source = (*nativeSource)(nil)

// NewOfficial reads only fixed-path system metadata. It does not dial the
// official daemon, start a service, obtain additional privileges, or modify
// trust roots. Failure is a permanent denial for this attempted session.
func NewOfficial() (*Provider, error) {
	base, err := windows.KnownFolderPath(windows.FOLDERID_ProgramFiles, 0)
	if err != nil {
		return nil, denied
	}
	return newFixedSource(filepath.Join(base, "Tailscale", "tailscaled.exe"), nil)
}
func NewStandalone() (*Provider, error) {
	proof, err := installer.VerifyRunningOwnedCore()
	if err != nil {
		return nil, denied
	}
	return newFixedSource(proof.Path, &proof)
}
func newFixedSource(path string, owned *installer.OwnedCoreEvidence) (*Provider, error) {
	s := &nativeSource{path: path, owned: owned}
	if !localPath(s.path) {
		return nil, denied
	}
	// Hold every directory handle against replacement or rename for the session.
	var paths []string
	for name := filepath.Dir(s.path); ; name = filepath.Dir(name) {
		paths = append(paths, name)
		if filepath.Dir(name) == name {
			break
		}
	}
	for i := len(paths) - 1; i >= 0; i-- {
		h, err := openFixed(paths[i], true)
		if err != nil {
			s.close()
			return nil, denied
		}
		s.files = append(s.files, lockedImage{h, paths[i], true, i != 0})
	}
	h, err := openFixed(s.path, false)
	if err != nil {
		s.close()
		return nil, denied
	}
	s.files = append(s.files, lockedImage{h, s.path, false, false})
	return begin(s)
}

func (s *nativeSource) close() {
	for i := len(s.files) - 1; i >= 0; i-- {
		windows.CloseHandle(s.files[i].handle)
	}
	s.files = nil
}

func localPath(s string) bool {
	return len(s) >= 3 && len(s) < 260 && ((s[0] >= 'A' && s[0] <= 'Z') || (s[0] >= 'a' && s[0] <= 'z')) &&
		s[1:3] == `:\` && filepath.Clean(s) == s && !strings.ContainsAny(s[3:], ":/\x00")
}
func openFixed(path string, dir bool) (windows.Handle, error) {
	if !localPath(path) {
		return windows.InvalidHandle, denied
	}
	p, err := windows.UTF16PtrFromString(path)
	if err != nil {
		return windows.InvalidHandle, denied
	}
	root, err := windows.UTF16PtrFromString(path[:3])
	if err != nil || windows.GetDriveType(root) != windows.DRIVE_FIXED {
		return windows.InvalidHandle, denied
	}
	access := uint32(windows.FILE_READ_ATTRIBUTES | windows.READ_CONTROL)
	flags := uint32(windows.FILE_FLAG_OPEN_REPARSE_POINT)
	share := uint32(windows.FILE_SHARE_READ)
	if dir {
		share |= windows.FILE_SHARE_WRITE
		flags |= windows.FILE_FLAG_BACKUP_SEMANTICS
	} else {
		access |= windows.GENERIC_READ
	}
	// Do not grant share-delete. An existing writable handle also denies us.
	h, err := windows.CreateFile(p, access, share, nil, windows.OPEN_EXISTING, flags, 0)
	if err != nil {
		return windows.InvalidHandle, denied
	}
	if _, err := fixedInfo(h, path, dir); err != nil {
		windows.CloseHandle(h)
		return windows.InvalidHandle, denied
	}
	return h, nil
}

func fixedInfo(h windows.Handle, path string, dir bool) (windows.ByHandleFileInformation, error) {
	var info windows.ByHandleFileInformation
	typ, err := windows.GetFileType(h)
	if err != nil || typ != windows.FILE_TYPE_DISK {
		return info, denied
	}
	if err = windows.GetFileInformationByHandle(h, &info); err != nil {
		return info, denied
	}
	if info.FileAttributes&windows.FILE_ATTRIBUTE_REPARSE_POINT != 0 ||
		(info.FileAttributes&windows.FILE_ATTRIBUTE_DIRECTORY != 0) != dir ||
		(!dir && info.NumberOfLinks != 1) {
		return info, denied
	}
	buf := make([]uint16, 32768)
	n, err := windows.GetFinalPathNameByHandle(h, &buf[0], uint32(len(buf)), 0)
	if err != nil || n == 0 || n >= uint32(len(buf)) || !strings.EqualFold(windows.UTF16ToString(buf[:n]), `\\?\`+path) {
		return info, denied
	}
	return info, nil
}

func sidTrusted(sid *windows.SID) bool {
	return sid != nil && sid.IsValid() && (sid.IsWellKnown(windows.WinLocalSystemSid) || sid.IsWellKnown(windows.WinBuiltinAdministratorsSid) || sid.String() == trustedInstallerSID)
}
func safeACL(h windows.Handle, ancestor bool) bool {
	sd, err := windows.GetSecurityInfo(h, windows.SE_FILE_OBJECT, windows.OWNER_SECURITY_INFORMATION|windows.DACL_SECURITY_INFORMATION)
	if err != nil || sd == nil || !sd.IsValid() {
		return false
	}
	defer runtime.KeepAlive(sd)
	owner, _, err := sd.Owner()
	if err != nil || !sidTrusted(owner) {
		return false
	}
	acl, _, err := sd.DACL()
	if err != nil || acl == nil || acl.AceCount == 0 {
		return false
	}
	// ACEs granting write, delete-child, owner/DACL changes, or generic
	// write/all access to other principals are not trusted. Unknown ACE
	// formats are rejected rather than attempting to infer effective ACL.
	bad := uint32(windows.DELETE | windows.WRITE_DAC | windows.WRITE_OWNER | windows.GENERIC_ALL | windows.GENERIC_WRITE |
		windows.FILE_WRITE_DATA | windows.FILE_APPEND_DATA | windows.FILE_WRITE_EA | windows.FILE_WRITE_ATTRIBUTES | 0x40)
	if ancestor {
		// The ancestor's create-child bits alone can allow sibling creation;
		// cannot allow deleting or replacing our locked path component.
		bad &^= windows.FILE_WRITE_DATA | windows.FILE_APPEND_DATA
	}
	for i := uint32(0); i < uint32(acl.AceCount); i++ {
		var ace *windows.ACCESS_ALLOWED_ACE
		if windows.GetAce(acl, i, &ace) != nil || ace == nil || ace.Header.AceSize < 16 {
			return false
		}
		if ace.Header.AceType != windows.ACCESS_ALLOWED_ACE_TYPE && ace.Header.AceType != windows.ACCESS_DENIED_ACE_TYPE {
			return false
		}
		sid := (*windows.SID)(unsafe.Pointer(&ace.SidStart))
		// SID header is 8B, each subauthority 4B. Bound before reading.
		sidBytes := unsafe.Slice((*byte)(unsafe.Pointer(sid)), 8)
		if 8+4*int(sidBytes[1]) > int(ace.Header.AceSize)-8 || !sid.IsValid() {
			return false
		}
		if ace.Header.AceFlags&windows.INHERIT_ONLY_ACE != 0 || ace.Header.AceType == windows.ACCESS_DENIED_ACE_TYPE {
			continue
		}
		if !sidTrusted(sid) && uint32(ace.Mask)&bad != 0 {
			return false
		}
	}
	return true
}
func fileID(h windows.Handle) (string, error) {
	// FILE_ID_INFO has 64-bit volume serial and 128-bit file ID.
	var b [24]byte
	if windows.GetFileInformationByHandleEx(h, windows.FileIdInfo, &b[0], uint32(len(b))) != nil {
		return "", denied
	}
	if b == [24]byte{} || b[8] == 0 && b[9] == 0 && b[10] == 0 && b[11] == 0 && b[12] == 0 && b[13] == 0 && b[14] == 0 && b[15] == 0 && b[16] == 0 && b[17] == 0 && b[18] == 0 && b[19] == 0 && b[20] == 0 && b[21] == 0 && b[22] == 0 && b[23] == 0 {
		return "", denied
	}
	return hex.EncodeToString(b[:]), nil
}
func hashImage(h windows.Handle, info windows.ByHandleFileInformation) (string, error) {
	size := int64(info.FileSizeHigh)<<32 | int64(info.FileSizeLow)
	if size <= 0 || size > maxImageSize {
		return "", denied
	}
	var dup windows.Handle
	proc := windows.CurrentProcess()
	if err := windows.DuplicateHandle(proc, h, proc, &dup, 0, false, windows.DUPLICATE_SAME_ACCESS); err != nil {
		return "", denied
	}
	f := os.NewFile(uintptr(dup), "verified-image")
	if f == nil {
		windows.CloseHandle(dup)
		return "", denied
	}
	defer f.Close()
	if _, err := f.Seek(0, io.SeekStart); err != nil {
		return "", denied
	}
	d := sha256.New()
	n, err := io.Copy(d, io.LimitReader(f, size+1))
	if err != nil || n != size {
		return "", denied
	}
	return hex.EncodeToString(d.Sum(nil)), nil
}

var wintrust = windows.NewLazySystemDLL("wintrust.dll")
var providerData = wintrust.NewProc("WTHelperProvDataFromStateData")
var verifiedSigner = wintrust.NewProc("WTHelperGetProvSignerFromChain")
var providerCert = wintrust.NewProc("WTHelperGetProvCertFromChain")

// Only the signer selected by a successful WinVerifyTrust state is accepted;
// not an arbitrary embedded certificate. Cache-only avoids network retrieval
// and does not assert up-to-date online revocation status.
func officialSigner(h windows.Handle, path string) bool {
	if providerData.Find() != nil || verifiedSigner.Find() != nil || providerCert.Find() != nil {
		return false
	}
	p, err := windows.UTF16PtrFromString(path)
	if err != nil {
		return false
	}
	fi := windows.WinTrustFileInfo{Size: uint32(unsafe.Sizeof(windows.WinTrustFileInfo{})), FilePath: p, File: h}
	wd := windows.WinTrustData{Size: uint32(unsafe.Sizeof(windows.WinTrustData{})), UIChoice: windows.WTD_UI_NONE,
		RevocationChecks: windows.WTD_REVOKE_NONE, UnionChoice: windows.WTD_CHOICE_FILE,
		FileOrCatalogOrBlobOrSgnrOrCert: unsafe.Pointer(&fi), StateAction: windows.WTD_STATEACTION_VERIFY,
		ProvFlags: windows.WTD_CACHE_ONLY_URL_RETRIEVAL}
	err = windows.WinVerifyTrustEx(0, &windows.WINTRUST_ACTION_GENERIC_VERIFY_V2, &wd)
	defer func() {
		wd.StateAction = windows.WTD_STATEACTION_CLOSE
		_ = windows.WinVerifyTrustEx(0, &windows.WINTRUST_ACTION_GENERIC_VERIFY_V2, &wd)
		runtime.KeepAlive(fi)
		runtime.KeepAlive(p)
	}()
	if err != nil || wd.StateData == 0 {
		return false
	}
	data, _, _ := providerData.Call(uintptr(wd.StateData))
	if data == 0 {
		return false
	}
	signer, _, _ := verifiedSigner.Call(data, 0, 0, 0)
	if signer == 0 {
		return false
	}
	raw, _, _ := providerCert.Call(signer, 0)
	if raw == 0 {
		return false
	}
	// CRYPT_PROVIDER_CERT begins with DWORD cbStruct followed, on amd64,
	// by padding and PCCERT_CONTEXT. It is owned by the WinTrust state.
	type certHead struct {
		Size    uint32
		Context *windows.CertContext
	}
	// Copy precisely the native ABI header from this process's WinTrust
	// state, rather than an unchecked uintptr -> Go pointer conversion.
	var c certHead
	var copied uintptr
	if windows.ReadProcessMemory(windows.CurrentProcess(), raw, (*byte)(unsafe.Pointer(&c)), unsafe.Sizeof(c), &copied) != nil || copied != unsafe.Sizeof(c) || c.Size < uint32(unsafe.Sizeof(certHead{})) || c.Context == nil {
		return false
	}
	buf := make([]uint16, 256)
	n := windows.CertGetNameString(c.Context, windows.CERT_NAME_SIMPLE_DISPLAY_TYPE, 0, nil, &buf[0], uint32(len(buf)))
	return n > 1 && n < uint32(len(buf)) && windows.UTF16ToString(buf[:n]) == "Tailscale Inc."
}

func (s *nativeSource) image() (pinplan.Image, error) {
	if len(s.files) == 0 {
		return pinplan.Image{}, denied
	}
	for _, f := range s.files {
		if _, err := fixedInfo(f.handle, f.path, f.directory); err != nil || !safeACL(f.handle, f.ancestor) {
			return pinplan.Image{}, denied
		}
	}
	f := s.files[len(s.files)-1]
	before, err := fixedInfo(f.handle, s.path, false)
	if err != nil {
		return pinplan.Image{}, denied
	}
	id, err := fileID(f.handle)
	if err != nil {
		return pinplan.Image{}, denied
	}
	digest, err := hashImage(f.handle, before)
	if err != nil {
		return pinplan.Image{}, denied
	}
	if s.owned == nil {
		if !officialSigner(f.handle, s.path) || !checkOfficialVersion(s.path) {
			return pinplan.Image{}, denied
		}
	} else {
		proof, err := installer.VerifyRunningOwnedCore()
		if err != nil {
			return pinplan.Image{}, denied
		}
		if !proof.Same(*s.owned) || proof.Path != s.path || proof.Digest != digest || proof.Identity.VolumeSerial != before.VolumeSerialNumber || proof.Identity.FileIndex != (uint64(before.FileIndexHigh)<<32|uint64(before.FileIndexLow)) {
			return pinplan.Image{}, denied
		}
	}
	after, err := fixedInfo(f.handle, s.path, false)
	id2, err2 := fileID(f.handle)
	if err != nil || err2 != nil || id != id2 || before.CreationTime != after.CreationTime || before.LastWriteTime != after.LastWriteTime ||
		before.FileSizeHigh != after.FileSizeHigh || before.FileSizeLow != after.FileSizeLow || !safeACL(f.handle, false) {
		return pinplan.Image{}, denied
	}
	return pinplan.Image{ExactPath: s.path, FileID: id, Digest: digest, TrustedPublisher: true, ProtectedACL: true, NoReparse: true}, nil
}
