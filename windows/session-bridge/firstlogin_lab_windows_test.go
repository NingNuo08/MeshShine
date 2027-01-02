// SPDX-License-Identifier: BSD-3-Clause
//go:build windows && amd64

package main

import (
	"bytes"
	"encoding/json"
	"net/netip"
	"strings"
	"testing"
	"time"

	"tailscale.com/health"
	"tailscale.com/ipn"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/tailcfg"
	"tailscale.com/types/key"
	"tailscale.com/util/syspolicy/setting"
)

func TestFirstLoginNoAuthorityInExperiment(t *testing.T) {
	for i := 0; i < 2; i++ {
		url, result := firstLoginLab(t.Context(), firstLoginConsent{true, true, true})
		if url != "" || result != "first-login-held" || firstLoginUsed.Load() {
			t.Fatal("experiment must refuse before any provider or request")
		}
	}
}

// Construct the actual upstream Status wire type and allocation path. No
// hostinfo.Hostname call, daemon, network or real identifiers are used.
func labFixtureStatus(state ipn.State) *ipnstate.Status {
	sb := &ipnstate.StatusBuilder{WantPeers: true}
	sb.MutateStatus(func(s *ipnstate.Status) {
		s.Version = "1.106.7-tfixture"
		s.BackendState = state.String()
		s.TUN = true
	})
	// magicsock.UpdateStatus allocates even an empty Addrs slice.
	sb.MutateSelfStatus(func(ss *ipnstate.PeerStatus) { ss.Addrs = make([]string, 0) })
	// LocalBackend.updateStatusLocked fills these fields without a netmap.
	sb.MutateSelfStatus(func(ss *ipnstate.PeerStatus) {
		ss.OS = "windows"
		ss.Online = false
		ss.HostName = "fixture-host"
	})
	return sb.Status()
}

func labFixtureNotify(state ipn.State, status *ipnstate.Status) *ipn.Notify {
	p := labInitialPrefs().View()
	return &ipn.Notify{
		Version: "1.106.7-tfixture", SessionID: "fixture-session", State: &state,
		Prefs: &p, Health: &health.State{}, Policy: setting.NewSnapshot(nil),
		InitialStatus: status,
	}
}

func labTestJSON(t *testing.T, x any) []byte {
	t.Helper()
	b, e := json.Marshal(x)
	if e != nil {
		t.Fatal("fixture encoding failed")
	}
	return b
}

func labTestWatch(raw []byte, initial bool) bool {
	var f labFrame
	w := labWatch{view: labView{alive: true}}
	return labDecodeFrame(raw, &f) && w.apply(f, initial)
}

func TestLabOfficialEmptySelfWire(t *testing.T) {
	for _, state := range []ipn.State{ipn.NoState, ipn.NeedsLogin} {
		t.Run(state.String(), func(t *testing.T) {
			s := labFixtureStatus(state)
			raw := labTestJSON(t, s)
			if !labDecodeEmptyStatus(raw, state, "") {
				t.Fatal("official zero-network Self rejected")
			}
			if !labTestWatch(labTestJSON(t, labFixtureNotify(state, s)), true) {
				t.Fatal("official Notify rejected")
			}
			// GET uses JSON indentation and Watch's encoding is compact.
			var indented bytes.Buffer
			if json.Indent(&indented, raw, "", "\t") != nil || !labDecodeEmptyStatus(indented.Bytes(), state, "") {
				t.Fatal("indented official GET rejected")
			}
			s.Self.HostName = "" // the upstream hostname lookup can fail
			s.Self.Addrs = nil
			if !labDecodeEmptyStatus(labTestJSON(t, s), state, "") {
				t.Fatal("empty local display name rejected")
			}
		})
	}
}

func TestLabRejectExistingOrUnknownSelf(t *testing.T) {
	for _, tc := range []struct {
		name   string
		mutate func(*ipnstate.Status)
	}{
		{"nil-self", func(s *ipnstate.Status) { s.Self = nil }},
		{"zero-self", func(s *ipnstate.Status) { s.Self = &ipnstate.PeerStatus{} }},
		{"different-os", func(s *ipnstate.Status) { s.Self.OS = "linux" }},
		{"online-poll", func(s *ipnstate.Status) { s.Self.Online = true }},
		{"oversize-host", func(s *ipnstate.Status) { s.Self.HostName = strings.Repeat("x", 256) }},
		{"control-in-host", func(s *ipnstate.Status) { s.Self.HostName = "fixture\nname" }},
		{"id", func(s *ipnstate.Status) { s.Self.ID = tailcfg.StableNodeID("fixture-id") }},
		{"node-id", func(s *ipnstate.Status) { s.Self.NodeID = 1 }},
		{"public-key", func(s *ipnstate.Status) { s.Self.PublicKey = key.NewNode().Public() }},
		{"dns-name", func(s *ipnstate.Status) { s.Self.DNSName = "fixture.invalid." }},
		{"user-id", func(s *ipnstate.Status) { s.Self.UserID = 1 }},
		{"alt-sharer", func(s *ipnstate.Status) { s.Self.AltSharerUserID = 1 }},
		{"tailscale-ip", func(s *ipnstate.Status) { s.Self.TailscaleIPs = []netip.Addr{netip.MustParseAddr("192.0.2.1")} }},
		{"magicsock-address", func(s *ipnstate.Status) { s.Self.Addrs = []string{"192.0.2.1:1"} }},
		{"current-addr", func(s *ipnstate.Status) { s.Self.CurAddr = "192.0.2.1:1" }},
		{"relay", func(s *ipnstate.Status) { s.Self.Relay = "fixture" }},
		{"peer-relay", func(s *ipnstate.Status) { s.Self.PeerRelay = "fixture" }},
		{"rx-counter", func(s *ipnstate.Status) { s.Self.RxBytes = 1 }},
		{"created-time", func(s *ipnstate.Status) { s.Self.Created = time.Unix(1, 0) }},
		{"active", func(s *ipnstate.Status) { s.Self.Active = true }},
		{"exit-node", func(s *ipnstate.Status) { s.Self.ExitNode = true }},
		{"peer-api", func(s *ipnstate.Status) { s.Self.PeerAPIURL = []string{"http://fixture.invalid"} }},
		{"ssh-host-key", func(s *ipnstate.Status) { s.Self.SSH_HostKeys = []string{"fixture-key"} }},
		{"in-map", func(s *ipnstate.Status) { s.Self.InNetworkMap = true }},
		{"in-engine", func(s *ipnstate.Status) { s.Self.InEngine = true }},
		{"in-magicsock", func(s *ipnstate.Status) { s.Self.InMagicSock = true }},
		{"expired", func(s *ipnstate.Status) { s.Self.Expired = true }},
		{"key-expiry", func(s *ipnstate.Status) { s.Self.KeyExpiry = new(time.Time) }},
		{"have-node-key", func(s *ipnstate.Status) { s.HaveNodeKey = true }},
		{"tailnet", func(s *ipnstate.Status) { s.CurrentTailnet = &ipnstate.TailnetStatus{} }},
		{"status-address", func(s *ipnstate.Status) { s.TailscaleIPs = []netip.Addr{netip.MustParseAddr("192.0.2.1")} }},
		{"user-map", func(s *ipnstate.Status) { s.User = map[tailcfg.UserID]tailcfg.UserProfile{1: {}} }},
		{"cert-domains", func(s *ipnstate.Status) { s.CertDomains = []string{"fixture.invalid"} }},
		{"extra-records", func(s *ipnstate.Status) { s.ExtraRecords = []tailcfg.DNSRecord{{}} }},
		{"health-warning", func(s *ipnstate.Status) { s.Health = []string{"fixture-warning"} }},
		{"auth-url", func(s *ipnstate.Status) { s.AuthURL = "https://fixture.invalid" }},
		{"unexpected-state", func(s *ipnstate.Status) { s.BackendState = ipn.Running.String() }},
		{"unsupported-version", func(s *ipnstate.Status) { s.Version = "1.108.0" }},
	} {
		t.Run(tc.name, func(t *testing.T) {
			s := labFixtureStatus(ipn.NeedsLogin)
			tc.mutate(s)
			if labDecodeEmptyStatus(labTestJSON(t, s), ipn.NeedsLogin, "") {
				t.Fatal("non-empty evidence accepted")
			}
			if labTestWatch(labTestJSON(t, labFixtureNotify(ipn.NeedsLogin, s)), true) {
				t.Fatal("non-empty watch accepted")
			}
		})
	}
}

func TestLabRejectAmbiguousSelfWire(t *testing.T) {
	s := labFixtureStatus(ipn.NoState)
	raw := labTestJSON(t, s)
	frame := labTestJSON(t, labFixtureNotify(ipn.NoState, s))
	// Modify the actual emitted JSON rather than an invented wire struct.
	for _, tc := range []struct{ name, old, replacement string }{
		{"unknown-self-field", `"Self":{`, `"Self":{"FutureIdentity":null,`},
		{"duplicate-self-id", `"ID":""`, `"ID":"fixture-old","ID":""`},
		{"casefold-duplicate-self-id", `"ID":""`, `"id":"fixture-old","ID":""`},
		{"missing-self-id", `"ID":"",`, ``},
		{"identity-null", `"ID":""`, `"ID":null`},
		{"unknown-top-field", `"BackendState":`, `"FutureState":null,"BackendState":`},
		{"duplicate-self", `"Self":{`, `"Self":{"ID":"fixture-old"},"Self":{`},
		{"missing-status-auth-url", `"AuthURL":"",`, ``},
	} {
		t.Run(tc.name, func(t *testing.T) {
			for _, v := range [][]byte{raw, frame} {
				if !bytes.Contains(v, []byte(tc.old)) {
					t.Fatal("fixture field missing")
				}
			}
			got := bytes.Replace(raw, []byte(tc.old), []byte(tc.replacement), 1)
			if labDecodeEmptyStatus(got, ipn.NoState, "") {
				t.Fatal("ambiguous status accepted")
			}
			got = bytes.Replace(frame, []byte(tc.old), []byte(tc.replacement), 1)
			if labTestWatch(got, true) {
				t.Fatal("ambiguous watch accepted")
			}
		})
	}
	for _, bad := range [][]byte{nil, []byte("null"), []byte("{}"), append(append([]byte(nil), raw...), []byte("{}")...),
		bytes.Replace(raw, []byte(`"BackendState":`), []byte(`"FutureState":null,"BackendState":`), 1),
		bytes.Replace(raw, []byte(`"OS":"windows"`), []byte(`"os":"windows"`), 1)} {
		if labDecodeEmptyStatus(bad, ipn.NoState, "") {
			t.Fatal("incomplete or invalid status accepted")
		}
	}
	// The official initial status appears once only. Replayed initial frame
	// and stale Identity changes must not become a new watch baseline.
	w := labWatch{view: labView{alive: true}}
	var f labFrame
	if !labDecodeFrame(frame, &f) || !w.apply(f, true) {
		t.Fatal("initial status rejected")
	}
	if w.apply(f, false) {
		t.Fatal("non-initial status accepted")
	}
	for _, alias := range []string{
		`"InitialStatus":null,"InitialStatus":{`,
		`"initialstatus":null,"InitialStatus":{`,
		`"Initialſtatus":null,"InitialStatus":{`,
		`"initialstatus":{`,
		`"Initialſtatus":{`,
	} {
		if labDecodeFrame(bytes.Replace(frame, []byte(`"InitialStatus":{`), []byte(alias), 1), &f) {
			t.Fatal("ambiguous or noncanonical watch envelope accepted")
		}
	}
	// Invalid Unicode escape would be normalized by encoding/json to a
	// replacement character; this is not an official hostname witness.
	if labDecodeEmptyStatus(bytes.Replace(raw, []byte(`"HostName":"fixture-host"`), []byte(`"HostName":"\ud800"`), 1), ipn.NoState, "") {
		t.Fatal("invalid hostname wire accepted")
	}
}
