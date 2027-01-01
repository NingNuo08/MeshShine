package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tailscale.ipn.R

// Widths are the actual translated strings and button, at the current density and font size.
internal fun separateSignalLegend(availablePx: Int, startPx: Int, endPx: Int,
    buttonPx: Int, gapPx: Int, fontScale: Float): Boolean =
    fontScale >= 1.5f || startPx.toLong() + endPx + buttonPx + 2L * gapPx > availablePx

@Composable
internal fun SignalAxis(onLegend: () -> Unit) {
  val start = stringResource(R.string.mesh_sixty_seconds)
  val end = stringResource(R.string.mesh_now)
  val help = stringResource(R.string.mesh_signal_details)
  val style = MaterialTheme.typography.labelSmall
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  val density = LocalDensity.current
  val measurer = rememberTextMeasurer()
  val (startPx, endPx, buttonPx) = remember(start, end, help, style, density, measurer) {
    fun width(text: String) = measurer.measure(text, style = style, softWrap = false, maxLines = 1).size.width
    val button = with(density) { maxOf(64.dp.roundToPx(), width(help) + 8.dp.roundToPx()) }
    Triple(width(start), width(end), button)
  }
  val gap = 8.dp
  val legend: @Composable (Modifier) -> Unit = { modifier ->
    TextButton(onClick = onLegend, modifier = modifier, contentPadding = PaddingValues(horizontal = 4.dp)) {
      Text(help, style = style, color = muted, textAlign = TextAlign.Center)
    }
  }
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    if (separateSignalLegend(constraints.maxWidth, startPx, endPx, buttonPx,
            with(density) { gap.roundToPx() }, density.fontScale)) {
      Column(Modifier.fillMaxWidth()) {
        // The end labels keep separate wrap-capable columns; the control can use an entire row.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
          Text(start, Modifier.weight(1f), style = style, color = muted)
          Text(end, Modifier.weight(1f), style = style, color = muted, textAlign = TextAlign.End)
        }
        legend(Modifier.align(Alignment.CenterHorizontally))
      }
    } else {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(gap)) {
        Text(start, style = style, color = muted)
        legend(Modifier.weight(1f).wrapContentWidth(Alignment.CenterHorizontally))
        Text(end, style = style, color = muted, textAlign = TextAlign.End)
      }
    }
  }
}
