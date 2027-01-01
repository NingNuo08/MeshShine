# Windows 0.2.0 local preview safety boundary

This build is an independent frontend to an already installed official signed
Tailscale background service. It does not include or install that service,
drivers, a VPN core, or a separate Tailscale node. It never starts or stops the
service, changes settings, elevates, stops the official GUI, changes the
selected user profile explicitly, or enables unattended mode.

## Foreground ownership

Windows ipnserver counts active requests and may select the caller's existing
profile on the first request and release it after the last. This is an official
service behavior, not a promise that "read-only" has no network side effects.
The app starts without HTTP/LocalAPI calls; a user must acknowledge the effect
and open its own continuous foreground watch. The bridge inherits the user's
ordinary token; the service validates access. The official GUI need not be
present. Closing the UI/session closes our stdin and watch; existing
Unattended/AlwaysOn policy is left intact. A stopped or unconfigured profile or
one belonging to a different user is not silently taken over or logged in.
Resume requires renewed explicit consent. Unknown daemon versions fail closed.

## Boundaries and data

- Passive SCM/service configuration and locally cached Authenticode trust for
  the installed Program Files Tailscale/tailscaled.exe, exact service account
  and path, no reparse. Supports verified source contracts 1.104.6 / 1.106.7.
  No launch of the CLI. --check only verifies passive preflight and the bridge
  file's embedded SHA-256; no live LocalAPI action. Cached signature policy
  is not an online revocation check. This package is itself unsigned.
- Launch a fixed sibling hash-checked bridge with inherited redirected
  stdin/stdout/stderr and no shell/listener. Private IPC is limited to open,
  status, ping and close. No external address/path/arguments/headers,
  authentication URLs, protected service commands or write controls.
  Environment overrides are removed. The child uses pinned upstream
  safesocket ordinary-user identification and the exact Administrators
  ProtectedPrefix pipe, not a dev pipe or TCP and no proxy/redirect. Each pipe server PID must match the ordinary-user SCM running service PID; the original watch pipe is also checked for liveness before every auxiliary request. No access to the protected LocalSystem process handle or elevation. Timeouts,
  UTF-8, request IDs and response sizes are bounded. Lost/denied/cancelled
  sessions cannot reopen automatically. Child exit/EOF releases the watch.
- Only the watch, status and a single explicit disco ping may be dispatched,
  never short requests absent an open watch. The latter uses a fresh current
  online non-self uniquely addressed peer; IP and latency return validation
  and an updated scope check occur before displaying. No real peer tests
  have been performed.
- Official local system policy reads gate use; hidden UI and unfamiliar
  hidden device categories deny access; v1.106.7 also requests daemon-side
  effective policy/visibility notices and restricts unfamiliar configured
  device-visibility policies rather than bypass them. Status is bounded,
  with only known daemon states and whitelisted node IDs, display names,
  Tailscale IPs, counters, path markers and status returned to WPF. Raw
  AuthURL, preferences, keys, private endpoint addresses and health text
  never leave the bridge. ShareeNode is withheld; non-running and
  permission-denied clear previous scope, history, selection and links.
- Link safety: explicit HTTP(S) URL without credentials/query/fragment,
  visibly show target host/port, no prefetch, embedded page, scan or request.
  Only explicit click invokes the OS default browser with
  IgnoreAppUriHandlers; copy is a fallback. User-entered links/labels are
  encrypted using Windows DPAPI CurrentUser and scope-derived entropy.
  Read/corruption failure refuses overwrite.

## Tests and limitations

A real controlled local named-pipe fixture (no service connection) verifies server PID, asynchronous watch liveness and refusal after simulated service restart or original watch EOF. Go tests inject a fake RoundTripper and test one durable watch, state,
permissions, unknown versions, EOF/cancellation, policy changes, bounded
input, projection, private-field exclusion, and explicit ping contract.
The actual C# child IPC is exercised with a separate synthetic fixture
process, including cancellation, duplicate/lost session, permission,
timeout, limit and checksum failures. WPF RenderTargetBitmap renders actual
components using synthetic data; native lifecycle test windows are invisible,
nonactivated and use a fake core. No test calls the actual official service,
changes its settings, starts/stops VPN, probes a real peer or opens a real
service link. Passive --check and the opt-in servicePID metadata-only test are the only actual installed-service diagnostics.

Live session/profile interaction with official GUI absent or present, two
Windows users, MDM/Unattended, daemon restart, showing the unsigned app
visibly, device DPI and animation frame timings remain unverified. Independent
login, start/stop, exit control and official-service installation/update are
future work. Do not use in a production network before testing the particular
configuration and obtaining approval for any connectivity effects.

## Fixed official contracts

- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnserver/server.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnlocal/local.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/backend.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/localapi/localapi.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/safesocket/pipe_windows.go
- https://github.com/tailscale/tailscale/blob/v1.104.6/ipn/backend.go
- https://tailscale.com/docs/how-to/run-unattended
