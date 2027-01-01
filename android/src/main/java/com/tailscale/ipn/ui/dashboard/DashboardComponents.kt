package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
) {
  TextButton(
      onClick = onClick,
      enabled = enabled,
      contentPadding = PaddingValues(horizontal = 9.dp, vertical = 8.dp),
      colors = ButtonDefaults.textButtonColors(contentColor = dashboardActionColor(MaterialTheme.colorScheme)),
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
    action: @Composable () -> Unit = {},
) {
  Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).clickable(onClick = onClick)) {
      Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface)
      Text(onlineLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
    }
    action()
  }
}

@Composable
internal fun MeshSearchField(value: String, onChange: (String) -> Unit, hint: String,
    modifier: Modifier = Modifier) {
  val c = MaterialTheme.colorScheme
  OutlinedTextField(
      value, onChange,
      modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
      singleLine = true,
      shape = MeshStyle.controlShape,
      leadingIcon = { Icon(Icons.Outlined.Search, null) },
      placeholder = { Text(hint) },
      trailingIcon = {
        if (value.isNotEmpty()) IconButton({ onChange("") }) {
          Icon(Icons.Outlined.Clear, stringResource(R.string.clear_search))
        }
      },
      colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = dashboardActionColor(c),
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
      Modifier.fillMaxWidth().padding(horizontal = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(2.dp),
      verticalArrangement = Arrangement.Center,
  ) {
    if (showExit) {
      MeshActionButton(stringResource(R.string.dash_probe_exit), onProbeExit, enabled = !busy)
      MeshActionButton(stringResource(R.string.pulse_settings), onOpenExit)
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
  val iconColor = when {
    !online -> c.onSurfaceVariant
    os == "android" -> c.secondary
    os == "windows" -> c.tertiary
    else -> c.onSurface
  }
  val statusColor = if (online) c.secondary else c.onSurfaceVariant
  val actions: @Composable () -> Unit = {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.then(if (canProbe) Modifier.clickable(onClick = onProbe).heightIn(min = 48.dp)
          else Modifier).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
        Text(status, style = MaterialTheme.typography.labelLarge, color = statusColor)
      }
      if (canCopy) IconButton(onCopy) {
        Icon(painterResource(R.drawable.clipboard), stringResource(R.string.copy_ip_address),
            Modifier.size(18.dp), tint = dashboardActionColor(c))
      }
    }
  }
  BoxWithConstraints(
      Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 3.dp)
          .clip(MeshStyle.rowShape).background(if (selected) c.secondary.copy(.12f) else c.surface)
          .combinedClickable(enabled = rowEnabled, onClick = onOpen, onLongClick = onLongPress)
          .padding(start = 12.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
  ) {
    val stacked = maxWidth < 270.dp || LocalDensity.current.fontScale >= 1.5f
    Column {
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(glyph(os), os, Modifier.size(24.dp), tint = iconColor)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
          Text(name, fontWeight = FontWeight.SemiBold,
              maxLines = 2, overflow = TextOverflow.Ellipsis,
              color = if (online) c.onSurface else c.onSurfaceVariant)
          if (detail.isNotBlank()) Text(detail,
              style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
          menu()
        }
        if (!stacked) actions()
      }
      if (stacked) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { actions() }
    }
  }
}

internal enum class MeshEventKind { Online, Offline, Measurement, Failure }

@Composable
internal fun MeshLogSummary(totalLabel: String) {
  val c = MaterialTheme.colorScheme
  MeshCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
      Text(stringResource(R.string.dash_total), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
      Text(totalLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
  }
  Text(stringResource(R.string.dash_history), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
      color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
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
  BoxWithConstraints(
      Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 3.dp)
          .clip(MeshStyle.rowShape).background(c.surface).padding(horizontal = 12.dp, vertical = 9.dp)
  ) {
    val stacked = maxWidth < 250.dp || LocalDensity.current.fontScale >= 1.5f
    Column {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
          Text(name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
              color = c.onSurface)
          Text(time, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
        }
        if (!stacked) status()
      }
      if (stacked) Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.CenterEnd) {
        status()
      }
    }
  }
}

@Composable
internal fun MeshEmptyLog() {
  MeshCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(stringResource(R.string.dash_empty_log),
        Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}
