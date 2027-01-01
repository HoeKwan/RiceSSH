package com.rice.ssh.ui.snippets

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.R
import com.rice.ssh.data.AppSettings
import com.rice.ssh.data.CommandCatalog
import com.rice.ssh.data.CommandCategory
import com.rice.ssh.data.CommandEntry
import com.rice.ssh.data.MAX_COMMAND_DESCRIPTION_LENGTH
import com.rice.ssh.data.Snippet
import com.rice.ssh.data.UNCATEGORIZED_COMMAND_CATEGORY_ID
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.EditorSectionCard
import com.rice.ssh.ui.common.EmptyState
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceDialog
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.SelectField
import com.rice.ssh.ui.common.TextInput
import com.rice.ssh.ui.common.TonalIcon
import com.rice.ssh.ui.common.containerViewModel
import com.rice.ssh.ui.common.rememberIsChineseLocale
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * State holder for the command and script library.
 *
 * Combines persisted custom snippets with bundled built-in entries and device-local category
 * enablement. Category toggles and deletions are written through their owning stores so the
 * terminal menu and connection editor observe the same state.
 */
class CommandLibraryViewModel(private val container: AppContainer) : ViewModel() {
    /** Observable custom commands ordered by the repository. */
    val snippets: StateFlow<List<Snippet>> = container.snippetRepo.snippets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Observable settings snapshot providing disabled command categories. */
    val settings: StateFlow<AppSettings> = container.prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    /** Observable user-created categories in display order. */
    val categories: StateFlow<List<CommandCategory>> = container.snippetRepo.commandCategories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Deletes a custom command or script by [id]. */
    fun delete(id: String) = viewModelScope.launch { container.snippetRepo.delete(id) }

    /** Enables or disables an entire command category. */
    fun setCategoryEnabled(categoryId: String, enabled: Boolean) = viewModelScope.launch {
        container.prefs.setCommandCategoryEnabled(categoryId, enabled)
    }

    /** Creates a new user-created category when [name] is non-blank. */
    fun addCategory(name: String) = viewModelScope.launch {
        container.snippetRepo.addCategory(name)
    }
}

/**
 * Lists built-in and custom commands/scripts grouped by category.
 *
 * Supports free-text search, source filtering, category filtering, per-category enable/disable
 * switches, editing/deleting custom entries, and viewing or duplicating built-in entries.
 */
@Composable
fun CommandListScreen(
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onNew: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val vm = containerViewModel { CommandLibraryViewModel(it) }
    val snippets by vm.snippets.collectAsState()
    val customCategories by vm.categories.collectAsState()
    val settings by vm.settings.collectAsState()
    val context = LocalContext.current
    val chinese = rememberIsChineseLocale()

    var query by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<Snippet?>(null) }
    var detailTarget by remember { mutableStateOf<CommandEntry?>(null) }
    var showAddCategory by remember { mutableStateOf(false) }
    var collapsedCategories by remember { mutableStateOf(setOf<String>()) }

    val builtIns = remember { CommandCatalog.builtInEntries() }
    val customEntries = remember(snippets) { snippets.map(CommandCatalog::entryFromSnippet) }
    val allEntries = remember(builtIns, customEntries) { builtIns + customEntries }
    val disabled = settings.disabledCommandCategories
    val displayCategories = remember(customCategories) { CommandCatalog.displayCategories(customCategories) }
    val categoryNames = remember(displayCategories, chinese) {
        displayCategories.associate { it.id to CommandCatalog.categoryName(it.id, chinese, customCategories) }
    }

    val filtered = remember(allEntries, categoryNames, query, categoryFilter) {
        val lowerQuery = query.trim().lowercase()
        allEntries.filter { entry ->
            val categoryOk = categoryFilter == null || entry.categoryId == categoryFilter
            val queryOk = lowerQuery.isEmpty() ||
                entry.name.lowercase().contains(lowerQuery) ||
                entry.content.lowercase().contains(lowerQuery) ||
                entry.description.orEmpty().lowercase().contains(lowerQuery) ||
                categoryNames[entry.categoryId].orEmpty().lowercase().contains(lowerQuery)
            categoryOk && queryOk
        }
    }

    val groups = remember(filtered, displayCategories, query, categoryFilter) {
        displayCategories.mapNotNull { category ->
            val items = filtered.filter { it.categoryId == category.id }
            val showEmptyCategory = items.isEmpty() &&
                (categoryFilter == category.id ||
                    (!category.builtIn && query.isBlank() && categoryFilter == null))
            if (items.isEmpty() && !showEmptyCategory) null else category to items
        }
    }

    Scaffold(
        topBar = { RiceTopBar(title = stringResource(R.string.sn_title), onBack = onBack) },
        floatingActionButton = {
            FloatingActionButton(onClick = onNew) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.sn_new))
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "command-filters") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(stringResource(R.string.cmd_search_hint)) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = if (query.isNotEmpty()) {
                                {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.cmd_search_clear))
                                    }
                                }
                            } else {
                                null
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.extraSmall,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = categoryFilter == null,
                                onClick = { categoryFilter = null },
                                label = { Text(stringResource(R.string.cmd_category_all)) },
                            )
                            FilterChip(
                                selected = false,
                                onClick = { showAddCategory = true },
                                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                                label = { Text(stringResource(R.string.cmd_new_category)) },
                            )
                            displayCategories.forEach { category ->
                                FilterChip(
                                    selected = categoryFilter == category.id,
                                    onClick = { categoryFilter = category.id },
                                    label = { Text(categoryNames[category.id].orEmpty()) },
                                )
                            }
                        }
                    }
                }

                if (groups.isEmpty()) {
                    item(key = "command-empty") {
                        Box(Modifier.fillMaxWidth().padding(top = 48.dp)) {
                            EmptyState(
                                Icons.Default.Search,
                                stringResource(R.string.cmd_no_matches),
                                stringResource(R.string.cmd_no_matches_desc),
                            )
                        }
                    }
                } else {
                    groups.forEach { (category, items) ->
                        val isUncategorized = category.id.isBlank()
                        val enabled = isUncategorized || category.id !in disabled
                        val collapsed = category.id in collapsedCategories
                        item(key = "command-category-${category.id}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        collapsedCategories = if (collapsed) {
                                            collapsedCategories - category.id
                                        } else {
                                            collapsedCategories + category.id
                                        }
                                    }
                                    .padding(top = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TonalIcon(categoryIcon(category.id), size = 36)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        categoryNames[category.id].orEmpty(),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    val summary = stringResource(R.string.cmd_category_counts, items.size)
                                    Text(
                                        if (enabled) summary else "$summary · ${stringResource(R.string.cmd_category_disabled)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(
                                    if (collapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!isUncategorized) {
                                    Switch(
                                        checked = enabled,
                                        onCheckedChange = { vm.setCategoryEnabled(category.id, it) },
                                    )
                                }
                            }
                        }
                        if (enabled && !collapsed) {
                            items(items, key = { it.id }) { entry ->
                                CommandCard(
                                    entry = entry,
                                    onOpen = {
                                        if (entry.builtIn) detailTarget = entry else onEdit(entry.id)
                                    },
                                    onEdit = { onEdit(entry.id) },
                                    onDelete = {
                                        snippets.firstOrNull { it.id == entry.id }?.let { deleteTarget = it }
                                    },
                                    onCopy = { onCopy(entry.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = stringResource(R.string.sn_delete),
            message = stringResource(R.string.sn_delete_confirm, target.name.ifBlank { target.content }),
            confirmText = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = { vm.delete(target.id); deleteTarget = null },
            onDismiss = { deleteTarget = null },
        )
    }

    detailTarget?.let { entry ->
        RiceDialog(
            icon = Icons.Default.Bolt,
            title = entry.name,
            onDismissRequest = { detailTarget = null },
            confirmButton = {
                TextButton(onClick = { detailTarget = null }) { Text(stringResource(R.string.common_close)) }
            },
        ) {
            entry.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                "${stringResource(R.string.cmd_detail_category)}: ${categoryNames[entry.categoryId] ?: entry.categoryId}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            ) {
                SelectionContainer {
                    Text(
                        entry.content,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
    }

    if (showAddCategory) {
        var newCategoryName by remember { mutableStateOf("") }
        RiceDialog(
            icon = Icons.Default.Folder,
            title = stringResource(R.string.cmd_new_category_title),
            onDismissRequest = { showAddCategory = false },
            confirmButton = {
                TextButton(
                    enabled = newCategoryName.isNotBlank(),
                    onClick = {
                        vm.addCategory(newCategoryName)
                        Toast.makeText(context, R.string.cmd_category_added, Toast.LENGTH_SHORT).show()
                        showAddCategory = false
                    },
                ) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showAddCategory = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        ) {
            TextInput(
                label = stringResource(R.string.cmd_category_name),
                value = newCategoryName,
                onValueChange = { newCategoryName = it },
                hint = stringResource(R.string.cmd_category_name_hint),
            )
        }
    }
}

/** Renders one command or script card with overflow actions and preview text. */
@Composable
private fun CommandCard(
    entry: CommandEntry,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopy: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    RiceCard {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TonalIcon(Icons.Default.Bolt, size = 36)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entry.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                entry.description?.takeIf { it.isNotBlank() }?.let { description ->
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!entry.isScript) {
                    Text(
                        entry.content,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (entry.description.isNullOrBlank()) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.sn_menu))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (entry.builtIn) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.common_copy)) },
                            leadingIcon = { Icon(Icons.Default.Description, null) },
                            onClick = { menu = false; onCopy() },
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.common_edit)) },
                            leadingIcon = { Icon(Icons.Default.Edit, null) },
                            onClick = { menu = false; onEdit() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; onDelete() },
                        )
                    }
                }
            }
        }
    }
}

/** Maps category identifiers to representative Material icons. */
private fun categoryIcon(categoryId: String): ImageVector = when (categoryId) {
    "linux" -> Icons.Default.Terminal
    "windows" -> Icons.Default.DesktopWindows
    "macos" -> Icons.Default.LaptopMac
    else -> Icons.Default.Build
}

/**
 * Editor state for creating or updating a custom command or script.
 *
 * Loads an existing snippet's name, content, and category, and persists non-blank content with
 * its selected category. Built-in catalog entries are never edited directly; users duplicate
 * them into custom entries instead.
 */
class CommandEditViewModel(
    private val container: AppContainer,
    private val snippetId: String?,
    private val templateId: String? = null,
) : ViewModel() {
    var loaded by mutableStateOf(false)
    var isNew by mutableStateOf(snippetId == null)
    var name by mutableStateOf("")
    var content by mutableStateOf("")
    var description by mutableStateOf("")
    var categoryId by mutableStateOf(UNCATEGORIZED_COMMAND_CATEGORY_ID)
    var customCategories by mutableStateOf<List<CommandCategory>>(emptyList())
    var saved by mutableStateOf(false)

    /** Loads custom categories and the existing or copied template command once. */
    fun load() {
        if (loaded) return
        loaded = true
        viewModelScope.launch {
            customCategories = container.snippetRepo.allCustomCategories()
            if (snippetId != null) {
                val snippet = container.snippetRepo.get(snippetId) ?: return@launch
                isNew = false
                name = snippet.name
                content = snippet.content
                description = snippet.description.take(MAX_COMMAND_DESCRIPTION_LENGTH)
                categoryId = snippet.categoryId
                return@launch
            }
            val template = templateId?.let { id ->
                CommandCatalog.builtInEntries().firstOrNull { it.id == id }
                    ?: container.snippetRepo.get(id)?.let(CommandCatalog::entryFromSnippet)
            } ?: return@launch
            isNew = true
            name = template.name
            content = template.content
            description = template.description.orEmpty().take(MAX_COMMAND_DESCRIPTION_LENGTH)
            categoryId = template.categoryId
        }
    }

    /** Persists the custom command when content is non-blank. */
    fun save() {
        if (content.isBlank()) return
        viewModelScope.launch {
            container.snippetRepo.save(
                Snippet(
                    id = snippetId ?: java.util.UUID.randomUUID().toString(),
                    name = name.trim(),
                    content = content,
                    categoryId = categoryId,
                    description = description.trim().take(MAX_COMMAND_DESCRIPTION_LENGTH),
                ),
            )
            saved = true
        }
    }

    /** Deletes the existing custom command and signals completion. */
    fun delete() {
        val id = snippetId ?: return
        viewModelScope.launch {
            container.snippetRepo.delete(id)
            saved = true
        }
    }
}

/** Form screen for creating or editing one custom command or script. */
@Composable
fun CommandEditScreen(
    snippetId: String?,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    templateId: String? = null,
) {
    val vm = containerViewModel(key = "snippet-${snippetId ?: "new"}-${templateId.orEmpty()}") {
        CommandEditViewModel(it, snippetId, templateId)
    }
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(vm.saved) { if (vm.saved) onSaved() }
    var confirmDelete by remember { mutableStateOf(false) }
    var categoryMenu by remember { mutableStateOf(false) }
    val chinese = rememberIsChineseLocale()
    val categoryOptions = remember(vm.customCategories) {
        listOf(CommandCatalog.uncategorizedCategory) + CommandCatalog.combinedCategories(vm.customCategories)
    }
    val fieldShape = MaterialTheme.shapes.small

    Scaffold(
        topBar = {
            RiceTopBar(
                title = stringResource(if (vm.isNew) R.string.sn_new else R.string.sn_edit),
                onBack = onBack,
                actions = {
                    IconButton(onClick = { vm.save() }, enabled = vm.content.isNotBlank()) {
                        Icon(Icons.Default.Check, contentDescription = stringResource(R.string.common_save))
                    }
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
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            EditorSectionCard(
                title = stringResource(R.string.sn_info),
                subtitle = stringResource(R.string.sn_info_subtitle),
                icon = Icons.Default.Description,
            ) {
                TextInput(
                    label = stringResource(R.string.common_name),
                    value = vm.name,
                    onValueChange = { vm.name = it },
                    hint = stringResource(R.string.sn_name_hint),
                    shape = fieldShape,
                )
                TextInput(
                    label = stringResource(R.string.sn_description),
                    value = vm.description,
                    onValueChange = { vm.description = it.take(MAX_COMMAND_DESCRIPTION_LENGTH) },
                    hint = stringResource(R.string.sn_description_hint),
                    shape = fieldShape,
                )
                Box {
                    SelectField(
                        label = stringResource(R.string.cmd_category),
                        value = CommandCatalog.categoryName(vm.categoryId, chinese, vm.customCategories),
                        placeholder = CommandCatalog.categoryName(UNCATEGORIZED_COMMAND_CATEGORY_ID, chinese, vm.customCategories),
                        onClick = { categoryMenu = true },
                        shape = fieldShape,
                        trailingIcon = Icons.Default.KeyboardArrowDown,
                    )
                    DropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                        categoryOptions.forEach { category ->
                            DropdownMenuItem(
                                text = { Text(CommandCatalog.categoryName(category.id, chinese, vm.customCategories)) },
                                onClick = { vm.categoryId = category.id; categoryMenu = false },
                            )
                        }
                    }
                }
            }
            EditorSectionCard(
                title = stringResource(R.string.sn_content),
                subtitle = stringResource(R.string.sn_content_subtitle),
                icon = Icons.Default.Terminal,
            ) {
                TextInput(
                    label = stringResource(R.string.sn_content),
                    value = vm.content,
                    onValueChange = { vm.content = it },
                    hint = stringResource(R.string.sn_content_hint),
                    singleLine = false,
                    minLines = 8,
                    maxLines = 16,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    shape = fieldShape,
                )
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.sn_delete),
            message = stringResource(R.string.sn_delete_single_confirm),
            confirmText = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = { confirmDelete = false; vm.delete() },
            onDismiss = { confirmDelete = false },
        )
    }
}
