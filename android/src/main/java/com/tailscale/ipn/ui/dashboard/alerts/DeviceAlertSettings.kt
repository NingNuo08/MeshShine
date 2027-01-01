package com.tailscale.ipn.ui.dashboard.alerts

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.dashboard.MeshStyle

/** Independent bounded settings content; safe to place inside a dialog or a settings section.
 * The observer must remain hosted above navigation between settings/home. */
@Composable
internal fun DeviceAlertSettings(ui: DeviceAlertsUi, modifier: Modifier = Modifier) {
  val c = MaterialTheme.colorScheme
  val context = LocalContext.current
  val requestPermission: () -> Unit
  if (LocalInspectionMode.current) requestPermission = {}
  else {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ui.refresh() }
    requestPermission = { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
  }
  LazyColumn(modifier.fillMaxWidth().heightIn(max = 560.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
      contentPadding = PaddingValues(vertical = 4.dp)) {
    item("heading") {
      Text(stringResource(R.string.alert_title), color = c.onSurface,
          style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
      Text(stringResource(R.string.alert_scope_explanation), color = c.onSurfaceVariant,
          style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
    }
    if (!ui.available) {
      item("unavailable") {
        Text(stringResource(R.string.alert_unavailable), color = c.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
      }
    } else {
      item("preferences") {
        AlertToggle(stringResource(R.string.alert_enable), ui.enabled, true, ui.setEnabled)
        AlertToggle(stringResource(R.string.alert_system_notices), ui.systemNotices, ui.enabled) { enable ->
          ui.setSystemNotices(enable)
          // Android runtime permission is requested only from this explicit user action.
          if (enable && !ui.permitted && Build.VERSION.SDK_INT >= 33)
            requestPermission()
          ui.refresh()
        }
        if (ui.systemNotices && !ui.permitted) {
          Text(stringResource(R.string.alert_permission_missing), color = c.onSurfaceVariant,
              style = MaterialTheme.typography.bodySmall)
          TextButton(onClick = { AlertNotification.openSettings(context) }) {
            Text(stringResource(R.string.alert_open_system_settings), color = c.secondary)
          }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = c.outlineVariant)
        Text(stringResource(R.string.alert_watch_count, ui.watchedCount, ALERT_LIMIT),
            color = c.onSurface, style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.alert_watch_help), color = c.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
        if (ui.watchedCount > 0) TextButton(onClick = ui.clearWatches) {
          Text(stringResource(R.string.alert_clear_watches), color = c.onSurfaceVariant)
        }
      }
      if (ui.rows.isEmpty()) item("empty") {
        Text(stringResource(R.string.alert_no_devices), color = c.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
      }
      items(ui.rows, key = { "peer:" + it.key }) { peer ->
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(peer.label, color = c.onSurface, style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium)
            Text(stringResource(peer.online.statusResource()), color = c.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
            if (peer.watched && peer.lastChange != null)
              Text(stringResource(if (peer.lastChange) R.string.alert_last_online else R.string.alert_last_offline),
                  color = c.secondary, style = MaterialTheme.typography.labelSmall)
          }
          val label = stringResource(R.string.alert_watch_one, peer.label)
          Switch(checked = peer.watched, enabled = peer.watched || ui.watchedCount < ALERT_LIMIT,
              onCheckedChange = { ui.setWatched(peer.key, it) },
              modifier = Modifier.semantics { contentDescription = label })
        }
        HorizontalDivider(color = c.outlineVariant)
      }
    }
  }
}

@Composable
private fun AlertToggle(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth().heightIn(min = 52.dp),
      verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.bodyMedium)
    Switch(checked = checked, enabled = enabled, onCheckedChange = change,
        modifier = Modifier.semantics { contentDescription = label })
  }
}

private fun Boolean?.statusResource(): Int = when (this) {
  true -> R.string.zh_online
  false -> R.string.offline
  null -> R.string.role_unconfirmed_online
}

/** Optional lightweight dashboard entry, never a noisy toast stream. Names resolve only from the
 * currently visible, privacy-aware UI rows. No account/device details go into Android notices. */
@Composable
internal fun DeviceAlertBanner(ui: DeviceAlertsUi, onOpen: () -> Unit, modifier: Modifier = Modifier) {
  val latest = ui.recent.firstOrNull() ?: return
  if (!ui.available || !ui.enabled) return
  val c = MaterialTheme.colorScheme
  Surface(modifier.fillMaxWidth().clickable(onClick = onOpen), shape = MeshStyle.controlShape,
      color = c.surfaceContainerLow) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(stringResource(R.string.alert_title), color = c.onSurface,
          style = MaterialTheme.typography.titleSmall)
      Text(latest.label + " · " + stringResource(
          if (latest.lastChange == true) R.string.alert_last_online else R.string.alert_last_offline),
          color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
      Text(stringResource(R.string.alert_open_watched), color = c.secondary,
          style = MaterialTheme.typography.labelMedium)
    }
  }
}
