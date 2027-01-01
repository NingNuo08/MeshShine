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
	"sync/atomic"
	"testing"
	"time"
)

const fixtureStatus = `{"Version":"1.104.6-tfixture","BackendState":"Running","AuthURL":"private-login-url","Health":["private-health-text"],"CurrentTailnet":{"Name":"synthetic","MagicDNSSuffix":"synthetic.invalid","StableID":"fixture-tailnet"},"Self":{"ID":"self","UserID":1,"PublicKey":"private-self-key","HostName":"local","TailscaleIPs":["100.64.0.1"]},"Peer":{"private-peer-map-key":{"ID":"peer","UserID":2,"HostName":"nas","TailscaleIPs":["100.64.0.2","192.0.2.5"],"Online":true,"CurAddr":"192.0.2.1:123","PeerRelay":"private-relay","Relay":"fake-derp","Active":true,"RxBytes":6,"TxBytes":9},"hidden":{"ID":"hidden","ShareeNode":true,"HostName":"private-hidden-device"}}}`

func TestProjection(t *testing.T) {
	st, err := project([]byte(fixtureStatus), "1.104.6", false)
	if err != nil || len(st.Peer) != 1 || !eligiblePeer(st, "100.64.0.2") || eligiblePeer(st, "100.64.0.1") || eligiblePeer(st, "192.0.2.5") {
		t.Fatalf("wrong projection: %v", err)
	}
	b, _ := json.Marshal(st)
	for _, v := range []string{"private-login-url", "private-health-text", "private-self-key", "private-peer-map-key", "private-relay", "192.0.2.1:123", "private-hidden-device", "192.0.2.5"} {
		if strings.Contains(string(b), v) {
			t.Fatal("private field leaked")
		}
	}
	for _, p := range st.Peer {
		if p.CurAddr != "observed" || p.PeerRelay != "observed" || p.ExitNode || p.UserID != 0 {
			t.Fatal("wrong path projection")
		}
	}
	for _, bad := range []string{
		strings.Replace(fixtureStatus, "1.104.6-tfixture", "1.104.7", 1),
		strings.Replace(fixtureStatus, `"UserID":1`, `"UserID":0`, 1),
		strings.Replace(fixtureStatus, `"ID":"peer"`, `"ID":"self"`, 1),
		strings.Replace(fixtureStatus, `"Online":true`, `"Online":"true"`, 1),
		strings.Repeat("x", maxStatus+1),
	} {
		if _, err := project([]byte(bad), "1.104.6", true); err == nil {
			t.Fatal("invalid contract accepted")
		}
	}
	for _, state := range []string{"Stopped", "NeedsLogin", "NoState", "Starting", "InUseOtherUser"} {
		st, err := project([]byte(strings.Replace(fixtureStatus, "Running", state, 1)), "1.104.6", true)
		if err != nil || st.Self != nil || st.CurrentTailnet != nil || len(st.Peer) != 0 {
			t.Fatal("nonrunning data retained")
		}
	}
	// Ambiguous address and expired peers are never eligible.
	duplicate := strings.Replace(fixtureStatus, `"ID":"hidden","ShareeNode":true,"HostName":"private-hidden-device"`, `"ID":"duplicate","Online":true,"TailscaleIPs":["100.64.0.2"]`, 1)
	st, _ = project([]byte(duplicate), "1.104.6", true)
	if eligiblePeer(st, "100.64.0.2") {
		t.Fatal("ambiguous destination accepted")
	}
	expired := strings.Replace(fixtureStatus, `"ID":"peer"`, `"ID":"peer","Expired":true`, 1)
	st, _ = project([]byte(expired), "1.104.6", true)
	if eligiblePeer(st, "100.64.0.2") {
		t.Fatal("expired destination accepted")
	}
}

func TestCommandContract(t *testing.T) {
	for _, line := range []string{
		`{"id":1,"op":"open","version":"1.104.6"}`,
		`{"id":2,"op":"status"}`, `{"id":3,"op":"ping","address":"100.64.0.2"}`, `{"id":4,"op":"close"}`,
	} {
		if _, e := parseCommand([]byte(line)); e != nil {
			t.Fatal(e)
		}
	}
	for _, bad := range []string{
		`{"id":0,"op":"open","version":"1.104.6"}`, `{"id":1,"op":"open","version":"1.104.8"}`,
		`{"id":1,"op":"status","version":"1.104.6"}`, `{"id":1,"op":"login"}`,
		`{"id":1,"op":"ping","address":"8.8.8.8"}`, `{"id":1,"op":"ping","address":"-c"}`,
		`{"id":1,"op":"status","url":"http://localhost/"}`, `{"id":1,"op":"status"} {}`,
		strings.Repeat("x", maxCommand+1),
	} {
		if _, e := parseCommand([]byte(bad)); e == nil {
			t.Fatal("invalid command accepted")
		}
	}
}

type fakeTransport struct {
	watchR                   *io.PipeReader
	watchW                   *io.PipeWriter
	watches, statuses, pings atomic.Int32
	initial                  string
	statusBody               string
	pingBody                 string
	closeOnce                sync.Once
}

func newTransport(initial string) *fakeTransport {
	r, w := io.Pipe()
	return &fakeTransport{watchR: r, watchW: w, initial: initial, statusBody: fixtureStatus, pingBody: `{"IP":"100.64.0.2","NodeIP":"100.64.0.2","LatencySeconds":0.012}`}
}
func response(code int, b io.ReadCloser) *http.Response {
	return &http.Response{StatusCode: code, Body: b, Header: make(http.Header)}
}
func (f *fakeTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	switch r.URL.String() {
	case watchURL, watchPolicyURL:
		if r.Method != "GET" {
			return nil, errContract
		}
		f.watches.Add(1)
		go func() { _, _ = io.WriteString(f.watchW, f.initial+"\n") }()
		go func() { <-r.Context().Done(); f.close() }()
		return response(200, f.watchR), nil
	case statusURL:
		if r.Method != "GET" {
			return nil, errContract
		}
		f.statuses.Add(1)
		return response(200, io.NopCloser(strings.NewReader(f.statusBody))), nil
	default:
		if r.URL.Path != "/localapi/v0/ping" || r.Method != "POST" || r.URL.Query().Get("ip") != "100.64.0.2" || r.URL.Query().Get("type") != "disco" {
			return nil, errContract
		}
		f.pings.Add(1)
		return response(200, io.NopCloser(strings.NewReader(f.pingBody))), nil
	}
}
func (f *fakeTransport) close() { f.closeOnce.Do(func() { f.watchR.Close(); f.watchW.Close() }) }
func allowPolicy() localPolicy  { return localPolicy{true, true} }

const initialRunning = `{"Version":"1.104.6-tfixture","SessionID":"synthetic-session","State":6}`

type harness struct {
	input  *io.PipeWriter
	output *bufio.Reader
	done   chan int
	cancel context.CancelFunc
}

func startHarness(t *testing.T, f *fakeTransport, p checkPolicy) *harness {
	t.Helper()
	inputR, inputW := io.Pipe()
	outputR, outputW := io.Pipe()
	ctx, cancel := context.WithCancel(t.Context())
	h := &harness{input: inputW, output: bufio.NewReader(outputR), done: make(chan int, 1), cancel: cancel}
	go func() {
		rc := serve(ctx, inputR, outputW, func() (*http.Client, error) { return &http.Client{Transport: f}, nil }, p)
		outputW.Close()
		inputR.Close()
		h.done <- rc
	}()
	t.Cleanup(func() { cancel(); inputW.Close(); outputR.Close(); f.close() })
	return h
}
func (h *harness) do(t *testing.T, line string) reply {
	t.Helper()
	if _, err := fmt.Fprintln(h.input, line); err != nil {
		t.Fatal(err)
	}
	got := make(chan reply, 1)
	go func() {
		b, e := h.output.ReadBytes('\n')
		var r reply
		if e == nil && json.Unmarshal(b, &r) == nil {
			got <- r
		}
		close(got)
	}()
	select {
	case r, ok := <-got:
		if !ok {
			t.Fatal("bridge closed before reply")
		}
		return r
	case <-time.After(4 * time.Second):
		t.Fatal("bridge reply timed out")
		return reply{}
	}
}
func (h *harness) wait(t *testing.T) {
	t.Helper()
	select {
	case <-h.done:
	case <-time.After(2 * time.Second):
		t.Fatal("bridge did not terminate")
	}
}
func TestOneContinuousWatch(t *testing.T) {
	f := newTransport(initialRunning)
	h := startHarness(t, f, allowPolicy)
	if f.watches.Load() != 0 {
		t.Fatal("request before consent")
	}
	if r := h.do(t, `{"id":1,"op":"open","version":"1.104.6"}`); !r.OK || r.ID != 1 {
		t.Fatal(r)
	}
	if r := h.do(t, `{"id":2,"op":"status"}`); !r.OK || r.Status == nil || len(r.Status.Peer) != 1 {
		t.Fatal("status unavailable")
	}
	if r := h.do(t, `{"id":3,"op":"ping","address":"100.64.0.1"}`); r.OK || f.pings.Load() != 0 {
		t.Fatal("self probe sent")
	}
	if r := h.do(t, `{"id":4,"op":"ping","address":"100.64.0.2"}`); !r.OK || r.Latency == nil || *r.Latency != 12 {
		t.Fatal(r)
	}
	if r := h.do(t, `{"id":5,"op":"status"}`); !r.OK {
		t.Fatal(r)
	}
	if f.watches.Load() != 1 || f.statuses.Load() != 2 || f.pings.Load() != 1 {
		t.Fatal("wrong request count")
	}
	if r := h.do(t, `{"id":6,"op":"close"}`); !r.OK {
		t.Fatal(r)
	}
	h.wait(t)
}
func TestNoWatchWithoutConsentOrPolicy(t *testing.T) {
	for _, mode := range []string{"eof", "malformed", "status-first", "denied"} {
		t.Run(mode, func(t *testing.T) {
			f := newTransport(initialRunning)
			p := allowPolicy
			if mode == "denied" {
				p = func() localPolicy { return localPolicy{} }
			}
			h := startHarness(t, f, p)
			switch mode {
			case "eof":
				h.input.Close()
			case "malformed":
				fmt.Fprintln(h.input, "bad")
			case "status-first":
				fmt.Fprintln(h.input, `{"id":1,"op":"status"}`)
			case "denied":
				if r := h.do(t, `{"id":1,"op":"open","version":"1.104.6"}`); r.OK || r.Code != codePolicy {
					t.Fatal(r)
				}
			}
			h.wait(t)
			if f.watches.Load() != 0 || f.statuses.Load() != 0 || f.pings.Load() != 0 {
				t.Fatal("request without permission")
			}
		})
	}
}
func TestDeniedWatch(t *testing.T) {
	cases := []struct{ name, first, version, code string }{
		{"other", `{"Version":"1.104.6","SessionID":"test","State":1,"ErrMessage":"private user"}`, "1.104.6", codeOtherUser},
		{"bad-version", `{"Version":"1.104.7","SessionID":"test","State":6}`, "1.104.6", codeIncompatible},
		{"bad-state", `{"Version":"1.104.6","SessionID":"test","State":100}`, "1.104.6", codeIncompatible},
		{"new-policy-missing", `{"Version":"1.106.7","SessionID":"test","State":6}`, "1.106.7", codePolicy},
		{"new-policy-hides", `{"Version":"1.106.7","SessionID":"test","State":6,"Policy":{"Settings":{"HiddenNetworkDevices":{}}}}`, "1.106.7", codePolicy},
		{"visibility-hides", `{"Version":"1.106.7","SessionID":"test","State":6,"Policy":{},"NodeGUIVisibility":{"hidden":1}}`, "1.106.7", codePolicy},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			f := newTransport(c.first)
			h := startHarness(t, f, allowPolicy)
			r := h.do(t, fmt.Sprintf(`{"id":1,"op":"open","version":%q}`, c.version))
			if r.OK || r.Code != c.code {
				t.Fatal(r)
			}
			h.wait(t)
			if f.statuses.Load() != 0 || f.pings.Load() != 0 {
				t.Fatal("request after denial")
			}
		})
	}
}
func TestWatchLostDoesNotReopen(t *testing.T) {
	for _, mode := range []string{"eof", "other-user", "suspended", "oversize", "duplicate-open", "policy-change"} {
		t.Run(mode, func(t *testing.T) {
			first, version := initialRunning, "1.104.6"
			if mode == "policy-change" {
				first = `{"Version":"1.106.7","SessionID":"test","State":6,"Policy":{}}`
				version = "1.106.7"
			}
			f := newTransport(first)
			h := startHarness(t, f, allowPolicy)
			if r := h.do(t, fmt.Sprintf(`{"id":1,"op":"open","version":%q}`, version)); !r.OK {
				t.Fatal(r)
			}
			switch mode {
			case "eof":
				f.close()
			case "other-user":
				fmt.Fprintln(f.watchW, `{"State":1}`)
			case "suspended":
				fmt.Fprintln(f.watchW, `{"Suspended":true}`)
			case "oversize":
				fmt.Fprintln(f.watchW, strings.Repeat("x", maxEvent+1))
			case "duplicate-open":
				fmt.Fprintln(h.input, `{"id":2,"op":"open","version":"1.104.6"}`)
			case "policy-change":
				fmt.Fprintln(f.watchW, `{"Policy":{"Settings":{"NetworkDevices":{}}}}`)
			}
			h.wait(t)
			if f.watches.Load() != 1 || f.statuses.Load() != 0 || f.pings.Load() != 0 {
				t.Fatal("unexpected new requests")
			}
		})
	}
}
func TestStartingStateUsesWatchOnly(t *testing.T) {
	f := newTransport(`{"Version":"1.104.6","SessionID":"test","State":5}`)
	h := startHarness(t, f, allowPolicy)
	if r := h.do(t, `{"id":1,"op":"open","version":"1.104.6"}`); !r.OK {
		t.Fatal(r)
	}
	if r := h.do(t, `{"id":2,"op":"status"}`); !r.OK || r.Status.BackendState != "Starting" || f.statuses.Load() != 0 {
		t.Fatal(r)
	}
	fmt.Fprintln(f.watchW, `{"State":6}`)
	time.Sleep(10 * time.Millisecond)
	if r := h.do(t, `{"id":3,"op":"status"}`); !r.OK || r.Status.BackendState != "Running" || f.statuses.Load() != 1 {
		t.Fatal(r)
	}
	h.input.Close()
	h.wait(t)
}
func TestPolicyChangeBeforeStatus(t *testing.T) {
	var allow atomic.Bool
	allow.Store(true)
	f := newTransport(initialRunning)
	h := startHarness(t, f, func() localPolicy { return localPolicy{allow.Load(), true} })
	if r := h.do(t, `{"id":1,"op":"open","version":"1.104.6"}`); !r.OK {
		t.Fatal(r)
	}
	allow.Store(false)
	if r := h.do(t, `{"id":2,"op":"status"}`); r.OK || r.Code != codePolicy {
		t.Fatal(r)
	}
	h.wait(t)
	if f.statuses.Load() != 0 {
		t.Fatal("query after policy restrict")
	}
}
func TestPingReply(t *testing.T) {
	for _, v := range []string{
		`{"IP":"100.64.0.2","NodeIP":"100.64.0.3","LatencySeconds":0.01}`,
		`{"IP":"100.64.0.2","NodeIP":"100.64.0.2","LatencySeconds":9}`,
		`{"IP":"100.64.0.2","NodeIP":"100.64.0.2","Err":"private error","LatencySeconds":0.01}`,
	} {
		if _, ok := pingLatency([]byte(v), "100.64.0.2"); ok {
			t.Fatal("invalid reply accepted")
		}
	}
}
