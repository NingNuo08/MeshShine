package com.tailscale.ipn.ui.dashboard.alerts

import android.content.Context
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tailscale.ipn.R
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.ui.model.Netmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The caller supplies the already MDM-filtered roster intersected with the current netmap.
 * In-app labels are ephemeral. This module never fetches a roster or probes the network. */
internal data class AlertPeer(val stableId: String, val online: Boolean?, val label: String)
internal data class AlertRow(val key: String, val label: String, val online: Boolean?, val watched: Boolean,
    val lastChange: Boolean?)
internal data class DeviceAlertsUi(
    val available: Boolean,
    val enabled: Boolean,
    val systemNotices: Boolean,
    val permitted: Boolean,
    val watchedCount: Int,
    val rows: List<AlertRow>,
    val recent: List<AlertRow>,
    val setEnabled: (Boolean) -> Unit,
    val setSystemNotices: (Boolean) -> Unit,
    val setWatched: (String, Boolean) -> Unit,
    val clearWatches: () -> Unit,
    val refresh: () -> Unit,
)

private object AlertSessionRevision { val state = MutableStateFlow(0L) }

/** Call after a successful explicit logout/switch, even if MainView is not composed. */
@MainThread
internal fun clearDeviceAlertScope(context: Context) {
  DeviceAlertStore(context.applicationContext).save(null)
  AlertSessionRevision.state.update { it + 1L }
  AlertNotification.cancel(context.applicationContext)
}

private data class AlertItem(val key: String, val online: Boolean?, val label: String)

private data class AlertInput(
    val account: String?, val scope: AlertScope?, val signedOut: Boolean,
    val active: Boolean, val allowed: Boolean, val peers: List<AlertItem>, val epoch: Any?, val revision: Long, val snapshotToken: Any,
)

private class DeviceAlertController(private val context: Context) {
  private val store = DeviceAlertStore(context)
  private val engine = WatchEngine()
  private val continuity = SnapshotContinuity()
  private val throttle = NoticeThrottle()
  private var config by mutableStateOf(store.load())
  private var bound by mutableStateOf<AlertScope?>(null)
  private var boundEpoch by mutableStateOf<Any?>(null)
  private var revision = AlertSessionRevision.state.value
  private var noticeInvalidated = false
  private var changes by mutableStateOf<List<WatchedChange>>(emptyList())
  private var permission by mutableStateOf(false)
  var deadline by mutableStateOf<Long?>(null)
    private set

  private fun set(value: AlertConfig?) {
    if (config != value) { config = value; store.save(value) }
  }

  private fun allowed(input: AlertInput): Boolean = input.allowed && !MDMSettings.isMDMConfigured && !MDMSettings.configuredFlow.value

  fun pause(cancelNotice: Boolean = false) {
    engine.suspend()
    continuity.pause()
    throttle.clearPending()
    changes = emptyList()
    deadline = null
    bound = null
    boundEpoch = null
    if (cancelNotice) AlertNotification.cancel(context)
  }

  fun sync(input: AlertInput) {
    val newestRevision = AlertSessionRevision.state.value
    if (revision != newestRevision) {
      revision = newestRevision
      set(null)
      pause(cancelNotice = true)
      continuity.reset()
    }
    if (input.revision != newestRevision) return
    val old = config
    set(reconcileAlertConfig(old, input.account, input.scope, input.signedOut))
    val scope = input.scope?.takeIf { config?.scope == it && !input.signedOut }
    val allow = allowed(input)
    val invalidate = input.signedOut || !allow
    if (old?.scope != config?.scope) {
      pause(cancelNotice = true)
      continuity.reset()
    } else if (invalidate && !noticeInvalidated) pause(cancelNotice = true)
    noticeInvalidated = invalidate
    if (!input.active || scope == null || !allow) {
      if (bound != null || deadline != null) pause()
      return
    }
    val current = config ?: return
    if (bound != scope || boundEpoch != input.epoch) {
      pause()
      bound = scope
      boundEpoch = input.epoch
    }
    if (!current.enabled) {
      permission = false
      engine.suspend()
      continuity.reset()
      throttle.clearPending()
      changes = emptyList()
      deadline = null
      return
    }
    permission = AlertNotification.permitted(context)
    // A resume can initially expose the exact old cached netmap. Wait for its first refresh,
    // then build the baseline rather than generating historical events from the refreshed map.
    if (!continuity.accept(input.snapshotToken)) return
    val roster = input.peers.associate { it.key to it.online }
    val now = SystemClock.elapsedRealtime()
    val notices = current.systemNotices && permission
    val observed = engine.observe(now, current.watched, roster)
    changes = (observed.asReversed() + changes).distinctBy { it.key }
        .filter { it.key in current.watched && roster[it.key] != null }.take(ALERT_RECENT_LIMIT)
    val outgoing = throttle.update(now, observed, current.watched, roster, notices)
    if (outgoing.isNotEmpty()) AlertNotification.publish(context, outgoing)
    deadline = listOfNotNull(engine.deadline(), throttle.deadline()).minOrNull()
  }

  private fun edit(input: AlertInput, change: (AlertConfig) -> AlertConfig) {
    val current = config ?: return
    // Old UI callbacks cannot modify a newly logged-in profile or a hidden peer.
    if (input.revision != AlertSessionRevision.state.value || !input.active || input.signedOut || !allowed(input) ||
        input.scope == null || input.scope != bound || current.scope != bound || input.epoch != boundEpoch) return
    val next = change(current)
    if (next != current) {
      set(next)
      if ((current.enabled && !next.enabled) || (current.systemNotices && !next.systemNotices)) {
        throttle.clearPending()
        AlertNotification.cancel(context)
      }
      if ((current.watched - next.watched).isNotEmpty()) AlertNotification.cancel(context)
    }
    sync(input)
  }

  fun view(input: AlertInput, latest: () -> AlertInput): DeviceAlertsUi {
    val current = config?.takeIf { it.scope == input.scope && it.scope == bound && input.epoch == boundEpoch && input.active &&
        input.revision == AlertSessionRevision.state.value && !input.signedOut && allowed(input) }
    val roster = if (current == null) emptyList() else input.peers.map { peer ->
      val key = peer.key
      AlertRow(key, peer.label, peer.online, key in current.watched,
          if (peer.online == null || key !in current.watched || !current.enabled) null else changes.firstOrNull { it.key == key }?.online)
    }
    val byKey = roster.associateBy { it.key }
    // Mapping stored hashes to labels uses only the current profile's allowed peers.
    val recent = if (current == null) emptyList() else changes.mapNotNull { byKey[it.key] }.filter { it.watched && it.lastChange != null }
    val expectedScope = input.scope
    fun withCurrent(action: (AlertInput) -> Unit) {
      val actual = latest()
      if (actual.scope != null && actual.scope == expectedScope && actual.epoch == input.epoch && actual.revision == input.revision) action(actual)
    }
    return DeviceAlertsUi(
        current != null, current?.enabled == true, current?.systemNotices == true,
        current != null && permission, current?.watched?.size ?: 0, roster, recent,
        { value -> withCurrent { edit(it) { c -> c.copy(enabled = value) } } },
        { value -> withCurrent { edit(it) { c -> c.copy(systemNotices = value) } } },
        { key, value -> withCurrent { fresh ->
          if (fresh.peers.any { it.key == key })
            edit(fresh) { c -> c.watching(key, value) }
        } },
        { withCurrent { edit(it) { c -> c.copy(watched = emptySet()) } } },
        { withCurrent(::sync) },
    )
  }
}

/** Compose above the running branch, and feed only the existing filtered netmap projection.
 * ON_STOP and disconnect suspend observation; no timer runs in the background. The one-shot
 * coroutine uses only a cached snapshot and handles debounce/notice cooldown deadlines. */
@Composable
internal fun rememberDeviceAlerts(
    profileId: String?,
    controlUrl: String?,
    netmap: Netmap.NetworkMap?,
    running: Boolean,
    loggedOut: Boolean,
    peers: List<AlertPeer>,
    allowed: Boolean,
    masked: Boolean,
    connectionEpoch: Any? = null,
): DeviceAlertsUi {
  val context = LocalContext.current
  val controller = remember(context.applicationContext) { DeviceAlertController(context.applicationContext) }
  val owner = LocalLifecycleOwner.current
  var foreground by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
  val account = remember(profileId, controlUrl) { alertAccount(profileId, controlUrl) }
  val scope = remember(account, netmap?.SelfNode?.StableID, netmap?.SelfNode?.User, netmap?.Domain) {
    alertScope(account, netmap?.SelfNode?.StableID, netmap?.SelfNode?.User, netmap?.Domain)
  }
  val maskLabel = stringResource(R.string.dash_masked)
  val visible = remember(scope, netmap?.Peers, peers, masked, maskLabel, netmap?.SelfNode?.StableID) {
    val activeRoster = netmap?.Peers.orEmpty().associateBy { it.StableID }
    if (scope == null) emptyList() else peers.mapNotNull { peer -> activeRoster[peer.stableId] }
        .filter { it.StableID.isNotBlank() && it.StableID != netmap?.SelfNode?.StableID }
        .distinctBy { it.StableID }.sortedBy { it.StableID }.mapIndexed { index, peer ->
          AlertItem(scope.key(peer.StableID), peer.Online,
              if (masked) "$maskLabel ${index + 1}" else peer.displayName)
        }
  }
  // Keep only the comparison epoch in memory; never write keys or session identifiers to disk.
  val epoch = connectionEpoch to netmap?.SelfNode?.Key
  val revision by AlertSessionRevision.state.collectAsState()
  val snapshotToken = remember(netmap) { Any() }
  val input = AlertInput(account, scope, loggedOut, running && foreground && scope != null, allowed, visible, epoch, revision, snapshotToken)
  val latest = rememberUpdatedState(input)
  DisposableEffect(controller, owner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_START -> foreground = true
        Lifecycle.Event.ON_STOP -> { foreground = false; controller.pause() }
        else -> Unit
      }
    }
    owner.lifecycle.addObserver(observer)
    onDispose { owner.lifecycle.removeObserver(observer); controller.pause() }
  }
  SideEffect { controller.sync(input.copy(active = input.active && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))) }
  val target = controller.deadline
  LaunchedEffect(controller, target, scope, epoch, revision, foreground, running, loggedOut, allowed) {
    if (target != null && foreground && running && !loggedOut && allowed) {
      delay((target - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
      if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) controller.sync(latest.value)
    }
  }
  return controller.view(input) { latest.value }
}
