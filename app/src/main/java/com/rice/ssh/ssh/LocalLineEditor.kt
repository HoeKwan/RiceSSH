package com.rice.ssh.ssh

import java.io.ByteArrayOutputStream

/**
 * Line editor for the pipe-backed local shell.
 *
 * Translates raw terminal key bytes into local echo plus queued shell commands. Handles
 * cursor movement, history navigation, Ctrl+A/E/U/W/K/L/D, Unicode-aware editing, and
 * Ctrl+C cancellation (signalled via [Result.restartShell] so the transport can replace the
 * foreground shell process).
 */
internal class LocalLineEditor(private val prompt: String) {
    /** Echo bytes to show to the terminal and command bytes to forward to the shell. */
    class Result(
        val echo: ByteArray,
        val commands: ByteArray,
        val restartShell: Boolean,
    )

    private val line = StringBuilder()
    private var cursor = 0
    private val history = ArrayList<String>()
    private var historyIndex = 0
    private var draftLine = ""
    private var escapeState = 0
    private val escapeBuffer = StringBuilder()

    /** Processes one chunk of terminal input; escape sequences may span consecutive calls. */
    fun feed(data: ByteArray): Result {
        val echo = ByteArrayOutputStream()
        val commands = ByteArrayOutputStream()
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
                else -> when {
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
                        commands.write(command.toByteArray(Charsets.UTF_8))
                        commands.write(0x0A)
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
                        commands.reset()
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
        return Result(echo.toByteArray(), commands.toByteArray(), restartShell)
    }

    private fun insertText(text: String, raw: ByteArray, echo: ByteArrayOutputStream) {
        val atEnd = cursor == line.length
        line.insert(cursor, text)
        cursor += text.length
        if (atEnd) echo.write(raw) else redraw(echo)
    }

    private fun deleteBeforeCursor() {
        if (cursor <= 0) return
        val codePoint = Character.codePointBefore(line, cursor)
        val start = cursor - Character.charCount(codePoint)
        line.delete(start, cursor)
        cursor = start
    }

    private fun deleteAtCursor() {
        if (cursor >= line.length) return
        val codePoint = Character.codePointAt(line, cursor)
        line.delete(cursor, cursor + Character.charCount(codePoint))
    }

    private fun deleteWordBeforeCursor() {
        var pos = cursor
        while (pos > 0 && line[pos - 1].isWhitespace()) pos--
        while (pos > 0 && !line[pos - 1].isWhitespace()) pos--
        line.delete(pos, cursor)
        cursor = pos
    }

    private fun redraw(echo: ByteArrayOutputStream) {
        echo.write("\r\u001b[2K".toByteArray())
        echo.write(prompt.toByteArray())
        echo.write(line.toString().toByteArray(Charsets.UTF_8))
        val tail = line.length - cursor
        if (tail > 0) echo.write("\u001b[${tail}D".toByteArray())
    }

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

    private fun historyNext(echo: ByteArrayOutputStream) {
        if (historyIndex >= history.size) return
        historyIndex++
        line.setLength(0)
        if (historyIndex >= history.size) line.append(draftLine) else line.append(history[historyIndex])
        cursor = line.length
        redraw(echo)
    }

    private fun utf8Length(lead: Int): Int = when {
        lead in 0xC0..0xDF -> 2
        lead in 0xE0..0xEF -> 3
        lead in 0xF0..0xF7 -> 4
        else -> 1
    }

    private companion object {
        const val MAX_HISTORY = 200
    }
}
