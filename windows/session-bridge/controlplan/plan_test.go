// SPDX-License-Identifier: BSD-3-Clause
package controlplan

import (
	"encoding/json"
	"errors"
	"reflect"
	"testing"
	"time"
)

func b(v bool) *bool { return &v }

var now = time.Unix(1800000000, 0)

func fixture() Context {
	return Context{Version: "1.106.7", Session: "session-test", Profile: "profile-a", Owner: "owner-test",
		PolicyStamp: "policy-test", Revision: 10, At: now, Alive: true, OrdinaryUser: true, WriteVerified: true,
		PolicyKnown: true, Unmanaged: true, NoCompetingGUI: true, OneOwnedProfile: true, OfficialControl: true,
		State: "Running", WantRunning: b(true), LoggedOut: b(false), ExitSelectionKnown: true, ExitSelected: true,
		Peers: []Peer{{Token: "peer-test", StableID: "node-test", ExitOption: true, Online: b(true)}}}
}
func confirm(t *testing.T, c Context, a Action, token string) Intent {
	t.Helper()
	i, err := Freeze(a, token, c, now)
	if err != nil {
		t.Fatal(err)
	}
	i.Confirmed = true
	return i
}
func body(t *testing.T, q Request) map[string]any {
	t.Helper()
	if q.Method != "PATCH" || q.Path != "/localapi/v0/prefs" {
		t.Fatal("not narrow preference request")
	}
	var m map[string]any
	if err := json.Unmarshal(q.Body, &m); err != nil {
		t.Fatal(err)
	}
	return m
}
func TestMinimalActionPayloads(t *testing.T) {
	c := fixture()
	for _, a := range []Action{Connect, Disconnect, SelectExit, ClearExit, Login} {
		t.Run(string(a), func(t *testing.T) {
			c := c
			var token string
			switch a {
			case Connect:
				c.State = "Stopped"
				c.WantRunning = b(false)
			case Login:
				c.State = "NeedsLogin"
				c.LoggedOut = b(true)
			case SelectExit:
				token = "peer-test"
			}
			i := confirm(t, c, a, token)
			q, err := Prepare(i, c, now)
			if err != nil {
				t.Fatal(err)
			}
			switch a {
			case Login:
				if q.Method != "POST" || q.Path != "/localapi/v0/login-interactive" || len(q.Body) != 0 {
					t.Fatal("login request includes unrelated settings")
				}
			case Connect, Disconnect:
				want := map[string]any{"WantRunningSet": true, "WantRunning": a == Connect}
				if !reflect.DeepEqual(body(t, q), want) {
					t.Fatal("wrong masked preference")
				}
			case SelectExit, ClearExit:
				id := ""
				if a == SelectExit {
					id = "node-test"
				}
				want := map[string]any{"ExitNodeIDSet": true, "ExitNodeID": id, "ExitNodeIPSet": true, "ExitNodeIP": "", "AutoExitNodeSet": true, "AutoExitNode": ""}
				if !reflect.DeepEqual(body(t, q), want) {
					t.Fatal("wrong exit-only preference")
				}
			}
		})
	}
}
func TestRefuseUnverifiedOrManagedContext(t *testing.T) {
	c := fixture()
	i := confirm(t, c, Disconnect, "")
	mutations := map[string]func(*Context){
		"old-daemon":        func(c *Context) { c.Version = "1.104.6" },
		"future-daemon":     func(c *Context) { c.Version = "1.106.8" },
		"dead":              func(c *Context) { c.Alive = false },
		"elevated":          func(c *Context) { c.OrdinaryUser = false },
		"write-denied":      func(c *Context) { c.WriteVerified = false },
		"policy-error":      func(c *Context) { c.PolicyKnown = false },
		"managed":           func(c *Context) { c.Unmanaged = false },
		"competing-gui":     func(c *Context) { c.NoCompetingGUI = false },
		"multiple-profiles": func(c *Context) { c.OneOwnedProfile = false },
		"custom-control":    func(c *Context) { c.OfficialControl = false },
		"empty-owner":       func(c *Context) { c.Owner = "" },
		"empty-profile":     func(c *Context) { c.Profile = "" },
		"unknown-want":      func(c *Context) { c.WantRunning = nil },
		"unknown-auth":      func(c *Context) { c.LoggedOut = nil },
		"old-context":       func(c *Context) { c.At = now.Add(-3 * time.Second) },
		"future-context":    func(c *Context) { c.At = now.Add(time.Second) },
	}
	for name, mutate := range mutations {
		t.Run(name, func(t *testing.T) {
			x := fixture()
			mutate(&x)
			q, err := Prepare(i, x, now)
			if !errors.Is(err, ErrUnverified) || q.Method != "" || len(q.Body) != 0 {
				t.Fatal("unexpected plan")
			}
			if _, err := Freeze(Disconnect, "", x, now); !errors.Is(err, ErrUnverified) {
				t.Fatal("unsafe confirmation offered")
			}
		})
	}
}
func TestExplicitConfirmationAndGenerations(t *testing.T) {
	c := fixture()
	i := confirm(t, c, Disconnect, "")
	mutations := map[string]func(*Context, *Intent){
		"not-confirmed":          func(c *Context, i *Intent) { i.Confirmed = false },
		"different-watch":        func(c *Context, i *Intent) { c.Session = "session-other" },
		"different-profile":      func(c *Context, i *Intent) { c.Profile = "profile-b" },
		"different-windows-user": func(c *Context, i *Intent) { c.Owner = "other" },
		"policy-changed":         func(c *Context, i *Intent) { c.PolicyStamp = "new-policy" },
		"fresh-state-revision":   func(c *Context, i *Intent) { c.Revision++ },
		"expired-confirmation":   func(c *Context, i *Intent) { i.At = now.Add(-31 * time.Second) },
	}
	for name, mutate := range mutations {
		t.Run(name, func(t *testing.T) {
			c, i := c, i
			mutate(&c, &i)
			q, err := Prepare(i, c, now)
			if !errors.Is(err, ErrStale) || q.Method != "" {
				t.Fatal("stale control permitted")
			}
		})
	}
}
func TestStateAndExitRejections(t *testing.T) {
	for _, state := range []string{"NoState", "NeedsMachineAuth", "InUseOtherUser", "Starting", "Running", "Stopped"} {
		c := fixture()
		c.State = state
		i := confirm(t, c, Login, "")
		if _, err := Prepare(i, c, now); !errors.Is(err, ErrDenied) {
			t.Fatal("unsafe login allowed")
		}
	}
	c := fixture()
	c.State = "Stopped"
	c.WantRunning = b(false)
	c.LoggedOut = b(true)
	if _, err := Prepare(confirm(t, c, Connect, ""), c, now); !errors.Is(err, ErrDenied) {
		t.Fatal("connect implicitly logs in")
	}
	cases := map[string]func(*Peer){
		"self":           func(p *Peer) { p.IsSelf = true },
		"hidden":         func(p *Peer) { p.Hidden = true },
		"shared":         func(p *Peer) { p.Shared = true },
		"expired":        func(p *Peer) { p.Expired = true },
		"not-exit":       func(p *Peer) { p.ExitOption = false },
		"unknown-online": func(p *Peer) { p.Online = nil },
		"offline":        func(p *Peer) { p.Online = b(false) },
		"no-stable-id":   func(p *Peer) { p.StableID = "" },
	}
	for name, mutate := range cases {
		t.Run(name, func(t *testing.T) {
			x := fixture()
			mutate(&x.Peers[0])
			q, err := Prepare(confirm(t, x, SelectExit, "peer-test"), x, now)
			if !errors.Is(err, ErrTarget) || q.Method != "" {
				t.Fatal("unsafe exit allowed")
			}
		})
	}
	c = fixture()
	c.Peers = append(c.Peers, c.Peers[0])
	if _, err := Prepare(confirm(t, c, SelectExit, "peer-test"), c, now); !errors.Is(err, ErrTarget) {
		t.Fatal("duplicate target allowed")
	}
	c = fixture()
	c.ExitSelectionKnown = false
	if _, err := Prepare(confirm(t, c, ClearExit, ""), c, now); !errors.Is(err, ErrDenied) {
		t.Fatal("unknown selection modified")
	}
}
func TestReadbackSameContextOnly(t *testing.T) {
	c := fixture()
	i := confirm(t, c, Disconnect, "")
	q, err := Prepare(i, c, now)
	if err != nil {
		t.Fatal(err)
	}
	r := Result{Session: c.Session, Profile: c.Profile, Owner: c.Owner, PolicyStamp: c.PolicyStamp, Alive: true, Known: true, WantRunning: b(false)}
	if !VerifiedPreference(i, q, r) {
		t.Fatal("confirmed desired pref not accepted")
	}
	x := r
	x.Profile = "profile-different"
	if VerifiedPreference(i, q, x) {
		t.Fatal("wrong profile accepted")
	}
	x = r
	x.WantRunning = b(true)
	if VerifiedPreference(i, q, x) {
		t.Fatal("not applied accepted")
	}
	x = r
	x.Known = false
	if VerifiedPreference(i, q, x) {
		t.Fatal("unknown result accepted")
	}
	i = confirm(t, c, SelectExit, "peer-test")
	q, err = Prepare(i, c, now)
	if err != nil {
		t.Fatal(err)
	}
	r.ExitID = "node-test"
	if !VerifiedPreference(i, q, r) {
		t.Fatal("exact exit ID not accepted")
	}
	r.AutoExit = "any"
	if VerifiedPreference(i, q, r) {
		t.Fatal("auto selection persisted")
	}
}
func attempt() (*LoginAttempt, LoginNotice) {
	a := &LoginAttempt{Session: "s", Profile: "p", Owner: "o", PolicyStamp: "m", Baseline: 15, Started: now, Accepted: true}
	n := LoginNotice{Session: "s", Profile: "p", Owner: "o", PolicyStamp: "m", Sequence: 16, At: now.Add(time.Second), Alive: true, URL: "https://login.tailscale.com/a/fixture-token"}
	return a, n
}
func TestLoginEventOneUseAndBoundHost(t *testing.T) {
	a, n := attempt()
	if _, err := a.Consume(n, now.Add(2*time.Second)); err != nil {
		t.Fatal(err)
	}
	if _, err := a.Consume(n, now.Add(2*time.Second)); !errors.Is(err, ErrURL) {
		t.Fatal("reused URL")
	}
	a, n = attempt()
	n.URL = "https://controlplane.tailscale.com/a/fixture-token"
	if _, err := a.Consume(n, now.Add(2*time.Second)); err != nil {
		t.Fatal("documented alternate host denied")
	}
	bad := []string{
		"http://login.tailscale.com/a/token", "https://login.tailscale.com.evil/a/token", "https://login.tailscale.com@evil/a/token",
		"https://evil@login.tailscale.com/a/token", "https://login.tailscale.com:8443/a/token",
		"https://login.tailscale.com/a/../../other", "https://login.tailscale.com/a/..",
		"https://login.tailscale.com/a/%2f%2fevil", "https://login.tailscale.com/a/token#fragment",
		"https://login.tailscale.com/a/token?x=%0A", "https://login.tailscale.com/a/token?x=%5c",
		"https://login.tailscale.com/a/", "https://login.tailscale.com/other", "file:///a/token",
	}
	for _, u := range bad {
		a, n := attempt()
		n.URL = u
		if _, err := a.Consume(n, now.Add(2*time.Second)); !errors.Is(err, ErrURL) {
			t.Fatal("unsafe URL")
		}
	}
}
func TestLoginEventStaleOrWrongContext(t *testing.T) {
	cases := map[string]func(*LoginAttempt, *LoginNotice){
		"pre-existing-event": func(a *LoginAttempt, n *LoginNotice) { n.Sequence = 15 },
		"before-request":     func(a *LoginAttempt, n *LoginNotice) { n.At = now.Add(-time.Second) },
		"not-accepted":       func(a *LoginAttempt, n *LoginNotice) { a.Accepted = false },
		"lost":               func(a *LoginAttempt, n *LoginNotice) { n.Alive = false },
		"new-watch":          func(a *LoginAttempt, n *LoginNotice) { n.Session = "other" },
		"new-account":        func(a *LoginAttempt, n *LoginNotice) { n.Profile = "other" },
		"new-owner":          func(a *LoginAttempt, n *LoginNotice) { n.Owner = "other" },
		"policy-changed":     func(a *LoginAttempt, n *LoginNotice) { n.PolicyStamp = "other" },
	}
	for name, mutate := range cases {
		t.Run(name, func(t *testing.T) {
			a, n := attempt()
			mutate(a, &n)
			if _, err := a.Consume(n, now.Add(2*time.Second)); !errors.Is(err, ErrURL) {
				t.Fatal("stale URL accepted")
			}
		})
	}
	a, n := attempt()
	if _, err := a.Consume(n, now.Add(3*time.Minute)); !errors.Is(err, ErrURL) {
		t.Fatal("expired attempt")
	}
}
