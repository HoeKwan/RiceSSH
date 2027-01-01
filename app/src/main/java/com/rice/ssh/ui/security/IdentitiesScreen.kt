package com.rice.ssh.ui.security

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R
import com.rice.ssh.ui.common.sshKeyDisplayName
import com.rice.ssh.ui.common.sshKeySummary
import com.rice.ssh.ui.common.sshKeyTypeLabel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.data.Identity
import com.rice.ssh.data.SshKey
import com.rice.ssh.data.SecretEdit
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.RequiredLabel
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.TonalIcon
import com.rice.ssh.ui.common.containerViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/** Authentication method selectable for an identity. */
private enum class AuthMode { PASSWORD, KEY }

/**
 * List and delete operations for saved identities.
 *
 * Identities are edited through the modal form and can only be removed from the list menu;
 * key material is managed on the dedicated keys screen rather than exported from identities.
 */
class IdentitiesViewModel(private val container: AppContainer) : ViewModel() {
    /** All saved identities. */
    val identities: StateFlow<List<Identity>> = container.identityRepo.identities
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Saved SSH keys indexed by ID for resolving each identity's key type label. */
    val keys: StateFlow<Map<String, SshKey>> = container.sshKeyRepo.keys
        .map { list -> list.associateBy { it.id } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** Deletes the identity with [id]. */
    fun delete(id: String) {
        viewModelScope.launch { container.identityRepo.delete(id) }
    }
}

/**
 * Form state for creating or editing an identity.
 *
 * Manages name, username, password-or-managed-key authentication mode, and secret update
 * plans. Saving computes [SecretEdit] instructions so unchanged secrets are not rewritten
 * and secrets belonging to a switched mode are cleared.
 */
private class IdentityFormViewModel(
    private val container: AppContainer,
    private val identityId: String?,
) : ViewModel() {
    var loaded by mutableStateOf(false)
    var isNew by mutableStateOf(identityId == null)
    var nickname by mutableStateOf("")
    var username by mutableStateOf("")
    var authMode by mutableStateOf(AuthMode.PASSWORD)
    var password by mutableStateOf("")
    var sshKeyId by mutableStateOf<String?>(null)
    var keys by mutableStateOf<List<SshKey>>(emptyList())
    var saving by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    private var originalPassword: String? = null
    private var originalKey: String? = null
    private var originalPassphrase: String? = null

    /** Loads selectable managed keys and existing identity fields once. */
    fun load() {
        if (loaded) return
        viewModelScope.launch {
            keys = container.sshKeyRepo.all()
            val id = identityId ?: run { loaded = true; return@launch }
            val identity = container.identityRepo.get(id) ?: run { loaded = true; return@launch }
            isNew = false
            nickname = identity.nickname
            username = identity.username
            val pwd = container.identityRepo.passwordOf(identity)
            originalPassword = pwd
            originalKey = container.identityRepo.privateKeyOf(identity)
            originalPassphrase = container.identityRepo.keyPassphraseOf(identity)
            password = pwd ?: ""
            sshKeyId = identity.sshKeyId
            authMode = if (!identity.sshKeyId.isNullOrBlank()) AuthMode.KEY else AuthMode.PASSWORD
            loaded = true
        }
    }

    /** Validates required fields and persists the identity with computed secret edits. */
    fun save(onSaved: () -> Unit) {
        if (saving) return
        if (nickname.isBlank()) {
            error = container.context.getString(R.string.identity_name_required)
            return
        }
        if (username.isBlank()) {
            error = container.context.getString(R.string.identity_username_required)
            return
        }
        if (authMode == AuthMode.KEY && sshKeyId.isNullOrBlank()) {
            error = container.context.getString(R.string.identity_select_key_required)
            return
        }
        saving = true
        error = null
        viewModelScope.launch {
            try {
                val passwordEdit: SecretEdit
                val keyEdit: SecretEdit
                val passEdit: SecretEdit
                if (authMode == AuthMode.PASSWORD) {
                    passwordEdit = when {
                        password.isEmpty() && originalPassword != null -> SecretEdit.Clear
                        password == originalPassword -> SecretEdit.Unchanged
                        password.isEmpty() -> SecretEdit.Clear
                        else -> SecretEdit.Set(password)
                    }
                    keyEdit = if (originalKey != null) SecretEdit.Clear else SecretEdit.Unchanged
                    passEdit = if (originalPassphrase != null) SecretEdit.Clear else SecretEdit.Unchanged
                } else {
                    passwordEdit = if (originalPassword != null) SecretEdit.Clear else SecretEdit.Unchanged
                    keyEdit = if (originalKey != null) SecretEdit.Clear else SecretEdit.Unchanged
                    passEdit = if (originalPassphrase != null) SecretEdit.Clear else SecretEdit.Unchanged
                }
                val identity = Identity(
                    id = identityId ?: UUID.randomUUID().toString(),
                    nickname = nickname.trim(),
                    username = username.trim(),
                    sshKeyId = sshKeyId.takeIf { authMode == AuthMode.KEY },
                    snippetId = null,
                )
                container.identityRepo.save(identity, passwordEdit, keyEdit, passEdit)
                saving = false
                onSaved()
            } catch (e: Throwable) {
                saving = false
                error = e.message ?: container.context.getString(R.string.common_save_failed)
            }
        }
    }
}

/**
 * Lists authentication identities with create, edit, and delete actions.
 *
 * Each identity stores a name, username, and either a password or a managed SSH key. The
 * edit dialog hides key options in password mode and uses the term key rather than private
 * key in descriptions.
 */
@Composable
fun IdentitiesScreen(onBack: () -> Unit) {
    val vm = containerViewModel { IdentitiesViewModel(it) }
    val identities by vm.identities.collectAsState()
    val keys by vm.keys.collectAsState()
    var deleteTarget by remember { mutableStateOf<Identity?>(null) }

    var showDialog by remember { mutableStateOf(false) }
    var dialogIdentityId by remember { mutableStateOf<String?>(null) }
    var dialogSession by remember { mutableStateOf(0) }

    fun openNew() {
        dialogIdentityId = null
        dialogSession += 1
        showDialog = true
    }

    fun openEdit(id: String) {
        dialogIdentityId = id
        dialogSession += 1
        showDialog = true
    }

    Scaffold(
        topBar = { RiceTopBar(title = stringResource(R.string.identity_title), onBack = onBack) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { openNew() },
                shape = MaterialTheme.shapes.large,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.identity_new))
            }
        },
    ) { padding ->
        if (identities.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                TonalIcon(
                    Icons.Default.Person,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    size = 88,
                )
                Spacer(Modifier.height(20.dp))
                Text(stringResource(R.string.identity_empty), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.identity_empty_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(identities, key = { it.id }) { identity ->
                    var menu by remember(identity.id) { mutableStateOf(false) }
                    RiceCard(modifier = Modifier.clickable { openEdit(identity.id) }) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TonalIcon(Icons.Default.Key)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    identity.displayName,
                                    fontWeight = FontWeight.Medium,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val parts = mutableListOf<String>()
                                if (identity.username.isNotBlank()) parts.add(identity.username)
                                if (identity.hasPassword) parts.add(stringResource(R.string.identity_password))
                                if (identity.hasPrivateKey) {
                                    parts.add(stringResource(R.string.identity_key))
                                    identity.sshKeyId?.let { keys[it] }?.let { key -> parts.add(sshKeyTypeLabel(key)) }
                                }
                                Text(
                                    parts.joinToString(" · ").ifEmpty { stringResource(R.string.identity_no_credentials) },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box {
                                IconButton(onClick = { menu = true }) {
                                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.identity_menu))
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.common_edit)) }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menu = false; openEdit(identity.id) })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.common_delete)) }, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { menu = false; deleteTarget = identity })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDialog) {
        IdentityDialog(
            sessionKey = dialogSession,
            identityId = dialogIdentityId,
            onDismiss = { showDialog = false },
            onSaved = { showDialog = false },
        )
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = stringResource(R.string.identity_delete),
            message = stringResource(R.string.identity_delete_confirm, target.displayName),
            confirmText = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = { vm.delete(target.id); deleteTarget = null },
            onDismiss = { deleteTarget = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
/** Modal editor for an identity, exposing name and username plus password or key selection. */
private fun IdentityDialog(
    sessionKey: Int,
    identityId: String?,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val vm = containerViewModel(key = "identity-dialog-${identityId ?: "new"}-$sessionKey") {
        IdentityFormViewModel(it, identityId)
    }
    LaunchedEffect(Unit) { vm.load() }

    var passwordVisible by remember { mutableStateOf(false) }
    var keyMenu by remember { mutableStateOf(false) }
    val selectedKey = vm.keys.firstOrNull { it.id == vm.sshKeyId }

    Dialog(
        onDismissRequest = { if (!vm.saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .padding(horizontal = 20.dp)
                .imePadding(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            if (!vm.loaded) {
                Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TonalIcon(Icons.Default.Person, size = 52)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(if (vm.isNew) R.string.identity_add else R.string.identity_edit),
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(2.dp))

                    OutlinedTextField(
                        value = vm.nickname,
                        onValueChange = { vm.nickname = it; vm.error = null },
                        label = { RequiredLabel(stringResource(R.string.identity_name)) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.extraSmall,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = vm.username,
                        onValueChange = { vm.username = it; vm.error = null },
                        label = { RequiredLabel(stringResource(R.string.common_username)) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.extraSmall,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        val modes = listOf(AuthMode.PASSWORD, AuthMode.KEY)
                        modes.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = vm.authMode == mode,
                                onClick = {
                                    vm.authMode = mode
                                    vm.error = null
                                },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                                icon = {
                                    Icon(
                                        if (mode == AuthMode.PASSWORD) Icons.Default.Lock else Icons.Default.Key,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                            ) {
                                Text(stringResource(if (mode == AuthMode.PASSWORD) R.string.identity_password else R.string.identity_key), maxLines = 1)
                            }
                        }
                    }

                    if (vm.authMode == AuthMode.PASSWORD) {
                        OutlinedTextField(
                            value = vm.password,
                            onValueChange = { vm.password = it; vm.error = null },
                            label = { Text(stringResource(R.string.identity_password_optional)) },
                            singleLine = true,
                            shape = MaterialTheme.shapes.extraSmall,
                            modifier = Modifier.fillMaxWidth(),
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = stringResource(if (passwordVisible) R.string.common_hide_password else R.string.common_show_password),
                                    )
                                }
                            },
                        )
                    } else {
                        Box(Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = selectedKey?.let { sshKeyDisplayName(it) } ?: stringResource(R.string.identity_no_key_selected),
                                onValueChange = {},
                                readOnly = true,
                                label = { RequiredLabel(stringResource(R.string.identity_select_ssh_key)) },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.ArrowDropDown,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                shape = MaterialTheme.shapes.extraSmall,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                    focusedLabelColor = MaterialTheme.colorScheme.primary,
                                    unfocusedLabelColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                    unfocusedTextColor = if (selectedKey != null) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Box(
                                Modifier
                                    .matchParentSize()
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .clickable { keyMenu = true },
                            )
                            DropdownMenu(expanded = keyMenu, onDismissRequest = { keyMenu = false }) {
                                if (vm.keys.isEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.keys_empty)) },
                                        enabled = false,
                                        onClick = {},
                                    )
                                } else {
                                    vm.keys.forEach { key ->
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(sshKeyDisplayName(key), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(
                                                        sshKeySummary(key),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                    )
                                                }
                                            },
                                            onClick = {
                                                vm.sshKeyId = key.id
                                                vm.error = null
                                                keyMenu = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (vm.error != null) {
                        Text(
                            vm.error!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            enabled = !vm.saving,
                        ) { Text(stringResource(R.string.common_cancel)) }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { vm.save(onSaved) },
                            enabled = !vm.saving,
                        ) {
                            if (vm.saving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.common_save))
                        }
                    }
                }
            }
        }
    }
}
