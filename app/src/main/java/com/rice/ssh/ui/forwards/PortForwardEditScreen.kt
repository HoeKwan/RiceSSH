package com.rice.ssh.ui.forwards

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionGroup
import com.rice.ssh.data.ForwardMode
import com.rice.ssh.data.PortForward
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.FieldLabel
import com.rice.ssh.ui.common.FormSection
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.SelectField
import com.rice.ssh.ui.common.TextInput
import com.rice.ssh.ui.common.ToastEffect
import com.rice.ssh.ui.common.containerViewModel
import kotlinx.coroutines.launch

/**
 * Editor state for creating or updating a port-forward rule.
 *
 * Loads selectable non-local connections and an existing rule when editing, validates ports by
 * forwarding mode, and persists or deletes the rule. Local and SOCKS listeners must use
 * unprivileged local ports; remote listeners accept any valid port.
 */
class PortForwardEditViewModel(
    private val container: AppContainer,
    private val forwardId: String?,
    private val presetConnectionId: String? = null,
) : ViewModel() {
    /** True once initial loading has started. */
    var loaded by mutableStateOf(false)
    /** True while creating a new rule. */
    var isNew by mutableStateOf(forwardId == null)
    /** Optional rule display name. */
    var name by mutableStateOf("")
    /** Connection that hosts the SSH tunnel. */
    var connectionId by mutableStateOf<String?>(null)
    /** Forwarding direction or SOCKS proxy mode. */
    var mode by mutableStateOf(ForwardMode.LOCAL)
    /** Remote target host for local forwards or local target host for remote forwards. */
    var host by mutableStateOf("127.0.0.1")
    /** Local listener or target port text. */
    var localPort by mutableStateOf("")
    /** Remote target or listener port text. */
    var remotePort by mutableStateOf("")
    /** Eligible SSH-capable connections. */
    var connections by mutableStateOf<List<Connection>>(emptyList())
    /** Validation or persistence error shown as a toast. */
    var error by mutableStateOf<String?>(null)
    /** Set when the editor should navigate back. */
    var saved by mutableStateOf(false)

    /** Loads the rule and selectable connections once, applying preset connection defaults. */
    fun load() {
        if (loaded) return
        loaded = true
        viewModelScope.launch {
            connections = container.connectionRepo.all().filter { it.type != com.rice.ssh.data.ConnectionType.LOCAL }
            val forward = container.portForwardRepo.get(forwardId)
            if (forward != null) {
                isNew = false
                name = forward.name
                connectionId = forward.connectionId
                mode = forward.mode
                host = forward.host
                localPort = forward.localPort.toString()
                remotePort = forward.remotePort.toString()
            } else if (!presetConnectionId.isNullOrBlank()) {
                connectionId = presetConnectionId
            } else if (connections.size == 1) {
                connectionId = connections.first().id
            }
        }
    }

    /** Validates the current mode and persists the rule, setting [error] on failure. */
    fun save() {
        val connId = connectionId
        if (connId.isNullOrBlank()) { error = container.context.getString(R.string.pf_conn_required); return }
        val lp = localPort.toIntOrNull()
        val rp = remotePort.toIntOrNull()
        when (mode) {
            ForwardMode.LOCAL -> {
                if (lp == null || lp !in 1024..65535) { error = container.context.getString(R.string.pf_local_port_high); return }
                if (host.isBlank()) { error = container.context.getString(R.string.pf_remote_host_required); return }
                if (rp == null || rp !in 1..65535) { error = container.context.getString(R.string.pf_remote_port_range); return }
            }
            ForwardMode.REMOTE -> {
                if (lp == null || lp !in 1..65535) { error = container.context.getString(R.string.pf_remote_port_range); return }
                if (host.isBlank()) { error = container.context.getString(R.string.pf_local_host_required); return }
                if (rp == null || rp !in 1..65535) { error = container.context.getString(R.string.pf_local_port_range); return }
            }
            ForwardMode.SOCKS -> {
                if (lp == null || lp !in 1024..65535) { error = container.context.getString(R.string.pf_local_port_high); return }
            }
        }
        val forward = PortForward(
            id = forwardId ?: java.util.UUID.randomUUID().toString(),
            name = name.trim(),
            connectionId = connId,
            mode = mode,
            host = if (mode == ForwardMode.SOCKS) "127.0.0.1" else host.trim(),
            localPort = lp ?: 0,
            remotePort = if (mode == ForwardMode.SOCKS) 0 else (rp ?: 0),
        )
        viewModelScope.launch {
            container.portForwardRepo.save(forward)
            saved = true
        }
    }

    /** Deletes the existing rule and signals completion. */
    fun delete() {
        val id = forwardId ?: return
        viewModelScope.launch {
            container.portForwardRepo.delete(id)
            saved = true
        }
    }
}

/**
 * Compose screen for creating or editing a port-forward rule.
 *
 * Provides connection selection, forwarding mode segmented control, host/port fields,
 * save and delete actions, and confirmation for deletion.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PortForwardEditScreen(
    forwardId: String?,
    presetConnectionId: String? = null,
    onBack: () -> Unit,
    onSaved: () -> Unit,
) {
    val vm = containerViewModel(key = "forward-${forwardId ?: "new"}-${presetConnectionId ?: ""}") {
        PortForwardEditViewModel(it, forwardId, presetConnectionId)
    }
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(vm.saved) { if (vm.saved) onSaved() }
    ToastEffect(vm.error) { vm.error = null }
    var confirmDelete by remember { mutableStateOf(false) }
    val owner = vm.connections.firstOrNull { it.id == vm.connectionId }

    Scaffold(
        topBar = {
            RiceTopBar(
                title = stringResource(if (vm.isNew) R.string.pf_new else R.string.pf_edit),
                onBack = onBack,
                actions = {
                    TextButton(onClick = { vm.save() }, modifier = Modifier.padding(end = 4.dp)) { Text(stringResource(R.string.common_save)) }
                    if (!vm.isNew) {
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.common_delete), tint = MaterialTheme.colorScheme.error)
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            FormSection(stringResource(R.string.pf_basic), icon = Icons.Default.Link) {
                TextInput(stringResource(R.string.common_name), vm.name, { vm.name = it }, hint = stringResource(R.string.pf_name_hint))
                FieldLabel(stringResource(R.string.pf_via))
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                owner?.displayName ?: stringResource(R.string.pf_no_connection),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            if (owner != null) {
                                Text(
                                    "${owner.address}:${owner.port}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                FieldLabel(stringResource(R.string.pf_type))
                val modes = listOf(ForwardMode.LOCAL, ForwardMode.REMOTE, ForwardMode.SOCKS)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = vm.mode == mode,
                            onClick = { vm.mode = mode },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                            icon = {},
                        ) {
                            Text(
                                when (mode) {
                                    ForwardMode.LOCAL -> stringResource(R.string.pf_local)
                                    ForwardMode.REMOTE -> stringResource(R.string.pf_remote)
                                    ForwardMode.SOCKS -> "SOCKS"
                                },
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            FormSection(stringResource(R.string.pf_params), icon = Icons.Default.SwapHoriz) {
                when (vm.mode) {
                    ForwardMode.LOCAL -> {
                        TextInput(stringResource(R.string.pf_remote_host), vm.host, { vm.host = it }, hint = stringResource(R.string.pf_remote_host_hint))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TextInput(
                                stringResource(R.string.pf_local_port),
                                vm.localPort,
                                { vm.localPort = it.filter { c -> c.isDigit() } },
                                modifier = Modifier.weight(1f),
                                hint = "≥1024",
                                keyboardType = KeyboardType.Number,
                            )
                            TextInput(
                                stringResource(R.string.pf_remote_port),
                                vm.remotePort,
                                { vm.remotePort = it.filter { c -> c.isDigit() } },
                                modifier = Modifier.weight(1f),
                                hint = "1-65535",
                                keyboardType = KeyboardType.Number,
                            )
                        }
                    }
                    ForwardMode.REMOTE -> {
                        TextInput(stringResource(R.string.pf_local_host), vm.host, { vm.host = it }, hint = stringResource(R.string.pf_local_host_hint))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TextInput(
                                stringResource(R.string.pf_remote_port),
                                vm.localPort,
                                { vm.localPort = it.filter { c -> c.isDigit() } },
                                modifier = Modifier.weight(1f),
                                hint = "1-65535",
                                keyboardType = KeyboardType.Number,
                            )
                            TextInput(
                                stringResource(R.string.pf_local_port),
                                vm.remotePort,
                                { vm.remotePort = it.filter { c -> c.isDigit() } },
                                modifier = Modifier.weight(1f),
                                hint = "1-65535",
                                keyboardType = KeyboardType.Number,
                            )
                        }
                    }
                    ForwardMode.SOCKS -> {
                        TextInput(
                            stringResource(R.string.pf_local_port),
                            vm.localPort,
                            { vm.localPort = it.filter { c -> c.isDigit() } },
                            hint = stringResource(R.string.pf_socks_hint),
                            keyboardType = KeyboardType.Number,
                        )
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.pf_delete),
            message = stringResource(R.string.pf_delete_single_confirm),
            confirmText = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = { confirmDelete = false; vm.delete() },
            onDismiss = { confirmDelete = false },
        )
    }
}
