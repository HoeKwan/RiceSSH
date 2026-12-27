package com.rice.ssh.ssh

import android.content.Context
import android.util.Log
import com.rice.ssh.R
import com.rice.ssh.data.Connection
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Minimal RFC 854 Telnet transport.
 *
 * Implements IAC escape handling, option negotiation for ECHO, SGA, TTYPE, and NAWS, and
 * terminal-type sub-negotiation sufficient for switches, routers, and telnetd hosts. Reads
 * run on a dedicated daemon thread; writes are serialized on a single-thread executor so
 * concurrent keystrokes cannot interleave IAC-escaped bytes.
 *
 * @param connection Saved or transient Telnet connection.
 * @param cols Initial terminal column count.
 * @param rows Initial terminal row count.
 * @param appContext Context used for localized messages.
 */
class TelnetTransport(
    private val connection: Connection,
    cols: Int,
    rows: Int,
    private val appContext: Context,
) : Transport {

    /** Receives state changes, output bytes, and disconnect events. */
    override var listener: TransportListener? = null
    private var socket: Socket? = null
    private var output: OutputStream? = null
    private val cols = cols.coerceAtLeast(2)
    private val rows = rows.coerceAtLeast(1)
    @Volatile private var closed = false
    @Volatile private var connected = false
    private val ioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "telnet-io-${connection.address}").apply { isDaemon = true }
    }

    /** Returns true after a successful TCP connect until disconnect or peer EOF. */
    override fun isConnected(): Boolean = connected && !closed

    /** Connects the socket and starts the Telnet read loop on a daemon thread. */
    override fun connect(prompter: ConnectPrompter) {
        val host = connection.address.trim()
        val port = if (connection.port > 0) connection.port else 23
        Thread({
            try {
                listener?.onState(SessionState.CONNECTING, appContext.getString(R.string.transport_connecting_to, host))
                val s = Socket()
                s.connect(InetSocketAddress(host, port), 15000)
                if (closed) { s.close(); return@Thread }
                s.tcpNoDelay = true
                socket = s
                output = s.getOutputStream()
                connected = true
                listener?.onState(SessionState.CONNECTED, appContext.getString(R.string.transport_connected))
                listener?.onConnected()
                readLoop(s.getInputStream())
            } catch (e: Throwable) {
                if (closed) return@Thread
                connected = false
                val message = when (e) {
                    is UnknownHostException -> appContext.getString(R.string.telnet_resolve_failed, host)
                    is ConnectException -> appContext.getString(R.string.telnet_refused, host, port)
                    is SocketTimeoutException -> appContext.getString(R.string.telnet_timeout)
                    else -> e.message ?: e.javaClass.simpleName
                }
                listener?.onState(SessionState.FAILED, message)
            }
        }, "telnet-connect-$host").apply { isDaemon = true }.start()
    }

    /**
     * Reads socket bytes, removes Telnet control sequences, and emits application data.
     *
     * Maintains a small state machine for normal data, IAC commands, option negotiation, and
     * sub-negotiation. Escaped `IAC IAC` bytes are emitted as a single `0xFF` data byte.
     */
    private fun readLoop(input: InputStream) {
        val buf = ByteArray(8192)
        val out = ByteArrayOutputStream()

        var state = 0
        var sbBuf = ByteArrayOutputStream()
        var pendingCmd = 0
        try {
            while (!closed) {
                val n = input.read(buf)
                if (n < 0) break
                out.reset()
                for (i in 0 until n) {
                    val b = buf[i].toInt() and 0xFF
                    when (state) {
                        0 -> if (b == IAC) state = 1 else out.write(b)
                        1 -> when (b) {
                            IAC -> { out.write(IAC); state = 0 }
                            DO, DONT, WILL, WONT -> { pendingCmd = b; state = 2 }
                            SB -> { sbBuf.reset(); state = 3 }
                            else -> state = 0
                        }
                        2 -> {
                            handleNegotiation(pendingCmd, b)
                            state = 0
                        }
                        3 -> when (b) {
                            IAC -> state = 4
                            else -> sbBuf.write(b)
                        }
                        4 -> when (b) {
                            SE -> {
                                handleSubNegotiation(sbBuf.toByteArray())
                                state = 0
                            }
                            IAC -> { sbBuf.write(IAC); state = 3 }
                            else -> state = 3
                        }
                    }
                }
                if (out.size() > 0) {
                    val data = out.toByteArray()
                    listener?.onOutput(data, data.size)
                }
            }
            if (!closed) {
                connected = false
                listener?.onDisconnected(null)
            }
        } catch (e: Throwable) {
            if (!closed) {
                connected = false
                listener?.onDisconnected(e.message)
            }
        }
    }

    /** Writes a small control sequence synchronously under the transport lock. */
    private fun sendRaw(vararg bytes: Int) {
        val o = output ?: return
        try {
            synchronized(this) {
                o.write(ByteArray(bytes.size) { bytes[it].toByte() })
                o.flush()
            }
        } catch (_: Throwable) {
        }
    }

    /** Responds to DO/DONT/WILL/WONT requests according to client capabilities. */
    private fun handleNegotiation(cmd: Int, option: Int) {
        when (cmd) {
            DO -> when (option) {
                OPT_SGA -> sendRaw(IAC, WILL, OPT_SGA)
                OPT_TTYPE -> sendRaw(IAC, WILL, OPT_TTYPE)
                OPT_NAWS -> {
                    sendRaw(IAC, WILL, OPT_NAWS)
                    sendWindowSize()
                }
                OPT_ECHO -> sendRaw(IAC, WONT, OPT_ECHO)
                else -> sendRaw(IAC, WONT, option)
            }
            WILL -> when (option) {
                OPT_ECHO, OPT_SGA -> sendRaw(IAC, DO, option)
                else -> sendRaw(IAC, DONT, option)
            }
            DONT -> sendRaw(IAC, WONT, option)
            WONT -> sendRaw(IAC, DONT, option)
        }
    }

    /** Answers TERMINAL-TYPE SEND requests with VT100. */
    private fun handleSubNegotiation(data: ByteArray) {
        if (data.isEmpty()) return
        val option = data[0].toInt() and 0xFF
        if (option == OPT_TTYPE && data.size >= 2 && (data[1].toInt() and 0xFF) == 1) {
            val type = "VT100".toByteArray(Charsets.US_ASCII)
            val payload = byteArrayOf(IAC.toByte(), SB.toByte(), OPT_TTYPE.toByte(), 0, *type, IAC.toByte(), SE.toByte())
            try {
                synchronized(this) {
                    output?.write(payload)
                    output?.flush()
                }
            } catch (_: Throwable) {
            }
        }
    }

    /** Sends the negotiated terminal dimensions as an NAWS sub-negotiation payload. */
    private fun sendWindowSize() {
        val w = cols.coerceIn(0, 65535)
        val h = rows.coerceIn(0, 65535)
        val payload = byteArrayOf(
            IAC.toByte(), SB.toByte(), OPT_NAWS.toByte(),
            (w shr 8).toByte(), (w and 0xFF).toByte(),
            (h shr 8).toByte(), (h and 0xFF).toByte(),
            IAC.toByte(), SE.toByte(),
        )
        try {
            synchronized(this) {
                output?.write(payload)
                output?.flush()
            }
        } catch (_: Throwable) {
        }
    }

    /** Queues user input for the I/O executor, escaping literal IAC bytes. */
    override fun write(data: ByteArray) {
        if (closed || data.isEmpty()) return
        try {
            ioExecutor.execute {
                val out = output ?: return@execute
                try {
                    synchronized(this) {

                        for (b in data) {
                            out.write(b.toInt())
                            if ((b.toInt() and 0xFF) == IAC) out.write(IAC)
                        }
                        out.flush()
                    }
                } catch (e: Throwable) {
                    Log.w("TelnetTransport", "write failed: ${e.message}")
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    /** Resizes are not supported after connect because Telnet dimensions are fixed at negotiation time. */
    override fun resize(cols: Int, rows: Int) {

    }

    /** Stops the read loop and closes the socket on the I/O executor. */
    override fun disconnect() {
        if (closed) return
        closed = true
        connected = false
        try {
            ioExecutor.execute { try { socket?.close() } catch (_: Throwable) {} }
            ioExecutor.shutdown()
        } catch (_: Throwable) {
            try { socket?.close() } catch (_: Throwable) {
            }
        }
    }

    /** Telnet command and option constants from RFC 854 and related option RFCs. */
    companion object {
        /** Interpret As Command escape byte. */
        private const val IAC = 255
        /** Negotiation verb: do not use option. */
        private const val DONT = 254
        /** Negotiation verb: request option use. */
        private const val DO = 253
        /** Negotiation verb: refuse option use. */
        private const val WONT = 252
        /** Negotiation verb: agree to use option. */
        private const val WILL = 251
        /** Start of sub-negotiation. */
        private const val SB = 250
        /** End of sub-negotiation. */
        private const val SE = 240
        /** Echo option. */
        private const val OPT_ECHO = 1
        /** Suppress Go Ahead option. */
        private const val OPT_SGA = 3
        /** Terminal type option. */
        private const val OPT_TTYPE = 24
        /** Negotiate About Window Size option. */
        private const val OPT_NAWS = 31
    }
}
