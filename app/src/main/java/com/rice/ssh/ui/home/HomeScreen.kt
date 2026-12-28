package com.rice.ssh.ui.home

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R
import com.rice.ssh.ui.common.connectionSubtitle
import com.rice.ssh.ui.common.connectionTypeLabel

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rice.ssh.data.AppSettings
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionGroup
import com.rice.ssh.data.ConnectionType
import com.rice.ssh.ssh.DiscoveredSshHost
import com.rice.ssh.ssh.ParsedConnectionUri
import com.rice.ssh.ssh.SessionState
import com.rice.ssh.ssh.TermSession
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceDialog
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.TextInput
import com.rice.ssh.ui.common.TonalIcon
import com.rice.ssh.ui.common.containerViewModel
import sh.calvin.reorderable.ReorderableColumn
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** Stable LazyColumn key prefix for a reorderable group block. */
private const val GROUP_ITEM_KEY_PREFIX = "group-block-"

/** Identifies the entity awaiting deletion confirmation on the home screen. */
private sealed interface HomeDeleteTarget {
    data class Conn(val item: Connection) : HomeDeleteTarget
    data class Group(val item: ConnectionGroup) : HomeDeleteTarget
}

/**
 * Primary dashboard listing terminal sessions, quick connection, saved hosts, and groups.
 *
 * Provides a quick-connect field for `user@host:port`, grouped and ungrouped host cards with
 * per-item actions (connect, edit, duplicate, group, port forwards, delete), session rows
 * with disconnect/reconnect/remove actions, folder creation and rename, and navigation to
 * identities, keys, known hosts, scripts, and settings.
 */
@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    onOpenIdentities: () -> Unit,
    onOpenSshKeys: () -> Unit,
    onOpenKnownHosts: () -> Unit,
    onOpenSnippets: () -> Unit,
    onNewConnection: () -> Unit,
    onEditConnection: (String) -> Unit,
    onOpenPortForwards: (String) -> Unit,
    onOpenTerminal: (connectionId: String) -> Unit,
    onQuickConnect: (ParsedConnectionUri) -> Unit,
    onOpenSession: (sessionKey: String) -> Unit,
    onReconnectSession: (sessionKey: String) -> Unit,
) {
    val vm = containerViewModel { HomeViewModel(it) }
    val connections by vm.connections.collectAsState()
    val groups by vm.groups.collectAsState()
    val memberships by vm.memberships.collectAsState()
    val sessions by vm.sessions.collectAsState()
    val settings by vm.settings.collectAsState()
    val settingsLoaded by vm.settingsLoaded.collectAsState()
    val lanHosts by vm.lanHosts.collectAsState()
    val lanScanning by vm.lanScanning.collectAsState()
    val lastConnected by vm.lastConnected.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current

    var quickText by remember { mutableStateOf("") }
    var quickError by remember { mutableStateOf<String?>(null) }
    var saveQuick by remember { mutableStateOf(false) }
    var quickExpanded by remember { mutableStateOf(true) }
    var overflowOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var collapsedGroups by remember { mutableStateOf(setOf<String>()) }
    var deleteTarget by remember { mutableStateOf<HomeDeleteTarget?>(null) }
    var terminateTarget by remember { mutableStateOf<TermSession?>(null) }
    var newGroupDialog by remember { mutableStateOf(false) }
    var editGroupTarget by remember { mutableStateOf<ConnectionGroup?>(null) }
    var showLanIntro by remember { mutableStateOf(false) }
    var connectDiscovered by remember { mutableStateOf<DiscoveredSshHost?>(null) }
    var groupDragOrder by remember { mutableStateOf<List<String>?>(null) }
    var draggingGroupId by remember { mutableStateOf<String?>(null) }
    var connectionDragging by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(settingsLoaded, settings.lanDiscoveryEnabled) {
        if (!settingsLoaded) return@LaunchedEffect
        if (settings.lanDiscoveryEnabled) vm.startLanDiscovery() else vm.stopLanDiscovery()
    }
    DisposableEffect(Unit) {
        onDispose { vm.stopLanDiscovery() }
    }
    LaunchedEffect(settingsLoaded, settings.lanDiscoveryEnabled, settings.lanDiscoveryIntroSeen) {
        if (settingsLoaded && settings.lanDiscoveryEnabled && !settings.lanDiscoveryIntroSeen) showLanIntro = true
    }

    fun submitQuick() {
        if (quickText.isBlank()) return
        val parsed = vm.parseQuickInput(quickText.trim())
        if (parsed == null) {
            quickError = context.getString(R.string.home_quick_placeholder)
        } else if (saveQuick) {
            vm.saveQuickConnection(parsed) { id ->
                if (id != null) onOpenTerminal(id) else onQuickConnect(parsed)
            }
        } else {
            onQuickConnect(parsed)
        }
    }

    val lanMatchedIds = remember(connections, lanHosts) {
        connections.filter { conn -> conn.type == ConnectionType.SSH && lanHosts.any { it.matches(conn) } }
            .map { it.id }
            .toSet()
    }
    val discoveryHosts = remember(lanHosts, connections) {
        lanHosts.filter { host -> connections.none { it.type == ConnectionType.SSH && host.matches(it) } }
    }

    val byGroup = remember(memberships) { memberships.groupBy({ it.second }, { it.first }) }
    val groupedIds = remember(memberships) { memberships.map { it.first }.toSet() }
    val sortMode = settings.hostSortMode
    val sortedGroups = remember(groups, byGroup, lastConnected, sortMode) {
        sortGroups(groups, byGroup, lastConnected, sortMode)
    }
    val displayedGroups = remember(sortedGroups, groupDragOrder) {
        val order = groupDragOrder
        if (order == null) sortedGroups else {
            val byId = sortedGroups.associateBy { it.id }
            order.mapNotNull { byId[it] }
        }
    }
    LaunchedEffect(sortedGroups, sortMode, groupDragOrder) {
        val order = groupDragOrder ?: return@LaunchedEffect
        if (sortMode == AppSettings.HOST_SORT_CUSTOM && sortedGroups.map { it.id } == order) {
            groupDragOrder = null
        }
    }
    val ungrouped = remember(connections, groupedIds) { connections.filter { it.id !in groupedIds } }
    val sortedUngrouped = remember(ungrouped, sortMode, lastConnected) {
        sortConnections(ungrouped, sortMode, lastConnected)
    }
    val groupConnections = remember(connections, groups, byGroup, sortMode, lastConnected) {
        groups.associate { group ->
            group.id to sortConnections(
                connections.filter { it.id in byGroup[group.id].orEmpty() },
                sortMode,
                lastConnected,
            )
        }
    }
    val currentDisplayedGroupIds by rememberUpdatedState(displayedGroups.map { it.id })
    // The group header and its host card share one stable LazyColumn item so reordering
    // translates the complete block without desynchronising the header from its hosts.
    val groupReorderState = rememberReorderableLazyListState(
        lazyListState = listState,
        scrollThresholdPadding = PaddingValues(bottom = 96.dp),
    ) { from, to ->
        // Only group header keys are reorderable targets; move the dragged group next to the target.
        val fromId = groupIdFromItemKey(from.key)
        val toId = groupIdFromItemKey(to.key)
        if (fromId != null && toId != null && fromId != toId) {
            val order = groupDragOrder ?: currentDisplayedGroupIds
            val fromIndex = order.indexOf(fromId)
            val toIndex = order.indexOf(toId)
            if (fromIndex >= 0 && toIndex >= 0) {
                val updated = order.toMutableList()
                updated.removeAt(fromIndex)
                val targetIndex = updated.indexOf(toId)
                if (targetIndex >= 0) {
                    updated.add(if (fromIndex < toIndex) targetIndex + 1 else targetIndex, fromId)
                    if (updated != order) groupDragOrder = updated
                }
            }
        }
    }
    val hasHosts = connections.isNotEmpty() || groups.isNotEmpty()

    Scaffold(
        topBar = {
            RiceTopBar(
                title = "RiceSSH",
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.home_settings))
                    }
                    Box {
                        IconButton(onClick = { overflowOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.common_more))
                        }
                        DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.home_new_group)) },
                                leadingIcon = { Icon(Icons.Default.CreateNewFolder, null) },
                                onClick = { overflowOpen = false; newGroupDialog = true },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.home_scripts)) },
                                leadingIcon = { Icon(Icons.Default.Bolt, null) },
                                onClick = { overflowOpen = false; onOpenSnippets() },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.home_identities)) },
                                leadingIcon = { Icon(Icons.Default.Key, null) },
                                onClick = { overflowOpen = false; onOpenIdentities() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.home_keys)) },
                                leadingIcon = { Icon(Icons.Default.Key, null) },
                                onClick = { overflowOpen = false; onOpenSshKeys() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.home_known_hosts)) },
                                leadingIcon = { Icon(Icons.Default.VerifiedUser, null) },
                                onClick = { overflowOpen = false; onOpenKnownHosts() },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNewConnection,
                shape = MaterialTheme.shapes.large,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.home_new_host))
            }
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            userScrollEnabled = draggingGroupId == null && !connectionDragging,
            modifier = Modifier.fillMaxSize().padding(padding).imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

            item(key = "quick") {
                RiceCard {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable { quickExpanded = !quickExpanded }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TonalIcon(
                                Icons.Default.Bolt,
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.primary,
                                size = 40,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                stringResource(R.string.home_quick_connect),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = stringResource(if (quickExpanded) R.string.common_collapse else R.string.common_expand),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.rotate(if (quickExpanded) 180f else 0f),
                            )
                        }
                        AnimatedVisibility(visible = quickExpanded) {
                            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                                OutlinedTextField(
                                    value = quickText,
                                    onValueChange = { quickText = it; quickError = null },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    placeholder = { Text(stringResource(R.string.home_quick_placeholder)) },
                                    isError = quickError != null,
                                    shape = MaterialTheme.shapes.medium,
                                    textStyle = MaterialTheme.typography.bodyLarge,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(onGo = { submitQuick() }),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    ),
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    stringResource(R.string.home_quick_example),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 4.dp),
                                )
                                if (quickError != null) {
                                    Text(
                                        quickError!!,
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable { saveQuick = !saveQuick }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = saveQuick, onCheckedChange = null)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        stringResource(R.string.home_quick_save),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                Button(
                                    onClick = { submitQuick() },
                                    enabled = quickText.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth().height(48.dp),
                                    shape = MaterialTheme.shapes.large,
                                ) {
                                    Icon(Icons.Default.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.common_connect))
                                }
                            }
                        }
                    }
                }
            }


            if (settings.lanDiscoveryEnabled) {
                item(key = "lan-discovery") {
                    LanDiscoverySection(
                        hosts = discoveryHosts,
                        scanning = lanScanning,
                        onRefresh = { vm.restartLanDiscovery() },
                        onInfo = { showLanIntro = true },
                        onConnect = { connectDiscovered = it },
                        onSave = {
                            vm.saveDiscoveredHost(it)
                            Toast.makeText(context, R.string.home_lan_saved, Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }

            if (sessions.isNotEmpty()) {
                item(key = "sessions-header") {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, top = 4.dp)) {
                        Icon(Icons.Default.Computer, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text(
                            stringResource(R.string.home_sessions),
                            modifier = Modifier.padding(start = 8.dp),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                item(key = "sessions-card") {
                    RiceCard {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            sessions.forEachIndexed { index, session ->
                                if (index > 0) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                    )
                                }
                                SessionRow(
                                    session = session,
                                    onOpen = { onOpenSession(session.sessionKey) },
                                    onReconnect = { onReconnectSession(session.sessionKey) },
                                    onDisconnect = { terminateTarget = session },
                                    onRemove = { vm.removeFinished(session.sessionKey) },
                                )
                            }
                        }
                    }
                }
            }


            item(key = "hosts-header") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp),
                ) {
                    Icon(Icons.Default.Dns, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(
                        stringResource(R.string.home_hosts),
                        modifier = Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.weight(1f))
                    Box {
                        IconButton(onClick = { sortMenuOpen = true }) {
                            Icon(
                                Icons.Default.Sort,
                                contentDescription = stringResource(R.string.home_sort),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                            val sortOptions = listOf(
                                AppSettings.HOST_SORT_NAME to R.string.home_sort_name,
                                AppSettings.HOST_SORT_RECENT_CONNECTED to R.string.home_sort_recent_connected,
                                AppSettings.HOST_SORT_RECENT_ADDED to R.string.home_sort_recent_added,
                                AppSettings.HOST_SORT_CUSTOM to R.string.home_sort_custom,
                            )
                            sortOptions.forEach { (mode, labelRes) ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(labelRes)) },
                                    leadingIcon = {
                                        if (sortMode == mode) {
                                            Icon(Icons.Default.Check, contentDescription = null)
                                        } else {
                                            Spacer(Modifier.size(24.dp))
                                        }
                                    },
                                    onClick = {
                                        sortMenuOpen = false
                                        groupDragOrder = null
                                        vm.setHostSortMode(mode)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (!hasHosts) {
                item(key = "empty") { EmptyHosts() }
            } else {
                displayedGroups.forEach { group ->
                    val items = groupConnections[group.id].orEmpty()
                    val collapsed = group.id in collapsedGroups
                    val itemKey = "$GROUP_ITEM_KEY_PREFIX${group.id}"
                    item(key = itemKey) {
                        val latestDisplayedIds by rememberUpdatedState(displayedGroups.map { it.id })
                        val latestSortedIds by rememberUpdatedState(sortedGroups.map { it.id })
                        ReorderableItem(state = groupReorderState, key = itemKey) { isDragging ->
                            val liftProgress by animateFloatAsState(
                                targetValue = if (isDragging) 1f else 0f,
                                animationSpec = tween(durationMillis = if (isDragging) 120 else 180),
                                label = "groupDragLift",
                            )
                            val dragShape = remember { RoundedCornerShape(14.dp) }
                            val dragColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            Column(Modifier.fillMaxWidth()) {
                                GroupHeader(
                                    name = group.name,
                                    count = items.size,
                                    collapsed = collapsed,
                                    onToggle = {
                                        collapsedGroups = if (group.id in collapsedGroups) collapsedGroups - group.id else collapsedGroups + group.id
                                    },
                                    onEdit = { editGroupTarget = group },
                                    onDelete = { deleteTarget = HomeDeleteTarget.Group(group) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .longPressDraggableHandle(
                                            onDragStarted = {
                                                groupDragOrder = latestDisplayedIds
                                                draggingGroupId = group.id
                                            },
                                            onDragStopped = {
                                                draggingGroupId = null
                                                val order = groupDragOrder
                                                if (order != null && order != latestSortedIds) {
                                                    vm.reorderGroups(order)
                                                } else {
                                                    groupDragOrder = null
                                                }
                                            },
                                        )
                                        .graphicsLayer {
                                            val scale = 1f + 0.01f * liftProgress
                                            scaleX = scale
                                            scaleY = scale
                                        }
                                        .background(
                                            color = dragColor.copy(alpha = liftProgress),
                                            shape = dragShape,
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(
                                                alpha = 0.55f * liftProgress,
                                            ),
                                            shape = dragShape,
                                        ),
                                )
                                if (!collapsed && items.isNotEmpty()) {
                                    Spacer(Modifier.height(12.dp))
                                    HostGroupCard(
                                        connections = items,
                                        lanActiveIds = lanMatchedIds,
                                        onConnect = { onOpenTerminal(it.id) },
                                        onEdit = { onEditConnection(it.id) },
                                        onForwards = { onOpenPortForwards(it.id) },
                                        onDuplicate = { vm.duplicateConnection(it.id) },
                                        onDelete = { deleteTarget = HomeDeleteTarget.Conn(it) },
                                        onReorder = { vm.reorderConnections(it) },
                                        onDraggingChanged = { connectionDragging = it },
                                    )
                                }
                            }
                        }
                    }
                }

                if (sortedUngrouped.isNotEmpty()) {
                    if (groups.isNotEmpty()) {
                        val collapsed = "ungrouped" in collapsedGroups
                        item(key = "ungrouped-block") {
                            Column(Modifier.fillMaxWidth().animateItem()) {
                                GroupHeader(
                                    name = stringResource(R.string.home_ungrouped),
                                    count = sortedUngrouped.size,
                                    collapsed = collapsed,
                                    onToggle = {
                                        collapsedGroups = if (collapsed) collapsedGroups - "ungrouped" else collapsedGroups + "ungrouped"
                                    },
                                    onEdit = null,
                                    onDelete = null,
                                )
                                if (!collapsed) {
                                    Spacer(Modifier.height(12.dp))
                                    HostGroupCard(
                                        connections = sortedUngrouped,
                                        lanActiveIds = lanMatchedIds,
                                        onConnect = { onOpenTerminal(it.id) },
                                        onEdit = { onEditConnection(it.id) },
                                        onForwards = { onOpenPortForwards(it.id) },
                                        onDuplicate = { vm.duplicateConnection(it.id) },
                                        onDelete = { deleteTarget = HomeDeleteTarget.Conn(it) },
                                        onReorder = { vm.reorderConnections(it) },
                                        onDraggingChanged = { connectionDragging = it },
                                    )
                                }
                            }
                        }
                    } else {
                        item(key = "all-hosts") {
                            Box(Modifier.animateItem()) {
                                HostGroupCard(
                                    connections = sortedUngrouped,
                                    lanActiveIds = lanMatchedIds,
                                    onConnect = { onOpenTerminal(it.id) },
                                    onEdit = { onEditConnection(it.id) },
                                    onForwards = { onOpenPortForwards(it.id) },
                                    onDuplicate = { vm.duplicateConnection(it.id) },
                                    onDelete = { deleteTarget = HomeDeleteTarget.Conn(it) },
                                    onReorder = { vm.reorderConnections(it) },
                                    onDraggingChanged = { connectionDragging = it },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        when (target) {
            is HomeDeleteTarget.Conn -> ConfirmDialog(
                title = stringResource(R.string.home_delete_host),
                message = stringResource(R.string.home_delete_host_confirm, target.item.displayName),
                confirmText = stringResource(R.string.common_delete),
                destructive = true,
                onConfirm = { vm.deleteConnection(target.item.id); deleteTarget = null },
                onDismiss = { deleteTarget = null },
            )
            is HomeDeleteTarget.Group -> ConfirmDialog(
                title = stringResource(R.string.home_delete_group),
                message = stringResource(R.string.home_delete_group_confirm, target.item.name),
                confirmText = stringResource(R.string.common_delete),
                destructive = true,
                onConfirm = { vm.deleteGroup(target.item.id); deleteTarget = null },
                onDismiss = { deleteTarget = null },
            )
        }
    }

    terminateTarget?.let { target ->
        ConfirmDialog(
            title = stringResource(R.string.home_disconnect_confirm_title),
            message = stringResource(R.string.home_disconnect_confirm, target.connection.displayName),
            confirmText = stringResource(R.string.home_disconnect),
            destructive = true,
            onConfirm = {
                vm.disconnect(target.sessionKey)
                terminateTarget = null
            },
            onDismiss = { terminateTarget = null },
        )
    }

    editGroupTarget?.let { target ->
        var name by remember(target.id) { mutableStateOf(target.name) }
        RiceDialog(
            icon = Icons.Default.Edit,
            title = stringResource(R.string.home_edit_group),
            onDismissRequest = { editGroupTarget = null },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = { vm.renameGroup(target.id, name); editGroupTarget = null },
                ) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = { TextButton(onClick = { editGroupTarget = null }) { Text(stringResource(R.string.common_cancel)) } },
        ) {
            TextInput(stringResource(R.string.home_group_name), name, { name = it }, hint = stringResource(R.string.home_group_name_hint))
        }
    }
    if (newGroupDialog) {
        var name by remember { mutableStateOf("") }
        RiceDialog(
            icon = Icons.Default.Folder,
            title = stringResource(R.string.home_new_group),
            onDismissRequest = { newGroupDialog = false },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = { vm.createGroup(name); newGroupDialog = false },
                ) { Text(stringResource(R.string.common_create)) }
            },
            dismissButton = { TextButton(onClick = { newGroupDialog = false }) { Text(stringResource(R.string.common_cancel)) } },
        ) {
            TextInput(stringResource(R.string.home_group_name), name, { name = it }, hint = stringResource(R.string.home_group_name_hint))
        }
    }

    connectDiscovered?.let { host ->
        var username by remember(host) { mutableStateOf("root") }
        RiceDialog(
            icon = Icons.Default.Dns,
            title = stringResource(R.string.home_lan_connect_title),
            onDismissRequest = { connectDiscovered = null },
            confirmButton = {
                TextButton(
                    enabled = username.isNotBlank(),
                    onClick = {
                        val user = username.trim()
                        connectDiscovered = null
                        onQuickConnect(ParsedConnectionUri(ConnectionType.SSH, host.address, host.port, user, null))
                    },
                ) { Text(stringResource(R.string.common_connect)) }
            },
            dismissButton = { TextButton(onClick = { connectDiscovered = null }) { Text(stringResource(R.string.common_cancel)) } },
        ) {
            Text(host.displayName, style = MaterialTheme.typography.titleMedium)
            Text(
                host.endpoint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            TextInput(stringResource(R.string.common_username), username, { username = it })
        }
    }

    if (showLanIntro) {
        LanDiscoveryIntroDialog(
            onDismiss = {
                showLanIntro = false
                vm.markLanDiscoveryIntroSeen()
            },
        )
    }
}

@Composable
/** Placeholder shown when no saved connections exist. */
private fun EmptyHosts() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 36.dp, bottom = 16.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TonalIcon(
            Icons.Default.Computer,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.primary,
            size = 84,
        )
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.home_empty_host), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.home_empty_host_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
/** Header row for a collapsible group with name, count, and group actions menu. */
private fun GroupHeader(
    name: String,
    count: Int,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth().height(52.dp).clickable(onClick = onToggle).padding(start = 4.dp, end = 0.dp, top = 4.dp, bottom = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TonalIcon(
            if (collapsed) Icons.Default.Folder else Icons.Default.FolderOpen,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            size = 32,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Text(
                "$count",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        if (onEdit != null || onDelete != null) {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.home_group_menu), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (onEdit != null) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.home_edit_group)) }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menu = false; onEdit() })
                    }
                    if (onDelete != null) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.home_delete_group)) }, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { menu = false; onDelete() })
                    }
                }
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
        Icon(
            Icons.Default.KeyboardArrowDown,
            contentDescription = stringResource(if (collapsed) R.string.common_expand else R.string.common_collapse),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp).rotate(if (collapsed) -90f else 0f),
        )
    }
}

@Composable
/** Card container grouping the host rows and actions for a single group or ungrouped section. */
private fun HostGroupCard(
    connections: List<Connection>,
    lanActiveIds: Set<String>,
    onConnect: (Connection) -> Unit,
    onEdit: (Connection) -> Unit,
    onForwards: (Connection) -> Unit,
    onDuplicate: (Connection) -> Unit,
    onDelete: (Connection) -> Unit,
    onReorder: (List<String>) -> Unit,
    onDraggingChanged: (Boolean) -> Unit,
) {
    var localOrder by remember { mutableStateOf<List<String>?>(null) }
    val displayed = localOrder?.let { order ->
        val byId = connections.associateBy { it.id }
        order.mapNotNull { byId[it] }
    } ?: connections
    LaunchedEffect(connections) {
        val order = localOrder ?: return@LaunchedEffect
        val currentIds = connections.map { it.id }
        if (currentIds == order || currentIds.toSet() != order.toSet()) {
            localOrder = null
        }
    }
    RiceCard {
        val dragShape = remember { RoundedCornerShape(14.dp) }
        val dragColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ReorderableColumn(
            list = displayed,
            onSettle = { fromIndex, toIndex ->
                // The library settles the visual offset before invoking this callback, so committing
                // the new order now keeps every row in place without a post-drop jump.
                val current = displayed
                if (fromIndex != toIndex && fromIndex in current.indices && toIndex in current.indices) {
                    val next = current.map { it.id }.toMutableList()
                    val moved = next.removeAt(fromIndex)
                    next.add(toIndex, moved)
                    localOrder = next
                    if (next != connections.map { it.id }) onReorder(next)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { index, conn, isDragging ->
            val liftProgress by animateFloatAsState(
                targetValue = if (isDragging) 1f else 0f,
                animationSpec = tween(durationMillis = if (isDragging) 120 else 180),
                label = "connectionDragLift",
            )
            Box(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val scale = 1f + 0.01f * liftProgress
                            scaleX = scale
                            scaleY = scale
                        }
                        .background(
                            color = dragColor.copy(alpha = liftProgress),
                            shape = dragShape,
                        )
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(
                                alpha = 0.55f * liftProgress,
                            ),
                            shape = dragShape,
                        ),
                ) {
                    ConnectionRow(
                        conn = conn,
                        lanActive = conn.id in lanActiveIds,
                        onClick = { onConnect(conn) },
                        onEdit = { onEdit(conn) },
                        onForwards = { onForwards(conn) },
                        onDuplicate = { onDuplicate(conn) },
                        onDelete = { onDelete(conn) },
                        dragModifier = Modifier.longPressDraggableHandle(
                            onDragStarted = { onDraggingChanged(true) },
                            onDragStopped = { onDraggingChanged(false) },
                        ),
                    )
                }
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .padding(start = 68.dp, end = 16.dp)
                            .alpha((1f - liftProgress).coerceIn(0f, 1f)),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    )
                }
            }
        }
    }
}
@Composable
/** Row displaying one saved connection with protocol icon, title, subtitle, and overflow menu. */
private fun ConnectionRow(
    conn: Connection,
    lanActive: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onForwards: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    dragModifier: Modifier = Modifier,
) {
    var menu by remember(conn.id) { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth()
            .height(64.dp)
            .then(dragModifier)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(42.dp).clip(CircleShape).background(colorFor(conn.type)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                conn.displayName.take(1).uppercase(),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    conn.displayName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                if (lanActive) {
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xFFDDF3E4),
                    ) {
                        Text(
                            stringResource(R.string.home_lan_active),
                            color = Color(0xFF1B7F3B),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            val detail = when (conn.type) {
                ConnectionType.LOCAL -> stringResource(R.string.type_local_device)
                ConnectionType.SSH -> "${conn.address}:${conn.port}"
                else -> "${conn.address}:${conn.port} · ${connectionTypeLabel(conn.type)}"
            }
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.home_host_menu), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.common_edit)) }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menu = false; onEdit() })
                if (conn.type != ConnectionType.LOCAL) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.home_port_forwards)) }, leadingIcon = { Icon(Icons.Default.SwapHoriz, null) }, onClick = { menu = false; onForwards() })
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.common_copy)) }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) }, onClick = { menu = false; onDuplicate() })
                DropdownMenuItem(text = { Text(stringResource(R.string.common_delete)) }, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

/** Returns the accent colour associated with a transport type. */
fun colorFor(type: ConnectionType): Color = when (type) {
    ConnectionType.SSH -> Color(0xFF4655C4)
    ConnectionType.MOSH -> Color(0xFF6D4FD8)
    ConnectionType.LOCAL -> Color(0xFF4B5563)
    ConnectionType.TELNET -> Color(0xFFC0560B)
}

/**
 * Sorts connections according to the selected host list sort mode.
 *
 * Name, recent-connected, and recent-added modes use deterministic name/address tie-breakers.
 * Custom mode preserves the persisted sort order and treats unset positions as trailing entries.
 */
private fun sortConnections(
    list: List<Connection>,
    mode: Int,
    lastConnected: Map<String, Long>,
): List<Connection> {
    val byName = compareBy<Connection>({ it.displayName.lowercase() }, { it.address.lowercase() })
    return when (mode) {
        AppSettings.HOST_SORT_RECENT_CONNECTED ->
            list.sortedWith(compareByDescending<Connection> { lastConnected[it.id] ?: 0L }.then(byName))
        AppSettings.HOST_SORT_RECENT_ADDED ->
            list.sortedWith(compareByDescending<Connection> { it.created }.then(byName))
        AppSettings.HOST_SORT_CUSTOM ->
            list.sortedWith(compareBy<Connection> { if (it.sortOrder > 0) it.sortOrder else Int.MAX_VALUE }.then(byName))
        else -> list.sortedWith(byName)
    }
}

/**
 * Sorts groups according to the selected host list sort mode.
 *
 * Recent-connected uses the newest connection timestamp among each group's members; recent-added
 * uses the group's creation time; custom mode uses the persisted group sort order.
 */
private fun sortGroups(
    groups: List<ConnectionGroup>,
    byGroup: Map<String, List<String>>,
    lastConnected: Map<String, Long>,
    mode: Int,
): List<ConnectionGroup> {
    val byName = compareBy<ConnectionGroup> { it.name.lowercase() }
    return when (mode) {
        AppSettings.HOST_SORT_RECENT_CONNECTED ->
            groups.sortedWith(
                compareByDescending<ConnectionGroup> { group ->
                    byGroup[group.id].orEmpty().maxOfOrNull { lastConnected[it] ?: 0L } ?: 0L
                }.then(byName)
            )
        AppSettings.HOST_SORT_RECENT_ADDED ->
            groups.sortedWith(compareByDescending<ConnectionGroup> { it.created }.then(byName))
        AppSettings.HOST_SORT_CUSTOM ->
            groups.sortedWith(compareBy<ConnectionGroup> { if (it.sortOrder > 0) it.sortOrder else Int.MAX_VALUE }.then(byName))
        else -> groups.sortedWith(byName)
    }
}

/** Returns the group ID encoded in a reorderable group list item key, if any. */
private fun groupIdFromItemKey(key: Any?): String? =
    (key as? String)?.takeIf { it.startsWith(GROUP_ITEM_KEY_PREFIX) }?.removePrefix(GROUP_ITEM_KEY_PREFIX)
@Composable
/** Row showing a session with title, endpoint, state indicator, and open/reconnect/disconnect/remove actions. */
private fun SessionRow(
    session: TermSession,
    onOpen: () -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRemove: () -> Unit,
) {
    val state by session.state.collectAsState()
    val title by session.title.collectAsState()
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (state.first) {
            SessionState.CONNECTING, SessionState.AUTHENTICATING ->
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            SessionState.CONNECTED -> Box(Modifier.size(12.dp).clip(CircleShape).background(Color(0xFF2FA463)))
            else -> Icon(Icons.Default.StopCircle, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(
                when (state.first) {
                    SessionState.CONNECTING -> stringResource(R.string.home_status_connecting)
                    SessionState.AUTHENTICATING -> stringResource(R.string.home_status_authenticating)
                    SessionState.CONNECTED -> connectionSubtitle(session.connection)
                    SessionState.DISCONNECTED -> state.second?.let { stringResource(R.string.home_status_disconnected_detail, it) } ?: stringResource(R.string.home_status_disconnected)
                    SessionState.FAILED -> stringResource(R.string.home_status_failed, state.second ?: stringResource(R.string.common_unknown_error))
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (session.isRunning) {
            IconButton(onClick = onDisconnect) {
                Icon(Icons.Default.StopCircle, contentDescription = stringResource(R.string.home_disconnect), tint = MaterialTheme.colorScheme.error)
            }
        } else {
            IconButton(onClick = onReconnect) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.term_reconnect),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_close), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
/** Card listing SSH servers discovered on the local network via mDNS. */
private fun LanDiscoverySection(
    hosts: List<DiscoveredSshHost>,
    scanning: Boolean,
    onRefresh: () -> Unit,
    onInfo: () -> Unit,
    onConnect: (DiscoveredSshHost) -> Unit,
    onSave: (DiscoveredSshHost) -> Unit,
) {
    RiceCard(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TonalIcon(Icons.Default.Wifi, size = 40)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.home_lan_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
                if (scanning) {
                    Text(
                        stringResource(R.string.home_lan_scanning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onInfo) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = stringResource(R.string.home_lan_info),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRefresh) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.home_lan_refresh),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (hosts.isEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (scanning) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    stringResource(if (scanning) R.string.home_lan_searching else R.string.home_lan_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(hosts, key = { "${it.serviceName}|${it.address}|${it.port}" }) { host ->
                    LanDiscoveryHostCard(
                        host = host,
                        onConnect = { onConnect(host) },
                        onSave = { onSave(host) },
                    )
                }
            }
        }
    }
}

@Composable
/** Compact carousel card for one discovered SSH server. */
private fun LanDiscoveryHostCard(
    host: DiscoveredSshHost,
    onConnect: () -> Unit,
    onSave: () -> Unit,
) {
    Surface(
        modifier = Modifier.width(232.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                host.displayName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium,
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                host.endpoint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onConnect,
                    modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text(
                        stringResource(R.string.common_connect),
                        maxLines = 1,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                OutlinedButton(
                    onClick = onSave,
                    modifier = Modifier.height(36.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text(
                        stringResource(R.string.common_save),
                        maxLines = 1,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
/** JuiceSSH-style explanation dialog for local network discovery. */
private fun LanDiscoveryIntroDialog(onDismiss: () -> Unit) {
    RiceDialog(
        icon = Icons.Default.Wifi,
        title = stringResource(R.string.home_lan_intro_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.home_lan_intro_got_it))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        ) {
            Text(
                stringResource(R.string.home_lan_intro_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.home_lan_intro_how_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.home_lan_intro_how_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Wifi,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.home_lan_intro_req_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.home_lan_intro_req_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.home_lan_intro_avahi_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.home_lan_intro_avahi_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
            ) {
                Text(
                    "sudo cp /usr/share/doc/avahi-daemon/examples/ssh.service /etc/avahi/services/\n" +
                        "sudo systemctl restart avahi-daemon",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
    }
}
