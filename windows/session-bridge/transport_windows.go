//go:build windows

// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"context"
	"meshshine.local/windows-session/pinprovider"
	"net"
	"net/http"
	"tailscale.com/paths"
	"tailscale.com/safesocket"
	_ "tailscale.com/util/syspolicy"
	"tailscale.com/util/syspolicy/pkey"
	"tailscale.com/util/syspolicy/policyclient"
	"tailscale.com/util/syspolicy/ptype"
)

// The transport always uses the fixed protected pipe and a single pinned
// service generation. Selection of an owned vs official image happens
// by exact SCM configuration before dial, never by trying a second socket.
func officialHTTP() (*http.Client, error) { return pinnedHTTPForMode(false) }
func ownedHTTP() (*http.Client, error)    { return pinnedHTTPForMode(true) }
func pinnedHTTPForMode(owned bool) (*http.Client, error) {
	const protected = "\\\\.\\pipe\\ProtectedPrefix\\Administrators\\Tailscale\\tailscaled"
	if paths.DefaultTailscaledSocket() != protected || ordinarySID() == "" {
		return nil, errContract
	}
	var evidence *pinprovider.Provider
	var err error
	if owned {
		evidence, err = pinprovider.NewStandalone()
	} else {
		evidence, err = pinprovider.NewOfficial()
	}
	if err != nil {
		return nil, errContract
	}
	pin := newTransportPin(evidence, func(ctx context.Context) (net.Conn, error) {
		return safesocket.ConnectContext(ctx, protected)
	})
	return pinnedHTTP(pin), nil
}

func officialPolicy() localPolicy {
	// Fail closed if the actual platform policy reader is missing or returns
	// an error. A preview must not bypass a visibility restriction.
	p := policyclient.Get()
	if _, noop := p.(policyclient.NoPolicyClient); noop {
		return localPolicy{}
	}
	snapshot, err := p.GetPolicySnapshot("")
	if err != nil || snapshot == nil {
		return localPolicy{}
	}
	h, err := p.GetBoolean(pkey.HideWindowedUI, false)
	if err != nil || h {
		return localPolicy{}
	}
	vis, err := p.GetVisibility(pkey.NetworkDevicesVisibility)
	if err != nil || vis != ptype.VisibleByPolicy {
		return localPolicy{}
	}
	hidden, err := p.GetStringArray(pkey.HiddenNetworkDevices, nil)
	// This first implementation cannot safely map all hidden categories.
	if err != nil || len(hidden) > 0 {
		return localPolicy{}
	}
	exit, err := p.GetVisibility(pkey.ExitNodeMenuVisibility)
	if err != nil {
		return localPolicy{}
	}
	return localPolicy{allow: true, showExit: exit == ptype.VisibleByPolicy}
}
