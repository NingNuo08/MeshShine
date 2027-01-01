//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package installer

import (
	"errors"
	"io"
	"path/filepath"
	"runtime"
	"sort"
	"strings"
	"time"
	"unicode/utf16"
	"unsafe"

	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/registry"
	"meshshine.local/windows-session/installplan"
)

type presence uint8

const (
	unknown presence = iota
	absent
	present
)

func presenceOf(path string) presence {
	if !localPath(path) {
		return unknown
	}
	root := filepath.VolumeName(path) + `\`
	if !noReparseExisting(root) {
		return unknown
	}
	cur := root
	rest := strings.TrimPrefix(path, root)
	for _, part := range strings.Split(rest, `\`) {
		if part == "" {
			continue
		}
		cur = filepath.Join(cur, part)
		p, e := windows.UTF16PtrFromString(cur)
		if e != nil {
			return unknown
		}
		a, e := windows.GetFileAttributes(p)
		if errors.Is(e, windows.ERROR_FILE_NOT_FOUND) || errors.Is(e, windows.ERROR_PATH_NOT_FOUND) {
			return absent
		}
		if e != nil || a&windows.FILE_ATTRIBUTE_REPARSE_POINT != 0 {
			return unknown
		}
	}
	return present
}
func mergePresence(x ...presence) presence {
	for _, v := range x {
		if v == present {
			return present
		}
	}
	for _, v := range x {
		if v != absent {
			return unknown
		}
	}
	return absent
}
func regState(root registry.Key, path string, view uint32) presence {
	k, e := registry.OpenKey(root, path, registry.READ|view)
	if e == nil {
		k.Close()
		return present
	}
	if errors.Is(e, windows.ERROR_FILE_NOT_FOUND) || errors.Is(e, windows.ERROR_PATH_NOT_FOUND) {
		return absent
	}
	return unknown
}
func regValueState(root registry.Key, path, name string) presence {
	k, e := registry.OpenKey(root, path, registry.QUERY_VALUE|registry.WOW64_64KEY)
	if e != nil {
		if errors.Is(e, windows.ERROR_FILE_NOT_FOUND) {
			return absent
		}
		return unknown
	}
	defer k.Close()
	_, _, e = k.GetValue(name, nil)
	if e == nil || errors.Is(e, registry.ErrShortBuffer) {
		return present
	}
	if errors.Is(e, registry.ErrNotExist) {
		return absent
	}
	return unknown
}
func noPendingReboot() bool {
	return mergePresence(regState(registry.LOCAL_MACHINE, `SOFTWARE\Microsoft\Windows\CurrentVersion\Component Based Servicing\RebootPending`, registry.WOW64_64KEY), regState(registry.LOCAL_MACHINE, `SOFTWARE\Microsoft\Windows\CurrentVersion\WindowsUpdate\Auto Update\RebootRequired`, registry.WOW64_64KEY), regValueState(registry.LOCAL_MACHINE, `SYSTEM\CurrentControlSet\Control\Session Manager`, `PendingFileRenameOperations`)) == absent
}
func namedFolder(id *windows.KNOWNFOLDERID) (string, error) {
	s, e := windows.KnownFolderPath(id, 0)
	if e != nil || !localPath(s) || !noReparseExisting(s) {
		return "", ErrDenied
	}
	return s, nil
}
func folderChild(id *windows.KNOWNFOLDERID, name string) presence {
	s, e := namedFolder(id)
	if e != nil {
		return unknown
	}
	return presenceOf(filepath.Join(s, name))
}
func nativeWindowsSupported() bool {
	v := windows.RtlGetVersion()
	if v == nil || v.MajorVersion != 10 || v.BuildNumber < 22000 || runtime.GOARCH != "amd64" {
		return false
	}
	var proc, host uint16
	if windows.IsWow64Process2(windows.CurrentProcess(), &proc, &host) != nil {
		return false
	}
	return proc == 0 && host == 0x8664
}
func explicitlyElevatedUser() bool {
	t := windows.GetCurrentProcessToken()
	u, e := t.GetTokenUser()
	return e == nil && u != nil && u.User.Sid != nil && u.User.Sid.String() != sidSystem && t.IsElevated()
}
func noCompetingTailscaleProcesses() bool {
	snap, e := windows.CreateToolhelp32Snapshot(windows.TH32CS_SNAPPROCESS, 0)
	if e != nil {
		return false
	}
	defer windows.CloseHandle(snap)
	var p windows.ProcessEntry32
	p.Size = uint32(unsafe.Sizeof(p))
	if windows.Process32First(snap, &p) != nil {
		return false
	}
	for i := 0; i < 32768; i++ {
		name := strings.ToLower(windows.UTF16ToString(p.ExeFile[:]))
		if name == "tailscaled.exe" || name == "tailscale.exe" || name == "tailscale-ipn.exe" || name == "tailscale-ipn-winui.exe" {
			return false
		}
		e = windows.Process32Next(snap, &p)
		if errors.Is(e, windows.ERROR_NO_MORE_FILES) {
			return true
		}
		if e != nil {
			return false
		}
	}
	return false
}

// Directory enumeration only. Never connect to the protected pipe or any dev
// pipe. Inaccessible enumeration is uncertainty, not absence.
func socketState() presence {
	q, _ := windows.UTF16PtrFromString(`\\.\pipe\*`)
	var d windows.Win32finddata
	h, e := windows.FindFirstFile(q, &d)
	if e != nil {
		return unknown
	}
	defer windows.FindClose(h)
	for i := 0; i < 65536; i++ {
		n := strings.ToLower(windows.UTF16ToString(d.FileName[:]))
		if strings.Contains(n, `tailscale`) || strings.Contains(n, `tailscaled`) {
			return present
		}
		e = windows.FindNextFile(h, &d)
		if errors.Is(e, windows.ERROR_NO_MORE_FILES) {
			return absent
		}
		if e != nil {
			return unknown
		}
	}
	return unknown
}
func boundedSubkeys(root registry.Key, path string, view uint32) ([]string, presence) {
	k, e := registry.OpenKey(root, path, registry.READ|view)
	if e != nil {
		if errors.Is(e, registry.ErrNotExist) {
			return nil, absent
		}
		return nil, unknown
	}
	defer k.Close()
	names, e := k.ReadSubKeyNames(2049)
	if e != nil && !errors.Is(e, io.EOF) {
		return nil, unknown
	}
	if len(names) > 2048 {
		return nil, unknown
	}
	return names, present
}

const uninstallKey = `SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall`

func officialUninstallMarker(root registry.Key, path string, view uint32) presence {
	names, known := boundedSubkeys(root, path, view)
	if known != present {
		return known
	}
	for _, n := range names {
		k, e := registry.OpenKey(root, path+`\`+n, registry.QUERY_VALUE|view)
		if e != nil {
			return unknown
		}
		v, _, e := k.GetStringValue("DisplayName")
		k.Close()
		if e != nil {
			if errors.Is(e, registry.ErrNotExist) {
				continue
			}
			return unknown
		}
		v = strings.ToLower(strings.TrimSpace(v))
		if strings.Contains(v, "tailscale") {
			return present
		}
	}
	return absent
}

// Only local ProfileList metadata, known fixed state/registry names; never
// loads user hives or reads state or auth contents. Unloaded normal profiles
// mean no proof of their policy and cause a conservative installation refusal.
func legacyAndUserMarkers() (presence, presence) {
	const profiles = `SOFTWARE\Microsoft\Windows NT\CurrentVersion\ProfileList`
	names, known := boundedSubkeys(registry.LOCAL_MACHINE, profiles, registry.WOW64_64KEY)
	if known != present {
		return unknown, unknown
	}
	legacy, markers := absent, absent
	for _, sid := range names {
		if _, e := windows.StringToSid(sid); e != nil {
			return unknown, unknown
		}
		k, e := registry.OpenKey(registry.LOCAL_MACHINE, profiles+`\`+sid, registry.QUERY_VALUE|registry.WOW64_64KEY)
		if e != nil {
			return unknown, unknown
		}
		p, kind, e := k.GetStringValue("ProfileImagePath")
		k.Close()
		if e != nil {
			return unknown, unknown
		}
		if kind == registry.EXPAND_SZ {
			p, e = registry.ExpandString(p)
			if e != nil {
				return unknown, unknown
			}
		}
		p = filepath.Clean(p)
		if !localPath(p) {
			return unknown, unknown
		}
		legacy = mergePresence(legacy, presenceOf(filepath.Join(p, "AppData", "Local", "Tailscale")))
		// Do not load another user's hive. Built-in service profiles are not
		// ordinary users; all actual user hives must be available to prove absence.
		if sid == "S-1-5-18" || sid == "S-1-5-19" || sid == "S-1-5-20" {
			continue
		}
		if regState(registry.USERS, sid, 0) != present {
			return legacy, unknown
		}
		markers = mergePresence(markers, regState(registry.USERS, sid+`\SOFTWARE\Tailscale IPN`, 0), regState(registry.USERS, sid+`\SOFTWARE\Policies\Tailscale`, 0), officialUninstallMarker(registry.USERS, sid+`\`+uninstallKey, 0))
	}
	return legacy, markers
}
func noDomainOrEnrollment() bool {
	var name *uint16
	var kind uint32
	e := windows.NetGetJoinInformation(nil, &name, &kind)
	if name != nil {
		_ = windows.NetApiBufferFree((*byte)(unsafe.Pointer(name)))
	}
	if e != nil || kind != windows.NetSetupWorkgroupName {
		return false
	}
	// Azure AD join status is local metadata; an absent/unavailable API is unknown.
	net := windows.NewLazySystemDLL("netapi32.dll")
	get := net.NewProc("NetGetAadJoinInformation")
	free := net.NewProc("NetFreeAadJoinInformation")
	if get.Find() != nil || free.Find() != nil {
		return false
	}
	var info uintptr
	r, _, _ := get.Call(0, uintptr(unsafe.Pointer(&info)))
	if info != 0 {
		free.Call(info)
	}
	if r != 0 || info != 0 {
		return false
	}
	// Any enrollment record is not an unmanaged proof, even if stale. No attempt
	// to edit or remove it. Clean disposable Windows VM is the initial scope.
	keys, state := boundedSubkeys(registry.LOCAL_MACHINE, `SOFTWARE\Microsoft\Enrollments`, registry.WOW64_64KEY)
	return state == absent || (state == present && len(keys) == 0)
}
func officialMarkers() (presence, presence, bool) {
	legacy, user := legacyAndUserMarkers()
	installed := mergePresence(folderChild(windows.FOLDERID_ProgramFiles, "Tailscale"), folderChild(windows.FOLDERID_ProgramFilesX86, "Tailscale"), regState(registry.LOCAL_MACHINE, `SOFTWARE\Tailscale IPN`, registry.WOW64_64KEY), regState(registry.LOCAL_MACHINE, `SOFTWARE\Tailscale IPN`, registry.WOW64_32KEY), regState(registry.CURRENT_USER, `SOFTWARE\Tailscale IPN`, 0), officialUninstallMarker(registry.LOCAL_MACHINE, uninstallKey, registry.WOW64_64KEY), officialUninstallMarker(registry.LOCAL_MACHINE, uninstallKey, registry.WOW64_32KEY), officialUninstallMarker(registry.CURRENT_USER, uninstallKey, 0), user)
	policy := mergePresence(regState(registry.LOCAL_MACHINE, `SOFTWARE\Policies\Tailscale`, registry.WOW64_64KEY), regState(registry.LOCAL_MACHINE, `SOFTWARE\Policies\Tailscale`, registry.WOW64_32KEY), regState(registry.CURRENT_USER, `SOFTWARE\Policies\Tailscale`, 0), user)
	return installed, legacy, policy == absent && noDomainOrEnrollment()
}
func fixedServiceState() presence {
	m, e := windows.OpenSCManager(nil, nil, windows.SC_MANAGER_CONNECT)
	if e != nil {
		return unknown
	}
	defer windows.CloseServiceHandle(m)
	n, _ := windows.UTF16PtrFromString(installplan.ServiceName)
	h, e := windows.OpenService(m, n, windows.SERVICE_QUERY_STATUS)
	if e == nil {
		windows.CloseServiceHandle(h)
		return present
	}
	if errors.Is(e, windows.ERROR_SERVICE_DOES_NOT_EXIST) {
		return absent
	}
	return unknown
}
func openFixedService(access uint32) (windows.Handle, error) {
	m, e := windows.OpenSCManager(nil, nil, windows.SC_MANAGER_CONNECT)
	if e != nil {
		return 0, ErrDenied
	}
	defer windows.CloseServiceHandle(m)
	n, _ := windows.UTF16PtrFromString(installplan.ServiceName)
	h, e := windows.OpenService(m, n, access)
	if e != nil {
		return 0, ErrDenied
	}
	return h, nil
}
func readServiceString(buf []byte, p *uint16) (string, bool) {
	if p == nil {
		return "", true
	}
	start := uintptr(unsafe.Pointer(&buf[0]))
	v := uintptr(unsafe.Pointer(p))
	if v < start || v >= start+uintptr(len(buf)) || (v-start)%2 != 0 {
		return "", false
	}
	max := (start + uintptr(len(buf)) - v) / 2
	arr := unsafe.Slice(p, int(max))
	for i, x := range arr {
		if x == 0 {
			return windows.UTF16ToString(arr[:i]), true
		}
	}
	return "", false
}
func readMulti(buf []byte, p *uint16) ([]string, bool) {
	if p == nil {
		return nil, true
	}
	start := uintptr(unsafe.Pointer(&buf[0]))
	v := uintptr(unsafe.Pointer(p))
	if v < start || v >= start+uintptr(len(buf)) || (v-start)%2 != 0 {
		return nil, false
	}
	arr := unsafe.Slice(p, int((start+uintptr(len(buf))-v)/2))
	var out []string
	pos := 0
	for i, x := range arr {
		if x != 0 {
			continue
		}
		if i == pos {
			return out, true
		}
		out = append(out, windows.UTF16ToString(arr[pos:i]))
		if len(out) > 16 {
			return nil, false
		}
		pos = i + 1
	}
	return nil, false
}
func depsEqual(a, b []string) bool {
	if len(a) != len(b) {
		return false
	}
	x := append([]string(nil), a...)
	y := append([]string(nil), b...)
	sort.Strings(x)
	sort.Strings(y)
	for i := range x {
		if !strings.EqualFold(x[i], y[i]) {
			return false
		}
	}
	return true
}
func exactServiceHandle(h windows.Handle, daemonPath, owner string) bool {
	return exactServiceHandleState(h, daemonPath, owner, false)
}
func exactServiceHandleState(h windows.Handle, daemonPath, owner string, running bool) bool {
	if !validHash(owner) || !localPath(daemonPath) || strings.Contains(daemonPath, `"`) {
		return false
	}
	var needed uint32
	e := windows.QueryServiceConfig(h, nil, 0, &needed)
	if !errors.Is(e, windows.ERROR_INSUFFICIENT_BUFFER) || needed < uint32(unsafe.Sizeof(windows.QUERY_SERVICE_CONFIG{})) || needed > 65536 {
		return false
	}
	buf := make([]byte, needed)
	c := (*windows.QUERY_SERVICE_CONFIG)(unsafe.Pointer(&buf[0]))
	if windows.QueryServiceConfig(h, c, needed, &needed) != nil {
		return false
	}
	p, pok := readServiceString(buf, c.BinaryPathName)
	a, aok := readServiceString(buf, c.ServiceStartName)
	d, dok := readServiceString(buf, c.DisplayName)
	dep, depok := readMulti(buf, c.Dependencies)
	if !pok || !aok || !dok || !depok || !strings.EqualFold(p, `"`+daemonPath+`"`) || !strings.EqualFold(a, "LocalSystem") || d != serviceDisplay || !depsEqual(dep, dependencies) || c.ServiceType != windows.SERVICE_WIN32_OWN_PROCESS || c.StartType != windows.SERVICE_DEMAND_START || c.ErrorControl != windows.SERVICE_ERROR_NORMAL {
		return false
	}
	var state windows.SERVICE_STATUS_PROCESS
	if windows.QueryServiceStatusEx(h, windows.SC_STATUS_PROCESS_INFO, (*byte)(unsafe.Pointer(&state)), uint32(unsafe.Sizeof(state)), &needed) != nil || !serviceACL(h) || !serviceOwnerMatches(h, owner) {
		return false
	}
	if running {
		return state.CurrentState == windows.SERVICE_RUNNING && state.ProcessId != 0
	}
	return state.CurrentState == windows.SERVICE_STOPPED && state.ProcessId == 0
}
func serviceACL(h windows.Handle) bool {
	sd, e := windows.GetSecurityInfo(h, windows.SE_SERVICE, windows.OWNER_SECURITY_INFORMATION|windows.DACL_SECURITY_INFORMATION)
	if e != nil || sd == nil || !sd.IsValid() {
		return false
	}
	o, _, e := sd.Owner()
	if e != nil || o == nil || !(o.String() == sidAdmins || o.String() == sidSystem) {
		return false
	}
	d, _, e := sd.DACL()
	if e != nil || d == nil || d.AceCount > 16 {
		return false
	}
	ctrl, _, e := sd.Control()
	if e != nil || ctrl&windows.SE_DACL_PROTECTED == 0 {
		return false
	}
	danger := uint32(windows.SERVICE_CHANGE_CONFIG | windows.SERVICE_START | windows.SERVICE_STOP | windows.SERVICE_PAUSE_CONTINUE | windows.SERVICE_USER_DEFINED_CONTROL | windows.DELETE | windows.WRITE_DAC | windows.WRITE_OWNER | windows.GENERIC_ALL | windows.GENERIC_WRITE)
	seen := map[string]bool{}
	for i := uint32(0); i < uint32(d.AceCount); i++ {
		var a *windows.ACCESS_ALLOWED_ACE
		if windows.GetAce(d, i, &a) != nil || a == nil || a.Header.AceType != windows.ACCESS_ALLOWED_ACE_TYPE || a.Header.AceFlags != 0 {
			return false
		}
		sid := aceSID(a)
		if seen[sid] {
			return false
		}
		seen[sid] = true
		if sid == sidSystem || sid == sidAdmins {
			if uint32(a.Mask) != windows.GENERIC_ALL && uint32(a.Mask) != windows.SERVICE_ALL_ACCESS {
				return false
			}
		} else if sid == sidUsers {
			if uint32(a.Mask)&danger != 0 {
				return false
			}
		} else {
			return false
		}
	}
	return seen[sidSystem] && seen[sidAdmins] && seen[sidUsers]
}
func exactService(daemonPath, owner string) bool {
	h, e := openFixedService(windows.SERVICE_QUERY_CONFIG | windows.SERVICE_QUERY_STATUS | windows.READ_CONTROL)
	if e != nil {
		return false
	}
	defer windows.CloseServiceHandle(h)
	return exactServiceHandle(h, daemonPath, owner)
}
func createStoppedService(daemonPath, owner string) error {
	if !validHash(owner) || fixedServiceState() != absent || !localPath(daemonPath) || strings.Contains(daemonPath, `"`) {
		return ErrDenied
	}
	m, e := windows.OpenSCManager(nil, nil, windows.SC_MANAGER_CONNECT|windows.SC_MANAGER_CREATE_SERVICE)
	if e != nil {
		return ErrDenied
	}
	defer windows.CloseServiceHandle(m)
	name, _ := windows.UTF16PtrFromString(installplan.ServiceName)
	display, _ := windows.UTF16PtrFromString(serviceDisplay)
	path, e := windows.UTF16PtrFromString(`"` + daemonPath + `"`)
	if e != nil {
		return ErrDenied
	}
	account, _ := windows.UTF16PtrFromString("LocalSystem")
	mult := utf16.Encode([]rune(strings.Join(dependencies, "\x00") + "\x00\x00"))
	h, e := windows.CreateService(m, name, display, windows.SERVICE_QUERY_CONFIG|windows.SERVICE_QUERY_STATUS|windows.READ_CONTROL|windows.WRITE_DAC|windows.SERVICE_CHANGE_CONFIG, windows.SERVICE_WIN32_OWN_PROCESS, windows.SERVICE_DEMAND_START, windows.SERVICE_ERROR_NORMAL, path, nil, nil, &mult[0], account, nil)
	if e != nil {
		return ErrDenied
	}
	defer windows.CloseServiceHandle(h)
	desc, e := windows.UTF16PtrFromString(serviceDescription(owner))
	if e != nil {
		return ErrDenied
	}
	dsc := windows.SERVICE_DESCRIPTION{Description: desc}
	if windows.ChangeServiceConfig2(h, windows.SERVICE_CONFIG_DESCRIPTION, (*byte)(unsafe.Pointer(&dsc))) != nil {
		return ErrDenied
	}
	runtime.KeepAlive(desc)
	// Only newly created service's ACL. Never touch an existing service or SCM ACL.
	sd, e := windows.SecurityDescriptorFromString("D:P(A;;GA;;;SY)(A;;GA;;;BA)(A;;0x0002008D;;;BU)")
	if e != nil {
		return ErrDenied
	}
	d, _, e := sd.DACL()
	if e != nil || d == nil {
		return ErrDenied
	}
	e = windows.SetSecurityInfo(h, windows.SE_SERVICE, windows.DACL_SECURITY_INFORMATION|windows.PROTECTED_DACL_SECURITY_INFORMATION, nil, nil, d, nil)
	runtime.KeepAlive(sd)
	if e != nil || !exactServiceHandle(h, daemonPath, owner) {
		return ErrDenied
	}
	return nil
}
func deleteStoppedOwnedService(daemonPath, owner string) error {
	h, e := openFixedService(windows.SERVICE_QUERY_CONFIG | windows.SERVICE_QUERY_STATUS | windows.READ_CONTROL | windows.DELETE)
	if e != nil {
		return e
	}
	if !exactServiceHandle(h, daemonPath, owner) {
		windows.CloseServiceHandle(h)
		return ErrDenied
	}
	e = windows.DeleteService(h)
	windows.CloseServiceHandle(h)
	if e != nil {
		return ErrDenied
	}
	end := time.Now().Add(5 * time.Second)
	for time.Now().Before(end) {
		s := fixedServiceState()
		if s == absent {
			return nil
		}
		if s == unknown {
			return ErrDenied
		}
		time.Sleep(100 * time.Millisecond)
	}
	return ErrDenied
}

// The stable ownership marker is set only on the freshly created service;
// upgrades preserve it and delete verifies it on the exact stopped handle.
func serviceDescription(owner string) string {
	return "MeshShine-owned standalone service; owner:" + owner
}
func serviceOwnerMatches(h windows.Handle, owner string) bool {
	if !validHash(owner) {
		return false
	}
	var n uint32
	e := windows.QueryServiceConfig2(h, windows.SERVICE_CONFIG_DESCRIPTION, nil, 0, &n)
	if !errors.Is(e, windows.ERROR_INSUFFICIENT_BUFFER) || n < uint32(unsafe.Sizeof(windows.SERVICE_DESCRIPTION{})) || n > 8192 {
		return false
	}
	buf := make([]byte, n)
	if windows.QueryServiceConfig2(h, windows.SERVICE_CONFIG_DESCRIPTION, &buf[0], n, &n) != nil {
		return false
	}
	d := (*windows.SERVICE_DESCRIPTION)(unsafe.Pointer(&buf[0]))
	s, ok := readServiceString(buf, d.Description)
	return ok && s == serviceDescription(owner)
}
