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

var keySelf = "nodekey:" + strings.Repeat("1", 64)
var keyA = "nodekey:" + strings.Repeat("2", 64)
var keyB = "nodekey:" + strings.Repeat("3", 64)

type exitTransport struct {
	*fakeTransport
	mu                                                                              sync.Mutex
	version, selected, auto, legacyIP, peerKey, owner                               string
	routes                                                                          []string
	multiple, notApproved, shared, expired, offline, failedPatch, noApply, wrongAck bool
	patches                                                                         []string
}

func newExitTransport(v string, selected string) *exitTransport {
	first := strings.ReplaceAll(initialRunning, "1.104.6", v)
	first = strings.TrimSuffix(first, "}") + `, "Policy":{}}`
	return &exitTransport{fakeTransport: newTransport(first), version: v, selected: selected, peerKey: keyA, owner: demoOwner}
}
func (f *exitTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	if r.URL.String() == watchURL {
		return f.fakeTransport.RoundTrip(r)
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	profile := map[string]any{"ID": "profile-demo", "NodeID": "self", "LocalUserID": f.owner, "ControlURL": "",
		"UserProfile": map[string]any{"ID": 1}, "NetworkProfile": map[string]any{"DomainName": "fixture.example", "MagicDNSName": "fixture.ts.net"},
		"Key": "private-profile-state-key"}
	prefs := func() map[string]any {
		return map[string]any{"WantRunning": true, "LoggedOut": false, "ControlURL": "https://login.tailscale.com",
			"ExitNodeID": f.selected, "ExitNodeIP": f.legacyIP, "AutoExitNode": f.auto, "AdvertiseRoutes": f.routes, "Persist": "private-prefs"}
	}
	var body any
	switch r.URL.String() {
	case currentProfileURL:
		if r.Method != "GET" {
			return nil, errContract
		}
		body = profile
	case profileListURL:
		if r.Method != "GET" {
			return nil, errContract
		}
		if f.multiple {
			body = []any{profile, profile}
		} else {
			body = []any{profile}
		}
	case prefsURL:
		if r.Method == "GET" {
			body = prefs()
		} else if r.Method == "PATCH" {
			b, e := io.ReadAll(r.Body)
			if e != nil || r.GetBody != nil || r.Header.Get("Content-Type") != "application/json" {
				return nil, errContract
			}
			var m map[string]any
			if json.Unmarshal(b, &m) != nil || len(m) != 2 || m["ExitNodeIDSet"] != true {
				return nil, errContract
			}
			id, ok := m["ExitNodeID"].(string)
			if !ok || id != "" && id != "node-a" && id != "node-b" {
				return nil, errContract
			}
			f.patches = append(f.patches, string(b))
			if !f.noApply {
				f.selected = id
			}
			if f.failedPatch {
				return response(500, io.NopCloser(strings.NewReader("private-error"))), nil
			}
			body = prefs()
			if f.wrongAck {
				body = map[string]any{"ExitNodeID": "other", "ExitNodeIP": "", "AdvertiseRoutes": nil}
			}
		} else {
			return nil, errContract
		}
	case statusURL:
		if r.Method != "GET" {
			return nil, errContract
		}
		st := map[string]any{"Version": f.version, "BackendState": "Running", "AuthURL": "private-auth-never-projected", "HaveNodeKey": true,
			"Self":           map[string]any{"ID": "self", "PublicKey": keySelf, "UserID": 1, "HostName": "local", "TailscaleIPs": []string{"100.64.0.1"}},
			"CurrentTailnet": map[string]any{"Name": "fixture.example", "MagicDNSSuffix": "fixture.ts.net", "StableID": "fixture-net"},
			"Peer": map[string]any{
				f.peerKey: map[string]any{"ID": "node-a", "PublicKey": f.peerKey, "HostName": "NAS Fixture", "Online": !f.offline,
					"ExitNodeOption": !f.notApproved, "ExitNode": f.selected == "node-a", "InNetworkMap": true, "Expired": f.expired, "ShareeNode": f.shared, "TailscaleIPs": []string{"100.64.0.2"}},
				keyB: map[string]any{"ID": "node-b", "PublicKey": keyB, "HostName": "Cloud Fixture", "Online": true,
					"ExitNodeOption": true, "ExitNode": f.selected == "node-b", "InNetworkMap": true, "TailscaleIPs": []string{"100.64.0.3"}},
			}}
		if f.selected == "node-a" || f.selected == "node-b" {
			st["ExitNodeStatus"] = map[string]string{"ID": f.selected}
		}
		body = st
	default:
		return nil, errContract
	}
	b, e := json.Marshal(body)
	if e != nil {
		return nil, e
	}
	return response(200, io.NopCloser(strings.NewReader(string(b)))), nil
}
func (f *exitTransport) patchCount() int { f.mu.Lock(); defer f.mu.Unlock(); return len(f.patches) }
func startExitHarness(t *testing.T, f *exitTransport, check checkControl, p checkPolicy) *harness {
	t.Helper()
	in, w := io.Pipe()
	out, ow := io.Pipe()
	ctx, cancel := context.WithCancel(t.Context())
	h := &harness{input: w, output: bufio.NewReader(out), done: make(chan int, 1), cancel: cancel}
	go func() {
		rc := serve(ctx, in, ow, func() (*http.Client, error) { return &http.Client{Transport: f}, nil }, p, check)
		ow.Close()
		in.Close()
		h.done <- rc
	}()
	t.Cleanup(func() { cancel(); w.Close(); out.Close(); f.close() })
	return h
}
func openExit(t *testing.T, h *harness, version string) reply {
	t.Helper()
	if r := h.do(t, fmt.Sprintf(`{"id":1,"op":"open","version":%q}`, version)); !r.OK {
		t.Fatal(r.Code)
	}
	r := h.do(t, `{"id":2,"op":"status"}`)
	if !r.OK {
		t.Fatal(r.Code)
	}
	return r
}
func prepExit(t *testing.T, h *harness, id int, clear bool, key string) reply {
	t.Helper()
	op := "prepare-exit-select"
	if clear {
		op = "prepare-exit-clear"
	}
	return h.do(t, fmt.Sprintf(`{"id":%d,"op":%q,"peerToken":%q}`, id, op, digest(key)))
}
func commitExit(t *testing.T, h *harness, id int, token string) reply {
	t.Helper()
	return h.do(t, fmt.Sprintf(`{"id":%d,"op":"commit-exit","token":%q}`, id, token))
}
func TestExitIPCSelectAndExplicitClear(t *testing.T) {
	for _, v := range []string{"1.104.6", "1.106.7"} {
		t.Run(v, func(t *testing.T) {
			f := newExitTransport(v, "")
			h := startExitHarness(t, f, persistentEvidence, allowPolicy)
			r := openExit(t, h, v)
			p := r.Status.Peer[digest(keyA)]
			if p == nil || !p.ExitOption || p.ExitToken != digest(keyA) || p.ExitNode {
				t.Fatal("missing visible exit hint")
			}
			data, _ := json.Marshal(r)
			for _, secret := range []string{keyA, keySelf, "private-auth-never-projected", "private-prefs", "private-profile-state-key"} {
				if strings.Contains(string(data), secret) {
					t.Fatal("private data projected")
				}
			}
			prepared := prepExit(t, h, 3, false, keyA)
			if !prepared.OK || !validControlToken(prepared.ControlToken) || f.patchCount() != 0 {
				t.Fatal("prepare unavailable or write")
			}
			if r := commitExit(t, h, 4, prepared.ControlToken); !r.OK || f.patchCount() != 1 {
				t.Fatalf("exit commit %s", r.Code)
			}
			if r := commitExit(t, h, 5, prepared.ControlToken); r.OK || f.patchCount() != 1 {
				t.Fatal("replayed exit")
			}
			r = h.do(t, `{"id":6,"op":"status"}`)
			if !r.OK || !r.Status.Peer[digest(keyA)].ExitNode {
				t.Fatal("selected preference not observed")
			}
			clear := prepExit(t, h, 7, true, keyA)
			if !clear.OK || f.patchCount() != 1 {
				t.Fatal("clear not explicitly prepared")
			}
			if r := commitExit(t, h, 8, clear.ControlToken); !r.OK || f.patchCount() != 2 {
				t.Fatal("explicit clear failed")
			}
			f.mu.Lock()
			defer f.mu.Unlock()
			if f.patches[0] != `{"ExitNodeIDSet":true,"ExitNodeID":"node-a"}` || f.patches[1] != `{"ExitNodeIDSet":true,"ExitNodeID":""}` {
				t.Fatal("broadened exit mask")
			}
		})
	}
}
func TestExitIPCFailClosedBeforeMutation(t *testing.T) {
	cases := map[string]func(*exitTransport){
		"auto":              func(f *exitTransport) { f.auto = "any" },
		"unresolved":        func(f *exitTransport) { f.selected = "auto:any" },
		"old-IP":            func(f *exitTransport) { f.legacyIP = "100.64.0.9" },
		"default-advertise": func(f *exitTransport) { f.routes = []string{"0.0.0.0/0"} },
		"multiple":          func(f *exitTransport) { f.multiple = true },
		"wrong-owner":       func(f *exitTransport) { f.owner = "another" },
		"unapproved":        func(f *exitTransport) { f.notApproved = true },
		"shared":            func(f *exitTransport) { f.shared = true },
		"expired":           func(f *exitTransport) { f.expired = true },
		"offline":           func(f *exitTransport) { f.offline = true },
	}
	for name, mutate := range cases {
		t.Run(name, func(t *testing.T) {
			f := newExitTransport("1.104.6", "")
			mutate(f)
			h := startExitHarness(t, f, persistentEvidence, allowPolicy)
			openExit(t, h, f.version)
			if r := prepExit(t, h, 3, false, keyA); r.OK || f.patchCount() != 0 {
				t.Fatal("unsafe exit offered")
			}
		})
	}
	for _, clear := range []bool{true, false} {
		t.Run(fmt.Sprint(clear), func(t *testing.T) {
			f := newExitTransport("1.104.6", "")
			h := startExitHarness(t, f, persistentEvidence, func() localPolicy { return localPolicy{allow: true, showExit: false} })
			r := openExit(t, h, f.version)
			p := r.Status.Peer[digest(keyA)]
			if p.ExitNode || p.ExitOption || p.ExitToken != "" {
				t.Fatal("policy leaked exit hint")
			}
			if r := prepExit(t, h, 3, clear, keyA); r.OK || f.patchCount() != 0 {
				t.Fatal("hidden exit action")
			}
		})
	}
}
func TestExitIPCAfterPrepareStaleOrUnknown(t *testing.T) {
	for _, name := range []string{"identity", "peer-key", "old-selection", "policy", "watch-revision", "cancel", "wrong-op", "wrong-token", "failed-http", "ack-mismatch", "readback-mismatch"} {
		t.Run(name, func(t *testing.T) {
			f := newExitTransport("1.104.6", "")
			stamp := demoEvidence
			var mu sync.Mutex
			check := func() controlEvidence { mu.Lock(); defer mu.Unlock(); return stamp }
			h := startExitHarness(t, f, check, allowPolicy)
			openExit(t, h, f.version)
			r := prepExit(t, h, 3, false, keyA)
			if !r.OK {
				t.Fatal("valid prepare denied")
			}
			token := r.ControlToken
			id := 4
			expected := 0
			unknown := false
			f.mu.Lock()
			switch name {
			case "identity":
				f.owner = "other"
			case "peer-key":
				f.peerKey = "nodekey:" + strings.Repeat("4", 64)
			case "old-selection":
				f.selected = "node-b"
			case "failed-http":
				f.failedPatch = true
				expected = 1
				unknown = true
			case "ack-mismatch":
				f.wrongAck = true
				expected = 1
				unknown = true
			case "readback-mismatch":
				f.noApply = true
				expected = 1
				unknown = true
			}
			f.mu.Unlock()
			if name == "policy" {
				mu.Lock()
				stamp = controlEvidence{}
				mu.Unlock()
			}
			if name == "watch-revision" {
				_, _ = io.WriteString(f.watchW, `{"Prefs":{}}`+"\n")
				time.Sleep(15 * time.Millisecond)
			}
			if name == "cancel" {
				if r := h.do(t, `{"id":4,"op":"cancel-control"}`); !r.OK {
					t.Fatal(r.Code)
				}
				id = 5
			}
			if name == "wrong-op" {
				if r := h.do(t, fmt.Sprintf(`{"id":4,"op":"commit-control","token":%q}`, token)); r.OK {
					t.Fatal("wrong command accepted")
				}
				id = 5
			}
			if name == "wrong-token" {
				token = strings.Repeat("f", 64)
			}
			v := commitExit(t, h, id, token)
			if v.OK || f.patchCount() != expected || unknown && v.Code != codeControlUnknown || !unknown && v.Code != codeControlDenied {
				t.Fatalf("bad outcome %s writes %d", v.Code, f.patchCount())
			}
			v = commitExit(t, h, id+1, r.ControlToken)
			if v.OK || f.patchCount() != expected {
				t.Fatal("failed/rejected operation replayed")
			}
		})
	}
}
func TestExplicitClearCommandRejectsMissingToken(t *testing.T) {
	for _, raw := range []string{`{"id":2,"op":"prepare-exit-clear"}`, `{"id":2,"op":"prepare-exit-select"}`, `{"id":2,"op":"prepare-exit-clear","peerToken":""}`, `{"id":2,"op":"prepare-exit-select","peerToken":"node-a"}`} {
		if _, e := parseCommand([]byte(raw)); e == nil {
			t.Fatal("implicit clear or invalid selector accepted")
		}
	}
}

func TestCommandRejectsConflictingAndExtraFields(t *testing.T) {
	tok := strings.Repeat("a", 64)
	for _, line := range []string{
		fmt.Sprintf(`{"id":2,"op":"prepare-exit-select","op":"prepare-exit-clear","peerToken":%q}`, tok),
		fmt.Sprintf(`{"id":2,"op":"prepare-exit-clear","peerToken":"","peerToken":%q}`, tok),
		fmt.Sprintf(`{"id":2,"op":"prepare-exit-clear","PEERTOKEN":%q}`, tok),
		fmt.Sprintf(`{"id":2,"op":"prepare-exit-clear","peerToken":%q,"token":""}`, tok),
		fmt.Sprintf(`{"id":2,"op":"prepare-login","entryStamp":%q,"peerToken":""}`, tok),
	} {
		if _, e := parseCommand([]byte(line)); e == nil {
			t.Fatal("ambiguous command accepted")
		}
	}
}
