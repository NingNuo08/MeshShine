package com.tailscale.ipn.ui.dashboard

import com.tailscale.ipn.ui.model.IpnState
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SessionJournalTest {
  private fun journal() = SessionJournal { 1000L }

  @Test fun initialKnownUnknownOfflineRosterAndLateAdditionsAreQuiet() {
    val j = journal()
    j.peers(emptyMap()); j.peers(mapOf("a" to true,"b" to false,"c" to null))
    j.peers(mapOf("b" to false,"c" to false,"later" to true))
    assertTrue(j.entries.isEmpty())
  }
  @Test fun onlyConsecutiveConfirmedPeerTransitionsCount() {
    val j = journal()
    listOf(true,false,null,true,true,false,true).forEach { j.peers(mapOf("a" to it)) }
    assertEquals(listOf(Change.Online,Change.Offline,Change.Offline),j.entries.map { it.change })
    j.peers(emptyMap()); j.peers(mapOf("a" to false)); assertEquals(3,j.entries.size)
  }
  @Test fun activePathAndGapsUseOnlyObservedData() {
    val c = Counter("a",1,2,Active=true,CurAddr="example",PeerRelay="relay",Relay="region")
    assertEquals(ObservedPath.Unknown,statusPath(c.copy(Active=false)))
    assertEquals(ObservedPath.Direct,statusPath(c))
    assertEquals(ObservedPath.PeerRelay,statusPath(c.copy(CurAddr=null)))
    assertEquals(ObservedPath.Derp,statusPath(c.copy(CurAddr="",PeerRelay=null)))
    val j=journal()
    listOf(ObservedPath.Direct,ObservedPath.Unknown,ObservedPath.Derp,ObservedPath.PeerRelay).forEach {
      j.status(mapOf("a" to it))
    }
    assertEquals(ObservedPath.PeerRelay,j.entries.single().path)
    j.forget(setOf("a")); j.status(mapOf("a" to ObservedPath.Direct)); assertEquals(1,j.entries.size)
  }
  @Test fun failuresDeduplicateAndInitialBulkFailureDoesNotFloodLog() {
    val j=journal()
    j.probe("a",false,true); j.probe("b",false,true); j.batch(listOf(false,false)); j.batch(emptyList())
    assertEquals(Change.Batch,j.entries.single().change)
    assertEquals(0,j.entries.single().answered); assertEquals(2,j.entries.single().attempted)
    j.probe("a",false); j.probe("a",true); j.probe("a",true); j.probe("a",false)
    assertEquals(listOf(Change.Failed,Change.Recovered,Change.Batch),j.entries.map { it.change })
  }
  @Test fun singleFirstFailureIsVisibleAndClearingDoesNotResurrectIt() {
    val j=journal(); j.probe("a",false)
    assertEquals(Change.Failed,j.entries.single().change)
    j.clear(); j.probe("a",false); assertTrue(j.entries.isEmpty())
    j.forget(setOf("a")); j.probe("a",true); assertTrue(j.entries.isEmpty())
  }
  @Test fun exitAndConnectionHandleUnavailableAndIntermediateStates() {
    val j=journal(); j.connection(true); j.connection(null); j.connection(false); j.connection(true)
    j.exitSelection(true,null); j.exitSelection(true,"x"); j.exitSelection(false,null); j.exitSelection(true,null)
    assertEquals(listOf(Change.ExitChanged,Change.Connected,Change.Disconnected),j.entries.map { it.change })
    j.exitSelection(true,"x"); j.exitSelection(true,null)
    assertNull(j.entries.first().peerId)
    j.peers(mapOf("a" to false)); j.breakContinuity()
    j.peers(mapOf("a" to true)); j.connection(false); j.exitSelection(true,"x")
    assertEquals(5,j.entries.size)
  }
  @Test fun logBoundUsesSequenceEvenWhenWallClockRepeatsAndFilterIsStable() {
    val j=journal()
    repeat(EVENT_CAP+50) { j.batch(listOf(true)) }
    j.peers(mapOf("a" to true)); j.peers(mapOf("a" to false))
    assertEquals(EVENT_CAP,j.entries.size)
    assertEquals(j.entries.map { it.serial }.distinct().size,EVENT_CAP)
    assertEquals(1,j.entries.count { it.matches(JournalGroup.Devices) })
    assertEquals(0,j.entries.count { it.matches(JournalGroup.Network) })
    assertEquals(EVENT_CAP,j.entries.count { it.matches(JournalGroup.All) })
  }
  @Test fun accountOrLocalNodeChangeDropsEntireJournalButMissingMapIsNotASwitch() {
    val bindings=RosterBinding { journal() }
    val home=RosterOwner("fake-local",7,"one.example")
    val first=bindings.bind(home); first.batch(listOf(true))
    assertSame(first,bindings.bind(null)); assertSame(first,bindings.bind(home))
    assertTrue(bindings.bind(home.copy(domain="two.example")).entries.isEmpty())
    assertTrue(bindings.bind(home.copy(user=8)).entries.isEmpty())
    assertNotSame(first,bindings.bind(home))
  }
  @Test fun samplingTicketsRejectRemoveReaddAndAddressChangeIncludingIpv6Only() {
    val r=SamplingRoster()
    val row=SamplingPeer("demo",null,"fd00::a")
    assertEquals(setOf("a"),r.sync(mapOf("a" to row))); val old=r.tickets
    assertTrue(r.sync(mapOf("a" to row)).isEmpty()); assertSame(old,r.tickets)
    r.sync(emptyMap()); r.sync(mapOf("a" to row))
    assertNotEquals(old["a"],r.tickets["a"])
    assertEquals(setOf("a"),r.sync(mapOf("a" to row.copy(v6="fd00::b"))))
  }
  @Test fun statusResponseScopedToAccountPublicKeyAndStableIdentifier() {
    val c=Counter("a",20,30); val snapshot=StatusSample(1234,"local",mapOf("x" to c))
    assertNull(snapshot.visible("other",mapOf("a" to "x")))
    assertTrue(snapshot.visible("local",mapOf("a" to "y","b" to "x"))!!.isEmpty())
    assertEquals(mapOf("a" to c),snapshot.visible("local",mapOf("a" to "x")))
  }
  @Test fun absentAndNegativeCountersDoNotProduceZeroRate() {
    val a=Json.decodeFromString<Counter>("""{"ID":"a","RxBytes":0}""")
    val b=a.copy(TxBytes=0)
    assertNull(delta(a,b,1500)); assertNull(delta(b,a,1500)); assertNull(delta(b.copy(RxBytes=-1),b,1500))
    assertEquals(FlowRate(0,0),delta(b,b,1500))
  }
  @Test fun pingRouteUsesThatReplyAndNeverAcceptsAddressMismatchOrMalformedValues() {
    val ip="100.64.0.8"
    val p=Json.decodeFromString<IpnState.PingResult>("""{"IP":"100.64.0.8","Err":"","LatencySeconds":0.1}""")
    assertEquals(ObservedPath.Unknown,probeReading(ip,p)?.path)
    assertEquals(ObservedPath.Direct,probeReading(ip,p.copy(Endpoint="fake"))?.path)
    assertEquals(ObservedPath.Unknown,probeReading(ip,p.copy(Endpoint="fake",DERPRegionID=2))?.path)
    assertEquals(ObservedPath.PeerRelay,probeReading(ip,p.copy(PeerRelay="fake"))?.path)
    assertEquals(ObservedPath.Derp,probeReading(ip,p.copy(DERPRegionID=2))?.path)
    assertEquals(ObservedPath.Derp,probeReading(ip,p.copy(DERPRegionCode="abc"))?.path)
    assertNull(probeReading("elsewhere",p)); assertNull(probeReading(ip,p.copy(Err="timeout")))
    assertNull(probeReading(ip,p.copy(LatencySeconds=Double.NaN)))
  }
  @Test fun lastPingAgeUsesMonotonicClockOnly() {
    val p=TimedProbe(1234,5000,null)
    assertFalse(p.old(64999)); assertTrue(p.old(65000)); assertTrue(p.old(4999))
  }
}
