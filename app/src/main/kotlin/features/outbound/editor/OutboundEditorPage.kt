// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalIsWideScreen
import app.LocalNavigator
import app.R
import app.collectAppState
import app.selectableDetourOutbounds
import engine.singbox.config.SingBoxJson
import engine.singbox.config.normalizedOutboundTlsFragment
import features.dns.dnsServerTypeLabel
import features.logs.FailureLogContext
import features.outbound.usecase.OutboundCommandResult
import features.outbound.usecase.OutboundDraft
import features.settings.SettingsDropdownRow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import ui.clipboard.setPlainText
import ui.components.AsteriskCodeActionButton
import ui.components.EditorPageScaffold
import ui.components.localizedLabel
import ui.layout.EditorListItem
import ui.layout.EditorListPane
import ui.layout.pageReadableWidth
import ui.theme.AsteriskShapeTokens
import ui.icons.AsteriskIcons as Icons

@Composable
internal fun OutboundEditorPage(
    padding: PaddingValues,
    outboundId: Int,
    initialGroupId: Int,
    initialType: String,
) {
    val stateStore = LocalAppStateStore.current
    val appState by stateStore.collectAppState()
    val navigator = LocalNavigator.current
    val services = LocalAppServices.current
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val isWideScreen = LocalIsWideScreen.current
    val focusManager = LocalFocusManager.current
    var activeOutboundId by rememberSaveable(outboundId) { mutableIntStateOf(outboundId) }
    val editing = remember(activeOutboundId) {
        appState.outbounds.firstOrNull { outbound -> outbound.id == activeOutboundId }
    }
    val type = editing?.type ?: initialType
    val schema = remember(type) { OutboundEditorRegistry.schema(type) }
    val initialDocument = remember(editing?.json, type) {
        editing?.json
            ?.let { json -> runCatching { SingBoxJson.parseToJsonElement(json) as JsonObject }.getOrNull() }
            ?.let { root -> runCatching { root.normalizedOutboundTlsFragment() }.getOrDefault(root) }
            ?.let(::OutboundEditorDocument)
            ?: OutboundEditorDocument.create(type, "outbound_draft")
    }
    var document by remember(activeOutboundId, initialDocument) { mutableStateOf(initialDocument) }
    var remarks by remember(activeOutboundId, editing?.remarks) {
        mutableStateOf(editing?.remarks.orEmpty())
    }
    val originalGroupId = editing?.groupId
        ?: appState.outboundGroups.firstOrNull { it.id == initialGroupId }?.id
        ?: appState.outboundGroups.firstOrNull { it.enabled }?.id
        ?: appState.outboundGroups.firstOrNull()?.id
        ?: 0
    var selectedGroupId by remember(activeOutboundId) { mutableIntStateOf(originalGroupId) }
    var attemptedSave by remember(activeOutboundId) { mutableStateOf(false) }
    var saving by remember(activeOutboundId) { mutableStateOf(false) }
    var pendingSwitchId by remember(activeOutboundId) { mutableStateOf<Int?>(null) }
    val visibleGroups = appState.outboundGroups.filter { it.enabled || it.id == selectedGroupId }
    if (visibleGroups.none { it.id == selectedGroupId }) {
        selectedGroupId = visibleGroups.firstOrNull()?.id ?: appState.outboundGroups.firstOrNull()?.id ?: 0
    }
    val detourChoices = remember(
        appState.outboundGroups,
        appState.outbounds,
        appState.endpoints,
        appState.selectors,
        editing?.tag,
        selectedGroupId,
    ) {
        selectableDetourOutbounds(
            state = appState,
            excludedTag = editing?.tag.orEmpty(),
            excludedManagedGroupId = selectedGroupId,
            includeGlobalSelector = false,
        )
    }
    val referenceOptions = mapOf(
        "detour" to detourChoices.map { choice ->
            OutboundReferenceOption(choice.tag, choice.localizedLabel())
        },
        "domain_resolver" to appState.dnsServers
            .distinctBy { server -> server.tag }
            .map { server ->
                OutboundReferenceOption(
                    value = server.tag,
                    label = server.remarks.ifBlank { dnsServerTypeLabel(server.type) },
                )
            },
    )
    val referenceValues = referenceOptions.mapValues { (_, options) ->
        options.map(OutboundReferenceOption::value)
    }
    val errors = if (attemptedSave) {
        (document.validate() + document.validateReferences(referenceValues))
            .associateBy { it.path }
    } else {
        emptyMap()
    }
    val stateChangedMessage = stringResource(R.string.outbound_group_sync_failed)
    val invalidMessage = stringResource(R.string.outbound_import_failed)
    val copiedMessage = stringResource(R.string.common_copied)
    fun switchTo(targetId: Int) {
        if (stateStore.state.value.outbounds.none { it.id == targetId }) {
            scope.launch { services.tipNotifier.show(stateChangedMessage) }
            return
        }
        focusManager.clearFocus(force = true)
        activeOutboundId = targetId
    }
    fun save(switchTargetId: Int? = null) {
        if (saving) return
        attemptedSave = true
        val currentErrors = document.validate() + document.validateReferences(referenceValues)
        when {
            selectedGroupId == 0 -> {
                pendingSwitchId = null
                scope.launch {
                    services.tipNotifier.show(resources.getString(R.string.outbound_group_required))
                }
            }
            currentErrors.isNotEmpty() -> {
                pendingSwitchId = null
                scope.launch { services.tipNotifier.show(invalidMessage) }
            }
            else -> {
                val imported = document.toImported(remarks)
                val draft = OutboundDraft(
                    groupId = selectedGroupId,
                    remarks = imported.remarks,
                    type = imported.type,
                    json = imported.json,
                )
                saving = true
                scope.launch {
                    try {
                        when (val result = services.outboundRepository.save(editing, draft)) {
                            is OutboundCommandResult.Saved -> {
                                if (switchTargetId == null) {
                                    navigator.pop()
                                } else {
                                    switchTo(switchTargetId)
                                }
                            }
                            OutboundCommandResult.Conflict -> services.tipNotifier.show(stateChangedMessage)
                            is OutboundCommandResult.Invalid -> services.tipNotifier.show(invalidMessage)
                            is OutboundCommandResult.PersistenceFailed -> services.tipNotifier.showError(
                                result.error,
                                invalidMessage,
                                FailureLogContext(operation = "outbound_save", stage = "persist"),
                            )
                            else -> error("Unexpected outbound save result: $result")
                        }
                    } finally {
                        pendingSwitchId = null
                        saving = false
                    }
                }
            }
        }
    }

    EditorPageScaffold(
        outerPadding = padding,
        isWideScreen = isWideScreen,
        // The first section title provides the top content spacing.
        topExtra = 0.dp,
        title = {
            Column {
                Text(
                    stringResource(
                        if (editing == null) R.string.outbound_manual_add
                        else R.string.outbound_manual_edit,
                    ),
                )
                Text(
                    schema.title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        saving = saving,
        saveEnabled = true,
        onBack = navigator::pop,
        onSave = { save() },
        actions = {
            if (editing != null) {
                AsteriskCodeActionButton(
                    icon = Icons.Rounded.ContentCopy,
                    label = stringResource(R.string.common_copy),
                    onClick = {
                        scope.launch {
                            clipboard.setPlainText(
                                JsonObject(document.configurationForExport() - "tag").toString(),
                            )
                            services.tipNotifier.show(copiedMessage)
                        }
                    },
                    enabled = !saving,
                )
            }
        },
    ) { contentPadding ->
        val listGroupId = editing?.groupId ?: selectedGroupId
        val groupEntries = remember(appState.outbounds, listGroupId) {
            appState.outbounds.filter { it.groupId == listGroupId }.map { outbound ->
                EditorListItem(outbound.id, outbound.remarks.ifBlank { outbound.type })
            }
        }
        EditorListPane(
            title = stringResource(R.string.outbound_management),
            entries = groupEntries,
            selectedId = editing?.id,
            padding = contentPadding,
            onSelect = select@{ targetId ->
                if (saving || targetId == activeOutboundId) return@select
                if (document.value != initialDocument.value || remarks != editing?.remarks.orEmpty() ||
                    selectedGroupId != originalGroupId
                ) {
                    focusManager.clearFocus(force = true)
                    pendingSwitchId = targetId
                } else {
                    switchTo(targetId)
                }
            },
            selectionEnabled = !saving,
        ) {
            key(activeOutboundId) {
                LazyColumn(
                    modifier = Modifier.pageReadableWidth(maxWidth = 800.dp),
                    contentPadding = contentPadding,
                ) {
                    item(key = "identity") {
                        EditorSectionCard(
                            title = stringResource(R.string.outbound_editor_section_identity),
                            description = stringResource(R.string.outbound_editor_section_identity_summary),
                        ) {
                            OutlinedTextField(
                                value = remarks,
                                onValueChange = { remarks = it },
                                label = { Text(stringResource(R.string.outbound_remarks)) },
                                singleLine = true,
                                shape = AsteriskShapeTokens.InnerContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                            SettingsDropdownRow(
                                title = stringResource(R.string.outbound_group),
                                icon = Icons.Rounded.Folder,
                                items = visibleGroups.map { it.displayName() },
                                selectedIndex = visibleGroups
                                    .indexOfFirst { it.id == selectedGroupId }
                                    .coerceAtLeast(0),
                                onSelectedIndexChange = { index ->
                                    selectedGroupId = visibleGroups[index].id
                                },
                            )
                        }
                    }

                    outboundEditorContent(
                        state = OutboundEditorContentState(
                            schema = schema,
                            document = document,
                            errors = errors,
                            referenceOptions = referenceOptions,
                            onDocumentChange = { document = it },
                        ),
                    )

                    item(key = "bottom_space") { Spacer(Modifier.width(1.dp)) }
                }
            }
        }
    }
    pendingSwitchId?.let { targetId ->
        AlertDialog(
            onDismissRequest = { if (!saving) pendingSwitchId = null },
            properties = DialogProperties(dismissOnBackPress = !saving, dismissOnClickOutside = !saving),
            title = { Text(stringResource(R.string.editor_switch_unsaved_title)) },
            text = { Text(stringResource(R.string.editor_switch_unsaved_message)) },
            confirmButton = {
                TextButton(onClick = { save(targetId) }, enabled = !saving) {
                    Text(stringResource(R.string.editor_switch_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSwitchId = null }, enabled = !saving) {
                    Text(stringResource(R.string.editor_switch_cancel))
                }
                TextButton(
                    onClick = {
                        pendingSwitchId = null
                        switchTo(targetId)
                    },
                    enabled = !saving,
                ) {
                    Text(
                        stringResource(R.string.editor_switch_discard),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }
}

@Composable
private fun app.OutboundGroupState.displayName(): String = name
