package com.tailscale.ipn.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.viewModel.IpnViewModel.NodeState

/** Shared visual primitives; never own a connection or routing decision. */
internal object MeshStyle {
  val edge = 24.dp
  val gap = 8.dp
  val cardRadius = 22.dp
  val controlRadius = 16.dp
  val rowRadius = 18.dp
  val brandBackground = Color(0xFF080808)
  val cardShape get() = RoundedCornerShape(cardRadius)
  val controlShape get() = RoundedCornerShape(controlRadius)
  val rowShape get() = RoundedCornerShape(rowRadius)
}

@Composable
internal fun MeshCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable () -> Unit
) {
  val c = MaterialTheme.colorScheme
  Surface(
      modifier = modifier,
      color = c.surface,
      shape = MeshStyle.cardShape,
      border = BorderStroke(1.dp, accent?.copy(alpha = .40f) ?: c.outlineVariant),
      content = content
  )
}

@Composable
internal fun BrandMark(modifier: Modifier = Modifier, framed: Boolean = true) {
  Box(
      if (framed) modifier.clip(MeshStyle.controlShape).background(MeshStyle.brandBackground) else modifier,
      contentAlignment = Alignment.Center
  ) {
    Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize().scale(if (framed) 1.25f else 1.52f),
        colorFilter = if(framed) null else ColorFilter.tint(MaterialTheme.colorScheme.onSurface))
  }
}

@Composable
internal fun StatusTag(label: String, accent: Color, modifier: Modifier = Modifier) {
  Row(
      modifier.clip(RoundedCornerShape(50)).background(accent.copy(alpha = .11f))
          .padding(horizontal = 10.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically
  ) {
    Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(accent))
    Text(label, style = MaterialTheme.typography.labelMedium, color = accent)
  }
}

internal enum class ExitTone { Neutral, Active, Serving, Unavailable }

/** Presentation of the existing NodeState only; action labels match the upstream controls. */
internal data class ExitPresentation(val statusText: Int, val actionText: Int?, val tone: ExitTone)

internal fun exitPresentation(state: NodeState): ExitPresentation = when (state) {
  NodeState.NONE -> ExitPresentation(R.string.mesh_exit_direct, null, ExitTone.Neutral)
  NodeState.ACTIVE_AND_RUNNING ->
    ExitPresentation(R.string.mesh_exit_active, R.string.disable, ExitTone.Active)
  NodeState.ACTIVE_NOT_RUNNING ->
    ExitPresentation(R.string.mesh_exit_inactive, R.string.enable, ExitTone.Neutral)
  NodeState.RUNNING_AS_EXIT_NODE ->
    ExitPresentation(R.string.mesh_exit_serving, R.string.stop, ExitTone.Serving)
  NodeState.OFFLINE_DISABLED ->
    ExitPresentation(R.string.mesh_exit_unavailable, R.string.enable, ExitTone.Unavailable)
  NodeState.OFFLINE_ENABLED, NodeState.OFFLINE_MDM ->
    ExitPresentation(R.string.mesh_exit_unavailable, R.string.disable, ExitTone.Unavailable)
}

/** The same privacy label rule applies before and after a connection. Never use as a network ID. */
internal fun visibleTailnetName(name: String?, masked: Boolean): String? =
    if (masked) null else name

/** Only Overview owns a full connection card; other pages keep a compact rail. */
internal fun showsCompactConnection(tab: Int, firstVisibleItemIndex: Int): Boolean =
    tab != 0 || firstVisibleItemIndex > 0

/** Keep the brand and account in their own row when controls would consume the available width. */
internal fun stacksHeaderControls(widthDp: Float, fontScale: Float): Boolean =
    widthDp < 300f || fontScale >= 1.25f

internal fun dashboardActionColor(colors: ColorScheme): Color = colors.onPrimaryContainer

internal fun dashboardEventColor(colors: ColorScheme, kind: MeshEventKind): Color = when (kind) {
  MeshEventKind.Online -> colors.secondary
  MeshEventKind.Offline, MeshEventKind.Failure -> colors.onErrorContainer
  MeshEventKind.Measurement -> colors.tertiary
}

/** Null means there is no comparable counter pair yet, not a measured zero. */
internal fun comparableRateTotal(rates: Collection<FlowRate>): FlowRate? =
    rates.reduceOrNull { accumulated, rate -> accumulated + rate }

/** Small action text on a MeshCard uses the contrasting theme foreground, not primary fill. */
internal fun exitActionColor(colors: ColorScheme): Color = colors.onPrimaryContainer

internal fun exitStatusColor(colors: ColorScheme, tone: ExitTone): Color = when (tone) {
  ExitTone.Unavailable -> colors.onErrorContainer
  ExitTone.Active -> colors.secondary
  ExitTone.Serving -> colors.tertiary
  ExitTone.Neutral -> colors.onSurfaceVariant
}
