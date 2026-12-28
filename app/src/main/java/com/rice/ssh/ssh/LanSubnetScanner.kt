package com.rice.ssh.ssh

import android.content.Context
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * TCP/22 sweep of the local `/24` subnet as a fallback for SSH hosts whose mDNS advertisements
 * cannot be received on the device's Wi-Fi stack.
 *
 * Every probe socket is bound to the active Wi-Fi [android.net.Network], so the sweep never runs
 * over cellular data. A host is reported only when it accepts TCP port 22 and sends an `SSH-`
 * identification banner.
 */
internal class LanSubnetScanner(
    context: Context,
    private val onHosts: (List<DiscoveredSshHost>) -> Unit,
) {
    private val appContext = context.applicationContext

    @Volatile
    private var generation = 0

    @Volatile
    private var running = false

    /** Starts one sweep of the current Wi-Fi subnet if a sweep is not already running. */
    fun start() {
        if (running) return
        running = true
        val gen = ++generation
        thread(name = "ricessh-lan-sweep", isDaemon = true) { sweep(gen) }
    }

    /** Cancels the current sweep. */
    fun stop() {
        generation++
        running = false
    }

    private fun sweep(gen: Int) {
        val target = appContext.findWifiNetworkTarget() ?: return
        val local = target.address ?: return
        val localInt = ipToInt(local.address)
        val base = localInt and 0xFFFFFF00.toInt()
        val found = Collections.synchronizedList(ArrayList<DiscoveredSshHost>())
        val pool = Executors.newFixedThreadPool(48) { runnable ->
            Thread(runnable, "ricessh-lan-probe").apply { isDaemon = true }
        }

        for (offset in 1..254) {
            val hostInt = base or offset
            if (hostInt == localInt) continue
            pool.execute {
                if (!running || gen != generation) return@execute
                val socket = Socket()
                try {
                    target.network?.let { network -> runCatching { network.bindSocket(socket) } }
                    val address = InetAddress.getByAddress(intToBytes(hostInt)) as Inet4Address
                    socket.connect(InetSocketAddress(address, 22), 350)
                    socket.soTimeout = 350
                    val buffer = ByteArray(16)
                    val read = socket.getInputStream().read(buffer)
                    if (read > 0 && String(buffer, 0, read, Charsets.US_ASCII).startsWith("SSH-")) {
                        val ip = address.hostAddress ?: return@execute
                        val snapshot = synchronized(found) {
                            if (found.none { it.address == ip && it.port == 22 }) {
                                found.add(DiscoveredSshHost(ip, ip, 22))
                            }
                            found.toList()
                        }
                        if (running && gen == generation) onHosts(snapshot)
                    }
                } catch (_: Throwable) {
                    // Host unreachable, port closed, or probe cancelled.
                } finally {
                    runCatching { socket.close() }
                }
            }
        }
        pool.shutdown()
        runCatching { pool.awaitTermination(6, TimeUnit.SECONDS) }
    }

    private fun ipToInt(bytes: ByteArray): Int {
        return ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
    }

    private fun intToBytes(value: Int): ByteArray {
        return byteArrayOf(
            ((value ushr 24) and 0xFF).toByte(),
            ((value ushr 16) and 0xFF).toByte(),
            ((value ushr 8) and 0xFF).toByte(),
            (value and 0xFF).toByte(),
        )
    }
}