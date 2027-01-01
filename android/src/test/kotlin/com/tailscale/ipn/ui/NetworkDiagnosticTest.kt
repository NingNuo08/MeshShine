package com.tailscale.ipn.ui.dashboard.diagnostics

import org.junit.Assert.*
import org.junit.Test

class NetworkDiagnosticTest {
  @Test fun verifiedDefaultVpnWinsOverOtherVisibleNetworks() {
    val inputs = listOf(VpnCandidate(false,false,null), VpnCandidate(true,true,true),
        VpnCandidate(false,true,null))
    assertEquals(VpnChoice(VpnEvidence.OwnedDefault,1), selectOwnedVpn(inputs,true))
  }

  @Test fun selfExcludedAppCanObserveOwnedNonDefaultVpnButNotPhysicalLink() {
    val inputs = listOf(VpnCandidate(true,false,null),VpnCandidate(false,true,true))
    assertEquals(VpnChoice(VpnEvidence.OwnedVisibleNotDefault,1),selectOwnedVpn(inputs,true))
  }

  @Test fun aPhysicalDefaultIsNeverASelectionEvenIfInputsAreInconsistent() {
    assertEquals(VpnChoice(VpnEvidence.NoVpnVisible),selectOwnedVpn(
        listOf(VpnCandidate(true,false,true)),true))
  }

  @Test fun defaultVpnWithoutOwnerEvidenceNeverProvidesItsLinkMetadata() {
    assertEquals(VpnChoice(VpnEvidence.VisibleUnverified),selectOwnedVpn(
        listOf(VpnCandidate(true,true,null)),true))
    assertEquals(VpnChoice(VpnEvidence.VisibleUnverified),selectOwnedVpn(
        listOf(VpnCandidate(true,true,false)),true))
  }

  @Test fun noVisibleVpnIsNotTheSameAsMissingPermissionOrIncompleteEnumeration() {
    assertEquals(VpnEvidence.NoVpnVisible,selectOwnedVpn(emptyList(),true).evidence)
    assertEquals(VpnEvidence.Unknown,selectOwnedVpn(emptyList(),false).evidence)
    assertEquals(VpnEvidence.Unknown,selectOwnedVpn(listOf(VpnCandidate(true,null,null)),true).evidence)
  }

  @Test fun multipleOwnedNonDefaultVpnsOrUnverifiedCompetingVpnAreAmbiguous() {
    val physical = VpnCandidate(true,false,null)
    val own = VpnCandidate(false,true,true)
    assertEquals(VpnChoice(VpnEvidence.Ambiguous),selectOwnedVpn(listOf(physical,own,own),true))
    assertEquals(VpnChoice(VpnEvidence.Ambiguous),selectOwnedVpn(
        listOf(physical,own,VpnCandidate(false,true,null)),true))
    assertEquals(VpnChoice(VpnEvidence.Unknown),selectOwnedVpn(
        listOf(physical,own,VpnCandidate(false,null,null)),true))
    assertEquals(VpnChoice(VpnEvidence.Unknown),selectOwnedVpn(listOf(physical,own),false))
  }

  @Test fun noDisplayConclusionWithoutBothPreferenceAndAReadyProjection() {
    assertNull(CoreDiagnostic().exitDisplayMismatch)
    assertNull(CoreDiagnostic(activeExitConfigured=true).exitDisplayMismatch)
    assertNull(CoreDiagnostic(displayedSelection=RemoteDisplay.RemoteSelected).exitDisplayMismatch)
    for (active in listOf(true,false)) {
      assertEquals(!active, CoreDiagnostic(activeExitConfigured=active,
          displayedSelection=RemoteDisplay.RemoteSelected).exitDisplayMismatch)
      assertEquals(active, CoreDiagnostic(activeExitConfigured=active,
          displayedSelection=RemoteDisplay.NotRemoteSelected).exitDisplayMismatch)
    }
  }

  @Test fun changingPrefsAndProjectionAreRedactedToUnknown() {
    val before = CoreDiagnostic(true,true,RemoteDisplay.NotRemoteSelected,true)
    val after = CoreDiagnostic(false,false,RemoteDisplay.NotRemoteSelected,true)
    val observed = stableCore(before,after)
    assertNull(observed.corpDns)
    assertNull(observed.activeExitConfigured)
    assertNull(observed.exitDisplayMismatch)
    assertEquals(true,observed.healthWarningPresent)
    assertEquals(before,stableCore(before,before))
    assertNull(stableCore(before,before.copy(displayedSelection=RemoteDisplay.RemoteSelected)).exitDisplayMismatch)
  }

  @Test fun bogusOrUnavailableMtuRemainsUnknownButExplicitZeroDnsCountIsKnown() {
    assertNull(reportedMtu(null)); assertNull(reportedMtu(0)); assertNull(reportedMtu(-1))
    assertNull(reportedMtu(80_000)); assertEquals(1280,reportedMtu(1280)); assertEquals(1500,reportedMtu(1500))
    val os = AndroidDiagnostic(true,VpnEvidence.OwnedDefault,setOf(VpnTransport.Wifi),
        VpnLinkDiagnostic(false,false,0,0,false)).ownedOnly()
    assertEquals(0,os.link.dnsServerCount)
    assertNull(os.link.mtu)
    assertEquals(false,os.link.privateDnsActive)
  }

  @Test fun unverifiedPhysicalOrForeignLinkFieldsAreErasedBeforeOutput() {
    for (evidence in listOf(VpnEvidence.VisibleUnverified,VpnEvidence.NoVpnVisible,VpnEvidence.Ambiguous,VpnEvidence.Unknown)) {
      val os = AndroidDiagnostic(false,evidence,setOf(VpnTransport.Wifi),
          VpnLinkDiagnostic(true,true,2,1500,true))
      val observed = os.ownedOnly()
      assertEquals(false,observed.appDefaultUsesVpn)
      assertTrue(observed.underlyingFlags.isEmpty())
      assertEquals(VpnLinkDiagnostic(),observed.link)
      val report = NetworkDiagnostic(android=os).redactedReport()
      assertTrue(report.contains("vpn_dns_server_count=unknown"))
      assertTrue(report.contains("vpn_reported_underlying_transport_flags=unknown"))
      assertFalse(report.contains("1500"))
    }
  }

  @Test fun reportHasOnlyFixedKeysAndPermittedScalarValues() {
    val model = NetworkDiagnostic(
        CoreDiagnostic(false,true,RemoteDisplay.NotRemoteSelected,false,
            lastTunActiveCallback=true,rememberedExitConfigured=true,
            advertisedV4Default=true,advertisedV6Default=false),
        AndroidDiagnostic(true,VpnEvidence.OwnedDefault,setOf(VpnTransport.Cellular,VpnTransport.Wifi),
            VpnLinkDiagnostic(true,false,2,1280,true)),
        VpnPolicyDiagnostic(true,false))
    val expected = listOf(
        "MeshShine network snapshot (readonly; no traffic verification)",
        "corp_dns_preference=no",
        "active_exit_configured=yes",
        "remembered_exit_id_set=yes",
        "advertised_ipv4_default_preference=yes",
        "advertised_ipv6_default_preference=no",
        "last_app_tun_active_callback=yes",
        "exit_display_mismatch=yes",
        "app_default_uses_vpn=yes",
        "vpn_evidence=OwnedDefault",
        "vpn_reported_underlying_transport_flags=wifi,cellular",
        "vpn_ipv4_default_route=yes",
        "vpn_ipv6_default_route=no",
        "vpn_dns_server_count=2",
        "vpn_reported_mtu_bytes=1280",
        "vpn_private_dns_active=yes",
        "service_always_on=yes",
        "service_lockdown=no",
        "health_warning_present=no")
    assertEquals(expected,model.redactedReport().lines())
    assertFalse(model.redactedReport().contains("://"))
    assertFalse(model.redactedReport().contains(".json"))
  }

  @Test fun unknownBooleansAreNeverPrintedAsNo() {
    val report = NetworkDiagnostic().redactedReport()
    assertTrue(report.contains("corp_dns_preference=unknown"))
    assertTrue(report.contains("app_default_uses_vpn=unknown"))
    assertTrue(report.contains("remembered_exit_id_set=unknown"))
    assertTrue(report.contains("advertised_ipv4_default_preference=unknown"))
    assertTrue(report.contains("advertised_ipv6_default_preference=unknown"))
    assertTrue(report.contains("last_app_tun_active_callback=unknown"))
    assertTrue(report.contains("service_always_on=unknown"))
    assertTrue(report.contains("service_lockdown=unknown"))
    assertTrue(report.contains("health_warning_present=unknown"))
    assertFalse(report.lines().any { it.endsWith("=no") })
  }

  @Test fun absentAdvertisedRoutesAreUnknownButAnExplicitEmptyListIsNo() {
    assertEquals(null to null,advertisedDefaults(null))
    assertEquals(false to false,advertisedDefaults(emptyList()))
    // Fictional documentation-only network; report cannot include any route values.
    assertEquals(false to false,advertisedDefaults(listOf("192.0.2.0/24","2001:db8::/64")))
    assertEquals(true to false,advertisedDefaults(listOf("0.0.0.0/0","192.0.2.0/24")))
    assertEquals(false to true,advertisedDefaults(listOf("::/0")))
    assertEquals(true to true,advertisedDefaults(listOf("0.0.0.0/0","::/0")))
  }

  @Test fun stableCoreOnlyKeepsUnchangedCallbackAndNewPreferenceEvidence() {
    val before = CoreDiagnostic(activeExitConfigured=false,
        lastTunActiveCallback=true,rememberedExitConfigured=true,
        advertisedV4Default=true,advertisedV6Default=false)
    val after = before.copy(lastTunActiveCallback=false,rememberedExitConfigured=false,
        advertisedV4Default=false)
    val stable = stableCore(before,after)
    assertNull(stable.lastTunActiveCallback)
    assertNull(stable.rememberedExitConfigured)
    assertNull(stable.advertisedV4Default)
    assertEquals(false,stable.advertisedV6Default)
    assertEquals(before,stableCore(before,before))
  }

  @Test fun lastObservedTunFalseIsDifferentFromUnobservedAndDoesNotDetermineVpnVisibility() {
    val observed = NetworkDiagnostic(
        CoreDiagnostic(lastTunActiveCallback=true),
        AndroidDiagnostic(false,VpnEvidence.NoVpnVisible))
    assertTrue(observed.redactedReport().contains("last_app_tun_active_callback=yes"))
    assertTrue(observed.redactedReport().contains("vpn_evidence=NoVpnVisible"))
    assertTrue(observed.redactedReport().contains("vpn_dns_server_count=unknown"))
    val confirmedFalse = observed.copy(core=CoreDiagnostic(lastTunActiveCallback=false))
    assertTrue(confirmedFalse.redactedReport().contains("last_app_tun_active_callback=no"))
    assertTrue(observed.copy(core=CoreDiagnostic()).redactedReport().contains("last_app_tun_active_callback=unknown"))
  }
}
