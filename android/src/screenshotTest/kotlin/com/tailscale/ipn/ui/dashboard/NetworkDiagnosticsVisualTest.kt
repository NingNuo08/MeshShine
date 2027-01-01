package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.tailscale.ipn.ui.dashboard.diagnostics.*
import com.tailscale.ipn.ui.theme.AppTheme

// Deliberately fictional scalar snapshots. Neither preview accesses the OS or a running VPN.
@PreviewTest @Preview(widthDp=360,heightDp=840,locale="zh-rCN",showBackground=true)
@Composable fun NetworkDiagnosticsDark() {
  AppTheme(useDarkTheme=true) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
      val sample = NetworkDiagnostic(CoreDiagnostic(true,true,RemoteDisplay.NotRemoteSelected,true,
          lastTunActiveCallback=true,rememberedExitConfigured=false,
          advertisedV4Default=true,advertisedV6Default=false),
          AndroidDiagnostic(true,VpnEvidence.OwnedDefault,setOf(VpnTransport.Wifi),
              VpnLinkDiagnostic(false,false,2,1280,true)),VpnPolicyDiagnostic())
      NetworkDiagnosticContent(sample,false,false,{}, {})
    }
  }
}

@PreviewTest @Preview(widthDp=320,heightDp=850,locale="en",fontScale=2f,showBackground=true)
@Composable fun NetworkDiagnosticsUnknownLarge() {
  AppTheme(useDarkTheme=false) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(12.dp)) {
      val sample = NetworkDiagnostic(android=AndroidDiagnostic(true,VpnEvidence.VisibleUnverified))
      NetworkDiagnosticContent(sample,false,false,{}, {})
    }
  }
}

// Actual production dialog shell; synthetic snapshot only.
@PreviewTest @Preview(widthDp=360,heightDp=800,locale="zh-rCN",showBackground=true)
@Composable fun NetworkDiagnosticDialogDark() {
  AppTheme(useDarkTheme=true) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
      NetworkDiagnosticDialog({}) {
        val sample = NetworkDiagnostic(CoreDiagnostic(true,false,RemoteDisplay.NotRemoteSelected,false),
            AndroidDiagnostic(true,VpnEvidence.OwnedDefault,setOf(VpnTransport.Wifi),
                VpnLinkDiagnostic(false,false,2,1280,true)),VpnPolicyDiagnostic())
        NetworkDiagnosticContent(sample,false,false,{}, {})
      }
    }
  }
}
