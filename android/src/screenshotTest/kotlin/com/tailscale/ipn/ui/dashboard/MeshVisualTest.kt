package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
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
    SampleDevice("Demo Phone", "100.64.12.10", "android", "本机"),
    SampleDevice("Studio NAS", "100.64.12.11 · 直连", "linux", "12 ms"),
    SampleDevice("Cloud Lab", "100.64.12.12 · 出口节点 · 直连", "linux", "35 ms"),
    SampleDevice("Workstation", "100.64.12.13 · DERP", "windows", "在线"),
    SampleDevice("Demo Laptop", "100.64.12.14", "windows", "离线", false),
    SampleDevice("Archive Node", "100.64.12.15", "linux", "在线"),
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
      running = true, warning = null, checked = true, enabled = true, masked = false,
      onToggle = {}, onMask = {}, onSettings = {}, onHealth = {},
  )
}

@Composable
private fun FixtureDevices(dark: Boolean, compact: Boolean = false) {
  AppTheme(useDarkTheme = dark) {
    MeshDashboardLayout(
        tab = 1, listState = rememberLazyListState(), compactNav = compact,
        header = { FixtureFullHeader() }, compactHeader = { FixtureCompactHeader() }, onSelect = {},
    ) {
      item {
        MeshDevicePageTop(
            stringResource(R.string.dash_devices), "●  5 / 6 在线", "",
            showSearch = true, showExit = true, busy = false, canProbe = true,
            onTitle = {}, onQuery = {}, onProbeExit = {}, onOpenExit = {}, onProbeAll = {},
        )
      }
      items(sampleDevices, key = { it.name }) { node ->
        MeshDeviceRow(
            node.name, node.detail, node.os, node.status,
            online = node.online, selected = false, rowEnabled = true,
            canProbe = node.online && node != sampleDevices.first(), canCopy = true,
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
        MeshPageHeading(stringResource(R.string.dash_events), "●  5 / 6 在线", {}) {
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
        .verticalScroll(rememberScrollState())) { FixtureFullHeader() }
  }
}

@PreviewTest
@Preview(widthDp = 320, heightDp = 440, locale = "zh-rCN", fontScale = 2f, showBackground = true)
@Composable
fun ConnectionHeader320LargeFont() {
  AppTheme(useDarkTheme = true) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .verticalScroll(rememberScrollState())) { FixtureFullHeader() }
  }
}

@PreviewTest
@Preview(widthDp = 360, heightDp = 780, locale = "zh-rCN", fontScale = 1f, showBackground = true)
@Composable
fun DeviceList360Dark() { FixtureDevices(dark = true) }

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
