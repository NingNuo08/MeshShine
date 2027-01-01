package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tailscale.ipn.R
import kotlin.math.abs

internal fun msLabel(ms: Double) = if (ms < 1) "<1 ms" else "%.0f ms".format(ms)

internal fun jitter(samples: List<Double?>): Double? =
    samples.zipWithNext().mapNotNull { (a,b) ->
      if (a == null || b == null) null else abs(a-b)
    }.takeIf { it.isNotEmpty() }?.average()

internal fun trace(samples: List<Double?>, next: Double?) = (samples + next).takeLast(20)

@Composable
internal fun LatencyPanel(samples: List<Double?>, busy: Boolean, start: () -> Unit) {
  val c = MaterialTheme.colorScheme
  MeshCard(Modifier.padding(horizontal = MeshStyle.edge).fillMaxWidth()) {
    Column(Modifier.padding(14.dp)) {
      Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(stringResource(R.string.pulse_history), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        TextButton(onClick = start, enabled = !busy) {
          Text(stringResource(if (busy) R.string.pulse_busy else R.string.pulse_series))
        }
      }
      if (samples.isEmpty()) return@Column
      val ok = samples.filterNotNull()
      val max = maxOf(1.0, ok.maxOrNull() ?: 0.0)
      Canvas(Modifier.fillMaxWidth().height(52.dp)) {
        val step = size.width / 20
        samples.forEachIndexed { i, v ->
          val h = maxOf(3.dp.toPx(), size.height * ((v ?: 0.0) / max).toFloat())
          drawRoundRect(if (v == null) c.error else c.secondary,
              androidx.compose.ui.geometry.Offset(step*i, size.height-h),
              androidx.compose.ui.geometry.Size(step*.72f, h),
              androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
        }
      }
      Spacer(Modifier.height(8.dp))
      val avg = ok.takeIf { it.isNotEmpty() }?.average()?.let(::msLabel) ?: "—"
      val variation = jitter(samples)?.let(::msLabel) ?: "—"
      Text("${stringResource(R.string.pulse_avg)} $avg   ${stringResource(R.string.pulse_jitter)} $variation   " +
          "${stringResource(R.string.pulse_missed)} ${samples.size-ok.size}/${samples.size}",
          style = MaterialTheme.typography.bodySmall)
    }
  }
}
