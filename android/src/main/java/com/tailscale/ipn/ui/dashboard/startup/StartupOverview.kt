package com.tailscale.ipn.ui.dashboard.startup

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.dashboard.BrandMark
import com.tailscale.ipn.ui.dashboard.MeshStyle
import com.tailscale.ipn.ui.view.AboutContent

internal fun StartupConnection.resource(): Int = when(this) {
  StartupConnection.Fetching -> R.string.mesh_startup_fetching
  StartupConnection.Starting -> R.string.starting
  StartupConnection.Connected -> R.string.connected
  StartupConnection.BackendRunning -> R.string.mesh_startup_backend_running
  StartupConnection.Disconnected -> R.string.not_connected
  StartupConnection.Stopping -> R.string.mesh_startup_fetching
}

/** A useful, local-only main surface even if no status ever arrives. No device count is invented,
 * and no connection or account action is offered before its actual state/policy is confirmed. */
@Composable
internal fun StartupOverview(
    connection: StartupConnection,
    onAbout: () -> Unit,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    scroll: Boolean = true,
    onStop: (() -> Unit)? = null,
) {
  val c = MaterialTheme.colorScheme
  val color = if(connection==StartupConnection.Connected)c.secondary else c.onSurfaceVariant
  Column(modifier.fillMaxWidth().then(if(scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
      .padding(horizontal=MeshStyle.edge,vertical=16.dp),
      verticalArrangement=Arrangement.spacedBy(16.dp)) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)) {
      BrandMark(Modifier.size(30.dp),framed=false)
      Text(stringResource(R.string.mesh_brand_name),style=MaterialTheme.typography.titleMedium,
          color=c.onSurfaceVariant,modifier=Modifier.weight(1f))
      if(onBack!=null) TextButton(onClick=onBack) { Text(stringResource(R.string.dash_home),color=c.onSurface) }
    }
    Text(stringResource(R.string.mesh_your_network),fontSize=27.sp,lineHeight=34.sp,
        fontWeight=FontWeight.SemiBold,color=c.onSurface)
    Text(stringResource(connection.resource()),style=MaterialTheme.typography.titleMedium,color=color)
    Text(stringResource(R.string.mesh_startup_pending_detail),style=MaterialTheme.typography.bodyMedium,
        color=c.onSurfaceVariant)
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
      Text(stringResource(R.string.mesh_online_devices),style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
      Text("— / —",fontSize=38.sp,fontWeight=FontWeight.Medium,color=c.onSurface)
      HorizontalDivider(color=c.outlineVariant)
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        for(label in listOf(R.string.mesh_download,R.string.mesh_upload)) {
          Column(Modifier.weight(1f)) {
            Text(stringResource(label),style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
            Text("—",style=MaterialTheme.typography.headlineSmall,color=c.onSurface)
          }
        }
      }
    }
    if(onStop!=null) OutlinedButton(onClick=onStop,modifier=Modifier.fillMaxWidth()) {
      Text(stringResource(R.string.disconnect),color=c.onSurface)
    }
    // Reuse existing local About content, not the account-dependent Settings or update checker.
    OutlinedButton(onClick=onAbout,modifier=Modifier.fillMaxWidth()) {
      Text(stringResource(R.string.about_view_header),color=c.onSurface)
    }
    if(onRetry!=null) TextButton(onClick=onRetry,modifier=Modifier.align(Alignment.CenterHorizontally)) {
      Text(stringResource(R.string.try_again),color=c.secondary)
    }
  }
}

/** Version/credits reuse, without mounting the release-check component. */
@Composable
internal fun StartupLocalAbout(onBack: () -> Unit) {
  AboutContent(backToSettings = onBack) {}
}
