package com.rice.ssh.ssh

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.rice.ssh.AppContainer
import com.rice.ssh.R
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.data.ScriptExecution
import com.rice.ssh.data.HostKey as StoredHostKey
import com.rice.ssh.data.AppSettings
import com.rice.ssh.service.SessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Owns the set of live sessions for the process.
 *
 * Creates transports from saved connection settings, wires emulator callbacks to transport
 * resize/write operations and bell/clipboard side effects, starts sessions asynchronously,
 * launches the foreground service, and tears down forwards and notifications on disconnect.
 * Sessions survive screen changes and app backgrounding until explicitly removed or closed.
 */
class SessionManager(private val container: AppContainer) {

    private val context: Context get() = container.context
    private val _sessions = MutableStateFlow<List<TermSession>>(emptyList())
    /** Observable list of all live sessions in creation order. */
    val sessions: StateFlow<List<TermSession>> = _sessions

    private val nextNotificationId = AtomicInteger(4200)
    private val scope = CoroutineScope(Dispatchers.IO)

    /**
     * Reusable low-volume tone generator for the terminal bell sound.
     *
     * The generator uses the notification audio stream so the beep honours the device's
     * notification volume and silent mode. Initialization is lazy and guarded because some
     * audio configurations can fail to create a native ToneGenerator instance.
     */
    private val bellTone: ToneGenerator? by lazy {
        runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, BELL_TONE_VOLUME) }.getOrNull()
    }

    /** Finds a live session by key, returning null for null or unknown keys. */
    fun find(sessionKey: String?): TermSession? = sessionKey?.let { key -> _sessions.value.firstOrNull { it.sessionKey == key } }



    /**
     * Creates, wires, registers, and asynchronously connects a new terminal session.
     *
     * Resolves the saved identity and jump-host chain, creates the appropriate transport, loads
     * any post-connect script, installs the screen emulator for state-synchronizing transports,
     * and starts the foreground service. Connection work runs on a daemon thread; connection
     * failures are reflected through session state rather than thrown.
     *
     * @param connection Connection profile to open.
     * @param cols Initial terminal columns.
     * @param rows Initial terminal rows.
     * @param prompter Blocking UI bridge for host-key and credential prompts.
     * @param overrideCredentials Credentials entered for a one-off quick connection.
     * @return Registered session before the transport finishes connecting.
     */
    suspend fun start(
        connection: Connection,
        cols: Int,
        rows: Int,
        prompter: ConnectPrompter,
        overrideCredentials: IdentityCredentials? = null,
    ): TermSession {
        val settings = container.prefs.current()
        val type = connection.type
        val transport: Transport = when (type) {
            ConnectionType.SSH -> {
                val endpoint = buildEndpoint(connection, overrideCredentials)
                SshTransport(
                    endpoint = endpoint,
                    terminalType = settings.emulatorType,
                    cols = cols,
                    rows = rows,
                    agentForwarding = settings.agentForwarding,
                    knownHostStore = knownHostStore,
                    appContext = context,
                )
            }
            ConnectionType.MOSH -> {

                val endpoint = buildEndpoint(connection, overrideCredentials)
                MoshTransport(
                    endpoint = endpoint,
                    terminalType = settings.emulatorType,
                    cols = cols,
                    rows = rows,
                    moshCommand = connection.moshCommand?.takeIf { it.isNotBlank() } ?: settings.moshServerCommand,
                    agentForwarding = settings.agentForwarding,
                    knownHostStore = knownHostStore,
                    appContext = context,
                )
            }
            ConnectionType.TELNET -> TelnetTransport(connection, cols, rows, context)
            ConnectionType.LOCAL -> LocalTransport(connection, settings.emulatorType, context.getExternalFilesDir(null)?.absolutePath ?: File(context.filesDir, "home").absolutePath, context)
        }

        val snippetText = container.snippetRepo.resolveContent(connection.snippetId)

        val session = TermSession(
            notificationId = nextNotificationId.incrementAndGet(),
            connection = connection,
            transport = transport,
            terminalType = settings.emulatorType,
            backspaceMode = connection.backspaceMode,
            initialCols = cols,
            initialRows = rows,
            snippet = snippetText,
            runtimeCredentials = overrideCredentials,
        )



        if (transport is ScreenEmulatorOwner) {
            transport.screenEmulator?.let { session.emulator = it }
        }

        fun wireEmulator(emulator: com.rice.ssh.terminal.TerminalEmulator) {
            emulator.onResized = { c, r -> transport.resize(c, r) }


            emulator.onResponse = if (transport is ScreenEmulatorOwner) null else ({ bytes -> transport.write(bytes) })
            emulator.onBell = { handleBell(settings) }
            emulator.onClipboard = { text -> copyToClipboard(text) }
            emulator.onTitleChanged = { title -> if (title.isNotBlank()) session.title.value = title }
        }
        wireEmulator(session.emulator)

        transport.listener = object : TransportListener {
            override fun onState(state: SessionState, message: String?) {
                session.updateState(state, message)
            }

            override fun onOutput(data: ByteArray, length: Int) {
                session.emulator.write(data, 0, length)
            }

            override fun onConnected() {
                session.updateState(SessionState.CONNECTED, null)
                scope.launch { startForwards(session) }
                scope.launch {
                    try {
                        container.connectionRepo.incrementCounter(connection.id)
                    } catch (e: Throwable) {
                        Log.w(TAG, "counter: ${e.message}")
                    }
                    val snip = snippetText
                    if (!snip.isNullOrEmpty()) {
                        delay(500)
                        ScriptExecution.send(snip) { bytes -> transport.write(bytes) }
                    }
                }
            }

            override fun onDisconnected(reason: String?) {
                session.updateState(SessionState.DISCONNECTED, reason ?: context.getString(R.string.session_connection_closed))
                session.activeForwards.values.forEach { try { it.stop() } catch (_: Throwable) {} }
                session.activeForwards.clear()
            }
        }

        _sessions.value = _sessions.value + session
        SessionService.ensureStarted(context)

        val connectThread = Thread({
            try {
                transport.connect(prompter)
            } catch (e: Throwable) {
                session.updateState(SessionState.FAILED, e.message ?: e.javaClass.simpleName)
            }
        }, "session-connect-${session.notificationId}")
        connectThread.isDaemon = true
        connectThread.start()

        return session
    }

    /**
     * Resolves a connection and its jump-host chain into an [SshEndpoint].
     *
     * Recursively follows [Connection.viaId] up to five hops, rejecting non-SSH or self-referencing
     * jump hosts. At depth zero, one-off credentials override the saved identity; referenced
     * managed SSH keys take precedence over inline identity keys. Secrets are decrypted just in
     * time and are not persisted here.
     */
    private suspend fun buildEndpoint(connection: Connection, overrideCredentials: IdentityCredentials? = null, depth: Int = 0): SshEndpoint {
        val identity = if (depth == 0 && overrideCredentials != null) null else container.identityRepo.get(connection.identityId)
        val credentials = if (depth == 0 && overrideCredentials != null) overrideCredentials else identity?.let {
            val managedKey = container.sshKeyRepo.get(it.sshKeyId)
            com.rice.ssh.ssh.IdentityCredentials(
                id = it.id,
                nickname = it.nickname,
                username = it.username,
                password = container.identityRepo.passwordOf(it),
                privateKey = if (managedKey != null) container.sshKeyRepo.privateKeyOf(managedKey) else container.identityRepo.privateKeyOf(it),
                privateKeyPassphrase = if (managedKey != null) container.sshKeyRepo.passphraseOf(managedKey) else container.identityRepo.keyPassphraseOf(it),
            )
        }
        val via = if (!connection.viaId.isNullOrBlank() && depth < 5) {
            val viaConn = container.connectionRepo.get(connection.viaId)
            if (viaConn != null && viaConn.id != connection.id && viaConn.type == ConnectionType.SSH) {
                buildEndpoint(viaConn, null, depth + 1)
            } else null
        } else null
        return SshEndpoint(connection, credentials, via)
    }

    /**
     * Starts all saved port-forward rules for [session]'s connection as soon as it connects.
     *
     * Running this in the session manager keeps forwards independent of whether a terminal screen
     * is visible, so background tile sessions and sessions started from the host list activate
     * their rules immediately. Failures are retained on the session for the terminal UI to report.
     */
    private suspend fun startForwards(session: TermSession) {
        if (!session.isConnected) return
        val forwards = try {
            container.portForwardRepo.all()
        } catch (e: Throwable) {
            Log.w(TAG, "load forwards: ${e.message}")
            emptyList()
        }
        val failures = mutableListOf<String>()
        for (f in forwards.filter { it.connectionId == session.connection.id }) {
            if (!session.activeForwards.containsKey(f.id) && session.isConnected) {
                try {
                    session.activeForwards[f.id] = PortForwarder.start(session, f, context)
                } catch (e: Throwable) {
                    Log.w("PortForward", "start failed for ${f.name}: ${e.message}", e)
                    failures.add("${f.name}: ${e.message}")
                }
            }
        }
        if (failures.isNotEmpty() && session.isConnected) {
            session.forwardErrors.value = failures
        }
    }

    /** Bridges synchronous JSch host-key callbacks to suspend repository access using blocking IO. */
    private val knownHostStore = object : KnownHostStore {
        /** Loads a trusted host key for the given `host:port` identifier. */
        override fun find(hostKey: String): StoredHostKey? = runBlocking(Dispatchers.IO) {
            container.hostKeyRepo.get(hostKey)
        }

        /** Persists a newly trusted host key. */
        override fun save(hostKey: StoredHostKey) {
            runBlocking(Dispatchers.IO) { container.hostKeyRepo.save(hostKey) }
        }
    }

    /** Disconnects a session, stops its active forwards, and records the disconnected state. */
    fun disconnect(sessionKey: String) {
        val session = find(sessionKey) ?: return
        session.userDisconnected = true
        try {
            session.transport.disconnect()
        } catch (_: Throwable) {
        }
        session.updateState(SessionState.DISCONNECTED, context.getString(R.string.session_disconnected))
        session.activeForwards.values.forEach { try { it.stop() } catch (_: Throwable) {} }
        session.activeForwards.clear()
    }


    /** Removes a finished session from the live list; running sessions are left untouched. */
    fun remove(sessionKey: String) {
        val session = find(sessionKey) ?: return
        if (session.isRunning) return
        _sessions.value = _sessions.value.filterNot { it.sessionKey == sessionKey }
    }

    /** Copies OSC 52 clipboard text to the Android clipboard. */
    private fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("RiceSSH", text))
    }

    /** Applies the configured bell behaviour: silent, vibration, or a subtle device beep. */
    private fun handleBell(settings: AppSettings) {
        when (settings.bellMode) {
            1 -> {
                try {
                    val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                    } else {
                        @Suppress("DEPRECATION")
                        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                    }
                    vibrator.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE))
                } catch (_: Throwable) {
                }
            }
            2 -> {
                try {
                    bellTone?.startTone(ToneGenerator.TONE_PROP_BEEP, BELL_TONE_DURATION_MS)
                } catch (_: Throwable) {
                }
            }
        }
    }

    /** Logging constants and bell tone parameters for session management. */
    companion object {
        /** Logcat tag. */
        private const val TAG = "SessionManager"

        /** Low output volume (out of 100) that keeps the terminal bell subtle. */
        private const val BELL_TONE_VOLUME = 35

        /** Duration of the short terminal beep in milliseconds. */
        private const val BELL_TONE_DURATION_MS = 120
    }
}
