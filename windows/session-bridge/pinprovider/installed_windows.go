// SPDX-License-Identifier: BSD-3-Clause
//go:build windows && amd64

package pinprovider

import (
	"golang.org/x/sys/windows"
	"path/filepath"
	"strings"
	"unsafe"
)

// NewInstalled selects only by exact fixed SCM image, then proves that
// particular model. There is no alternate mode/socket fallback on denial.
func NewInstalled() (*Provider, error) {
	pf, e := windows.KnownFolderPath(windows.FOLDERID_ProgramFiles, 0)
	if e != nil {
		return nil, denied
	}
	sc, e := windows.OpenSCManager(nil, nil, windows.SC_MANAGER_CONNECT)
	if e != nil {
		return nil, denied
	}
	defer windows.CloseServiceHandle(sc)
	name, _ := windows.UTF16PtrFromString("Tailscale")
	svc, e := windows.OpenService(sc, name, windows.SERVICE_QUERY_CONFIG)
	if e != nil {
		return nil, denied
	}
	defer windows.CloseServiceHandle(svc)
	var n uint32
	if windows.QueryServiceConfig(svc, nil, 0, &n) != windows.ERROR_INSUFFICIENT_BUFFER || n < uint32(unsafe.Sizeof(windows.QUERY_SERVICE_CONFIG{})) || n > 32768 {
		return nil, denied
	}
	b := make([]byte, n)
	c := (*windows.QUERY_SERVICE_CONFIG)(unsafe.Pointer(&b[0]))
	if windows.QueryServiceConfig(svc, c, n, &n) != nil {
		return nil, denied
	}
	image, ok := stringInBuffer(b, c.BinaryPathName)
	if !ok {
		return nil, denied
	}
	official := filepath.Join(pf, "Tailscale", "tailscaled.exe")
	owned := filepath.Join(pf, "MeshShine", "Core", "tailscaled.exe")
	if strings.EqualFold(image, official) || strings.EqualFold(image, "\""+official+"\"") {
		return NewOfficial()
	}
	if strings.EqualFold(image, "\""+owned+"\"") {
		return NewStandalone()
	}
	return nil, denied
}
