package com.rice.ssh.terminal

/** Logical terminal keys that require protocol-specific escape sequences. */
enum class SpecialKey {
    ESC, TAB, ENTER, BACKSPACE, DELETE,
    UP, DOWN, LEFT, RIGHT,
    HOME, END, PAGE_UP, PAGE_DOWN, INSERT,
    F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12,
}

/**
 * Maps logical keys and modified text to terminal input byte sequences.
 *
 * Cursor and function-key sequences depend on DEC application-cursor mode and TERM type, matching
 * the terminfo conventions for xterm, xterm-color, vt100, and linux terminals. Backspace can be
 * emitted as the legacy BS byte or the modern DEL byte according to user settings.
 */
object TerminalKeys {

    /** Function-key sequences for the linux console terminfo entry. */
    private val F_KEYS_LINUX = arrayOf(
        "\u001b[[A", "\u001b[[B", "\u001b[[C", "\u001b[[D", "\u001b[[E",
        "\u001b[17~", "\u001b[18~", "\u001b[19~", "\u001b[20~", "\u001b[21~", "\u001b[23~", "\u001b[24~",
    )
    /** Function-key sequences for the xterm terminfo entry. */
    private val F_KEYS_XTERM = arrayOf(
        "\u001bOP", "\u001bOQ", "\u001bOR", "\u001bOS", "\u001b[15~",
        "\u001b[17~", "\u001b[18~", "\u001b[19~", "\u001b[20~", "\u001b[21~", "\u001b[23~", "\u001b[24~",
    )
    /** Function-key sequences for the xterm-color terminfo entry. */
    private val F_KEYS_XTERM_COLOR = arrayOf(
        "\u001b[11~", "\u001b[12~", "\u001b[13~", "\u001b[14~", "\u001b[15~",
        "\u001b[17~", "\u001b[18~", "\u001b[19~", "\u001b[20~", "\u001b[21~", "\u001b[23~", "\u001b[24~",
    )
    /** Function-key sequences for the vt100 terminfo entry; unsupported keys are empty. */
    private val F_KEYS_VT100 = arrayOf(
        "\u001bOP", "\u001bOQ", "\u001bOR", "\u001bOS", "\u001bOt",
        "\u001bOu", "\u001bOv", "\u001bOl", "\u001bOw", "\u001bOx", "", "",
    )

    /** Selects the function-key table for [terminalType], defaulting to xterm. */
    private fun fKeyTable(terminalType: String): Array<String> = when (terminalType) {
        "xterm" -> F_KEYS_XTERM
        "xterm-color" -> F_KEYS_XTERM_COLOR
        "vt100" -> F_KEYS_VT100
        "linux" -> F_KEYS_LINUX
        else -> F_KEYS_XTERM
    }

    /**
     * Builds the byte sequence for [key] under the current terminal modes.
     *
     * @param key Logical key to encode.
     * @param appCursorKeys Whether DECCKM application-cursor mode is active.
     * @param terminalType TERM value used for function-key lookup.
     * @param legacyBackspace Whether Backspace emits BS instead of DEL.
     * @param ctrl Whether Control is latched or pressed; Enter becomes LF.
     * @param alt Whether Alt is latched or pressed; prefixes ESC.
     * @return Encoded bytes in ISO-8859-1 single-byte form.
     */
    fun sequence(
        key: SpecialKey,
        appCursorKeys: Boolean,
        terminalType: String,
        legacyBackspace: Boolean,
        ctrl: Boolean = false,
        alt: Boolean = false,
    ): ByteArray {
        val base: String = when (key) {
            SpecialKey.ESC -> "\u001b"
            SpecialKey.TAB -> "\t"
            SpecialKey.ENTER -> if (ctrl) "\n" else "\r"
            SpecialKey.BACKSPACE -> if (legacyBackspace) "\b" else "\u007f"
            SpecialKey.DELETE -> "\u001b[3~"
            SpecialKey.UP -> if (appCursorKeys) "\u001bOA" else "\u001b[A"
            SpecialKey.DOWN -> if (appCursorKeys) "\u001bOB" else "\u001b[B"
            SpecialKey.RIGHT -> if (appCursorKeys) "\u001bOC" else "\u001b[C"
            SpecialKey.LEFT -> if (appCursorKeys) "\u001bOD" else "\u001b[D"
            SpecialKey.HOME -> if (appCursorKeys) "\u001bOH" else "\u001b[H"
            SpecialKey.END -> if (appCursorKeys) "\u001bOF" else "\u001b[F"
            SpecialKey.PAGE_UP -> "\u001b[5~"
            SpecialKey.PAGE_DOWN -> "\u001b[6~"
            SpecialKey.INSERT -> "\u001b[2~"
            else -> fKeyTable(terminalType).getOrElse(key.ordinal - SpecialKey.F1.ordinal) { "" }
        }
        val prefix = if (alt) "\u001b" else ""
        return (prefix + base).toByteArray(Charsets.ISO_8859_1)
    }


    /**
     * Applies Ctrl and Alt modifiers to committed text.
     *
     * Ctrl maps single ASCII letters and standard control punctuation to C0 control codes;
     * Alt prefixes ESC. Text without applicable Ctrl handling is UTF-8 encoded and optionally
     * prefixed with ESC. Returns an empty array for empty input.
     */
    fun applyModifiers(text: String, ctrl: Boolean, alt: Boolean): ByteArray {
        if (text.isEmpty()) return ByteArray(0)
        if (ctrl && text.length == 1) {
            val ch = text[0]
            val code = when {
                ch in 'a'..'z' -> ch - 'a' + 1
                ch in 'A'..'Z' -> ch - 'A' + 1
                ch == ' ' || ch == '@' -> 0
                ch == '[' -> 27
                ch == '\\' -> 28
                ch == ']' -> 29
                ch == '^' -> 30
                ch == '_' -> 31
                ch == '?' -> 127
                else -> -1
            }
            if (code >= 0) {
                val prefix = if (alt) byteArrayOf(27) else ByteArray(0)
                return prefix + byteArrayOf(code.toByte())
            }
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        return if (alt) byteArrayOf(27) + bytes else bytes
    }
}
