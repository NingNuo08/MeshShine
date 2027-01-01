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

internal suspend fun measure(peer: Tailcfg.Node): Double? = withTimeoutOrNull(3200L) {
  val client = Client(this)
  suspendCancellableCoroutine { continuation ->
    client.ping(peer) { result ->
      val ping = result.getOrNull()
      if (continuation.isActive) continuation.resume(
        ping?.takeIf { it.Err.isEmpty() && it.LatencySeconds.isFinite() && it.LatencySeconds >= 0 }?.LatencySeconds?.times(1000)
      )
    }
  }
}
