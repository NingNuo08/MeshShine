// SPDX-License-Identifier: BSD-3-Clause
package entryplan

import (
	"encoding/json"
	"fmt"
	"net/netip"
	"strings"
	"testing"
)

const profileJSON = `{"ID":"profile-a","NodeID":"node-a","LocalUserID":"S-1-5-21-1","ControlURL":"","UserProfile":{"ID":42},"NetworkProfile":{"DomainName":"fixture.example","MagicDNSName":"fixture.ts.net"}}`
const prefsJSON = `{"WantRunning":true,"LoggedOut":false,"ControlURL":"https://login.tailscale.com","ExitNodeID":"","ExitNodeIP":"","AdvertiseRoutes":null}`

func gate(state, version string) PassiveGate {
	return PassiveGate{Session: "watch-123", OwnerSID: "S-1-5-21-1", PolicyStamp: "policy-empty", Version: version, WatchState: state, At: now, Revision: 42,
		Alive: true, Ordinary: true, PermitWrite: true, LocalPolicyEmpty: true, DaemonPolicyEmpty: true, NoCompetitor: true}
}
func runningStatus(version, extra string) string {
	a := "nodekey:" + strings.Repeat("1", 64)
	x := "nodekey:" + strings.Repeat("2", 64)
	return fmt.Sprintf(`{"Version":%q,"BackendState":"Running","AuthURL":"","HaveNodeKey":true,
        "Self":{"ID":"node-a","PublicKey":%q,"UserID":42},
        "CurrentTailnet":{"Name":"fixture.example","MagicDNSSuffix":"fixture.ts.net","StableID":"tailnet-a"},
        "Peer":{%q:{"ID":"node-x","PublicKey":%q,"Online":true,"ExitNodeOption":true,"ExitNode":false,"InNetworkMap":true%s}}}`, version, a, x, x, extra)
}
func loginStatus(version string) string {
	return fmt.Sprintf(`{"Version":%q,"BackendState":"NeedsLogin","AuthURL":%q,"HaveNodeKey":true,"Self":null,"Peer":null}`, version, syntheticURL)
}
func TestVerifiedResponsesAcrossOfficialTags(t *testing.T) {
	for _, v := range []string{"1.104.6", "1.106.7"} {
		t.Run(v, func(t *testing.T) {
			raw := []byte(profileJSON)
			list := []byte("[" + profileJSON + "]")
			pf := []byte(prefsJSON)
			g := gate("NeedsLogin", v)
			o, e := ObserveLoginResponses(g, raw, list, pf, []byte(loginStatus(v+"-tfixture")), 7, now, syntheticURL, now)
			if e != nil {
				t.Fatal(e)
			}
			p, e := FreezeLogin(o, now)
			if e != nil || !p.Handoff(o, now, true, func(u string) bool { return u == syntheticURL }) {
				t.Fatal("existing authenticating profile handoff not possible")
			}
			g.WatchState = "Running"
			x, e := ObserveExitResponses(g, raw, list, pf, []byte(runningStatus(v+"-tfixture", "")), now)
			if e != nil || len(x.Peers) != 1 || x.Witness.Scope.NodeEpoch == "" || x.Witness.Scope.StableTailnetStamp == "" {
				t.Fatal("verified running response not accepted")
			}
			q, e := FreezeExit(x, SelectExit, x.Peers[0].Token, now)
			if e != nil {
				t.Fatal(e)
			}
			r, e := q.Request(x, now, true)
			if e != nil || string(r.Body) != `{"ExitNodeIDSet":true,"ExitNodeID":"node-x"}` {
				t.Fatal("wrong stable exit id")
			}
			// The literal zero netip.Addr emits exactly the required known blank.
			z, _ := json.Marshal(netip.Addr{})
			if string(z) != `""` {
				t.Fatal("fixture disagrees with official netip wire field")
			}
		})
	}
}
func TestRawProfileAndStateContradictions(t *testing.T) {
	raw := profileJSON
	list := "[" + raw + "]"
	pf := prefsJSON
	ver := "1.106.7"
	st := runningStatus(ver, "")
	cases := []struct{ name, profile, list, prefs, status string }{
		{"missing-current", "{}", list, pf, st},
		{"two-profiles", raw, "[" + raw + "," + raw + "]", pf, st},
		{"switched-owner", strings.ReplaceAll(raw, "S-1-5-21-1", "S-1-5-21-2"), list, pf, st},
		{"wrong-list", raw, "[" + strings.ReplaceAll(raw, "node-a", "node-b") + "]", pf, st},
		{"numeric-node", strings.ReplaceAll(raw, `"node-a"`, `123`), list, pf, st},
		{"default-url-not-present", strings.ReplaceAll(raw, `"ControlURL":"",`, ""), list, pf, st},
		{"custom-control", raw, list, strings.ReplaceAll(pf, "https://login.tailscale.com", "https://fixture.example"), st},
		{"missing-pref-flag", raw, list, strings.ReplaceAll(pf, `"LoggedOut":false,`, ""), st},
		{"policy-want-false", raw, list, strings.ReplaceAll(pf, `"WantRunning":true`, `"WantRunning":false`), st},
		{"bad-user", raw, list, pf, strings.ReplaceAll(st, `"UserID":42`, `"UserID":43`)},
		{"different-self-id", raw, list, pf, strings.ReplaceAll(st, `"node-a"`, `"other"`)},
		{"different-domain", raw, list, pf, strings.ReplaceAll(st, "fixture.example", "another.example")},
		{"no-tailnet-stable-id", raw, list, pf, strings.ReplaceAll(st, "tailnet-a", "")},
		{"wrong-watch-state", raw, list, pf, strings.ReplaceAll(st, "Running", "NeedsLogin")},
		{"new-version", raw, list, pf, strings.ReplaceAll(st, ver, "1.106.8")},
		{"unknown-peer-option", raw, list, pf, strings.ReplaceAll(st, `"ExitNodeOption":true,`, "")},
		{"unknown-peer-map", raw, list, pf, strings.ReplaceAll(st, `"InNetworkMap":true`, `"InNetworkMap":null`)},
		{"self-as-peer", raw, list, pf, strings.ReplaceAll(st, `"node-x"`, `"node-a"`)},
		{"unset-selection-inconsistent", raw, list, pf, strings.ReplaceAll(st, `"ExitNode":false`, `"ExitNode":true`)},
		{"missing-selected-status", raw, list, strings.ReplaceAll(pf, `"ExitNodeID":""`, `"ExitNodeID":"node-x"`), strings.ReplaceAll(st, `"ExitNode":false`, `"ExitNode":true`)},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if _, e := ObserveExitResponses(gate("Running", ver), []byte(tc.profile), []byte(tc.list), []byte(tc.prefs), []byte(tc.status), now); e == nil {
				t.Fatal("contradictory official response accepted")
			}
		})
	}
	for _, extra := range []string{`,"ShareeNode":true`, `,"AltSharerUserID":123`, `,"Expired":true`} {
		x, e := ObserveExitResponses(gate("Running", ver), []byte(raw), []byte(list), []byte(pf), []byte(runningStatus(ver, extra)), now)
		if e != nil {
			t.Fatal("other peer's disposition should be parsed")
		}
		if _, e := FreezeExit(x, SelectExit, x.Peers[0].Token, now); e == nil {
			t.Fatal("shared or expired peer permitted")
		}
	}
}
func TestRawLoginDoesNotGuessOrInitiate(t *testing.T) {
	raw := []byte(profileJSON)
	list := []byte("[" + profileJSON + "]")
	pf := []byte(prefsJSON)
	v := "1.104.6"
	st := loginStatus(v)
	for _, s := range []string{
		strings.ReplaceAll(st, syntheticURL, ""),
		strings.ReplaceAll(st, `"HaveNodeKey":true,`, ""),
		strings.ReplaceAll(st, `"HaveNodeKey":true`, `"HaveNodeKey":false`),
		strings.ReplaceAll(st, "NeedsLogin", "NoState"),
	} {
		if _, e := ObserveLoginResponses(gate("NeedsLogin", v), raw, list, pf, []byte(s), 7, now, syntheticURL, now); e == nil {
			t.Fatal("missing auth proof accepted")
		}
	}
}
