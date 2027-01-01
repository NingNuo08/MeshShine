// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"sync"
	"testing"
	"time"
)

const fakeAuth = "https://login.tailscale.com/a/fixture-auth-only"

type loginTransport struct {
	*fakeTransport
	mu                                      sync.Mutex
	version, state, auth, owner             string
	noKey, loggedOut, multiple, missingNode bool
	writes, reads                           int
}

func newLoginTransport(v, state, notice string) *loginTransport {
	n := 2
	if state == "NoState" {
		n = 0
	}
	if state == "Running" {
		n = 6
	}
	initial := fmt.Sprintf(`{"Version":%q,"SessionID":"fixture-watch","State":%d,"Policy":{}`, v, n)
	if notice != "" {
		initial += fmt.Sprintf(`,"BrowseToURL":%q`, notice)
	}
	initial += "}"
	return &loginTransport{fakeTransport: newTransport(initial), version: v, state: state, auth: fakeAuth, owner: demoOwner}
}
func (f *loginTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	if r.URL.String() == watchURL {
		return f.fakeTransport.RoundTrip(r)
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	// There is NO login/start/PATCH/other POST path in this fixture. Any attempt
	// to invent a login request fails, and we also count it for assertions.
	if r.Method != "GET" {
		f.writes++
		return nil, errContract
	}
	f.reads++
	node := "self"
	if f.missingNode {
		node = ""
	}
	profile := map[string]any{"ID": "profile-demo", "NodeID": node, "LocalUserID": f.owner, "ControlURL": "", "UserProfile": map[string]any{"ID": 1},
		"NetworkProfile": map[string]string{"DomainName": "fixture.example", "MagicDNSName": "fixture.ts.net"}, "Key": "private-state-key"}
	var x any
	switch r.URL.String() {
	case currentProfileURL:
		x = profile
	case profileListURL:
		if f.multiple {
			x = []any{profile, profile}
		} else {
			x = []any{profile}
		}
	case prefsURL:
		x = map[string]any{"WantRunning": true, "LoggedOut": f.loggedOut, "ControlURL": "", "Persist": "private-prefs"}
	case statusURL:
		x = map[string]any{"Version": f.version, "BackendState": f.state, "AuthURL": f.auth, "HaveNodeKey": !f.noKey, "Self": nil, "Peer": nil}
	default:
		return nil, errContract
	}
	data, _ := json.Marshal(x)
	return response(200, io.NopCloser(strings.NewReader(string(data)))), nil
}
func (f *loginTransport) counts() (int, int) {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.reads, f.writes
}
func startLoginHarness(t *testing.T, f *loginTransport, check checkControl) *harness {
	t.Helper()
	in, w := io.Pipe()
	out, ow := io.Pipe()
	ctx, cancel := context.WithCancel(t.Context())
	h := &harness{input: w, output: bufio.NewReader(out), done: make(chan int, 1), cancel: cancel}
	go func() {
		rc := serve(ctx, in, ow, func() (*http.Client, error) { return &http.Client{Transport: f}, nil }, allowPolicy, check)
		ow.Close()
		in.Close()
		h.done <- rc
	}()
	t.Cleanup(func() { cancel(); w.Close(); out.Close(); f.close() })
	return h
}
func openLogin(t *testing.T, h *harness, v string) reply {
	t.Helper()
	if r := h.do(t, fmt.Sprintf(`{"id":1,"op":"open","version":%q}`, v)); !r.OK {
		t.Fatal(r.Code)
	}
	r := h.do(t, `{"id":2,"op":"status"}`)
	if !r.OK {
		t.Fatal(r.Code)
	}
	return r
}
func prepLogin(t *testing.T, h *harness, id int, stamp string) reply {
	t.Helper()
	return h.do(t, fmt.Sprintf(`{"id":%d,"op":"prepare-login","entryStamp":%q}`, id, stamp))
}
func commitLogin(t *testing.T, h *harness, id int, token string) reply {
	t.Helper()
	return h.do(t, fmt.Sprintf(`{"id":%d,"op":"commit-login","token":%q}`, id, token))
}
func TestExistingLoginWatchProofAndOnePrivateHandoff(t *testing.T) {
	for _, v := range []string{"1.104.6", "1.106.7"} {
		t.Run(v, func(t *testing.T) {
			f := newLoginTransport(v, "NeedsLogin", fakeAuth)
			h := startLoginHarness(t, f, persistentEvidence)
			r := openLogin(t, h, v)
			if r.Status.BackendState != "NeedsLogin" || !validControlToken(r.Status.LoginStamp) || r.AuthURL != "" {
				t.Fatal("existing URL not established or exposed")
			}
			data, _ := json.Marshal(r)
			for _, secret := range []string{fakeAuth, "private-state-key", "private-prefs", demoOwner} {
				if strings.Contains(string(data), secret) {
					t.Fatal("private login fields projected")
				}
			}
			permit := prepLogin(t, h, 3, r.Status.LoginStamp)
			if !permit.OK || !validControlToken(permit.ControlToken) || permit.AuthURL != "" {
				t.Fatal("prepare leaked secret or denied")
			}
			c := commitLogin(t, h, 4, permit.ControlToken)
			if !c.OK || c.AuthURL != fakeAuth || c.Status != nil {
				t.Fatal("expected one private URL handoff")
			}
			if r := commitLogin(t, h, 5, permit.ControlToken); r.OK || r.AuthURL != "" {
				t.Fatal("replayed capability")
			}
			// A repeated daemon notification of the same old capability is not
			// another sign-in invocation within this watch.
			_, _ = io.WriteString(f.watchW, fmt.Sprintf(`{"BrowseToURL":%q}`+"\n", fakeAuth))
			time.Sleep(15 * time.Millisecond)
			r = h.do(t, `{"id":6,"op":"status"}`)
			if !r.OK || r.Status.LoginStamp != "" || r.AuthURL != "" {
				t.Fatal("consumed auth event reused")
			}
			_, writes := f.counts()
			if writes != 0 {
				t.Fatal("unexpected login or configuration mutation")
			}
		})
	}
}
func TestExistingLoginRejectsUninitializedAndContradictions(t *testing.T) {
	cases := []struct {
		name, state, notice string
		change              func(*loginTransport)
		proof               checkControl
	}{
		{"no-state", "NoState", fakeAuth, nil, persistentEvidence},
		{"no-notice", "NeedsLogin", "", nil, persistentEvidence},
		{"invalid-url", "NeedsLogin", "https://evil.invalid/a/token", nil, persistentEvidence},
		{"query", "NeedsLogin", "https://login.tailscale.com/a/token?next=https://evil.invalid", nil, persistentEvidence},
		{"mismatch", "NeedsLogin", fakeAuth, func(f *loginTransport) { f.auth = "https://login.tailscale.com/a/other" }, persistentEvidence},
		{"no-node-key", "NeedsLogin", fakeAuth, func(f *loginTransport) { f.noKey = true }, persistentEvidence},
		{"logged-out", "NeedsLogin", fakeAuth, func(f *loginTransport) { f.loggedOut = true }, persistentEvidence},
		{"new-profile", "NeedsLogin", fakeAuth, func(f *loginTransport) { f.missingNode = true }, persistentEvidence},
		{"wrong-owner", "NeedsLogin", fakeAuth, func(f *loginTransport) { f.owner = "other" }, persistentEvidence},
		{"multiple", "NeedsLogin", fakeAuth, func(f *loginTransport) { f.multiple = true }, persistentEvidence},
		{"policy-unknown", "NeedsLogin", fakeAuth, nil, func() controlEvidence { return controlEvidence{} }},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			f := newLoginTransport("1.104.6", tc.state, tc.notice)
			if tc.change != nil {
				tc.change(f)
			}
			h := startLoginHarness(t, f, tc.proof)
			r := openLogin(t, h, f.version)
			if r.Status.LoginStamp != "" || r.AuthURL != "" {
				t.Fatal("unsafe login offered")
			}
			r = prepLogin(t, h, 3, strings.Repeat("c", 64))
			if r.OK || r.AuthURL != "" {
				t.Fatal("unverified login prepared")
			}
			n, w := f.counts()
			if w != 0 || tc.state == "NoState" && n != 0 {
				t.Fatal("unsafe initialization query/write")
			}
		})
	}
}
func TestExistingLoginStaleCancelAndChangedNotice(t *testing.T) {
	for _, why := range []string{"policy", "owner", "url", "event", "cancel", "wrong-op", "wrong-token"} {
		t.Run(why, func(t *testing.T) {
			f := newLoginTransport("1.104.6", "NeedsLogin", fakeAuth)
			var mu sync.Mutex
			proof := demoEvidence
			check := func() controlEvidence { mu.Lock(); defer mu.Unlock(); return proof }
			h := startLoginHarness(t, f, check)
			r := openLogin(t, h, f.version)
			p := prepLogin(t, h, 3, r.Status.LoginStamp)
			if !p.OK {
				t.Fatal("prepare denied")
			}
			f.mu.Lock()
			if why == "owner" {
				f.owner = "other"
			}
			if why == "url" {
				f.auth = "https://login.tailscale.com/a/other"
			}
			f.mu.Unlock()
			if why == "policy" {
				mu.Lock()
				proof = controlEvidence{}
				mu.Unlock()
			}
			if why == "event" {
				_, _ = io.WriteString(f.watchW, `{"Prefs":{}}`+"\n")
				time.Sleep(15 * time.Millisecond)
			}
			id := 4
			if why == "cancel" {
				if r := h.do(t, `{"id":4,"op":"cancel-control"}`); !r.OK {
					t.Fatal(r.Code)
				}
				id = 5
			}
			if why == "wrong-op" {
				if r := h.do(t, fmt.Sprintf(`{"id":4,"op":"commit-control","token":%q}`, p.ControlToken)); r.OK {
					t.Fatal("cross operation")
				}
				id = 5
			}
			token := p.ControlToken
			if why == "wrong-token" {
				token = strings.Repeat("d", 64)
			}
			if r := commitLogin(t, h, id, token); r.OK || r.AuthURL != "" {
				t.Fatal("stale secret disclosed")
			}
			if r := commitLogin(t, h, id+1, p.ControlToken); r.OK || r.AuthURL != "" {
				t.Fatal("replayed stale capability")
			}
			_, w := f.counts()
			if w != 0 {
				t.Fatal("unexpected mutation")
			}
		})
	}
}
func TestExistingLoginLaterWatchEventAndExpiry(t *testing.T) {
	f := newLoginTransport("1.104.6", "NeedsLogin", "")
	o, fail := openWatch(t.Context(), &http.Client{Transport: f}, f.version)
	if fail != "" {
		t.Fatal(fail)
	}
	defer o.close()
	if x := o.availableLogin(persistentEvidence); x != "" {
		t.Fatal("no event should not offer action")
	}
	_, _ = io.WriteString(f.watchW, fmt.Sprintf(`{"BrowseToURL":%q}`+"\n", fakeAuth))
	time.Sleep(15 * time.Millisecond)
	s, code := o.status(true, persistentEvidence)
	if code != "" || !validControlToken(s.LoginStamp) {
		t.Fatal("fresh watch URL not offered")
	}
	o.notePresented(s)
	old := o.loginNotice.Load()
	copy := *old
	copy.at = time.Now().Add(-31 * time.Second)
	o.loginNotice.Store(&copy)
	if p, _ := o.prepareLogin(s.LoginStamp, persistentEvidence); p != nil {
		t.Fatal("expired observed URL allowed")
	}
	_, w := f.counts()
	if w != 0 {
		t.Fatal("unexpected mutation")
	}
}

func TestExistingLoginCannotReserveAnotherNoticeInSameWatch(t *testing.T) {
	f := newLoginTransport("1.104.6", "NeedsLogin", fakeAuth)
	h := startLoginHarness(t, f, persistentEvidence)
	r := openLogin(t, h, f.version)
	p := prepLogin(t, h, 3, r.Status.LoginStamp)
	if !p.OK {
		t.Fatal("initial reserve denied")
	}
	if !h.do(t, `{"id":4,"op":"cancel-control"}`).OK {
		t.Fatal("cancel denied")
	}
	next := "https://login.tailscale.com/a/new-synthetic-token"
	f.mu.Lock()
	f.auth = next
	f.mu.Unlock()
	_, _ = io.WriteString(f.watchW, fmt.Sprintf(`{"BrowseToURL":%q}`+"\n", next))
	time.Sleep(15 * time.Millisecond)
	x := h.do(t, `{"id":5,"op":"status"}`)
	if !x.OK || x.Status == nil || x.Status.LoginStamp != "" {
		t.Fatal("second notice offered after reservation")
	}
	if q := prepLogin(t, h, 6, r.Status.LoginStamp); q.OK || q.AuthURL != "" {
		t.Fatal("old stamp replay")
	}
	_, w := f.counts()
	if w != 0 {
		t.Fatal("unexpected mutation")
	}
}
