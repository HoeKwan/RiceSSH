package com.rice.ssh.ssh

import android.content.Context
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener

/**
 * mDNS/DNS-SD scanner for SSH services advertised as `_ssh._tcp.local`.
 *
 * Uses JmDNS, the same approach as established Android SSH clients, instead of relying on
 * vendor-specific [android.net.nsd.NsdManager] implementations. JmDNS handles multicast querying,
 * service resolution, and record merging internally; resolved hosts are emitted on a background
 * thread.
 */
internal class MdnsSshScanner(
    context: Context,
    private val onHosts: (List<DiscoveredSshHost>) -> Unit,
) {
    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    @Volatile
    private var generation = 0

    @Volatile
    private var running = false

    @Volatile
    private var jmdns: JmDNS? = null
    private var worker: Thread? = null
    private val hostLock = Any()
    private val hosts = LinkedHashMap<String, DiscoveredSshHost>()

    /** Starts mDNS discovery if it is not already running. */
    fun start() {
        if (running) return
        running = true
        val gen = ++generation
        worker = Thread({ runLoop(gen) }, "ricessh-jmdns").apply {
            isDaemon = true
            start()
        }
    }

    /** Stops mDNS discovery and releases its socket and multicast lock. */
    fun stop() {
        generation++
        running = false
        val current = jmdns
        jmdns = null
        runCatching { current?.close() }
        worker?.interrupt()
        worker = null
    }

    private fun runLoop(gen: Int) {
        var localJmdns: JmDNS? = null
        var lock: WifiManager.MulticastLock? = null
        try {
            lock = runCatching {
                wifiManager?.createMulticastLock("ricessh-jmdns")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()

            localJmdns = createJmDns()
            jmdns = localJmdns

            val listener = object : ServiceListener {
                override fun serviceAdded(event: ServiceEvent) {
                    runCatching { localJmdns.requestServiceInfo(event.type, event.name, true) }
                }

                override fun serviceResolved(event: ServiceEvent) {
                    if (!running || gen != generation) return
                    runCatching { addResolved(event.info) }
                }

                override fun serviceRemoved(event: ServiceEvent) {
                    if (!running || gen != generation) return
                    val key = runCatching { event.info.qualifiedName?.trimEnd('.')?.lowercase() }.getOrNull()
                        ?: event.name.lowercase()
                    val namePrefix = "${event.name.lowercase()}|"
                    synchronized(hostLock) {
                        val removed = hosts.keys.removeAll { it == key || it.startsWith(namePrefix) }
                        if (removed) publishLocked()
                    }
                }
            }
            localJmdns.addServiceListener(SERVICE_TYPE, listener)

            while (running && gen == generation) {
                try {
                    Thread.sleep(500L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            runCatching { localJmdns.removeServiceListener(SERVICE_TYPE, listener) }
        } catch (_: Throwable) {
            // Discovery is best-effort and must never crash the UI.
        } finally {
            val current = localJmdns
            if (jmdns === current) jmdns = null
            runCatching { current?.close() }
            runCatching { lock?.release() }
        }
    }

    private fun createJmDns(): JmDNS {
        val bindAddress = findBindAddress()
        return if (bindAddress != null) {
            JmDNS.create(bindAddress, "RiceSSH")
        } else {
            JmDNS.create()
        }
    }

    private fun findBindAddress(): InetAddress? {
        val candidates = ArrayList<Pair<Int, InetAddress>>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
            .getOrDefault(emptyList())
        for (iface in interfaces) {
            if (!iface.isUp || iface.isLoopback) continue
            val name = iface.name.lowercase()
            val preferredInterface = name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("en")
            for (address in iface.inetAddresses.toList()) {
                if (address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress) {
                    val priority = (if (preferredInterface) 0 else 2) + (if (address.isSiteLocalAddress) 0 else 1)
                    candidates.add(priority to address)
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    private fun addResolved(info: ServiceInfo) {
        val qualified = info.qualifiedName?.trimEnd('.') ?: info.name?.trimEnd('.') ?: return
        val serviceIndex = qualified.indexOf("._ssh._tcp", ignoreCase = true)
        val label = (if (serviceIndex >= 0) qualified.substring(0, serviceIndex) else qualified)
            .trim()
            .ifBlank { info.name?.trimEnd('.') ?: qualified }
        val rawAddress = info.inet4Addresses.firstOrNull()?.hostAddress
            ?: info.inetAddresses.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }?.hostAddress
            ?: info.inetAddresses.firstOrNull { !it.isLoopbackAddress }?.hostAddress
            ?: return
        val address = rawAddress.substringBefore('%').trim()
        if (address.isEmpty()) return
        val port = info.port.takeIf { it in 1..65535 } ?: 22
        val server = info.server?.trimEnd('.')?.lowercase().orEmpty()
        val hostnames = buildSet {
            if (server.isNotEmpty()) add(server)
            if (label.isNotEmpty()) add("$label.local")
        }
        val host = DiscoveredSshHost(label, address, port, hostnames)
        synchronized(hostLock) {
            hosts["${qualified.lowercase()}|$port"] = host
            publishLocked()
        }
    }

    private fun publishLocked() {
        onHosts(hosts.values.sortedWith(compareBy({ it.displayName.lowercase() }, { it.address })))
    }

    private companion object {
        const val SERVICE_TYPE = "_ssh._tcp.local."
    }
}