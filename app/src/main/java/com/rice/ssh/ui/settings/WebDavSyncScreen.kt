package com.rice.ssh.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.R
import com.rice.ssh.data.sync.RemoteStatus
import com.rice.ssh.ui.common.EditorSectionCard
import com.rice.ssh.ui.common.InfoRow
import com.rice.ssh.ui.common.RiceDialog
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.TextInput
import com.rice.ssh.ui.common.ToastEffect
import com.rice.ssh.ui.common.containerViewModel
import com.rice.ssh.ui.common.formatTimestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * State and actions for WebDAV synchronisation settings.
 *
 * Every field change is persisted immediately without toasts. Connection tests and sync
 * results surface as toast messages, while remote status is shown in a dialog. The sync
 * passphrase is tracked separately with a dirty flag so the encrypted value is only rewritten
 * when edited.
 */
class WebDavSyncViewModel(private val container: AppContainer) : ViewModel() {
    /** WebDAV server base URL. */
    var url by mutableStateOf("")
    /** WebDAV username. */
    var username by mutableStateOf("")
    /** WebDAV password in plain text while editing. */
    var password by mutableStateOf("")
    /** Remote directory storing RiceSSH backups. */
    var remoteDir by mutableStateOf("/RiceSSH")
    /** Whether automatic and manual syncing is enabled. */
    var enabled by mutableStateOf(false)
    /** Whether identities and secrets are included in sync payloads. */
    var includeIdentities by mutableStateOf(true)
    /** Encryption passphrase in plain text while editing. */
    var passphrase by mutableStateOf("")
    /** True when [passphrase] has changed and must be re-encrypted on save. */
    var passphraseDirty by mutableStateOf(false)

    /** True while testing, syncing, or inspecting remote state. */
    var busy by mutableStateOf(false)
    /** Transient success toast message. */
    var status by mutableStateOf<String?>(null)
    /** Transient error toast message. */
    var error by mutableStateOf<String?>(null)
    /** Remote backup status shown in an info dialog, or null when closed. */
    var remoteDialog by mutableStateOf<RemoteStatus?>(null)
    /** Timestamp of the last completed sync in epoch milliseconds. */
    var lastTime by mutableStateOf(0L)

    /** Loads persisted sync configuration and decrypts stored secrets. */
    fun load() {
        viewModelScope.launch {
            val s = container.prefs.current()
            url = s.syncUrl
            username = s.syncUsername
            password = container.crypto.decryptSecret(s.syncPassword) ?: ""
            remoteDir = s.syncRemoteDir
            enabled = s.syncEnabled
            includeIdentities = s.syncIncludeIdentities
            passphrase = container.crypto.decryptSecret(s.syncPassphrase) ?: ""
            lastTime = s.syncLastTime
        }
    }

    /** Persists current settings, encrypting credentials and passphrase when dirty. */
    private suspend fun persist() {
        container.prefs.setSyncConfig(
            url = url.trim(),
            username = username.trim(),
            password = container.crypto.encryptSecret(password) ?: "",
            remoteDir = remoteDir.trim().ifBlank { "/" },
            enabled = enabled,
            includeIdentities = includeIdentities,
        )
        if (passphraseDirty) {
            container.prefs.setSyncPassphrase(if (passphrase.isEmpty()) "" else container.crypto.encryptSecret(passphrase) ?: "")
            passphraseDirty = false
        }
    }

    /** Fires an asynchronous persist after an inline edit. */
    private fun autoSave() {
        viewModelScope.launch { persist() }
    }

    /** Updates the server URL and auto-saves. */
    fun updateUrl(value: String) { url = value; autoSave() }
    /** Updates the username and auto-saves. */
    fun updateUsername(value: String) { username = value; autoSave() }
    /** Updates the password and auto-saves its encrypted form. */
    fun updatePassword(value: String) { password = value; autoSave() }
    /** Updates the remote directory and auto-saves. */
    fun updateRemoteDir(value: String) { remoteDir = value; autoSave() }
    /** Enables or disables sync and auto-saves. */
    fun updateEnabled(value: Boolean) { enabled = value; autoSave() }
    /** Toggles identity inclusion and auto-saves. */
    fun updateIncludeIdentities(value: Boolean) { includeIdentities = value; autoSave() }
    /** Updates the encryption passphrase, marks it dirty, and auto-saves. */
    fun updatePassphrase(value: String) { passphrase = value; passphraseDirty = true; autoSave() }

    /** Tests the WebDAV endpoint and reports the result as a toast. */
    fun testConnection() {
        if (busy) return
        if (url.isBlank()) { error = container.context.getString(R.string.webdav_url_required); return }
        busy = true; error = null; status = null
        viewModelScope.launch {
            try {
                val message = withContext(Dispatchers.IO) {
                    container.syncManager.testConnection(url.trim(), username.trim(), password)
                }
                status = message.ifBlank { container.context.getString(R.string.webdav_connected) }
            } catch (e: Throwable) {
                android.util.Log.w("WebDavSync", "testConnection failed", e)
                error = e.message ?: container.context.getString(R.string.webdav_connection_failed)
            } finally { busy = false }
        }
    }

    /** Runs a synchronisation pass with a required passphrase and reports completion as a toast. */
    fun syncNow() {
        if (busy) return
        if (passphrase.isEmpty()) { error = container.context.getString(R.string.webdav_passphrase_required); return }
        busy = true; error = null; status = null
        viewModelScope.launch {
            try {
                persist()
                val time = withContext(Dispatchers.IO) { container.syncManager.sync() }
                container.prefs.setSyncTime(time)
                lastTime = time
                status = container.context.getString(R.string.webdav_synced)
            } catch (e: Throwable) {
                android.util.Log.w("WebDavSync", "sync failed", e)
                error = e.message ?: container.context.getString(R.string.webdav_sync_failed)
            } finally { busy = false }
        }
    }

    /** Fetches remote backup metadata and shows it in a dialog. */
    fun inspect() {
        if (busy) return
        busy = true; error = null
        viewModelScope.launch {
            try {
                persist()
                remoteDialog = withContext(Dispatchers.IO) { container.syncManager.inspectRemote() }
            } catch (e: Throwable) {
                android.util.Log.w("WebDavSync", "inspect failed", e)
                error = e.message ?: container.context.getString(R.string.webdav_check_failed)
            } finally { busy = false }
        }
    }
}

/**
 * WebDAV synchronisation settings screen with inline auto-saving fields.
 *
 * The top bar shows `(last sync: timestamp)` and a busy indicator. Overflow menu items are
 * ordered with Sync Now first, followed by test connection and remote status inspection.
 * There are no save buttons, backup-clearing actions, or last-sync detail views.
 */
@Composable
fun WebDavSyncScreen(onBack: () -> Unit) {
    val vm = containerViewModel { WebDavSyncViewModel(it) }
    LaunchedEffect(Unit) { vm.load() }
    var menuOpen by remember { mutableStateOf(false) }

    ToastEffect(vm.error) { vm.error = null }
    ToastEffect(vm.status) { vm.status = null }
    val fieldShape = MaterialTheme.shapes.small

    Scaffold(
        topBar = {
            RiceTopBar(
                title = stringResource(R.string.settings_webdav_sync),
                subtitle = stringResource(R.string.webdav_last_sync, formatTimestamp(vm.lastTime)),
                onBack = onBack,
                actions = {
                    if (vm.busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.common_more))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.webdav_sync_now)) },
                                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                enabled = !vm.busy,
                                onClick = { menuOpen = false; vm.syncNow() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.webdav_test_connection)) },
                                leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
                                enabled = !vm.busy,
                                onClick = { menuOpen = false; vm.testConnection() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.webdav_remote_status)) },
                                leadingIcon = { Icon(Icons.Default.Cloud, contentDescription = null) },
                                enabled = !vm.busy,
                                onClick = { menuOpen = false; vm.inspect() },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            EditorSectionCard(
                title = stringResource(R.string.webdav_server),
                subtitle = stringResource(R.string.webdav_server_subtitle),
                icon = Icons.Default.Cloud,
            ) {
                TextInput(
                    label = stringResource(R.string.webdav_server_url),
                    value = vm.url,
                    onValueChange = { vm.updateUrl(it) },
                    hint = "https://example.com/dav/",
                    shape = fieldShape,
                )
                TextInput(
                    label = stringResource(R.string.common_username),
                    value = vm.username,
                    onValueChange = { vm.updateUsername(it) },
                    shape = fieldShape,
                )
                TextInput(
                    label = stringResource(R.string.common_password),
                    value = vm.password,
                    onValueChange = { vm.updatePassword(it) },
                    password = true,
                    shape = fieldShape,
                )
                TextInput(
                    label = stringResource(R.string.webdav_remote_dir),
                    value = vm.remoteDir,
                    onValueChange = { vm.updateRemoteDir(it) },
                    hint = "/RiceSSH",
                    shape = fieldShape,
                )
                TextInput(
                    label = stringResource(R.string.webdav_passphrase),
                    value = vm.passphrase,
                    onValueChange = { vm.updatePassphrase(it) },
                    password = true,
                    hint = stringResource(R.string.webdav_passphrase_desc),
                    shape = fieldShape,
                )
            }

            EditorSectionCard(
                title = stringResource(R.string.webdav_options),
                subtitle = stringResource(R.string.webdav_options_subtitle),
                icon = Icons.Default.Refresh,
            ) {
                SyncSwitchRow(stringResource(R.string.webdav_auto_sync), stringResource(R.string.webdav_auto_sync_desc), vm.enabled) { vm.updateEnabled(it) }
                SyncSwitchRow(stringResource(R.string.webdav_include_identities), stringResource(R.string.webdav_include_identities_desc), vm.includeIdentities) { vm.updateIncludeIdentities(it) }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    vm.remoteDialog?.let { r ->
        RiceDialog(
            icon = Icons.Default.Cloud,
            title = stringResource(R.string.webdav_remote_status_title),
            onDismissRequest = { vm.remoteDialog = null },
            confirmButton = {
                TextButton(onClick = { vm.remoteDialog = null }) { Text(stringResource(R.string.common_close)) }
            },
        ) {
            if (!r.exists) {
                Text(stringResource(R.string.webdav_no_backup))
            } else {
                InfoRow(stringResource(R.string.webdav_size), stringResource(R.string.webdav_bytes, r.size.toString()))
                if (r.updated > 0) InfoRow(stringResource(R.string.webdav_updated), formatTimestamp(r.updated))
            }
        }
    }
}

@Composable
/** Accessible switch row with title and supporting description. */
private fun SyncSwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp))
    }
}
