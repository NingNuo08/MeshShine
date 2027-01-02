# One-shot stopped-state Windows lab — not an independent client release

Base: the exact reviewed public preview
`1dc79148d39e73f7e31c175a857a46ba4ca8ee6c`. The one new GitHub Actions
workflow is limited to first creation of the exact public
`lab/windows-install-smoke-v2-20270102` branch, the added workflow path, a
standard hosted `windows-2025-vs2026` runner, first run attempt, one job, 15 minutes
and contents-read permission. No manual/default-branch workflow, paid
runner, artifact upload, cache upload, repository/user secret, or public
binary. The first branch stopped before the lab because the observed official
runner image was `win25-vs2026`, not the original literal `win25`. This
corrected, separately authorized candidate pins that exact image label,
requires the distinct new branch and reports only fixed condition names
with boolean results. Neither candidate weakens any production guard.
Do not rerun or broaden the trigger without new owner authorization.

The lab compiles a tiny x64 **inert fixture** that merely exits with a
constant code. It is never executed. It is not tailscaled, not a driver,
and does not contain/use a VPN or even network code. The runner creates a
short-lived, nonexportable self-signed Authenticode cert in CurrentUser
only, trusts that public cert only in the disposable runner, verifies
the final fixture bytes/signature, and removes the exact created certs/key
in finally. The independent Ed25519 fixture-manifest key is generated
in memory once. No private key, signed fixture or diagnostic file is
uploaded. This does not establish a real release publisher.

The Go test file is restricted by a build tag plus exact hosted event,
first-run, current checkout, Server 2025 product/build, native x64
elevated-admin and runner-only marker gates. These jointly prevent
accidental invocation on a normal user's PC; they are safety guards,
not a cryptographic attestation of a malicious host. No production
constant, manifest validator, UI, core or driver code is changed.
The fixture-only manifest has a deliberately different schema and
the test verifies the real production validator rejects it.

The test calls the actual existing native installer VerifyBefore,
Apply and VerifyAfter step implementations, protected file/ACL/hash,
SCM registration and exact receipt/journal primitives. It does NOT
enable production Acquire/Preflight/Run or claim to test full signed
upstream-core manifest acceptance. It supplies an isolated lab-only
one-file manifest to those native primitives, with a complete journal;
there is no fake original driver/core provenance or fake production
evidence. A literal claim of the production `Tailscale` SCM service
name is allowed only after positive absence of the real service,
fixed state/product paths, official/legacy/policy/reboot/driver/adapter
markers and protected pipe. Unknown affiliation or permissions = HOLD,
no attempts to relax the existing strict production host gate.

Install checks actual demand start, actual STOPPED/PID 0, SCM exact
image/owner/LocalSystem/dependencies/DACL, protected root and state
ACL/file IDs, signed inert PE, protected receipt, complete journal,
duplicate service refusal and incorrect-owner deletion refusal. The
explicit stopped owned uninstall independently rechecks the exact
fixture manifest, signature, receipt, journal, file IDs and own SCM
record and uses the real native RemoveOwnedService, RemoveOwnedPayload,
RetainOwnedStateReceipt steps. It leaves state/evidence retained.
If any step fails or the host is uncertain, the test stops and does not
delete unknown files/services or attempt rollback. The runner VM's
disposal removes its own residual stopped objects. The fixture has no
StartService/ControlService/driver load call.

This can prove or reveal problems in those native file/ACL/SCM
primitives on Windows Server 2025 only. It cannot prove Windows 11
desktop/UAC behavior, actual signed network-core installation, driver
loading, service startup, linked token/metadata helper, first login,
tailnet connectivity, or existing-machine coexistence. All those
remain HOLD. Never execute this tagged test, trigger UAC or change
network/trust on the owner's actual PC. A source-only compile on the
PC must use `go test -c`, not run the lab test.