// Derived from Termish (https://github.com/nearmesh/termish), MIT License. See THIRD_PARTY_NOTICES.md.
package com.rice.ssh.mosh

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Outcome of sending one UDP datagram. */
internal enum class SendResult { OK, TOO_LARGE, FAILED }

/** Immutable datagram payload wrapper. */
internal class UdpDatagram(
    val data: ByteArray,
)

/**
 * Connected UDP socket tuned for Mosh traffic.
 *
 * Attempts a large receive buffer, connects the socket so only remote peer packets are
 * accepted, and reuses a 4 KiB packet buffer for receives. Individual receive calls copy out
 * the exact packet size.
 */
internal class MoshUdpSocket(
    remoteIp: String,
    port: Int,
) {
    /** Resolved remote server address. */
    private val remoteAddr: InetAddress = InetAddress.getByName(remoteIp)
    /** True when the server address is IPv6, selecting the smaller MTU path. */
    val isIpv6: Boolean = remoteAddr is java.net.Inet6Address
    /** Connected datagram socket. */
    private val socket =
        DatagramSocket().apply {

            runCatching { receiveBufferSize = 4 shl 20 }
            connect(remoteAddr, port)
        }
    /** Reusable receive buffer. */
    private val buf = ByteArray(4096)
    /** Reusable receive packet descriptor bound to [buf]. */
    private val pkt = DatagramPacket(buf, buf.size)

    /** Sends one datagram, classifying oversized payloads so the caller can lower the MTU. */
    fun send(data: ByteArray): SendResult =
        try {
            socket.send(DatagramPacket(data, data.size))
            SendResult.OK
        } catch (e: SocketException) {

            if (e.message?.contains("too long", ignoreCase = true) == true) SendResult.TOO_LARGE else SendResult.FAILED
        } catch (_: Exception) {
            SendResult.FAILED
        }

    /** Waits up to the timeout for a datagram, returning null on timeout. */
    fun receive(timeoutMillis: Int): UdpDatagram? {
        val t = timeoutMillis.coerceAtLeast(1)
        if (socket.soTimeout != t) {
            socket.soTimeout = t
        }
        pkt.length = buf.size
        return try {
            socket.receive(pkt)
            UdpDatagram(pkt.data.copyOf(pkt.length))
        } catch (_: SocketTimeoutException) {
            null
        }
    }

    /** Closes the socket, ignoring errors. */
    fun close() {
        try {
            socket.close()
        } catch (_: Exception) {
        }
    }
}

/** Compresses [data] with zlib and returns the complete compressed byte array. */
internal fun zlibCompress(data: ByteArray): ByteArray {
    val deflater = Deflater()
    deflater.setInput(data)
    deflater.finish()
    val buf = ByteArray(data.size + 64)
    val out = ByteArrayOutputStream()
    try {
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
    } finally {
        deflater.end()
    }
    return out.toByteArray()
}

/** Inflates zlib data, stopping on EOF or when no more input is available. */
internal fun zlibDecompress(data: ByteArray): ByteArray {
    val inflater = Inflater()
    inflater.setInput(data)
    val buf = ByteArray(8192)
    val out = ByteArrayOutputStream()
    try {
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0) {
                if (inflater.needsInput() || inflater.needsDictionary()) break
            }
            out.write(buf, 0, n)
        }
    } finally {
        inflater.end()
    }
    return out.toByteArray()
}
