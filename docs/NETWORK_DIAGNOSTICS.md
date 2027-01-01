# Local anonymous VPN snapshot (Android)

This optional settings panel exists to investigate differences such as an affected app working with VPN disconnected and failing while MeshShine is connected with no visible remote exit. It is evidence gathering, **not a repair or a diagnosis of the cause**. A network snapshot cannot establish which DNS request, packet, route, destination or third-party app policy actually failed.

## Integration

Add a read-only settings entry that hosts NetworkDiagnosticsPanel(displayedExit = { existingIpnViewModel.nodeState.value }). The provider is an existing thread-safe state read, not a request. The panel opens empty and reads once per explicit press, on Dispatchers.IO. Closing it drops the in-memory result. There is no added service, job, receiver, callback registration, network request, ping, packet capture, permission prompt, preference/DNS/route change, raw log, or automatic upload. The optional copy button explicitly places only the fixed anonymous report on the clipboard; there is no share intent.

A live IPNService reference is not publicly available from the 1.4.0 UI. Leave existingService at its default null. If a future host already has the current live service, the optional provider may return that existing service; do not bind, launch or instantiate one merely to read flags. Its Always-on/lockdown fields are unknown on API <29 or if an existing verified service is not accessible.

## Interpretation and privacy boundaries

- Notifier.prefs.value supplies only CorpDNS (a reported preference, not effective DNS routing) and whether activeExitNodeID is nonempty. Never store or display the ID. Exit state mismatch compares **active selection representation** with that boolean, and requires both an available pref and an existing running netmap + NodeState projection. NodeState.NONE can mean the active exit peer was absent from the netmap. OFFLINE_MDM does not establish whether an active selection exists; it is unknown. A momentary mismatch is possible when independent flows update. Mismatch is not proof that a remote exit actually carries traffic. Core fields changing over the sample become unknown.
- Only the presence of a non-null health warning is reported. No warning keys, descriptions, text, payloads or contents. Missing health state/map remains unknown.
- Android's app-default-network VPN flag applies to **this process**. It is not a device-wide guarantee and split-tunneled apps may see different defaults. API 30+ owner comparison is required to attribute VPN LinkProperties to MeshShine. The direct getter or Android version/OEM may hide the owner. A confirmed owned default is preferred; an owned VPN visible outside this app default is used only when no competing unknown VPN can make it ambiguous. No VPN visible to this app is not a declaration that the system has no VPN.
- Use only transport flags on a verified VPN's own NetworkCapabilities as the reported underlying network type, never the phone's ordinary default network, and never infer actual packet paths. Android may report multiple transport flags. No underlying flags reported means unknown. Public getUnderlyingNetworks is not assumed available; no hidden API/reflection.
- LinkProperties is read only for the selected owned VPN. Report literal unicast IPv4/IPv6 /0 presence, DNS server count, positive explicitly reported MTU (0 means unset/default and becomes unknown), and API 28+ VPN Private DNS active. A missing /0 does not prove that every internet destination bypasses the tunnel; split routes, excludes, app policy and DNS behavior still matter. MTU is not a measured path MTU. DNS addresses, domain names, gateway, local addresses and resolver mode/name are never retained, rendered or serialized.
- If active-network identity/default type, VPN ownership, transport flags or link summary changes while sampling, the affected result is unknown. Stable duplicate summaries only reduce races; they are not an atomic kernel snapshot or a connectivity test.
- Only booleans, counts, bounded MTU, and fixed evidence/transport enums can enter NetworkDiagnostic or its fixed-format report. No model/device name, timestamp, account/tailnet, peer ID/key, address, raw JSON or credentials are collected as report fields. No diagnostics persistence.

Relevant public Android API references:
https://developer.android.com/develop/connectivity/network-ops/reading-network-state
https://developer.android.com/reference/android/net/NetworkCapabilities#getOwnerUid()
https://developer.android.com/reference/android/net/LinkProperties
https://developer.android.com/reference/android/net/RouteInfo#isDefaultRoute()
https://developer.android.com/sdk/api_diff/29/changes/android.net.VpnService

## Validation and release gate

- NetworkDiagnosticTest covers owned/unverified/non-default/ambiguous selection, missing values, preference mismatch, changing fields, route-sample sanitization and the exact whitelist report.
- NetworkDiagnosticsVisualTest contains two actual production presentation fixtures (fictional dark Chinese and large English unknown-data states). Render/update and inspect references in integrated Compose verification; no real OS or network state in previews.
- Base EN/Hans resources are mesh_network_diagnostics.xml (38 keys); other six locales must be aligned. The official overlay already copies dashboard/diagnostics and screenshot sources recursively. Add the default resources file android/src/main/res/values/mesh_network_diagnostics.xml and android/src/test/kotlin/com/tailscale/ipn/ui/NetworkDiagnosticTest.kt to its explicit source copy list.
- Verify the actual read-only button and report on the intended Android handset only when the owner chooses. Use the anonymized snapshots from the problematic and comparable known-working states; these are not substitutes for reproducible on-device tests. This isolated work does not contact DeepSeek, change user network settings, or reproduce the failure in a live tunnel.
