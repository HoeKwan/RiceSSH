package com.rice.ssh.ssh

import android.content.Context
import android.os.Build
import com.rice.ssh.R
import com.rice.ssh.data.Connection
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue

/**
 * Local device shell transport backed by `/system/bin/sh -i` pipes.
 *
 * Android applications cannot allocate a pseudo-terminal without native helpers, so this
 * transport emulates the line discipline needed for interactive typing: local echo, cursor and
 * history editing, Unicode-aware backspace/delete, CRLF conversion, Ctrl+C cancellation, and
 * filtering of mksh tty warnings. A dedicated writer thread drains queued input so callers never
 * block the UI thread on pipe writes.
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

    private val processLock = Any()
    private var process: Process? = null
    private var output: OutputStream? = null
    @Volatile private var generation = 0
    @Volatile private var closed = false
    @Volatile private var connected = false

    private val outputQueue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var writerThread: Thread? = null

    /** Line editor for local echo, cursor/history editing, and Ctrl+C cancellation. */
    private val lineEditor = LocalLineEditor(PROMPT)

    /** Harmless mksh warnings emitted when stdin is a pipe instead of a tty. */
    private val startupWarnings = listOf(
        "/system/bin/sh: can't find tty fd: No such device or address\n",
        "/system/bin/sh: warning: won't have full job control\n",
    ).map { it.toByteArray(Charsets.UTF_8) }
    /** Buffer used to assemble split startup warnings before deciding whether to filter them. */
    private val startupBuffer = ByteArrayOutputStream()
    /** True until startup warning filtering has completed. */
    @Volatile private var startupFilter = true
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
        val content = "PS1='$PROMPT'\n"
        try {
            if (!rc.exists() || rc.readText() != content) rc.writeText(content)
        } catch (_: Throwable) {
        }
        return rc.absolutePath
    }

    /** Returns true while the shell process is alive and the transport is open. */
    override fun isConnected(): Boolean = connected && !closed

    /** Builds a fresh local shell process configured with the app's environment. */
    private fun startProcess(): Process {
        val pb = ProcessBuilder("/system/bin/sh", "-i")
        val env = pb.environment()
        env["TERM"] = terminalType
        env["LANG"] = "en_US.UTF-8"
        env["HOME"] = homeDir
        env["ENV"] = ensurePromptRc()
        env["ANDROID_VERSION"] = Build.VERSION.RELEASE
        env["RICESSH_VERSION"] = runCatching {
            @Suppress("DEPRECATION")
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
        }.getOrNull() ?: "1.0.4"
        pb.redirectErrorStream(true)
        return pb.start()
    }

    /** Starts the local shell process, writer thread, and reader loop. */
    override fun connect(prompter: ConnectPrompter) {
        listener?.onState(SessionState.CONNECTING, appContext.getString(R.string.transport_starting_local_shell))
        try {
            launchProcess(notifyConnected = true)
            startWriterThread()
        } catch (e: Throwable) {
            if (closed) return
            connected = false
            listener?.onState(SessionState.FAILED, e.message ?: e.javaClass.simpleName)
        }
    }

    /** Launches a shell process, replaces any previous one, and starts its reader thread. */
    private fun launchProcess(notifyConnected: Boolean) {
        val p = startProcess()
        val gen: Int
        synchronized(processLock) {
            try {
                process?.destroy()
            } catch (_: Throwable) {
            }
            process = p
            output = p.outputStream
            gen = ++generation
            startupBuffer.reset()
            startupFilter = true
            lastWasCr = false
        }
        connected = true
        if (notifyConnected) {
            listener?.onState(SessionState.CONNECTED, appContext.getString(R.string.transport_connected))
            listener?.onConnected()
        }
        Thread({ readLoop(p, gen) }, "local-shell-read-$gen").apply { isDaemon = true }.start()
    }

    /** Reads one shell process, ignoring stale output after a restart. */
    private fun readLoop(p: Process, gen: Int) {
        val inp = p.inputStream
        val buf = ByteArray(8192)
        try {
            while (!closed && gen == generation) {
                val n = inp.read(buf)
                if (n < 0) break
                if (n > 0 && gen == generation) handleProcessOutput(buf, n)
            }
        } catch (_: Throwable) {
        }
        if (closed || gen != generation) return
        val code = try {
            p.waitFor()
        } catch (_: Throwable) {
            0
        }
        connected = false
        if (!closed) listener?.onDisconnected(appContext.getString(R.string.transport_shell_exited, code))
    }

    /** Serialized writer that always targets the latest shell process output stream. */
    private fun startWriterThread() {
        val writer = Thread {
            try {
                while (!closed) {
                    val data = outputQueue.take()
                    if (closed) break
                    if (data.isEmpty()) continue
                    val out = synchronized(processLock) { output }
                    try {
                        out?.write(data)
                        out?.flush()
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }.apply { isDaemon = true; name = "local-writer" }
        writerThread = writer
        writer.start()
    }

    /** Replaces the shell process after Ctrl+C so a running foreground command is discarded. */
    private fun restartShellAfterInterrupt() {
        if (closed) return
        Thread({
            if (closed) return@Thread
            try {
                launchProcess(notifyConnected = false)
            } catch (e: Throwable) {
                if (!closed) {
                    connected = false
                    listener?.onState(SessionState.FAILED, e.message ?: e.javaClass.simpleName)
                }
            }
        }, "local-shell-restart").apply { isDaemon = true }.start()
    }
    /**
     * Processes terminal input through the local line editor and queues completed commands for
     * the shell. Escape sequences are parsed across writes; cursor/history/editing keys update the
     * local line, Ctrl+C cancels the line and restarts the shell, and Enter forwards the final
     * UTF-8 command followed by LF.
     */
    override fun write(data: ByteArray) {
        if (!connected || closed) return
        val result = lineEditor.feed(data)
        if (result.echo.isNotEmpty()) {
            listener?.onOutput(result.echo, result.echo.size)
        }
        if (result.commands.isNotEmpty()) outputQueue.offer(result.commands)
        if (result.restartShell) restartShellAfterInterrupt()
    }
    /** No-op because pipe-backed shells have no window size. */
    override fun resize(cols: Int, rows: Int) {
    }

    /** Stops the writer thread and destroys the shell process. */
    override fun disconnect() {
        if (closed) return
        closed = true
        connected = false
        synchronized(processLock) {
            try {
                process?.destroy()
            } catch (_: Throwable) {
            }
            process = null
            output = null
        }
        try {
            outputQueue.offer(ByteArray(0))
        } catch (_: Throwable) {
        }
    }

    companion object {
        /** Prompt set by the ENV rc file and redrawn by the local line editor. */
        private const val PROMPT = "/ $ "
    }
}
