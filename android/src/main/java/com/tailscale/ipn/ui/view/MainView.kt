// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause
package com.tailscale.ipn.ui.view

import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.tailscale.ipn.App
import com.tailscale.ipn.R
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.mdm.ShowHide
import com.tailscale.ipn.ui.Links
import com.tailscale.ipn.ui.dashboard.BrandMark
import com.tailscale.ipn.ui.dashboard.DetailPrivacy
import com.tailscale.ipn.ui.dashboard.MeshCard
import com.tailscale.ipn.ui.dashboard.MeshStyle
import com.tailscale.ipn.ui.dashboard.StatusTag
import com.tailscale.ipn.ui.dashboard.PulseWidget
import com.tailscale.ipn.ui.dashboard.exitActionColor
import com.tailscale.ipn.ui.dashboard.exitStatusColor
import com.tailscale.ipn.ui.dashboard.glyph
import com.tailscale.ipn.ui.dashboard.visibleTailnetName
import com.tailscale.ipn.ui.dashboard.exitPresentation
import com.tailscale.ipn.ui.model.Ipn
import com.tailscale.ipn.ui.model.IpnLocal
import com.tailscale.ipn.ui.model.Netmap
import com.tailscale.ipn.ui.model.Permissions
import com.tailscale.ipn.ui.model.Tailcfg
import com.tailscale.ipn.ui.theme.customErrorContainer
import com.tailscale.ipn.ui.theme.disabled
import com.tailscale.ipn.ui.theme.errorButton
import com.tailscale.ipn.ui.theme.errorListItem
import com.tailscale.ipn.ui.theme.exitNodeToggleButton
import com.tailscale.ipn.ui.theme.listItem
import com.tailscale.ipn.ui.theme.minTextSize
import com.tailscale.ipn.ui.theme.primaryListItem
import com.tailscale.ipn.ui.theme.searchBarColors
import com.tailscale.ipn.ui.theme.secondaryButton
import com.tailscale.ipn.ui.theme.short
import com.tailscale.ipn.ui.theme.surfaceContainerListItem
import com.tailscale.ipn.ui.theme.warningButton
import com.tailscale.ipn.ui.theme.warningListItem
import com.tailscale.ipn.ui.util.AndroidTVUtil.isAndroidTV
import com.tailscale.ipn.ui.util.AutoResizingText
import com.tailscale.ipn.ui.util.Lists
import com.tailscale.ipn.ui.util.LoadingIndicator
import com.tailscale.ipn.ui.util.PeerSet
import com.tailscale.ipn.ui.util.PeerSet.Companion.FAVORITES_ID
import com.tailscale.ipn.ui.util.itemsWithDividers
import com.tailscale.ipn.ui.util.set
import com.tailscale.ipn.ui.viewModel.AppViewModel
import com.tailscale.ipn.ui.viewModel.IpnViewModel.NodeState
import com.tailscale.ipn.ui.viewModel.MainViewModel
import com.tailscale.ipn.util.FeatureFlags
import kotlinx.coroutines.flow.emptyFlow

// Navigation actions for the MainView
data class MainViewNavigation(
    val onNavigateToSettings: () -> Unit,
    val onNavigateToPeerDetails: (Tailcfg.Node) -> Unit,
    val onNavigateToExitNodes: () -> Unit,
    val onNavigateToHealth: () -> Unit,
    val onNavigateToSearch: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainView(
    loginAtUrl: (String) -> Unit,
    navigation: MainViewNavigation,
    viewModel: MainViewModel,
) {
  val currentPingDevice by viewModel.pingViewModel.peer.collectAsState()
  val healthIcon by viewModel.healthIcon.collectAsState()
  val state by viewModel.ipnState.collectAsState()
  val phone = !isAndroidTV()

  LoadingIndicator.Wrap {
    Scaffold(contentWindowInsets = WindowInsets.statusBars) { paddingInsets ->
      val scroll = rememberScrollState()
      Column(
          modifier = Modifier.fillMaxWidth().padding(paddingInsets).then(
              if (phone && state != Ipn.State.Running) Modifier.fillMaxHeight().verticalScroll(scroll)
              else Modifier
          ),
          verticalArrangement = Arrangement.Center,
      ) {
        val isPrepared by viewModel.isVpnPrepared.collectAsState()
        val isOn by viewModel.vpnToggleState.collectAsState()
        val user by viewModel.loggedInUser.collectAsState()
        val stateVal by viewModel.stateRes.collectAsState(initial = R.string.placeholder)
        val stateStr = stringResource(id = stateVal)
        val netmap by viewModel.netmap.collectAsState()
        val showExitNodePicker by MDMSettings.exitNodesPicker.flow.collectAsState()
        val disableToggle by MDMSettings.forceEnabled.flow.collectAsState()
        val isToggleInProgress by viewModel.isToggleInProgress.collectAsState()
        val showKeyExpiry by viewModel.showExpiry.collectAsState()

        val privacyContext = androidx.compose.ui.platform.LocalContext.current
        var privateMode by remember(privacyContext) {
          mutableStateOf(DetailPrivacy.isHidden(privacyContext))
        }
        val hideHeader = (isAndroidTV() && state == Ipn.State.NeedsLogin)
        val toggleEnabled = !disableToggle.value && !isToggleInProgress
        val toggleVpn: (Boolean) -> Unit = { desiredState -> viewModel.toggleVpn(desiredState) }
        val togglePrivacy: () -> Unit = {
          val hide = !privateMode
          PulseWidget.privacy(privacyContext, hide)
          privateMode = hide
          viewModel.hidePeerDropdownMenu()
        }
        val phoneHeader: @Composable () -> Unit = {
          MeshConnectionHeader(
              tailnet = visibleTailnetName(user?.NetworkProfile?.tailnetNameForDisplay(), privateMode),
              stateLabel = stateStr,
              running = state == Ipn.State.Running,
              warning = healthIcon,
              checked = isOn,
              enabled = toggleEnabled,
              masked = privateMode,
              onToggle = toggleVpn,
              onMask = togglePrivacy,
              onSettings = navigation.onNavigateToSettings,
              onHealth = navigation.onNavigateToHealth,
          )
        }
        val compactHeader: @Composable () -> Unit = {
          MeshCompactConnectionHeader(
              stateLabel = stateStr,
              running = state == Ipn.State.Running,
              checked = isOn,
              enabled = toggleEnabled,
              masked = privateMode,
              onToggle = toggleVpn,
              onMask = togglePrivacy,
          )
        }
        if (phone) {
          // Running content scrolls its header as part of the dashboard, so small heights
          // and large fonts do not leave the rest of the screen inaccessible.
          if (state != Ipn.State.Running) phoneHeader()
        } else ListItem(
            colors = MaterialTheme.colorScheme.surfaceContainerListItem,
            leadingContent = {
              if (!hideHeader) {
                val purpose = stringResource(R.string.mesh_vpn_switch)
                TintedSwitch(
                    checked = isOn,
                    modifier = Modifier.semantics { contentDescription = purpose },
                    enabled =
                        !disableToggle.value &&
                            !isToggleInProgress, // Disable switch if toggle is in progress
                    onCheckedChange = { desiredState -> viewModel.toggleVpn(desiredState) },
                )
              }
            },
            headlineContent = {
              user?.NetworkProfile?.tailnetNameForDisplay()?.let { domain ->
                AutoResizingText(
                    text = visibleTailnetName(domain, privateMode) ?: stringResource(R.string.mesh_brand_name),
                    style = MaterialTheme.typography.titleMedium.short,
                    minFontSize = MaterialTheme.typography.minTextSize,
                    overflow = TextOverflow.Ellipsis,
                )
              }
            },
            supportingContent = {
              if (!hideHeader) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Text(text = stateStr, style = MaterialTheme.typography.bodyMedium.short)
                  healthIcon?.let {
                    Spacer(modifier = Modifier.size(4.dp))
                    IconButton(
                        onClick = { navigation.onNavigateToHealth() },
                        modifier = Modifier.size(16.dp),
                    ) {
                      Icon(
                          painterResource(id = it),
                          contentDescription = null,
                          modifier = Modifier.size(16.dp),
                          tint = MaterialTheme.colorScheme.error,
                      )
                    }
                  }
                }
              }
            },
            trailingContent = {
              Box(modifier = Modifier.padding(8.dp), contentAlignment = Alignment.CenterEnd) {
                when (if (isAndroidTV()) user else null) {
                  null -> SettingsButton { navigation.onNavigateToSettings() }
                  else -> {
                    Avatar(
                        profile = user,
                        size = 36,
                        isTv = isAndroidTV(),
                        { navigation.onNavigateToSettings() },
                        isFocusable = true,
                    )
                  }
                }
              }
            },
        )
        when (state) {
          Ipn.State.Running -> {
            viewModel.maybeRequestVpnPermission()
            LaunchVpnPermissionIfNeeded(viewModel)
            PromptForMissingPermissions(viewModel)

            val pending by viewModel.pendingTaildrop.pendingItems.collectAsState()
            val controls: @Composable (Boolean) -> Unit = { masked ->
            if (showKeyExpiry) {
              netmap?.let { ExpiryNotification(netmap = it, action = { viewModel.login() }) }
            }
            if (!masked && showExitNodePicker.value == ShowHide.Show) {
              ExitNodeStatus(
                  navAction = navigation.onNavigateToExitNodes,
                  viewModel = viewModel,
              )
            }
            if (pending.isNotEmpty()) {
              TaildropBannerView(viewModel = viewModel.pendingTaildrop)
            }
            }
            if (!isAndroidTV()) {
              PhoneDashboard(viewModel, navigation, privateMode, phoneHeader, compactHeader, controls)
            } else {
              controls(false)
            PeerList(
                viewModel = viewModel,
                onNavigateToPeerDetails = navigation.onNavigateToPeerDetails,
                onSearchBarClick = navigation.onNavigateToSearch,
                onSearch = { viewModel.searchPeers(it) },
            )
            }
          }
          Ipn.State.NoState,
          Ipn.State.Starting -> StartingView()
          else -> {
            ConnectView(
                state,
                isPrepared,
                // If Tailscale is stopping, don't automatically restart; wait for user to take
                // action (eg, if the user connected to another VPN).
                state != Ipn.State.Stopping,
                user,
                { viewModel.toggleVpn(desiredState = !isOn) },
                { viewModel.login() },
                loginAtUrl,
                netmap?.SelfNode,
                { viewModel.showVPNPermissionLauncherIfUnauthorized() },
                masked = privateMode,
            )
          }
        }
      }
      currentPingDevice?.let { _ ->
        ModalBottomSheet(
            onDismissRequest = { viewModel.onPingDismissal() },
            sheetState =
                rememberModalBottomSheetState(
                    skipPartiallyExpanded = true,
                ),
        ) {
          PingView(model = viewModel.pingViewModel)
        }
      }
      val showPendingSheet by
          viewModel.pendingTaildrop.isPresentingPendingItemsList.collectAsState()
      if (showPendingSheet) {
        ModalBottomSheet(
            onDismissRequest = {
              viewModel.pendingTaildrop.isPresentingPendingItemsList.value = false
            }
        ) {
          InlineShareListSheet(viewModel = viewModel.pendingTaildrop)
        }
      }
    }
  }
}

@Composable
private fun MeshConnectionHeader(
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
      val stacked = maxWidth < 280.dp || LocalDensity.current.fontScale >= 1.3f
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          BrandMark(Modifier.size(38.dp))
          Column(Modifier.weight(1f).padding(start = 8.dp, end = 4.dp)) {
            Text(stringResource(R.string.mesh_brand_name),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                maxLines = if (stacked) 2 else 1, overflow = TextOverflow.Ellipsis)
            tailnet?.let {
              Text(it, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant,
                  maxLines = if (stacked) 2 else 1, overflow = TextOverflow.Ellipsis)
            }
          }
          if (!stacked) MeshHeaderActions(masked, warning, onMask, onHealth, onSettings)
        }
        if (stacked) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
          MeshHeaderActions(masked, warning, onMask, onHealth, onSettings)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.weight(1f).padding(end = 8.dp)) {
            StatusTag(stateLabel, if (running) c.secondary else c.onSurfaceVariant)
          }
          MeshVpnSwitch(checked, enabled, onToggle)
        }
      }
    }
  }
}

/** Compact rail appears only after the full card has left the viewport. It occupies layout space. */
@Composable
private fun MeshCompactConnectionHeader(
    stateLabel: String,
    running: Boolean,
    checked: Boolean,
    enabled: Boolean,
    masked: Boolean,
    onToggle: (Boolean) -> Unit,
    onMask: () -> Unit,
) {
  val c = MaterialTheme.colorScheme
  val accent = if (running) c.secondary else c.onSurfaceVariant
  Surface(color = c.surface) {
    Column {
      Row(
          Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(accent))
        Text(
            stateLabel,
            Modifier.weight(1f).padding(horizontal = 8.dp),
            color = c.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        MeshPrivacyAction(masked, onMask)
        MeshVpnSwitch(checked, enabled, onToggle)
      }
      HorizontalDivider(color = c.outlineVariant)
    }
  }
}

@Composable
private fun MeshVpnSwitch(checked: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit) {
  val purpose = stringResource(R.string.mesh_vpn_switch)
  TintedSwitch(
      checked = checked,
      enabled = enabled,
      onCheckedChange = onToggle,
      modifier = Modifier.semantics { contentDescription = purpose },
  )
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
private fun MeshHeaderActions(
    masked: Boolean,
    warning: Int?,
    onMask: () -> Unit,
    onHealth: () -> Unit,
    onSettings: () -> Unit,
) {
  val c = MaterialTheme.colorScheme
  MeshPrivacyAction(masked, onMask)
  IconButton(onClick = onHealth) {
    if (warning != null) {
      Icon(painterResource(warning), stringResource(R.string.health_warnings), tint = c.error)
    } else {
      Icon(Icons.Outlined.Notifications, stringResource(R.string.health_warnings),
          tint = c.onSurfaceVariant)
    }
  }
  SettingsButton(onSettings)
}

@Composable
fun TaildropDirectoryPickerPrompt() {
  val uriHandler = LocalUriHandler.current
  Column(
      verticalArrangement = Arrangement.spacedBy(8.dp),
      horizontalAlignment = Alignment.Start,
  ) {
    Text(text = stringResource(id = R.string.taildrop_directory_picker_body))
    Text(
        text = stringResource(id = R.string.taildrop_directory_picker_info),
        modifier = Modifier.clickable { uriHandler.openUri(Links.TAILDROP_KB_URL) },
        color = MaterialTheme.colorScheme.primary,
        textDecoration = TextDecoration.Underline,
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun TaildropDirectoryPickerPromptPreview() {
  TaildropDirectoryPickerPrompt()
}

@Composable
private fun LaunchVpnPermissionIfNeeded(viewModel: MainViewModel) {
  val lifecycleOwner = LocalLifecycleOwner.current
  val shouldRequest by viewModel.requestVpnPermission.collectAsState()
  LaunchedEffect(shouldRequest) {
    if (!shouldRequest) return@LaunchedEffect
    // Defer showing permission launcher until activity is resumed to avoid silent RESULT_CANCELED
    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      viewModel.showVPNPermissionLauncherIfUnauthorized()
    }
  }
}

@Composable
private fun ExitNodeStatus(navAction: () -> Unit, viewModel: MainViewModel) {
  val nodeState by viewModel.nodeState.collectAsState()
  val maybePrefs by viewModel.prefs.collectAsState()
  val netmap by viewModel.netmap.collectAsState()
  val managedByOrganization by viewModel.managedByOrganization.collectAsState()
  // There's nothing to render if we haven't loaded the prefs yet
  val prefs = maybePrefs ?: return
  // The activeExitNode is the source of truth.  The selectedExitNode is only relevant if we
  // don't have an active node.
  val chosenExitNodeId = prefs.activeExitNodeID ?: prefs.selectedExitNodeID
  val exitNodePeer = chosenExitNodeId?.let { id -> netmap?.Peers?.find { it.StableID == id } }
  val name = exitNodePeer?.exitNodeName

  if (!isAndroidTV()) {
    MeshExitCard(
        nodeState, name, navAction,
        managedByOrganization.value?.let { stringResource(R.string.exit_node_offline_mdm_orgname, it) }
            ?: stringResource(R.string.exit_node_offline_mdm),
        onToggle = {
          if (nodeState == NodeState.RUNNING_AS_EXIT_NODE) viewModel.setRunningExitNode(false)
          else viewModel.toggleExitNode()
        },
    )
    return
  }

  Box(
      modifier =
          Modifier.fillMaxWidth().background(color = MaterialTheme.colorScheme.surfaceContainer)
  ) {
    if (nodeState == NodeState.OFFLINE_MDM) {
      Box(
          modifier =
              Modifier.padding(start = 16.dp, end = 16.dp, top = 56.dp, bottom = 16.dp)
                  .clip(shape = RoundedCornerShape(10.dp, 10.dp, 10.dp, 10.dp))
                  .background(MaterialTheme.colorScheme.customErrorContainer)
                  .fillMaxWidth()
                  .align(Alignment.TopCenter)
      ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 36.dp, bottom = 16.dp)
        ) {
          Text(
              text =
                  managedByOrganization.value?.let {
                    stringResource(R.string.exit_node_offline_mdm_orgname, it)
                  } ?: stringResource(R.string.exit_node_offline_mdm),
              style = MaterialTheme.typography.bodyMedium,
              color = Color.White,
          )
        }
      }
    }
    Box(
        modifier =
            Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)
                .clip(shape = RoundedCornerShape(10.dp, 10.dp, 10.dp, 10.dp))
                .fillMaxWidth()
    ) {
      ListItem(
          modifier = Modifier.clickable { navAction() },
          colors =
              when (nodeState) {
                NodeState.ACTIVE_AND_RUNNING -> MaterialTheme.colorScheme.primaryListItem
                NodeState.ACTIVE_NOT_RUNNING -> MaterialTheme.colorScheme.listItem
                NodeState.RUNNING_AS_EXIT_NODE -> MaterialTheme.colorScheme.warningListItem
                NodeState.OFFLINE_ENABLED -> MaterialTheme.colorScheme.errorListItem
                NodeState.OFFLINE_DISABLED -> MaterialTheme.colorScheme.errorListItem
                NodeState.OFFLINE_MDM -> MaterialTheme.colorScheme.errorListItem
                else -> ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
              },
          overlineContent = {
            Text(
                text =
                    if (
                        nodeState == NodeState.OFFLINE_ENABLED ||
                            nodeState == NodeState.OFFLINE_DISABLED ||
                            nodeState == NodeState.OFFLINE_MDM
                    )
                        stringResource(R.string.exit_node_offline)
                    else stringResource(R.string.exit_node),
                style = MaterialTheme.typography.bodySmall,
            )
          },
          headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(
                  text =
                      when (nodeState) {
                        NodeState.NONE -> stringResource(id = R.string.none)
                        NodeState.RUNNING_AS_EXIT_NODE ->
                            stringResource(id = R.string.running_exit_node)
                        else -> name ?: ""
                      },
                  style = MaterialTheme.typography.bodyMedium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
              )
              Icon(
                  imageVector = Icons.Outlined.ArrowDropDown,
                  contentDescription = null,
                  tint =
                      if (nodeState == NodeState.NONE) MaterialTheme.colorScheme.onSurfaceVariant
                      else MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f),
              )
            }
          },
          trailingContent = {
            if (nodeState != NodeState.NONE) {
              Button(
                  colors =
                      when (nodeState) {
                        NodeState.OFFLINE_ENABLED -> MaterialTheme.colorScheme.errorButton
                        NodeState.OFFLINE_DISABLED -> MaterialTheme.colorScheme.errorButton
                        NodeState.OFFLINE_MDM -> MaterialTheme.colorScheme.errorButton
                        NodeState.RUNNING_AS_EXIT_NODE -> MaterialTheme.colorScheme.warningButton
                        NodeState.ACTIVE_NOT_RUNNING ->
                            MaterialTheme.colorScheme.exitNodeToggleButton
                        else -> MaterialTheme.colorScheme.secondaryButton
                      },
                  onClick = {
                    if (nodeState == NodeState.RUNNING_AS_EXIT_NODE)
                        viewModel.setRunningExitNode(false)
                    else viewModel.toggleExitNode()
                  },
              ) {
                Text(
                    when (nodeState) {
                      NodeState.OFFLINE_DISABLED -> stringResource(id = R.string.enable)
                      NodeState.ACTIVE_NOT_RUNNING -> stringResource(id = R.string.enable)
                      NodeState.RUNNING_AS_EXIT_NODE -> stringResource(id = R.string.stop)
                      else -> stringResource(id = R.string.disable)
                    }
                )
              }
            }
          },
      )
    }
  }
}

@Composable
private fun MeshExitCard(
    state: NodeState,
    name: String?,
    onOpen: () -> Unit,
    mdmWarning: String,
    onToggle: () -> Unit,
) {
  val c = MaterialTheme.colorScheme
  val presentation = exitPresentation(state)
  val accent = exitStatusColor(c, presentation.tone)
  val title = when (state) {
    NodeState.NONE -> stringResource(R.string.none)
    NodeState.RUNNING_AS_EXIT_NODE -> stringResource(R.string.running_exit_node)
    else -> name ?: stringResource(R.string.dash_unknown)
  }
  MeshCard(Modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge, vertical = 6.dp), accent) {
    Column(Modifier.clickable(onClick = onOpen).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(stringResource(R.string.exit_node), style = MaterialTheme.typography.labelLarge,
              color = c.onSurfaceVariant)
          Text(title, style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Outlined.ArrowDropDown, null, tint = c.onSurfaceVariant)
      }
      Row(verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween) {
        Box(Modifier.weight(1f)) { StatusTag(stringResource(presentation.statusText), accent) }
        presentation.actionText?.let { actionText ->
          TextButton(
              onClick = onToggle,
              colors = ButtonDefaults.textButtonColors(contentColor = exitActionColor(c)),
          ) { Text(stringResource(actionText)) }
        }
      }
      if (state == NodeState.OFFLINE_MDM) {
        Text(mdmWarning, style = MaterialTheme.typography.bodySmall, color = c.onErrorContainer)
      }
    }
  }
}

@Composable
private fun SettingsButton(action: () -> Unit) {
  IconButton(modifier = Modifier.size(48.dp), onClick = { action() }) {
    Icon(
        Icons.Outlined.Settings,
        contentDescription = stringResource(R.string.settings_title),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun StartingView() {
  Column(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    BrandMark(Modifier.size(72.dp))
    Spacer(Modifier.height(16.dp))
    androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp))
  }
}

@Composable
fun ConnectView(
    state: Ipn.State,
    isPrepared: Boolean,
    shouldStartAutomatically: Boolean,
    user: IpnLocal.LoginProfile?,
    connectAction: () -> Unit,
    loginAction: () -> Unit,
    loginAtUrlAction: (String) -> Unit,
    selfNode: Tailcfg.Node?,
    showVPNPermissionLauncher: () -> Unit,
    masked: Boolean = false,
) {
  LaunchedEffect(isPrepared) {
    if (!isPrepared && shouldStartAutomatically) {
      showVPNPermissionLauncher()
    }
  }

  Row(
      horizontalArrangement = Arrangement.Center,
      modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
          modifier = Modifier.padding(8.dp).fillMaxWidth(0.7f).fillMaxHeight(),
          verticalArrangement =
              Arrangement.spacedBy(
                  8.dp,
                  alignment = Alignment.CenterVertically,
              ),
          horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        if (!isPrepared) {
          BrandMark(Modifier.size(76.dp))
          Spacer(modifier = Modifier.size(1.dp))
          Text(
              text = stringResource(id = R.string.mesh_welcome),
              style = MaterialTheme.typography.titleMedium,
              textAlign = TextAlign.Center,
          )
          Text(
              stringResource(R.string.give_permissions),
              style = MaterialTheme.typography.titleSmall,
              textAlign = TextAlign.Center,
          )
          Spacer(modifier = Modifier.size(1.dp))
          PrimaryActionButton(onClick = connectAction) {
            Text(
                text = stringResource(id = R.string.connect),
                fontSize = MaterialTheme.typography.titleMedium.fontSize,
            )
          }
        } else if (state == Ipn.State.NeedsMachineAuth) {
          Icon(
              modifier = Modifier.size(40.dp),
              imageVector = Icons.Outlined.Lock,
              contentDescription = stringResource(R.string.machine_auth_required),
          )
          Text(
              text = stringResource(id = R.string.machine_auth_required),
              style = MaterialTheme.typography.titleMedium,
              textAlign = TextAlign.Center,
          )
          Text(
              text = stringResource(id = R.string.machine_auth_explainer),
              style = MaterialTheme.typography.bodyMedium,
              textAlign = TextAlign.Center,
          )
          Spacer(modifier = Modifier.size(1.dp))

          selfNode?.let {
            PrimaryActionButton(onClick = { loginAtUrlAction(it.nodeAdminUrl) }) {
              Text(
                  text = stringResource(id = R.string.open_admin_console),
                  fontSize = MaterialTheme.typography.titleMedium.fontSize,
              )
            }
          }
        } else if (state != Ipn.State.NeedsLogin && user != null && !user.isEmpty()) {
          Icon(
              painter = painterResource(id = R.drawable.power),
              contentDescription = null,
              modifier = Modifier.size(40.dp),
              tint = MaterialTheme.colorScheme.disabled,
          )
          Text(
              text = stringResource(id = R.string.not_connected),
              fontSize = MaterialTheme.typography.titleMedium.fontSize,
              fontWeight = FontWeight.SemiBold,
              textAlign = TextAlign.Center,
              fontFamily = MaterialTheme.typography.titleMedium.fontFamily,
          )
          Text(
              if (masked) AnnotatedString(stringResource(R.string.mesh_connect_private))
              else buildAnnotatedString {
                append(stringResource(id = R.string.connect_to_tailnet_prefix))
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(visibleTailnetName(user.NetworkProfile?.tailnetNameForDisplay(), masked).orEmpty())
                pop()
                append(stringResource(id = R.string.connect_to_tailnet_suffix))
              },
              fontSize = MaterialTheme.typography.titleMedium.fontSize,
              fontWeight = FontWeight.Normal,
              textAlign = TextAlign.Center,
          )
          Spacer(modifier = Modifier.size(1.dp))
          PrimaryActionButton(onClick = connectAction) {
            Text(
                text = stringResource(id = R.string.connect),
                fontSize = MaterialTheme.typography.titleMedium.fontSize,
            )
          }
        } else {
          BrandMark(Modifier.size(76.dp))
          Spacer(modifier = Modifier.size(1.dp))
          Text(
              text = stringResource(id = R.string.mesh_welcome),
              style = MaterialTheme.typography.titleMedium,
              textAlign = TextAlign.Center,
          )
          Text(
              stringResource(R.string.login_to_join_your_tailnet),
              style = MaterialTheme.typography.titleSmall,
              textAlign = TextAlign.Center,
          )
          Spacer(modifier = Modifier.size(1.dp))
          PrimaryActionButton(onClick = loginAction) {
            Text(
                text = stringResource(id = R.string.log_in),
                fontSize = MaterialTheme.typography.titleMedium.fontSize,
            )
          }
        }
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun ConnectViewPreview() {
  var isPrepared by remember { mutableStateOf(false) }
  var showUser by remember { mutableStateOf(false) }
  var showNode by remember { mutableStateOf(false) }
  var showState by remember { mutableStateOf(false) }
  var state by remember { mutableStateOf(Ipn.State.NoState) }
  val user =
      IpnLocal.LoginProfile(
          ID = "id",
          Name = "name",
          Key = "key",
          UserProfile = Tailcfg.UserProfile(ID = -1),
          NetworkProfile = null,
          LocalUserID = "id",
          ControlURL = null,
      )

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) {
      Button(onClick = { isPrepared = !isPrepared }) { Text("Prepared: $isPrepared") }
      Button(onClick = { showState = true }) {
        Text("State: $state")
        DropdownMenu(expanded = showState, onDismissRequest = { showState = false }) {
          Ipn.State.entries.forEach { entry ->
            DropdownMenuItem(text = { Text("$entry") }, onClick = { state = entry })
          }
        }
      }
      Button(onClick = { showUser = !showUser }) { Text("User: $showUser") }
      Button(onClick = { showNode = !showNode }) { Text("Node: $showNode") }
    }

    ConnectView(
        state = state,
        isPrepared = isPrepared,
        shouldStartAutomatically = false,
        user = if (showUser) user else null,
        connectAction = {},
        loginAction = {},
        loginAtUrlAction = {},
        selfNode = if (showNode) Tailcfg.Node() else null,
        showVPNPermissionLauncher = {},
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PeerList(
    viewModel: MainViewModel,
    onNavigateToPeerDetails: (Tailcfg.Node) -> Unit,
    onSearchBarClick: () -> Unit,
    onSearch: (String) -> Unit,
) {
  val focusManager = LocalFocusManager.current
  val peerList by viewModel.peers.collectAsState()
  val searchTermStr by viewModel.searchTerm.collectAsState()
  val expandedPeer by viewModel.expandedMenuPeer.collectAsState()
  val netmap by viewModel.netmap.collectAsState()
  val showNoResults by remember {
    derivedStateOf { searchTermStr.isNotEmpty() && peerList.isEmpty() }
  }
  var isSearchFocussed by remember { mutableStateOf(false) }
  var isListFocussed by remember { mutableStateOf(false) }

  // Restrict search to devices running API 33+ (see https://github.com/tailscale/corp/issues/27375)
  val enableSearch = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

  val renderedPeers = peerList.flatMap { peerSet ->
    peerSet.nodes.map { peer -> peerSet.id to peer }
  }
  val duplicateRenderedStableIDs =
      renderedPeers.groupBy { (_, peer) -> peer.StableID }.filterValues { it.size > 1 }
  val duplicateRenderedNodeIDs =
      renderedPeers.groupBy { (_, peer) -> peer.ID }.filterValues { it.size > 1 }

  val netmapPeers = netmap?.Peers.orEmpty()
  val self = netmap?.SelfNode
  val duplicateNetmapStableIDs = netmapPeers.groupBy { it.StableID }.filterValues { it.size > 1 }
  val duplicateNetmapNodeIDs = netmapPeers.groupBy { it.ID }.filterValues { it.size > 1 }
  val selfInPeersByStableID = self != null && netmapPeers.any { it.StableID == self.StableID }
  val selfInPeersByNodeID = self != null && netmapPeers.any { it.ID == self.ID }

  check(duplicateRenderedStableIDs.isEmpty()) {
    buildString {
      append("Duplicate StableIDs in MainView")
      append("; peerSets=${peerList.size}")
      append("; renderedPeers=${renderedPeers.size}")
      append("; netmapPeers=${netmapPeers.size}")
      append("; duplicateRenderedStableIDs=${duplicateRenderedStableIDs.keys}")
      append("; duplicateRenderedNodeIDs=${duplicateRenderedNodeIDs.keys}")
      append("; duplicateNetmapStableIDs=${duplicateNetmapStableIDs.keys}")
      append("; duplicateNetmapNodeIDs=${duplicateNetmapNodeIDs.keys}")
      append("; selfNodeID=${self?.ID}")
      append("; selfStableID=${self?.StableID}")
      append("; selfInPeersByNodeID=$selfInPeersByNodeID")
      append("; selfInPeersByStableID=$selfInPeersByStableID")
      append("; entries=")
      append(
          duplicateRenderedStableIDs.entries.joinToString("|") { (stableID, entries) ->
            "$stableID=[" +
                entries.joinToString(",") { (setUser, peer) ->
                  "nodeID=${peer.ID}" +
                      "/peerUser=${peer.User}" +
                      "/setUser=$setUser" +
                      "/self=${self?.ID == peer.ID}"
                } +
                "]"
          }
      )
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    if (enableSearch && FeatureFlags.isEnabled("enable_new_search")) {
      Search(onSearchBarClick)
    } else {
      if (!isAndroidTV()) {
        Box(
            modifier = Modifier.fillMaxWidth().background(color = MaterialTheme.colorScheme.surface)
        ) {
          OutlinedTextField(
              modifier =
                  Modifier.fillMaxWidth()
                      .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 0.dp)
                      .onFocusChanged { isSearchFocussed = it.isFocused },
              singleLine = true,
              shape = MaterialTheme.shapes.extraLarge,
              colors = MaterialTheme.colorScheme.searchBarColors,
              leadingIcon = {
                Icon(imageVector = Icons.Outlined.Search, contentDescription = "search")
              },
              trailingIcon = {
                if (isSearchFocussed) {
                  IconButton(
                      onClick = {
                        focusManager.clearFocus()
                        onSearch("")
                      }
                  ) {
                    Icon(
                        imageVector =
                            if (searchTermStr.isEmpty()) Icons.Outlined.Close
                            else Icons.Outlined.Clear,
                        contentDescription = "clear search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              },
              placeholder = {
                Text(
                    text = stringResource(id = R.string.search),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                )
              },
              value = searchTermStr,
              onValueChange = { onSearch(it) },
          )
        }
      }
    }

    // Peers display
    LazyColumn(
        modifier =
            Modifier.fillMaxWidth()
                .weight(1f) // LazyColumn gets the remaining vertical space
                .onFocusChanged { isListFocussed = it.isFocused }
                .background(color = MaterialTheme.colorScheme.surface)
                .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
      // Handle case when no results are found
      if (showNoResults) {
        item {
          Spacer(
              Modifier.height(16.dp)
                  .fillMaxSize()
                  .focusable(false)
                  .background(color = MaterialTheme.colorScheme.surface)
          )
          Lists.LargeTitle(
              stringResource(id = R.string.no_results),
              bottomPadding = 8.dp,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.Light,
          )
        }
      }

      // Iterate over peer sets to display them
      peerList.forEachIndexed { idx, peerSet ->
        if (idx != 0) {
          item(key = "user_divider_${peerSet.id}") { Lists.ItemDivider() }
        }
        if (isAndroidTV()) {
          item { NodesSectionHeader(peerSet = peerSet) }
        } else {
          stickyHeader { NodesSectionHeader(peerSet = peerSet) }
        }
        itemsWithDividers(peerSet.nodes, key = { it.StableID }) { peer ->
          ListItem(
              modifier =
                  Modifier.combinedClickable(
                      onClick = { onNavigateToPeerDetails(peer) },
                      onLongClick = { viewModel.expandedMenuPeer.set(peer) },
                  ),
              colors = MaterialTheme.colorScheme.listItem,
              headlineContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Box(
                      modifier =
                          Modifier.padding(top = 2.dp)
                              .size(10.dp)
                              .background(
                                  color = peer.connectedColor(netmap),
                                  shape = RoundedCornerShape(percent = 50),
                              )
                  )
                  Text(
                      text = peer.displayName,
                      style = MaterialTheme.typography.titleMedium,
                  )
                  if (expandedPeer?.StableID == peer.StableID) {
                    DeviceDropdownMenu(
                        viewModel,
                        peer,
                        netmap,
                    )
                  }
                }
              },
              supportingContent = {
                Text(
                    text = peer.Addresses?.first()?.split("/")?.first() ?: "",
                    style =
                        MaterialTheme.typography.bodyMedium.copy(
                            lineHeight = MaterialTheme.typography.titleMedium.lineHeight
                        ),
                )
              },
          )
        }
      }
    }
  }
}

@Composable
fun DeviceDropdownMenu(
    viewModel: MainViewModel,
    peer: Tailcfg.Node,
    netmap: Netmap.NetworkMap?,
) {
  val localClipboardManager = LocalClipboardManager.current
  val favorites by viewModel.favorites.collectAsState()
  val isFavorite = favorites?.isFavoriteDevice(peer.StableID) == true

  DropdownMenu(
      expanded = true,
      onDismissRequest = viewModel::hidePeerDropdownMenu,
  ) {
    netmap?.let { netMap ->
      if (!peer.isSelfNode(netMap)) {
        DropdownMenuItem(
            leadingIcon = {
              Icon(
                  painter = painterResource(R.drawable.sensors_24),
                  contentDescription = null,
              )
            },
            text = { Text(text = stringResource(R.string.ping)) },
            onClick = {
              viewModel.hidePeerDropdownMenu()
              viewModel.startPing(peer)
            },
        )
      }
    }
    DropdownMenuItem(
        leadingIcon = {
          Icon(
              painter = painterResource(R.drawable.clipboard),
              contentDescription = null,
          )
        },
        text = { Text(text = stringResource(R.string.copy_magic_dns_address)) },
        onClick = {
          viewModel.copyMagicDNSAddress(peer, localClipboardManager)
          viewModel.hidePeerDropdownMenu()
        },
    )
    DropdownMenuItem(
        leadingIcon = {
          Icon(
              painter = painterResource(R.drawable.clipboard),
              contentDescription = null,
          )
        },
        text = { Text(text = stringResource(R.string.copy_ipv4_address)) },
        onClick = {
          viewModel.copyIPV4Address(peer, localClipboardManager)
          viewModel.hidePeerDropdownMenu()
        },
    )
    DropdownMenuItem(
        leadingIcon = {
          Icon(
              painter = painterResource(R.drawable.clipboard),
              contentDescription = null,
          )
        },
        text = { Text(text = stringResource(R.string.copy_ipv6_address)) },
        onClick = {
          viewModel.copyIPV6Address(peer, localClipboardManager)
          viewModel.hidePeerDropdownMenu()
        },
    )

    HorizontalDivider()

    DropdownMenuItem(
        leadingIcon = {
          Icon(
              painter = painterResource(if (isFavorite) R.drawable.unpin_24 else R.drawable.pin_24),
              contentDescription = null,
          )
        },
        text = {
          Text(
              text = stringResource(if (isFavorite) R.string.unpin_device else R.string.pin_device)
          )
        },
        onClick = {
          viewModel.togglePin(peer)
          viewModel.hidePeerDropdownMenu()
        },
    )
  }
}

@Composable
fun PeerSet.sectionTitle(): String =
    if (isFavorite) stringResource(id = R.string.pinned_devices)
    else title ?: stringResource(id = R.string.unknown_user)

@Composable
fun NodesSectionHeader(peerSet: PeerSet) {
  Spacer(Modifier.height(16.dp).fillMaxSize().background(color = MaterialTheme.colorScheme.surface))
  Lists.LargeTitle(
      peerSet.sectionTitle(),
      bottomPadding = 8.dp,
      focusable = isAndroidTV(),
      style = MaterialTheme.typography.titleLarge,
      fontWeight = FontWeight.SemiBold,
      leadingIcon =
          if (peerSet.isFavorite) {
            {
              Icon(
                  painter = painterResource(R.drawable.pin_24),
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          } else null,
  )
}

@Preview(showBackground = true)
@Composable
private fun NodesSectionHeaderPreview() {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    NodesSectionHeader(peerSet = PeerSet(FAVORITES_ID, null, nodes = emptyList()))
    NodesSectionHeader(peerSet = PeerSet(1, "Thing", nodes = emptyList()))
  }
}

@Composable
fun ExpiryNotification(netmap: Netmap.NetworkMap, action: () -> Unit = {}) {
  Box(modifier = Modifier.background(color = MaterialTheme.colorScheme.surfaceContainer)) {
    Box(
        modifier =
            Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                .clip(shape = RoundedCornerShape(10.dp, 10.dp, 10.dp, 10.dp))
                .fillMaxWidth()
    ) {
      ListItem(
          modifier = Modifier.clickable { action() },
          colors = MaterialTheme.colorScheme.warningListItem,
          headlineContent = {
            Text(
                netmap.SelfNode.expiryLabel(),
                style = MaterialTheme.typography.titleMedium,
            )
          },
          supportingContent = {
            Text(
                stringResource(id = R.string.keyExpiryExplainer),
                style = MaterialTheme.typography.bodyMedium,
            )
          },
      )
    }
  }
}

@Composable
fun PromptForMissingPermissions(viewModel: MainViewModel) {
  if (viewModel.skipPromptsForAuthKeyLogin()) {
    return
  }
  Permissions.prompt.forEach { (permission, requestPermissions) ->
    ErrorDialog(
        title = permission.title,
        message = permission.description,
        buttonText = R.string._continue,
    ) {
      requestPermissions()
    }
  }
}

@Composable
fun Search(
    onSearchBarClick: () -> Unit, // Callback for navigating to SearchView
    backgroundColor: Color = MaterialTheme.colorScheme.background, // Default background color
) {
  // Prevent multiple taps
  var isNavigating by remember { mutableStateOf(false) }
  Box(
      modifier =
          Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(top = 8.dp)
  ) {
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 16.dp)
                .height(56.dp)
                .clip(MaterialTheme.shapes.extraLarge) // Rounded corners for search bar
                .background(backgroundColor) // Search bar background
                .clickable(enabled = !isNavigating) { // Intercept taps
                  isNavigating = true
                  onSearchBarClick()
                }
                .padding(horizontal = 16.dp) // Internal padding
    ) {
      Row(
          verticalAlignment = Alignment.CenterVertically, // Ensure icon aligns with text
          modifier = Modifier.fillMaxSize(),
      ) {
        // Leading Icon
        Icon(
            imageVector = Icons.Outlined.Search,
            contentDescription = "Search",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 0.dp), // Optional start padding for alignment
        )
        Spacer(modifier = Modifier.width(4.dp))
        // Placeholder Text
        Text(
            text = stringResource(R.string.search_ellipsis),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f), // Ensure text takes up remaining space
        )
      }
    }
  }
}

@Preview
@Composable
fun MainViewPreview() {
  val fakePrompt = emptyFlow<Unit>()
  val appViewModel = AppViewModel(App.get(), fakePrompt)
  val vm = MainViewModel(appViewModel)
  MainView(
      {},
      MainViewNavigation(
          onNavigateToSettings = {},
          onNavigateToPeerDetails = {},
          onNavigateToExitNodes = {},
          onNavigateToHealth = {},
          onNavigateToSearch = {},
      ),
      vm,
  )
}
