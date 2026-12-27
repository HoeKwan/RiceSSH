package com.rice.ssh.ui.security

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R
import com.rice.ssh.ui.common.sshKeyDisplayName
import com.rice.ssh.ui.common.sshKeySummary

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.data.SshKey
import com.rice.ssh.ssh.SshKeyTools
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.RequiredLabel
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceDialog
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.TonalIcon
import com.rice.ssh.ui.common.containerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * List, generation, import, and export operations for managed SSH keys.
 *
 * Key generation and inspection run on [Dispatchers.Default]. Private keys are stored
 * encrypted by the repository and exposed only through explicit export calls.
 */
class SshKeysViewModel(private val container: AppContainer) : ViewModel() {
    /** All managed SSH keys. */
    val keys: StateFlow<List<SshKey>> = container.sshKeyRepo.keys
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Generates and stores a new key pair.
     *
     * @param name Required display name; whitespace is trimmed.
     * @param algorithm Key algorithm to generate.
     * @param bits RSA size in bits, ignored for Ed25519.
     * @param passphrase Optional private-key passphrase.
     * @param onDone Receives a localized error message, or null on success.
     */
    fun generateKey(
        name: String,
        algorithm: SshKeyTools.KeyAlgorithm,
        bits: Int,
        passphrase: String,
        onDone: (String?) -> Unit,
    ) {
        if (name.isBlank()) {
            onDone(container.context.getString(R.string.keys_name_required))
            return
        }
        viewModelScope.launch {
            try {
                val generated = withContext(Dispatchers.Default) {
                    SshKeyTools.generate(
                        algorithm,
                        if (algorithm == SshKeyTools.KeyAlgorithm.RSA) bits else 0,
                        passphrase.takeIf { it.isNotEmpty() },
                    )
                }
                val key = SshKey(
                    id = UUID.randomUUID().toString(),
                    name = name.trim().ifBlank {
                        if (algorithm == SshKeyTools.KeyAlgorithm.RSA) "${algorithm.label} $bits" else algorithm.label
                    },
                    algorithm = generated.algorithm.sshType,
                    bits = generated.bits,
                    fingerprint = generated.fingerprint,
                    publicKey = generated.publicKeyOpenSsh,
                    encrypted = passphrase.isNotEmpty(),
                )
                container.sshKeyRepo.save(key, generated.privateKeyOpenSsh, passphrase.takeIf { it.isNotEmpty() })
                onDone(null)
            } catch (e: Throwable) {
                onDone(container.context.getString(R.string.keys_generate_failed, e.message))
            }
        }
    }

    /**
     * Validates and stores an imported private key.
     *
     * Derives public metadata and fingerprint, translates common parsing and passphrase errors
     * into localized messages, and reports the result through [onDone].
     */
    fun importKey(
        name: String,
        text: String,
        passphrase: String,
        onDone: (String?) -> Unit,
    ) {
        if (name.isBlank()) {
            onDone(container.context.getString(R.string.keys_name_required))
            return
        }
        if (text.isBlank()) {
            onDone(container.context.getString(R.string.keys_paste_or_file))
            return
        }
        viewModelScope.launch {
            try {
                val (info, publicKey) = withContext(Dispatchers.Default) {
                    SshKeyTools.inspect(text.trim(), passphrase.takeIf { it.isNotEmpty() })
                }
                val key = SshKey(
                    id = UUID.randomUUID().toString(),
                    name = name.trim().ifBlank { container.context.getString(R.string.keys_imported) },
                    algorithm = info.algorithm,
                    bits = info.bits,
                    fingerprint = info.fingerprint,
                    publicKey = publicKey,
                    encrypted = passphrase.isNotEmpty(),
                )
                container.sshKeyRepo.save(key, text.trim(), passphrase.takeIf { it.isNotEmpty() })
                onDone(null)
            } catch (e: Throwable) {
                val context = container.context
                val reason = when {
                    e.message?.contains("Invalid passphrase", ignoreCase = true) == true -> context.getString(R.string.ssh_invalid_passphrase)
                    e.message?.contains("invalid privatekey", ignoreCase = true) == true -> context.getString(R.string.ssh_invalid_key_format)
                    else -> e.message ?: context.getString(R.string.common_unknown_error)
                }
                onDone(context.getString(R.string.keys_invalid, reason))
            }
        }
    }

    /** Deletes the managed key with [id]. */
    fun delete(id: String) {
        viewModelScope.launch { container.sshKeyRepo.delete(id) }
    }

    /** Exports decrypted private key text for [id], or null when missing. */
    fun privateKey(id: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val key = container.sshKeyRepo.get(id)
            onResult(key?.let { container.sshKeyRepo.privateKeyOf(it) })
        }
    }
}

/**
 * Lists managed SSH keys with metadata and actions for adding, viewing, copying, and deleting.
 *
 * The add menu offers generating a key pair or importing a key from pasted text or a file.
 * Key details can be revealed, copied, or exported through menus and dialogs.
 */
@Composable
fun SshKeysScreen(onBack: () -> Unit) {
    val vm = containerViewModel { SshKeysViewModel(it) }
    val keys by vm.keys.collectAsState()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var addMenu by remember { mutableStateOf(false) }
    var showGenerate by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SshKey?>(null) }

    Scaffold(
        topBar = { RiceTopBar(title = stringResource(R.string.keys_title), onBack = onBack) },
        floatingActionButton = {
            Box {
                FloatingActionButton(
                    onClick = { addMenu = true },
                    shape = MaterialTheme.shapes.large,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.keys_add))
                }
                DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.keys_increase)) },
                        leadingIcon = { Icon(Icons.Default.Add, null) },
                        onClick = { addMenu = false; showImport = true },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.keys_generate)) },
                        leadingIcon = { Icon(Icons.Default.Key, null) },
                        onClick = { addMenu = false; showGenerate = true },
                    )
                }
            }
        },
    ) { padding ->
        if (keys.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                TonalIcon(
                    Icons.Default.Key,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    size = 88,
                )
                Spacer(Modifier.height(20.dp))
                Text(stringResource(R.string.keys_empty), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.keys_empty_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(keys, key = { it.id }) { key ->
                    var menu by remember(key.id) { mutableStateOf(false) }
                    RiceCard {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TonalIcon(Icons.Default.Key)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    sshKeyDisplayName(key),
                                    fontWeight = FontWeight.Medium,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (key.encrypted) stringResource(R.string.keys_encrypted_suffix, sshKeySummary(key)) else sshKeySummary(key),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (key.fingerprint.isNotBlank()) {
                                    Text(
                                        stringResource(R.string.keys_fingerprint, key.fingerprint),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Box {
                                IconButton(onClick = { menu = true }) {
                                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.keys_menu))
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.keys_copy_public)) },
                                        leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                                        enabled = key.publicKey.isNotBlank(),
                                        onClick = {
                                            menu = false
                                            clipboard.setText(AnnotatedString(key.publicKey))
                                            Toast.makeText(context, context.getString(R.string.identity_public_copied), Toast.LENGTH_SHORT).show()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.keys_copy_private)) },
                                        leadingIcon = { Icon(Icons.Default.Key, null) },
                                        onClick = {
                                            menu = false
                                            vm.privateKey(key.id) { privateKey ->
                                                if (privateKey == null) {
                                                    Toast.makeText(context, context.getString(R.string.keys_unreadable), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    clipboard.setText(AnnotatedString(privateKey))
                                                    Toast.makeText(context, context.getString(R.string.keys_copied), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.common_delete)) },
                                        leadingIcon = { Icon(Icons.Default.Delete, null) },
                                        onClick = { menu = false; deleteTarget = key },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showGenerate) {
        GenerateKeyDialog(
            onDismiss = { showGenerate = false },
            onGenerate = { name, algorithm, bits, passphrase, onResult ->
                vm.generateKey(name, algorithm, bits, passphrase) { error ->
                    if (error == null) showGenerate = false
                    onResult(error)
                }
            },
        )
    }

    if (showImport) {
        ImportKeyDialog(
            onDismiss = { showImport = false },
            onImport = { name, text, passphrase, onResult ->
                vm.importKey(name, text, passphrase) { error ->
                    if (error == null) showImport = false
                    onResult(error)
                }
            },
        )
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = stringResource(R.string.keys_delete),
            message = stringResource(R.string.keys_delete_confirm, sshKeyDisplayName(target)),
            confirmText = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = { vm.delete(target.id); deleteTarget = null },
            onDismiss = { deleteTarget = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
/** Dialog for choosing a key name, algorithm, RSA size, and optional passphrase to generate a pair. */
private fun GenerateKeyDialog(
    onDismiss: () -> Unit,
    onGenerate: (
        name: String,
        algorithm: SshKeyTools.KeyAlgorithm,
        bits: Int,
        passphrase: String,
        onResult: (String?) -> Unit,
    ) -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var algorithm by remember { mutableStateOf(SshKeyTools.KeyAlgorithm.RSA) }
    var bits by remember { mutableStateOf(2048) }
    var passphrase by remember { mutableStateOf("") }
    var passphraseVisible by remember { mutableStateOf(false) }
    var generating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    RiceDialog(
        icon = Icons.Default.Key,
        title = stringResource(R.string.keys_generate_title),
        onDismissRequest = { if (!generating) onDismiss() },
        confirmButton = {
            Button(
                enabled = !generating,
                onClick = {
                    if (name.isBlank()) {
                        error = context.getString(R.string.keys_name_required)
                    } else {
                        generating = true
                        onGenerate(name, algorithm, bits, passphrase) { err ->
                            generating = false
                            error = err
                        }
                    }
                },
            ) { Text(stringResource(R.string.keys_generate)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !generating) { Text(stringResource(R.string.common_cancel)) }
        },
    ) {
        Column(
            modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { RequiredLabel(stringResource(R.string.keys_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraSmall,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SshKeyTools.KeyAlgorithm.entries.forEach { alg ->
                        FilterChip(
                            selected = algorithm == alg,
                            onClick = { algorithm = alg; error = null },
                            label = { Text(alg.label) },
                        )
                    }
                }
                if (algorithm == SshKeyTools.KeyAlgorithm.RSA) {
                    Text(stringResource(R.string.keys_strength), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2048, 3072, 4096).forEach { size ->
                            FilterChip(
                                selected = bits == size,
                                onClick = { bits = size },
                                label = { Text(stringResource(R.string.keys_bits, size)) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it; error = null },
                    label = { Text(stringResource(R.string.keys_passphrase_optional)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraSmall,
                    visualTransformation = if (passphraseVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { passphraseVisible = !passphraseVisible }) {
                            Icon(
                                if (passphraseVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = stringResource(if (passphraseVisible) R.string.common_hide_passphrase else R.string.common_show_passphrase),
                            )
                        }
                    },
                )
                if (generating) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.keys_generating), color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (error != null) {
                    Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
        }
    }
}

private enum class KeySource { TEXT, FILE }

@Composable
/** Dialog for importing a private key from pasted text or a selected file with an optional passphrase. */
private fun ImportKeyDialog(
    onDismiss: () -> Unit,
    onImport: (
        name: String,
        text: String,
        passphrase: String,
        onResult: (String?) -> Unit,
    ) -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var source by remember { mutableStateOf(KeySource.TEXT) }
    var pasted by remember { mutableStateOf("") }
    var fileContent by remember { mutableStateOf("") }
    var pickedFileName by remember { mutableStateOf<String?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var passphraseVisible by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val content = context.contentResolver.openInputStream(uri)?.use { input ->
                    input.readBytes().toString(Charsets.UTF_8)
                }
                val pickedName = try {
                    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                } catch (_: Throwable) { null }
                if (content.isNullOrBlank()) {
                    error = context.getString(R.string.keys_file_empty)
                } else {
                    fileContent = content.trim()
                    pickedFileName = pickedName?.takeIf { it.isNotBlank() } ?: context.getString(R.string.keys_file_selected)
                    if (name.isBlank() && !pickedName.isNullOrBlank()) name = pickedName
                    error = null
                }
            } catch (e: Throwable) {
                error = context.getString(R.string.keys_file_read_failed, e.message)
            }
        }
    }

    RiceDialog(
        icon = Icons.Default.Add,
        title = stringResource(R.string.keys_add_title),
        onDismissRequest = { if (!importing) onDismiss() },
        confirmButton = {
            Button(
                enabled = !importing,
                onClick = {
                    val text = if (source == KeySource.TEXT) pasted else fileContent
                    when {
                        name.isBlank() -> error = context.getString(R.string.keys_name_required)
                        source == KeySource.TEXT && pasted.isBlank() -> error = context.getString(R.string.keys_paste_key)
                        source == KeySource.FILE && fileContent.isBlank() -> error = context.getString(R.string.keys_select_file)
                        else -> {
                            importing = true
                            onImport(name, text, passphrase) { err ->
                                importing = false
                                error = err
                            }
                        }
                    }
                },
            ) { Text(stringResource(R.string.keys_add_action)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !importing) { Text(stringResource(R.string.common_cancel)) }
        },
    ) {
        Column(
            modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { RequiredLabel(stringResource(R.string.keys_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraSmall,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val sources = listOf(KeySource.TEXT, KeySource.FILE)
                    sources.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = source == mode,
                            onClick = { source = mode; error = null },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = sources.size),
                            icon = {
                                Icon(
                                    if (mode == KeySource.TEXT) Icons.Default.ContentCopy else Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                        ) {
                            Text(stringResource(if (mode == KeySource.TEXT) R.string.keys_tab_text else R.string.keys_tab_file), maxLines = 1)
                        }
                    }
                }
                if (source == KeySource.TEXT) {
                    OutlinedTextField(
                        value = pasted,
                        onValueChange = { pasted = it; error = null },
                        label = { RequiredLabel(stringResource(R.string.keys_paste_key)) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        maxLines = 8,
                        shape = MaterialTheme.shapes.extraSmall,
                    )
                } else {
                    OutlinedButton(
                        onClick = { picker.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (fileContent.isBlank()) R.string.keys_choose_file else R.string.keys_choose_file_again))
                    }
                    if (pickedFileName != null) {
                        Text(
                            stringResource(R.string.keys_selected_file, pickedFileName.orEmpty()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it; error = null },
                    label = { Text(stringResource(R.string.keys_passphrase_optional)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraSmall,
                    visualTransformation = if (passphraseVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { passphraseVisible = !passphraseVisible }) {
                            Icon(
                                if (passphraseVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = stringResource(if (passphraseVisible) R.string.common_hide_passphrase else R.string.common_show_passphrase),
                            )
                        }
                    },
                )
                if (error != null) {
                    Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
        }
    }
}
