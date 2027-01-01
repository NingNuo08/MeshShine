package com.tailscale.ipn.ui

import com.tailscale.ipn.R
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.tailscale.ipn.ui.dashboard.NavOptics
import com.tailscale.ipn.ui.dashboard.FlowRate
import com.tailscale.ipn.ui.dashboard.comparableRateTotal
import com.tailscale.ipn.ui.dashboard.exitActionColor
import com.tailscale.ipn.ui.dashboard.exitStatusColor
import com.tailscale.ipn.ui.dashboard.visibleTailnetName
import com.tailscale.ipn.ui.dashboard.showsCompactConnection
import com.tailscale.ipn.ui.dashboard.stacksHeaderControls
import com.tailscale.ipn.ui.dashboard.dashboardActionColor
import com.tailscale.ipn.ui.dashboard.dashboardEventColor
import com.tailscale.ipn.ui.dashboard.MeshEventKind
import com.tailscale.ipn.ui.dashboard.deviceGlyphId
import com.tailscale.ipn.ui.dashboard.currentAndroidGlyph
import com.tailscale.ipn.ui.theme.DarkColors
import com.tailscale.ipn.ui.theme.warningContainer
import com.tailscale.ipn.ui.theme.onWarningContainer
import com.tailscale.ipn.ui.theme.successContainer
import com.tailscale.ipn.ui.theme.onSuccessContainer
import com.tailscale.ipn.ui.theme.LightColors
import com.tailscale.ipn.ui.dashboard.ExitTone
import com.tailscale.ipn.ui.dashboard.exitPresentation
import com.tailscale.ipn.ui.viewModel.IpnViewModel.NodeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshStyleTest {
  @Test fun noExitDoesNotOfferToggle() {
    val none = exitPresentation(NodeState.NONE)
    assertNull(none.actionText)
    assertEquals(R.string.mesh_exit_direct, none.statusText)
    assertEquals(ExitTone.Neutral, none.tone)
  }

  @Test fun preservesActionLabelsForEveryExistingExitState() {
    val labels = mapOf(
        NodeState.NONE to null,
        NodeState.ACTIVE_AND_RUNNING to R.string.disable,
        NodeState.ACTIVE_NOT_RUNNING to R.string.enable,
        NodeState.RUNNING_AS_EXIT_NODE to R.string.stop,
        NodeState.OFFLINE_DISABLED to R.string.enable,
        NodeState.OFFLINE_ENABLED to R.string.disable,
        NodeState.OFFLINE_MDM to R.string.disable,
    )
    assertEquals(NodeState.entries.toSet(), labels.keys)
    labels.forEach { (state, expected) -> assertEquals(expected, exitPresentation(state).actionText) }
  }

  @Test fun neverPresentsUnavailableOrDisabledExitAsActive() {
    listOf(NodeState.OFFLINE_DISABLED, NodeState.OFFLINE_ENABLED, NodeState.OFFLINE_MDM)
        .forEach { state ->
          assertEquals(ExitTone.Unavailable, exitPresentation(state).tone)
          assertEquals(R.string.mesh_exit_unavailable, exitPresentation(state).statusText)
        }
    assertEquals(ExitTone.Neutral, exitPresentation(NodeState.ACTIVE_NOT_RUNNING).tone)
    assertEquals(ExitTone.Active, exitPresentation(NodeState.ACTIVE_AND_RUNNING).tone)
    assertEquals(ExitTone.Serving, exitPresentation(NodeState.RUNNING_AS_EXIT_NODE).tone)
  }

  @Test fun privatePresentationSuppressesTailnetNameUntilUnmasked() {
    val synthetic = "private-example.test"
    // This single policy is used both in the running header and in the reconnect screen.
    repeat(3) { assertNull(visibleTailnetName(synthetic, masked = true)) }
    assertEquals(synthetic, visibleTailnetName(synthetic, masked = false))
    assertNull(visibleTailnetName(null, masked = false))
  }

  @Test fun fullAndCompactControlsAreMutuallyExclusiveForEachTabsScrollState() {
    assertEquals(false, showsCompactConnection(0, 0))
    for (firstVisibleIndex in 1..20) assertTrue(showsCompactConnection(0, firstVisibleIndex))
    // All other pages own the compact rail, including their scroll-to-top state.
    for (tab in 1..3) for (index in 0..20) assertTrue(showsCompactConnection(tab, index))
  }

  @Test fun knownUpstreamOsLabelsAndAliasesSelectTheCorrectGlyph() {
    val expected = mapOf("Android" to "android", " android " to "android", "iOS" to "ios",
        "iPadOS" to "ios", "windows" to "windows", "Darwin" to "computer",
        "macOS" to "computer", "Linux" to "linux", "FreeBSD" to "linux",
        "ChromeOS" to "computer", "android tv" to "tv")
    expected.forEach { (os, glyph) -> assertEquals(glyph, deviceGlyphId(os)) }
    listOf(null, "", "vivo phone", "someone's PC", "unknown", "Android variant not reported")
        .forEach { assertEquals("unknown", deviceGlyphId(it)) }
    assertEquals("android", currentAndroidGlyph(false,false))
    assertEquals("tv", currentAndroidGlyph(true,false))
    assertEquals("computer", currentAndroidGlyph(false,true))
    assertEquals("tv", currentAndroidGlyph(true,true))
  }

  @Test fun brandRowStacksBeforeNarrowOrLargeFontControlsConsumeItsWidth() {
    assertEquals(false, stacksHeaderControls(304f, 1f))
    assertTrue(stacksHeaderControls(264f, 1f))
    assertTrue(stacksHeaderControls(304f, 1.3f))
    assertTrue(stacksHeaderControls(304f, 2f))
  }

  @Test fun dashboardActionAndEventTextMeetContrastInBothThemes() {
    fun contrast(a: Color, b: Color): Float {
      val bright = maxOf(a.luminance(), b.luminance())
      val dark = minOf(a.luminance(), b.luminance())
      return (bright + .05f) / (dark + .05f)
    }
    for (colors in listOf(LightColors, DarkColors)) {
      val backgrounds = listOf(colors.background, colors.surface, colors.surfaceContainerLow,
          colors.secondary.copy(alpha = .12f).compositeOver(colors.background))
      val foregrounds = listOf(colors.onSurface, colors.onSurfaceVariant, dashboardActionColor(colors),
          colors.secondary, colors.tertiary) + MeshEventKind.entries.map { dashboardEventColor(colors, it) }
      for (fg in foregrounds) for (bg in backgrounds) {
        assertTrue("Contrast: " + contrast(fg, bg), contrast(fg, bg) >= 4.5f)
      }
    }
  }

  @Test fun absentComparableRatesAreNotZero() {
    assertNull(comparableRateTotal(emptyList()))
  }

  @Test fun genuinelyIdleComparableCountersDisplayZero() {
    assertEquals(FlowRate(0, 0), comparableRateTotal(listOf(FlowRate(0, 0))))
  }

  @Test fun comparableGrowthSumsDirections() {
    assertEquals(FlowRate(150, 30), comparableRateTotal(listOf(FlowRate(100, 20), FlowRate(50, 10))))
  }

  @Test fun smallExitTextHasSufficientContrastInBothThemes() {
    fun contrast(a: Color, b: Color): Float {
      val high = maxOf(a.luminance(), b.luminance())
      val low = minOf(a.luminance(), b.luminance())
      return (high + .05f) / (low + .05f)
    }
    for (colors in listOf(LightColors, DarkColors)) {
      assertTrue(contrast(exitActionColor(colors), colors.surface) >= 4.5f)
      for (tone in ExitTone.entries) {
        val foreground = exitStatusColor(colors, tone)
        val background = foreground.copy(alpha = .11f).compositeOver(colors.surface)
        assertTrue("$tone contrast", contrast(foreground, background) >= 4.5f)
      }
    }
  }
  @Test fun oledAndAllSecondarySurfacesUseNeutralColors() {
    assertEquals(Color.Black,DarkColors.background)
    for(c in listOf(DarkColors,LightColors)) for(bg in listOf(c.background,c.surface,c.surfaceContainerLow,
        c.surfaceContainer,c.surfaceContainerHigh,c.surfaceContainerHighest,c.surfaceVariant)) {
      assertEquals(bg.red,bg.green,.001f)
      assertEquals(bg.red,bg.blue,.001f)
    }
  }

  @Test fun sharedStatusRolesAndGlassTextUseReadableForegrounds() {
    fun contrast(a:Color,b:Color):Float = (maxOf(a.luminance(),b.luminance())+.05f)/(minOf(a.luminance(),b.luminance())+.05f)
    for(c in listOf(DarkColors,LightColors)) {
      for((fg,bg) in listOf(c.onPrimary to c.primary,c.onErrorContainer to c.errorContainer,
          c.onWarningContainer to c.warningContainer,c.onSuccessContainer to c.successContainer,c.onSurface to c.surfaceContainerHigh)) {
        assertTrue("Shared role contrast " + contrast(fg,bg),contrast(fg,bg)>=4.5f)
      }
      // Both glass tiers use the same exposure guard. On OLED, a dark pixel still
      // transmits 78% of its value, unlike the old uniform 64% veil. The extreme
      // gray fixtures are the worst channel-wise limits for neutral theme text.
      val dark = c == DarkColors
      for (step in 0..255) {
        val source = Color(step / 255f, step / 255f, step / 255f)
        val veiled = c.background.copy(alpha = NavOptics.SHELL_VEIL).compositeOver(source).red
        val level = if (dark) minOf(veiled, NavOptics.DARK_CEILING) else maxOf(veiled, NavOptics.LIGHT_FLOOR)
        val shell = Color(level, level, level)
        val thumb = c.onSurface.copy(alpha = NavOptics.THUMB_REST + NavOptics.THUMB_PRESS).compositeOver(shell)
        assertTrue("Glass body contrast at $step", contrast(c.onSurface, shell) >= 4.5f)
        assertTrue("Selected contrast at $step", contrast(c.onSurface, thumb) >= 4.5f)
      }
    }
  }

}
