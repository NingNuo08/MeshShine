package com.tailscale.ipn.ui.dashboard

import kotlinx.serialization.json.Json
import com.tailscale.ipn.ui.model.Tailcfg
import org.junit.Assert.*
import org.junit.Test

class TrafficTest {
  @Test fun jitterSkipsMissingPairs() {
    assertNull(jitter(listOf(5.0, null, 25.0)))
    assertEquals(4.0, jitter(listOf(6.0, 8.0, null, 30.0, 24.0))!!, 0.001)
  }
  @Test fun traceLimitsWindowAndKeepsTimeouts() {
    val data = trace(List(20) { it.toDouble() }, null)
    assertEquals(20, data.size)
    assertEquals(1.0, data.first()!!, 0.001)
    assertNull(data.last())
  }

  private val before=Counter("a",100,200)

  @Test fun bytesPerSecondUsesActualElapsedTime() {
    assertEquals(FlowRate(1000,2000),delta(before,Counter("a",1600,3200),1500))
    assertEquals(FlowRate(0,0),delta(before,before,1600))
  }
  @Test fun skipsFreshDevicesAndCounterResets() {
    assertNull(delta(null,before,1500))
    assertNull(delta(before,Counter("b",3500,4500),1500))
    assertNull(delta(before,Counter("a",0,4500),1500))
  }
  @Test fun staleMeasurementsDoNotProduceRipples() {
    assertNull(delta(before,before,0))
    assertNull(delta(before,before,16000))
  }
  @Test fun readsNativeStatusWithoutStoringExtraFields() {
    val raw="""{"ID":"a","RxBytes":100,"TxBytes":200,"HostName":"test","CurAddr":null}"""
    assertEquals(before,Json { ignoreUnknownKeys=true }.decodeFromString<Counter>(raw))
  }
  @Test fun sumsDirectionsSeparately() {
    assertEquals(FlowRate(6,8),FlowRate(1,7)+FlowRate(5,1))
  }

  @Test fun pingIdentityRequiresOnlineIPv4AndStableIdentity() {
    val peer = Tailcfg.Node(StableID="demo", Key="nodekey:sample", Online=true,
        Addresses=listOf("100.64.1.2/32"))
    assertEquals(ProbeIdentity("demo", "nodekey:sample", "100.64.1.2"), probeIdentity(peer))
    assertNull(probeIdentity(peer.copy(Online=false)))
    assertNull(probeIdentity(peer.copy(Online=null)))
    assertNull(probeIdentity(peer.copy(StableID="")))
    assertNull(probeIdentity(peer.copy(Addresses=listOf("fd7a:115c:a1e0::1234/128"))))
    assertNull(probeIdentity(peer.copy(Addresses=null)))
  }

  @Test fun staleProbeRejectedAfterSameIdentityDisconnectAndReconnect() {
    val sessions = ProbeSessions()
    val peer = ProbeIdentity("peer","key","100.64.1.2")
    val snapshot = mapOf(peer.stableId to peer)
    assertEquals(setOf("peer"), sessions.synchronize(snapshot))
    val old = sessions.ticket(peer)!!
    assertTrue(sessions.accepts(old,snapshot))
    assertTrue(sessions.synchronize(snapshot).isEmpty())
    assertFalse(sessions.accepts(old,emptyMap()))
    assertEquals(setOf("peer"), sessions.synchronize(emptyMap()))
    assertNull(sessions.ticket(peer))
    assertEquals(setOf("peer"), sessions.synchronize(snapshot))
    assertFalse(sessions.accepts(old,snapshot))
    assertTrue(sessions.accepts(sessions.ticket(peer)!!,snapshot))
  }

  @Test fun addressAndKeyChangeInvalidateOnlyTheirPeer() {
    val sessions = ProbeSessions()
    val a = ProbeIdentity("a","key","100.64.1.2")
    val b = ProbeIdentity("b","key","100.64.1.3")
    sessions.synchronize(mapOf("a" to a,"b" to b))
    val first = sessions.ticket(a)!!
    val unaffected = sessions.ticket(b)!!
    val changed = a.copy(ipv4="100.64.1.4")
    val snapshot = mapOf("a" to changed,"b" to b)
    assertEquals(setOf("a"),sessions.synchronize(snapshot))
    assertFalse(sessions.accepts(first,snapshot))
    assertTrue(sessions.accepts(unaffected,snapshot))
    val old = sessions.ticket(changed)!!
    val newKey = changed.copy(key="new")
    val newSnapshot = mapOf("a" to newKey, "b" to b)
    assertFalse(sessions.accepts(old,newSnapshot))
    assertEquals(setOf("a"),sessions.synchronize(newSnapshot))
    assertFalse(sessions.accepts(old,newSnapshot))
  }

  @Test fun malformedNegativeOrOverflowingLatencyNeverBecomesAValue() {
    for(value in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1.0, Double.MAX_VALUE)) {
      assertNull(latencyMilliseconds(value))
    }
    assertEquals(0.0, latencyMilliseconds(0.0)!!, 0.0)
    assertEquals(35.0, latencyMilliseconds(.035)!!, .00001)
  }
}
