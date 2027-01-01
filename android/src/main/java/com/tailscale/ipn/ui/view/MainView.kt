// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause
package com.tailscale.ipn.ui.view

import androidx.compose.foundation.layout.navigationBarsPadding
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import com.tailscale.ipn.ui.dashboard.rememberPageJournal
import com.tailscale.ipn.ui.dashboard.startup.*
import com.tailscale.ipn.ui.dashboard.BrandMark
import com.tailscale.ipn.ui.dashboard.DetailPrivacy
import com.tailscale.ipn.ui.dashboard.MeshCard
import com.tailscale.ipn.ui.dashboard.MeshConnectionHeader
import com.tailscale.ipn.ui.dashboard.MeshConnectionPanel
import com.tailscale.ipn.ui.dashboard.MeshCompactConnectionHeader
import com.tailscale.ipn.ui.dashboard.MeshStyle
import com.tailscale.ipn.ui.dashboard.StatusTag
import com.tailscale.ipn.ui.dashboard.PulseWidget
import com.tailscale.ipn.ui.dashboard.exitActionColor
import com.tailscale.ipn.ui.dashboard.glyph
import com.tailscale.ipn.ui.dashboard.exitStatusColor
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
    val onNavigateToLocalAbout: () -> Unit = {},
    val onNavigateAuthKey: () -> Unit = {},
    val onNavigateCustomControl: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainView(
    loginAtUrl: (String) -> Unit,
    navigation: MainViewNavigation,
    viewModel: MainViewModel,
    startup: StartupPresentation,
    watchedAlertBanner: @Composable () -> Unit = {},
) {
  val currentPingDevice by viewModel.pingViewModel.peer.collectAsState()
  val healthIcon by viewModel.healthIcon.collectAsState()
  val state by viewModel.ipnState.collectAsState()
  val phone = !isAndroidTV()
  val presentationCurrent = !phone || startup.current(viewModel)
  val backend = state.startupBackend()
  val pendingPhone = phone && homeSurface(backend,
      presentationCurrent && startup.accountReady,presentationCurrent && startup.rosterReady,
      presentationCurrent && startup.policyReady) == HomeSurface.Pending
  if (phone) {
    // Preserve upstream auto-permission behavior exactly by backend state; never tie
    // it to local presentation/profile loading or the startup shell.
    val prepared by viewModel.isVpnPrepared.collectAsState()
    val force by MDMSettings.forceEnabled.flow.collectAsState()
    val busy by viewModel.isToggleInProgress.collectAsState()
    val canStop = canStopPending(backend, startup.policyReady &&
        startup.policyRevision != null && MDMSettings.presentationReadyRevision.value == startup.policyRevision,
        force.value, busy)
    if (state == Ipn.State.Running) {
      viewModel.maybeRequestVpnPermission()
      LaunchVpnPermissionIfNeeded(viewModel)
      PromptForMissingPermissions(viewModel)
    } else if (state != Ipn.State.NoState && state != Ipn.State.Starting) {
      ConnectPermissionEffect(prepared,state != Ipn.State.Stopping,
          viewModel::showVPNPermissionLauncherIfUnauthorized)
    }
    if (pendingPhone) {
      // Hide stale modal contents and their old peer targets while ownership/policy is unknown.
      LaunchedEffect(pendingPhone) {
        if(currentPingDevice!=null) viewModel.onPingDismissal()
        viewModel.pendingTaildrop.isPresentingPendingItemsList.value = false
      }
      Scaffold(contentWindowInsets = WindowInsets.statusBars) { insets ->
        StartupOverview(connectionPresentation(backend,null),
            navigation.onNavigateToLocalAbout,startup.retry,
            Modifier.fillMaxSize().padding(insets).navigationBarsPadding(),
            onStop = if(canStop) {{
              if (canStopPending(viewModel.ipnState.value.startupBackend(),
                  startup.policyRevision != null && MDMSettings.presentationReadyRevision.value == startup.policyRevision,
                  MDMSettings.forceEnabled.flow.value.value, viewModel.isToggleInProgress.value))
                viewModel.toggleVpn(false)
            }} else null)
      }
      return
    }
  }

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
        val originalUser by viewModel.loggedInUser.collectAsState()
        val user = if(phone) startup.verifiedUser.takeIf { presentationCurrent && startup.personalSettingsReady } else originalUser
        val stateVal by viewModel.stateRes.collectAsState(initial = R.string.placeholder)
        val stateStr = stringResource(id = if(phone && state in listOf(Ipn.State.Running,Ipn.State.Stopped,
            Ipn.State.Starting,Ipn.State.Stopping)) (if(presentationCurrent) startup.connection else connectionPresentation(backend,null)).resource()
            else if(phone && stateVal==R.string.placeholder) connectionPresentation(backend,null).resource() else stateVal)
        val originalMap by viewModel.netmap.collectAsState()
        val netmap = if(phone) startup.verifiedMap.takeIf { presentationCurrent && startup.personalSettingsReady } else originalMap
        val pageJournal = if (phone) rememberPageJournal(user?.ID, user?.ControlURL, netmap, state) else null
        val showExitNodePicker by MDMSettings.exitNodesPicker.flow.collectAsState()
        val disableToggle by MDMSettings.forceEnabled.flow.collectAsState()
        val isToggleInProgress by viewModel.isToggleInProgress.collectAsState()
        val showKeyExpiry by viewModel.showExpiry.collectAsState()

        val privacyContext = androidx.compose.ui.platform.LocalContext.current
        var privateMode by remember(privacyContext) {
          mutableStateOf(DetailPrivacy.isHidden(privacyContext))
        }
        val hideHeader = (isAndroidTV() && state == Ipn.State.NeedsLogin)
        val toggleEnabled = !disableToggle.value && !isToggleInProgress &&
            (!phone || startup.policyReady)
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
              running = if(phone) startup.connection == StartupConnection.Connected else state == Ipn.State.Running,
              warning = healthIcon.takeIf { !phone || (presentationCurrent && startup.personalSettingsReady && startup.verifiedMap != null) },
              checked = isOn,
              enabled = toggleEnabled,
              masked = privateMode,
              onToggle = toggleVpn,
              onMask = togglePrivacy,
              onSettings = if(phone && !(presentationCurrent && startup.personalSettingsReady && startup.verifiedMap != null)) navigation.onNavigateToLocalAbout else navigation.onNavigateToSettings,
              onHealth = navigation.onNavigateToHealth,
          )
        }
        val compactHeader: @Composable () -> Unit = {
          MeshCompactConnectionHeader(
              stateLabel = stateStr,
              warning = healthIcon.takeIf { !phone || (presentationCurrent && startup.personalSettingsReady && startup.verifiedMap != null) },
              checked = isOn,
              enabled = toggleEnabled,
              masked = privateMode,
              onToggle = toggleVpn,
              onMask = togglePrivacy,
              onSettings = if(phone && !(presentationCurrent && startup.personalSettingsReady && startup.verifiedMap != null)) navigation.onNavigateToLocalAbout else navigation.onNavigateToSettings,
              onHealth = navigation.onNavigateToHealth,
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
            if (!phone) {
              viewModel.maybeRequestVpnPermission()
              LaunchVpnPermissionIfNeeded(viewModel)
              PromptForMissingPermissions(viewModel)
            }

            val pending by viewModel.pendingTaildrop.pendingItems.collectAsState()
            val expiry: @Composable () -> Unit = {
              if (showKeyExpiry) netmap?.let { ExpiryNotification(netmap = it, action = { viewModel.login() }) }
            }
            val exit: @Composable (Boolean) -> Unit = { masked ->
              if (!masked && showExitNodePicker.value == ShowHide.Show) {
                ExitNodeStatus(navAction = navigation.onNavigateToExitNodes, viewModel = viewModel, expectedStartup = if(phone) startup else null)
              }
            }
            val transfers: @Composable () -> Unit = {
              if (pending.isNotEmpty()) TaildropBannerView(viewModel = viewModel.pendingTaildrop)
            }
            if (!isAndroidTV()) {
              PhoneDashboard(viewModel, navigation, privateMode, checkNotNull(pageJournal), phoneHeader, compactHeader,
                  verifiedMap=checkNotNull(startup.verifiedMap), verifiedGroups=checkNotNull(startup.directory).groups,
                  verifiedProfile=checkNotNull(startup.verifiedUser), alerts = { expiry(); transfers(); watchedAlertBanner() },
                  connectionPanel = { MeshConnectionPanel(isOn, toggleEnabled, toggleVpn) },
                  controls = exit)
            } else {
              expiry(); exit(false); transfers()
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
                { viewModel.toggleVpn(desiredState = if(phone) true else !isOn) },
                { viewModel.login() },
                loginAtUrl,
                netmap?.SelfNode,
                { viewModel.showVPNPermissionLauncherIfUnauthorized() },
                masked = privateMode,
                launchPermissionEffect = !phone,
                allowStoppedConnectWithoutProfile = phone,
                allowGenericAdmin = phone && state==Ipn.State.NeedsMachineAuth &&
                    controlServer(viewModel.prefs.value?.ControlURL)==Links.DEFAULT_CONTROL_URL,
                onAuthKeyLogin = if(phone && state==Ipn.State.NeedsLogin) navigation.onNavigateAuthKey else null,
                onCustomControlLogin = if(phone && state==Ipn.State.NeedsLogin) navigation.onNavigateCustomControl else null,
            )
          }
        }
      }
      currentPingDevice?.takeIf { !phone || (presentationCurrent && startup.rosterReady) }?.let { _ ->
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
      if (showPendingSheet && (!phone || (presentationCurrent && startup.rosterReady))) {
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
private fun ExitNodeStatus(navAction: () -> Unit, viewModel: MainViewModel, expectedStartup: StartupPresentation? = null) {
  val nodeState by viewModel.nodeState.collectAsState()
  val maybePrefs by viewModel.prefs.collectAsState()
  val netmap by viewModel.netmap.collectAsState()
  val managedByOrganization by viewModel.managedByOrganization.collectAsState()
  // There's nothing to render if we haven't loaded the prefs yet
  val prefs = maybePrefs ?: return
  if(expectedStartup != null && (!expectedStartup.current(viewModel) || netmap?.startupRoster()!=expectedStartup.rosterKey)) return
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
internal fun MeshExitCard(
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
  Column(Modifier.fillMaxWidth().padding(horizontal = MeshStyle.edge, vertical = 6.dp)) {
    HorizontalDivider(color = c.outlineVariant)
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(38.dp).clip(MeshStyle.controlShape).background(c.surfaceContainerLow),
          contentAlignment = Alignment.Center) {
        Icon(glyph("linux"), null, Modifier.size(23.dp), tint = c.onSurfaceVariant)
      }
      Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
        Text(stringResource(R.string.exit_node), style = MaterialTheme.typography.labelMedium,
            color = c.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.onSurface,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(stringResource(presentation.statusText), style = MaterialTheme.typography.labelMedium, color = accent)
      }
      presentation.actionText?.let { actionText ->
        TextButton(onClick = onToggle, colors = ButtonDefaults.textButtonColors(contentColor = exitActionColor(c))) {
          Text(stringResource(actionText))
        }
      }
      Icon(Icons.Outlined.ArrowDropDown, null, tint = c.onSurfaceVariant)
    }
    if (state == NodeState.OFFLINE_MDM) Text(mdmWarning, Modifier.padding(bottom = 9.dp),
        style = MaterialTheme.typography.bodySmall, color = c.onErrorContainer)
    HorizontalDivider(color = c.outlineVariant)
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
private fun ConnectPermissionEffect(isPrepared: Boolean, shouldStartAutomatically: Boolean,
    showVPNPermissionLauncher: () -> Unit) {
  LaunchedEffect(isPrepared) {
    if (!isPrepared && shouldStartAutomatically) showVPNPermissionLauncher()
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
    launchPermissionEffect: Boolean = true,
    allowStoppedConnectWithoutProfile: Boolean = false,
    allowGenericAdmin: Boolean = false,
    onAuthKeyLogin: (() -> Unit)? = null,
    onCustomControlLogin: (() -> Unit)? = null,
) {
  if(launchPermissionEffect) ConnectPermissionEffect(isPrepared,shouldStartAutomatically,showVPNPermissionLauncher)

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

          val adminUrl = selfNode?.nodeAdminUrl ?: Links.ADMIN_URL.takeIf { allowGenericAdmin }
          adminUrl?.let { url ->
            PrimaryActionButton(onClick = { loginAtUrlAction(url) }) {
              Text(
                  text = stringResource(id = R.string.open_admin_console),
                  fontSize = MaterialTheme.typography.titleMedium.fontSize,
              )
            }
          }
        } else if ((allowStoppedConnectWithoutProfile && state == Ipn.State.Stopped) ||
            (state != Ipn.State.NeedsLogin && user != null && !user.isEmpty())) {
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
              if (masked || user == null) AnnotatedString(stringResource(R.string.mesh_connect_private))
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
          onCustomControlLogin?.let { action ->
            TextButton(onClick=action) { Text(stringResource(R.string.custom_control_menu)) }
          }
          onAuthKeyLogin?.let { action ->
            TextButton(onClick=action) { Text(stringResource(R.string.auth_key_menu)) }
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
    scopedFavoritesOnly: Boolean = false,
    scopedFavorite: Boolean = false,
    onScopedToggle: (() -> Unit)? = null,
) {
  val localClipboardManager = LocalClipboardManager.current
  val favorites by viewModel.favorites.collectAsState()
  val isFavorite = if (scopedFavoritesOnly) scopedFavorite else favorites?.isFavoriteDevice(peer.StableID) == true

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

    if (!scopedFavoritesOnly || onScopedToggle != null) {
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
          if (scopedFavoritesOnly) onScopedToggle?.invoke() else viewModel.togglePin(peer)
          viewModel.hidePeerDropdownMenu()
        },
    )
    }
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
      rememberStartupPresentation(vm,appViewModel,true),
  )
}
