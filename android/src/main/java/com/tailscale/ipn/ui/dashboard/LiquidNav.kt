package com.tailscale.ipn.ui.dashboard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.tailscale.ipn.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

internal fun meshNavHeight(compact: Boolean, fontScale: Float) = when {
  compact -> 48.dp
  fontScale >= 1.9f -> 104.dp
  fontScale >= 1.5f -> 82.dp
  else -> 54.dp
}

@Stable
internal class NavTouch {
  var pressed by mutableStateOf(false)
  var pressSlot by mutableStateOf<Float?>(null)
  var dragging by mutableStateOf(false)
  var slot by mutableStateOf<Float?>(null)
  var fingerX by mutableFloatStateOf(.5f)
  var speed by mutableFloatStateOf(0f)
  var releaseSequence by mutableIntStateOf(0)
  var lastMove by mutableLongStateOf(0L)
}

private val navLabels = listOf(R.string.dash_home, R.string.dash_devices, R.string.dash_map, R.string.dash_events)
private val navIcons = listOf("overview", "devices", "map", "events")

/** Observe presses, but leave taps to the children for keyboard, TalkBack and ordinary clicks.
 * Only a deliberate horizontal drag claims input. Cancellation never navigates. */
private fun Modifier.navTouch(
    state: NavTouch, rtl: Boolean, count: Int, selected: () -> Int, select: (Int) -> Unit,
): Modifier = pointerInput(state, rtl, count) {
  awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    if (down.isConsumed || size.width <= 0) return@awaitEachGesture
    fun fraction(x: Float) = (x / size.width).coerceIn(0f, 1f)
    state.pressSlot = NavOptics.pressedSlot(down.position.x, size.width, count, rtl)
    state.fingerX = fraction(down.position.x)
    state.speed = 0f
    state.pressed = true
    var finalSlot: Float? = null
    var completed = false
    try {
      while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        if (event.changes.size != 1) {
          // Prevent a child tab click surviving the cancellation of a multi-pointer gesture.
          event.changes.forEach { it.consume() }
          break
        }
        val change = event.changes.single()
        if (change.id != down.id || change.isConsumed) break
        if (!change.pressed) {
          if (state.dragging) {
            change.consume()
            finalSlot = NavOptics.slot(change.position.x, size.width, count, rtl)
            if (finalSlot != null) state.slot = finalSlot
            completed = true
          }
          break
        }
        state.fingerX = fraction(change.position.x)
        if (!state.dragging) {
          val total = change.position - down.position
          when (NavOptics.axis(total.x, total.y, viewConfiguration.touchSlop)) {
            NavOptics.Axis.Vertical -> {
              // The child selectable must cancel its pending tap, not commit on this finger-up.
              change.consume()
              break
            }
            NavOptics.Axis.Pending -> continue
            NavOptics.Axis.Horizontal -> state.dragging = true
          }
        }
        change.consume()
        state.slot = NavOptics.slot(change.position.x, size.width, count, rtl)
        val dt = change.uptimeMillis - change.previousUptimeMillis
        state.speed = NavOptics.smoothedSpeed(state.speed, NavOptics.speed(
            change.position.x - change.previousPosition.x, size.width, count, dt), dt)
        state.lastMove = change.uptimeMillis
      }
    } finally {
      // Retain the exact on-screen position until the settling spring has taken ownership.
      if (state.dragging) state.releaseSequence++
      state.pressed = false
      state.pressSlot = null
      state.dragging = false
      NavOptics.release(finalSlot, count - 1, selected(), !completed)?.let(select)
    }
  }
}

@Composable
internal fun LiquidNav(
    backdrop: LayerBackdrop, selected: Int, compact: Boolean, tier: NavOptics.Tier,
    modifier: Modifier, onSelect: (Int) -> Unit,
) {
  val c = MaterialTheme.colorScheme
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val latestSelect by rememberUpdatedState(onSelect)
  val index = selected.coerceIn(navLabels.indices)
  val latestIndex by rememberUpdatedState(index)
  val touch = remember { NavTouch() }
  val motion = rememberMeshNavMotion() && tier != NavOptics.Tier.Static
  val settle = remember { Animatable(index.toFloat()) }
  val preview = NavOptics.opticalTarget(index, touch.pressSlot, touch.pressed, motion)
  LaunchedEffect(index, preview, touch.dragging, touch.releaseSequence, motion) {
    if (touch.dragging) {
      settle.stop()
    } else {
      touch.slot?.let { settle.snapTo(it); touch.slot = null }
      if (motion) settle.animateTo(preview, spring(dampingRatio = .93f, stiffness = 660f,
          visibilityThreshold = .004f))
      else settle.snapTo(index.toFloat())
    }
  }
  // Pointer coordinates and velocity must not recompose labels/page content per finger event.
  // Follow event velocity directly; decay once when a finger pauses or lets go. No idle loop.
  val velocity = remember { Animatable(0f) }
  LaunchedEffect(touch, motion) {
    if (!motion) { velocity.snapTo(0f); return@LaunchedEffect }
    snapshotFlow { if (touch.dragging) touch.lastMove else -1L }.collectLatest { tick ->
      if (tick >= 0L) { velocity.snapTo(touch.speed); delay(65) }
      if (velocity.value != 0f) velocity.animateTo(0f, tween(75))
    }
  }
  val pressure = animateFloatAsState(if (touch.pressed && motion) 1f else 0f,
      if (motion) tween(if (touch.pressed) 100 else 160) else snap(), label = "navPress")
  val density = LocalDensity.current
  val height = meshNavHeight(compact, density.fontScale)
  val titles = navLabels.map { stringResource(it) }
  val shortTitles = listOf(stringResource(R.string.mesh_nav_home)) + titles.drop(1)
  val labelStyle = LocalTextStyle.current.copy(fontSize = 11.sp, lineHeight = 16.sp)
  // Capture the actual clipped shell as a separate sibling, not an unclipped export
  // or hidden copy of text. Outside the shell, the moving lens samples the same scene.
  val shell = if (tier == NavOptics.Tier.Refract) rememberLayerBackdrop() else null
  val thumbBackdrop = if (shell != null) rememberCombinedBackdrop(backdrop, shell) else null
  val elevated = motion && tier == NavOptics.Tier.Refract
  Box(modifier.widthIn(max = 480.dp).fillMaxWidth()) {
    val shellCapture = if (shell != null) Modifier.layerBackdrop(shell) else Modifier
    Box(Modifier.matchParentSize().then(shellCapture).clip(CircleShape)
        .then(navShellMaterial(backdrop, tier, c, pressure, { touch.fingerX })))
    // No fixed clip on the moving Refract sibling. Only the exact resting silhouette
    // is masked (in particular at the tall accessibility-legend corners).
    // Unlike graphicsLayer clipping, this draw-only mask disappears during the lift.
    val restMask = if (elevated) Modifier.drawWithContent {
      if (pressure.value <= 0f) {
        val mask = Path().apply { addRoundRect(RoundRect(rect = Rect(0f, 0f, size.width, size.height),
            cornerRadius = CornerRadius(size.minDimension / 2f))) }
        clipPath(mask) { this@drawWithContent.drawContent() }
      } else drawContent()
    } else Modifier.clip(CircleShape)
    BoxWithConstraints(Modifier.fillMaxWidth().then(restMask).padding(NavOptics.TRACK_INSET_DP.dp)) {
      val width = maxWidth / navLabels.size
      // Only switch format if actual translated text at the user's requested size overflows.
      // Do not solve single-letter wraps by shrinking the user's accessibility font.
      val legend = if (!compact && density.fontScale >= 1.5f) {
        val measurer = rememberTextMeasurer()
        val slotPx = with(density) { width.roundToPx() }
        remember(measurer, shortTitles, labelStyle, slotPx) {
          shortTitles.any { label -> measurer.measure(label, style = labelStyle.copy(fontWeight = FontWeight.SemiBold),
              maxLines = 1, softWrap = false).size.width > slotPx }
        }
      } else false
      val hideInlineLabels = compact || legend
      val rowHeight = if (legend) 48.dp else height
      Column(Modifier.fillMaxWidth().height(height)) {
        Box(Modifier.fillMaxWidth().height(rowHeight)
            .navTouch(touch, rtl, navLabels.size, { latestIndex }, { latestSelect(it) })) {
          if (elevated) {
            // The maximum optical capsule has a real, larger measured drawing surface.
            // It is positioned as a sibling beneath the stationary text, above the track.
            LiftedNavThumbLayout(Modifier.matchParentSize(), navLabels.size, width, rowHeight,
                position = { touch.slot ?: settle.value },
                material = navThumbMaterial(thumbBackdrop, tier, c, pressure, velocity.asState(),
                    width.value, rowHeight.value, elevated = true))
          } else {
            Box(Modifier.width(width).height(rowHeight)
                .offset {
                  val slot = (touch.slot ?: settle.value).coerceIn(0f, navLabels.lastIndex.toFloat())
                  IntOffset((width.toPx() * slot).roundToInt(), 0)
                }
                .then(navThumbMaterial(thumbBackdrop, tier, c, pressure, velocity.asState(),
                    width.value, rowHeight.value, elevated = false)))
          }
          Row(Modifier.fillMaxWidth().selectableGroup()) {
            navLabels.indices.forEach { i ->
              val active = i == index
              val title = titles[i]
              Column(Modifier.weight(1f).height(rowHeight)
                  .selectable(selected = active, role = Role.Tab, indication = null,
                      interactionSource = null, onClick = { latestSelect(i) })
                  .then(if (i == 0 && !hideInlineLabels) Modifier.semantics { contentDescription = title } else Modifier),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.Center) {
                Icon(glyph(navIcons[i]), if (hideInlineLabels) title else null, Modifier.size(23.dp), tint = c.onSurface)
                if (!hideInlineLabels) {
                  Text(shortTitles[i], modifier = if (i == 0) Modifier.clearAndSetSemantics {} else Modifier,
                      style = labelStyle, maxLines = 2, textAlign = TextAlign.Center,
                      color = c.onSurface, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                  // Reserve the accent even for inactive tabs: labels never hop when selection changes.
                  Box(Modifier.padding(top = 2.dp).size(14.dp, 2.dp).then(
                      if (active) Modifier.clip(CircleShape).background(c.secondary) else Modifier))
                }
              }
            }
          }
        }
        if (legend) Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp)
            .clearAndSetSemantics {}, horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.size(6.dp).clip(CircleShape).background(c.secondary))
          Spacer(Modifier.width(6.dp))
          Text(titles[index], fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold,
              maxLines = 1, overflow = TextOverflow.Ellipsis, color = c.onSurface)
        }
      }
    }
  }
}
