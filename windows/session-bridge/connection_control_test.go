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

const demoOwner = "S-1-5-21-100-200-300-1001"

var demoProfile = ownedProfile{ID: "profile-demo", LocalUserID: demoOwner, NodeID: "self", ControlURL: "https://controlplane.tailscale.com"}
var demoEvidence = controlEvidence{owner: demoOwner, stamp: "fixture-policy-0"}

type controlTransport struct {
	*fakeTransport
	mu                                                                               sync.Mutex
	current                                                                          ownedProfile
	profiles                                                                         []ownedProfile
	running                                                                          bool
	invalidPrefs, denyProfiles, failedPatch                                          bool
	missingProfileControl, nullProfileControl, missingPrefsControl, nullPrefsControl bool
	prefControlURL                                                                   string
	patches                                                                          []string
}

func newControlTransport(running bool) *controlTransport {
	initial := strings.TrimSuffix(initialRunning, "}") + `,"Policy":{}}`
	if !running {
		initial = strings.Replace(initial, `"State":6`, `"State":4`, 1)
	}
	return &controlTransport{fakeTransport: newTransport(initial), current: demoProfile, profiles: []ownedProfile{demoProfile}, running: running, prefControlURL: "https://controlplane.tailscale.com"}
}
func (f *controlTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	if r.URL.String() != currentProfileURL && r.URL.String() != profileListURL && r.URL.String() != prefsURL {
		return f.fakeTransport.RoundTrip(r)
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	var payload any
	if r.URL.String() == currentProfileURL || r.URL.String() == profileListURL {
		if r.Method != "GET" || f.denyProfiles {
			return response(403, io.NopCloser(strings.NewReader("private-other-user"))), nil
		}
		if r.URL.String() == currentProfileURL {
			payload = f.current
			if f.missingProfileControl || f.nullProfileControl {
				wire := map[string]any{"ID": f.current.ID, "LocalUserID": f.current.LocalUserID, "NodeID": f.current.NodeID}
				if f.nullProfileControl {
					wire["ControlURL"] = nil
				}
				payload = wire
			}
		} else {
			payload = f.profiles
		}
	} else if r.Method == "GET" {
		if f.invalidPrefs {
			payload = map[string]any{"WantRunning": f.running}
		} else {
			wire := map[string]any{"WantRunning": f.running, "LoggedOut": false, "Persist": "synthetic-secret-must-not-leak"}
			if !f.missingPrefsControl {
				wire["ControlURL"] = f.prefControlURL
			}
			if f.nullPrefsControl {
				wire["ControlURL"] = nil
			}
			payload = wire
		}
	} else if r.Method == "PATCH" {
		b, err := io.ReadAll(r.Body)
		if err != nil || r.GetBody != nil || r.Header.Get("Content-Type") != "application/json" {
			return nil, errContract
		}
		if string(b) != `{"WantRunning":false,"WantRunningSet":true}` &&
			string(b) != `{"WantRunning":true,"WantRunningSet":true}` {
			return nil, errContract
		}
		f.patches = append(f.patches, string(b))
		var p struct{ WantRunning bool }
		_ = json.Unmarshal(b, &p)
		f.running = p.WantRunning
		if f.failedPatch {
			return response(500, io.NopCloser(strings.NewReader("private error"))), nil
		}
		payload = map[string]any{"WantRunning": f.running, "LoggedOut": false, "ControlURL": f.prefControlURL}
	} else {
		return nil, errContract
	}
	b, _ := json.Marshal(payload)
	return response(200, io.NopCloser(strings.NewReader(string(b)))), nil
}
func (f *controlTransport) patchCount() int { f.mu.Lock(); defer f.mu.Unlock(); return len(f.patches) }
func persistentEvidence() controlEvidence   { return demoEvidence }

func startControlHarness(t *testing.T, f *controlTransport, check checkControl) *harness {
	t.Helper()
	inputR, inputW := io.Pipe()
	outputR, outputW := io.Pipe()
	ctx, cancel := context.WithCancel(t.Context())
	h := &harness{input: inputW, output: bufio.NewReader(outputR), done: make(chan int, 1), cancel: cancel}
	go func() {
		rc := serve(ctx, inputR, outputW, func() (*http.Client, error) { return &http.Client{Transport: f}, nil }, allowPolicy, check)
		outputW.Close()
		inputR.Close()
		h.done <- rc
	}()
	t.Cleanup(func() { cancel(); inputW.Close(); outputR.Close(); f.close() })
	return h
}
func TestConnectionControlOneExplicitPatchFirstVersion(t *testing.T) {
	for _, running := range []bool{true, false} {
		t.Run(fmt.Sprint(running), func(t *testing.T) {
			f := newControlTransport(running)
			h := startControlHarness(t, f, persistentEvidence)
			if r := h.do(t, `{"id":1,"op":"open","version":"1.104.6"}`); !r.OK {
				t.Fatal(r.Code)
			}
			if r := h.do(t, `{"id":2,"op":"status"}`); !r.OK {
				t.Fatal(r.Code)
			}
			op := "prepare-connect"
			if running {
				op = "prepare-disconnect"
			}
			r := h.do(t, fmt.Sprintf(`{"id":3,"op":%q}`, op))
			if !r.OK || !validControlToken(r.ControlToken) || r.Status != nil || f.patchCount() != 0 {
				t.Fatal("prepare was not read-only")
			}
			if r2 := h.do(t, fmt.Sprintf(`{"id":4,"op":"commit-control","token":%q}`, r.ControlToken)); !r2.OK {
				t.Fatal(r2.Code)
			}
			if f.patchCount() != 1 {
				t.Fatal("not exactly one mutation")
			}
			if r2 := h.do(t, fmt.Sprintf(`{"id":5,"op":"commit-control","token":%q}`, r.ControlToken)); r2.OK || r2.Code != codeControlDenied {
				t.Fatal("token reused")
			}
			if f.patchCount() != 1 {
				t.Fatal("repeated mutation")
			}
		})
	}
}
func TestConnectionControlDeniedWhenEvidenceUnavailable(t *testing.T) {
	for name, change := range map[string]func(*controlTransport){
		"other-owner":          func(f *controlTransport) { f.current.LocalUserID = "another"; f.profiles = []ownedProfile{f.current} },
		"multiple-profiles":    func(f *controlTransport) { f.profiles = append(f.profiles, demoProfile) },
		"missing-profile-node": func(f *controlTransport) { f.current.NodeID = ""; f.profiles = []ownedProfile{f.current} },
		"wrong-running-node":   func(f *controlTransport) { f.current.NodeID = "other"; f.profiles = []ownedProfile{f.current} },
		"custom-control": func(f *controlTransport) {
			f.current.ControlURL = "https://custom.invalid"
			f.profiles = []ownedProfile{f.current}
		},
		"missing-prefs":                  func(f *controlTransport) { f.invalidPrefs = true },
		"missing-profile-control":        func(f *controlTransport) { f.missingProfileControl = true },
		"null-profile-control":           func(f *controlTransport) { f.nullProfileControl = true },
		"missing-prefs-control":          func(f *controlTransport) { f.missingPrefsControl = true },
		"null-prefs-control":             func(f *controlTransport) { f.nullPrefsControl = true },
		"custom-prefs-control":           func(f *controlTransport) { f.prefControlURL = "https://custom.invalid" },
		"write-denied":                   func(f *controlTransport) { f.denyProfiles = true },
		"watch-state-and-prefs-disagree": func(f *controlTransport) { f.running = false },
	} {
		t.Run(name, func(t *testing.T) {
			f := newControlTransport(true)
			change(f)
			h := startControlHarness(t, f, persistentEvidence)
			if r := h.do(t, `{"id":1,"op":"open","version":"1.104.6"}`); !r.OK {
				t.Fatal(r.Code)
			}
			if r := h.do(t, `{"id":2,"op":"status"}`); !r.OK {
				t.Fatal(r.Code)
			}
			r := h.do(t, `{"id":3,"op":"prepare-disconnect"}`)
			if r.OK || r.ControlToken != "" || f.patchCount() != 0 {
				t.Fatal("unverified control offered")
			}
		})
	}
}
func TestConnectionControlStaleProfilePolicyOrRevision(t *testing.T) {
	for _, why := range []string{"profile", "identity", "policy", "revision", "expired", "cancel-token"} {
		t.Run(why, func(t *testing.T) {
			f := newControlTransport(true)
			o, fail := openWatch(t.Context(), &http.Client{Transport: f}, "1.104.6")
			if fail != "" {
				t.Fatal(fail)
			}
			defer o.close()
			if st, fail := o.status(false); fail != "" {
				t.Fatal(fail)
			} else {
				o.notePresented(st)
			}
			e := demoEvidence
			check := func() controlEvidence { return e }
			pending, whyFail := o.prepareConnection(false, check)
			if whyFail != "" {
				t.Fatal(whyFail)
			}
			token := pending.token
			switch why {
			case "profile":
				f.mu.Lock()
				f.current.ID = "profile-changed"
				f.profiles = []ownedProfile{f.current}
				f.mu.Unlock()
			case "identity":
				f.statusBody = strings.Replace(fixtureStatus, "fixture-tailnet", "new-tailnet", 1)
			case "policy":
				e.stamp = "changed"
			case "revision":
				o.rev.Add(1)
			case "expired":
				pending.intent.At = time.Now().Add(-31 * time.Second)
			case "cancel-token":
				token = strings.Repeat("0", 64)
			}
			if fail := o.commitConnection(pending, token, check); fail != codeControlDenied || f.patchCount() != 0 {
				t.Fatal("stale confirmation wrote")
			}
		})
	}
}
func TestConnectionControlUnknownResultNeverRetries(t *testing.T) {
	f := newControlTransport(true)
	h := startControlHarness(t, f, persistentEvidence)
	if r := h.do(t, `{"id":1,"op":"open","version":"1.104.6"}`); !r.OK {
		t.Fatal(r.Code)
	}
	if r := h.do(t, `{"id":2,"op":"status"}`); !r.OK {
		t.Fatal(r.Code)
	}
	r := h.do(t, `{"id":3,"op":"prepare-disconnect"}`)
	if !r.OK {
		t.Fatal(r.Code)
	}
	f.mu.Lock()
	f.failedPatch = true
	f.mu.Unlock()
	commit := fmt.Sprintf(`{"id":4,"op":"commit-control","token":%q}`, r.ControlToken)
	if c := h.do(t, commit); c.OK || c.Code != codeControlUnknown || f.patchCount() != 1 {
		t.Fatal("lost acknowledgement misrepresented")
	}
	if c := h.do(t, fmt.Sprintf(`{"id":5,"op":"commit-control","token":%q}`, r.ControlToken)); c.OK || f.patchCount() != 1 {
		t.Fatal("retried ambiguous write")
	}
}
func TestConnectionControlExplicitDefaultControlURL(t *testing.T) {
	for _, urls := range [][2]string{{"", ""}, {"", "https://login.tailscale.com"}, {"https://login.tailscale.com", "https://controlplane.tailscale.com"}} {
		t.Run(fmt.Sprint(urls), func(t *testing.T) {
			f := newControlTransport(true)
			f.current.ControlURL = urls[0]
			f.profiles = []ownedProfile{f.current}
			f.prefControlURL = urls[1]
			h := startControlHarness(t, f, persistentEvidence)
			if r := h.do(t, `{"id":1,"op":"open","version":"1.104.6"}`); !r.OK {
				t.Fatal(r.Code)
			}
			if r := h.do(t, `{"id":2,"op":"status"}`); !r.OK {
				t.Fatal(r.Code)
			}
			r := h.do(t, `{"id":3,"op":"prepare-disconnect"}`)
			if !r.OK {
				t.Fatal("explicit hosted default refused")
			}
			if r := h.do(t, fmt.Sprintf(`{"id":4,"op":"commit-control","token":%q}`, r.ControlToken)); !r.OK || f.patchCount() != 1 {
				t.Fatal(r.Code)
			}
		})
	}
}
func TestConnectionControlRequiresPresentedIdentity(t *testing.T) {
	f := newControlTransport(true)
	o, fail := openWatch(t.Context(), &http.Client{Transport: f}, "1.104.6")
	if fail != "" {
		t.Fatal(fail)
	}
	defer o.close()
	if p, _ := o.prepareConnection(false, persistentEvidence); p != nil {
		t.Fatal("unpresented status accepted")
	}
	st, fail := o.status(false)
	if fail != "" {
		t.Fatal(fail)
	}
	if p, _ := o.prepareConnection(false, persistentEvidence); p != nil {
		t.Fatal("internal read is not presentation")
	}
	o.notePresented(st)
	// Simulate a profile change in status without relying on timing of Watch notifications.
	f.statusBody = strings.Replace(fixtureStatus, "fixture-tailnet", "new-tailnet", 1)
	if p, _ := o.prepareConnection(false, persistentEvidence); p != nil || f.patchCount() != 0 {
		t.Fatal("changed target prepared")
	}
}
func TestConnectionControlNewVersionWithEmptyDaemonPolicy(t *testing.T) {
	f := newControlTransport(true)
	f.initial = `{"Version":"1.106.7-tfixture","SessionID":"synthetic-session","State":6,"Policy":{"Summary":{},"Settings":{}}}`
	f.statusBody = strings.Replace(fixtureStatus, "1.104.6-tfixture", "1.106.7-tfixture", 1)
	h := startControlHarness(t, f, persistentEvidence)
	if r := h.do(t, `{"id":1,"op":"open","version":"1.106.7"}`); !r.OK {
		t.Fatal(r.Code)
	}
	if r := h.do(t, `{"id":2,"op":"status"}`); !r.OK {
		t.Fatal(r.Code)
	}
	r := h.do(t, `{"id":3,"op":"prepare-disconnect"}`)
	if !r.OK || f.patchCount() != 0 {
		t.Fatal(r.Code)
	}
	if r := h.do(t, fmt.Sprintf(`{"id":4,"op":"commit-control","token":%q}`, r.ControlToken)); !r.OK || f.patchCount() != 1 {
		t.Fatal(r.Code)
	}
}
func TestOlderDaemonMissingInitialPolicyStaysReadOnly(t *testing.T) {
	f := newControlTransport(true)
	f.initial = initialRunning
	h := startControlHarness(t, f, persistentEvidence)
	if r := h.do(t, `{"id":1,"op":"open","version":"1.104.6"}`); !r.OK {
		t.Fatal(r.Code)
	}
	if r := h.do(t, `{"id":2,"op":"status"}`); !r.OK || r.Status == nil {
		t.Fatal("read-only observation lost")
	}
	if r := h.do(t, `{"id":3,"op":"prepare-disconnect"}`); r.OK || f.patchCount() != 0 {
		t.Fatal("missing initial policy allowed writes")
	}
}
func TestConnectionControlDaemonPolicyAndCommandWhitelist(t *testing.T) {
	for _, bad := range []string{`null`, `[]`, `{"Settings":null}`, `{"Unknown":true}`, `{"Summary":42}`,
		`{"Settings":{"AlwaysOn":{"Value":true}}}`} {
		if emptyDaemonPolicy([]byte(bad)) {
			t.Fatal("unverified policy accepted")
		}
	}
	for _, good := range []string{`{}`, `{"Summary":{},"Settings":{}}`} {
		if !emptyDaemonPolicy([]byte(good)) {
			t.Fatal("empty official policy rejected")
		}
	}
	f := newControlTransport(true)
	f.initial = `{"Version":"1.106.7-tfixture","SessionID":"synthetic-session","State":6,"Policy":{"Settings":{"AlwaysOn":true}}}`
	f.statusBody = strings.Replace(fixtureStatus, "1.104.6-tfixture", "1.106.7-tfixture", 1)
	h := startControlHarness(t, f, persistentEvidence)
	if r := h.do(t, `{"id":1,"op":"open","version":"1.106.7"}`); !r.OK {
		t.Fatal(r.Code)
	}
	if r := h.do(t, `{"id":2,"op":"status"}`); !r.OK {
		t.Fatal(r.Code)
	}
	if r := h.do(t, `{"id":3,"op":"prepare-disconnect"}`); r.OK || f.patchCount() != 0 {
		t.Fatal("daemon-managed writes")
	}
	for _, bad := range []string{
		`{"id":1,"op":"prepare-disconnect","body":{}}`,
		`{"id":1,"op":"commit-control","token":"fake"}`,
		`{"id":1,"op":"prepare-connect","address":"100.64.0.2"}`,
		`{"id":1,"op":"prepare-exit"}`, `{"id":1,"op":"login"}`,
	} {
		if _, e := parseCommand([]byte(bad)); e == nil {
			t.Fatal("unknown control accepted")
		}
	}
}
