package com.tailscale.ipn.ui.dashboard

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tailscale.ipn.R

@Composable
internal fun MeshActionButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: Int? = null,
    primary: Boolean = true,
    busyLabel: String? = null,
    busy: Boolean = false,
) {
  val motion = meshMotionEnabled()
  val c = MaterialTheme.colorScheme
  TextButton(
      onClick = onClick,
      enabled = enabled,
      contentPadding = PaddingValues(horizontal = 9.dp, vertical = 8.dp),
      colors = ButtonDefaults.textButtonColors(
          contentColor = if(primary) dashboardActionColor(c) else c.onSurfaceVariant,
          // Busy is meaningful feedback, even though its action is temporarily disabled.
          disabledContentColor = if(busy) dashboardActionColor(c) else c.onSurfaceVariant.copy(alpha=.55f),
      ),
  ) {
    icon?.let {
      Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
        if (busy && motion) CircularProgressIndicator(Modifier.fillMaxSize(), strokeWidth = 2.dp, color = dashboardActionColor(c))
        else Icon(painterResource(it), null, Modifier.fillMaxSize())
      }
      Spacer(Modifier.width(5.dp))
    }
    if (busyLabel == null) Text(label)
    else {
      // Reserve both label sizes permanently. Neither probing nor a translated label may
      // cause the FlowRow to wrap differently; exactly one label is exposed to TalkBack.
      Box(contentAlignment = Alignment.Center) {
        Text(label, if (busy) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier)
        Text(busyLabel, if (busy) Modifier else Modifier.alpha(0f).clearAndSetSemantics {})
      }
    }
  }
}

@Composable
internal fun MeshPageHeading(
    title: String,
    onlineLabel: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    action: @Composable () -> Unit = {},
) {
  Row(modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).then(if(onClick!=null) Modifier.clickable(onClick=onClick) else Modifier)) {
      Text(title, fontSize = if(compact) 19.sp else 28.sp, lineHeight = if(compact) 24.sp else 34.sp,
          fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
      Text(onlineLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    action()
  }
}

@Composable
internal fun MeshSearchField(value: String, onChange: (String) -> Unit, hint: String,
    modifier: Modifier = Modifier) {
  val c = MaterialTheme.colorScheme
  TextField(
      value, onChange,
      modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge, vertical = 5.dp),
      singleLine = true,
      shape = MeshStyle.controlShape,
      leadingIcon = { Icon(Icons.Outlined.Search, null) },
      placeholder = { Text(hint) },
      trailingIcon = {
        if (value.isNotEmpty()) IconButton({ onChange("") }) {
          Icon(Icons.Outlined.Clear, stringResource(R.string.clear_search))
        }
      },
      colors = TextFieldDefaults.colors(
          focusedContainerColor = c.surfaceContainerLow, unfocusedContainerColor = c.surfaceContainerLow,
          focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
          cursorColor = dashboardActionColor(c),
      ),
  )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MeshDeviceActions(
    showExit: Boolean,
    busy: Boolean,
    canProbe: Boolean,
    onProbeExit: () -> Unit,
    onOpenExit: () -> Unit,
    onProbeAll: () -> Unit,
) {
  FlowRow(
      Modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge),
      horizontalArrangement = Arrangement.spacedBy(2.dp),
      verticalArrangement = Arrangement.Center,
  ) {
    if (showExit) {
      MeshActionButton(stringResource(R.string.dash_probe_exit), onProbeExit, enabled = !busy, primary = false)
      MeshActionButton(stringResource(R.string.pulse_settings), onOpenExit, primary = false)
    }
    MeshActionButton(stringResource(R.string.dash_probe),
        onProbeAll, enabled = !busy && canProbe, icon = R.drawable.sensors_24,
        busyLabel = stringResource(R.string.dash_busy), busy = busy)
  }
}

/** Wrap the same title, search and actions into fewer rows in landscape. */
@Composable
internal fun MeshDevicePageTop(
    title: String,
    onlineLabel: String,
    query: String,
    showSearch: Boolean,
    showExit: Boolean,
    busy: Boolean,
    canProbe: Boolean,
    onTitle: () -> Unit,
    onQuery: (String) -> Unit,
    onProbeExit: () -> Unit,
    onOpenExit: () -> Unit,
    onProbeAll: () -> Unit,
) {
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val sideBySide = maxWidth >= 600.dp && LocalDensity.current.fontScale < 1.5f
    Column {
      if (sideBySide && showSearch) Row(
          Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
      ) {
        MeshPageHeading(title, onlineLabel, onTitle, Modifier.weight(.38f))
        MeshSearchField(query, onQuery, stringResource(R.string.dash_find), Modifier.weight(.62f))
      } else {
        MeshPageHeading(title, onlineLabel, onTitle)
        if (showSearch) MeshSearchField(query, onQuery, stringResource(R.string.dash_find))
      }
      MeshDeviceActions(showExit, busy, canProbe, onProbeExit, onOpenExit, onProbeAll)
    }
  }
}

/** Display-only data passed by the existing PhoneDashboard adapter. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MeshDeviceRow(
    name: String,
    detail: String,
    os: String,
    status: String,
    online: Boolean,
    selected: Boolean,
    rowEnabled: Boolean,
    canProbe: Boolean,
    canCopy: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onProbe: () -> Unit,
    onCopy: () -> Unit,
    menu: @Composable () -> Unit = {},
    deviceIcon: String = deviceGlyphId(os),
    probeAvailable: Boolean = canProbe,
) {
  val c = MaterialTheme.colorScheme
  val statusColor = if (online) c.onSurface else c.onSurfaceVariant
  val motion = meshMotionEnabled()
  val selectionColor by animateColorAsState(if(selected) c.secondary.copy(.10f) else Color.Transparent,
      animationSpec = if(motion) tween(150) else snap(), label = "deviceSelection")
  val actions: @Composable (Boolean) -> Unit = { stacked ->
    Row(verticalAlignment = Alignment.CenterVertically) {
      // Keep the trailing status lane and 48dp touch geometry even while the trigger is
      // disabled. A new ping value must not resize the device-name column or any row.
      Box(Modifier.width(if(stacked) 128.dp else 72.dp).heightIn(min=48.dp)
          .then(if(probeAvailable) Modifier.clickable(enabled=canProbe,
              onClickLabel=stringResource(R.string.mesh_probe_single), onClick=onProbe) else Modifier)
          .padding(horizontal=3.dp), contentAlignment = Alignment.Center) {
        Crossfade(status, animationSpec = if(motion) tween(130) else snap(),
            modifier = Modifier.clearAndSetSemantics { contentDescription = status },
            label = "deviceLatency") { value ->
          Text(value, style = MaterialTheme.typography.labelLarge, color = statusColor,
              fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
              textAlign = androidx.compose.ui.text.style.TextAlign.End,
              modifier = Modifier.fillMaxWidth())
        }
      }
      if(canCopy) IconButton(onCopy) {
        Icon(painterResource(R.drawable.clipboard), stringResource(R.string.copy_ip_address),
            Modifier.size(19.dp), tint = c.onSurfaceVariant)
      }
    }
  }
  Column(Modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge)) {
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
        .background(selectionColor)
        .combinedClickable(enabled = rowEnabled, onClick = onOpen, onLongClick = onLongPress)
        .padding(vertical = 3.dp)) {
      val stacked = maxWidth < 260.dp || LocalDensity.current.fontScale >= 1.5f
      Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 53.dp), verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.surfaceContainerLow),
              contentAlignment = Alignment.Center) {
            Icon(glyph(deviceIcon), os.takeIf { it.isNotBlank() }, Modifier.size(22.dp), tint = if(online) c.onSurface else c.onSurfaceVariant)
          }
          Column(Modifier.weight(1f).padding(start=12.dp,end=6.dp)) {
            Text(name, fontSize=16.sp, lineHeight=20.sp, fontWeight=FontWeight.Medium,
                maxLines=2, overflow=TextOverflow.Ellipsis, color=if(online)c.onSurface else c.onSurfaceVariant)
            if(detail.isNotBlank()) Text(detail, fontSize=12.sp, lineHeight=16.sp, color=c.onSurfaceVariant,
                maxLines=if(stacked) 3 else 1, overflow=TextOverflow.Ellipsis)
            menu()
          }
          if(!stacked) actions(false)
        }
        if(stacked) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { actions(true) }
      }
    }
    HorizontalDivider(Modifier.padding(start=48.dp), color=c.outlineVariant)
  }
}

internal enum class MeshEventKind { Online, Offline, Measurement, Failure }

@Composable
internal fun MeshLogSummary(totalLabel: String) {
  val c = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().padding(horizontal=MeshStyle.edge, vertical=10.dp)) {
    Text(stringResource(R.string.dash_total), style=MaterialTheme.typography.labelMedium, color=c.onSurfaceVariant)
    Text(totalLabel, style=MaterialTheme.typography.titleMedium, fontWeight=FontWeight.SemiBold, color=c.onSurface)
    Text(stringResource(R.string.dash_history), Modifier.padding(top=8.dp),
        color=c.onSurfaceVariant, style=MaterialTheme.typography.bodySmall)
  }
}

@Composable
internal fun MeshEventRow(time: String, name: String, text: String, kind: MeshEventKind) {
  val c = MaterialTheme.colorScheme
  val accent = dashboardEventColor(c, kind)
  val status: @Composable () -> Unit = {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
      Text(text, style = MaterialTheme.typography.labelLarge, color = accent)
    }
  }
  Column(Modifier.fillMaxWidth().padding(horizontal=MeshStyle.edge)) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical=11.dp)) {
      val stacked = maxWidth < 285.dp || LocalDensity.current.fontScale >= 1.5f || text.length >= 22
      Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
          Column(Modifier.weight(1f).padding(end=8.dp)) {
            Text(name, fontWeight=FontWeight.Medium, fontSize=16.sp, maxLines=2,
                overflow=TextOverflow.Ellipsis, color=c.onSurface)
            Text(time, style=MaterialTheme.typography.labelSmall, color=c.onSurfaceVariant)
          }
          if(!stacked) status()
        }
        if(stacked) Box(Modifier.fillMaxWidth().padding(top=4.dp), contentAlignment=Alignment.CenterEnd) { status() }
      }
    }
    HorizontalDivider(color=c.outlineVariant)
  }
}

@Composable
internal fun MeshEmptyLog() {
  Text(stringResource(R.string.dash_empty_log),
      Modifier.fillMaxWidth().padding(horizontal=MeshStyle.edge, vertical=24.dp),
      color=MaterialTheme.colorScheme.onSurfaceVariant)
}


@Composable
internal fun MeshAddressRow(address: String, masked: Boolean, onCopy: () -> Unit) {
  val c = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().padding(horizontal=MeshStyle.edge).clip(MeshStyle.controlShape)
      .clickable(enabled=!masked, onClickLabel=stringResource(R.string.copy_ip_address), onClick=onCopy)
      .padding(vertical=10.dp), verticalAlignment=Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.mesh_address), style=MaterialTheme.typography.labelMedium, color=c.onSurfaceVariant)
      Text(address, style=MaterialTheme.typography.titleMedium, maxLines=2, overflow=TextOverflow.Ellipsis, color=c.onSurface)
    }
    if(!masked) Icon(painterResource(R.drawable.clipboard), stringResource(R.string.copy_ip_address),
        Modifier.size(20.dp), tint=c.onSurfaceVariant)
  }
}
