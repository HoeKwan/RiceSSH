package com.rice.ssh.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.data.AppSettings
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionGroup
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.data.Identity
import com.rice.ssh.ssh.DiscoveredSshHost
import com.rice.ssh.ssh.LanDiscoveryManager
import com.rice.ssh.ssh.SessionState
import com.rice.ssh.ssh.TermSession
import com.rice.ssh.ssh.ParsedConnectionUri
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * State holder for the home screen host and session lists.
 *
 * Exposes saved connections, groups, memberships, running sessions, and failed or unexpectedly
 * disconnected background sessions awaiting reconnect, while hiding sessions manually
 * terminated by the user. Also parses `user@host:port` quick-connect input and forwards
 * duplicate/delete and group-creation actions to repositories and the session manager.
 */
class HomeViewModel(private val container: AppContainer) : ViewModel() {
    /** All saved connection profiles. */
    val connections: StateFlow<List<Connection>> = container.connectionRepo.connections
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** All saved connection groups. */
    val groups: StateFlow<List<ConnectionGroup>> = container.connectionRepo.groups
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** Connection-to-group membership pairs. */
    val memberships: StateFlow<List<Pair<String, String>>> = container.connectionRepo.memberships
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** Device-local settings snapshot including the selected host sort mode. */
    val settings: StateFlow<AppSettings> = container.prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())
    /** Most recent successful connection timestamp keyed by connection ID. */
    val lastConnected: StateFlow<Map<String, Long>> = container.connectionRepo.counters
        .map { list -> list.associate { it.connectionId to it.lastConnected } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    private val lanDiscovery = LanDiscoveryManager(container.context)
    /** SSH hosts discovered on the current local network. */
    val lanHosts: StateFlow<List<DiscoveredSshHost>> = lanDiscovery.hosts
    /** Whether local network discovery is actively scanning. */
    val lanScanning: StateFlow<Boolean> = lanDiscovery.scanning

    private val _settingsLoaded = MutableStateFlow(false)
    /** True once persisted settings have emitted at least once. */
    val settingsLoaded: StateFlow<Boolean> = _settingsLoaded

    init {
        viewModelScope.launch {
            container.prefs.settings.first()
            _settingsLoaded.value = true
        }
    }

    /** Starts local network discovery. */
    fun startLanDiscovery() = lanDiscovery.start()

    /** Stops local network discovery and clears discovered hosts. */
    fun stopLanDiscovery() = lanDiscovery.stop()

    /** Restarts local network discovery to refresh advertisements. */
    fun restartLanDiscovery() = lanDiscovery.restart()

    /** Marks the local discovery introduction dialog as seen. */
    fun markLanDiscoveryIntroSeen() {
        viewModelScope.launch { container.prefs.setLanDiscoveryIntroSeen(true) }
    }

    /** Saves a discovered SSH host as a new connection if no matching saved host exists. */
    fun saveDiscoveredHost(host: DiscoveredSshHost) {
        viewModelScope.launch {
            val existing = container.connectionRepo.all().firstOrNull {
                it.type == ConnectionType.SSH &&
                    it.address.equals(host.address, ignoreCase = true) &&
                    it.port == host.port
            }
            if (existing == null) {
                container.connectionRepo.save(
                    Connection(
                        nickname = host.displayName,
                        address = host.address,
                        port = host.port,
                        type = ConnectionType.SSH,
                    )
                )
            }
        }
    }

    /**
     * Saves a quick-connect target and invokes [onSaved] with the saved connection ID.
     *
     * Reuses an identity with the same username when available so a password entered on the
     * resulting saved connection can be persisted; falls back to the transient quick session
     * when saving fails.
     */
    fun saveQuickConnection(parsed: ParsedConnectionUri, onSaved: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val username = parsed.username?.takeIf { it.isNotBlank() }
                val existing = container.connectionRepo.all().firstOrNull { conn ->
                    conn.type == parsed.type &&
                        conn.address.equals(parsed.host, ignoreCase = true) &&
                        conn.port == parsed.port &&
                        (username == null || container.identityRepo.get(conn.identityId)?.username == username)
                }
                val saved = if (existing != null) {
                    existing
                } else {
                    val identity = username?.let { name ->
                        container.identityRepo.all().firstOrNull { it.username == name && it.nickname == name }
                            ?: container.identityRepo.save(Identity(nickname = name, username = name))
                    }
                    val hostPart = if (parsed.host.contains(':')) "[${parsed.host}]" else parsed.host
                    val label = when {
                        username != null && parsed.port == 22 -> "$username@$hostPart"
                        username != null -> "$username@$hostPart:${parsed.port}"
                        parsed.port == 22 -> hostPart
                        else -> "$hostPart:${parsed.port}"
                    }
                    container.connectionRepo.save(
                        Connection(
                            nickname = label,
                            address = parsed.host,
                            port = parsed.port,
                            type = parsed.type,
                            identityId = identity?.id,
                        )
                    )
                }
                onSaved(saved.id)
            } catch (_: Throwable) {
                onSaved(null)
            }
        }
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    /** Running sessions plus failed/unexpectedly disconnected sessions, excluding manual disconnects. */
    val sessions: StateFlow<List<TermSession>> = container.sessionManager.sessions
        .flatMapLatest { list ->
            if (list.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(list.map { it.state }) { states ->
                    list.filterIndexed { index, session ->
                        when (states[index].first) {
                            SessionState.CONNECTING,
                            SessionState.AUTHENTICATING,
                            SessionState.CONNECTED,
                            SessionState.FAILED,
                            -> true
                            SessionState.DISCONNECTED -> !session.userDisconnected
                        }
                    }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Parses `user@host[:port]` into an SSH URI model, defaulting to port 22 when omitted. */
    fun parseQuickInput(input: String): ParsedConnectionUri? {
        val text = input.trim()
        if (text.isEmpty() || text.contains("://")) return null
        val at = text.lastIndexOf('@')
        if (at <= 0) return null
        val username = text.substring(0, at).trim()
        val rest = text.substring(at + 1).trim()
        if (username.isEmpty() || rest.isEmpty()) return null
        val host: String
        val port: Int
        if (rest.startsWith("[")) {
            val end = rest.indexOf(']')
            if (end <= 1) return null
            host = rest.substring(1, end).trim()
            val tail = rest.substring(end + 1)
            port = if (tail.isEmpty()) {
                ConnectionType.SSH.defaultPort
            } else {
                val digits = tail.removePrefix(":").takeIf { tail.startsWith(":") } ?: return null
                digits.toIntOrNull() ?: return null
            }
        } else {
            val colon = rest.lastIndexOf(':')
            if (colon > 0 && rest.indexOf(':') == colon) {
                host = rest.substring(0, colon).trim()
                port = rest.substring(colon + 1).toIntOrNull() ?: return null
            } else {
                host = rest
                port = ConnectionType.SSH.defaultPort
            }
        }
        if (host.isEmpty() || port !in 1..65535) return null
        return ParsedConnectionUri(ConnectionType.SSH, host, port, username, null)
    }

    /** Disconnects the running session with [sessionKey]. */
    fun disconnect(sessionKey: String) = container.sessionManager.disconnect(sessionKey)

    /** Removes a finished session entry from the live list. */
    fun removeFinished(sessionKey: String) = container.sessionManager.remove(sessionKey)

    /** Duplicates the connection with [id] in the background. */
    fun duplicateConnection(id: String) {
        viewModelScope.launch { container.connectionRepo.duplicate(id) }
    }

    /** Deletes the connection with [id] in the background. */
    fun deleteConnection(id: String) {
        viewModelScope.launch { container.connectionRepo.delete(id) }
    }

    /** Deletes the group with [id] in the background. */
    fun deleteGroup(id: String) {
        viewModelScope.launch { container.connectionRepo.deleteGroup(id) }
    }

    /** Creates a named group after trimming; blank names are ignored. */
    fun createGroup(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            container.connectionRepo.saveGroup(ConnectionGroup(name = trimmed))
        }
    }

    /** Renames the group with [id] after trimming; blank names are ignored. */
    fun renameGroup(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val group = container.connectionRepo.allGroups().firstOrNull { it.id == id } ?: return@launch
            container.connectionRepo.saveGroup(group.copy(name = trimmed))
        }
    }

    /**
     * Persists the selected host list sort mode.
     *
     * @param mode One of the `HOST_SORT_*` constants defined on [AppSettings].
     */
    fun setHostSortMode(mode: Int) {
        viewModelScope.launch { container.prefs.setHostSortMode(mode) }
    }

    /**
     * Persists a manually dragged connection order and switches to custom sorting.
     *
     * @param orderedIds Connection IDs in their new display order.
     */
    fun reorderConnections(orderedIds: List<String>) {
        viewModelScope.launch {
            container.connectionRepo.reorderConnections(orderedIds)
            container.prefs.setHostSortMode(AppSettings.HOST_SORT_CUSTOM)
        }
    }

    /**
     * Persists a manually dragged group order and switches to custom sorting.
     *
     * @param orderedIds Group IDs in their new display order.
     */
    fun reorderGroups(orderedIds: List<String>) {
        viewModelScope.launch {
            container.connectionRepo.reorderGroups(orderedIds)
            container.prefs.setHostSortMode(AppSettings.HOST_SORT_CUSTOM)
        }
    }
}
