package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.isRenderEffectSupported
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.view.TintedSwitch

/** Production dashboard shell; the same composable renders synthetic fixtures in host screenshot tests. */
@Composable
internal fun MeshDashboardLayout(
    tab: Int,
    listState: LazyListState,
    compactNav: Boolean,
    header: @Composable () -> Unit,
    compactHeader: @Composable () -> Unit,
    onSelect: (Int) -> Unit,
    content: LazyListScope.() -> Unit,
) {
  val c = MaterialTheme.colorScheme
  val backdrop = rememberLayerBackdrop()
  val showCompact by remember(tab, listState) {
    derivedStateOf { showsCompactConnection(tab, listState.firstVisibleItemIndex) }
  }
  Box(Modifier.fillMaxSize().background(c.background)) {
    // A separate decorative source never captures the navigation itself. The bar is a real
    // layout sibling below the scrollable content, not a text-obscuring overlay.
    val capture = if (!LocalInspectionMode.current && isRenderEffectSupported())
        Modifier.layerBackdrop(backdrop) else Modifier
    Box(Modifier.matchParentSize().then(capture).background(
        Brush.verticalGradient(listOf(c.background, c.background, c.surfaceContainerLow))))
    CompositionLocalProvider(LocalContentColor provides c.onSurface) {
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
      if (showCompact) compactHeader()
      LazyColumn(
          Modifier.fillMaxWidth().weight(1f),
          state = listState,
          contentPadding = PaddingValues(bottom = 8.dp),
      ) {
        if (tab == 0) item(key = "mesh-connection-header") {
          Box(if (showCompact) Modifier.clearAndSetSemantics {} else Modifier) { header() }
        }
        content()
      }
      LiquidNav(
          backdrop, tab, compactNav,
          Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 14.dp, vertical = 8.dp),
          onSelect,
      )
    }
    }
  }
}

@Composable
internal fun MeshConnectionHeader(
    tailnet: String?,
    stateLabel: String,
    running: Boolean,
    warning: Int?,
    checked: Boolean,
    enabled: Boolean,
    masked: Boolean,
    onToggle: (Boolean) -> Unit,
    onMask: () -> Unit,
    onSettings: () -> Unit,
    onHealth: () -> Unit,
) {
  val c = MaterialTheme.colorScheme
  MeshCard(
      Modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge, vertical = 6.dp),
      accent = if (running) c.secondary else null,
  ) {
    BoxWithConstraints(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
      val stacked = stacksHeaderControls(maxWidth.value, LocalDensity.current.fontScale)
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          BrandMark(Modifier.size(38.dp))
          Column(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp)) {
            // The name is never squeezed by three 48dp actions or forcibly ellipsized.
            Text(stringResource(R.string.mesh_brand_name),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            tailnet?.let {
              Text(it, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
          }
          if (!stacked) {
            MeshPrivacyAction(masked, onMask)
            MeshSettingsAction(onSettings)
          }
        }
        if (stacked) Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
          MeshPrivacyAction(masked, onMask)
          MeshHealthAction(warning, onHealth)
          MeshSettingsAction(onSettings)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.weight(1f).padding(end = 8.dp)) {
            StatusTag(stateLabel, if (running) c.secondary else c.onSurfaceVariant)
          }
          if (!stacked) MeshHealthAction(warning, onHealth)
          MeshVpnSwitch(checked, enabled, onToggle)
        }
      }
    }
  }
}

/** All non-overview pages use this rail immediately, keeping the connection controls reachable. */
@Composable
internal fun MeshCompactConnectionHeader(
    stateLabel: String,
    running: Boolean,
    warning: Int?,
    checked: Boolean,
    enabled: Boolean,
    masked: Boolean,
    onToggle: (Boolean) -> Unit,
    onMask: () -> Unit,
    onSettings: () -> Unit,
    onHealth: () -> Unit,
) {
  val c = MaterialTheme.colorScheme
  val accent = if (running) c.secondary else c.onSurfaceVariant
  Surface(color = c.surface) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
      val stacked = maxWidth < 300.dp || LocalDensity.current.fontScale >= 1.5f
      Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(accent))
          Text(stateLabel, Modifier.weight(1f).padding(horizontal = 8.dp),
              color = c.onSurface, style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.SemiBold)
          if (!stacked) {
            MeshPrivacyAction(masked, onMask)
            MeshHealthAction(warning, onHealth)
            MeshSettingsAction(onSettings)
          }
          MeshVpnSwitch(checked, enabled, onToggle)
        }
        if (stacked) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
          MeshPrivacyAction(masked, onMask)
          MeshHealthAction(warning, onHealth)
          MeshSettingsAction(onSettings)
        }
      }
    }
  }
  HorizontalDivider(color = c.outlineVariant)
}

@Composable
private fun MeshVpnSwitch(checked: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit) {
  val purpose = stringResource(R.string.mesh_vpn_switch)
  TintedSwitch(checked, onToggle, enabled, Modifier.semantics { contentDescription = purpose })
}

@Composable
private fun MeshPrivacyAction(masked: Boolean, onMask: () -> Unit) {
  IconButton(onClick = onMask) {
    Icon(glyph(if (masked) "hidden" else "eye"),
        stringResource(if (masked) R.string.dash_show else R.string.dash_hide),
        Modifier.size(21.dp))
  }
}

@Composable
private fun MeshHealthAction(warning: Int?, onHealth: () -> Unit) {
  val c = MaterialTheme.colorScheme
  IconButton(onClick = onHealth) {
    if (warning != null) Icon(painterResource(warning),
        stringResource(R.string.health_warnings), tint = c.onErrorContainer)
    else Icon(Icons.Outlined.Notifications, stringResource(R.string.health_warnings),
        tint = c.onSurfaceVariant)
  }
}

@Composable
private fun MeshSettingsAction(onSettings: () -> Unit) {
  IconButton(onSettings) {
    Icon(Icons.Outlined.Settings, stringResource(R.string.settings_title),
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}
