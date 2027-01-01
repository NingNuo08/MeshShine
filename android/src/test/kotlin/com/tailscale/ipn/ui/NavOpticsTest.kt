package com.tailscale.ipn.ui

import com.tailscale.ipn.ui.dashboard.NavOptics
import com.tailscale.ipn.ui.dashboard.NavOptics.Axis
import com.tailscale.ipn.ui.dashboard.NavOptics.Tier
import org.junit.Assert.*
import org.junit.Test

class NavOpticsTest {
  @Test fun capabilitiesNeverRequestShadersOrCaptureWhenUnsupported() {
    for (sdk in 26..37) {
      val expected = if (sdk < 31) Tier.Static else if (sdk < 33) Tier.Blur else Tier.Refract
      assertEquals(expected, NavOptics.tier(sdk, true, false, false, false))
      assertEquals(Tier.Static, NavOptics.tier(sdk, false, false, false, false))
      assertEquals(Tier.Static, NavOptics.tier(sdk, true, true, false, false))
      assertEquals(Tier.Static, NavOptics.tier(sdk, true, false, true, false))
      assertEquals(Tier.Static, NavOptics.tier(sdk, true, false, false, true))
    }
  }

  @Test fun fingerIsContinuousAndMirroredExactlyOnce() {
    for (x in -100..500) {
      val left = NavOptics.slot(x.toFloat(), 400, 4, false)!!
      val right = NavOptics.slot(x.toFloat(), 400, 4, true)!!
      assertEquals(3f, left + right, .0001f)
      assertTrue(left in 0f..3f && right in 0f..3f)
    }
    assertEquals(1.5f, NavOptics.slot(200f, 400, 4, false)!!, 0f)
    assertEquals(0f, NavOptics.slot(-4f, 400, 4, false)!!, 0f)
    assertEquals(3f, NavOptics.slot(500f, 400, 4, false)!!, 0f)
    assertNull(NavOptics.slot(Float.NaN, 400, 4, false))
    assertNull(NavOptics.slot(9f, 0, 4, false))
    assertNull(NavOptics.slot(9f, 320, 0, false))
  }

  @Test fun verticalScrollAndCancelledDragNeverSelect() {
    assertEquals(Axis.Pending, NavOptics.axis(7f, -7f, 8f))
    assertEquals(Axis.Horizontal, NavOptics.axis(-16f, 4f, 8f))
    assertEquals(Axis.Vertical, NavOptics.axis(10f, -16f, 8f))
    assertEquals(Axis.Vertical, NavOptics.axis(-9f, 9f, 8f))
    assertNull(NavOptics.release(null, 3, 0, false))
    assertNull(NavOptics.release(2f, 3, 0, true))
    assertNull(NavOptics.release(2f, 3, 2, false))
    assertNull(NavOptics.release(Float.NaN, 3, 0, false))
    assertEquals(1, NavOptics.release(1.49f, 3, 0, false))
    assertEquals(2, NavOptics.release(1.5f, 3, 0, false))
    assertEquals(3, NavOptics.release(20f, 3, 0, false))
  }

  @Test fun opticalResponseIsBoundedAndStillWhenMotionIsDisabled() {
    assertEquals(0f, NavOptics.speed(Float.NaN, 320, 4, 16), 0f)
    assertEquals(0f, NavOptics.speed(120f, 320, 4, 0), 0f)
    assertEquals(.5f, NavOptics.speed(-40f, 400, 4, 100), .0001f)
    assertEquals(1f, NavOptics.speed(1400f, 320, 4, 1), 0f)
    assertEquals(.5f, NavOptics.smoothedSpeed(0f, 1f, 20), .0001f)
    assertEquals(.5f, NavOptics.smoothedSpeed(.5f, Float.NaN, 0), 0f)
    assertTrue(NavOptics.smoothedSpeed(.8f, 0f, 8) in 0f..0.8f)
    assertEquals(1f, NavOptics.scaleX(0f, 1f), 0f)
    assertEquals(1f, NavOptics.scaleY(Float.NaN, 1f), 0f)
    assertFalse(NavOptics.disperse(0f, 1f))
    assertFalse(NavOptics.disperse(1f, 0f))
    assertTrue(NavOptics.disperse(1f, 1f))
    for (p in -5..105) for (v in -5..105) {
      assertTrue(NavOptics.scaleX(p / 100f, v / 100f) in 1f..1.086f)
      assertTrue(NavOptics.scaleY(p / 100f, v / 100f) in .964f..1.013f)
    }
    assertTrue(NavOptics.thumbAmount(1f) > NavOptics.thumbAmount(0f) * 2f)
    assertTrue(NavOptics.shellAmount(1f) < NavOptics.thumbAmount(1f))
  }
}
