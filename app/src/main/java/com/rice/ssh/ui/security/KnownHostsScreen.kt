package com.rice.ssh.ui.security

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.data.HostKey
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.TonalIcon
import com.rice.ssh.ui.common.containerViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Observable list of trusted SSH host keys with single-item and bulk deletion. */
class KnownHostsViewModel(private val container: AppContainer) : ViewModel() {
    /** Trusted host keys ordered by the repository. */
    val hostKeys: StateFlow<List<HostKey>> = container.hostKeyRepo.hostKeys
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Removes trust for one host key identifier. */
    fun delete(key: String) {
        viewModelScope.launch { container.hostKeyRepo.remove(key) }
    }

    /** Removes all trusted host keys. */
    fun clearAll() {
        viewModelScope.launch { container.hostKeyRepo.clearAll() }
    }
}

/**
 * Lists trusted SSH host keys with fingerprint, algorithm, and added date.
 *
 * Supports deleting one key or clearing all keys from the top-bar menu, with confirmation
 * dialogs for destructive actions.
 */
@Composable
fun KnownHostsScreen(onBack: () -> Unit) {
    val vm = containerViewModel { KnownHostsViewModel(it) }
    val hostKeys by vm.hostKeys.collectAsState()
    var overflowOpen by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<HostKey?>(null) }
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }

    Scaffold(
        topBar = {
            RiceTopBar(
                title = stringResource(R.string.kh_title),
                onBack = onBack,
                actions = {
                    Box {
                        IconButton(onClick = { overflowOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.common_more))
                        }
                        DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.common_clear_all)) },
                                leadingIcon = { Icon(Icons.Default.Delete, null) },
                                enabled = hostKeys.isNotEmpty(),
                                onClick = { overflowOpen = false; confirmClear = true },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (hostKeys.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                TonalIcon(
                    Icons.Default.VerifiedUser,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.primary,
                    size = 88,
                )
                Spacer(Modifier.height(20.dp))
                Text(stringResource(R.string.kh_empty), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.kh_empty_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(hostKeys, key = { it.key }) { hostKey ->
                    RiceCard {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TonalIcon(
                                Icons.Default.Computer,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                size = 44,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    hostKey.key,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Medium,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    hostKey.keyType,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    stringResource(R.string.kh_fingerprint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    hostKey.fingerprint,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    stringResource(R.string.kh_first_seen, dateFormat.format(Date(hostKey.modified))),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { deleteTarget = hostKey }) {
                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.kh_delete_title), tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { key ->
        ConfirmDialog(
            title = stringResource(R.string.kh_delete_title),
            message = stringResource(R.string.kh_delete_confirm, key.key),
            confirmText = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = { vm.delete(key.key); deleteTarget = null },
            onDismiss = { deleteTarget = null },
        )
    }
    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.kh_clear_title),
            message = stringResource(R.string.kh_clear_confirm),
            confirmText = stringResource(R.string.common_clear_action),
            destructive = true,
            onConfirm = { vm.clearAll(); confirmClear = false },
            onDismiss = { confirmClear = false },
        )
    }
}
