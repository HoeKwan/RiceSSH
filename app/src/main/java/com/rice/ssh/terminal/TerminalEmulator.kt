package com.rice.ssh.terminal

import java.io.ByteArrayOutputStream

/**
 * VT-style terminal emulator with scrollback, alternate screen, and UTF-8 decoding.
 *
 * Implements a DEC/ANSI parser state machine for control characters, ESC/CSI/OSC/DCS
 * sequences, SGR attributes and extended colours, cursor movement, scrolling regions,
 * insert/delete operations, tab stops, wide-character handling, 256-colour palettes,
 * main and alternate screens, bracketed paste, focus/mouse mode state, OSC title and
 * clipboard reporting, and a reflowing scrollback history.
 *
 * Public mutation and snapshot methods are synchronized on the emulator because output is
 * written from transport threads while rendering reads lines on the UI thread.
 *
 * @param cols Initial column count.
 * @param rows Initial row count.
 * @param maxScrollback Maximum number of retained main-screen scrollback rows.
 */
class TerminalEmulator(cols: Int = 80, rows: Int = 24, val maxScrollback: Int = 4000) {

    /** Current terminal width in columns; updated by [resize]. */
    var cols: Int = cols
        private set
    /** Current terminal height in rows; updated by [resize]. */
    var rows: Int = rows
        private set



    /** Invoked after each write or resize has modified terminal state. */
    var onUpdate: (() -> Unit)? = null
    /** Invoked when the terminal receives BEL (0x07). */
    var onBell: (() -> Unit)? = null
    /** Invoked when OSC 0 or OSC 2 changes the window title. */
    var onTitleChanged: ((String) -> Unit)? = null
    /** Invoked with decoded text when OSC 52 requests a clipboard write. */
    var onClipboard: ((String) -> Unit)? = null

    /** Invoked with protocol replies such as device attributes and cursor-position reports. */
    var onResponse: ((ByteArray) -> Unit)? = null

    /** Invoked after dimensions change so callers can notify the remote PTY. */
    var onResized: ((cols: Int, rows: Int) -> Unit)? = null



    /**
     * Mutable state for one screen buffer (main or alternate).
     *
     * @property scrollbackEnabled Whether lines scrolled off the top are retained in [scrollback].
     */
    inner class Screen(val scrollbackEnabled: Boolean) {
        /** Visible rows of this screen. */
        var lines: Array<TerminalLine> = Array(rows) { TerminalLine(cols) }
        /** Historical rows for the main screen, or null for the alternate screen. */
        val scrollback: ArrayDeque<TerminalLine>? = if (scrollbackEnabled) ArrayDeque() else null
        /** Cursor column within this screen. */
        var cx: Int = 0
        /** Cursor row within this screen. */
        var cy: Int = 0
        /** Saved cursor column for DECSC/DECRC. */
        var savedCx = 0
        /** Saved cursor row for DECSC/DECRC. */
        var savedCy = 0
        /** Saved foreground colour for DECSC/DECRC. */
        var savedFg = TermColor.DEFAULT
        /** Saved background colour for DECSC/DECRC. */
        var savedBg = TermColor.DEFAULT
        /** Saved attribute flags for DECSC/DECRC. */
        var savedFlags = 0

        /** Creates a blank row filled with the current background colour. */
        fun blankLine(): TerminalLine = TerminalLine(cols).also { it.reset(cols, curBg) }
    }

    /** Primary screen with retained scrollback. */
    private val mainScreen = Screen(scrollbackEnabled = true)
    /** Alternate full-screen buffer without scrollback. */
    private val altScreen = Screen(scrollbackEnabled = false)
    /** Currently active screen. */
    private var screen: Screen = mainScreen



    /** Whether the cursor is shown (DECTCEM). */
    var cursorVisible = true
    /** Whether the cursor is allowed to blink. */
    var cursorBlink = true

    /** Cursor style requested by the application through DECSCUSR, or unset. */
    var remoteCursorStyle = TerminalCursorStyle.REMOTE_UNSET
    /** Blink preference reported with the remote cursor style. */
    var remoteCursorBlink = true
    /** DECCKM application-cursor-key mode. */
    var appCursorKeys = false
    /** DECPAM/DECPNM application-keypad mode. */
    var appKeypad = false
    /** DECAWM auto-wrap mode. */
    var autoWrap = true
    /** DECOM origin mode relative to the scrolling region. */
    var originMode = false
    /** IRM insert mode. */
    var insertMode = false
    /** DECSCNM reverse-video mode flag. */
    var reverseVideo = false
    /** Bracketed paste mode (mode 2004). */
    var bracketedPaste = false
    /** Mouse tracking level: 0 off, 1000 click, 1002 button, 1003 any-motion. */
    var mouseTracking = 0
    /** Focus in/out reporting mode (1004). */
    var focusReporting = false
    /** SGR mouse coordinate encoding mode (1006). */
    var sgrMouse = false
    /** LNM newline mode: LF also returns carriage. */
    var newlineMode = false
    /** Current window title reported by OSC 0/2. */
    var title: String = ""

    /** Current SGR foreground colour. */
    private var curFg = TermColor.DEFAULT
    /** Current SGR background colour; also used as erase background. */
    private var curBg = TermColor.DEFAULT
    /** Current SGR attribute flags. */
    private var curFlags = 0

    /** Tab-stop positions, initially every eight columns. */
    private var tabStops = BooleanArray(cols) { it % 8 == 0 }
    /** Last printed code point used by REP (CSI b). */
    private var lastPrinted: Int = 0
    /** Deferred-wrap flag set after writing the last column with auto-wrap enabled. */
    private var pendingWrap = false


    /** Whether G0 maps DEC Special Graphics characters. */
    private var g0Graphics = false
    /** Whether G1 maps DEC Special Graphics characters. */
    private var g1Graphics = false
    /** Whether G1 is the active character set. */
    private var useG1 = false



    /** Parser state identifiers for the escape-sequence state machine. */
    private companion object {
        const val ST_GROUND = 0
        const val ST_ESCAPE = 1
        const val ST_ESC_INTERMEDIATE = 2
        const val ST_CSI = 3
        const val ST_OSC = 4
        const val ST_DCS = 5
        const val ST_STRING_ESC = 6
    }

    /** Current parser state. */
    private var state = ST_GROUND
    /** Accumulated CSI parameter and intermediate bytes. */
    private val csiBuf = StringBuilder()
    /** Accumulated OSC/DCS string bytes. */
    private val strBuf = StringBuilder()
    /** Intermediate ESC designator awaiting its final byte. */
    private var escChar = 0
    /** Incomplete UTF-8 trailing bytes retained between writes. */
    private val utf8Pending = ByteArrayOutputStream(4)
    /** When true input is decoded as UTF-8; otherwise bytes are treated as ISO-8859-1 code points. */
    var utf8Mode: Boolean = true



    /**
     * Consumes a chunk of terminal output bytes.
     *
     * Retains an incomplete trailing UTF-8 sequence until the next call, processes each decoded
     * code point through the parser state machine, and notifies [onUpdate] after the chunk.
     */
    @Synchronized
    fun write(data: ByteArray, offset: Int = 0, length: Int = data.size) {
        val end = offset + length
        if (length <= 0) return
        val combined: ByteArray
        if (utf8Mode && utf8Pending.size() > 0) {
            val merged = ByteArrayOutputStream(utf8Pending.size() + length)
            utf8Pending.writeTo(merged)
            merged.write(data, offset, length)
            combined = merged.toByteArray()
        } else {
            combined = ByteArray(length)
            System.arraycopy(data, offset, combined, 0, length)
        }
        if (!utf8Mode) {
            for (b in combined) processChar(b.toInt() and 0xFF)
        } else {
            decodeUtf8(combined)
        }
        onUpdate?.invoke()
    }

    @Synchronized
    /** Convenience overload that feeds [text] as UTF-8 output bytes. */
    fun write(text: String) = write(text.toByteArray(Charsets.UTF_8))

    /**
     * Incremental strict UTF-8 decoder with replacement characters for malformed sequences.
     *
     * Incomplete trailing sequences are buffered in [utf8Pending] for the next write. Overlong
     * forms, surrogates, and out-of-range code points emit U+FFFD.
     */
    private fun decodeUtf8(bytes: ByteArray) {
        var i = 0
        val n = bytes.size
        while (i < n) {
            val b0 = bytes[i].toInt() and 0xFF
            if (b0 < 0x80) {
                processChar(b0)
                i++
                continue
            }
            val need: Int
            val cp: Int
            val min: Int
            when {
                b0 in 0xC2..0xDF -> { need = 2; cp = b0 and 0x1F; min = 0x80 }
                b0 in 0xE0..0xEF -> { need = 3; cp = b0 and 0x0F; min = 0x800 }
                b0 in 0xF0..0xF4 -> { need = 4; cp = b0 and 0x07; min = 0x10000 }
                else -> {
                    processChar(0xFFFD)
                    i++
                    continue
                }
            }
            if (i + need > n) {

                utf8Pending.reset()
                utf8Pending.write(bytes, i, n - i)
                return
            }
            var acc = cp
            var valid = true
            for (k in 1 until need) {
                val bk = bytes[i + k].toInt() and 0xFF
                if (bk !in 0x80..0xBF) { valid = false; break }
                acc = (acc shl 6) or (bk and 0x3F)
            }
            if (!valid || acc < min || acc > 0x10FFFF || acc in 0xD800..0xDFFF) {
                processChar(0xFFFD)
                i++
            } else {
                processChar(acc)
                i += need
            }
        }
    }

    /** Dispatches one decoded code point to the current parser state handler. */
    private fun processChar(cp: Int) {
        when (state) {
            ST_GROUND -> ground(cp)
            ST_ESCAPE -> escape(cp)
            ST_ESC_INTERMEDIATE -> escapeIntermediate(cp)
            ST_CSI -> csi(cp)
            ST_OSC -> osc(cp)
            ST_DCS -> dcs(cp)
            ST_STRING_ESC -> stringEsc(cp)
            else -> state = ST_GROUND
        }
    }



    /** Handles normal characters, C0 controls, ESC, and 8-bit CSI/OSC/DCS introducers. */
    private fun ground(cp: Int) {
        when {
            cp == 0x1B -> {
                state = ST_ESCAPE
                escChar = 0
            }
            cp == 0x9B -> {
                state = ST_CSI
                csiBuf.setLength(0)
            }
            cp == 0x9D -> {
                state = ST_OSC
                strBuf.setLength(0)
            }
            cp == 0x90 -> {
                state = ST_DCS
                strBuf.setLength(0)
            }
            cp < 0x20 -> control(cp)
            cp == 0x7F -> {}
            else -> putChar(cp)
        }
    }

    /** Executes C0 control functions: bell, backspace, tab, line feed, carriage return, and charset shift. */
    private fun control(cp: Int) {
        when (cp) {
            0x07 -> onBell?.invoke()
            0x08 -> {
                pendingWrap = false
                if (screen.cx > 0) screen.cx--
            }
            0x09 -> {
                pendingWrap = false
                var x = screen.cx + 1
                while (x < cols && !tabStops[x]) x++
                screen.cx = if (x >= cols) cols - 1 else x
            }
            0x0A, 0x0B, 0x0C -> {
                pendingWrap = false
                if (newlineMode) screen.cx = 0
                lineFeed()
            }
            0x0D -> {
                pendingWrap = false
                screen.cx = 0
            }
            0x0E -> useG1 = true
            0x0F -> useG1 = false
        }
    }

    /** Handles two-byte ESC sequences for cursor save/restore, screen reset, keypad modes, and string starts. */
    private fun escape(cp: Int) {
        state = ST_GROUND
        when (cp) {
            '['.code -> {
                state = ST_CSI
                csiBuf.setLength(0)
            }
            ']'.code -> {
                state = ST_OSC
                strBuf.setLength(0)
            }
            'P'.code -> {
                state = ST_DCS
                strBuf.setLength(0)
            }
            'X'.code, '^'.code, '_'.code -> {
                state = ST_DCS
                strBuf.setLength(0)
            }
            '('.code, ')'.code, '*'.code, '+'.code, '#'.code, '%'.code, ' '.code -> {
                escChar = cp
                state = ST_ESC_INTERMEDIATE
            }
            '7'.code -> saveCursor()
            '8'.code -> restoreCursor()
            'D'.code -> lineFeed()
            'E'.code -> { screen.cx = 0; lineFeed() }
            'H'.code -> setTabStop(screen.cx)
            'M'.code -> reverseIndex()
            'c'.code -> reset()
            '='.code -> appKeypad = true
            '>'.code -> appKeypad = false
            'Z'.code -> respond("\u001b[?1;2c")
            'N'.code, 'O'.code -> {}
            '\\'.code -> {}
            'n'.code -> { useG1 = true }
            'o'.code -> { useG1 = false }
            else -> {}
        }
    }

    /** Handles ESC sequences with intermediate bytes, including charset selection and DECALN. */
    private fun escapeIntermediate(cp: Int) {
        state = ST_GROUND
        when (escChar) {
            '('.code -> g0Graphics = cp == '0'.code
            ')'.code -> g1Graphics = cp == '0'.code
            '%'.code -> {}
            '#'.code -> if (cp == '8'.code) {
                for (y in 0 until rows) for (x in 0 until cols) {
                    screen.lines[y].chars[x] = 'E'.code
                    screen.lines[y].fg[x] = curFg
                    screen.lines[y].bg[x] = curBg
                }
            }
        }
    }

    /** Collects CSI parameter bytes and dispatches on the final byte. */
    private fun csi(cp: Int) {
        if (cp in 0x20..0x3F) {
            if (csiBuf.length < 256) csiBuf.append(cp.toChar())
            return
        }
        if (cp in 0x40..0x7E) {
            state = ST_GROUND
            handleCsi(csiBuf.toString(), cp.toChar())
        } else if (cp < 0x20) {

            control(cp)
        } else {
            state = ST_GROUND
        }
        csiBuf.setLength(0)
    }

    /** Collects an OSC string terminated by BEL or ST. */
    private fun osc(cp: Int) {
        when {
            cp == 0x07 -> { finishOsc(); state = ST_GROUND }
            cp == 0x1B -> state = ST_STRING_ESC
            cp == 0x9C -> { finishOsc(); state = ST_GROUND }
            strBuf.length < 8192 -> strBuf.append(cp.toChar())
        }
    }

    /** Consumes a DCS string until ST, ignoring its payload. */
    private fun dcs(cp: Int) {
        when {
            cp == 0x1B -> state = ST_STRING_ESC
            cp == 0x9C -> state = ST_GROUND
            strBuf.length < 8192 -> strBuf.append(cp.toChar())
        }
    }

    /** Recognises ESC backslash as the String Terminator for OSC and DCS. */
    private fun stringEsc(cp: Int) {
        if (cp == '\\'.code) {
            if (strBuf.isNotEmpty() && isOscState()) finishOsc()
            state = ST_GROUND
        } else if (cp == 0x1B) {
        } else {
            state = ST_GROUND
        }
    }

    /** Indicates whether the current string buffer belongs to an OSC sequence. */
    private fun isOscState(): Boolean = strBuf.isNotEmpty() || state == ST_STRING_ESC

    /** Processes completed OSC commands: title updates and clipboard writes. */
    private fun finishOsc() {
        val text = strBuf.toString()
        strBuf.setLength(0)
        val sep = text.indexOf(';')
        val command = if (sep >= 0) text.substring(0, sep) else text
        val payload = if (sep >= 0) text.substring(sep + 1) else ""
        when (command) {
            "0", "2" -> {
                title = payload
                onTitleChanged?.invoke(payload)
            }
            "52" -> {
                val idx = payload.indexOf(';')
                if (idx >= 0) {
                    val b64 = payload.substring(idx + 1)
                    try {
                        val decoded = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                        onClipboard?.invoke(String(decoded, Charsets.UTF_8))
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }



    /**
     * Executes a complete CSI sequence.
     *
     * Parses private markers, numeric parameters, and trailing intermediates, then dispatches
     * cursor movement, erase, insert/delete, scroll-region, mode, SGR, cursor-style, and query
     * operations. Unsupported final bytes are safely ignored.
     */
    private fun handleCsi(raw: String, final: Char) {
        var body = raw
        var privateMarker = '\u0000'
        if (body.isNotEmpty() && body[0] in "?><=!".toCharArray()) {
            privateMarker = body[0]
            body = body.substring(1)
        }

        while (body.isNotEmpty() && body.last() in " !\"#$%&'()*+,-./".toCharArray()) {
            body = body.dropLast(1)
        }
        val params = parseParams(body)
        fun p(index: Int, default: Int): Int {
            if (index >= params.size) return default
            val v = params[index]
            return if (v == null || v < 0) default else v
        }
        fun p0(index: Int): Int = p(index, 0)

        when (final) {
            'A' -> moveCursor(0, -p(0, 1))
            'B', 'e' -> moveCursor(0, p(0, 1))
            'C', 'a' -> moveCursor(p(0, 1), 0)
            'D' -> moveCursor(-p(0, 1), 0)
            'E' -> { screen.cy = clamp(screen.cy + p(0, 1), 0, rows - 1); screen.cx = 0; pendingWrap = false }
            'F' -> { screen.cy = clamp(screen.cy - p(0, 1), 0, rows - 1); screen.cx = 0; pendingWrap = false }
            'G', '`' -> { pendingWrap = false; screen.cx = clamp(p(0, 1) - 1, 0, cols - 1) }
            'd' -> {
                pendingWrap = false
                val row = p(0, 1) - 1 + if (originMode) scrollTop else 0
                screen.cy = clamp(row, 0, rows - 1)
            }
            'H', 'f' -> {
                pendingWrap = false
                val baseRow = if (originMode) scrollTop else 0
                val baseCol = 0
                screen.cy = clamp(baseRow + p(0, 1) - 1, if (originMode) scrollTop else 0, if (originMode) scrollBottom else rows - 1)
                screen.cx = clamp(baseCol + p(1, 1) - 1, 0, cols - 1)
            }
            'I' -> repeat(p(0, 1)) { forwardTab() }
            'Z' -> repeat(p(0, 1)) { backwardTab() }
            'J' -> eraseInDisplay(p(0, 0))
            'K' -> eraseInLine(p(0, 0))
            'L' -> insertLines(p(0, 1))
            'M' -> deleteLines(p(0, 1))
            '@' -> insertChars(p(0, 1))
            'P' -> deleteChars(p(0, 1))
            'X' -> eraseChars(p(0, 1))
            'S' -> scrollUp(p(0, 1))
            'T' -> scrollDown(p(0, 1))
            'b' -> repeat(p(0, 1)) { putChar(lastPrinted) }
            'c' -> {
                if (privateMarker == '>') respond("\u001b[>0;276;0c") else respond("\u001b[?1;2c")
            }
            'n' -> when (p0(0)) {
                5 -> respond("\u001b[0n")
                6 -> {
                    val r = screen.cy + 1 + (if (originMode) 0 else 0)
                    val c = screen.cx + 1
                    respond("\u001b[${r};${c}R")
                }
            }
            'r' -> {
                val top = p(0, 1) - 1
                val bottom = p(1, rows) - 1
                if (top in 0 until rows && bottom in top until rows) {
                    scrollTop = top
                    scrollBottom = bottom
                    pendingWrap = false
                    screen.cx = 0
                    screen.cy = if (originMode) scrollTop else 0
                }
            }
            's' -> saveCursor()
            'u' -> restoreCursor()
            'g' -> when (p0(0)) {
                0 -> tabStops[screen.cx.coerceIn(0, cols - 1)] = false
                3 -> tabStops.fill(false)
            }
            'h' -> setMode(params, privateMarker, true)
            'l' -> setMode(params, privateMarker, false)
            'm' -> sgr(params)
            'q' -> {


                val ps = p0(0)
                val style = when (ps) {
                    0, 1, 2 -> TerminalCursorStyle.BLOCK
                    3, 4 -> TerminalCursorStyle.UNDERLINE
                    5, 6 -> TerminalCursorStyle.BAR
                    else -> TerminalCursorStyle.REMOTE_UNSET
                }
                if (style != TerminalCursorStyle.REMOTE_UNSET) {
                    remoteCursorStyle = style
                    remoteCursorBlink = ps == 0 || ps % 2 == 1
                }
            }
            't' -> {}
            'p' -> if (privateMarker == '!') softReset()
            'x' -> {  respond("\u001b[${p(0, 2)};1;1;112;112;1;0x") }
            else -> {}
        }
    }

    /** Splits semicolon-separated CSI parameters, discarding colon subparameters and empty values. */
    private fun parseParams(body: String): List<Int?> {
        if (body.isEmpty()) return emptyList()

        val parts = body.split(';')
        val out = ArrayList<Int?>(parts.size)
        for (part in parts) {
            val main = part.substringBefore(':')
            out.add(main.toIntOrNull())
        }
        return out
    }

    /** Sends a protocol response through [onResponse] as ISO-8859-1 bytes. */
    private fun respond(text: String) {
        onResponse?.invoke(text.toByteArray(Charsets.ISO_8859_1))
    }



    /** Top row of the active scrolling region. */
    private var scrollTop = 0
    /** Bottom row of the active scrolling region. */
    private var scrollBottom = rows - 1

    /** Moves the cursor down, scrolling the region up when at its bottom. */
    private fun lineFeed() {
        if (screen.cy == scrollBottom) scrollUp(1) else if (screen.cy < rows - 1) screen.cy++
    }

    /** Moves the cursor up, scrolling the region down when at its top. */
    private fun reverseIndex() {
        if (screen.cy == scrollTop) scrollDown(1) else if (screen.cy > 0) screen.cy--
    }

    /** Scrolls the active region up [n] rows, appending full-screen top rows to scrollback. */
    private fun scrollUp(n: Int) {
        val count = n.coerceAtLeast(1)
        val s = screen
        for (rep in 0 until count) {
            if (scrollTop == 0 && scrollBottom == rows - 1 && s.scrollback != null) {
                s.scrollback.addLast(s.lines[0])
                if (s.scrollback.size > maxScrollback) s.scrollback.removeFirst()
            }
            for (y in scrollTop until scrollBottom) {
                s.lines[y] = s.lines[y + 1]
            }
            s.lines[scrollBottom] = s.blankLine()
        }
        if (scrollTop == 0 && scrollBottom == rows - 1) {

        }
    }

    /** Scrolls the active region down [n] rows, inserting blank lines at its top. */
    private fun scrollDown(n: Int) {
        val count = n.coerceAtLeast(1)
        val s = screen
        for (rep in 0 until count) {
            for (y in scrollBottom downTo scrollTop + 1) {
                s.lines[y] = s.lines[y - 1]
            }
            s.lines[scrollTop] = s.blankLine()
        }
    }

    /** Inserts blank rows at the cursor within the scrolling region. */
    private fun insertLines(n: Int) {
        if (screen.cy < scrollTop || screen.cy > scrollBottom) return
        val s = screen
        repeat(n.coerceAtLeast(1)) {
            for (y in scrollBottom downTo screen.cy + 1) s.lines[y] = s.lines[y - 1]
            s.lines[screen.cy] = s.blankLine()
        }
        screen.cx = 0
        pendingWrap = false
    }

    /** Deletes rows at the cursor within the scrolling region and shifts lower rows up. */
    private fun deleteLines(n: Int) {
        if (screen.cy < scrollTop || screen.cy > scrollBottom) return
        val s = screen
        repeat(n.coerceAtLeast(1)) {
            for (y in screen.cy until scrollBottom) s.lines[y] = s.lines[y + 1]
            s.lines[scrollBottom] = s.blankLine()
        }
        screen.cx = 0
        pendingWrap = false
    }



    /** Implements ED: erase below, above, or the whole display, or clear scrollback. */
    private fun eraseInDisplay(mode: Int) {
        val s = screen
        when (mode) {
            0 -> {
                eraseLine(s.cy, s.cx, cols)
                for (y in s.cy + 1 until rows) s.lines[y].reset(cols, curBg)
            }
            1 -> {
                for (y in 0 until s.cy) s.lines[y].reset(cols, curBg)
                eraseLine(s.cy, 0, s.cx + 1)
            }
            2 -> for (y in 0 until rows) s.lines[y].reset(cols, curBg)
            3 -> s.scrollback?.clear()
        }
    }

    /** Implements EL: erase to the right, left, or entire line. */
    private fun eraseInLine(mode: Int) {
        val s = screen
        when (mode) {
            0 -> eraseLine(s.cy, s.cx, cols)
            1 -> eraseLine(s.cy, 0, s.cx + 1)
            2 -> eraseLine(s.cy, 0, cols)
        }
    }

    /** Blanks a column range in one row using the current background and repairs wide-char halves. */
    private fun eraseLine(row: Int, from: Int, toExclusive: Int) {
        val line = screen.lines[row]
        for (x in from.coerceAtLeast(0) until toExclusive.coerceAtMost(cols)) {
            line.chars[x] = ' '.code
            line.fg[x] = TermColor.DEFAULT
            line.bg[x] = curBg
            line.flags[x] = 0
        }

        if (from > 0 && from < cols && line.chars[from - 1] != 0 && from < toExclusive && TerminalLine.isWideBmp(line.chars[from - 1])) {
            line.chars[from - 1] = ' '.code
        }
    }

    /** Implements ECH: blanks [n] cells starting at the cursor without shifting. */
    private fun eraseChars(n: Int) {
        val line = screen.lines[screen.cy]
        val count = n.coerceAtLeast(1)
        for (i in 0 until count) {
            val x = screen.cx + i
            if (x >= cols) break
            line.chars[x] = ' '.code
            line.fg[x] = TermColor.DEFAULT
            line.bg[x] = curBg
            line.flags[x] = 0
        }
    }

    /** Implements ICH: shifts the line right from the cursor and inserts blanks. */
    private fun insertChars(n: Int) {
        val line = screen.lines[screen.cy]
        val count = n.coerceAtLeast(1)
        if (count >= cols) {
            eraseLine(screen.cy, 0, cols)
        } else {
            for (x in cols - 1 downTo screen.cx + count) {
                line.chars[x] = line.chars[x - count]
                line.fg[x] = line.fg[x - count]
                line.bg[x] = line.bg[x - count]
                line.flags[x] = line.flags[x - count]
            }
            for (x in screen.cx until (screen.cx + count).coerceAtMost(cols)) {
                line.chars[x] = ' '.code
                line.fg[x] = TermColor.DEFAULT
                line.bg[x] = curBg
                line.flags[x] = 0
            }
        }
        pendingWrap = false
    }

    /** Implements DCH: shifts the line left from the cursor and blanks the tail. */
    private fun deleteChars(n: Int) {
        val line = screen.lines[screen.cy]
        val count = n.coerceAtLeast(1)
        if (count >= cols) {
            eraseLine(screen.cy, 0, cols)
        } else {
            for (x in screen.cx until cols - count) {
                line.chars[x] = line.chars[x + count]
                line.fg[x] = line.fg[x + count]
                line.bg[x] = line.bg[x + count]
                line.flags[x] = line.flags[x + count]
            }
            for (x in (cols - count).coerceAtLeast(screen.cx) until cols) {
                line.chars[x] = ' '.code
                line.fg[x] = TermColor.DEFAULT
                line.bg[x] = curBg
                line.flags[x] = 0
            }
        }
        pendingWrap = false
    }



    /** Moves the cursor by a relative delta, clamped to the line and origin-mode region. */
    private fun moveCursor(dx: Int, dy: Int) {
        pendingWrap = false
        val minRow = if (originMode) scrollTop else 0
        val maxRow = if (originMode) scrollBottom else rows - 1
        screen.cx = clamp(screen.cx + dx, 0, cols - 1)
        screen.cy = clamp(screen.cy + dy, minRow, maxRow)
    }

    /** Saves cursor position and SGR state into the active screen. */
    private fun saveCursor() {
        screen.savedCx = screen.cx
        screen.savedCy = screen.cy
        screen.savedFg = curFg
        screen.savedBg = curBg
        screen.savedFlags = curFlags
    }

    /** Restores cursor position and SGR state from the active screen. */
    private fun restoreCursor() {
        pendingWrap = false
        screen.cx = clamp(screen.savedCx, 0, cols - 1)
        screen.cy = clamp(screen.savedCy, 0, rows - 1)
        curFg = screen.savedFg
        curBg = screen.savedBg
        curFlags = screen.savedFlags
    }

    /** Marks column [x] as a tab stop. */
    private fun setTabStop(x: Int) {
        if (x in 0 until cols) tabStops[x] = true
    }

    /** Moves the cursor to the next tab stop or the last column. */
    private fun forwardTab() {
        var x = screen.cx + 1
        while (x < cols && !tabStops[x]) x++
        screen.cx = if (x >= cols) cols - 1 else x
        pendingWrap = false
    }

    /** Moves the cursor to the previous tab stop or column zero. */
    private fun backwardTab() {
        var x = screen.cx - 1
        while (x > 0 && !tabStops[x]) x--
        screen.cx = x.coerceAtLeast(0)
        pendingWrap = false
    }



    /** Applies SM/RM mode changes for ANSI and DEC private modes. */
    private fun setMode(params: List<Int?>, marker: Char, enable: Boolean) {
        when (marker) {
            '?' -> for (raw in params) {
                when (raw ?: 0) {
                    1 -> appCursorKeys = enable
                    5 -> reverseVideo = enable
                    6 -> {
                        originMode = enable
                        pendingWrap = false
                        screen.cx = 0
                        screen.cy = if (enable) scrollTop else 0
                    }
                    7 -> autoWrap = enable
                    12 -> cursorBlink = enable
                    25 -> cursorVisible = enable
                    47, 1047 -> switchScreen(enable, saveCursor = false, clear = true)
                    1048 -> if (enable) saveCursor() else restoreCursor()
                    1049 -> switchScreen(enable, saveCursor = true, clear = true)
                    1000 -> mouseTracking = if (enable) 1000 else 0
                    1002 -> mouseTracking = if (enable) 1002 else 0
                    1003 -> mouseTracking = if (enable) 1003 else 0
                    1004 -> focusReporting = enable
                    1006 -> sgrMouse = enable
                    1034 -> {}
                    2004 -> bracketedPaste = enable
                }
            }
            '\u0000' -> for (raw in params) {
                when (raw ?: 0) {
                    4 -> insertMode = enable
                    20 -> newlineMode = enable
                }
            }
        }
    }

    /** Switches between the main and alternate screens with optional cursor save/clear. */
    private fun switchScreen(toAlt: Boolean, saveCursor: Boolean, clear: Boolean) {
        val target = if (toAlt) altScreen else mainScreen
        if (target === screen) {
            if (toAlt && clear) clearAltScreen()
            return
        }
        if (saveCursor) {
            screen.savedCx = screen.cx
            screen.savedCy = screen.cy
            screen.savedFg = curFg
            screen.savedBg = curBg
            screen.savedFlags = curFlags
        }
        screen = target
        if (toAlt) {
            if (clear) clearAltScreen()
            screen.cx = 0
            screen.cy = 0
        } else if (saveCursor) {
            restoreCursor()
        }
        pendingWrap = false
    }

    /** Clears all alternate-screen rows and resets its cursor. */
    private fun clearAltScreen() {
        for (y in 0 until rows) altScreen.lines[y].reset(cols, TermColor.DEFAULT)
        altScreen.cx = 0
        altScreen.cy = 0
    }



    /** Applies Select Graphic Rendition attributes and colours. */
    private fun sgr(params: List<Int?>) {
        if (params.isEmpty()) {
            curFg = TermColor.DEFAULT
            curBg = TermColor.DEFAULT
            curFlags = 0
            return
        }
        var i = 0
        while (i < params.size) {
            val v = params[i] ?: 0
            when {
                v == 0 -> {
                    curFg = TermColor.DEFAULT
                    curBg = TermColor.DEFAULT
                    curFlags = 0
                }
                v == 1 -> curFlags = curFlags or TermFlags.BOLD
                v == 2 -> curFlags = curFlags or TermFlags.DIM
                v == 3 -> curFlags = curFlags or TermFlags.ITALIC
                v == 4 -> curFlags = curFlags or TermFlags.UNDERLINE
                v == 5 || v == 6 -> curFlags = curFlags or TermFlags.BLINK
                v == 7 -> curFlags = curFlags or TermFlags.INVERSE
                v == 8 -> curFlags = curFlags or TermFlags.HIDDEN
                v == 9 -> curFlags = curFlags or TermFlags.STRIKE
                v == 21 -> curFlags = curFlags or TermFlags.UNDERLINE
                v == 22 -> curFlags = curFlags and (TermFlags.BOLD or TermFlags.DIM).inv()
                v == 23 -> curFlags = curFlags and TermFlags.ITALIC.inv()
                v == 24 -> curFlags = curFlags and TermFlags.UNDERLINE.inv()
                v == 25 -> curFlags = curFlags and TermFlags.BLINK.inv()
                v == 27 -> curFlags = curFlags and TermFlags.INVERSE.inv()
                v == 28 -> curFlags = curFlags and TermFlags.HIDDEN.inv()
                v == 29 -> curFlags = curFlags and TermFlags.STRIKE.inv()
                v in 30..37 -> curFg = v - 30
                v == 38 -> {
                    val (color, consumed) = parseExtendedColor(params, i)
                    if (color != null) curFg = color
                    i += consumed
                }
                v == 39 -> curFg = TermColor.DEFAULT
                v in 40..47 -> curBg = v - 40
                v == 48 -> {
                    val (color, consumed) = parseExtendedColor(params, i)
                    if (color != null) curBg = color
                    i += consumed
                }
                v == 49 -> curBg = TermColor.DEFAULT
                v in 90..97 -> curFg = (v - 90) + 8
                v in 100..107 -> curBg = (v - 100) + 8
            }
            i++
        }
    }

    /**
     * Parses SGR 38/48 extended colour forms.
     *
     * Supports `5;n` indexed palette and `2;r;g;b` direct RGB. Returns the packed colour and the
     * number of extra parameter slots consumed after the initial 38/48 token.
     */
    private fun parseExtendedColor(params: List<Int?>, start: Int): Pair<Int?, Int> {
        val kind = params.getOrNull(start + 1) ?: return null to 0
        return when (kind) {
            5 -> {
                val idx = params.getOrNull(start + 2) ?: return null to 1
                (idx and 0xFF) to 2
            }
            2 -> {
                val r = params.getOrNull(start + 2) ?: return null to 1
                val g = params.getOrNull(start + 3) ?: return null to 1
                val b = params.getOrNull(start + 4) ?: return null to 1
                TermColor.rgb(r and 0xFF, g and 0xFF, b and 0xFF) to 4
            }
            else -> null to 1
        }
    }



    /** Prints one code point at the cursor with insert, wide-character, wrap, and graphics handling. */
    private fun putChar(rawCp: Int) {
        var cp = rawCp
        if (TerminalLine.isCombining(cp)) {

            return
        }
        val graphics = if (useG1) g1Graphics else g0Graphics
        if (graphics) cp = decSpecialGraphics(cp)
        val width = if (TerminalLine.isWideBmp(cp)) 2 else 1
        lastPrinted = rawCp

        val s = screen
        if (pendingWrap) {
            s.lines[s.cy].wrapped = true
            s.cx = 0
            lineFeed()
            pendingWrap = false
        }
        if (width == 2 && s.cx == cols - 1) {

            s.lines[s.cy].wrapped = true
            s.cx = 0
            lineFeed()
        }
        val line = s.lines[s.cy]
        if (insertMode) {
            val shift = width
            for (x in cols - 1 downTo s.cx + shift) {
                line.chars[x] = line.chars[x - shift]
                line.fg[x] = line.fg[x - shift]
                line.bg[x] = line.bg[x - shift]
                line.flags[x] = line.flags[x - shift]
            }
            for (x in s.cx until (s.cx + shift).coerceAtMost(cols)) {
                line.chars[x] = ' '.code
                line.fg[x] = TermColor.DEFAULT
                line.bg[x] = curBg
                line.flags[x] = 0
            }
        }

        if (line.chars[s.cx] == 0 && s.cx > 0) {
            clearCell(line, s.cx - 1)
        }
        if (width == 2 && s.cx + 1 < cols && line.chars[s.cx + 1] == 0 && s.cx + 2 < cols) {
            clearCell(line, s.cx + 2)
        }
        line.chars[s.cx] = cp
        line.fg[s.cx] = curFg
        line.bg[s.cx] = curBg
        line.flags[s.cx] = curFlags
        if (width == 2) {
            line.chars[s.cx + 1] = 0
            line.fg[s.cx + 1] = curFg
            line.bg[s.cx + 1] = curBg
            line.flags[s.cx + 1] = curFlags
        }
        line.wrapped = false

        val advance = s.cx + width
        if (advance >= cols) {
            if (autoWrap) {
                s.cx = cols - 1
                pendingWrap = true
            } else {
                s.cx = cols - 1
            }
        } else {
            s.cx = advance
        }
    }

    /** Resets one cell to a blank with the current background. */
    private fun clearCell(line: TerminalLine, x: Int) {
        if (x in 0 until cols) {
            line.chars[x] = ' '.code
            line.fg[x] = TermColor.DEFAULT
            line.bg[x] = curBg
            line.flags[x] = 0
        }
    }

    /** Maps DEC Special Graphics characters to their Unicode box-drawing or symbol equivalents. */
    private fun decSpecialGraphics(cp: Int): Int = when (cp) {
        '`'.code -> 0x25C6
        'a'.code -> 0x2592
        'b'.code -> 0x2409
        'c'.code -> 0x240C
        'd'.code -> 0x240D
        'e'.code -> 0x240A
        'f'.code -> 0x00B0
        'g'.code -> 0x00B1
        'h'.code -> 0x2424
        'i'.code -> 0x240B
        'j'.code -> 0x2518
        'k'.code -> 0x2510
        'l'.code -> 0x250C
        'm'.code -> 0x2514
        'n'.code -> 0x253C
        'o'.code -> 0x23BA
        'p'.code -> 0x23BB
        'q'.code -> 0x2500
        'r'.code -> 0x23BC
        's'.code -> 0x23BD
        't'.code -> 0x251C
        'u'.code -> 0x2524
        'v'.code -> 0x2534
        'w'.code -> 0x252C
        'x'.code -> 0x2502
        'y'.code -> 0x2264
        'z'.code -> 0x2265
        '{'.code -> 0x03C0
        '|'.code -> 0x2260
        '}'.code -> 0x00A3
        '~'.code -> 0x00B7
        else -> cp
    }



    @Synchronized
    /** Performs a full terminal reset, clearing screens, scrollback, modes, and parser state. */
    fun reset() {
        mainScreen.cx = 0
        mainScreen.cy = 0
        mainScreen.savedCx = 0
        mainScreen.savedCy = 0
        for (y in 0 until rows) mainScreen.lines[y].reset(cols)
        for (y in 0 until rows) altScreen.lines[y].reset(cols)
        mainScreen.scrollback?.clear()
        altScreen.cx = 0
        altScreen.cy = 0
        screen = mainScreen
        scrollTop = 0
        scrollBottom = rows - 1
        tabStops = BooleanArray(cols) { it % 8 == 0 }
        curFg = TermColor.DEFAULT
        curBg = TermColor.DEFAULT
        curFlags = 0
        cursorVisible = true
        cursorBlink = true
        remoteCursorStyle = TerminalCursorStyle.REMOTE_UNSET
        remoteCursorBlink = true
        appCursorKeys = false
        appKeypad = false
        autoWrap = true
        originMode = false
        insertMode = false
        reverseVideo = false
        bracketedPaste = false
        mouseTracking = 0
        focusReporting = false
        sgrMouse = false
        newlineMode = false
        pendingWrap = false
        g0Graphics = false
        g1Graphics = false
        useG1 = false
        state = ST_GROUND
        utf8Pending.reset()
    }

    /** Resets modes and tabs without clearing screen content. */
    private fun softReset() {
        cursorVisible = true
        cursorBlink = true
        remoteCursorStyle = TerminalCursorStyle.REMOTE_UNSET
        remoteCursorBlink = true
        appCursorKeys = false
        appKeypad = false
        autoWrap = true
        originMode = false
        insertMode = false
        pendingWrap = false
        curFg = TermColor.DEFAULT
        curBg = TermColor.DEFAULT
        curFlags = 0
        scrollTop = 0
        scrollBottom = rows - 1
        tabStops = BooleanArray(cols) { it % 8 == 0 }
    }

    /**
     * Resizes the emulator, reflowing main-screen content when columns change.
     *
     * Main rows are adjusted or reflowed, alternate screen is resized in place, tab stops and
     * scroll regions are preserved where possible, and listeners are notified after updating
     * dimensions.
     */
    @Synchronized
    fun resize(newCols: Int, newRows: Int) {
        val c = newCols.coerceAtLeast(2)
        val r = newRows.coerceAtLeast(1)
        if (c == cols && r == rows) return
        val oldRows = rows
        if (c == cols) {
            resizeMainRows(r)
            resizeAltScreen(c, r)
        } else {
            reflowMain(c, r)
            resizeAltScreen(c, r)
        }
        val newTabs = BooleanArray(c)
        for (i in 0 until c) newTabs[i] = if (i < tabStops.size) tabStops[i] else i % 8 == 0
        tabStops = newTabs
        cols = c
        rows = r
        val bottomWasFull = scrollBottom >= oldRows - 1
        scrollTop = scrollTop.coerceIn(0, r - 1)
        scrollBottom = when {
            bottomWasFull || scrollBottom >= r - 1 -> r - 1
            else -> scrollBottom.coerceIn(scrollTop, r - 1)
        }
        mainScreen.savedCx = mainScreen.savedCx.coerceIn(0, c - 1)
        mainScreen.savedCy = mainScreen.savedCy.coerceIn(0, r - 1)
        altScreen.savedCx = altScreen.savedCx.coerceIn(0, c - 1)
        altScreen.savedCy = altScreen.savedCy.coerceIn(0, r - 1)
        onResized?.invoke(cols, rows)
        onUpdate?.invoke()
    }


    /** Changes main-screen height without changing column count, moving overflow to or from scrollback. */
    private fun resizeMainRows(newRows: Int) {
        val s = mainScreen
        if (newRows < rows) {

            val remove = if (s.cy >= newRows) (s.cy - (newRows - 1)).coerceAtMost(rows - newRows) else 0
            if (remove > 0) {
                val sb = s.scrollback
                if (sb != null) {
                    for (i in 0 until remove) {
                        sb.addLast(s.lines[i])
                        if (sb.size > maxScrollback) sb.removeFirst()
                    }
                }
                val kept = Array(newRows) { i -> s.lines[i + remove] }
                s.lines = kept
                s.cy -= remove
            } else {
                s.lines = Array(newRows) { i -> s.lines[i] }
                s.cy = s.cy.coerceAtMost(newRows - 1)
            }
        } else if (newRows > rows) {

            val growth = newRows - rows
            val sb = s.scrollback
            val pull = if (sb != null) minOf(growth, sb.size) else 0
            val pulled = ArrayList<TerminalLine>(pull)
            for (i in 0 until pull) pulled.add(0, sb!!.removeLast())
            s.lines = Array(newRows) { i ->
                when {
                    i < pull -> pulled[i]
                    i < pull + rows -> s.lines[i - pull]
                    else -> TerminalLine(cols)
                }
            }
            s.cy += pull
        }
        s.cx = s.cx.coerceIn(0, cols - 1)
        s.cy = s.cy.coerceIn(0, newRows - 1)
    }

    /** Resizes alternate-screen rows in place without reflow. */
    private fun resizeAltScreen(newCols: Int, newRows: Int) {
        val s = altScreen
        if (newCols != cols) s.lines.forEach { it.resize(newCols) }
        if (newRows < rows) {
            val remove = if (s.cy >= newRows) (s.cy - (newRows - 1)).coerceAtMost(rows - newRows) else 0
            s.lines = Array(newRows) { i -> s.lines[i + remove] }
            s.cy -= remove
        } else if (newRows > rows) {
            s.lines = Array(newRows) { i -> if (i < rows) s.lines[i] else TerminalLine(newCols) }
        }
        s.cx = s.cx.coerceIn(0, newCols - 1)
        s.cy = s.cy.coerceIn(0, newRows - 1)
    }

    /** Growable scratch buffer of logical-line cells used during column-width reflow. */
    private class ReflowLine {
        var data = IntArray(64 * 4)
        var cells = 0

        /** Appends one cell to the logical line, doubling storage as needed. */
        fun add(cp: Int, fg: Int, bg: Int, flags: Int) {
            if ((cells + 1) * 4 > data.size) data = data.copyOf(data.size * 2)
            val o = cells * 4
            data[o] = cp
            data[o + 1] = fg
            data[o + 2] = bg
            data[o + 3] = flags
            cells++
        }

        /** Returns the code point of cell [i]. */
        fun cp(i: Int): Int = data[i * 4]
        /** Returns the foreground colour of cell [i]. */
        fun fg(i: Int): Int = data[i * 4 + 1]
        /** Returns the background colour of cell [i]. */
        fun bg(i: Int): Int = data[i * 4 + 2]
        /** Returns the attribute flags of cell [i]. */
        fun flags(i: Int): Int = data[i * 4 + 3]

        /** True when every cell is blank or transparent-default styled. */
        fun isBlank(): Boolean {
            for (i in 0 until cells) {
                val c = cp(i)
                if ((c != ' '.code && c != 0) || bg(i) != TermColor.DEFAULT) return false
            }
            return true
        }
    }


    /**
     * Reflows scrollback and main-screen rows to a new width.
     *
     * Joins wrapped physical rows into logical lines, splits them at cell boundaries for the new
     * width, preserves wide characters and cursor position, trims trailing blank lines beyond
     * the cursor and last content, and redistributes overflow between scrollback and screen.
     */
    private fun reflowMain(newCols: Int, newRows: Int) {
        val s = mainScreen
        val sb = s.scrollback
        val oldCols = cols
        val oldRows = rows
        val sbSize = sb?.size ?: 0
        val physical = ArrayList<TerminalLine>(sbSize + oldRows)
        if (sb != null) physical.addAll(sb)
        physical.addAll(s.lines)
        val cursorPhysOld = sbSize + s.cy.coerceIn(0, oldRows - 1)

        val logicals = ArrayList<ReflowLine>()
        var current: ReflowLine? = null
        var rowBase = 0
        var cursorLogical = 0
        var cursorOffset = 0
        for (pi in physical.indices) {
            val line = physical[pi]
            var end = if (line.wrapped) {
                oldCols
            } else {
                var last = -1
                for (x in oldCols - 1 downTo 0) {
                    val cp = line.chars[x]
                    if ((cp != ' '.code && cp != 0) || line.bg[x] != TermColor.DEFAULT) {
                        last = x
                        break
                    }
                }
                var e = last + 1
                if (last >= 0) {
                    val cp = line.chars[last]
                    if (cp != 0 && TerminalLine.isWideBmp(cp) && last + 1 < oldCols && line.chars[last + 1] == 0) {
                        e = last + 2
                    }
                }
                e
            }
            if (pi == cursorPhysOld) {
                val need = (s.cx.coerceIn(0, oldCols - 1) + 1).coerceAtMost(oldCols)
                if (end < need) end = need
            }
            val run = current ?: ReflowLine().also { current = it }
            if (pi == cursorPhysOld) {
                cursorLogical = logicals.size
                cursorOffset = rowBase + s.cx.coerceIn(0, oldCols - 1)
            }
            for (x in 0 until end) {
                run.add(line.chars[x], line.fg[x], line.bg[x], line.flags[x])
            }
            if (!line.wrapped) {
                logicals.add(run)
                current = null
                rowBase = 0
            } else {
                rowBase += oldCols
                if (pi == physical.lastIndex) {
                    logicals.add(run)
                    current = null
                    rowBase = 0
                }
            }
        }
        if (logicals.isEmpty()) logicals.add(ReflowLine())
        if (cursorLogical !in logicals.indices) cursorLogical = logicals.size - 1


        var lastContent = -1
        for (i in logicals.indices) if (!logicals[i].isBlank()) lastContent = i
        val keepLast = maxOf(cursorLogical, lastContent, 0)
        while (logicals.size - 1 > keepLast) logicals.removeAt(logicals.size - 1)

        val out = ArrayList<TerminalLine>(logicals.size + 4)
        var cursorPhysNew = 0
        var cursorColNew = 0
        for (li in logicals.indices) {
            val run = logicals[li]
            val startPhys = out.size
            if (run.cells == 0) {
                out.add(TerminalLine(newCols))
                if (li == cursorLogical) {
                    cursorPhysNew = startPhys
                    cursorColNew = 0
                }
                continue
            }
            var idx = 0
            var col = 0
            var row = TerminalLine(newCols)
            var rowInLine = 0
            var curRow = 0
            var curCol = 0
            var curFound = false
            while (idx < run.cells) {
                var cp = run.cp(idx)
                val width = if (cp != 0 && TerminalLine.isWideBmp(cp)) 2 else 1
                if (cp == 0) cp = ' '.code
                if (col + width > newCols) {
                    row.wrapped = true
                    out.add(row)
                    row = TerminalLine(newCols)
                    col = 0
                    rowInLine++
                }
                if (li == cursorLogical && !curFound) {
                    if (cursorOffset == idx) {
                        curRow = rowInLine
                        curCol = col
                        curFound = true
                    } else if (width == 2 && cursorOffset == idx + 1) {
                        curRow = rowInLine
                        curCol = if (col + width >= newCols) newCols - 1 else col + width
                        curFound = true
                    }
                }
                row.chars[col] = cp
                row.fg[col] = run.fg(idx)
                row.bg[col] = run.bg(idx)
                row.flags[col] = run.flags(idx)
                if (width == 2) {
                    val src = if (idx + 1 < run.cells) idx + 1 else idx
                    row.chars[col + 1] = 0
                    row.fg[col + 1] = run.fg(src)
                    row.bg[col + 1] = run.bg(src)
                    row.flags[col + 1] = run.flags(src)
                }
                idx += width
                col += width
            }
            out.add(row)
            if (li == cursorLogical) {
                if (!curFound) {
                    curRow = rowInLine
                    curCol = if (col >= newCols) newCols - 1 else col
                }
                cursorPhysNew = startPhys + curRow
                cursorColNew = curCol

            }
        }

        val total = out.size
        val mainStart = maxOf(0, total - newRows)
        s.lines = Array(newRows) { i ->
            val index = mainStart + i
            if (index < total) out[index] else TerminalLine(newCols)
        }
        if (sb != null) {
            sb.clear()
            val from = maxOf(0, mainStart - maxScrollback)
            for (i in from until mainStart) sb.addLast(out[i])
        }
        s.cx = cursorColNew.coerceIn(0, newCols - 1)
        s.cy = (cursorPhysNew - mainStart).coerceIn(0, newRows - 1)
        pendingWrap = false
    }




    @Synchronized
    /** Returns the number of retained main-screen scrollback rows. */
    fun scrollbackSize(): Int = mainScreen.scrollback?.size ?: 0


    @Synchronized
    /** Returns the combined scrollback and visible main-screen row count. */
    fun totalLines(): Int = (mainScreen.scrollback?.size ?: 0) + rows


    @Synchronized
    /** Returns a main-screen row by absolute index across scrollback and visible lines, or null when out of range. */
    fun mainLineAt(index: Int): TerminalLine? {
        val sb = mainScreen.scrollback?.size ?: 0
        return if (index < sb) mainScreen.scrollback?.get(index) else mainScreen.lines.getOrNull(index - sb)
    }


    @Synchronized
    /** Returns the visible row at [y] on the currently active screen, or null when out of range. */
    fun activeLineAt(y: Int): TerminalLine? = screen.lines.getOrNull(y)

    @Synchronized
    /** True while the alternate screen is active. */
    fun isAltScreen(): Boolean = screen === altScreen

    @Synchronized
    /** Returns cursor column, row, and pending-wrap state for the active screen. */
    fun cursor(): Triple<Int, Int, Boolean> = Triple(screen.cx, screen.cy, pendingWrap)

    @Synchronized
    /** True when the cursor should be displayed on the active screen. */
    fun isCursorVisible(): Boolean = cursorVisible && screen === mainScreen || (cursorVisible && screen === altScreen)


    /** Extracts text from a row range, skipping wide-continuation cells and trimming trailing spaces. */
    fun lineText(line: TerminalLine, from: Int = 0, toExclusive: Int = line.length): String {
        val sb = StringBuilder()
        val end = toExclusive.coerceAtMost(line.length)
        for (x in from.coerceAtLeast(0) until end) {
            val cp = line.chars[x]
            if (cp == 0) continue
            if (cp == ' '.code) sb.append(' ') else sb.appendCodePoint(cp)
        }

        var e = sb.length
        while (e > 0 && sb[e - 1] == ' ') e--
        return sb.substring(0, e)
    }


    @Synchronized
    /** Returns the complete main-screen transcript, joining wrapped rows without inserting newlines. */
    fun transcript(): String {
        val sb = StringBuilder()
        val total = totalLines()
        var i = 0
        while (i < total) {
            val line = mainLineAt(i) ?: break
            sb.append(lineText(line))
            if (!line.wrapped) sb.append('\n')
            i++
        }
        return sb.toString()
    }


    /**
     * Extracts selected text between two absolute main-screen positions.
     *
     * Positions may be supplied in either order. Wrapped rows are joined without newlines and
     * trailing spaces on each non-final row are trimmed.
     */
    @Synchronized
    fun textBetween(startLine: Int, startCol: Int, endLine: Int, endCol: Int): String {
        var sl = startLine
        var sc = startCol
        var el = endLine
        var ec = endCol
        if (sl > el || (sl == el && sc > ec)) {
            val tl = sl; sl = el; el = tl
            val tc = sc; sc = ec; ec = tc
        }
        val sb = StringBuilder()
        for (lineIdx in sl..el) {
            val line = mainLineAt(lineIdx) ?: continue
            val from = if (lineIdx == sl) sc else 0
            val to = if (lineIdx == el) ec + 1 else line.length
            val segment = StringBuilder()
            for (x in from.coerceAtLeast(0) until to.coerceAtMost(line.length)) {
                val cp = line.chars[x]
                if (cp == 0) continue
                segment.appendCodePoint(cp)
            }
            var trimmed = segment.toString()
            if (lineIdx != el) {
                var e = trimmed.length
                while (e > 0 && trimmed[e - 1] == ' ') e--
                trimmed = trimmed.substring(0, e)
                sb.append(trimmed)
                if (!line.wrapped) sb.append('\n')
            } else {
                sb.append(trimmed)
            }
        }
        return sb.toString().trimEnd(' ')
    }

    @Synchronized
    /** Returns the visible active-screen content as newline-terminated rows without trailing spaces. */
    fun screenText(): String {
        val sb = StringBuilder()
        for (y in 0 until rows) {
            sb.append(lineText(screen.lines[y])).append('\n')
        }
        return sb.toString()
    }

    /** Coerces [v] into the inclusive range [min]..[max]. */
    private fun clamp(v: Int, min: Int, max: Int): Int = if (v < min) min else if (v > max) max else v
}
