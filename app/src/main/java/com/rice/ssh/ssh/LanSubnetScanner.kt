package com.rice.ssh.ssh

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * TCP/22 sweep of the local `/24` subnet as a fallback for SSH hosts whose mDNS advertisements
 * cannot be received on the device's Wi-Fi stack.
 *
 * Every probe socket is bound to the active Wi-Fi network, so the sweep never runs over cellular
 * data. A host is reported only when it accepts TCP port 22 and sends an `SSH-` identification
 * banner.
 */
internal class LanSubnetScanner(
    private val onHosts: (List<DiscoveredSshHost>) -> Unit,
) {
    private var job: Job? = null

    /** Starts one sweep of [target]'s Wi-Fi subnet if a sweep is not already running. */
    fun start(target: WifiNetworkTarget) {
        if (job?.isActive == true) return
        job = CoroutineScope(Dispatchers.IO).launch { sweep(target) }
    }

    /** Cancels the current sweep. */
    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun sweep(target: WifiNetworkTarget) {
        val local = target.address ?: return
        val localInt = local.address.toIpv4Int()
        val base = localInt and 0xFFFFFF00.toInt()
        val found = ConcurrentHashMap<String, DiscoveredSshHost>()
        val permits = Semaphore(PROBE_CONCURRENCY)
        coroutineScope {
            for (offset in 1..254) {
                val hostInt = base or offset
                if (hostInt == localInt) continue
                launch {
                    permits.withPermit {
                        if (!isActive) return@withPermit
                        val host = probe(target, hostInt) ?: return@withPermit
                        if (isActive && found.putIfAbsent(host.endpointKey, host) == null) {
                            onHosts(found.values.toList())
                        }
                    }
                }
            }
        }
    }

    private fun probe(target: WifiNetworkTarget, hostInt: Int): DiscoveredSshHost? {
        val socket = Socket()
        return try {
            val network = target.network
            if (network != null && runCatching { network.bindSocket(socket) }.isFailure) return null
            val address = InetAddress.getByAddress(hostInt.toIpv4Bytes()) as Inet4Address
            socket.connect(InetSocketAddress(address, SSH_PORT), PROBE_TIMEOUT_MS)
            socket.soTimeout = PROBE_TIMEOUT_MS
            val banner = readBanner(socket)
            if (!banner.startsWith(SSH_BANNER_PREFIX)) return null
            val ip = address.hostAddress ?: return null
            DiscoveredSshHost(serviceName = ip, address = ip, port = SSH_PORT)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { socket.close() }
        }
    }

    /** Reads enough of the server banner to recognize the `SSH-` protocol prefix. */
    private fun readBanner(socket: Socket): String {
        val buffer = ByteArray(BANNER_BUFFER_SIZE)
        val stream = socket.getInputStream()
        var count = 0
        while (count < buffer.size) {
            val read = stream.read(buffer, count, buffer.size - count)
            if (read < 0) break
            if (read == 0) continue
            count += read
            if (count >= SSH_BANNER_PREFIX.length) break
        }
        return String(buffer, 0, count, Charsets.US_ASCII)
    }

    private fun ByteArray.toIpv4Int(): Int =
        ((this[0].toInt() and 0xFF) shl 24) or
            ((this[1].toInt() and 0xFF) shl 16) or
            ((this[2].toInt() and 0xFF) shl 8) or
            (this[3].toInt() and 0xFF)

    private fun Int.toIpv4Bytes(): ByteArray = byteArrayOf(
        ((this ushr 24) and 0xFF).toByte(),
        ((this ushr 16) and 0xFF).toByte(),
        ((this ushr 8) and 0xFF).toByte(),
        (this and 0xFF).toByte(),
    )

    private companion object {
        const val SSH_PORT = 22
        const val PROBE_CONCURRENCY = 48
        const val PROBE_TIMEOUT_MS = 350
        const val SSH_BANNER_PREFIX = "SSH-"
        const val BANNER_BUFFER_SIZE = 16
    }
}
