package com.tailscale.ipn.ui.dashboard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.isRenderEffectSupported
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.view.TintedSwitch

/** Capture the actual scrolling content in a sibling layer; never capture the navigation itself. */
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
  val navHeight = meshNavHeight(compactNav, LocalDensity.current.fontScale)
  val pageProgress = remember { Animatable(1f) }
  var previousTab by remember { mutableIntStateOf(tab) }
  var direction by remember { mutableFloatStateOf(1f) }
  val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
  val motion = meshMotionEnabled()
  LaunchedEffect(tab, motion) {
    if(previousTab != tab && motion) {
      direction = if((tab > previousTab) xor rtl) 1f else -1f
      previousTab = tab
      pageProgress.snapTo(0f)
      pageProgress.animateTo(1f, tween(190, easing = FastOutSlowInEasing))
    } else {
      previousTab = tab
      pageProgress.snapTo(1f)
    }
  }
  val glass = !LocalInspectionMode.current && isRenderEffectSupported()
  val capture = if (glass) Modifier.layerBackdrop(backdrop) else Modifier
  Box(Modifier.fillMaxSize().background(c.background).navigationBarsPadding()) {
    CompositionLocalProvider(LocalContentColor provides c.onSurface) {
      Column(Modifier.fillMaxSize().then(capture).background(c.background)
          .then(if(!glass) Modifier.padding(bottom=navHeight+26.dp) else Modifier)) {
        if (showCompact) compactHeader()
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).clipToBounds().graphicsLayer {
              alpha = .76f + .24f * pageProgress.value
              translationX = direction * 12.dp.toPx() * (1f - pageProgress.value)
            }, state = listState,
            // Space for the floating material, including the last row's touch target.
            contentPadding = PaddingValues(bottom = if(glass) navHeight + 35.dp else 12.dp),
        ) {
          if (tab == 0) item(key = "mesh-connection-header") {
            Box(if (showCompact) Modifier.clearAndSetSemantics {} else Modifier) { header() }
          }
          content()
        }
      }
      if(glass) {
        // The lens still reads the captured scrolling layer, while this sibling scrim hides
        // exposed text in the narrow margins around the floating control.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(navHeight+35.dp)
            .background(Brush.verticalGradient(0f to Color.Transparent, .28f to c.background, 1f to c.background)))
      }
      LiquidNav(backdrop, tab, compactNav,
          Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = 9.dp), onSelect)
    }
  }
}

@Composable
internal fun MeshConnectionHeader(
    tailnet: String?, stateLabel: String, running: Boolean, warning: Int?, checked: Boolean,
    enabled: Boolean, masked: Boolean, onToggle: (Boolean) -> Unit, onMask: () -> Unit,
    onSettings: () -> Unit, onHealth: () -> Unit,
) {
  val c = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth()) {
    BrandRow(masked, warning, onMask, onSettings, onHealth)
    Column(Modifier.padding(horizontal = MeshStyle.edge)) {
      if (!running) Text(stringResource(R.string.mesh_your_network), fontSize = 27.sp,
          lineHeight = 34.sp, color = c.onSurface, fontWeight = FontWeight.SemiBold)
      if (running) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.size(7.dp).clip(CircleShape).background(c.secondary))
          Spacer(Modifier.width(8.dp))
          Text(stateLabel, color = c.secondary, style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        }
      }
      tailnet?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
      if (!running) ConnectionControls(stateLabel, false, warning, checked, enabled, onToggle, onHealth)
    }
  }
}

/** Secondary tabs keep the control and its accessibility state, but not a second connected label. */
@Composable
internal fun MeshCompactConnectionHeader(
    stateLabel: String, warning: Int?, checked: Boolean, enabled: Boolean,
    masked: Boolean, onToggle: (Boolean) -> Unit, onMask: () -> Unit,
    onSettings: () -> Unit, onHealth: () -> Unit,
) {
  Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
    BrandRow(masked, warning, onMask, onSettings, onHealth, compactControl = {
      val purpose = stringResource(R.string.mesh_vpn_switch)
      TintedSwitch(checked, onToggle, enabled, Modifier.semantics {
        contentDescription = purpose
        stateDescription = stateLabel
      })
    })
  }
}

@Composable
private fun BrandRow(masked: Boolean, warning: Int?, onMask: () -> Unit, onSettings: () -> Unit,
    onHealth: () -> Unit, compactControl: (@Composable () -> Unit)? = null) {
  val c = MaterialTheme.colorScheme
  BoxWithConstraints(Modifier.fillMaxWidth().padding(start = MeshStyle.edge, end = 14.dp)) {
    val fontScale = LocalDensity.current.fontScale
    val stack = if(compactControl == null) stacksHeaderControls(maxWidth.value, fontScale)
        else maxWidth < 250.dp || fontScale >= 1.25f
    val showTitle = compactControl == null || stack || maxWidth >= 344.dp
    val brand = stringResource(R.string.mesh_brand_name)
    val title = @Composable {
      Row(verticalAlignment = Alignment.CenterVertically) {
        BrandMark(Modifier.size(30.dp).then(if(showTitle) Modifier else Modifier.semantics {
          contentDescription = brand
        }), framed = false)
        if (showTitle) {
          Spacer(Modifier.width(6.dp))
          Text(brand, fontSize = 17.sp, lineHeight = 22.sp,
              color = c.onSurfaceVariant, fontWeight = FontWeight.Medium)
        }
      }
    }
    val actions = @Composable {
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onMask) {
          Icon(glyph(if(masked) "hidden" else "eye"),
              stringResource(if(masked) R.string.dash_show else R.string.dash_hide),
              Modifier.size(21.dp), tint = c.onSurfaceVariant)
        }
        HealthAction(warning,onHealth)
        IconButton(onClick = onSettings) {
          Icon(Icons.Outlined.Settings, stringResource(R.string.settings_title),
              Modifier.size(22.dp), tint = c.onSurfaceVariant)
        }
        compactControl?.invoke()
      }
    }
    if (stack) Column {
      Box(Modifier.fillMaxWidth().padding(top = 8.dp)) { title() }
      Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { actions() }
    } else Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.weight(1f)) { title() }; actions()
    }
  }
}

@Composable
private fun ConnectionControls(stateLabel: String, running: Boolean, warning: Int?, checked: Boolean,
    enabled: Boolean, onToggle: (Boolean) -> Unit, onHealth: () -> Unit) {
  val c = MaterialTheme.colorScheme
  val accent = if(running) c.secondary else c.onSurfaceVariant
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
    Spacer(Modifier.width(8.dp))
    Text(stateLabel, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium, color = accent)
    val purpose = stringResource(R.string.mesh_vpn_switch)
    TintedSwitch(checked, onToggle, enabled, Modifier.semantics { contentDescription = purpose })
  }
}


@Composable
private fun HealthAction(warning: Int?, onHealth: () -> Unit) {
  val c = MaterialTheme.colorScheme
  IconButton(onClick = onHealth) {
    if(warning != null) Icon(painterResource(warning), stringResource(R.string.health_warnings),
        Modifier.size(21.dp), tint = c.onErrorContainer)
    else Icon(Icons.Outlined.Notifications, stringResource(R.string.health_warnings),
        Modifier.size(20.dp), tint = c.onSurfaceVariant)
  }
}

@Composable
internal fun MeshConnectionPanel(checked: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit) {
  val c = MaterialTheme.colorScheme
  Surface(Modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge, vertical = 7.dp),
      shape = RoundedCornerShape(27.dp), color = c.surfaceContainerLow) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min=54.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(8.dp).clip(CircleShape).background(if(checked) c.secondary else c.onSurfaceVariant))
      Spacer(Modifier.width(10.dp))
      Text(stringResource(R.string.mesh_vpn_switch), Modifier.weight(1f),
          color = c.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
      val purpose = stringResource(R.string.mesh_vpn_switch)
      TintedSwitch(checked, onToggle, enabled, Modifier.semantics { contentDescription = purpose })
    }
  }
}
