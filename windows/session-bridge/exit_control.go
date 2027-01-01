// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"time"

	"meshshine.local/windows-session/entryplan"
)

type entryResponses struct {
	gate                         entryplan.PassiveGate
	profile, list, prefs, status []byte
	evidence                     controlEvidence
}

// Never starts a session. Every response comes from the pre-existing pinned
// named-pipe HTTP client and the successful profile reads prove PermitWrite.
// Freeze the watch generation and verify both ends of the short read interval.
// No assumptions about an account or route are accepted from the UI.
func (o *observation) entryResponses(check checkControl, state int32) (entryResponses, bool) {
	var out entryResponses
	if check == nil || !o.active() || !o.daemonUnmanaged.Load() || o.lastState.Load() != state || (state != 6 && state != 2) {
		return out, false
	}
	start := time.Now()
	rev := o.rev.Load()
	initial := check()
	if initial.owner == "" || initial.stamp == "" {
		return out, false
	}
	get := func(path string, limit int) ([]byte, bool) {
		if !o.active() || o.rev.Load() != rev || o.lastState.Load() != state || time.Since(start) > 2*time.Second {
			return nil, false
		}
		d, fail := o.query(http.MethodGet, path, limit, 1500*time.Millisecond)
		return d, fail == "" && len(d) > 0
	}
	current, ok := get(currentProfileURL, controlLimit)
	if !ok {
		return out, false
	}
	list, ok := get(profileListURL, controlLimit)
	if !ok {
		return out, false
	}
	prefs, ok := get(prefsURL, controlLimit)
	if !ok {
		return out, false
	}
	status, ok := get(statusURL, maxStatus)
	if !ok {
		return out, false
	}
	currentAgain, ok := get(currentProfileURL, controlLimit)
	if !ok || !bytes.Equal(current, currentAgain) {
		return out, false
	}
	prefsAgain, ok := get(prefsURL, controlLimit)
	if !ok || !bytes.Equal(prefs, prefsAgain) {
		return out, false
	}
	if check() != initial || !o.active() || !o.daemonUnmanaged.Load() || o.rev.Load() != rev ||
		o.lastState.Load() != state || time.Since(start) > 2*time.Second {
		return out, false
	}
	stateName := "Running"
	if state == 2 {
		stateName = "NeedsLogin"
	}
	return entryResponses{
		gate: entryplan.PassiveGate{Session: o.sessionKey, OwnerSID: initial.owner, PolicyStamp: initial.stamp,
			Version: o.expected, WatchState: stateName, At: start, Revision: rev, Alive: true, Ordinary: true, PermitWrite: true,
			LocalPolicyEmpty: true, DaemonPolicyEmpty: true, NoCompetitor: true},
		profile: current, list: list, prefs: prefs, status: status, evidence: initial,
	}, true
}

type pendingExit struct {
	token    string
	permit   *entryplan.ExitPermit
	identity observedIdentity
	target   string
	clear    bool
	revision uint64
	began    time.Time
	evidence controlEvidence
}

func presentedExitPeer(s *outputStatus, token string, clear bool) *outputPeer {
	if s == nil || s.BackendState != "Running" || !validControlToken(token) {
		return nil
	}
	for _, p := range s.Peer {
		if p.ExitToken == token && ((clear && p.ExitNode) || (!clear && !p.ExitNode && p.ExitOption)) {
			return p
		}
	}
	return nil
}
func (o *observation) exitSnapshot(check checkControl) (entryResponses, entryplan.ExitObservation, *outputStatus, bool) {
	raw, ok := o.entryResponses(check, 6)
	if !ok {
		return raw, entryplan.ExitObservation{}, nil, false
	}
	x, e := entryplan.ObserveExitResponses(raw.gate, raw.profile, raw.list, raw.prefs, raw.status, time.Now())
	if e != nil {
		return raw, x, nil, false
	}
	s, e := project(raw.status, o.expected, true)
	return raw, x, s, e == nil && s != nil && s.BackendState == "Running"
}
func (o *observation) prepareExit(clear bool, peerToken string, check checkControl, showExit bool) (*pendingExit, string) {
	if !showExit || !o.active() || o.presentedTime.IsZero() || time.Since(o.presentedTime) > 5*time.Second ||
		o.presentedRev != o.rev.Load() || o.presentedState != "Running" {
		return nil, codeControlDenied
	}
	clicked := presentedExitPeer(o.presentedStatus, peerToken, clear)
	if clicked == nil {
		return nil, codeControlDenied
	}
	previous, rev := o.presentedIdentity, o.presentedRev
	raw, x, s, ok := o.exitSnapshot(check)
	current := presentedExitPeer(s, peerToken, clear)
	if !ok || current == nil || current.ID != clicked.ID || current.PublicKey != clicked.PublicKey ||
		raw.gate.Revision != rev || statusIdentity(s) != previous {
		return nil, codeControlDenied
	}
	action := entryplan.SelectExit
	target := clicked.ID
	if clear {
		action = entryplan.ClearExit
		target = ""
	}
	now := time.Now()
	permit, e := entryplan.FreezeExit(x, action, peerToken, now)
	if e != nil {
		return nil, codeControlDenied
	}
	token, e := newControlToken()
	if e != nil {
		return nil, codeControlDenied
	}
	return &pendingExit{token: token, permit: permit, identity: previous, target: target, clear: clear, revision: rev, began: now, evidence: raw.evidence}, ""
}
func (o *observation) commitExit(p *pendingExit, token string, check checkControl, showExit bool) string {
	if p == nil || !showExit || !validControlToken(token) || p.token != token {
		return codeControlDenied
	}
	raw, x, s, ok := o.exitSnapshot(check)
	if !ok || statusIdentity(s) != p.identity || raw.evidence != p.evidence || raw.gate.Revision != p.revision {
		return codeControlDenied
	}
	q, e := p.permit.Request(x, time.Now(), true)
	// Defense in depth: the imported pure contract cannot expand the live
	// endpoint or mask. Clear is explicit and already bound to selected peer.
	want, _ := json.Marshal(struct {
		ExitNodeIDSet bool
		ExitNodeID    string
	}{true, p.target})
	if e != nil || q.Method != http.MethodPatch || q.Path != "/localapi/v0/prefs" || !bytes.Equal(q.Body, want) ||
		(p.clear != (p.target == "")) || check() != p.evidence ||
		!o.active() || !o.daemonUnmanaged.Load() || o.rev.Load() != p.revision ||
		time.Since(raw.gate.At) > 2*time.Second || time.Since(p.began) > 30*time.Second {
		return codeControlDenied
	}
	ack, fail := o.queryPayload(http.MethodPatch, prefsURL, want, controlLimit, 3*time.Second)
	if fail != "" {
		return codeControlUnknown
	} // never replay a lost or ambiguous response
	returned, e := entryplan.ParseExitPrefs(ack)
	if e != nil || returned.ID != p.target {
		return codeControlUnknown
	}
	// A successful HTTP status is insufficient. Re-read actual official prefs,
	// selected status, identity and policy on this same live session. No write retry.
	post, result, st, ok := o.exitSnapshot(check)
	if !ok || post.evidence != p.evidence || statusIdentity(st) != p.identity ||
		!p.permit.Observed(result, time.Now(), true) {
		return codeControlUnknown
	}
	return ""
}
