package com.rice.ssh.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.R
import android.text.format.Formatter
import com.rice.ssh.data.AppSettings
import com.rice.ssh.data.update.UpdateCheckResult
import com.rice.ssh.data.update.UpdateException
import com.rice.ssh.data.update.UpdateInstaller
import com.rice.ssh.data.update.UpdateRelease
import com.rice.ssh.terminal.TerminalTheme
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceDialog
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.ToastEffect
import com.rice.ssh.ui.common.TonalIcon
import com.rice.ssh.ui.common.containerViewModel
import com.rice.ssh.ui.security.LockSetupDialog
import com.rice.ssh.ui.security.PIN_MIN_LENGTH
import com.rice.ssh.ui.security.PATTERN_MIN_LENGTH
import com.rice.ssh.ui.security.biometricErrorMessage
import com.rice.ssh.ui.security.rememberBiometricAvailability
import com.rice.ssh.ui.security.rememberBiometricPrompter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Observable state of the in-app GitHub update flow.
 *
 * @property checking Whether a release lookup is currently running.
 * @property release Release shown in the update dialog, or null when no dialog is visible.
 * @property downloading Whether [release] is currently being downloaded.
 * @property downloadedBytes Bytes received for the active download.
 * @property totalBytes Expected total bytes, or zero when the server did not report a length.
 */
data class UpdateUiState(
    val checking: Boolean = false,
    val release: UpdateRelease? = null,
    val downloading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
)

/**
 * State holder for application settings.
 *
 * Exposes persisted preferences, runs modifier updates in [viewModelScope], validates and
 * stores the security-lock credential, toggles biometrics, configures the background lock
 * timeout, and reports user-visible results through [message] for toast display.
 */
class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    /** Observable application preferences. */
    val settings = container.prefs.settings
    /** Transient toast message consumed by the screen. */
    var message by mutableStateOf<String?>(null)
    /** Installed application version name used for update checks and the About row. */
    val currentVersion = container.updateManager.currentVersion()
    /** Installed version formatted for the About section. */
    val versionLabel = "$currentVersion (RiceSSH)"
    /** Current state of the update check and download flow. */
    var updateState by mutableStateOf(UpdateUiState())
        private set
    /** Staged APK from the most recent successful download, waiting for installation. */
    private var downloadedApk: File? = null
    /** Whether the app is waiting for the user to grant unknown-sources installation access. */
    private var awaitingInstallPermission = false

    /** Launches a preference update on the ViewModel scope. */
    fun update(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    /**
     * Validates minimum length, hashes, and stores a new PIN or pattern credential.
     *
     * @return A localized validation error, or null when the credential was accepted.
     */
    fun setLockCredential(credential: String, type: String): String? {
        val isPattern = type == AppSettings.CREDENTIAL_PATTERN
        if (isPattern) {
            val points = credential.split(",").count { it.isNotBlank() }
            if (points < PATTERN_MIN_LENGTH) return container.context.getString(R.string.lock_pattern_min_setup, PATTERN_MIN_LENGTH)
        } else if (credential.length < PIN_MIN_LENGTH) {
            return container.context.getString(R.string.lock_pin_min, PIN_MIN_LENGTH)
        }
        val salt = container.crypto.newSalt()
        val hash = container.crypto.hashPin(credential, salt)
        viewModelScope.launch {
            container.prefs.setLockCredential(salt, hash, type, credential.length)
            message = container.context.getString(if (isPattern) R.string.settings_lock_enabled_pattern else R.string.settings_lock_enabled_pin)
        }
        return null
    }

    /** Disables the security lock without requiring credential verification and reports a toast. */
    fun disableLock() = update {
        container.prefs.disablePin()
        message = container.context.getString(R.string.settings_lock_disabled)
    }

    /** Persists the biometric-unlock preference and reports the resulting state. */
    fun setBiometricEnabled(enabled: Boolean) = update {
        container.prefs.setBiometricEnabled(enabled)
        message = container.context.getString(if (enabled) R.string.settings_biometric_enabled else R.string.settings_biometric_disabled)
    }

    /** Persists the background lock timeout in minutes; zero locks immediately. */
    fun setLockTimeout(minutes: Int) = update {
        container.prefs.setLockTimeout(minutes)
    }

    /** Publishes a transient toast message. */
    fun showMessage(text: String?) {
        message = text
    }

    /** Persists the app dark-theme mode (system, light, dark). */
    fun setDarkTheme(v: Int) = update { container.prefs.setDarkTheme(v) }
    /** Persists whether update checks include pre-release GitHub builds. */
    fun setUpdatePreview(enabled: Boolean) = update { container.prefs.setUpdatePreview(enabled) }
    /** Persists whether screenshots and screen recording are blocked. */
    fun setBlockScreenshots(enabled: Boolean) = update { container.prefs.setBlockScreenshots(enabled) }
    /** Persists whether terminal input avoids the password input type that triggers secure keyboards. */
    fun setDisableSecureKeyboard(enabled: Boolean) = update { container.prefs.setDisableSecureKeyboard(enabled) }

    /**
     * Queries GitHub Releases for a newer build and either shows the update dialog or a toast.
     *
     * The saved preview preference is read inside the coroutine so the latest toggle state is used.
     * A visible dialog is populated only when a newer release with an APK asset is found.
     */
    fun checkForUpdate() {
        val state = updateState
        if (state.checking || state.downloading) return
        updateState = state.copy(checking = true)
        viewModelScope.launch {
            try {
                val previewEnabled = container.prefs.current().updatePreview
                when (val result = container.updateManager.checkForUpdate(previewEnabled, currentVersion)) {
                    UpdateCheckResult.UpToDate -> {
                        updateState = updateState.copy(checking = false)
                        message = container.context.getString(R.string.update_latest)
                    }
                    is UpdateCheckResult.Available -> {
                        updateState = updateState.copy(checking = false, release = result.release)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: UpdateException) {
                updateState = updateState.copy(checking = false)
                message = e.message ?: container.context.getString(R.string.update_check_failed)
            } catch (_: Exception) {
                updateState = updateState.copy(checking = false)
                message = container.context.getString(R.string.update_check_failed)
            }
        }
    }

    /** Hides the update dialog when no download is in progress. */
    fun dismissUpdateDialog() {
        if (!updateState.downloading) {
            updateState = updateState.copy(release = null)
        }
    }

    /**
     * Downloads the release shown in the update dialog and launches installation on completion.
     *
     * Download progress is mirrored into [updateState] on the main dispatcher at a throttled rate.
     * When the APK is ready, installation either starts immediately or opens the system
     * unknown-sources setting screen; [onResume] retries installation once the user returns with
     * permission granted.
     */
    fun downloadUpdate() {
        val release = updateState.release ?: return
        if (updateState.downloading) return
        updateState = updateState.copy(
            downloading = true,
            downloadedBytes = 0L,
            totalBytes = release.apkSize,
        )
        viewModelScope.launch {
            try {
                val file = container.updateManager.downloadApk(release) { downloaded, total ->
                    withContext(Dispatchers.Main.immediate) {
                        updateState = updateState.copy(
                            downloadedBytes = downloaded,
                            totalBytes = if (total > 0L) total else updateState.totalBytes,
                        )
                    }
                }
                downloadedApk = file
                updateState = updateState.copy(
                    downloading = false,
                    release = null,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                )
                installDownloadedApk()
            } catch (e: CancellationException) {
                throw e
            } catch (e: UpdateException) {
                updateState = updateState.copy(
                    downloading = false,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                )
                message = e.message ?: container.context.getString(R.string.update_download_failed)
            } catch (_: Exception) {
                updateState = updateState.copy(
                    downloading = false,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                )
                message = container.context.getString(R.string.update_download_failed)
            }
        }
    }

    /**
     * Retries installation after returning from the unknown-sources permission screen.
     *
     * Called from the composable's `ON_RESUME` observer and does nothing unless the updater is
     * actually waiting for installation permission.
     */
    fun onResume() {
        if (awaitingInstallPermission && UpdateInstaller.canRequestPackageInstalls(container.context)) {
            awaitingInstallPermission = false
            installDownloadedApk()
        }
    }

    /** Starts the package installer directly or opens the permission screen first when required. */
    private fun installDownloadedApk() {
        val apk = downloadedApk ?: return
        val context = container.context
        if (!UpdateInstaller.canRequestPackageInstalls(context)) {
            awaitingInstallPermission = true
            if (!UpdateInstaller.openInstallPermissionSettings(context)) {
                awaitingInstallPermission = false
                message = context.getString(R.string.update_install_permission_failed)
            }
            return
        }
        if (!UpdateInstaller.install(context, apk)) {
            message = context.getString(R.string.update_install_failed)
        }
    }

    /** Persists the selected terminal theme ID. */
    fun setTerminalTheme(v: Int) = update { container.prefs.setTerminalTheme(v) }
    /** Persists the selected terminal font asset path. */
    fun setTerminalFont(v: String) = update { container.prefs.setTerminalFont(v) }
    /** Persists the terminal font size in sp. */
    fun setTerminalFontSize(v: Int) = update { container.prefs.setTerminalFontSize(v) }
    /** Persists the terminal content margin in dp. */
    fun setTerminalMargin(v: Int) = update { container.prefs.setTerminalMargin(v) }
    /** Persists the terminal UTF-8 decoding preference. */
    fun setUtf8(v: Boolean) = update { container.prefs.setUtf8(v) }
    /** Persists whether the terminal keeps the screen awake. */
    fun setKeepScreenOn(v: Boolean) = update { container.prefs.setKeepScreenOn(v) }
    /** Persists the terminal type sent to remote sessions. */
    fun setEmulatorType(v: String) = update { container.prefs.setEmulatorType(v) }
    /** Persists the terminal bell behaviour mode. */
    fun setBellMode(v: Int) = update { container.prefs.setBellMode(v) }
    /** Persists the extra-key bar position. */
    fun setKeyboardPosition(v: Int) = update { container.prefs.setPopupKeyboardPosition(v) }
    /** Persists the terminal autocomplete preference. */
    fun setAutocomplete(v: Boolean) = update { container.prefs.setTerminalAutocomplete(v) }
    /** Persists extra-key haptic feedback. */
    fun setKeyBarHaptic(v: Boolean) = update { container.prefs.setKeyBarHaptic(v) }
    /** Persists the SSH agent-forwarding preference. */
    fun setAgentForwarding(v: Boolean) = update { container.prefs.setAgentForwarding(v) }
    /** Persists the default remote mosh-server command. */
    fun setMoshCommand(v: String) = update { container.prefs.setMoshServerCommand(v) }
}

/** Selectable option pairing a persisted value with its localized label. */
private data class Choice(val value: Any, val label: String)

/**
 * Scrollable settings screen for appearance, terminal, keyboard, security, and sync.
 *
 * Security lock controls are shown inline: setup or replacement via [LockSetupDialog],
 * disabling without verification, biometric enrollment, and the background lock timeout
 * placed directly below biometric unlock. Subtitle descriptions that merely restate labels
 * are intentionally omitted. Navigation rows open terminal appearance, key bar editing, and
 * WebDAV sync.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenTerminalAppearance: () -> Unit,
    onOpenKeyBarSettings: () -> Unit,
) {
    val vm = containerViewModel { SettingsViewModel(it) }
    val context = LocalContext.current
    val settings by vm.settings.collectAsState(initial = null)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResume() }

    var moshInput by remember { mutableStateOf<String?>(null) }
    var showLockSetup by remember { mutableStateOf(false) }

    val biometricAvailable = rememberBiometricAvailability()
    var biometricPrompting by remember { mutableStateOf(false) }
    val biometricPrompter = rememberBiometricPrompter(
        onSuccess = {
            biometricPrompting = false
            vm.setBiometricEnabled(true)
        },
        onError = { code, _ ->
            biometricPrompting = false
            biometricErrorMessage(context, code)?.let { vm.showMessage(context.getString(R.string.settings_biometric_not_enabled, it)) }
        },
    )

    ToastEffect(vm.message) { vm.message = null }

    Scaffold(
        topBar = { RiceTopBar(title = stringResource(R.string.settings_title), onBack = onBack) },
    ) { padding ->
        val s = settings
        if (s == null) return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SettingsSection(stringResource(R.string.settings_section_appearance), Icons.Default.Palette) {
                SelectorRow(stringResource(R.string.settings_theme), listOf(
                    Choice(AppSettings.DARK_SYSTEM, stringResource(R.string.settings_theme_system)),
                    Choice(AppSettings.DARK_LIGHT, stringResource(R.string.settings_theme_light)),
                    Choice(AppSettings.DARK_DARK, stringResource(R.string.settings_theme_dark)),
                ), s.darkTheme) { vm.setDarkTheme(it as Int) }
            }

            SettingsSection(stringResource(R.string.settings_section_terminal), Icons.Default.Terminal) {
                ValueRow(stringResource(R.string.settings_terminal_appearance), stringResource(R.string.settings_terminal_appearance_desc)) { onOpenTerminalAppearance() }
                RowDivider()
                SwitchRow(stringResource(R.string.settings_keep_screen_on), s.keepScreenOn, stringResource(R.string.settings_keep_screen_on_desc)) { vm.setKeepScreenOn(it) }
                RowDivider()
                SwitchRow(stringResource(R.string.settings_utf8), s.utf8, stringResource(R.string.settings_utf8_desc)) { vm.setUtf8(it) }
                RowDivider()
                SelectorRow(stringResource(R.string.settings_terminal_type), listOf("linux", "xterm", "xterm-color", "xterm-256color", "vt100").map { Choice(it, it) }, s.emulatorType) {
                    vm.setEmulatorType(it as String)
                }
                RowDivider()
                SelectorRow(stringResource(R.string.settings_bell), listOf(
                    Choice(0, stringResource(R.string.settings_disabled)),
                    Choice(1, stringResource(R.string.settings_bell_vibrate)),
                    Choice(2, stringResource(R.string.settings_bell_notification)),
                ), s.bellMode) { vm.setBellMode(it as Int) }
                RowDivider()
                SelectorRow(stringResource(R.string.settings_keyboard_position), listOf(
                    Choice(0, stringResource(R.string.settings_keyboard_top)),
                    Choice(1, stringResource(R.string.settings_keyboard_bottom)),
                    Choice(2, stringResource(R.string.settings_disabled)),
                ), s.popupKeyboardPosition) { vm.setKeyboardPosition(it as Int) }
                RowDivider()
                SwitchRow(stringResource(R.string.settings_autocomplete), s.terminalAutocomplete, stringResource(R.string.settings_autocomplete_desc)) { vm.setAutocomplete(it) }
            }

            SettingsSection(stringResource(R.string.settings_section_keybar), Icons.Default.Keyboard) {
                ValueRow(stringResource(R.string.settings_keybar_config), stringResource(R.string.settings_keybar_config_desc)) { onOpenKeyBarSettings() }
                RowDivider()
                SwitchRow(stringResource(R.string.settings_haptic), s.keyBarHaptic, stringResource(R.string.settings_haptic_desc)) { vm.setKeyBarHaptic(it) }
            }

            SettingsSection(stringResource(R.string.settings_section_ssh), Icons.Default.Key) {
                SwitchRow(stringResource(R.string.settings_agent_forwarding), s.agentForwarding, stringResource(R.string.settings_agent_forwarding_desc)) { vm.setAgentForwarding(it) }
                RowDivider()
                ValueRow(stringResource(R.string.settings_mosh_command), s.moshServerCommand) { moshInput = s.moshServerCommand }
            }

            SettingsSection(stringResource(R.string.settings_section_privacy), Icons.Default.PrivacyTip) {
                SwitchRow(
                    stringResource(R.string.settings_block_screenshots),
                    s.blockScreenshots,
                    stringResource(R.string.settings_block_screenshots_desc),
                ) { vm.setBlockScreenshots(it) }
                RowDivider()
                SwitchRow(
                    stringResource(R.string.settings_disable_secure_keyboard),
                    s.disableSecureKeyboard,
                    stringResource(R.string.settings_disable_secure_keyboard_desc),
                ) { vm.setDisableSecureKeyboard(it) }
            }

            SettingsSection(stringResource(R.string.settings_section_security), Icons.Default.Lock) {
                val lockMethodName = stringResource(if (s.lockCredentialType == AppSettings.CREDENTIAL_PATTERN) R.string.lock_pattern else R.string.lock_pin)
                SwitchRow(
                    stringResource(R.string.lock_screen_title),
                    s.pinEnabled,
                    if (s.pinEnabled) stringResource(R.string.settings_lock_current, lockMethodName) else stringResource(R.string.settings_lock_desc),
                ) {
                    if (it) {
                        showLockSetup = true
                    } else {
                        vm.disableLock()
                    }
                }
                if (s.pinEnabled) {
                    RowDivider()
                    SwitchRow(
                        stringResource(R.string.settings_biometric),
                        s.biometricEnabled,
                        when {
                            biometricAvailable -> stringResource(R.string.settings_biometric_desc)
                            else -> stringResource(R.string.settings_biometric_enroll)
                        },
                        enabled = biometricAvailable && !biometricPrompting,
                    ) { checked ->
                        if (checked) {
                            if (biometricPrompter != null && !biometricPrompting) {
                                biometricPrompting = true
                                val shown = biometricPrompter.authenticate(
                                    context.getString(R.string.settings_enable_biometric),
                                    context.getString(R.string.settings_enable_biometric_desc),
                                    context.getString(R.string.common_cancel),
                                )
                                if (!shown) {
                                    biometricPrompting = false
                                    vm.showMessage(context.getString(R.string.settings_biometric_cannot_prompt))
                                }
                            }
                        } else {
                            vm.setBiometricEnabled(false)
                        }
                    }
                    RowDivider()
                    SelectorRow(
                        stringResource(R.string.settings_lock_timeout),
                        listOf(
                            Choice(0, stringResource(R.string.settings_timeout_immediate)),
                            Choice(1, stringResource(R.string.settings_timeout_1m)),
                            Choice(5, stringResource(R.string.settings_timeout_5m)),
                            Choice(15, stringResource(R.string.settings_timeout_15m)),
                            Choice(30, stringResource(R.string.settings_timeout_30m)),
                            Choice(60, stringResource(R.string.settings_timeout_1h)),
                        ),
                        s.lockTimeoutMinutes,
                    ) { vm.setLockTimeout(it as Int) }
                }
            }

            SettingsSection(stringResource(R.string.settings_section_sync), Icons.Default.Cloud) {
                ValueRow(stringResource(R.string.settings_webdav_sync), "") { onOpenSync() }
            }

            SettingsSection(stringResource(R.string.settings_section_about), Icons.Default.Info) {
                ValueRow(stringResource(R.string.settings_version), vm.versionLabel) {}
                RowDivider()
                SwitchRow(
                    stringResource(R.string.settings_update_preview),
                    s.updatePreview,
                    stringResource(R.string.settings_update_preview_desc),
                ) { vm.setUpdatePreview(it) }
                RowDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Button(
                        onClick = { vm.checkForUpdate() },
                        enabled = !vm.updateState.checking && !vm.updateState.downloading,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (vm.updateState.checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = LocalContentColor.current,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.settings_checking_update))
                        } else {
                            Text(stringResource(R.string.settings_check_update))
                        }
                    }
                }
            }
        }
    }

    moshInput?.let { initial ->
        var text by remember(initial) { mutableStateOf(initial) }
        Dialog(
            onDismissRequest = { moshInput = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Box(
                Modifier.fillMaxSize().imePadding().padding(horizontal = 24.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TonalIcon(Icons.Default.Terminal, size = 52)
                        Text(
                            stringResource(R.string.settings_mosh_command),
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            label = { Text(stringResource(R.string.settings_mosh_command_hint)) },
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { moshInput = null }) { Text(stringResource(R.string.common_cancel)) }
                            TextButton(onClick = { vm.setMoshCommand(text.trim()); moshInput = null }) { Text(stringResource(R.string.common_save)) }
                        }
                    }
                }
            }
        }
    }

    if (showLockSetup) {
        LockSetupDialog(
            onDismiss = { showLockSetup = false },
            onComplete = { type, credential ->
                val error = vm.setLockCredential(credential, type)
                if (error != null) {
                    vm.showMessage(error)
                } else {
                    showLockSetup = false
                }
            },
        )
    }

    val update = vm.updateState
    val release = update.release
    if (release != null) {
        RiceDialog(
            icon = Icons.Default.SystemUpdate,
            title = stringResource(R.string.update_dialog_title),
            onDismissRequest = { vm.dismissUpdateDialog() },
            confirmButton = {
                if (!update.downloading) {
                    TextButton(onClick = { vm.downloadUpdate() }) {
                        Text(stringResource(R.string.update_action_update))
                    }
                }
            },
            dismissButton = {
                if (!update.downloading) {
                    TextButton(onClick = { vm.dismissUpdateDialog() }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        ) {
            Text(
                stringResource(R.string.update_dialog_version, release.tagName),
                style = MaterialTheme.typography.titleMedium,
            )
            if (release.prerelease) {
                Text(
                    stringResource(R.string.update_dialog_prerelease),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (release.notes.isNotBlank()) {
                Text(
                    release.notes.trim(),
                    modifier = Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (update.downloading) {
                val total = update.totalBytes
                val downloaded = update.downloadedBytes
                if (total > 0L) {
                    val fraction = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(R.string.update_download_progress, (fraction * 100f).toInt()),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        stringResource(
                            R.string.update_download_progress_size,
                            Formatter.formatShortFileSize(context, downloaded),
                            Formatter.formatShortFileSize(context, total),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        stringResource(
                            R.string.update_download_progress_size,
                            Formatter.formatShortFileSize(context, downloaded),
                            "…",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
/** Card section with a leading icon and section title. */
private fun SettingsSection(title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(
            Modifier.padding(start = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        RiceCard {
            Column(content = content)
        }
    }
}

@Composable
/** Thin horizontal divider between rows in a settings card. */
private fun RowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
    )
}

@Composable
/** Row presenting mutually exclusive choices as a segmented selector. */
private fun SelectorRow(title: String, options: List<Choice>, current: Any, onSelect: (Any) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = options.firstOrNull { it.value == current }?.label ?: current.toString()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { expanded = true }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(currentLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (expanded) {
        RiceDialog(
            icon = Icons.Default.Tune,
            title = title,
            onDismissRequest = { expanded = false },
            confirmButton = { TextButton(onClick = { expanded = false }) { Text(stringResource(R.string.common_close)) } },
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().clickable { expanded = false; onSelect(option.value) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option.value == current, onClick = null)
                        Text(
                            option.label,
                            modifier = Modifier.padding(start = 10.dp),
                            fontWeight = if (option.value == current) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (option.value == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
/** Toggle row with title, optional subtitle, and switch-controlled state. */
private fun SwitchRow(
    title: String,
    checked: Boolean,
    subtitle: String? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
/** Clickable row showing a current value and chevron. */
private fun ValueRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (value.isNotBlank()) {
                Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
