# Windows 0.4.0-local control candidate safety boundary

This build is an independent frontend to an already installed official signed
Tailscale background service. It does not include or install that service,
drivers, a VPN core, or a separate Tailscale node. It never starts or stops the
service, elevates, stops the official GUI, changes the selected user profile
explicitly, or enables unattended mode. Preference mutation is limited to a separately confirmed WantRunning-only patch or an explicit ExitNodeID-only patch. An existing verified official authentication URL may be handed to the default browser only after explicit confirmation; no daemon login/start mutation.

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
  status, ping, close and the narrowly separated Prepare/Commit/Cancel connection, explicit exit and existing-link handoff capabilities. No arbitrary address/path/body/headers, user-supplied auth URL, arbitrary preference or protected service commands. Exit clear is a distinct explicit preparation, not an empty-token fallback.
  Environment overrides are removed. The child uses pinned upstream
  safesocket ordinary-user identification and the exact Administrators
  ProtectedPrefix pipe, not a dev pipe or TCP and no proxy/redirect. Each pipe server PID must match the ordinary-user SCM running service PID; the original watch pipe is also checked for liveness before every auxiliary request. No access to the protected LocalSystem process handle or elevation. Timeouts,
  UTF-8, request IDs and response sizes are bounded. Lost/denied/cancelled
  sessions cannot reopen automatically. Child exit/EOF releases the watch.
- Only the watch, status, explicit disco ping and separately confirmed narrow
  connection/exit control or existing-link handoff (see below) may be dispatched, never short requests absent an open watch. The latency probe uses a fresh current online non-self uniquely addressed peer; IP and latency return validation
  and an updated scope check occur before displaying. No real peer tests
  have been performed.
- Official local system policy reads gate use; hidden UI and unfamiliar
  hidden device categories deny access; both reviewed versions request daemon-side
  effective policy/visibility notices and restricts unfamiliar configured
  device-visibility policies rather than bypass them. Status is bounded,
  with only known daemon states and whitelisted node IDs, display names,
  Tailscale IPs, counters, path markers and status returned to WPF. Raw preferences, keys, private endpoint addresses and health text never leave the bridge; the only raw AuthURL transfer is a successful one-use, explicitly confirmed private handoff to the parent, never normal status or storage. ShareeNode is withheld; non-running and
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
visibly, device DPI and animation frame timings remain unverified. First sign-in/new profiles and official-service installation/update remain future work. Existing-link authentication and connect/disconnect/exit preference changes must be verified in a controlled real session before relying on them. Do not use in a production network before testing the particular
configuration and obtaining approval for any connectivity effects.

## Fixed official contracts

- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnserver/server.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnlocal/local.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/backend.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/localapi/localapi.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/safesocket/pipe_windows.go
- https://github.com/tailscale/tailscale/blob/v1.104.6/ipn/backend.go
- https://tailscale.com/docs/how-to/run-unattended


## Narrow explicit connection control in 0.3.0

Both reviewed daemon versions share the same official preference and profile
permission contract. Prepare uses the same live pinned service and Watch;
it requires successful write-permission-gated GETs of /profiles/current and
/profiles/, exactly one current existing official profile, LocalUserID
matching the ordinary Windows token SID, a known stable node and matching
running self, plus consistent WantRunning/LoggedOut and observed state.

The local official Windows syspolicy store must initialize machine and current-
user HKLM/HKCU scopes. Both are explicitly reloaded, verified empty/unmanaged,
and bound to a policy-change generation. Both versions request NotifySysPolicyChanges (1<<17), whose initial daemon snapshot is scoped to the named-pipe SID; it must also be empty. Missing initial evidence leaves the legacy observation read-only. A managed/unknown policy event cannot re-enable writes during that watch. Fresh local machine+user proof remains mandatory because older callback scope behavior may differ. Uncertain policy, elevated/system token or competing official
GUI/CLI process refuses the candidate action (never stops them).

Prepare yields only a random opaque one-use UI token. Explicit separate modal
confirmation is required. Before commit, the bridge repeats fresh profile,
policy and preference reads; same session/revision, owner, profile/token
and 30-second confirmation window; fixed POST-free PATCH /prefs with exactly
WantRunningSet and WantRunning; no arbitrary endpoints, body or profile.
The HTTP client never retries/replays writes. After acknowledgement, verify
same profile/policy and display the actual Watch state. Ambiguous response is
unknown, not a success or retry. There is no daemon-wide atomic compare-and-
swap or guarantee against an external same-SID/SYSTEM actor racing the final
send. This 0.3.0 connection contract remains unchanged in 0.4.0; the new separately reviewed exit and existing-link gates are described below. Automatic/unresolved exit configuration remains denied. Tests never issue a real LocalAPI control command.


A connection click freezes the displayed Running scope/epoch. A new status
reply with a different scope invalidates it; preparation also requires a recent
actually presented IPC status revision and matching self/user/key/tailnet,
not an internal hidden status read. Explicit empty ControlURL fields and
the two upstream hosted synonyms normalize to the known default; absent,
null or custom fields deny. If the acknowledged preference is followed by
a lost watch, the UI preserves the session failure notice and marks the
control outcome unknown rather than asserting success.

## 0.4.0-local additions

Existing-link browser handoff and explicit exit selection/clear are added only under the independently reviewed narrow contracts in [ENTRY_CONTRACT.md](ENTRY_CONTRACT.md). Both require the verified live same-profile session, independently checked empty user/machine/daemon policies, ordinary matching owner and explicit confirmation. The exit request contains only ExitNodeID and ExitNodeIDSet; ambiguity never triggers replay. Login does not send login/start or execute the CLI; only a fresh existing official URL is privately handed to the browser, once per observation. First sign-in and profile switching remain unavailable. Local synthetic tests do not verify actual login, VPN route or real service side effects. Tray hide ends the observation; restore does not reopen it. No raw network details are saved by desktop placement. See [DESKTOP.md](DESKTOP.md).
