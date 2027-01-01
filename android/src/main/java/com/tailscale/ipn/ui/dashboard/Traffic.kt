package com.tailscale.ipn.ui.dashboard

import android.os.SystemClock
import com.tailscale.ipn.App
import com.tailscale.ipn.ui.localapi.Client
import com.tailscale.ipn.ui.model.Tailcfg
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume

@Serializable
internal data class Counter(
    val ID: String = "",
    val RxBytes: Long = 0,
    val TxBytes: Long = 0,
    val Active: Boolean = false,
    val CurAddr: String? = null,
    val PeerRelay: String? = null,
    val Relay: String? = null,
)

@Serializable
private data class Status(val Peer: Map<String, Counter>? = null)

internal data class FlowRate(val down: Long, val up: Long) {
  operator fun plus(other: FlowRate) = FlowRate(down + other.down, up + other.up)
}

internal fun delta(old: Counter?, now: Counter, ms: Long): FlowRate? {
  if (old == null || old.ID != now.ID || ms <= 0 || ms > 6000) return null
  if (now.RxBytes < old.RxBytes || now.TxBytes < old.TxBytes) return null
  return FlowRate((now.RxBytes-old.RxBytes)*1000/ms, (now.TxBytes-old.TxBytes)*1000/ms)
}

private val decoder = Json { ignoreUnknownKeys = true }

// Read just the status fields needed by the display. No packet capture or log uploads.
internal suspend fun sample(): Pair<Long, Map<String,Counter>>? = withContext(Dispatchers.IO) {
  try {
    val response = App.get().getLibtailscaleApp().callLocalAPI(2500L,"GET","/localapi/v0/status",null)
    if (response.statusCode().toInt() != 200) return@withContext null
    val raw = response.bodyBytes() ?: return@withContext null
    val peers = decoder.decodeFromString<Status>(raw.decodeToString()).Peer.orEmpty()
    SystemClock.elapsedRealtime() to peers.values.filter { it.ID.isNotEmpty() }.associateBy { it.ID }
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) { null }
}

/** A probe's result belongs to the same visible online session, not just the same StableID. */
internal data class ProbeIdentity(val stableId: String, val key: String, val ipv4: String)
internal data class ProbeTicket(val identity: ProbeIdentity, val generation: Long)

internal fun probeIdentity(peer: Tailcfg.Node): ProbeIdentity? =
    peer.primaryIPv4Address?.takeIf { it.isNotBlank() && peer.StableID.isNotBlank() &&
        peer.Online == true }?.let { ProbeIdentity(peer.StableID, peer.Key, it) }

/** Main-thread presentation state; no endpoint, VPN or cryptographic decisions. */
internal class ProbeSessions {
  private var generation = 0L
  private val tickets = mutableMapOf<String, ProbeTicket>()

  fun synchronize(identities: Map<String, ProbeIdentity>): Set<String> {
    val changed = (tickets.keys + identities.keys).filterTo(mutableSetOf()) {
      tickets[it]?.identity != identities[it]
    }
    changed.forEach { id ->
      val identity = identities[id]
      if (identity == null) tickets.remove(id)
      else tickets[id] = ProbeTicket(identity, ++generation)
    }
    return changed
  }

  fun ticket(identity: ProbeIdentity): ProbeTicket? =
      tickets[identity.stableId]?.takeIf { it.identity == identity }

  fun accepts(ticket: ProbeTicket, current: Map<String, ProbeIdentity>): Boolean =
      tickets[ticket.identity.stableId] == ticket &&
          current[ticket.identity.stableId] == ticket.identity
}

internal fun latencyMilliseconds(seconds: Double): Double? =
    (seconds * 1000).takeIf { it.isFinite() && it >= 0 }

internal suspend fun measure(peer: Tailcfg.Node): Double? = try {
  withTimeoutOrNull(3200L) {
    val client = Client(this)
    suspendCancellableCoroutine { continuation ->
      client.ping(peer) { result ->
        val ping = result.getOrNull()
        if (continuation.isActive) continuation.resume(
            ping?.takeIf { it.Err.isEmpty() }?.let { latencyMilliseconds(it.LatencySeconds) }
        )
      }
    }
  }
} catch (e: CancellationException) {
  throw e
} catch (_: Exception) {
  null // One malformed response or unavailable peer must not cancel unrelated probes.
}
