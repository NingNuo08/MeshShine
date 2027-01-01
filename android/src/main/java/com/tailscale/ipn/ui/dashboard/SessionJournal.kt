package com.tailscale.ipn.ui.dashboard

/** UI observations only. No endpoint addresses, hostnames, DNS names or packets are retained. */
internal enum class ObservedPath { Direct, PeerRelay, Derp, Unknown }

internal fun statusPath(counter: Counter?): ObservedPath = when {
  counter?.Active != true -> ObservedPath.Unknown
  !counter.CurAddr.isNullOrBlank() -> ObservedPath.Direct
  !counter.PeerRelay.isNullOrBlank() -> ObservedPath.PeerRelay
  !counter.Relay.isNullOrBlank() -> ObservedPath.Derp
  else -> ObservedPath.Unknown
}

internal enum class JournalGroup { All, Network, Devices, Checks }
internal enum class Change(val group: JournalGroup) {
  Connected(JournalGroup.Network), Disconnected(JournalGroup.Network), ExitChanged(JournalGroup.Network),
  Online(JournalGroup.Devices), Offline(JournalGroup.Devices), PathChanged(JournalGroup.Network),
  Failed(JournalGroup.Checks), Recovered(JournalGroup.Checks), Batch(JournalGroup.Checks)
}

internal data class JournalEntry(
    val serial: Long, val at: Long, val change: Change, val peerId: String? = null,
    val path: ObservedPath? = null, val answered: Int = 0, val attempted: Int = 0,
)

internal fun JournalEntry.matches(group: JournalGroup) = group == JournalGroup.All || change.group == group
internal const val EVENT_CAP = 150
internal data class TimedProbe(val wallMs: Long, val elapsedMs: Long, val reading: ProbeReading?) {
  fun old(now: Long): Boolean = now < elapsedMs || now - elapsedMs >= TRAFFIC_WINDOW_MS
}

internal data class RosterOwner(val self: String, val user: Long, val domain: String)

/** Missing netmap while the VPN is stopped should not itself select another account. */
internal class RosterBinding<T>(private val create: () -> T) {
  private var owner: RosterOwner? = null
  private var value: T = create()
  fun bind(next: RosterOwner?): T {
    if (next != null) {
      if (owner != null && owner != next) value = create()
      owner = next
    }
    return value
  }
}

internal data class SamplingPeer(val key: String, val v4: String?, val v6: String?)
internal data class SamplingTicket(val peer: SamplingPeer, val generation: Long)

/** Covers IPv6-only peers too. Remove/re-add gets a new ticket even with the same address/key. */
internal class SamplingRoster {
  var tickets = emptyMap<String, SamplingTicket>()
    private set
  private var generation = 0L
  fun sync(next: Map<String, SamplingPeer>): Set<String> {
    val changed = (tickets.keys + next.keys).filterTo(mutableSetOf()) { tickets[it]?.peer != next[it] }
    if (changed.isNotEmpty()) tickets = next.mapValues { (id,peer) ->
      tickets[id]?.takeIf { it.peer == peer } ?: SamplingTicket(peer,++generation)
    }
    return changed
  }
}

/** Owned by exactly one account + local node and held in memory, not saved to disk. */
internal class SessionJournal(private val clock: () -> Long = System::currentTimeMillis) {
  private var serial = 0L
  var entries: List<JournalEntry> = emptyList()
    private set
  private var running: Boolean? = null
  private var exitKnown = false
  private var lastExit: String? = null
  private var states = emptyMap<String, Boolean?>()
  private var paths = emptyMap<String, ObservedPath>()
  private val probeOk = mutableMapOf<String, Boolean>()

  private fun add(change: Change, peer: String? = null, path: ObservedPath? = null, ok: Int = 0, all: Int = 0) {
    entries = (listOf(JournalEntry(++serial, clock(), change, peer, path, ok, all)) + entries).take(EVENT_CAP)
  }

  fun clear() { entries = emptyList() }

  // The app cannot know what happened while it was in the background.
  fun breakContinuity() {
    running = null; exitKnown = false; states = emptyMap(); paths = emptyMap(); probeOk.clear()
  }

  fun connection(next: Boolean?) {
    if (next == null) return // Starting/stopping are not a confirmed transition.
    if (running != null && running != next) add(if (next) Change.Connected else Change.Disconnected)
    if (!next) { states = emptyMap(); paths = emptyMap(); probeOk.clear() }
    running = next
  }

  fun exitSelection(known: Boolean, selected: String?) {
    if (!known) { exitKnown = false; return }
    if (exitKnown && lastExit != selected) add(Change.ExitChanged, selected)
    lastExit = selected; exitKnown = true
  }

  fun peers(next: Map<String, Boolean?>?) {
    val snapshot = next.orEmpty()
    snapshot.forEach { (id, up) ->
      val before = states[id]
      if (before != null && up != null && before != up) add(if (up) Change.Online else Change.Offline, id)
    }
    states = snapshot
  }

  /** A gap, an inactive peer, or a new session establishes a baseline, not a path change. */
  fun status(next: Map<String, ObservedPath>) {
    val known = next.filterValues { it != ObservedPath.Unknown }
    known.forEach { (id, route) ->
      val previous = paths[id]
      if (previous != null && previous != route) add(Change.PathChanged, id, route)
    }
    paths = known
  }

  fun forget(ids: Set<String>) {
    ids.forEach { probeOk.remove(it) }
    if (ids.isNotEmpty()) paths = paths - ids
  }

  fun probe(peer: String, ok: Boolean, batch: Boolean = false) {
    val before = probeOk.put(peer, ok)
    if (!ok && (before == true || (before == null && !batch))) add(Change.Failed, peer)
    if (before == false && ok) add(Change.Recovered, peer)
  }

  /** One entry per manually requested batch, counting replies rather than unique devices. */
  fun batch(outcomes: List<Boolean>) {
    if (outcomes.isNotEmpty()) add(Change.Batch, ok = outcomes.count { it }, all = outcomes.size)
  }
}
