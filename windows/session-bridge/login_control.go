// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"encoding/json"
	"strconv"
	"time"

	"meshshine.local/windows-session/entryplan"
)

// Only a watch notice belonging to this live NeedsLogin generation may seed
// the existing-link flow. No /login-interactive, /start, CLI or profile writes.
// Initial cached URLs can be old server-side; freshness below is observation
// freshness, never a promise that the link remains valid.
type loginNotice struct {
	raw                string
	sequence, revision uint64
	at                 time.Time
}

func (o *observation) captureLoginNotice(raw *string) {
	o.loginNotice.Store(nil)
	if raw == nil || !o.active() || o.lastState.Load() != 2 || !o.daemonUnmanaged.Load() ||
		!entryplan.IsOfficialAuthURL(*raw) {
		return
	}
	record := &loginNotice{raw: *raw, sequence: o.loginSequence.Add(1), revision: o.rev.Load(), at: time.Now()}
	o.loginNotice.Store(record)
}
func (o *observation) currentLoginNotice() *loginNotice {
	n := o.loginNotice.Load()
	if n == nil || !o.active() || o.lastState.Load() != 2 || !o.daemonUnmanaged.Load() || o.rev.Load() != n.revision ||
		time.Since(n.at) > 30*time.Second {
		return nil
	}
	return n
}
func loginStamp(x entryplan.LoginObservation) string {
	data, _ := json.Marshal(x.Witness.Scope)
	return digest(string(data) + "\x00" + strconv.FormatUint(x.Witness.Revision, 10) + "\x00" + strconv.FormatUint(x.Sequence, 10))
}
func (o *observation) loginSnapshot(check checkControl, n *loginNotice) (entryResponses, entryplan.LoginObservation, bool) {
	if n == nil || o.currentLoginNotice() != n {
		return entryResponses{}, entryplan.LoginObservation{}, false
	}
	raw, ok := o.entryResponses(check, 2)
	if !ok || raw.gate.Revision != n.revision || o.currentLoginNotice() != n {
		return raw, entryplan.LoginObservation{}, false
	}
	x, e := entryplan.ObserveLoginResponses(raw.gate, raw.profile, raw.list, raw.prefs, raw.status, n.sequence, n.at, n.raw, time.Now())
	return raw, x, e == nil && o.currentLoginNotice() == n
}
func (o *observation) availableLogin(check checkControl) string {
	n := o.currentLoginNotice()
	if n == nil || o.loginReserved {
		return ""
	}
	if o.examinedLogin == n.sequence {
		return o.loginStamp
	}
	// A bounded proof at most once per observed URL event. Actual user action
	// always obtains fresh independent evidence; this hint never grants write
	// or browser authority. Normal polling never transmits a raw auth URL.
	o.examinedLogin = n.sequence
	o.loginStamp = ""
	_, x, ok := o.loginSnapshot(check, n)
	if ok {
		o.loginStamp = loginStamp(x)
	}
	return o.loginStamp
}

type pendingLogin struct {
	token, stamp string
	permit       *entryplan.LoginPermit
	notice       *loginNotice
	evidence     controlEvidence
	began        time.Time
}

func (o *observation) prepareLogin(stamp string, check checkControl) (*pendingLogin, string) {
	n := o.currentLoginNotice()
	if n == nil || o.loginReserved || !validControlToken(stamp) ||
		o.presentedStatus == nil || o.presentedStatus.LoginStamp != stamp || o.presentedState != "NeedsLogin" ||
		o.presentedRev != o.rev.Load() || time.Since(o.presentedTime) > 5*time.Second {
		return nil, codeControlDenied
	}
	raw, x, ok := o.loginSnapshot(check, n)
	if !ok || loginStamp(x) != stamp {
		return nil, codeControlDenied
	}
	permit, e := entryplan.FreezeLogin(x, time.Now())
	if e != nil {
		return nil, codeControlDenied
	}
	token, e := newControlToken()
	if e != nil {
		return nil, codeControlDenied
	}
	// Reserve at most one handoff per entire foreground watch, including
	// cancelled/failed attempts or subsequent different URL events. The
	// already-issued private permit is separate; no replay of old links.
	o.loginReserved = true
	return &pendingLogin{token: token, stamp: stamp, permit: permit, notice: n, evidence: raw.evidence, began: time.Now()}, ""
}
func (o *observation) commitLogin(p *pendingLogin, token string, check checkControl) (string, string) {
	if p == nil || !validControlToken(token) || p.token != token || o.currentLoginNotice() != p.notice {
		return "", codeControlDenied
	}
	raw, x, ok := o.loginSnapshot(check, p.notice)
	if !ok || loginStamp(x) != p.stamp || raw.evidence != p.evidence || check() != p.evidence ||
		!o.active() || o.currentLoginNotice() != p.notice || time.Since(raw.gate.At) > 2*time.Second || time.Since(p.began) > 30*time.Second {
		return "", codeControlDenied
	}
	// The pure contract's one-use handoff yields only a URL to the *private*
	// parent IPC. Parent validates exact canonical HTTPS again and invokes the
	// system browser only for that explicit confirmation. No daemon mutation.
	value := ""
	if !p.permit.Handoff(x, time.Now(), true, func(u string) bool { value = u; return true }) ||
		!entryplan.IsOfficialAuthURL(value) || o.currentLoginNotice() != p.notice || !o.active() {
		return "", codeControlDenied
	}
	o.loginNotice.CompareAndSwap(p.notice, nil)
	return value, ""
}
