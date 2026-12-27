package com.rice.ssh.terminal

/**
 * Packing and accessors for terminal colours stored in cell arrays.
 *
 * Colour integers use the top two bits as a tag: `10` marks an RGB colour, `00` marks a
 * palette index, and `10...0` in the highest bit (`Int.MIN_VALUE`) marks the default colour.
 */
object TermColor {
    /** Sentinel value representing the theme default colour. */
    const val DEFAULT: Int = Int.MIN_VALUE
    /** Top-bit tag identifying an RGB-packed colour. */
    private const val RGB_FLAG: Int = 0x40000000

    /** Packs 8-bit red, green, and blue components into a tagged colour. */
    fun rgb(r: Int, g: Int, b: Int): Int =
        RGB_FLAG or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    /** Returns true when [color] is an RGB-packed value. */
    fun isRgb(color: Int): Boolean = (color and 0xC0000000.toInt()) == RGB_FLAG

    /** Returns true when [color] is a palette index. */
    fun isPalette(color: Int): Boolean = (color and 0xC0000000.toInt()) == 0

    /** Returns true when [color] is the default-colour sentinel. */
    fun isDefault(color: Int): Boolean = (color and 0xC0000000.toInt()) == DEFAULT

    /** Extracts the red channel from a packed RGB colour. */
    fun red(color: Int): Int = (color shr 16) and 0xFF
    /** Extracts the green channel from a packed RGB colour. */
    fun green(color: Int): Int = (color shr 8) and 0xFF
    /** Extracts the blue channel from a packed RGB colour. */
    fun blue(color: Int): Int = color and 0xFF
}

/** Bit flags storing per-cell text attributes. */
object TermFlags {
    /** Bold intensity attribute. */
    const val BOLD = 1
    /** Dim/faint intensity attribute. */
    const val DIM = 2
    /** Italic attribute. */
    const val ITALIC = 4
    /** Underline attribute. */
    const val UNDERLINE = 8
    /** Blink attribute. */
    const val BLINK = 16
    /** Reverse-video attribute. */
    const val INVERSE = 32
    /** Hidden text attribute. */
    const val HIDDEN = 64
    /** Strikethrough attribute. */
    const val STRIKE = 128
}

/**
 * One terminal row of fixed-width cells with characters, colours, flags, and wrap state.
 *
 * `chars` stores Unicode code points; `0` marks the trailing half of a wide character. `fg`
 * and `bg` store packed [TermColor] values and `flags` holds [TermFlags] bits.
 */
class TerminalLine(cols: Int) {
    /** Code point for each cell; zero marks a wide-character continuation cell. */
    var chars: IntArray = IntArray(cols) { ' '.code }
    /** Packed foreground colour per cell. */
    var fg: IntArray = IntArray(cols) { TermColor.DEFAULT }
    /** Packed background colour per cell. */
    var bg: IntArray = IntArray(cols) { TermColor.DEFAULT }
    /** Text attribute flags per cell. */
    var flags: IntArray = IntArray(cols)
    /** True when this row continues onto the next physical row without a line break. */
    var wrapped: Boolean = false

    /** Number of cells in the row. */
    val length: Int get() = chars.size

    /** Replaces all cells with blanks in [eraseBg] and clears wrap state. */
    fun reset(cols: Int, eraseBg: Int = TermColor.DEFAULT) {
        chars = IntArray(cols) { ' '.code }
        fg = IntArray(cols) { TermColor.DEFAULT }
        bg = IntArray(cols) { eraseBg }
        flags = IntArray(cols)
        wrapped = false
    }

    /** Copies all arrays and wrap state from [other] by value. */
    fun copyFrom(other: TerminalLine) {
        chars = other.chars.copyOf()
        fg = other.fg.copyOf()
        bg = other.bg.copyOf()
        flags = other.flags.copyOf()
        wrapped = other.wrapped
    }

    /** Returns an independent deep copy of this row. */
    fun duplicate(): TerminalLine = TerminalLine(chars.size).also { it.copyFrom(this) }

    /** Grows or shrinks the row to [newCols], padding new cells with blanks or truncating trailing cells. */
    fun resize(newCols: Int) {
        val old = chars.size
        if (newCols == old) return
        fun resizedInt(src: IntArray, fill: Int): IntArray {
            val out = IntArray(newCols) { i -> if (i < old) src[i] else fill }
            return out
        }
        chars = resizedInt(chars, ' '.code)
        fg = resizedInt(fg, TermColor.DEFAULT)
        bg = resizedInt(bg, TermColor.DEFAULT)
        flags = resizedInt(flags, 0)
    }

    /** Unicode width and combining-character helpers. */
    companion object {
        /**
         * Returns true for code points rendered as double-width East Asian or emoji characters.
         *
         * Covers CJK, Hangul, fullwidth forms, common emoji blocks, and supplementary plane symbols.
         */
        fun isWideBmp(cp: Int): Boolean {
            return (cp in 0x1100..0x115F) ||
                (cp in 0x2E80..0x303E) ||
                (cp in 0x3041..0x33FF) ||
                (cp in 0x3400..0x4DBF) ||
                (cp in 0x4E00..0x9FFF) ||
                (cp in 0xA000..0xA4CF) ||
                (cp in 0xAC00..0xD7A3) ||
                (cp in 0xF900..0xFAFF) ||
                (cp in 0xFE30..0xFE4F) ||
                (cp in 0xFF00..0xFF60) ||
                (cp in 0xFFE0..0xFFE6) ||
                (cp in 0x1F300..0x1F64F) ||
                (cp in 0x1F900..0x1F9FF) ||
                (cp in 0x20000..0x3FFFD)
        }

        /** Returns true for combining marks and variation selectors that occupy no separate cell. */
        fun isCombining(cp: Int): Boolean {
            return (cp in 0x0300..0x036F) || (cp in 0x1AB0..0x1AFF) || (cp in 0x1DC0..0x1DFF) ||
                (cp in 0x20D0..0x20FF) || (cp in 0xFE20..0xFE2F) || (cp in 0x200B..0x200F) ||
                (cp in 0xFE00..0xFE0F) || (cp in 0xE0100..0xE01EF)
        }
    }
}
