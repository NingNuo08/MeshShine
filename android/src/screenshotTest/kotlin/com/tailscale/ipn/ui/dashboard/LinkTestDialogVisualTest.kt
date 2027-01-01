package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.tailscale.ipn.ui.dashboard.linktest.LinkTestDialog
import com.tailscale.ipn.ui.dashboard.linktest.LinkTestEntry
import com.tailscale.ipn.ui.theme.AppTheme

// Only the production presentation participates. No button is pressed, no
// pairing code is populated, no receiver is started, and no network is queried.
@Composable
private fun LinkEntryFixture(dark: Boolean, dialog: Boolean) {
    AppTheme(useDarkTheme = dark) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                LinkTestEntry("synthetic-peer-id", true)
                if (dialog) LinkTestDialog("synthetic-peer-id") {}
            }
        }
    }
}

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", showBackground = true)
@Composable fun LinkPairEntryDark() = LinkEntryFixture(dark = true, dialog = false)

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", showBackground = true)
@Composable fun LinkPairDialogDark() = LinkEntryFixture(dark = true, dialog = true)
