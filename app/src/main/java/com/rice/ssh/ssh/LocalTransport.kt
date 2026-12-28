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
    private var input: InputStream? = null
    private var output: OutputStream? = null
    @Volatile private var generation = 0
    @Volatile private var closed = false
    @Volatile private var connected = false

    private val outputQueue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var writerThread: Thread? = null

    /** Editable input line mirrored locally because the pipe-backed shell has no line editor. */
    private val line = StringBuilder()
    private var cursor = 0
    private val history = ArrayList<String>()
    private var historyIndex = 0
    private var draftLine = ""
    private var escapeState = 0
    private val escapeBuffer = StringBuilder()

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
        env["RICESSH_VERSION"] = "1.0.0"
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
            input = p.inputStream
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
     * Processes terminal input through a local line editor and queues completed commands for the
     * shell. Escape sequences are parsed across writes; cursor/history/editing keys update the
     * local line, Ctrl+C cancels the line and restarts the shell, and Enter forwards the final
     * UTF-8 command followed by LF.
     */
    override fun write(data: ByteArray) {
        if (!connected || closed) return
        val echo = ByteArrayOutputStream()
        val toProcess = ByteArrayOutputStream()
        var restartShell = false
        var i = 0
        while (i < data.size) {
            val b = data[i].toInt() and 0xFF
            when (escapeState) {
                1 -> {
                    if (b == '['.code) {
                        escapeBuffer.setLength(0)
                        escapeState = 2
                        i++
                    } else if (b == 'O'.code) {
                        escapeBuffer.setLength(0)
                        escapeState = 3
                        i++
                    } else {
                        escapeState = 0
                        continue
                    }
                }
                2 -> {
                    if (b in 0x40..0x7E) {
                        escapeBuffer.append(b.toChar())
                        handleCsi(escapeBuffer.toString(), echo)
                        escapeBuffer.setLength(0)
                        escapeState = 0
                        i++
                    } else {
                        escapeBuffer.append(b.toChar())
                        i++
                    }
                }
                3 -> {
                    handleSs3(b.toChar(), echo)
                    escapeState = 0
                    i++
                }
                else -> {
                    when {
                        b == 0x1B -> {
                            escapeState = 1
                            i++
                        }
                        b == 0x0D || b == 0x0A -> {
                            val command = line.toString()
                            echo.write("\r\n".toByteArray())
                            if (command.isNotBlank()) {
                                history.add(command)
                                if (history.size > MAX_HISTORY) history.removeAt(0)
                            }
                            historyIndex = history.size
                            draftLine = ""
                            line.setLength(0)
                            cursor = 0
                            toProcess.write(command.toByteArray(Charsets.UTF_8))
                            toProcess.write(0x0A)
                            i++
                        }
                        b == 0x7F || b == 0x08 -> {
                            if (cursor > 0) {
                                deleteBeforeCursor()
                                redraw(echo)
                            }
                            i++
                        }
                        b == 0x03 -> {
                            echo.write("^C\r\n".toByteArray())
                            line.setLength(0)
                            cursor = 0
                            historyIndex = history.size
                            draftLine = ""
                            toProcess.reset()
                            restartShell = true
                            i++
                        }
                        b == 0x09 -> i++
                        b == 0x01 -> {
                            cursor = 0
                            redraw(echo)
                            i++
                        }
                        b == 0x05 -> {
                            cursor = line.length
                            redraw(echo)
                            i++
                        }
                        b == 0x0B -> {
                            line.setLength(cursor)
                            redraw(echo)
                            i++
                        }
                        b == 0x15 -> {
                            line.setLength(0)
                            cursor = 0
                            redraw(echo)
                            i++
                        }
                        b == 0x17 -> {
                            deleteWordBeforeCursor()
                            redraw(echo)
                            i++
                        }
                        b == 0x0C -> {
                            echo.write("\u001b[2J\u001b[H".toByteArray())
                            redraw(echo)
                            i++
                        }
                        b == 0x04 -> {
                            if (cursor < line.length) {
                                deleteAtCursor()
                                redraw(echo)
                            }
                            i++
                        }
                        b < 0x20 -> i++
                        b < 0x80 -> {
                            insertText(b.toChar().toString(), byteArrayOf(b.toByte()), echo)
                            i++
                        }
                        else -> {
                            val length = utf8Length(b)
                            if (i + length <= data.size) {
                                val text = String(data, i, length, Charsets.UTF_8)
                                insertText(text, data.copyOfRange(i, i + length), echo)
                                i += length
                            } else {
                                i++
                            }
                        }
                    }
                }
            }
        }
        if (echo.size() > 0) {
            val bytes = echo.toByteArray()
            listener?.onOutput(bytes, bytes.size)
        }
        if (toProcess.size() > 0) outputQueue.offer(toProcess.toByteArray())
        if (restartShell) restartShellAfterInterrupt()
    }

    /** Inserts [text] at the cursor and echoes it or redraws the edited line. */
    private fun insertText(text: String, raw: ByteArray, echo: ByteArrayOutputStream) {
        val atEnd = cursor == line.length
        line.insert(cursor, text)
        cursor += text.length
        if (atEnd) echo.write(raw) else redraw(echo)
    }

    /** Deletes the code point before the cursor. */
    private fun deleteBeforeCursor() {
        if (cursor <= 0) return
        val codePoint = Character.codePointBefore(line, cursor)
        val start = cursor - Character.charCount(codePoint)
        line.delete(start, cursor)
        cursor = start
    }

    /** Deletes the code point at the cursor. */
    private fun deleteAtCursor() {
        if (cursor >= line.length) return
        val codePoint = Character.codePointAt(line, cursor)
        line.delete(cursor, cursor + Character.charCount(codePoint))
    }

    /** Deletes the word before the cursor. */
    private fun deleteWordBeforeCursor() {
        var pos = cursor
        while (pos > 0 && line[pos - 1].isWhitespace()) pos--
        while (pos > 0 && !line[pos - 1].isWhitespace()) pos--
        line.delete(pos, cursor)
        cursor = pos
    }

    /** Redraws the prompt and current edit buffer, then restores the cursor column. */
    private fun redraw(echo: ByteArrayOutputStream) {
        echo.write("\r\u001b[2K".toByteArray())
        echo.write(PROMPT.toByteArray())
        echo.write(line.toString().toByteArray(Charsets.UTF_8))
        val tail = line.length - cursor
        if (tail > 0) echo.write("\u001b[${tail}D".toByteArray())
    }

    /** Handles one complete CSI sequence such as arrow, Home/End, Delete, or PgUp/PgDn. */
    private fun handleCsi(sequence: String, echo: ByteArrayOutputStream) {
        if (sequence.isEmpty()) return
        when (sequence.last()) {
            'A' -> historyPrevious(echo)
            'B' -> historyNext(echo)
            'C' -> moveCursor(1, echo)
            'D' -> moveCursor(-1, echo)
            'H' -> {
                cursor = 0
                redraw(echo)
            }
            'F' -> {
                cursor = line.length
                redraw(echo)
            }
            '~' -> when (sequence.dropLast(1)) {
                "3" -> {
                    deleteAtCursor()
                    redraw(echo)
                }
                "5" -> historyPrevious(echo)
                "6" -> historyNext(echo)
                "1", "7" -> {
                    cursor = 0
                    redraw(echo)
                }
                "4", "8" -> {
                    cursor = line.length
                    redraw(echo)
                }
            }
        }
    }

    /** Handles one complete SS3 sequence such as application-mode arrows or function keys. */
    private fun handleSs3(final: Char, echo: ByteArrayOutputStream) {
        when (final) {
            'A' -> historyPrevious(echo)
            'B' -> historyNext(echo)
            'C' -> moveCursor(1, echo)
            'D' -> moveCursor(-1, echo)
            'H' -> {
                cursor = 0
                redraw(echo)
            }
            'F' -> {
                cursor = line.length
                redraw(echo)
            }
        }
    }

    /** Moves the cursor by [delta] code points and redraws. */
    private fun moveCursor(delta: Int, echo: ByteArrayOutputStream) {
        if (delta < 0) {
            if (cursor > 0) {
                val codePoint = Character.codePointBefore(line, cursor)
                cursor -= Character.charCount(codePoint)
                redraw(echo)
            }
        } else if (cursor < line.length) {
            val codePoint = Character.codePointAt(line, cursor)
            cursor += Character.charCount(codePoint)
            redraw(echo)
        }
    }

    /** Recalls the previous history entry, preserving the current draft. */
    private fun historyPrevious(echo: ByteArrayOutputStream) {
        if (history.isEmpty()) return
        if (historyIndex == history.size) draftLine = line.toString()
        if (historyIndex > 0) {
            historyIndex--
            line.setLength(0)
            line.append(history[historyIndex])
            cursor = line.length
            redraw(echo)
        }
    }

    /** Moves forward in history, restoring the draft at the end. */
    private fun historyNext(echo: ByteArrayOutputStream) {
        if (historyIndex >= history.size) return
        historyIndex++
        line.setLength(0)
        if (historyIndex >= history.size) line.append(draftLine) else line.append(history[historyIndex])
        cursor = line.length
        redraw(echo)
    }

    /** Returns the expected UTF-8 sequence length for leading byte [lead]. */
    private fun utf8Length(lead: Int): Int = when {
        lead in 0xC0..0xDF -> 2
        lead in 0xE0..0xEF -> 3
        lead in 0xF0..0xF7 -> 4
        else -> 1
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
            input = null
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

        /** Maximum number of commands retained in the in-memory history. */
        private const val MAX_HISTORY = 200
    }
}