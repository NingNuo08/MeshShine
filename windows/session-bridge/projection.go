// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"math"
	"net/netip"
	"strings"
)

const maxStatus = 4 << 20
const maxEvent = 1 << 20
const maxCommand = 2048
const maxPeers = 2000

var errContract = errors.New("unsupported or invalid daemon response")
var tail4 = netip.MustParsePrefix("100.64.0.0/10")
var tail6 = netip.MustParsePrefix("fd7a:115c:a1e0::/48")

// This adapter is explicitly limited to the daemon ABI versions whose source
// contract we inspected. Future upgrades must be verified before enabling them.
func supportedVersion(s string) string {
	if len(s) > 100 || strings.TrimSpace(s) != s {
		return ""
	}
	base, _, _ := strings.Cut(s, "-")
	switch base {
	case "1.104.6", "1.106.7":
		for _, r := range s {
			if !(r >= '0' && r <= '9' || r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r == '.' || r == '-') {
				return ""
			}
		}
		return base
	default:
		return ""
	}
}

func tailAddress(s string) (netip.Addr, bool) {
	a, err := netip.ParseAddr(s)
	return a, err == nil && a.Zone() == "" && !a.Is4In6() && (tail4.Contains(a) || tail6.Contains(a))
}

func digest(s string) string {
	b := sha256.Sum256([]byte(s))
	return hex.EncodeToString(b[:])
}

type inputPeer struct {
	ID, HostName, DNSName, OS, PublicKey, CurAddr, PeerRelay, Relay string
	UserID                                                          uint64
	TailscaleIPs                                                    []string
	Online, Active                                                  *bool
	RxBytes, TxBytes                                                *int64
	ExitNode, ExitNodeOption, InNetworkMap                          *bool
	ShareeNode, Expired                                             bool
	AltSharerUserID                                                 uint64
}

type tailnet struct {
	StableID, Name, MagicDNSSuffix string
}

type inputStatus struct {
	BackendState   string
	Version        string
	CurrentTailnet *tailnet
	Self           *inputPeer
	Peer           map[string]*inputPeer
	Health         []json.RawMessage
}

// Only these explicit fields can leave the child process. Keep stable
// node/tailnet identifiers in memory so the app's existing DPAPI scopes still
// work. Hash raw node keys locally and never transfer real underlay endpoints,
// AuthURL, preferences, profiles, health text or the raw JSON.
type outputPeer struct {
	ID, HostName, DNSName, OS, PublicKey, CurAddr, PeerRelay, Relay string
	UserID                                                          uint64
	TailscaleIPs                                                    []string
	Online, Active                                                  *bool
	RxBytes, TxBytes                                                *int64
	ExitNode                                                        bool
	ExitOption                                                      bool   `json:",omitempty"`
	ExitToken                                                       string `json:",omitempty"`
}
type outputStatus struct {
	BackendState   string
	Version        string
	LoginStamp     string `json:",omitempty"`
	ExitVisible    bool   `json:",omitempty"`
	CurrentTailnet *tailnet
	Self           *outputPeer
	Peer           map[string]*outputPeer
	Health         []string
}

func validState(s string) bool {
	switch s {
	case "NoState", "InUseOtherUser", "NeedsLogin", "NeedsMachineAuth", "Stopped", "Starting", "Running":
		return true
	}
	return false
}

func mark(s string) string {
	if s != "" {
		return "observed"
	}
	return ""
}
func bounded(s string, max int) string {
	if len(s) > max {
		return ""
	}
	return s
}
func viewPeer(p *inputPeer, showExit bool) *outputPeer {
	if p == nil || p.ID == "" || len(p.ID) > 512 || p.ShareeNode {
		return nil
	}
	ips := make([]string, 0, 2)
	for _, ip := range p.TailscaleIPs {
		if a, ok := tailAddress(ip); ok && len(ips) < 8 {
			ips = append(ips, a.String())
		}
	}
	var epoch string
	if p.PublicKey != "" && len(p.PublicKey) <= 512 {
		epoch = digest(p.PublicKey)
	}
	rx, tx := p.RxBytes, p.TxBytes
	if rx != nil && *rx < 0 {
		rx = nil
	}
	if tx != nil && *tx < 0 {
		tx = nil
	}
	online := p.Online
	if p.Expired {
		b := false
		online = &b
	}
	return &outputPeer{
		ID: p.ID, HostName: bounded(p.HostName, 1024), DNSName: bounded(p.DNSName, 1024), OS: bounded(p.OS, 64),
		PublicKey: epoch, UserID: p.UserID, TailscaleIPs: ips, Online: online, Active: p.Active,
		CurAddr: mark(p.CurAddr), PeerRelay: mark(p.PeerRelay), Relay: mark(p.Relay),
		RxBytes: rx, TxBytes: tx, ExitNode: showExit && p.ExitNode != nil && *p.ExitNode,
	}
}

func project(body []byte, expected string, showExit bool) (*outputStatus, error) {
	if len(body) > maxStatus {
		return nil, errContract
	}
	var in inputStatus
	if err := json.Unmarshal(body, &in); err != nil || !validState(in.BackendState) || supportedVersion(in.Version) != expected {
		return nil, errContract
	}
	out := &outputStatus{BackendState: in.BackendState, Version: in.Version}
	// Do not carry data across non-running, login or other-user states.
	if in.BackendState != "Running" {
		return out, nil
	}
	if len(in.Peer) > maxPeers || in.Self == nil || in.Self.Expired || in.CurrentTailnet == nil {
		return nil, errContract
	}
	if len(in.CurrentTailnet.StableID) > 512 || len(in.CurrentTailnet.Name) > 512 || len(in.CurrentTailnet.MagicDNSSuffix) > 512 {
		return nil, errContract
	}
	out.ExitVisible = showExit
	out.CurrentTailnet = in.CurrentTailnet
	out.Self = viewPeer(in.Self, showExit)
	if out.Self == nil || out.Self.UserID == 0 {
		return nil, errContract
	}
	out.Peer = make(map[string]*outputPeer, len(in.Peer))
	ids := map[string]bool{out.Self.ID: true}
	for k, p := range in.Peer {
		v := viewPeer(p, showExit)
		if v == nil {
			continue
		}
		if len(k) == 0 || len(k) > 512 || ids[v.ID] {
			return nil, errContract
		}
		ids[v.ID] = true
		v.UserID = 0 // not needed for remote devices.
		// Present only an opaque choice associated with the actually rendered
		// peer. This is a hint, not permission; Prepare re-reads complete
		// official profiles, policy, prefs, status and eligibility.
		if showExit && p.PublicKey == k && officialPeerKey(k) && p.AltSharerUserID == 0 &&
			p.InNetworkMap != nil && *p.InNetworkMap && p.ExitNode != nil {
			v.ExitOption = !p.Expired && p.Online != nil && *p.Online &&
				p.ExitNodeOption != nil && *p.ExitNodeOption
			if v.ExitNode || v.ExitOption {
				v.ExitToken = digest(k)
			}
		}
		out.Peer[digest(k)] = v
	}
	if len(in.Health) > 0 {
		out.Health = []string{"warning"}
	}
	return out, nil
}

func eligiblePeer(s *outputStatus, address string) bool {
	a, ok := tailAddress(address)
	if !ok || s == nil || s.BackendState != "Running" || s.Self == nil {
		return false
	}
	for _, ip := range s.Self.TailscaleIPs {
		if ip == a.String() {
			return false
		}
	}
	count := 0
	for _, p := range s.Peer {
		if p.Online == nil || !*p.Online || p.ID == s.Self.ID {
			continue
		}
		for _, ip := range p.TailscaleIPs {
			if ip == a.String() {
				count++
				break
			}
		}
	}
	return count == 1
}

func pingLatency(body []byte, address string) (float64, bool) {
	var p struct {
		IP, NodeIP, Err string
		LatencySeconds  *float64
	}
	if len(body) > 16<<10 || json.Unmarshal(body, &p) != nil || p.Err != "" || p.LatencySeconds == nil {
		return 0, false
	}
	a, ok := tailAddress(address)
	dst, dok := tailAddress(p.IP)
	node, nok := tailAddress(p.NodeIP)
	v := *p.LatencySeconds
	if !ok || !dok || !nok || a != dst || a != node || math.IsNaN(v) || math.IsInf(v, 0) || v < 0 || v > 3.5 {
		return 0, false
	}
	return v * 1000, true
}

func officialPeerKey(k string) bool {
	if !strings.HasPrefix(k, "nodekey:") || len(k) != 72 {
		return false
	}
	return validControlToken(k[8:]) && k[8:] != strings.Repeat("0", 64)
}
