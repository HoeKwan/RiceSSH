package com.rice.ssh.ssh

import android.content.Context
import android.util.Log
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Session
import com.rice.ssh.R
import com.rice.ssh.data.ForwardMode
import com.rice.ssh.data.PortForward
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Starts and tracks SSH port forwards attached to a live session.
 *
 * Supports JSch local forwarding, remote forwarding, and a built-in SOCKS5 proxy using SSH
 * direct-tcpip channels. Start failures are reported as [IllegalStateException] carrying a
 * localized, user-presentable message.
 */
object PortForwarder {

    private const val TAG = "PortForwarder"



    /**
     * Starts [forward] on [session]'s connected SSH transport.
     *
     * @param session Live terminal session whose transport must be a connected [SshTransport].
     * @param forward Port-forward rule to activate.
     * @param context Context used for localized validation errors.
     * @return Handle that can stop the forward.
     * @throws IllegalStateException When the session is not SSH, is disconnected, or binding fails.
     */
    fun start(session: TermSession, forward: PortForward, context: Context): ActiveForward {
        val transport = session.transport as? SshTransport
            ?: throw IllegalStateException(context.getString(R.string.pf_only_ssh))
        val jsch = transport.jschSession()
            ?: throw IllegalStateException(context.getString(R.string.pf_not_connected))
        if (!jsch.isConnected) throw IllegalStateException(context.getString(R.string.pf_not_connected))
        return when (forward.mode) {
            ForwardMode.LOCAL -> startLocal(jsch, forward, context)
            ForwardMode.REMOTE -> startRemote(jsch, forward, context)
            ForwardMode.SOCKS -> startSocks(jsch, forward, context)
        }
    }

    /**
     * Opens a local `127.0.0.1` listener that tunnels connections through [session].
     *
     * Local ports must be unprivileged (1024-65535); the remote target port must be 1-65535.
     * The returned description uses the concrete port assigned by JSch.
     */
    private fun startLocal(session: Session, forward: PortForward, context: Context): ActiveForward {
        val listenPort = forward.localPort
        val targetHost = forward.host.ifBlank { "127.0.0.1" }
        val targetPort = forward.remotePort
        if (listenPort !in 1024..65535) throw IllegalStateException(context.getString(R.string.pf_local_port_bind_range))
        if (targetPort !in 1..65535) throw IllegalStateException(context.getString(R.string.pf_remote_port_range_err))
        val bound = try {
            session.setPortForwardingL("127.0.0.1", listenPort, targetHost, targetPort)
        } catch (e: Exception) {
            throw IllegalStateException(context.getString(R.string.pf_local_bind_failed, listenPort, e.message ?: ""))
        }
        return object : ActiveForward {
            override val description = "localhost:$bound → $targetHost:$targetPort"
            /** Closes the listener, channels, and client sockets and marks the server stopped. */
            override fun stop() {
                try { session.delPortForwardingL(bound) } catch (_: Throwable) {}
            }
        }
    }

    /**
     * Requests a remote-side listener forwarded to a local target.
     *
     * The remote listener is bound to remote loopback for safety; both ports must be valid.
     */
    private fun startRemote(session: Session, forward: PortForward, context: Context): ActiveForward {
        val remoteListenPort = forward.localPort
        val localHost = forward.host.ifBlank { "127.0.0.1" }
        val localPort = forward.remotePort
        if (remoteListenPort !in 1..65535) throw IllegalStateException(context.getString(R.string.pf_remote_port_range_err))
        if (localPort !in 1..65535) throw IllegalStateException(context.getString(R.string.pf_local_port_range))
        try {
            session.setPortForwardingR("127.0.0.1", remoteListenPort, localHost, localPort)
        } catch (e: Exception) {
            throw IllegalStateException(context.getString(R.string.pf_remote_forward_failed, remoteListenPort, e.message ?: ""))
        }
        return object : ActiveForward {
            override val description = "remote:$remoteListenPort → $localHost:$localPort"
            override fun stop() {
                try { session.delPortForwardingR("127.0.0.1", remoteListenPort) } catch (_: Throwable) {}
            }
        }
    }

    /** Starts a local SOCKS5 server bound to `127.0.0.1` on the configured local port. */
    private fun startSocks(session: Session, forward: PortForward, context: Context): ActiveForward {
        val port = forward.localPort
        if (port !in 1024..65535) throw IllegalStateException(context.getString(R.string.pf_local_port_bind_range))
        val server = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
            }
        } catch (e: Exception) {
            throw IllegalStateException(context.getString(R.string.pf_local_bind_failed, port, e.message ?: ""))
        }
        val forwarder = Socks5Server(server, session)
        forwarder.start()
        return object : ActiveForward {
            override val description = "SOCKS5 127.0.0.1:$port"
            override fun stop() = forwarder.stop()
        }
    }
}

/**
 * Single-hop SOCKS5 CONNECT proxy tunneled through JSch direct-tcpip channels.
 *
 * The server accepts IPv4, domain-name, and IPv6 ATYP requests, rejects non-CONNECT commands,
 * and pumps bytes bidirectionally between client sockets and SSH channels. Active sockets and
 * channels are retained so [stop] can close them cleanly.
 */
class Socks5Server(private val server: ServerSocket, private val session: Session) {
    @Volatile private var stopped = false
    private val sockets = CopyOnWriteArrayList<Socket>()
    private val channels = CopyOnWriteArrayList<ChannelDirectTCPIP>()
    private var acceptThread: Thread? = null

    /** Starts the daemon accept loop that spawns one handler thread per client. */
    fun start() {
        val t = thread(name = "socks5-accept", isDaemon = true) {
            while (!stopped) {
                val client = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                sockets.add(client)
                thread(name = "socks5-client", isDaemon = true) { handle(client) }
            }
        }
        acceptThread = t
    }

    /** Negotiates SOCKS5, opens a direct-tcpip channel, and pumps data in both directions. */
    private fun handle(client: Socket) {
        try {
            client.tcpNoDelay = true
            val inp = client.getInputStream()
            val out = client.getOutputStream()

            val ver = inp.read()
            if (ver != 5) { client.close(); return }
            val nMethods = inp.read()
            if (nMethods < 0) { client.close(); return }
            val methods = ByteArray(nMethods)
            readFully(inp, methods)

            out.write(byteArrayOf(5, 0))
            out.flush()

            val ver2 = inp.read()
            val cmd = inp.read()
            val rsv = inp.read()
            if (ver2 != 5 || rsv != 0) { client.close(); return }
            val atyp = inp.read()
            val host: String = when (atyp) {
                1 -> {
                    val addr = ByteArray(4)
                    readFully(inp, addr)
                    InetAddress.getByAddress(addr).hostAddress ?: ""
                }
                3 -> {
                    val len = inp.read()
                    val addr = ByteArray(len)
                    readFully(inp, addr)
                    String(addr, Charsets.UTF_8)
                }
                4 -> {
                    val addr = ByteArray(16)
                    readFully(inp, addr)
                    InetAddress.getByAddress(addr).hostAddress ?: ""
                }
                else -> { client.close(); return }
            }
            val p1 = inp.read()
            val p2 = inp.read()
            val port = (p1 shl 8) or p2
            if (cmd != 1) {
                out.write(byteArrayOf(5, 7, 0, 1, 0, 0, 0, 0, 0, 0))
                out.flush()
                client.close()
                return
            }
            val channel = session.openChannel("direct-tcpip") as ChannelDirectTCPIP
            channel.setHost(host)
            channel.setPort(port)
            channel.setOrgIPAddress(client.inetAddress?.hostAddress ?: "127.0.0.1")
            channel.setOrgPort(client.port)
            try {
                channel.connect(15000)
            } catch (e: Exception) {
                out.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0))
                out.flush()
                client.close()
                return
            }
            channels.add(channel)
            out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            out.flush()
            val up = thread(isDaemon = true) { pump(inp, channel.outputStream) }
            val down = thread(isDaemon = true) { pump(channel.inputStream, out) }
            up.join()
            down.join()
        } catch (e: Throwable) {
            Log.d("Socks5Server", "client closed: ${e.message}")
        } finally {
            try { client.close() } catch (_: Throwable) {}
        }
    }

    /** Copies bytes in 16 KiB chunks until EOF, close, or error. */
    private fun pump(from: InputStream, to: OutputStream) {
        val buf = ByteArray(16384)
        try {
            while (!stopped) {
                val n = from.read(buf)
                if (n < 0) break
                to.write(buf, 0, n)
                to.flush()
            }
        } catch (_: Throwable) {
        }
    }

    /** Fills [buf] completely or throws [java.io.EOFException] on premature EOF. */
    private fun readFully(inp: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = inp.read(buf, off, buf.size - off)
            if (n < 0) throw java.io.EOFException()
            off += n
        }
    }

    fun stop() {
        stopped = true
        try { server.close() } catch (_: Throwable) {}
        channels.forEach { try { it.disconnect() } catch (_: Throwable) {} }
        sockets.forEach { try { it.close() } catch (_: Throwable) {} }
        channels.clear()
        sockets.clear()
    }
}
