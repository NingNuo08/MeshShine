package com.tailscale.ipn.ui.dashboard.diagnostics

import android.net.VpnService
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.viewModel.IpnViewModel.NodeState
import kotlinx.coroutines.launch

/** The same bounded, scrollable local preview is used by the real settings dialog and fixtures. */
@Composable
internal fun NetworkDiagnosticDialog(onClose: () -> Unit, content: @Composable () -> Unit) {
  AlertDialog(
      onDismissRequest = onClose,
      text = content,
      confirmButton = {
        TextButton(onClick = onClose) { Text(stringResource(R.string.mesh_link_close)) }
      },
  )
}

/** No automatic read when opened. One explicit refresh uses existing system snapshots only.
 * Non-saveable in-memory report is dropped when this component leaves composition. */
@Composable
internal fun NetworkDiagnosticsPanel(
    displayedExit: () -> NodeState?,
    modifier: Modifier = Modifier,
    existingService: () -> VpnService? = { null },
    tunCallback: () -> Boolean? = { null },
) {
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current
  val displayReader = rememberUpdatedState(displayedExit)
  val serviceReader = rememberUpdatedState(existingService)
  val tunReader = rememberUpdatedState(tunCallback)
  val inspection = LocalInspectionMode.current
  var snapshot by remember { mutableStateOf<NetworkDiagnostic?>(null) }
  var reading by remember { mutableStateOf(false) }
  var copied by remember { mutableStateOf(false) }
  NetworkDiagnosticContent(snapshot, reading, copied,
      refresh = {
        if (!reading && !inspection) {
          reading = true
          copied = false
          // Remove the old sample until a fresh one is available (never label stale data current).
          snapshot = null
          scope.launch {
            try {
              val liveService = runCatching { serviceReader.value() }.getOrNull()
              snapshot = collectNetworkDiagnostic(context.applicationContext, displayReader.value, liveService, tunReader.value)
            } finally { reading = false }
          }
        }
      },
      copy = {
        snapshot?.let {
          try {
            clipboard.setText(AnnotatedString(it.redactedReport()))
            copied = true
          } catch (_: RuntimeException) { copied = false }
        }
      }, modifier = modifier)
}

@Composable
internal fun NetworkDiagnosticContent(
    snapshot: NetworkDiagnostic?,
    reading: Boolean,
    copied: Boolean,
    refresh: () -> Unit,
    copy: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val c = MaterialTheme.colorScheme
  Column(modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.net_diag_title), color = c.onSurface, style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.net_diag_readonly), color = c.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = refresh, enabled = !reading) {
      Text(stringResource(if (reading) R.string.net_diag_reading else R.string.net_diag_refresh), color = c.secondary)
    }
    if (snapshot == null) {
      if (!reading) Text(stringResource(R.string.net_diag_empty), color = c.onSurfaceVariant,
          style = MaterialTheme.typography.bodyMedium)
      return@Column
    }
    val os = snapshot.android.ownedOnly()
    val link = os.link
    Text(stringResource(R.string.net_diag_core_heading), color = c.onSurface, style = MaterialTheme.typography.titleSmall)
    DiagnosticRow(R.string.net_diag_corp_dns, bitText(snapshot.core.corpDns))
    DiagnosticRow(R.string.net_diag_exit_configured, bitText(snapshot.core.activeExitConfigured))
    DiagnosticRow(R.string.net_diag_selected_exit, bitText(snapshot.core.rememberedExitConfigured))
    DiagnosticRow(R.string.net_diag_advertised_v4, bitText(snapshot.core.advertisedV4Default))
    DiagnosticRow(R.string.net_diag_advertised_v6, bitText(snapshot.core.advertisedV6Default))
    DiagnosticRow(R.string.net_diag_tun_callback, bitText(snapshot.core.lastTunActiveCallback))
    DiagnosticRow(R.string.net_diag_exit_mismatch, bitText(snapshot.core.exitDisplayMismatch))
    DiagnosticRow(R.string.net_diag_health, bitText(snapshot.core.healthWarningPresent))
    HorizontalDivider(color = c.outlineVariant)
    Text(stringResource(R.string.net_diag_android_heading), color = c.onSurface, style = MaterialTheme.typography.titleSmall)
    DiagnosticRow(R.string.net_diag_default_vpn, bitText(os.appDefaultUsesVpn))
    DiagnosticRow(R.string.net_diag_evidence, stringResource(os.evidence.resource()))
    val flags = os.underlyingFlags.sortedBy { it.ordinal }.map { stringResource(it.resource()) }
    DiagnosticRow(R.string.net_diag_underlying, flags.takeIf { it.isNotEmpty() }?.joinToString(" / ")
        ?: stringResource(R.string.net_diag_unknown))
    DiagnosticRow(R.string.net_diag_v4_route, bitText(link.v4Default))
    DiagnosticRow(R.string.net_diag_v6_route, bitText(link.v6Default))
    DiagnosticRow(R.string.net_diag_dns_count, link.dnsServerCount?.toString() ?: stringResource(R.string.net_diag_unknown))
    DiagnosticRow(R.string.net_diag_mtu, link.mtu?.let { stringResource(R.string.net_diag_bytes, it) }
        ?: stringResource(R.string.net_diag_unknown))
    DiagnosticRow(R.string.net_diag_private_dns, bitText(link.privateDnsActive))
    DiagnosticRow(R.string.net_diag_always_on, bitText(snapshot.policy.alwaysOn))
    DiagnosticRow(R.string.net_diag_lockdown, bitText(snapshot.policy.lockdown))
    Text(stringResource(R.string.net_diag_tun_limits), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.net_diag_limits), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = copy) {
      Text(stringResource(if (copied) R.string.net_diag_copied else R.string.net_diag_copy), color = c.secondary)
    }
  }
}

@Composable
private fun DiagnosticRow(label: Int, value: String) {
  // Weighted wrapping protects narrow phones and large system fonts; no ellipsis hides unknown.
  Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.Top) {
    Text(stringResource(label), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall)
    Text(value, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
  }
}

@Composable
private fun bitText(value: Boolean?): String = stringResource(when (value) {
  true -> R.string.net_diag_yes
  false -> R.string.net_diag_no
  null -> R.string.net_diag_unknown
})

private fun VpnEvidence.resource(): Int = when (this) {
  VpnEvidence.OwnedDefault -> R.string.net_diag_owned_default
  VpnEvidence.OwnedVisibleNotDefault -> R.string.net_diag_owned_nondefault
  VpnEvidence.VisibleUnverified -> R.string.net_diag_visible_unverified
  VpnEvidence.NoVpnVisible -> R.string.net_diag_no_visible
  VpnEvidence.Ambiguous -> R.string.net_diag_ambiguous
  VpnEvidence.Unknown -> R.string.net_diag_unknown
}

private fun VpnTransport.resource(): Int = when (this) {
  VpnTransport.Wifi -> R.string.net_diag_wifi
  VpnTransport.Cellular -> R.string.net_diag_cellular
  VpnTransport.Ethernet -> R.string.net_diag_ethernet
  VpnTransport.Bluetooth -> R.string.net_diag_bluetooth
  VpnTransport.Other -> R.string.net_diag_other_transport
}
