package com.tailscale.ipn.ui

import com.tailscale.ipn.ui.dashboard.startup.*
import org.junit.Assert.*
import org.junit.Test

class StartupPolicyTest {
  private val server="https://controlplane.tailscale.com"
  private val one=StartupRoster(1,"fixture-a","fixture-key",7,"example.invalid","phone.demo.example.invalid.")
  private val two=one.copy(nodeId=2,stableId="fixture-b",key="fixture-key-2",userId=8)
  private val profile=StartupProfile("profile-a",1,7,server,"example.invalid","demo.example.invalid")

  @Test fun coldOrIndefinitelyDelayedStatusAlwaysHasLocalSurface() {
    repeat(8) { // Each step stands for an arbitrarily delayed notification, not measured time.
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
    assertEquals(StartupConnection.Fetching,connectionPresentation(StartupBackend.Running,null))
    assertEquals(StartupConnection.Fetching,connectionPresentation(StartupBackend.Running,false))
    assertEquals(StartupConnection.Connected,connectionPresentation(StartupBackend.Running,true))
    assertEquals(StartupConnection.Stopping,connectionPresentation(StartupBackend.Stopping,true))
    assertEquals(StartupConnection.Disconnected,connectionPresentation(StartupBackend.Stopped,true))
  }
  @Test fun deliberateDisconnectNeverFabricatesAConnectedDashboard() {
    assertEquals(HomeSurface.Connect,homeSurface(StartupBackend.Stopped,true,false,true))
    assertEquals(HomeSurface.Pending,homeSurface(StartupBackend.Stopped,false,true,true))
    assertEquals(HomeSurface.Pending,homeSurface(StartupBackend.Stopping,true,true,true))
  }
  @Test fun loginAndMachineApprovalRetainTheirRealControlsOnlyWhenAllowed() {
    assertEquals(HomeSurface.Pending,homeSurface(StartupBackend.NeedsLogin,false,false,false))
    assertEquals(HomeSurface.Connect,homeSurface(StartupBackend.NeedsLogin,false,false,true))
    assertEquals(HomeSurface.Connect,homeSurface(StartupBackend.MachineAuth,true,false,true))
    assertEquals(HomeSurface.Pending,homeSurface(StartupBackend.OtherUser,true,true,true))
  }
  @Test fun sameProfileMatchesAuthoritativeSelf() {
    assertTrue(profileMatchesRoster(profile,server,one))
    assertTrue(profileMatchesRoster(profile,"https://login.tailscale.com/",one))
    assertFalse(profileMatchesRoster(profile,"https://different.invalid",one))
    assertFalse(profileMatchesRoster(profile,null,one))
  }
  @Test fun newProfileCannotRevealOldRosterEvenOnSameServerAndUser() {
    assertFalse(profileMatchesRoster(profile.copy(nodeId=2),server,one))
    assertFalse(profileMatchesRoster(profile,server,two))
    assertFalse(profileMatchesRoster(profile.copy(profileId=""),server,one))
    assertFalse(profileMatchesRoster(profile,server,null))
    assertFalse(profileMatchesRoster(profile.copy(server=null),server,one))
    assertFalse(profileMatchesRoster(profile,server,one.copy(key="")))
  }
  @Test fun oldProfileFallbackRequiresKnownUserAndNetwork() {
    assertTrue(profileMatchesRoster(profile.copy(nodeId=null),server,one))
    assertFalse(profileMatchesRoster(profile.copy(nodeId=null,userId=6),server,one))
    assertFalse(profileMatchesRoster(profile.copy(nodeId=null,domain="",magicDns=null),server,one))
    assertFalse(profileMatchesRoster(profile.copy(nodeId=null,domain="other.invalid",magicDns="other.invalid"),server,one))
    assertFalse(profileMatchesRoster(profile.copy(nodeId=null,magicDns="other.invalid"),server,one))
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
}
