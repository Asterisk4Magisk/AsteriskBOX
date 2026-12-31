// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.endpoint

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import ui.components.AsteriskOverflowMenuButton
import ui.components.AsteriskCountedTitle
import ui.components.AsteriskSearchTopAppBar
import ui.components.AsteriskScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalNavigator
import app.LocalUpdateAppState
import app.SingBoxEndpointState
import app.SupportedSingBoxEndpointTypes
import app.collectAppState
import app.navigation.Route
import app.withRemovedManagedOutboundTags
import engine.singbox.config.validateSingBoxRuntimeConfiguration
import features.importing.ImportOperation
import features.importing.ImportResultDialog
import features.outbound.display.OutboundQrCodeDialog
import features.importing.ImportResultPresentation
import features.importing.ImportSource
import features.importing.ImportStage
import features.importing.importFailureResultPresentation
import features.importing.readImportFile
import features.importing.reportImportFailure
import features.importing.toImportResultPresentation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.R
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import ui.clipboard.getPlainText
import ui.clipboard.setPlainText
import ui.components.AsteriskInfoChip
import ui.components.EditDeleteDropdownMenu
import ui.components.ManagementCardContent
import ui.components.ManagementCardGrid
import ui.components.WarningConfirmDialog
import ui.components.animateDraggedCardLift
import ui.components.draggedCardLift
import ui.components.longPressReorderDragHandle
import ui.components.rememberReorderPreview
import ui.components.reorderByIds
import ui.components.singBoxOptionLabel
import ui.components.verticalReorderScrollThresholdPadding
import ui.layout.pageContentPaddingWithCutout
import ui.layout.pageListPadding
import ui.theme.AsteriskMotion
import ui.theme.AsteriskShapeTokens
import ui.icons.AsteriskIcons as Icons

@Composable
internal fun EndpointListPage(padding: PaddingValues) {
    val stateStore = LocalAppStateStore.current
    val appState by stateStore.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val navigator = LocalNavigator.current
    val services = LocalAppServices.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var addMenuExpanded by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var importResultPresentation by remember {
        mutableStateOf<ImportResultPresentation?>(null)
    }
    var qr by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingDelete by remember { mutableStateOf<SingBoxEndpointState?>(null) }
    val typeLabels = SupportedSingBoxEndpointTypes.associateWith { endpointTypeTitle(it) }
    val keyword = query.trim()
    val visibleEndpoints = remember(appState.endpoints, keyword, typeLabels) {
        if (keyword.isEmpty()) return@remember appState.endpoints
        appState.endpoints.filter { endpoint ->
            endpoint.remarks.contains(keyword, ignoreCase = true) ||
                endpoint.type.contains(keyword, ignoreCase = true) ||
                typeLabels[endpoint.type].orEmpty().contains(keyword, ignoreCase = true)
        }
    }
    val importFailedMessage = stringResource(R.string.endpoint_import_failed)
    val stateChangedMessage = stringResource(R.string.endpoint_import_state_changed)
    val emptyClipboardMessage = stringResource(R.string.common_clipboard_empty)
    val copiedMessage = stringResource(R.string.common_copied)
    val importEffectsMotion = AsteriskMotion.fastEffects<Float>()

    suspend fun importContent(
        content: String,
        source: ImportSource,
        fileName: String? = null,
    ) {
        if (importing) return
        importing = true
        var stage = ImportStage.PARSE
        try {
            val snapshot = stateStore.state.value
            val parsed = withContext(Dispatchers.Default) {
                if (fileName == null) {
                    EndpointImportPipeline.parseOutcome(content)
                } else {
                    EndpointImportPipeline.parseFileOutcome(content, fileName)
                }
            }
            val plan = snapshot.planEndpointImport(parsed)
            if (!plan.committed) {
                importResultPresentation =
                    plan.outcome.toImportResultPresentation(committed = false)
                return
            }
            stage = ImportStage.VALIDATE
            withContext(Dispatchers.IO) {
                validateSingBoxRuntimeConfiguration(
                    context = context,
                    state = plan.state,
                )
            }
            stage = ImportStage.COMMIT
            val committed = stateStore.compareAndSet(snapshot, plan.state)
            if (committed) {
                val presentation =
                    plan.outcome.toImportResultPresentation(committed = true)
                if (presentation.showDialog) {
                    importResultPresentation = presentation
                } else {
                    services.tipNotifier.show(
                        resources.getQuantityString(
                            R.plurals.endpoint_import_success,
                            plan.outcome.accepted.size,
                            plan.outcome.accepted.size,
                        ),
                    )
                }
            } else {
                reportImportFailure(
                    operation = ImportOperation.ENDPOINT,
                    source = source,
                    stage = ImportStage.COMMIT,
                )
                importResultPresentation =
                    importFailureResultPresentation(stateChangedMessage)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            reportImportFailure(
                operation = ImportOperation.ENDPOINT,
                source = source,
                stage = stage,
                error = error,
            )
            importResultPresentation =
                importFailureResultPresentation(importFailedMessage)
        } finally {
            importing = false
        }
    }

    fun importClipboard() {
        scope.launch {
            val content = clipboard.getPlainText().orEmpty()
            if (content.isBlank()) {
                services.tipNotifier.show(emptyClipboardMessage)
            } else {
                importContent(content, ImportSource.CLIPBOARD)
            }
        }
    }

    fun importFile() {
        scope.launch {
            try {
                val uri = services.importFilePicker() ?: return@launch
                val file = withContext(Dispatchers.IO) { context.readImportFile(uri) }
                importContent(file.content, ImportSource.FILE, file.displayName)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                reportImportFailure(
                    operation = ImportOperation.ENDPOINT,
                    source = ImportSource.FILE,
                    stage = ImportStage.READ,
                    error = error,
                )
                importResultPresentation =
                    importFailureResultPresentation(importFailedMessage)
            }
        }
    }

    AsteriskScaffold(
        topBar = {
            Column {
                AsteriskSearchTopAppBar(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(R.string.endpoint_search),
                    title = {
                        AsteriskCountedTitle(
                            title = stringResource(R.string.settings_endpoint_management),
                            count = visibleEndpoints.size,
                            countRes = R.plurals.endpoint_count,
                            animationLabel = "endpoint-count",
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                stringResource(R.string.common_back),
                            )
                        }
                    },
                    actions = {
                        Box {
                            IconButton(
                                onClick = { addMenuExpanded = true },
                                enabled = !importing,
                            ) {
                                AnimatedContent(
                                    targetState = importing,
                                    transitionSpec = AsteriskMotion.fadeThrough(importEffectsMotion),
                                    label = "endpoint-import-progress",
                                ) { inProgress ->
                                    if (inProgress) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    } else {
                                        Icon(
                                            Icons.Rounded.Add,
                                            stringResource(R.string.endpoint_add),
                                        )
                                    }
                                }
                            }
                            DropdownMenu(
                                expanded = addMenuExpanded,
                                onDismissRequest = { addMenuExpanded = false },
                            ) {
                                SupportedSingBoxEndpointTypes.forEach { type ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(
                                                    singBoxOptionLabel(
                                                        endpointTypeTitle(type),
                                                        type,
                                                    ),
                                                )
                                                Text(
                                                    endpointTypeSummary(type),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        },
                                        leadingIcon = {
                                            Icon(endpointTypeIcon(type), contentDescription = null)
                                        },
                                        onClick = {
                                            addMenuExpanded = false
                                            navigator.push(
                                                Route.EndpointEdit(
                                                    type = type,
                                                ),
                                            )
                                        },
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(stringResource(R.string.common_import_from_clipboard))
                                            Text(
                                                stringResource(
                                                    R.string.endpoint_import_formats_summary,
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.ContentPaste, contentDescription = null)
                                    },
                                    onClick = {
                                        addMenuExpanded = false
                                        importClipboard()
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(stringResource(R.string.endpoint_import_file))
                                            Text(
                                                stringResource(
                                                    R.string.endpoint_import_safety_summary,
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.FileDownload, contentDescription = null)
                                    },
                                    onClick = {
                                        addMenuExpanded = false
                                        importFile()
                                    },
                                )
                            }
                        }
                    },
                )
            }
        },
    ) { innerPadding ->
        val contentPadding = pageListPadding(pageContentPaddingWithCutout(innerPadding, padding))
        val gridState = rememberLazyGridState()
        val reorderEnabled = keyword.isEmpty() && visibleEndpoints.size > 1 && !importing
        val preview = rememberReorderPreview(
            items = visibleEndpoints,
            key = SingBoxEndpointState::id,
            enabled = reorderEnabled,
        ) { ids ->
            updateAppState { state ->
                state.copy(endpoints = state.endpoints.reorderByIds(ids, SingBoxEndpointState::id))
            }
            true
        }
        val reorderableState = rememberReorderableLazyGridState(
            lazyGridState = gridState,
            scrollThresholdPadding = verticalReorderScrollThresholdPadding(contentPadding),
        ) { from, to -> preview.onMove(from.index, to.index) }
        ManagementCardGrid(contentPadding = contentPadding, state = gridState) { multiColumn ->
            if (visibleEndpoints.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EndpointEmptyState(hasQuery = keyword.isNotEmpty())
                }
            } else {
                items(preview.items, key = SingBoxEndpointState::id) { endpoint ->
                    ReorderableItem(
                        state = reorderableState,
                        key = endpoint.id,
                        enabled = reorderEnabled,
                        modifier = Modifier.fillMaxWidth(),
                        animateItemModifier = Modifier.animateItem(),
                    ) { isDragging ->
                        EndpointCard(
                            endpoint = endpoint,
                            multiColumn = multiColumn,
                            isDragging = isDragging && reorderEnabled,
                            onEdit = {
                                navigator.push(Route.EndpointEdit(endpointId = endpoint.id))
                            },
                            onShowQr = { qr = endpoint.remarks to it },
                            onCopy = { url ->
                                scope.launch {
                                    clipboard.setPlainText(url ?: endpointJsonForEditing(endpoint.json))
                                    services.tipNotifier.show(copiedMessage)
                                }
                            },
                            onDelete = { pendingDelete = endpoint },
                            modifier = Modifier.longPressReorderDragHandle(
                                scope = this,
                                enabled = reorderEnabled,
                                preview = preview,
                            ),
                        )
                    }
                }
            }
        }
    }

    qr?.let { [title, url] ->
        OutboundQrCodeDialog(title, url) { qr = null }
    }
    WarningConfirmDialog(
        show = pendingDelete != null,
        title = stringResource(R.string.endpoint_delete_title),
        summary = stringResource(
            R.string.endpoint_delete_message,
            pendingDelete?.remarks?.ifBlank {
                pendingDelete?.type?.let(typeLabels::get).orEmpty()
            }.orEmpty(),
        ),
        dismissText = stringResource(R.string.common_cancel),
        confirmText = stringResource(R.string.common_delete),
        onDismissRequest = { pendingDelete = null },
        onConfirm = {
            val endpointId = pendingDelete?.id
            if (endpointId != null) {
                updateAppState { state ->
                    val removed = state.endpoints.firstOrNull { endpoint -> endpoint.id == endpointId }
                    state.copy(
                        endpoints = state.endpoints.filterNot { endpoint -> endpoint.id == endpointId },
                    ).withRemovedManagedOutboundTags(setOfNotNull(removed?.tag))
                }
            }
            pendingDelete = null
        },
    )

    importResultPresentation?.let { presentation ->
        ImportResultDialog(
            presentation = presentation,
            onDismissRequest = { importResultPresentation = null },
        )
    }
}

@Composable
private fun EndpointCard(
    endpoint: SingBoxEndpointState,
    multiColumn: Boolean,
    isDragging: Boolean,
    onEdit: () -> Unit,
    onCopy: (String?) -> Unit,
    onShowQr: (String) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val containerColor by animateColorAsState(
        targetValue = if (isDragging) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = AsteriskMotion.effects(),
        label = "endpoint-card-color",
    )
    val lift = animateDraggedCardLift(isDragging, label = "endpoint-card")
    Card(
        onClick = onEdit,
        modifier = modifier.draggedCardLift(lift, cornerRadius = AsteriskShapeTokens.InnerContainerRadius),
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        val type = endpointTypeTitle(endpoint.type)
        val title = endpoint.remarks.ifBlank { type }
        val menu: @Composable () -> Unit = {
            Box {
                AsteriskOverflowMenuButton(
                    onClick = { menuExpanded = true },
                    contentDescription = stringResource(R.string.common_more),
                )
                EditDeleteDropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    onEdit = onEdit,
                    onDelete = onDelete,
                    showDividerBeforeDelete = false,
                ) {
                    if (menuExpanded && endpoint.type == "wireguard") {
                        remember(endpoint.json, endpoint.remarks) {
                            wireGuardShareUrl(endpoint.json, endpoint.remarks)
                        }?.let { url ->
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.outbound_share_url)) },
                                leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                                onClick = {
                                    menuExpanded = false
                                    onCopy(url)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.outbound_share_qr)) },
                                leadingIcon = { Icon(Icons.Rounded.QrCodeScanner, null) },
                                onClick = {
                                    menuExpanded = false
                                    onShowQr(url)
                                },
                            )
                        }
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.outbound_share_json)) },
                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onCopy(null)
                        },
                    )
                }
            }
        }
        if (multiColumn) {
            ManagementCardContent(title = title, multiColumn = true, menu = menu) {
                AsteriskInfoChip(text = type)
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        type,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                menu()
            }
        }
    }
}

@Composable
private fun EndpointEmptyState(hasQuery: Boolean) {
    val effectsMotion = AsteriskMotion.effects<Float>()
    val spatialMotion = AsteriskMotion.spatial<Float>()
    AnimatedVisibility(
        visible = true,
        enter = AsteriskMotion.scaleFadeEnter(effectsMotion, spatialMotion),
        exit = AsteriskMotion.scaleFadeExit(effectsMotion, spatialMotion),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 72.dp, horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                if (hasQuery) Icons.Rounded.SearchOff else Icons.Rounded.VpnLock,
                contentDescription = null,
                modifier = Modifier.size(42.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(
                    if (hasQuery) R.string.common_no_matches else R.string.endpoint_empty,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(
                    if (hasQuery) {
                        R.string.endpoint_search_empty_summary
                    } else {
                        R.string.endpoint_empty_summary
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun endpointTypeTitle(type: String): String = stringResource(
    when (type) {
        "wireguard" -> R.string.endpoint_type_wireguard
        "tailscale" -> R.string.endpoint_type_tailscale
        "openconnect" -> R.string.endpoint_type_openconnect
        "openvpn-client" -> R.string.endpoint_type_openvpn_client
        "masque-client" -> R.string.endpoint_type_masque_client
        else -> R.string.endpoint_editor_invalid
    },
)

@Composable
internal fun endpointTypeSummary(type: String): String = stringResource(
    when (type) {
        "wireguard" -> R.string.endpoint_type_wireguard_summary
        "tailscale" -> R.string.endpoint_type_tailscale_summary
        "openconnect" -> R.string.endpoint_type_openconnect_summary
        "openvpn-client" -> R.string.endpoint_type_openvpn_client_summary
        "masque-client" -> R.string.endpoint_type_masque_client_summary
        else -> R.string.endpoint_editor_invalid
    },
)

internal fun endpointTypeIcon(type: String): ImageVector = when (type) {
    "wireguard" -> Icons.Rounded.Lan
    "tailscale" -> Icons.Rounded.Hub
    "openconnect" -> Icons.Rounded.Security
    "openvpn-client" -> Icons.Rounded.VpnLock
    "masque-client" -> Icons.Rounded.Router
    else -> Icons.Rounded.Router
}
