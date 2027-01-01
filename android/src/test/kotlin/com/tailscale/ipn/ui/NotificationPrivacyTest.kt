package com.tailscale.ipn.ui

import com.tailscale.ipn.ui.dashboard.NotificationBrand
import com.tailscale.ipn.ui.dashboard.PublishedStatusText
import com.tailscale.ipn.ui.dashboard.StatusNoticeText
import com.tailscale.ipn.ui.dashboard.connectionNoticeText
import com.tailscale.ipn.ui.dashboard.exitFailureNoticeText
import com.tailscale.ipn.ui.dashboard.statusTextForRefresh
import com.tailscale.ipn.ui.dashboard.statusNoticeIcon
import com.tailscale.ipn.ui.dashboard.statusNoticeRefreshNeeded
import com.tailscale.ipn.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPrivacyTest {
  private val secretName = "synthetic-private-exit.example"
  private val hiddenName = "Hidden"
  private val hiddenDetails = "Details hidden"

  private fun connection(running: Boolean = true, name: String? = secretName) =
      connectionNoticeText(running, name, hiddenName) { "Using exit node ($it)" }

  @Test fun connectedStatusMasksAndRestoresOnlyTheName() {
    val text = connection()
    assertEquals("Using exit node ($hiddenName)", text.render(true))
    assertFalse(text.render(true)!!.contains(secretName))
    assertEquals("Using exit node ($secretName)", text.render(false))
  }

  @Test fun disconnectOrNoExitNeverInventsExitStatus() {
    for (text in listOf(connection(running = false), connection(name = null))) {
      assertNull(text.render(true))
      assertNull(text.render(false))
    }
  }

  @Test fun changedExitGetsNewPresentationEvenWhenAlreadyHidden() {
    val other = connection(name = "different-private-exit.example")
    assertEquals(connection().render(true), other.render(true))
    assertEquals("Using exit node (different-private-exit.example)", other.render(false))
  }

  @Test fun arbitraryWorkerErrorDetailsStayPrivateWithoutChangingRawResult() {
    val raw = "No peer named $secretName at 100.64.0.1"
    val text = exitFailureNoticeText(raw, hiddenDetails)
    assertEquals(hiddenDetails, text.render(true))
    assertEquals(raw, text.render(false))
  }

  @Test fun refreshNeverReplacesAnActiveErrorWithAnOlderStatusOrViceVersa() {
    val status = PublishedStatusText("status", connection())
    val error = PublishedStatusText("error", exitFailureNoticeText("Failed: $secretName", hiddenDetails))
    for (hide in listOf(true, false)) {
      assertNull(statusTextForRefresh("error", status, error.text.render(false), hide, hiddenDetails) { "new" })
      assertNull(statusTextForRefresh("status", error, status.text.render(false), hide, hiddenDetails) { "new" })
    }
    assertEquals(error, statusTextForRefresh("error", error, "Failed: $secretName", true, hiddenDetails) { "new" })
    assertEquals(error, statusTextForRefresh("error", error, hiddenDetails, false, hiddenDetails) { "new" })
  }

  @Test fun survivingLegacyNotificationCanBeMaskedAndRestoredWithoutReplacingItsIdentity() {
    val original = "Old error: $secretName"
    val tracked = statusTextForRefresh(null, null, original, true, hiddenDetails) { "local" }
    assertEquals(PublishedStatusText("local", StatusNoticeText(original, hiddenDetails)), tracked)
    assertEquals(tracked, statusTextForRefresh("local", tracked, hiddenDetails, false, hiddenDetails) { "unused" })
  }

  @Test fun noticeIconUsesFreshBrandIdsAndPreservesDisconnectedStyleOnRefresh() {
    assertEquals(R.drawable.mesh_notice_connected, statusNoticeIcon(true))
    assertEquals(R.drawable.mesh_notice_disconnected, statusNoticeIcon(false))
    val disconnected = PublishedStatusText("offline", connection(running=false), connectedStyle=false)
    val updated = statusTextForRefresh("offline", disconnected, null, true, hiddenDetails) { "unused" }!!
    assertEquals(disconnected, updated)
    assertEquals(R.drawable.mesh_notice_disconnected, statusNoticeIcon(updated.connectedStyle))
  }

  @Test fun unknownOrEmptyNoticeCannotBeRestoredToFabricatedContent() {
    assertNull(statusTextForRefresh("lost", null, hiddenDetails, false, hiddenDetails) { "new" })
    assertNull(statusTextForRefresh(null, null, hiddenDetails, true, hiddenDetails) { "new" })
    assertNull(statusTextForRefresh("empty", null, null, true, hiddenDetails) { "new" })
  }
  @Test fun unchangedTextStillRepairsLegacyArtwork() {
    val tracked = PublishedStatusText("current", connection())
    val text = tracked.text.normal
    assertTrue(statusNoticeRefreshNeeded("current", tracked, text, text, false))
    assertFalse(statusNoticeRefreshNeeded("current", tracked, text, text, true))
    assertTrue(statusNoticeRefreshNeeded("current", tracked, text, hiddenDetails, true))
  }

  @Test fun staleNotificationIsNotRepostedEvenForBrandMigration() {
    val newer = PublishedStatusText("new", connection())
    assertFalse(statusNoticeRefreshNeeded("old", newer, hiddenDetails, hiddenDetails, false))
    assertFalse(statusNoticeRefreshNeeded(null, newer, hiddenDetails, "different", false))
  }

  @Test fun legacyNotificationWithoutKnownTextRemainsUntouchedExceptArtwork() {
    for (text in listOf(null, hiddenDetails, "Already visible")) {
      assertTrue(statusNoticeRefreshNeeded(null, null, text, text, false))
      assertFalse(statusNoticeRefreshNeeded(null, null, text, text, true))
    }
    // No fabricated unmasked content after a process update/restart.
    assertNull(statusTextForRefresh(null, null, hiddenDetails, false, hiddenDetails) { "unused" })
  }

  @Test fun legacyDisconnectStyleSurvivesPrivacyMigration() {
    val tracked = statusTextForRefresh(null, null, secretName, true, hiddenDetails, false) { "legacy" }
    assertEquals(false, tracked!!.connectedStyle)
    assertEquals(R.drawable.mesh_notice_disconnected, statusNoticeIcon(tracked.connectedStyle))
  }

  @Test fun currentArtworkNeverAcceptsDuplicateOrInheritedLargeIcon() {
    val current = "meshshine-splice-single-icon-v4"
    assertTrue(NotificationBrand.currentArtwork(current, true, false))
    assertFalse(NotificationBrand.currentArtwork(current, false, false))
    assertFalse(NotificationBrand.currentArtwork(current, true, true))
    assertFalse(NotificationBrand.currentArtwork("meshshine-m-badge-resource-v2", true, false))
    assertFalse(NotificationBrand.currentArtwork("meshshine-single-icon-v3", true, false))
    assertFalse(NotificationBrand.currentArtwork(null, true, false))
    val tracked = PublishedStatusText("latest", connection())
    val unchanged = tracked.text.normal
    assertTrue(statusNoticeRefreshNeeded("latest", tracked, unchanged, unchanged,
        NotificationBrand.currentArtwork(current, true, true)))
  }
}
