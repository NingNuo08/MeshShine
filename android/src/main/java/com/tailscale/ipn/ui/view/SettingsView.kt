// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.view

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tailscale.ipn.BuildConfig
import com.tailscale.ipn.R
import com.tailscale.ipn.mdm.AlwaysNeverUserDecides
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.mdm.ShowHide
import com.tailscale.ipn.ui.Links
import com.tailscale.ipn.ui.dashboard.MeshFeatureGuideEntry
import com.tailscale.ipn.ui.dashboard.diagnostics.NetworkDiagnosticDialog
import com.tailscale.ipn.ui.dashboard.diagnostics.NetworkDiagnosticsPanel
import com.tailscale.ipn.ui.components.Header
import com.tailscale.ipn.ui.components.ListItemSwitch
import com.tailscale.ipn.ui.components.ListItemText
import com.tailscale.ipn.ui.dataSource.SettingsDataSource
import com.tailscale.ipn.ui.model.IpnLocal
import com.tailscale.ipn.ui.theme.AppTheme
import com.tailscale.ipn.ui.theme.link
import com.tailscale.ipn.ui.util.AndroidTVUtil.isAndroidTV
import com.tailscale.ipn.ui.util.AppVersion
import com.tailscale.ipn.ui.util.Lists
import com.tailscale.ipn.ui.viewModel.AppViewModel
import com.tailscale.ipn.ui.viewModel.MainViewModel
import com.tailscale.ipn.ui.viewModel.SettingsNav
import com.tailscale.ipn.ui.viewModel.SettingsViewModel
import com.tailscale.ipn.ui.viewModel.SettingsViewModelFactory
import kotlin.Boolean

@Composable
fun SettingsView(
    settingsNav: SettingsNav,
    dataSource: SettingsDataSource,
    mainViewModel: MainViewModel = viewModel(),
    appViewModel: AppViewModel = viewModel(),
    openDeviceAlerts: (() -> Unit)? = null,
    verifiedUser: IpnLocal.LoginProfile? = null,
    useVerifiedUser: Boolean = false,
    localOnly: Boolean = false,
    allowAccounts: Boolean = true,
) {
  val handler = LocalUriHandler.current

  val settingsViewModel: SettingsViewModel? = if (localOnly) null else {
    val factory = remember(dataSource) { SettingsViewModelFactory(dataSource) }
    viewModel(factory = factory)
  }
  val currentUser = if(useVerifiedUser) null else mainViewModel.loggedInUser.collectAsStateWithLifecycle().value
  val user = if(useVerifiedUser) verifiedUser.takeIf { allowAccounts } else currentUser
  val managedByOrganization = if(localOnly) null else mainViewModel.managedByOrganization.collectAsStateWithLifecycle().value.value
  val isAdmin = settingsViewModel?.isAdmin?.collectAsStateWithLifecycle()?.value ?: false
  val tailnetLockEnabled = settingsViewModel?.tailNetLockEnabled?.collectAsStateWithLifecycle()?.value
  val corpDNSEnabled = settingsViewModel?.corpDNSEnabled?.collectAsStateWithLifecycle()?.value
  var localLoggingEnabled by remember(dataSource,localOnly) { mutableStateOf(if(localOnly) dataSource.isClientLoggingEnabled() else true) }
  val isClientRemoteLoggingEnabled = settingsViewModel?.isClientRemoteLoggingEnabled?.collectAsStateWithLifecycle()?.value ?: localLoggingEnabled
  val toggleLogging: () -> Unit = {
    if(settingsViewModel != null) settingsViewModel.toggleIsClientRemoteLoggingEnabled()
    else if(MDMSettings.presentationReadyRevision.value != null && !MDMSettings.isMDMConfigured) {
      val next = !dataSource.isClientLoggingEnabled()
      dataSource.setClientLoggingEnabled(next)
      localLoggingEnabled = next
    }
  }
  val isVPNPrepared by appViewModel.vpnPrepared.collectAsStateWithLifecycle()
  val showTailnetLock by MDMSettings.manageTailnetLock.flow.collectAsStateWithLifecycle()
  val useTailscaleSubnets by MDMSettings.useTailscaleSubnets.flow.collectAsStateWithLifecycle()

  var showDisableLoggingDialog by remember { mutableStateOf(false) }
  var showNetworkDiagnostics by remember { mutableStateOf(false) }

  SettingsScreen(
      state =
          SettingsUIState(
              user = user,
              isAdmin = isAdmin,
              managedByOrganization = managedByOrganization,
              tailnetLockEnabled = tailnetLockEnabled,
              corpDNSEnabled = corpDNSEnabled,
              isVPNPrepared = isVPNPrepared,
              showTailnetLock = showTailnetLock.value == ShowHide.Show,
              showSubnetRouting = useTailscaleSubnets.value == AlwaysNeverUserDecides.UserDecides,
              isClientRemoteLoggingEnabled = isClientRemoteLoggingEnabled,
              isMDMConfigured = MDMSettings.isMDMConfigured,
              isDebugBuild = BuildConfig.DEBUG,
              appVersion = AppVersion.Short(),
          ),
      nav = settingsNav,
      isTv = isAndroidTV(),
      toggleIsClientRemoteLoggingEnabled = toggleLogging,
      showDisableLoggingDialog = { showDisableLoggingDialog = true },
      openAdmin = { handler.openUri(Links.ADMIN_URL) },
      openNetworkDiagnostics = { showNetworkDiagnostics = true },
      openDeviceAlerts = openDeviceAlerts,
      localOnly = localOnly,
      allowAccounts = allowAccounts,
  )

  // Diagnostic collection is explicitly initiated inside this local-only panel.
  // No network read, policy modification, or background work when opening settings.
  if (showNetworkDiagnostics && !isAndroidTV()) {
    NetworkDiagnosticDialog(onClose = { showNetworkDiagnostics = false }) {
      NetworkDiagnosticsPanel(displayedExit = { if(localOnly) null else mainViewModel.nodeState.value },
          tunCallback = { appViewModel.lastTunCallback.value })
    }
  }

  if (showDisableLoggingDialog) {
    AlertDialog(
        onDismissRequest = { showDisableLoggingDialog = false },
        title = { Text(stringResource(R.string.client_remote_logging_disable_confirm_title)) },
        text = { Text(stringResource(R.string.client_remote_logging_disable_confirm_message)) },
        confirmButton = {
          TextButton(
              onClick = {
                showDisableLoggingDialog = false
                toggleLogging()
              }
          ) {
            Text(
                stringResource(R.string.client_remote_logging_disable_confirm_button),
                color = MaterialTheme.colorScheme.error,
            )
          }
        },
        dismissButton = {
          TextButton(onClick = { showDisableLoggingDialog = false }) {
            Text(stringResource(R.string.cancel))
          }
        },
    )
  }
}

@Composable
private fun AdminTextView(onNavigateToAdminConsole: () -> Unit) {
  val adminStr = buildAnnotatedString {
    append(stringResource(id = R.string.settings_admin_prefix))

    pushStringAnnotation(tag = "link", annotation = Links.ADMIN_URL)
    withStyle(
        style =
            SpanStyle(
                color = MaterialTheme.colorScheme.link,
                textDecoration = TextDecoration.Underline,
            )
    ) {
      append(stringResource(id = R.string.settings_admin_link))
    }
  }

  Lists.InfoItem(adminStr, onClick = onNavigateToAdminConsole)
}

internal data class SettingsUIState(
    val user: IpnLocal.LoginProfile?,
    val isAdmin: Boolean,
    val managedByOrganization: String?,
    val tailnetLockEnabled: Boolean?,
    val corpDNSEnabled: Boolean?,
    val isVPNPrepared: Boolean,
    val showTailnetLock: Boolean,
    val showSubnetRouting: Boolean,
    val isClientRemoteLoggingEnabled: Boolean,
    val isMDMConfigured: Boolean,
    val isDebugBuild: Boolean,
    val appVersion: String,
)

@Composable
internal fun SettingsScreen(
    state: SettingsUIState,
    nav: SettingsNav,
    isTv: Boolean,
    toggleIsClientRemoteLoggingEnabled: () -> Unit,
    showDisableLoggingDialog: () -> Unit,
    openAdmin: () -> Unit,
    openNetworkDiagnostics: (() -> Unit)? = null,
    openDeviceAlerts: (() -> Unit)? = null,
    localOnly: Boolean = false,
    allowAccounts: Boolean = true,
) {
  Scaffold(
      topBar = {
        Header(
            titleRes = R.string.settings_title,
            title = if(isTv) null else { { Text(stringResource(R.string.settings_title), fontSize=25.sp,
                fontWeight=FontWeight.SemiBold, color=MaterialTheme.colorScheme.onSurface) } },
            onBack = nav.onNavigateBackHome,
            isTv = isTv,
        )
      }
  ) { innerPadding ->
    Column(modifier = Modifier.padding(innerPadding).padding(horizontal=if(isTv)0.dp else 8.dp).verticalScroll(rememberScrollState())) {
      if (localOnly) {
        Text(stringResource(R.string.mesh_startup_pending_detail),
            style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,
            modifier=Modifier.padding(16.dp))
      }
      if (state.isVPNPrepared && allowAccounts) {
        UserView(
            profile = state.user,
            isTv = isTv,
            actionState = UserActionState.NAV,
            onClick = nav.onNavigateToUserSwitcher,
        )
      }

      if (!localOnly && state.isAdmin && !isTv) {
        Lists.ItemDivider()
        AdminTextView(openAdmin)
      }

      Lists.SectionDivider()
      if (!localOnly) {
        ListItemText(
            R.string.dns_settings,
            subtitle =
                state.corpDNSEnabled?.let {
                  stringResource(
                      if (it) R.string.using_tailscale_dns else R.string.not_using_tailscale_dns
                  )
                },
            onClick = nav.onNavigateToDNSSettings,
        )

        Lists.ItemDivider()
      }
      ListItemText(
          R.string.split_tunneling,
          subtitle = stringResource(R.string.filter_apps_allowed_to_access_tailscale),
          onClick = nav.onNavigateToSplitTunneling,
      )

      if (!isTv && openNetworkDiagnostics != null) {
        Lists.ItemDivider()
        ListItemText(R.string.net_diag_title, onClick = openNetworkDiagnostics)
      }

      if (!localOnly && state.showTailnetLock) {
        Lists.ItemDivider()
        ListItemText(
            R.string.tailnet_lock,
            subtitle =
                state.tailnetLockEnabled?.let {
                  stringResource(if (it) R.string.enabled else R.string.disabled)
                },
            onClick = nav.onNavigateToTailnetLock,
        )
      }
      if (!localOnly && state.showSubnetRouting) {
        Lists.ItemDivider()
        ListItemText(R.string.subnet_routing, onClick = nav.onNavigateToSubnetRouting)
      }

      Lists.ItemDivider()
      ListItemSwitch(
          R.string.client_remote_logging_enabled,
          subtitle =
              stringResource(
                  if (state.isMDMConfigured) R.string.client_remote_logging_enabled_subtitle_mdm
                  else R.string.client_remote_logging_enabled_subtitle
              ),
          isOn = state.isClientRemoteLoggingEnabled,
          enabled = !state.isMDMConfigured,
          onToggle = {
            if (state.isClientRemoteLoggingEnabled) {
              showDisableLoggingDialog()
            } else {
              toggleIsClientRemoteLoggingEnabled()
            }
          },
      )

      if (!isTv) {
        Lists.ItemDivider()
        ListItemText(R.string.permissions, onClick = nav.onNavigateToPermissions)
      }

      state.managedByOrganization.takeIf { !localOnly }?.let {
        Lists.ItemDivider()
        ListItemText(
            title = stringResource(R.string.managed_by_orgName, it),
            onClick = nav.onNavigateToManagedBy,
        )
      }

      Lists.SectionDivider()
      if (!localOnly) ListItemText(R.string.bug_report, onClick = nav.onNavigateToBugReport)

      if (!isTv) {
        if (!localOnly && openDeviceAlerts != null) {
          Lists.ItemDivider()
          ListItemText(R.string.alert_title, onClick = openDeviceAlerts)
        }
        Lists.ItemDivider()
        MeshFeatureGuideEntry()
      }
      Lists.ItemDivider()
      ListItemText(
          R.string.about_tailscale,
          subtitle = "${stringResource(id = R.string.version)} ${state.appVersion}",
          onClick = nav.onNavigateToAbout,
      )

      // TODO: put a heading for the debug section
      if (!localOnly && state.isDebugBuild) {
        Lists.SectionDivider()
        Lists.MutedHeader(text = stringResource(R.string.internal_debug_options))
        ListItemText(R.string.mdm_settings, onClick = nav.onNavigateToMDMSettings)
      }
    }
  }
}

@Preview(showSystemUi = true)
@Composable
private fun SettingsPreview() {
  AppTheme {
    SettingsScreen(
        state =
            SettingsUIState(
                user = null,
                isAdmin = true,
                managedByOrganization = "Tails and Scales Inc.",
                tailnetLockEnabled = true,
                corpDNSEnabled = true,
                isVPNPrepared = true,
                showTailnetLock = true,
                showSubnetRouting = true,
                isClientRemoteLoggingEnabled = true,
                isMDMConfigured = true,
                isDebugBuild = true,
                appVersion = "1.104.0",
            ),
        nav =
            SettingsNav(
                onNavigateToBugReport = {},
                onNavigateToAbout = {},
                onNavigateToDNSSettings = {},
                onNavigateToSplitTunneling = {},
                onNavigateToTailnetLock = {},
                onNavigateToSubnetRouting = {},
                onNavigateToMDMSettings = {},
                onNavigateToManagedBy = {},
                onNavigateToUserSwitcher = {},
                onNavigateToPermissions = {},
                onNavigateBackHome = {},
                onBackToSettings = {},
            ),
        isTv = false,
        toggleIsClientRemoteLoggingEnabled = {},
        showDisableLoggingDialog = {},
        openAdmin = {},
    )
  }
}
