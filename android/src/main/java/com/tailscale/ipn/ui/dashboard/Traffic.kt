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
    val RxBytes: Long? = null,
    val TxBytes: Long? = null,
    val Active: Boolean = false,
    val CurAddr: String? = null,
    val PeerRelay: String? = null,
    val Relay: String? = null,
)

@Serializable
private data class Status(val Self: Counter? = null, val Peer: Map<String, Counter>? = null)

/** Provenance for one foreground status snapshot. Missing Self must not match the previous account. */
internal data class StatusSample(
    val elapsed: Long,
    val selfId: String,
    val byPublicKey: Map<String, Counter>,
    val requestedAt: Long = elapsed,
    val tagStatus: TagStatusSample? = null,
) {
  fun visible(expectedSelf: String, expected: Map<String, String>): Map<String, Counter>? {
    if (expectedSelf.isBlank() || selfId != expectedSelf) return null
    return expected.mapNotNull { (id, key) ->
      byPublicKey[key]?.takeIf { key.isNotBlank() && it.ID == id }?.let { id to it }
    }.toMap()
  }
}

/** A narrow optional projection from the *same* already scheduled status response.
 * Never retain user profiles, preferences, raw response JSON or anything beyond tag provenance.
 */
@Serializable
internal data class TagStatusPeer(
    val ID: String = "",
    val PublicKey: String = "",
    val UserID: Long = 0,
    val Tags: List<String>? = null,
)

@Serializable
internal data class TagStatusSample(
    val BackendState: String = "",
    val Self: TagStatusPeer? = null,
    val Peer: Map<String, TagStatusPeer>? = null,
)

internal data class FlowRate(val down: Long, val up: Long) {
  operator fun plus(other: FlowRate) = FlowRate(down + other.down, up + other.up)
}

/** Absent, negative or reset counters are gaps, never invented zero traffic. */
internal fun transferred(old: Counter?, now: Counter, ms: Long): FlowRate? {
  if (old == null || old.ID != now.ID || ms !in 1L..6000L) return null
  val rx = now.RxBytes ?: return null
  val tx = now.TxBytes ?: return null
  val beforeRx = old.RxBytes ?: return null
  val beforeTx = old.TxBytes ?: return null
  if (beforeRx < 0L || beforeTx < 0L || rx < beforeRx || tx < beforeTx) return null
  return FlowRate(rx - beforeRx, tx - beforeTx)
}

internal fun delta(old: Counter?, now: Counter, ms: Long): FlowRate? =
    transferred(old, now, ms)?.let {
      FlowRate((it.down.toDouble() * 1000 / ms).toLong(), (it.up.toDouble() * 1000 / ms).toLong())
    }

private val decoder = Json { ignoreUnknownKeys = true }

// Read just the status fields needed by the display. No packet capture or log uploads.
internal suspend fun sample(includeTagMetadata: Boolean = false): StatusSample? = withContext(Dispatchers.IO) {
  try {
    val requestedAt = SystemClock.elapsedRealtime()
    val response = App.get().getLibtailscaleApp().callLocalAPI(2500L,"GET","/localapi/v0/status",null)
    if (response.statusCode().toInt() != 200) return@withContext null
    val raw = response.bodyBytes() ?: return@withContext null
    val content = raw.decodeToString()
    val status = decoder.decodeFromString<Status>(content)
    val selfId = status.Self?.ID?.takeIf { it.isNotBlank() } ?: return@withContext null
    val tags = if (includeTagMetadata) {
      // A malformed tag projection must not interrupt existing traffic presentation.
      runCatching { decoder.decodeFromString<TagStatusSample>(content) }.getOrNull()
    } else null
    StatusSample(SystemClock.elapsedRealtime(), selfId, status.Peer ?: return@withContext null,
        requestedAt, tags)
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

internal data class ProbeReading(val ms: Double, val path: ObservedPath)

internal fun probeReading(expectedIp: String?, ping: com.tailscale.ipn.ui.model.IpnState.PingResult?): ProbeReading? {
  if (expectedIp.isNullOrBlank() || ping == null || ping.IP != expectedIp || ping.Err.isNotEmpty()) return null
  val ms = latencyMilliseconds(ping.LatencySeconds) ?: return null
  // These fields describe this ping, not the peer's preferred DERP region or an old packet.
  val observed = buildList {
    if (!ping.PeerRelay.isNullOrBlank()) add(ObservedPath.PeerRelay)
    if ((ping.DERPRegionID ?: 0) > 0 || !ping.DERPRegionCode.isNullOrBlank()) add(ObservedPath.Derp)
    if (!ping.Endpoint.isNullOrBlank()) add(ObservedPath.Direct)
  }
  val path = observed.singleOrNull() ?: ObservedPath.Unknown
  return ProbeReading(ms, path)
}

internal suspend fun measure(peer: Tailcfg.Node): Double? = measureRoute(peer)?.ms

internal suspend fun measureRoute(peer: Tailcfg.Node): ProbeReading? = try {
  withTimeoutOrNull(3200L) {
    val client = Client(this)
    suspendCancellableCoroutine { continuation ->
      client.ping(peer) { result ->
        val ping = result.getOrNull()
        if (continuation.isActive) continuation.resume(
            probeReading(peer.primaryIPv4Address, ping)
        )
      }
    }
  }
} catch (e: CancellationException) {
  throw e
} catch (_: Exception) {
  null // One malformed response or unavailable peer must not cancel unrelated probes.
}
