// SPDX-License-Identifier: BSD-3-Clause
//go:build windows && amd64

package pinprovider

import (
	"math"
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
	"meshshine.local/windows-session/pinplan"
)

func stringInBuffer(b []byte, p *uint16) (string, bool) {
	if len(b) < 2 || p == nil {
		return "", false
	}
	start := uintptr(unsafe.Pointer(&b[0]))
	addr := uintptr(unsafe.Pointer(p))
	if addr < start || addr-start > uintptr(len(b)-2) || (addr-start)%2 != 0 {
		return "", false
	}
	words := unsafe.Slice(p, (len(b)-int(addr-start))/2)
	for i, w := range words {
		if w == 0 {
			return windows.UTF16ToString(words[:i]), true
		}
	}
	return "", false
}
func (s *nativeSource) service() (uint32, error) {
	sc, err := windows.OpenSCManager(nil, nil, windows.SC_MANAGER_CONNECT)
	if err != nil {
		return 0, denied
	}
	defer windows.CloseServiceHandle(sc)
	name, _ := windows.UTF16PtrFromString("Tailscale")
	svc, err := windows.OpenService(sc, name, windows.SERVICE_QUERY_CONFIG|windows.SERVICE_QUERY_STATUS)
	if err != nil {
		return 0, denied
	}
	defer windows.CloseServiceHandle(svc)
	var needed uint32
	if err = windows.QueryServiceConfig(svc, nil, 0, &needed); err != windows.ERROR_INSUFFICIENT_BUFFER || needed < uint32(unsafe.Sizeof(windows.QUERY_SERVICE_CONFIG{})) || needed > 32768 {
		return 0, denied
	}
	b := make([]byte, needed)
	cfg := (*windows.QUERY_SERVICE_CONFIG)(unsafe.Pointer(&b[0]))
	if windows.QueryServiceConfig(svc, cfg, uint32(len(b)), &needed) != nil {
		return 0, denied
	}
	path, ok1 := stringInBuffer(b, cfg.BinaryPathName)
	account, ok2 := stringInBuffer(b, cfg.ServiceStartName)
	if !ok1 || !ok2 || cfg.ServiceType != windows.SERVICE_WIN32_OWN_PROCESS || !serviceConfigMatches(s.path, path, account) {
		return 0, denied
	}
	var state windows.SERVICE_STATUS_PROCESS
	if windows.QueryServiceStatusEx(svc, windows.SC_STATUS_PROCESS_INFO, (*byte)(unsafe.Pointer(&state)), uint32(unsafe.Sizeof(state)), &needed) != nil ||
		state.ServiceType != windows.SERVICE_WIN32_OWN_PROCESS || state.CurrentState != windows.SERVICE_RUNNING || state.ProcessId == 0 {
		return 0, denied
	}
	return state.ProcessId, nil
}

func fileTime(t windows.Filetime) uint64 { return uint64(t.HighDateTime)<<32 | uint64(t.LowDateTime) }
func runningProcess(h windows.Handle, pid uint32) bool {
	id, err := windows.GetProcessId(h)
	state, err2 := windows.WaitForSingleObject(h, 0)
	return err == nil && err2 == nil && state == uint32(windows.WAIT_TIMEOUT) && id == pid
}
func (s *nativeSource) process(pid uint32, expected pinplan.Image) (pinplan.Process, error) {
	if pid == 0 || expected.ExactPath != s.path {
		return pinplan.Process{}, denied
	}
	h, err := windows.OpenProcess(windows.PROCESS_QUERY_LIMITED_INFORMATION|windows.SYNCHRONIZE, false, pid)
	if err != nil {
		return pinplan.Process{}, denied
	}
	defer windows.CloseHandle(h)
	if !runningProcess(h, pid) {
		return pinplan.Process{}, denied
	}
	var basic windows.PROCESS_BASIC_INFORMATION
	var n uint32
	err = windows.NtQueryInformationProcess(h, windows.ProcessBasicInformation, unsafe.Pointer(&basic), uint32(unsafe.Sizeof(basic)), &n)
	if err != nil || n != uint32(unsafe.Sizeof(basic)) || basic.UniqueProcessId != uintptr(pid) || basic.InheritedFromUniqueProcessId == 0 || basic.InheritedFromUniqueProcessId > math.MaxUint32 {
		return pinplan.Process{}, denied
	}
	var created, exited, kernel, user windows.Filetime
	if windows.GetProcessTimes(h, &created, &exited, &kernel, &user) != nil || fileTime(created) == 0 || fileTime(exited) != 0 {
		return pinplan.Process{}, denied
	}
	var token windows.Token
	if windows.OpenProcessToken(h, windows.TOKEN_QUERY, &token) != nil {
		return pinplan.Process{}, denied
	}
	defer token.Close()
	tu, err := token.GetTokenUser()
	if err != nil || tu == nil || tu.User.Sid == nil || !tu.User.Sid.IsValid() || !tu.User.Sid.IsWellKnown(windows.WinLocalSystemSid) {
		return pinplan.Process{}, denied
	}
	var session uint32
	if windows.GetTokenInformation(token, windows.TokenSessionId, (*byte)(unsafe.Pointer(&session)), 4, &n) != nil || n != 4 || session != 0 {
		return pinplan.Process{}, denied
	}
	if windows.ProcessIdToSessionId(pid, &session) != nil || session != 0 {
		return pinplan.Process{}, denied
	}
	buf := make([]uint16, 32768)
	n = uint32(len(buf))
	if windows.QueryFullProcessImageName(h, 0, &buf[0], &n) != nil || n == 0 || n >= uint32(len(buf)) {
		return pinplan.Process{}, denied
	}
	path := windows.UTF16ToString(buf[:n])
	if !localPath(path) || !strings.EqualFold(path, s.path) {
		return pinplan.Process{}, denied
	}
	// Compare the kernel-reported path to the same protected locked object,
	// rather than trusting the process name. This is not memory attestation
	// against privileged administrators.
	f, err := openFixed(path, false)
	if err != nil {
		return pinplan.Process{}, denied
	}
	defer windows.CloseHandle(f)
	info, err := fixedInfo(f, path, false)
	id, err2 := fileID(f)
	if err != nil || err2 != nil || id != expected.FileID || !safeACL(f, false) ||
		fileTime(info.CreationTime) == 0 || fileTime(info.LastWriteTime) == 0 ||
		fileTime(info.CreationTime) > fileTime(created) || fileTime(info.LastWriteTime) > fileTime(created) {
		return pinplan.Process{}, denied
	}
	var again windows.Filetime
	if !runningProcess(h, pid) || windows.GetProcessTimes(h, &again, &exited, &kernel, &user) != nil || again != created || fileTime(exited) != 0 {
		return pinplan.Process{}, denied
	}
	return pinplan.Process{PID: pid, ParentPID: uint32(basic.InheritedFromUniqueProcessId), Created: fileTime(created),
		LocalSystem: true, SessionZero: true, IdentityComplete: true, Image: expected}, nil
}
