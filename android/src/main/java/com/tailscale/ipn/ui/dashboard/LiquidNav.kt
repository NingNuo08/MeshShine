package com.tailscale.ipn.ui.dashboard

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.isRenderEffectSupported
import com.tailscale.ipn.R
import kotlin.math.roundToInt

// Backdrop renders the scrolling list once. The liquid thumb samples the bar, never itself.
@Composable
internal fun LiquidNav(
    backdrop: LayerBackdrop, selected: Int, compact: Boolean,
    modifier: Modifier, onSelect: (Int) -> Unit
) {
  val labels = listOf(R.string.dash_home, R.string.dash_devices, R.string.dash_map, R.string.dash_events)
  val icons = listOf("overview", "devices", "map", "events")
  val c = MaterialTheme.colorScheme
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val bar = rememberLayerBackdrop()
  val latest by rememberUpdatedState(onSelect)
  var drag by remember { mutableStateOf<Float?>(null) }
  val position by animateFloatAsState(drag ?: selected.toFloat(),
      spring(dampingRatio = .76f, stiffness = if (drag == null) 460f else 1400f), label = "tabPosition")
  val stretch by animateFloatAsState(if (drag != null) 1f else 0f, spring(), label = "tabPress")
  val height = if (compact) 48.dp else 60.dp
  val surface = c.surface.copy(alpha = if (isRenderEffectSupported()) .56f else .96f)
  BoxWithConstraints(
      modifier.widthIn(max = 480.dp).fillMaxWidth()
          .drawBackdrop(
              backdrop = backdrop, shape = { CircleShape },
              effects = {
                vibrancy()
                blur(9.dp.toPx())
                lens(18.dp.toPx(), 25.dp.toPx(), depthEffect = true)
              },
              exportedBackdrop = bar,
              onDrawSurface = { drawRect(surface) }
          ).padding(5.dp)
          .pointerInput(rtl, selected) {
            fun slot(x: Float): Float {
              val value = x / size.width.coerceAtLeast(1) * labels.size - .5f
              return (if (rtl) labels.lastIndex - value else value).coerceIn(0f, labels.lastIndex.toFloat())
            }
            detectHorizontalDragGestures(
              onDragStart = { drag = slot(it.x) },
              onHorizontalDrag = { change, _ -> change.consume(); drag = slot(change.position.x) },
              onDragCancel = { drag = null },
              onDragEnd = {
                val target = drag?.roundToInt()
                drag = null
                if (target != null && target != selected) latest(target)
              }
            )
          }
  ) {
    val width = maxWidth / labels.size
    Box(Modifier.width(width).height(height)
        .offset { IntOffset((width.toPx() * position).roundToInt(), 0) }
        .graphicsLayer {
          scaleX = 1f + stretch * .07f
          scaleY = 1f + stretch * .06f
        }
        .drawBackdrop(
            backdrop = bar, shape = { CircleShape },
            effects = { lens(12.dp.toPx(), 16.dp.toPx(), chromaticAberration = true) },
            shadow = null,
            onDrawSurface = { drawRect(c.onSurface.copy(alpha = .13f + stretch * .05f)) }
        ))
    Row(Modifier.fillMaxWidth().selectableGroup()) {
      labels.forEachIndexed { index, id ->
        val active = index == selected
        val title = stringResource(id)
        val tint = if (active) c.onSurface else c.onSurfaceVariant
        Column(Modifier.weight(1f).height(height)
            .selectable(selected = active, role = Role.Tab, indication = null,
                interactionSource = null, onClick = { onSelect(index) }),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
          Icon(glyph(icons[index]), if (compact) title else null, Modifier.size(23.dp), tint = tint)
          if (!compact) Text(title, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 1,
              color = tint, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
        }
      }
    }
  }
}
