package com.rice.ssh.ui.home

import androidx.compose.ui.res.stringResource
import com.rice.ssh.R

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rice.ssh.AppContainer
import com.rice.ssh.data.ConnectionGroup
import com.rice.ssh.ui.common.FormSection
import com.rice.ssh.ui.common.RiceTopBar
import com.rice.ssh.ui.common.TextInput
import com.rice.ssh.ui.common.containerViewModel
import kotlinx.coroutines.launch
/** Editor state for creating or renaming a connection group. */
class GroupEditViewModel(private val container: AppContainer, private val groupId: String?) : ViewModel() {
    /** True once initial loading has started. */
    var loaded by mutableStateOf(false)
    /** Editable group name. */
    var name by mutableStateOf("")
    /** Set when the editor should navigate back. */
    var saved by mutableStateOf(false)

    /** Loads the existing group name for editing. */
    fun load() {
        if (loaded) return
        loaded = true
        if (groupId != null) {
            viewModelScope.launch {
                name = container.connectionRepo.allGroups().firstOrNull { it.id == groupId }?.name ?: ""
            }
        }
    }

    /** Persists the trimmed group name; blank names are ignored. */
    fun save() {
        if (name.isBlank()) return
        viewModelScope.launch {
            container.connectionRepo.saveGroup(ConnectionGroup(id = groupId ?: java.util.UUID.randomUUID().toString(), name = name.trim()))
            saved = true
        }
    }
}

@Composable
/** Simple form screen for creating or renaming a group with a single name field. */
fun GroupEditScreen(groupId: String?, onBack: () -> Unit, onSaved: () -> Unit) {
    val vm = containerViewModel(key = "group-${groupId ?: "new"}") { GroupEditViewModel(it, groupId) }
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(vm.saved) { if (vm.saved) onSaved() }
    Scaffold(
        topBar = {
            RiceTopBar(
                title = stringResource(if (groupId == null) R.string.home_new_group else R.string.home_edit_group),
                onBack = onBack,
                actions = {
                    TextButton(
                        enabled = vm.name.isNotBlank(),
                        onClick = { vm.save() },
                        modifier = Modifier.padding(end = 4.dp),
                    ) { Text(stringResource(R.string.common_save)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            FormSection(stringResource(R.string.group_info)) {
                TextInput(stringResource(R.string.home_group_name), vm.name, { vm.name = it }, hint = stringResource(R.string.home_group_name_hint))
            }
        }
    }
}
