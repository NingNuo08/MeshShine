// SPDX-License-Identifier: BSD-3-Clause
package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.components.ListItemText
import com.tailscale.ipn.ui.theme.AppTheme

/**
 * Read-only help. Intended as a non-TV SettingsScreen row.
 * No permission prompts, account/device data, network calls or application navigation.
 */
@Composable
internal fun MeshFeatureGuideEntry() {
  var showGuide by rememberSaveable { mutableStateOf(false) }
  ListItemText(
      titleRes = R.string.mesh_guide_title,
      onClick = { showGuide = true },
  )
  if (showGuide) MeshFeatureGuideDialog { showGuide = false }
}

@Composable
internal fun MeshFeatureGuideDialog(onDismiss: () -> Unit) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = {
        Text(
            stringResource(R.string.mesh_guide_title),
            modifier = Modifier.semantics { heading() },
        )
      },
      text = {
        MeshFeatureGuideContent(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        )
      },
      confirmButton = {
        TextButton(onClick = onDismiss) {
          Text(stringResource(R.string.mesh_link_close))
        }
      },
  )
}

private val guideSections = listOf(
    R.string.mesh_nav_home to R.string.mesh_guide_overview,
    R.string.dash_devices to R.string.mesh_guide_devices,
    R.string.mesh_group_by_tag to R.string.mesh_guide_groups,
    R.string.alert_title to R.string.alert_scope_explanation,
    R.string.net_diag_title to R.string.net_diag_readonly,
    R.string.dash_map to R.string.mesh_guide_map,
    R.string.dash_events to R.string.mesh_guide_events,
    R.string.taildrop_file_transfers to R.string.mesh_guide_taildrop,
    R.string.mesh_guide_link_title to R.string.mesh_guide_link,
    R.string.dash_hide to R.string.mesh_guide_privacy,
    R.string.client_check to R.string.mesh_guide_updates,
    R.string.pulse_title to R.string.mesh_guide_widget,
    R.string.mesh_guide_language_title to R.string.mesh_guide_language,
)

/** No fixed heights, line limits, side effects or stacked actions; the parent owns scrolling. */
@Composable
internal fun MeshFeatureGuideContent(modifier: Modifier = Modifier) {
  val c = MaterialTheme.colorScheme
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
    Text(
        stringResource(R.string.mesh_guide_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = c.onSurfaceVariant,
    )
    guideSections.forEach { (title, body) ->
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(title),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = c.onSurface,
        )
        Text(
            stringResource(body),
            style = MaterialTheme.typography.bodyMedium,
            color = c.onSurfaceVariant,
        )
      }
    }
  }
}

// A narrow, enlarged-text host preview. It is not a screenshot test or a real device claim.
@Preview(widthDp = 320, heightDp = 640, fontScale = 2f, locale = "de")
@Composable
private fun FeatureGuidePreview() {
  AppTheme {
    Surface {
      MeshFeatureGuideContent(
          Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp)
      )
    }
  }
}
