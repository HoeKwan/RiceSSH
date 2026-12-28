package com.rice.ssh.ssh

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * SSH host discovered through mDNS/DNS-SD on the local network.
 *
 * @property serviceName Advertised Bonjour service instance name, such as `myserver`.
 * @property address Resolved IPv4 or IPv6 host address.
 * @property port SSH port advertised by the service, defaulting to 22.
 * @property hostnames Additional hostnames associated with the resolved address.
 */
data class DiscoveredSshHost(
    val serviceName: String,
    val address: String,
    val port: Int,
    val hostnames: Set<String> = emptySet(),
) {
    /** Friendly title shown in discovery cards. */
    val displayName: String get() = serviceName.ifBlank { address }

    /** Formatted `address:port` endpoint, bracketing IPv6 literals. */
    val endpoint: String get() = if (address.contains(':')) "[$address]:$port" else "$address:$port"

    /** Returns true when [connection] points at this discovered SSH endpoint or host name. */
    fun matches(connection: Connection): Boolean {
        if (connection.type != ConnectionType.SSH) return false
        val candidate = connection.address.trim()
            .removePrefix("[")
            .removeSuffix("]")
            .substringBefore('%')
            .lowercase()
        if (candidate.isEmpty()) return false
        if (candidate == address.substringBefore('%').lowercase()) return true
        if (candidate == serviceName.lowercase() || candidate == "$serviceName.local") return true
        return hostnames.any { it.lowercase() == candidate }
    }
}

/**
 * Manages local SSH discovery while the device is connected to Wi-Fi.
 *
 * Discovery combines multicast DNS (`_ssh._tcp.local`) with a constrained TCP/22 sweep of the
 * local `/24` subnet as a fallback for devices whose Wi-Fi stack filters or de-prioritizes
 * multicast traffic. Both probes are bound to the active Wi-Fi network, so discovery never runs
 * over cellular data and still works when Android's default route is mobile data.
 */
class LanDiscoveryManager(context: Context) {
    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val handler = Handler(Looper.getMainLooper())

    private val _hosts = MutableStateFlow<List<DiscoveredSshHost>>(emptyList())
    /** Currently discovered SSH hosts ordered by display name. */
    val hosts: StateFlow<List<DiscoveredSshHost>> = _hosts

    private val _scanning = MutableStateFlow(false)
    /** Whether service discovery is actively listening. */
    val scanning: StateFlow<Boolean> = _scanning

    private val _wifiAvailable = MutableStateFlow(false)
    /** Whether the device is currently connected to a Wi-Fi network. */
    val wifiAvailable: StateFlow<Boolean> = _wifiAvailable

    private var mdnsHosts: List<DiscoveredSshHost> = emptyList()
    private var subnetHosts: List<DiscoveredSshHost> = emptyList()

    private val mdnsScanner = MdnsSshScanner(appContext) { hosts ->
        handler.post {
            if (desired && active) {
                mdnsHosts = hosts
                publish()
            }
        }
    }

    private val subnetScanner = LanSubnetScanner(appContext) { hosts ->
        handler.post {
            if (desired && active) {
                subnetHosts = hosts
                publish()
            }
        }
    }

    @Volatile
    private var desired = false
    private var active = false
    private var generation = 0
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** Starts discovery when the device is connected to Wi-Fi; waits for Wi-Fi otherwise. */
    fun start() {
        desired = true
        handler.post {
            registerWifiCallback()
            syncWifiState()
        }
    }

    /** Stops discovery and clears discovered hosts. */
    fun stop() {
        desired = false
        handler.post {
            unregisterWifiCallback()
            stopInternal()
            _wifiAvailable.value = false
        }
    }

    /** Restarts discovery to refresh stale advertisements. */
    fun restart() {
        desired = true
        handler.post {
            registerWifiCallback()
            stopInternal()
            val gen = generation
            handler.postDelayed({ if (desired && gen == generation) syncWifiState() }, 300L)
        }
    }

    private fun registerWifiCallback() {
        if (networkCallback != null) return
        val cm = connectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                handler.post { if (desired) syncWifiState() }
            }

            override fun onLost(network: Network) {
                handler.post { if (desired) syncWifiState() }
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                handler.post { if (desired) syncWifiState() }
            }
        }
        networkCallback = callback
        try {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            cm.registerNetworkCallback(request, callback)
        } catch (_: Throwable) {
            networkCallback = null
        }
    }

    private fun unregisterWifiCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        try {
            connectivityManager?.unregisterNetworkCallback(callback)
        } catch (_: Throwable) {
        }
    }

    private fun detectWifi(): Boolean {
        val cm = connectivityManager ?: return false
        @Suppress("DEPRECATION")
        val networks = cm.allNetworks
        val fromManager = networks.any { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        if (fromManager) return true
        return runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { iface ->
                iface.isUp && !iface.isLoopback &&
                    (iface.name.startsWith("wlan", ignoreCase = true) ||
                        iface.name.startsWith("wifi", ignoreCase = true)) &&
                    iface.inetAddresses.toList().any { it is Inet4Address && !it.isLinkLocalAddress }
            }
        }.getOrDefault(false)
    }

    private fun syncWifiState() {
        val hasWifi = detectWifi()
        _wifiAvailable.value = hasWifi
        if (hasWifi) {
            startInternal()
        } else {
            stopInternal()
        }
    }

    private fun startInternal() {
        if (active) return
        if (!detectWifi()) {
            _wifiAvailable.value = false
            return
        }
        active = true
        val gen = ++generation
        mdnsHosts = emptyList()
        subnetHosts = emptyList()
        _hosts.value = emptyList()
        _scanning.value = true
        mdnsScanner.start()
        // Let mDNS answer first (it supplies friendly host names); if no service answers shortly
        // after start, sweep the local subnet for TCP port 22 as a fallback.
        handler.postDelayed({
            if (desired && active && gen == generation) {
                subnetScanner.start()
            }
        }, 1200L)
    }

    private fun stopInternal() {
        generation++
        active = false
        mdnsScanner.stop()
        subnetScanner.stop()
        mdnsHosts = emptyList()
        subnetHosts = emptyList()
        if (_hosts.value.isNotEmpty()) _hosts.value = emptyList()
        _scanning.value = false
    }

    private fun publish() {
        val merged = LinkedHashMap<String, DiscoveredSshHost>()
        for (host in subnetHosts) {
            merged["${host.address.lowercase()}|${host.port}"] = host
        }
        for (host in mdnsHosts) {
            merged["${host.address.lowercase()}|${host.port}"] = host
        }
        _hosts.value = merged.values.sortedWith(compareBy({ it.displayName.lowercase() }, { it.address }))
    }
}

/** Active Wi-Fi network binding and its local IPv4 interface, when available. */
internal data class WifiNetworkTarget(
    val network: Network?,
    val iface: NetworkInterface,
    val address: Inet4Address?,
)

/**
 * Resolves the active Wi-Fi network and interface so discovery sockets can be bound explicitly
 * to Wi-Fi instead of following Android's default route (which may be cellular data).
 */
internal fun Context.findWifiNetworkTarget(): WifiNetworkTarget? {
    val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    if (cm != null) {
        @Suppress("DEPRECATION")
        val networks = runCatching { cm.allNetworks }.getOrNull() ?: emptyArray()
        for (network in networks) {
            val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull() ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val props = runCatching { cm.getLinkProperties(network) }.getOrNull()
            val addresses = props?.linkAddresses?.map { it.address }.orEmpty()
            val ipv4 = addresses.filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            val any = ipv4 ?: addresses.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            val iface = any?.let { runCatching { NetworkInterface.getByInetAddress(it) }.getOrNull() }
            if (iface != null) return WifiNetworkTarget(network, iface, ipv4)
        }
    }
    val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
        .getOrDefault(emptyList())
    for (iface in interfaces) {
        if (!iface.isUp || iface.isLoopback) continue
        val name = iface.name.lowercase()
        if (!name.startsWith("wlan") && !name.startsWith("wifi")) continue
        val ipv4 = runCatching { iface.inetAddresses.toList() }.getOrDefault(emptyList())
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
        return WifiNetworkTarget(null, iface, ipv4)
    }
    return null
}