package com.tailscale.ipn.ui.dashboard.diagnostics

/** Whitelisted projection only. No addresses, identifiers, names, JSON, or backend objects. */
internal enum class RemoteDisplay { RemoteSelected, NotRemoteSelected, Undetermined }
internal enum class VpnEvidence { OwnedDefault, OwnedVisibleNotDefault, VisibleUnverified, NoVpnVisible, Ambiguous, Unknown }
internal enum class VpnTransport { Wifi, Cellular, Ethernet, Bluetooth, Other }

internal data class CoreDiagnostic(
    val corpDns: Boolean? = null,
    val activeExitConfigured: Boolean? = null,
    val displayedSelection: RemoteDisplay = RemoteDisplay.Undetermined,
    val healthWarningPresent: Boolean? = null,
    // Observed callback in this process, not independent detection of a live tunnel.
    val lastTunActiveCallback: Boolean? = null,
    val rememberedExitConfigured: Boolean? = null,
    val advertisedV4Default: Boolean? = null,
    val advertisedV6Default: Boolean? = null,
) {
  val exitDisplayMismatch: Boolean? get() = activeExitConfigured?.let { active ->
    when (displayedSelection) {
      RemoteDisplay.RemoteSelected -> !active
      RemoteDisplay.NotRemoteSelected -> active
      RemoteDisplay.Undetermined -> null
    }
  }
}

/** Core read crosses the OS snapshot boundary. Changing fields are not combined into a claim. */
internal fun stableCore(before: CoreDiagnostic, after: CoreDiagnostic): CoreDiagnostic = CoreDiagnostic(
    corpDns = before.corpDns.takeIf { it == after.corpDns },
    activeExitConfigured = before.activeExitConfigured.takeIf { it == after.activeExitConfigured },
    displayedSelection = before.displayedSelection.takeIf { it == after.displayedSelection &&
        before.activeExitConfigured == after.activeExitConfigured } ?: RemoteDisplay.Undetermined,
    healthWarningPresent = before.healthWarningPresent.takeIf { it == after.healthWarningPresent },
    lastTunActiveCallback = before.lastTunActiveCallback.takeIf { it == after.lastTunActiveCallback },
    rememberedExitConfigured = before.rememberedExitConfigured.takeIf { it == after.rememberedExitConfigured },
    advertisedV4Default = before.advertisedV4Default.takeIf { it == after.advertisedV4Default },
    advertisedV6Default = before.advertisedV6Default.takeIf { it == after.advertisedV6Default },
)

/** Compare only the same canonical /0 constants used by upstream AdvertisedRoutesHelper.
 * A missing list is unknown, not an assertion that neither family is advertised. */
internal fun advertisedDefaults(routes: List<String>?): Pair<Boolean?,Boolean?> =
    routes?.contains("0.0.0.0/0") to routes?.contains("::/0")

internal data class VpnCandidate(
    val appDefault: Boolean,
    val vpnTransport: Boolean?,
    val ownVpn: Boolean?,
)

internal data class VpnChoice(val evidence: VpnEvidence, val ownedIndex: Int? = null)

/** Selection is based on successful owner check, never a physical/default network guess.
 * The indices are temporary list positions, not system network IDs. */
internal fun selectOwnedVpn(candidates: List<VpnCandidate>, enumerationComplete: Boolean): VpnChoice {
  val own = candidates.indices.filter {
    candidates[it].vpnTransport == true && candidates[it].ownVpn == true
  }
  val defaultOwn = own.filter { candidates[it].appDefault }
  if (defaultOwn.size == 1) return VpnChoice(VpnEvidence.OwnedDefault, defaultOwn.single())
  if (defaultOwn.size > 1 || own.size > 1) return VpnChoice(VpnEvidence.Ambiguous)
  if (own.size == 1) {
    // Another candidate whose VPN capabilities could not be read means ownership may be ambiguous.
    if (!enumerationComplete || candidates.any { it.vpnTransport == null }) return VpnChoice(VpnEvidence.Unknown)
    if (candidates.indices.any { it != own.single() && candidates[it].vpnTransport == true && candidates[it].ownVpn == null })
      return VpnChoice(VpnEvidence.Ambiguous)
    return VpnChoice(VpnEvidence.OwnedVisibleNotDefault, own.single())
  }
  if (candidates.any { it.vpnTransport == true }) return VpnChoice(VpnEvidence.VisibleUnverified)
  if (!enumerationComplete || candidates.any { it.vpnTransport == null }) return VpnChoice(VpnEvidence.Unknown)
  return VpnChoice(VpnEvidence.NoVpnVisible)
}

internal data class VpnLinkDiagnostic(
    val v4Default: Boolean? = null,
    val v6Default: Boolean? = null,
    val dnsServerCount: Int? = null,
    val mtu: Int? = null,
    val privateDnsActive: Boolean? = null,
)

internal fun reportedMtu(value: Int?): Int? = value?.takeIf { it in 1..65535 }

internal data class VpnPolicyDiagnostic(val alwaysOn: Boolean? = null, val lockdown: Boolean? = null)

internal data class AndroidDiagnostic(
    val appDefaultUsesVpn: Boolean? = null,
    val evidence: VpnEvidence = VpnEvidence.Unknown,
    val underlyingFlags: Set<VpnTransport> = emptySet(),
    val link: VpnLinkDiagnostic = VpnLinkDiagnostic(),
) {
  val ownedConfirmed get() = evidence == VpnEvidence.OwnedDefault || evidence == VpnEvidence.OwnedVisibleNotDefault

  /** Reject accidental leakage/mislabeling if an unverified physical network is ever passed in. */
  fun ownedOnly(): AndroidDiagnostic =
      if (ownedConfirmed) copy(link = link.copy(mtu = reportedMtu(link.mtu),
          dnsServerCount = link.dnsServerCount?.takeIf { it >= 0 }))
      else copy(underlyingFlags = emptySet(), link = VpnLinkDiagnostic())
}

internal data class NetworkDiagnostic(
    val core: CoreDiagnostic = CoreDiagnostic(),
    val android: AndroidDiagnostic = AndroidDiagnostic(),
    val policy: VpnPolicyDiagnostic = VpnPolicyDiagnostic(),
) {
  /** Only fixed keys/enum values/booleans/counts can enter the manually copied report.
   * No generic object serialization, timestamp, arbitrary message or user identifier. */
  fun redactedReport(): String {
    val observed = android.ownedOnly()
    val link = observed.link
    fun bit(value: Boolean?) = when (value) { true -> "yes"; false -> "no"; null -> "unknown" }
    fun count(value: Int?) = value?.toString() ?: "unknown"
    val underlying = observed.underlyingFlags.sortedBy { it.ordinal }
        .joinToString(",") { it.name.lowercase(java.util.Locale.ROOT) }.ifEmpty { "unknown" }
    return listOf(
        "MeshShine network snapshot (readonly; no traffic verification)",
        "corp_dns_preference=${bit(core.corpDns)}",
        "active_exit_configured=${bit(core.activeExitConfigured)}",
        "remembered_exit_id_set=${bit(core.rememberedExitConfigured)}",
        "advertised_ipv4_default_preference=${bit(core.advertisedV4Default)}",
        "advertised_ipv6_default_preference=${bit(core.advertisedV6Default)}",
        "last_app_tun_active_callback=${bit(core.lastTunActiveCallback)}",
        "exit_display_mismatch=${bit(core.exitDisplayMismatch)}",
        "app_default_uses_vpn=${bit(observed.appDefaultUsesVpn)}",
        "vpn_evidence=${observed.evidence.name}",
        "vpn_reported_underlying_transport_flags=$underlying",
        "vpn_ipv4_default_route=${bit(link.v4Default)}",
        "vpn_ipv6_default_route=${bit(link.v6Default)}",
        "vpn_dns_server_count=${count(link.dnsServerCount)}",
        "vpn_reported_mtu_bytes=${count(link.mtu)}",
        "vpn_private_dns_active=${bit(link.privateDnsActive)}",
        "service_always_on=${bit(policy.alwaysOn)}",
        "service_lockdown=${bit(policy.lockdown)}",
        "health_warning_present=${bit(core.healthWarningPresent)}",
    ).joinToString("\n")
  }
}
