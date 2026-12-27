package com.rice.ssh.terminal

/**
 * Resolved colour palette for one light or dark appearance.
 *
 * @property foreground Default text colour as ARGB.
 * @property background Default background colour as ARGB.
 * @property cursor Cursor colour as ARGB.
 * @property ansi Sixteen ANSI palette colours as ARGB.
 * @property isDark Whether this palette is intended for a dark background.
 */
data class TerminalThemePalette(
    val foreground: Int,
    val background: Int,
    val cursor: Int,

    val ansi: IntArray,
    val isDark: Boolean,
)

/**
 * Terminal colour scheme, optionally with a separate light palette.
 *
 * @property id Stable numeric ID persisted in settings.
 * @property name Display name.
 * @property foreground Default foreground colour.
 * @property background Default background colour.
 * @property cursor Cursor colour.
 * @property ansi Sixteen base ANSI colours.
 * @property isDark Whether the active palette is dark.
 * @property lightPalette Light-mode palette for adaptive themes, or null for fixed themes.
 */
data class TerminalTheme(
    val id: Int,
    val name: String,
    val foreground: Int,
    val background: Int,
    val cursor: Int,

    val ansi: IntArray,
    val isDark: Boolean,

    val lightPalette: TerminalThemePalette? = null,
) {
    /** True when this theme switches palettes with the application dark-mode state. */
    val isAdaptive: Boolean get() = lightPalette != null


    /**
     * Returns the concrete palette for the current application dark-mode state.
     *
     * Adaptive themes return their dark fields in dark mode and rebuild a fixed theme from
     * [lightPalette] in light mode. Fixed themes return themselves unchanged.
     */
    fun resolve(appDark: Boolean): TerminalTheme {
        if (lightPalette == null) return this
        if (appDark) return copy(lightPalette = null)
        val light = lightPalette
        return TerminalTheme(
            id = id,
            name = name,
            foreground = light.foreground,
            background = light.background,
            cursor = light.cursor,
            ansi = light.ansi,
            isDark = light.isDark,
        )
    }

    /**
     * Resolves an ANSI 256-colour index to opaque ARGB.
     *
     * Indices 0-15 use the theme palette, 16-231 use the xterm 6x6x6 colour cube, and 232-255
     * use the grayscale ramp. Indices outside those ranges fall back to the foreground colour.
     */
    fun paletteColor(index: Int): Int {
        if (index in 0..15) return ansi[index]
        if (index in 16..231) {
            val v = index - 16
            val r = v / 36
            val g = (v % 36) / 6
            val b = v % 6
            fun comp(c: Int): Int = if (c == 0) 0 else 55 + c * 40
            return 0xFF000000.toInt() or (comp(r) shl 16) or (comp(g) shl 8) or comp(b)
        }
        if (index in 232..255) {
            val gray = 8 + (index - 232) * 10
            return 0xFF000000.toInt() or (gray shl 16) or (gray shl 8) or gray
        }
        return foreground
    }


    /** Resolves a packed [TermColor] value against [defaultColor] and the ANSI palette. */
    fun resolve(color: Int, defaultColor: Int): Int = when {
        TermColor.isDefault(color) -> defaultColor
        TermColor.isRgb(color) -> 0xFF000000.toInt() or (color and 0x00FFFFFF)
        else -> paletteColor(color and 0xFF)
    }

    /** Built-in themes, font assets, and lookup helpers. */
    companion object {
        /** Converts a 24-bit RGB literal into an opaque ARGB integer. */
        private fun c(hex: Long): Int = (0xFF000000L or (hex and 0xFFFFFF)).toInt()

        /** Converts sixteen 24-bit RGB literals into an opaque ARGB palette. */
        private fun palette(vararg hex: Long): IntArray = IntArray(16) { c(hex[it]) }


        /** ID of the default adaptive theme. */
        const val DEFAULT_ID = 9

        /** All built-in terminal themes, including the adaptive Default theme first. */
        val THEMES: List<TerminalTheme> = listOf(
            TerminalTheme(
                id = DEFAULT_ID, name = "Default",
                foreground = c(0xE4E1E9), background = c(0x121318), cursor = c(0xBAC3FF), isDark = true,
                ansi = palette(
                    0x33343A, 0xFFB4AB, 0x9BD8A9, 0xF4CF8B, 0xBAC3FF, 0xD7B8FF, 0x92D5E6, 0xC7C5D0,
                    0x777680, 0xFFDAD6, 0xB5E8C0, 0xFFE3A9, 0xDFE1FF, 0xEBD5FF, 0xBFEAF4, 0xFAF8FF,
                ),
                lightPalette = TerminalThemePalette(
                    foreground = c(0x1B1B21), background = c(0xFAF8FF), cursor = c(0x4655C4), isDark = false,
                    ansi = palette(
                        0x3A3A44, 0xBA1A1A, 0x2E7D4F, 0x8A5A00, 0x4655C4, 0x7A4FC9, 0x006B75, 0x5C5C66,
                        0x777680, 0xDA3434, 0x3E9962, 0xA66A00, 0x6070E0, 0x9366DE, 0x008694, 0x1B1B21,
                    ),
                ),
            ),
            TerminalTheme(
                id = 0, name = "Dark",
                foreground = c(0xEBEBEB), background = c(0x101010), cursor = c(0xEBEBEB), isDark = true,
                ansi = palette(
                    0x1C1C1C, 0xD6413B, 0x5FB865, 0xD2B24C, 0x4E8FD9, 0xA66BD4, 0x49B7B0, 0xC8C8C8,
                    0x666666, 0xFF6B68, 0x7BE07E, 0xF2D65C, 0x6BA6F0, 0xC48BF0, 0x66D9D2, 0xFFFFFF,
                ),
            ),
            TerminalTheme(
                id = 1, name = "Light",
                foreground = c(0x1F1F1F), background = c(0xFAFAFA), cursor = c(0x1F1F1F), isDark = false,
                ansi = palette(
                    0x202020, 0xC62828, 0x2E7D32, 0xB26A00, 0x1565C0, 0x6A1B9A, 0x00838F, 0x9E9E9E,
                    0x5F5F5F, 0xE53935, 0x43A047, 0xFB8C00, 0x1E88E5, 0x8E24AA, 0x00ACC1, 0x616161,
                ),
            ),
            TerminalTheme(
                id = 2, name = "Solarized Dark",
                foreground = c(0xEEE8D5), background = c(0x073642), cursor = c(0x93A1A1), isDark = true,
                ansi = palette(
                    0x073642, 0xDC322F, 0x859900, 0xB58900, 0x268BD2, 0xD33682, 0x2AA198, 0xEEE8D5,
                    0x002B36, 0xCB4B16, 0x586E75, 0x657B83, 0x839496, 0x6C71C4, 0x93A1A1, 0xFDF6E3,
                ),
            ),
            TerminalTheme(
                id = 3, name = "Solarized Light",
                foreground = c(0x657B83), background = c(0xFDF6E3), cursor = c(0x586E75), isDark = false,
                ansi = palette(
                    0x073642, 0xDC322F, 0x859900, 0xB58900, 0x268BD2, 0xD33682, 0x2AA198, 0xEEE8D5,
                    0x002B36, 0xCB4B16, 0x586E75, 0x657B83, 0x839496, 0x6C71C4, 0x93A1A1, 0xFDF6E3,
                ),
            ),
            TerminalTheme(
                id = 4, name = "80's Hacker",
                foreground = c(0x33FF33), background = c(0x000000), cursor = c(0x33FF33), isDark = true,
                ansi = palette(
                    0x000000, 0x22AA22, 0x33FF33, 0x88FF88, 0x00AA55, 0x22CC88, 0x00FFAA, 0xAAFFAA,
                    0x225522, 0x44FF44, 0x66FF66, 0xAAFFAA, 0x22FF88, 0x55FFBB, 0x88FFDD, 0xFFFFFF,
                ),
            ),
            TerminalTheme(
                id = 5, name = "Monokai",
                foreground = c(0xF8F8F2), background = c(0x272822), cursor = c(0xF8F8F0), isDark = true,
                ansi = palette(
                    0x272822, 0xF92672, 0xA6E22E, 0xF4BF75, 0x66D9EF, 0xAE81FF, 0xA1EFE4, 0xF8F8F2,
                    0x75715E, 0xF92672, 0xA6E22E, 0xF4BF75, 0x66D9EF, 0xAE81FF, 0xA1EFE4, 0xF9F8F5,
                ),
            ),
            TerminalTheme(
                id = 6, name = "Tiger Orange",
                foreground = c(0xF5E6D3), background = c(0x1A0F00), cursor = c(0xFF8C00), isDark = true,
                ansi = palette(
                    0x2A1800, 0xE05A1E, 0xE8A33D, 0xFFC857, 0xC97B2B, 0xD96A9B, 0xE0A030, 0xF5E6D3,
                    0x7A4A1A, 0xFF7A2F, 0xFFB84D, 0xFFD97A, 0xE89A4B, 0xF08BB8, 0xFFC070, 0xFFFFFF,
                ),
            ),
            TerminalTheme(
                id = 7, name = "Tiger Black",
                foreground = c(0xFFB347), background = c(0x000000), cursor = c(0xFF8C00), isDark = true,
                ansi = palette(
                    0x111111, 0xD45500, 0xC98A2B, 0xFFB347, 0x8C5A16, 0xB5651D, 0xE0952B, 0xFFD9A0,
                    0x3A2A14, 0xFF7A00, 0xFFC35A, 0xFFD98A, 0xC97B2B, 0xD27D3A, 0xFFB347, 0xFFFFFF,
                ),
            ),
            TerminalTheme(
                id = 8, name = "Bifrost",
                foreground = c(0xE6ECFF), background = c(0x0B1026), cursor = c(0x7DF9FF), isDark = true,
                ansi = palette(
                    0x1A2238, 0xFF5C8A, 0x5CE6A6, 0xFFE066, 0x5CA9FF, 0xB48CFF, 0x5CE6E6, 0xD9E2FF,
                    0x4A5680, 0xFF8FB0, 0x8CF5C6, 0xFFF0A0, 0x8CC4FF, 0xD0B3FF, 0x8CF5F5, 0xFFFFFF,
                ),
            ),
        )

        /** Looks up a theme by ID, falling back to the first built-in theme. */
        fun byId(id: Int): TerminalTheme = THEMES.firstOrNull { it.id == id } ?: THEMES[0]

        /** Selectable bundled monospace font display names and asset paths. */
        val FONT_FILES: List<Pair<String, String>> = listOf(
            "Cascadia Code Mono" to "fonts/CascadiaCodeMono.otf",
            "Sauce Code Pro" to "fonts/SauceCodePro.ttf",
            "Roboto Mono" to "fonts/RobotoMono.ttf",
            "JetBrains Mono" to "fonts/JetBrainsMono.ttf",
            "Fira Code" to "fonts/FiraCode.ttf",
            "Open Dyslexic" to "fonts/OpenDyslexic.otf",
            "Inconsolata" to "fonts/Inconsolata.otf",
            "Droid Sans Mono" to "fonts/DroidSansMono.otf",
        )
    }
}
