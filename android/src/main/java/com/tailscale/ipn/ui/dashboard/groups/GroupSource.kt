package com.tailscale.ipn.ui.dashboard.groups

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.tailscale.ipn.App
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.ui.dashboard.StatusSample
import com.tailscale.ipn.ui.dashboard.TagStatusSample
import com.tailscale.ipn.ui.dashboard.TagStatusPeer
import com.tailscale.ipn.ui.localapi.Client
import com.tailscale.ipn.ui.model.IpnLocal
import com.tailscale.ipn.ui.model.IpnState
import com.tailscale.ipn.ui.model.Netmap
import com.tailscale.ipn.ui.model.Tailcfg
import com.tailscale.ipn.ui.notifier.OwnedFavorites
import com.tailscale.ipn.ui.notifier.favoriteRoster
import com.tailscale.ipn.ui.util.PeerSet
import com.tailscale.ipn.ui.util.withPinnedSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal fun groupScope(profile: IpnLocal.LoginProfile?, netmap: Netmap.NetworkMap?): GroupScope? {
  val p = profile ?: return null
  val nm = netmap ?: return null
  val self = nm.SelfNode
  return GroupScope(p.ID, p.ControlURL.orEmpty(), self.StableID, self.User, nm.Domain, self.Key)
      .takeIf { it.ready }
}

/** Intersect the directory published by PeerCategorizer with the latest roster and identity.
 * Tag/status metadata and saved pins must never introduce a peer hidden by policy.
 */
internal fun visibleGroupNodes(netmap: Netmap.NetworkMap?, categorized: List<PeerSet>): List<Tailcfg.Node> {
  val nm = netmap ?: return emptyList()
  val current = (listOf(nm.SelfNode) + nm.Peers.orEmpty()).associateBy { it.StableID }
  return categorized.flatMap { it.nodes }.mapNotNull { entry ->
    current[entry.StableID]?.takeIf { it.StableID.isNotBlank() && it.Key == entry.Key && !it.isMullvadNode }
  }.distinctBy { it.StableID }.sortedWith(compareBy<Tailcfg.Node> { it.StableID != nm.SelfNode.StableID }
      .thenBy { it.displayName.lowercase(java.util.Locale.ROOT) }.thenBy { it.StableID })
}

internal fun verifiedGroupTags(scope: GroupScope, status: IpnState.Status?): VerifiedTags? {
  // Preserve the baseline input contract used by existing schema tests.
  val projected = status?.let {
    TagStatusSample(it.BackendState,
        it.Self?.let { peer -> TagStatusPeer(peer.ID, peer.PublicKey, peer.UserID, peer.Tags) },
        it.Peer?.mapValues { (_, peer) -> TagStatusPeer(peer.ID, peer.PublicKey, peer.UserID, peer.Tags) })
  }
  return verifiedGroupTagSample(scope, projected)
}

internal fun verifiedGroupTagSample(scope: GroupScope, status: TagStatusSample?): VerifiedTags? {
  if (!scope.ready || status?.BackendState != "Running") return null
  val self = status.Self ?: return null
  if (self.ID != scope.self || self.UserID != scope.user || self.PublicKey != scope.selfKey) return null
  val rows = status.Peer.orEmpty().entries.mapNotNull { (key, row) ->
    if (key.isBlank() || row.PublicKey != key || row.ID.isBlank()) null
    else ReportedTags(row.ID, key, row.Tags)
  }
  val byId = rows.groupBy { it.id }.mapNotNull { (id, candidates) ->
    candidates.singleOrNull()?.let { id to it }
  }.toMap()
  return VerifiedTags(scope, byId)
}

internal fun eligibleTagSnapshot(sample: StatusSample, afterProfileCheck: Long): Boolean =
    sample.requestedAt > afterProfileCheck && sample.elapsed >= sample.requestedAt && sample.tagStatus != null

private suspend fun queryTags(g: GroupScope, samples: StateFlow<StatusSample?>): VerifiedTags? = try {
  withTimeoutOrNull(5500L) {
    if (MDMSettings.configuredFlow.value || MDMSettings.isMDMConfigured) return@withTimeoutOrNull null
    val client = Client(this)
    suspend fun currentProfile(): IpnLocal.LoginProfile? = suspendCancellableCoroutine { cont ->
      client.currentProfile { result -> if (cont.isActive) cont.resume(result.getOrNull()) }
    }
    fun IpnLocal.LoginProfile?.matches() = this?.ID == g.profile && this.ControlURL.orEmpty() == g.server
    if (!currentProfile().matches()) return@withTimeoutOrNull null
    val after = SystemClock.elapsedRealtime()
    // Wait for the NEXT normal traffic sample whose request began after
    // checking the current profile. No second status call or polling loop.
    val observed = samples.filterNotNull().first { eligibleTagSnapshot(it, after) }
    if (MDMSettings.configuredFlow.value || MDMSettings.isMDMConfigured || !currentProfile().matches())
      return@withTimeoutOrNull null
    verifiedGroupTagSample(g, observed.tagStatus)
  }
} catch (e: CancellationException) {
  throw e
} catch (_: Exception) {
  null
}

private class GroupStorage(context: Context) {
  private val prefs = context.getSharedPreferences("mesh_tag_groups", Context.MODE_PRIVATE)
  fun load(scope: GroupScope): Set<String> = prefs.getStringSet(scope.storageId, emptySet())
      .orEmpty().filter(::validStoredKey).take(MAX_COLLAPSED_SECTIONS).toSet()
  private fun validStoredKey(s: String) =
      s in setOf("local", "all", "favorites", "untagged", "unavailable") ||
          (s.length == 68 && s.startsWith("tag:") && s.drop(4).all { it in '0'..'9' || it in 'a'..'f' })
  fun save(scope: GroupScope, collapsed: Set<String>) {
    prefs.edit().putStringSet(scope.storageId, collapsed.filter(::validStoredKey).take(MAX_COLLAPSED_SECTIONS).toSet()).apply()
  }
  fun grouped(scope: GroupScope) = prefs.getBoolean(scope.storageId + ":byTag", false)
  fun setGrouped(scope: GroupScope, enabled: Boolean) {
    prefs.edit().putBoolean(scope.storageId + ":byTag", enabled).apply()
  }
}

internal data class DeviceGroupUi(
    val scopeAvailable: Boolean,
    val grouped: Boolean,
    val collapsed: Set<String>,
    val directory: TagDirectory,
    val nodes: Map<String, Tailcfg.Node>,
    val favoriteIds: Set<String>,
    val canFavorite: Boolean,
    val setGrouped: (Boolean) -> Unit,
    val toggleGroup: (DeviceGroup) -> Unit,
    val toggleFavorite: (Tailcfg.Node) -> Unit,
    val privacy: Boolean,
    val searching: Boolean,
)

/** Use only on the Devices tab; no polling while backgrounded, masked, or inactive.
 * The caller can keep this state above the lazy list. It adds no background service.
 */
@Composable
internal fun rememberTagGroupUi(
    profile: IpnLocal.LoginProfile?, netmap: Netmap.NetworkMap?, categorized: List<PeerSet>,
    query: String, masked: Boolean, active: Boolean,
    tagSnapshots: StateFlow<StatusSample?>,
): DeviceGroupUi {
  val manager = App.get().favoritesManager
  val owned by manager.ownedFavorites.collectAsState()
  val scope = groupScope(profile, netmap)
  val context = LocalContext.current.applicationContext
  val store = remember(context) { GroupStorage(context) }
  val lifecycle = LocalLifecycleOwner.current
  val configured by MDMSettings.configuredFlow.collectAsState()
  val usable = active && !masked && !configured && !MDMSettings.isMDMConfigured && scope != null
  var grouped by remember(scope) { mutableStateOf(scope?.let(store::grouped) ?: false) }
  var collapsed by remember(scope) { mutableStateOf(scope?.let(store::load).orEmpty()) }
  var tags by remember(scope, usable) { mutableStateOf<VerifiedTags?>(null) }
  val roster = remember(netmap, categorized) { visibleGroupNodes(netmap, categorized) }
  val currentRoster = rememberUpdatedState(roster.associateBy { it.StableID })
  val latestScope = rememberUpdatedState(scope)
  val latestUsable = rememberUpdatedState(usable)
  val usableOwner: OwnedFavorites? = owned?.takeIf {
    usable && tags?.scope == scope && it.binding.profile == scope.profile && it.binding.server == scope.server &&
        it.binding.roster == netmap?.favoriteRoster()
  }
  val favorites = usableOwner?.pins?.deviceIds.orEmpty().toSet()
  val reordered = remember(roster, favorites) {
    val pinned = listOf(PeerSet(0, null, roster)).withPinnedSection(favorites.toList())
    pinned.flatMap { it.nodes }.distinctBy { it.StableID }
  }
  LaunchedEffect(scope, usable, lifecycle) {
    if (scope == null || !usable) return@LaunchedEffect
    lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      tags = null
      try {
        while (isActive) {
          val result = queryTags(scope, tagSnapshots)
          if (isActive && scope == latestScope.value && latestUsable.value && !MDMSettings.configuredFlow.value && !MDMSettings.isMDMConfigured) tags = result
          delay(15_000)
        }
      } finally { tags = null }
    }
  }
  val peers = remember(reordered, scope) {
    reordered.map { GroupPeer(it.StableID, it.Key, it.displayName,
        listOf(it.Name) + it.Addresses.orEmpty(), it.StableID == scope?.self) }
  }
  val directory = remember(scope, peers, tags, favorites, query, grouped, masked, usable) {
    buildTagDirectory(scope.takeIf { usable }, peers, tags.takeIf { usable }, favorites, query, grouped && usable, masked)
  }
  return DeviceGroupUi(usable, grouped && usable, collapsed, directory, currentRoster.value, favorites,
      usableOwner != null,
      setGrouped = { value ->
        if (scope != null && latestScope.value == scope && latestUsable.value && !MDMSettings.isMDMConfigured && !MDMSettings.configuredFlow.value) {
          grouped = value
          store.setGrouped(scope, value)
        }
      },
      toggleGroup = { group ->
        if (scope != null && latestScope.value == scope && latestUsable.value && !MDMSettings.isMDMConfigured && !MDMSettings.configuredFlow.value && query.isBlank()) {
          collapsed = toggleCollapsed(collapsed, group)
          store.save(scope, collapsed)
        }
      },
      toggleFavorite = { node ->
        val live = currentRoster.value[node.StableID]
        if (usableOwner != null && latestUsable.value && latestScope.value == scope && !MDMSettings.isMDMConfigured && !MDMSettings.configuredFlow.value &&
            live != null && live.Key == node.Key && node.StableID != scope?.self) {
          manager.toggleDevice(node.StableID, usableOwner.binding)
        }
      },
      privacy = masked, searching = query.isNotBlank())
}
