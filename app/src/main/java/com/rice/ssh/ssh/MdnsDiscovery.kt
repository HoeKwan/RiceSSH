package com.rice.ssh.ssh

import android.content.Context
import android.net.wifi.WifiManager
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

/**
 * Lightweight mDNS/DNS-SD scanner for SSH services advertised as `_ssh._tcp.local`.
 *
 * The multicast socket is bound to the active Wi-Fi network via [android.net.Network.bindSocket]
 * and joins the multicast group on the Wi-Fi interface. Discovery aborts if the Wi-Fi binding
 * fails, ensuring multicast queries never leak onto cellular data when Android's default route
 * is mobile data.
 */
internal class MdnsSshScanner(
    context: Context,
    private val onHosts: (List<DiscoveredSshHost>) -> Unit,
) {
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    @Volatile
    private var generation = 0

    @Volatile
    private var running = false

    @Volatile
    private var socket: MulticastSocket? = null
    private var worker: Thread? = null

    /** Starts multicast discovery on [target]'s Wi-Fi interface if not already running. */
    fun start(target: WifiNetworkTarget) {
        if (running) return
        running = true
        val gen = ++generation
        worker = thread(name = "ricessh-mdns", isDaemon = true) { runLoop(gen, target) }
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

    private fun runLoop(gen: Int, target: WifiNetworkTarget) {
        var multicast: MulticastSocket? = null
        var lock: WifiManager.MulticastLock? = null
        try {
            lock = runCatching {
                wifiManager?.createMulticastLock("ricessh-mdns")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()

            val ms = MulticastSocket(null).apply { reuseAddress = true }
            val boundToWifi = target.network?.let { network ->
                runCatching { network.bindSocket(ms) }.isSuccess
            } ?: true
            if (!boundToWifi) {
                runCatching { ms.close() }
                return
            }
            ms.apply {
                bind(InetSocketAddress(MDNS_PORT))
                timeToLive = 255
                soTimeout = RECEIVE_TIMEOUT_MS
                networkInterface = target.iface
            }
            multicast = ms
            socket = ms

            val group = InetAddress.getByName(MULTICAST_ADDRESS)
            val joined = runCatching {
                ms.joinGroup(InetSocketAddress(group, MDNS_PORT), target.iface)
            }.isSuccess || runCatching { ms.joinGroup(group) }.isSuccess
            if (!joined) return

            val resolver = MdnsResolver()
            var lastSend = 0L
            val buffer = ByteArray(MAX_PACKET_SIZE)
            while (running && gen == generation) {
                val now = System.currentTimeMillis()
                if (now - lastSend >= QUERY_INTERVAL_MS) {
                    lastSend = now
                    resolver.buildQueries().forEach { data ->
                        runCatching { ms.send(DatagramPacket(data, data.size, group, MDNS_PORT)) }
                    }
                }
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    ms.receive(packet)
                    resolver.parse(packet.data, packet.length)?.let(onHosts)
                } catch (_: SocketTimeoutException) {
                    // Periodic loop: resend queries and stay responsive to stop().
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

    private companion object {
        const val SERVICE_NAME = "_ssh._tcp.local"
        const val MULTICAST_ADDRESS = "224.0.0.251"
        const val MDNS_PORT = 5353
        const val QUERY_INTERVAL_MS = 1800L
        const val RECEIVE_TIMEOUT_MS = 400
        const val MAX_PACKET_SIZE = 9000
    }
}

/**
 * Stateful DNS-SD response accumulator for `_ssh._tcp.local` services.
 *
 * Keeps only SSH service PTR/SRV records and resolves their target addresses from A/AAAA
 * records, separating protocol parsing and query construction from socket lifecycle handling.
 */
private class MdnsResolver {
    private val instances = LinkedHashMap<String, SrvRecord>()
    private val addresses = HashMap<String, MutableList<String>>()

    /**
     * Parses one mDNS response packet and returns the current host snapshot when any relevant
     * record changed, or null when the packet had no effect.
     */
    fun parse(data: ByteArray, length: Int): List<DiscoveredSshHost>? {
        if (length < DNS_HEADER_SIZE) return null
        if ((data[2].toInt() and FLAG_RESPONSE) == 0) return null
        val reader = DnsReader(data, length)
        reader.pos = 4
        val questionCount = reader.readU16()
        val answerCount = reader.readU16()
        val authorityCount = reader.readU16()
        val additionalCount = reader.readU16()

        repeat(questionCount) {
            reader.readName()
            if (reader.pos + 4 > length) return null
            reader.pos += 4
        }

        var changed = false
        repeat(answerCount + authorityCount + additionalCount) {
            if (reader.pos >= length) return if (changed) buildHosts() else null
            val recordName = reader.readName().trimEnd('.').lowercase()
            if (reader.pos + 10 > length) return if (changed) buildHosts() else null
            val type = reader.readU16()
            reader.readU16() // class
            reader.readU32() // ttl
            val rdLength = reader.readU16()
            val rdataStart = reader.pos
            if (rdataStart + rdLength > length) return if (changed) buildHosts() else null
            when (type) {
                TYPE_PTR -> {
                    val target = reader.readName().trimEnd('.').lowercase()
                    if (recordName == SERVICE_NAME && target.endsWith(SSH_INSTANCE_SUFFIX)) {
                        if (instances.putIfAbsent(target, SrvRecord()) == null) changed = true
                    }
                }
                TYPE_SRV -> {
                    // Ignore SRV records for unrelated services (AirPlay, TVs, etc.) that share
                    // the mDNS multicast group and may appear in received response packets.
                    if (recordName.endsWith(SSH_INSTANCE_SUFFIX) && rdLength >= SRV_MIN_RDATA_LENGTH) {
                        reader.readU16() // priority
                        reader.readU16() // weight
                        val port = reader.readU16()
                        val target = reader.readName().trimEnd('.').lowercase()
                        val record = SrvRecord(port, target)
                        if (instances[recordName] != record) {
                            instances[recordName] = record
                            changed = true
                        }
                    }
                }
                TYPE_A -> if (rdLength == IPV4_LENGTH) {
                    val address = InetAddress.getByAddress(data.copyOfRange(rdataStart, rdataStart + IPV4_LENGTH))
                        .hostAddress
                    if (!address.isNullOrEmpty() && addAddress(recordName, address)) changed = true
                }
                TYPE_AAAA -> if (rdLength == IPV6_LENGTH) {
                    val address = InetAddress.getByAddress(data.copyOfRange(rdataStart, rdataStart + IPV6_LENGTH))
                        .hostAddress
                    if (!address.isNullOrEmpty() && addAddress(recordName, address)) changed = true
                }
            }
            reader.pos = rdataStart + rdLength
        }
        return if (changed) buildHosts() else null
    }

    /** Builds the periodic query set: service PTR, unresolved instance SRV, and host addresses. */
    fun buildQueries(): List<ByteArray> {
        val queries = ArrayList<ByteArray>()
        queries += buildQuery(SERVICE_NAME, TYPE_PTR)
        val queriedHosts = HashSet<String>()
        for ((instanceName, record) in instances) {
            if (record.port <= 0 || record.target.isBlank()) {
                queries += buildQuery(instanceName, TYPE_ANY)
            } else {
                val target = record.target.lowercase()
                if (addresses[target].isNullOrEmpty() && queriedHosts.add(target)) {
                    queries += buildQuery(record.target, TYPE_A)
                }
            }
        }
        return queries
    }

    private fun addAddress(host: String, address: String): Boolean {
        val list = addresses.getOrPut(host) { ArrayList() }
        if (address in list) return false
        list.add(address)
        return true
    }

    private fun buildHosts(): List<DiscoveredSshHost> {
        val result = LinkedHashMap<String, DiscoveredSshHost>()
        for ((instanceName, record) in instances) {
            if (!instanceName.endsWith(SSH_INSTANCE_SUFFIX)) continue
            val target = record.target.trimEnd('.').lowercase()
            val label = instanceName.removeSuffix(SSH_INSTANCE_SUFFIX).trim()
                .ifBlank { target.substringBefore('.').ifBlank { instanceName } }
            val candidates = LinkedHashSet<String>()
            if (target.isNotEmpty()) candidates += addresses[target].orEmpty()
            if (candidates.isEmpty()) {
                candidates += addresses["$label.local".lowercase()].orEmpty()
                candidates += addresses[label.lowercase()].orEmpty()
            }
            val address = candidates.firstOrNull { it.contains('.') } ?: candidates.firstOrNull() ?: continue
            val port = record.port.takeIf { it in 1..65535 } ?: DEFAULT_SSH_PORT
            val hostnames = buildSet {
                if (target.isNotEmpty()) add(target)
                add("$label.local")
            }
            val host = DiscoveredSshHost(label, address, port, hostnames)
            result[host.endpointKey] = host
        }
        return result.values.sortedWith(compareBy({ it.displayName.lowercase() }, { it.address }))
    }

    private data class SrvRecord(val port: Int = 0, val target: String = "")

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
            while (cursor in 0 until length && steps++ < MAX_NAME_STEPS) {
                val len = data[cursor].toInt() and 0xFF
                when {
                    len == 0 -> {
                        cursor++
                        if (!jumped) pos = cursor
                        return builder.toString()
                    }
                    (len and 0xC0) == 0xC0 -> {
                        if (cursor + 1 >= length) return builder.toString()
                        val pointer = ((len and 0x3F) shl 8) or (data[cursor + 1].toInt() and 0xFF)
                        if (!jumped) {
                            pos = cursor + 2
                            jumped = true
                        }
                        cursor = pointer
                    }
                    else -> {
                        if (cursor + 1 + len > length) return builder.toString()
                        if (builder.isNotEmpty()) builder.append('.')
                        builder.append(String(data, cursor + 1, len, Charsets.UTF_8))
                        cursor += 1 + len
                        if (!jumped) pos = cursor
                    }
                }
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
        const val SSH_INSTANCE_SUFFIX = "._ssh._tcp.local"
        const val DNS_HEADER_SIZE = 12
        const val FLAG_RESPONSE = 0x80
        const val SRV_MIN_RDATA_LENGTH = 6
        const val IPV4_LENGTH = 4
        const val IPV6_LENGTH = 16
        const val DEFAULT_SSH_PORT = 22
        const val MAX_NAME_STEPS = 128
        const val TYPE_A = 1
        const val TYPE_PTR = 12
        const val TYPE_AAAA = 28
        const val TYPE_SRV = 33
        const val TYPE_ANY = 255
    }
}
