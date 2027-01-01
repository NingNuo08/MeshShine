package com.tailscale.ipn.ui.dashboard.alerts

import org.junit.Assert.*
import org.junit.Test

class DeviceAlertsTest {
  private val first = alertAccount("profile-local", null)!!
  private val other = alertAccount("profile-other", null)!!
  private val scope = alertScope(first, "demo-self", 1L, "fictional.test")!!
  private val a = scope.key("a")
  private val b = scope.key("b")
  private val all = setOf(a, b)

  @Test fun defaultRulesAreOffAndStoreOnlyOpaqueIdentifiers() {
    val config = reconcileAlertConfig(null, first, scope, false)!!
    assertFalse(config.enabled)
    assertFalse(config.systemNotices)
    assertTrue(config.watched.isEmpty())
    assertTrue(config.scope.account.isAlertDigest())
    assertTrue(config.scope.network.isAlertDigest())
    assertTrue(a.isAlertDigest())
    assertNotEquals(a, b)
    assertNotEquals(a, alertScope(other, "demo-self", 1L, "fictional.test")!!.key("a"))
    // Explicit default control endpoint and implicit default are the same profile scope.
    assertEquals(first, alertAccount("profile-local", "https://controlplane.tailscale.com"))
  }

  @Test fun switchesControlServerTailnetSelfAndUserClearRules() {
    val configured = AlertConfig(scope, true, true, all)
    for (different in listOf(
        alertScope(alertAccount("profile-local", "https://example.test"), "demo-self", 1L, "fictional.test"),
        alertScope(first, "different-self", 1L, "fictional.test"),
        alertScope(first, "demo-self", 2L, "fictional.test"),
        alertScope(first, "demo-self", 1L, "different.test"),
        alertScope(other, "demo-self", 1L, "fictional.test"))) {
      assertNotNull(different)
      val result = reconcileAlertConfig(configured, different!!.account, different, false)
      assertEquals(AlertConfig(different), result)
    }
    assertNull(reconcileAlertConfig(configured, other, null, false))
  }

  @Test fun temporaryAbsenceIsNotLogoutButConfirmedLogoutRemovesEverySelection() {
    val configured = AlertConfig(scope, true, true, all)
    assertEquals(configured, reconcileAlertConfig(configured, first, null, false))
    assertEquals(configured, reconcileAlertConfig(configured, null, null, false))
    assertNull(reconcileAlertConfig(configured, first, scope, true))
    assertNull(reconcileAlertConfig(configured, null, null, true))
    assertNull(alertScope(null, "demo", 10, "test"))
    assertNull(alertScope(first, "", 10, "test"))
    assertNull(alertScope(first, "demo", 0, "test"))
    assertNull(alertScope(first, "demo", 10, null))
  }

  @Test fun selectionIsCappedIdempotentAndMalformedKeysRejected() {
    var config = AlertConfig(scope)
    repeat(ALERT_LIMIT + 17) { config = config.watching(scope.key("demo-$it"), true) }
    assertEquals(ALERT_LIMIT, config.watched.size)
    assertEquals(config, config.watching("raw-hostname", true))
    assertEquals(config, config.watching(scope.key("demo-3"), true))
    config = config.watching(scope.key("demo-0"), false)
    assertEquals(ALERT_LIMIT - 1, config.watched.size)
    config = config.watching(scope.key("new"), true)
    assertEquals(ALERT_LIMIT, config.watched.size)
  }

  @Test fun firstObservationAndNewSelectionAreOnlyBaselines() {
    val engine = WatchEngine()
    assertEquals(emptyList<WatchedChange>(), engine.observe(0, setOf(a), mapOf(a to false, b to true)))
    assertNull(engine.deadline())
    assertTrue(engine.observe(100, all, mapOf(a to false, b to true)).isEmpty())
    assertTrue(engine.observe(10_000, all, mapOf(a to false, b to true)).isEmpty())
    assertNull(engine.deadline())
  }

  @Test fun changeDebouncesAcrossDuplicateRecompositionsAndEmitsExactlyOnce() {
    val engine = WatchEngine()
    engine.observe(0, all, mapOf(a to true, b to false))
    assertTrue(engine.observe(100, all, mapOf(a to false, b to false)).isEmpty())
    assertEquals(5_100L, engine.deadline())
    repeat(5) { assertTrue(engine.observe(100, all, mapOf(a to false, b to false)).isEmpty()) }
    assertTrue(engine.observe(5_099, all, mapOf(a to false, b to false)).isEmpty())
    assertEquals(listOf(WatchedChange(a,false)), engine.observe(5_100, all, mapOf(a to false, b to false)))
    assertTrue(engine.observe(50_000, all, mapOf(a to false, b to false)).isEmpty())
  }

  @Test fun flapsCancelAndRestartDeadlineWithoutFalseAlerts() {
    val engine = WatchEngine()
    engine.observe(0, all, mapOf(a to true))
    engine.observe(100, all, mapOf(a to false))
    assertTrue(engine.observe(2_000, all, mapOf(a to true)).isEmpty())
    assertNull(engine.deadline())
    engine.observe(2_100, all, mapOf(a to false))
    assertEquals(7_100L, engine.deadline())
    assertTrue(engine.observe(7_099, all, mapOf(a to false)).isEmpty())
    assertEquals(listOf(WatchedChange(a,false)), engine.observe(7_100, all, mapOf(a to false)))
  }

  @Test fun unknownMissingAndRemovedPeerDiscardCandidatesAndEstablishNewBaseline() {
    val engine = WatchEngine()
    engine.observe(0, all, mapOf(a to true, b to true))
    engine.observe(100, all, mapOf(a to false, b to false))
    assertTrue(engine.observe(200, all, mapOf(a to null)).isEmpty())
    assertNull(engine.deadline())
    assertTrue(engine.observe(9_000, all, mapOf(a to false, b to false)).isEmpty())
    assertTrue(engine.observe(30_000, all, mapOf(a to false, b to false)).isEmpty())
  }

  @Test fun disabledDisconnectAndResumeNeverReplayChangesWhileAway() {
    val engine = WatchEngine()
    engine.observe(0, all, mapOf(a to false))
    engine.observe(10, all, mapOf(a to true))
    engine.suspend()
    assertNull(engine.deadline())
    assertTrue(engine.observe(20_000, all, mapOf(a to true)).isEmpty())
    assertTrue(engine.observe(20_001, emptySet(), mapOf(a to false)).isEmpty())
    assertTrue(engine.observe(30_000, all, mapOf(a to false)).isEmpty())
    assertNull(engine.deadline())
  }

  @Test fun resumeWaitsForRefreshedSourceAndDoesNotReportAwayInterval() {
    val continuity = SnapshotContinuity()
    val engine = WatchEngine()
    val previous = Any()
    val refreshed = Any()
    assertTrue(continuity.accept(previous))
    engine.observe(0, all, mapOf(a to false))
    continuity.pause()
    engine.suspend()
    assertFalse(continuity.accept(previous))
    assertFalse(continuity.accept(previous))
    assertTrue(continuity.accept(refreshed))
    assertTrue(engine.observe(30_000, all, mapOf(a to true)).isEmpty())
    assertNull(engine.deadline())
    assertTrue(continuity.accept(refreshed))
    engine.observe(31_000, all, mapOf(a to false))
    assertEquals(listOf(WatchedChange(a,false)),
        engine.observe(36_000, all, mapOf(a to false)))
  }

  @Test fun freshScopeCannotInheritAnInterruptedGate() {
    val continuity = SnapshotContinuity()
    val token = Any()
    assertTrue(continuity.accept(token))
    continuity.pause()
    assertFalse(continuity.accept(token))
    continuity.reset()
    assertTrue(continuity.accept(token))
  }

  @Test fun monotonicDiscontinuityCancelsPendingChange() {
    val engine = WatchEngine()
    engine.observe(100_000, all, mapOf(a to true))
    engine.observe(101_000, all, mapOf(a to false))
    assertTrue(engine.observe(999, all, mapOf(a to false)).isEmpty())
    assertNull(engine.deadline())
  }

  @Test fun systemSummariesCoalesceMultiplePeerChangesIntoOneBatch() {
    val throttle = NoticeThrottle()
    assertEquals(setOf(WatchedChange(a,true), WatchedChange(b,false)), throttle.update(100,
        listOf(WatchedChange(a,true),WatchedChange(b,false)), all, mapOf(a to true,b to false),true).toSet())
    assertTrue(throttle.update(10_000,listOf(WatchedChange(a,false)),all,mapOf(a to false,b to false),true).isEmpty())
    assertEquals(30_100L, throttle.deadline())
    assertTrue(throttle.update(15_000,listOf(WatchedChange(b,true)),all,mapOf(a to false,b to true),true).isEmpty())
    assertEquals(setOf(WatchedChange(a,false),WatchedChange(b,true)), throttle.update(30_100,emptyList(),all,
        mapOf(a to false,b to true),true).toSet())
    assertNull(throttle.deadline())
  }

  @Test fun queuedNoticesCoalesceByPeerAndDoNotReferToNoLongerObservedState() {
    val throttle = NoticeThrottle()
    throttle.update(0,listOf(WatchedChange(a,true)),all,mapOf(a to true),true)
    throttle.update(5_000,listOf(WatchedChange(a,false)),all,mapOf(a to false),true)
    throttle.update(8_000,listOf(WatchedChange(b,true)),all,mapOf(a to false,b to true),true)
    throttle.update(9_000,listOf(WatchedChange(a,true)),all,mapOf(a to true,b to true),true)
    assertEquals(listOf(WatchedChange(a,true)), throttle.update(30_000,emptyList(),setOf(a),mapOf(a to true,b to true),true))
    assertTrue(throttle.update(60_000,listOf(WatchedChange(a,false)),all,mapOf(a to null),true).isEmpty())
  }

  @Test fun revokingPermissionOrPausingDropsPendingNoticesWithoutRetroactiveReplay() {
    val throttle = NoticeThrottle()
    throttle.update(0,listOf(WatchedChange(a,true)),all,mapOf(a to true),true)
    throttle.update(1_000,listOf(WatchedChange(a,false)),all,mapOf(a to false),true)
    assertTrue(throttle.update(1_100,emptyList(),all,mapOf(a to false),false).isEmpty())
    assertNull(throttle.deadline())
    assertTrue(throttle.update(60_000,emptyList(),all,mapOf(a to false),true).isEmpty())
    throttle.update(62_000,listOf(WatchedChange(b,true)),all,mapOf(b to true),true)
    throttle.update(62_500,listOf(WatchedChange(b,false)),all,mapOf(b to false),true)
    throttle.clearPending()
    assertNull(throttle.deadline())
    assertTrue(throttle.update(120_000,emptyList(),all,mapOf(b to false),true).isEmpty())
  }

  @Test fun globalIntervalStillAppliesAfterForegroundPause() {
    val throttle = NoticeThrottle()
    throttle.update(0,listOf(WatchedChange(a,true)),all,mapOf(a to true),true)
    throttle.clearPending()
    assertTrue(throttle.update(8_000,listOf(WatchedChange(b,true)),all,mapOf(b to true),true).isEmpty())
    assertEquals(30_000L,throttle.deadline())
  }
}
