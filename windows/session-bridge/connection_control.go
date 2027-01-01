// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"bytes"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"time"

	"meshshine.local/windows-session/controlplan"
)

const currentProfileURL = localHost + "/localapi/v0/profiles/current"
const profileListURL = localHost + "/localapi/v0/profiles/"
const prefsURL = localHost + "/localapi/v0/prefs"
const controlLimit = 256 << 10

type controlEvidence struct{ owner, stamp string }
type checkControl func() controlEvidence

type ownedProfile struct {
	ID, LocalUserID, NodeID, ControlURL string
}

// Official non-omitempty fields must be present. Missing/null cannot silently
// be treated as the explicit empty preference that means the default hosted control.
type wireProfile struct {
	ID, LocalUserID, NodeID string
	ControlURL              *string
}
type controlPrefs struct {
	WantRunning, LoggedOut *bool
	ControlURL             *string
}
type observedIdentity struct {
	selfID, key string
	user        uint64
	network     tailnet
}
type confirmedContext struct {
	plan     controlplan.Context
	profile  ownedProfile
	identity observedIdentity
}
type pendingControl struct {
	token    string
	intent   controlplan.Intent
	profile  ownedProfile
	identity observedIdentity
}

func nonNull(raw json.RawMessage) bool {
	return len(raw) > 0 && !bytes.Equal(bytes.TrimSpace(raw), []byte("null"))
}
func emptyDaemonPolicy(raw json.RawMessage) bool {
	if !nonNull(raw) {
		return false
	}
	var envelope map[string]json.RawMessage
	if json.Unmarshal(raw, &envelope) != nil || envelope == nil {
		return false
	}
	for k := range envelope {
		if k != "Summary" && k != "Settings" {
			return false
		}
	}
	if summary, ok := envelope["Summary"]; ok {
		var fields map[string]json.RawMessage
		if json.Unmarshal(summary, &fields) != nil || fields == nil {
			return false
		}
	}
	settings, ok := envelope["Settings"]
	if !ok {
		return true
	} // Official empty Snapshot omits Settings.
	var keys map[string]json.RawMessage
	return json.Unmarshal(settings, &keys) == nil && keys != nil && len(keys) == 0
}
func validControlToken(token string) bool {
	if len(token) != 64 {
		return false
	}
	for _, r := range token {
		if !(r >= '0' && r <= '9' || r >= 'a' && r <= 'f') {
			return false
		}
	}
	return true
}
func newControlToken() (string, error) {
	var raw [32]byte
	if _, err := rand.Read(raw[:]); err != nil {
		return "", err
	}
	return hex.EncodeToString(raw[:]), nil
}

// Match the official Prefs.ControlURLOrDefault / IsLoginServerSynonym semantics
// in both reviewed versions; only an explicitly present empty value is default.
func officialControlURL(s *string) (string, bool) {
	if s == nil {
		return "", false
	}
	switch *s {
	case "", "https://controlplane.tailscale.com", "https://login.tailscale.com":
		return "https://controlplane.tailscale.com", true
	default:
		return "", false
	}
}
func exactProfile(p wireProfile, sid string) (ownedProfile, bool) {
	url, ok := officialControlURL(p.ControlURL)
	if !ok || p.ID == "" || len(p.ID) > 128 || sid == "" || p.LocalUserID != sid ||
		p.NodeID == "" || len(p.NodeID) > 128 {
		return ownedProfile{}, false
	}
	return ownedProfile{ID: p.ID, LocalUserID: p.LocalUserID, NodeID: p.NodeID, ControlURL: url}, true
}
func statusIdentity(s *outputStatus) observedIdentity {
	if s == nil || s.BackendState != "Running" || s.Self == nil || s.CurrentTailnet == nil {
		return observedIdentity{}
	}
	return observedIdentity{selfID: s.Self.ID, key: s.Self.PublicKey, user: s.Self.UserID, network: *s.CurrentTailnet}
}
func (o *observation) notePresented(s *outputStatus) {
	if s == nil {
		return
	}
	o.presentedStatus = s
	o.presentedState = s.BackendState
	o.presentedIdentity = statusIdentity(s)
	o.presentedRev = o.latestRev
	o.presentedTime = time.Now()
}
func readJSON[T any](o *observation, target string) (T, bool) {
	var out T
	data, fail := o.query(http.MethodGet, target, controlLimit, 1500*time.Millisecond)
	if fail != "" || len(data) == 0 || json.Unmarshal(data, &out) != nil {
		return out, false
	}
	return out, true
}

func (o *observation) connectionContext(check checkControl) (confirmedContext, bool) {
	var out confirmedContext
	if check == nil || !o.active() || !o.daemonUnmanaged.Load() {
		return out, false
	}
	rev := o.rev.Load()
	observed := o.lastState.Load()
	if observed != 4 && observed != 6 {
		return out, false
	}
	initial := check()
	if initial.owner == "" || initial.stamp == "" {
		return out, false
	}
	wire, ok := readJSON[wireProfile](o, currentProfileURL)
	current, valid := exactProfile(wire, initial.owner)
	if !ok || !valid {
		return out, false
	}
	// Both GET endpoints require the daemon's actual PermitWrite. No test mutation.
	list, ok := readJSON[[]wireProfile](o, profileListURL)
	if !ok || len(list) != 1 {
		return out, false
	}
	listed, valid := exactProfile(list[0], initial.owner)
	if !valid || listed != current {
		return out, false
	}
	prefs, ok := readJSON[controlPrefs](o, prefsURL)
	controlURL, known := officialControlURL(prefs.ControlURL)
	if !ok || !known || controlURL != current.ControlURL || prefs.WantRunning == nil || prefs.LoggedOut == nil || *prefs.LoggedOut {
		return out, false
	}
	if *prefs.WantRunning != (observed == 6) {
		return out, false
	}
	var identity observedIdentity
	if observed == 6 {
		// Running profile must also be the actual local status node.
		status, fail := o.status(false)
		if fail != "" || status.Self == nil || status.Self.ID != current.NodeID || status.BackendState != "Running" {
			return out, false
		}
		identity = statusIdentity(status)
	}
	afterWire, ok := readJSON[wireProfile](o, currentProfileURL)
	after, valid := exactProfile(afterWire, initial.owner)
	if !ok || !valid || after != current || check() != initial || !o.active() || !o.daemonUnmanaged.Load() ||
		rev != o.rev.Load() || observed != o.lastState.Load() {
		return out, false
	}
	state := "Stopped"
	if observed == 6 {
		state = "Running"
	}
	out = confirmedContext{profile: current, identity: identity, plan: controlplan.Context{
		Version: o.expected, Session: o.sessionKey, Profile: current.ID, Owner: initial.owner,
		PolicyStamp: initial.stamp, Revision: rev, At: time.Now(), Alive: true, OrdinaryUser: true,
		WriteVerified: true, PolicyKnown: true, Unmanaged: true, NoCompetingGUI: true,
		OneOwnedProfile: true, OfficialControl: true, State: state, WantRunning: prefs.WantRunning, LoggedOut: prefs.LoggedOut,
	}}
	return out, true
}
func (o *observation) prepareConnection(connect bool, check checkControl) (*pendingControl, string) {
	// Require the actual recently presented status from the same watch, not
	// a new profile that appeared between the user's refresh and preparation.
	if !o.active() || o.presentedTime.IsZero() || time.Since(o.presentedTime) > 5*time.Second ||
		o.presentedRev != o.rev.Load() {
		return nil, codeControlDenied
	}
	previous, previousRev := o.presentedIdentity, o.presentedRev
	wantedState := "Running"
	if connect {
		wantedState = "Stopped"
	}
	if o.presentedState != wantedState {
		return nil, codeControlDenied
	}
	context, ok := o.connectionContext(check)
	if !ok || context.plan.Revision != previousRev || context.plan.State != wantedState ||
		context.identity != previous {
		return nil, codeControlDenied
	}
	action := controlplan.Disconnect
	if connect {
		action = controlplan.Connect
	}
	intent, err := controlplan.Freeze(action, "", context.plan, time.Now())
	if err != nil {
		return nil, codeControlDenied
	}
	token, err := newControlToken()
	if err != nil {
		return nil, codeControlDenied
	}
	return &pendingControl{token: token, intent: intent, profile: context.profile, identity: context.identity}, ""
}

func (o *observation) commitConnection(pending *pendingControl, token string, check checkControl) string {
	if pending == nil || !validControlToken(token) || pending.token != token {
		return codeControlDenied
	}
	context, ok := o.connectionContext(check)
	if !ok || context.profile != pending.profile || context.identity != pending.identity {
		return codeControlDenied
	}
	// Only one explicit GUI confirmation can present this private one-use token.
	// Never accept a UI-provided profile, endpoint, body, or exit selection.
	i := pending.intent
	i.Confirmed = true
	q, err := controlplan.Prepare(i, context.plan, time.Now())
	desired := i.Action == controlplan.Connect
	want := []byte(`{"WantRunning":false,"WantRunningSet":true}`)
	if desired {
		want = []byte(`{"WantRunning":true,"WantRunningSet":true}`)
	}
	if err != nil || (i.Action != controlplan.Connect && i.Action != controlplan.Disconnect) ||
		q.Method != http.MethodPatch || q.Path != "/localapi/v0/prefs" || !bytes.Equal(q.Body, want) ||
		!o.active() || o.rev.Load() != i.Revision || !o.daemonUnmanaged.Load() {
		return codeControlDenied
	}
	// There is no daemon-wide compare-and-swap/GUI lock: this check only bounds
	// the decision window. A concurrent external same-SID actor can still race.
	if check() != (controlEvidence{owner: i.Owner, stamp: i.PolicyStamp}) || !o.active() ||
		o.rev.Load() != i.Revision || !o.daemonUnmanaged.Load() ||
		time.Since(context.plan.At) > 2*time.Second || time.Since(i.At) > 30*time.Second {
		return codeControlDenied
	}
	body, fail := o.queryPayload(http.MethodPatch, prefsURL, want, controlLimit, 3*time.Second)
	// A lost response does not prove that the preference was not changed.
	if fail != "" {
		return codeControlUnknown
	}
	var result controlPrefs
	if json.Unmarshal(body, &result) != nil || result.WantRunning == nil || *result.WantRunning != desired ||
		result.LoggedOut == nil || *result.LoggedOut {
		return codeControlUnknown
	}
	resultURL, known := officialControlURL(result.ControlURL)
	if !known || resultURL != pending.profile.ControlURL {
		return codeControlUnknown
	}
	currentWire, ok := readJSON[wireProfile](o, currentProfileURL)
	current, valid := exactProfile(currentWire, i.Owner)
	if !ok || !valid || current != pending.profile || check() != (controlEvidence{owner: i.Owner, stamp: i.PolicyStamp}) ||
		!o.active() || !o.daemonUnmanaged.Load() {
		return codeControlUnknown
	}
	// Preference accepted, not a claim that tunneled routes/connectivity are ready.
	// The next normal status read displays the actual watcher state.
	return ""
}
