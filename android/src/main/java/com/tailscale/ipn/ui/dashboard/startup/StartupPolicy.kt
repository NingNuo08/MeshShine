package com.tailscale.ipn.ui.dashboard.startup

internal enum class StartupBackend { Unknown, OtherUser, Starting, Running, Stopped, NeedsLogin, MachineAuth, Stopping }
internal enum class HomeSurface { Pending, ReadyDashboard, Connect }
internal enum class StartupConnection { Fetching, Starting, Connected, BackendRunning, Disconnected, Stopping }

internal fun connectionPresentation(state: StartupBackend, activeConfirmed: Boolean?, verifiedRoster: Boolean = false): StartupConnection = when (state) {
  StartupBackend.Starting -> StartupConnection.Starting
  StartupBackend.Stopped -> StartupConnection.Disconnected
  StartupBackend.Stopping -> StartupConnection.Stopping
  StartupBackend.Running -> if (verifiedRoster && activeConfirmed == true) StartupConnection.Connected else StartupConnection.BackendRunning
  else -> StartupConnection.Fetching
}

internal fun homeSurface(state: StartupBackend, accountReady: Boolean, directoryReady: Boolean, policyReady: Boolean): HomeSurface =
    when {
      state == StartupBackend.Unknown || state == StartupBackend.OtherUser ||
          (state == StartupBackend.Starting || state == StartupBackend.Stopping) -> HomeSurface.Pending
      state == StartupBackend.Running ->
        if (accountReady && directoryReady && policyReady) HomeSurface.ReadyDashboard else HomeSurface.Pending
      else -> HomeSurface.Connect
    }

/** These identifiers are comparisons of existing in-memory model data, not a persisted cache. */
internal data class StartupRoster(
    val nodeId: Long, val stableId: String, val key: String, val userId: Long, val domain: String,
    val dnsName: String,
) {
  val ready: Boolean get() = nodeId > 0 && stableId.isNotBlank() && key.isNotBlank() && userId > 0
}
internal data class StartupProfile(
    val profileId: String, val nodeId: String?, val userId: Long, val server: String?,
    val domain: String?, val magicDns: String?,
)

internal fun controlServer(value: String?): String? {
  val normalized = value?.trim()?.trimEnd('/') ?: return null
  // These two hosted control URLs are official synonyms (v1.106.7 ipn.Prefs).
  return if (normalized.isEmpty() || normalized == "https://login.tailscale.com" ||
      normalized == "https://controlplane.tailscale.com") "https://controlplane.tailscale.com"
    else normalized
}
internal fun accountMatches(profile: StartupProfile, prefServer: String?): Boolean =
    profile.profileId.isNotBlank() && !profile.nodeId.isNullOrBlank() && profile.userId > 0 &&
        profile.server != null && prefServer != null && controlServer(profile.server) == controlServer(prefServer)

internal fun profileMatchesRoster(profile: StartupProfile, prefServer: String?, roster: StartupRoster?): Boolean =
    accountMatches(profile,prefServer) && roster?.ready == true &&
        profile.nodeId == roster.stableId && profile.userId == roster.userId

internal fun canStopPending(state: StartupBackend, policyReady: Boolean, forceEnabled: Boolean, busy: Boolean): Boolean =
    state == StartupBackend.Running && policyReady && !forceEnabled && !busy

internal data class PrivateRouteScope(val profileId: String, val stableId: String, val server: String?,
    val userId: Long, val policyEpoch: Long, val accountChange: Long)

// ViewModel stores on a NavBackStackEntry survive composition; a different scope must
// discard the previous stack before any account-dependent destination mounts again.
internal fun privateRouteAllowed(accepted: PrivateRouteScope?, current: PrivateRouteScope?): Boolean =
    accepted != null && accepted == current

internal data class RouteAccess(val localSettings: Boolean, val accountSelection: Boolean, val privateNetwork: Boolean)

/** Local installed-app preferences/diagnostics do not depend on an account roster.
 * Account selection needs proven local identity, private network views also need a fresh map.
 * A restored navigation store remains closed until its old entries have been removed. */
internal fun routeAccess(state: StartupBackend, policyReady: Boolean, current: Boolean,
    navigationPrepared: Boolean, accountAccepted: Boolean, mapVerified: Boolean): RouteAccess {
  val local = navigationPrepared && policyReady && current && state in listOf(
      StartupBackend.Running, StartupBackend.Stopped, StartupBackend.NeedsLogin, StartupBackend.MachineAuth)
  val accounts = local && state != StartupBackend.NeedsLogin && accountAccepted
  return RouteAccess(local,accounts,accounts && mapVerified)
}

internal data class DirectoryStamp(val roster: StartupRoster, val policyRevision: Long)
internal fun directoryMatches(stamp: DirectoryStamp?, roster: StartupRoster?, policyRevision: Long?): Boolean =
    stamp != null && roster?.ready == true && policyRevision != null &&
        stamp.roster == roster && stamp.policyRevision == policyRevision

internal data class ReadTicket(
    val state: StartupBackend, val roster: StartupRoster?, val server: String?,
    val policy: Long, val accountChange: Long, val attempt: Int,
)
