// Derived from Termish (https://github.com/nearmesh/termish), MIT License. See THIRD_PARTY_NOTICES.md.
package com.rice.ssh.mosh

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Mosh State Synchronization Protocol transport.
 *
 * Tracks locally generated user-stream state, sent-but-unacknowledged snapshots, receiver
 * acknowledgment, round-trip timing, and pending out-of-order instructions. It fragments and
 * encrypts outgoing diffs, answers server instructions with cumulative acknowledgments,
 * adapts resend timers and send pacing from RTT estimates, drops MTU on oversized sends, and
 * manages the infinite-number shutdown handshake.
 *
 * All methods are expected to be called from the owner session loop thread except
 * [decryptDatagram], which is stateless.
 */
internal class SspTransport(
    ipv6Path: Boolean,
    private val latestState: ShadowTerminal,
    key: String,
    private val nowMs: () -> Long,
    private val sendDatagram: (ByteArray) -> SendResult,

    private val onNewState: (ShadowTerminal) -> Unit,
) {
    /** Minimum interval between state-bearing sends in milliseconds. */
    private val SEND_INTERVAL_MIN = 20L
    /** Maximum interval between state-bearing sends in milliseconds. */
    private val SEND_INTERVAL_MAX = 250L
    /** Periodic empty-ack interval in milliseconds. */
    private val ACK_INTERVAL = 3000L
    /** Delayed-acknowledgment window in milliseconds. */
    private val ACK_DELAY = 100L
    /** Artificial minimum delay between sends, set by the client loop. */
    private var sendMindelay = 8L
    /** Window after which retransmission stops when no peer traffic is heard. */
    private val ACTIVE_RETRY_TIMEOUT = 10000L
    /** Reserved RTT penalty constant for congestion accounting. */
    private val CONGESTION_TIMESTAMP_PENALTY = 500L
    /** Minimum retransmission timeout in milliseconds. */
    private val MIN_RTO = 50L
    /** Maximum retransmission timeout in milliseconds. */
    private val MAX_RTO = 1000L


    /** Fallback payload budget when the OS reports an oversized datagram. */
    private val MTU_FALLBACK = 500 - 12 - 16
    /** Current per-datagram payload budget including fragment headers. */
    private var sendMtu: Int

    /** Snapshot of user-stream state sent at [timestamp] with sequence number [num]. */
    private class SentState(
        var timestamp: Long,
        val num: ULong,
        val state: UserStream,
    )


    /** Current locally accumulated input event stream. */
    private val currentState = UserStream()
    /** Sent snapshots in ascending sequence order; first is oldest unacknowledged. */
    private val sentStates = ArrayDeque<SentState>()
    /** Index of the snapshot believed to be held by the receiver. */
    private var assumedReceiverIdx = 0
    /** Instruction fragmenter that preserves IDs across retransmissions. */
    private val fragmenter = Fragmenter()
    /** Next scheduled acknowledgment time in milliseconds. */
    private var nextAckTime = nowMs()
    /** Next scheduled state-bearing send time in milliseconds. */
    private var nextSendTime = Long.MAX_VALUE
    /** Latest remote state number applied and acknowledged. */
    private var ackNum = 0uL
    /** True when received data requires a prompt acknowledgment. */
    private var pendingDataAck = false
    /** Timestamp of the last valid packet from the server. */
    private var lastHeard = 0L
    /** Start time of the current minimum-send-delay window, or -1. */
    private var mindelayClock = -1L
    /** Outgoing cryptographic sequence number. */
    private var seq = 0uL
    /** Most recent acknowledgment number placed on the wire. */
    private var lastAckSent = 0uL


    /** Highest remote state number applied to [latestState]. */
    private var latestNum = 0uL
    /** Out-of-order remote instructions keyed by their new state number. */
    private val pendingInstructions = LinkedHashMap<ULong, TransportInstruction>()
    /** Assembler for incoming fragmented instructions. */
    private val assembly = FragmentAssembly()
    /** Backoff deadline while the pending-instruction queue is over capacity. */
    private var receiverQuenchTimer = 0L
    /** Next expected incoming cryptographic sequence number. */
    private var expectedReceiverSeq = 0uL


    /** Smoothed round-trip time estimate in milliseconds. */
    private var srtt = 1000.0
    /** Round-trip time variance estimate in milliseconds. */
    private var rttvar = 500.0
    /** Whether at least one RTT sample has initialized the estimator. */
    private var rttHit = false
    /** Last received server timestamp awaiting echo in a reply. */
    private var savedTimestamp = -1
    /** Local receive time for [savedTimestamp]. */
    private var savedTimestampReceivedAt = 0L

    /** True once graceful shutdown has been requested. */
    var shutdownInProgress = false
        private set
    /** Number of shutdown messages sent so far. */
    private var shutdownTries = 0
    /** Shutdown start timestamp in milliseconds. */
    private var shutdownStart = -1L

    /** Shadow terminal reflecting the latest applied remote state. */
    val latestRemote: ShadowTerminal get() = latestState

    init {
        sendMtu = if (ipv6Path) 1216 - 12 - 16 else 1252 - 12 - 16
        sentStates.addLast(SentState(nowMs(), 0u, UserStream()))
    }



    /** Appends local terminal input bytes to the user stream unless shutting down. */
    fun pushBytes(data: ByteArray) {
        if (shutdownInProgress) return
        for (b in data) currentState.pushByte(b)
    }

    /** Appends a local terminal resize event unless shutting down. */
    fun pushResize(
        cols: Int,
        rows: Int,
    ) {
        if (shutdownInProgress) return
        currentState.pushResize(cols, rows)
    }


    /** Sets the minimum pacing delay between sends in milliseconds. */
    fun setSendDelay(ms: Int) {
        sendMindelay = ms.toLong()
    }

    /** Begins the shutdown handshake once. */
    fun startShutdown() {
        if (!shutdownInProgress) {
            shutdownInProgress = true
            shutdownTries = 0
            shutdownStart = nowMs()
        }
    }

    /** True when the shutdown handshake has exhausted retries or timed out. */
    fun shutdownAckTimedOut(): Boolean = shutdownInProgress && (shutdownTries >= 16 || nowMs() - shutdownStart >= ACTIVE_RETRY_TIMEOUT)

    /** True when the server acknowledged our infinite-number shutdown state. */
    fun counterpartyShutdownAckSent(): Boolean = lastAckSent == ULong.MAX_VALUE

    /** Timestamp of the last valid server packet. */
    fun lastHeardMs(): Long = lastHeard

    /** Timestamp of the oldest unacknowledged sent snapshot. */
    fun sentStateAckedTimestamp(): Long = sentStates.first().timestamp



    /** Computes the retransmission timeout from smoothed RTT and variance. */
    private fun timeout(): Long {
        val rto = ceil(srtt + 4 * rttvar).toLong()
        return min(max(rto, MIN_RTO), MAX_RTO)
    }

    /** Computes the pacing interval from smoothed RTT. */
    private fun sendInterval(): Long {
        val i = ceil(srtt / 2.0).toLong()
        return min(max(i, SEND_INTERVAL_MIN), SEND_INTERVAL_MAX)
    }

    /** Returns the current millisecond clock modulo 65536, avoiding the reserved 0xFFFF value. */
    private fun timestamp16(): Int = ((nowMs() % 65536).toInt() and 0xffff).let { if (it == 0xffff) 0 else it }



    /**
     * Processes one authenticated remote packet.
     *
     * Updates RTT and liveness from new sequence numbers, reassembles a fragment when complete,
     * processes cumulative acknowledgments, and applies any now-contiguous state diffs to
     * [latestState]. Out-of-order instructions are retained and replayed once gaps close.
     */
    fun processPacket(pkt: MoshCryptoSession.PlainPacket) {
        val now = nowMs()

        if (pkt.seq >= expectedReceiverSeq) {
            expectedReceiverSeq = pkt.seq + 1u
            if (pkt.timestamp != 0xffff) {
                savedTimestamp = pkt.timestamp
                savedTimestampReceivedAt = now
            }
            if (pkt.timestampReply != 0xffff) {
                val r = timestampDiff(timestamp16(), pkt.timestampReply).toDouble()
                if (r < 5000) {
                    if (!rttHit) {
                        srtt = r
                        rttvar = r / 2
                        rttHit = true
                    } else {
                        rttvar = 0.75 * rttvar + 0.25 * kotlin.math.abs(srtt - r)
                        srtt = 0.875 * srtt + 0.125 * r
                    }
                }
            }
            lastHeard = now
        }

        val frag = Fragment.parse(pkt.payload)
        if (!assembly.addFragment(frag)) return
        val inst = try {
            assembly.assembly()
        } catch (_: Throwable) {
            return
        }
        if (inst.protocolVersion != MOSH_PROTOCOL_VERSION) return

        processAcknowledgmentThrough(inst.ackNum)


        if (inst.newNum == ULong.MAX_VALUE) {
            ackNum = ULong.MAX_VALUE
            lastHeard = now
            pendingDataAck = true
            return
        }


        if (inst.newNum <= latestNum) return

        if (pendingInstructions.size > 64) {
            if (now < receiverQuenchTimer) return
            receiverQuenchTimer = now + 15000
        }
        pendingInstructions[inst.newNum] = inst




        var applied = false
        while (true) {
            val chosen = pendingInstructions.values
                .filter { it.oldNum == latestNum && it.newNum > latestNum }
                .maxByOrNull { it.newNum } ?: break
            val it = pendingInstructions.entries.iterator()
            while (it.hasNext()) {
                if (it.next().value.newNum <= chosen.newNum) it.remove()
            }
            latestState.applyDiff(chosen.diff)
            latestNum = chosen.newNum
            lastHeard = now
            if (chosen.diff.isNotEmpty()) {
                pendingDataAck = true
                applied = true
            }
            if (latestNum >= inst.newNum) break
        }

        while (pendingInstructions.size > 64) {
            val oldest = pendingInstructions.keys.min()
            pendingInstructions.remove(oldest)
        }
        ackNum = latestNum
        if (applied) onNewState(latestState)
    }

    /** Removes sent snapshots below [ack] when the acknowledgment matches a known sent sequence. */
    private fun processAcknowledgmentThrough(ack: ULong) {
        if (sentStates.any { it.num == ack }) {
            val it = sentStates.iterator()
            while (it.hasNext()) {
                if (it.next().num < ack) it.remove()
            }
        }
    }



    /** Estimates which sent snapshot the receiver currently holds from timing and acknowledgments. */
    private fun updateAssumedReceiverState() {
        val now = nowMs()
        assumedReceiverIdx = 0
        for (i in 1 until sentStates.size) {
            if (now - sentStates[i].timestamp < timeout() + ACK_DELAY) {
                assumedReceiverIdx = i
            } else {
                return
            }
        }
    }

    /** Subtracts state known to be acknowledged from all tracked snapshots to bound memory. */
    private fun rationalizeStates() {
        val known = sentStates.first().state.copy()
        currentState.subtract(known)
        for (s in sentStates) s.state.subtract(known)
    }

    /** Computes the next acknowledgment and state-send deadlines. */
    private fun calculateTimers() {
        val now = nowMs()
        updateAssumedReceiverState()
        rationalizeStates()

        if (pendingDataAck && nextAckTime > now + ACK_DELAY) {
            nextAckTime = now + ACK_DELAY
        }

        if (currentState != sentStates.last().state) {
            if (mindelayClock == -1L) mindelayClock = now
            nextSendTime = max(mindelayClock + sendMindelay, sentStates.last().timestamp + sendInterval())
        } else if (currentState != sentStates[assumedReceiverIdx].state &&
            lastHeard + ACTIVE_RETRY_TIMEOUT > now
        ) {
            nextSendTime = sentStates.last().timestamp + sendInterval()
            if (mindelayClock != -1L) {
                nextSendTime = max(nextSendTime, mindelayClock + sendMindelay)
            }
        } else if (currentState != sentStates.first().state &&
            lastHeard + ACTIVE_RETRY_TIMEOUT > now
        ) {
            nextSendTime = sentStates.last().timestamp + timeout() + ACK_DELAY
        } else {
            nextSendTime = Long.MAX_VALUE
        }

        if (shutdownInProgress || ackNum == ULong.MAX_VALUE) {
            nextAckTime = sentStates.last().timestamp + sendInterval()
        }
    }


    /** Returns milliseconds until the next scheduled timer, or `Int.MAX_VALUE` when idle. */
    fun waitTime(): Int {
        calculateTimers()
        val nextWakeup = min(nextAckTime, nextSendTime)
        if (nextWakeup == Long.MAX_VALUE) return Int.MAX_VALUE
        val now = nowMs()
        return if (nextWakeup > now) (nextWakeup - now).toInt() else 0
    }

    /** Sends a diff, empty acknowledgment, or nothing according to the computed timers. */
    fun tick() {
        calculateTimers()
        val now = nowMs()
        if (now < nextAckTime && now < nextSendTime) return

        var diff = currentState.diffFrom(sentStates[assumedReceiverIdx].state)


        if (assumedReceiverIdx > 0) {
            val resendDiff = currentState.diffFrom(sentStates.first().state)
            if (resendDiff.size <= diff.size || (resendDiff.size < 1000 && resendDiff.size - diff.size < 100)) {
                assumedReceiverIdx = 0
                diff = resendDiff
            }
        }

        if (diff.isEmpty()) {
            if (now >= nextAckTime) {
                sendEmptyAck()
                mindelayClock = -1
            }
            if (now >= nextSendTime) {
                nextSendTime = Long.MAX_VALUE
                mindelayClock = -1
            }
        } else if (now >= nextSendTime || now >= nextAckTime) {
            sendToReceiver(diff)
            mindelayClock = -1
        }
    }

    /** Sends an empty state-bearing acknowledgment packet. */
    private fun sendEmptyAck() {
        val now = nowMs()
        val newNum = if (shutdownInProgress) ULong.MAX_VALUE else sentStates.last().num + 1u
        addSentState(now, newNum, currentState)
        sendInFragments(ByteArray(0), newNum)
        nextAckTime = now + ACK_INTERVAL
        nextSendTime = Long.MAX_VALUE
    }

    /** Records a sent snapshot, compacting history when it grows beyond 32 entries. */
    private fun addSentState(
        timestamp: Long,
        num: ULong,
        state: UserStream,
    ) {
        sentStates.addLast(SentState(timestamp, num, state.copy()))
        if (sentStates.size > 32) {
            sentStates.removeAt(sentStates.size - 16)
        }
    }

    /** Sends a state diff with a new or reused sequence number and resets ack timers. */
    private fun sendToReceiver(diff: ByteArray) {
        val newNum =
            when {
                shutdownInProgress -> ULong.MAX_VALUE
                currentState == sentStates.last().state -> sentStates.last().num
                else -> sentStates.last().num + 1u
            }
        if (newNum == sentStates.last().num) {
            sentStates.last().timestamp = nowMs()
        } else {
            addSentState(nowMs(), newNum, currentState)
        }
        sendInFragments(diff, newNum)
        assumedReceiverIdx = sentStates.size - 1
        nextAckTime = nowMs() + ACK_INTERVAL
        nextSendTime = Long.MAX_VALUE
    }

    /** Fragments, encrypts, and sends one instruction, adapting MTU on oversized datagrams. */
    private fun sendInFragments(
        diff: ByteArray,
        newNum: ULong,
    ) {
        val inst =
            TransportInstruction(
                protocolVersion = MOSH_PROTOCOL_VERSION,
                oldNum = sentStates[assumedReceiverIdx].num,
                newNum = newNum,
                ackNum = ackNum,
                throwawayNum = sentStates.first().num,
                diff = diff,
                chaff = makeChaff(),
            )
        lastAckSent = inst.ackNum
        if (newNum == ULong.MAX_VALUE) shutdownTries++
        for (frag in fragmenter.makeFragments(inst, sendMtu)) {
            val res = sendDatagram(encryptPacket(frag.toBytes()))
            if (res == SendResult.TOO_LARGE) {
                sendMtu = MTU_FALLBACK
            }
        }
        pendingDataAck = false
    }


    /** Encrypts one outgoing fragment payload with timestamp echo and a fresh sequence number. */
    private fun encryptPacket(payload: ByteArray): ByteArray {
        val now = nowMs()
        var reply = 0xffff
        if (savedTimestamp >= 0 && now - savedTimestampReceivedAt < 1000) {
            reply = (savedTimestamp + (now - savedTimestampReceivedAt)).toInt() and 0xffff
            if (reply == 0xffff) reply = 0
            savedTimestamp = -1
            savedTimestampReceivedAt = 0
        }
        val mySeq = seq
        seq++

        val _unused = CONGESTION_TIMESTAMP_PENALTY
        return crypto.encrypt(mySeq, timestamp16(), reply, payload)
    }

    /** Session cipher initialized from the Base64 key. */
    private val crypto = MoshCryptoSession(key)

    /** Authenticates and decrypts one incoming datagram. */
    fun decryptDatagram(data: ByteArray): MoshCryptoSession.PlainPacket? = crypto.decrypt(data)


    /** Generates 0-16 random chaff bytes to obscure packet sizes. */
    private fun makeChaff(): ByteArray = ByteArray(prng.nextInt(17)) { prng.nextInt(256).toByte() }

    /** Random source for chaff bytes. */
    private val prng = kotlin.random.Random.Default

    /** Static timing helpers. */
    companion object {
        /** Computes the signed 16-bit timestamp difference wrapped modulo 65536. */
        fun timestampDiff(
            newer: Int,
            older: Int,
        ): Int = ((newer - older) + 65536) % 65536
    }
}
