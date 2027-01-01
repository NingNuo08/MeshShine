// SPDX-License-Identifier: BSD-3-Clause
//
// Package controlplan describes the proposed stage-2 contract. This package
// is intentionally NOT imported by the shipping preview. It has no transport,
// LocalAPI client, file access, system settings or browser launcher.
package controlplan

import (
	"encoding/json"
	"errors"
	"net/url"
	"strings"
	"time"
)

type Action string

const (
	Connect    Action = "connect"
	Disconnect Action = "disconnect"
	SelectExit Action = "select-exit"
	ClearExit  Action = "clear-exit"
	Login      Action = "login"
)

var (
	ErrUnverified = errors.New("control context is not verified")
	ErrStale      = errors.New("confirmed context changed or expired")
	ErrDenied     = errors.New("control is unavailable in this state")
	ErrTarget     = errors.New("exit node is not a uniquely eligible visible peer")
	ErrURL        = errors.New("login URL is not verified for this request")
)

// The reviewed WantRunning contract is identical in v1.104.6 and v1.106.7.
// The production adapter permits only Connect/Disconnect, with fresh policy proof.
// Other actions remain planning contracts, never callable by the production bridge.
// Everything here is supplied by a future adapter, not by arbitrary UI input.
type Context struct {
	Version, Session, Profile, Owner, PolicyStamp              string
	Revision                                                   uint64
	At                                                         time.Time
	Alive, OrdinaryUser, WriteVerified, PolicyKnown, Unmanaged bool
	NoCompetingGUI                                             bool // Passive preflight; never stop another GUI.
	OneOwnedProfile                                            bool // Conservative initial control scope; no auto-switch/new profile.
	OfficialControl                                            bool
	State                                                      string
	WantRunning, LoggedOut                                     *bool
	ExitSelectionKnown                                         bool
	ExitSelected                                               bool
	Peers                                                      []Peer
}

type Peer struct {
	Token, StableID                             string // opaque UI token, actual upstream ID kept inside bridge
	IsSelf, Hidden, Shared, Expired, ExitOption bool
	Online                                      *bool
}

// Intent is frozen by the explicit user confirmation. Session/Profile/Owner
// and policy/revision must match a freshly verified current context before
// any request may be constructed. No UI-provided HTTP method, path or JSON.
type Intent struct {
	Action                               Action
	ExitToken                            string
	Confirmed                            bool
	Session, Profile, Owner, PolicyStamp string
	Revision                             uint64
	At                                   time.Time
}

type Request struct {
	Method string
	Path   string
	Body   []byte
}

func opaque(v string) bool {
	if len(v) == 0 || len(v) > 196 {
		return false
	}
	for _, r := range v {
		if !(r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r >= '0' && r <= '9' || r == '_' || r == '-' || r == '.') {
			return false
		}
	}
	return true
}

func ready(c Context, now time.Time) bool {
	// PermitWrite is established through a successful official read of
	// /profiles/current (which is write-permission gated), never by an
	// attempted configuration mutation. Unknown or managed policy denies.
	age := now.Sub(c.At)
	return (c.Version == "1.106.7" || c.Version == "1.104.6") && c.Alive && c.OrdinaryUser && c.WriteVerified && c.PolicyKnown && c.Unmanaged &&
		c.NoCompetingGUI && c.OneOwnedProfile && c.OfficialControl && opaque(c.Session) && opaque(c.Profile) &&
		opaque(c.Owner) && opaque(c.PolicyStamp) && c.Revision != 0 && age >= 0 && age <= 2*time.Second &&
		c.WantRunning != nil && c.LoggedOut != nil
}

func Freeze(a Action, token string, c Context, now time.Time) (Intent, error) {
	if !ready(c, now) {
		return Intent{}, ErrUnverified
	}
	if a != Connect && a != Disconnect && a != SelectExit && a != ClearExit && a != Login {
		return Intent{}, ErrDenied
	}
	if a == SelectExit && !opaque(token) || a != SelectExit && token != "" {
		return Intent{}, ErrTarget
	}
	// The caller may present this frozen intent in a confirmation dialog.
	// Only explicit consent marks Confirmed in the future UI.
	return Intent{Action: a, ExitToken: token, Session: c.Session, Profile: c.Profile, Owner: c.Owner,
		PolicyStamp: c.PolicyStamp, Revision: c.Revision, At: now}, nil
}

func Prepare(i Intent, c Context, now time.Time) (Request, error) {
	if !ready(c, now) {
		return Request{}, ErrUnverified
	}
	if !i.Confirmed || now.Sub(i.At) < 0 || now.Sub(i.At) > 30*time.Second || i.Session != c.Session ||
		i.Profile != c.Profile || i.Owner != c.Owner || i.PolicyStamp != c.PolicyStamp || i.Revision != c.Revision {
		return Request{}, ErrStale
	}
	switch i.Action {
	case Connect:
		if c.State != "Stopped" || *c.WantRunning || *c.LoggedOut || i.ExitToken != "" {
			return Request{}, ErrDenied
		}
		return prefs(map[string]any{"WantRunningSet": true, "WantRunning": true})
	case Disconnect:
		if c.State != "Running" || !*c.WantRunning || *c.LoggedOut || i.ExitToken != "" {
			return Request{}, ErrDenied
		}
		// A managed Always-On profile is never permitted by ready(), even if
		// policy would allow a disconnection reason. No synthesized override.
		return prefs(map[string]any{"WantRunningSet": true, "WantRunning": false})
	case SelectExit, ClearExit:
		if c.State != "Running" || !*c.WantRunning || *c.LoggedOut || !c.ExitSelectionKnown {
			return Request{}, ErrDenied
		}
		id := ""
		if i.Action == SelectExit {
			if !opaque(i.ExitToken) {
				return Request{}, ErrTarget
			}
			count := 0
			for _, p := range c.Peers {
				if p.Token == i.ExitToken {
					count++
					if !opaque(p.StableID) || p.IsSelf || p.Hidden || p.Shared || p.Expired || !p.ExitOption ||
						p.Online == nil || !*p.Online {
						return Request{}, ErrTarget
					}
					id = p.StableID
				}
			}
			if count != 1 {
				return Request{}, ErrTarget
			}
		} else if i.ExitToken != "" || !c.ExitSelected {
			return Request{}, ErrDenied
		}
		// Exactly the official explicit exit preference fields: selection by
		// stable node ID, clear old IP/auto selection; leave LAN, DNS, routes,
		// advertising, credentials and every unrelated pref untouched.
		return prefs(map[string]any{"ExitNodeIDSet": true, "ExitNodeID": id,
			"ExitNodeIPSet": true, "ExitNodeIP": "", "AutoExitNodeSet": true, "AutoExitNode": ""})
	case Login:
		// The backend must already be initialized. NoState can have b.cc nil.
		// No automatic /start, profile creation, account switch or auth key.
		// An existing owned profile in NeedsLogin is the only first-stage case.
		if c.State != "NeedsLogin" || i.ExitToken != "" {
			return Request{}, ErrDenied
		}
		return Request{Method: "POST", Path: "/localapi/v0/login-interactive"}, nil
	default:
		return Request{}, ErrDenied
	}
}

func prefs(fields map[string]any) (Request, error) {
	b, err := json.Marshal(fields)
	if err != nil {
		return Request{}, ErrDenied
	}
	return Request{Method: "PATCH", Path: "/localapi/v0/prefs", Body: b}, nil
}

// Verify an official preference result only after refreshing the same
// scope. This says "requested preference confirmed", not "all network
// traffic reaches the desired exit". No rollback/retry against a new scope.
type Result struct {
	Session, Profile, Owner, PolicyStamp string
	Alive, Known                         bool
	State                                string
	WantRunning                          *bool
	ExitID, ExitIP, AutoExit             string
}

func VerifiedPreference(i Intent, q Request, result Result) bool {
	if !result.Alive || !result.Known || result.Session != i.Session || result.Profile != i.Profile ||
		result.Owner != i.Owner || result.PolicyStamp != i.PolicyStamp || q.Method != "PATCH" || q.Path != "/localapi/v0/prefs" {
		return false
	}
	var patch map[string]any
	if json.Unmarshal(q.Body, &patch) != nil {
		return false
	}
	switch i.Action {
	case Connect, Disconnect:
		return result.WantRunning != nil && len(patch) == 2 && patch["WantRunningSet"] == true &&
			patch["WantRunning"] == *result.WantRunning && *result.WantRunning == (i.Action == Connect)
	case SelectExit, ClearExit:
		id, ok := patch["ExitNodeID"].(string)
		return ok && len(patch) == 6 && patch["ExitNodeIDSet"] == true && patch["ExitNodeIPSet"] == true && patch["ExitNodeIP"] == "" &&
			patch["AutoExitNodeSet"] == true && patch["AutoExitNode"] == "" && result.ExitID == id && result.ExitIP == "" && result.AutoExit == ""
	}
	return false
}

// Login URL is a one-use in-memory capability. It is only accepted from a
// new WatchIPNBus event after the explicit login request was accepted, on the
// same live profile/session and policy. Never store/print the URL or open it
// automatically. The caller must ask the user to open the verified host in
// the system browser; login may start VPN and switch matching profile.
type LoginAttempt struct {
	Session, Profile, Owner, PolicyStamp string
	Baseline                             uint64
	Started                              time.Time
	Accepted                             bool
	used                                 bool
}
type LoginNotice struct {
	Session, Profile, Owner, PolicyStamp string
	Sequence                             uint64
	At                                   time.Time
	Alive                                bool
	URL                                  string
}

func (a *LoginAttempt) Consume(n LoginNotice, now time.Time) (string, error) {
	if a == nil || !a.Accepted || a.used || !n.Alive || n.Session != a.Session || n.Profile != a.Profile ||
		n.Owner != a.Owner || n.PolicyStamp != a.PolicyStamp || n.Sequence <= a.Baseline ||
		n.At.Before(a.Started) || n.At.After(now) || now.Sub(a.Started) < 0 || now.Sub(a.Started) > 2*time.Minute ||
		now.Sub(n.At) > 30*time.Second {
		return "", ErrURL
	}
	u, ok := officialAuthURL(n.URL)
	if !ok {
		return "", ErrURL
	}
	a.used = true
	return u, nil
}

func printable(s string) bool {
	for _, r := range s {
		if r < 0x21 || r > 0x7e || r == '\\' {
			return false
		}
	}
	return true
}
func officialAuthURL(raw string) (string, bool) {
	if len(raw) < 12 || len(raw) > 2048 || !printable(raw) {
		return "", false
	}
	u, err := url.Parse(raw)
	if err != nil || u.Scheme != "https" || u.User != nil || u.Opaque != "" || u.Fragment != "" || u.RawPath != "" ||
		(u.Port() != "" && u.Port() != "443") {
		return "", false
	}
	h := strings.ToLower(u.Hostname())
	// Both official SaaS auth URL hosts are present in upstream
	// TestValidPopBrowserURL. This preview declines custom control planes.
	if h != "login.tailscale.com" && h != "controlplane.tailscale.com" {
		return "", false
	}
	token := strings.TrimPrefix(u.Path, "/a/")
	if token == u.Path || !opaque(token) || strings.Contains(token, ".") {
		return "", false
	}
	decoded, err := url.QueryUnescape(u.RawQuery)
	if err != nil || decoded != "" && !printable(decoded) {
		return "", false
	}
	return raw, true
}
