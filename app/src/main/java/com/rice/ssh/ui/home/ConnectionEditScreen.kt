package com.rice.ssh.ui.home

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R
import com.rice.ssh.ui.common.connectionTypeLabel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.data.BackspaceMode
import com.rice.ssh.data.CommandCatalog
import com.rice.ssh.data.CommandCategory
import com.rice.ssh.data.CommandEntry
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionGroup
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.data.Identity
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.FieldLabel
import com.rice.ssh.ui.common.FormSection
import com.rice.ssh.ui.common.RiceDialog
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.SelectField
import com.rice.ssh.ui.common.TextInput
import com.rice.ssh.ui.common.ToastEffect
import com.rice.ssh.ui.common.containerViewModel
import kotlinx.coroutines.launch

/**
 * Editor state for creating or updating a saved connection.
 *
 * Holds transport type, address, port, identity, jump host, script, MOSH command, backspace
 * mode, and group assignments. Switching transport type updates default ports without
 * clobbering custom values; saving validates protocol-specific fields and persists group
 * membership.
 */
class ConnectionEditViewModel(
    private val container: AppContainer,
    private val connectionId: String?,
    private val presetAddress: String? = null,
    private val presetPort: Int? = null,
    private val presetNickname: String? = null,
) : ViewModel() {
    /** True once initial loading has started. */
    var loaded by mutableStateOf(false)
    /** True while creating a new connection. */
    var isNew by mutableStateOf(connectionId == null)
    /** Display name or label for the connection. */
    var nickname by mutableStateOf("")
    /** Host name or IP address; blank for local connections. */
    var address by mutableStateOf("")
    /** Port text, unused for local connections. */
    var port by mutableStateOf("22")
    /** Selected transport protocol. */
    var type by mutableStateOf(ConnectionType.SSH)
    /** Selected identity for SSH or Mosh connections. */
    var identityId by mutableStateOf<String?>(null)
    /** Optional SSH jump-host connection ID. */
    var viaId by mutableStateOf<String?>(null)
    /** Optional script run after connecting. */
    var snippetId by mutableStateOf<String?>(null)
    /** Optional remote command used instead of the default mosh-server invocation. */
    var moshCommand by mutableStateOf("")
    /** Backspace byte convention for the session. */
    var backspaceMode by mutableStateOf(BackspaceMode.DEFAULT)
    /** IDs of groups containing this connection. */
    var selectedGroups by mutableStateOf(setOf<String>())
    /** Category identifiers assigned to this connection for the terminal command menu. */
    var snippetCategories by mutableStateOf<Set<String>>(emptySet())

    /** Identities selectable for authentication. */
    var identities by mutableStateOf<List<Identity>>(emptyList())
    /** Connections selectable as jump hosts or duplicates. */
    var allConnections by mutableStateOf<List<Connection>>(emptyList())
    /** Built-in and custom commands selectable to run after connect. */
    var commandEntries by mutableStateOf<List<CommandEntry>>(emptyList())
    /** User-created command categories available for assignment. */
    var customCategories by mutableStateOf<List<CommandCategory>>(emptyList())
    /** Groups selectable for membership. */
    var groups by mutableStateOf<List<ConnectionGroup>>(emptyList())
    /** Validation or persistence error shown as a toast. */
    var error by mutableStateOf<String?>(null)
    /** Set when the editor should navigate back. */
    var saved by mutableStateOf(false)

    /** Loads reference data and an existing connection once. */
    fun load() {
        if (loaded) return
        loaded = true
        viewModelScope.launch {
            identities = container.identityRepo.all()
            customCategories = container.snippetRepo.allCustomCategories()
            val customSnippets = container.snippetRepo.all().map { snippet ->
                CommandEntry(
                    id = snippet.id,
                    name = snippet.name,
                    content = snippet.content,
                    categoryId = snippet.categoryId,
                    description = snippet.description.ifBlank { null },
                    builtIn = false,
                )
            }
            commandEntries = CommandCatalog.builtInEntries() + customSnippets
            groups = container.connectionRepo.allGroups()
            allConnections = container.connectionRepo.all()
            if (connectionId != null) {
                val conn = container.connectionRepo.get(connectionId)
                if (conn != null) {
                    isNew = false
                    nickname = conn.nickname
                    address = conn.address
                    port = conn.port.toString()
                    type = conn.type
                    identityId = conn.identityId
                    viaId = conn.viaId
                    snippetId = conn.snippetId
                    moshCommand = conn.moshCommand ?: ""
                    backspaceMode = conn.backspaceMode
                    selectedGroups = container.connectionRepo.groupIdsFor(conn.id).toSet()
                    snippetCategories = conn.snippetCategories
                }
            } else {
                isNew = true
                type = ConnectionType.SSH
                presetAddress?.takeIf { it.isNotBlank() }?.let { address = it }
                presetPort?.takeIf { it in 1..65535 }?.let { port = it.toString() }
                presetNickname?.takeIf { it.isNotBlank() }?.let { nickname = it }
            }
        }
    }

    /** Switches transport type and updates the default port when appropriate. */
    fun selectType(newType: ConnectionType) {
        if (newType == type) return
        val oldDefault = type.defaultPort
        type = newType
        if (newType == ConnectionType.LOCAL) {
            if (port.toIntOrNull() == oldDefault || port.isBlank()) port = ""
        } else if (port.toIntOrNull() == oldDefault || port.isBlank()) {
            port = newType.defaultPort.toString()
        }
    }

    /** Creates a group in the background and selects it. */
    fun createGroup(name: String) {
        viewModelScope.launch {
            val group = container.connectionRepo.createGroup(name.trim())
            groups = container.connectionRepo.allGroups()
            selectedGroups = selectedGroups + group.id
        }
    }

    /** Validates and persists the connection and its group memberships. */
    fun save() {
        val t = type
        val addr = address.trim()
        val parsedPort = if (t == ConnectionType.LOCAL) 0 else port.toIntOrNull()
        if (t != ConnectionType.LOCAL) {
            if (addr.isBlank()) { error = container.context.getString(R.string.conn_host_required); return }
            if (parsedPort == null || parsedPort !in 1..65535) { error = container.context.getString(R.string.conn_port_range); return }
        }
        if (t == ConnectionType.MOSH) {
            if (addr.isBlank()) { error = container.context.getString(R.string.conn_host_required); return }
        }
        if (viaId != null && viaId == connectionId) { error = container.context.getString(R.string.conn_via_self); return }
        val conn = Connection(
            id = connectionId ?: java.util.UUID.randomUUID().toString(),
            nickname = nickname.trim(),
            address = addr,
            port = parsedPort ?: 0,
            type = t,
            identityId = if (t == ConnectionType.SSH || t == ConnectionType.MOSH) identityId else null,
            viaId = if (t == ConnectionType.SSH || t == ConnectionType.MOSH) viaId else null,
            snippetId = snippetId,
            moshCommand = if (t == ConnectionType.MOSH) moshCommand.trim().takeIf { it.isNotBlank() } else null,
            backspaceMode = backspaceMode,
            snippetCategories = snippetCategories,
        )
        viewModelScope.launch {
            try {
                val result = container.connectionRepo.save(conn)
                container.connectionRepo.setGroups(result.id, selectedGroups)
                saved = true
            } catch (e: Throwable) {
                error = e.message ?: container.context.getString(R.string.common_save_failed)
            }
        }
    }

    /** Deletes the existing connection and signals completion. */
    fun delete() {
        val id = connectionId ?: return
        viewModelScope.launch {
            container.connectionRepo.delete(id)
            saved = true
        }
    }
}

/**
 * Compose form for creating or editing a saved connection.
 *
 * Includes transport selector, basic endpoint fields, authentication and jump-host pickers
 * for SSH/Mosh, optional script selection, new-group dialog, backspace options, and a
 * delete action available through the overflow menu when editing.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ConnectionEditScreen(
    connectionId: String?,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    presetAddress: String? = null,
    presetPort: Int? = null,
    presetNickname: String? = null,
) {
    val vmKey = connectionId?.let { "conn-$it" }
        ?: "conn-new:${presetAddress.orEmpty()}:${presetPort ?: 0}:${presetNickname.orEmpty()}"
    val vm = containerViewModel(key = vmKey) {
        ConnectionEditViewModel(it, connectionId, presetAddress, presetPort, presetNickname)
    }
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(vm.saved) { if (vm.saved) onSaved() }
    ToastEffect(vm.error) { vm.error = null }

    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var newGroupDialog by remember { mutableStateOf(false) }
    var identityMenu by remember { mutableStateOf(false) }
    var viaMenu by remember { mutableStateOf(false) }
    var snippetMenu by remember { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val chinese = remember(configuration) { configuration.locales[0].language.startsWith("zh") }

    Scaffold(
        topBar = {
            RiceTopBar(
                title = stringResource(if (vm.isNew) R.string.conn_new else R.string.conn_edit),
                onBack = onBack,
                actions = {
                    TextButton(onClick = { vm.save() }, modifier = Modifier.padding(end = 4.dp)) { Text(stringResource(R.string.common_save)) }
                    if (!vm.isNew) {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.common_more)) }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.conn_delete), color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; confirmDelete = true },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            FormSection(stringResource(R.string.conn_basic), icon = Icons.Default.Link) {
                val types = listOf(ConnectionType.SSH, ConnectionType.MOSH, ConnectionType.TELNET, ConnectionType.LOCAL)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    types.forEachIndexed { index, t ->
                        SegmentedButton(
                            selected = vm.type == t,
                            onClick = { vm.selectType(t) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = types.size),
                            icon = {},
                        ) { Text(connectionTypeLabel(t), maxLines = 1) }
                    }
                }
                TextInput(stringResource(R.string.common_name), vm.nickname, { vm.nickname = it }, hint = stringResource(R.string.conn_name_hint))
                if (vm.type != ConnectionType.LOCAL) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextInput(stringResource(R.string.conn_address), vm.address, { vm.address = it }, modifier = Modifier.weight(1f), hint = stringResource(R.string.conn_address_hint))
                        TextInput(
                            stringResource(R.string.conn_port),
                            vm.port,
                            { vm.port = it.filter { ch -> ch.isDigit() } },
                            modifier = Modifier.width(96.dp),
                            keyboardType = KeyboardType.Number,
                        )
                    }
                    if (vm.type == ConnectionType.SSH || vm.type == ConnectionType.MOSH) {
                        Box {
                            val identity = vm.identities.firstOrNull { it.id == vm.identityId }
                            SelectField(
                                label = stringResource(R.string.conn_identity),
                                value = identity?.let { "${it.displayName}${if (it.username.isNotBlank()) " (${it.username})" else ""}" },
                                placeholder = stringResource(R.string.conn_identity_none),
                                onClick = { identityMenu = true },
                            )
                            DropdownMenu(expanded = identityMenu, onDismissRequest = { identityMenu = false }) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.conn_identity_none)) }, onClick = { vm.identityId = null; identityMenu = false })
                                vm.identities.forEach { item ->
                                    DropdownMenuItem(
                                        text = { Text("${item.displayName}${if (item.username.isNotBlank()) " (${item.username})" else ""}") },
                                        onClick = { vm.identityId = item.id; identityMenu = false },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(R.string.conn_local_desc),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            FormSection(stringResource(R.string.conn_more_options), icon = Icons.Default.Tune) {
                if (vm.type == ConnectionType.SSH || vm.type == ConnectionType.MOSH) {
                    Box {
                        SelectField(
                            label = stringResource(R.string.conn_via),
                            value = vm.allConnections.firstOrNull { it.id == vm.viaId }?.displayName,
                            placeholder = stringResource(R.string.conn_none),
                            onClick = { viaMenu = true },
                        )
                        DropdownMenu(expanded = viaMenu, onDismissRequest = { viaMenu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.conn_none)) }, onClick = { vm.viaId = null; viaMenu = false })
                            vm.allConnections.filter { it.id != connectionId && it.type == ConnectionType.SSH }.forEach { conn ->
                                DropdownMenuItem(text = { Text("${conn.displayName} (${conn.address})") }, onClick = { vm.viaId = conn.id; viaMenu = false })
                            }
                        }
                    }
                }
                if (vm.type == ConnectionType.MOSH) {
                    TextInput(stringResource(R.string.conn_mosh_command), vm.moshCommand, { vm.moshCommand = it }, hint = "mosh-server new -s -l LANG=en_US.UTF-8")
                }
                Box {
                    SelectField(
                        label = stringResource(R.string.conn_startup_snippet),
                        value = vm.commandEntries.firstOrNull { it.id == vm.snippetId }?.displayName,
                        placeholder = stringResource(R.string.conn_none),
                        onClick = { snippetMenu = true },
                    )
                    DropdownMenu(expanded = snippetMenu, onDismissRequest = { snippetMenu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.conn_none)) }, onClick = { vm.snippetId = null; snippetMenu = false })
                        vm.commandEntries.forEach { entry ->
                            DropdownMenuItem(
                                text = { Text(entry.displayName) },
                                onClick = { vm.snippetId = entry.id; snippetMenu = false },
                            )
                        }
                    }
                }
                FieldLabel(stringResource(R.string.conn_command_categories))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = vm.snippetCategories.isEmpty(),
                        onClick = { vm.snippetCategories = emptySet() },
                        label = { Text(stringResource(R.string.conn_none)) },
                    )
                    CommandCatalog.combinedCategories(vm.customCategories).forEach { category ->
                        FilterChip(
                            selected = category.id in vm.snippetCategories,
                            onClick = {
                                vm.snippetCategories = if (category.id in vm.snippetCategories) {
                                    vm.snippetCategories - category.id
                                } else {
                                    vm.snippetCategories + category.id
                                }
                            },
                            label = { Text(CommandCatalog.categoryName(category.id, chinese, vm.customCategories)) },
                        )
                    }
                }
                if (vm.type != ConnectionType.LOCAL) {
                    FieldLabel(stringResource(R.string.conn_backspace))
                    val modes = listOf(BackspaceMode.DEFAULT, BackspaceMode.LEGACY)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        modes.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = vm.backspaceMode == mode,
                                onClick = { vm.backspaceMode = mode },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                                icon = {},
                            ) { Text(stringResource(if (mode == BackspaceMode.DEFAULT) R.string.conn_backspace_default else R.string.conn_backspace_legacy), maxLines = 1) }
                        }
                    }
                }
                FieldLabel(stringResource(R.string.conn_group))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.groups.forEach { group ->
                        FilterChip(
                            selected = group.id in vm.selectedGroups,
                            onClick = {
                                vm.selectedGroups = if (group.id in vm.selectedGroups) vm.selectedGroups - group.id else vm.selectedGroups + group.id
                            },
                            label = { Text(group.name) },
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = { newGroupDialog = true },
                        label = { Text(stringResource(R.string.home_new_group)) },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.padding(0.dp)) },
                    )
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.conn_delete),
            message = stringResource(R.string.conn_delete_confirm),
            confirmText = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = { confirmDelete = false; vm.delete() },
            onDismiss = { confirmDelete = false },
        )
    }
    if (newGroupDialog) {
        var name by remember { mutableStateOf("") }
        RiceDialog(
            icon = Icons.Default.Folder,
            title = stringResource(R.string.home_new_group),
            onDismissRequest = { newGroupDialog = false },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = { vm.createGroup(name); newGroupDialog = false }) { Text(stringResource(R.string.common_create)) }
            },
            dismissButton = { TextButton(onClick = { newGroupDialog = false }) { Text(stringResource(R.string.common_cancel)) } },
        ) {
            TextInput(stringResource(R.string.home_group_name), name, { name = it })
        }
    }
}
