package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import com.tailscale.ipn.ui.view.TrafficMetric
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.theme.AppTheme
import com.tailscale.ipn.ui.view.MeshExitCard
import com.tailscale.ipn.ui.viewModel.IpnViewModel.NodeState

// No AppViewModel, local API, credentials or tunnel is initialized by these fixtures.
// Names, addresses, measurements and events are deterministic fictional data.
private data class SampleDevice(
    val name: String,
    val detail: String,
    val os: String,
    val status: String,
    val online: Boolean = true,
)

private val sampleDevices = listOf(
    SampleDevice("Demo Phone", "100.64.12.10", " Android ", "本机"),
    SampleDevice("Studio NAS", "100.64.12.11 · 直连", "linux", "12 ms"),
    SampleDevice("Cloud Lab", "100.64.12.12 · 出口节点 · 直连", "linux", "35 ms"),
    SampleDevice("Workstation With Long Name", "100.64.12.13 · DERP", "windows", "在线"),
    SampleDevice("Demo Laptop", "100.64.12.14", "darwin", "离线", false),
    SampleDevice("Archive Node", "100.64.12.15", "", "在线"),
)

@Composable
private fun FixtureFullHeader() {
  MeshConnectionHeader(
      tailnet = "demo-lab-account.example",
      stateLabel = stringResource(R.string.connected),
      running = true, warning = null, checked = true, enabled = true, masked = false,
      onToggle = {}, onMask = {}, onSettings = {}, onHealth = {},
  )
}

@Composable
private fun FixtureCompactHeader() {
  MeshCompactConnectionHeader(
      stateLabel = stringResource(R.string.connected),
      warning = null, checked = true, enabled = true, masked = false,
      onToggle = {}, onMask = {}, onSettings = {}, onHealth = {},
  )
}

@Composable
private fun FixtureDevices(dark: Boolean, compact: Boolean = false, busy: Boolean = false, measured: Boolean = false) {
  AppTheme(useDarkTheme = dark) {
    MeshDashboardLayout(
        tab = 1, listState = rememberLazyListState(), compactNav = compact,
        header = { FixtureFullHeader() }, compactHeader = { FixtureCompactHeader() }, onSelect = {},
    ) {
      item {
        MeshDevicePageTop(
            stringResource(R.string.dash_devices), stringResource(R.string.mesh_devices_online,5,6), "",
            showSearch = true, showExit = true, busy = busy, canProbe = true,
            onTitle = {}, onQuery = {}, onProbeExit = {}, onOpenExit = {}, onProbeAll = {},
        )
      }
      items(sampleDevices, key = { it.name }) { node ->
        MeshDeviceRow(
            node.name, node.detail.replace("直连", stringResource(R.string.dash_direct))
                .replace("出口节点", stringResource(R.string.exit_node)), node.os,
            when {
              node == sampleDevices.first() -> stringResource(R.string.dash_local)
              !node.online -> stringResource(R.string.offline)
              measured -> "923 ms"
              node.status == "在线" -> stringResource(R.string.zh_online)
              else -> node.status
            },
            online = node.online, selected = false, rowEnabled = true,
            canProbe = !busy && node.online && node != sampleDevices.first(), canCopy = true,
            probeAvailable = node.online && node != sampleDevices.first(),
            onOpen = {}, onLongPress = {}, onProbe = {}, onCopy = {},
        )
      }
    }
  }
}

@Composable
private fun FixtureLog(dark: Boolean, empty: Boolean = false) {
  AppTheme(useDarkTheme = dark) {
    MeshDashboardLayout(
        tab = 3, listState = rememberLazyListState(), compactNav = false,
        header = { FixtureFullHeader() }, compactHeader = { FixtureCompactHeader() }, onSelect = {},
    ) {
      item {
        MeshPageHeading(stringResource(R.string.dash_events), "5 / 6 台在线", {}) {
          MeshActionButton(stringResource(R.string.dash_clear), {}, enabled = !empty)
        }
        MeshLogSummary(if (empty) stringResource(R.string.mesh_wait_comparable) else "↓ 24 MB     ↑ 8 MB")
        MeshSearchField("", {}, stringResource(R.string.search))
      }
      if (empty) item { MeshEmptyLog() }
      else {
        item { MeshEventRow("19:10:00", "Studio NAS", stringResource(R.string.zh_online), MeshEventKind.Online) }
        item { MeshEventRow("19:09:12", "Demo Laptop", stringResource(R.string.offline), MeshEventKind.Offline) }
        item { MeshEventRow("19:08:26", "Cloud Lab", "35 ms", MeshEventKind.Measurement) }
        item { MeshEventRow("19:07:54", "Workstation", stringResource(R.string.dash_failed), MeshEventKind.Failure) }
        item { MeshEventRow("19:07:30", "Archive Node", stringResource(R.string.zh_online), MeshEventKind.Online) }
      }
    }
  }
}

@PreviewTest
@Preview(widthDp = 360, heightDp = 300, locale = "zh-rCN", fontScale = 1f, showBackground = true)
@Composable
fun ConnectionHeader360Dark() {
  AppTheme(useDarkTheme = true) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .verticalScroll(rememberScrollState())) { FixtureFullHeader(); MeshConnectionPanel(true,true,{}) }
  }
}

@PreviewTest
@Preview(widthDp = 320, heightDp = 440, locale = "zh-rCN", fontScale = 2f, showBackground = true)
@Composable
fun ConnectionHeader320LargeFont() {
  AppTheme(useDarkTheme = true) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .verticalScroll(rememberScrollState())) { FixtureFullHeader(); MeshConnectionPanel(true,true,{}) }
  }
}

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 1f, showBackground = true)
@Composable
fun DeviceList360Dark() { FixtureDevices(dark = true) }

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 1f, showBackground = true)
@Composable
fun DevicesProbing360Dark() { FixtureDevices(dark = true, busy = true) }

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 1f, showBackground = true)
@Composable
fun DevicesMeasured360Dark() { FixtureDevices(dark = true, measured = true) }

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 2f, showBackground = true)
@Composable
fun DevicesProbingLargeFont() { FixtureDevices(dark = true, busy = true) }

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 2f, showBackground = true)
@Composable
fun DevicesMeasuredLargeFont() { FixtureDevices(dark = true, measured = true) }

@PreviewTest
@Preview(widthDp = 320, heightDp = 780, locale = "en", fontScale = 1f, showBackground = true)
@Composable
fun DevicesIdle320English() { FixtureDevices(dark = false) }

@PreviewTest
@Preview(widthDp = 320, heightDp = 780, locale = "en", fontScale = 1f, showBackground = true)
@Composable
fun DevicesProbing320English() { FixtureDevices(dark = false, busy = true) }

@PreviewTest
@Preview(widthDp = 320, heightDp = 780, locale = "en", fontScale = 1f, showBackground = true)
@Composable
fun DevicesMeasured320English() { FixtureDevices(dark = false, measured = true) }

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 1f, showBackground = true)
@Composable
fun DeviceList360Light() { FixtureDevices(dark = false) }

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 2f, showBackground = true)
@Composable
fun DeviceList360LargeFont() { FixtureDevices(dark = true) }

@PreviewTest
@Preview(widthDp = 740, heightDp = 360, locale = "zh-rCN", fontScale = 1f, showBackground = true)
@Composable
fun DeviceListLandscape() { FixtureDevices(dark = true, compact = true) }

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 1f, showBackground = true)
@Composable
fun Events360Dark() { FixtureLog(dark = true) }

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 2f, showBackground = true)
@Composable
fun Events360LargeFont() { FixtureLog(dark = true) }

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 1f, showBackground = true)
@Composable
fun EventsEmptyLight() { FixtureLog(dark = false, empty = true) }

private val fixturePeers = listOf(
    SignalPeer("a", "Studio NAS"), SignalPeer("b", "Cloud Lab"), SignalPeer("c", "Workstation"),
    SignalPeer("d", "Demo Laptop"), SignalPeer("e", "Archive Node"),
)

/** These deterministic fixture measurements exercise real display semantics, never the APK's data. */
private fun fixtureFrames(active: Int, missing: Boolean): List<SignalFrame> = (0..39).map { index ->
  val count = if(active>3) 5 else 3
  val rates = if(missing) emptyMap() else fixturePeers.take(count).mapIndexedNotNull { slot, peer ->
    if(index in 10..11 && slot == 1) null // an actual missing sample must produce an empty slot
    else {
      val lit = slot < active && ((index + slot * 3) % (6 + slot) < 4 || index >= 37)
      val down = if(lit) (893428L + 173421L * ((index+slot)%8)) else 0L
      val up = if(lit && (index+slot)%3 != 0) 84173L * (slot+1) else 0L
      peer.id to FlowRate(down, up)
    }
  }.toMap()
  SignalFrame(8_000L + index * 1500L, rates)
}

@Composable
private fun FixtureHome(dark: Boolean, active: Int, missing: Boolean = false) {
  AppTheme(useDarkTheme=dark) {
    val frames=fixtureFrames(active,missing)
    val online=if(active>3)6 else 4
    val rates=frames.last().rates
    MeshDashboardLayout(tab=0,listState=rememberLazyListState(),compactNav=false,
        header={
          Column {
            FixtureFullHeader()
            MeshTrafficOverview(online,6,comparableRateTotal(rates.values),frames,fixturePeers.take(online-1),
                rates.size to (online-1),missing,if(missing)null else listOf(12.0,35.0).average(),if(missing)0 else 2)
            MeshConnectionPanel(true,true,{})
          }
        }, compactHeader={FixtureCompactHeader()},onSelect={}) {
      item { MeshExitCard(NodeState.ACTIVE_AND_RUNNING,"Cloud Lab",{}, "", {}) }
      item { MeshAddressRow("100.64.12.10", false, {}) }
      item { MeshPageHeading(stringResource(R.string.dash_devices), "$online / 6 台在线", {}, compact=true) { MeshActionButton("全部设备 ›",{}) } }
      items(sampleDevices.subList(1,4),key={it.name}) { node ->
        MeshDeviceRow(node.name,node.detail,node.os,node.status,true,false,true,true,false,{},{},{},{})
      }
    }
  }
}

@Composable
private fun FixtureTopology(dark: Boolean) {
  AppTheme(useDarkTheme=dark) {
    val peers=listOf(
      TopologyPeer("a","Studio NAS","linux",true,"12 ms",FlowRate(150_000,0),TopologyPath.Direct),
      TopologyPeer("b","Cloud Lab","linux",true,"35 ms",FlowRate(80_000,14_000),TopologyPath.Relay),
      TopologyPeer("c","Workstation","windows",true,"在线",FlowRate(0,0),TopologyPath.Unknown),
      TopologyPeer("d","Demo Laptop","windows",false,"离线",null,TopologyPath.Unknown),
      TopologyPeer("e","Archive Node","linux",false,"离线",null,TopologyPath.Unknown),
    )
    MeshDashboardLayout(2,rememberLazyListState(),false,{FixtureFullHeader()},{FixtureCompactHeader()},{}) {
      item { MeshPageHeading(stringResource(R.string.dash_map),"4 / 6 台在线",{}) }
      item {
        val c=MaterialTheme.colorScheme
        Column(Modifier.fillMaxWidth().padding(top=4.dp,bottom=6.dp)) {
          Row(Modifier.padding(horizontal=MeshStyle.edge),verticalAlignment=Alignment.CenterVertically) {
            Text("Studio NAS",Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,color=c.onSurfaceVariant)
            MeshActionButton(stringResource(R.string.dash_all),{})
          }
          Row(Modifier.padding(horizontal=MeshStyle.edge,vertical=9.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            TrafficMetric(stringResource(R.string.mesh_download),"↓",speed(150_000),c.tertiary,Modifier.weight(1f))
            TrafficMetric(stringResource(R.string.mesh_upload),"↑",speed(0),c.secondary,Modifier.weight(1f))
          }
          MeshTopologyField(peers,"a",{},stringResource(R.string.dash_local))
          Text(stringResource(R.string.pulse_legend),Modifier.padding(horizontal=MeshStyle.edge,vertical=9.dp),
              style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
        }
      }
      item { Row(Modifier.fillMaxWidth().padding(horizontal=MeshStyle.edge),verticalAlignment=Alignment.CenterVertically) {
        Spacer(Modifier.weight(1f)); MeshActionButton(stringResource(R.string.dash_probe),{},icon=R.drawable.sensors_24)
      } }
      items(peers,key={it.id}) { n -> MeshDeviceRow(n.label,"",n.os,n.status,n.online,n.id=="a",true,n.online,false,{},{},{},{}) }
    }
  }
}

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun HomeTwoActiveDark() { FixtureHome(true,2) }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun HomeOneActiveDark() { FixtureHome(true,1) }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun HomeIdleDark() { FixtureHome(true,0) }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun HomeManyActiveDark() { FixtureHome(true,5) }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun HomeMissingDark() { FixtureHome(true,0,true) }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun HomeTwoActiveLight() { FixtureHome(false,2) }
@PreviewTest
@Preview(widthDp=320,heightDp=780,locale="zh-rCN",fontScale=2f,showBackground=true)
@Composable fun HomeLargeFont() { FixtureHome(true,2) }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun TopologyDark() { FixtureTopology(true) }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun TopologyLight() { FixtureTopology(false) }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",fontScale=2f,showBackground=true)
@Composable fun TopologyLargeFont() { FixtureTopology(true) }

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun Events360Light() { FixtureLog(false) }

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable
fun HomeOnlyLocalDark() {
  AppTheme(useDarkTheme=true) {
    MeshDashboardLayout(0,rememberLazyListState(),false,{
      Column { FixtureFullHeader(); MeshTrafficOverview(1,1,null,emptyList(),emptyList(),null,false,null,0); MeshConnectionPanel(true,true,{}) }
    },{FixtureCompactHeader()},{}) { item { MeshAddressRow("100.64.12.10",false,{}) } }
  }
}

@Composable
private fun FixtureSettings(dark: Boolean) {
  AppTheme(useDarkTheme=dark) {
    com.tailscale.ipn.ui.view.SettingsScreen(
      state=com.tailscale.ipn.ui.view.SettingsUIState(null,false,null,false,true,false,true,true,false,false,false,"1.3.0"),
      nav=com.tailscale.ipn.ui.viewModel.SettingsNav({},{},{},{},{},{},{},{},{},{},{},{}),isTv=false,
      toggleIsClientRemoteLoggingEnabled={},showDisableLoggingDialog={},openAdmin={})
  }
}
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun SettingsDark() { FixtureSettings(true) }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun SettingsLight() { FixtureSettings(false) }

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",fontScale=2f,showBackground=true)
@Composable fun SettingsLargeFont() { FixtureSettings(true) }

@Composable
private fun FixtureExitPicker(dark:Boolean) {
  AppTheme(useDarkTheme=dark) {
    val list=listOf(
      com.tailscale.ipn.ui.model.ExitNode("a","Cloud Lab",kotlinx.coroutines.flow.MutableStateFlow(true),true),
      com.tailscale.ipn.ui.model.ExitNode("b","Studio NAS",kotlinx.coroutines.flow.MutableStateFlow(true),false),
      com.tailscale.ipn.ui.model.ExitNode("c","Archive Node",kotlinx.coroutines.flow.MutableStateFlow(false),false))
    com.tailscale.ipn.ui.view.ExitNodePickerScreen(
        com.tailscale.ipn.ui.view.ExitNodePickerUIState(null,null,true,false,true,0,emptyMap(),false,list,true,true),
        {},{},com.tailscale.ipn.ui.viewModel.ExitNodePickerNav({},{},{},{},{},{},{}),false)
  }
}
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun ExitPickerDark() { FixtureExitPicker(true) }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun ExitPickerLight() { FixtureExitPicker(false) }

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun AccountDark() {
  AppTheme(useDarkTheme=true) {
    fun account(id:String,name:String)=com.tailscale.ipn.ui.model.IpnLocal.LoginProfile(
        ID=id,Name=name,Key="fixture",UserProfile=com.tailscale.ipn.ui.model.Tailcfg.UserProfile(DisplayName=name,LoginName=name),
        NetworkProfile=com.tailscale.ipn.ui.model.Tailcfg.NetworkProfile(DomainName="demo.example"),LocalUserID=id,ControlURL=null)
    val user1=account("1","demo@example.test"); val user2=account("2","studio@example.test")
    com.tailscale.ipn.ui.view.UserSwitcherScreen(com.tailscale.ipn.ui.view.UserSwitcherUIState(false,null,listOf(user1,user2),user1,null),
        {},{},{},{},{},{},com.tailscale.ipn.ui.viewModel.UserSwitcherNav({},{},{},{}),false)
  }
}

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun AboutDark() { AppTheme(useDarkTheme=true) { com.tailscale.ipn.ui.view.AboutView({}) } }
@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun AboutLight() { AppTheme(useDarkTheme=false) { com.tailscale.ipn.ui.view.AboutView({}) } }

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun LoginDark() {
  AppTheme(useDarkTheme=true) {
    androidx.compose.material3.Scaffold(topBar={com.tailscale.ipn.ui.components.Header(R.string.add_account,onBack={},isTv=false)}) { padding ->
      com.tailscale.ipn.ui.view.LoginView(padding,com.tailscale.ipn.ui.view.LoginViewStrings(
          stringResource(R.string.custom_control_menu),stringResource(R.string.custom_control_menu_desc),
          stringResource(R.string.custom_control_url_title),stringResource(R.string.custom_control_placeholder)),{})
    }
  }
}

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun IntroDark() { AppTheme(useDarkTheme=true) { androidx.compose.material3.Surface { com.tailscale.ipn.ui.view.IntroView({}) } } }

// Future version and download states are fictional; no real check/download/permission prompt.
private val fixtureUpdate=ReleaseAsset("1.3.3",108117600L,"a".repeat(64))

@Composable
private fun FixtureUpdate(dark:Boolean,state:ClientUpdateState) {
  AppTheme(useDarkTheme=dark) {
    com.tailscale.ipn.ui.view.AboutContent({}) { ClientUpdates(state) }
  }
}

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",fontScale=1f,showBackground=true)
@Composable
fun UpdateAvailableDark() { FixtureUpdate(true,ClientUpdateState(asset=fixtureUpdate)) }

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",fontScale=1f,showBackground=true)
@Composable
fun UpdateDownloadingDark() {
  FixtureUpdate(true,ClientUpdateState(asset=fixtureUpdate,stage=UpdateStage.Downloading,bytes=42_000_000L))
}

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="zh-rCN",fontScale=1f,showBackground=true)
@Composable
fun UpdateVerifiedDark() {
  FixtureUpdate(true,ClientUpdateState(asset=fixtureUpdate,stage=UpdateStage.Ready,bytes=fixtureUpdate.size))
}

@PreviewTest
@Preview(widthDp=360,heightDp=780,locale="en",fontScale=1f,showBackground=true)
@Composable
fun UpdateInvalidLight() {
  FixtureUpdate(false,ClientUpdateState(asset=fixtureUpdate,error=UpdateFailureKind.Invalid))
}

@PreviewTest
@Preview(widthDp=320,heightDp=780,locale="zh-rCN",fontScale=2f,showBackground=true)
@Composable
fun UpdatePermissionLargeFont() {
  FixtureUpdate(true,ClientUpdateState(asset=fixtureUpdate,stage=UpdateStage.Ready,bytes=fixtureUpdate.size,
      message=R.string.mesh_update_allow_install))
}
