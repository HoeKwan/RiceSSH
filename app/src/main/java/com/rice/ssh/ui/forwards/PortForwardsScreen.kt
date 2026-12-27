package com.rice.ssh.ui.forwards

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R
import com.rice.ssh.ui.common.portForwardDescription

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ForwardMode
import com.rice.ssh.data.PortForward
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.TonalIcon
import com.rice.ssh.ui.common.containerViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * List state for port forwards belonging to one connection.
 *
 * Exposes the owning connection and a filtered observable list of its forward rules, and
 * forwards delete and duplicate actions to the repository.
 */
class PortForwardsViewModel(private val container: AppContainer, private val connectionId: String) : ViewModel() {
    /** Owning connection metadata for the subtitle. */
    var connection by mutableStateOf<Connection?>(null)
        private set

    /** Port-forward rules attached to [connectionId]. */
    val forwards: StateFlow<List<PortForward>> = container.portForwardRepo.portForwards
        .map { all -> all.filter { it.connectionId == connectionId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            connection = container.connectionRepo.get(connectionId)
        }
    }

    /** Deletes the forward with [id]. */
    fun delete(id: String) {
        viewModelScope.launch { container.portForwardRepo.delete(id) }
    }

    /** Creates a copy of the forward with [id]. */
    fun duplicate(id: String) {
        viewModelScope.launch { container.portForwardRepo.duplicate(id) }
    }
}

/**
 * Lists port forwards for a connection with add, edit, duplicate, delete, and browser-open actions.
 *
 * The row menu opens the local forward address in a browser for local and SOCKS forwards,
 * copies the endpoint, duplicates or edits the rule, and confirms deletion.
 */
@Composable
fun PortForwardsScreen(
    connectionId: String,
    onBack: () -> Unit,
    onNew: (String) -> Unit,
    onEdit: (String) -> Unit,
) {
    val vm = containerViewModel(key = "forwards-$connectionId") { PortForwardsViewModel(it, connectionId) }
    val forwards by vm.forwards.collectAsState()
    var deleteTarget by remember { mutableStateOf<PortForward?>(null) }
    val connectionName = vm.connection?.displayName
    val context = LocalContext.current

    Scaffold(
        topBar = {
            RiceTopBar(
                title = stringResource(R.string.pf_title),
                subtitle = connectionName,
                onBack = onBack,
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { onNew(connectionId) },
                shape = MaterialTheme.shapes.large,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.pf_new))
            }
        },
    ) { padding ->
        if (forwards.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                TonalIcon(
                    Icons.Default.SwapHoriz,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.primary,
                    size = 88,
                )
                Spacer(Modifier.height(20.dp))
                Text(stringResource(R.string.pf_empty), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.pf_empty_desc),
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
                items(forwards, key = { it.id }) { forward ->
                    var menu by remember(forward.id) { mutableStateOf(false) }
                    RiceCard(modifier = Modifier.clickable { onEdit(forward.id) }) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TonalIcon(
                                when (forward.mode) {
                                    ForwardMode.LOCAL -> Icons.Default.SwapHoriz
                                    ForwardMode.REMOTE -> Icons.AutoMirrored.Filled.KeyboardArrowRight
                                    ForwardMode.SOCKS -> Icons.Default.Lock
                                },
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    forward.name.ifBlank { portForwardDescription(forward, connectionName) },
                                    fontWeight = FontWeight.Medium,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val mode = when (forward.mode) {
                                    ForwardMode.LOCAL -> stringResource(R.string.pf_local)
                                    ForwardMode.REMOTE -> stringResource(R.string.pf_remote)
                                    ForwardMode.SOCKS -> "SOCKS"
                                }
                                Text(
                                    "$mode · ${portForwardDescription(forward, connectionName)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box {
                                IconButton(onClick = { menu = true }) {
                                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.pf_menu))
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.common_edit)) }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menu = false; onEdit(forward.id) })
                                    if (forward.mode == ForwardMode.LOCAL) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.pf_open_browser)) },
                                            leadingIcon = { Icon(Icons.Default.OpenInBrowser, null) },
                                            onClick = {
                                                menu = false
                                                try {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:${forward.localPort}"))
                                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                    )
                                                } catch (_: Throwable) {}
                                            },
                                        )
                                    }
                                    DropdownMenuItem(text = { Text(stringResource(R.string.common_copy)) }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) }, onClick = { menu = false; vm.duplicate(forward.id) })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.common_delete)) }, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { menu = false; deleteTarget = forward })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = stringResource(R.string.pf_delete),
            message = stringResource(R.string.pf_delete_confirm, target.name.ifBlank { portForwardDescription(target, connectionName) }),
            confirmText = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = { vm.delete(target.id); deleteTarget = null },
            onDismiss = { deleteTarget = null },
        )
    }
}
