// SPDX-License-Identifier: BSD-3-Clause
//
// Package entryplan is a pure, fail-closed contract. The private bridge invokes
// it with independently verified named-pipe observations; it has no LocalAPI,
// browser, official service or profile side effects by itself. The adapter
// must obtain these proofs from the verified actor, never from UI input.
package entryplan

import (
	"crypto/sha256"
	"encoding/json"
	"errors"
	"io"
	"net/netip"
	"net/url"
	"strings"
	"time"
)

var ErrDenied = errors.New("entry or exit operation not verified")

// Scope binds the observed identity, not merely a display name. A NeedsLogin
// profile may lack live self/peer data; the stable persisted node and account
// still must be the single profile owned by this actor.
type Scope struct {
	Session, Profile, OwnerSID, PolicyStamp string
	ProfileNode, AccountStamp, TailnetStamp string
	NodeEpoch, StableTailnetStamp           string // running status only; no fabricated values in NeedsLogin
}

type Witness struct {
	Scope                                                                 Scope
	Version, State                                                        string
	At                                                                    time.Time
	Revision                                                              uint64
	Alive, OrdinaryUser, PermitWrite, LocalPolicyEmpty, DaemonPolicyEmpty bool
	SingleOwnedProfile, OfficialControl, NoCompetitor, IdentityVerified   bool
	WantRunning, LoggedOut                                                *bool
}

func opaque(s string) bool {
	if len(s) == 0 || len(s) > 196 {
		return false
	}
	for _, r := range s {
		if !(r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r >= '0' && r <= '9' || r == '-' || r == '_' || r == '.') {
			return false
		}
	}
	return true
}
func (w Witness) valid(now time.Time, state string) bool {
	t := now.Sub(w.At)
	s := w.Scope
	return (w.Version == "1.104.6" || w.Version == "1.106.7") && w.State == state &&
		t >= 0 && t <= 2*time.Second && w.Revision > 0 && w.Alive &&
		w.OrdinaryUser && w.PermitWrite && w.LocalPolicyEmpty && w.DaemonPolicyEmpty &&
		w.SingleOwnedProfile && w.OfficialControl && w.NoCompetitor && w.IdentityVerified &&
		opaque(s.Session) && opaque(s.Profile) && opaque(s.OwnerSID) && opaque(s.PolicyStamp) &&
		opaque(s.ProfileNode) && opaque(s.AccountStamp) && opaque(s.TailnetStamp) &&
		(state != "Running" || opaque(s.NodeEpoch) && opaque(s.StableTailnetStamp)) &&
		w.WantRunning != nil && *w.WantRunning && w.LoggedOut != nil && !*w.LoggedOut
}

// Sensitive auth URL only held in memory; errors and default diagnostics never
// expose it. A future transport must not project URLs, query strings or raw
// status/events into diagnostics, telemetry, public IPC, or persistence.
type authURL struct{ value string }

func (authURL) String() string               { return "[redacted official login URL]" }
func (authURL) GoString() string             { return "[redacted official login URL]" }
func (authURL) MarshalJSON() ([]byte, error) { return []byte("null"), nil }
func (u authURL) seal() [32]byte             { return sha256.Sum256([]byte(u.value)) }

func canonicalAuthURL(raw string) (authURL, bool) {
	if len(raw) > 2048 {
		return authURL{}, false
	}
	for _, r := range raw {
		if r < 0x21 || r > 0x7e || r == '\\' {
			return authURL{}, false
		}
	}
	u, e := url.Parse(raw)
	if e != nil || u.Scheme != "https" || u.User != nil || u.Opaque != "" || u.Fragment != "" || u.RawFragment != "" ||
		u.RawPath != "" || u.RawQuery != "" || u.ForceQuery || strings.Contains(raw, "#") {
		return authURL{}, false
	}
	// Only the two observed official SaaS hosts, no wildcard, credentials,
	// explicit port, percent escapes, or redirect/query parameter. Legitimate
	// future formats require review instead of silently broadening the allowlist.
	if u.Host != "login.tailscale.com" && u.Host != "controlplane.tailscale.com" {
		return authURL{}, false
	}
	t := strings.TrimPrefix(u.Path, "/a/")
	if t == u.Path || !opaque(t) || strings.Contains(t, ".") || raw != "https://"+u.Host+"/a/"+t {
		return authURL{}, false
	}
	return authURL{raw}, true
}

// The watch adapter may validate the URL shape without projecting it.
func IsOfficialAuthURL(raw string) bool { _, ok := canonicalAuthURL(raw); return ok }

type LoginObservation struct {
	Witness       Witness
	HaveNodeKey   bool
	Sequence      uint64
	NoticeAt      time.Time
	status, watch authURL
}

func (LoginObservation) String() string               { return "[redacted login observation]" }
func (LoginObservation) GoString() string             { return "[redacted login observation]" }
func (LoginObservation) MarshalJSON() ([]byte, error) { return []byte("null"), nil }

// ObserveExistingLogin accepts only an already-existing official auth URL seen
// in the current watch and matching fresh status. The watch event can be the
// initial NeedsLogin notification; it is not proof that a new login occurred.
// This is deliberately NOT a request to /login-interactive or /start.
func ObserveExistingLogin(w Witness, haveNodeKey bool, sequence uint64, noticeAt time.Time, statusURL, watchURL string, now time.Time) (LoginObservation, error) {
	a, ok := canonicalAuthURL(statusURL)
	b, bok := canonicalAuthURL(watchURL)
	age := now.Sub(noticeAt)
	if !w.valid(now, "NeedsLogin") || !haveNodeKey || sequence == 0 || age < 0 || age > 30*time.Second || !ok || !bok || a.seal() != b.seal() {
		return LoginObservation{}, ErrDenied
	}
	return LoginObservation{Witness: w, HaveNodeKey: haveNodeKey, Sequence: sequence, NoticeAt: noticeAt, status: a, watch: b}, nil
}

// User first selects the existing profile's official login opening. A second
// fresh check at explicit consent must still match. Completion may change the
// profile's identity and WantRunning; no same-account success claim is possible.
type LoginPermit struct {
	scope              Scope
	revision, sequence uint64
	seal               [32]byte
	created            time.Time
	used               bool
}

func (*LoginPermit) String() string               { return "[one-use login permit]" }
func (*LoginPermit) GoString() string             { return "[one-use login permit]" }
func (*LoginPermit) MarshalJSON() ([]byte, error) { return []byte("null"), nil }
func FreezeLogin(o LoginObservation, now time.Time) (*LoginPermit, error) {
	if !o.Witness.valid(now, "NeedsLogin") || !o.HaveNodeKey || o.Sequence == 0 || now.Sub(o.NoticeAt) < 0 || now.Sub(o.NoticeAt) > 30*time.Second ||
		o.status.value == "" || o.watch.value == "" || o.status.seal() != o.watch.seal() {
		return nil, ErrDenied
	}
	return &LoginPermit{o.Witness.Scope, o.Witness.Revision, o.Sequence, o.status.seal(), now, false}, nil
}

// No real launcher is supplied by this package. Once attempted, even a failed
// browser handoff consumes the permit. A future adapter must run this in its
// serial command loop, through the system-browser path after explicit consent.
func (p *LoginPermit) Handoff(o LoginObservation, now time.Time, confirmed bool, open func(string) bool) bool {
	if p == nil || p.used {
		return false
	}
	p.used = true
	age := now.Sub(p.created)
	if !confirmed || open == nil || age < 0 || age > 30*time.Second || !o.Witness.valid(now, "NeedsLogin") ||
		o.Witness.Scope != p.scope || o.Witness.Revision != p.revision || o.Sequence != p.sequence ||
		!o.HaveNodeKey || now.Sub(o.NoticeAt) < 0 || now.Sub(o.NoticeAt) > 30*time.Second ||
		o.status.value == "" || p.seal != o.status.seal() || p.seal != o.watch.seal() {
		return false
	}
	return open(o.status.value) // handed off only, never authenticated/connected.
}

// ExitPrefs is intentionally constructed from exact JSON representation. The
// official ExitNodeID and ExitNodeIP fields are non-omitempty. AutoExitNode is
// omitempty (absence means no automatic selection); AdvertiseRoutes is a
// non-omitempty slice whose JSON null is a known empty list.
type ExitPrefs struct {
	ID    string
	valid bool
}

func object(data []byte, max int) (map[string]json.RawMessage, bool) {
	if len(data) == 0 || len(data) > max {
		return nil, false
	}
	d := json.NewDecoder(strings.NewReader(string(data)))
	token, e := d.Token()
	if e != nil || token != json.Delim('{') {
		return nil, false
	}
	m := map[string]json.RawMessage{}
	seen := map[string]bool{}
	for d.More() {
		v, e := d.Token()
		k, ok := v.(string)
		if e != nil || !ok || seen[strings.ToLower(k)] {
			return nil, false
		}
		seen[strings.ToLower(k)] = true
		var r json.RawMessage
		if d.Decode(&r) != nil {
			return nil, false
		}
		m[k] = r
	}
	token, e = d.Token()
	if e != nil || token != json.Delim('}') {
		return nil, false
	}
	if _, e = d.Token(); e != io.EOF {
		return nil, false
	}
	return m, true
}
func stringField(m map[string]json.RawMessage, k string) (string, bool) {
	raw, exists := m[k]
	var s *string
	if !exists || json.Unmarshal(raw, &s) != nil || s == nil {
		return "", false
	}
	return *s, true
}
func ParseExitPrefs(data []byte) (ExitPrefs, error) {
	m, ok := object(data, 256<<10)
	if !ok {
		return ExitPrefs{}, ErrDenied
	}
	id, a := stringField(m, "ExitNodeID")
	ip, b := stringField(m, "ExitNodeIP")
	// Both versions' unresolved sentinel is auto:any. Reject every nonopaque
	// current ID and any old IP, including cases not resolved by the daemon.
	if !a || !b || ip != "" || (id != "" && !opaque(id)) {
		return ExitPrefs{}, ErrDenied
	}
	if raw, exists := m["AutoExitNode"]; exists {
		var auto *string
		if json.Unmarshal(raw, &auto) != nil || auto == nil || *auto != "" {
			return ExitPrefs{}, ErrDenied
		}
	}
	routes, exists := m["AdvertiseRoutes"]
	var values []string
	if !exists || json.Unmarshal(routes, &values) != nil {
		return ExitPrefs{}, ErrDenied
	}
	for _, v := range values {
		p, e := netip.ParsePrefix(v)
		if e != nil || p.Bits() == 0 || p != p.Masked() {
			return ExitPrefs{}, ErrDenied
		}
	}
	return ExitPrefs{ID: id, valid: true}, nil
}

type Peer struct {
	StableID, Token, KeyStamp       string
	Self, Hidden, Shared, Expired   bool
	InMap, Option, Online, Selected *bool
}
type ExitObservation struct {
	Witness Witness
	Prefs   ExitPrefs
	Peers   []Peer
	// Proof of correspondence to the status's real Self/node key, user, and
	// CurrentTailnet, and complete visible status at the same watch revision.
	SameSelf, CompleteStatus bool
}

func (o ExitObservation) valid(now time.Time) bool {
	if !o.Witness.valid(now, "Running") || !o.Prefs.valid || !o.SameSelf || !o.CompleteStatus || len(o.Peers) > 2000 {
		return false
	}
	ids, tokens := map[string]bool{}, map[string]bool{}
	selected := ""
	for _, p := range o.Peers {
		if !opaque(p.StableID) || !opaque(p.Token) || !opaque(p.KeyStamp) || ids[p.StableID] || tokens[p.Token] || p.Selected == nil {
			return false
		}
		ids[p.StableID] = true
		tokens[p.Token] = true
		if *p.Selected {
			if p.Self || p.Hidden || p.Shared || p.InMap == nil || !*p.InMap || selected != "" {
				return false
			}
			selected = p.StableID
		}
	}
	return selected == o.Prefs.ID // unknown/unresolved/missing or disagreeing observed exit blocks all writes
}
func (o ExitObservation) eligible(token string) (Peer, bool) {
	for _, p := range o.Peers {
		if p.Token == token && !p.Self && !p.Hidden && !p.Shared && !p.Expired &&
			p.InMap != nil && *p.InMap && p.Option != nil && *p.Option && p.Online != nil && *p.Online {
			return p, true
		}
	}
	return Peer{}, false
}

type ExitAction string

const (
	SelectExit ExitAction = "select"
	ClearExit  ExitAction = "clear"
)

type ExitPermit struct {
	action                            ExitAction
	scope                             Scope
	revision                          uint64
	previous, target, keyStamp, token string
	created                           time.Time
	used, issued                      bool
}
type ExitRequest struct {
	Method, Path string
	Body         []byte
}

func (o ExitObservation) selected(token string) (Peer, bool) {
	for _, p := range o.Peers {
		if p.Token == token && p.StableID == o.Prefs.ID && o.Prefs.ID != "" &&
			!p.Self && !p.Hidden && !p.Shared && p.InMap != nil && *p.InMap && p.Selected != nil && *p.Selected {
			return p, true
		}
	}
	return Peer{}, false
}

// Even clearing an offline selected exit requires its explicit UI action and
// matching selected peer token. Absent/empty token can never mean clear.
func FreezeExit(o ExitObservation, action ExitAction, token string, now time.Time) (*ExitPermit, error) {
	if !o.valid(now) || !opaque(token) {
		return nil, ErrDenied
	}
	var peer Peer
	var ok bool
	target := ""
	switch action {
	case SelectExit:
		peer, ok = o.eligible(token)
		target = peer.StableID
	case ClearExit:
		peer, ok = o.selected(token)
	default:
		return nil, ErrDenied
	}
	if !ok || target == o.Prefs.ID {
		return nil, ErrDenied
	}
	return &ExitPermit{action: action, scope: o.Witness.Scope, revision: o.Witness.Revision, previous: o.Prefs.ID, target: target,
		keyStamp: peer.KeyStamp, token: token, created: now}, nil
}

// Request is produced once, after consent and fresh exact scope/selection
// checks, at the synthetic boundary. No transport/replay. Because previous Auto
// and IP are proven empty, send only ExitNodeID(Set). Both official versions
// normalize the already-empty auto field themselves; clear also clears prior
// exit selection per official edit semantics. No unrelated flags.
func (p *ExitPermit) Request(o ExitObservation, now time.Time, confirmed bool) (ExitRequest, error) {
	if p == nil || p.used {
		return ExitRequest{}, ErrDenied
	}
	p.used = true
	age := now.Sub(p.created)
	if !confirmed || age < 0 || age > 30*time.Second || !o.valid(now) || o.Witness.Scope != p.scope ||
		o.Witness.Revision != p.revision || o.Prefs.ID != p.previous {
		return ExitRequest{}, ErrDenied
	}
	var peer Peer
	var ok bool
	if p.action == SelectExit {
		peer, ok = o.eligible(p.token)
		ok = ok && peer.StableID == p.target
	} else if p.action == ClearExit {
		peer, ok = o.selected(p.token)
		ok = ok && p.target == ""
	}
	if !ok || peer.KeyStamp != p.keyStamp {
		return ExitRequest{}, ErrDenied
	}
	body, e := json.Marshal(struct {
		ExitNodeIDSet bool
		ExitNodeID    string
	}{true, p.target})
	if e != nil {
		return ExitRequest{}, ErrDenied
	}
	p.issued = true
	return ExitRequest{"PATCH", "/localapi/v0/prefs", body}, nil
}

// Even a transport ACK is not evidence of a changed preference or usable route.
// A later same-identity fresh observed preference is all this function confirms.
func (p *ExitPermit) Observed(o ExitObservation, now time.Time, acknowledged bool) bool {
	if p == nil || !p.issued || !acknowledged || !o.valid(now) || o.Witness.Scope != p.scope || o.Witness.Revision < p.revision || o.Prefs.ID != p.target {
		return false
	}
	if p.target == "" {
		return true
	}
	peer, ok := o.eligible(p.token)
	return ok && peer.StableID == p.target && peer.KeyStamp == p.keyStamp
}
