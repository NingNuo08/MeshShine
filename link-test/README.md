# MeshShine Link Test (local preview)

A foreground, consent-based measurement of **TCP payload goodput between the two selected Tailnet devices**. It is not an Internet speed test, ping conversion, certificate service, route selector, or the experimental Tailscale speedtest service. No upstream networking code is modified. The Android half is part of the existing MeshShine application. The separate, dependency-free Go executable is currently for consenting Linux devices (including supported Linux-based NAS) only; it is not a second Android app or an always-on daemon.

## Receiver platform boundary

Windows receivers are deliberately unavailable in this preview. Upstream Tailscale 1.106.7 counts active Windows LocalAPI HTTP requests. The first or last request from a non-SYSTEM actor can change the active profile and reset connectivity, including read-only status calls. A recurring short CLI command cannot guarantee a stable, pre-existing same-user session. The receiver rejects Windows and unreviewed OSes before resolving or invoking the official CLI or opening any socket. Do not change unattended mode, elevate privileges, create another VPN service or launch the official graphical client merely to enable a test. The safety of a future persistent same-user Windows adapter needs separate verification. The Windows MeshShine viewer is a separate deliverable.

## Trying it on your own devices

1. Both devices must be online on a **direct** Tailscale path with their normal official node/OS routing. Use the existing latency control if the status path is idle. The helper intentionally does not probe to create a route or test DERP/peer relays.
2. On the remote Linux device or Linux-based NAS, with the official `tailscale` CLI on PATH, start the helper explicitly in a trusted local interactive terminal:
   ```text
   mesh-link-receiver --listen-ip <remote-device-own-Tailnet-IP> --peer-ip <phone-own-Tailnet-IP> --port 42420
   ```
   Both addresses must be numeric Tailnet interface addresses of the same family. Choose a specific, unprivileged port allowed by your existing policy. No wildcard, DNS, port scanning, public interface, firewall change, service install or router setting is supported. Do not enable Funnel. On a NAS, userspace-only networking or a container without the Tailnet interface and official status is not supported.
3. Privately transfer the fresh code displayed by this terminal to that phone. Do not put it in issue reports, telemetry, or public screenshots. The receiver refuses redirected output. It expires after 120 seconds **including active work** (start promptly), after one paired session, or after eight unsuccessful connections. Ctrl+C stops it. If a term host captures the console, treat the transcript as sensitive until the invitation expires.
4. On the phone: Devices → selected peer → device details → Link speed test. Paste the code and tap Start. No traffic is sent merely by viewing the dialog. Cancel, dismiss or leave the app to stop. The client does not scan other peers or silently switch addresses. Source compatibility starts at API 26; using the feature requires Android 13+ to check VPN ownership and unicast/excluded route types. Non-VPN/app-excluded, missing/changed identity, unknown path, or missing route evidence fails closed; an unavailable result isn't a measurement of zero.
5. A completed result contains two independently acknowledged rates, actual received MiB and monotonic sample duration. Each direction runs until **5 s or 64 MiB**, whichever comes first. Only in-flight data and bounded protocol acknowledgement can outlast the scheduling window; total application payload never exceeds 128 MiB (TLS/VPN headers/control traffic extra). A byte-capped or <1 s sample is labeled. No history or identifiers are persisted.

An invitation has a one-use token and an out-of-band ephemeral leaf-certificate pin; never accept an unsolicited receiver code. A wrong code, pin, timeout, lost identity, socket error or missing final acknowledgement yields no partial “success.” Devices/screenshots have not been validated on a physical phone with real peers in this branch; no one authorizes a real traffic test merely by checking out the source.

## Routing & timing boundaries

- Android checks the active VPN owner, local interface address, longest matching unicast route, package/MDM policy, and the official LocalAPI status: running TUN, stable node IDs + keys, Tailnet, online peer, active direct endpoint (not peer relay). Plain TCP is bound to the checked **local address**, not to a different network; no proxy, VpnService.protect, JNI or route edits. The endpoint comes from the selected stable ID, never from an untrusted hostname. If both nodes have v4 and v6, the helper's code selects the family.
- The receiver binds to its own specific address only, admits the one explicit source address, pins stable identities and endpoint using a locally installed, official `tailscale status --json`, and additionally requires TLS pairing. Tailnet membership by itself is not permission. Both sides check status again across phase boundaries and periodically (500 ms cadence plus query time). The route type is an observation: a very brief relay hop between observations cannot be ruled out without changing the VPN core. We do not deliberately test a relay; a detected path change discards both results.
- MSL1 uses TLS 1.2+ via standard library implementations. A fresh ephemeral self-signed cert per invitation is pinned to its exact SHA-256 fingerprint before sending the 192-bit random token. No system-wide trust changes. The listener performs bounded fixed-length reads and elapsed-time/byte/attempt limits. No test data is stored. Payload is a synthetic zero buffer inside encrypted TLS.
- Upload bytes and duration are reported by the receiver. Download counts and timestamps are gathered by the phone and confirmed by the helper. Measurement opens at phase readiness and ends upon the last complete payload frame, not when a sender's local write returns. `Mbps = received_bytes × 8 / elapsed_seconds / 1,000,000`. Startup, radio/scheduling, TCP, encryption overhead and endpoint performance affect goodput; this is not an estimate of unconstrained link capacity. A clock interval that cannot be measured, an ambiguous path, a stale invitation or a partial transfer does not generate a rate.

## Build and verify

Go 1.22+ and the standard library only, from `link-test/receiver`:

```sh
go test -count=1 ./...
go vet ./...
CGO_ENABLED=0 GOOS=linux GOARCH=amd64 go build -trimpath -o mesh-link-receiver .
CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build -trimpath -o mesh-link-receiver-arm64 .
```

The host-only interoperability suite directly runs the identical Kotlin protocol/runner embedded in Android against the Go TLS listener on 127.0.0.1; the mock route provider exists only in tests. On Windows run `link-test/integration/run.ps1` with Go, a JDK and kotlinc (or Android's cached compiler). Optional paths: `-Go`, `-Java`, `-Kotlinc`. Without this script the Go-only suite explicitly skips Kotlin interop. The app and normal Android unit checks build via the project's existing Gradle workflow. This feature does not require releasing a tag, uploading an APK, changing a signing key, or attaching a phone.
