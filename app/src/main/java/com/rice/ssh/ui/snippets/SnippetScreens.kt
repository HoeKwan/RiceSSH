package com.rice.ssh.ui.snippets

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.data.Snippet
import com.rice.ssh.ui.common.ConfirmDialog
import com.rice.ssh.ui.common.EmptyState
import com.rice.ssh.ui.common.FormSection
import com.rice.ssh.ui.common.RiceCard
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.TextInput
import com.rice.ssh.ui.common.TonalIcon
import com.rice.ssh.ui.common.containerViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** List state for reusable scripts with deletion support. */
class SnippetsViewModel(private val container: AppContainer) : ViewModel() {
    /** Observable scripts ordered by the repository. */
    val snippets = container.snippetRepo.snippets.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** Deletes the script with [id]. */
    fun delete(id: String) = viewModelScope.launch { container.snippetRepo.delete(id) }
}

/**
 * Lists saved scripts with preview text, usage counts, edit and delete actions.
 *
 * The list does not display explanatory subtitles or expose entry from settings; scripts are
 * opened from the home dashboard and per-connection selection.
 */
@Composable
fun SnippetListScreen(onBack: () -> Unit, onEdit: (String) -> Unit, onNew: () -> Unit) {
    val vm = containerViewModel { SnippetsViewModel(it) }
    val snippets by vm.snippets.collectAsState()
    var deleteTarget by remember { mutableStateOf<Snippet?>(null) }

    Scaffold(
        topBar = { RiceTopBar(title = stringResource(R.string.sn_title), onBack = onBack) },
        floatingActionButton = {
            FloatingActionButton(onClick = onNew) { Icon(Icons.Default.Add, contentDescription = stringResource(R.string.sn_new)) }
        },
    ) { padding ->
        if (snippets.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(Icons.Default.TextSnippet, stringResource(R.string.sn_title), stringResource(R.string.sn_empty_desc))
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(snippets, key = { it.id }) { snippet ->
                    var menu by remember { mutableStateOf(false) }
                    RiceCard {
                        Row(
                            Modifier.fillMaxWidth().clickable { onEdit(snippet.id) }.padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TonalIcon(Icons.Default.TextSnippet)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    snippet.name.ifBlank { stringResource(R.string.sn_unnamed) },
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    snippet.content,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(stringResource(R.string.sn_uses, snippet.useCount), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.sn_menu)) }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.common_edit)) }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menu = false; onEdit(snippet.id) })
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                        onClick = { menu = false; deleteTarget = snippet },
                                    )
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
            title = stringResource(R.string.sn_delete),
            message = stringResource(R.string.sn_delete_confirm, target.name.ifBlank { target.content }),
            confirmText = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = { vm.delete(target.id); deleteTarget = null },
            onDismiss = { deleteTarget = null },
        )
    }
}

/**
 * Editor state for creating or updating a script.
 *
 * Loads the existing name and command content, saves non-blank content, and supports deleting
 * an existing script.
 */
class SnippetEditViewModel(private val container: AppContainer, private val snippetId: String?) : ViewModel() {
    var loaded by mutableStateOf(false)
    var isNew by mutableStateOf(snippetId == null)
    var name by mutableStateOf("")
    var content by mutableStateOf("")
    var saved by mutableStateOf(false)

    /** Loads the existing script once. */
    fun load() {
        if (loaded) return
        loaded = true
        viewModelScope.launch {
            val snippet = container.snippetRepo.get(snippetId) ?: return@launch
            isNew = false
            name = snippet.name
            content = snippet.content
        }
    }

    /** Persists the script when content is non-blank. */
    fun save() {
        if (content.isBlank()) return
        viewModelScope.launch {
            container.snippetRepo.save(
                Snippet(id = snippetId ?: java.util.UUID.randomUUID().toString(), name = name.trim(), content = content),
            )
            saved = true
        }
    }

    /** Deletes the existing script and signals completion. */
    fun delete() {
        val id = snippetId ?: return
        viewModelScope.launch {
            container.snippetRepo.delete(id)
            saved = true
        }
    }
}

@Composable
/** Form screen for naming and editing a script command with save and delete actions. */
fun SnippetEditScreen(snippetId: String?, onBack: () -> Unit, onSaved: () -> Unit) {
    val vm = containerViewModel(key = "snippet-${snippetId ?: "new"}") { SnippetEditViewModel(it, snippetId) }
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(vm.saved) { if (vm.saved) onSaved() }
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            RiceTopBar(
                title = stringResource(if (vm.isNew) R.string.sn_new else R.string.sn_edit),
                onBack = onBack,
                actions = {
                    TextButton(
                        onClick = { vm.save() },
                        enabled = vm.content.isNotBlank(),
                        modifier = Modifier.padding(end = 4.dp),
                    ) { Text(stringResource(R.string.common_save)) }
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
            FormSection(stringResource(R.string.sn_info)) {
                TextInput(stringResource(R.string.common_name), vm.name, { vm.name = it }, hint = stringResource(R.string.sn_name_hint))
            }
            FormSection(stringResource(R.string.sn_content)) {
                TextInput(
                    label = stringResource(R.string.sn_content),
                    value = vm.content,
                    onValueChange = { vm.content = it },
                    hint = stringResource(R.string.sn_content_hint),
                    singleLine = false,
                    minLines = 8,
                    maxLines = 16,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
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
