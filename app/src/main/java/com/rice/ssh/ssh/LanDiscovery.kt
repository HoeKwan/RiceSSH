package com.rice.ssh.ssh

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * SSH host discovered on the local network.
 *
 * @property serviceName Advertised Bonjour service instance name, or the IP address for hosts
 *   found by subnet probing.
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

    /** Stable identity used to merge and deduplicate discovered endpoints. */
    internal val endpointKey: String get() = "${address.lowercase()}|$port"

    /** Returns true when [connection] points at this discovered SSH endpoint or host name. */
    fun matches(connection: Connection): Boolean {
        if (connection.type != ConnectionType.SSH) return false
        val candidate = normalizeHost(connection.address)
        if (candidate.isEmpty()) return false
        if (candidate == normalizeHost(address)) return true
        if (serviceName.isNotBlank() &&
            (candidate == normalizeHost(serviceName) || candidate == normalizeHost("$serviceName.local"))
        ) {
            return true
        }
        return hostnames.any { normalizeHost(it) == candidate }
    }

    private fun normalizeHost(value: String): String = value
        .trim()
        .removePrefix("[")
        .removeSuffix("]")
        .substringBefore('%')
        .trimEnd('.')
        .lowercase()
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
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _hosts = MutableStateFlow<List<DiscoveredSshHost>>(emptyList())
    /** Currently discovered SSH hosts ordered by display name. */
    val hosts: StateFlow<List<DiscoveredSshHost>> = _hosts

    private var mdnsHosts: List<DiscoveredSshHost> = emptyList()
    private var subnetHosts: List<DiscoveredSshHost> = emptyList()

    private val mdnsScanner = MdnsSshScanner(appContext) { hosts ->
        mainHandler.post {
            if (running) {
                mdnsHosts = hosts
                publish()
            }
        }
    }

    private val subnetScanner = LanSubnetScanner { hosts ->
        mainHandler.post {
            if (running) {
                subnetHosts = hosts
                publish()
            }
        }
    }

    private var started = false
    private var running = false
    private var activeTarget: WifiNetworkTarget? = null
    private var generation = 0
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** Starts discovery when the device is connected to Wi-Fi; waits for Wi-Fi otherwise. */
    fun start() {
        mainHandler.post {
            if (started) return@post
            started = true
            registerWifiCallback()
            syncWifiState()
        }
    }

    /** Stops discovery and clears discovered hosts. */
    fun stop() {
        mainHandler.post {
            started = false
            unregisterWifiCallback()
            stopInternal()
        }
    }

    /** Restarts discovery to refresh stale advertisements. */
    fun restart() {
        mainHandler.post {
            if (!started) return@post
            stopInternal()
            val gen = generation
            mainHandler.postDelayed({ if (started && gen == generation) syncWifiState() }, 300L)
        }
    }

    private fun registerWifiCallback() {
        if (networkCallback != null) return
        val cm = connectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            private fun refresh() {
                mainHandler.post { if (started) syncWifiState() }
            }

            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()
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
        runCatching { connectivityManager?.unregisterNetworkCallback(callback) }
    }

    private fun syncWifiState() {
        if (!hasLocalNetworkPermission()) {
            stopInternal()
            return
        }
        val target = appContext.findWifiNetworkTarget()
        if (target == null) {
            stopInternal()
        } else {
            startInternal(target)
        }
    }

    private fun hasLocalNetworkPermission(): Boolean =
        Build.VERSION.SDK_INT < 37 ||
            ContextCompat.checkSelfPermission(appContext, "android.permission.ACCESS_LOCAL_NETWORK") ==
            PackageManager.PERMISSION_GRANTED

    private fun startInternal(target: WifiNetworkTarget) {
        val current = activeTarget
        if (running && current != null &&
            current.network == target.network &&
            current.iface.name == target.iface.name
        ) {
            return
        }
        if (running) stopInternal()
        running = true
        activeTarget = target
        val gen = ++generation
        mdnsHosts = emptyList()
        subnetHosts = emptyList()
        _hosts.value = emptyList()
        mdnsScanner.start(target)
        // Let mDNS answer first (it supplies friendly host names); also sweep the local subnet
        // shortly after start as a fallback for hosts without mDNS advertisements.
        mainHandler.postDelayed({
            if (running && gen == generation) subnetScanner.start(target)
        }, SUBNET_FALLBACK_DELAY_MS)
    }

    private fun stopInternal() {
        generation++
        running = false
        activeTarget = null
        mdnsScanner.stop()
        subnetScanner.stop()
        mdnsHosts = emptyList()
        subnetHosts = emptyList()
        if (_hosts.value.isNotEmpty()) _hosts.value = emptyList()
    }

    private fun publish() {
        val merged = LinkedHashMap<String, DiscoveredSshHost>()
        // Subnet results are plain IPs; mDNS results replace them when they describe the same
        // endpoint so the friendly service name wins.
        subnetHosts.forEach { merged[it.endpointKey] = it }
        mdnsHosts.forEach { merged[it.endpointKey] = it }
        _hosts.value = merged.values.sortedWith(compareBy({ it.displayName.lowercase() }, { it.address }))
    }

    private companion object {
        const val SUBNET_FALLBACK_DELAY_MS = 1200L
    }
}

/** Active Wi-Fi network binding and its local interface, when available. */
internal data class WifiNetworkTarget(
    val network: Network?,
    val iface: NetworkInterface,
    val address: Inet4Address?,
)

/**
 * Resolves the active Wi-Fi network and interface so discovery sockets can be bound explicitly
 * to Wi-Fi instead of following Android's default route (which may be cellular data).
 *
 * Prefers a network that exposes a usable IPv4 address because subnet probing requires IPv4;
 * falls back to an IPv6-only Wi-Fi interface so mDNS can still operate.
 */
internal fun Context.findWifiNetworkTarget(): WifiNetworkTarget? {
    val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    if (cm != null) {
        @Suppress("DEPRECATION")
        val networks = runCatching { cm.allNetworks }.getOrNull() ?: emptyArray()
        var ipv6Fallback: WifiNetworkTarget? = null
        for (network in networks) {
            val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull() ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val props = runCatching { cm.getLinkProperties(network) }.getOrNull() ?: continue
            val addresses = props.linkAddresses.map { it.address }
            val ipv4 = addresses.filterIsInstance<Inet4Address>().firstOrNull { it.isUsableHostAddress() }
            val chosen = ipv4 ?: addresses.firstOrNull { it.isUsableHostAddress() } ?: continue
            val iface = runCatching { NetworkInterface.getByInetAddress(chosen) }.getOrNull()
                ?.takeIf { it.isUp }
                ?: runCatching { NetworkInterface.getByName(props.interfaceName) }.getOrNull()
                    ?.takeIf { it.isUp }
                ?: continue
            val target = WifiNetworkTarget(network, iface, ipv4)
            if (ipv4 != null) return target
            if (ipv6Fallback == null) ipv6Fallback = target
        }
        if (ipv6Fallback != null) return ipv6Fallback
    }
    val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
        .getOrDefault(emptyList())
    for (iface in interfaces) {
        if (!iface.isUp || iface.isLoopback) continue
        val name = iface.name.lowercase()
        if (!name.startsWith("wlan") && !name.startsWith("wifi")) continue
        val addresses = runCatching { iface.inetAddresses.toList() }.getOrDefault(emptyList())
        val ipv4 = addresses.filterIsInstance<Inet4Address>().firstOrNull { it.isUsableHostAddress() }
        if (ipv4 != null || addresses.any { it.isUsableHostAddress() }) {
            return WifiNetworkTarget(null, iface, ipv4)
        }
    }
    return null
}

private fun InetAddress.isUsableHostAddress(): Boolean =
    !isAnyLocalAddress && !isLoopbackAddress && !isLinkLocalAddress && !isMulticastAddress
