package com.tailscale.ipn.ui.dashboard.startup

internal enum class StartupBackend { Unknown, OtherUser, Starting, Running, Stopped, NeedsLogin, MachineAuth, Stopping }
internal enum class HomeSurface { Pending, ReadyDashboard, Connect }
internal enum class StartupConnection { Fetching, Starting, Connected, Disconnected, Stopping }

internal fun connectionPresentation(state: StartupBackend, activeConfirmed: Boolean?): StartupConnection = when (state) {
  StartupBackend.Starting -> StartupConnection.Starting
  StartupBackend.Stopped -> StartupConnection.Disconnected
  StartupBackend.Stopping -> StartupConnection.Stopping
  StartupBackend.Running -> if (activeConfirmed == true) StartupConnection.Connected else StartupConnection.Fetching
  else -> StartupConnection.Fetching
}

internal fun homeSurface(state: StartupBackend, accountReady: Boolean, directoryReady: Boolean, policyReady: Boolean): HomeSurface =
    when {
      !policyReady || state == StartupBackend.Unknown || state == StartupBackend.OtherUser ||
          (state == StartupBackend.Starting || state == StartupBackend.Stopping) -> HomeSurface.Pending
      state == StartupBackend.Running ->
        if (accountReady && directoryReady) HomeSurface.ReadyDashboard else HomeSurface.Pending
      !accountReady && state != StartupBackend.NeedsLogin -> HomeSurface.Pending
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
    val profileId: String, val nodeId: Long?, val userId: Long, val server: String?,
    val domain: String?, val magicDns: String?,
)

internal fun controlServer(value: String?): String? {
  val normalized = value?.trim()?.trimEnd('/') ?: return null
  // These two hosted control URLs are official synonyms (v1.106.7 ipn.Prefs).
  return if (normalized.isEmpty() || normalized == "https://login.tailscale.com" ||
      normalized == "https://controlplane.tailscale.com") "https://controlplane.tailscale.com"
    else normalized
}
private fun dns(value: String?): String = value.orEmpty().trim().trimEnd('.').lowercase(java.util.Locale.ROOT)

internal fun accountMatches(profile: StartupProfile, prefServer: String?): Boolean =
    profile.profileId.isNotBlank() && profile.server != null && prefServer != null &&
        controlServer(profile.server) == controlServer(prefServer)

internal fun profileMatchesRoster(profile: StartupProfile, prefServer: String?, roster: StartupRoster?): Boolean {
  if (!accountMatches(profile,prefServer) || roster?.ready != true) return false
  val knownNode = profile.nodeId?.takeIf { it > 0 }
  if (knownNode != null) return knownNode == roster.nodeId && profile.userId == roster.userId
  // Older/partially populated profiles must prove both user and network, not a guessed owner.
  if (profile.userId != roster.userId || profile.userId <= 0) return false
  val magic = dns(profile.magicDns)
  val domain = dns(profile.domain)
  val network = dns(roster.domain)
  val hostname = dns(roster.dnsName)
  // An explicit MagicDNS network is stronger than a possibly shared organisation domain.
  return if (magic.isNotEmpty()) magic == network || hostname.endsWith(".$magic")
      else domain.isNotEmpty() && domain == network
}

internal data class DirectoryStamp(val roster: StartupRoster, val policyRevision: Long)
internal fun directoryMatches(stamp: DirectoryStamp?, roster: StartupRoster?, policyRevision: Long?): Boolean =
    stamp != null && roster?.ready == true && policyRevision != null &&
        stamp.roster == roster && stamp.policyRevision == policyRevision

internal data class ReadTicket(
    val state: StartupBackend, val roster: StartupRoster?, val server: String?,
    val policy: Long, val accountChange: Long, val attempt: Int,
)
