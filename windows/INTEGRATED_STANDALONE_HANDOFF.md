# Standalone Windows handoff — source only, no installation release

This cloud-only source tree is based on public preview
8b803a16f0329c130d7fda1a76ccce159731d43e. It restores the separately reviewed
4fd47ff plan, dry-run first-stage source, real fixed installer executor,
service identity provider and first-login contract, then joins their real
source interfaces. No Android, WPF UI, official networking code, original
release, tag or workflow was changed. No Windows binary or driver was run.

What is now integrated:

* Actual bridge uses a single fixed protected Tailscale pipe and the reviewed
  parent/child identity pin provider. It selects the official or owned core
  by exact SCM configured path, never falls back to another mode or socket.
  Official signer/version logic remains limited to the existing reviewed
  1.104.6 and 1.106.7 compatibility classes. 1.106.6 is not added.
  BeforeDial, first BindWatch, every auxiliary bind and every write check
  the same pin. Watch EOF, failed dial, denied proof, or I/O error closes
  the original watch and every auxiliary connection as appropriate; no
  retry. Normal auxiliary response EOF/close is not a session loss.
* The owned mode consumes the *same* fixed-path installer manifest, publisher
  anchor, payload hashes, protected ACLs, receipt, complete installation
  journal, file identities, state metadata and live exact SCM owner/ACL/
  LocalSystem/demand configuration. It repeats proof and compares the
  actual running service image file identity/hash. The provider accepts no
  caller path, key, claimed owner or process proof. If the publisher anchor
  is missing, a policy marker is present/unreadable, or any evidence is
  unavailable, it denies.
* Installer adds explicit refusal of syspolicy.json present or unknown in
  the state directory. The known upstream NRPT configuration writer can
  leave HKLM\SOFTWARE\Tailscale IPN present even after normal stopped owned
  use. We did not weaken that legacy/policy check. Thus actual upgrade and
  uninstall after the first run remain HOLD; only the source contract for a
  never-run, stopped owned install is covered. Retained backup/stage blocks
  subsequent transactions until separate recovery approval. No actual
  service stop/start, shared driver removal, state migration or recursive
  deletion is implemented.
* For future clean isolated VM first-login, the separate Windows adapter
  uses official ipn.NewPrefs and ipn.Options types with an initial Watch of
  state/prefs/status/health/policy. It checks exactly one empty current
  same-SID profile, empty list, no configured identity/key/URL, healthy
  state, default prefs, unchanged own install and both current-user policy
  scopes. One CheckPrefs 200 empty object, then Start 204, fresh same-watch
  evidence, then exactly one login-interactive 204. After dispatch any
  failure is unknown, never reset/retry. Any offered URL must match the
  status and watch and the existing strict official URL validator.
  Stock upstream has no atomic Start/interactive readiness primitive.
  No test-only fake generation or atomic transport is used by this adapter.
  Its clean-VM verification constant is false, the production signing
  anchor is absent, and no private IPC or UI operation calls it. A final
  browser handoff must retain the actual live watch; the source experiment
  deliberately returns HOLD instead of closing the watch and releasing a URL.
  The independently tested pure contract remains a separate research
  module, not a production transport/dependency.

## Remaining minimum real acceptance (not done)

1. Authenticate a real owner-approved MeshShine release signing identity and
   signed canonical payload manifest; generate the real signed bytes,
   including matching new embedded bridge/UI, without pretending to be
   Tailscale Inc. Keep the original signed Wintun DLL and upstream license.
   The disabled experiment must never be used to install.
2. In a clean, disposable Windows VM, prove all path/ACL/SCM/MDM/absence
   gates, including absence of old/interfering fixed Wintun interface GUID,
   service/environment/legacy state and proxy/VPN conflict. The owner must
   expressly approve the isolated installation. Validate actual stopped
   service registration and complete receipt. Separate explicit approval
   and a reviewed owner-verified start operation are required to start it.
   Do not use the user's normal Windows session as the first test machine.
3. Resolve ordinary-user proof availability. The current state directory
   ACL deliberately blocks ordinary users from reading private contents;
   if even metadata/absence cannot be proved, owned mode remains denied.
   Never grant broad state access or elevate the GUI to work around this.
   If needed design a narrowly ACL-protected, non-secret attestation that
   does not hide actual daemon policy or grant control.
4. Verify the actual process/pipe provider in this isolated VM (SCM parent,
   direct LocalSystem child, stable creation times/handles/path)
   under an ordinary Windows token. Windows cross-compile is not evidence
   that permissions or the real kernel ABI work. Verify status/close, then
   only specifically approved connection actions. Test absence of proxy/
   DNS/routing effects before first login, and explicitly disclose that
   official first up applies default DNS and route preferences.
5. The frozen WPF source remains reference-only: ServicePreflight.Check()
   in windows/src/StandaloneCore.cs still checks the official Program
   Files/Tailscale image and signer/version. It does not select the new
   owned installed package or load this newly built bridge. A reviewed
   fixed-source bridge preflight, C# consent and first-login private
   handoff/confirmed state UI, new embedded bridge hash, production
   installer UX, signing and WPF integration are still needed. Test
   separate unavailable/untrusted/managed/initial login outcomes,
   preserved existing profile and clean reauth/exit controls, with
   no duplicate daemon or silent service/driver start.
6. On an authorized *isolated* fresh VM, evaluate the first-login narrow
   contract and the real upstream state race. Unknown = stop; no auto
   retry, rollback, logout, CLI or another profile. Never display, log,
   persist or send an auth URL except the explicit private browser action.
   Confirm actual Running and the new identity from the same fresh watch;
   the response ACK or a browser opening is not authentication success.
7. Validate upgrade/uninstall after actual core use and exact NRPT/policy
   provenance. Do not modify the user's Clash, proxies, DNS, Winsock,
   routes, adapters, state, existing official VPN or service. Actual user
   PC migration requires separate explicit informed authorization.

The tested outputs are cloud Linux synthetic/fixed contract regressions,
Windows amd64 source compilation (not execution), and static lint. This
handoff deliberately contains no releasable installer or replacement VPN
client. Formal Android Latest and Windows 0.4 public preview remain intact.
