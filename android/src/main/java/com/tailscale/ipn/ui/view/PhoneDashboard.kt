package com.tailscale.ipn.ui.view

import android.content.res.Configuration
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.dashboard.*
import com.tailscale.ipn.ui.model.Tailcfg
import com.tailscale.ipn.ui.util.set
import com.tailscale.ipn.ui.viewModel.MainViewModel
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

private data class Event(val at:Long,val name:String,val text:String,val kind:MeshEventKind)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneDashboard(vm:MainViewModel, navigation:MainViewNavigation, masked:Boolean,
    header:@Composable ()->Unit, compactHeader:@Composable ()->Unit,
    alerts:@Composable ()->Unit, connectionPanel:@Composable ()->Unit,
    controls:@Composable (Boolean)->Unit) {
  val nm by vm.netmap.collectAsState()
  val groups by vm.peers.collectAsState()
  val expanded by vm.expandedMenuPeer.collectAsState()
  val self=nm?.SelfNode
  if (self == null) { Column { header(); alerts(); connectionPanel() }; return }
  key(self.StableID) {
    val c=MaterialTheme.colorScheme
    val owner=LocalLifecycleOwner.current
    val clipboard=LocalClipboardManager.current
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var currentTab by rememberSaveable { mutableIntStateOf(0) }
    val tab=currentTab.coerceIn(0,3)
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(masked) {
      if (masked) { query = ""; filter = ""; vm.hidePeerDropdownMenu() }
    }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val nodes=remember(groups,self.StableID) {
      groups.flatMap { it.nodes }.distinctBy { it.StableID }.filter { it.StableID!=self.StableID }
    }
    val online=nodes.filter { it.Online==true }
    val current=rememberUpdatedState(online.map { it.StableID }.toSet())
    // Client.ping uses its existing IPv4-only discovery endpoint. Do not present unsupported
    // offline/IPv6-only rows as available probes or change how the core sends them.
    val probeIdentities = online.mapNotNull(::probeIdentity).associateBy { it.stableId }
    val probeTargets = online.filter { it.StableID in probeIdentities }
    val latestIdentities = rememberUpdatedState(probeIdentities)
    val sessions = remember { ProbeSessions() }
    val currentDeviceIcon = remember(context) {
      currentAndroidGlyph(
          context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
          context.packageManager.hasSystemFeature(PackageManager.FEATURE_PC),
      )
    }
    val maskedName=stringResource(R.string.dash_masked)
    val local=stringResource(R.string.dash_local)
    val onlineText=stringResource(R.string.zh_online)
    val offlineText=stringResource(R.string.offline)
    val numbers=remember(nodes) { nodes.map { it.StableID }.sorted().withIndex().associate { it.value to it.index+1 } }
    val label:(Tailcfg.Node)->String={ n ->
      if(!masked) n.displayName else if(n.StableID==self.StableID) local else "$maskedName ${numbers[n.StableID]}"
    }
    val events=remember { mutableStateListOf<Event>() }
    fun record(n:Tailcfg.Node,text:String,kind:MeshEventKind) {
      events.add(0,Event(System.currentTimeMillis(),n.displayName,text,kind))
      if(events.size>150) events.removeAt(events.lastIndex)
    }
    val history = remember { mutableStateMapOf<String,List<Double?>>() }
    val picker by com.tailscale.ipn.mdm.MDMSettings.exitNodesPicker.flow.collectAsState()
    val exits = online.filter { it.isExitNode && !it.isMullvadNode && it.primaryIPv4Address != null }
    var ranking by remember { mutableStateOf<List<Pair<String,String>>>(emptyList()) }
    val pings=remember { mutableStateMapOf<String,String>() }
    var busy by remember { mutableStateOf(false) }
    var probeJob by remember { mutableStateOf<Job?>(null) }
    // Reconnection, address/key change and removal invalidate old measurements.
    // SideEffect synchronizes the committed device snapshot before callbacks can publish.
    SideEffect {
      val changed = sessions.synchronize(probeIdentities)
      changed.forEach { id ->
        history.remove(id); pings.remove(id)
      }
      if (changed.isNotEmpty()) ranking = ranking.filterNot { it.first in changed }
    }
    DisposableEffect(owner) {
      val observer = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP) probeJob?.cancel()
      }
      owner.lifecycle.addObserver(observer)
      onDispose {
        owner.lifecycle.removeObserver(observer)
        probeJob?.cancel()
      }
    }
    var last by remember { mutableStateOf<Map<String,Boolean>>(emptyMap()) }
    LaunchedEffect(nodes.map { it.StableID to it.Online }) {
      val next=nodes.associate { it.StableID to (it.Online==true) }
      nodes.forEach { n ->
        if(last[n.StableID]!=next[n.StableID]) {
          record(n,if(n.Online==true) onlineText else offlineText,
              if(n.Online==true) MeshEventKind.Online else MeshEventKind.Offline)
        }
      }
      last=next
    }
    fun probe(targets:List<Tailcfg.Node>, rounds:Int = 1, rankExits:Boolean = false) {
      if (busy || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
      val tickets = targets.distinctBy { it.StableID }.mapNotNull { n ->
        probeIdentity(n)?.let(sessions::ticket)?.let { n to it }
      }
      if (tickets.isEmpty()) return
      busy=true
      probeJob=scope.launch {
        val completed = mutableListOf<Pair<String,Double?>>()
        fun accepts(ticket: ProbeTicket) =
            owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                sessions.accepts(ticket, latestIdentities.value)
        try {
          repeat(rounds) { round ->
            if (round > 0) delay(650L)
            tickets.chunked(3).forEach { batch ->
              if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
              coroutineScope {
                batch.forEach { (n, ticket) -> launch task@ {
                  if (!accepts(ticket)) return@task
                  val latency=measure(n)
                  val value=latency?.let(::msLabel) ?: context.getString(R.string.dash_failed)
                  if (isActive && accepts(ticket)) {
                    history[n.StableID] = trace(history[n.StableID].orEmpty(), latency)
                    pings[n.StableID]=value
                    completed.add(n.StableID to latency)
                    record(n,value,if(latency==null) MeshEventKind.Failure else MeshEventKind.Measurement)
                  }
                } }
              }
            }
          }
          if (rankExits && isActive && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            ranking = completed.filter { (id, _) -> tickets.any { (n, ticket) -> n.StableID == id && accepts(ticket) } }
                .sortedBy { it.second ?: Double.MAX_VALUE }.distinctBy { it.first }.take(3)
                .map { (id, latency) -> id to (latency?.let(::msLabel) ?: context.getString(R.string.dash_failed)) }
          }
        } finally { busy=false; probeJob=null }
      }
    }
    var counters by remember { mutableStateOf<Map<String,Counter>>(emptyMap()) }
    var rates by remember { mutableStateOf<Map<String,FlowRate>>(emptyMap()) }
    var ready by remember { mutableStateOf<Boolean?>(null) }
    var total by remember { mutableStateOf<FlowRate?>(null) }
    var signalFrames by remember { mutableStateOf<List<SignalFrame>>(emptyList()) }
    LaunchedEffect(owner) {
      owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        var prev:Pair<Long,Map<String,Counter>>?=null
        ready=null
        rates=emptyMap()
        counters=emptyMap()
        signalFrames=emptyList()
        while(isActive) {
          val snapshot=sample()
          val before=prev
          val next=snapshot?.second.orEmpty().filterKeys { it in current.value }
          counters=next
          rates=if (before!=null && snapshot!=null) {
            next.mapNotNull { (id,n) ->
              val old=before.second[id] ?: return@mapNotNull null
              val rate=delta(old,n,snapshot.first-before.first) ?: return@mapNotNull null
              total = (total ?: FlowRate(0,0)) + FlowRate(n.RxBytes-old.RxBytes,n.TxBytes-old.TxBytes)
              id to rate
            }.toMap()
          } else emptyMap()
          ready = when { snapshot == null -> false; rates.isEmpty() -> null; else -> true }
          signalFrames=appendSignalFrame(signalFrames, SignalFrame(snapshot?.first ?: SystemClock.elapsedRealtime(), rates))
          prev=snapshot?.first?.let { it to next }
          delay(1500L)
        }
      }
    }
    val selected=nodes.find { it.StableID==chosen && (tab==2 || it.Online==true) }
    val titles=listOf(R.string.dash_home,R.string.dash_devices,R.string.dash_map,R.string.dash_events)
    val lists=List(4) { rememberLazyListState() }
    fun switch(index:Int) {
      if(index==tab) scope.launch { lists[index].animateScrollToItem(0) }
      chosen=null
      currentTab=index
    }
    BackHandler(tab!=0 || chosen!=null) { if(chosen!=null) chosen=null else switch(0) }
    fun copy(n:Tailcfg.Node) {
      if(n.primaryIPv4Address!=null) vm.copyIPV4Address(n,clipboard) else vm.copyIPV6Address(n,clipboard)
    }
    val comparableRates = rates.filterKeys { it in current.value }
    val showRates = if (selected != null) comparableRates[selected.StableID]
        else comparableRateTotal(comparableRates.values)
    val compact=LocalConfiguration.current.orientation==Configuration.ORIENTATION_LANDSCAPE
    val showExitActions = !masked && exits.isNotEmpty() &&
        picker.value == com.tailscale.ipn.mdm.ShowHide.Show
    val signalPeers = online.map { SignalPeer(it.StableID, label(it)) }
    val latencyValues = online.mapNotNull { history[it.StableID]?.lastOrNull() }.filter { it.isFinite() && it >= 0.0 }
    val averageLatency = latencyValues.takeIf { it.isNotEmpty() }?.average()
    val hero: @Composable () -> Unit = {
      Column {
        header()
        alerts()
        MeshTrafficOverview(online.size + 1, nodes.size + 1, showRates, signalFrames, signalPeers,
            comparableRates.size to online.size, ready == false, averageLatency, latencyValues.size)
        connectionPanel()
      }
    }
    MeshDashboardLayout(tab, lists[tab], compact, hero, compactHeader, onSelect = ::switch) {
        val onlineLabel = context.getString(R.string.mesh_devices_online, online.size+1, nodes.size+1)
        if(tab!=0) item {
          val title = stringResource(titles[tab])
          if(tab==1) MeshDevicePageTop(
              title, onlineLabel, query, showSearch = !masked, showExit = showExitActions,
              busy = busy, canProbe = probeTargets.isNotEmpty(), onTitle = { switch(1) },
              onQuery = { query=it },
              onProbeExit = { probe(exits, rankExits = true) },
              onOpenExit = navigation.onNavigateToExitNodes,
              onProbeAll = { probe(probeTargets) },
          ) else MeshPageHeading(title, onlineLabel, onClick = { switch(1) }) {
            if(tab==3) MeshActionButton(stringResource(R.string.dash_clear),
                onClick = { events.clear() }, enabled = events.isNotEmpty())
          }
        }
        if(tab==0) {
          item { controls(masked) }
          item { MeshAddressRow(if(masked) "???.???.???.???" else self.primaryIPv4Address ?: self.primaryIPv6Address ?: "—", masked) { copy(self) } }
          item {
            MeshPageHeading(stringResource(R.string.dash_devices), onlineLabel, onClick = { switch(1) },
                compact = true) { MeshActionButton(stringResource(R.string.taildrop_all_devices) + " ›", { switch(1) }) }
          }
        }
        if(tab==2) {
          item {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp)) {
              Row(Modifier.padding(horizontal = MeshStyle.edge), verticalAlignment = Alignment.CenterVertically) {
                Text(selected?.let(label) ?: stringResource(R.string.dash_field), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                if(selected != null) MeshActionButton(stringResource(R.string.dash_all), { chosen = null })
              }
              Row(Modifier.padding(horizontal = MeshStyle.edge, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TrafficMetric(stringResource(R.string.mesh_download), "↓", showRates?.let { speed(it.down) }, c.tertiary, Modifier.weight(1f))
                TrafficMetric(stringResource(R.string.mesh_upload), "↑", showRates?.let { speed(it.up) }, c.secondary, Modifier.weight(1f))
              }
              if(nodes.isNotEmpty()) NodeField(nodes, comparableRates, true, selected?.StableID, label,
                  { chosen=it }, local, onlineText, offlineText, pings, counters)
              Text(stringResource(when {
                nodes.isEmpty()->R.string.dash_only
                ready==false->R.string.dash_unavailable
                selected != null && selected.Online != true -> R.string.offline
                showRates == null -> R.string.mesh_wait_comparable
                else->R.string.pulse_legend
              }), Modifier.padding(horizontal = MeshStyle.edge, vertical = 9.dp),
                  style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
              if (selected == null && comparableRates.isNotEmpty() && comparableRates.size < online.size) {
                Text(stringResource(R.string.mesh_sample_coverage, comparableRates.size, online.size),
                    Modifier.padding(horizontal = MeshStyle.edge), style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
              }
            }
          }
          if (selected?.Online == true && selected.primaryIPv4Address != null) item {
            LatencyPanel(history[selected.StableID].orEmpty(), busy) { probe(listOf(selected), 6) }
          } else if (selected == null && online.isNotEmpty()) item {
            Text(stringResource(R.string.pulse_select),Modifier.padding(horizontal=MeshStyle.edge),
                style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
          }
        }
        if(tab==3) {
          item {
            val sizeText: (android.content.Context, Long) -> String = android.text.format.Formatter::formatShortFileSize
            val totals = total
            MeshLogSummary(if (totals == null) stringResource(R.string.mesh_wait_comparable)
                else "↓ " + sizeText(context,totals.down) + "     ↑ " + sizeText(context,totals.up))
            if(!masked) MeshSearchField(filter, { filter=it }, stringResource(R.string.search))
          }
          val shown=events.filter { it.name.contains(filter,true)||it.text.contains(filter,true) }
          if(shown.isEmpty()) item { MeshEmptyLog() }
          items(shown) { e -> MeshEventRow(SimpleDateFormat("HH:mm:ss",Locale.ROOT).format(Date(e.at)),
              if(masked) maskedName else e.name, e.text, e.kind) }
        } else {
          if(tab==2) item {
            Row(Modifier.fillMaxWidth().padding(horizontal=MeshStyle.edge),verticalAlignment=Alignment.CenterVertically) {
              Spacer(Modifier.weight(1f))
              MeshActionButton(stringResource(R.string.dash_probe),
                  { probe(probeTargets) }, enabled=!busy && probeTargets.isNotEmpty(), icon=R.drawable.sensors_24,
                  busyLabel=stringResource(R.string.dash_busy), busy=busy)
            }
          }
          val visible=when(tab) {
            0->online.take(3)
            2->nodes
            else->listOf(self)+nodes
          }.filter { n->tab!=1 || query.isBlank() || n.displayName.contains(query.trim(),true) ||
              n.Name.contains(query.trim(),true) || n.Addresses.orEmpty().any { it.contains(query.trim(),true) } }
          if(tab==1 && visible.isEmpty()) item {Text(stringResource(R.string.no_results),Modifier.padding(MeshStyle.edge))}
          items(visible,key={it.StableID}) { n ->
            val here=n.StableID==self.StableID
            val up=here || n.Online==true
            val data=counters[n.StableID]
            val path=when {
              !up || data?.Active!=true->null
              !data.CurAddr.isNullOrBlank()->stringResource(R.string.dash_direct)
              !data.PeerRelay.isNullOrBlank()->stringResource(R.string.dash_peer_relay)
              !data.Relay.isNullOrBlank()->"DERP · ${data.Relay.uppercase()}"
              else->null
            }
            val os=if(here) "Android" else n.Hostinfo.OS.orEmpty()
            val sub=listOfNotNull(if(masked)null else n.primaryIPv4Address ?: n.primaryIPv6Address,
                if(n.isExitNode) stringResource(R.string.exit_node) else null,path).joinToString(" · ")
            MeshDeviceRow(
                name=label(n), detail=sub, os=os,
                status=when {
                  here->local
                  !up->offlineText
                  n.StableID !in probeIdentities -> stringResource(R.string.mesh_probe_unsupported)
                  else->pings[n.StableID] ?: onlineText
                },
                online=up, selected=selected==n, rowEnabled=!masked,
                canProbe=!here && !busy && n.StableID in probeIdentities, canCopy=!masked && tab==1,
                deviceIcon=if(here) currentDeviceIcon else deviceGlyphId(os),
                probeAvailable=!here && n.StableID in probeIdentities,
                onOpen={navigation.onNavigateToPeerDetails(n)},
                onLongPress={vm.expandedMenuPeer.set(n)},
                onProbe={probe(listOf(n))}, onCopy={copy(n)},
                menu={if(!masked && expanded?.StableID==n.StableID) DeviceDropdownMenu(vm,n,nm)},
            )
          }
          // A completed, explicitly requested ranking is below the stable device list. Never
          // insert rows above the scrolling anchor or sort the live list by incoming replies.
          if(tab==1 && showExitActions && ranking.isNotEmpty()) item(key="mesh-exit-ranking") {
            val ranked = ranking.mapNotNull { (id, result) ->
              exits.firstOrNull { it.StableID == id }?.let { it to result }
            }
            if (ranked.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(MeshStyle.edge)) {
              Text(stringResource(R.string.mesh_exit_ranking), style=MaterialTheme.typography.labelLarge,
                  color=c.onSurfaceVariant)
              ranked.forEach { (n,result) -> Text(label(n) + "   " + result,
                  style=MaterialTheme.typography.bodyMedium) }
            }
          }
        }
    }
  }
}

@Composable
internal fun TrafficMetric(label: String, arrow: String, value: String?, color: Color, modifier: Modifier) {
  val c = MaterialTheme.colorScheme
  Column(modifier.padding(vertical = 8.dp)) {
    Text("$arrow $label", style = MaterialTheme.typography.labelMedium, color = color)
    Text(value ?: "—", style = MaterialTheme.typography.titleMedium,
        color = c.onSurface, fontWeight = FontWeight.Bold, maxLines = 2,
        overflow = TextOverflow.Ellipsis)
  }
}
