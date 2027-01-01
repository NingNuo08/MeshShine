package com.tailscale.ipn.ui.dashboard

import org.junit.Assert.*
import org.junit.Test

class TrafficOverviewTest {
  @Test fun legendStacksForAccessibilityEvenWhenShortTranslationsFit() {
    assertEquals(true, separateSignalLegend(320, 64, 32, 96, 8, 2f))
    assertEquals(true, separateSignalLegend(640, 64, 32, 96, 8, 1.5f))
  }

  @Test fun legendUsesMeasuredTranslationWidthsAndKeepsBothTimeLabels() {
    // 90 + 48 + 150 + two 8px gaps = 304; no hard-coded locale or screen-width guess.
    assertEquals(false, separateSignalLegend(304, 90, 48, 150, 8, 1f))
    assertEquals(true, separateSignalLegend(303, 90, 48, 150, 8, 1f))
    assertEquals(true, separateSignalLegend(320, 90, 48, 185, 8, 1f))
    assertEquals(false, separateSignalLegend(320, 60, 30, 100, 8, 1.3f))
  }

  private val zero = FlowRate(0, 0)
  private val fast = FlowRate(1000, 300)
  @Test fun incompleteOrEmptyPeerCoverageIsNotTotal() {
    assertNull(completeTrafficRate(emptyMap(), emptySet()))
    assertNull(completeTrafficRate(mapOf("a" to fast), setOf("a", "b")))
    assertEquals(zero, completeTrafficRate(mapOf("a" to zero), setOf("a")))
  }
  @Test fun elapsedTimePositionsAreNotEquallySpacedAssumptions() {
    assertEquals(0f, trafficX(10_000L, 70_000L), .0001f)
    assertEquals(.5f, trafficX(40_000L, 70_000L), .0001f)
    assertEquals(1f, trafficX(70_000L, 70_000L), .0001f)
    assertEquals(.975f, trafficX(68_500L, 70_000L), .0001f)
  }
  @Test fun missingIsBlankMeasuredIdleIsARealSlot() {
    val peers=listOf(SignalPeer("b","B"),SignalPeer("a","A"))
    val frames=listOf(SignalFrame(1000,mapOf("b" to fast,"a" to zero)), SignalFrame(2000,mapOf("b" to zero)), SignalFrame(3500,emptyMap()))
    val page=signalPages(peers).single()
    assertEquals(listOf("a","b"),page.map { it.id })
    assertEquals(listOf(SignalSlot(1000,"a",0,zero),SignalSlot(1000,"b",1,fast),SignalSlot(2000,"b",1,zero)),signalSlots(frames,page))
  }
  @Test fun makeAllDevicePagesWithoutChangingSlotsBasedOnActivity() {
    val peers=(1..12).map { SignalPeer(it.toString().padStart(2,'0'),"node $it") }.reversed()
    val pages=signalPages(peers)
    assertEquals(listOf(5,5,2),pages.map { it.size })
    assertEquals(peers.map { it.id }.sorted(),pages.flatten().map { it.id })
    val points=signalSlots(listOf(SignalFrame(1000,mapOf("04" to fast)),SignalFrame(2500,mapOf("01" to fast,"04" to zero))),pages[0])
    assertEquals(listOf(3,0,3),points.map { it.slot })
  }
  @Test fun retainsOnlyRealRecentWindowAndRejectsOutOfOrder() {
    val first=SignalFrame(1000,mapOf("a" to fast)); val middle=SignalFrame(60_000,emptyMap()); val last=SignalFrame(62_000,mapOf("a" to zero))
    assertEquals(listOf(middle,last),appendSignalFrame(listOf(first,middle),last))
    assertEquals(listOf(middle,last),appendSignalFrame(listOf(middle,last),first))
  }
  @Test fun measuredZeroAndWaitingHaveDifferentLabels() {
    assertEquals(RateParts("—",""),formatRateParts(null))
    assertEquals(RateParts("0","B/s"),formatRateParts(0))
    assertEquals(RateParts("2.46","MB/s"),formatRateParts(2579497))
  }
}
