// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/netip"
	"os/exec"
	"runtime"
	"time"
)

var errRoute = errors.New("direct Tailnet path unavailable or changed")
var v4 = netip.MustParsePrefix("100.64.0.0/10")
var v6 = netip.MustParsePrefix("fd7a:115c:a1e0::/48")

func tailIP(s string) (netip.Addr, bool) {
	a, e := netip.ParseAddr(s)
	return a, e == nil && a.Zone() == "" && !a.Is4In6() && (v4.Contains(a) || v6.Contains(a))
}

type node struct {
	ID, PublicKey, CurAddr, PeerRelay string
	TailscaleIPs                      []netip.Addr
	Online, Active, Expired           bool
}
type status struct {
	BackendState   string
	TUN            bool
	CurrentTailnet *struct{ Name, MagicDNSSuffix string }
	Self           *node
	Peer           map[string]*node
}
type identity struct{ tail, selfID, selfKey, peerID, peerKey, path string }
type guard func(context.Context) (identity, error)

func includes(xs []netip.Addr, a netip.Addr) bool {
	for _, x := range xs {
		if x == a {
			return true
		}
	}
	return false
}
func fromStatus(st status, self, peer netip.Addr) (identity, error) {
	var zero identity
	if st.BackendState != "Running" || !st.TUN || st.CurrentTailnet == nil || st.CurrentTailnet.MagicDNSSuffix == "" || st.Self == nil ||
		st.Self.ID == "" || st.Self.PublicKey == "" || !st.Self.Online || st.Self.Expired || !includes(st.Self.TailscaleIPs, self) {
		return zero, errRoute
	}
	var found *node
	for _, p := range st.Peer {
		if p != nil && includes(p.TailscaleIPs, peer) {
			if found != nil {
				return zero, errRoute
			}
			found = p
		}
	}
	if found == nil || found.ID == "" || found.PublicKey == "" || found.ID == st.Self.ID || !found.Online || !found.Active || found.Expired || found.PeerRelay != "" {
		return zero, errRoute
	}
	endpoint, e := netip.ParseAddrPort(found.CurAddr)
	if e != nil || endpoint.Port() == 0 || endpoint.Addr().IsUnspecified() {
		return zero, errRoute
	}
	return identity{st.CurrentTailnet.MagicDNSSuffix, st.Self.ID, st.Self.PublicKey, found.ID, found.PublicKey, found.CurAddr}, nil
}

func cliGuard(bin string, self, peer netip.Addr) guard {
	return func(parent context.Context) (identity, error) {
		if !receiverPlatformAllowed(runtime.GOOS) {
			return identity{}, errPlatform
		}
		ctx, cancel := context.WithTimeout(parent, 900*time.Millisecond)
		defer cancel()
		cmd := exec.CommandContext(ctx, bin, "status", "--json")
		p, e := cmd.StdoutPipe()
		if e != nil {
			return identity{}, errRoute
		}
		if e = cmd.Start(); e != nil {
			return identity{}, errRoute
		}
		// Never log the full status. Cap even the local CLI data and drain no unbounded stream.
		const max = 4 << 20
		b, e := io.ReadAll(io.LimitReader(p, max+1))
		if e != nil || len(b) > max {
			cancel()
			_ = p.Close()
			_ = cmd.Wait()
			return identity{}, errRoute
		}
		if cmd.Wait() != nil {
			return identity{}, errRoute
		}
		var st status
		if json.Unmarshal(bytes.TrimSpace(b), &st) != nil {
			return identity{}, errRoute
		}
		return fromStatus(st, self, peer)
	}
}
