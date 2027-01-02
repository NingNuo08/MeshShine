# Owned installation metadata and release trust (source research)

## Current executable boundary

The frozen preview has no production publisher anchor. The exact adjacent, SHA-pinned
session-bridge command `--preflight-owned` is metadata-only and outputs one
canonical JSON line with schema 1, state, version and canObserve. With the
release gate closed it returns held before querying any installation path or
SCM. A missing package can be reported as unavailable, an invalid public
manifest/receipt/installation as untrusted. Only positive protected package,
current bridge executable, signed manifest, full journal, private state
metadata and exact SCM configuration may return stopped/running. Version
and canObserve do not become positive for unknown or held evidence.
Preflight never starts a service or opens LocalAPI.

The UI's explicitly confirmed fixed mode is a process entry contract:
`--stdio-official` can only select the existing official signed service;
`--stdio-owned` can only select the own signed build. The old `--stdio`
is official-only. There is no fallback between two modes even when the
reported core versions are equal. The bridge repeats independent proof.

## Preserve private state and user privilege boundaries

The actual ProgramData/Tailscale state ACL remains SYSTEM/Administrators-only.
Do not grant Users generic read, list, inherited access or Debug privileges
just to make a metadata check pass. Do not elevate the WPF shell or the
long-lived bridge. On a standard user account, positive SCM/file/token
metadata may be unavailable even when the legitimate service is running.
That is HOLD, not a permission bypass.

Where existing standard-user direct proof succeeds, no helper is needed.
The upstream official GUI already uses a privileged installed network
service; its ordinary LocalAPI status/policy visibility is useful after
positively identifying this service and opening an authorized foreground
session, not an independent proof of the SCM parent's executable/token,
actual pipe child or private state ownership. CLI fallback may also change
the official user-session lifecycle despite a seemingly read-only status
request. Do not use it to avoid verification.

For own-service sessions, a future same-final-image, owner-authorized,
separately elevated metadata helper can supply the otherwise inaccessible
facts once per explicitly established, consented foreground session.
It is not another network/background service and cannot start/stop services,
touch DNS/routes/Clash or forward any LocalAPI command. Initial launch,
offline shell, settings and page switches must not trigger UAC. A normal
poll uses the existing bounded session, never re-elevates or extends it.
If direct proof is insufficient, present the reason and explicit permission
to establish a real session; refusal/unavailable privilege remains HOLD.

The first narrow source implementation has:
- canonical, 256-byte fixed JSON requests: begin, bind, check-watch,
  authorize, close, strictly sequenced and one-use. Wire input never
  includes a path, arbitrary process ID, policy/account data or operation
  to read state content. Reply is only id and positive/negative.
- sticky client-generation, expiry (30 minutes), original watch and same
  actual daemon parent/child checks. Watch before/candidate/watch after,
  all positive; unknown closes the session. No retry/reopen.
- native source for a local protected-prefix pipe with a unique random
  256-bit nonce, first-instance creation, reject-remote, a DACL restricted
  to SYSTEM/admin and the helper's linked ordinary SID, with exact client data/metadata access excluding FILE_CREATE_PIPE_INSTANCE (0x4). The future native client must not request GENERIC_WRITE; if precise access fails, HOLD. The kernel pipe
  client PID, live process generation, actual final signed bridge image
  bytes, ordinary linked logon AuthenticationID and session must agree.
  Different admin credentials do not authorize another user. The helper
  must run from the fixed installed Client/MeshShine.Session.exe, not a
  caller-selected or extracted temporary path. The only duplicated handles
  are existing handles from that authenticated ordinary client process;
  use the real fixed protected Tailscale CLIENT pipe metadata validator and require its kernel client PID equals the authenticated bridge (if the API does not support the client end, HOLD),
  no read/write functionality, close each duplicate immediately so it
  cannot prolong the original daemon watch. No handles/tokens/metadata
  details are returned.
- a separately tested RemotePin interface adapter, requiring an already
  authenticated and bounded IPC Port. A nonce/name alone is not
  authentication. The actual ordinary launcher/client endpoint must still
  bind the exact UAC-launched process handle, creation identity, signed
  installed image and linked logon; if querying them is denied, HOLD.
  A numeric handle by itself is not object continuity: the trusted
  bridge owns the actual long-lived watch, stops on EOF/cancel and must
  not reuse a dead handle as a watch. The helper never retains a duplicate
  across operations. Actual native IPC and cancellation timing still
  require an isolated VM test.

The native server is source-gated false and no app route launches it.
No caller flag/environment/test fixture can create a production helper
session. The WPF/bridge path remains regular-user only and fails closed.

## Release signing sequence (not an authorized certificate acquisition)

Keep the existing real signing anchors empty and the experiment disabled.
Independent Windows check found no trusted code-signing certificate or
available clean guest; no trust store, UAC, service or certificate was
changed. Do not copy/generate a certificate pretending to be Tailscale
Inc., use an arbitrary self-signed certificate as a production signer, or
treat a SHA published alongside untrusted bytes as authenticity.

A genuine publisher-approved signing flow can be added in this order:
1. Establish and authenticate the MeshShine release identity. Investigate
   the free open-source signing application path before any paid signing;
   eligibility/approval is not guaranteed. Obtain explicit user approval
   before applying, sharing credentials or spending. Detached Ed25519
   manifest signatures prove exact publisher bytes but do not replace
   the separate Windows Authenticode/OS reputation gate.
2. Keep a private release key in the publisher's controlled offline or
   managed signing service, never in Git, chat, logs, installer arguments
   or user PC temporary folders. Compile only the authenticated public
   key into the installer and bridge (and the fixed approved helper
   image). A caller-supplied public key or environment override is denied.
3. Rebuild fixed upstream unsigned daemon against the independently
   reviewed source/tag/toolchain/module checksums and official omission
   tags. Preserve original signed Wintun DLL and original license.
   Authenticode-sign the final daemon/bridge/installer/UI using the
   legitimate MeshShine signer; record the upstream unsigned hash
   separately from the signed final bytes. Sign bridge first, embed the
   exact adjacent signed bridge hash in WPF, then sign the final WPF. The helper
   is the same installed signed bridge image with a separately reviewed
   entry role, avoiding a second installed background service.
4. Hash final signed files only. Generate the canonical release manifest
   including the final installer self digest, all exact payload hashes,
   upstream provenance and driver facts. Sign the manifest with the
   independently authenticated fixed release key. Preserve the original
   detached Ed25519 signature and manifest in the protected install root.
   Check the Windows trust result and signer policy in the isolated
   acceptance environment; cache-only offline verification may deny and
   is not a claim of up-to-date online revocation.
5. Only after independent signed clean-VM acceptance and a specific user
   authorization can the release feature gates be changed and rebuilt.
   Test normal split-token same-user elevation, rejected alternate-user
   elevation, exact helper/bridge IPC process trust, denial after any
   missing evidence/expiry/EOF, no repeated prompts on refresh, and
   ordinary inability to read state contents. Verify actual startup,
   login and upgrade/uninstall with explicit separate approval. Do not
   test on the user's normal active Tailscale/Clash PC.

The source implements the fixed read-only metadata server/contract and
mode-bound preflight. It does not yet include the reviewed client-side
UAC launcher/endpoint, a trusted release signature, or actual clean
Windows guest evidence. Those remain blockers before enabling real
standalone use.