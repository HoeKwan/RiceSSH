package com.rice.ssh.ssh

import android.content.Context
import android.net.wifi.WifiManager
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

/**
 * Lightweight mDNS/DNS-SD scanner for SSH services advertised as `_ssh._tcp.local`.
 *
 * The multicast socket is bound to the active Wi-Fi network via [android.net.Network.bindSocket]
 * and uses only the Wi-Fi interface. This is important on Android devices where the default
 * network is cellular data while Wi-Fi remains connected to a local-only router: without network
 * binding, multicast joins and queries silently go out on the wrong network.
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
    private var socket: MulticastSocket? = null
    private var worker: Thread? = null

    /** Starts multicast discovery if it is not already running. */
    fun start() {
        if (running) return
        running = true
        val gen = ++generation
        worker = thread(name = "ricessh-mdns", isDaemon = true) { runLoop(gen) }
    }

    /** Stops multicast discovery. */
    fun stop() {
        generation++
        running = false
        val current = socket
        socket = null
        runCatching { current?.close() }
        worker?.interrupt()
        worker = null
    }

    private fun runLoop(gen: Int) {
        var multicast: MulticastSocket? = null
        var lock: WifiManager.MulticastLock? = null
        val queryNames = LinkedHashSet<String>().apply { add(SERVICE_NAME) }
        val instances = LinkedHashMap<String, SrvRecord>()
        val addresses = LinkedHashMap<String, MutableList<String>>()
        val group = InetAddress.getByName(MULTICAST_ADDRESS)
        try {
            lock = runCatching {
                wifiManager?.createMulticastLock("ricessh-mdns")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()

            var target = appContext.findWifiNetworkTarget()
            while (target == null && running && gen == generation) {
                try {
                    Thread.sleep(500L)
                } catch (_: InterruptedException) {
                    break
                }
                target = appContext.findWifiNetworkTarget()
            }
            val wifi = target ?: return
            val wifiInterface = wifi.iface

            val multicastSocket = MulticastSocket(null).apply {
                reuseAddress = true
            }
            // Attach the socket to the Wi-Fi network before sending or joining multicast. This
            // keeps mDNS off cellular data even when Android selects mobile data as the default.
            wifi.network?.let { network -> runCatching { network.bindSocket(multicastSocket) } }
            multicastSocket.apply {
                bind(InetSocketAddress(5353))
                timeToLive = 255
                soTimeout = 400
            }
            multicast = multicastSocket
            socket = multicastSocket

            val joined = runCatching {
                multicastSocket.joinGroup(InetSocketAddress(group, 5353), wifiInterface)
            }.isSuccess
            if (!joined) {
                runCatching { multicastSocket.joinGroup(group) }
            }

            var lastSend = 0L
            var lastPublish = 0L
            val buffer = ByteArray(9000)
            while (running && gen == generation) {
                val now = System.currentTimeMillis()
                if (now - lastSend >= 1800L) {
                    lastSend = now
                    sendQueries(multicastSocket, queryNames, instances, addresses, group, wifiInterface)
                }

                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    multicastSocket.receive(packet)
                    val changed = parsePacket(packet.data, packet.length, instances, addresses, queryNames)
                    if (changed) {
                        val hosts = buildHosts(instances, addresses)
                        if (hosts.isNotEmpty() || now - lastPublish > 1000L) {
                            lastPublish = now
                            onHosts(hosts)
                        }
                    }
                } catch (_: SocketTimeoutException) {
                    // Periodic loop: resend queries and remain responsive to stop().
                } catch (_: Throwable) {
                    if (!running || gen != generation) break
                }
            }
        } catch (_: Throwable) {
            // Discovery is best-effort; failures must never crash the UI.
        } finally {
            val current = multicast
            runCatching { current?.close() }
            if (socket === current) socket = null
            runCatching { lock?.release() }
        }
    }

    private fun sendQueries(
        multicast: MulticastSocket,
        queryNames: Set<String>,
        instances: Map<String, SrvRecord>,
        addresses: Map<String, List<String>>,
        group: InetAddress,
        wifiInterface: NetworkInterface,
    ) {
        val packets = ArrayList<ByteArray>()
        packets.add(buildQuery(SERVICE_NAME, TYPE_PTR))
        for ((name, record) in instances) {
            if (record.port <= 0 || record.target.isEmpty()) {
                packets.add(buildQuery(name, TYPE_ANY))
            } else if (addresses[record.target.lowercase()].isNullOrEmpty()) {
                packets.add(buildQuery(record.target, TYPE_A))
            }
        }
        for (name in queryNames) {
            if (name != SERVICE_NAME && !instances.containsKey(name)) {
                packets.add(buildQuery(name, TYPE_ANY))
            }
        }
        runCatching { multicast.networkInterface = wifiInterface }
        for (data in packets) {
            runCatching {
                multicast.send(DatagramPacket(data, data.size, group, 5353))
            }
        }
    }

    private fun parsePacket(
        data: ByteArray,
        length: Int,
        instances: MutableMap<String, SrvRecord>,
        addresses: MutableMap<String, MutableList<String>>,
        queryNames: MutableSet<String>,
    ): Boolean {
        if (length < 12) return false
        val reader = DnsReader(data, length)
        reader.pos = 4
        val questionCount = reader.readU16()
        val answerCount = reader.readU16()
        val authorityCount = reader.readU16()
        val additionalCount = reader.readU16()

        repeat(questionCount) {
            reader.readName()
            if (reader.pos + 4 > length) return false
            reader.pos += 4
        }

        var changed = false
        val recordCount = answerCount + authorityCount + additionalCount
        repeat(recordCount) {
            if (reader.pos >= length) return changed
            val recordName = reader.readName()
            if (reader.pos + 10 > length) return changed
            val type = reader.readU16()
            reader.readU16() // class
            reader.readU32() // ttl
            val rdLength = reader.readU16()
            val rdataStart = reader.pos
            if (rdataStart + rdLength > length) return changed
            val lowerName = recordName.trimEnd('.').lowercase()
            when (type) {
                TYPE_PTR -> {
                    val target = reader.readName().trimEnd('.').lowercase()
                    if (target.isNotEmpty()) {
                        queryNames.add(target)
                        if (target.endsWith("._ssh._tcp.local") && lowerName == SERVICE_NAME) {
                            if (instances[target] == null) {
                                instances[target] = SrvRecord(target, 0, "")
                                changed = true
                            }
                        }
                    }
                }
                TYPE_SRV -> {
                    // Ignore SRV records for unrelated services (AirPlay, TVs, etc.) that share
                    // the mDNS multicast group and may appear in received response packets.
                    if (lowerName.endsWith("._ssh._tcp.local") && rdataStart + 6 <= length) {
                        reader.readU16() // priority
                        reader.readU16() // weight
                        val port = reader.readU16()
                        val target = reader.readName().trimEnd('.').lowercase()
                        val previous = instances[lowerName]
                        if (previous == null || previous.port != port || previous.target != target) {
                            instances[lowerName] = SrvRecord(lowerName, port, target)
                            changed = true
                        }
                        if (target.isNotEmpty()) queryNames.add(target)
                    }
                }
                TYPE_A -> {
                    if (rdLength == 4) {
                        val bytes = ByteArray(4)
                        System.arraycopy(data, rdataStart, bytes, 0, 4)
                        val address = InetAddress.getByAddress(bytes).hostAddress ?: ""
                        if (address.isNotEmpty()) changed = addAddress(addresses, lowerName, address) || changed
                    }
                }
                TYPE_AAAA -> {
                    if (rdLength == 16) {
                        val bytes = ByteArray(16)
                        System.arraycopy(data, rdataStart, bytes, 0, 16)
                        val address = InetAddress.getByAddress(bytes).hostAddress ?: ""
                        if (address.isNotEmpty()) changed = addAddress(addresses, lowerName, address) || changed
                    }
                }
            }
            reader.pos = rdataStart + rdLength
        }
        return changed
    }

    private fun addAddress(
        addresses: MutableMap<String, MutableList<String>>,
        host: String,
        address: String,
    ): Boolean {
        val list = addresses.getOrPut(host) { ArrayList() }
        if (list.contains(address)) return false
        list.add(address)
        return true
    }

    private fun buildHosts(
        instances: Map<String, SrvRecord>,
        addresses: Map<String, List<String>>,
    ): List<DiscoveredSshHost> {
        val result = LinkedHashMap<String, DiscoveredSshHost>()
        for ((instanceName, record) in instances) {
            if (!instanceName.endsWith("._ssh._tcp.local")) continue
            val serviceIndex = instanceName.indexOf("._ssh._tcp", ignoreCase = true)
            val instanceLabel = if (serviceIndex >= 0) instanceName.substring(0, serviceIndex) else instanceName
            val label = instanceLabel
                .trim()
                .ifBlank { record.target.substringBefore('.').ifBlank { instanceName } }
            val target = record.target.trimEnd('.').lowercase()
            val candidates = ArrayList<String>()
            if (target.isNotEmpty()) addresses[target]?.let { candidates.addAll(it) }
            if (candidates.isEmpty()) {
                addresses["$label.local".lowercase()]?.let { candidates.addAll(it) }
                addresses[label.lowercase()]?.let { candidates.addAll(it) }
            }
            if (candidates.isEmpty()) continue
            val address = candidates.firstOrNull { it.contains('.') } ?: candidates.first()
            val port = record.port.takeIf { it in 1..65535 } ?: 22
            val hostnames = buildSet {
                if (target.isNotEmpty()) add(target)
                if (label.isNotEmpty()) add("$label.local")
                instanceName.takeIf { it != label }?.let { add(it) }
            }
            result["$address|$port"] = DiscoveredSshHost(label, address, port, hostnames)
        }
        return result.values.sortedWith(compareBy({ it.displayName.lowercase() }, { it.address }))
    }

    private data class SrvRecord(val name: String, val port: Int, val target: String)

    /** Minimal DNS message reader supporting compressed names. */
    private class DnsReader(private val data: ByteArray, private val length: Int) {
        var pos: Int = 0

        fun readU16(): Int {
            if (pos + 2 > length) return 0
            val value = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            pos += 2
            return value
        }

        fun readU32(): Long {
            if (pos + 4 > length) return 0L
            val value = ((data[pos].toLong() and 0xFF) shl 24) or
                ((data[pos + 1].toLong() and 0xFF) shl 16) or
                ((data[pos + 2].toLong() and 0xFF) shl 8) or
                (data[pos + 3].toLong() and 0xFF)
            pos += 4
            return value
        }

        fun readName(): String {
            val builder = StringBuilder()
            var cursor = pos
            var jumped = false
            var steps = 0
            while (cursor < length && steps++ < 128) {
                val len = data[cursor].toInt() and 0xFF
                if (len == 0) {
                    cursor++
                    if (!jumped) pos = cursor
                    break
                }
                if ((len and 0xC0) == 0xC0) {
                    if (cursor + 1 >= length) break
                    val pointer = ((len and 0x3F) shl 8) or (data[cursor + 1].toInt() and 0xFF)
                    if (!jumped) {
                        pos = cursor + 2
                        jumped = true
                    }
                    cursor = pointer
                    continue
                }
                if (cursor + 1 + len > length) break
                if (builder.isNotEmpty()) builder.append('.')
                builder.append(String(data, cursor + 1, len, Charsets.UTF_8))
                cursor += 1 + len
                if (!jumped) pos = cursor
            }
            return builder.toString()
        }
    }

    private fun buildQuery(name: String, type: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeU16(value: Int) {
            out.write((value ushr 8) and 0xFF)
            out.write(value and 0xFF)
        }
        writeU16(0) // transaction id
        writeU16(0) // standard query
        writeU16(1) // one question
        writeU16(0)
        writeU16(0)
        writeU16(0)
        for (label in name.trimEnd('.').split('.')) {
            val bytes = label.toByteArray(Charsets.UTF_8)
            if (bytes.isEmpty()) continue
            out.write(bytes.size and 0xFF)
            out.write(bytes)
        }
        out.write(0)
        writeU16(type)
        writeU16(1) // IN
        return out.toByteArray()
    }

    private companion object {
        const val SERVICE_NAME = "_ssh._tcp.local"
        const val MULTICAST_ADDRESS = "224.0.0.251"
        const val TYPE_A = 1
        const val TYPE_PTR = 12
        const val TYPE_AAAA = 28
        const val TYPE_SRV = 33
        const val TYPE_ANY = 255
    }
}