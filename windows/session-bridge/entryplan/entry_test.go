// SPDX-License-Identifier: BSD-3-Clause
package entryplan

import (
	"encoding/json"
	"fmt"
	"strings"
	"testing"
	"time"
)

var now = time.Unix(1800000000, 0)

func b(x bool) *bool { return &x }
func witness(state string) Witness {
	return Witness{Scope: Scope{Session: "watch-123", Profile: "profile-a", OwnerSID: "S-1-5-21-1", PolicyStamp: "policy-empty", ProfileNode: "node-a", AccountStamp: "account-stamp", TailnetStamp: "tailnet-stamp", NodeEpoch: "epoch-self", StableTailnetStamp: "stable-net"},
		Version: "1.106.7", State: state, At: now, Revision: 42, Alive: true, OrdinaryUser: true, PermitWrite: true,
		LocalPolicyEmpty: true, DaemonPolicyEmpty: true, SingleOwnedProfile: true, OfficialControl: true, NoCompetitor: true, IdentityVerified: true,
		WantRunning: b(true), LoggedOut: b(false)}
}

const syntheticURL = "https://login.tailscale.com/a/fixture-only-token"

func login(t *testing.T, w Witness) LoginObservation {
	t.Helper()
	o, e := ObserveExistingLogin(w, true, 7, now, syntheticURL, syntheticURL, now)
	if e != nil {
		t.Fatal("fixture unexpectedly denied")
	}
	return o
}
func TestExistingLoginNoMutationAndOneHandoff(t *testing.T) {
	for _, version := range []string{"1.104.6", "1.106.7"} {
		t.Run(version, func(t *testing.T) {
			w := witness("NeedsLogin")
			w.Version = version
			o := login(t, w)
			p, e := FreezeLogin(o, now)
			if e != nil {
				t.Fatal(e)
			}
			calls := 0
			launcher := func(u string) bool { calls++; return u == syntheticURL }
			if !p.Handoff(o, now, true, launcher) || p.Handoff(o, now, true, launcher) || calls != 1 {
				t.Fatal("not single explicitly verified browser handoff")
			}
			// Refusal or launcher failure cannot resurrect the permit.
			p, _ = FreezeLogin(o, now)
			if p.Handoff(o, now, false, launcher) || p.Handoff(o, now, true, launcher) {
				t.Fatal("refused handoff replay")
			}
			p, _ = FreezeLogin(o, now)
			if p.Handoff(o, now, true, func(string) bool { return false }) || p.Handoff(o, now, true, launcher) {
				t.Fatal("failed handoff replay")
			}
			if calls != 1 {
				t.Fatal("unexpected launcher call")
			}
			// Avoid leaking the capability in diagnostic formatting/JSON.
			js, _ := json.Marshal(o)
			jp, _ := json.Marshal(p)
			out := fmt.Sprintf("%#v %+v %v %s %s", o, o, p, js, jp)
			if strings.Contains(out, syntheticURL) || strings.Contains(out, "fixture-only-token") {
				t.Fatal("raw auth capability escaped")
			}
		})
	}
}
func TestLoginRequiresExistingEvidence(t *testing.T) {
	cases := map[string]func(*Witness){
		"no-state":                 func(w *Witness) { w.State = "NoState" },
		"starting":                 func(w *Witness) { w.State = "Starting" },
		"other-user":               func(w *Witness) { w.State = "InUseOtherUser" },
		"needs-device-auth":        func(w *Witness) { w.State = "NeedsMachineAuth" },
		"already-running":          func(w *Witness) { w.State = "Running" },
		"stopped":                  func(w *Witness) { w.State = "Stopped" },
		"logged-out":               func(w *Witness) { w.LoggedOut = b(true) },
		"want-stopped":             func(w *Witness) { w.WantRunning = b(false) },
		"unknown-logout":           func(w *Witness) { w.LoggedOut = nil },
		"unknown-want":             func(w *Witness) { w.WantRunning = nil },
		"missing-owner":            func(w *Witness) { w.Scope.OwnerSID = "" },
		"missing-profile-node":     func(w *Witness) { w.Scope.ProfileNode = "" },
		"no-identity":              func(w *Witness) { w.IdentityVerified = false },
		"missing-login":            func(w *Witness) { w.Scope.AccountStamp = "" },
		"missing-tailnet":          func(w *Witness) { w.Scope.TailnetStamp = "" },
		"elevated":                 func(w *Witness) { w.OrdinaryUser = false },
		"watch-lost":               func(w *Witness) { w.Alive = false },
		"competing-gui":            func(w *Witness) { w.NoCompetitor = false },
		"new-or-multiple-profiles": func(w *Witness) { w.SingleOwnedProfile = false },
		"custom-control":           func(w *Witness) { w.OfficialControl = false },
		"wr-permit-denied":         func(w *Witness) { w.PermitWrite = false },
		"local-mdm-unknown":        func(w *Witness) { w.LocalPolicyEmpty = false },
		"daemon-policy-unknown":    func(w *Witness) { w.DaemonPolicyEmpty = false },
		"unreviewed-version":       func(w *Witness) { w.Version = "1.106.8" },
		"stale":                    func(w *Witness) { w.At = now.Add(-3 * time.Second) },
		"future":                   func(w *Witness) { w.At = now.Add(time.Second) },
	}
	for name, f := range cases {
		t.Run(name, func(t *testing.T) {
			w := witness("NeedsLogin")
			f(&w)
			if _, e := ObserveExistingLogin(w, true, 7, now, syntheticURL, syntheticURL, now); e == nil {
				t.Fatal("unverified login allowed")
			}
		})
	}
	for _, tc := range []struct {
		name          string
		key           bool
		seq           uint64
		event         time.Time
		status, watch string
	}{
		{"no-node-key", false, 7, now, syntheticURL, syntheticURL},
		{"no-event", true, 0, now, syntheticURL, syntheticURL},
		{"future-event", true, 7, now.Add(time.Second), syntheticURL, syntheticURL},
		{"old-event", true, 7, now.Add(-31 * time.Second), syntheticURL, syntheticURL},
		{"missing-status", true, 7, now, "", syntheticURL},
		{"missing-watch", true, 7, now, syntheticURL, ""},
		{"mismatch", true, 7, now, syntheticURL, "https://login.tailscale.com/a/test-other"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			if _, e := ObserveExistingLogin(witness("NeedsLogin"), tc.key, tc.seq, tc.event, tc.status, tc.watch, now); e == nil {
				t.Fatal("unproven auth URL")
			}
		})
	}
}
func TestLoginURLNarrowAllowlist(t *testing.T) {
	good := []string{syntheticURL, "https://controlplane.tailscale.com/a/fixture"}
	for _, u := range good {
		if _, ok := canonicalAuthURL(u); !ok {
			t.Fatal("official fixture refused")
		}
	}
	bad := []string{
		"", "http://login.tailscale.com/a/fixture", "https://login.tailscale.com.evil/a/fixture",
		"https://sub.login.tailscale.com/a/fixture", "https://login.tailscale.com./a/fixture",
		"https://login.tailscale.com:443/a/fixture", "https://login.tailscale.com@other/a/fixture",
		"https://other@login.tailscale.com/a/fixture", "HTTPS://login.tailscale.com/a/fixture",
		"https://login.tailscale.com/a/../fixture", "https://login.tailscale.com/a/..",
		"https://login.tailscale.com/a/fixture#", "https://login.tailscale.com/a/fixture?",
		"https://login.tailscale.com/a/fixture?to=https://other", "https://login.tailscale.com/a/%66ixture",
		"https://login.tailscale.com/a/%2Ffixture", "https://login.tailscale.com/a/fixture/another",
		"https://login.tailscale.com/a/fixture\\other", "https://login.tailscale.com/a/",
		"https://login.tailscale.com/a/fixture\n", "https://login.tailscale.com/other/fixture",
		"https://login.tailscale.com/a/" + strings.Repeat("a", 2050),
	}
	for i, u := range bad {
		t.Run(fmt.Sprint(i), func(t *testing.T) {
			if _, ok := canonicalAuthURL(u); ok {
				t.Fatal("unsafe URL accepted")
			}
		})
	}
}
func TestLoginFreshConsentBound(t *testing.T) {
	mutations := map[string]func(*LoginObservation){
		"watch":          func(o *LoginObservation) { o.Witness.Scope.Session = "watch-other" },
		"profile":        func(o *LoginObservation) { o.Witness.Scope.Profile = "profile-other" },
		"identity":       func(o *LoginObservation) { o.Witness.Scope.ProfileNode = "node-other" },
		"account":        func(o *LoginObservation) { o.Witness.Scope.AccountStamp = "account-other" },
		"tailnet":        func(o *LoginObservation) { o.Witness.Scope.TailnetStamp = "tailnet-other" },
		"owner":          func(o *LoginObservation) { o.Witness.Scope.OwnerSID = "S-1-5-21-2" },
		"policy":         func(o *LoginObservation) { o.Witness.Scope.PolicyStamp = "policy-changed" },
		"fresh-revision": func(o *LoginObservation) { o.Witness.Revision++ },
		"sequence":       func(o *LoginObservation) { o.Sequence++ },
		"url":            func(o *LoginObservation) { o.status, _ = canonicalAuthURL("https://login.tailscale.com/a/other") },
		"inactive":       func(o *LoginObservation) { o.Witness.Alive = false },
		"state":          func(o *LoginObservation) { o.Witness.State = "Running" },
		"expired":        func(o *LoginObservation) { o.NoticeAt = now.Add(-31 * time.Second) },
	}
	for name, f := range mutations {
		t.Run(name, func(t *testing.T) {
			o := login(t, witness("NeedsLogin"))
			p, _ := FreezeLogin(o, now)
			f(&o)
			if p.Handoff(o, now, true, func(string) bool { t.Fatal("stale permit used"); return true }) {
				t.Fatal("changed login accepted")
			}
		})
	}
	o := login(t, witness("NeedsLogin"))
	p, _ := FreezeLogin(o, now)
	if p.Handoff(o, now.Add(31*time.Second), true, func(string) bool { t.Fatal("expired permit used"); return true }) {
		t.Fatal("expired accepted")
	}
}
func prefs(t *testing.T, id string) ExitPrefs {
	t.Helper()
	p, e := ParseExitPrefs([]byte(fmt.Sprintf(`{"ExitNodeID":%q,"ExitNodeIP":"","AdvertiseRoutes":null}`, id)))
	if e != nil {
		t.Fatal("fixture prefs denied")
	}
	return p
}
func exit(t *testing.T, selected string) ExitObservation {
	t.Helper()
	return ExitObservation{Witness: witness("Running"), Prefs: prefs(t, selected), SameSelf: true, CompleteStatus: true,
		Peers: []Peer{
			{StableID: "node-x", Token: "peer-x", KeyStamp: "epoch-x", InMap: b(true), Option: b(true), Online: b(true), Selected: b(selected == "node-x")},
			{StableID: "node-y", Token: "peer-y", KeyStamp: "epoch-y", InMap: b(true), Option: b(true), Online: b(true), Selected: b(selected == "node-y")},
		}}
}
func TestPrefsShapesAndUnresolved(t *testing.T) {
	valid := []string{
		`{"ExitNodeID":"","ExitNodeIP":"","AdvertiseRoutes":null}`,
		`{"ExitNodeID":"node-x","ExitNodeIP":"","AutoExitNode":"","AdvertiseRoutes":[]}`,
		`{"ExitNodeID":"node-x","ExitNodeIP":"","AdvertiseRoutes":["192.168.0.0/24"]}`,
	}
	for _, raw := range valid {
		if _, e := ParseExitPrefs([]byte(raw)); e != nil {
			t.Fatal("legitimate exact shape denied")
		}
	}
	invalid := []string{
		`{}`, `null`, `{"ExitNodeID":"","AdvertiseRoutes":null}`,
		`{"ExitNodeID":null,"ExitNodeIP":"","AdvertiseRoutes":null}`,
		`{"ExitNodeID":"","ExitNodeIP":null,"AdvertiseRoutes":null}`,
		`{"ExitNodeID":"auto:any","ExitNodeIP":"","AdvertiseRoutes":null}`,
		`{"ExitNodeID":"node-x","ExitNodeIP":"100.64.0.2","AdvertiseRoutes":null}`,
		`{"ExitNodeID":"","ExitNodeIP":"","AutoExitNode":"any","AdvertiseRoutes":null}`,
		`{"ExitNodeID":"","ExitNodeIP":"","AutoExitNode":null,"AdvertiseRoutes":null}`,
		`{"ExitNodeID":"","ExitNodeIP":""}`,
		`{"ExitNodeID":"","ExitNodeIP":"","AdvertiseRoutes":["0.0.0.0/0"]}`,
		`{"ExitNodeID":"","ExitNodeIP":"","AdvertiseRoutes":["::/0"]}`,
		`{"ExitNodeID":"","ExitNodeIP":"","AdvertiseRoutes":["192.168.0.1/24"]}`,
		`{"ExitNodeID":"","ExitNodeIP":"","AdvertiseRoutes":["bogus"]}`,
		`{"ExitNodeID":"","ExitNodeID":"node-x","ExitNodeIP":"","AdvertiseRoutes":null}`,
		`{"ExitNodeID":"","exitnodeid":"node-x","ExitNodeIP":"","AdvertiseRoutes":null}`,
		`{"ExitNodeID":"","ExitNodeIP":"","AdvertiseRoutes":[]} []`,
	}
	for i, raw := range invalid {
		t.Run(fmt.Sprint(i), func(t *testing.T) {
			if _, e := ParseExitPrefs([]byte(raw)); e == nil {
				t.Fatal("unknown/conflicting exit accepted")
			}
		})
	}
}
func TestExitRequestStrictSingleMaskAndReadback(t *testing.T) {
	for _, tc := range []struct{ old, token, target string }{{"", "peer-x", "node-x"}, {"node-x", "peer-y", "node-y"}, {"node-x", "", ""}} {
		t.Run(tc.old+"-to-"+tc.target, func(t *testing.T) {
			o := exit(t, tc.old)
			action, token := SelectExit, tc.token
			if tc.target == "" {
				action, token = ClearExit, "peer-x"
			}
			p, e := FreezeExit(o, action, token, now)
			if e != nil {
				t.Fatal(e)
			}
			q, e := p.Request(o, now, true)
			if e != nil {
				t.Fatal(e)
			}
			var m map[string]any
			if q.Method != "PATCH" || q.Path != "/localapi/v0/prefs" || json.Unmarshal(q.Body, &m) != nil || len(m) != 2 || m["ExitNodeIDSet"] != true || m["ExitNodeID"] != tc.target {
				t.Fatal("unexpected mutation shape")
			}
			if _, e := p.Request(o, now, true); e == nil {
				t.Fatal("replayed request")
			}
			r := exit(t, tc.target)
			r.Witness.Revision++
			if p.Observed(r, now, false) || !p.Observed(r, now, true) {
				t.Fatal("ack and observed preference semantics incorrect")
			}
			r.Witness.Scope.Profile = "different"
			if p.Observed(r, now, true) {
				t.Fatal("different scope readback accepted")
			}
		})
	}
}
func TestExitRefuseUnsafeOrChangedEvidence(t *testing.T) {
	cases := map[string]func(*ExitObservation){
		"not-running":        func(o *ExitObservation) { o.Witness.State = "Stopped" },
		"unknown-prefs":      func(o *ExitObservation) { o.Prefs.valid = false },
		"unknown-self":       func(o *ExitObservation) { o.SameSelf = false },
		"incomplete-status":  func(o *ExitObservation) { o.CompleteStatus = false },
		"unknown-policy":     func(o *ExitObservation) { o.Witness.DaemonPolicyEmpty = false },
		"self":               func(o *ExitObservation) { o.Peers[1].Self = true },
		"shared":             func(o *ExitObservation) { o.Peers[1].Shared = true },
		"hidden":             func(o *ExitObservation) { o.Peers[1].Hidden = true },
		"expired":            func(o *ExitObservation) { o.Peers[1].Expired = true },
		"offline":            func(o *ExitObservation) { o.Peers[1].Online = b(false) },
		"unknown-online":     func(o *ExitObservation) { o.Peers[1].Online = nil },
		"not-approved":       func(o *ExitObservation) { o.Peers[1].Option = b(false) },
		"unknown-option":     func(o *ExitObservation) { o.Peers[1].Option = nil },
		"not-in-map":         func(o *ExitObservation) { o.Peers[1].InMap = b(false) },
		"unknown-in-map":     func(o *ExitObservation) { o.Peers[1].InMap = nil },
		"missing-id":         func(o *ExitObservation) { o.Peers[1].StableID = "" },
		"duplicate-id":       func(o *ExitObservation) { o.Peers[1].StableID = o.Peers[0].StableID },
		"duplicate-token":    func(o *ExitObservation) { o.Peers[1].Token = o.Peers[0].Token },
		"no-key-epoch":       func(o *ExitObservation) { o.Peers[1].KeyStamp = "" },
		"unknown-selected":   func(o *ExitObservation) { o.Peers[1].Selected = nil },
		"dual-selected":      func(o *ExitObservation) { o.Peers[1].Selected = b(true) },
		"selected-disagrees": func(o *ExitObservation) { o.Peers[0].Selected = b(false) },
		"current-vanished":   func(o *ExitObservation) { o.Peers = o.Peers[1:] },
	}
	for name, f := range cases {
		t.Run(name, func(t *testing.T) {
			o := exit(t, "node-x")
			f(&o)
			if _, e := FreezeExit(o, SelectExit, "peer-y", now); e == nil {
				t.Fatal("unsafe operation permitted")
			}
		})
	}
	changes := map[string]func(*ExitObservation){
		"scope":      func(o *ExitObservation) { o.Witness.Scope.Profile = "different" },
		"revision":   func(o *ExitObservation) { o.Witness.Revision++ },
		"target-id":  func(o *ExitObservation) { o.Peers[1].StableID = "other" },
		"target-key": func(o *ExitObservation) { o.Peers[1].KeyStamp = "other" },
		"preference-updated": func(o *ExitObservation) {
			o.Prefs.ID = "node-y"
			o.Peers[0].Selected = b(false)
			o.Peers[1].Selected = b(true)
		},
	}
	for name, f := range changes {
		t.Run(name, func(t *testing.T) {
			o := exit(t, "node-x")
			p, _ := FreezeExit(o, SelectExit, "peer-y", now)
			f(&o)
			if _, e := p.Request(o, now, true); e == nil {
				t.Fatal("stale operation permitted")
			}
			if p.Observed(exit(t, "node-y"), now, true) {
				t.Fatal("unissued request confirmed")
			}
		})
	}
	o := exit(t, "node-x")
	if _, e := FreezeExit(o, SelectExit, "peer-x", now); e == nil {
		t.Fatal("same exit not a change")
	}
	if _, e := FreezeExit(exit(t, ""), ClearExit, "", now); e == nil {
		t.Fatal("no-op clear permitted")
	}
	p, _ := FreezeExit(o, SelectExit, "peer-y", now)
	if _, e := p.Request(o, now, false); e == nil {
		t.Fatal("unconfirmed request")
	}
	if _, e := p.Request(o, now, true); e == nil {
		t.Fatal("refusal replayed")
	}
}

func TestClearNeedsExplicitActionAndSelectedToken(t *testing.T) {
	o := exit(t, "node-x")
	for _, act := range []ExitAction{SelectExit, ClearExit, ""} {
		if _, e := FreezeExit(o, act, "", now); e == nil {
			t.Fatal("empty token accepted")
		}
	}
	if _, e := FreezeExit(o, ClearExit, "peer-y", now); e == nil {
		t.Fatal("clear wrong target")
	}
	o.Peers[0].Online = b(false)
	p, e := FreezeExit(o, ClearExit, "peer-x", now)
	if e != nil {
		t.Fatal("known selected offline exit should clear explicitly")
	}
	if _, e = p.Request(o, now, true); e != nil {
		t.Fatal(e)
	}
	p, _ = FreezeExit(o, ClearExit, "peer-x", now)
	o.Peers[0].KeyStamp = "changed"
	if _, e = p.Request(o, now, true); e == nil {
		t.Fatal("changed selected key accepted")
	}
}
