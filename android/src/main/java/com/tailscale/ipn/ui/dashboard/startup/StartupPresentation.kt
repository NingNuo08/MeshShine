package com.tailscale.ipn.ui.dashboard.startup

import androidx.compose.runtime.*
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.ui.localapi.Client
import com.tailscale.ipn.ui.model.Ipn
import com.tailscale.ipn.ui.model.IpnLocal
import com.tailscale.ipn.ui.model.Netmap
import com.tailscale.ipn.ui.viewModel.AppViewModel
import com.tailscale.ipn.ui.viewModel.MainViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal fun Ipn.State.startupBackend() = when (this) {
  Ipn.State.NoState -> StartupBackend.Unknown
  Ipn.State.InUseOtherUser -> StartupBackend.OtherUser
  Ipn.State.Starting -> StartupBackend.Starting
  Ipn.State.Running -> StartupBackend.Running
  Ipn.State.Stopped -> StartupBackend.Stopped
  Ipn.State.NeedsLogin -> StartupBackend.NeedsLogin
  Ipn.State.NeedsMachineAuth -> StartupBackend.MachineAuth
  Ipn.State.Stopping -> StartupBackend.Stopping
}
internal fun Netmap.NetworkMap.startupRoster() = StartupRoster(
    SelfNode.ID,SelfNode.StableID,SelfNode.Key,SelfNode.User,Domain,SelfNode.Name)
private fun IpnLocal.LoginProfile.startupProfile() = StartupProfile(
    ID,NodeID,UserProfile.ID,ControlURL,NetworkProfile?.DomainName,NetworkProfile?.MagicDNSName)

private val accountChanges = MutableStateFlow(0L)
/** Existing successful profile-switch/logout UI callbacks invalidate outstanding presentation reads. */
internal fun invalidateStartupIdentity() { accountChanges.update { it + 1 } }

private data class ProfileRead(val ticket: ReadTicket, val profile: IpnLocal.LoginProfile)

internal data class StartupPresentation(
    val surface: HomeSurface,
    val connection: StartupConnection,
    val accountReady: Boolean,
    val policyReady: Boolean,
    val verifiedUser: IpnLocal.LoginProfile?,
    val verifiedMap: Netmap.NetworkMap?,
    val directory: MainViewModel.DashboardDirectory?,
    val policyRevision: Long?,
    val retry: (() -> Unit)?,
    val backend: StartupBackend,
    val rosterKey: StartupRoster?,
    val server: String?,
    val accountChange: Long,
) {
  val rosterReady: Boolean get() = surface == HomeSurface.ReadyDashboard && verifiedMap != null && directory != null
  val personalSettingsReady: Boolean get() = accountReady && policyReady && verifiedUser != null
  fun privateRouteScope(): PrivateRouteScope? = verifiedUser?.takeIf { personalSettingsReady && verifiedMap != null }?.let { user ->
    PrivateRouteScope(user.ID,user.NodeID ?: return null,controlServer(user.ControlURL),
        user.UserProfile.ID,MDMSettings.presentationScopeEpoch,accountChange)
  }
  fun permitsPeer(id: String): Boolean {
    val map=verifiedMap ?: return false
    val actual=(listOf(map.SelfNode)+map.Peers.orEmpty()).firstOrNull { it.StableID==id } ?: return false
    return directory?.groups.orEmpty().flatMap { it.nodes }.any { it.StableID==id && it.Key==actual.Key }
  }
  fun current(vm: MainViewModel): Boolean =
      vm.ipnState.value.startupBackend() == backend &&
          vm.netmap.value?.startupRoster() == rosterKey &&
          vm.prefs.value?.ControlURL == server &&
          MDMSettings.presentationReadyRevision.value == policyRevision &&
          accountChanges.value == accountChange
}

/** The shell is never suspended awaiting this local read. Profile proof belongs to the exact
 * foreground/policy/identity ticket; superseded callbacks cannot reveal old account data.
 * No disk cache, DNS/network probe, new periodic worker or connection action. */
@Composable
internal fun rememberStartupPresentation(
    vm: MainViewModel, app: AppViewModel, resumedPolicyReady: Boolean,
): StartupPresentation {
  val state by vm.ipnState.collectAsState()
  val prefs by vm.prefs.collectAsState()
  val nm by vm.netmap.collectAsState()
  val directory by vm.dashboardDirectory.collectAsState()
  val tun by app.lastTunCallback.collectAsState()
  val policyRevision by MDMSettings.presentationReadyRevision.collectAsState()
  val changed by accountChanges.collectAsState()
  var attempt by remember { mutableIntStateOf(0) }
  val backend = state.startupBackend()
  val currentRoster = nm?.startupRoster()
  val policyReady = resumedPolicyReady && policyRevision != null
  val ticket = if (policyReady && prefs != null &&
      backend !in listOf(StartupBackend.Unknown,StartupBackend.OtherUser,StartupBackend.Starting,StartupBackend.Stopping,StartupBackend.NeedsLogin))
    ReadTicket(backend, if(backend==StartupBackend.Running || backend==StartupBackend.MachineAuth) currentRoster else null,
        prefs?.ControlURL,checkNotNull(policyRevision),changed,attempt) else null
  var evidence by remember(ticket,resumedPolicyReady) { mutableStateOf<ProfileRead?>(null) }
  var readFinished by remember(ticket,resumedPolicyReady) { mutableStateOf(false) }
  LaunchedEffect(ticket) {
    val requested = ticket ?: return@LaunchedEffect
    // Same existing on-device profile API used by IpnViewModel. It is not a control-plane request.
    val result = suspendCancellableCoroutine<IpnLocal.LoginProfile?> { continuation ->
      Client(this).currentProfile { response ->
        if (continuation.isActive) continuation.resume(response.getOrNull())
      }
    }
    if (result != null) evidence = ProfileRead(requested,result)
    readFinished = true
  }
  val confirmed = evidence?.takeIf { it.ticket == ticket }?.profile
  val profile = confirmed?.takeIf { !it.isEmpty() && accountMatches(it.startupProfile(),prefs?.ControlURL) }
  val matchedProfile = profile?.takeIf {
    if (backend == StartupBackend.Running || backend == StartupBackend.MachineAuth)
      profileMatchesRoster(it.startupProfile(),prefs?.ControlURL,currentRoster) else true
  }
  val accountReady = policyReady && matchedProfile != null
  val confirmedDirectory = directory?.takeIf {
    matchedProfile != null && directoryMatches(it.stamp,currentRoster,policyRevision)
  }
  val surface = homeSurface(backend,accountReady,confirmedDirectory != null,policyReady)
  return StartupPresentation(surface,
      connectionPresentation(backend,tun, surface == HomeSurface.ReadyDashboard),
      accountReady,policyReady,matchedProfile?.takeIf { accountReady },
      nm?.takeIf { matchedProfile != null && profileMatchesRoster(matchedProfile.startupProfile(),prefs?.ControlURL,currentRoster) },
      confirmedDirectory?.takeIf { surface==HomeSurface.ReadyDashboard },policyRevision,
      retry = if(ticket != null && readFinished && matchedProfile == null) {{attempt++}} else null,
      backend=backend,rosterKey=currentRoster,server=prefs?.ControlURL,accountChange=changed)
}
