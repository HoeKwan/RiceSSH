package com.rice.ssh.ssh

import android.content.Context
import android.util.Log
import com.rice.ssh.R
import com.rice.ssh.mosh.MoshClientSession
import com.rice.ssh.mosh.MoshExitReason
import com.rice.ssh.mosh.ShadowTerminal
import com.rice.ssh.terminal.TerminalEmulator

/** Implemented by transports that own a screen-state emulator rather than a raw byte stream. */
interface ScreenEmulatorOwner {
    /** Emulator that the terminal UI should render instead of a byte-stream emulator. */
    val screenEmulator: TerminalEmulator?
}

/**
 * Mosh transport that bootstraps over SSH and synchronises a shadow terminal over UDP.
 *
 * Connection flow: run the configured `mosh-server new ...` command on an SSH exec channel,
 * parse `MOSH CONNECT <port> <key>`, create an SSP client with AES-128-OCB3 encryption, and
 * surface the server-driven shadow emulator through [screenEmulator].
 *
 * @param endpoint Target connection, credentials, and optional jump-host chain.
 * @param terminalType TERM value used for the SSH bootstrap and reported terminal type.
 * @param cols Initial terminal column count.
 * @param rows Initial terminal row count.
 * @param moshCommand Remote command used to start mosh-server.
 * @param agentForwarding Whether SSH agent forwarding is enabled for the bootstrap.
 * @param knownHostStore Trust store used by the SSH bootstrap.
 * @param appContext Context used for localized messages.
 */
class MoshTransport(
    private val endpoint: SshEndpoint,
    private val terminalType: String,
    private val cols: Int,
    private val rows: Int,
    private val moshCommand: String,
    private val agentForwarding: Boolean,
    private val knownHostStore: KnownHostStore,
    private val appContext: Context,
) : Transport, ScreenEmulatorOwner {

    /** Receives lifecycle callbacks; terminal output is rendered through the shadow emulator instead. */
    override var listener: TransportListener? = null

    /** Shadow terminal that tracks server-side screen state and diffs. */
    private val shadow = ShadowTerminal(cols.coerceAtLeast(2), rows.coerceAtLeast(1))
    /** Shadow emulator exposed to the terminal UI and SessionManager. */
    override val screenEmulator: TerminalEmulator get() = shadow.emulator

    @Volatile private var session: MoshClientSession? = null
    @Volatile private var closed = false
    @Volatile private var connected = false

    /** Connection metadata for the target endpoint. */
    private val target get() = endpoint.connection
    /** Target host extracted from the connection address. */
    private val host: String
        get() = target.address.substringBefore("://").substringBefore("/").trim()

    /** Starts SSH bootstrap and UDP session setup on a daemon thread. */
    override fun connect(prompter: ConnectPrompter) {
        val t = Thread({ doConnect(prompter) }, "mosh-connect-${target.address}")
        t.isDaemon = true
        t.start()
    }

    /**
     * Runs the Mosh bootstrap, parses server parameters, and starts the UDP client.
     *
     * Failures are reported as [SessionState.FAILED] with localized detail from the server output
     * or exception. A close race at any stage exits without emitting callbacks or starting UDP.
     */
    private fun doConnect(prompter: ConnectPrompter) {
        try {
            listener?.onState(SessionState.CONNECTING, appContext.getString(R.string.mosh_starting))
            prompter.onProgress(appContext.getString(R.string.mosh_starting))
            val ssh = SshTransport(endpoint, terminalType, cols, rows, agentForwarding, knownHostStore, appContext)
            val output = ssh.runExec(moshCommand, prompter)
            if (closed) return
            val match = Regex("MOSH CONNECT (\\d+) ([A-Za-z0-9+/]+)").find(output)
            if (match == null) {
                val detail = output.trim().lines().lastOrNull { it.isNotBlank() } ?: appContext.getString(R.string.mosh_no_connect)
                listener?.onState(SessionState.FAILED, appContext.getString(R.string.mosh_server_start_failed, detail))
                return
            }
            val udpPort = match.groupValues[1].toIntOrNull()
            val key = match.groupValues[2]
            if (udpPort == null || udpPort !in 1..65535) {
                listener?.onState(SessionState.FAILED, appContext.getString(R.string.mosh_invalid_port, match.groupValues[1]))
                return
            }
            if (closed) return
            listener?.onState(SessionState.CONNECTING, appContext.getString(R.string.mosh_connecting_udp, host, udpPort))
            prompter.onProgress(appContext.getString(R.string.mosh_connecting))
            val s = MoshClientSession(
                ip = host,
                port = udpPort,
                key = key,
                columns = shadow.emulator.cols,
                rows = shadow.emulator.rows,
                shadow = shadow,
                onPeerConnected = {
                    if (!closed) {
                        connected = true
                        listener?.onState(SessionState.CONNECTED, appContext.getString(R.string.transport_connected))
                        listener?.onConnected()
                    }
                },
                onLinkStatus = { secs ->
                    if (secs >= 5 && connected) Log.i(TAG, "last contact ${secs}s ago")
                },
                onExit = { reason ->
                    connected = false
                    if (!closed) {
                        when (reason) {
                            MoshExitReason.NORMAL -> listener?.onDisconnected(appContext.getString(R.string.mosh_ended))
                            MoshExitReason.CONNECT_TIMEOUT -> listener?.onState(SessionState.FAILED, appContext.getString(R.string.mosh_timeout))
                            MoshExitReason.SESSION_ERROR -> listener?.onState(SessionState.FAILED, appContext.getString(R.string.mosh_session_error))
                        }
                    }
                },
            )
            session = s
            if (closed) {
                s.close()
                return
            }
            s.start()
        } catch (e: Throwable) {
            if (closed) return
            Log.w(TAG, "mosh connect failed: ${e.javaClass.simpleName}: ${e.message}", e)
            listener?.onState(SessionState.FAILED, e.message ?: e.javaClass.simpleName)
        }
    }

    /** Sends user input through the active Mosh client session. */
    override fun write(data: ByteArray) {
        if (closed || data.isEmpty()) return
        session?.sendData(data)
    }

    /** Sends local dimensions to Mosh unless applying a remote-initiated resize. */
    override fun resize(cols: Int, rows: Int) {
        if (closed) return


        if (shadow.applyingRemoteResize) return
        session?.resize(cols.coerceAtLeast(2), rows.coerceAtLeast(1))
    }

    /** Closes the Mosh session and marks the transport closed. */
    override fun disconnect() {
        if (closed) return
        closed = true
        connected = false
        try {
            session?.close()
        } catch (_: Throwable) {
        }
        session = null
    }

    /** Returns true after the peer is confirmed and until close. */
    override fun isConnected(): Boolean = connected && !closed

    /** Returns a diagnostic description containing target host and port. */
    override fun toString(): String = "MoshTransport($host:${target.port})"

    /** Logging tag for Mosh transport diagnostics. */
    companion object {
        /** Logcat tag. */
        private const val TAG = "MoshTransport"
    }
}
