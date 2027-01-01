# Watched device alerts (Android)

This is an opt-in, foreground-only feature. It uses the same MDM-filtered, current-netmap projection as the phone directory and journal. It does not introduce a daemon, WorkManager job, background receiver, polling loop, reachability probe, or networking-core change.

## Contract and required integration

- Host rememberDeviceAlerts above the running-only branch **and above any settings navigation that can remove the directory**. If the existing single Page host uses a local dialog, host it and its settings/banner in that same owner. Only one observer/controller per Android activity.
- Pass profile ID + control server, latest Netmap.NetworkMap?, core running state, documented explicit sign-out state, existing eligible roster projection, current management-policy flag, and privacy mode. The hook re-intersects eligible stable IDs with the current netmap; it reads current Online: Boolean? and names from that map. It also fail-closes when existing MDM settings are configured; ordinary unmanaged sessions remain eligible. The optional connectionEpoch can be a non-secret monotonic revision already provided by the host. The hook notices changes to the current self node key.
- **Call clearDeviceAlertScope(context) on the main thread after a successful explicit logout/profile switch**, including switches/sign-outs from a destination that no longer hosts MainView. This helper clears private preferences and the tagged notification and invalidates any existing controller. It is not a network action. Do not call it on a normal temporary stop, reconnect, or screen pause.
- Use DeviceAlertSettings(ui) as a bounded scrollable section or dialog content; DeviceAlertBanner(ui, onOpen) is an optional unobtrusive link to the same preferences/changes. Never show unfiltered peers when constructing the roster. Notification permission is requested only if the user explicitly enables system notices in this UI.

    val deviceAlerts = rememberDeviceAlerts(
        profileId = user?.ID, controlUrl = user?.ControlURL, netmap = netmap,
        running = state == Ipn.State.Running,
        loggedOut = state == Ipn.State.NeedsLogin || state == Ipn.State.InUseOtherUser,
        peers = eligibleCurrentPeers.map { AlertPeer(it.StableID, it.Online, it.displayName) },
        allowed = !MDMSettings.isMDMConfigured, masked = privateMode,
    )

Temporarily unavailable identity and unknown status do not imply logout or offline. An actual scope change defaults to an entirely new, disabled configuration. The first known state after selection, a missing/null status, a connection-epoch change, and resuming visibility is a baseline, not an alert. A state change must stay unchanged in the **latest locally observed** snapshot for five seconds. The one-shot timer does not claim a fresh network measurement. No offline transition is synthesized from absence. If resuming still exposes the exact old cached netmap, the next changed netmap becomes the fresh baseline. This intentionally may miss the first post-resume change rather than mislabeling a cached observation as a new outage. Returning from an inactive screen does not reconstruct what occurred while away. If a navigation destination unloads the observer, that interval is likewise a gap.

Private preferences retain at most 50 watched IDs as deterministic scope-bound SHA-256 digests (not encryption); they store no hostname, IP, login address, real node ID, node key, event history, or packet content. Only the active account's settings persist; absent devices remain selected until cleared but cannot generate an event. At most 20 latest per-peer foreground events stay in the UI; labels resolve exclusively from the current permitted roster and are anonymized in privacy mode.

System notices are independently opt-in. A distinct channel/tag/ID (meshshine-device-alerts-v1 / meshshine-watched-devices / 7140) uses the existing MeshShine notification mark. It coalesces changes and replaces the existing alert at most once per 30 seconds within the observer lifetime. If permission is unavailable, in-app observation still works; notices suppressed by a permission/cooldown interruption, account switch, disconnect or pause are not replayed after returning. The notification contains only counts for confirmed locally observed online/offline changes and opens the app; no identifying device/account information or sensitive extras are sent to Android. Its visibility is SECRET on lockscreen. The existing VPN notification is untouched.

## Release gate

New mesh_peer_alerts.xml provides 18 English and Simplified Chinese strings. Add the same 18 keys to the other six supported language packs and validate format placeholders. The official-overlay rebuild already copies the recursive dashboard source directory and screenshot suite; add the default-English android/src/main/res/values/mesh_peer_alerts.xml and android/src/test/kotlin/com/tailscale/ipn/ui/DeviceAlertsTest.kt to its explicit source overlay list. Do not release this isolated branch until those checks, the real Compose renders, and integrated APK tests pass.

- DeviceAlertsTest pure JVM tests exercise defaults, scope changes, baseline/unknown/removed devices, re-entry, flaps, coalescing, cooldown and permission loss using wholly fictional identities.
- DeviceAlertsVisualTest has two fictional fixtures (360dp Chinese dark, 320dp English at 200% factor). Render/update then inspect and validate golden screenshots in the integrated build.
- No real VPN, real roster, phone notification permission dialog, Doze behavior or on-device rendering is used in these lightweight tests. The intended guarantee is foreground-local observation only, not a server-side outage monitor.
