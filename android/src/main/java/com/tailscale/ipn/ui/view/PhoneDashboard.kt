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
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.ui.dashboard.*
import com.tailscale.ipn.ui.dashboard.groups.*
import com.tailscale.ipn.ui.model.Tailcfg
import com.tailscale.ipn.ui.util.set
import com.tailscale.ipn.ui.viewModel.MainViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun PhoneDashboard(vm:MainViewModel, navigation:MainViewNavigation, masked:Boolean, journal:JournalUi,
    header:@Composable ()->Unit, compactHeader:@Composable ()->Unit,
    verifiedMap:com.tailscale.ipn.ui.model.Netmap.NetworkMap,
    verifiedGroups:List<com.tailscale.ipn.ui.util.PeerSet>,
    verifiedProfile:com.tailscale.ipn.ui.model.IpnLocal.LoginProfile,
    alerts:@Composable ()->Unit, connectionPanel:@Composable ()->Unit,
    controls:@Composable (Boolean)->Unit) {
  val nm=verifiedMap
  val groups=verifiedGroups
  val expanded by vm.expandedMenuPeer.collectAsState()
  val self=nm.SelfNode
  key(journal,self.StableID,self.User,nm.Domain) {
    val c=MaterialTheme.colorScheme
    val owner=LocalLifecycleOwner.current
    val clipboard=LocalClipboardManager.current
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var currentTab by rememberSaveable { mutableIntStateOf(0) }
    val tab=currentTab.coerceIn(0,3)
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("") }
    val profile=verifiedProfile
    val managed by MDMSettings.configuredFlow.collectAsState()
    val collectTags = tab==1 && !masked && !managed && !MDMSettings.isMDMConfigured
    val latestCollectTags = rememberUpdatedState(collectTags)
    val tagSnapshots = remember { MutableStateFlow<StatusSample?>(null) }
    LaunchedEffect(collectTags) { if (!collectTags) tagSnapshots.value = null }
    val groupUi = rememberTagGroupUi(profile, nm, groups, query, masked, active = tab==1, tagSnapshots = tagSnapshots)
    LaunchedEffect(masked) {
      if (masked) { query = ""; filter = ""; vm.hidePeerDropdownMenu() }
    }
    var chosen by remember { mutableStateOf<String?>(null) }
    var menuAnchor by remember { mutableStateOf<String?>(null) }
    var logGroup by rememberSaveable { mutableStateOf(JournalGroup.All) }
    val nodes=remember(groups,nm,self.StableID) {
      // Intersect the MDM-filtered groups with this account's latest netmap. Never reuse a
      // stale group object (or expose peers hidden by the upstream directory).
      val actual = nm.Peers.orEmpty().associateBy { it.StableID }
      groups.flatMap { it.nodes }.mapNotNull { entry -> actual[entry.StableID]?.takeIf { it.Key==entry.Key } }
          .distinctBy { it.StableID }.filter { it.StableID != self.StableID && it.StableID.isNotBlank() }
    }
    val online=nodes.filter { it.Online==true }
    val current=rememberUpdatedState(online.map { it.StableID }.toSet())
    val sampling = remember { SamplingRoster() }
    val samplingPeers = online.associate { it.StableID to SamplingPeer(it.Key,it.primaryIPv4Address,it.primaryIPv6Address) }
    val prefs by vm.prefs.collectAsState()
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
    val unknownText=stringResource(R.string.role_unconfirmed_online)
    val readings=remember { mutableStateMapOf<String,TimedProbe>() }
    val history = remember { mutableStateMapOf<String,List<Double?>>() }
    val picker by com.tailscale.ipn.mdm.MDMSettings.exitNodesPicker.flow.collectAsState()
    val exits = online.filter { it.isExitNode && !it.isMullvadNode && it.primaryIPv4Address != null }
    var ranking by remember { mutableStateOf<List<Pair<String,String>>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var probeJob by remember { mutableStateOf<Job?>(null) }
    var counters by remember { mutableStateOf<Map<String,Counter>>(emptyMap()) }
    var rates by remember { mutableStateOf<Map<String,FlowRate>>(emptyMap()) }
    var foregroundBytes by remember { mutableStateOf<FlowRate?>(null) }
    var signalFrames by remember { mutableStateOf<List<SignalFrame>>(emptyList()) }
    var foreground by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    // Reconnection, address/key change and removal invalidate old measurements.
    // SideEffect synchronizes the committed device snapshot before callbacks can publish.
    SideEffect {
      val changed = sessions.synchronize(probeIdentities) + sampling.sync(samplingPeers)
      changed.forEach { id ->
        history.remove(id); readings.remove(id)
      }
      if (changed.isNotEmpty()) {
        counters = counters - changed; rates = rates - changed
        ranking = ranking.filterNot { it.first in changed }
        signalFrames = signalFrames.map { frame -> frame.copy(rates = frame.rates - changed) }
        journal.update { forget(changed) }
      }
    }
    DisposableEffect(owner) {
      val observer = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_START) foreground = true
        if (event == Lifecycle.Event.ON_STOP) {
          foreground = false; probeJob?.cancel(); readings.clear(); history.clear()
          ranking = emptyList(); counters = emptyMap(); rates = emptyMap(); signalFrames = emptyList()
          tagSnapshots.value = null
        }
      }
      owner.lifecycle.addObserver(observer)
      onDispose {
        owner.lifecycle.removeObserver(observer)
        tagSnapshots.value = null
        probeJob?.cancel()
      }
    }
    // Initial, unknown, post-resume and removed peers establish a baseline; they are not transitions.
    SideEffect {
      if (foreground && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) journal.update {
        peers(nodes.associate { it.StableID to it.Online })
        exitSelection(prefs != null, prefs?.activeExitNodeID)
      }
    }
    fun probe(targets:List<Tailcfg.Node>, rounds:Int = 1, rankExits:Boolean = false, batchRequest:Boolean = false) {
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
                  val reading = measureRoute(n)
                  val latency = reading?.ms
                  if (isActive && accepts(ticket)) {
                    history[n.StableID] = trace(history[n.StableID].orEmpty(), latency)
                    completed.add(n.StableID to latency)
                    readings[n.StableID] = TimedProbe(System.currentTimeMillis(),SystemClock.elapsedRealtime(),reading)
                    journal.update { probe(n.StableID,reading!=null,batchRequest || rankExits || rounds>1) }
                  }
                } }
              }
            }
          }
          if ((batchRequest || rankExits || rounds>1) && isActive && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            val acceptedIds = tickets.filter { accepts(it.second) }.map { it.first.StableID }.toSet()
            journal.update { batch(completed.filter { it.first in acceptedIds }.map { it.second!=null }) }
          }
          if (rankExits && isActive && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            ranking = completed.filter { (id, _) -> tickets.any { (n, ticket) -> n.StableID == id && accepts(ticket) } }
                .sortedBy { it.second ?: Double.MAX_VALUE }.distinctBy { it.first }.take(3)
                .map { (id, latency) -> id to (latency?.let(::msLabel) ?: context.getString(R.string.dash_failed)) }
          }
        } finally { busy=false; probeJob=null }
      }
    }
    var ready by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(owner) {
      owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        var prev:Pair<Long,Map<String,Counter>>?=null
        ready=null
        rates=emptyMap()
        counters=emptyMap()
        signalFrames=emptyList()
        var previousKeys = emptyMap<String,SamplingTicket>()
        while(isActive) {
          val requested = sampling.tickets
          val includeTags = latestCollectTags.value
          val sample = sample(includeTagMetadata = includeTags)
          tagSnapshots.value = sample?.takeIf { includeTags && latestCollectTags.value && it.tagStatus != null }
          val currentKeys = sampling.tickets
          // The netmap may have changed while the LocalAPI call was in flight.
          val keys = requested.filter { (id,key) -> currentKeys[id] == key }
          val seen = sample?.visible(self.StableID,keys.mapValues { it.value.peer.key })
          val before = prev
          val next = seen.orEmpty()
          val stamp = sample?.elapsed ?: SystemClock.elapsedRealtime()
          counters=next
          rates=if (before!=null && seen!=null) {
            next.mapNotNull { (id,n) ->
              if (keys[id] != previousKeys[id]) return@mapNotNull null
              val old=before.second[id] ?: return@mapNotNull null
              val elapsed = stamp-before.first
              val rate=delta(old,n,elapsed) ?: return@mapNotNull null
              transferred(old,n,elapsed)?.let { foregroundBytes=(foregroundBytes ?: FlowRate(0,0))+it }
              id to rate
            }.toMap()
          } else emptyMap()
          ready = when { seen == null -> false; rates.isEmpty() -> null; else -> true }
          journal.update { status(next.mapValues { statusPath(it.value) }) }
          signalFrames=appendSignalFrame(signalFrames,SignalFrame(stamp,rates))
          prev=if(seen!=null) stamp to next else null
          previousKeys=keys
          delay(1500L)
        }
      }
    }
    val selected=nodes.find { it.StableID==chosen }
    LaunchedEffect(chosen, selected?.StableID) { if (chosen!=null && selected==null) chosen=null }
    val titles=listOf(R.string.dash_home,R.string.dash_devices,R.string.dash_map,R.string.dash_events)
    val lists=List(4) { rememberLazyListState() }
    fun switch(index:Int) {
      if(index==tab) scope.launch { lists[index].animateScrollToItem(0) }
      chosen=null
      menuAnchor=null
      vm.hidePeerDropdownMenu()
      currentTab=index
    }
    BackHandler(tab!=0 || chosen!=null) { if(chosen!=null) chosen=null else switch(0) }
    fun copy(n:Tailcfg.Node) {
      if(n.primaryIPv4Address!=null) vm.copyIPV4Address(n,clipboard) else vm.copyIPV6Address(n,clipboard)
    }
    val comparableRates = rates.filterKeys { it in current.value }
    val showRates = comparableRateTotal(comparableRates.values)
    val compact=LocalConfiguration.current.orientation==Configuration.ORIENTATION_LANDSCAPE
    val showExitActions = !masked && exits.isNotEmpty() &&
        picker.value == com.tailscale.ipn.mdm.ShowHide.Show
    val signalPeers = online.map { SignalPeer(it.StableID, label(it)) }
    // Rows and the overview advertise only fresh observations; the sheet labels older timestamps.
    val elapsedNow = SystemClock.elapsedRealtime()
    val fresh = readings.filterValues { !it.old(elapsedNow) }
    val pings = fresh.mapValues { (_,timed) -> timed.reading?.ms?.let(::msLabel) ?: context.getString(R.string.dash_failed) }
    val latencyValues = online.mapNotNull { fresh[it.StableID]?.reading?.ms }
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
              onProbeAll = { probe(probeTargets, batchRequest=true) },
          ) else MeshPageHeading(title, if(tab==2) stringResource(R.string.role_topology_note)
              else stringResource(R.string.role_timeline), onClick = null) {
            if(tab==3) MeshActionButton(stringResource(R.string.dash_clear),
                onClick = { journal.update { clear() } }, enabled = journal.entries.isNotEmpty())
          }
        }
        if(tab==1) item(key="mesh-tag-controls") { TagGroupControls(groupUi) }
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
            if(nodes.isNotEmpty()) {
              NodeField(nodes, comparableRates, selected?.StableID, label, { chosen=it }, local, onlineText,
                  offlineText, unknownText, pings, counters)
              Text(stringResource(R.string.role_legend),Modifier.padding(horizontal=MeshStyle.edge,vertical=8.dp),
                  style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
            } else Text(stringResource(R.string.role_no_peers),Modifier.padding(MeshStyle.edge),color=c.onSurfaceVariant)
          }
        } else if(tab==3) {
          item {
            Text(stringResource(R.string.role_journal_hint),Modifier.padding(horizontal=MeshStyle.edge,vertical=6.dp),
                style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
            foregroundBytes?.let { bytes ->
              val rx=android.text.format.Formatter.formatShortFileSize(context,bytes.down)
              val tx=android.text.format.Formatter.formatShortFileSize(context,bytes.up)
              SessionUsage(rx,tx)
            }
            JournalFilters(logGroup) { logGroup=it }
            if(!masked) MeshSearchField(filter, { filter=it }, stringResource(R.string.search))
          }
          val byId = nodes.associateBy { it.StableID }
          val generic = context.getString(R.string.role_peer)
          val network = context.getString(R.string.role_network)
          fun eventName(e: JournalEntry): String = when {
            e.peerId == null -> network
            masked -> maskedName
            else -> byId[e.peerId]?.let(label) ?: generic
          }
          val shown=journal.entries.filter { it.matches(logGroup) && (masked || filter.isBlank() ||
              eventName(it).contains(filter,true) || it.message(context).contains(filter,true)) }
          if(shown.isEmpty()) item {
            if(journal.entries.isEmpty()) MeshEmptyLog() else Text(stringResource(R.string.role_no_matches),
                Modifier.padding(MeshStyle.edge),color=c.onSurfaceVariant)
          }
          items(shown,key={it.serial}) { e -> MeshEventRow(eventTime(e.at),eventName(e),e.message(context),e.tone()) }
        } else {
          val deviceRow: @Composable (Tailcfg.Node,String)->Unit = { n, anchor ->
            val here=n.StableID==self.StableID
            val up=here || n.Online==true
            val data=counters[n.StableID]
            val path = statusPath(data).takeIf { up && it!=ObservedPath.Unknown }?.let { stringResource(it.resource()) }
            val os=if(here) "Android" else n.Hostinfo.OS.orEmpty()
            val sub=listOfNotNull(if(masked)null else n.primaryIPv4Address ?: n.primaryIPv6Address,
                if(n.isExitNode) stringResource(R.string.exit_node) else null,path).joinToString(" · ")
            MeshDeviceRow(
                name=label(n), detail=sub, os=os,
                status=when {
                  here->local
                  !up->if(n.Online==null) unknownText else offlineText
                  n.StableID !in probeIdentities -> stringResource(R.string.mesh_probe_unsupported)
                  else->pings[n.StableID] ?: onlineText
                },
                online=up, selected=selected==n, rowEnabled=!masked,
                canProbe=!here && !busy && n.StableID in probeIdentities, canCopy=!masked && tab==1,
                deviceIcon=if(here) currentDeviceIcon else deviceGlyphId(os),
                probeAvailable=!here && n.StableID in probeIdentities,
                onOpen={if(here) navigation.onNavigateToPeerDetails(n) else chosen=n.StableID},
                onLongPress={menuAnchor=anchor;vm.expandedMenuPeer.set(n)},
                onProbe={probe(listOf(n))}, onCopy={copy(n)},
                menu={if(!masked && menuAnchor==anchor && expanded?.StableID==n.StableID && expanded?.Key==n.Key)
                  DeviceDropdownMenu(vm,n,nm,scopedFavoritesOnly=true,
                      scopedFavorite=n.StableID in groupUi.favoriteIds,
                      onScopedToggle=if(tab==1 && groupUi.canFavorite && !here) {{groupUi.toggleFavorite(n)}} else null)},
            )
          }
          if (tab==1) tagGroupedRows(groupUi, deviceRow)
          else items(online.take(3),key={it.StableID}) { deviceRow(it,"home:"+it.StableID) }
          // A completed, explicitly requested ranking is below the stable device list. Never
          // insert rows above the scrolling anchor or sort the live list by incoming replies.
          if(tab==1 && showExitActions && ranking.isNotEmpty()) item(key="mesh-exit-ranking") {
            val ranked = ranking.mapNotNull { (id, result) ->
              exits.firstOrNull { it.StableID == id && id in fresh }?.let { it to result }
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
    // Both entry points use the same selected node and one presentation component.
    selected?.let { n ->
      ModalBottomSheet(onDismissRequest={chosen=null},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
          containerColor=c.surfaceContainerLow) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
          PeerLinkBody(n.StableID,label(n),when(n.Online) { true->onlineText; false->offlineText; null->unknownText },
              statusPath(counters[n.StableID]),readings[n.StableID],SystemClock.elapsedRealtime(),
              signalFrames,ready==false,history[n.StableID].orEmpty(),n.StableID in probeIdentities,busy,
              { probe(listOf(n),6) },if(masked) null else { { chosen=null; navigation.onNavigateToPeerDetails(n) } })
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
