package com.tailscale.ipn.ui.dashboard.alerts

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.tailscale.ipn.R
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.ui.dashboard.DetailPrivacy
import com.tailscale.ipn.ui.dashboard.groups.visibleGroupNodes
import com.tailscale.ipn.ui.model.Ipn
import com.tailscale.ipn.ui.viewModel.MainViewModel

/** One Activity observer, using only the already published, policy-filtered roster. */
@Composable
internal fun rememberActivityDeviceAlerts(vm: MainViewModel): DeviceAlertsUi {
  val profile by vm.loggedInUser.collectAsState()
  val netmap by vm.netmap.collectAsState()
  val groups by vm.peers.collectAsState()
  val state by vm.ipnState.collectAsState()
  val configured by MDMSettings.configuredFlow.collectAsState()
  val ctx = LocalContext.current.applicationContext
  val prefs = remember(ctx) { ctx.getSharedPreferences("pulse", Context.MODE_PRIVATE) }
  var masked by remember(prefs) { mutableStateOf(DetailPrivacy.isHidden(ctx)) }
  DisposableEffect(prefs) {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, name ->
      if (name == "hide" || name == null) masked = DetailPrivacy.isHidden(ctx)
    }
    prefs.registerOnSharedPreferenceChangeListener(listener)
    masked = DetailPrivacy.isHidden(ctx)
    onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
  }
  val peers = remember(netmap, groups, configured) {
    if (configured) emptyList() else visibleGroupNodes(netmap, groups)
        .filter { it.StableID != netmap?.SelfNode?.StableID }
        .map { AlertPeer(it.StableID, it.Online, it.displayName) }
  }
  return rememberDeviceAlerts(profile?.ID, profile?.ControlURL, netmap,
      running = state == Ipn.State.Running,
      loggedOut = state == Ipn.State.NeedsLogin || state == Ipn.State.InUseOtherUser,
      peers = peers, allowed = !configured && !MDMSettings.isMDMConfigured, masked = masked)
}

@Composable
internal fun DeviceAlertDialog(ui: DeviceAlertsUi, onClose: () -> Unit) {
  AlertDialog(onDismissRequest = onClose,
      text = { DeviceAlertSettings(ui) },
      confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.mesh_link_close)) } })
}
