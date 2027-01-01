// SPDX-License-Identifier: BSD-3-Clause
package entryplan

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"strconv"
	"strings"
	"time"
)

// PassiveGate is intentionally not an implementation that decides system
// policy. A future serial named-pipe adapter must fill it from the existing
// signed-service check, actual ordinary SID, both policy scopes, watch and
// competing-client gate, and the status actually shown to the user. The raw
// response adapter below checks the data schema and cross-response identity.
type PassiveGate struct {
	Session, OwnerSID, PolicyStamp, Version, WatchState                             string
	At                                                                              time.Time
	Revision                                                                        uint64
	Alive, Ordinary, PermitWrite, LocalPolicyEmpty, DaemonPolicyEmpty, NoCompetitor bool
}
type owned struct {
	id, node, sid, domain, magic, control string
	user                                  int64
}

func host(s string) bool {
	if len(s) == 0 || len(s) > 253 {
		return false
	}
	for _, r := range s {
		if !(r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r >= '0' && r <= '9' || r == '-' || r == '.') {
			return false
		}
	}
	return true
}
func hash(s string) string { b := sha256.Sum256([]byte(s)); return hex.EncodeToString(b[:]) }
func controlURL(m map[string]json.RawMessage) (string, bool) {
	v, ok := stringField(m, "ControlURL")
	if !ok {
		return "", false
	}
	if v == "" || v == "https://login.tailscale.com" || v == "https://controlplane.tailscale.com" {
		return "https://controlplane.tailscale.com", true
	}
	return "", false
}
func decodeOwned(data []byte, owner string) (owned, bool) {
	var p owned
	m, ok := object(data, 256<<10)
	if !ok {
		return p, false
	}
	var sid, id, node string
	sid, sok := stringField(m, "LocalUserID")
	id, iok := stringField(m, "ID")
	node, nok := stringField(m, "NodeID")
	ctrl, cok := controlURL(m)
	if !sok || !iok || !nok || !cok || sid != owner || !opaque(sid) || !opaque(id) || !opaque(node) {
		return p, false
	}
	u, ok := object(m["UserProfile"], 32<<10)
	if !ok {
		return p, false
	}
	var uid int64
	if json.Unmarshal(u["ID"], &uid) != nil || uid <= 0 {
		return p, false
	}
	net, ok := object(m["NetworkProfile"], 32<<10)
	if !ok {
		return p, false
	}
	domain, dok := stringField(net, "DomainName")
	magic, mok := stringField(net, "MagicDNSName")
	if !dok || !mok || !host(domain) || !host(magic) {
		return p, false
	}
	return owned{id, node, sid, domain, magic, ctrl, uid}, true
}
func boolField(m map[string]json.RawMessage, k string) (*bool, bool) {
	var p *bool
	if json.Unmarshal(m[k], &p) != nil || p == nil {
		return nil, false
	}
	return p, true
}
func optionalBool(m map[string]json.RawMessage, k string) (bool, bool) {
	if _, ok := m[k]; !ok {
		return false, true
	}
	b, ok := boolField(m, k)
	return ok && *b, ok
}
func optionalID(m map[string]json.RawMessage, k string) (int64, bool) {
	if _, ok := m[k]; !ok {
		return 0, true
	}
	var u *int64
	if json.Unmarshal(m[k], &u) != nil || u == nil || *u < 0 {
		return 0, false
	}
	return *u, true
}
func sameVersion(long, base string) bool {
	if long == base {
		return true
	}
	if !strings.HasPrefix(long, base+"-") || len(long) > 100 {
		return false
	}
	for _, r := range long[len(base)+1:] {
		if !(r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r >= '0' && r <= '9' || r == '.' || r == '-') {
			return false
		}
	}
	return len(long) > len(base)+1
}
func nodeKey(s string) bool {
	if len(s) != 72 || !strings.HasPrefix(s, "nodekey:") {
		return false
	}
	suffix := s[8:]
	if suffix == strings.Repeat("0", 64) {
		return false
	}
	for _, r := range suffix {
		if !(r >= '0' && r <= '9' || r >= 'a' && r <= 'f') {
			return false
		}
	}
	return true
}

type bundle struct {
	witness       Witness
	profile       owned
	prefs, status map[string]json.RawMessage
}

// parseBundle verifies matching singleton current/list profile, current actor,
// explicit official hosted control, exact want/loggedOut and status/watch
// state and reviewed version. No unverified /start or new profile fallbacks.
func parseBundle(g PassiveGate, current, list, prefs, status []byte, now time.Time) (bundle, bool) {
	var out bundle
	if len(list) == 0 || len(list) > 256<<10 {
		return out, false
	}
	p, ok := decodeOwned(current, g.OwnerSID)
	if !ok {
		return out, false
	}
	var peers []json.RawMessage
	if json.Unmarshal(list, &peers) != nil || len(peers) != 1 {
		return out, false
	}
	lp, ok := decodeOwned(peers[0], g.OwnerSID)
	if !ok || lp != p {
		return out, false
	}
	pf, ok := object(prefs, 256<<10)
	if !ok {
		return out, false
	}
	ctrl, ok := controlURL(pf)
	if !ok || ctrl != p.control {
		return out, false
	}
	want, wok := boolField(pf, "WantRunning")
	logged, lok := boolField(pf, "LoggedOut")
	st, ok := object(status, 4<<20)
	if !ok || !wok || !lok {
		return out, false
	}
	version, vok := stringField(st, "Version")
	state, sok := stringField(st, "BackendState")
	if !vok || !sok || !sameVersion(version, g.Version) || state != g.WatchState {
		return out, false
	}
	w := Witness{Scope: Scope{Session: g.Session, OwnerSID: p.sid, Profile: p.id, PolicyStamp: g.PolicyStamp, ProfileNode: p.node,
		AccountStamp: hash(strconv.FormatInt(p.user, 10)), TailnetStamp: hash(p.domain + "\x00" + p.magic)},
		Version: g.Version, State: state, At: g.At, Revision: g.Revision, Alive: g.Alive, OrdinaryUser: g.Ordinary, PermitWrite: g.PermitWrite,
		LocalPolicyEmpty: g.LocalPolicyEmpty, DaemonPolicyEmpty: g.DaemonPolicyEmpty, SingleOwnedProfile: true, OfficialControl: true, NoCompetitor: g.NoCompetitor,
		IdentityVerified: true, WantRunning: want, LoggedOut: logged}
	// Running requires actual identity; NeedsLogin retains only the verified
	// persisted profile, never a previous running Self or stale peer data.
	if state == "Running" {
		self, ok := object(st["Self"], 128<<10)
		if !ok {
			return out, false
		}
		id, idok := stringField(self, "ID")
		k, kok := stringField(self, "PublicKey")
		var uid int64
		if !idok || !kok || id != p.node || !nodeKey(k) || json.Unmarshal(self["UserID"], &uid) != nil || uid != p.user {
			return out, false
		}
		tail, ok := object(st["CurrentTailnet"], 32<<10)
		if !ok {
			return out, false
		}
		n, nok := stringField(tail, "Name")
		magic, mok := stringField(tail, "MagicDNSSuffix")
		sid, siok := stringField(tail, "StableID")
		if !nok || !mok || !siok || !opaque(sid) || n != p.domain || magic != p.magic {
			return out, false
		}
		w.Scope.NodeEpoch = hash(k)
		w.Scope.StableTailnetStamp = hash(sid)
	} else if state != "NeedsLogin" {
		return out, false
	}
	if !w.valid(now, state) {
		return out, false
	}
	return bundle{w, p, pf, st}, true
}
func ObserveLoginResponses(g PassiveGate, current, list, prefs, status []byte, seq uint64, noticeAt time.Time, watchURL string, now time.Time) (LoginObservation, error) {
	x, ok := parseBundle(g, current, list, prefs, status, now)
	if !ok {
		return LoginObservation{}, ErrDenied
	}
	have, hok := boolField(x.status, "HaveNodeKey")
	raw, rok := stringField(x.status, "AuthURL")
	if !hok || !rok {
		return LoginObservation{}, ErrDenied
	}
	return ObserveExistingLogin(x.witness, *have, seq, noticeAt, raw, watchURL, now)
}

// ObserveExitResponses parses each raw peer, never assumes a display icon,
// name, endpoint or latency proves eligibility. Both official versions expose
// ExitNodeOption, InNetworkMap, Online, Expired (omitempty), ShareeNode and
// AltSharerUserID; all qualifying fields must agree.
func ObserveExitResponses(g PassiveGate, current, list, prefs, status []byte, now time.Time) (ExitObservation, error) {
	x, ok := parseBundle(g, current, list, prefs, status, now)
	if !ok || x.witness.State != "Running" {
		return ExitObservation{}, ErrDenied
	}
	p, e := ParseExitPrefs(prefs)
	if e != nil {
		return ExitObservation{}, ErrDenied
	}
	all, ok := object(x.status["Peer"], 4<<20)
	if !ok || len(all) > 2000 {
		return ExitObservation{}, ErrDenied
	}
	peers := make([]Peer, 0, len(all))
	for key, data := range all {
		if !nodeKey(key) {
			return ExitObservation{}, ErrDenied
		}
		raw, ok := object(data, 128<<10)
		if !ok {
			return ExitObservation{}, ErrDenied
		}
		id, iok := stringField(raw, "ID")
		k, kok := stringField(raw, "PublicKey")
		if !iok || !kok || id == x.profile.node || !opaque(id) || k != key {
			return ExitObservation{}, ErrDenied
		}
		in, ik := boolField(raw, "InNetworkMap")
		option, opk := boolField(raw, "ExitNodeOption")
		online, okn := boolField(raw, "Online")
		selected, sk := boolField(raw, "ExitNode")
		expired, epk := optionalBool(raw, "Expired")
		shared, shk := optionalBool(raw, "ShareeNode")
		sharer, ark := optionalID(raw, "AltSharerUserID")
		if !ik || !opk || !okn || !sk || !epk || !shk || !ark {
			return ExitObservation{}, ErrDenied
		}
		peers = append(peers, Peer{StableID: id, Token: hash(key), KeyStamp: hash(key), Shared: shared || sharer != 0, Expired: expired,
			InMap: in, Option: option, Online: online, Selected: selected})
	}
	// ExitNodeStatus omits only when no observed selected exit exists; a
	// stale/unresolved prior selection must not be guessed even for Clear.
	if raw, present := x.status["ExitNodeStatus"]; present {
		v, k := object(raw, 32<<10)
		id, ok := stringField(v, "ID")
		if !k || !ok || p.ID == "" || id != p.ID {
			return ExitObservation{}, ErrDenied
		}
	} else if p.ID != "" {
		return ExitObservation{}, ErrDenied
	}
	out := ExitObservation{Witness: x.witness, Prefs: p, Peers: peers, SameSelf: true, CompleteStatus: true}
	if !out.valid(now) {
		return ExitObservation{}, ErrDenied
	}
	return out, nil
}
