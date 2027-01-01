// SPDX-License-Identifier: BSD-3-Clause
package com.tailscale.ipn.ui.dashboard.linktest

import java.io.*
import java.net.*
import java.util.concurrent.*
import java.util.concurrent.atomic.*
import javax.net.ssl.SSLHandshakeException

/** Only the Android factory resolves an actual peer. Addresses never come from the pairing text. */
internal data class LinkRoute(val local: InetAddress, val peer: InetAddress, val network: Long,
    val tailId: String, val selfId: String, val selfKey: String, val peerId: String,
    val peerKey: String, val path: String) {
    override fun toString() = "checked direct Tailnet route"
}
internal fun interface DirectGuard { fun current(): LinkRoute }

/** Socket close also interrupts stalled writes, unlike thread interruption or SO_TIMEOUT alone. */
internal class LinkControl {
    private val stopped = AtomicBoolean()
    private val socket = AtomicReference<Socket?>(null)
    fun cancel() { stopped.set(true); socket.get()?.runCatching { close() } }
    internal fun attach(s: Socket) { socket.set(s); if(stopped.get()){s.close();throw LinkError(LinkIssue.CANCELLED)} }
    internal fun release(s: Socket) { socket.compareAndSet(s,null) }
    internal fun cancelled()=stopped.get()
}
internal class LinkRunner(private val guard: DirectGuard) {
    companion object { private val active = AtomicBoolean() }
    /** Blocking. Must be run off the UI thread. No hostname lookup, HTTP redirects, network bind or socket protection. */
    fun run(pair: PairCode, ctl: LinkControl, limit: Budget = Budget(), progress: (LinkProgress)->Unit = {}): LinkResult {
        limit.check()
        if(!active.compareAndSet(false,true)) throw LinkError(LinkIssue.BUSY)
        try { return transfer(pair, ctl, limit, progress) } finally { active.set(false) }
    }
    private fun transfer(pair:PairCode,ctl:LinkControl,limit:Budget,progress:(LinkProgress)->Unit):LinkResult {
        if(ctl.cancelled())throw LinkError(LinkIssue.CANCELLED)
        val startRoute = try { guard.current() } catch(_:Exception){throw LinkError(LinkIssue.UNAVAILABLE)}
        if(startRoute.local==startRoute.peer && !startRoute.local.isLoopbackAddress) throw LinkError(LinkIssue.INVALID)
        val abort=AtomicReference<LinkIssue?>(null)
        val raw=Socket()
        val timers=ScheduledThreadPoolExecutor(2){r->Thread(r,"mesh-link-check").apply{isDaemon=true}}.apply{removeOnCancelPolicy=true}
        fun halt(issue:LinkIssue){abort.compareAndSet(null,issue);raw.runCatching { close() }}
        fun verify() { if(runCatching { guard.current()==startRoute }.getOrDefault(false).not()) {halt(LinkIssue.ROUTE_CHANGED);throw LinkError(LinkIssue.ROUTE_CHANGED)} }
        var deadline:ScheduledFuture<*>?=null
        fun deadline(ms:Long){deadline?.cancel(false);deadline=timers.schedule({halt(LinkIssue.TIMEOUT)},ms,TimeUnit.MILLISECONDS)}
        try {
            ctl.attach(raw)
            deadline(6500)
            raw.tcpNoDelay=true;raw.bind(InetSocketAddress(startRoute.local,0))
            raw.connect(InetSocketAddress(startRoute.peer,pair.port),2500)
            if(raw.localAddress!=startRoute.local||raw.inetAddress!=startRoute.peer) throw LinkError(LinkIssue.UNAVAILABLE)
            val socket=pinnedSocket(raw,startRoute.peer,pair)
            socket.startHandshake()
            verify()
            timers.scheduleWithFixedDelay({runCatching { verify() }},500,500,TimeUnit.MILLISECONDS)
            val out=DataOutputStream(socket.outputStream)
            val input=DataInputStream(BufferedInputStream(socket.inputStream,FRAME_BYTES+2))
            out.writeBytes("MSL1");out.write(pair.token);out.writeInt(limit.bytes.toInt());out.writeInt(limit.ms);out.flush()
            when(input.readUnsignedByte()) {'N'.code->throw LinkError(LinkIssue.REFUSED);'Y'.code->Unit;else->throw LinkError(LinkIssue.PROTOCOL)}
            val cap=input.readInt().toLong();val ms=input.readInt()
            if(cap !in 1L..limit.bytes || ms !in 1..limit.ms)throw LinkError(LinkIssue.PROTOCOL)
            val b=Budget(cap,ms)
            // Include bounded receive-drain/verification time separately from the sampling interval.
            deadline(ms.toLong()+SETTLE_MS+1800);socket.soTimeout=ms+SETTLE_MS+1800
            val sent=sendFrames(out,b,Progress(Direction.UPLOAD,cap,progress))
            val up=readSample(input,b,sent)
            verify()
            val dw=Progress(Direction.DOWNLOAD,cap,progress);dw.emit(0,true)
            deadline(ms.toLong()+SETTLE_MS);socket.soTimeout=ms+SETTLE_MS
            val startDown=System.nanoTime();out.writeByte('R'.code);out.flush()
            val down=receiveFrames(input,b,dw,startDown)
            deadline(3000);socket.soTimeout=3000
            writeSample(out,down)
            if(input.readUnsignedByte()!='D'.code)throw LinkError(LinkIssue.PROTOCOL)
            verify()
            if(ctl.cancelled())throw LinkError(LinkIssue.CANCELLED)
            abort.get()?.let {throw LinkError(it)}
            return LinkResult(up,down)
        } catch(e:Exception){
            val issue=when{
                ctl.cancelled()->LinkIssue.CANCELLED
                abort.get()!=null->abort.get()!!
                e is LinkError->e.issue
                e is SSLHandshakeException->LinkIssue.PEER_IDENTITY
                e is SocketTimeoutException->LinkIssue.TIMEOUT
                e is ConnectException || e is NoRouteToHostException || e is BindException->LinkIssue.UNAVAILABLE
                else->LinkIssue.DISCONNECTED
            }
            throw LinkError(issue) // do not attach an exception message containing a peer address or a secret
        } finally {
            deadline?.cancel(false);timers.shutdownNow();raw.runCatching { close() };ctl.release(raw)
        }
    }
}
