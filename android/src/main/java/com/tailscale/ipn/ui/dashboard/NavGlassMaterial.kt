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
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle

internal fun navShellMaterial(
    scene: LayerBackdrop, shell: LayerBackdrop?, tier: NavOptics.Tier, c: ColorScheme,
    pressure: State<Float>, finger: () -> Float,
): Modifier {
  if (tier == NavOptics.Tier.Static) return Modifier.clip(CircleShape)
      .background(c.surfaceContainerLow).border(.7.dp, c.outlineVariant, CircleShape)
  val dark = c.background.luminance() < .5f
  val band = if (dark) NavOptics.DARK_CEILING else NavOptics.LIGHT_FLOOR
  val cap = Color(band, band, band)
  return Modifier.drawBackdrop(
      backdrop = scene, shape = { CircleShape }, exportedBackdrop = shell,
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
    shell: LayerBackdrop?, tier: NavOptics.Tier, c: ColorScheme,
    pressure: State<Float>, velocity: State<Float>,
): Modifier {
  if (shell == null || tier != NavOptics.Tier.Refract) {
    val transform = if (tier == NavOptics.Tier.Blur) Modifier.graphicsLayer {
      scaleX = NavOptics.scaleX(pressure.value, velocity.value)
      scaleY = NavOptics.scaleY(pressure.value, velocity.value)
    } else Modifier
    return transform.clip(CircleShape).background(c.onSurface.copy(alpha = .085f))
  }
  return Modifier.drawBackdrop(
      backdrop = shell, shape = { CircleShape },
      effects = {
        val p = pressure.value
        // The underlying labels are never sampled. Dispersion is a brief edge response on
        // fast deliberate drags, not a continuous rainbow around text.
        lens(NavOptics.thumbHeight(p).dp.toPx(), NavOptics.thumbAmount(p).dp.toPx(),
            depthEffect = true, chromaticAberration = NavOptics.disperse(p, velocity.value))
      },
      layerBlock = {
        scaleX = NavOptics.scaleX(pressure.value, velocity.value)
        scaleY = NavOptics.scaleY(pressure.value, velocity.value)
      },
      shadow = null,
      highlight = {
        val p = pressure.value
        Highlight(width = (.6f + .55f * p).dp, alpha = .50f + .38f * p,
            style = HighlightStyle.Default(angle = 36f + 38f * velocity.value))
      },
      onDrawSurface = {
        drawRect(c.onSurface.copy(alpha = NavOptics.THUMB_REST + NavOptics.THUMB_PRESS * pressure.value))
      },
  )
}
