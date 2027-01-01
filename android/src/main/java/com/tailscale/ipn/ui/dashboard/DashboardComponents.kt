package com.tailscale.ipn.ui.dashboard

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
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
) {
  TextButton(
      onClick = onClick,
      enabled = enabled,
      contentPadding = PaddingValues(horizontal = 9.dp, vertical = 8.dp),
      colors = ButtonDefaults.textButtonColors(contentColor = if(primary) dashboardActionColor(MaterialTheme.colorScheme)
          else MaterialTheme.colorScheme.onSurfaceVariant),
  ) {
    icon?.let {
      Icon(painterResource(it), null, Modifier.size(18.dp))
      Spacer(Modifier.width(5.dp))
    }
    Text(label)
  }
}

@Composable
internal fun MeshPageHeading(
    title: String,
    onlineLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    action: @Composable () -> Unit = {},
) {
  Row(modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).clickable(onClick = onClick)) {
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
    MeshActionButton(stringResource(if (busy) R.string.dash_busy else R.string.dash_probe),
        onProbeAll, enabled = !busy && canProbe, icon = R.drawable.sensors_24)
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
) {
  val c = MaterialTheme.colorScheme
  val statusColor = if (online) c.onSurface else c.onSurfaceVariant
  val actions: @Composable () -> Unit = {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.then(if(canProbe) Modifier.clickable(onClick = onProbe).heightIn(min=48.dp) else Modifier)
          .padding(horizontal=5.dp), contentAlignment = Alignment.Center) {
        Text(status, style = MaterialTheme.typography.labelLarge, color = statusColor, fontWeight = FontWeight.Medium)
      }
      if(canCopy) IconButton(onCopy) {
        Icon(painterResource(R.drawable.clipboard), stringResource(R.string.copy_ip_address),
            Modifier.size(19.dp), tint = c.onSurfaceVariant)
      }
    }
  }
  Column(Modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge)) {
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
        .background(if(selected) c.secondary.copy(.10f) else Color.Transparent)
        .combinedClickable(enabled = rowEnabled, onClick = onOpen, onLongClick = onLongPress)
        .padding(vertical = 3.dp)) {
      val stacked = maxWidth < 260.dp || LocalDensity.current.fontScale >= 1.5f
      Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 53.dp), verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.surfaceContainerLow),
              contentAlignment = Alignment.Center) {
            Icon(glyph(os), os, Modifier.size(22.dp), tint = if(online) c.onSurface else c.onSurfaceVariant)
          }
          Column(Modifier.weight(1f).padding(start=12.dp,end=6.dp)) {
            Text(name, fontSize=16.sp, lineHeight=20.sp, fontWeight=FontWeight.Medium,
                maxLines=2, overflow=TextOverflow.Ellipsis, color=if(online)c.onSurface else c.onSurfaceVariant)
            if(detail.isNotBlank()) Text(detail, fontSize=12.sp, lineHeight=16.sp, color=c.onSurfaceVariant,
                maxLines=if(stacked) 3 else 1, overflow=TextOverflow.Ellipsis)
            menu()
          }
          if(!stacked) actions()
        }
        if(stacked) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { actions() }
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
      val stacked = maxWidth < 250.dp || LocalDensity.current.fontScale >= 1.5f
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
