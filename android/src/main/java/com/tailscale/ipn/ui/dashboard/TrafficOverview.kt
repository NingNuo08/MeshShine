package com.tailscale.ipn.ui.dashboard

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tailscale.ipn.R
import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt
import android.os.SystemClock

// UI history only: the existing LocalAPI reader, rate calculation and tunnel are unchanged.
internal const val TRAFFIC_WINDOW_MS = 60_000L
internal const val SIGNAL_PAGE_SIZE = 5
internal data class SignalFrame(val elapsedMs: Long, val rates: Map<String, FlowRate>)
internal data class SignalPeer(val id: String, val label: String)
internal data class RateParts(val number: String, val unit: String)
internal data class SignalSlot(val frameMs: Long, val peerId: String, val slot: Int, val rate: FlowRate)

internal fun completeTrafficRate(rates: Map<String, FlowRate>, onlineIds: Set<String>): FlowRate? =
    if (onlineIds.isNotEmpty() && rates.keys == onlineIds) comparableRateTotal(rates.values) else null

/** Missing peers are absent, not zero. Each frame has a real elapsed timestamp. */
internal fun appendSignalFrame(frames: List<SignalFrame>, frame: SignalFrame): List<SignalFrame> {
  if (frames.lastOrNull()?.elapsedMs?.let { frame.elapsedMs <= it } == true) return frames
  return (frames + frame).filter { it.elapsedMs >= frame.elapsedMs - TRAFFIC_WINDOW_MS }.takeLast(64)
}

/** Stable order is by ID, never by rate; a peer's activity does not change its slot. */
internal fun signalPages(peers: List<SignalPeer>): List<List<SignalPeer>> =
    peers.distinctBy { it.id }.sortedBy { it.id }.chunked(SIGNAL_PAGE_SIZE).ifEmpty { listOf(emptyList()) }

internal fun signalSlots(frames: List<SignalFrame>, page: List<SignalPeer>): List<SignalSlot> =
    frames.flatMap { frame -> page.mapIndexedNotNull { index, peer ->
      frame.rates[peer.id]?.let { SignalSlot(frame.elapsedMs, peer.id,index,it) }
    } }

internal fun trafficX(elapsedMs: Long, windowEndMs: Long): Float =
    ((elapsedMs - (windowEndMs - TRAFFIC_WINDOW_MS)).toDouble() / TRAFFIC_WINDOW_MS).toFloat()

internal fun formatRateParts(bytes: Long?): RateParts = when {
  bytes == null -> RateParts("—", "")
  bytes >= 1048576L -> RateParts(String.format(Locale.ROOT, "%.2f", bytes / 1048576.0), "MB/s")
  bytes >= 1024L -> RateParts(String.format(Locale.ROOT, "%.1f", bytes / 1024.0), "KB/s")
  else -> RateParts(bytes.toString(), "B/s")
}

@Composable
internal fun meshMotionEnabled(): Boolean = !LocalInspectionMode.current && ValueAnimator.areAnimatorsEnabled()

@Composable
internal fun MeshTrafficOverview(
    onlineCount: Int, deviceCount: Int, rate: FlowRate?, frames: List<SignalFrame>, peers: List<SignalPeer>,
    coverage: Pair<Int, Int>?, unavailable: Boolean, meanLatencyMs: Double?, measuredLatencyCount: Int,
    modifier: Modifier = Modifier,
) {
  val c = MaterialTheme.colorScheme
  Column(modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge, vertical = 8.dp)) {
    Row(verticalAlignment = Alignment.Bottom) {
      Text(onlineCount.toString().padStart(2,'0'), Modifier.alignByBaseline(), fontSize = 56.sp,
          lineHeight = 62.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-2).sp,
          color = c.onSurface, style = TextStyle(fontFeatureSettings = "tnum"))
      Text("/ " + deviceCount.toString().padStart(2,'0'), Modifier.alignByBaseline().padding(start=6.dp),
          fontSize = 25.sp, lineHeight = 31.sp, fontWeight = FontWeight.Medium, color = c.onSurfaceVariant)
    }
    Text(stringResource(R.string.mesh_online_devices), color = c.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.height(16.dp))
    SignalField(frames, peers, unavailable)
    coverage?.let { (n, all) -> if (n < all) Text(stringResource(R.string.mesh_sample_coverage, n, all),
        Modifier.padding(top = 5.dp), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
    Spacer(Modifier.height(17.dp))
    HorizontalDivider(color = c.outlineVariant)
    Spacer(Modifier.height(13.dp))
    val receive = @Composable {
      Column {
        FlowMetric(stringResource(R.string.mesh_download), "↓", formatRateParts(rate?.down), c.onSurfaceVariant)
        val upload = formatRateParts(rate?.up)
        Text("↑ " + stringResource(R.string.mesh_upload) + "  " + upload.number + " " + upload.unit,
            Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
      }
    }
    val latency = @Composable {
      Column {
        FlowMetric(stringResource(R.string.mesh_average_latency), "", RateParts(meanLatencyMs?.roundToInt()?.toString() ?: "—", if(meanLatencyMs != null) "ms" else ""), c.onSurfaceVariant)
        Text(if(measuredLatencyCount == 0) stringResource(R.string.mesh_no_measured_latency)
            else stringResource(R.string.mesh_latency_coverage, measuredLatencyCount, (onlineCount - 1).coerceAtLeast(0)),
            Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
      }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val stacked = maxWidth < 284.dp || LocalDensity.current.fontScale >= 1.5f
      if(stacked) Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { receive(); latency() }
      else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Box(Modifier.weight(1f)) { receive() }; Box(Modifier.weight(1f)) { latency() }
      }
    }
  }
}

/** Fixed device slots in a five-row field; real sample time increases to the right. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SignalField(frames: List<SignalFrame>, peers: List<SignalPeer>, unavailable: Boolean) {
  val c = MaterialTheme.colorScheme
  val pages = remember(peers) { signalPages(peers) }
  val pager = rememberPagerState(pageCount = { pages.size })
  val origin = remember { frames.firstOrNull()?.elapsedMs ?: SystemClock.elapsedRealtime() }
  val end = frames.lastOrNull()?.elapsedMs ?: origin
  var showDetails by remember { mutableStateOf(false) }
  val active = frames.lastOrNull()?.rates?.values?.any { it.down > 0 || it.up > 0 } == true
  val move = active && meshMotionEnabled()
  val animatedEnd by animateFloatAsState((end - origin).toFloat(),
      animationSpec = if (move) tween(180) else snap(), label = "signalClock")
  HorizontalPager(pager, Modifier.fillMaxWidth()) { index ->
    val lanes = pages.getOrNull(index).orEmpty()
    val dots = remember(frames, lanes) { signalSlots(frames, lanes) }
    val peak = remember(dots) { dots.maxOfOrNull { it.rate.down.toDouble() + it.rate.up }?.coerceAtLeast(1.0) ?: 1.0 }
    Column(Modifier.fillMaxWidth()) {
      Row(Modifier.fillMaxWidth().height(69.dp)) {
        if(LocalDensity.current.fontScale < 1.5f && lanes.isNotEmpty()) Box(Modifier.width(23.dp).fillMaxHeight()) {
          lanes.forEachIndexed { slot, peer ->
            val row=if(lanes.size==1) 2 else slot*SIGNAL_PAGE_SIZE/lanes.size
            Text((slot+1).toString().padStart(2,'0'), Modifier.offset(y=(row*69f/SIGNAL_PAGE_SIZE).dp)
                .height((69f/SIGNAL_PAGE_SIZE).dp), color=c.onSurfaceVariant, fontSize=9.sp, lineHeight=13.sp,
                textAlign=TextAlign.Center)
          }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
        Canvas(Modifier.matchParentSize()) {
          val rowStep = size.height / SIGNAL_PAGE_SIZE
          val side = minOf(5.8.dp.toPx(), size.width / 45f * .84f, rowStep*.60f)
          val now = origin + animatedEnd.toLong()
          dots.forEach { slot ->
            val x = trafficX(slot.frameMs, now)
            if (x < 0f || x > 1f) return@forEach
            // Each sample frame shares a true timestamp. Alternating rows are slightly staggered
            // purely for slot readability, not claimed as a different sampling time.
            val stagger = (slot.slot % 2) * minOf(1.2.dp.toPx(), size.width / 240f)
            val px = (x * size.width - stagger).coerceIn(side/2, size.width - side/2)
            val row = if (lanes.size == 1) 2 else slot.slot * SIGNAL_PAGE_SIZE / lanes.size.coerceAtLeast(1)
            val py = (row + .5f) * rowStep
            val bytes = slot.rate.down.toDouble() + slot.rate.up
            val strength = if (bytes > 0.0) (ln(1.0 + bytes) / ln(1.0 + peak)).toFloat().coerceIn(.18f,1f) else 0f
            val color = if (bytes > 0.0) c.secondary.copy(alpha = .55f + .45f * strength) else c.outlineVariant
            drawRoundRect(color, Offset(px-side/2, py-side/2), Size(side,side), CornerRadius(side*.22f))
          }
        }
        if (dots.isEmpty()) Text(stringResource(if(unavailable) R.string.dash_unavailable else R.string.mesh_chart_unavailable),
            Modifier.align(Alignment.Center).background(c.background).padding(5.dp),
            color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment=Alignment.CenterVertically) {
        Text(stringResource(R.string.mesh_sixty_seconds), style=MaterialTheme.typography.labelSmall, color=c.onSurfaceVariant)
        TextButton(onClick={showDetails=true}, contentPadding=PaddingValues(horizontal=4.dp)) {
          Text(stringResource(R.string.mesh_signal_details), style=MaterialTheme.typography.labelSmall, color=c.onSurfaceVariant)
        }
        Text(stringResource(R.string.mesh_now), style=MaterialTheme.typography.labelSmall, color=c.onSurfaceVariant)
      }
    }
  }
  if(pages.size > 1) Text("‹  ${pager.currentPage+1} / ${pages.size}  ›", Modifier.padding(top=5.dp),
      color = c.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
  if(showDetails) AlertDialog(onDismissRequest={showDetails=false},
      title={Text(stringResource(R.string.mesh_signal_details))},
      text={Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.mesh_signal_legend), color=c.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        pages.getOrNull(pager.currentPage).orEmpty().let { lanes ->
          lanes.forEachIndexed { slot, peer ->
            val row=if(lanes.size==1)2 else slot*SIGNAL_PAGE_SIZE/lanes.size
            Text((slot+1).toString().padStart(2,'0')+"  "+peer.label, Modifier.padding(vertical=5.dp), color=c.onSurface)
          }
        }
      }}, confirmButton={TextButton(onClick={showDetails=false}) { Text(stringResource(R.string.cancel)) }})
}

@Composable
private fun FlowMetric(label: String, arrow: String, rate: RateParts, accent: Color) {
  val c = MaterialTheme.colorScheme
  Column {
    Text(if(arrow.isEmpty()) label else "$arrow $label", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.labelMedium, color = accent)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val big = if (maxWidth < 130.dp) 29.sp else 34.sp
      Row(verticalAlignment = Alignment.Bottom) {
        Text(rate.number, Modifier.alignByBaseline().weight(1f, fill = false), fontSize = big,
            lineHeight = (big.value + 4).sp, fontWeight = FontWeight.Medium, letterSpacing = (-.7).sp,
            color = c.onSurface, style = TextStyle(fontFeatureSettings = "tnum"))
        if (rate.unit.isNotEmpty()) {
          Spacer(Modifier.width(5.dp))
          Text(rate.unit, Modifier.alignByBaseline(), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
        }
      }
    }
  }
}
