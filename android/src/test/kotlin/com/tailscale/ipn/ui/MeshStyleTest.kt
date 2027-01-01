package com.tailscale.ipn.ui

import com.tailscale.ipn.R
import com.tailscale.ipn.ui.dashboard.ExitTone
import com.tailscale.ipn.ui.dashboard.exitPresentation
import com.tailscale.ipn.ui.viewModel.IpnViewModel.NodeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
