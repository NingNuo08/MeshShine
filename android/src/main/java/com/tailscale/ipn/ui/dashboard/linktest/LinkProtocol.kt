// SPDX-License-Identifier: BSD-3-Clause
package com.tailscale.ipn.ui.dashboard.linktest

import java.io.*
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.*

internal const val MAX_BYTES = 64L * 1024 * 1024
internal const val MAX_MS = 5000
internal const val FRAME_BYTES = 16 * 1024
internal const val SETTLE_MS = 1500

internal enum class LinkIssue { INVALID, BUSY, UNAVAILABLE, ROUTE_CHANGED, REFUSED, PEER_IDENTITY, TIMEOUT, DISCONNECTED, CANCELLED, PROTOCOL }
internal class LinkError(val issue: LinkIssue) : IOException(issue.name)
internal enum class Direction { UPLOAD, DOWNLOAD }

internal data class LinkSample(val payloadBytes: Long, val elapsedNanos: Long, val reachedByteCap: Boolean, val shortSample: Boolean) {
    val mbps: Double get() = payloadBytes.toDouble() * 8_000.0 / elapsedNanos.toDouble()
}
internal data class LinkResult(val upload: LinkSample, val download: LinkSample)
internal data class LinkProgress(val direction: Direction, val payloadBytes: Long, val byteCap: Long)
internal data class Budget(val bytes: Long = MAX_BYTES, val ms: Int = MAX_MS) {
    fun check() { if (bytes !in 1L..MAX_BYTES || ms !in 1..MAX_MS) throw LinkError(LinkIssue.INVALID) }
    fun sample(n: Long, ns: Long): LinkSample {
        if (n !in 1L..bytes || ns !in 1L..(ms.toLong() + SETTLE_MS) * 1_000_000L) throw LinkError(LinkIssue.PROTOCOL)
        return LinkSample(n, ns, n == bytes, ns < 1_000_000_000L)
    }
}

// Deliberately not a data class: neither a log nor a toString() may reveal a pairing credential.
internal class PairCode private constructor(val ipv6: Boolean, val port: Int, val pin: ByteArray, val token: ByteArray) {
    companion object {
        fun parse(raw: String): PairCode {
            fun invalid(): Nothing = throw LinkError(LinkIssue.INVALID)
            if (raw.length !in 100..115) invalid()
            val s = raw.split('.')
            if (s.size != 5 || s[0] != "MS1" || s[1] !in setOf("4","6") ||
                !s[2].matches(Regex("[1-9][0-9]{3,4}")) || !s[3].matches(Regex("[0-9a-f]{64}")) ||
                !s[4].matches(Regex("[A-Za-z0-9_-]{32}"))) invalid()
            val port = s[2].toIntOrNull() ?: invalid()
            if (port !in 1024..65535) invalid()
            val pin = ByteArray(32) { i -> s[3].substring(2*i,2*i+2).toInt(16).toByte() }
            return PairCode(s[1]=="6", port,pin,Base64.getUrlDecoder().decode(s[4]))
        }
    }
}

internal fun pinnedSocket(raw: Socket, peer: InetAddress, pair: PairCode): SSLSocket {
    val trust = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("not used")
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val cert = chain?.singleOrNull() ?: throw CertificateException("identity")
            cert.checkValidity()
            if (!MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(cert.encoded), pair.pin)) {
                throw CertificateException("identity")
            }
        }
    }
    val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
    return (context.socketFactory.createSocket(raw, peer.hostAddress, pair.port, true) as SSLSocket).apply {
        enabledProtocols = supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
        soTimeout = 3000
    }
}
internal fun readSample(input: DataInputStream, budget: Budget, expected: Long): LinkSample {
    if (input.readUnsignedByte()!='A'.code) throw LinkError(LinkIssue.PROTOCOL)
    val sample = budget.sample(input.readLong(),input.readLong())
    if (sample.payloadBytes!=expected) throw LinkError(LinkIssue.PROTOCOL)
    return sample
}
internal fun writeSample(out: DataOutputStream,sample: LinkSample){
    out.writeByte('A'.code); out.writeLong(sample.payloadBytes); out.writeLong(sample.elapsedNanos); out.flush()
}
internal class Progress(private val dir: Direction, private val cap: Long, private val listener: (LinkProgress)->Unit){
    private var last = 0L
    fun emit(n:Long,force:Boolean=false){val now=System.nanoTime();if(force || now-last>=150_000_000L) {listener(LinkProgress(dir,n,cap));last=now}}
}
internal fun sendFrames(out:DataOutputStream,b:Budget,progress:Progress):Long{
    val frame=ByteArray(FRAME_BYTES+2)
    var count=0L
    progress.emit(0,true)
    val start=System.nanoTime()
    while(count<b.bytes && System.nanoTime()-start < b.ms.toLong()*1_000_000L) {
        val n=minOf(FRAME_BYTES.toLong(), b.bytes-count).toInt()
        frame[0]=(n ushr 8).toByte();frame[1]=n.toByte()
        out.write(frame,0,n+2);count+=n;progress.emit(count)
    }
    out.writeShort(0);out.flush();progress.emit(count,true)
    return count
}
internal fun receiveFrames(input: DataInputStream,b:Budget,progress:Progress,start:Long):LinkSample {
    val buf=ByteArray(FRAME_BYTES);var count=0L;var ns=0L
    while(true){
        val n=input.readUnsignedShort()
        if(n==0){progress.emit(count,true);return b.sample(count,ns)}
        if(n>buf.size || n>b.bytes-count)throw LinkError(LinkIssue.PROTOCOL)
        input.readFully(buf,0,n);count+=n;ns=System.nanoTime()-start;progress.emit(count)
    }
}
