package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow

internal fun navShellMaterial(
    scene: LayerBackdrop, tier: NavOptics.Tier, c: ColorScheme,
    pressure: State<Float>, finger: () -> Float,
): Modifier {
  if (tier == NavOptics.Tier.Static) return Modifier.clip(CircleShape)
      .background(c.surfaceContainerLow).border(.7.dp, c.outlineVariant, CircleShape)
  val dark = c.background.luminance() < .5f
  val band = if (dark) NavOptics.DARK_CEILING else NavOptics.LIGHT_FLOOR
  val cap = Color(band, band, band)
  return Modifier.drawBackdrop(
      backdrop = scene, shape = { CircleShape },
      effects = {
        blur(4.5.dp.toPx())
        if (tier == NavOptics.Tier.Refract) {
          val p = pressure.value
          lens(NavOptics.shellHeight(p).dp.toPx(), NavOptics.shellAmount(p).dp.toPx(), depthEffect = true)
        }
      },
      shadow = null,
      highlight = {
        if (tier == NavOptics.Tier.Blur) Highlight.Plain.copy(alpha = .48f)
        else Highlight.Default.copy(alpha = .52f + .20f * pressure.value)
      },
      // First attach or an unavailable layer must not expose unbounded scene contrast.
      onDrawBehind = { drawRect(c.background) },
      onDrawSurface = {
        drawRect(c.background.copy(alpha = NavOptics.SHELL_VEIL))
        // Keep normal dark-on-dark / light-on-light content transparent. Clip only exceptional
        // pixels for label legibility, instead of hiding everything behind a 64% flat scrim.
        drawRect(cap, blendMode = if (dark) BlendMode.Darken else BlendMode.Lighten)
      },
      onDrawFront = {
        val p = pressure.value
        if (p > .015f) {
          val center = Offset(size.width * finger().coerceIn(0f, 1f), size.height * .18f)
          val light = if (dark) Color.White else Color.Black
          drawRoundRect(
              brush = Brush.radialGradient(listOf(light.copy(alpha = .52f * p), Color.Transparent),
                  center = center, radius = size.height * 1.6f),
              cornerRadius = CornerRadius(size.height / 2f), style = Stroke(1.6.dp.toPx()))
        }
      },
  )
}

internal fun navThumbMaterial(
    shell: Backdrop?, tier: NavOptics.Tier, c: ColorScheme,
    pressure: State<Float>, velocity: State<Float>, slotDp: Float, rowDp: Float, elevated: Boolean,
): Modifier {
  if (shell == null || tier != NavOptics.Tier.Refract) {
    val transform = if (tier == NavOptics.Tier.Blur) Modifier.graphicsLayer {
      scaleX = NavOptics.scaleX(pressure.value, velocity.value)
      scaleY = NavOptics.scaleY(pressure.value, velocity.value)
    } else Modifier
    return transform.clip(CircleShape).background(c.onSurface.copy(alpha = .085f))
  }
  val dark = c.background.luminance() < .5f
  val band = if (dark) NavOptics.DARK_CEILING else NavOptics.LIGHT_FLOOR
  val cap = Color(band, band, band)
  return Modifier.drawBackdrop(
      backdrop = shell, shape = { CircleShape },
      effects = {
        val p = pressure.value
        // The combined source contains the real scene + shell, never the tab labels.
        // A little blur outside the track stops background text bleeding through.
        if (elevated) blur((1.5f + 1.5f * p).dp.toPx())
        lens(NavOptics.thumbHeight(p).dp.toPx(), NavOptics.thumbAmount(p).dp.toPx(),
            depthEffect = true, chromaticAberration = NavOptics.disperse(p, velocity.value))
      },
      layerBlock = {
        if (elevated) {
          val lift = NavOptics.liftBounds(slotDp, rowDp, pressure.value, velocity.value)
          scaleX = lift.scaleX
          scaleY = lift.scaleY
        }
      },
      shadow = {
        val p = pressure.value
        if (elevated && p > .01f) Shadow(radius = (3f + 4f * p).dp,
            color = Color.Black.copy(alpha = .24f), alpha = p) else null
      },
      innerShadow = {
        val p = pressure.value
        if (elevated && p > .01f) InnerShadow(radius = 8.dp, color = Color.Black.copy(alpha = .13f),
            alpha = p) else null
      },
      highlight = {
        val p = pressure.value
        Highlight(width = (.7f + .9f * p).dp, alpha = .62f + .36f * p,
            style = HighlightStyle.Default(angle = 36f + 38f * velocity.value))
      },
      onDrawBehind = { drawRect(c.background) },
      onDrawSurface = {
        // The expanded lens includes scene outside the shell, so its own exposure guard
        // must apply even there. Unclipped reflection never makes labels unreadable.
        drawRect(c.background.copy(alpha = .14f * pressure.value))
        drawRect(cap, blendMode = if (dark) BlendMode.Darken else BlendMode.Lighten)
        drawRect(c.onSurface.copy(alpha = NavOptics.THUMB_REST + NavOptics.THUMB_PRESS * pressure.value))
      },
  )
}
