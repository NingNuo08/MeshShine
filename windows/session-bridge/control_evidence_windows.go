//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"errors"
	"fmt"
	"os/user"
	"strings"
	"sync"
	"sync/atomic"
	"unsafe"

	"golang.org/x/sys/windows"
	"tailscale.com/util/syspolicy/policyclient"
	"tailscale.com/util/syspolicy/rsop"
	"tailscale.com/util/syspolicy/setting"
)

// The current user's ordinary Windows token, not a username supplied by UI.
// Do not consider failed elevation queries to be unprivileged.
func ordinarySID() string {
	token := windows.GetCurrentProcessToken()
	info, err := token.GetTokenUser()
	if err != nil || info == nil || info.User.Sid == nil {
		return ""
	}
	sid := info.User.Sid.String()
	if !strings.HasPrefix(sid, "S-1-5-21-") && !strings.HasPrefix(sid, "S-1-12-1-") {
		return ""
	}
	u, err := user.Current()
	if err != nil || u.Uid != sid {
		return ""
	}
	var elevated uint32
	var size uint32
	if windows.GetTokenInformation(token, windows.TokenElevation, (*byte)(unsafe.Pointer(&elevated)), uint32(unsafe.Sizeof(elevated)), &size) != nil ||
		size != uint32(unsafe.Sizeof(elevated)) || elevated != 0 {
		return ""
	}
	return sid
}

func competingExecutable(name string) bool {
	// Conservative passive snapshot across sessions. Never terminate, suspend or
	// configure the official GUI, CLI or service. Names matching either official
	// executable are enough to decline writes; false positives are fail-closed.
	return strings.EqualFold(name, "tailscale-ipn.exe") || strings.EqualFold(name, "tailscale.exe")
}
func noCompetingOfficialClient() bool {
	snap, err := windows.CreateToolhelp32Snapshot(windows.TH32CS_SNAPPROCESS, 0)
	if err != nil {
		return false
	}
	defer windows.CloseHandle(snap)
	var entry windows.ProcessEntry32
	entry.Size = uint32(unsafe.Sizeof(entry))
	if windows.Process32First(snap, &entry) != nil {
		return false
	}
	for {
		if competingExecutable(windows.UTF16ToString(entry.ExeFile[:])) {
			return false
		}
		err = windows.Process32Next(snap, &entry)
		if errors.Is(err, windows.ERROR_NO_MORE_FILES) {
			return true
		}
		if err != nil {
			return false
		}
	}
}

var controlPolicy struct {
	once            sync.Once
	epoch           atomic.Uint64
	machine, merged *rsop.Policy
	ready           bool
}

// The official Windows syspolicy package registers both HKLM and the
// ordinary current user's HKCU, and sets CurrentUserScope as default.
// Explicitly prove that registration succeeded; a device-only snapshot or
// NoPolicyClient is insufficient. Reload both, reject *any* effective
// setting or read error, and bind the confirmation to a change generation.
func officialControlEvidence() controlEvidence {
	owner := ordinarySID()
	if owner == "" || !noCompetingOfficialClient() {
		return controlEvidence{}
	}
	p := policyclient.Get()
	if _, noop := p.(policyclient.NoPolicyClient); noop {
		return controlEvidence{}
	}
	controlPolicy.once.Do(func() {
		initial, err := p.GetPolicySnapshot("")
		if err != nil || initial == nil || setting.DefaultScope() != setting.CurrentUserScope {
			return
		}
		device, err := rsop.PolicyFor(setting.DeviceScope)
		if err != nil || device == nil {
			return
		}
		merged, err := rsop.PolicyFor(setting.CurrentUserScope)
		if err != nil || merged == nil {
			return
		}
		controlPolicy.machine = device
		controlPolicy.merged = merged
		changed := func(policyclient.PolicyChange) { controlPolicy.epoch.Add(1) }
		// Bridge is a short-lived ordinary-user child. These subscriptions
		// observe policy only and disappear when its one watch closes.
		device.RegisterChangeCallback(changed)
		merged.RegisterChangeCallback(changed)
		controlPolicy.ready = true
	})
	if !controlPolicy.ready {
		return controlEvidence{}
	}
	rev := controlPolicy.epoch.Load()
	machine, err := controlPolicy.machine.Reload()
	if err != nil || machine == nil || machine.Len() != 0 {
		return controlEvidence{}
	}
	merged, err := controlPolicy.merged.Reload()
	if err != nil || merged == nil || merged.Len() != 0 {
		return controlEvidence{}
	}
	effective, err := p.GetPolicySnapshot("")
	if err != nil || effective == nil || !effective.EqualItems(merged) || effective.Len() != 0 ||
		controlPolicy.epoch.Load() != rev || ordinarySID() != owner || !noCompetingOfficialClient() {
		return controlEvidence{}
	}
	return controlEvidence{owner: owner, stamp: digest(fmt.Sprintf("current-user-policy:%s:%d", owner, rev))}
}
