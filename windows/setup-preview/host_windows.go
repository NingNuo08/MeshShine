//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"errors"
	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/registry"
	"path/filepath"
	"strings"
)

func safeLocalPath(p string) bool {
	if !filepath.IsAbs(p) || strings.HasPrefix(p, `\\`) {
		return false
	}
	for cur := p; ; cur = filepath.Dir(cur) {
		u, e := windows.UTF16PtrFromString(cur)
		if e != nil {
			return false
		}
		a, e := windows.GetFileAttributes(u)
		if e != nil || a&windows.FILE_ATTRIBUTE_REPARSE_POINT != 0 {
			return false
		}
		if filepath.Dir(cur) == cur {
			return true
		}
	}
}
func folder(id *windows.KNOWNFOLDERID, child string) Truth {
	p, e := windows.KnownFolderPath(id, 0)
	if e != nil || !safeLocalPath(p) {
		return Unknown
	}
	return pathPresence(filepath.Join(p, child))
}
func fixedService() Truth {
	m, e := windows.OpenSCManager(nil, nil, windows.SC_MANAGER_CONNECT)
	if e != nil {
		return Unknown
	}
	defer windows.CloseServiceHandle(m)
	name, _ := windows.UTF16PtrFromString("Tailscale")
	s, e := windows.OpenService(m, name, windows.SERVICE_QUERY_STATUS)
	if e == nil {
		windows.CloseServiceHandle(s)
		return Present
	}
	if errors.Is(e, windows.ERROR_SERVICE_DOES_NOT_EXIST) {
		return Absent
	}
	return Unknown
}
func regPresence(root registry.Key, name string, view uint32) Truth {
	k, e := registry.OpenKey(root, name, registry.QUERY_VALUE|view)
	if e == nil {
		k.Close()
		return Present
	}
	if errors.Is(e, windows.ERROR_FILE_NOT_FOUND) || errors.Is(e, windows.ERROR_PATH_NOT_FOUND) {
		return Absent
	}
	return Unknown
}
func hostEvidence() Evidence {
	// Only exact named local read-only metadata. Never open the LocalAPI named
	// pipe, read state, query other accounts, elevate, execute a process or
	// modify a file/registry/SCM/driver/network setting.
	e := unknownEvidence()
	e.Service = fixedService()
	e.OfficialFiles = merge(folder(windows.FOLDERID_ProgramFiles, "Tailscale"), folder(windows.FOLDERID_ProgramFilesX86, "Tailscale"))
	e.SharedState = folder(windows.FOLDERID_ProgramData, "Tailscale")
	e.CurrentUserLegacy = folder(windows.FOLDERID_LocalAppData, "Tailscale")
	e.TargetFiles = folder(windows.FOLDERID_ProgramFiles, "MeshShine")
	e.OfficialRegistry = merge(regPresence(registry.LOCAL_MACHINE, `SOFTWARE\Tailscale IPN`, registry.WOW64_64KEY), regPresence(registry.LOCAL_MACHINE, `SOFTWARE\Tailscale IPN`, registry.WOW64_32KEY), regPresence(registry.CURRENT_USER, `SOFTWARE\Tailscale IPN`, 0))
	e.PolicyMarkers = merge(regPresence(registry.LOCAL_MACHINE, `SOFTWARE\Policies\Tailscale`, registry.WOW64_64KEY), regPresence(registry.LOCAL_MACHINE, `SOFTWARE\Policies\Tailscale`, registry.WOW64_32KEY), regPresence(registry.CURRENT_USER, `SOFTWARE\Policies\Tailscale`, 0))
	// Ordinary-user data cannot prove all users/state/competing processes/pipe
	// ownership. Preserve unknown; absence of known metadata cannot authorize setup.
	return e
}
