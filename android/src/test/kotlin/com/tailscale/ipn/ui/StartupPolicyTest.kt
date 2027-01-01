package com.tailscale.ipn.ui

import com.tailscale.ipn.ui.dashboard.startup.*
import com.tailscale.ipn.ui.model.IpnLocal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class StartupPolicyTest {
  private val server="https://controlplane.tailscale.com"
  private val one=StartupRoster(1,"nFixtureA","fixture-key",7,"example.invalid","phone.demo.example.invalid.")
  private val two=one.copy(nodeId=2,stableId="nFixtureB",key="fixture-key-2",userId=8)
  private val profile=StartupProfile("profile-a",one.stableId,7,server,"example.invalid","demo.example.invalid")

  @Test fun coldOrIndefinitelyDelayedStatusAlwaysHasLocalSurface() {
    repeat(8) { // Delayed fixture events, not Android timing measurements.
      assertEquals(HomeSurface.Pending,homeSurface(StartupBackend.Unknown,false,false,false))
      assertEquals(StartupConnection.Fetching, connectionPresentation(StartupBackend.Unknown,null))
    }
  }
  @Test fun runningIsNotReadyUntilAccountDirectoryAndPolicyAreConfirmed() {
    for(account in listOf(false,true)) for(directory in listOf(false,true)) for(policy in listOf(false,true)) {
      val expected=if(account&&directory&&policy) HomeSurface.ReadyDashboard else HomeSurface.Pending
      assertEquals(expected,homeSurface(StartupBackend.Running,account,directory,policy))
    }
  }
  @Test fun backendAndTunAreDistinctEvidence() {
    assertEquals(StartupConnection.BackendRunning,connectionPresentation(StartupBackend.Running,null))
    assertEquals(StartupConnection.BackendRunning,connectionPresentation(StartupBackend.Running,false))
    assertEquals(StartupConnection.BackendRunning,connectionPresentation(StartupBackend.Running,true))
    assertEquals(StartupConnection.Connected,connectionPresentation(StartupBackend.Running,true,true))
    assertEquals(StartupConnection.Stopping,connectionPresentation(StartupBackend.Stopping,true))
    assertEquals(StartupConnection.Disconnected,connectionPresentation(StartupBackend.Stopped,true))
  }
  @Test fun authorizedConnectionEntrypointsDoNotDependOnProfileRead() {
    for(state in listOf(StartupBackend.Stopped,StartupBackend.NeedsLogin,StartupBackend.MachineAuth)) {
      assertEquals(HomeSurface.Connect,homeSurface(state,false,false,false))
      assertEquals(HomeSurface.Connect,homeSurface(state,false,false,true))
    }
    assertEquals(HomeSurface.Pending,homeSurface(StartupBackend.Stopping,true,true,true))
    assertEquals(HomeSurface.Pending,homeSurface(StartupBackend.OtherUser,true,true,true))
  }
  @Test fun pendingRunningAllowsOnlyPolicyConfirmedExplicitDisconnect() {
    assertTrue(canStopPending(StartupBackend.Running,true,false,false))
    assertFalse(canStopPending(StartupBackend.Running,true,true,false))
    assertFalse(canStopPending(StartupBackend.Running,false,false,false))
    assertFalse(canStopPending(StartupBackend.Running,true,false,true))
    assertFalse(canStopPending(StartupBackend.Starting,true,false,false))
    assertFalse(canStopPending(StartupBackend.Stopped,true,false,false))
  }
  @Test fun realOfficialLoginProfileStringShapeDeserializes() {
    // Pinned ipn/prefs.go LoginProfile.NodeID is tailcfg.StableNodeID, a string, not Node.ID.
    // Fabricated identifiers and domain, same official field names/types; no live account data.
    val basic="""{"ID":"profile-a","Name":"Demo","Key":"profile-fixture","UserProfile":{"ID":7,"LoginName":"demo@example.invalid"},"NetworkProfile":{"DomainName":"example.invalid","MagicDNSName":"demo.example.invalid"},"LocalUserID":"","ControlURL":"$server""""
    val json=Json { ignoreUnknownKeys=true }
    val actual=json.decodeFromString<IpnLocal.LoginProfile>(basic+""", "NodeID":"${one.stableId}"}""")
    assertEquals(one.stableId,actual.NodeID)
    assertTrue(profileMatchesRoster(profile.copy(nodeId=actual.NodeID),server,one))
    val missing=json.decodeFromString<IpnLocal.LoginProfile>(basic+"}")
    val explicitNull=json.decodeFromString<IpnLocal.LoginProfile>(basic+""", "NodeID":null}""")
    assertNull(missing.NodeID); assertNull(explicitNull.NodeID)
    assertFalse(accountMatches(profile.copy(nodeId=missing.NodeID),server))
    assertFalse(profileMatchesRoster(profile.copy(nodeId=explicitNull.NodeID),server,one))
  }
  @Test fun sameProfileMatchesStableSelfAndControlServer() {
    assertTrue(profileMatchesRoster(profile,server,one))
    assertTrue(profileMatchesRoster(profile,"https://login.tailscale.com/",one))
    assertFalse(profileMatchesRoster(profile,"https://different.invalid",one))
    assertFalse(profileMatchesRoster(profile,null,one))
  }
  @Test fun newProfileCannotRevealOldRosterEvenOnSameServerAndUser() {
    assertFalse(profileMatchesRoster(profile.copy(nodeId=two.stableId),server,one))
    assertFalse(profileMatchesRoster(profile,server,two))
    assertFalse(profileMatchesRoster(profile.copy(profileId=""),server,one))
    assertFalse(profileMatchesRoster(profile,server,null))
    assertFalse(profileMatchesRoster(profile.copy(server=null),server,one))
    assertFalse(profileMatchesRoster(profile,server,one.copy(key="")))
    assertFalse(profileMatchesRoster(profile.copy(nodeId=null),server,one))
    assertFalse(profileMatchesRoster(profile.copy(userId=0),server,one))
  }
  @Test fun staleDirectoryIsNotReusedAcrossReconnectAccountOrPolicy() {
    val stamp=DirectoryStamp(one,3)
    assertTrue(directoryMatches(stamp,one,3))
    assertFalse(directoryMatches(stamp,two,3))
    assertFalse(directoryMatches(stamp,one.copy(key="rekey"),3))
    assertFalse(directoryMatches(stamp,one,4))
    assertFalse(directoryMatches(stamp,one,null))
    assertFalse(directoryMatches(stamp,null,3))
    assertFalse(directoryMatches(null,one,3))
  }
  @Test fun warmReturnWaitsForFreshPolicyAndDoesNotDisplayStaleAccount() {
    val original=DirectoryStamp(one,3)
    assertEquals(HomeSurface.ReadyDashboard,homeSurface(StartupBackend.Running,true,directoryMatches(original,one,3),true))
    assertEquals(HomeSurface.Pending,homeSurface(StartupBackend.Running,true,directoryMatches(original,one,null),false))
    assertEquals(HomeSurface.Pending,homeSurface(StartupBackend.Running,true,directoryMatches(original,one,4),true))
    assertEquals(HomeSurface.ReadyDashboard,homeSurface(StartupBackend.Running,true,directoryMatches(DirectoryStamp(one,4),one,4),true))
  }
  @Test fun staleProfileReadsCannotCertifyNewForegroundOrProfileTicket() {
    val ticket=ReadTicket(StartupBackend.Running,one,server,3,0,0)
    assertNotEquals(ticket,ticket.copy(accountChange=1))
    assertNotEquals(ticket,ticket.copy(policy=4))
    assertNotEquals(ticket,ticket.copy(roster=two))
    assertNotEquals(ticket,ticket.copy(attempt=1))
    assertNotEquals(ticket,ticket.copy(state=StartupBackend.Stopped,roster=null))
    assertEquals(ticket,ticket.copy())
  }
  @Test fun noIdentityOrNewPolicyCannotReusePrivateRouteStore() {
    val accepted=PrivateRouteScope("profile-a",one.stableId,server,one.userId,1,0)
    assertFalse(privateRouteAllowed(null,null))
    assertFalse(privateRouteAllowed(accepted,null)) // NeedsLogin, failed proof, no old private VM.
    assertFalse(privateRouteAllowed(accepted,accepted.copy(stableId=two.stableId)))
    assertFalse(privateRouteAllowed(accepted,accepted.copy(accountChange=1)))
    assertFalse(privateRouteAllowed(accepted,accepted.copy(policyEpoch=2)))
    assertTrue(privateRouteAllowed(accepted,accepted.copy()))
  }
  @Test fun overlappingPolicyLoadsRecoverAndSamePolicyDoesNotChangePrivateScope() {
    val proof=SerializedPolicyProof()
    proof.load { "initial" }
    val prior=proof.ready.value!!
    val firstEntered=CountDownLatch(1)
    val release=CountDownLatch(1)
    val secondEntered=CountDownLatch(1)
    val a=Thread { proof.load { firstEntered.countDown(); check(release.await(5,TimeUnit.SECONDS)); "older" } }
    val b=Thread { proof.load { secondEntered.countDown(); "latest" } }
    a.start()
    assertTrue(firstEntered.await(3,TimeUnit.SECONDS)); assertNull(proof.ready.value)
    b.start()
    try { assertFalse(secondEntered.await(100,TimeUnit.MILLISECONDS)); assertNull(proof.ready.value) }
    finally { release.countDown(); a.join(4000); b.join(4000) }
    assertFalse(a.isAlive); assertFalse(b.isAlive)
    assertTrue(proof.ready.value!! > prior)
    val epoch=proof.scopeEpoch
    proof.load { "latest" }; assertEquals(epoch,proof.scopeEpoch)
    assertTrue(runCatching { proof.load { error("fixture failure") } }.isFailure)
    assertNull(proof.ready.value)
    proof.load { "recovered" }; assertNotNull(proof.ready.value); assertNotEquals(epoch,proof.scopeEpoch)
  }
  @Test fun stoppedWithoutNetmapRetainsLocalSettingsSplitDiagnosticsAndAccountChooser() {
    val access=routeAccess(StartupBackend.Stopped,true,true,true,true,false)
    assertTrue(access.localSettings) // SettingsRoute, SplitTunnelingRoute, existing redacted diagnostics.
    assertTrue(access.accountSelection) // UserSwitcherRoute with known local profile.
    assertFalse(access.privateNetwork) // DNS, subnet, lock, remote peers require fresh map.
    val noProfile=routeAccess(StartupBackend.Stopped,true,true,true,false,false)
    assertTrue(noProfile.localSettings)
    assertFalse(noProfile.accountSelection)
    assertFalse(noProfile.privateNetwork)
    assertFalse(routeAccess(StartupBackend.Stopped,false,true,true,true,false).localSettings)
  }
  @Test fun needsLoginNeverInheritsPrivateOrAccountSelectionEvenWithOldEvidence() {
    val access=routeAccess(StartupBackend.NeedsLogin,true,true,true,true,true)
    assertTrue(access.localSettings)
    assertFalse(access.accountSelection)
    assertFalse(access.privateNetwork)
  }
  @Test fun recreatedNavigationStoreStaysClosedUntilOldEntriesRemoved() {
    // New Activity can have a restored NavBackStackEntry but no in-memory owner.
    val restoring=routeAccess(StartupBackend.Running,true,true,false,true,true)
    assertEquals(RouteAccess(false,false,false),restoring)
    val cleared=routeAccess(StartupBackend.Running,true,true,true,false,true)
    assertTrue(cleared.localSettings)
    assertFalse(cleared.privateNetwork)
    val fresh=routeAccess(StartupBackend.Running,true,true,true,true,true)
    assertTrue(fresh.accountSelection); assertTrue(fresh.privateNetwork)
  }
}
