package com.tailscale.ipn.ui.dashboard

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tailscale.ipn.ui.model.Ipn
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tailscale.ipn.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class JournalUi {
  private val session = SessionJournal()
  var entries by mutableStateOf(emptyList<JournalEntry>())
    private set
  fun update(action: SessionJournal.() -> Unit) {
    session.action()
    entries = session.entries
  }
}

/** Lives above MainView's running-only branch, so a real stop/start can still be recorded.
 * The profile key changes the whole journal synchronously, including the visible list. */
@Composable
internal fun rememberPageJournal(profile: String?, server: String?, netmap: com.tailscale.ipn.ui.model.Netmap.NetworkMap?,
    state: Ipn.State): JournalUi {
  val binding = remember(profile, server) { RosterBinding(::JournalUi) }
  val ui = binding.bind(netmap?.let { RosterOwner(it.SelfNode.StableID,it.SelfNode.User,it.Domain) })
  val owner = LocalLifecycleOwner.current
  val latest = rememberUpdatedState(state)
  DisposableEffect(ui, owner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_STOP) ui.update { breakContinuity() }
      if (event == Lifecycle.Event.ON_START) ui.update { connection(latest.value.terminalConnection()) }
    }
    owner.lifecycle.addObserver(observer)
    onDispose { owner.lifecycle.removeObserver(observer); ui.update { breakContinuity() } }
  }
  SideEffect {
    if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
      ui.update { connection(state.terminalConnection()) }
    }
  }
  return ui
}

private fun Ipn.State.terminalConnection(): Boolean? = when (this) {
  Ipn.State.Running -> true
  Ipn.State.Stopped -> false
  else -> null
}

internal fun ObservedPath.resource(): Int = when (this) {
  ObservedPath.Direct -> R.string.dash_direct
  ObservedPath.PeerRelay -> R.string.dash_peer_relay
  ObservedPath.Derp -> R.string.role_derp
  ObservedPath.Unknown -> R.string.role_unknown
}

internal fun JournalEntry.message(context: Context): String = when (change) {
  Change.Connected -> context.getString(R.string.role_status_connected)
  Change.Disconnected -> context.getString(R.string.role_status_disconnected)
  Change.ExitChanged -> context.getString(if (peerId != null) R.string.role_exit_changed else R.string.role_exit_cleared)
  Change.Online -> context.getString(R.string.zh_online)
  Change.Offline -> context.getString(R.string.offline)
  Change.PathChanged -> context.getString(R.string.role_path_changed, context.getString((path ?: ObservedPath.Unknown).resource()))
  Change.Failed -> context.getString(R.string.role_failed)
  Change.Recovered -> context.getString(R.string.role_recovered)
  Change.Batch -> context.getString(R.string.role_batch, answered, attempted)
}

internal fun JournalEntry.tone(): MeshEventKind = when(change) {
  Change.Failed -> MeshEventKind.Failure
  Change.Offline, Change.Disconnected -> MeshEventKind.Offline
  Change.Connected, Change.Online, Change.Recovered -> MeshEventKind.Online
  else -> MeshEventKind.Measurement
}

@Composable
internal fun SessionUsage(received: String, sent: String) {
  Text(stringResource(R.string.dash_total) + "   ↓ " + received + "   ↑ " + sent,
      Modifier.padding(horizontal=MeshStyle.edge,vertical=4.dp),style=MaterialTheme.typography.labelSmall,
      color=MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun JournalFilters(group: JournalGroup, select: (JournalGroup) -> Unit) {
  val c = MaterialTheme.colorScheme
  val labels = listOf(R.string.role_all, R.string.role_network, R.string.role_devices, R.string.role_checks)
  Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=MeshStyle.edge),
      horizontalArrangement=Arrangement.spacedBy(8.dp)) {
    JournalGroup.entries.forEachIndexed { index, item ->
      FilterChip(selected=group==item, onClick={select(item)}, label={Text(stringResource(labels[index]))},
          colors=FilterChipDefaults.filterChipColors(containerColor=c.surfaceContainerLow,
              labelColor=c.onSurfaceVariant,selectedContainerColor=c.surfaceContainerHigh,
              selectedLabelColor=c.secondary))
    }
  }
}

internal fun eventTime(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))

/** One read-only sheet for either a graph peer or a list row. Nothing starts probing on open. */
@Composable
internal fun PeerLinkBody(
    id: String, name: String, status: String, statusPath: ObservedPath, probe: TimedProbe?,
    elapsedNow: Long, frames: List<SignalFrame>, unavailable: Boolean, samples: List<Double?>,
    canProbe: Boolean, busy: Boolean, runSeries: () -> Unit, openDetails: (() -> Unit)?,
) {
  val c = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(10.dp)) {
    Column(Modifier.fillMaxWidth().padding(horizontal=MeshStyle.edge)) {
      Text(name, style=MaterialTheme.typography.headlineSmall, fontWeight=FontWeight.SemiBold, color=c.onSurface)
      Text(status, color=c.onSurfaceVariant, style=MaterialTheme.typography.bodySmall)
      Spacer(Modifier.height(12.dp))
      PeerMetric(stringResource(R.string.role_status_path), stringResource(statusPath.resource()))
      val last = probe?.let {
        val value = it.reading?.ms?.let(::msLabel) ?: stringResource(R.string.dash_failed)
        val age = if (it.old(elapsedNow)) " · " + stringResource(R.string.role_old_ping) else ""
        value + " · " + eventTime(it.wallMs) + age
      } ?: stringResource(R.string.role_unmeasured)
      PeerMetric(stringResource(R.string.role_last_ping), last)
      if(probe?.reading != null) PeerMetric(stringResource(R.string.role_ping_path),
          stringResource(probe.reading.path.resource()))
      HorizontalDivider(Modifier.padding(vertical=12.dp),color=c.outlineVariant)
      Text(stringResource(R.string.role_link_history), style=MaterialTheme.typography.labelLarge, color=c.onSurface)
      val latest = frames.lastOrNull()?.rates?.get(id)
      val receive = formatRateParts(latest?.down)
      val send = formatRateParts(latest?.up)
      PeerMetric(stringResource(R.string.mesh_download), listOf(receive.number,receive.unit).filter { it.isNotBlank() }.joinToString(" "))
      PeerMetric(stringResource(R.string.mesh_upload), listOf(send.number,send.unit).filter { it.isNotBlank() }.joinToString(" "))
      val lane = remember(id,name) { listOf(SignalPeer(id,name)) }
      // Use the dashboard's existing timestamped frame stream. No extra LocalAPI calls.
      val linkFrames = remember(frames,id) { frames.map { frame ->
        SignalFrame(frame.elapsedMs,frame.rates[id]?.let { mapOf(id to it) }.orEmpty())
      } }
      SignalField(linkFrames, lane, unavailable)
    }
    if(canProbe) LatencyPanel(samples,busy,runSeries)
    if(openDetails != null) Box(Modifier.padding(horizontal=MeshStyle.edge)) {
      MeshActionButton(stringResource(R.string.role_device_details),openDetails)
    }
    Spacer(Modifier.height(12.dp))
  }
}

@Composable
private fun PeerMetric(label: String, value: String) {
  Row(Modifier.fillMaxWidth().padding(vertical=4.dp), verticalAlignment=Alignment.Top,
      horizontalArrangement=Arrangement.spacedBy(8.dp)) {
    Text(label, Modifier.weight(1f), style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, Modifier.weight(1f), style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurface)
  }
}
