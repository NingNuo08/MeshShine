package com.tailscale.ipn.ui

import com.tailscale.ipn.R
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.tailscale.ipn.ui.dashboard.FlowRate
import com.tailscale.ipn.ui.dashboard.comparableRateTotal
import com.tailscale.ipn.ui.dashboard.exitActionColor
import com.tailscale.ipn.ui.dashboard.exitStatusColor
import com.tailscale.ipn.ui.dashboard.visibleTailnetName
import com.tailscale.ipn.ui.dashboard.showsCompactConnection
import com.tailscale.ipn.ui.theme.DarkColors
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
    val savedIndices = listOf(0, 1, 5, 0)
    assertEquals(listOf(false, true, true, false), savedIndices.map(::showsCompactConnection))
    // Reselecting a tab scrolls to the full header at item zero.
    for (firstVisibleIndex in 1..20) assertTrue(showsCompactConnection(firstVisibleIndex))
    assertEquals(false, showsCompactConnection(0))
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
}
