// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.notifier

import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.ui.localapi.Client
import com.tailscale.ipn.ui.model.Favorites
import com.tailscale.ipn.ui.model.FavoritesRequest
import com.tailscale.ipn.ui.model.Ipn
import com.tailscale.ipn.ui.model.IpnLocal
import com.tailscale.ipn.ui.model.IpnState
import com.tailscale.ipn.ui.model.Netmap
import com.tailscale.ipn.ui.model.ProfileID
import com.tailscale.ipn.ui.model.StableNodeID
import com.tailscale.ipn.util.TSLog
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** LocalAPI pins are profile scoped. These stamps prevent a stale directory from displaying or editing another profile's pins. */
internal data class FavoriteRoster(val selfId: StableNodeID, val user: Long, val domain: String, val key: String)
internal fun Netmap.NetworkMap.favoriteRoster() = FavoriteRoster(SelfNode.StableID, SelfNode.User, Domain, SelfNode.Key)
internal data class FavoriteBinding(val profile: ProfileID, val server: String, val roster: FavoriteRoster, val epoch: Long)
internal data class OwnedFavorites(val binding: FavoriteBinding, val pins: Favorites)

class FavoritesManager(
    private val ipnStateFlow: StateFlow<Ipn.State>,
    private val netmapFlow: StateFlow<Netmap.NetworkMap?>,
    private val scope: CoroutineScope,
    @OptIn(ExperimentalCoroutinesApi::class)
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val writeDebounce: Duration = 350.milliseconds,
    private val retryDelay: Duration = 2.seconds,
    private val scopedPolicyStamp: () -> Long? = MDMSettings::unconfiguredPresentationRevision,
) {
  private val TAG = "FavoritesManager"

  private val _favorites = MutableStateFlow<Favorites?>(null)
  val favorites: StateFlow<Favorites?> = _favorites

  private val _writing = MutableStateFlow(false)
  val writing: StateFlow<Boolean> = _writing

  private val _ownedFavorites = MutableStateFlow<OwnedFavorites?>(null)
  internal val ownedFavorites: StateFlow<OwnedFavorites?> = _ownedFavorites
  private val nodeFlow = netmapFlow.map { it?.favoriteRoster() }

  private data class QueuedWrite(
      val request: FavoritesRequest,
      val revision: Long,
      val generation: Long,
      val expected: FavoriteBinding? = null,
      val policyStamp: Long? = null,
  )

  private val client = Client(scope)
  // newer request replaces undelivered one
  private val writes = Channel<QueuedWrite>(Channel.CONFLATED)

  // All below guarded by dispatcher
  private var currentProfile: ProfileID? = null
  private var loadedForProfile: ProfileID? = null
  private var loadedForNode: FavoriteRoster? = null
  private var server = ""
  private var epoch = 0L
  private var profileSeq = 0L
  private var pendingWrite: Job? = null
  private var lastConfirmed: Favorites? = null
  private var editRevision = 0L
  private var generation = 0L
  // Do not let an unbound upstream edit inherit an unconfirmed scoped edit.
  private var guardedRevision: Long? = null
  private var guardedPolicyStamp: Long? = null

  init {
    scope.launch(dispatcher) {
      combine(ipnStateFlow, nodeFlow) { state, node -> state to node }
          .distinctUntilChanged()
          .collect { (state, node) ->
            val seq = ++profileSeq
            if (node != loadedForNode) {
              loadedForNode = node
              reset()
            }
            epoch++
            _ownedFavorites.value = null
            if (state == Ipn.State.Running) resolveProfile(seq)
          }
    }

    scope.launch(dispatcher) { for (request in writes) write(request) }
  }

  private fun resolveProfile(seq: Long) {
    client.currentProfile { result ->
      scope.launch(dispatcher) {
        if (seq != profileSeq || loadedForNode != netmapFlow.value?.favoriteRoster() ||
            ipnStateFlow.value != Ipn.State.Running) return@launch
        val resolved = result.onFailure { TSLog.e(TAG, "Error loading current profile: ${it.message}") }.getOrNull()
        val profile = resolved?.ID?.takeIf { it.isNotEmpty() } ?: return@launch
        val currentServer = resolved.ControlURL.orEmpty()
        if (profile != currentProfile || currentServer != server) {
          reset()
          currentProfile = profile
          server = currentServer
        }
        if (loadedForProfile != profile) {
          loadedForProfile = profile
          load(profile)
        } else publishOwned()
      }
    }
  }

  private fun reset() {
    generation++
    epoch++
    _ownedFavorites.value = null
    currentProfile = null
    loadedForProfile = null
    pendingWrite?.cancel()
    guardedRevision = null
    guardedPolicyStamp = null
    writes.tryReceive() // drop write queued for previous profile
    lastConfirmed = null
    _writing.value = false
    _favorites.value = null
  }

  private fun load(profile: ProfileID, isRetry: Boolean = false) {
    val loadGeneration = generation
    client.getFavorites { result ->
      scope.launch(dispatcher) {
        if (loadGeneration != generation || currentProfile != profile) return@launch
        result
            .onSuccess {
              lastConfirmed = it
              _favorites.value = it
              publishOwned()
            }
            .onFailure {
              TSLog.e(TAG, "Error loading favorites: ${it.message}")
              loadedForProfile = null
              if (isRetry) return@onFailure
              scope.launch(dispatcher) {
                delay(retryDelay)
                if (
                    loadGeneration == generation &&
                        currentProfile == profile &&
                        loadedForProfile == null
                ) {
                  loadedForProfile = profile
                  load(profile, isRetry = true)
                }
              }
            }
      }
    }
  }

  private fun binding(): FavoriteBinding? {
    if (ipnStateFlow.value != Ipn.State.Running) return null
    val roster = loadedForNode ?: return null
    if (netmapFlow.value?.favoriteRoster() != roster) return null
    val profile = currentProfile ?: return null
    return FavoriteBinding(profile, server, roster, epoch)
  }

  private fun publishOwned() {
    val pins = _favorites.value
    _ownedFavorites.value = binding()?.let { if (pins != null) OwnedFavorites(it, pins) else null }
  }

  private suspend fun verifyLive(expected: FavoriteBinding): Boolean {
    if (binding() != expected) return false
    val confirmed = kotlinx.coroutines.withTimeoutOrNull(3500L) {
      suspend fun current() = suspendCancellableCoroutine<IpnLocal.LoginProfile?> { cont ->
        client.currentProfile { result -> if (cont.isActive) cont.resume(result.getOrNull()) }
      }
      fun IpnLocal.LoginProfile?.matches() = this?.ID == expected.profile &&
          this.ControlURL.orEmpty() == expected.server
      if (!current().matches()) return@withTimeoutOrNull false
      val status = suspendCancellableCoroutine<IpnState.Status?> { cont ->
        client.status { result -> if (cont.isActive) cont.resume(result.getOrNull()) }
      }
      val self = status?.Self ?: return@withTimeoutOrNull false
      status.BackendState == "Running" && self.ID == expected.roster.selfId &&
          self.UserID == expected.roster.user && self.PublicKey == expected.roster.key &&
          current().matches()
    } == true
    if (binding() != expected) return false
    if (!confirmed) {
      // The profile has changed or cannot be confirmed. Drop the old optimistic state.
      reset()
      if (ipnStateFlow.value == Ipn.State.Running && netmapFlow.value?.favoriteRoster() == loadedForNode) {
        resolveProfile(++profileSeq)
      }
      return false
    }
    return true
  }

  private fun rollback(queued: QueuedWrite) {
    if (queued.generation == generation && queued.revision == editRevision) {
      _favorites.value = lastConfirmed
      publishOwned()
    }
  }

  private fun policyMatches(queued: QueuedWrite): Boolean =
      queued.policyStamp != null && scopedPolicyStamp() == queued.policyStamp

  private suspend fun write(queued: QueuedWrite) {
    try {
      if (queued.generation != generation) return
      val expected = queued.expected
      if (expected != null && (!policyMatches(queued) || !verifyLive(expected) || !policyMatches(queued))) {
        rollback(queued)
        return
      }
      if (queued.generation != generation) return
      _writing.value = true
      try {
        val result = suspendCancellableCoroutine<Result<Favorites>> { cont ->
          val completed: (Result<Favorites>) -> Unit = { if (cont.isActive) cont.resume(it) }
          if (expected == null) client.setFavorites(queued.request, completed)
          else client.setFavoritesWhen(queued.request, allowed = {
            // Runs on Client's IO dispatcher. Only thread-safe published state is read.
            policyMatches(queued) && ipnStateFlow.value == Ipn.State.Running &&
                _ownedFavorites.value?.binding == expected &&
                netmapFlow.value?.favoriteRoster() == expected.roster
          }, responseHandler = completed)
        }
        if (queued.generation != generation) return
        result.onSuccess { lastConfirmed = it }.onFailure {
          TSLog.e(TAG, "Error writing favorites: ${it.message}")
          rollback(queued)
        }
      } finally {
        _writing.value = false
      }
    } finally {
      if (guardedRevision == queued.revision) { guardedRevision = null; guardedPolicyStamp = null }
    }
  }

  fun toggleDevice(id: StableNodeID) = queueDevice(id, null)

  internal fun toggleDevice(id: StableNodeID, expected: FavoriteBinding) = queueDevice(id, expected)

  private fun queueDevice(id: StableNodeID, expected: FavoriteBinding?) {
    scope.launch(dispatcher) {
      if (id.isBlank() || (expected != null && (binding() != expected || _ownedFavorites.value?.binding != expected))) return@launch
      // Existing unbound behavior remains unchanged unless it would merge an unconfirmed
      // new scoped user's edit into an unguarded request.
      if (expected == null && guardedRevision != null) return@launch
      val policyStamp = if (expected != null) scopedPolicyStamp() ?: return@launch else null
      // A new policy epoch must not carry over the prior optimistic scoped request.
      if (guardedRevision != null && policyStamp != guardedPolicyStamp) return@launch
      val current = _favorites.value ?: return@launch
      pendingWrite?.cancel()

      val request = current.withToggledDevice(id)
      val queued = QueuedWrite(request, ++editRevision, generation, expected, policyStamp)
      if (expected != null) { guardedRevision = queued.revision; guardedPolicyStamp = policyStamp }
      _favorites.value = request.pins
      publishOwned()

      pendingWrite =
          scope.launch(dispatcher) {
            delay(writeDebounce)
            writes.trySend(queued)
          }
    }
  }
}
