package com.rice.ssh.terminal

/** How a key-bar button translates a tap into terminal input. */
enum class KeyBarKeyType {
    BYTES,
    SPECIAL,
    CTRL,
    ALT,
}

/**
 * Descriptor of one configurable extra-key button.
 *
 * @property id Stable identifier persisted in settings.
 * @property label Text shown on the button.
 * @property type Translation behaviour when pressed.
 * @property special Special key sent for [KeyBarKeyType.SPECIAL].
 * @property bytes Literal UTF-8 text sent for [KeyBarKeyType.BYTES].
 */
data class KeyBarKey(
    val id: String,
    val label: String,
    val type: KeyBarKeyType,
    val special: SpecialKey? = null,
    val bytes: String = "",
)

/** Catalogue, defaults, and serialization helpers for terminal extra keys. */
object KeyBarKeys {
    /** Maximum number of keys displayed in one key-bar row. */
    const val MAX_KEYS_PER_ROW = 10


    /** Default key IDs for the first key-bar row. */
    const val DEFAULT_ROW1 = "esc,dash,slash,pipe,home,up,end,pgup"
    /** Default key IDs for the second key-bar row. */
    const val DEFAULT_ROW2 = "tab,ctrl,alt,colon,left,down,right,pgdn"

    /** All keys selectable in the key-bar editor, in display order. */
    val ALL: List<KeyBarKey> = listOf(

        KeyBarKey("esc", "ESC", KeyBarKeyType.SPECIAL, SpecialKey.ESC),
        KeyBarKey("tab", "TAB", KeyBarKeyType.SPECIAL, SpecialKey.TAB),
        KeyBarKey("ctrl", "CTRL", KeyBarKeyType.CTRL),
        KeyBarKey("alt", "ALT", KeyBarKeyType.ALT),

        KeyBarKey("home", "HOME", KeyBarKeyType.SPECIAL, SpecialKey.HOME),
        KeyBarKey("end", "END", KeyBarKeyType.SPECIAL, SpecialKey.END),
        KeyBarKey("pgup", "PGUP", KeyBarKeyType.SPECIAL, SpecialKey.PAGE_UP),
        KeyBarKey("pgdn", "PGDN", KeyBarKeyType.SPECIAL, SpecialKey.PAGE_DOWN),
        KeyBarKey("up", "↑", KeyBarKeyType.SPECIAL, SpecialKey.UP),
        KeyBarKey("down", "↓", KeyBarKeyType.SPECIAL, SpecialKey.DOWN),
        KeyBarKey("left", "←", KeyBarKeyType.SPECIAL, SpecialKey.LEFT),
        KeyBarKey("right", "→", KeyBarKeyType.SPECIAL, SpecialKey.RIGHT),

        KeyBarKey("slash", "/", KeyBarKeyType.BYTES, bytes = "/"),
        KeyBarKey("pipe", "|", KeyBarKeyType.BYTES, bytes = "|"),
        KeyBarKey("dash", "-", KeyBarKeyType.BYTES, bytes = "-"),
        KeyBarKey("underscore", "_", KeyBarKeyType.BYTES, bytes = "_"),
        KeyBarKey("tilde", "~", KeyBarKeyType.BYTES, bytes = "~"),
        KeyBarKey("colon", ":", KeyBarKeyType.BYTES, bytes = ":"),

        KeyBarKey("f1", "F1", KeyBarKeyType.SPECIAL, SpecialKey.F1),
        KeyBarKey("f2", "F2", KeyBarKeyType.SPECIAL, SpecialKey.F2),
        KeyBarKey("f3", "F3", KeyBarKeyType.SPECIAL, SpecialKey.F3),
        KeyBarKey("f4", "F4", KeyBarKeyType.SPECIAL, SpecialKey.F4),
        KeyBarKey("f5", "F5", KeyBarKeyType.SPECIAL, SpecialKey.F5),
        KeyBarKey("f6", "F6", KeyBarKeyType.SPECIAL, SpecialKey.F6),
        KeyBarKey("f7", "F7", KeyBarKeyType.SPECIAL, SpecialKey.F7),
        KeyBarKey("f8", "F8", KeyBarKeyType.SPECIAL, SpecialKey.F8),
        KeyBarKey("f9", "F9", KeyBarKeyType.SPECIAL, SpecialKey.F9),
        KeyBarKey("f10", "F10", KeyBarKeyType.SPECIAL, SpecialKey.F10),
        KeyBarKey("f11", "F11", KeyBarKeyType.SPECIAL, SpecialKey.F11),
        KeyBarKey("f12", "F12", KeyBarKeyType.SPECIAL, SpecialKey.F12),
    )

    /** Lookup index from key ID to descriptor. */
    private val index: Map<String, KeyBarKey> = ALL.associateBy { it.id }

    /** Returns the key descriptor for [id], or null when unknown. */
    fun byId(id: String): KeyBarKey? = index[id]

    /** Parses a comma-separated ID list, dropping unknown IDs and duplicates while preserving order. */
    fun parse(csv: String): List<KeyBarKey> =
        csv.split(',').mapNotNull { byId(it.trim()) }.distinctBy { it.id }

    /** Serializes key descriptors as a comma-separated ID list. */
    fun encode(keys: List<KeyBarKey>): String = keys.joinToString(",") { it.id }
}
