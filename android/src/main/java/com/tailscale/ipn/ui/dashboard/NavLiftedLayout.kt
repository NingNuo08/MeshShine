package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** A real enlarged sibling surface. This layout intentionally places the optical child
 * partly outside the normal track row; neither the row nor its parent owns a clip.
 * The material's own graphics layer controls its pressure-dependent physical size.
 */
@Composable
internal fun LiftedNavThumbLayout(modifier: Modifier, count: Int, slotWidth: Dp, rowHeight: Dp,
    position: () -> Float, material: Modifier) {
  val bounds = NavOptics.liftBounds(slotWidth.value, rowHeight.value, 0f, 0f)
  Layout(modifier = modifier, content = { Box(material) }) { measurables, constraints ->
    val lens = measurables.single().measure(Constraints.fixed(
        bounds.measuredWidth.dp.roundToPx(), bounds.measuredHeight.dp.roundToPx()))
    val trackWidth = constraints.maxWidth
    val trackHeight = constraints.maxHeight
    layout(trackWidth, trackHeight) {
      val tabs = count.coerceAtLeast(1)
      val slot = position().takeIf { it.isFinite() }?.coerceIn(0f, (tabs - 1).toFloat()) ?: 0f
      val cell = trackWidth.toFloat() / tabs
      lens.placeRelative(
          (cell * (slot + .5f) - lens.width / 2f).roundToInt(),
          ((trackHeight - lens.height) / 2f).roundToInt())
    }
  }
}
