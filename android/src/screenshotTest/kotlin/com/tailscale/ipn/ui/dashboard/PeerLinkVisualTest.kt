package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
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

// Fixed sample data: not linked to a tunnel, local service, or actual device.
@Composable private fun LinkFixture(dark: Boolean, measured: Boolean) {
  AppTheme(useDarkTheme=dark) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .verticalScroll(rememberScrollState())) {
      val link = "demo-a"
      val frames = if (!measured) emptyList() else (0L..38L).map { n ->
        SignalFrame(n*1500L, if(n in 20L..23L) emptyMap()
            else mapOf(link to FlowRate(if(n%4==0L) 0 else n*3200, n*320)))
      }
      val wallTime = java.time.LocalDateTime.of(2025,1,1,11,42,17)
          .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
      // Uses a fixed local time for reproducible fixtures in every host timezone.
      PeerLinkBody(link,"Studio relay",stringResource(R.string.zh_online),
          if(measured) ObservedPath.Direct else ObservedPath.Unknown,
          if(measured) TimedProbe(wallTime,1_000L,ProbeReading(22.0,ObservedPath.PeerRelay)) else null,
          85_000L,frames,!measured,if(measured) listOf(23.0,null,22.0) else emptyList(),
          true,false,{}, {})
    }
  }
}
@PreviewTest @Preview(widthDp=360,heightDp=740,locale="zh-rCN",showBackground=true)
@Composable fun LinkDetailDark() { LinkFixture(true,true) }
@PreviewTest @Preview(widthDp=320,heightDp=740,locale="en",fontScale=2f,showBackground=true)
@Composable fun LinkUnknownLarge() { LinkFixture(false,false) }

// Isolate the real component so both ends of the time axis and the full legend can be inspected.
@PreviewTest @Preview(widthDp=320,heightDp=160,locale="en",fontScale=2f,showBackground=true)
@Composable fun SignalLegendNarrow200() {
  AppTheme(useDarkTheme=false) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
      SignalAxis(onLegend = {})
    }
  }
}
