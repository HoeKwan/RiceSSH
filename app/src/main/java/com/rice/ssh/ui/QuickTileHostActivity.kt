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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceDialog
import com.rice.ssh.ui.common.RiceTheme
import com.rice.ssh.ui.common.connectionSubtitle
import kotlinx.coroutines.launch

/**
 * Dialog-styled host picker for the Quick Settings control-center tile.
 *
 * Opened from tile preferences on long press or directly when tapping a tile without a selected
 * host. Selecting an entry stores the connection ID locally, requests a tile refresh, and closes
 * the dialog.
 */
class QuickTileHostActivity : ComponentActivity() {

    /** Initializes the translucent dialog UI and observes saved connections and selection. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as RiceApp).container
        setContent {
            val settings by container.prefs.settings.collectAsState(initial = null)
            val connections by container.connectionRepo.connections.collectAsState(initial = emptyList())
            val selectedId by container.prefs.quickTileConnectionId.collectAsState(initial = null)
            RiceTheme(darkThemeSetting = settings?.darkTheme ?: AppSettings.DARK_SYSTEM) {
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
                    if (connections.isEmpty()) {
                        Text(
                            stringResource(R.string.tile_pick_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            connections.forEach { connection ->
                                val selected = connection.id == selectedId
                                RiceCard(
                                    modifier = Modifier.clickable {
                                        lifecycleScope.launch {
                                            container.prefs.setQuickTileConnectionId(connection.id)
                                            RiceTileService.requestUpdate(this@QuickTileHostActivity)
                                            finish()
                                        }
                                    },
                                    containerColor = if (selected) {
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
                                            val endpoint = if (connection.type == ConnectionType.LOCAL) {
                                                connectionSubtitle(connection)
                                            } else {
                                                "${connectionSubtitle(connection)} · ${connection.address}:${connection.port}"
                                            }
                                            Text(
                                                endpoint,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (selected) {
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
}
