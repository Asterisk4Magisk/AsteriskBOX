// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.group

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalIsWideScreen
import app.LocalNavigator
import app.LocalUpdateAppState
import app.OutboundGroupState
import app.OutboundState
import app.R
import app.collectAppState
import engine.proxy.ProxyServiceResult
import features.home.HomeServiceOperation
import features.importing.ImportOperation
import features.importing.ImportResultDialog
import features.importing.ImportResultPresentation
import features.importing.ImportResultStatus
import features.importing.ImportSource
import features.importing.ImportStage
import features.importing.importFailureResultPresentation
import features.importing.reportImportFailure
import features.importing.toImportResultPresentation
import features.logs.FailureLogContext
import features.outbound.display.OutboundQrCodeDialog
import features.outbound.display.copyOutboundGroupShareLinks
import features.outbound.display.message
import features.outbound.display.outboundGroupShareFileName
import features.outbound.display.outboundGroupShareLinks
import features.outbound.usecase.OutboundCommandResult
import features.outbound.usecase.OutboundGroupBatchProgress
import features.outbound.usecase.OutboundGroupUpdateResult
import features.outbound.usecase.importer.singBoxOutboundConfigFormatter
import features.outbound.usecase.outboundSubscriptionGroups
import features.outbound.usecase.parseOutboundImportContent
import features.outbound.usecase.planOutboundImport
import features.outbound.usecase.updateOutboundGroupsSequentially
import features.outbound.usecase.withSavedOutboundGroup
import features.subscription.usecase.OutboundSubscriptionUpdateResult
import features.subscription.usecase.SubscriptionUpdateTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
import ui.clipboard.setPlainText
import ui.components.AsteriskConfigApplyBanner
import ui.components.AsteriskScaffold
import ui.components.AsteriskTopAppBar
import ui.components.WarningConfirmDialog
import ui.components.longPressReorderDragHandle
import ui.components.rememberAsteriskReorderableLazyListState
import ui.components.rememberReorderPreview
import ui.components.verticalReorderScrollThresholdPadding
import ui.layout.LocalAdaptiveWindow
import ui.layout.pageContentPaddingWithCutout
import ui.layout.pageListPadding
import ui.layout.pageReadableWidth
import ui.theme.AsteriskMotion
import utils.disambiguateName
import java.util.concurrent.atomic.AtomicBoolean
import ui.icons.AsteriskIcons as Icons

@Composable
internal fun OutboundGroupListPage(
    padding: PaddingValues,
    createOnOpen: Boolean = false,
    onBack: (() -> Unit)? = null,
) {
    val stateStore = LocalAppStateStore.current
    val appState by stateStore.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val navigator = LocalNavigator.current
    val services = LocalAppServices.current
    val resources = LocalResources.current
    val context = LocalContext.current
    val isWideScreen = LocalIsWideScreen.current
    val scope = rememberCoroutineScope()
    var editorGroup by remember { mutableStateOf<OutboundGroupState?>(null) }
    var showGroupEditor by remember { mutableStateOf(createOnOpen) }
    var groupEditorDirty by remember { mutableStateOf(false) }
    var pendingGroupSwitchId by remember { mutableStateOf<Int?>(null) }
    val inlineEditor = LocalAdaptiveWindow.current.showTwoColumns && LocalDensity.current.fontScale <= 1.3f
    val showInlineEditor = showGroupEditor && inlineEditor
    var groupEditorSession by remember { mutableIntStateOf(0) }
    var savingGroupEditorSession by remember { mutableStateOf<Int?>(null) }
    var pendingDelete by remember { mutableStateOf<OutboundGroupState?>(null) }
    var deletingGroupId by remember { mutableStateOf<Int?>(null) }
    var enabledChangingGroupIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var syncingGroupIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var batchSyncJob by remember { mutableStateOf<Job?>(null) }
    var batchSyncProgress by remember { mutableStateOf<OutboundGroupBatchProgress?>(null) }
    var batchSyncCancelling by remember { mutableStateOf(false) }
    var batchSyncResults by remember {
        mutableStateOf<List<OutboundGroupBatchEntryPresentation>?>(null)
    }
    var importResultPresentation by remember {
        mutableStateOf<ImportResultPresentation?>(null)
    }
    // Set only when the dialog reports a failure for a single-group sync, so 重试
    // re-runs exactly the update that failed.
    var retrySyncGroupId by remember { mutableStateOf<Int?>(null) }
    // The apply shares the home screen's service operation state, so the power button and this
    // banner exclude each other and the spinner survives leaving and reopening the page.
    val serviceOperationState = services.homeServiceOperationState
    val applyingConfig = serviceOperationState.operation == HomeServiceOperation.Applying
    val serviceBusy = serviceOperationState.operation != HomeServiceOperation.Idle ||
        serviceOperationState.modeOperationInProgress
    // Work that must outlive this page (a sync started right before navigator.pop(), an
    // install the user walked away from) runs on the app scope. Its results reach this page's
    // dialogs only while the page is still composed, and fall back to a tip otherwise.
    val pageActive = remember { AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { pageActive.set(false) } }
    var showAddMethodSheet by remember { mutableStateOf(false) }
    var addingFromQrCode by remember { mutableStateOf(false) }
    var addingFromFile by remember { mutableStateOf(false) }
    val appliedMessage = stringResource(R.string.outbound_group_config_applied)
    val qrInvalidMessage = stringResource(R.string.outbound_group_add_qr_invalid)
    val addInstalledMessage = stringResource(R.string.outbound_group_add_installed)
    val addExistingMessage = stringResource(R.string.outbound_group_add_existing)
    val addFailedMessage = stringResource(R.string.outbound_group_add_failed)
    val addFileFailedMessage = stringResource(R.string.outbound_group_add_file_failed)
    val importFailedMessage = stringResource(R.string.outbound_group_sync_failed)
    val stateChangedMessage = stringResource(R.string.outbound_group_sync_failed)
    val subscriptionGroups = appState.outboundGroups.outboundSubscriptionGroups()
    val clipboard = LocalClipboard.current
    val shareCopiedMessage = stringResource(R.string.common_copied)
    val shareEmptyMessage = stringResource(R.string.outbound_no_urls)
    val shareExportedMessage = stringResource(R.string.outbound_group_share_exported)
    val shareExportFailedMessage = stringResource(R.string.outbound_group_share_export_failed)
    // The subscription QR code is shown from the page, not the card, so it survives the menu
    // closing and the card recomposing while the dialog is open.
    var shareQrCodeState by remember { mutableStateOf<OutboundShareQrState?>(null) }

    /**
     * Copies the group's subscription link. Only the link itself is shared: the group's
     * user agent, request headers and AGE key stay local.
     */
    fun copyGroupSubscriptionLink(group: OutboundGroupState) {
        if (group.url.isBlank()) return
        scope.launch {
            clipboard.setPlainText(group.url)
            services.tipNotifier.show(shareCopiedMessage)
        }
    }

    /** Copies every outbound link in the group, the same way the outbound list's menu does. */
    fun copyGroupOutboundLinks(group: OutboundGroupState) {
        val outbounds = stateStore.state.value.outbounds
        scope.launch {
            copyOutboundGroupShareLinks(
                groupId = group.id,
                outbounds = outbounds,
                clipboard = clipboard,
                tipNotifier = services.tipNotifier,
                resources = resources,
            )
        }
    }

    /**
     * Writes the group's outbound links to a `text/plain` document chosen by the user. The
     * document holds exactly what [copyGroupOutboundLinks] would copy.
     */
    fun exportGroupOutboundLinks(group: OutboundGroupState) {
        val appContext = context.applicationContext
        val outbounds = stateStore.state.value.outbounds
        scope.launch {
            val links = withContext(Dispatchers.Default) { outboundGroupShareLinks(group.id, outbounds) }
            if (links.text.isBlank()) {
                services.tipNotifier.show(links.message(appContext.resources, shareEmptyMessage))
                return@launch
            }
            val uri = try {
                services.outboundShareFileCreator(outboundGroupShareFileName(group.name))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                services.tipNotifier.showError(error, shareExportFailedMessage)
                return@launch
            } ?: return@launch
            try {
                appContext.writeOutboundShareDocument(uri, links.text)
                services.tipNotifier.show(links.message(appContext.resources, shareExportedMessage))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                services.tipNotifier.showError(error, shareExportFailedMessage)
            }
        }
    }

    fun openGroupEditor() {
        editorGroup = null
        groupEditorSession += 1
        showGroupEditor = true
    }

    /**
     * Shows [presentation] in this page's result dialog, or [fallbackMessage] as a tip when
     * the page has already been left (for example a sync started right before navigator.pop()).
     */
    suspend fun presentImportResult(
        presentation: ImportResultPresentation,
        fallbackMessage: String,
        retryGroupId: Int? = null,
    ) {
        if (pageActive.get()) {
            importResultPresentation = presentation
            retrySyncGroupId = retryGroupId
                ?.takeIf { presentation.status == ImportResultStatus.FAILURE }
        } else {
            services.tipNotifier.show(fallbackMessage)
        }
    }

    /**
     * Scans a subscription QR code and installs it through the same use case the
     * clash://, v2rayng:// and sing-box:// deep links use, so a scanned link and a
     * tapped link produce identical groups.
     */
    fun addFromQrCode() {
        if (addingFromQrCode) return
        addingFromQrCode = true
        services.appScope.launch(Dispatchers.Main.immediate) {
            try {
                val scanned = services.qrCodeScanner()?.trim().orEmpty()
                if (scanned.isBlank()) return@launch
                val config = subscriptionInstallConfigFromScan(scanned)
                if (config == null) {
                    services.tipNotifier.show(qrInvalidMessage)
                    return@launch
                }
                // The install matches an existing group by URL and re-syncs it instead.
                val existing = stateStore.state.value.outboundGroups.any { group -> group.url == config.url }
                when (val result = services.subscriptionInstallConfig.install(config)) {
                    is OutboundSubscriptionUpdateResult.Success,
                    is OutboundSubscriptionUpdateResult.Partial,
                    OutboundSubscriptionUpdateResult.NotModified,
                    -> services.tipNotifier.show(if (existing) addExistingMessage else addInstalledMessage)

                    is OutboundSubscriptionUpdateResult.Failed -> services.tipNotifier.showError(
                        result.error,
                        addFailedMessage,
                        FailureLogContext(
                            operation = "outbound_group_add_qr",
                            source = ImportSource.QR_CODE.logValue,
                            stage = result.stage.logValue,
                        ),
                    )

                    is OutboundSubscriptionUpdateResult.Cancelled -> Unit
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                services.tipNotifier.showError(error, addFailedMessage)
            } finally {
                addingFromQrCode = false
            }
        }
    }

    /**
     * Imports a local sing-box JSON (or Mihomo YAML, or a list of proxy links) as a new
     * local group. The group and its outbounds are planned into one state and committed
     * once, so a file that parses badly cannot leave an empty group behind.
     */
    fun addFromFile() {
        if (addingFromFile) return
        addingFromFile = true
        val appContext = context.applicationContext
        services.appScope.launch(Dispatchers.Main.immediate) {
            var stage = ImportStage.READ
            try {
                val uri = services.importFilePicker() ?: return@launch
                val file = withContext(Dispatchers.IO) { appContext.readGroupImportFile(uri) }
                stage = ImportStage.PARSE
                val formatter = appContext.singBoxOutboundConfigFormatter(stateStore.state.value.runMode)
                val parsed = withContext(Dispatchers.Default) {
                    parseOutboundImportContent(file.content, formatter)
                }
                if (parsed.accepted.isEmpty()) {
                    presentImportResult(
                        parsed.toImportResultPresentation(committed = false),
                        addFileFailedMessage,
                    )
                    return@launch
                }
                val snapshot = stateStore.state.value
                val groupName = disambiguateName(
                    base = file.groupName,
                    takenNames = snapshot.outboundGroups.map(OutboundGroupState::name),
                ) { name, ordinal ->
                    resources.getString(R.string.outbound_group_name_duplicate, name, ordinal)
                }
                val withGroup = snapshot.withSavedOutboundGroup(
                    OutboundGroupState(id = 0, name = groupName),
                )
                val group = withGroup.outboundGroups.last()
                val plan = withContext(Dispatchers.Default) {
                    withGroup.planOutboundImport(
                        groupId = group.id,
                        parsed = parsed,
                        replaceGroup = false,
                        strict = false,
                    )
                }
                if (!plan.committed) {
                    presentImportResult(
                        plan.outcome.toImportResultPresentation(committed = false),
                        addFileFailedMessage,
                    )
                    return@launch
                }
                // persistImport validates the candidate itself; validating here as well would
                // double the most expensive step and widen the window for a Conflict.
                stage = ImportStage.COMMIT
                when (
                    val persist = services.outboundRepository.persistImport(snapshot, plan.state)
                ) {
                    OutboundCommandResult.ImportPersisted -> {
                        val presentation = plan.outcome.toImportResultPresentation(committed = true)
                        val successMessage = resources.getQuantityString(
                            R.plurals.outbound_import_success,
                            plan.outcome.accepted.size,
                            plan.outcome.accepted.size,
                        )
                        if (presentation.showDialog) {
                            presentImportResult(presentation, successMessage)
                        } else {
                            services.tipNotifier.show(successMessage)
                        }
                    }

                    OutboundCommandResult.Conflict -> {
                        reportImportFailure(
                            operation = ImportOperation.OUTBOUND,
                            source = ImportSource.FILE,
                            stage = ImportStage.COMMIT,
                        )
                        presentImportResult(
                            importFailureResultPresentation(stateChangedMessage),
                            stateChangedMessage,
                        )
                    }

                    is OutboundCommandResult.Invalid -> {
                        reportImportFailure(
                            operation = ImportOperation.OUTBOUND,
                            source = ImportSource.FILE,
                            stage = ImportStage.VALIDATE,
                            error = persist.error,
                        )
                        presentImportResult(
                            importFailureResultPresentation(persist.error.message ?: addFileFailedMessage),
                            addFileFailedMessage,
                        )
                    }

                    is OutboundCommandResult.PersistenceFailed -> {
                        reportImportFailure(
                            operation = ImportOperation.OUTBOUND,
                            source = ImportSource.FILE,
                            stage = ImportStage.COMMIT,
                            error = persist.error,
                        )
                        presentImportResult(
                            importFailureResultPresentation(persist.error.message ?: addFileFailedMessage),
                            addFileFailedMessage,
                        )
                    }

                    else -> error("Unexpected outbound import result: $persist")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                reportImportFailure(
                    operation = ImportOperation.OUTBOUND,
                    source = ImportSource.FILE,
                    stage = stage,
                    error = error,
                )
                services.tipNotifier.showError(error, addFileFailedMessage)
            } finally {
                addingFromFile = false
            }
        }
    }

    /**
     * Applies the pending outbound changes to the running core: an in-place reload in VPN
     * mode, a supervised restart in ROOT modes. Runs on the app scope like the home power
     * button, so leaving the page cannot cancel it halfway through a restart.
     */
    fun applyPendingConfig() {
        if (serviceBusy) return
        val snapshot = stateStore.state.value
        serviceOperationState.operation = HomeServiceOperation.Applying
        services.appScope.launch(Dispatchers.Main.immediate) {
            try {
                val result = services.proxyServiceUseCase.applyConfiguration(
                    snapshot,
                    services.singBoxRuntime::reloadVpnConfiguration,
                )
                when (result) {
                    is ProxyServiceResult.Success -> {
                        updateAppState { state ->
                            state.copy(
                                proxyRunning = result.proxyRunning,
                                localProxyPort = result.appState?.localProxyPort
                                    ?: state.localProxyPort,
                                singBoxControlPort = result.appState?.singBoxControlPort
                                    ?: state.singBoxControlPort,
                                pendingConfigRestart = false,
                            )
                        }
                        if (result.proxyRunning) services.tipNotifier.show(appliedMessage)
                    }

                    is ProxyServiceResult.Failed -> {
                        // A failed restart may already have stopped the core, so read back
                        // what is really running instead of assuming either way.
                        val running = services.proxyServiceUseCase.isRunning(snapshot)
                        if (running != null) {
                            updateAppState { state -> state.copy(proxyRunning = running) }
                        }
                        services.tipNotifier.showStartFailure(
                            result.error,
                            snapshot.runMode,
                            R.string.outbound_group_config_apply_failed,
                        )
                    }
                }
            } finally {
                serviceOperationState.operation = HomeServiceOperation.Idle
            }
        }
    }

    suspend fun updateGroupSubscription(
        requestedGroup: OutboundGroupState,
        trigger: SubscriptionUpdateTrigger = SubscriptionUpdateTrigger.MANUAL,
        onStage: (ImportStage) -> Unit = {},
    ): OutboundGroupUpdateResult {
        return when (
            val result = services.outboundSubscriptionUpdater.update(
                groupId = requestedGroup.id,
                trigger = trigger,
                onStage = onStage,
            )
        ) {
            is OutboundSubscriptionUpdateResult.Success ->
                OutboundGroupUpdateResult.Success(
                    outboundCount = result.outcome.accepted.size,
                    presentation = result.outcome.takeIf { it.accepted.isNotEmpty() }
                        ?.toImportResultPresentation(committed = true),
                )
            is OutboundSubscriptionUpdateResult.Partial ->
                OutboundGroupUpdateResult.Success(
                    outboundCount = result.outcome.accepted.size,
                    presentation = result.outcome.toImportResultPresentation(committed = true),
                )
            OutboundSubscriptionUpdateResult.NotModified ->
                OutboundGroupUpdateResult.Success(
                    outboundCount = 0,
                    notModified = true,
                )
            is OutboundSubscriptionUpdateResult.Failed ->
                OutboundGroupUpdateResult.Failure(
                    stage = result.stage,
                    error = result.error,
                    presentation = result.outcome?.toImportResultPresentation(committed = false),
                )
            is OutboundSubscriptionUpdateResult.Cancelled ->
                OutboundGroupUpdateResult.Failure(
                    stage = ImportStage.COMMIT,
                    error = IllegalStateException(result.reason),
                )
        }
    }

    fun syncGroup(group: OutboundGroupState) {
        if (
            group.url.isBlank() ||
            group.id in syncingGroupIds ||
            batchSyncJob?.isActive == true
        ) {
            return
        }
        syncingGroupIds += group.id
        // App scope: the sync that follows saving a new group must survive navigator.pop().
        services.appScope.launch(Dispatchers.Main.immediate) {
            try {
                when (val result = updateGroupSubscription(group)) {
                    is OutboundGroupUpdateResult.Success -> {
                        val successMessage = resources.getQuantityString(
                            R.plurals.outbound_import_success,
                            result.outboundCount,
                            result.outboundCount,
                        )
                        if (result.presentation?.showDialog == true) {
                            presentImportResult(
                                result.presentation,
                                if (result.presentation.status == ImportResultStatus.FAILURE) {
                                    importFailedMessage
                                } else {
                                    successMessage
                                },
                                retryGroupId = group.id,
                            )
                        } else if (result.notModified) {
                            services.tipNotifier.show(
                                resources.getString(
                                    R.string.outbound_group_sync_not_modified,
                                ),
                            )
                        } else {
                            services.tipNotifier.show(successMessage)
                        }
                    }
                    is OutboundGroupUpdateResult.Failure -> {
                        reportImportFailure(
                            operation = ImportOperation.OUTBOUND_SUBSCRIPTION,
                            source = ImportSource.SUBSCRIPTION,
                            stage = result.stage,
                            error = result.error,
                        )
                        presentImportResult(
                            result.presentation
                                ?: importFailureResultPresentation(
                                    result.error.message ?: importFailedMessage,
                                ),
                            importFailedMessage,
                        )
                        // Any Failure is worth retrying, whatever status its outcome reports.
                        if (pageActive.get()) retrySyncGroupId = group.id
                    }
                }
            } finally {
                syncingGroupIds -= group.id
            }
        }
    }

    /**
     * Saves the editor's group and, when it points at a new or changed subscription URL,
     * fetches it straight away. META does the same on save: without it a freshly added
     * subscription stays empty until the user reopens the card menu and runs 更新.
     *
     * Declared after [syncGroup] because local functions must be declared before use.
     */
    fun saveGroup(group: OutboundGroupState) {
        val session = groupEditorSession
        if (savingGroupEditorSession != null) return
        val expected = editorGroup
        savingGroupEditorSession = session
        scope.launch {
            try {
                when (val result = services.outboundRepository.saveGroup(expected, group)) {
                    is OutboundCommandResult.GroupSaved -> {
                        if (groupEditorSession == session) {
                            showGroupEditor = false
                            if (createOnOpen) navigator.pop()
                        }
                        val saved = result.group
                        if (saved.url.isNotBlank() && expected?.url != saved.url) {
                            syncGroup(saved)
                        }
                    }
                    OutboundCommandResult.Conflict ->
                        services.tipNotifier.show(stateChangedMessage)
                    is OutboundCommandResult.Invalid ->
                        services.tipNotifier.show(importFailedMessage)
                    is OutboundCommandResult.PersistenceFailed ->
                        services.tipNotifier.showError(
                            result.error,
                            importFailedMessage,
                            FailureLogContext(operation = "outbound_group_save", stage = "persist"),
                        )
                    OutboundCommandResult.Deleted,
                    OutboundCommandResult.GroupDeleted,
                    OutboundCommandResult.GroupEnabledChanged,
                    OutboundCommandResult.GroupsReordered,
                    OutboundCommandResult.ImportPersisted,
                    OutboundCommandResult.Reordered,
                    is OutboundCommandResult.Saved,
                    -> error("Unexpected outbound group save result: $result")
                }
            } finally {
                if (savingGroupEditorSession == session) savingGroupEditorSession = null
            }
        }
    }

    fun syncAllSubscriptions() {
        val groups = stateStore.state.value.outboundGroups.outboundSubscriptionGroups()
        if (
            groups.isEmpty() ||
            syncingGroupIds.isNotEmpty() ||
            batchSyncJob?.isActive == true
        ) {
            return
        }

        val groupIds = groups.mapTo(mutableSetOf()) { it.id }
        syncingGroupIds += groupIds
        batchSyncCancelling = false
        batchSyncResults = null
        var completedCount = 0
        var updatedCount = 0
        var failedCount = 0
        val entryResults = mutableListOf<OutboundGroupBatchEntryPresentation>()
        lateinit var syncJob: Job
        syncJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                updateOutboundGroupsSequentially(
                    groups = groups,
                    updateGroup = { group, onStage ->
                        updateGroupSubscription(
                            requestedGroup = group,
                            trigger = SubscriptionUpdateTrigger.BATCH,
                            onStage = onStage,
                        )
                    },
                    onGroupStarted = { group, currentIndex, totalCount ->
                        batchSyncProgress = OutboundGroupBatchProgress(
                            groupId = group.id,
                            groupName = group.name,
                            currentIndex = currentIndex,
                            totalCount = totalCount,
                            completedCount = completedCount,
                            stage = ImportStage.DOWNLOAD,
                        )
                    },
                    onStage = { group, stage ->
                        batchSyncProgress = batchSyncProgress
                            ?.takeIf { it.groupId == group.id }
                            ?.copy(stage = stage)
                    },
                    onGroupCompleted = { group, updateResult ->
                        completedCount += 1
                        entryResults += updateResult.toBatchEntryPresentation(group.name)
                        when (updateResult) {
                            is OutboundGroupUpdateResult.Success -> updatedCount += 1
                            is OutboundGroupUpdateResult.Failure -> {
                                failedCount += 1
                                reportImportFailure(
                                    operation = ImportOperation.OUTBOUND_SUBSCRIPTION,
                                    source = ImportSource.SUBSCRIPTION,
                                    stage = updateResult.stage,
                                    error = updateResult.error,
                                )
                            }
                        }
                        batchSyncProgress = batchSyncProgress?.copy(
                            completedCount = completedCount,
                        )
                    },
                )
                batchSyncResults = entryResults.toList()
            } catch (_: CancellationException) {
                val skippedCount = groups.size - completedCount
                withContext(NonCancellable) {
                    services.tipNotifier.show(
                        resources.getString(
                            R.string.outbound_group_sync_all_cancelled,
                            updatedCount,
                            failedCount,
                            skippedCount,
                        ),
                    )
                }
            } finally {
                syncingGroupIds -= groupIds
                batchSyncProgress = null
                batchSyncCancelling = false
                if (batchSyncJob === syncJob) {
                    batchSyncJob = null
                }
            }
        }
        batchSyncJob = syncJob
        syncJob.start()
    }

    fun editGroup(group: OutboundGroupState) {
        groupEditorDirty = false
        editorGroup = group
        groupEditorSession += 1
        showGroupEditor = true
    }

    fun requestGroupSwitch(group: OutboundGroupState) {
        if (!showGroupEditor) {
            editGroup(group)
        } else if (showInlineEditor && savingGroupEditorSession == null && editorGroup?.id != group.id) {
            if (groupEditorDirty) {
                pendingGroupSwitchId = group.id
            } else {
                editGroup(group)
            }
        }
    }

    fun dismissGroupEditor() {
        if (savingGroupEditorSession == groupEditorSession) return
        showGroupEditor = false
        groupEditorDirty = false
        if (createOnOpen) navigator.pop()
    }

    BackHandler(enabled = showInlineEditor, onBack = ::dismissGroupEditor)

    AsteriskScaffold(
        topBar = {
            AsteriskTopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.outbound_group_management))
                        Text(
                            text = pluralStringResource(
                                R.plurals.outbound_group_count,
                                appState.outboundGroups.size,
                                appState.outboundGroups.size,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    onBack?.let { navigateBack ->
                        IconButton(onClick = {
                            if (showInlineEditor) dismissGroupEditor() else navigateBack()
                        }) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                stringResource(R.string.common_back),
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = ::syncAllSubscriptions,
                        enabled = subscriptionGroups.isNotEmpty() &&
                            syncingGroupIds.isEmpty() &&
                            batchSyncJob?.isActive != true,
                    ) {
                        Icon(
                            Icons.Rounded.Sync,
                            stringResource(R.string.outbound_group_sync_all),
                        )
                    }
                    IconButton(
                        onClick = { showAddMethodSheet = true },
                        enabled = !showGroupEditor,
                    ) {
                        Icon(Icons.Rounded.Add, stringResource(R.string.common_add))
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
        val listContentPadding = pageListPadding(contentPadding)
        val layoutDirection = LocalLayoutDirection.current
        /*
         * The restart banner is pinned above the list rather than added as list item 0: as an item
         * it inherited the list's scroll anchor, so when it appeared while the list was scrolled it
         * was laid out above the viewport and hidden behind the top bar. Pinning it also keeps the
         * groups at index 0, which the reorder drag mapping below relies on.
         */
        val pinnedRestartBanner = appState.pendingConfigRestart
        val groupListPadding = if (pinnedRestartBanner) {
            // The banner carries the top bar inset, so the list only keeps the inter-card gap.
            pageListPadding(
                PaddingValues(
                    top = 0.dp,
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    end = contentPadding.calculateEndPadding(layoutDirection),
                    bottom = contentPadding.calculateBottomPadding(),
                ),
                topExtra = 12.dp,
            )
        } else {
            listContentPadding
        }
        val listState = rememberLazyListState()
        val preview = rememberReorderPreview(
            appState.outboundGroups,
            OutboundGroupState::id,
            commitScope = scope,
        ) { ids ->
            when (val result = services.outboundRepository.reorderGroups(ids)) {
                OutboundCommandResult.GroupsReordered -> true
                OutboundCommandResult.Conflict -> {
                    services.tipNotifier.show(stateChangedMessage)
                    false
                }
                is OutboundCommandResult.PersistenceFailed -> {
                    services.tipNotifier.showError(
                        result.error,
                        importFailedMessage,
                        FailureLogContext(operation = "outbound_group_reorder", stage = "persist"),
                    )
                    false
                }
                is OutboundCommandResult.Invalid -> {
                    services.tipNotifier.show(importFailedMessage)
                    false
                }
                else -> error("Unexpected outbound group reorder result: $result")
            }
        }
        val displayedGroups = preview.items
        // One pass over the outbounds instead of one per card on every recomposition; a large
        // subscription makes the per-card count O(groups x outbounds) per frame.
        val outboundCountsByGroup = remember(appState.outbounds) {
            appState.outbounds.groupingBy(OutboundState::groupId).eachCount()
        }
        val reorderableState = rememberAsteriskReorderableLazyListState(
            lazyListState = listState,
            itemCount = displayedGroups.size,
            scrollThresholdPadding = verticalReorderScrollThresholdPadding(groupListPadding),
            onMove = preview.onMove,
        )
        val pageWidth by animateDpAsState(
            targetValue = if (showInlineEditor) 1160.dp else 920.dp,
            animationSpec = AsteriskMotion.fastSpatial(),
            label = "outboundGroupPageWidth",
        )
        Column(
            modifier = Modifier.pageReadableWidth(maxWidth = pageWidth).fillMaxSize(),
        ) {
            if (pinnedRestartBanner) {
                AsteriskConfigApplyBanner(
                    title = stringResource(R.string.outbound_group_config_apply_title),
                    summary = stringResource(R.string.outbound_group_config_apply_summary),
                    actionLabel = stringResource(R.string.outbound_group_config_apply_action),
                    applying = applyingConfig,
                    enabled = !serviceBusy,
                    onApply = { applyPendingConfig() },
                    modifier = Modifier.padding(
                        start = listContentPadding.calculateStartPadding(layoutDirection),
                        end = listContentPadding.calculateEndPadding(layoutDirection),
                        top = listContentPadding.calculateTopPadding(),
                    ),
                )
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val editorWidth = maxWidth / 2
                Row(Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        state = listState,
                        contentPadding = groupListPadding,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (displayedGroups.isEmpty()) {
                            item(key = "empty") {
                                OutboundGroupEmptyState(
                                    onAdd = { if (!showGroupEditor) showAddMethodSheet = true },
                                )
                            }
                        }
                        items(
                            items = displayedGroups,
                            key = OutboundGroupState::id,
                            contentType = { "outbound-group" },
                        ) { group ->
                            ReorderableItem(
                                state = reorderableState.reorderableState,
                                key = group.id,
                                modifier = Modifier.fillMaxWidth(),
                                animateItemModifier = Modifier.animateItem(),
                            ) { isDragging ->
                                OutboundGroupCard(
                                    group = group,
                                    outboundCount = outboundCountsByGroup[group.id] ?: 0,
                                    syncing = group.id in syncingGroupIds,
                                    isDragging = isDragging,
                                    enabledChangeBusy = group.id in enabledChangingGroupIds,
                                    onEnabledChange = { enabled ->
                                        val groupId = group.id
                                        if (groupId in enabledChangingGroupIds) return@OutboundGroupCard
                                        enabledChangingGroupIds += groupId
                                        scope.launch {
                                            try {
                                                when (
                                                    val result = services.outboundRepository.setGroupEnabled(
                                                        groupId,
                                                        enabled,
                                                    )
                                                ) {
                                                    OutboundCommandResult.GroupEnabledChanged -> Unit
                                                    OutboundCommandResult.Conflict ->
                                                        services.tipNotifier.show(stateChangedMessage)
                                                    is OutboundCommandResult.PersistenceFailed ->
                                                        services.tipNotifier.showError(
                                                            result.error,
                                                            importFailedMessage,
                                                            FailureLogContext(
                                                                operation = "outbound_group_enabled",
                                                                stage = "persist",
                                                            ),
                                                        )
                                                    is OutboundCommandResult.Invalid ->
                                                        services.tipNotifier.show(importFailedMessage)
                                                    OutboundCommandResult.Deleted,
                                                    OutboundCommandResult.GroupDeleted,
                                                    OutboundCommandResult.GroupsReordered,
                                                    OutboundCommandResult.ImportPersisted,
                                                    OutboundCommandResult.Reordered,
                                                    is OutboundCommandResult.Saved,
                                                    is OutboundCommandResult.GroupSaved,
                                                    -> error("Unexpected outbound group enable result: $result")
                                                }
                                            } finally {
                                                enabledChangingGroupIds -= groupId
                                            }
                                        }
                                    },
                                    onSync = { syncGroup(group) },
                                    selected = showInlineEditor && editorGroup?.id == group.id,
                                    editEnabled = !showGroupEditor ||
                                        (showInlineEditor && savingGroupEditorSession == null && editorGroup?.id != group.id),
                                    onEdit = { requestGroupSwitch(group) },
                                    onDelete = { pendingDelete = group },
                                    deleteEnabled = !showInlineEditor || editorGroup?.id != group.id,
                                    onShowSubscriptionQr = {
                                        shareQrCodeState = OutboundShareQrState(
                                            title = group.name,
                                            url = group.url,
                                        )
                                    },
                                    onCopySubscriptionLink = { copyGroupSubscriptionLink(group) },
                                    onCopyOutboundLinks = { copyGroupOutboundLinks(group) },
                                    onExportOutboundLinks = { exportGroupOutboundLinks(group) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .longPressReorderDragHandle(
                                            scope = this,
                                            enabled = displayedGroups.size > 1,
                                            state = reorderableState,
                                            onDragStarted = preview.onDragStarted,
                                            onDragStopped = preview.onDragStopped,
                                        ),
                                )
                            }
                        }
                    }
                    OutboundGroupEditorSheet(
                        show = showGroupEditor,
                        inline = inlineEditor,
                        appState = appState,
                        group = editorGroup,
                        editorSession = groupEditorSession,
                        busy = savingGroupEditorSession == groupEditorSession,
                        modifier = Modifier.width(editorWidth)
                            .padding(
                                start = listContentPadding.calculateStartPadding(layoutDirection),
                                end = listContentPadding.calculateEndPadding(layoutDirection),
                                top = groupListPadding.calculateTopPadding(),
                                bottom = groupListPadding.calculateBottomPadding(),
                            )
                            .imePadding(),
                        onDirtyChanged = { groupEditorDirty = it },
                        onDismissRequest = ::dismissGroupEditor,
                        onSave = ::saveGroup,
                    )
                }
            }
        }
        OutboundGroupAddMethodSheet(
            show = showAddMethodSheet,
            onDismissRequest = { showAddMethodSheet = false },
            onScanQrCode = {
                showAddMethodSheet = false
                addFromQrCode()
            },
            onEnterManually = {
                showAddMethodSheet = false
                openGroupEditor()
            },
            onImportFile = {
                showAddMethodSheet = false
                addFromFile()
            },
        )

    }

    shareQrCodeState?.let { state ->
        OutboundQrCodeDialog(
            title = state.title,
            url = state.url,
            onDismissRequest = { shareQrCodeState = null },
        )
    }

    batchSyncProgress?.let { progress ->
        OutboundGroupBatchProgressDialog(
            progress = progress,
            cancelling = batchSyncCancelling,
            onCancel = {
                batchSyncCancelling = true
                batchSyncJob?.cancel()
            },
        )
    }

    pendingGroupSwitchId?.let { targetId ->
        WarningConfirmDialog(
            show = true,
            title = stringResource(R.string.editor_switch_unsaved_title),
            summary = stringResource(R.string.editor_switch_unsaved_message),
            dismissText = stringResource(R.string.editor_switch_cancel),
            confirmText = stringResource(R.string.editor_switch_discard),
            onDismissRequest = { pendingGroupSwitchId = null },
            onConfirm = {
                pendingGroupSwitchId = null
                stateStore.state.value.outboundGroups.firstOrNull { it.id == targetId }?.let(::editGroup)
            },
        )
    }

    WarningConfirmDialog(
        show = pendingDelete != null,
        title = stringResource(R.string.outbound_group_delete_title),
        summary = stringResource(
            R.string.outbound_group_delete_message,
            pendingDelete?.name.orEmpty(),
        ),
        dismissText = stringResource(R.string.common_cancel),
        confirmText = stringResource(R.string.common_delete),
        onDismissRequest = { pendingDelete = null },
        onConfirm = {
            val groupId = pendingDelete?.id ?: return@WarningConfirmDialog
            if (deletingGroupId != null) return@WarningConfirmDialog
            deletingGroupId = groupId
            scope.launch {
                try {
                    when (val result = services.outboundRepository.deleteGroup(groupId)) {
                        OutboundCommandResult.GroupDeleted -> {
                            if (pendingDelete?.id == groupId) pendingDelete = null
                        }
                        OutboundCommandResult.Conflict ->
                            services.tipNotifier.show(stateChangedMessage)
                        is OutboundCommandResult.PersistenceFailed ->
                            services.tipNotifier.showError(
                                result.error,
                                importFailedMessage,
                                FailureLogContext(
                                    operation = "outbound_group_delete",
                                    stage = "persist",
                                ),
                            )
                        is OutboundCommandResult.Invalid ->
                            services.tipNotifier.show(importFailedMessage)
                        OutboundCommandResult.Deleted,
                        OutboundCommandResult.GroupEnabledChanged,
                        OutboundCommandResult.GroupsReordered,
                        OutboundCommandResult.ImportPersisted,
                        OutboundCommandResult.Reordered,
                        is OutboundCommandResult.Saved,
                        is OutboundCommandResult.GroupSaved,
                        -> error("Unexpected outbound group delete result: $result")
                    }
                } finally {
                    if (deletingGroupId == groupId) deletingGroupId = null
                }
            }
        },
        busy = deletingGroupId != null,
    )
    importResultPresentation?.let { presentation ->
        ImportResultDialog(
            presentation = presentation,
            onDismissRequest = {
                importResultPresentation = null
                retrySyncGroupId = null
            },
            onRetry = retrySyncGroupId?.let { groupId ->
                {
                    importResultPresentation = null
                    retrySyncGroupId = null
                    appState.outboundGroups
                        .firstOrNull { group -> group.id == groupId }
                        ?.let(::syncGroup)
                }
            },
        )
    }
    batchSyncResults?.let { results ->
        OutboundGroupBatchResultDialog(
            results = results,
            onDismissRequest = { batchSyncResults = null },
        )
    }
}

/** What the group-level QR dialog encodes: a subscription URL and the group it belongs to. */
private data class OutboundShareQrState(
    val title: String,
    val url: String,
)
