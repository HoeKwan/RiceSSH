package com.rice.ssh.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.rice.ssh.R
import com.rice.ssh.RiceApp
import com.rice.ssh.data.AppSettings
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.service.RiceTileService
import com.rice.ssh.ssh.SessionState
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceDialog
import com.rice.ssh.ui.common.RiceTheme
import kotlinx.coroutines.launch

/**
 * Expanded control-center panel for the RiceSSH Quick Settings tile.
 *
 * Opened by tapping the tile. Shows the currently selected host with a connect/disconnect action
 * and lists saved hosts for switching the tile target. Selecting a host stores its ID locally,
 * requests a tile refresh, and closes the panel.
 */
class QuickTileHostActivity : ComponentActivity() {

    /** Initializes the translucent dialog UI and observes hosts and session states. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as RiceApp).container
        setContent {
            val settings by container.prefs.settings.collectAsState(initial = null)
            val connections by container.connectionRepo.connections.collectAsState(initial = emptyList())
            val selectedId by container.prefs.quickTileConnectionId.collectAsState(initial = null)
            val sessionStates by remember(container) {
                RiceTileService.sessionStatesFlow(container)
            }.collectAsState(initial = emptyList())
            RiceTheme(darkThemeSetting = settings?.darkTheme ?: AppSettings.DARK_SYSTEM) {
                val selected = connections.firstOrNull { it.id == selectedId }
                val matchingStates = sessionStates
                    .filter { selected != null && it.first == selected.id }
                    .map { it.second }
                val runningState = matchingStates.firstOrNull { it == SessionState.CONNECTED }
                    ?: matchingStates.firstOrNull { it == SessionState.CONNECTING || it == SessionState.AUTHENTICATING }
                val displayState = runningState ?: matchingStates.lastOrNull()
                RiceDialog(
                    icon = Icons.Default.Terminal,
                    title = stringResource(R.string.tile_pick_title),
                    onDismissRequest = { finish() },
                    confirmButton = {
                        TextButton(onClick = { finish() }) {
                            Text(stringResource(R.string.common_cancel))
                        }
                    },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 440.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (selected != null) {
                            RiceCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            selected.displayName,
                                            fontWeight = FontWeight.Medium,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            endpointLabel(selected.type, selected.address, selected.port),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            stringResource(
                                                when (displayState) {
                                                    SessionState.CONNECTED -> R.string.tile_connected
                                                    SessionState.CONNECTING, SessionState.AUTHENTICATING -> R.string.tile_connecting
                                                    SessionState.FAILED -> R.string.tile_connect_failed
                                                    SessionState.DISCONNECTED, null -> R.string.tile_disconnected
                                                },
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (runningState != null) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Button(
                                        onClick = {
                                            lifecycleScope.launch {
                                                RiceTileService.toggleSession(applicationContext, selected)
                                                RiceTileService.requestUpdate(this@QuickTileHostActivity)
                                                finish()
                                            }
                                        },
                                    ) {
                                        Text(
                                            stringResource(
                                                if (runningState != null) R.string.tile_action_disconnect else R.string.tile_action_connect,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                        if (connections.isEmpty()) {
                            Text(
                                stringResource(R.string.tile_pick_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            if (selected != null) {
                                Text(
                                    stringResource(R.string.tile_change_host),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp, start = 2.dp),
                                )
                            }
                            connections.forEach { connection ->
                                val isSelected = connection.id == selectedId
                                RiceCard(
                                    modifier = Modifier.clickable {
                                        lifecycleScope.launch {
                                            container.prefs.setQuickTileConnectionId(connection.id)
                                            RiceTileService.requestUpdate(this@QuickTileHostActivity)
                                            finish()
                                        }
                                    },
                                    containerColor = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                connection.displayName,
                                                fontWeight = FontWeight.Medium,
                                                style = MaterialTheme.typography.bodyLarge,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                endpointLabel(connection.type, connection.address, connection.port),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (isSelected) {
                                            Spacer(Modifier.width(8.dp))
                                            Box {
                                                Icon(
                                                    Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Formats a host's protocol and endpoint for display in the panel. */
    private fun endpointLabel(type: ConnectionType, address: String, port: Int): String {
        return when (type) {
            ConnectionType.LOCAL -> getString(R.string.type_local_device)
            ConnectionType.SSH -> "SSH · $address:$port"
            ConnectionType.MOSH -> "Mosh · $address:$port"
            ConnectionType.TELNET -> "Telnet · $address:$port"
        }
    }
}
