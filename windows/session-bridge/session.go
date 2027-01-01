// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"sync"
	"sync/atomic"
	"time"
)

const localHost = "http://local-tailscaled.sock"

// Both reviewed versions define NotifySysPolicyChanges=1<<17, including
// a first snapshot scoped to the connected Windows named-pipe SID.
const watchURL = localHost + "/localapi/v0/watch-ipn-bus?mask=139266" // initial state | no netmap | policy
const statusURL = localHost + "/localapi/v0/status"
const pingURL = localHost + "/localapi/v0/ping"

const codeLost = "lost"
const codeUnavailable = "unavailable"
const codeIncompatible = "incompatible"
const codePolicy = "policy"
const codeOtherUser = "other-user"
const codeControlDenied = "control-denied"
const codeControlUnknown = "control-unknown"

type event struct {
	Version, SessionID string
	BrowseToURL        *string
	State              *int
	ErrMessage         *string
	Suspended          bool
	SelfChange         json.RawMessage
	Prefs              json.RawMessage
	Policy             json.RawMessage
	NodeGUIVisibility  map[string]json.RawMessage
}

func eventValid(n event, expected string, first bool) string {
	// Both versions request the daemon-side effective user-policy snapshot.
	// Separately verified local machine/current-user policy remains mandatory.
	// For this preview, fail closed rather than interpret unfamiliar restricted
	// device categories or a daemon policy potentially stricter than the local one.
	if len(n.NodeGUIVisibility) > 0 {
		return codePolicy
	}
	if expected == "1.106.7" && first && (len(n.Policy) == 0 || bytes.Equal(n.Policy, []byte("null"))) {
		return codePolicy
	}
	if len(n.Policy) > 0 && !bytes.Equal(n.Policy, []byte("null")) {
		var p struct{ Settings map[string]json.RawMessage }
		if json.Unmarshal(n.Policy, &p) != nil || len(n.Policy) == 0 || n.Policy[0] != '{' {
			return codePolicy
		}
		for _, name := range []string{"HideWindowedUI", "NetworkDevices", "HiddenNetworkDevices", "ExitNodesPicker"} {
			if _, exists := p.Settings[name]; exists {
				return codePolicy
			}
		}
	}
	if first && (n.SessionID == "" || len(n.SessionID) > 512 || n.State == nil || supportedVersion(n.Version) != expected) {
		return codeIncompatible
	}
	if n.Version != "" && supportedVersion(n.Version) != expected {
		return codeIncompatible
	}
	if n.State != nil {
		if *n.State < 0 || *n.State > 6 {
			return codeIncompatible
		}
		if *n.State == 1 {
			return codeOtherUser
		}
	}
	if n.Suspended || n.ErrMessage != nil {
		return codeUnavailable
	}
	return ""
}

type observation struct {
	ctx               context.Context
	cancel            context.CancelFunc
	hc                *http.Client
	body              io.ReadCloser
	expected          string
	closeOnce         sync.Once
	alive             atomic.Bool
	rev               atomic.Uint64
	lastState         atomic.Int32
	loginNotice       atomic.Pointer[loginNotice]
	loginSequence     atomic.Uint64
	examinedLogin     uint64 // serial command loop
	loginStamp        string
	loginReserved     bool
	sessionKey        string
	daemonUnmanaged   atomic.Bool
	latest            *outputStatus // only the serial command loop uses the following cache
	latestRev         uint64
	latestTime        time.Time
	lastPing          time.Time
	presentedStatus   *outputStatus
	presentedState    string
	presentedIdentity observedIdentity
	presentedRev      uint64
	presentedTime     time.Time
}

func openWatch(parent context.Context, hc *http.Client, version string) (*observation, string) {
	success := false
	defer func() {
		if !success && hc != nil {
			hc.CloseIdleConnections()
		}
	}()

	expected := supportedVersion(version)
	if expected == "" {
		return nil, codeIncompatible
	}
	ctx, cancel := context.WithCancel(parent)
	// The timeout covers connection/headers and the first bounded notification,
	// not the live watch's lifetime.
	timer := time.AfterFunc(6*time.Second, cancel)
	defer timer.Stop()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, watchURL, nil)
	if err != nil {
		cancel()
		return nil, codeUnavailable
	}
	resp, err := hc.Do(req)
	if err != nil {
		cancel()
		return nil, codeUnavailable
	}
	if resp.StatusCode != http.StatusOK {
		resp.Body.Close()
		cancel()
		// Never propagate error bodies: they may include the other user's name.
		if resp.StatusCode == http.StatusConflict || resp.StatusCode == http.StatusForbidden {
			return nil, codeOtherUser
		}
		return nil, codeUnavailable
	}
	scanner := bufio.NewScanner(resp.Body)
	scanner.Buffer(make([]byte, 4096), maxEvent)
	if !scanner.Scan() {
		resp.Body.Close()
		cancel()
		return nil, codeUnavailable
	}
	var first event
	if json.Unmarshal(scanner.Bytes(), &first) != nil {
		resp.Body.Close()
		cancel()
		return nil, codeIncompatible
	}
	if fail := eventValid(first, expected, true); fail != "" {
		resp.Body.Close()
		cancel()
		return nil, fail
	}
	if ctx.Err() != nil {
		resp.Body.Close()
		cancel()
		return nil, codeUnavailable
	}
	o := &observation{ctx: ctx, cancel: cancel, hc: hc, body: resp.Body, expected: expected,
		sessionKey: digest(first.SessionID)}
	o.rev.Store(1)
	o.daemonUnmanaged.Store(emptyDaemonPolicy(first.Policy))
	o.lastState.Store(int32(*first.State))
	o.alive.Store(true)
	o.captureLoginNotice(first.BrowseToURL)
	go o.monitor(scanner)
	success = true
	return o, ""
}

func (o *observation) active() bool { return o != nil && o.alive.Load() && o.ctx.Err() == nil }
func (o *observation) close() {
	if o == nil {
		return
	}
	o.closeOnce.Do(func() {
		o.alive.Store(false)
		o.loginNotice.Store(nil)
		o.cancel()
		_ = o.body.Close()
		o.hc.CloseIdleConnections()
	})
}
func (o *observation) monitor(scanner *bufio.Scanner) {
	defer o.close()
	for scanner.Scan() {
		var n event
		if json.Unmarshal(scanner.Bytes(), &n) != nil || eventValid(n, o.expected, false) != "" {
			return
		}
		if n.SessionID != "" && digest(n.SessionID) != o.sessionKey {
			return
		}
		if len(n.Policy) > 0 && !emptyDaemonPolicy(n.Policy) {
			// A missing/managed/untrusted policy never re-enables writes during
			// the same watch. The user must explicitly reopen after policy changes.
			o.daemonUnmanaged.Store(false)
		}
		changed := false
		if n.State != nil && int32(*n.State) != o.lastState.Load() {
			changed = true
			o.lastState.Store(int32(*n.State))
			o.rev.Add(1)
		}
		if len(n.Policy) > 0 || nonNull(n.SelfChange) || nonNull(n.Prefs) {
			changed = true
			o.rev.Add(1)
		}
		if changed || o.lastState.Load() != 2 {
			o.loginNotice.Store(nil)
		}
		if n.BrowseToURL != nil {
			o.captureLoginNotice(n.BrowseToURL)
		}
	}
	// EOF is the loss of the long session, not an invitation to reopen.
}
func (o *observation) query(method, target string, limit int, timeout time.Duration) ([]byte, string) {
	return o.queryPayload(method, target, nil, limit, timeout)
}

func (o *observation) queryPayload(method, target string, payload []byte, limit int, timeout time.Duration) ([]byte, string) {
	if !o.active() {
		return nil, codeLost
	}
	ctx, cancel := context.WithTimeout(o.ctx, timeout)
	defer cancel()
	var reader io.Reader
	if payload != nil {
		reader = bytes.NewReader(payload)
	}
	req, err := http.NewRequestWithContext(ctx, method, target, reader)
	if err != nil || !o.active() {
		return nil, codeLost
	}
	if payload != nil {
		req.Header.Set("Content-Type", "application/json")
		req.GetBody = nil // Never replay a preference mutation.
	}
	resp, err := o.hc.Do(req)
	if err != nil {
		if !o.active() {
			return nil, codeLost
		}
		return nil, codeUnavailable
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		if resp.StatusCode == http.StatusConflict || resp.StatusCode == http.StatusForbidden {
			return nil, codeOtherUser
		}
		return nil, codeUnavailable
	}
	b, err := io.ReadAll(io.LimitReader(resp.Body, int64(limit)+1))
	if err != nil || len(b) > limit {
		return nil, codeIncompatible
	}
	if !o.active() || ctx.Err() != nil {
		return nil, codeLost
	}
	return b, ""
}
func (o *observation) status(showExit bool, controls ...checkControl) (*outputStatus, string) {
	for attempt := 0; attempt < 2; attempt++ {
		if !o.active() {
			return nil, codeLost
		}
		before := o.rev.Load()
		// Avoid extra foreground requests while the legitimate session is
		// initializing or cannot be used. The watcher itself supplies state.
		state := o.lastState.Load()
		states := []string{"NoState", "InUseOtherUser", "NeedsLogin", "NeedsMachineAuth", "Stopped", "Starting", "Running"}
		if state < 0 || int(state) >= len(states) {
			return nil, codeIncompatible
		}
		if state == 1 {
			return nil, codeOtherUser
		}
		if state != 6 {
			o.latest = nil
			if o.active() && before == o.rev.Load() {
				o.latestRev = before
				o.latestTime = time.Now()
				result := &outputStatus{BackendState: states[state], Version: o.expected}
				if state == 2 && len(controls) == 1 {
					result.LoginStamp = o.availableLogin(controls[0])
					if !o.active() || before != o.rev.Load() {
						continue
					}
				}
				return result, ""
			}
			continue
		}
		body, fail := o.query(http.MethodGet, statusURL, maxStatus, 5*time.Second)
		if fail != "" {
			return nil, fail
		}
		st, err := project(body, o.expected, showExit)
		if err != nil {
			return nil, codeIncompatible
		}
		if st.BackendState == "InUseOtherUser" {
			return nil, codeOtherUser
		}
		if !o.active() {
			return nil, codeLost
		}
		if before != o.rev.Load() {
			continue
		} // discard, never expose stale sample
		o.latest = st
		o.latestRev = before
		o.latestTime = time.Now()
		return st, ""
	}
	return nil, codeLost
}

func (o *observation) ping(address string) (*float64, string) {
	if !o.active() {
		return nil, codeLost
	}
	if o.latest == nil || time.Since(o.latestTime) > 5*time.Second || o.latestRev != o.rev.Load() || !eligiblePeer(o.latest, address) {
		return nil, codeUnavailable
	}
	if time.Since(o.lastPing) < 500*time.Millisecond {
		return nil, codeUnavailable
	}
	o.lastPing = time.Now()
	a, ok := tailAddress(address)
	if !ok {
		return nil, codeUnavailable
	}
	q := url.Values{"ip": {a.String()}, "size": {"0"}, "type": {"disco"}}
	before := o.latestRev
	body, fail := o.query(http.MethodPost, pingURL+"?"+q.Encode(), 16<<10, 3*time.Second)
	if fail != "" {
		return nil, fail
	}
	if !o.active() || before != o.rev.Load() {
		return nil, codeLost
	}
	v, ok := pingLatency(body, a.String())
	if !ok {
		return nil, codeUnavailable
	}
	return &v, ""
}

type command struct {
	ID         uint64 `json:"id"`
	Op         string `json:"op"`
	Version    string `json:"version,omitempty"`
	Address    string `json:"address,omitempty"`
	Token      string `json:"token,omitempty"`
	PeerToken  string `json:"peerToken,omitempty"`
	EntryStamp string `json:"entryStamp,omitempty"`
}
type reply struct {
	ID           uint64        `json:"id"`
	OK           bool          `json:"ok"`
	Code         string        `json:"code,omitempty"`
	Status       *outputStatus `json:"status,omitempty"`
	Latency      *float64      `json:"latency,omitempty"`
	ControlToken string        `json:"controlToken,omitempty"`
	AuthURL      string        `json:"authURL,omitempty"`
}
type localPolicy struct{ allow, showExit bool }
type checkPolicy func() localPolicy
type makeHTTP func() (*http.Client, error)

func parseCommand(line []byte) (command, error) {
	var c command
	if len(line) == 0 || len(line) > maxCommand {
		return c, errContract
	}
	d := json.NewDecoder(bytes.NewReader(line))
	d.DisallowUnknownFields()
	if d.Decode(&c) != nil || d.Decode(new(any)) != io.EOF || c.ID == 0 {
		return c, errContract
	}
	switch c.Op {
	case "open":
		if supportedVersion(c.Version) == "" || c.Address != "" || c.Token != "" || c.PeerToken != "" || c.EntryStamp != "" {
			return c, errContract
		}
	case "status", "close", "prepare-connect", "prepare-disconnect", "cancel-control":
		if c.Version != "" || c.Address != "" || c.Token != "" || c.PeerToken != "" || c.EntryStamp != "" {
			return c, errContract
		}
	case "prepare-exit-select", "prepare-exit-clear":
		if c.Version != "" || c.Address != "" || c.Token != "" || !validControlToken(c.PeerToken) || c.EntryStamp != "" {
			return c, errContract
		}
	case "prepare-login":
		if c.Version != "" || c.Address != "" || c.Token != "" || c.PeerToken != "" || !validControlToken(c.EntryStamp) {
			return c, errContract
		}
	case "commit-control", "commit-exit", "commit-login":
		if c.Version != "" || c.Address != "" || c.PeerToken != "" || c.EntryStamp != "" || !validControlToken(c.Token) {
			return c, errContract
		}
	case "ping":
		if c.Version != "" || c.Token != "" || c.PeerToken != "" || c.EntryStamp != "" {
			return c, errContract
		}
		if _, ok := tailAddress(c.Address); !ok {
			return c, errContract
		}
	default:
		return c, errContract
	}
	// JSON struct decoders accept duplicate and case-insensitive keys. Treat
	// a private command as an exact shape so malformed/implicit clear cannot
	// be interpreted as any operation. Empty unused fields are not accepted.
	want := map[string]bool{"id": true, "op": true}
	switch c.Op {
	case "open":
		want["version"] = true
	case "ping":
		want["address"] = true
	case "prepare-exit-select", "prepare-exit-clear":
		want["peerToken"] = true
	case "prepare-login":
		want["entryStamp"] = true
	case "commit-control", "commit-exit", "commit-login":
		want["token"] = true
	}
	strict := json.NewDecoder(bytes.NewReader(line))
	first, e := strict.Token()
	if e != nil || first != json.Delim('{') {
		return c, errContract
	}
	seen := map[string]bool{}
	for strict.More() {
		k, e := strict.Token()
		name, ok := k.(string)
		if e != nil || !ok || !want[name] || seen[name] {
			return c, errContract
		}
		seen[name] = true
		var val json.RawMessage
		if strict.Decode(&val) != nil || bytes.Equal(bytes.TrimSpace(val), []byte("null")) {
			return c, errContract
		}
	}
	last, e := strict.Token()
	if e != nil || last != json.Delim('}') || len(want) != len(seen) {
		return c, errContract
	}
	return c, nil
}
func send(w io.Writer, r reply) error {
	b, err := json.Marshal(r)
	if err != nil || len(b) > maxStatus {
		return errContract
	}
	b = append(b, '\n')
	n, err := w.Write(b)
	if err == nil && n != len(b) {
		err = io.ErrShortWrite
	}
	return err
}

// One explicit open command, one foreground watch, serial private IPC.
// No operation accepts a caller-provided LocalAPI path or target host.
func serve(parent context.Context, input io.Reader, output io.Writer, create makeHTTP, policy checkPolicy, controls ...checkControl) int {
	var control checkControl
	if len(controls) == 1 {
		control = controls[0]
	}
	var pending *pendingControl
	var exitPending *pendingExit
	var loginPending *pendingLogin
	ctx, cancel := context.WithCancel(parent)
	defer cancel()
	commands := make(chan command)
	go func() {
		defer cancel()
		scanner := bufio.NewScanner(input)
		scanner.Buffer(make([]byte, 512), maxCommand)
		for scanner.Scan() {
			c, err := parseCommand(scanner.Bytes())
			if err != nil {
				return
			}
			select {
			case commands <- c:
			case <-ctx.Done():
				return
			}
		}
	}()
	var o *observation
	defer func() {
		if o != nil {
			o.close()
		}
	}()
	var ID uint64
	for {
		var lost <-chan struct{}
		if o != nil {
			lost = o.ctx.Done()
		}
		select {
		case <-ctx.Done():
			return 0
		case <-lost:
			return 3
		case c := <-commands:
			if c.ID != ID+1 || ID == 0 && c.Op != "open" || ID > 0 && c.Op == "open" {
				return 2
			}
			ID = c.ID
			r := reply{ID: ID, OK: true}
			if c.Op == "close" {
				_ = send(output, r)
				return 0
			}
			p := policy()
			if !p.allow {
				r.OK = false
				r.Code = codePolicy
				_ = send(output, r)
				return 3
			}
			switch c.Op {
			case "open":
				hc, err := create()
				if err != nil {
					r.Code = codeUnavailable
				} else {
					o, r.Code = openWatch(ctx, hc, c.Version)
				}
			case "status":
				r.Status, r.Code = o.status(p.showExit, control)
			case "ping":
				r.Latency, r.Code = o.ping(c.Address)
			case "prepare-connect", "prepare-disconnect":
				exitPending = nil
				loginPending = nil
				pending, r.Code = o.prepareConnection(c.Op == "prepare-connect", control)
				if pending != nil {
					r.ControlToken = pending.token
				}
			case "prepare-exit-select", "prepare-exit-clear":
				pending = nil
				loginPending = nil
				exitPending, r.Code = o.prepareExit(c.Op == "prepare-exit-clear", c.PeerToken, control, p.showExit)
				if exitPending != nil {
					r.ControlToken = exitPending.token
				}
			case "prepare-login":
				pending = nil
				exitPending = nil
				loginPending, r.Code = o.prepareLogin(c.EntryStamp, control)
				if loginPending != nil {
					r.ControlToken = loginPending.token
				}
			case "cancel-control":
				pending = nil
				exitPending = nil
				loginPending = nil
			case "commit-control":
				exitPending = nil
				loginPending = nil
				attempt := pending
				pending = nil // consume once even when verification or write fails
				r.Code = o.commitConnection(attempt, c.Token, control)
			case "commit-exit":
				pending = nil
				loginPending = nil
				attempt := exitPending
				exitPending = nil // consume even denied/unknown; no implicit retry
				r.Code = o.commitExit(attempt, c.Token, control, p.showExit)
			case "commit-login":
				pending = nil
				exitPending = nil
				attempt := loginPending
				loginPending = nil
				r.AuthURL, r.Code = o.commitLogin(attempt, c.Token, control)
			default:
				return 2
			}
			if r.Code != "" {
				r.OK = false
			}
			// Enforce policy again before passing any information to the UI.
			if r.OK && o != nil && !o.active() {
				r = reply{ID: ID, Code: codeLost}
			}
			if r.OK && c.Op == "status" {
				after := policy()
				if !after.allow {
					r = reply{ID: ID, Code: codePolicy}
				} else if !after.showExit && r.Status != nil {
					r.Status.ExitVisible = false
					if r.Status.Self != nil {
						r.Status.Self.ExitNode = false
					}
					for _, node := range r.Status.Peer {
						node.ExitNode = false
						node.ExitOption = false
						node.ExitToken = ""
					}
				}
			}
			if ctx.Err() != nil {
				return 0
			}
			if r.OK && c.Op == "status" {
				o.notePresented(r.Status)
			}
			if err := send(output, r); err != nil {
				return 3
			}
			if r.Code == codeLost || r.Code == codeOtherUser || r.Code == codeIncompatible || r.Code == codePolicy || c.Op == "open" && !r.OK || c.Op == "status" && !r.OK {
				return 3
			}
		}
	}
}
