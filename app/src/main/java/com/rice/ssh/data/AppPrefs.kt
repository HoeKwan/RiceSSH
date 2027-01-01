package com.rice.ssh.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.rice.ssh.terminal.KeyBarKeys
import com.rice.ssh.terminal.TerminalCursorStyle
import com.rice.ssh.terminal.TerminalTheme

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "ricessh_prefs")

/**
 * Immutable snapshot of every user-configurable setting.
 *
 * Values are persisted by [AppPrefs] in a single DataStore file. The class is a plain data class so
 * it can be compared, copied, and carried across coroutine boundaries. Optional sections cover
 * appearance, terminal behaviour, SSH/Mosh options, the app lock, and WebDAV sync integration.
 *
 * @property darkTheme App theme mode: [DARK_SYSTEM], [DARK_LIGHT], or [DARK_DARK].
 * @property terminalTheme Index of the selected terminal colour palette.
 * @property terminalFont Optional custom typeface identifier; empty selects the bundled default.
 * @property terminalFontSize Terminal font size in sp.
 * @property terminalMargin Horizontal terminal padding in dp.
 * @property terminalMarginSelection Padding retained while a text selection is active.
 * @property cursorStyle Cursor shape selected by the user.
 * @property cursorBlink Whether the terminal cursor blinks.
 * @property lockCursorStyle Whether cursor shape changes requested by the remote are ignored.
 * @property keyBarRow1 Comma-separated key IDs shown on the first extra key-bar row.
 * @property keyBarRow2 Comma-separated key IDs shown on the second extra key-bar row.
 * @property keyBarHaptic Whether key-bar taps trigger haptic feedback.
 * @property keyBarHideOnTap Whether tapping the terminal toggles key-bar visibility.
 * @property volumeKeyFontSize Whether hardware volume keys adjust terminal font size.
 * @property pinchZoomFontSize Whether pinch gestures adjust terminal font size.
 * @property keepScreenOn Whether the terminal keeps the display awake while visible.
 * @property utf8 Whether terminal input/output uses UTF-8.
 * @property emulatorType Terminal TERM value advertised to the remote shell.
 * @property bellMode Terminal bell handling mode.
 * @property popupKeyboardPosition Position of the extra key bar relative to the terminal.
 * @property moshServerCommand Command used to start `mosh-server` on a remote host.
 * @property agentForwarding Whether SSH agent forwarding is requested for new sessions.
 * @property blockScreenshots Whether the app window blocks screenshots and screen recording.
 * @property disableSecureKeyboard Whether terminal input avoids the password input type that triggers secure keyboards.
 * @property pinEnabled Whether the application lock credential is configured.
 * @property pinSalt Base64 salt used to hash the PIN or pattern.
 * @property pinHash Base64 PBKDF2 hash of the lock credential.
 * @property lockTimeoutMinutes Grace period before the lock is required after backgrounding; zero locks immediately.
 * @property biometricEnabled Whether biometric unlock is offered alongside the credential.
 * @property lockCredentialType Credential kind: [CREDENTIAL_PIN] or [CREDENTIAL_PATTERN].
 * @property lockCredentialLength Number of PIN digits or pattern nodes for UI display.
 * @property syncUrl Base URL of the user-supplied WebDAV server.
 * @property syncUsername WebDAV account name.
 * @property syncPassword WebDAV account password.
 * @property syncRemoteDir Remote directory containing the encrypted sync file.
 * @property syncEnabled Whether automatic WebDAV synchronisation is enabled.
 * @property syncIncludeIdentities Whether identity secrets are included in sync payloads.
 * @property syncPassphrase Encrypted sync passphrase stored locally.
 * @property syncLastTime Timestamp of the last completed sync in epoch milliseconds.
 * @property updatePreview Whether update checks include GitHub pre-release builds.
 * @property hostSortMode Device-local host list sort mode.
 * @property disabledCommandCategories Device-local set of disabled command and script categories.
 * @property lanDiscoveryEnabled Whether local mDNS SSH host discovery is enabled on the home screen.
 * @property settingsModified Timestamp of the last local settings edit, used for last-write-wins sync.
 */
data class AppSettings(

    val darkTheme: Int = DARK_SYSTEM,

    val terminalTheme: Int = TerminalTheme.DEFAULT_ID,
    val terminalFont: String = "",
    val terminalFontSize: Int = 8,
    val terminalMargin: Int = 0,
    val terminalMarginSelection: Int = 0,
    val cursorStyle: Int = TerminalCursorStyle.BLOCK,
    val cursorBlink: Boolean = true,
    val lockCursorStyle: Boolean = false,
    val keyBarRow1: String = KeyBarKeys.DEFAULT_ROW1,
    val keyBarRow2: String = KeyBarKeys.DEFAULT_ROW2,
    val keyBarHaptic: Boolean = true,
    val keyBarHideOnTap: Boolean = true,
    val volumeKeyFontSize: Boolean = true,
    val pinchZoomFontSize: Boolean = false,
    val keepScreenOn: Boolean = false,
    val utf8: Boolean = true,
    val emulatorType: String = "linux",
    val bellMode: Int = 0,
    val popupKeyboardPosition: Int = 1,

    val moshServerCommand: String = "mosh-server new -s -l LANG=en_US.UTF-8",
    val agentForwarding: Boolean = false,

    val blockScreenshots: Boolean = false,
    val disableSecureKeyboard: Boolean = false,

    val pinEnabled: Boolean = false,
    val pinSalt: String = "",
    val pinHash: String = "",
    val lockTimeoutMinutes: Int = 0,
    val biometricEnabled: Boolean = false,
    val lockCredentialType: String = CREDENTIAL_PIN,
    val lockCredentialLength: Int = 0,

    val syncUrl: String = "",
    val syncUsername: String = "",
    val syncPassword: String = "",
    val syncRemoteDir: String = "/RiceSSH",
    val syncEnabled: Boolean = false,
    val syncIncludeIdentities: Boolean = true,
    val syncPassphrase: String = "",
    val syncLastTime: Long = 0L,
    val updatePreview: Boolean = false,
    val hostSortMode: Int = HOST_SORT_NAME,
    val disabledCommandCategories: Set<String> = emptySet(),
    val lanDiscoveryEnabled: Boolean = true,
    val settingsModified: Long = 0L,
) {
    companion object {
        /** Follow the system light/dark theme. */
        const val DARK_SYSTEM = 3
        /** Always use the light app theme. */
        const val DARK_LIGHT = 1
        /** Always use the dark app theme. */
        const val DARK_DARK = 2
        /** Lock credential is a numeric PIN. */
        const val CREDENTIAL_PIN = "pin"
        /** Lock credential is a drawn 3x3 pattern. */
        const val CREDENTIAL_PATTERN = "pattern"
        /** Sort hosts case-insensitively by display name. */
        const val HOST_SORT_NAME = 0
        /** Sort hosts by most recent successful connection. */
        const val HOST_SORT_RECENT_CONNECTED = 1
        /** Sort hosts by creation time, newest first. */
        const val HOST_SORT_RECENT_ADDED = 2
        /** Use the user-defined drag order. */
        const val HOST_SORT_CUSTOM = 3
    }
}

/**
 * Typed persistence layer for application settings.
 *
 * Reads and writes are backed by a single Jetpack DataStore instance. Every mutating operation
 * updates the `settingsModified` timestamp unless explicitly excluded, allowing WebDAV sync to
 * merge settings with last-write-wins semantics. Callers observe [settings] as a [Flow] or use
 * [current] for a one-shot snapshot.
 */
class AppPrefs(private val context: Context) {

    /** DataStore keys grouped by feature area to avoid string duplication. */
    private object Keys {
        val darkTheme = intPreferencesKey("theme:dark")
        val terminalTheme = intPreferencesKey("terminal:theme")
        val terminalFont = stringPreferencesKey("terminal:font")
        val terminalFontSize = intPreferencesKey("terminal:font_size")
        val terminalMargin = intPreferencesKey("terminal:margin")
        val terminalMarginSelection = intPreferencesKey("terminal:margin_selection")
        val cursorStyle = intPreferencesKey("terminal:cursor_style")
        val cursorBlink = booleanPreferencesKey("terminal:cursor_blink")
        val lockCursorStyle = booleanPreferencesKey("terminal:cursor_lock")
        val keyBarRow1 = stringPreferencesKey("terminal:keybar_row1")
        val keyBarRow2 = stringPreferencesKey("terminal:keybar_row2")
        val keyBarHaptic = booleanPreferencesKey("terminal:keybar_haptic")
        val keyBarHideOnTap = booleanPreferencesKey("terminal:keybar_hide_on_tap")
        val volumeKeyFontSize = booleanPreferencesKey("terminal:volume_font_size")
        val pinchZoomFontSize = booleanPreferencesKey("terminal:pinch_font_size")
        val keepScreenOn = booleanPreferencesKey("terminal:keep_screen_on")
        val utf8 = booleanPreferencesKey("terminal:utf8")
        val emulatorType = stringPreferencesKey("terminal:type")
        val bellMode = intPreferencesKey("terminal:bell_mode")
        val popupKeyboardPosition = intPreferencesKey("terminal:keyboard_position")
        val moshServerCommand = stringPreferencesKey("mosh:mosh-server")
        val agentForwarding = booleanPreferencesKey("ssh:agent")
        val blockScreenshots = booleanPreferencesKey("privacy:block_screenshots")
        val disableSecureKeyboard = booleanPreferencesKey("terminal:disable_secure_keyboard")
        val pinEnabled = booleanPreferencesKey("pinlock:enabled")
        val pinSalt = stringPreferencesKey("pinlock:salt")
        val pinHash = stringPreferencesKey("pinlock:hash")
        val lockTimeoutMinutes = intPreferencesKey("pinlock:timeout_minutes")
        val biometricEnabled = booleanPreferencesKey("pinlock:biometric")
        val lockCredentialType = stringPreferencesKey("pinlock:credential_type")
        val lockCredentialLength = intPreferencesKey("pinlock:credential_length")
        val syncUrl = stringPreferencesKey("webdav:url")
        val syncUsername = stringPreferencesKey("webdav:username")
        val syncPassword = stringPreferencesKey("webdav:password")
        val syncRemoteDir = stringPreferencesKey("webdav:dir")
        val syncEnabled = booleanPreferencesKey("webdav:enabled")
        val syncIncludeIdentities = booleanPreferencesKey("webdav:identities")
        val syncPassphrase = stringPreferencesKey("webdav:passphrase")
        val syncLastTime = longPreferencesKey("webdav:last_sync")
        val updatePreview = booleanPreferencesKey("update:preview")
        val hostSortMode = intPreferencesKey("home:host_sort_mode")
        val disabledCommandCategories = stringSetPreferencesKey("commands:disabled_categories")
        val lanDiscoveryEnabled = booleanPreferencesKey("lan_discovery:enabled")
        val quickTileConnectionId = stringPreferencesKey("tile:connection_id")
        val settingsModified = longPreferencesKey("sync:settings_modified")
    }

    /** Reactive stream of the complete decoded settings snapshot. */
    val settings: Flow<AppSettings> = context.dataStore.data.map { p -> p.toSettings() }

    /** Reactive stream of the connection selected for the Quick Settings control-center tile. */
    val quickTileConnectionId: Flow<String?> = context.dataStore.data.map { it[Keys.quickTileConnectionId] }

    /** Returns the latest settings snapshot, waiting for DataStore to emit once. */
    suspend fun current(): AppSettings = settings.first()

    /** Decodes persisted keys into [AppSettings], applying defaults for missing or invalid values. */
    private fun Preferences.toSettings() = AppSettings(
        darkTheme = this[Keys.darkTheme] ?: AppSettings.DARK_SYSTEM,
        terminalTheme = this[Keys.terminalTheme] ?: TerminalTheme.DEFAULT_ID,
        terminalFont = this[Keys.terminalFont] ?: "",
        terminalFontSize = this[Keys.terminalFontSize] ?: 8,
        terminalMargin = this[Keys.terminalMargin] ?: 0,
        terminalMarginSelection = this[Keys.terminalMarginSelection] ?: 0,
        cursorStyle = this[Keys.cursorStyle] ?: TerminalCursorStyle.BLOCK,
        cursorBlink = this[Keys.cursorBlink] ?: true,
        lockCursorStyle = this[Keys.lockCursorStyle] ?: false,
        keyBarRow1 = this[Keys.keyBarRow1] ?: KeyBarKeys.DEFAULT_ROW1,
        keyBarRow2 = this[Keys.keyBarRow2] ?: KeyBarKeys.DEFAULT_ROW2,
        keyBarHaptic = this[Keys.keyBarHaptic] ?: true,
        keyBarHideOnTap = this[Keys.keyBarHideOnTap] ?: true,
        volumeKeyFontSize = this[Keys.volumeKeyFontSize] ?: true,
        pinchZoomFontSize = this[Keys.pinchZoomFontSize] ?: false,
        keepScreenOn = this[Keys.keepScreenOn] ?: false,
        utf8 = this[Keys.utf8] ?: true,
        emulatorType = this[Keys.emulatorType] ?: "linux",
        bellMode = this[Keys.bellMode] ?: 0,
        popupKeyboardPosition = this[Keys.popupKeyboardPosition] ?: 1,
        moshServerCommand = this[Keys.moshServerCommand] ?: "mosh-server new -s -l LANG=en_US.UTF-8",
        agentForwarding = this[Keys.agentForwarding] ?: false,
        blockScreenshots = this[Keys.blockScreenshots] ?: false,
        disableSecureKeyboard = this[Keys.disableSecureKeyboard] ?: false,
        pinEnabled = this[Keys.pinEnabled] ?: false,
        pinSalt = this[Keys.pinSalt] ?: "",
        pinHash = this[Keys.pinHash] ?: "",
        lockTimeoutMinutes = this[Keys.lockTimeoutMinutes] ?: 0,
        biometricEnabled = this[Keys.biometricEnabled] ?: false,
        lockCredentialType = this[Keys.lockCredentialType]
            ?.takeIf { it == AppSettings.CREDENTIAL_PATTERN }
            ?: AppSettings.CREDENTIAL_PIN,
        lockCredentialLength = this[Keys.lockCredentialLength] ?: 0,
        syncUrl = this[Keys.syncUrl] ?: "",
        syncUsername = this[Keys.syncUsername] ?: "",
        syncPassword = this[Keys.syncPassword] ?: "",
        syncRemoteDir = this[Keys.syncRemoteDir] ?: "/RiceSSH",
        syncEnabled = this[Keys.syncEnabled] ?: false,
        syncIncludeIdentities = this[Keys.syncIncludeIdentities] ?: true,
        syncPassphrase = this[Keys.syncPassphrase] ?: "",
        syncLastTime = this[Keys.syncLastTime] ?: 0L,
        updatePreview = this[Keys.updatePreview] ?: false,
        hostSortMode = (this[Keys.hostSortMode] ?: AppSettings.HOST_SORT_NAME)
            .takeIf { it in AppSettings.HOST_SORT_NAME..AppSettings.HOST_SORT_CUSTOM }
            ?: AppSettings.HOST_SORT_NAME,
        disabledCommandCategories = this[Keys.disabledCommandCategories] ?: emptySet(),
        lanDiscoveryEnabled = this[Keys.lanDiscoveryEnabled] ?: true,
        settingsModified = this[Keys.settingsModified] ?: 0L,
    )

    /** Applies a DataStore mutation and records its modification time when [settingModified] is true. */
    private suspend fun edit(settingModified: Boolean = true, block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit { prefs ->
            block(prefs)
            if (settingModified) prefs[Keys.settingsModified] = System.currentTimeMillis()
        }
    }

    /** Persists the selected app theme mode. */
    suspend fun setDarkTheme(value: Int) = edit { it[Keys.darkTheme] = value }
    /** Persists the selected terminal colour theme index. */
    suspend fun setTerminalTheme(value: Int) = edit { it[Keys.terminalTheme] = value }
    /** Persists the custom terminal font identifier. */
    suspend fun setTerminalFont(value: String) = edit { it[Keys.terminalFont] = value }
    /** Persists the terminal font size in sp. */
    suspend fun setTerminalFontSize(value: Int) = edit { it[Keys.terminalFontSize] = value }
    /** Persists the terminal horizontal margin in dp. */
    suspend fun setTerminalMargin(value: Int) = edit { it[Keys.terminalMargin] = value }
    /** Persists the terminal cursor style. */
    suspend fun setCursorStyle(value: Int) = edit { it[Keys.cursorStyle] = value }
    /** Persists whether the terminal cursor blinks. */
    suspend fun setCursorBlink(value: Boolean) = edit { it[Keys.cursorBlink] = value }
    /** Persists whether remote cursor-shape changes are ignored. */
    suspend fun setLockCursorStyle(value: Boolean) = edit { it[Keys.lockCursorStyle] = value }
    /** Persists both extra key-bar row layouts atomically. */
    suspend fun setKeyBarRows(row1: String, row2: String) = edit {
        it[Keys.keyBarRow1] = row1
        it[Keys.keyBarRow2] = row2
    }
    /** Persists whether extra key-bar taps produce haptic feedback. */
    suspend fun setKeyBarHaptic(value: Boolean) = edit { it[Keys.keyBarHaptic] = value }
    /** Persists whether tapping the terminal toggles key-bar visibility. */
    suspend fun setKeyBarHideOnTap(value: Boolean) = edit { it[Keys.keyBarHideOnTap] = value }
    /** Persists whether volume keys resize the terminal font. */
    suspend fun setVolumeKeyFontSize(value: Boolean) = edit { it[Keys.volumeKeyFontSize] = value }
    /** Persists whether pinch gestures resize the terminal font. */
    suspend fun setPinchZoomFontSize(value: Boolean) = edit { it[Keys.pinchZoomFontSize] = value }
    /** Persists whether the terminal keeps the screen awake. */
    suspend fun setKeepScreenOn(value: Boolean) = edit { it[Keys.keepScreenOn] = value }
    /** Persists the terminal UTF-8 mode. */
    suspend fun setUtf8(value: Boolean) = edit { it[Keys.utf8] = value }
    /** Persists the advertised TERM emulation type. */
    suspend fun setEmulatorType(value: String) = edit { it[Keys.emulatorType] = value }
    /** Persists the terminal bell handling mode. */
    suspend fun setBellMode(value: Int) = edit { it[Keys.bellMode] = value }
    /** Persists the auxiliary keyboard popup position. */
    suspend fun setPopupKeyboardPosition(value: Int) = edit { it[Keys.popupKeyboardPosition] = value }
    /** Persists the remote command used to launch mosh-server. */
    suspend fun setMoshServerCommand(value: String) = edit { it[Keys.moshServerCommand] = value }
    /** Persists whether SSH agent forwarding is enabled. */
    suspend fun setAgentForwarding(value: Boolean) = edit { it[Keys.agentForwarding] = value }
    /** Persists whether screenshots and screen recording are blocked for the app window. */
    suspend fun setBlockScreenshots(enabled: Boolean) = edit(settingModified = false) { it[Keys.blockScreenshots] = enabled }
    /** Persists whether terminal input avoids the password input type that triggers secure keyboards. */
    suspend fun setDisableSecureKeyboard(enabled: Boolean) = edit(settingModified = false) { it[Keys.disableSecureKeyboard] = enabled }

    /**
     * Persists the connection displayed and toggled by the Quick Settings tile.
     *
     * This selection is device-local and therefore does not update the sync settings timestamp.
     * Passing null or a blank ID clears the selection.
     */
    suspend fun setQuickTileConnectionId(id: String?) = edit(settingModified = false) {
        if (id.isNullOrBlank()) it.remove(Keys.quickTileConnectionId) else it[Keys.quickTileConnectionId] = id
    }

    /**
     * Stores a new lock credential atomically and enables the lock.
     *
     * @param salt Base64-encoded PBKDF2 salt.
     * @param hash Base64-encoded PBKDF2 hash of the PIN or pattern.
     * @param type Credential kind, [AppSettings.CREDENTIAL_PIN] or [AppSettings.CREDENTIAL_PATTERN].
     * @param length Number of digits or pattern nodes for user-interface hints.
     */
    suspend fun setLockCredential(salt: String, hash: String, type: String, length: Int) = edit {
        it[Keys.pinEnabled] = true
        it[Keys.pinSalt] = salt
        it[Keys.pinHash] = hash
        it[Keys.lockCredentialType] = type
        it[Keys.lockCredentialLength] = length
    }

    /** Disables the app lock and clears its credential, timeout, and biometric state. */
    suspend fun disablePin() = edit {
        it[Keys.pinEnabled] = false
        it[Keys.pinSalt] = ""
        it[Keys.pinHash] = ""
        it[Keys.lockCredentialType] = AppSettings.CREDENTIAL_PIN
        it[Keys.lockCredentialLength] = 0
        it[Keys.biometricEnabled] = false
    }

    /** Persists whether biometric unlock is enabled for the app lock. */
    suspend fun setBiometricEnabled(enabled: Boolean) = edit { it[Keys.biometricEnabled] = enabled }

    /** Persists the background-lock grace period; negative values are clamped to zero. */
    suspend fun setLockTimeout(minutes: Int) = edit { it[Keys.lockTimeoutMinutes] = minutes.coerceAtLeast(0) }

    /**
     * Stores WebDAV connection settings without marking local settings as modified.
     *
     * The sync endpoint and credentials are device-local configuration rather than synced data, so
     * changing them must not trigger a settings upload or conflict with remote settings.
     */
    suspend fun setSyncConfig(
        url: String,
        username: String,
        password: String,
        remoteDir: String,
        enabled: Boolean,
        includeIdentities: Boolean,
    ) = edit(settingModified = false) {
        it[Keys.syncUrl] = url
        it[Keys.syncUsername] = username
        it[Keys.syncPassword] = password
        it[Keys.syncRemoteDir] = remoteDir
        it[Keys.syncEnabled] = enabled
        it[Keys.syncIncludeIdentities] = includeIdentities
    }

    /** Stores the locally encrypted sync passphrase without updating sync metadata. */
    suspend fun setSyncPassphrase(encrypted: String) = edit(settingModified = false) { it[Keys.syncPassphrase] = encrypted }
    /** Records the completion timestamp of the last successful sync. */
    suspend fun setSyncTime(time: Long) = edit(settingModified = false) { it[Keys.syncLastTime] = time }

    /** Persists whether update checks include pre-release GitHub releases. */
    suspend fun setUpdatePreview(enabled: Boolean) = edit(settingModified = false) { it[Keys.updatePreview] = enabled }

    /**
     * Persists the device-local host list sort mode without marking synced settings as changed.
     *
     * @param mode One of the `HOST_SORT_*` constants on [AppSettings].
     */
    suspend fun setHostSortMode(mode: Int) = edit(settingModified = false) {
        it[Keys.hostSortMode] = mode.coerceIn(AppSettings.HOST_SORT_NAME, AppSettings.HOST_SORT_CUSTOM)
    }

    /**
     * Persists whether local mDNS SSH discovery is enabled.
     *
     * Discovery controls only the current device's home screen and is therefore device-local
     * state that does not mark synced settings as modified.
     */
    suspend fun setLanDiscoveryEnabled(enabled: Boolean) = edit(settingModified = false) {
        it[Keys.lanDiscoveryEnabled] = enabled
    }

    /**
     * Persists whether a command and script category is enabled.
     *
     * Category visibility is device-local UI state and therefore does not mark synced settings
     * as modified. Built-in and custom items in a disabled category are hidden from the terminal
     * menu and library list while retaining their stored data.
     *
     * @param categoryId Stable category identifier.
     * @param enabled True to enable the category, false to disable it.
     */
    suspend fun setCommandCategoryEnabled(categoryId: String, enabled: Boolean) = edit(settingModified = false) {
        val current = it[Keys.disabledCommandCategories] ?: emptySet()
        it[Keys.disabledCommandCategories] = if (enabled) current - categoryId else current + categoryId
    }


    /**
     * Applies synced terminal and appearance settings when the remote snapshot is newer.
     *
     * Unknown keys and malformed values are ignored so forward-compatible payloads remain safe.
     * The incoming modification timestamp becomes the new local baseline on success.
     *
     * @param values Serialized setting name/value pairs from the sync payload.
     * @param modified Remote modification timestamp in epoch milliseconds.
     */
    suspend fun applySyncedSettings(values: Map<String, String>, modified: Long) {
        if (modified <= current().settingsModified) return
        context.dataStore.edit { prefs ->
            values["dark"]?.toIntOrNull()?.let { prefs[Keys.darkTheme] = it }
            values["terminalTheme"]?.toIntOrNull()?.let { prefs[Keys.terminalTheme] = it }
            values["terminalFont"]?.let { prefs[Keys.terminalFont] = it }
            values["terminalFontSize"]?.toIntOrNull()?.let { prefs[Keys.terminalFontSize] = it }
            values["terminalMargin"]?.toIntOrNull()?.let { prefs[Keys.terminalMargin] = it }
            values["marginSelection"]?.toIntOrNull()?.let { prefs[Keys.terminalMarginSelection] = it }
            values["cursorStyle"]?.toIntOrNull()?.let { prefs[Keys.cursorStyle] = it }
            values["cursorBlink"]?.toBooleanStrictOrNull()?.let { prefs[Keys.cursorBlink] = it }
            values["lockCursorStyle"]?.toBooleanStrictOrNull()?.let { prefs[Keys.lockCursorStyle] = it }
            values["keyBarRow1"]?.let { prefs[Keys.keyBarRow1] = it }
            values["keyBarRow2"]?.let { prefs[Keys.keyBarRow2] = it }
            values["keyBarHaptic"]?.toBooleanStrictOrNull()?.let { prefs[Keys.keyBarHaptic] = it }
            values["keyBarHideOnTap"]?.toBooleanStrictOrNull()?.let { prefs[Keys.keyBarHideOnTap] = it }
            values["volumeKeyFontSize"]?.toBooleanStrictOrNull()?.let { prefs[Keys.volumeKeyFontSize] = it }
            values["pinchZoomFontSize"]?.toBooleanStrictOrNull()?.let { prefs[Keys.pinchZoomFontSize] = it }
            values["keepScreenOn"]?.toBooleanStrictOrNull()?.let { prefs[Keys.keepScreenOn] = it }
            values["utf8"]?.toBooleanStrictOrNull()?.let { prefs[Keys.utf8] = it }
            values["emulatorType"]?.let { prefs[Keys.emulatorType] = it }
            values["bellMode"]?.toIntOrNull()?.let { prefs[Keys.bellMode] = it }
            values["keyboardPosition"]?.toIntOrNull()?.let { prefs[Keys.popupKeyboardPosition] = it }
            values["moshCommand"]?.let { prefs[Keys.moshServerCommand] = it }
            values["agentForwarding"]?.toBooleanStrictOrNull()?.let { prefs[Keys.agentForwarding] = it }
            prefs[Keys.settingsModified] = modified
        }
    }
}
