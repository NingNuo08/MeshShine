package com.tailscale.ipn.ui.dashboard

import kotlinx.serialization.json.Json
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
}
