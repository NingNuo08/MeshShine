package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.tailscale.ipn.ui.dashboard.groups.*
import com.tailscale.ipn.ui.model.Tailcfg
import com.tailscale.ipn.ui.theme.AppTheme

@Composable private fun GroupFixture(dark: Boolean) {
  val self = Tailcfg.Node(StableID="fixture-local",Key="fixture0",Name="Demo phone",User=13)
  val nas = Tailcfg.Node(StableID="fixture-nas",Key="fixture1",Name="Studio NAS",User=13)
  val mac = Tailcfg.Node(StableID="fixture-mac",Key="fixture2",Name="Demo laptop",User=13)
  val nodes=listOf(self,nas,mac)
  val scope=GroupScope("fixture","https://example.invalid",self.StableID,self.User,"example.invalid",self.Key)
  val peers=nodes.map { GroupPeer(it.StableID,it.Key,it.Name,listOf(),it==self) }
  val tags=VerifiedTags(scope,mapOf(nas.StableID to ReportedTags(nas.StableID,nas.Key,listOf("tag:storage","tag:work")),
      mac.StableID to ReportedTags(mac.StableID,mac.Key,emptyList())))
  val ui=DeviceGroupUi(true,true,emptySet(),buildTagDirectory(scope,peers,tags,setOf(mac.StableID),"",true,false),
      nodes.associateBy { it.StableID },setOf(mac.StableID),true,{},{},{},false,false)
  AppTheme(useDarkTheme=dark) {
    LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(top=12.dp)) {
      item { TagGroupControls(ui) }
      tagGroupedRows(ui) { n,_ -> MeshDeviceRow(name=n.Name,detail="100.64.0.1",os=if(n==self)"Android" else "linux",
          status="Online",online=true,selected=false,rowEnabled=true,canProbe=n!=self,canCopy=true,
          onOpen={},onLongPress={},onProbe={},onCopy={},menu={}) }
    }
  }
}

@PreviewTest @Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun TagDirectoryDark() { GroupFixture(true) }

@PreviewTest @Preview(widthDp=320,heightDp=780,locale="de",fontScale=2f,showBackground=true)
@Composable fun TagDirectoryLarge() { GroupFixture(false) }

@PreviewTest @Preview(widthDp=320,heightDp=780,locale="de",fontScale=2f,showBackground=true)
@Composable fun FeatureGuideLarge() {
  AppTheme(useDarkTheme=false) { Surface {
    MeshFeatureGuideContent(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp))
  } }
}
