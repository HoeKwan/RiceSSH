// Derived from Termish (https://github.com/nearmesh/termish), MIT License. See THIRD_PARTY_NOTICES.md.
package com.rice.ssh.mosh

import android.util.Log
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/** Reason a [MoshClientSession] loop terminated. */
enum class MoshExitReason {
    SESSION_ERROR,
    CONNECT_TIMEOUT,
    NORMAL,
}

/**
 * Coroutine-driven Mosh client session over UDP.
 *
 * Runs a single-threaded event loop that multiplexes incoming UDP packets, user input, local
 * resizes, timers, and close requests into an [SspTransport]. Reader coroutines feed UDP
 * datagrams into the event channel. The loop enforces a 15-second initial peer timeout,
 * reports link silence through [onLinkStatus], rotates UDP source ports to support NAT
 * roaming, and performs graceful shutdown handshakes before exiting through [onExit].
 *
 * @param ip Server IP address or host name.
 * @param port Server UDP port returned by mosh-server.
 * @param key Base64 session key.
 * @param columns Initial column count.
 * @param rows Initial row count.
 * @param shadow Shadow terminal receiving host diffs.
 * @param onPeerConnected Invoked when the first valid server packet arrives.
 * @param onLinkStatus Invoked with seconds since the last server packet.
 * @param onExit Invoked once when the session loop terminates.
 */
class MoshClientSession(
    ip: String,
    port: Int,
    key: String,
    columns: Int,
    rows: Int,
    val shadow: ShadowTerminal,
    private val onPeerConnected: () -> Unit = {},
    private val onLinkStatus: (Int) -> Unit = {},
    private val onExit: (MoshExitReason) -> Unit = {},
) {
    /** Internal events queued for the session loop. */
    private sealed class Event {
        /** Incoming encrypted UDP datagram. */
        class Packet(val data: ByteArray) : Event()
        /** Local terminal input bytes to send. */
        class Input(val data: ByteArray) : Event()
        /** Local terminal resize to send. */
        class Resize(val cols: Int, val rows: Int) : Event()
        /** Request to begin graceful shutdown. */
        object Close : Event()
    }

    /** Minimum interval between UDP source-port rotations. */
    private val PORT_HOP_INTERVAL = 10_000L
    /** Age after which superseded hop sockets are closed. */
    private val MAX_OLD_SOCKET_AGE = 60_000L
    /** Maximum number of concurrently open hop sockets. */
    private val MAX_PORTS_OPEN = 10

    /** Monotonic time origin for session timestamps. */
    private val mark = TimeSource.Monotonic.markNow()
    private fun nowMs(): Long = mark.elapsedNow().inWholeMilliseconds

    /** Initial terminal width sent after start. */
    private val initialCols = columns
    /** Initial terminal height sent after start. */
    private val initialRows = rows
    /** Server address. */
    private val remoteIp = ip
    /** Server UDP port. */
    private val remotePort = port

    /** Coroutine scope owning the loop and socket reader jobs. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Open UDP sockets, newest last, used for NAT port hopping. */
    private val sockets = ArrayDeque<MoshUdpSocket>().apply { addLast(MoshUdpSocket(remoteIp, remotePort)) }
    /** Socket currently used for outbound datagrams. */
    private var sendSocket = sockets.first()
    /** Reader jobs paired with [sockets]. */
    private val socketJobs = ArrayDeque<Job>()
    /** Timestamp of the most recent port hop. */
    private var lastHopAt = 0L
    /** Unlimited event queue consumed by the session loop. */
    private val events = Channel<Event>(Channel.UNLIMITED)

    /** SSP state machine encrypting and fragmenting packets. */
    private val transport =
        SspTransport(
            ipv6Path = sockets.first().isIpv6,
            latestState = shadow,
            key = key,
            nowMs = ::nowMs,
            sendDatagram = { data ->
                try {
                    sendSocket.send(data)
                } catch (e: Exception) {
                    Log.w(TAG, "UDP send failed: ${e.message}")
                    SendResult.FAILED
                }
            },
            onNewState = { },
        )

    @Volatile
    /** True while the session accepts input and runs its loop. */
    private var active = true

    @Volatile
    /** True after the first valid server packet marks the peer reachable. */
    private var peerSeen = false
    /** Session start timestamp in milliseconds. */
    private var startedAt = 0L
    /** Last reported link-silence duration to avoid duplicate callbacks. */
    private var lastReportedLostSecs = 0
    /** Job running the event loop. */
    private var loopJob: Job? = null

    /** Starts socket reading and the event loop, sending the initial resize. */
    fun start() {
        startedAt = nowMs()
        transport.setSendDelay(1)
        events.trySend(Event.Resize(initialCols, initialRows))
        launchReader(sendSocket)
        loopJob =
            scope.launch {
                try {
                    loop()
                } catch (e: Throwable) {
                    if (active) {
                        active = false
                        Log.e(TAG, "mosh session crashed", e)
                        onExit(MoshExitReason.SESSION_ERROR)
                    }
                }
            }
    }


    /** Starts a reader coroutine feeding datagrams from [s] into the event queue. */
    private fun launchReader(s: MoshUdpSocket) {
        val job =
            scope.launch(Dispatchers.IO) {
                try {
                    while (coroutineContext.isActive) {
                        val dg = s.receive(60_000) ?: continue
                        events.send(Event.Packet(dg.data))
                    }
                } catch (_: Exception) {
                }
            }
        socketJobs.addLast(job)
    }

    /** Runs the session event loop until timeout, close, or error. */
    private suspend fun loop() {
        while (active) {
            val waitMs =
                transport.waitTime().let {
                    when {
                        it == Int.MAX_VALUE -> 1000L
                        it <= 0 -> 0L
                        else -> it.coerceAtMost(1000).toLong()
                    }
                }
            val ev =
                if (waitMs <= 0L) {
                    events.tryReceive().getOrNull()
                } else {
                    withTimeoutOrNull(waitMs) { events.receive() }
                }
            when (ev) {
                is Event.Packet -> {
                    val pkt = try {
                        transport.decryptDatagram(ev.data)
                    } catch (e: Throwable) {
                        Log.w(TAG, "bad datagram: ${e.message}")
                        null
                    }
                    if (pkt != null) {
                        transport.processPacket(pkt)
                        if (!peerSeen) {
                            peerSeen = true
                            onPeerConnected()
                        }
                    }
                }
                is Event.Input -> transport.pushBytes(ev.data)
                is Event.Resize -> transport.pushResize(ev.cols, ev.rows)
                is Event.Close -> transport.startShutdown()
                null -> {}
            }
            transport.tick()
            maybeHopPort()

            if (peerSeen) {
                val lostSecs = ((nowMs() - transport.lastHeardMs()) / 1000).toInt()
                if (lostSecs != lastReportedLostSecs) {
                    lastReportedLostSecs = lostSecs
                    onLinkStatus(lostSecs)
                }
            }


            if (!peerSeen && nowMs() - startedAt > 15_000) {
                active = false
                cleanup()
                onExit(MoshExitReason.CONNECT_TIMEOUT)
                return
            }



            if (transport.counterpartyShutdownAckSent()) {
                active = false
                cleanup()
                onExit(MoshExitReason.NORMAL)
                return
            }
            if (transport.shutdownAckTimedOut()) {
                active = false
                cleanup()
                onExit(MoshExitReason.NORMAL)
                return
            }
        }
    }


    /** Rotates UDP source ports after successful sends and expires old sockets. */
    private fun maybeHopPort() {
        val now = nowMs()
        if (sockets.size > 1 && now - lastHopAt >= MAX_OLD_SOCKET_AGE) {
            while (sockets.size > 1) {
                val old = sockets.removeFirst()
                socketJobs.removeFirst()?.cancel()
                try {
                    old.close()
                } catch (_: Exception) {
                }
            }
        }
        while (sockets.size > MAX_PORTS_OPEN) {
            val old = sockets.removeFirst()
            socketJobs.removeFirst()?.cancel()
            try {
                old.close()
            } catch (_: Exception) {
            }
        }

        if (transport.shutdownInProgress) return
        if (now - lastHopAt < PORT_HOP_INTERVAL) return
        if (now - transport.sentStateAckedTimestamp() < PORT_HOP_INTERVAL) return

        val next = MoshUdpSocket(remoteIp, remotePort)
        sockets.addLast(next)
        launchReader(next)
        sendSocket = next
        lastHopAt = now
    }

    /** Closes all sockets, cancels reader jobs, and cancels the session scope. */
    private fun cleanup() {
        for (s in sockets) {
            try {
                s.close()
            } catch (_: Exception) {
            }
        }
        for (j in socketJobs) {
            j.cancel()
        }
        scope.cancel()
    }

    /** Returns true while the session loop accepts work. */
    fun isActive(): Boolean = active

    /** Queues a local terminal resize for transmission. */
    fun resize(
        columns: Int,
        rows: Int,
    ) {
        if (active) events.trySend(Event.Resize(columns, rows))
    }

    /** Queues local terminal input for transmission. */
    fun sendData(data: ByteArray) {
        if (active) events.trySend(Event.Input(data))
    }

    /** Starts graceful shutdown, or stops immediately if no peer was ever seen. */
    fun close() {
        if (!active) return
        if (!peerSeen) {
            active = false
            cleanup()
            onExit(MoshExitReason.NORMAL)
            return
        }
        events.trySend(Event.Close)
    }

    /** Logging constants. */
    companion object {
        /** Logcat tag. */
        private const val TAG = "MoshSession"
    }
}
