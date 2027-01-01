package com.tailscale.ipn.ui.dashboard.alerts

import java.nio.ByteBuffer
import java.security.MessageDigest

internal const val ALERT_LIMIT = 50
internal const val ALERT_DEBOUNCE_MS = 5_000L
internal const val ALERT_NOTICE_INTERVAL_MS = 30_000L
internal const val ALERT_RECENT_LIMIT = 20

/** Inputs contain opaque backend identities, not human-readable login names. Store only digests.
 * The scope digest prevents accidentally carrying a watch rule into a different account/tailnet. */
internal data class AlertScope(val account: String, val network: String) {
  fun key(stableId: String): String = digest(network, stableId)
}

internal fun alertAccount(profileId: String?, controlUrl: String?): String? =
    profileId?.takeIf { it.isNotBlank() }?.let {
      digest(it, controlUrl?.takeIf { value -> value.isNotBlank() } ?: "https://controlplane.tailscale.com")
    }

internal fun alertScope(account: String?, selfId: String?, user: Long?, domain: String?): AlertScope? {
  if (account == null || selfId.isNullOrBlank() || user == null || user <= 0 || domain == null) return null
  return AlertScope(account, digest(account, selfId, user.toString(), domain))
}

private fun digest(vararg values: String): String {
  val md = MessageDigest.getInstance("SHA-256")
  values.forEach {
    val bytes = it.toByteArray(Charsets.UTF_8)
    md.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
    md.update(bytes)
  }
  return md.digest().joinToString("") { b ->
    val n = b.toInt() and 0xff
    "0123456789abcdef"[n shr 4].toString() + "0123456789abcdef"[n and 15]
  }
}

internal fun String.isAlertDigest(): Boolean =
    length == 64 && all { it in '0'..'9' || it in 'a'..'f' }

internal data class AlertConfig(
    val scope: AlertScope,
    val enabled: Boolean = false,
    val systemNotices: Boolean = false,
    val watched: Set<String> = emptySet(),
) {
  fun watching(key: String, enabled: Boolean): AlertConfig = when {
    !key.isAlertDigest() -> this
    !enabled -> copy(watched = watched - key)
    watched.size >= ALERT_LIMIT -> this
    else -> copy(watched = watched + key)
  }
}

/** Stop/offline/missing map suspends the same profile. Explicit logout or a different profile/
 * self-network discards its selections: a newly bound scope is always off. */
internal fun reconcileAlertConfig(
    saved: AlertConfig?, account: String?, scope: AlertScope?, signedOut: Boolean,
): AlertConfig? = when {
  signedOut -> null
  scope != null && scope.account == account -> saved?.takeIf { it.scope == scope } ?: AlertConfig(scope)
  account != null && saved?.scope?.account != account -> null
  else -> saved
}

internal data class WatchedChange(val key: String, val online: Boolean)

/** After a gap the old UI cache may still be visible. Do not treat it as a new baseline and then
 * immediately report changes from the first refreshed roster. Wait for a changed source token. */
internal class SnapshotContinuity {
  private var lastToken: Any? = null
  private var interrupted = false

  fun pause() { interrupted = lastToken != null }
  fun reset() { lastToken = null; interrupted = false }

  fun accept(token: Any): Boolean {
    if (interrupted && token === lastToken) return false
    interrupted = false
    lastToken = token
    return true
  }
}

/** The existing foreground roster is the sole data source. A one-shot deadline may commit an
 * unchanged *locally observed* state; it never makes an additional network request. */
internal class WatchEngine {
  private data class Candidate(val online: Boolean, val since: Long)
  private val baseline = mutableMapOf<String, Boolean>()
  private val pending = mutableMapOf<String, Candidate>()
  private var lastClock: Long? = null

  fun suspend() { baseline.clear(); pending.clear(); lastClock = null }

  fun observe(now: Long, watched: Set<String>, roster: Map<String, Boolean?>): List<WatchedChange> {
    if (lastClock?.let { now < it } == true) suspend()
    lastClock = now
    // Disappearing peers and null are unknown, never an offline signal.
    val known = watched.filterTo(mutableSetOf()) { roster[it] != null }
    baseline.keys.retainAll(known)
    pending.keys.retainAll(known)
    val committed = mutableListOf<WatchedChange>()
    for (key in known.sorted()) {
      val current = roster[key] ?: continue
      val old = baseline[key]
      if (old == null) {
        baseline[key] = current
        continue
      }
      if (current == old) {
        pending.remove(key)
        continue
      }
      val candidate = pending[key]
      if (candidate == null || candidate.online != current) {
        pending[key] = Candidate(current, now)
        continue
      }
      if (now - candidate.since >= ALERT_DEBOUNCE_MS) {
        baseline[key] = current
        pending.remove(key)
        committed += WatchedChange(key, current)
      }
    }
    return committed
  }

  fun deadline(): Long? = pending.values.minOfOrNull { it.since + ALERT_DEBOUNCE_MS }
}

/** A single system notification for all currently valid changes, never a notification per peer.
 * Pending changes coalesce by identity and are discarded on permission loss or stop. */
internal class NoticeThrottle {
  private val pending = mutableMapOf<String, WatchedChange>()
  private var lastSent: Long? = null

  fun clearPending() = pending.clear()

  fun update(now: Long, changes: List<WatchedChange>, watched: Set<String>,
      roster: Map<String, Boolean?>, permitted: Boolean): List<WatchedChange> {
    if (lastSent?.let { now < it } == true) {
      lastSent = null
      pending.clear()
    }
    if (!permitted) {
      pending.clear()
      return emptyList()
    }
    for (change in changes) pending[change.key] = change
    pending.entries.removeAll { (id, value) -> id !in watched || roster[id] != value.online }
    if (pending.isEmpty() || lastSent?.let { now - it < ALERT_NOTICE_INTERVAL_MS } == true) return emptyList()
    val outgoing = pending.values.sortedBy { it.key }
    pending.clear()
    lastSent = now
    return outgoing
  }

  fun deadline(): Long? = if (pending.isEmpty()) null else lastSent?.plus(ALERT_NOTICE_INTERVAL_MS)
}
