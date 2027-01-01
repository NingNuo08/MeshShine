# Windows 0.1.0 preview: boundaries and evidence

## Official client boundary

- Windows upstream ipnserver addActiveHTTPRequest invokes SetCurrentUser(actor) on its first active request and SetCurrentUser(nil) after the last request is released. A status read can therefore select or release an active profile, and potentially affect connectivity. "Read-only" refers to commands/configuration, not a guarantee of no runtime connection effects.
- Launch starts paused: no CLI/LocalAPI request until the user explicitly accepts a warning after opening and connecting the official GUI. Before each status/ping command, a passive OS process gate requires exactly one tailscale-ipn process, same current Windows SID and session, exact Program Files/Tailscale/tailscale-ipn.exe path, no reparse, valid cached Authenticode trust and Tailscale Inc. publisher. Hold the GUI file lock/process handle, verify the process is alive before launching, during and after the CLI; stop/terminate if it exits. GUI presence does not prove it currently holds an active LocalAPI request, and the state can still race with the official UI; this is a conservative prerequisite, not a guarantee.
- No CLI discovery of unattended settings (that request may itself select a profile), no automatic launch/reconfiguration of the official GUI. Unverified unattended/no-GUI mode is not supported. Any failed gate, unavailable/non-Running state or manual pause clears visible devices, links and samples, cancels the observation and requires explicit user consent to resume; denied/closed/minimized windows do not start new polling automatically.

- Only the x64 process's actual Program Files Tailscale/tailscale.exe is considered; no PATH search, chosen binary, service configuration or shell. Reject reparse paths; read-lock during verification and process use, validate OS Authenticode trust and publisher simple name Tailscale Inc. The trust call uses the system's local cached certificate policy, not an online real-time revocation check. Fail closed on absent/untrusted binaries. The app itself is an unsigned local preview.
- Execute only fixed status --json, or explicit ping --c=1 --timeout=3s --until-direct=false with a parsed currently observed Tailscale IPv4 CGNAT/IPv6 ULA address. No other arguments, commands, alternate API socket environment overrides, sign-in URL, elevation, VPN management or access changes. Use only existing Windows user's permissions.
- Bound CLI output to 4 MiB status / 16 KiB ping and 64 KiB stderr, strict UTF-8, process timeout 5/7s, cancel and terminate bounded process. Status reader runs off UI thread; failures expose generic state, no raw output logging. Windows signature API is a separate OS operation (not subprocess timer).
- Schema validates known backend states, requires current identity to display Running data (tailnet stable ID or both legacy name/suffix, local node stable ID and user ID), filters ShareeNode, caps peers, treats missing counters as missing, rejects ambiguous duplicate stable IDs. Account/profile/permission change clears selection, history, links and measurements before display. CLI state is a local snapshot; policy can change immediately after a read. Foreground actions serialize and refresh first; late ping results must still match scope, node key and address; no network scanning.
- Read-only means no configuration or service control. The user-initiated Tailscale Ping will still generate a single probe. No test contacted a real peer.

## User-entered links

- Explicit add and save. Require absolute HTTP(S) scheme and valid host/port, reject credentials, empty authority, encoded authority, controls/whitespace, backslashes, query and fragment. Visibly show canonical host and port; use a tooltip for actual user-entered path. User must ensure link corresponds to intended service; no claim URL belongs to device; do not enter credentials/tokens in a path.
- Visible current scope + peer verification before invoking; no URL pre-request, favicon, WebView or direct app network call. Windows.System.LauncherOptions.IgnoreAppUriHandlers=true directs HTTP(S) to default browser. No manual invocation of another protocol or fallback shell. If launcher fails, use the explicit Copy action. Browser's own navigation, redirect, certificate/security and content behavior are outside our control.
- Per Windows user DPAPI CurrentUser plus entropy derived from profile hash. Store only user-entered label, canonical URL and hashed peer id in bounded encrypted files; never save raw status, account strings, login URLs, raw keys or other private endpoints. Save through own temporary file plus replace. If storage is corrupt/unavailable, refuse writes instead of replacing. Disconnected/permission-denied/unverified networks expose no old links. Links belonging to unavailable peers remain encrypted but hidden. To reset this app's stored links locally, close MeshShine Windows and manage the app-specific links folder at %LOCALAPPDATA%\MeshShine\Windows\links (deleting a file loses those manually saved links). No account data transmitted.

## Verified and not verified

- Build uses installed Windows 11 .NET Framework 4.8.1 WPF compiler and platform WinRT metadata. x64 asInvoker manifest, no additional runtime packages or changes to the system.
- Initial pre-gate development diagnostic previously read the installed signed official CLI (file version 1.104.6), without printing status content. After reviewing Windows active-user semantics, this diagnostic was replaced: final --check does only passive GUI validation, no CLI or LocalAPI connection. The corrected build has not made a live status request, real peer Ping or service-link request.
- Tests run separate binary with bounded subprocess fixture, malformed schema, no-state and account changes, actual DPAPI, URI parsing, fake actions and production WPF RenderTargetBitmap previews. Native WPF Window shown invisible/nonactivated with injected core for lifecycle, no requests on launch/denied consent, stale action and stopped polling tests; controlled child tests cover denied/lost GUI lease. Synthetic input only.
- Real visible-window interaction with user, hardware animation/frame time, high-DPI/Windows 10/ARM64, real default browser opening/actual RTT and alternate policy combinations not verified. No unsigned program whitelisting or platform security bypass.

## Reference contracts (read, not copied)

- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnserver/server.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnstate/ipnstate.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/cmd/tailscale/cli/status.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/cmd/tailscale/cli/ping.go
- https://tailscale.com/docs/reference/connection-types
- https://learn.microsoft.com/en-us/uwp/api/windows.system.launcheroptions.ignoreappurihandlers
