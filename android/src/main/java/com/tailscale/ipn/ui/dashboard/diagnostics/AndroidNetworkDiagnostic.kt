package com.tailscale.ipn.ui.dashboard.diagnostics

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Process
import com.tailscale.ipn.IPNService
import com.tailscale.ipn.ui.model.Ipn
import com.tailscale.ipn.ui.notifier.Notifier
import com.tailscale.ipn.ui.viewModel.IpnViewModel.NodeState
import java.net.Inet4Address
import java.net.Inet6Address
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private inline fun <T> osRead(block: () -> T): T? = try {
  block()
} catch (_: RuntimeException) {
  null // Permissions, race, or vendor restrictions: unknown, never inferred false.
} catch (_: LinkageError) {
  null // Vendor/API mismatch. No hidden API fallback.
}

private fun currentCore(nodeState: NodeState?, tunCallback: Boolean?): CoreDiagnostic {
  val state = Notifier.state.value
  val prefs = if (state == Ipn.State.NeedsLogin || state == Ipn.State.InUseOtherUser ||
      state == Ipn.State.NoState) null else Notifier.prefs.value
  val running = state == Ipn.State.Running
  val hasMap = Notifier.netmap.value != null
  val display = if (!running || !hasMap || prefs == null) RemoteDisplay.Undetermined else when (nodeState) {
    NodeState.ACTIVE_AND_RUNNING, NodeState.OFFLINE_ENABLED -> RemoteDisplay.RemoteSelected
    NodeState.NONE, NodeState.ACTIVE_NOT_RUNNING, NodeState.OFFLINE_DISABLED,
    NodeState.RUNNING_AS_EXIT_NODE -> RemoteDisplay.NotRemoteSelected
    // The upstream managed-offline branch does not establish an active exit ID.
    NodeState.OFFLINE_MDM, null -> RemoteDisplay.Undetermined
  }
  val advertised = advertisedDefaults(prefs?.AdvertiseRoutes)
  return CoreDiagnostic(corpDns = prefs?.CorpDNS,
      activeExitConfigured = prefs?.let { !it.activeExitNodeID.isNullOrBlank() },
      displayedSelection = display,
      // Null health/maps are not evidence of no warnings. Never read titles or warning codes.
      healthWarningPresent = if (running) Notifier.health.value?.Warnings?.values?.any { it != null } else null,
      lastTunActiveCallback = tunCallback,
      rememberedExitConfigured = prefs?.let { !it.selectedExitNodeID.isNullOrBlank() },
      advertisedV4Default = advertised.first,
      advertisedV6Default = advertised.second)
}

private fun NetworkCapabilities?.ownVpn(): Boolean? {
  if (this == null || !hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null
  if (Build.VERSION.SDK_INT < 30) return null
  // Only compare to self. Do not retain/emit UID or request location permissions.
  return osRead { ownerUid == Process.myUid() }?.takeIf { it } ?: null
}

/** Transport flags from the verified VPN capabilities. They are *not* a packet-traced path. */
private fun transportFlags(cap: NetworkCapabilities): Set<VpnTransport> = buildSet {
  if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add(VpnTransport.Wifi)
  if (cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add(VpnTransport.Cellular)
  if (cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add(VpnTransport.Ethernet)
  if (cap.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) add(VpnTransport.Bluetooth)
  val other = cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE) ||
      (Build.VERSION.SDK_INT >= 27 && cap.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN)) ||
      (Build.VERSION.SDK_INT >= 31 && cap.hasTransport(NetworkCapabilities.TRANSPORT_USB)) ||
      (Build.VERSION.SDK_INT >= 34 && cap.hasTransport(NetworkCapabilities.TRANSPORT_THREAD)) ||
      (Build.VERSION.SDK_INT >= 35 && cap.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE))
  if (other) add(VpnTransport.Other)
}

private fun sampleOwnedLink(cm: ConnectivityManager, target: Network): VpnLinkDiagnostic {
  val link = osRead { cm.getLinkProperties(target) } ?: return VpnLinkDiagnostic()
  // Family and default-route booleans only. isDefaultRoute is a unicast /0 route.
  // Never inspect the bytes/strings of destination, gateway, addresses, or DNS server values.
  val v4 = osRead { link.routes.any { it.isDefaultRoute && it.destination.address is Inet4Address } }
  val v6 = osRead { link.routes.any { it.isDefaultRoute && it.destination.address is Inet6Address } }
  val dnsCount = osRead { link.dnsServers.size }
  val mtu = if (Build.VERSION.SDK_INT >= 29) reportedMtu(osRead { link.mtu }) else null
  val privateDns = if (Build.VERSION.SDK_INT >= 28) osRead { link.isPrivateDnsActive } else null
  return VpnLinkDiagnostic(v4, v6, dnsCount, mtu, privateDns)
}

private data class DefaultReading(val network: Network?, val vpn: Boolean?)

private fun readDefault(cm: ConnectivityManager): DefaultReading? = osRead {
  val network = cm.activeNetwork
  DefaultReading(network, network?.let { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) })
}

@Suppress("DEPRECATION") // One-shot public allNetworks read; do not request or register any network.
private fun readAndroid(context: Context): AndroidDiagnostic {
  val cm = osRead { context.getSystemService(ConnectivityManager::class.java) } ?: return AndroidDiagnostic()
  val beginning = readDefault(cm)
  val listed = osRead { cm.allNetworks.toList() }
  // A self-excluded split-tunnel app may have a physical default while its own VPN is still visible.
  val networks = (listOfNotNull(beginning?.network) + listed.orEmpty()).distinct()
  val capabilities = networks.map { network -> osRead { cm.getNetworkCapabilities(network) } }
  val choices = networks.indices.map { index ->
    val capability = capabilities[index]
    VpnCandidate(networks[index] == beginning?.network,
        capability?.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
        capability.ownVpn())
  }
  if (beginning?.vpn != choices.firstOrNull { it.appDefault }?.vpnTransport) return AndroidDiagnostic()
  val choice = selectOwnedVpn(choices, listed != null && beginning != null)
  val chosen = choice.ownedIndex
  if (chosen == null) {
    // Never substitute LinkProperties of the physical default or a foreign/unverified VPN.
    if (beginning == null || readDefault(cm) != beginning) return AndroidDiagnostic()
    return AndroidDiagnostic(beginning.vpn, choice.evidence)
  }
  val target = networks[chosen]
  val cap = capabilities[chosen] ?: return AndroidDiagnostic()
  val flags = osRead { transportFlags(cap) }
  val link = sampleOwnedLink(cm, target)
  val repeatedLink = sampleOwnedLink(cm,target)
  val after = osRead { cm.getNetworkCapabilities(target) }
  val afterFlags = after?.let { osRead { transportFlags(it) } }
  // Network snapshots can race across handover. Prefer an honest unknown on a detected change.
  if (beginning == null || readDefault(cm) != beginning) return AndroidDiagnostic()
  if (after.ownVpn() != true || afterFlags != flags) return AndroidDiagnostic(beginning.vpn)
  return AndroidDiagnostic(beginning.vpn, choice.evidence, flags.orEmpty(),
      link.takeIf { it == repeatedLink } ?: VpnLinkDiagnostic()).ownedOnly()
}

/** Only the caller's existing live service may provide these flags. Do not start/bind/create it. */
internal fun readExistingVpnPolicy(service: VpnService?): VpnPolicyDiagnostic {
  if (Build.VERSION.SDK_INT < 29 || service !is IPNService) return VpnPolicyDiagnostic()
  return VpnPolicyDiagnostic(osRead { service.isAlwaysOn }, osRead { service.isLockdownEnabled })
}

/** Manual snapshot; no network packets, polling, preference changes, or persistence.
 * The display provider must be an existing thread-safe StateFlow value read (not a new request).
 * Its values and Notifier's values before and after the OS call are compared; a changing field
 * is unknown rather than a potentially misleading cross-snapshot comparison. */
internal suspend fun collectNetworkDiagnostic(
    context: Context,
    displayedExit: () -> NodeState?,
    existingService: VpnService? = null,
    tunCallback: () -> Boolean? = { null },
): NetworkDiagnostic = withContext(Dispatchers.IO) {
  val before = osRead { currentCore(osRead(displayedExit), osRead(tunCallback)) } ?: CoreDiagnostic()
  val os = osRead { readAndroid(context.applicationContext) } ?: AndroidDiagnostic()
  val policy = readExistingVpnPolicy(existingService)
  val after = osRead { currentCore(osRead(displayedExit), osRead(tunCallback)) } ?: CoreDiagnostic()
  NetworkDiagnostic(stableCore(before, after), os.ownedOnly(), policy)
}
