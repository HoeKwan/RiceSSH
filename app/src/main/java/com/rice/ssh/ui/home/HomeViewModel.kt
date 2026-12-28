package com.rice.ssh.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.data.AppSettings
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionGroup
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.ssh.SessionState
import com.rice.ssh.ssh.TermSession
import com.rice.ssh.ssh.ParsedConnectionUri
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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

    /** Parses `user@host:port` into an SSH URI model, returning null for malformed or URI-scheme input. */
    fun parseQuickInput(input: String): ParsedConnectionUri? {
        val text = input.trim()
        if (text.isEmpty() || text.contains("://")) return null
        val at = text.lastIndexOf('@')
        if (at <= 0) return null
        val username = text.substring(0, at).trim()
        val rest = text.substring(at + 1)
        val colon = rest.lastIndexOf(':')
        if (colon <= 0 || colon != rest.indexOf(':')) return null
        val host = rest.substring(0, colon).trim()
        val port = rest.substring(colon + 1).toIntOrNull() ?: return null
        if (username.isEmpty() || host.isEmpty() || port !in 1..65535) return null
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
