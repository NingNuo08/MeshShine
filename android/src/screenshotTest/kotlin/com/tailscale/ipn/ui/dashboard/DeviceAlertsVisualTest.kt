package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.tailscale.ipn.ui.dashboard.alerts.*
import com.tailscale.ipn.ui.theme.AppTheme

private fun fixture(): DeviceAlertsUi {
  val rows = listOf(AlertRow("fixture-one","Studio NAS",false,true,false),
      AlertRow("fixture-two","Demo laptop",true,true,null),
      AlertRow("fixture-three","Lab relay",null,false,null))
  return DeviceAlertsUi(true,true,true,false,2,rows,listOf(rows.first()),
      {},{},{_,_->},{},{})
}

@PreviewTest @Preview(widthDp=360,heightDp=760,locale="zh-rCN",showBackground=true)
@Composable fun WatchedDevicesDark() {
  AppTheme(useDarkTheme=true) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
      DeviceAlertSettings(fixture())
      Spacer(Modifier.height(8.dp))
      DeviceAlertBanner(fixture(),{})
    }
  }
}

@PreviewTest @Preview(widthDp=320,heightDp=760,fontScale=2f,locale="en",showBackground=true)
@Composable fun WatchedDevicesLarge() {
  AppTheme(useDarkTheme=false) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(12.dp)) {
      DeviceAlertSettings(fixture())
    }
  }
}
