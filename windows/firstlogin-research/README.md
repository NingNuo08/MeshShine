# First-login protocol evidence, intentionally disabled in production

This independent research module is for the package-owned Windows service
proposal, not the existing MeshShine Windows 0.4 authorization-URL flow and
not Android. It contains **no driver, transport, service control, credential
handling, browser launch, or account migration**. Do not replace a currently
working login or enable first login from this research.

## Production contract

`Availability()` always returns `Decision{Available: false, Reason:
AtomicReadinessUnavailable}`. It does not accept an endpoint, SID, URL,
configuration, or an override. The only production Go file is availability.go.
The protocol simulator, response parsing, official Tailscale imports and
invented atomic conditions are all in a `_test.go` file. No command/POST is
available to the production package.

The exact upstream module is Tailscale v1.106.7, source commit
d2641f8fb86254fe12d145ff57e6846603ef0257, module hash
h1:UFEwT20+pFrRzvfAaotA3GboGB36bYE156nZYHG41iI= and go.mod hash
h1:08g+sbSF/Fp0Ax7W+vbaiuGBdoy9U8V+9v3ipvgUodU=.

### Why HOLD before Start, not just before Interactive

* Official CLI up creates the Watch first, validates prefs, calls Start with
  ipn.Options, then requests interactive login when it lacks a node key.
* Start checks state-store health and may inject AuthKey from config/system
  policy even if the caller passes an empty one. It can create a machine key,
  update prefs and create a control client. A failed request is not proof that
  no side effects occurred.
* Start 204 proves the control client existed at successful completion. It is
  a separate request from Interactive. LocalBackend.DisconnectControl resets
  cc/authURL and need not produce a state change or close the watch. Profile
  reset can also detach the client. StartLoginInteractiveAs checks for cc==nil
  under its lock and explicitly panics. A fresh same-SID watch, expected
  prefs/NeedsLogin, health and a successful Start alone cannot ensure the cc
  still exists at that later request. The disconnect endpoint itself is feature-
  gated (HasDebug or HasAdvertiseRoutes); actual binary support was not tested.
  No source-backed atomic readiness or
  writer-exclusion contract was established for stock v1.106.7.
* GET prefs intentionally redacts keys. ListProfiles lists only profiles
  accessible to the current user. Missing MDM/policy state or absent warnings
  is not authoritative proof that the service is unmanaged and healthy.

See the companion source-review note for exact source file paths, line
ranges and SHA-256s. A claim of service exclusivity or request
serialization only in the frontend does not solve backend races. An
isolated installer also does not by itself prove the required atomic lifetime.

## Synthetic test model

The model tests what a future correctly scoped contract would need to do if
a suitable atomic operation were available. Its causal counters, fake
backend capability and final conditional dispatch do NOT exist in stock
LocalAPI. Fixtures represent abstract positive/negative/unknown ownership,
MDM, config, stored authorization, previous key, health, current identity,
other profile, URL absence, and continuity proofs. This is not a real
attestation, parser, account inspection, or validation of actual Windows
pipe ACLs. In particular, succeeding in this simulation says nothing about
the accessibility of a user's designated service, an actual first login,
or a real VPN connection.

* Verify synthetic owned empty profile, fixed service/pipe/SID/watch,
  authoritative health and all absence proofs, exact default prefs.
  Include official initial state/prefs/status/health/policy watch mask
  plus suspend-when-behind. Missing/unknown/changed proof fails shut.
* Bind one-use consent to the initially observed scope and serial; disclose
  that the official Windows defaults accept tailnet DNS and subnet routes
  (both true), with no exit node or unattended mode. This is not consent to
  overwrite existing settings.
* Use upstream ipn.NewPrefs, DefaultRouteAll("windows"), DefaultControlURL
  and ipn.Options with empty AuthKey. Only exact logged-out, non-running
  new-profile defaults qualify. Use strict field equality, except the explicitly documented upstream
  Sync empty and JSON-null/unset synonym. Do not omit or normalize other
  fields. The initial cold test exposed this real wire representation
  difference; final tests exercise round-trip snapshots as well. No custom DNS, routes or other
  configuration. The check and start payloads are generated in memory.
* CheckPrefs accepts only 200 and a bounded, empty JSON object. A 200
  {"Error":...}, unknown/nonempty fields, duplicate Error or trailing
  content are rejection. Recheck scope/defaults before exactly one
  simulated Start. Start accepts only 204 and no body.
* Require causal post-Start Prefs and NeedsLogin on the same live
  non-suspended synthetic watch, reject errors, new identity, auth URL,
  health/policy change and stale/foreign events. Then re-read current profile,
  prefs and the entire synthetic evidence. NeedsLogin is never used as
  an independent readiness signal.
* Require an invented in-backend atomic conditional dispatch. In the fake,
  losing the controlclient after the last read prevents any simulated
  Interactive call even though observations still look valid. In stock,
  absence of this contract keeps Availability HOLD before first write.
* Once the simulated Start is attempted, uncertain results/cancellation
  do not imply no effects. Never retry, roll back, sign out, switch profile,
  open a browser or claim authentication. Even success only means an
  interactive request was simulated; it does not mean login completed.
* Output is a fixed outcome category and fixture operation names, not raw
  errors, identifiers, request bodies, keys, policy values, URLs, or node data.

## Reproduction

Standalone module; Go 1.27.4. Download only the fixed public dependency via
the normal authenticated Go module proxy/checksum database, verify the
above hash/Origin, and then use `go test -p=1 -count=1 -json ./...`.
No actual Windows service or real network is needed for tests. To verify
production isolation inspect `go list -deps` (without `-test`), and the
GoFiles/TestGoFiles from `go list -json`. The standalone checkpoint should
not be folded into a release until the safety conclusion is independently
reviewed. If integrated, only the static hold reason belongs in production.

## Genuine integration work still required

Use a disposable independently owned Windows service and isolated state
with verified official binaries, service ACL and same-SID pipe provenance,
no prior profiles or external accounts. First use audited upstream fake
LocalBackend/controlclient harness rather than a real login; demonstrate
the exact Start sequence and induce DisconnectControl/profile-reset
between the observed post-Start state and Interactive. Do not use a real
user profile/browser as a test oracle. A stock API solution would have to
establish a generation/ownership guard with in-backend atomic dispatch,
or an equivalent source-backed exclusion and lifetime proof across the
whole mutation. If this is absent, keep first login disabled and retain the
existing reviewed authorization-URL path only. This package deliberately
does not provide switches to bypass the gate.
