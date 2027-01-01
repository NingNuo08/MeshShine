// SPDX-License-Identifier: BSD-3-Clause
package com.tailscale.ipn.ui.dashboard.linktest

import android.content.Context
import android.net.ConnectivityManager
import android.net.InetAddresses
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import android.os.Process
import com.tailscale.ipn.App
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.ui.model.IpnState
import java.net.InetAddress
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val decoder = Json { ignoreUnknownKeys = true }
private fun unavailable(): Nothing = throw LinkError(LinkIssue.UNAVAILABLE)
private fun permittedPackage(): Boolean {
    val app=App.get()
    val pkg=app.packageName
    val allowed=MDMSettings.includedPackages.flow.value.value.orEmpty().split(',').map{it.trim()}.filter{it.isNotBlank()}
    val denied=MDMSettings.excludedPackages.flow.value.value.orEmpty().split(',').map{it.trim()}.filter{it.isNotBlank()}
    if(pkg in denied || pkg in app.builtInDisallowedPackageNames) return false
    if(allowed.isNotEmpty()) return pkg in allowed
    if(denied.isNotEmpty()) return true
    val selected=app.selectedPackageNames()
    return if(app.allowSelectedPackages()) selected.isEmpty() || pkg in selected else pkg !in selected
}
private fun isTail(ip:InetAddress):Boolean {
    val a=ip.address
    return (a.size==4 && a[0].toInt()==100 && a[1].toInt() and 0xc0==0x40) ||
        (a.size==16 && a.take(6)==listOf(0xfd,0x7a,0x11,0x5c,0xa1,0xe0).map{it.toByte()})
}
private fun androidRoute(context:Context,stableId:String,ipv6:Boolean):LinkRoute {
    // Includes CLAT/MDM/split-tunnel controls; never bind to *another* Network to bypass the app's default route.
    if(Build.VERSION.SDK_INT<Build.VERSION_CODES.TIRAMISU || !permittedPackage() || stableId.isBlank()) unavailable()
    val cm=context.getSystemService(ConnectivityManager::class.java)?:unavailable()
    val network=cm.activeNetwork?:unavailable()
    val cap=cm.getNetworkCapabilities(network)?:unavailable()
    if(!cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)||cap.ownerUid!=Process.myUid())unavailable()
    val links=cm.getLinkProperties(network)?:unavailable()
    val r=App.get().getLibtailscaleApp().callLocalAPI(750L,"GET","/localapi/v0/status",null)
    if(r.statusCode().toInt()!=200)unavailable()
    val buf=r.bodyBytes()?.takeIf { it.size<=4*1024*1024 }?:unavailable()
    val s=decoder.decodeFromString<IpnState.Status>(buf.decodeToString())
    val tail=s.CurrentTailnet?.MagicDNSSuffix?.takeIf{it.isNotBlank()}?:unavailable()
    val self=s.Self?:unavailable()
    val peer=s.Peer.orEmpty().values.singleOrNull{it.ID==stableId}?:unavailable()
    if(s.BackendState!="Running"||!s.TUN||!self.Online||self.Expired==true||!peer.Online||peer.Expired==true||
        !peer.Active||!peer.PeerRelay.isNullOrBlank()||peer.ID==self.ID||self.ID.isBlank()||
        peer.PublicKey.isBlank()||self.PublicKey.isBlank())unavailable()
    val path=peer.CurAddr?.takeIf{it.isNotBlank()}?:unavailable()
    val end=path.lastIndexOf(':');if(end<1||path.substring(end+1).toIntOrNull() !in 1..65535)unavailable()
    val endpoint=path.substring(0,end).removeSurrounding("[","]")
    if(!InetAddresses.isNumericAddress(endpoint)||InetAddresses.parseNumericAddress(endpoint).isAnyLocalAddress)unavailable()
    fun addr(p:IpnState.PeerStatus)=p.TailscaleIPs.orEmpty().filter{InetAddresses.isNumericAddress(it)}
        .map{InetAddresses.parseNumericAddress(it)}.singleOrNull{(it.address.size==16)==ipv6 && isTail(it)}?:unavailable()
    val local=addr(self);val remote=addr(peer)
    if(local==remote||links.linkAddresses.none{it.address==local})unavailable()
    val matches=links.routes.filter{it.matches(remote)}
    val longest=matches.maxOfOrNull{it.destination.prefixLength}?:unavailable()
    if(matches.filter{it.destination.prefixLength==longest}.any{it.type!=RouteInfo.RTN_UNICAST})unavailable()
    if(cm.activeNetwork!=network)unavailable()
    return LinkRoute(local,remote,network.networkHandle,tail,self.ID,self.PublicKey,peer.ID,peer.PublicKey,path)
}

/** The caller supplies the selected peer's stable ID, never an arbitrary host name or port.
 * Run by an explicit button press. Cancelling the calling scope closes any active OS socket. */
internal suspend fun runAndroidLinkTest(context:Context,peerStableId:String,code:String,
    progress:(LinkProgress)->Unit={}):LinkResult = coroutineScope {
    val pair=PairCode.parse(code)
    val control=LinkControl()
    val ctx=context.applicationContext
    try {
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation{control.cancel()}
            launch(Dispatchers.IO) {
                try {
                    val result=LinkRunner(DirectGuard{androidRoute(ctx,peerStableId,pair.ipv6)}).run(pair,control,progress=progress)
                    if(continuation.isActive)continuation.resume(result)
                } catch(e:Exception) {
                    if(continuation.isActive)continuation.resumeWithException(e)
                }
            }
            Unit
        }
    } finally { control.cancel(); pair.token.fill(0) }
}
