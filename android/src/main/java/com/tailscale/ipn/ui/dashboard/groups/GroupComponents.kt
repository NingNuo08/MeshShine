package com.tailscale.ipn.ui.dashboard.groups

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star as FilledStar
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Star as OutlineStar
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.dashboard.MeshStyle
import com.tailscale.ipn.ui.model.Tailcfg

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagGroupControls(ui: DeviceGroupUi) {
  if (!ui.scopeAvailable) return
  val c = MaterialTheme.colorScheme
  FlowRow(Modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp), maxItemsInEachRow = 2) {
    val colors = FilterChipDefaults.filterChipColors(containerColor = c.surfaceContainerLow,
        labelColor = c.onSurfaceVariant, selectedContainerColor = c.surfaceContainerHigh,
        selectedLabelColor = c.secondary)
    FilterChip(selected = !ui.grouped, onClick = { ui.setGrouped(false) },
        label = { Text(stringResource(R.string.mesh_group_all)) }, colors = colors)
    FilterChip(selected = ui.grouped, onClick = { ui.setGrouped(true) },
        label = { Text(stringResource(R.string.mesh_group_by_tag)) }, colors = colors)
  }
}

@Composable
internal fun groupTitle(group: DeviceGroup): String = when(group) {
  DeviceGroup.Local -> stringResource(R.string.dash_local)
  DeviceGroup.All -> stringResource(R.string.mesh_group_all)
  DeviceGroup.Favorites -> stringResource(R.string.mesh_group_favorites)
  DeviceGroup.NoTags -> stringResource(R.string.mesh_group_no_tags)
  DeviceGroup.Unavailable -> stringResource(R.string.mesh_group_unknown_tags)
  is DeviceGroup.Tag -> group.value
}

@Composable
internal fun TagGroupHeader(section: DeviceSection, collapsed: Boolean, canCollapse: Boolean,
    toggle: () -> Unit) {
  val c = MaterialTheme.colorScheme
  val title = groupTitle(section.group)
  val state = if (collapsed) stringResource(R.string.mesh_group_collapsed)
      else stringResource(R.string.mesh_group_expanded)
  Row(Modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge)
      .then(if (canCollapse) Modifier.clickable(role = Role.Button, onClick = toggle)
          .semantics { stateDescription = state } else Modifier)
      .heightIn(min = 44.dp).padding(vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    if (section.group == DeviceGroup.Favorites) Icon(Icons.Filled.FilledStar, null,
        Modifier.size(18.dp), tint = c.secondary)
    Text(title, modifier = Modifier.weight(1f), color = c.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
        maxLines = 3, overflow = TextOverflow.Ellipsis)
    Text(section.ids.size.toString(), color = c.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
    if (canCollapse) Icon(if (collapsed) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
        null, Modifier.size(20.dp), tint = c.onSurfaceVariant)
  }
}

private fun canCollapse(group: DeviceGroup) = group != DeviceGroup.Local && group != DeviceGroup.All

/** Use the existing device row composable. Do NOT place a second LazyColumn inside the dashboard. */
internal fun LazyListScope.tagGroupedRows(
    ui: DeviceGroupUi,
    row: @Composable (node: Tailcfg.Node, anchor: String) -> Unit,
) {
  if (ui.directory.visibleCount == 0) {
    item(key = "mesh-group-empty") {
      Text(stringResource(if (ui.searching) R.string.no_results else R.string.role_no_peers),
          Modifier.padding(MeshStyle.edge), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
  ui.directory.sections.forEach { section ->
    val expandable = canCollapse(section.group)
    val closed = expandable && !ui.searching && !ui.privacy && section.group.stableKey() in ui.collapsed
    if (expandable && !ui.privacy) {
      item(key = "mesh-group-header:" + section.group.stableKey()) {
        TagGroupHeader(section, closed, !ui.searching) { ui.toggleGroup(section.group) }
      }
    }
    if (!closed) items(section.ids, key = { id -> section.rowKey(id) }) { id ->
      ui.nodes[id]?.let { row(it, section.rowKey(id)) }
    }
  }
}

/** Optional action for the existing peer dropdown/detail rather than adding another crowded toolbar.
 * Uses the same profile-scoped FavoritesManager, not a separate pin list.
 */
@Composable
internal fun FavoritePeerAction(ui: DeviceGroupUi, node: Tailcfg.Node, local: Boolean) {
  if (!ui.canFavorite || ui.privacy || local) return
  val pinned = node.StableID in ui.favoriteIds
  TextButton(onClick = { ui.toggleFavorite(node) }) {
    Icon(if (pinned) Icons.Filled.FilledStar else Icons.Outlined.OutlineStar, null,
        Modifier.size(18.dp), tint = if (pinned) MaterialTheme.colorScheme.secondary
        else MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.width(6.dp))
    Text(stringResource(if (pinned) R.string.mesh_group_unfavorite else R.string.mesh_group_favorite))
  }
}
