# Windows changelog

## 0.2.0 - local preview

- Own continuous foreground watch through the official signed, installed background service. No official GUI prerequisite.
- Explicit session consent; no automatic takeover or reconnect; limited to existing configured profiles.
- Private bounded bridge IPC, policy gates, whitelisted status and controlled latency probe.
- Passive installed-service/bridge checksum diagnostic. Synthetic IPC and WPF lifecycle tests only; live VPN session unverified.

## 0.1.0 — local preview, not released
- Native WPF / C# x64 read-only official Tailscale companion, pure-black/lime dashboard and light theme.
- Observed device state, 60-second local counter matrix, path and user-initiated bounded latency check.
- User-created device service addresses, default-browser open/copy/explicit remove, scope-isolated DPAPI storage.
- Simplified Chinese and English, native keyboard and short navigation transition.
- Explicit opt-in for status polling; verify the official same-user GUI per request, stop on failure and disclose Windows profile side effects. Direct path takes precedence over relay claims.
- Local portable unsigned executable; no new network core, driver, service or installer.
