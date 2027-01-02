// SPDX-License-Identifier: BSD-3-Clause
//go:build windows && amd64

package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"reflect"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
	"unicode"
	"unicode/utf8"

	"meshshine.local/windows-session/entryplan"
	"meshshine.local/windows-session/installer"
	"meshshine.local/windows-session/pinprovider"
	"net"
	"tailscale.com/ipn"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/safesocket"
)

// No IPC command calls this adapter. This constant cannot be changed by an
// installer flag, command, environment variable or test case. An authenticated
// release/isolated VM review and explicit authorization must precede enabling.
const firstLoginIsolatedVMVerified = false

var firstLoginUsed atomic.Bool

type firstLoginConsent struct {
	allowDefaultDNS, allowDefaultRoutes, explicitOnce bool
}
type labFrame struct {
	SessionID, Version string
	State              *ipn.State
	Prefs              *ipn.Prefs
	Policy             json.RawMessage
	Health             *struct{ Warnings map[string]json.RawMessage }
	InitialStatus      json.RawMessage
	ErrMessage         *string
	BrowseToURL        *string
	SelfChange         json.RawMessage
	LoginFinished      json.RawMessage
	Suspended          bool
	NodeGUIVisibility  map[string]json.RawMessage
}
type labView struct {
	state                  ipn.State
	prefs                  *ipn.Prefs
	healthy, policy, alive bool
	sequence               uint64
	url                    string
}
type labWatch struct {
	closeOnce sync.Once
	mu        sync.Mutex
	view      labView
	session   string
	cancel    context.CancelFunc
	body      io.ReadCloser
	hc        *http.Client
}

func (w *labWatch) snapshot() labView { w.mu.Lock(); defer w.mu.Unlock(); return w.view }
func (w *labWatch) close() {
	w.closeOnce.Do(func() {
		w.mu.Lock()
		w.view.alive = false
		w.view.url = ""
		w.mu.Unlock()
		w.cancel()
		_ = w.body.Close()
		w.hc.CloseIdleConnections()
	})
}
func labInitialPrefs() *ipn.Prefs {
	p := ipn.NewPrefs()
	p.RouteAll = p.DefaultRouteAll("windows")
	p.LoggedOut = true
	p.WantRunning = false
	return p
}
func labIntendedPrefs() *ipn.Prefs {
	p := labInitialPrefs()
	p.ControlURL = ipn.DefaultControlURL
	p.LoggedOut = false
	p.WantRunning = true
	return p
}
func labPrefsEqual(a, b *ipn.Prefs) bool {
	if a == nil || b == nil {
		return false
	}
	x, y := *a, *b
	x.Sync = x.Sync.Normalized()
	y.Sync = y.Sync.Normalized()
	return reflect.DeepEqual(x, y)
}

// Even before registration LocalBackend.updateStatusLocked allocates Self and
// fills OS, Online (GetInPollNetMap), and the local HostName. The magicsock
// StatusBuilder can allocate an empty Addrs slice before then. A real first
// login may have that local placeholder, not an existing node identity.
//
// Require precisely the offline, identity-free Windows placeholder. Any
// populated address, relay, key, PeerAPI, or other field (including a new
// field in a future PeerStatus) remains a denial. A genuine clean VM with
// pre-login endpoints is deliberately still held until separately reviewed.
func labEmptySelf(x *ipnstate.PeerStatus) bool {
	if x == nil || x.OS != "windows" || x.Online || len(x.Addrs) != 0 ||
		len(x.HostName) > 255 || !utf8.ValidString(x.HostName) || strings.ContainsFunc(x.HostName, func(r rune) bool { return unicode.IsControl(r) || r == unicode.ReplacementChar }) {
		return false
	}
	return reflect.DeepEqual(*x, ipnstate.PeerStatus{OS: "windows", HostName: x.HostName, Addrs: x.Addrs})
}
func labEmptyStatus(x *ipnstate.Status, state ipn.State, allowURL string) bool {
	return x != nil && supportedVersion(x.Version) == "1.106.7" && x.BackendState == state.String() && !x.HaveNodeKey &&
		x.AuthURL == allowURL && x.CurrentTailnet == nil && x.ExitNodeStatus == nil && labEmptySelf(x.Self) &&
		len(x.TailscaleIPs) == 0 && len(x.Peer) == 0 && len(x.User) == 0 && len(x.Health) == 0 && x.MagicDNSSuffix == "" &&
		len(x.CertDomains) == 0 && len(x.ExtraRecords) == 0
}

// Retain exact field presence and reject duplicate (including case-folded)
// keys: encoding/json's struct decoding alone can silently fill omitted fields
// with zero values or let a second occurrence hide a previous identity.
func labJSONValue(raw []byte) (any, bool) {
	if !utf8.Valid(raw) {
		return nil, false
	}
	d := json.NewDecoder(bytes.NewReader(raw))
	d.UseNumber()
	var read func(int) (any, bool)
	read = func(depth int) (any, bool) {
		if depth > 64 {
			return nil, false
		}
		t, err := d.Token()
		if err != nil {
			return nil, false
		}
		if delim, ok := t.(json.Delim); ok {
			switch delim {
			case '{':
				m := make(map[string]any)
				seen := make(map[string]bool)
				for d.More() {
					k, err := d.Token()
					name, ok := k.(string)
					if err != nil || !ok {
						return nil, false
					}
					folded := strings.ToLower(name)
					if seen[folded] {
						return nil, false
					}
					seen[folded] = true
					v, ok := read(depth + 1)
					if !ok {
						return nil, false
					}
					m[name] = v
				}
				end, err := d.Token()
				return m, err == nil && end == json.Delim('}')
			case '[':
				a := make([]any, 0)
				for d.More() {
					v, ok := read(depth + 1)
					if !ok {
						return nil, false
					}
					a = append(a, v)
				}
				end, err := d.Token()
				return a, err == nil && end == json.Delim(']')
			default:
				return nil, false
			}
		}
		return t, true
	}
	v, ok := read(0)
	if !ok {
		return nil, false
	}
	_, err := d.Token()
	return v, err == io.EOF
}

// Both status GET and the initial Watch use the official Status wire shape.
// Require all non-omitted upstream fields, no unknown additions, and no
// ambiguous JSON. Canonical re-encoding checks presence, not object ordering.
func labDecodeEmptyStatus(raw []byte, state ipn.State, allowURL string) bool {
	var x ipnstate.Status
	if !labDecode(raw, &x) || !labEmptyStatus(&x, state, allowURL) {
		return false
	}
	got, ok := labJSONValue(raw)
	if !ok {
		return false
	}
	canonical, err := json.Marshal(&x)
	if err != nil {
		return false
	}
	want, ok := labJSONValue(canonical)
	return ok && reflect.DeepEqual(got, want)
}

// Check ambiguity without changing which other upstream Notify fields are
// supported by the existing initial/incremental Watch policy.
func labDecodeFrame(raw []byte, f *labFrame) bool {
	value, ok := labJSONValue(raw)
	fields, isObject := value.(map[string]any)
	if !ok || !isObject {
		return false
	}
	// The legacy decoder matches field names case-insensitively, even
	// Unicode simple-fold variants. Do not let an alias replace the exact
	// InitialStatus or another field this adapter recognizes.
	shape := reflect.TypeFor[labFrame]()
	for k := range fields {
		for i := range shape.NumField() {
			name := shape.Field(i).Name
			if k != name && strings.EqualFold(k, name) {
				return false
			}
		}
	}
	return json.Unmarshal(raw, f) == nil
}
func (w *labWatch) apply(f labFrame, initial bool) bool {
	if f.Version != "" && supportedVersion(f.Version) != "1.106.7" || f.Suspended || f.ErrMessage != nil || nonNull(f.SelfChange) || nonNull(f.LoginFinished) || len(f.NodeGUIVisibility) != 0 {
		return false
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	if !w.view.alive {
		return false
	}
	if initial {
		if f.SessionID == "" || len(f.SessionID) > 512 || f.State == nil || f.Prefs == nil || f.Health == nil || !emptyDaemonPolicy(f.Policy) || f.BrowseToURL != nil || !labDecodeEmptyStatus(f.InitialStatus, *f.State, "") {
			return false
		}
		w.session = digest(f.SessionID)
	} else if nonNull(f.InitialStatus) || f.SessionID != "" && digest(f.SessionID) != w.session {
		return false
	}
	if f.State != nil {
		if *f.State != ipn.NoState && *f.State != ipn.NeedsLogin {
			return false
		}
		w.view.state = *f.State
	}
	if f.Prefs != nil {
		if !labPrefsEqual(f.Prefs, labInitialPrefs()) && !labPrefsEqual(f.Prefs, labIntendedPrefs()) {
			return false
		}
		w.view.prefs = f.Prefs
	}
	if f.Health != nil {
		if len(f.Health.Warnings) > 0 {
			return false
		}
		w.view.healthy = true
	}
	if len(f.Policy) > 0 {
		if !emptyDaemonPolicy(f.Policy) {
			return false
		}
		w.view.policy = true
	}
	if f.BrowseToURL != nil {
		if !entryplan.IsOfficialAuthURL(*f.BrowseToURL) || w.view.state != ipn.NeedsLogin {
			return false
		}
		w.view.url = *f.BrowseToURL
	}
	w.view.sequence++
	return true
}
func openLabWatch(ctx context.Context, hc *http.Client) (*labWatch, error) {
	ctx, cancel := context.WithCancel(ctx)
	timer := time.AfterFunc(6*time.Second, cancel)
	defer timer.Stop()
	mask := ipn.NotifyInitialState | ipn.NotifyInitialPrefs | ipn.NotifyInitialHealthState | ipn.NotifyInitialStatus | ipn.NotifySysPolicyChanges | ipn.NotifySuspendWhenBehind
	req, e := http.NewRequestWithContext(ctx, http.MethodGet, localHost+"/localapi/v0/watch-ipn-bus?mask="+strconv.FormatUint(uint64(mask), 10), nil)
	if e != nil {
		cancel()
		hc.CloseIdleConnections()
		return nil, errContract
	}
	resp, e := hc.Do(req)
	if e != nil {
		cancel()
		hc.CloseIdleConnections()
		return nil, errContract
	}
	w := &labWatch{cancel: cancel, body: resp.Body, hc: hc, view: labView{alive: true}}
	if resp.StatusCode != 200 {
		w.close()
		return nil, errContract
	}
	scanner := bufio.NewScanner(resp.Body)
	scanner.Buffer(make([]byte, 4096), maxEvent)
	var first labFrame
	if !scanner.Scan() || !labDecodeFrame(scanner.Bytes(), &first) || !w.apply(first, true) || ctx.Err() != nil {
		w.close()
		return nil, errContract
	}
	go func() {
		defer w.close()
		for scanner.Scan() {
			var f labFrame
			if !labDecodeFrame(scanner.Bytes(), &f) || !w.apply(f, false) {
				return
			}
		}
	}()
	return w, nil
}
func labRequest(ctx context.Context, hc *http.Client, method, path string, payload []byte, code int, limit int) ([]byte, bool) {
	ctx, cancel := context.WithTimeout(ctx, 5*time.Second)
	defer cancel()
	var body io.Reader
	if payload != nil {
		body = bytes.NewReader(payload)
	}
	req, e := http.NewRequestWithContext(ctx, method, localHost+path, body)
	if e != nil {
		return nil, false
	}
	if payload != nil {
		req.Header.Set("Content-Type", "application/json")
		req.GetBody = nil
	}
	response, e := hc.Do(req)
	if e != nil {
		return nil, false
	}
	defer response.Body.Close()
	if response.StatusCode != code {
		return nil, false
	}
	data, e := io.ReadAll(io.LimitReader(response.Body, int64(limit)+1))
	return data, e == nil && len(data) <= limit && ctx.Err() == nil
}
func labDecode(raw []byte, out any) bool {
	d := json.NewDecoder(bytes.NewReader(raw))
	d.DisallowUnknownFields()
	return d.Decode(out) == nil && d.Decode(new(any)) == io.EOF
}

// A snapshot is fresh only if the bound watch did not change during all
// four readbacks, both local user policy scopes still match, and exact
// own-install proof remains unchanged. GET profiles itself needs PermitWrite.
func labSnapshot(ctx context.Context, w *labWatch, proof installer.OwnedCoreEvidence, ce controlEvidence, expected *ipn.Prefs, allowURL string) (labView, bool) {
	v := w.snapshot()
	if !v.alive || !v.policy || !v.healthy || !labPrefsEqual(v.prefs, expected) || v.url != allowURL || ce.owner == "" || officialControlEvidence() != ce {
		return v, false
	}
	c, e := installer.VerifyFreshFirstLoginHost()
	if e != nil || !proof.Same(c) {
		return v, false
	}
	raw, ok := labRequest(ctx, w.hc, http.MethodGet, "/localapi/v0/profiles/current", nil, 200, controlLimit)
	if !ok {
		return v, false
	}
	var profile ipn.LoginProfile
	if !labDecode(raw, &profile) || !reflect.DeepEqual(profile, ipn.LoginProfile{LocalUserID: ipn.WindowsUserID(ce.owner)}) {
		return v, false
	}
	raw, ok = labRequest(ctx, w.hc, http.MethodGet, "/localapi/v0/profiles/", nil, 200, controlLimit)
	// Canonical empty list, not unknown/null. No profile creation or switch.
	if !ok || !bytes.Equal(bytes.TrimSpace(raw), []byte("[]")) {
		return v, false
	}
	raw, ok = labRequest(ctx, w.hc, http.MethodGet, "/localapi/v0/prefs", nil, 200, controlLimit)
	var prefs ipn.Prefs
	if !ok || !labDecode(raw, &prefs) || !labPrefsEqual(&prefs, expected) {
		return v, false
	}
	raw, ok = labRequest(ctx, w.hc, http.MethodGet, "/localapi/v0/status", nil, 200, maxStatus)
	if !ok || !labDecodeEmptyStatus(raw, v.state, allowURL) {
		return v, false
	}
	again, e := installer.VerifyFreshFirstLoginHost()
	n := w.snapshot()
	return v, e == nil && proof.Same(again) && officialControlEvidence() == ce && n.alive && n.sequence == v.sequence && ctx.Err() == nil
}
func labCheck(raw []byte) bool {
	var x map[string]json.RawMessage
	return len(raw) <= 64 && json.Unmarshal(raw, &x) == nil && x != nil && len(x) == 0
}
func labWait(ctx context.Context, w *labWatch, min uint64, wantURL bool) (labView, bool) {
	timer := time.NewTimer(30 * time.Second)
	defer timer.Stop()
	tick := time.NewTicker(100 * time.Millisecond)
	defer tick.Stop()
	for {
		v := w.snapshot()
		if !v.alive || !v.healthy || !v.policy {
			return labView{}, false
		}
		if !wantURL && v.url != "" {
			return labView{}, false
		}
		if v.sequence > min && v.state == ipn.NeedsLogin && labPrefsEqual(v.prefs, labIntendedPrefs()) && (!wantURL || entryplan.IsOfficialAuthURL(v.url)) {
			return v, true
		}
		select {
		case <-ctx.Done():
			return labView{}, false
		case <-timer.C:
			return labView{}, false
		case <-tick.C:
		}
	}
}

// Source-only real wire adapter. No automatic retry, rollback, StartService,
// profile creation, CLI, reset or key. The clean-VM proof and trusted release
// anchor are not available yet. Until independently approved, this explicitly
// returns HOLD before even acquiring a provider. Existing 0.4 links use the
// separate previously reviewed flow; no UI invokes this function.
func firstLoginLab(ctx context.Context, consent firstLoginConsent) (string, string) {
	if !firstLoginIsolatedVMVerified || !consent.explicitOnce || !consent.allowDefaultDNS || !consent.allowDefaultRoutes || !firstLoginUsed.CompareAndSwap(false, true) {
		return "", "first-login-held"
	}
	proof, e := installer.VerifyFreshFirstLoginHost()
	if e != nil {
		return "", "first-login-held"
	}
	ce := officialControlEvidence()
	if ce.owner == "" {
		return "", "first-login-held"
	}
	p, e := pinprovider.NewStandalone()
	if e != nil {
		return "", "first-login-held"
	}
	const protected = "\\\\.\\pipe\\ProtectedPrefix\\Administrators\\Tailscale\\tailscaled"
	hc := pinnedHTTP(newTransportPin(p, func(c context.Context) (net.Conn, error) { return safesocket.ConnectContext(c, protected) }))
	w, e := openLabWatch(ctx, hc)
	if e != nil {
		return "", "first-login-held"
	}
	defer w.close()
	initial, ok := labSnapshot(ctx, w, proof, ce, labInitialPrefs(), "")
	if !ok {
		return "", "first-login-held"
	}
	intended := labIntendedPrefs()
	checkPayload, e := json.Marshal(intended)
	if e != nil {
		return "", "first-login-held"
	}
	raw, ok := labRequest(ctx, hc, http.MethodPost, "/localapi/v0/check-prefs", checkPayload, 200, 64)
	if !ok || !labCheck(raw) {
		return "", "first-login-held"
	}
	next, ok := labSnapshot(ctx, w, proof, ce, labInitialPrefs(), "")
	if !ok || next.sequence != initial.sequence {
		return "", "first-login-held"
	}
	b, e := json.Marshal(ipn.Options{UpdatePrefs: intended})
	if e != nil {
		return "", "first-login-held"
	}
	raw, ok = labRequest(ctx, hc, http.MethodPost, "/localapi/v0/start", b, 204, 0)
	if !ok || len(raw) != 0 {
		return "", "first-login-unknown"
	}
	ready, ok := labWait(ctx, w, next.sequence, false)
	if !ok {
		return "", "first-login-unknown"
	}
	fresh, ok := labSnapshot(ctx, w, proof, ce, intended, "")
	if !ok || fresh.sequence != ready.sequence {
		return "", "first-login-unknown"
	}
	// Stock upstream cannot prove an atomic readiness check here. In an
	// explicitly approved clean VM a failure/HTTP panic recovery is unknown,
	// never retry. A readiness observation is not a causal/atomic guarantee.
	raw, ok = labRequest(ctx, hc, http.MethodPost, "/localapi/v0/login-interactive", nil, 204, 0)
	if !ok || len(raw) != 0 {
		return "", "first-login-unknown"
	}
	offered, ok := labWait(ctx, w, fresh.sequence, true)
	if !ok {
		return "", "first-login-unknown"
	}
	matched, ok := labSnapshot(ctx, w, proof, ce, intended, offered.url)
	if !ok || matched.sequence != offered.sequence || !entryplan.IsOfficialAuthURL(offered.url) {
		return "", "first-login-unknown"
	}
	// Even a matched link is only a private handoff, not authenticated state.
	// Browser launch and retaining the live watch during completion require
	// a reviewed UI protocol. Do not expose the link from a closing lab watch.
	return "", "first-login-browser-handoff-held"
}
