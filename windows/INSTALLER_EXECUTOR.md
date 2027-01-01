# Standalone installer executor (source experiment; not for installation)

This isolated source layer follows the reviewed installation contract at
4fd47ffd1b27a2135c33ebaaccc52562b12861b9 **and the first-stage standalone source
overlay**. It does not modify Tailscale or the frozen 0.4 client. It cannot yet
produce a usable installed product: the real standalone server identity
provider, first registration, actual Windows deployment testing, authentic
release signing and frontend compatibility approval remain gates.

## Build and trust

Go 1.27.4, module namespace meshshine.local/windows-session, x/sys v0.50.0,
the already reviewed installplan sources. The existing project's go.mod/go.sum
must be retained; the reproducer uses these pinned versions offline. The
Windows default entry links only an explanatory refusal (exit 3). A separate
release build constraint exists for type checking the future production entry;
the compiled productionReleaseEnabled flag is false and the release public key
is empty, so even choosing the tag is insufficient to enable installation.
No alternative command, caller-supplied trust key, test key, bypass flag, or
environment activation is wired to either entry.

A future real release requires a separately authenticated installer and
publisher signing process (not a test certificate), canonical Ed25519-signed
release-manifest.json and detached release-manifest.sig, exact ten-file
payload and installer self hash, signed final EXE/DLL bytes, with the exact
upstream core provenance contract. The unsigned upstream provenance hash is
not an Authenticode hash; the signer must independently record transformation
to final signed bytes. Do not create a manifest pretext using the old 0.4
frontend. The fixed Wintun DLL and license must remain original.

## Actual adapter contract

* Explicit interactive elevated administrator on supported native Windows,
  workgroup/unmanaged evidence, global exclusive mutex, fixed Known Folder
  roots; fail on ambiguous registry, unloaded policy, process, official product,
  legacy state, protected pipe, pending reboot or filesystem evidence. Never
  open a live LocalAPI connection; named-pipe metadata enumeration only.
* Fresh install only when SCM Tailscale is strictly absent, official/residual
  data absent, and destination paths absent. Create a protected exclusive
  transaction staging root and exact NEW files. No world-write, symlink,
  reparse junction, network drive, replacement target or arbitrary path.
  Validate volume/index, link count, canonical handle paths, hash, ACL and
  bounded exact tree repeatedly; copy and flush only the manifest whitelist.
* New state directory is fixed ProgramData/Tailscale, protected SYSTEM/Admin
  access only; do not read or copy any state contents. Install service under
  fixed Tailscale name, exact quoted Core/tailscaled.exe, LocalSystem,
  dependencies Dnscache/iphlpsvc/netprofm/WinHttpAutoProxySvc, demand start,
  and exact owned description/ACL. **Never start the service, never stop even
  an owned running service**, never request network/driver/DNS/proxy changes.
  Actual service creation is source-only in this gate.
* Ownership is the signed manifest + protected current files and identities +
  protected receipt + completed original journal + exact stopped live SCM
  metadata. Receipt schema 1 fields: schema, product, status,
  transaction_id, release_manifest_sha256, publisher_key_sha256,
  product_version, root_id, state_dir_id, service, files. Identity is
  volume_serial/file_index; service owner_id is the original install nonce,
  independent of subsequent transaction ID. SCM description is exact
  MeshShine-owned standalone service; owner:<id>.
* Upgrade can only proceed with that proof and service already STOPPED, preserving
  state directory identity and protected old root as backup. Uninstall can only
  remove exact verified owned stopped service and ten known payload files; retain
  state, receipts and journals, avoid shared driver removal. No account data
  migration, no auto cleanup or recursive delete. Retained old backup or partial
  stage blocks future transaction until separately reviewed manual recovery.
* The journal starts before mutation and flushes per-step intent and verified
  outcome. The pure installplan transaction advances only after actual
  before/after checks. Original installation ownership requires precisely the
  successful canonical journal sequence through Commit, not merely a written
  receipt. A sticky failure stops; keep evidence/partial stage, report unknown
  outcome, do not automatically roll back or retry. Admin-level adversarial
  mutation is outside the threat model; unknown ordinary-host evidence denies.

## Validation boundary

Cloud Linux tests exercise actual manifest/receipt/journal validators, pure
installplan and fake adapter state/ordering/failure proofs. Both Windows
compile-only source variants and vet check the actual WinAPI code, not a
synthetic implementation. Default disabled PE has no linked installer mutator
or corresponding x/sys service/ACL/move entry points. No PE or Windows tests
were executed on a host. Actual ACL layout, Windows version policies, UAC,
SCM races, stopped service install/start, offline Authenticode system cache,
provider, driver, clean VM registration, and recovery must be independently
validated on isolated Windows with explicit permission before any production
activation. Conservative unknown checks may reject legitimate machines.
No existing Tailscale or Clash service, proxy, route, DNS, account, driver or
user data was touched. This is not a release or installation recommendation.
