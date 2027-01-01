package com.tailscale.ipn.ui.dashboard

import kotlin.math.abs
import kotlin.math.roundToInt

/** Policy and optics expressed in logical slots and dp, independently of Compose and the VPN. */
internal object NavOptics {
  enum class Tier { Static, Blur, Refract }
  enum class Axis { Pending, Horizontal, Vertical }

  fun tier(sdk: Int, hardware: Boolean, preview: Boolean, lowRam: Boolean, powerSave: Boolean) =
      when {
        preview || !hardware || lowRam || powerSave || sdk < 31 -> Tier.Static
        sdk < 33 -> Tier.Blur
        else -> Tier.Refract
      }

  fun slot(x: Float, width: Int, count: Int, rtl: Boolean): Float? {
    if (width <= 0 || count <= 0 || !x.isFinite()) return null
    val last = (count - 1).toFloat()
    val fromLeft = (x.coerceIn(0f, width.toFloat()) / width * count - .5f).coerceIn(0f, last)
    return if (rtl) last - fromLeft else fromLeft
  }

  fun axis(dx: Float, dy: Float, slop: Float): Axis = when {
    !dx.isFinite() || !dy.isFinite() || !slop.isFinite() -> Axis.Vertical
    maxOf(abs(dx), abs(dy)) <= slop.coerceAtLeast(0f) -> Axis.Pending
    abs(dx) > abs(dy) -> Axis.Horizontal
    else -> Axis.Vertical
  }

  /** A drag commits the nearest slot once; a tap, cancellation or invalid coordinate never does. */
  fun release(slot: Float?, last: Int, selected: Int, cancelled: Boolean): Int? =
      slot?.takeIf { !cancelled && it.isFinite() && last >= 0 }?.roundToInt()
          ?.coerceIn(0, last)?.takeUnless { it == selected }

  /** Dividing by the tab width makes stretch consistent on small and large screens. */
  fun speed(dx: Float, width: Int, count: Int, dtMs: Long): Float {
    if (width <= 0 || count <= 0 || dtMs <= 0 || !dx.isFinite()) return 0f
    return (abs(dx) * count / width * (1000f / dtMs) / 8f).coerceIn(0f, 1f)
  }

  fun smoothedSpeed(previous: Float, sample: Float, dtMs: Long): Float {
    val prior = press(previous)
    if (dtMs <= 0) return prior
    val weight = (dtMs.toFloat() / (dtMs.toFloat() + 20f)).coerceIn(0f, 1f)
    return prior + (press(sample) - prior) * weight
  }

  // Limit exceptional white/black source pixels without washing out normal OLED content.
  // Darken / Lighten is a channel-wise bound applied only inside the clipped material.
  const val SHELL_VEIL = .22f
  const val DARK_CEILING = 96 / 255f
  const val LIGHT_FLOOR = 161 / 255f
  const val THUMB_REST = .060f
  const val THUMB_PRESS = .025f

  fun press(x: Float): Float = if (x.isFinite()) x.coerceIn(0f, 1f) else 0f
  fun shellHeight(p: Float) = 10f + 3f * press(p)
  fun shellAmount(p: Float) = 13f + 4f * press(p)
  fun thumbHeight(p: Float) = 5f + 10f * press(p)
  fun thumbAmount(p: Float) = 7f + 15f * press(p)
  fun scaleX(p: Float, v: Float) = 1f + press(p) * (.027f + .058f * press(v))
  fun scaleY(p: Float, v: Float) = 1f + press(p) * (.012f - .047f * press(v))
  // The orbit is measured at maximum size. Drawing scales within that larger layer,
  // not inside the old tab rectangle: a resting 54dp thumb can grow to 78dp.
  const val MAX_LIFT_WIDTH_DP = 16f
  const val MAX_LIFT_HEIGHT_DP = 24f
  const val TRACK_INSET_DP = 5f
  const val NAV_VERTICAL_MARGIN_DP = 9f
  data class LiftBounds(val measuredWidth: Float, val measuredHeight: Float,
      val width: Float, val height: Float, val overTrackY: Float) {
    val scaleX: Float get() = width / measuredWidth
    val scaleY: Float get() = height / measuredHeight
  }

  fun liftBounds(slotDp: Float, rowDp: Float, pressure: Float, velocity: Float): LiftBounds {
    val slot = if (slotDp.isFinite()) slotDp.coerceAtLeast(1f) else 1f
    val row = if (rowDp.isFinite()) rowDp.coerceAtLeast(1f) else 1f
    val p = press(pressure)
    val v = press(velocity)
    val addWidth = MAX_LIFT_WIDTH_DP * p
    val addHeight = MAX_LIFT_HEIGHT_DP * p * (1f - .08f * v)
    return LiftBounds(slot + MAX_LIFT_WIDTH_DP, row + MAX_LIFT_HEIGHT_DP,
        slot + addWidth, row + addHeight, (addHeight / 2f - TRACK_INSET_DP).coerceAtLeast(0f))
  }

  /** Logical preview target. Pressing a tab never commits selection. */
  fun pressedSlot(x: Float, width: Int, count: Int, rtl: Boolean): Float? =
      slot(x, width, count, rtl)?.roundToInt()?.toFloat()

  fun opticalTarget(index: Int, downSlot: Float?, pressed: Boolean, enabled: Boolean): Float =
      if (pressed && enabled && downSlot?.isFinite() == true) downSlot else index.toFloat()

  fun disperse(p: Float, v: Float) = press(p) > .72f && press(v) > .48f
}
