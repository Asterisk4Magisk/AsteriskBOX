// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.resources

import features.resources.runtime.withScannedResourceFiles

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.CustomResourceFileState
import app.CustomResourceFileStatus
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalIsWideScreen
import app.LocalNavigator
import app.LocalUpdateAppState
import app.R
import app.ResourceFileKind
import app.ResourceFilesStatus
import app.collectAppState
import app.customResourceReferenceCounts
import app.navigation.Route
import app.nextAvailableCustomResourceFileId
import app.resourceFileUpdateSource
import app.statusOf
import app.withRemovedManagedResourceFiles
import features.resources.runtime.ResourceFileBatchDownloadFailedException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import ui.layout.pageReadableWidth
import ui.components.AsteriskScaffold
import ui.components.AsteriskTopAppBar
import ui.components.SectionedLazyColumn
import ui.components.animateDraggedCardLift
import ui.components.draggedCardLift
import ui.components.longPressReorderDragHandle
import ui.components.rememberAsteriskReorderableLazyGridState
import ui.components.rememberAsteriskReorderableLazyListState
import ui.components.verticalReorderScrollThresholdPadding
import ui.components.rememberReorderPreview
import ui.components.reorderByIds
import ui.layout.pageContentPaddingWithCutout
import ui.layout.pageListPadding
import ui.text.formatTemplate
import ui.theme.AsteriskShapeTokens
import kotlin.coroutines.cancellation.CancellationException
import ui.icons.AsteriskIcons as Icons

@Composable
fun ResourceManagementPage(
    padding: PaddingValues,
) {
    val isWideScreen = LocalIsWideScreen.current
    val navigator = LocalNavigator.current
    val stateStore = LocalAppStateStore.current
    val appState by stateStore.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val services = LocalAppServices.current
    val resourceFileUseCase = services.resourceFileUseCase
    val resourceFileUpdateCoordinator = services.resourceFileUpdateCoordinator
    val updateQueueState by resourceFileUpdateCoordinator.state.collectAsState()
    val sourceOptions = settingsResourceFileSourceOptions()
    val tipNotifier = services.tipNotifier
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(ResourceFilesStatus()) }
    var resourceActionRunning by remember { mutableStateOf(false) }
    var showResourceAddSourceSheet by remember { mutableStateOf(false) }
    var pendingResourceAddHandoff by remember { mutableStateOf<ResourceAddHandoff?>(null) }
    var showResourceCatalogSheet by remember { mutableStateOf(false) }
    var resourceCatalogSource by remember { mutableStateOf(ResourceCatalogSource.SingGeosite) }
    var resourceCatalogLoadState by remember {
        mutableStateOf<ResourceCatalogLoadState>(ResourceCatalogLoadState.Loading)
    }
    var resourceCatalogReloadRevision by remember { mutableIntStateOf(0) }
    var returnToSourceAfterCatalogHidden by remember { mutableStateOf(false) }
    val showCustomResourceFileDialog = remember { mutableStateOf(false) }
    var editingCustomResourceFile by remember { mutableStateOf<CustomResourceFileState?>(null) }
    var previewingCustomResourceFile by remember { mutableStateOf<CustomResourceFileState?>(null) }
    val customResourceFileNameState = rememberTextFieldState()
    val customResourceFileUrlState = rememberTextFieldState()
    val editCustomResourceFileNameState = rememberTextFieldState()
    val editCustomResourceFileUrlState = rememberTextFieldState()
    var showCustomSourceEditor by remember { mutableStateOf(false) }
    var showResourceAutoUpdateSheet by remember { mutableStateOf(false) }
    val sourceDirectCidrIpv4UrlState = rememberTextFieldState()
    val sourceDirectCidrIpv6UrlState = rememberTextFieldState()
    val updatedMessage = stringResource(R.string.settings_resource_files_updated)
    val updatedOneMessage = stringResource(R.string.settings_resource_file_updated)
    val replacedMessage = stringResource(R.string.settings_resource_files_replaced)
    val restoredMessage = stringResource(R.string.settings_resource_files_restored)
    val deletedMessage = stringResource(R.string.settings_resource_files_deleted)
    val catalogAddedMessage = stringResource(R.string.settings_resource_files_catalog_added)
    val catalogPartialMessage = stringResource(R.string.settings_resource_files_catalog_partial)
    val catalogConflictsSkippedMessage = stringResource(
        R.string.settings_resource_files_catalog_conflicts_skipped,
    )
    val resourceFileActionFailedMessage = stringResource(
        R.string.settings_resource_files_action_failed,
    )
    fun runResourceFileAction(
        action: suspend () -> ResourceFilesStatus?,
        successMessage: String?,
        onSuccess: (() -> Unit)? = null,
    ) {
        if (resourceActionRunning) return
        resourceActionRunning = true
        val result = CompletableDeferred<ResourceFilesStatus?>()
        services.appScope.launch {
            try {
                val nextStatus = action()
                if (nextStatus != null) {
                    successMessage?.let { message -> tipNotifier.show(message) }
                }
                result.complete(nextStatus)
            } catch (error: CancellationException) {
                result.completeExceptionally(error)
                throw error
            } catch (error: Throwable) {
                tipNotifier.showError(error, resourceFileActionFailedMessage)
                result.complete(null)
            }
        }
        scope.launch {
            try {
                result.await()?.let { nextStatus ->
                    status = nextStatus
                    onSuccess?.invoke()
                }
            } finally {
                resourceActionRunning = false
            }
        }
    }

    fun updateResourceFile(kind: ResourceFileKind) {
        resourceFileUpdateCoordinator.enqueue(
            ResourceFileUpdateRequest.BuiltIn(
                kind = kind,
                source = appState.resourceFileUpdateSource(),
                options = appState.resourceFileUpdateOptions(),
                customResourceFiles = appState.customResourceFiles.toList(),
            ),
        )
    }

    fun updateCustomResourceFile(file: CustomResourceFileState) {
        resourceFileUpdateCoordinator.enqueue(
            ResourceFileUpdateRequest.Custom(
                file = file,
                options = appState.resourceFileUpdateOptions(),
                customResourceFiles = appState.customResourceFiles.toList(),
            ),
        )
    }

    fun runCustomResourceSaveFollowUp(
        followUp: CustomResourceSaveFollowUp,
        file: CustomResourceFileState,
        customResourceFiles: List<CustomResourceFileState>,
    ) {
        when (followUp) {
            is CustomResourceSaveFollowUp.EnqueueDownload -> {
                resourceFileUpdateCoordinator.enqueue(followUp.request)
            }
            CustomResourceSaveFollowUp.SelectLocalFile -> {
                runResourceFileAction(
                    action = {
                        resourceFileUseCase.replaceCustom(
                            customFile = file,
                            customResourceFiles = customResourceFiles,
                        )
                    },
                    successMessage = replacedMessage.formatTemplate("name" to file.name),
                )
            }
            CustomResourceSaveFollowUp.None -> Unit
        }
    }

    fun customResourceFileReservedNames(editingFileId: Int? = null): Set<String> {
        return ResourceFileKind.entries.map { kind -> kind.fileName }.toSet() +
            appState.customResourceFiles
                .filterNot { file -> file.id == editingFileId }
                .map { file -> file.name }
    }

    fun validatedCustomResourceFileName(name: String, reservedNames: Set<String>): String? {
        return validateCustomResourceDraft(
            name = name,
            url = "",
            reservedNames = reservedNames,
        ).takeIf(CustomResourceDraftValidation::valid)?.name
    }

    fun addCustomResourceFile(name: String, url: String): Boolean {
        val fileName = validatedCustomResourceFileName(
            name = name,
            reservedNames = customResourceFileReservedNames(),
        ) ?: return false
        var addedFile: CustomResourceFileState? = null
        var nextCustomResourceFiles = appState.customResourceFiles
        updateAppState { state ->
            val updateUrl = url.trim()
            val fileId = state.nextAvailableCustomResourceFileId()
            val nextCustomFile = CustomResourceFileState(
                id = fileId,
                name = fileName,
                url = updateUrl,
            )
            addedFile = nextCustomFile
            nextCustomResourceFiles = state.customResourceFiles + nextCustomFile
            state.copy(
                customResourceFiles = nextCustomResourceFiles,
                nextCustomResourceFileId = fileId + 1,
            )
        }
        val file = addedFile ?: return false
        runCustomResourceSaveFollowUp(
            followUp = planCustomResourceSaveFollowUp(
                file = file,
                isNew = true,
                options = appState.resourceFileUpdateOptions(),
                customResourceFiles = nextCustomResourceFiles,
            ),
            file = file,
            customResourceFiles = nextCustomResourceFiles,
        )
        return true
    }

    fun addCatalogResourceFiles(selectedEntries: List<ResourceCatalogEntry>) {
        var additionPlan: CatalogResourceAdditionPlan? = null
        var nextCustomResourceFiles = emptyList<CustomResourceFileState>()
        updateAppState { state ->
            val plan = planCatalogResourceAddition(
                customFiles = state.customResourceFiles,
                nextCustomResourceFileId = state.nextCustomResourceFileId,
                selectedEntries = selectedEntries,
            )
            additionPlan = plan
            nextCustomResourceFiles = state.customResourceFiles + plan.added
            state.copy(
                customResourceFiles = nextCustomResourceFiles,
                nextCustomResourceFileId = plan.nextCustomResourceFileId,
            )
        }
        val plan = additionPlan ?: return
        showResourceCatalogSheet = false
        if (plan.skipped.isNotEmpty()) {
            scope.launch {
                tipNotifier.show(
                    catalogConflictsSkippedMessage.formatTemplate(
                        "count" to plan.skipped.size,
                    ),
                )
            }
        }
        if (plan.added.isNotEmpty()) {
            resourceFileUpdateCoordinator.enqueue(
                ResourceFileUpdateRequest.CustomBatch(
                    files = plan.added,
                    options = appState.resourceFileUpdateOptions(),
                    customResourceFiles = nextCustomResourceFiles,
                ),
            )
        }
    }

    fun editCustomResourceFile(file: CustomResourceFileState, name: String, url: String): Boolean {
        val fileName = validatedCustomResourceFileName(
            name = name,
            reservedNames = customResourceFileReservedNames(editingFileId = file.id),
        ) ?: return false
        val nextCustomFile = file.copy(
            name = fileName,
            url = url.trim(),
        )
        val nextCustomResourceFiles = appState.customResourceFiles.map { customFile ->
            if (customFile.id == file.id) nextCustomFile else customFile
        }
        runResourceFileAction(
            action = {
                resourceFileUseCase.renameCustom(
                    previousFile = file,
                    customFile = nextCustomFile,
                    customResourceFiles = nextCustomResourceFiles,
                )
            },
            successMessage = null,
            onSuccess = {
                var savedCustomResourceFiles = nextCustomResourceFiles
                updateAppState { state ->
                    savedCustomResourceFiles = state.customResourceFiles.map { customFile ->
                        if (customFile.id == file.id) nextCustomFile else customFile
                    }
                    state.copy(customResourceFiles = savedCustomResourceFiles)
                }
                runCustomResourceSaveFollowUp(
                    followUp = planCustomResourceSaveFollowUp(
                        file = nextCustomFile,
                        isNew = false,
                        options = appState.resourceFileUpdateOptions(),
                        customResourceFiles = savedCustomResourceFiles,
                    ),
                    file = nextCustomFile,
                    customResourceFiles = savedCustomResourceFiles,
                )
            },
        )
        return true
    }

    fun openCustomSourceEditor() {
        val source = appState.resourceFileUpdateSource()
        sourceDirectCidrIpv4UrlState.setTextAndPlaceCursorAtEnd(
            appState.customResourceFileDirectCidrIpv4Url.ifBlank { source.directCidrIpv4Url },
        )
        sourceDirectCidrIpv6UrlState.setTextAndPlaceCursorAtEnd(
            appState.customResourceFileDirectCidrIpv6Url.ifBlank { source.directCidrIpv6Url },
        )
        showCustomSourceEditor = true
    }

    LaunchedEffect(appState.customResourceFiles, updateQueueState.completionRevision, resourceActionRunning) {
        if (resourceActionRunning) return@LaunchedEffect
        val registered = appState.customResourceFiles
        status = resourceFileUseCase.status(registered)
        val scanned = status.customResourceFiles.map { it.file }
        updateAppState { current ->
            if (current.customResourceFiles == registered) current.withScannedResourceFiles(scanned) else current
        }
    }
    val resourceCatalogUpdateOptions = appState.resourceFileUpdateOptions()
    LaunchedEffect(
        showResourceCatalogSheet,
        resourceCatalogSource,
        resourceCatalogReloadRevision,
        resourceCatalogUpdateOptions,
    ) {
        if (!showResourceCatalogSheet) return@LaunchedEffect
        resourceCatalogLoadState = ResourceCatalogLoadState.Loading
        resourceCatalogLoadState = try {
            ResourceCatalogLoadState.Loaded(
                resourceFileUseCase.loadCatalog(
                    source = resourceCatalogSource,
                    options = resourceCatalogUpdateOptions,
                ),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            ResourceCatalogLoadState.Failed(error)
        }
    }
    LaunchedEffect(
        resourceFileUpdateCoordinator,
        updatedMessage,
        updatedOneMessage,
        resourceFileActionFailedMessage,
    ) {
        resourceFileUpdateCoordinator.results.collect { result ->
            when (result) {
                is ResourceFileUpdateResult.Success -> {
                    val request = result.request
                    val message = when (request) {
                        is ResourceFileUpdateRequest.All -> updatedMessage
                        is ResourceFileUpdateRequest.BuiltIn -> updatedOneMessage.formatTemplate(
                            "name" to request.kind.displayName,
                        )
                        is ResourceFileUpdateRequest.Custom -> updatedOneMessage.formatTemplate(
                            "name" to request.file.name,
                        )
                        is ResourceFileUpdateRequest.CustomBatch -> updatedMessage
                    }
                    if (request is ResourceFileUpdateRequest.CustomBatch) {
                        tipNotifier.show(
                            catalogAddedMessage.formatTemplate(
                                "count" to request.files.size,
                            ),
                        )
                    } else {
                        tipNotifier.show(message)
                    }
                }
                is ResourceFileUpdateResult.Failure -> {
                    val batchError = result.error as? ResourceFileBatchDownloadFailedException
                    if (batchError == null) {
                        tipNotifier.showError(result.error, resourceFileActionFailedMessage)
                    } else {
                        tipNotifier.showError(
                            error = batchError,
                            fallbackMessage = catalogPartialMessage.formatTemplate(
                                "success" to batchError.succeededFileNames.size,
                                "failed" to batchError.failures.size,
                            ),
                        )
                    }
                }
                is ResourceFileUpdateResult.Cancelled -> Unit
            }
        }
    }

    val overview = reduceResourceOverview(status, appState.customResourceFiles)
    val referenceCounts = remember(
        appState.routeRules,
        appState.dnsRules,
        appState.dnsServers,
        appState.tunBypassRuleSetTags,
    ) {
        appState.customResourceReferenceCounts()
    }
    val lastUpdatedAtMillis = (
        ResourceFileKind.entries.map { kind -> status.statusOf(kind).updatedAtMillis } +
            status.customResourceFiles.map { file -> file.status.updatedAtMillis }
        ).maxOrNull() ?: 0L

    AsteriskScaffold(
        topBar = {
            AsteriskTopAppBar(
                title = { Text(stringResource(R.string.settings_resource_management)) },
                navigationIcon = {
                    IconButton(onClick = { navigator.pop() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            pendingResourceAddHandoff = null
                            showResourceAddSourceSheet = true
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(
                                R.string.settings_resource_files_add,
                            ),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        val contentPadding = pageContentPaddingWithCutout(
            innerPadding = innerPadding,
            outerPadding = padding,
            isWideScreen = isWideScreen,
        )
        val listPadding = pageListPadding(contentPadding)
        val useResourceGrid = useWideResourceLayout()
        val builtInFiles = ResourceFileKind.entries.filter { useResourceGrid || it != ResourceFileKind.SingBoxCore }
        val customFiles = appState.customResourceFiles
        val reorderEnabled = customFiles.size > 1 && !resourceActionRunning
        val preview = rememberReorderPreview(
            items = customFiles,
            key = CustomResourceFileState::id,
            enabled = reorderEnabled,
        ) { orderedIds ->
            updateAppState { state ->
                state.copy(
                    customResourceFiles = state.customResourceFiles.reorderByIds(
                        orderedIds,
                        CustomResourceFileState::id,
                    ),
                )
            }
            true
        }
        val listState = rememberLazyListState()
        val gridState = rememberLazyGridState()
        val gridReorderState = if (useResourceGrid) {
            rememberAsteriskReorderableLazyGridState(
                lazyGridState = gridState,
                itemCount = preview.items.size,
                // Overview and both section titles precede the custom cards.
                indexOffset = 3 + builtInFiles.size,
                scrollThresholdPadding = verticalReorderScrollThresholdPadding(listPadding),
                onMove = preview.onMove,
            )
        } else {
            null
        }
        val listReorderState = if (useResourceGrid) {
            null
        } else {
            rememberAsteriskReorderableLazyListState(
                lazyListState = listState,
                itemCount = preview.items.size,
                // Overview, three titles, and the core card precede the resource files.
                indexOffset = 5 + builtInFiles.size,
                scrollThresholdPadding = verticalReorderScrollThresholdPadding(listPadding),
                onMove = preview.onMove,
            )
        }

        @Composable
        fun CoreFileCard(modifier: Modifier = Modifier) {
            val kind = ResourceFileKind.SingBoxCore
            ResourceFileCard(
                modifier = modifier,
                inGrid = useResourceGrid,
                fileName = kind.displayName,
                status = status.statusOf(kind),
                updateState = updateQueueState.displayStateOf(
                    ResourceFileUpdateTarget.BuiltIn(kind),
                ),
                actionsEnabled = !resourceActionRunning,
                description = stringResource(R.string.settings_resource_files_root_only),
                onReplace = {
                    runResourceFileAction(
                        action = {
                            services.replaceSingBoxCore(
                                currentState = { stateStore.state.value },
                                onRootStopped = { updateAppState { it.copy(proxyRunning = false) } },
                            )
                        },
                        successMessage = replacedMessage.formatTemplate("name" to kind.displayName),
                    )
                },
                onRestore = {
                    runResourceFileAction(
                        action = {
                            services.restoreSharedSingBoxCore(
                                state = appState,
                                onRootStopped = { updateAppState { it.copy(proxyRunning = false) } },
                            )
                        },
                        successMessage = restoredMessage.formatTemplate("name" to kind.displayName),
                    )
                },
            )
        }

        @Composable
        fun BuiltInFileCard(kind: ResourceFileKind, modifier: Modifier = Modifier) {
            if (kind == ResourceFileKind.SingBoxCore) {
                CoreFileCard(modifier)
                return
            }
            ResourceFileCard(
                modifier = modifier,
                inGrid = useResourceGrid,
                fileName = kind.displayName,
                status = status.statusOf(kind),
                updateState = updateQueueState.displayStateOf(
                    ResourceFileUpdateTarget.BuiltIn(kind),
                ),
                actionsEnabled = !resourceActionRunning,
                onModify = if (kind.isDirectCidrResource() && status.statusOf(kind).exists) {
                    { navigator.push(Route.ResourceCidrEdit(kind)) }
                } else {
                    null
                },
                onUpdate = { updateResourceFile(kind) },
                onReplace = {
                    runResourceFileAction(
                        action = { resourceFileUseCase.replace(kind, appState.customResourceFiles) },
                        successMessage = replacedMessage.formatTemplate("name" to kind.displayName),
                    )
                },
                onRestore = {
                    runResourceFileAction(
                        action = { resourceFileUseCase.restoreBundled(kind, appState.customResourceFiles) },
                        successMessage = restoredMessage.formatTemplate("name" to kind.displayName),
                    )
                },
            )
        }

        @Composable
        fun CustomFileCard(customFile: CustomResourceFileState, modifier: Modifier = Modifier) {
            CustomResourceFileCard(
                fileStatus = status.statusOf(customFile),
                referenceCount = referenceCounts.getOrDefault(customFile.id, 0),
                inGrid = useResourceGrid,
                modifier = modifier,
                updateState = updateQueueState.displayStateOf(
                    ResourceFileUpdateTarget.Custom(customFile.id),
                ),
                actionsEnabled = !resourceActionRunning,
                onUpdate = ::updateCustomResourceFile,
                onReplace = { file ->
                    runResourceFileAction(
                        action = {
                            resourceFileUseCase.replaceCustom(file, appState.customResourceFiles)
                        },
                        successMessage = replacedMessage.formatTemplate("name" to file.name),
                    )
                },
                onEdit = { file ->
                    editCustomResourceFileNameState.setTextAndPlaceCursorAtEnd(file.name)
                    editCustomResourceFileUrlState.setTextAndPlaceCursorAtEnd(file.url)
                    editingCustomResourceFile = file
                },
                onModify = { file ->
                    navigator.push(Route.ResourceTextEdit(resourceId = file.id))
                },
                onPreview = { file -> previewingCustomResourceFile = file },
                onDelete = { file ->
                    val remaining = appState.customResourceFiles
                        .filterNot { customFile -> customFile.id == file.id }
                    runResourceFileAction(
                        action = {
                            resourceFileUseCase.deleteCustom(file, remaining)
                        },
                        successMessage = deletedMessage.formatTemplate("name" to file.name),
                        onSuccess = {
                            updateAppState { state ->
                                state.withRemovedManagedResourceFiles(setOf(file.name))
                                    .copy(
                                        customResourceFiles =
                                            state.customResourceFiles.filterNot {
                                                customFile -> customFile.id == file.id
                                            },
                                    )
                            }
                        },
                    )
                },
            )
        }

        @Composable
        fun OverviewCard() {
            ResourceOverviewCard(
                overview = overview,
                sourceOptions = sourceOptions,
                selectedSource = appState.resourceFileSource,
                lastUpdatedAtMillis = lastUpdatedAtMillis,
                updating = updateQueueState.isBusy,
                actionsEnabled = !resourceActionRunning,
                onSourceChange = { index ->
                    if (index == ResourceFileSourceCustom) {
                        openCustomSourceEditor()
                    } else {
                        updateAppState { state -> state.copy(resourceFileSource = index) }
                    }
                },
                onUpdate = {
                    resourceFileUpdateCoordinator.enqueue(
                        ResourceFileUpdateRequest.All(
                            source = appState.resourceFileUpdateSource(),
                            options = appState.resourceFileUpdateOptions(),
                            customResourceFiles = appState.customResourceFiles.toList(),
                        ),
                    )
                },
                onCancel = resourceFileUpdateCoordinator::cancelAll,
                onSettings = { showResourceAutoUpdateSheet = true },
            )
        }

        if (useResourceGrid) {
            ResourceFileGrid(
                contentPadding = listPadding,
                modifier = Modifier.pageReadableWidth(),
                state = gridState,
            ) {
                resourceGridHeader("resource_overview") { OverviewCard() }
                resourceGridHeader("resource_rules_section") {
                    ResourceSectionTitle(stringResource(R.string.settings_resource_files_files))
                }
                items(builtInFiles.size, key = { builtInFiles[it].fileName }) { index ->
                    BuiltInFileCard(builtInFiles[index])
                }
                if (gridReorderState != null && preview.items.isNotEmpty()) {
                    resourceGridHeader("resource_custom_section") {
                        ResourceSectionTitle(stringResource(R.string.settings_resource_files_custom_section))
                    }
                    items(preview.items.size, key = { "custom_resource_file_" + preview.items[it].id }) { index ->
                        val customFile = preview.items[index]
                        ReorderableItem(
                            state = gridReorderState.reorderableState,
                            key = "custom_resource_file_" + customFile.id,
                            modifier = Modifier.fillMaxWidth(),
                            animateItemModifier = Modifier.animateItem(),
                        ) { isDragging ->
                            val lift = animateDraggedCardLift(isDragging, label = "custom-resource-card")
                            CustomFileCard(
                                customFile,
                                Modifier
                                    .longPressReorderDragHandle(
                                        scope = this,
                                        enabled = reorderEnabled,
                                        state = gridReorderState,
                                        onDragStarted = preview.onDragStarted,
                                        onDragStopped = preview.onDragStopped,
                                    )
                                    .draggedCardLift(lift, cornerRadius = AsteriskShapeTokens.InnerContainerRadius),
                            )
                        }
                    }
                }
            }
        } else {
            SectionedLazyColumn(
                modifier = Modifier.pageReadableWidth(),
                contentPadding = listPadding,
                itemSpacing = 10.dp,
                state = listState,
            ) {
                item(key = "resource_overview") { OverviewCard() }
                sectionTitleItem(key = "resource_core_section") {
                    ResourceSectionTitle(stringResource(R.string.settings_resource_files_core_files))
                }
                item(key = ResourceFileKind.SingBoxCore.fileName) { CoreFileCard() }
                sectionTitleItem(key = "resource_rules_section") {
                    ResourceSectionTitle(stringResource(R.string.settings_resource_files_files))
                }
                builtInFiles.forEach { kind ->
                    item(key = kind.fileName) { BuiltInFileCard(kind) }
                }
                if (customFiles.isNotEmpty()) {
                    sectionTitleItem(key = "resource_custom_section") {
                        ResourceSectionTitle(stringResource(R.string.settings_resource_files_custom_section))
                    }
                }
                if (listReorderState != null) {
                    preview.items.forEach { customFile ->
                        val key = "custom_resource_file_" + customFile.id
                        itemWithPadding(key = key) { itemPadding ->
                            ReorderableItem(
                                state = listReorderState.reorderableState,
                                key = key,
                                modifier = itemPadding.fillMaxWidth(),
                                animateItemModifier = Modifier.animateItem(),
                            ) { isDragging ->
                                val lift = animateDraggedCardLift(isDragging, label = "custom-resource-card")
                                CustomFileCard(
                                    customFile,
                                    Modifier.longPressReorderDragHandle(
                                        scope = this,
                                        enabled = reorderEnabled,
                                        state = listReorderState,
                                        onDragStarted = preview.onDragStarted,
                                        onDragStopped = preview.onDragStopped,
                                    ).draggedCardLift(lift, cornerRadius = AsteriskShapeTokens.InnerContainerRadius),
                                )
                            }
                        }
                    }
                }
            }
        }
        previewingCustomResourceFile?.let { file ->
            ResourceRuleSetPreviewDialog(file = file, onDismissRequest = { previewingCustomResourceFile = null })
        }
        ResourceAutoUpdateSheet(
            show = showResourceAutoUpdateSheet,
            enabled = appState.enableResourceAutoUpdate,
            coreAutoUpdateEnabled = appState.enableResourceCoreAutoUpdate,
            interval = appState.resourceAutoUpdateInterval,
            onDismissRequest = { showResourceAutoUpdateSheet = false },
            onSave = { enabled, coreEnabled, interval ->
                updateAppState { state ->
                    val coreChanged = state.enableResourceCoreAutoUpdate != coreEnabled ||
                        (coreEnabled && state.resourceAutoUpdateInterval != interval)
                    state.copy(
                        enableResourceAutoUpdate = enabled,
                        enableResourceCoreAutoUpdate = coreEnabled,
                        resourceAutoUpdateInterval = interval,
                        pendingConfigRestart = state.pendingConfigRestart || (state.proxyRunning && coreChanged),
                    )
                }
                showResourceAutoUpdateSheet = false
            },
        )
        ResourceAddSourceSheet(
            show = showResourceAddSourceSheet,
            onDismissRequest = {
                pendingResourceAddHandoff = null
                showResourceAddSourceSheet = false
            },
            onHidden = {
                when (val handoff = pendingResourceAddHandoff) {
                    is ResourceAddHandoff.Catalog -> {
                        resourceCatalogSource = handoff.source
                        resourceCatalogLoadState = ResourceCatalogLoadState.Loading
                        showResourceCatalogSheet = true
                    }
                    ResourceAddHandoff.Custom -> {
                        customResourceFileNameState.clearText()
                        customResourceFileUrlState.clearText()
                        showCustomResourceFileDialog.value = true
                    }
                    null -> Unit
                }
                pendingResourceAddHandoff = null
            },
            onCatalogSelected = { source ->
                pendingResourceAddHandoff = ResourceAddHandoff.Catalog(source)
                showResourceAddSourceSheet = false
            },
            onCustomSelected = {
                pendingResourceAddHandoff = ResourceAddHandoff.Custom
                showResourceAddSourceSheet = false
            },
        )
        ResourceCatalogSheet(
            show = showResourceCatalogSheet,
            source = resourceCatalogSource,
            loadState = resourceCatalogLoadState,
            existingNames = customResourceFileReservedNames(),
            onDismissRequest = {
                returnToSourceAfterCatalogHidden = false
                showResourceCatalogSheet = false
            },
            onHidden = {
                if (returnToSourceAfterCatalogHidden) {
                    returnToSourceAfterCatalogHidden = false
                    showResourceAddSourceSheet = true
                }
            },
            onBack = {
                returnToSourceAfterCatalogHidden = true
                showResourceCatalogSheet = false
            },
            onRetry = { resourceCatalogReloadRevision += 1 },
            onSave = ::addCatalogResourceFiles,
        )
        CustomResourceFileEditorSheet(
            show = showCustomResourceFileDialog.value,
            nameState = customResourceFileNameState,
            urlState = customResourceFileUrlState,
            reservedNames = customResourceFileReservedNames(),
            onDismissRequest = { showCustomResourceFileDialog.value = false },
            onSave = ::addCustomResourceFile,
        )
        CustomResourceFileEditorSheet(
            show = editingCustomResourceFile != null,
            nameState = editCustomResourceFileNameState,
            urlState = editCustomResourceFileUrlState,
            reservedNames = customResourceFileReservedNames(editingCustomResourceFile?.id),
            onDismissRequest = { editingCustomResourceFile = null },
            onSave = { name, url ->
                editingCustomResourceFile?.let { file -> editCustomResourceFile(file, name, url) } ?: false
            },
        )
        CustomResourceSourceEditorSheet(
            show = showCustomSourceEditor,
            directCidrIpv4UrlState = sourceDirectCidrIpv4UrlState,
            directCidrIpv6UrlState = sourceDirectCidrIpv6UrlState,
            onDismissRequest = { showCustomSourceEditor = false },
            onSave = {
                updateAppState { state ->
                    state.copy(
                        resourceFileSource = ResourceFileSourceCustom,
                        customResourceFileDirectCidrIpv4Url = sourceDirectCidrIpv4UrlState.text.toString().trim(),
                        customResourceFileDirectCidrIpv6Url = sourceDirectCidrIpv6UrlState.text.toString().trim(),
                    )
                }
                showCustomSourceEditor = false
            },
        )
    }
}

private sealed interface ResourceAddHandoff {
    data class Catalog(
        val source: ResourceCatalogSource,
    ) : ResourceAddHandoff

    data object Custom : ResourceAddHandoff
}

@Composable
private fun ResourceSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
    )
}



private fun ResourceFilesStatus.statusOf(customFile: CustomResourceFileState): CustomResourceFileStatus {
    return customResourceFiles.firstOrNull { fileStatus -> fileStatus.file.id == customFile.id }
        ?: CustomResourceFileStatus(file = customFile)
}
