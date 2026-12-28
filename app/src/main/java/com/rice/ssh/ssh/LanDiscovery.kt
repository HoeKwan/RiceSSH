package com.rice.ssh.ssh

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.ArrayDeque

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
 * Discovers SSH servers advertised through mDNS/DNS-SD (`_ssh._tcp`).
 *
 * NsdManager only allows one service resolution to be active at a time on some Android
 * versions, so found services are resolved sequentially through a main-thread queue. All state
 * mutation is marshalled onto the main looper to keep callbacks and UI snapshots consistent.
 */
class LanDiscoveryManager(context: Context) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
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

    private val mdnsScanner = MdnsSshScanner(appContext) { hosts ->
        handler.post {
            if (desired) {
                mdnsHosts = hosts
                publish()
            }
        }
    }
    private var mdnsHosts: List<DiscoveredSshHost> = emptyList()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var resolveListener: NsdManager.ResolveListener? = null
    private var resolving = false
    private var generation = 0
    @Volatile
    private var desired = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private val found = LinkedHashMap<String, DiscoveredSshHost>()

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
            handler.postDelayed({ if (desired) syncWifiState() }, 300L)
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
        return networks.any { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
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
        if (!detectWifi()) {
            _wifiAvailable.value = false
            stopInternal()
            return
        }
        if (discoveryListener != null) return
        mdnsScanner.start()
        val nm = nsdManager
        if (nm == null) {
            _scanning.value = true
            return
        }
        val gen = ++generation
        found.clear()
        mdnsHosts = emptyList()
        _hosts.value = emptyList()
        resolveQueue.clear()
        resolving = false
        resolveListener = null

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                handler.post { if (gen == generation) _scanning.value = true }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                handler.post {
                    if (gen != generation) return@post
                    val key = serviceInfo.serviceName.orEmpty()
                    if (resolveQueue.none { it.serviceName == key }) resolveQueue.addLast(serviceInfo)
                    resolveNext(gen)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                handler.post {
                    if (gen != generation) return@post
                    val key = serviceKey(serviceInfo.serviceName.orEmpty())
                    if (found.remove(key) != null) publish()
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                handler.post {
                    if (discoveryListener === this && gen == generation) {
                        discoveryListener = null
                        _scanning.value = false
                    }
                }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                handler.post {
                    if (discoveryListener === this) {
                        discoveryListener = null
                        _scanning.value = false
                    }
                }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                handler.post {
                    if (discoveryListener === this) {
                        discoveryListener = null
                        _scanning.value = false
                    }
                }
            }
        }
        discoveryListener = listener
        _scanning.value = true
        try {
            nm.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Throwable) {
            if (discoveryListener === listener) discoveryListener = null
            _scanning.value = false
        }
    }

    private fun stopInternal() {
        generation++
        mdnsScanner.stop()
        mdnsHosts = emptyList()
        val listener = discoveryListener
        discoveryListener = null
        resolveListener = null
        resolving = false
        resolveQueue.clear()
        if (listener != null) {
            try {
                nsdManager?.stopServiceDiscovery(listener)
            } catch (_: Throwable) {
            }
        }
        _scanning.value = false
        if (found.isNotEmpty() || _hosts.value.isNotEmpty()) {
            found.clear()
            _hosts.value = emptyList()
        }
    }

    private fun resolveNext(gen: Int) {
        if (resolving || resolveQueue.isEmpty()) return
        val nm = nsdManager ?: return
        val info = resolveQueue.removeFirst()
        resolving = true
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                handler.post {
                    if (gen == generation) {
                        resolving = false
                        resolveListener = null
                        resolveNext(gen)
                    }
                }
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                handler.post {
                    if (gen != generation) return@post
                    resolving = false
                    resolveListener = null
                    addResolved(serviceInfo)
                    resolveNext(gen)
                }
            }
        }
        resolveListener = listener
        try {
            nm.resolveService(info, listener)
        } catch (_: Throwable) {
            resolving = false
            resolveListener = null
            resolveNext(gen)
        }
    }

    private fun addResolved(info: NsdServiceInfo) {
        val inet = info.host ?: return
        val rawAddress = inet.hostAddress?.substringBefore('%')?.trim().orEmpty()
        if (rawAddress.isEmpty()) return
        val port = info.port.takeIf { it in 1..65535 } ?: 22
        val name = info.serviceName.orEmpty().trim().trimEnd('.').ifBlank { rawAddress }
        val hostnames = buildSet {
            listOfNotNull(
                runCatching { inet.canonicalHostName }.getOrNull(),
                runCatching { inet.hostName }.getOrNull(),
            ).forEach { value ->
                val clean = value?.trim()?.trimEnd('.')
                if (!clean.isNullOrEmpty() && clean != rawAddress) add(clean)
            }
        }
        val key = serviceKey(name)
        found[key] = DiscoveredSshHost(name, rawAddress, port, hostnames)
        publish()
    }

    private fun publish() {
        val merged = LinkedHashMap<String, DiscoveredSshHost>()
        for (host in mdnsHosts) {
            merged["${host.address.lowercase()}|${host.port}"] = host
        }
        for (host in found.values) {
            merged["${host.address.lowercase()}|${host.port}"] = host
        }
        _hosts.value = merged.values.sortedWith(compareBy({ it.displayName.lowercase() }, { it.address }))
    }

    private fun serviceKey(name: String): String = name.trim().trimEnd('.').lowercase()

    private companion object {
        /** Fully-qualified DNS-SD service type; Android NsdManager requires the trailing dot. */
        const val SERVICE_TYPE = "_ssh._tcp."
    }
}