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
type controlPrefs struct {
	WantRunning, LoggedOut *bool
	ControlURL             string
}
type confirmedContext struct {
	plan    controlplan.Context
	profile ownedProfile
}
type pendingControl struct {
	token   string
	intent  controlplan.Intent
	profile ownedProfile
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
func officialControlURL(s string) bool {
	return s == "https://controlplane.tailscale.com" || s == "https://login.tailscale.com"
}
func exactProfile(p ownedProfile, sid string) bool {
	return p.ID != "" && len(p.ID) <= 128 && p.LocalUserID == sid && sid != "" && p.NodeID != "" &&
		len(p.NodeID) <= 128 && officialControlURL(p.ControlURL)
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
	current, ok := readJSON[ownedProfile](o, currentProfileURL)
	if !ok || !exactProfile(current, initial.owner) {
		return out, false
	}
	// Both GET endpoints require the daemon's actual PermitWrite. No test mutation.
	list, ok := readJSON[[]ownedProfile](o, profileListURL)
	if !ok || len(list) != 1 || list[0] != current {
		return out, false
	}
	prefs, ok := readJSON[controlPrefs](o, prefsURL)
	if !ok || prefs.WantRunning == nil || prefs.LoggedOut == nil || *prefs.LoggedOut ||
		(prefs.ControlURL != "" && !officialControlURL(prefs.ControlURL)) {
		return out, false
	}
	if *prefs.WantRunning != (observed == 6) {
		return out, false
	}
	if observed == 6 {
		// Running profile must also be the actual local status node.
		status, fail := o.status(false)
		if fail != "" || status.Self == nil || status.Self.ID != current.NodeID || status.BackendState != "Running" {
			return out, false
		}
	}
	after, ok := readJSON[ownedProfile](o, currentProfileURL)
	if !ok || after != current || check() != initial || !o.active() || !o.daemonUnmanaged.Load() ||
		rev != o.rev.Load() || observed != o.lastState.Load() {
		return out, false
	}
	state := "Stopped"
	if observed == 6 {
		state = "Running"
	}
	out = confirmedContext{profile: current, plan: controlplan.Context{
		Version: o.expected, Session: o.sessionKey, Profile: current.ID, Owner: initial.owner,
		PolicyStamp: initial.stamp, Revision: rev, At: time.Now(), Alive: true, OrdinaryUser: true,
		WriteVerified: true, PolicyKnown: true, Unmanaged: true, NoCompetingGUI: true,
		OneOwnedProfile: true, OfficialControl: true, State: state, WantRunning: prefs.WantRunning, LoggedOut: prefs.LoggedOut,
	}}
	return out, true
}
func (o *observation) prepareConnection(connect bool, check checkControl) (*pendingControl, string) {
	context, ok := o.connectionContext(check)
	if !ok || connect != (context.plan.State == "Stopped") {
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
	return &pendingControl{token: token, intent: intent, profile: context.profile}, ""
}

func (o *observation) commitConnection(pending *pendingControl, token string, check checkControl) string {
	if pending == nil || !validControlToken(token) || pending.token != token {
		return codeControlDenied
	}
	context, ok := o.connectionContext(check)
	if !ok || context.profile != pending.profile {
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
	current, ok := readJSON[ownedProfile](o, currentProfileURL)
	if !ok || current != pending.profile || check() != (controlEvidence{owner: i.Owner, stamp: i.PolicyStamp}) ||
		!o.active() || !o.daemonUnmanaged.Load() {
		return codeControlUnknown
	}
	// Preference accepted, not a claim that tunneled routes/connectivity are ready.
	// The next normal status read displays the actual watcher state.
	return ""
}
