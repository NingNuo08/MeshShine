// Synthetic protocol only. This file is intentionally excluded from production
// builds. No URL, real transport, named pipe, account, token, or process handle
// can enter this model. The imaginary atomic operation is not a stock API.
package firstloginplan

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"reflect"
	"sync/atomic"
	"testing"

	"tailscale.com/ipn"
)

type proof uint8

const (
	unknown proof = iota
	no
	yes
)

// All identifiers are synthetic opaque fixture counters, not SIDs, names,
// auth URLs, handles, or real device/account data.
type scope struct{ service, pipe, sid, watch uint64 }

func (s scope) valid() bool {
	return s.service != 0 && s.pipe != 0 && s.sid != 0 && s.watch != 0
}

type observation struct {
	scope                                                                scope
	serial                                                               uint64 // synthetic monotonic read fence, not an upstream generation
	fresh, watchAlive, verifiedService, ownedNewState, fixedActor        proof
	noConfig, noPolicy, noMDM, noStoredAuth, noPreviousKey               proof
	healthyStore, healthy, noCurrentIdentity, noAuthURL, noOtherProfiles proof
	state                                                                ipn.State
	profile                                                              *ipn.LoginProfile
	prefs                                                                *ipn.Prefs
}

func initialPrefs() *ipn.Prefs {
	p := ipn.NewPrefs()
	p.RouteAll = p.DefaultRouteAll("windows")
	p.LoggedOut = true
	p.WantRunning = false
	return p
}

func intendedPrefs() *ipn.Prefs {
	p := initialPrefs()
	p.ControlURL = ipn.DefaultControlURL
	p.LoggedOut = false
	p.WantRunning = true
	return p
}

func initialWatchMask() ipn.NotifyWatchOpt {
	return ipn.NotifyInitialState | ipn.NotifyInitialPrefs |
		ipn.NotifyInitialHealthState | ipn.NotifyInitialStatus |
		ipn.NotifySysPolicyChanges | ipn.NotifySuspendWhenBehind
}

// NewPrefs.Sync is empty but the official wire encodes it as null,
// which opt.Bool decodes as explicit unset. Allow exactly this documented
// synonym; compare every other field without dropping/normalizing it.
func samePrefs(a, b *ipn.Prefs) bool {
	if a == nil || b == nil {
		return false
	}
	x, y := *a, *b
	x.Sync = x.Sync.Normalized()
	y.Sync = y.Sync.Normalized()
	return reflect.DeepEqual(x, y)
}

func valid(o observation, s scope, minSerial uint64, afterStart bool) bool {
	if !s.valid() || o.scope != s || o.serial <= minSerial {
		return false
	}
	for _, p := range []proof{o.fresh, o.watchAlive, o.verifiedService,
		o.ownedNewState, o.fixedActor, o.noConfig, o.noPolicy, o.noMDM,
		o.noStoredAuth, o.noPreviousKey, o.healthyStore, o.healthy,
		o.noCurrentIdentity, o.noAuthURL, o.noOtherProfiles} {
		if p != yes {
			return false
		}
	}
	// Match a not-yet-persisted profile. LocalUserID is fixture-only;
	// zero/unknown is not an acceptable owner. Do not use Equals, which
	// omits some fields (e.g. Created).
	empty := &ipn.LoginProfile{LocalUserID: ipn.WindowsUserID(fmt.Sprintf("fixture-%d", s.sid))}
	if !reflect.DeepEqual(o.profile, empty) {
		return false
	}
	p, allowed := initialPrefs(), o.state == ipn.NoState || o.state == ipn.NeedsLogin
	if afterStart {
		p, allowed = intendedPrefs(), o.state == ipn.NeedsLogin
	}
	// Strictly reject non-default and unknown persisted data. Prefs.Equals
	// normalizes some values and omits fields; DeepEqual is intentional.
	return allowed && samePrefs(o.prefs, p)
}

type approval struct {
	scope                              scope
	initialSerial                      uint64
	granted, defaultDNS, defaultRoutes bool
	consumed                           atomic.Bool
}

func (a *approval) matches(o observation) bool {
	return a != nil && a.scope == o.scope && a.initialSerial == o.serial &&
		a.granted && a.defaultDNS && a.defaultRoutes
}

type operation string

const (
	watchOp operation = "watch"
	readOp  operation = "read"
	checkOp operation = "check"
	startOp operation = "start"
	waitOp  operation = "wait"
	// THIS DOES NOT EXIST in the official LocalAPI. The fake performs
	// the condition check and action at the same simulated dispatch.
	conditionalInteractiveOp operation = "fake-atomic-interactive"
)

type response struct {
	status int
	body   []byte
	failed bool
}

func validCheck(r response) bool {
	if r.failed || r.status != 200 || len(r.body) > 64 {
		return false
	}
	// Official resJSON{} marshals as {}. Reject Error, any unknown field,
	// duplicate keys, second JSON values, and arbitrary oversized bodies.
	// Whitespace around an empty object alone is permitted.
	var v any
	if !json.Valid(r.body) || json.Unmarshal(r.body, &v) != nil {
		return false
	}
	o, ok := v.(map[string]any)
	return ok && len(o) == 0
}

func valid204(r response) bool {
	return !r.failed && r.status == 204 && len(r.body) == 0
}

// Scripted Watch event. A fake causal generation is provided by the simulated
// backend, not inferred from state names, timing, or stock session ID.
type frame struct {
	scope                                                                scope
	serial, causalStart                                                  uint64
	live, suspended, policyChange, healthWarning, identity, authURL, err bool
	state                                                                *ipn.State
	prefs                                                                *ipn.Prefs
}

type transition struct {
	serial            uint64
	prefs, loginState bool
}

func (t *transition) observe(f frame, s scope, generation uint64) bool {
	if f.scope != s || f.serial <= t.serial || f.causalStart != generation ||
		!f.live || f.suspended || f.policyChange || f.healthWarning ||
		f.identity || f.authURL || f.err {
		return false
	}
	t.serial = f.serial
	if f.prefs != nil {
		if !samePrefs(f.prefs, intendedPrefs()) {
			return false
		}
		t.prefs = true
	}
	if f.state != nil {
		switch *f.state {
		case ipn.NoState:
			// NoState is allowed before completion, never readiness.
			t.loginState = false
		case ipn.NeedsLogin:
			t.loginState = true
		default:
			return false
		}
	}
	return true
}

// Entirely memory-only, one invocation, no real net/http package. A readiness
// race is injected at the final simulated dispatch even when all snapshots look
// valid. No separate "readiness then POST" method is provided.
type fixture struct {
	initial, beforeCheck, beforeStart, post observation
	frames                                  []frame
	operations                              []operation
	check, start, interactive               response
	mask                                    ipn.NotifyWatchOpt
	checkBody, startBody                    []byte
	generation                              uint64
	// Fake-only current state at atomic dispatch, deliberately independent of
	// the stale observational snapshot.
	atomicAvailable, liveCC, sameGeneration, sameActor, liveWatchAtDispatch bool
	atomicCalls, interactiveDispatches                                      int
	after                                                                   func(operation, int)
}

func (f *fixture) record(op operation) {
	f.operations = append(f.operations, op)
	if f.after != nil {
		f.after(op, len(f.operations))
	}
}

type outcome string

const (
	held      outcome = "held"
	uncertain outcome = "result-unknown"
	requested outcome = "simulated-requested-not-authenticated"
)

type attempt struct{ used atomic.Bool }

// Every attempted operation is visible through a synthetic transcript. Output
// contains only fixed categories; raw JSON, identity and error text are never
// returned. Once started, failure/cancellation is unknown, not a retry or undo.
func (a *attempt) simulate(ctx context.Context, f *fixture, consent *approval) outcome {
	if !a.used.CompareAndSwap(false, true) {
		return held
	}
	if consent == nil || !consent.consumed.CompareAndSwap(false, true) {
		return held
	}
	if ctx.Err() != nil || f == nil {
		return held
	}
	// Even the fake requires evidence of the hypothetical atomic contract
	// before permitting ANY first-up write.
	if !f.atomicAvailable {
		return held
	}
	f.mask = initialWatchMask()
	f.record(watchOp)
	if ctx.Err() != nil {
		return held
	}
	initial := f.initial
	f.record(readOp)
	s := initial.scope
	if ctx.Err() != nil || !valid(initial, s, 0, false) || !consent.matches(initial) {
		return held
	}
	f.record(readOp)
	checkpoint := f.beforeCheck
	if ctx.Err() != nil || !valid(checkpoint, s, initial.serial, false) {
		return held
	}
	f.checkBody, _ = json.Marshal(intendedPrefs())
	f.record(checkOp)
	if ctx.Err() != nil || !validCheck(f.check) {
		return held
	}
	f.record(readOp)
	startCheckpoint := f.beforeStart
	if ctx.Err() != nil || !valid(startCheckpoint, s, checkpoint.serial, false) ||
		!f.atomicAvailable || f.generation == 0 {
		return held
	}
	f.startBody, _ = json.Marshal(ipn.Options{UpdatePrefs: intendedPrefs()})
	// After recording Start we cannot assume no effects even on error.
	f.record(startOp)
	if ctx.Err() != nil || !valid204(f.start) {
		return uncertain
	}
	f.record(waitOp)
	tr := transition{serial: startCheckpoint.serial}
	for _, frame := range f.frames {
		if ctx.Err() != nil || !tr.observe(frame, s, f.generation) {
			return uncertain
		}
	}
	if !tr.prefs || !tr.loginState || ctx.Err() != nil {
		return uncertain
	}
	f.record(readOp)
	if ctx.Err() != nil || !valid(f.post, s, tr.serial, true) {
		return uncertain
	}
	// The fake must conditionally perform Interactive in one indivisible
	// operation. The production code has no such API. A disconnect race
	// can change liveCC without changing any observation above.
	f.record(conditionalInteractiveOp)
	f.atomicCalls++
	if ctx.Err() != nil || !f.atomicAvailable || !f.liveCC || !f.sameGeneration ||
		!f.sameActor || !f.liveWatchAtDispatch {
		return uncertain
	}
	f.interactiveDispatches++
	if ctx.Err() != nil || !valid204(f.interactive) {
		return uncertain
	}
	return requested
}

func observed(s scope, serial uint64, post bool) observation {
	p, state := initialPrefs(), ipn.NoState
	if post {
		p, state = intendedPrefs(), ipn.NeedsLogin
	}
	return observation{scope: s, serial: serial, prefs: p, state: state,
		profile: &ipn.LoginProfile{LocalUserID: ipn.WindowsUserID(fmt.Sprintf("fixture-%d", s.sid))},
		fresh:   yes, watchAlive: yes, verifiedService: yes, ownedNewState: yes, fixedActor: yes,
		noConfig: yes, noPolicy: yes, noMDM: yes, noStoredAuth: yes, noPreviousKey: yes,
		healthyStore: yes, healthy: yes, noCurrentIdentity: yes, noAuthURL: yes, noOtherProfiles: yes}
}

func ptr[T any](v T) *T { return &v }

func goodFixture() (*fixture, *approval) {
	s := scope{1, 2, 3, 4}
	gen := uint64(7)
	f := &fixture{
		initial: observed(s, 1, false), beforeCheck: observed(s, 2, false),
		beforeStart: observed(s, 3, false), post: observed(s, 7, true),
		frames: []frame{
			{scope: s, serial: 4, causalStart: gen, live: true, state: ptr(ipn.NoState)},
			{scope: s, serial: 5, causalStart: gen, live: true, prefs: intendedPrefs()},
			{scope: s, serial: 6, causalStart: gen, live: true, state: ptr(ipn.NeedsLogin)},
		},
		check: response{status: 200, body: []byte("{}\n")},
		start: response{status: 204}, interactive: response{status: 204},
		generation: gen, atomicAvailable: true, liveCC: true, sameGeneration: true,
		sameActor: true, liveWatchAtDispatch: true,
	}
	return f, &approval{scope: s, initialSerial: 1, granted: true, defaultDNS: true, defaultRoutes: true}
}

func writes(f *fixture) (check, start, interactive int) {
	for _, op := range f.operations {
		switch op {
		case checkOp:
			check++
		case startOp:
			start++
		}
	}
	return check, start, f.interactiveDispatches
}

func assertOutcome(t *testing.T, c context.Context, f *fixture, a *approval, want outcome, wc, ws, wi int) {
	t.Helper()
	at := &attempt{}
	got := at.simulate(c, f, a)
	c1, s1, i1 := writes(f)
	if got != want || c1 != wc || s1 != ws || i1 != wi {
		t.Fatalf("outcome=%s operations=%v counts=%d/%d/%d; want %s %d/%d/%d", got, f.operations, c1, s1, i1, want, wc, ws, wi)
	}
	before := append([]operation(nil), f.operations...)
	if at.simulate(c, f, a) != held || !reflect.DeepEqual(before, f.operations) {
		t.Fatal("one shot invariant violated")
	}
}

func TestProductionHold(t *testing.T) {
	for range 10 {
		if d := Availability(); d.Available || d.Reason != AtomicReadinessUnavailable {
			t.Fatal("first login production gate must remain closed")
		}
	}
}

func TestFakeExactUpSequence(t *testing.T) {
	f, a := goodFixture()
	assertOutcome(t, context.Background(), f, a, requested, 1, 1, 1)
	want := []operation{watchOp, readOp, readOp, checkOp, readOp, startOp, waitOp, readOp, conditionalInteractiveOp}
	if !reflect.DeepEqual(f.operations, want) {
		t.Fatal("out of order")
	}
	var p ipn.Prefs
	var o ipn.Options
	if err := json.Unmarshal(f.checkBody, &p); err != nil {
		t.Fatal("prefs body parse failed")
	}
	if err := json.Unmarshal(f.startBody, &o); err != nil {
		t.Fatal("options body parse failed")
	}
	if o.AuthKey != "" || o.FrontendLogID != "" || !reflect.DeepEqual(o.UpdatePrefs, &p) ||
		!samePrefs(&p, intendedPrefs()) || !p.RouteAll || !p.CorpDNS ||
		!p.WantRunning || p.LoggedOut || p.ForceDaemon || !p.ExitNodeID.IsZero() ||
		p.ExitNodeIP.IsValid() || p.AutoExitNode != "" || p.Persist != nil {
		t.Fatal("official default preferences changed or unexpected authentication")
	}
	// The synthetic payload never includes any real credential, endpoint,
	// account, identity or operator-provided overrides.
	if bytes.Contains(f.startBody, []byte("fixture-")) {
		t.Fatal("identity in payload")
	}
	if f.mask != initialWatchMask() || f.atomicCalls != 1 {
		t.Fatal("watch/atomic count")
	}
}

func TestApprovalCannotBeReplayed(t *testing.T) {
	f, a := goodFixture()
	assertOutcome(t, context.Background(), f, a, requested, 1, 1, 1)
	second, _ := goodFixture()
	// A distinct attempt does not mint a new user authorization.
	assertOutcome(t, context.Background(), second, a, held, 0, 0, 0)
}

func TestNilApproval(t *testing.T) {
	f, _ := goodFixture()
	assertOutcome(t, context.Background(), f, nil, held, 0, 0, 0)
}

func TestNoReuseAfterPreflightFailure(t *testing.T) {
	f, a := goodFixture()
	f.initial.noPolicy = unknown
	assertOutcome(t, context.Background(), f, a, held, 0, 0, 0)
	second, _ := goodFixture()
	assertOutcome(t, context.Background(), second, a, held, 0, 0, 0)
}

func TestOfficialWireSnapshotAccepted(t *testing.T) {
	f, a := goodFixture()
	for _, o := range []*observation{&f.initial, &f.beforeCheck, &f.beforeStart, &f.post} {
		body, err := json.Marshal(o.prefs)
		if err != nil {
			t.Fatal("fixture marshal")
		}
		var p ipn.Prefs
		if json.Unmarshal(body, &p) != nil {
			t.Fatal("fixture unmarshal")
		}
		o.prefs = &p
	}
	assertOutcome(t, context.Background(), f, a, requested, 1, 1, 1)
}

func TestFixtureExplicitConsent(t *testing.T) {
	for _, tt := range []struct {
		name  string
		alter func(*approval)
	}{
		{"declined", func(a *approval) { a.granted = false }},
		{"dns-not-acknowledged", func(a *approval) { a.defaultDNS = false }},
		{"routes-not-acknowledged", func(a *approval) { a.defaultRoutes = false }},
		{"other-owner", func(a *approval) { a.scope.sid++ }},
		{"other-watch", func(a *approval) { a.scope.watch++ }},
		{"old-serial", func(a *approval) { a.initialSerial++ }},
	} {
		t.Run(tt.name, func(t *testing.T) {
			f, a := goodFixture()
			tt.alter(a)
			assertOutcome(t, context.Background(), f, a, held, 0, 0, 0)
		})
	}
}

func TestEachProofMustBeKnownPositive(t *testing.T) {
	// All preconditions checked independently at all three pre-write
	// fences; watch does not attest ownership, absence of config, etc.
	for _, tt := range []struct {
		name   string
		target func(*observation) *proof
	}{
		{"fresh", func(o *observation) *proof { return &o.fresh }},
		{"watch", func(o *observation) *proof { return &o.watchAlive }},
		{"service", func(o *observation) *proof { return &o.verifiedService }},
		{"owned-state", func(o *observation) *proof { return &o.ownedNewState }},
		{"actor", func(o *observation) *proof { return &o.fixedActor }},
		{"config", func(o *observation) *proof { return &o.noConfig }},
		{"policy", func(o *observation) *proof { return &o.noPolicy }},
		{"mdm", func(o *observation) *proof { return &o.noMDM }},
		{"auth", func(o *observation) *proof { return &o.noStoredAuth }},
		{"previous-key", func(o *observation) *proof { return &o.noPreviousKey }},
		{"store", func(o *observation) *proof { return &o.healthyStore }},
		{"health", func(o *observation) *proof { return &o.healthy }},
		{"identity", func(o *observation) *proof { return &o.noCurrentIdentity }},
		{"auth-url", func(o *observation) *proof { return &o.noAuthURL }},
		{"profiles", func(o *observation) *proof { return &o.noOtherProfiles }},
	} {
		for _, v := range []proof{unknown, no} {
			for phase := range 4 {
				t.Run(fmt.Sprintf("%s-%d-fence-%d", tt.name, v, phase), func(t *testing.T) {
					f, a := goodFixture()
					targets := []*observation{&f.initial, &f.beforeCheck, &f.beforeStart, &f.post}
					*tt.target(targets[phase]) = v
					want, wc, ws := held, 0, 0
					if phase >= 2 {
						wc = 1
					}
					if phase == 3 {
						want, ws = uncertain, 1
					}
					assertOutcome(t, context.Background(), f, a, want, wc, ws, 0)
				})
			}
		}
	}
}

func TestChangedScopeAndProfileAndDefaults(t *testing.T) {
	for _, tc := range []struct {
		name   string
		mutate func(*observation)
	}{
		{"pipe-changed", func(o *observation) { o.scope.pipe++ }},
		{"service-restarted", func(o *observation) { o.scope.service++ }},
		{"account-switched", func(o *observation) { o.scope.sid++ }},
		{"watch-replaced", func(o *observation) { o.scope.watch++ }},
		{"stale", func(o *observation) { o.serial = 1 }},
		{"profile-null", func(o *observation) { o.profile = nil }},
		{"profile-other-owner", func(o *observation) { o.profile.LocalUserID = "fixture-other" }},
		{"profile-registered", func(o *observation) { o.profile.ID = "fixture-registered" }},
		{"profile-old-state", func(o *observation) { o.profile.Key = "fixture-old" }},
		{"prefs-null", func(o *observation) { o.prefs = nil }},
		{"prefs-dns", func(o *observation) { o.prefs.CorpDNS = false }},
		{"prefs-route", func(o *observation) { o.prefs.RouteAll = false }},
		{"prefs-ssh", func(o *observation) { o.prefs.RunSSH = true }},
		{"prefs-sync-off", func(o *observation) { o.prefs.Sync = "false" }},
		{"prefs-sync-invalid", func(o *observation) { o.prefs.Sync = "unknown" }},
		{"prefs-custom-host", func(o *observation) { o.prefs.Hostname = "fixture-host" }},
		{"prefs-custom-control", func(o *observation) { o.prefs.ControlURL = "fixture-custom" }},
		{"prefs-exit", func(o *observation) { o.prefs.ExitNodeID = "fixture-exit" }},
		{"prefs-omitted-equals-field", func(o *observation) { o.prefs.Egg = true }},
		{"prefs-remote-config-toggle", func(o *observation) { o.prefs.ForceDaemon = true }},
		{"already-running", func(o *observation) { o.state = ipn.Running }},
		{"unrecognized-state", func(o *observation) { o.state = ipn.State(255) }},
	} {
		for phase := range 3 {
			t.Run(fmt.Sprintf("%s-%d", tc.name, phase), func(t *testing.T) {
				f, a := goodFixture()
				targets := []*observation{&f.beforeCheck, &f.beforeStart, &f.post}
				tc.mutate(targets[phase])
				want, wc, ws := held, 0, 0
				if phase > 0 {
					wc = 1
				}
				if phase == 2 {
					want, ws = uncertain, 1
				}
				assertOutcome(t, context.Background(), f, a, want, wc, ws, 0)
			})
		}
	}
}

func TestStrictCheckResponse(t *testing.T) {
	cases := []struct {
		name string
		r    response
	}{
		{"HTTP500", response{status: 500, body: []byte("{}")}},
		{"HTTP204", response{status: 204}},
		{"error-on-200", response{status: 200, body: []byte(`{"Error":"synthetic-sensitive-error"}`)}},
		{"empty-error", response{status: 200, body: []byte(`{"Error":""}`)}},
		{"unknown-field", response{status: 200, body: []byte(`{"Unknown":false}`)}},
		{"duplicate-error", response{status: 200, body: []byte(`{"Error":"synthetic-sensitive-error","Error":""}`)}},
		{"second-object", response{status: 200, body: []byte(`{}{}`)}},
		{"non-json", response{status: 200, body: []byte("not JSON")}},
		{"null", response{status: 200, body: []byte("null")}},
		{"array", response{status: 200, body: []byte("[]")}},
		{"oversize", response{status: 200, body: append(bytes.Repeat([]byte(" "), 65), []byte("{}")...)}},
		{"lost-response", response{status: 200, body: []byte("{}"), failed: true}},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			f, a := goodFixture()
			f.check = tc.r
			assertOutcome(t, context.Background(), f, a, held, 1, 0, 0)
		})
	}
}

func TestStartResponseAmbiguousAfterDispatch(t *testing.T) {
	for _, tc := range []struct {
		name string
		r    response
	}{
		{"http500", response{status: 500}},
		{"http200", response{status: 200}},
		{"lost204", response{status: 204, failed: true}},
		{"unexpected-body", response{status: 204, body: []byte("synthetic data")}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			f, a := goodFixture()
			f.start = tc.r
			assertOutcome(t, context.Background(), f, a, uncertain, 1, 1, 0)
		})
	}
}

func TestWatchMustBeFreshCausalAndComplete(t *testing.T) {
	for _, tc := range []struct {
		name   string
		mutate func(*fixture)
	}{
		{"empty-watch", func(f *fixture) { f.frames = nil }},
		{"no-prefs", func(f *fixture) { f.frames = append(f.frames[:1], f.frames[2:]...) }},
		{"no-state", func(f *fixture) { f.frames = f.frames[:2] }},
		{"wrong-watch", func(f *fixture) { f.frames[1].scope.watch++ }},
		{"wrong-pipe", func(f *fixture) { f.frames[1].scope.pipe++ }},
		{"stale", func(f *fixture) { f.frames[1].serial = 4 }},
		{"late-generation", func(f *fixture) { f.frames[2].causalStart-- }},
		{"missing-causal-marker", func(f *fixture) { f.frames[2].causalStart = 0 }},
		{"dead-watch", func(f *fixture) { f.frames[1].live = false }},
		{"suspended", func(f *fixture) { f.frames[1].suspended = true }},
		{"policy-change", func(f *fixture) { f.frames[1].policyChange = true }},
		{"health-warning", func(f *fixture) { f.frames[1].healthWarning = true }},
		{"unexpected-auth-url", func(f *fixture) { f.frames[1].authURL = true }},
		{"identity-changed", func(f *fixture) { f.frames[1].identity = true }},
		{"error", func(f *fixture) { f.frames[1].err = true }},
		{"prefs-not-acknowledged", func(f *fixture) { f.frames[1].prefs = initialPrefs() }},
		{"unrelated-state", func(f *fixture) { f.frames[2].state = ptr(ipn.Starting) }},
		{"reset-after-ready", func(f *fixture) {
			f.frames = append(f.frames, frame{scope: f.initial.scope, serial: 7, causalStart: f.generation, live: true, state: ptr(ipn.NoState)})
			f.post.serial = 8
		}},
		{"post-read-too-old", func(f *fixture) { f.post.serial = 6 }},
		{"post-state-reset", func(f *fixture) { f.post.state = ipn.NoState }},
	} {
		t.Run(tc.name, func(t *testing.T) {
			f, a := goodFixture()
			tc.mutate(f)
			assertOutcome(t, context.Background(), f, a, uncertain, 1, 1, 0)
		})
	}
}

func TestNoStockAtomicCapabilityNoWrites(t *testing.T) {
	f, a := goodFixture()
	f.atomicAvailable = false
	assertOutcome(t, context.Background(), f, a, held, 0, 0, 0)
	if len(f.operations) != 0 {
		t.Fatal("attempt initiated using unavailable atomic contract")
	}
}

// This is why a previously successful Start and all fresh observations do not
// authorize an unconditional stock POST: the actual controlclient can go
// away without invalidating observed state. The synthetic harness can reject
// atomically; no stock equivalent is asserted or implemented.
func TestControlDisconnectAfterLastRead(t *testing.T) {
	f, a := goodFixture()
	f.after = func(op operation, n int) {
		if op == conditionalInteractiveOp {
			f.liveCC = false
		}
	}
	assertOutcome(t, context.Background(), f, a, uncertain, 1, 1, 0)
	if f.atomicCalls != 1 {
		t.Fatal("fake condition was not reached")
	}
}

func TestConditionalDispatchRejectsChange(t *testing.T) {
	for _, tc := range []struct {
		name   string
		change func(*fixture)
	}{
		{"capability-removed", func(f *fixture) { f.atomicAvailable = false }},
		{"control-generation", func(f *fixture) { f.sameGeneration = false }},
		{"actor", func(f *fixture) { f.sameActor = false }},
		{"watch-closed", func(f *fixture) { f.liveWatchAtDispatch = false }},
	} {
		t.Run(tc.name, func(t *testing.T) {
			f, a := goodFixture()
			f.after = func(op operation, n int) {
				if op == conditionalInteractiveOp {
					tc.change(f)
				}
			}
			assertOutcome(t, context.Background(), f, a, uncertain, 1, 1, 0)
		})
	}
}

func TestInteractiveLostOrBadReplyNeverRetry(t *testing.T) {
	for _, r := range []response{{status: 500}, {status: 204, failed: true}, {status: 200}, {status: 204, body: []byte("unexpected")}} {
		f, a := goodFixture()
		f.interactive = r
		assertOutcome(t, context.Background(), f, a, uncertain, 1, 1, 1)
	}
}

func TestCancelOrDeadline(t *testing.T) {
	for phase := range 10 {
		t.Run(fmt.Sprintf("phase-%d", phase), func(t *testing.T) {
			f, a := goodFixture()
			ctx, cancel := context.WithCancel(context.Background())
			defer cancel()
			if phase == 0 {
				cancel()
			}
			f.after = func(op operation, n int) {
				if n == phase {
					cancel()
				}
			}
			want, wc, ws, wi := held, 0, 0, 0
			if phase >= 4 {
				wc = 1
			}
			if phase >= 6 {
				want, ws = uncertain, 1
			}
			assertOutcome(t, ctx, f, a, want, wc, ws, wi)
		})
	}
	// Already-expired deadlines must fail before opening a watch.
	ctx, cancel := context.WithTimeout(context.Background(), 0)
	defer cancel()
	f, a := goodFixture()
	assertOutcome(t, ctx, f, a, held, 0, 0, 0)
}

func TestPrivacyFixedOutcome(t *testing.T) {
	f, a := goodFixture()
	f.check = response{status: 200, body: []byte(`{"Error":"synthetic-private"}`)}
	assertOutcome(t, context.Background(), f, a, held, 1, 0, 0)
	for _, op := range f.operations {
		if bytes.Contains([]byte(op), []byte("synthetic-private")) {
			t.Fatal("raw response exposed")
		}
	}
	if bytes.Contains([]byte(held), []byte("synthetic-private")) {
		t.Fatal("raw response exposed")
	}
}
