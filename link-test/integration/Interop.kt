// SPDX-License-Identifier: BSD-3-Clause
// Host-only entry point. Not packaged in the Android application. No real Tailnet access.
package com.tailscale.ipn.ui.dashboard.linktest

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

fun main(args:Array<String>){
    val mode=args.single()
    // Secrets never go into argv, logs or exception messages.
    val p=PairCode.parse(readln())
    if(mode=="bad-token")p.token[0]=(p.token[0].toInt() xor 1).toByte()
    if(mode=="bad-pin")p.pin[0]=(p.pin[0].toInt() xor 1).toByte()
    val ip=InetAddress.getByAddress(byteArrayOf(127,0,0,1))
    val route=LinkRoute(ip,ip,1,"test","s","sk","p","pk","test-direct")
    val count=AtomicInteger()
    val runner=LinkRunner(DirectGuard{if(count.incrementAndGet()>=3 && mode=="path-change")route.copy(path="changed") else route})
    val control=LinkControl();val events=mutableSetOf<Direction>()
    val result=runCatching{runner.run(p,control,Budget(262149,700)){v->
        events.add(v.direction); if(mode=="ok" && v.direction==Direction.UPLOAD && v.payloadBytes==0L)Thread.sleep(4)
        if(mode=="cancel" && v.direction==Direction.UPLOAD)control.cancel()
    }}
    if(mode=="ok"){
        val r=result.getOrNull()?:error("unexpected: "+(result.exceptionOrNull() as? LinkError)?.issue)
        for(s in listOf(r.upload,r.download))check(s.payloadBytes==262149L && s.elapsedNanos>0 && s.mbps>0 && s.reachedByteCap)
        check(events==setOf(Direction.UPLOAD,Direction.DOWNLOAD))
        check(LinkSample(1_000_000,1_000_000_000,false,false).mbps==8.0)
    }else{
        val expect=when(mode){"bad-token"->LinkIssue.REFUSED;"bad-pin"->LinkIssue.PEER_IDENTITY;"cancel"->LinkIssue.CANCELLED;"path-change"->LinkIssue.ROUTE_CHANGED;else->error("unknown mode")}
        val actual=(result.exceptionOrNull() as? LinkError)?.issue;check(actual==expect){"expected "+expect+"; got "+actual}
    }
    p.token.fill(0);println("PASS "+mode)
}
