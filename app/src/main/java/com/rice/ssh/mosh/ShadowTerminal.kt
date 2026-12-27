// Derived from Termish (https://github.com/nearmesh/termish), MIT License. See THIRD_PARTY_NOTICES.md.
package com.rice.ssh.mosh

import com.rice.ssh.terminal.TerminalEmulator

/**
 * Authoritative remote terminal state reconstructed from Mosh host diffs.
 *
 * Applies decoded host messages to an embedded [TerminalEmulator] with a large scrollback
 * budget. Remote resize events set [applyingRemoteResize] while the emulator is resized so
 * the owner can distinguish server-driven resizes from local ones. Echo acknowledgments are
 * tracked monotonically for input prediction bookkeeping.
 *
 * @param cols Initial column count.
 * @param rows Initial row count.
 */
class ShadowTerminal(
    cols: Int,
    rows: Int,
) {
    /** Emulator holding the server-confirmed terminal screen. */
    val emulator: TerminalEmulator = TerminalEmulator(cols, rows, maxScrollback = 100_000)


    /** Highest echo acknowledgment number received from the server. */
    var echoAck: ULong = 0uL
        private set


    @Volatile
    /** True while applying a server-initiated resize to [emulator]. */
    var applyingRemoteResize: Boolean = false
        private set


    /** Applies one decoded host diff to the emulator and echo state. */
    fun applyDiff(diff: ByteArray) {
        val pending = java.io.ByteArrayOutputStream()
        fun flush() {
            if (pending.size() > 0) {
                emulator.write(pending.toByteArray())
                pending.reset()
            }
        }
        for (ev in decodeHostMessage(diff)) {
            when (ev) {
                is HostEventIn.HostBytes -> {

                    pending.write(ev.bytes)
                }
                is HostEventIn.Resize -> {
                    flush()
                    if (ev.width > 0 && ev.height > 0 && (ev.width != emulator.cols || ev.height != emulator.rows)) {
                        applyingRemoteResize = true
                        try {
                            emulator.resize(ev.width, ev.height)
                        } finally {
                            applyingRemoteResize = false
                        }
                    }
                }
                is HostEventIn.EchoAck -> {
                    if (ev.echoAckNum > echoAck) echoAck = ev.echoAckNum
                }
            }
        }
        flush()
    }
}
