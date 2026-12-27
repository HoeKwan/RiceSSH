package com.rice.ssh.ssh

import android.content.Context
import android.os.Build
import com.rice.ssh.R
import com.rice.ssh.data.Connection
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue

/**
 * Local device shell transport backed by `/system/bin/sh -i` pipes.
 *
 * Android applications cannot allocate a pseudo-terminal without native helpers, so this
 * transport emulates the minimal line discipline needed for interactive typing: local echo,
 * backspace handling, CRLF conversion, Ctrl+C display, and filtering of mksh tty warnings. A
 * dedicated writer thread drains queued input so callers never block the UI thread on pipe writes.
 *
 * @param connection Connection metadata for the local shell.
 * @param terminalType TERM value exported to the shell.
 * @param homeDir Writable HOME directory for the shell and prompt rc file.
 * @param appContext Context used for localized status messages.
 */
class LocalTransport(
    private val connection: Connection,
    private val terminalType: String,
    private val homeDir: String,
    private val appContext: Context,
) : Transport {

    /** Receives output bytes and lifecycle events. */
    override var listener: TransportListener? = null
    private var process: Process? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    @Volatile private var closed = false
    @Volatile private var connected = false
    private val line = StringBuilder()
    private val outputQueue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var writerThread: Thread? = null


    /** Harmless mksh warnings emitted when stdin is a pipe instead of a tty. */
    private val startupWarnings = listOf(
        "/system/bin/sh: can't find tty fd: No such device or address\n",
        "/system/bin/sh: warning: won't have full job control\n",
    ).map { it.toByteArray(Charsets.UTF_8) }
    /** Buffer used to assemble split startup warnings before deciding whether to filter them. */
    private val startupBuffer = ByteArrayOutputStream()
    /** True until startup warning filtering has completed. */
    private var startupFilter = true
    /** Tracks the previous byte so LF is converted to CRLF only when not already preceded by CR. */
    private var lastWasCr = false

    /** Returns true when [data] starts with all bytes of [prefix]. */
    private fun startsWith(data: ByteArray, prefix: ByteArray): Boolean {
        if (data.size < prefix.size) return false
        for (i in prefix.indices) if (data[i] != prefix[i]) return false
        return true
    }



    /** Filters startup tty warnings, then forwards shell output with CRLF normalization. */
    private fun handleProcessOutput(raw: ByteArray, len: Int) {
        if (len <= 0) return
        if (startupFilter) {
            startupBuffer.write(raw, 0, len)
            var data = startupBuffer.toByteArray()
            while (startupFilter && data.isNotEmpty()) {
                val matched = startupWarnings.firstOrNull { startsWith(data, it) }
                if (matched != null) {
                    data = data.copyOfRange(matched.size, data.size)
                    continue
                }
                if (startupWarnings.any { startsWith(it, data) }) break
                startupFilter = false
            }
            startupBuffer.reset()
            if (startupFilter) {
                startupBuffer.write(data)
                return
            }
            emitOutput(data)
            return
        }
        emitOutput(raw, len)
    }

    /** Converts bare LF to CRLF and emits normalized bytes to the listener. */
    private fun emitOutput(data: ByteArray, len: Int = data.size) {
        val out = ByteArrayOutputStream(len + 16)
        for (i in 0 until len) {
            val b = data[i].toInt() and 0xFF
            if (b == 0x0A && !lastWasCr) out.write(0x0D)
            out.write(b)
            lastWasCr = b == 0x0D
        }
        val normalized = out.toByteArray()
        if (normalized.isNotEmpty()) listener?.onOutput(normalized, normalized.size)
    }

    /** Creates or refreshes the ENV rc file that sets a stable `/ $ ` shell prompt. */
    private fun ensurePromptRc(): String {
        val dir = java.io.File(homeDir)
        if (!dir.exists()) dir.mkdirs()
        val rc = java.io.File(dir, ".ricessh_prompt")
        val content = "PS1='/ $ '\n"
        try {
            if (!rc.exists() || rc.readText() != content) rc.writeText(content)
        } catch (_: Throwable) {
        }
        return rc.absolutePath
    }

    /** Returns true while the shell process is alive and the transport is open. */
    override fun isConnected(): Boolean = connected && !closed

    /** Starts the local shell process, environment, reader loop, and writer thread. */
    override fun connect(prompter: ConnectPrompter) {
        Thread({
            try {
                listener?.onState(SessionState.CONNECTING, appContext.getString(R.string.transport_starting_local_shell))
                val pb = ProcessBuilder("/system/bin/sh", "-i")
                val env = pb.environment()
                env["TERM"] = terminalType
                env["LANG"] = "en_US.UTF-8"
                env["HOME"] = homeDir


                env["ENV"] = ensurePromptRc()
                env["ANDROID_VERSION"] = Build.VERSION.RELEASE
                env["RICESSH_VERSION"] = "1.0.0"
                pb.redirectErrorStream(true)
                val p = pb.start()
                process = p
                input = p.inputStream
                output = p.outputStream
                connected = true
                listener?.onState(SessionState.CONNECTED, appContext.getString(R.string.transport_connected))
                listener?.onConnected()

                val writer = Thread {
                    try {
                        while (!closed) {
                            val data = outputQueue.take()
                            output?.write(data)
                            output?.flush()
                        }
                    } catch (_: Throwable) {
                    }
                }.apply { isDaemon = true; name = "local-writer" }
                writerThread = writer
                writer.start()

                val buf = ByteArray(8192)
                val inp = p.inputStream
                while (!closed) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    if (n > 0) handleProcessOutput(buf, n)
                }
                val code = try { p.waitFor() } catch (_: Throwable) { 0 }
                connected = false
                if (!closed) listener?.onDisconnected(appContext.getString(R.string.transport_shell_exited, code))
            } catch (e: Throwable) {
                if (closed) return@Thread
                connected = false
                listener?.onState(SessionState.FAILED, e.message ?: e.javaClass.simpleName)
            }
        }, "local-shell").apply { isDaemon = true }.start()
    }

    /**
     * Processes terminal input locally and queues normalized bytes for the shell.
     *
     * Escape sequences are swallowed because no tty line editor is present. Enter produces an
     * echoed CRLF and sends LF; Backspace removes one UTF-8 character and emits `BS SP BS`;
     * Ctrl+C clears the current line display; printable bytes are echoed and sent directly.
     */
    override fun write(data: ByteArray) {
        if (!connected || closed) return
        val echo = ByteArrayOutputStream()
        val toProcess = ByteArrayOutputStream()
        var i = 0
        while (i < data.size) {
            val b = data[i].toInt() and 0xFF
            when {
                b == 0x1B -> {

                    i++
                    if (i < data.size) {
                        if (data[i].toInt() == '['.code) {
                            i++
                            while (i < data.size && (data[i].toInt() and 0xFF) in 0x30..0x7E) {
                                val last = data[i].toInt() and 0xFF
                                i++
                                if (last in 0x40..0x7E) break
                            }
                        } else {
                            i++
                        }
                    }
                    continue
                }
                b == 0x0D || b == 0x0A -> {
                    echo.write('\r'.code)
                    echo.write('\n'.code)
                    toProcess.write(0x0A)
                    line.setLength(0)
                    i++
                }
                b == 0x7F || b == 0x08 -> {
                    if (line.isNotEmpty()) {
                        val removed = line.last()
                        line.setLength(line.length - 1)
                        if (removed.code > 0x7F) {

                            while (line.isNotEmpty() && (line.last().code and 0xC0) == 0x80) line.setLength(line.length - 1)
                            if (line.isNotEmpty() && (line.last().code and 0xC0) == 0xC0) line.setLength(line.length - 1)
                        }
                        echo.write("\b \b".toByteArray())
                    }
                    i++
                }
                b == 0x03 -> {
                    echo.write("^C\r\n".toByteArray())
                    line.setLength(0)
                    i++
                }
                b == 0x09 -> {
                    echo.write('\t'.code)
                    line.append('\t')
                    toProcess.write(0x09)
                    i++
                }
                b < 0x20 -> i++
                else -> {
                    echo.write(b)

                    line.append(b.toChar())
                    toProcess.write(b)
                    i++
                }
            }
        }
        if (echo.size() > 0) {
            val e = echo.toByteArray()
            listener?.onOutput(e, e.size)
        }
        if (toProcess.size() > 0) outputQueue.offer(toProcess.toByteArray())
    }

    /** No-op because pipe-backed shells have no window size. */
    override fun resize(cols: Int, rows: Int) {

    }

    /** Stops the writer thread and destroys the shell process. */
    override fun disconnect() {
        if (closed) return
        closed = true
        connected = false
        try { outputQueue.offer(ByteArray(0)) } catch (_: Throwable) {
        }
        try { process?.destroy() } catch (_: Throwable) {
        }
    }
}
