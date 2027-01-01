package com.rice.ssh.ssh

import com.rice.ssh.data.BackspaceMode
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.terminal.TerminalEmulator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * Runtime state of one live terminal session.
 *
 * Holds the transport, the active terminal emulator, observable connection state and title,
 * timestamps, background status, and any port forwards started for the session. The emulator is
 * exposed through [emulatorFlow] so Compose can rebind when state-synchronizing transports such
 * as Mosh replace it with a shadow emulator.
 *
 * @property sessionKey Stable identifier used by navigation and notification actions.
 * @property notificationId Active-notification ID allocated by SessionManager.
 * @property connection Saved connection that initiated the session.
 * @property transport Underlying SSH, Mosh, Telnet, or local-shell transport.
 * @property terminalType TERM value advertised to the remote side.
 * @property backspaceMode Backspace byte convention for the session.
 * @property initialCols Initial terminal column count.
 * @property initialRows Initial terminal row count.
 * @property maxScrollback Maximum main-screen scrollback lines.
 * @property snippet Optional script sent automatically after connecting.
 */
class TermSession(
    val sessionKey: String = UUID.randomUUID().toString(),
    val notificationId: Int,
    val connection: Connection,
    val transport: Transport,
    val terminalType: String,
    val backspaceMode: BackspaceMode,
    val initialCols: Int = 80,
    val initialRows: Int = 24,
    val maxScrollback: Int = 4000,
    val snippet: String? = null,
    val runtimeCredentials: IdentityCredentials? = null,
) {
    private val _emulator = MutableStateFlow(TerminalEmulator(initialCols, initialRows, maxScrollback))
    /** Observable terminal emulator, replaced when a transport supplies its own screen state. */
    val emulatorFlow: StateFlow<TerminalEmulator> = _emulator



    /** Active emulator used for rendering and input; Mosh replaces this with its shadow emulator. */
    var emulator: TerminalEmulator
        get() = _emulator.value
        internal set(value) { _emulator.value = value }

    /** Current terminal title, initially the connection display name and updated by OSC sequences. */
    val title = MutableStateFlow(connection.displayName)
    private val _state = MutableStateFlow<Pair<SessionState, String?>>(SessionState.CONNECTING to null)
    /** Observable connection state and optional detail message. */
    val state: StateFlow<Pair<SessionState, String?>> = _state

    /** Session creation timestamp in epoch milliseconds. */
    val startedAt: Long = System.currentTimeMillis()
    /** Timestamp when the session first reached the connected state. */
    var connectedAt: Long = 0L
    /** Timestamp when the session entered a terminal disconnected or failed state. */
    var exitedAt: Long = 0L
    /** Reason message recorded when the session ended. */
    var exitMessage: String? = null


    /** Indicates the session is running without a visible terminal screen. */
    @Volatile var backgrounded: Boolean = false

    /** True when the user explicitly disconnected or terminated this session. */
    @Volatile var userDisconnected: Boolean = false

    /** Port forwards started for this session, keyed by forward ID. */
    val activeForwards = java.util.concurrent.ConcurrentHashMap<String, ActiveForward>()

    /** User-visible failures encountered while automatically starting port forwards. */
    val forwardErrors = MutableStateFlow<List<String>>(emptyList())

    /** True while connecting, authenticating, or connected. */
    val isRunning: Boolean get() = _state.value.first == SessionState.CONNECTING ||
        _state.value.first == SessionState.AUTHENTICATING ||
        _state.value.first == SessionState.CONNECTED

    /** True only when the session is currently connected. */
    val isConnected: Boolean get() = _state.value.first == SessionState.CONNECTED

    /**
     * Transitions session state while preserving terminal states.
     *
     * Disconnected and failed states are final; later transport callbacks cannot overwrite them.
     * Entering a terminal state records [exitedAt] and [exitMessage], and entering connected
     * records [connectedAt].
     */
    internal fun updateState(state: SessionState, message: String?) {
        if (_state.value.first == SessionState.DISCONNECTED || _state.value.first == SessionState.FAILED) return
        _state.value = state to message
        if (state == SessionState.DISCONNECTED || state == SessionState.FAILED) {
            exitedAt = System.currentTimeMillis()
            exitMessage = message
        }
        if (state == SessionState.CONNECTED) connectedAt = System.currentTimeMillis()
    }

}

/** Handle to a running port forward, exposing a display description and an idempotent stop action. */
interface ActiveForward {
    val description: String
    fun stop()
}
