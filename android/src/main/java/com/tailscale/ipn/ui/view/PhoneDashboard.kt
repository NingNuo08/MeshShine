package com.tailscale.ipn.ui.view

import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.model.Tailcfg
import com.tailscale.ipn.ui.util.set
import com.tailscale.ipn.ui.viewModel.MainViewModel
import kotlinx.coroutines.delay

private fun rate(bytes: Long, ms: Long): String {
  if (bytes < 0 || ms <= 0) return "—"
  val b = bytes * 1000.0 / ms
  return when {
    b >= 1048576 -> "%.1f MB/s".format(b / 1048576)
    b >= 1024 -> "%.1f KB/s".format(b / 1024)
    else -> "${b.toInt()} B/s"
  }
}

// Per-app counters include control traffic. Never count other apps' network use.
@Composable
private fun AppRates() {
  val owner = LocalLifecycleOwner.current
  var rates by remember { mutableStateOf("—" to "—") }
  LaunchedEffect(owner) {
    owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      val uid = Process.myUid()
      var rx = TrafficStats.getUidRxBytes(uid)
      var tx = TrafficStats.getUidTxBytes(uid)
      var last = SystemClock.elapsedRealtime()
      while (true) {
        delay(1500)
        val now = SystemClock.elapsedRealtime()
        val r = TrafficStats.getUidRxBytes(uid)
        val t = TrafficStats.getUidTxBytes(uid)
        rates = if (minOf(rx,tx,r,t) < 0) "—" to "—"
                else rate(r-rx,now-last) to rate(t-tx,now-last)
        rx = r
        tx = t
        last = now
      }
    }
  }
  Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Text("↓ ${rates.first}", color = MaterialTheme.colorScheme.tertiary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Text("↑ ${rates.second}", color = MaterialTheme.colorScheme.secondary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
  }
}

@Composable
private fun AddressPanel(node: Tailcfg.Node, vm: MainViewModel) {
  val clipboard = LocalClipboardManager.current
  val ip = node.primaryIPv4Address ?: node.primaryIPv6Address
  val ink = MaterialTheme.colorScheme.onSurface
  Box(Modifier.fillMaxWidth()) {
    Canvas(Modifier.matchParentSize()) {
      val step = 9.dp.toPx()
      for (i in 0..(size.width/step).toInt()) {
        for (j in 0..(size.height/step).toInt()) {
          val x = i*step
          val y = j*step
          val d = kotlin.math.hypot(size.width-x, size.height-y)
          val wave = ((1f+kotlin.math.cos(d/step*0.42f))*0.5f)
          drawCircle(ink.copy(alpha = (0.04f+0.18f*wave)*(x/size.width)),
              (0.7f + wave*0.85f).dp.toPx(), Offset(x,y))
        }
      }
    }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
      Text(node.displayName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Row(Modifier.heightIn(min=52.dp).clickable(enabled=ip!=null, onClickLabel=stringResource(R.string.copy_ip_address)) {
        if (node.primaryIPv4Address != null) vm.copyIPV4Address(node,clipboard)
        else vm.copyIPV6Address(node,clipboard)
      }, verticalAlignment=Alignment.CenterVertically) {
        Text(ip ?: "—", Modifier.weight(1f,fill=false), fontSize=if(node.primaryIPv4Address!=null) 33.sp else 18.sp,
            lineHeight=39.sp, fontWeight=FontWeight.Bold, letterSpacing=(-0.7).sp)
        Spacer(Modifier.width(10.dp))
        Icon(painterResource(R.drawable.clipboard),null,Modifier.size(19.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Spacer(Modifier.height(6.dp))
      AppRates()
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneDashboard(vm: MainViewModel, navigation: MainViewNavigation, controls: @Composable () -> Unit) {
  val nm by vm.netmap.collectAsState()
  val groups by vm.peers.collectAsState()
  val expanded by vm.expandedMenuPeer.collectAsState()
  var query by rememberSaveable { mutableStateOf("") }
  var searching by rememberSaveable { mutableStateOf(false) }
  val visible = remember(groups,query) {
    val s = query.trim()
    groups.mapNotNull { group ->
      val rows = group.nodes.filter {
        s.isEmpty() || it.displayName.contains(s,true) || it.Name.contains(s,true) ||
            it.Addresses.orEmpty().any { a -> a.contains(s,true) } || group.title.orEmpty().contains(s,true)
      }
      if (rows.isEmpty()) null else group.copy(nodes=rows)
    }
  }
  val colors = MaterialTheme.colorScheme
  val rows = visible.flatMap { it.nodes }
  LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(),contentPadding=PaddingValues(bottom=20.dp)) {
    item { nm?.SelfNode?.let { AddressPanel(it,vm) } }
    item { Column { controls() } }
    item {
      Row(Modifier.fillMaxWidth().padding(horizontal=18.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(stringResource(R.string.taildrop_all_devices),Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=20.sp)
        Text("${rows.count { it.connectedOrSelfNode(nm) }} / ${rows.size}",color=colors.secondary,fontWeight=FontWeight.Bold)
        IconButton(onClick={ searching = !searching; query = "" }) {
          Icon(if(searching) Icons.Outlined.Close else Icons.Outlined.Search,
              stringResource(if(searching) R.string.clear_search else R.string.search))
        }
      }
      if (searching) OutlinedTextField(value=query,onValueChange={query=it},singleLine=true,
          placeholder={Text(stringResource(R.string.search_ellipsis))},
          shape=RoundedCornerShape(16.dp), modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp))
    }
    if(rows.isEmpty()) item {
      Text(stringResource(if(query.isBlank()) R.string.zh_empty else R.string.no_results),
          Modifier.padding(20.dp),color=colors.onSurfaceVariant)
    }
    visible.forEach { group ->
      item { Text(group.sectionTitle(),Modifier.padding(start=20.dp,top=12.dp,bottom=6.dp),
          style=MaterialTheme.typography.labelLarge,color=colors.onSurfaceVariant) }
      items(group.nodes,key={"${group.id}/${it.StableID}"}) { peer ->
        val online = peer.connectedOrSelfNode(nm)
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp)
            .clip(RoundedCornerShape(17.dp)).background(colors.surface)
            .combinedClickable(onClick={ navigation.onNavigateToPeerDetails(peer) },
                onLongClick={ vm.expandedMenuPeer.set(peer) })
            .padding(horizontal=16.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically) {
          Icon(painterResource(if(peer.Hostinfo.OS.equals("android",true)) R.drawable.android else R.drawable.computer),
            peer.Hostinfo.OS,Modifier.size(26.dp),tint=colors.onSurfaceVariant)
          Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
            Text(peer.displayName,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(peer.primaryIPv4Address ?: peer.primaryIPv6Address ?: "—",color=colors.onSurfaceVariant,
                style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(expanded?.StableID==peer.StableID) DeviceDropdownMenu(vm,peer,nm)
          }
          Text(stringResource(if(online) R.string.zh_online else R.string.offline),
              style=MaterialTheme.typography.labelMedium,color=if(online) colors.secondary else colors.onSurfaceVariant)
        }
      }
    }
  }
}
