package com.rice.ssh.ui.home

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R
import com.rice.ssh.ui.common.connectionSubtitle
import com.rice.ssh.ui.common.connectionTypeLabel

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.rice.ssh.data.AppSettings
import com.rice.ssh.data.Connection
import com.rice.ssh.data.ConnectionGroup
import com.rice.ssh.data.ConnectionType
import kotlin.math.roundToInt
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
    onEditGroup: (String) -> Unit,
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
    val lastConnected by vm.lastConnected.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current

    var quickText by remember { mutableStateOf("") }
    var quickError by remember { mutableStateOf<String?>(null) }
    var quickExpanded by remember { mutableStateOf(true) }
    var overflowOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var collapsedGroups by remember { mutableStateOf(setOf<String>()) }
    var deleteTarget by remember { mutableStateOf<HomeDeleteTarget?>(null) }
    var terminateTarget by remember { mutableStateOf<TermSession?>(null) }
    var newGroupDialog by remember { mutableStateOf(false) }
    var groupDragOrder by remember { mutableStateOf<List<String>?>(null) }
    var draggingGroupId by remember { mutableStateOf<String?>(null) }
    var connectionDragging by remember { mutableStateOf(false) }
    var groupDragPointerY by remember { mutableFloatStateOf(0f) }
    var groupDragGrabY by remember { mutableFloatStateOf(0f) }
    val listState = rememberLazyListState()

    fun submitQuick() {
        if (quickText.isBlank()) return
        val parsed = vm.parseQuickInput(quickText.trim())
        if (parsed == null) quickError = context.getString(R.string.home_quick_placeholder) else onQuickConnect(parsed)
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
                                leadingIcon = { Icon(Icons.Default.TextSnippet, null) },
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
                                    placeholder = { Text("user@host:port") },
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
                                Spacer(Modifier.height(12.dp))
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
                    val items = sortConnections(
                        connections.filter { it.id in byGroup[group.id].orEmpty() },
                        sortMode,
                        lastConnected,
                    )
                    val collapsed = group.id in collapsedGroups
                    item(key = "group-${group.id}") {
                        val headerHeightPx = with(LocalDensity.current) { 52.dp.toPx() }
                        val isDragging = draggingGroupId == group.id
                        val visibleInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "group-${group.id}" }
                        val dragTranslationTarget = if (isDragging && visibleInfo != null) {
                            groupDragPointerY - (visibleInfo.offset + groupDragGrabY)
                        } else {
                            0f
                        }
                        val dragTranslation by animateFloatAsState(
                            targetValue = dragTranslationTarget,
                            animationSpec = if (isDragging) snap() else spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            label = "groupDragTranslation",
                        )
                        val lift by animateFloatAsState(
                            targetValue = if (isDragging) 1.03f else 1f,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                            label = "groupDragLift",
                        )
                        val elevation by animateDpAsState(
                            targetValue = if (isDragging) 12.dp else 0.dp,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
                            label = "groupDragElevation",
                        )
                        val dragShape = remember { RoundedCornerShape(14.dp) }
                        val dragModifier = rememberReorderDragModifier(
                            key = "group-drag-${group.id}",
                            onStart = { startOffset ->
                                val top = listState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.key == "group-${group.id}" }?.offset ?: 0
                                groupDragOrder = displayedGroups.map { it.id }
                                draggingGroupId = group.id
                                groupDragGrabY = startOffset.y
                                groupDragPointerY = top + startOffset.y
                            },
                            onDrag = { deltaY ->
                                groupDragPointerY += deltaY
                                val order = groupDragOrder ?: return@rememberReorderDragModifier
                                if (order.indexOf(group.id) < 0) return@rememberReorderDragModifier
                                val working = order.toMutableList()
                                val info = listState.layoutInfo.visibleItemsInfo
                                val draggedCenter = groupDragPointerY - groupDragGrabY + headerHeightPx / 2f
                                var moved = true
                                while (moved) {
                                    moved = false
                                    val current = working.indexOf(group.id)
                                    if (current < 0) break
                                    if (current < working.lastIndex) {
                                        val next = info.firstOrNull { it.key == "group-${working[current + 1]}" }
                                        if (next != null && draggedCenter > next.offset + next.size / 2f) {
                                            working.removeAt(current)
                                            working.add(current + 1, group.id)
                                            moved = true
                                            continue
                                        }
                                    }
                                    if (current > 0) {
                                        val prev = info.firstOrNull { it.key == "group-${working[current - 1]}" }
                                        if (prev != null && draggedCenter < prev.offset + prev.size / 2f) {
                                            working.removeAt(current)
                                            working.add(current - 1, group.id)
                                            moved = true
                                        }
                                    }
                                }
                                if (working != order) groupDragOrder = working
                            },
                            onEnd = {
                                draggingGroupId = null
                                val order = groupDragOrder
                                if (order != null && order != sortedGroups.map { it.id }) {
                                    vm.reorderGroups(order)
                                } else {
                                    groupDragOrder = null
                                }
                            },
                            onCancel = {
                                draggingGroupId = null
                                groupDragOrder = null
                            },
                        )
                        val headerModifier = Modifier
                            .zIndex(if (isDragging || dragTranslation != 0f) 1f else 0f)
                            .then(if (isDragging) Modifier else Modifier.animateItem())
                            .graphicsLayer {
                                translationY = dragTranslation
                                scaleX = lift
                                scaleY = lift
                                shadowElevation = elevation.toPx()
                                shape = dragShape
                                clip = false
                            }
                            .background(
                                color = if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                                shape = dragShape,
                            )
                            .then(dragModifier)
                        GroupHeader(
                            name = group.name,
                            count = items.size,
                            collapsed = collapsed,
                            onToggle = {
                                collapsedGroups = if (group.id in collapsedGroups) collapsedGroups - group.id else collapsedGroups + group.id
                            },
                            onEdit = { onEditGroup(group.id) },
                            onDelete = { deleteTarget = HomeDeleteTarget.Group(group) },
                            modifier = headerModifier,
                        )
                    }
                    if (!collapsed && items.isNotEmpty()) {
                        item(key = "group-hosts-${group.id}") {
                            Box(Modifier.animateItem()) {
                                HostGroupCard(
                                    connections = items,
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

                if (sortedUngrouped.isNotEmpty()) {
                    if (groups.isNotEmpty()) {
                        val collapsed = "ungrouped" in collapsedGroups
                        item(key = "ungrouped-header") {
                            Box(Modifier.animateItem()) {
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
                            }
                        }
                        if (!collapsed) {
                            item(key = "ungrouped-hosts") {
                                Box(Modifier.animateItem()) {
                                    HostGroupCard(
                                        connections = sortedUngrouped,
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

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
/** Card container grouping the host rows and actions for a single group or ungrouped section. */
private fun HostGroupCard(
    connections: List<Connection>,
    onConnect: (Connection) -> Unit,
    onEdit: (Connection) -> Unit,
    onForwards: (Connection) -> Unit,
    onDuplicate: (Connection) -> Unit,
    onDelete: (Connection) -> Unit,
    onReorder: (List<String>) -> Unit,
    onDraggingChanged: (Boolean) -> Unit,
) {
    var localOrder by remember { mutableStateOf<List<String>?>(null) }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragStartIndex by remember { mutableIntStateOf(-1) }
    var dragTotalY by remember { mutableFloatStateOf(0f) }
    var dragVisualOffset by remember { mutableFloatStateOf(0f) }
    val rowStepPx = with(LocalDensity.current) { 64.dp.toPx() }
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
        LookaheadScope {
            val lookahead = this
            Column {
                displayed.forEachIndexed { index, conn ->
                    key(conn.id) {
                        val isDragging = draggingId == conn.id
                        val settleOffset by animateFloatAsState(
                            targetValue = if (isDragging) dragVisualOffset else 0f,
                            animationSpec = if (isDragging) snap() else spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            label = "connectionDragOffset",
                        )
                        val lift by animateFloatAsState(
                            targetValue = if (isDragging) 1.025f else 1f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "connectionDragLift",
                        )
                        val elevation by animateDpAsState(
                            targetValue = if (isDragging) 10.dp else 0.dp,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "connectionDragElevation",
                        )
                        val dragShape = remember { RoundedCornerShape(16.dp) }
                        val dragModifier = rememberReorderDragModifier(
                            key = "connection-drag-${conn.id}",
                            onStart = {
                                localOrder = displayed.map { it.id }
                                draggingId = conn.id
                                dragStartIndex = displayed.indexOfFirst { it.id == conn.id }
                                dragTotalY = 0f
                                dragVisualOffset = 0f
                                onDraggingChanged(true)
                            },
                            onDrag = { deltaY ->
                                val order = localOrder
                                val start = dragStartIndex
                                if (order != null && start >= 0) {
                                    dragTotalY += deltaY
                                    val desired = (start + (dragTotalY / rowStepPx).roundToInt())
                                        .coerceIn(0, order.lastIndex)
                                    val current = order.indexOf(conn.id)
                                    if (current >= 0 && desired != current) {
                                        val next = order.toMutableList()
                                        next.removeAt(current)
                                        next.add(desired, conn.id)
                                        localOrder = next
                                    }
                                    val newIndex = (localOrder ?: order).indexOf(conn.id).coerceAtLeast(0)
                                    dragVisualOffset = dragTotalY - (newIndex - start) * rowStepPx
                                }
                            },
                            onEnd = {
                                draggingId = null
                                dragStartIndex = -1
                                onDraggingChanged(false)
                                val order = localOrder
                                if (order != null && order != connections.map { it.id }) {
                                    onReorder(order)
                                } else {
                                    localOrder = null
                                }
                            },
                            onCancel = {
                                draggingId = null
                                dragStartIndex = -1
                                onDraggingChanged(false)
                                localOrder = null
                            },
                        )
                        val placementModifier = if (isDragging) {
                            Modifier
                        } else {
                            Modifier.animateBounds(
                                lookaheadScope = lookahead,
                                animateMotionFrameOfReference = false,
                            )
                        }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .zIndex(if (isDragging || settleOffset != 0f) 1f else 0f)
                                .then(placementModifier)
                                .graphicsLayer {
                                    translationY = settleOffset
                                    scaleX = lift
                                    scaleY = lift
                                    shadowElevation = elevation.toPx()
                                    shape = dragShape
                                    clip = false
                                }
                                .background(
                                    color = if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                                    shape = dragShape,
                                ),
                        ) {
                            if (index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 68.dp, end = 16.dp),
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                )
                            }
                            ConnectionRow(
                                conn = conn,
                                onClick = { onConnect(conn) },
                                onEdit = { onEdit(conn) },
                                onForwards = { onForwards(conn) },
                                onDuplicate = { onDuplicate(conn) },
                                onDelete = { onDelete(conn) },
                                dragModifier = dragModifier,
                                dragging = isDragging,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
/** Row displaying one saved connection with protocol icon, title, subtitle, and overflow menu. */
private fun ConnectionRow(
    conn: Connection,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onForwards: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    dragModifier: Modifier = Modifier,
    dragging: Boolean = false,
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
            Text(
                conn.displayName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium,
                style = MaterialTheme.typography.bodyLarge,
            )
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

/**
 * Builds a pointer-input modifier that starts a drag after a long press and reports vertical deltas.
 *
 * The callback lambdas are wrapped in [rememberUpdatedState] so recompositions during an active
 * drag never restart or cancel the gesture detector.
 */
@Composable
private fun rememberReorderDragModifier(
    key: Any?,
    onStart: (Offset) -> Unit,
    onDrag: (Float) -> Unit,
    onEnd: () -> Unit,
    onCancel: () -> Unit,
): Modifier {
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    val cancel by rememberUpdatedState(onCancel)
    return Modifier.pointerInput(key) {
        detectDragGesturesAfterLongPress(
            onDragStart = { offset -> start(offset) },
            onDrag = { change, dragAmount ->
                change.consume()
                drag(dragAmount.y)
            },
            onDragEnd = { end() },
            onDragCancel = { cancel() },
        )
    }
}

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
