package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.tailscale.ipn.ui.dashboard.startup.*
import com.tailscale.ipn.ui.theme.AppTheme

// Same local controls and About content as the real Main/StartupAbout destinations.
// No App singleton, logged-in account, network, timer or VPN in these host fixtures.
@PreviewTest @Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun StartupUnknownDark() {
  AppTheme(useDarkTheme=true) { Surface(Modifier.fillMaxSize()) {
    StartupOverview(StartupConnection.Fetching,{},null)
  } }
}
@PreviewTest @Preview(widthDp=320,heightDp=780,locale="de",fontScale=2f,showBackground=true)
@Composable fun StartupSlowLarge() {
  AppTheme(useDarkTheme=false) { Surface(Modifier.fillMaxSize()) {
    StartupOverview(StartupConnection.Starting,{},null)
  } }
}
@PreviewTest @Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun StartupAboutOfflineDark() {
  AppTheme(useDarkTheme=true) { Surface(Modifier.fillMaxSize()) { StartupLocalAbout {} } }
}

@PreviewTest @Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun StartupRunningPendingDark() {
  AppTheme(useDarkTheme=true) { Surface(Modifier.fillMaxSize()) {
    StartupOverview(StartupConnection.BackendRunning,{},null,onStop={})
  } }
}

@PreviewTest @Preview(widthDp=360,heightDp=780,locale="zh-rCN",showBackground=true)
@Composable fun StartupStoppedLocalSettings() {
  AppTheme(useDarkTheme=true) {
    val user=com.tailscale.ipn.ui.model.IpnLocal.LoginProfile("fixture-user","Fixture","fixture-key",
        com.tailscale.ipn.ui.model.Tailcfg.UserProfile(ID=7,LoginName="demo-account@example.invalid",DisplayName="Demo account"),
        null,"","https://controlplane.tailscale.com","nFixture")
    com.tailscale.ipn.ui.view.SettingsScreen(
        state=com.tailscale.ipn.ui.view.SettingsUIState(user,true,"Private fixture organization",true,true,true,true,true,false,false,false,com.tailscale.ipn.BuildConfig.VERSION_NAME),
        nav=com.tailscale.ipn.ui.viewModel.SettingsNav({},{},{},{},{},{},{},{},{},{},{},{}),isTv=false,
        toggleIsClientRemoteLoggingEnabled={},showDisableLoggingDialog={},openAdmin={},openNetworkDiagnostics={},
        localOnly=true,allowAccounts=true)
  }
}
