// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.list

import android.content.Context
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalIsWideScreen
import app.LocalMainDestinationState
import app.LocalNavigator
import app.LocalUpdateAppState
import app.OutboundGroupState
import app.OutboundState
import app.R
import app.collectAppState
import app.modes.OutboundListSortDefault
import app.navigation.MainDestination
import app.navigation.Route
import engine.singbox.config.validateSingBoxRuntimeConfiguration
import features.importing.ImportOperation
import features.importing.ImportResultDialog
import features.importing.ImportResultPresentation
import features.importing.ImportSource
import features.importing.ImportStage
import features.importing.importFailureContext
import features.importing.importFailureResultPresentation
import features.importing.readImportUtf8WithinLimit
import features.importing.reportImportFailure
import features.importing.toImportResultPresentation
import features.logs.FailureLogContext
import features.outbound.display.OutboundQrCodeDialog
import features.outbound.display.copyOutboundGroupShareLinks
import features.outbound.editor.OutboundEditorRegistry
import features.outbound.group.OutboundGroupEmptyState
import features.outbound.share.OutboundShareAction
import features.outbound.share.isXdriveLink
import features.outbound.share.outboundShareUrlPayload
import features.outbound.usecase.OutboundCommandResult
import features.outbound.usecase.importer.singBoxOutboundConfigFormatter
import features.outbound.usecase.outboundJsonWithoutManagedIdentity
import features.outbound.usecase.parseOutboundImportContent
import features.outbound.usecase.planOutboundImport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ui.clipboard.getPlainText
import ui.clipboard.setPlainText
import ui.components.AsteriskFilterChip
import ui.components.AsteriskScaffold
import ui.components.AsteriskSearchTopAppBar
import ui.components.AsteriskTopBarControls
import ui.components.WarningConfirmDialog
import ui.components.rememberReorderPreview
import ui.components.singBoxOptionLabel
import ui.layout.pageContentPaddingWithCutout
import ui.layout.pageListPadding
import ui.layout.pageReadableWidth
import ui.theme.AsteriskMotion
import ui.icons.AsteriskIcons as Icons

private enum class OutboundImportMenuLevel {
    MAIN,
    MANUAL,
}

private data class OutboundBatchDeletion(
    val action: OutboundBatchDeleteAction,
    val groupName: String,
    val outbounds: List<OutboundState>,
    val groupOutbounds: List<OutboundState>,
)

internal val OutboundBatchDeleteAction.titleResource: Int
    get() = when (this) {
        OutboundBatchDeleteAction.DUPLICATES -> R.string.outbound_delete_duplicates
        OutboundBatchDeleteAction.INVALID -> R.string.outbound_delete_invalid
        OutboundBatchDeleteAction.ALL -> R.string.outbound_delete_all
    }

private val OutboundBatchDeleteAction.emptyResource: Int
    get() = when (this) {
        OutboundBatchDeleteAction.DUPLICATES -> R.string.outbound_no_duplicates
        OutboundBatchDeleteAction.INVALID -> R.string.outbound_no_invalid
        OutboundBatchDeleteAction.ALL -> R.string.outbound_no_proxy_servers_to_delete
    }

private data class OutboundQrDialogState(
    val title: String,
    val url: String,
)

@Composable
internal fun OutboundListPage(
    padding: PaddingValues,
    embeddedInProxyTab: Boolean = false,
    onInteractionActiveChange: (Boolean) -> Unit = {},
) {
    val stateStore = LocalAppStateStore.current
    val appState by stateStore.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val navigator = LocalNavigator.current
    val mainDestinationState = LocalMainDestinationState.current
    val services = LocalAppServices.current
    val isWideScreen = LocalIsWideScreen.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var activeOperations by remember { mutableIntStateOf(0) }
    var activeChildInteractions by remember { mutableIntStateOf(0) }
    val interactionCallback by rememberUpdatedState(onInteractionActiveChange)
    val onChildInteractionChange: (Int) -> Unit = remember {
        { delta ->
            activeChildInteractions += delta
            if (delta > 0) interactionCallback(true)
        }
    }
    fun launchOperation(block: suspend CoroutineScope.() -> Unit) =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            activeOperations += 1
            interactionCallback(true)
            try {
                block()
            } finally {
                activeOperations -= 1
            }
        }
    val pingState by services.outboundPingRuntime.state.collectAsState()
    val outboundIndex = remember(appState.outbounds) {
        services.outboundListProjectionCache.build(appState.outbounds)
    }
    val groups = appState.outboundGroups
    val pagerState = rememberPagerState(pageCount = { groups.size.coerceAtLeast(1) })
    var importMenuExpanded by remember { mutableStateOf(false) }
    var importMenuLevel by remember { mutableStateOf(OutboundImportMenuLevel.MAIN) }
    val manualImportMenuScrollState = rememberScrollState()
    val manualImportMenuHeight = with(LocalDensity.current) {
        outboundImportManualMenuHeightDp(
            windowHeightDp = LocalWindowInfo.current.containerSize.height.toDp().value.toInt(),
        ).dp
    }
    var query by rememberSaveable { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<OutboundState?>(null) }
    var deletingOutboundId by remember { mutableStateOf<Int?>(null) }
    var pendingBatchDelete by remember { mutableStateOf<OutboundBatchDeletion?>(null) }
    var deletingBatch by remember { mutableStateOf(false) }
    val reorderMutex = remember { Mutex() }
    var qrCodeDialogState by remember { mutableStateOf<OutboundQrDialogState?>(null) }
    var importResultPresentation by remember {
        mutableStateOf<ImportResultPresentation?>(null)
    }
    val interactionActive = activeOperations > 0 || activeChildInteractions > 0 ||
        importMenuExpanded || pendingDelete != null || pendingBatchDelete != null || qrCodeDialogState != null ||
        importResultPresentation != null
    SideEffect {
        // Nested effects can acquire interaction during apply, after this composition read.
        interactionCallback(interactionActive || activeChildInteractions > 0)
    }
    DisposableEffect(Unit) {
        onDispose { interactionCallback(false) }
    }
    val selectedGroup = groups.getOrNull(pagerState.currentPage) ?: groups.firstOrNull()
    val selectedOutbounds = outboundIndex.visible(
        groupId = selectedGroup?.id ?: Int.MIN_VALUE,
        query = "",
        sort = OutboundListSortDefault,
        pingState = pingState,
    ).map(OutboundListItem::outbound)
    val visibleCount = outboundIndex.visible(
        groupId = selectedGroup?.id ?: Int.MIN_VALUE,
        query = query,
        sort = appState.outboundListSort,
        pingState = pingState,
    ).size
    val columns = resolveOutboundListColumns(appState.outboundListLayout, isWideScreen)
    val importFailedMessage = stringResource(R.string.outbound_import_failed)
    val stateChangedMessage = stringResource(R.string.outbound_group_sync_failed)
    val emptyClipboardMessage = stringResource(R.string.common_clipboard_empty)
    val copiedMessage = stringResource(R.string.common_copied)
    val copyJsonFailedMessage = stringResource(R.string.outbound_share_json_failed)
    val xdriveNotice = stringResource(R.string.outbound_share_xdrive_notice)
    val noPingTargetsMessage = stringResource(R.string.outbound_ping_no_targets)

    LaunchedEffect(appState.outbounds) {
        services.outboundPingRuntime.reconcile(appState.outbounds)
    }

    LaunchedEffect(groups.map(OutboundGroupState::id)) {
        if (pagerState.currentPage > groups.lastIndex && groups.isNotEmpty()) {
            pagerState.scrollToPage(groups.lastIndex)
        }
    }

    suspend fun importContent(content: String, source: ImportSource) {
        val targetGroupId = selectedGroup?.id ?: return
        var stage = ImportStage.PARSE
        try {
            val formatter = context.singBoxOutboundConfigFormatter(stateStore.state.value.runMode)
            val result = withContext(Dispatchers.Default) {
                parseOutboundImportContent(content, formatter)
            }
            val snapshot = stateStore.state.value
            val plan = snapshot.planOutboundImport(
                groupId = targetGroupId,
                parsed = result,
                replaceGroup = false,
                strict = false,
            )
            if (!plan.committed) {
                importResultPresentation = plan.outcome.toImportResultPresentation(
                    committed = false,
                )
                return
            }
            val candidateState = plan.state
            stage = ImportStage.VALIDATE
            withContext(Dispatchers.IO) {
                validateSingBoxRuntimeConfiguration(context, candidateState)
            }
            stage = ImportStage.COMMIT
            when (val persistResult = services.outboundRepository.persistImport(snapshot, candidateState)) {
                OutboundCommandResult.ImportPersisted -> {
                    val presentation = plan.outcome.toImportResultPresentation(committed = true)
                    if (presentation.showDialog) {
                        importResultPresentation = presentation
                    } else {
                        services.tipNotifier.show(
                            resources.getQuantityString(
                                R.plurals.outbound_import_success,
                                plan.outcome.accepted.size,
                                plan.outcome.accepted.size,
                            ),
                        )
                    }
                }
                OutboundCommandResult.Conflict -> {
                    reportImportFailure(
                        operation = ImportOperation.OUTBOUND,
                        source = source,
                        stage = ImportStage.COMMIT,
                    )
                    importResultPresentation = importFailureResultPresentation(stateChangedMessage)
                }
                is OutboundCommandResult.Invalid -> {
                    reportImportFailure(
                        operation = ImportOperation.OUTBOUND,
                        source = source,
                        stage = ImportStage.VALIDATE,
                        error = persistResult.error,
                    )
                    importResultPresentation = importFailureResultPresentation(
                        persistResult.error.message ?: importFailedMessage,
                    )
                }
                is OutboundCommandResult.PersistenceFailed -> {
                    reportImportFailure(
                        operation = ImportOperation.OUTBOUND,
                        source = source,
                        stage = ImportStage.COMMIT,
                        error = persistResult.error,
                    )
                    importResultPresentation = importFailureResultPresentation(
                        persistResult.error.message ?: importFailedMessage,
                    )
                }
                else -> error("Unexpected outbound import result: $persistResult")
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            reportImportFailure(
                operation = ImportOperation.OUTBOUND,
                source = source,
                stage = stage,
                error = error,
            )
            importResultPresentation = importFailureResultPresentation(
                error.message ?: importFailedMessage,
            )
        }
    }

    fun importQrCode() {
        launchOperation {
            try {
                services.qrCodeScanner()
                    ?.trim()
                    ?.takeIf(String::isNotBlank)
                    ?.let { importContent(it, ImportSource.QR_CODE) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                services.tipNotifier.showError(
                    error,
                    importFailedMessage,
                    importFailureContext(
                        ImportOperation.OUTBOUND,
                        ImportSource.QR_CODE,
                        ImportStage.READ,
                    ),
                )
            }
        }
    }

    fun importClipboard() {
        launchOperation {
            try {
                val content = clipboard.getPlainText().orEmpty()
                require(content.isNotBlank()) { emptyClipboardMessage }
                importContent(content, ImportSource.CLIPBOARD)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                services.tipNotifier.showError(
                    error,
                    importFailedMessage,
                    importFailureContext(
                        ImportOperation.OUTBOUND,
                        ImportSource.CLIPBOARD,
                        ImportStage.READ,
                    ),
                )
            }
        }
    }

    fun importFile() {
        launchOperation {
            try {
                val uri = services.importFilePicker() ?: return@launchOperation
                val content = withContext(Dispatchers.IO) { context.readOutboundImportFile(uri) }
                importContent(content, ImportSource.FILE)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                services.tipNotifier.showError(
                    error,
                    importFailedMessage,
                    importFailureContext(
                        ImportOperation.OUTBOUND,
                        ImportSource.FILE,
                        ImportStage.READ,
                    ),
                )
            }
        }
    }

    fun pingOutbounds(
        targets: List<OutboundState>,
    ) {
        val testable = targets.filter { outbound ->
            outboundIndex.item(outbound.id)?.pingHost != null
        }
        if (testable.isEmpty()) {
            launchOperation { services.tipNotifier.show(noPingTargetsMessage) }
            return
        }
        services.outboundPingRuntime.start(testable)
    }

    suspend fun handleOutboundCommandResult(
        result: OutboundCommandResult,
        expectedSuccess: OutboundCommandResult,
        operation: String,
        onSuccess: suspend () -> Unit = {},
    ) {
        when (result) {
            expectedSuccess -> onSuccess()
            OutboundCommandResult.Conflict -> services.tipNotifier.show(stateChangedMessage)
            is OutboundCommandResult.Invalid -> services.tipNotifier.show(importFailedMessage)
            is OutboundCommandResult.PersistenceFailed -> services.tipNotifier.showError(
                result.error,
                importFailedMessage,
                FailureLogContext(operation = operation, stage = "persist"),
            )
            else -> error("Unexpected $operation result: $result")
        }
    }

    AsteriskScaffold(
        topBar = {
            Column {
                AsteriskSearchTopAppBar(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(R.string.outbound_search),
                    title = {
                        Column {
                            Text(stringResource(R.string.outbound_management))
                            val countEffectsMotion = AsteriskMotion.fastEffects<Float>()
                            AnimatedContent(
                                targetState = visibleCount,
                                transitionSpec = AsteriskMotion.fadeThrough(countEffectsMotion),
                                label = "outbound-count",
                            ) { count ->
                                Text(
                                    text = pluralStringResource(R.plurals.outbound_count, count, count),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        if (!embeddedInProxyTab) {
                            IconButton(onClick = navigator::pop) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowBack,
                                    stringResource(R.string.common_back),
                                )
                            }
                        }
                    },
                    actions = {
                        Box {
                            IconButton(
                                onClick = {
                                    importMenuLevel = OutboundImportMenuLevel.MAIN
                                    importMenuExpanded = true
                                },
                                enabled = selectedGroup != null,
                            ) {
                                Icon(Icons.Rounded.Add, stringResource(R.string.outbound_import))
                            }
                            val menuSpatialMotion = AsteriskMotion.fastSpatial<IntOffset>()
                            val menuSizeMotion = AsteriskMotion.fastSpatial<IntSize>()
                            val menuEffectsMotion = AsteriskMotion.fastEffects<Float>()
                            DropdownMenu(
                                expanded = importMenuExpanded,
                                onDismissRequest = { importMenuExpanded = false },
                                modifier = Modifier.width(OutboundImportMenuWidth),
                            ) {
                                AnimatedContent(
                                    targetState = importMenuLevel,
                                    modifier = Modifier.fillMaxWidth(),
                                    transitionSpec = AsteriskMotion.horizontalSlideFade(
                                        spatialSpec = menuSpatialMotion,
                                        effectsSpec = menuEffectsMotion,
                                        sizeSpec = menuSizeMotion,
                                    ) {
                                        if (targetState == OutboundImportMenuLevel.MAIN) -1 else 1
                                    },
                                    contentAlignment = Alignment.TopStart,
                                    label = "outbound-import-level",
                                ) { level ->
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        when (level) {
                                            OutboundImportMenuLevel.MAIN -> {
                                                OutboundMenuItem(
                                                    text = stringResource(R.string.outbound_import_qr),
                                                    icon = Icons.Rounded.QrCodeScanner,
                                                    onClick = {
                                                        importMenuExpanded = false
                                                        importQrCode()
                                                    },
                                                )
                                                OutboundMenuItem(
                                                    text = stringResource(R.string.common_import_from_clipboard),
                                                    icon = Icons.Rounded.ContentPaste,
                                                    onClick = {
                                                        importMenuExpanded = false
                                                        importClipboard()
                                                    },
                                                )
                                                OutboundMenuItem(
                                                    text = stringResource(R.string.outbound_import_file),
                                                    icon = Icons.Rounded.FileDownload,
                                                    onClick = {
                                                        importMenuExpanded = false
                                                        importFile()
                                                    },
                                                )
                                                HorizontalDivider()
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            stringResource(R.string.outbound_import_manual),
                                                        )
                                                    },
                                                    leadingIcon = {
                                                        Icon(Icons.Rounded.EditNote, contentDescription = null)
                                                    },
                                                    trailingIcon = {
                                                        Icon(
                                                            Icons.Rounded.ChevronRight,
                                                            contentDescription = null,
                                                        )
                                                    },
                                                    onClick = {
                                                        launchOperation {
                                                            manualImportMenuScrollState.scrollTo(0)
                                                            importMenuLevel =
                                                                OutboundImportMenuLevel.MANUAL
                                                        }
                                                    },
                                                )
                                            }
                                            OutboundImportMenuLevel.MANUAL -> {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(manualImportMenuHeight),
                                                ) {
                                                    DropdownMenuItem(
                                                        text = {
                                                            Text(
                                                                stringResource(
                                                                    R.string.outbound_import_manual,
                                                                ),
                                                            )
                                                        },
                                                        leadingIcon = {
                                                            Icon(
                                                                Icons.Rounded.ChevronLeft,
                                                                contentDescription = null,
                                                            )
                                                        },
                                                        onClick = {
                                                            importMenuLevel =
                                                                OutboundImportMenuLevel.MAIN
                                                        },
                                                    )
                                                    HorizontalDivider()
                                                    Column(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .weight(1f)
                                                            .verticalScroll(
                                                                manualImportMenuScrollState,
                                                            ),
                                                    ) {
                                                        OutboundEditorRegistry.descriptors.forEach { descriptor ->
                                                            OutboundMenuItem(
                                                                text = singBoxOptionLabel(
                                                                    descriptor.title,
                                                                    descriptor.type,
                                                                ),
                                                                icon = null,
                                                                onClick = {
                                                                    importMenuExpanded = false
                                                                    selectedGroup?.let { group ->
                                                                        navigator.push(
                                                                            Route.OutboundEdit(
                                                                                groupId = group.id,
                                                                                type = descriptor.type,
                                                                            ),
                                                                        )
                                                                    }
                                                                },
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
                        OutboundOptionsMenu(
                            onInteractionCountChange = onChildInteractionChange,
                            layout = appState.outboundListLayout,
                            sort = appState.outboundListSort,
                            pingRunning = selectedOutbounds.any { outbound ->
                                outbound.id in pingState.runningIds
                            },
                            onPing = {
                                pingOutbounds(
                                    targets = selectedOutbounds,
                                )
                            },
                            onLayoutChange = { layout ->
                                updateAppState { state -> state.copy(outboundListLayout = layout) }
                            },
                            onSortChange = { sort ->
                                updateAppState { state -> state.copy(outboundListSort = sort) }
                            },
                            toolsEnabled = selectedGroup != null && activeOperations == 0,
                            onCopyAllUrls = {
                                if (selectedGroup != null) {
                                    val outbounds = stateStore.state.value.outbounds
                                    launchOperation {
                                        copyOutboundGroupShareLinks(
                                            groupId = selectedGroup.id,
                                            outbounds = outbounds,
                                            clipboard = clipboard,
                                            tipNotifier = services.tipNotifier,
                                            resources = resources,
                                        )
                                    }
                                }
                            },
                            onDeleteOutbounds = { action ->
                                if (selectedGroup != null) {
                                    val snapshot = stateStore.state.value
                                    val targets = snapshot.outbounds.filter { it.groupId == selectedGroup.id }
                                    val selectedTags = snapshot.selectorSelections.values.toSet() +
                                        services.singBoxRuntime.state.value.proxies.groups.map { it.now }
                                    launchOperation {
                                        val deletions = withContext(Dispatchers.Default) {
                                            when (action) {
                                                OutboundBatchDeleteAction.DUPLICATES ->
                                                    duplicateOutbounds(targets, selectedTags)
                                                OutboundBatchDeleteAction.INVALID -> {
                                                    val formatter = context.singBoxOutboundConfigFormatter(snapshot.runMode)
                                                    targets.filter { isInvalidOutbound(it, formatter) }
                                                }
                                                OutboundBatchDeleteAction.ALL -> targets
                                            }
                                        }
                                        if (deletions.isEmpty()) {
                                            services.tipNotifier.show(resources.getString(action.emptyResource))
                                        } else {
                                            pendingBatchDelete = OutboundBatchDeletion(action, selectedGroup.name, deletions, targets)
                                        }
                                    }
                                }
                            },
                        )
                    },
                )
                AsteriskTopBarControls {
                    if (groups.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(groups, key = OutboundGroupState::id) { group ->
                                val index = groups.indexOfFirst { it.id == group.id }
                                val selected = pagerState.currentPage == index
                                AsteriskFilterChip(
                                    selected = selected,
                                    onClick = {
                                        launchOperation { pagerState.animateScrollToPage(index) }
                                    },
                                    label = buildString {
                                        append(group.displayName())
                                        append(" · ")
                                        append(outboundIndex.count(group.id))
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        val contentPadding = pageContentPaddingWithCutout(
            innerPadding = innerPadding,
            outerPadding = padding,
            isWideScreen = isWideScreen,
        )
        if (groups.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(contentPadding),
            ) {
                OutboundGroupEmptyState(
                    onAdd = {
                        if (embeddedInProxyTab && mainDestinationState != null) {
                            mainDestinationState.select(MainDestination.Groups)
                        } else {
                            navigator.push(Route.OutboundGroupCreate)
                        }
                    },
                )
            }
            return@AsteriskScaffold
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.pageReadableWidth().fillMaxSize(),
            verticalAlignment = Alignment.Top,
        ) { page ->
            val group = groups.getOrNull(page)
            val groupOutbounds = outboundIndex.visible(
                groupId = group?.id ?: Int.MIN_VALUE,
                query = query,
                sort = appState.outboundListSort,
                pingState = pingState,
            )
            val reorderEnabled =
                appState.outboundListSort == OutboundListSortDefault && query.isBlank()
            val preview = rememberReorderPreview(
                items = groupOutbounds,
                key = OutboundListItem::id,
                enabled = reorderEnabled,
                listKey = group?.id,
                commitScope = scope,
            ) { ids ->
                val groupId = group?.id
                if (groupId == null) {
                    false
                } else {
                    activeOperations += 1
                    interactionCallback(true)
                    try {
                        reorderMutex.withLock {
                            val result = services.outboundRepository.reorder(groupId, ids)
                            handleOutboundCommandResult(
                                result = result,
                                expectedSuccess = OutboundCommandResult.Reordered,
                                operation = "outbound_reorder",
                                onSuccess = {},
                            )
                            result is OutboundCommandResult.Reordered
                        }
                    } finally {
                        activeOperations -= 1
                    }
                }
            }
            val dragScrollThresholdBottomPadding =
                pageListPadding(contentPadding).calculateBottomPadding()
            OutboundPage(
                onInteractionCountChange = onChildInteractionChange,
                outbounds = preview.items,
                contentPadding = pageListPadding(
                    contentPadding = contentPadding,
                    bottomExtra = OutboundListBaseBottomExtraDp.dp,
                ),
                dragScrollThresholdBottomPadding = dragScrollThresholdBottomPadding,
                hasQuery = query.isNotBlank(),
                columns = columns,
                reorderEnabled = reorderEnabled,
                pingState = pingState,
                onMove = preview.onMove,
                onDragStarted = preview.onDragStarted,
                onDragStopped = preview.onDragStopped,
                onEdit = { outbound ->
                    navigator.push(
                        Route.OutboundEdit(
                            outboundId = outbound.id,
                            groupId = outbound.groupId,
                            type = outbound.type,
                        ),
                    )
                },
                onShare = { outbound, action, shareUrlResult ->
                    when (action) {
                        OutboundShareAction.QR_CODE -> {
                            outboundShareUrlPayload(action, shareUrlResult)?.let { url ->
                                if (url.isXdriveLink()) launchOperation { services.tipNotifier.show(xdriveNotice) }
                                qrCodeDialogState = OutboundQrDialogState(
                                    title = outbound.remarks.ifBlank { outbound.type },
                                    url = url,
                                )
                            }
                        }

                        OutboundShareAction.URL -> {
                            outboundShareUrlPayload(action, shareUrlResult)?.let { url ->
                                launchOperation {
                                    clipboard.setPlainText(url)
                                    val message = if (url.isXdriveLink()) "$copiedMessage\n$xdriveNotice" else copiedMessage
                                    services.tipNotifier.show(message)
                                }
                            }
                        }

                        OutboundShareAction.JSON -> {
                            launchOperation {
                                try {
                                    clipboard.setPlainText(outboundJsonWithoutManagedIdentity(outbound.json))
                                    services.tipNotifier.show(copiedMessage)
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Throwable) {
                                    services.tipNotifier.showError(
                                        error,
                                        copyJsonFailedMessage,
                                        FailureLogContext(operation = "outbound_copy_json", stage = "export"),
                                    )
                                }
                            }
                        }
                    }
                },
                onPing = { outbound ->
                    pingOutbounds(targets = listOf(outbound))
                },
                onDelete = { pendingDelete = it },
            )
        }
    }

    WarningConfirmDialog(
        show = pendingDelete != null,
        title = stringResource(R.string.outbound_delete_title),
        summary = stringResource(R.string.outbound_delete_message, pendingDelete?.remarks.orEmpty()),
        dismissText = stringResource(R.string.common_cancel),
        confirmText = stringResource(R.string.common_delete),
        onDismissRequest = { pendingDelete = null },
        onConfirm = {
            val id = pendingDelete?.id ?: return@WarningConfirmDialog
            if (deletingOutboundId != null) return@WarningConfirmDialog
            deletingOutboundId = id
            launchOperation {
                try {
                    handleOutboundCommandResult(
                        result = services.outboundRepository.delete(id),
                        expectedSuccess = OutboundCommandResult.Deleted,
                        operation = "outbound_delete",
                        onSuccess = {
                            if (pendingDelete?.id == id) {
                                pendingDelete = null
                            }
                        },
                    )
                } finally {
                    if (deletingOutboundId == id) {
                        deletingOutboundId = null
                    }
                }
            }
        },
        busy = deletingOutboundId != null,
    )

    pendingBatchDelete?.let { deletion ->
        WarningConfirmDialog(
            show = true,
            title = stringResource(deletion.action.titleResource),
            summary = pluralStringResource(
                R.plurals.outbound_batch_delete_message,
                deletion.outbounds.size,
                deletion.groupName,
                deletion.outbounds.size,
            ),
            dismissText = stringResource(R.string.common_cancel),
            confirmText = stringResource(R.string.common_delete),
            onDismissRequest = { if (!deletingBatch) pendingBatchDelete = null },
            onConfirm = {
                if (!deletingBatch) {
                    deletingBatch = true
                    launchOperation {
                        try {
                            handleOutboundCommandResult(
                                result = services.outboundRepository.delete(deletion.outbounds, deletion.groupOutbounds),
                                expectedSuccess = OutboundCommandResult.Deleted,
                                operation = "outbound_batch_delete",
                                onSuccess = {
                                    services.tipNotifier.show(
                                        resources.getQuantityString(
                                            R.plurals.outbound_proxy_servers_deleted,
                                            deletion.outbounds.size,
                                            deletion.outbounds.size,
                                        ),
                                    )
                                },
                            )
                        } finally {
                            pendingBatchDelete = null
                            deletingBatch = false
                        }
                    }
                }
            },
            busy = deletingBatch,
        )
    }

    qrCodeDialogState?.let { state ->
        OutboundQrCodeDialog(
            title = state.title,
            url = state.url,
            onDismissRequest = { qrCodeDialogState = null },
        )
    }

    importResultPresentation?.let { presentation ->
        ImportResultDialog(
            presentation = presentation,
            onDismissRequest = { importResultPresentation = null },
        )
    }
}

private val OutboundImportMenuWidth = 224.dp

private const val OutboundImportManualMenuMaxHeightDp = 500
// Mirrors Material3's 48dp window margin and 8dp content padding on both vertical edges.
private const val OutboundImportMenuVerticalChromeDp = 2 * (48 + 8)

private fun outboundImportManualMenuHeightDp(windowHeightDp: Int): Int =
    minOf(
        OutboundImportManualMenuMaxHeightDp,
        (windowHeightDp - OutboundImportMenuVerticalChromeDp).coerceAtLeast(0),
    )

@Composable
private fun OutboundGroupState.displayName(): String = name

private fun Context.readOutboundImportFile(uri: Uri): String {
    val content = contentResolver.openInputStream(uri)?.use { input ->
        input.readImportUtf8WithinLimit()
    } ?: error("Unable to open outbound file")
    require(content.isNotBlank()) { "Outbound file is empty" }
    return content
}

/** Keep the embedded manager present while a nested menu or drag owns interaction. */
@Composable
internal fun TrackOutboundInteraction(active: Boolean, onCountChange: (Int) -> Unit) {
    val callback by rememberUpdatedState(onCountChange)
    DisposableEffect(active) {
        if (active) callback(1)
        onDispose { if (active) callback(-1) }
    }
}
