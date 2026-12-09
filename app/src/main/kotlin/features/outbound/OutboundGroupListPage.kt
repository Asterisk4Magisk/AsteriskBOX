// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound

import features.subscription.formatSubscriptionRequestHeaders
import features.subscription.defaultSubscriptionRequestHeaders
import features.subscription.compileSubscriptionAliasFilter
import features.subscription.isValidManualSubscriptionUrl
import data.AppSettingsPreferences
import features.subscription.parseSubscriptionRequestHeaders
import features.subscription.withoutImplicitSubscriptionHeaders
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import ui.layout.pageReadableWidth
import ui.layout.LocalAdaptiveWindow
import ui.components.AsteriskSheetHeader
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import ui.components.AsteriskCancelButton
import ui.components.AsteriskSaveButton
import ui.components.AsteriskScaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import ui.components.AsteriskTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.DefaultOutboundSubscriptionUserAgent
import app.AppState
import engine.singbox.config.validateSingBoxRuntimeConfiguration
import app.selectableGroupDetourOutbounds
import app.selectableGroupLandingOutbounds
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalIsWideScreen
import app.LocalNavigator
import app.LocalUpdateAppState
import app.OutboundGroupState
import app.OutboundGroupUpdateStatus
import app.OutboundState
import app.SubscriptionInfo
import app.collectAppState
import features.importing.ImportOperation
import features.importing.ImportResultDetail
import features.importing.ImportResultDialog
import features.importing.ImportResultPresentation
import features.importing.ImportResultStatus
import features.importing.ImportSource
import features.importing.ImportStage
import features.importing.importFailureResultPresentation
import features.importing.reportImportFailure
import features.importing.readImportUtf8WithinLimit
import features.importing.sanitizeImportMessage
import features.importing.toImportResultPresentation
import features.logs.FailureLogContext
import engine.proxy.ProxyServiceResult
import features.settings.SettingsDropdownRow
import features.settings.SettingsSwitchRow
import features.subscription.SubscriptionSchedule
import features.subscription.SubscriptionInstallConfig
import features.subscription.parseSubscriptionDeepLink
import features.subscription.SubscriptionUserAgentOption
import features.subscription.SubscriptionUserAgentOptions
import features.subscription.parseSubscriptionSchedule
import features.subscription.resolveUserAgent
import features.subscription.subscriptionUserAgentOptionFor
import features.subscription.usecase.OutboundSubscriptionUpdateResult
import features.subscription.usecase.SubscriptionUpdateTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.R
import sh.calvin.reorderable.ReorderableItem
import ui.components.AsteriskActionButton
import ui.components.AsteriskConfigApplyBanner
import ui.components.AsteriskModalBottomSheet
import ui.components.AsteriskNoWrapTextField
import ui.components.WarningConfirmDialog
import ui.components.animateDraggedCardLift
import ui.components.draggedCardLift
import ui.components.localizedLabel
import ui.components.rememberReorderPreview
import ui.components.longPressReorderDragHandle
import ui.components.rememberAsteriskReorderableLazyListState
import ui.components.verticalReorderScrollThresholdPadding
import ui.clipboard.setPlainText
import ui.layout.pageContentPaddingWithCutout
import ui.layout.pageListPadding
import ui.theme.AsteriskMotion
import ui.theme.AsteriskShapeTokens
import utils.toReadableBytes
import utils.toReadableDateOrDash
import utils.toReadableDateTimeOrDash
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import features.home.HomeServiceOperation
import utils.disambiguateName
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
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
    val applyFailedMessage = stringResource(R.string.outbound_group_config_apply_failed)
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
            if (links.isBlank()) {
                services.tipNotifier.show(shareEmptyMessage)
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
                appContext.writeOutboundShareDocument(uri, links)
                services.tipNotifier.show(shareExportedMessage)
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
                val (parsed, fullConfig) = withContext(Dispatchers.Default) {
                    val nativeContent = detectFullRoutingContent(file.content)
                    if (nativeContent != null) {
                        parseFullRoutingImport(nativeContent).let { it.outcome to it.config }
                    } else {
                        parseOutboundImportContent(file.content, formatter) to null
                    }
                }
                if (parsed.accepted.isEmpty() && fullConfig == null) {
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
                    OutboundGroupState(id = 0, name = groupName, fullConfigImport = fullConfig != null),
                )
                val group = withGroup.outboundGroups.last()
                val plan = withContext(Dispatchers.Default) {
                    withGroup.planOutboundImport(
                        groupId = group.id,
                        parsed = parsed,
                        replaceGroup = fullConfig != null,
                        strict = false,
                        allowEmpty = fullConfig != null,
                        fullConfig = fullConfig,
                    )
                }
                if (!plan.committed) {
                    presentImportResult(
                        plan.outcome.toImportResultPresentation(committed = false),
                        addFileFailedMessage,
                    )
                    return@launch
                }
                // If another native profile has priority, also validate the new profile
                // in isolation before committing it. The repository validates the actual active state.
                if (fullConfig != null) {
                    stage = ImportStage.VALIDATE
                    withContext(Dispatchers.IO) {
                        validateSingBoxRuntimeConfiguration(appContext, plan.state.copy(
                            activeRoutingGroupId = group.id,
                            outboundGroups = plan.state.outboundGroups.map {
                                if (it.id != group.id && it.fullConfigImport) it.copy(enabled = false) else it
                            },
                        ))
                    }
                }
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
                            importFailureResultPresentation(fileImportError(ImportStage.VALIDATE, persist.error)),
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
                            importFailureResultPresentation(fileImportError(ImportStage.COMMIT, persist.error)),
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
                presentImportResult(
                    importFailureResultPresentation(fileImportError(stage, error)),
                    addFileFailedMessage,
                )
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
                        services.tipNotifier.showError(result.error, applyFailedMessage)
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
            RoutingGroupPicker(appState = appState, showApplyAction = true)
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
                                    routingSelected = group.enabled && appState.activeRoutingGroupId == group.id,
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

private data class OutboundGroupBatchEntryPresentation(
    val groupName: String,
    val succeeded: Boolean,
    val notModified: Boolean,
    val importedCount: Int,
    val skippedCount: Int,
    val duplicateCount: Int,
    val details: List<ImportResultDetail>,
)

private fun OutboundGroupUpdateResult.toBatchEntryPresentation(
    groupName: String,
): OutboundGroupBatchEntryPresentation = when (this) {
    is OutboundGroupUpdateResult.Success -> OutboundGroupBatchEntryPresentation(
        groupName = groupName,
        succeeded = true,
        notModified = notModified,
        importedCount = presentation?.acceptedCount ?: outboundCount,
        skippedCount = presentation?.skippedCount ?: 0,
        duplicateCount = presentation?.duplicateCount ?: 0,
        details = presentation?.details.orEmpty(),
    )
    is OutboundGroupUpdateResult.Failure -> OutboundGroupBatchEntryPresentation(
        groupName = groupName,
        succeeded = false,
        notModified = false,
        importedCount = presentation?.acceptedCount ?: 0,
        skippedCount = presentation?.skippedCount ?: 0,
        duplicateCount = presentation?.duplicateCount ?: 0,
        details = presentation?.details ?: listOf(
            ImportResultDetail(
                sourceIndex = null,
                message = sanitizeImportMessage(
                    error.message ?: "Subscription update failed",
                ),
                isError = true,
            ),
        ),
    )
}

@Composable
private fun OutboundGroupBatchResultDialog(
    results: List<OutboundGroupBatchEntryPresentation>,
    onDismissRequest: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(stringResource(R.string.outbound_group_sync_all_result_title))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                results.forEach { result ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = result.groupName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = when {
                                !result.succeeded -> stringResource(
                                    R.string.outbound_group_sync_all_result_failed,
                                )
                                result.notModified -> stringResource(
                                    R.string.outbound_group_sync_not_modified,
                                )
                                else -> stringResource(
                                    R.string.import_result_summary,
                                    result.importedCount,
                                    result.skippedCount,
                                    result.duplicateCount,
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (result.succeeded) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                        if (!result.succeeded) {
                            Text(
                                text = stringResource(
                                    R.string.import_result_summary,
                                    result.importedCount,
                                    result.skippedCount,
                                    result.duplicateCount,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        result.details.forEach { detail ->
                            Text(
                                text = detail.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (detail.isError) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.common_close))
            }
        },
    )
}

@Composable
private fun OutboundGroupBatchProgressDialog(
    progress: OutboundGroupBatchProgress,
    cancelling: Boolean,
    onCancel: () -> Unit,
) {
    val stageText = stringResource(
        when (progress.stage) {
            ImportStage.READ,
            ImportStage.DOWNLOAD,
            -> R.string.outbound_group_sync_stage_downloading
            ImportStage.DECRYPT -> R.string.outbound_group_sync_stage_decrypting
            ImportStage.VERIFY -> R.string.outbound_group_sync_stage_verifying
            ImportStage.PARSE -> R.string.outbound_group_sync_stage_parsing
            ImportStage.VALIDATE -> R.string.outbound_group_sync_stage_validating
            ImportStage.COMMIT -> R.string.outbound_group_sync_stage_committing
        },
    )
    AlertDialog(
        onDismissRequest = {},
        icon = {
            CircularProgressIndicator(
                modifier = Modifier.size(30.dp),
                strokeWidth = 3.dp,
            )
        },
        title = {
            Text(stringResource(R.string.outbound_group_sync_all_progress_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = progress.groupName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stageText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(
                        R.string.outbound_group_sync_all_progress,
                        progress.currentIndex,
                        progress.totalCount,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            AsteriskCancelButton(
                enabled = !cancelling,
                onClick = onCancel,
            )
        },
    )
}

/**
 * Reads a picked file and derives a group name from it: the display name without its
 * extension, falling back to the URI's last segment so a file provider that publishes no
 * name still yields a usable group.
 */
// Include a code location for otherwise anonymous Kotlin null checks; do not
// attach subscription contents, node credentials or file paths to the error.
private fun fileImportError(stage: ImportStage, error: Throwable): String {
    val message = sanitizeImportMessage(error.message ?: error.javaClass.simpleName)
    val frame = error.stackTrace.firstOrNull {
        it.className.startsWith("engine.") || it.className.startsWith("features.") ||
            it.className.startsWith("app.") || it.className.startsWith("data.")
    }
    val location = frame?.let { "${it.className.substringAfterLast('.')}${"."}${it.methodName}:${it.lineNumber}" }.orEmpty()
    return "[${stage.logValue}] $message" + if (location.isEmpty()) "" else "\n$location"
}

private data class GroupImportFile(
    val content: String,
    val groupName: String,
)

private fun Context.readGroupImportFile(uri: Uri): GroupImportFile {
    val displayName = runCatching {
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    }.getOrNull()
        ?.takeIf(String::isNotBlank)
        ?: uri.lastPathSegment
    val content = contentResolver.openInputStream(uri)?.use { input ->
        input.readImportUtf8WithinLimit()
    } ?: throw IllegalArgumentException("Unable to open the import file")
    require(content.isNotBlank()) { "The import file is empty" }
    val groupName = displayName
        ?.substringBeforeLast('.', missingDelimiterValue = displayName)
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?: "Imported"
    return GroupImportFile(content = content, groupName = groupName)
}

/**
 * Turns scanned QR content into an install request. Hosted deep links are accepted as
 * they are; a bare http(s) link is treated as a plain sing-box subscription.
 * Anything else (a single node link, free text) is rejected.
 */
internal fun subscriptionInstallConfigFromScan(raw: String): SubscriptionInstallConfig? {
    parseSubscriptionDeepLink(raw)?.let { return it }
    val trimmed = raw.trim()
    if (trimmed.isBlank() || trimmed.any(Char::isWhitespace)) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) return null
    return SubscriptionInstallConfig(
        name = "",
        url = trimmed,
        userAgent = DefaultOutboundSubscriptionUserAgent,
    )
}

@Composable
private fun OutboundGroupAddMethodSheet(
    show: Boolean,
    onDismissRequest: () -> Unit,
    onScanQrCode: () -> Unit,
    onEnterManually: () -> Unit,
    onImportFile: () -> Unit,
) {
    AsteriskModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.outbound_group_add_method_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            )
            OutboundGroupAddMethodOption(
                title = stringResource(R.string.outbound_group_add_from_qr),
                summary = stringResource(R.string.outbound_group_add_from_qr_summary),
                icon = Icons.Rounded.QrCodeScanner,
                onClick = onScanQrCode,
            )
            OutboundGroupAddMethodOption(
                title = stringResource(R.string.outbound_group_add_from_file),
                summary = stringResource(R.string.outbound_group_add_from_file_summary),
                icon = Icons.Rounded.FileDownload,
                onClick = onImportFile,
            )
            OutboundGroupAddMethodOption(
                title = stringResource(R.string.outbound_group_add_manually),
                summary = stringResource(R.string.outbound_group_add_manually_summary),
                icon = Icons.Rounded.Edit,
                onClick = onEnterManually,
            )
        }
    }
}

@Composable
private fun OutboundGroupAddMethodOption(
    title: String,
    summary: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp),
        shape = AsteriskShapeTokens.InnerContainer,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = AsteriskShapeTokens.SmallContainer,
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.padding(10.dp),
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}

@Composable
internal fun OutboundGroupEmptyState(onAdd: () -> Unit) {
    AnimatedVisibility(
        visible = true,
        enter = AsteriskMotion.fadeEnter(AsteriskMotion.effects()),
        exit = AsteriskMotion.fadeExit(AsteriskMotion.effects()),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 72.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Rounded.Folder,
                contentDescription = null,
                modifier = Modifier.size(42.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.outbound_group_empty),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.outbound_group_empty_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(4.dp))
            AsteriskActionButton(
                text = stringResource(R.string.outbound_group_add),
                icon = Icons.Rounded.Add,
                onClick = onAdd,
            )
        }
    }
}

@Composable
internal fun OutboundGroupCard(
    group: OutboundGroupState,
    outboundCount: Int,
    syncing: Boolean,
    isDragging: Boolean,
    enabledChangeBusy: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onSync: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onShowSubscriptionQr: () -> Unit,
    onCopySubscriptionLink: () -> Unit,
    onCopyOutboundLinks: () -> Unit,
    onExportOutboundLinks: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    editEnabled: Boolean = true,
    deleteEnabled: Boolean = true,
    routingSelected: Boolean = false,
) {
    val containerColor by animateColorAsState(
        targetValue = when {
            isDragging -> MaterialTheme.colorScheme.surfaceContainerHigh
            selected -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = AsteriskMotion.effects(),
        label = "outbound-group-card-color",
    )
    val lift = animateDraggedCardLift(isDragging, label = "outbound-group-card")
    var showUpdateInfo by remember(group.id) { mutableStateOf(false) }
    var menuExpanded by remember(group.id) { mutableStateOf(false) }
    var menuLevel by remember(group.id) { mutableStateOf(OutboundGroupCardMenuLevel.MAIN) }
    val dismissMenu = {
        menuExpanded = false
        menuLevel = OutboundGroupCardMenuLevel.MAIN
    }
    var infoAnchorPosition by remember(group.id) { mutableStateOf<Offset?>(null) }
    LaunchedEffect(syncing, isDragging, enabledChangeBusy, group) {
        showUpdateInfo = false
    }
    Card(
        onClick = { showUpdateInfo = false; onEdit() },
        enabled = !enabledChangeBusy && editEnabled,
        modifier = modifier
            .fillMaxWidth()
            .draggedCardLift(lift, cornerRadius = AsteriskShapeTokens.ListCardRadius)
            .animateContentSize(animationSpec = AsteriskMotion.contentSize()),
        shape = AsteriskShapeTokens.ListCard,
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            disabledContainerColor = if (selected) containerColor else Color.Unspecified,
            disabledContentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else Color.Unspecified,
        ),
    ) {
        val status = group.subscriptionStatusPresentation()
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, end = 8.dp, bottom = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (routingSelected) {
                        Text(
                            text = stringResource(R.string.outbound_routing_group_selected),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = pluralStringResource(R.plurals.outbound_count, outboundCount, outboundCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if ((group.url.isNotBlank() && status.status != OutboundGroupUpdateStatus.NEVER) ||
                            group.subscriptionInfo.expireAtSeconds > 0L) {
                            val statusColor = when (status.status) {
                                OutboundGroupUpdateStatus.FAILED -> MaterialTheme.colorScheme.error
                                OutboundGroupUpdateStatus.PARTIAL -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            val statusLabel = stringResource(when (status.status) {
                                OutboundGroupUpdateStatus.FAILED -> R.string.outbound_group_status_failed
                                OutboundGroupUpdateStatus.PARTIAL -> R.string.outbound_group_status_partial
                                OutboundGroupUpdateStatus.NOT_MODIFIED -> R.string.outbound_group_status_not_modified
                                OutboundGroupUpdateStatus.NEVER -> R.string.outbound_group_subscription_info
                                else -> R.string.outbound_group_update_details
                            })
                            val infoIconSize = with(LocalDensity.current) {
                                MaterialTheme.typography.bodySmall.fontSize.toDp()
                            }
                            Box(
                                modifier = Modifier.onGloballyPositioned { coordinates ->
                                    val position = coordinates.positionInWindow()
                                    if (infoAnchorPosition != null && infoAnchorPosition != position) {
                                        showUpdateInfo = false
                                    }
                                    infoAnchorPosition = position
                                },
                            ) {
                                IconButton(
                                    onClick = { showUpdateInfo = !showUpdateInfo },
                                    modifier = Modifier.size(width = 24.dp, height = 20.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Info,
                                        contentDescription = statusLabel,
                                        tint = statusColor,
                                        modifier = Modifier.size(infoIconSize),
                                    )
                                }
                                DropdownMenu(
                                    expanded = showUpdateInfo,
                                    onDismissRequest = { showUpdateInfo = false },
                                    properties = PopupProperties(focusable = false),
                                    modifier = Modifier.widthIn(max = 320.dp).heightIn(max = 360.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(statusLabel, style = MaterialTheme.typography.titleSmall, color = statusColor)
                                        status.line?.let { line ->
                                            Text(
                                                stringResource(
                                                    if (line.kind == OutboundGroupStatusLineKind.UPDATED ||
                                                        line.kind == OutboundGroupStatusLineKind.PARTIALLY_UPDATED)
                                                        R.string.outbound_group_status_updated
                                                    else R.string.outbound_group_status_checked_at,
                                                    line.timestampMillis.toReadableDateTimeOrDash(),
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                            if ((line.kind == OutboundGroupStatusLineKind.FAILED ||
                                                    line.kind == OutboundGroupStatusLineKind.NOT_MODIFIED) &&
                                                group.lastUpdatedAtMillis > 0L) {
                                                Text(
                                                    stringResource(R.string.outbound_group_status_updated,
                                                        group.lastUpdatedAtMillis.toReadableDateTimeOrDash()),
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                            }
                                            if (line.kind == OutboundGroupStatusLineKind.UPDATED ||
                                                line.kind == OutboundGroupStatusLineKind.PARTIALLY_UPDATED) {
                                                Text(
                                                    stringResource(R.string.outbound_group_status_import_counts,
                                                        line.importedCount, line.skippedCount, line.duplicateCount),
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                            }
                                        }
                                        if (group.updateInterval.isNotBlank()) Text(
                                            stringResource(R.string.outbound_group_update_interval_value, group.updateInterval),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        if (status.summary.isNotBlank()) Text(
                                            status.summary, style = MaterialTheme.typography.bodySmall, color = statusColor,
                                        )
                                    }
                                }
                            }
                        }
                        if (group.url.isBlank()) Text(
                            text = " · " + stringResource(R.string.outbound_group_local),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(
                    checked = group.enabled,
                    onCheckedChange = { showUpdateInfo = false; onEnabledChange(it) },
                    enabled = !enabledChangeBusy,
                )
                Box {
                    IconButton(
                        onClick = { showUpdateInfo = false; menuExpanded = true },
                        enabled = !enabledChangeBusy,
                    ) {
                        Icon(Icons.Rounded.MoreVert, stringResource(R.string.common_more))
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = dismissMenu,
                    ) {
                        when (menuLevel) {
                            OutboundGroupCardMenuLevel.MAIN -> {
                                if (group.url.isNotBlank()) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.common_update)) },
                                        leadingIcon = {
                                            if (syncing) {
                                                CircularProgressIndicator(
                                                    Modifier.size(18.dp),
                                                    strokeWidth = 2.dp,
                                                )
                                            } else {
                                                Icon(Icons.Rounded.Refresh, contentDescription = null)
                                            }
                                        },
                                        enabled = !syncing,
                                        onClick = {
                                            dismissMenu()
                                            showUpdateInfo = false
                                            onSync()
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    enabled = editEnabled,
                                    text = { Text(stringResource(R.string.common_edit)) },
                                    leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                    onClick = {
                                        dismissMenu()
                                        showUpdateInfo = false
                                        onEdit()
                                    },
                                )
                                if (group.url.isNotBlank() || outboundCount > 0) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.outbound_group_share)) },
                                        leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                        trailingIcon = {
                                            Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                                        },
                                        onClick = {
                                            showUpdateInfo = false
                                            menuLevel = OutboundGroupCardMenuLevel.SHARE
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    enabled = deleteEnabled,
                                    text = { Text(stringResource(R.string.common_delete)) },
                                    leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                                    onClick = {
                                        dismissMenu()
                                        showUpdateInfo = false
                                        onDelete()
                                    },
                                )
                            }

                            OutboundGroupCardMenuLevel.SHARE -> {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.outbound_group_share)) },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.ChevronLeft, contentDescription = null)
                                    },
                                    onClick = { menuLevel = OutboundGroupCardMenuLevel.MAIN },
                                )
                                HorizontalDivider()
                                if (group.url.isNotBlank()) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(R.string.outbound_group_share_subscription_qr),
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.QrCodeScanner, contentDescription = null)
                                        },
                                        onClick = {
                                            dismissMenu()
                                            showUpdateInfo = false
                                            onShowSubscriptionQr()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(
                                                    R.string.outbound_group_share_subscription_url,
                                                ),
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                                        },
                                        onClick = {
                                            dismissMenu()
                                            showUpdateInfo = false
                                            onCopySubscriptionLink()
                                        },
                                    )
                                }
                                if (outboundCount > 0) {
                                    if (group.url.isNotBlank()) HorizontalDivider()
                                    DropdownMenuItem(
                                        text = {
                                            Text(stringResource(R.string.outbound_copy_all_urls))
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                                        },
                                        enabled = !syncing,
                                        onClick = {
                                            dismissMenu()
                                            showUpdateInfo = false
                                            onCopyOutboundLinks()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(stringResource(R.string.outbound_group_share_file))
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.FileDownload, contentDescription = null)
                                        },
                                        enabled = !syncing,
                                        onClick = {
                                            dismissMenu()
                                            showUpdateInfo = false
                                            onExportOutboundLinks()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            OutboundGroupSubscriptionInfo(info = group.subscriptionInfo)
            OutboundGroupCardMeta(group = group)
        }
    }
}

/**
 * Last-update time and expiry, the two facts worth seeing without opening the status
 * popup. Each half is omitted when the group does not carry it, so local groups and
 * subscriptions without a quota stay one line shorter.
 */
@Composable
private fun OutboundGroupCardMeta(group: OutboundGroupState) {
    val updatedText = group.lastUpdatedAtMillis
        .takeIf { it > 0L && group.url.isNotBlank() }
        ?.let {
            stringResource(
                R.string.outbound_group_status_updated,
                it.toReadableDateTimeOrDash(),
            )
        }
    val expireText = group.subscriptionInfo.expireAtSeconds
        .takeIf { it > 0L }
        ?.let {
            stringResource(
                R.string.outbound_group_subscription_expire,
                (it * 1000L).toReadableDateOrDash(),
            )
        }
    val meta = listOfNotNull(updatedText, expireText).joinToString(" · ")
    if (meta.isEmpty()) return
    Text(
        text = meta,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // Directly under the quota it continues that block; otherwise it starts a new one.
        modifier = Modifier.padding(
            top = if (group.subscriptionInfo.hasMeteredQuota) 4.dp else 8.dp,
            end = 8.dp,
        ),
    )
}

@Composable
private fun OutboundGroupEditorSheet(
    show: Boolean,
    inline: Boolean,
    appState: AppState,
    group: OutboundGroupState?,
    editorSession: Int,
    busy: Boolean,
    modifier: Modifier,
    onDirtyChanged: (Boolean) -> Unit,
    onDismissRequest: () -> Unit,
    onSave: (OutboundGroupState) -> Unit,
) {
    var nameInput by remember(editorSession) { mutableStateOf(TextFieldValue(group?.name.orEmpty())) }
    val name = nameInput.text
    var urlInput by remember(editorSession) { mutableStateOf(TextFieldValue(group?.url.orEmpty())) }
    val url = urlInput.text
    var aliasFilterInput by remember(editorSession) { mutableStateOf(TextFieldValue(group?.aliasFilter.orEmpty())) }
    val aliasFilter = aliasFilterInput.text
    val validAliasFilter = remember(aliasFilter) { runCatching { aliasFilter.compileSubscriptionAliasFilter() }.isSuccess }
    val context = LocalContext.current.applicationContext
    val defaultRequestHeaders = remember(context) {
        defaultSubscriptionRequestHeaders(AppSettingsPreferences(context).getOrCreateSubscriptionHwid())
    }
    val initialRequestHeaders = remember(editorSession, defaultRequestHeaders) {
        formatSubscriptionRequestHeaders(group?.requestHeaders ?: defaultRequestHeaders)
    }
    val requestHeadersState = remember(editorSession) {
        TextFieldState(initialText = initialRequestHeaders, initialSelection = TextRange.Zero)
    }
    val requestHeadersText = requestHeadersState.text.toString()
    val requestHeaders = remember(requestHeadersText) { parseSubscriptionRequestHeaders(requestHeadersText) }
    var detour by remember(editorSession) { mutableStateOf(group?.detour.orEmpty()) }
    val detourChoices = remember(
        appState.outboundGroups, appState.outbounds, appState.endpoints, appState.selectors, group?.id,
    ) {
        selectableGroupDetourOutbounds(appState, group?.id ?: 0)
    }
    val detourLabels = detourChoices.associate { it.tag to it.localizedLabel() }
    var landing by remember(editorSession) { mutableStateOf(group?.landing.orEmpty()) }
    val landingChoices = remember(
        appState.outboundGroups, appState.outbounds, appState.selectors, appState.endpoints, appState.pluginProtocols, group?.id,
    ) {
        selectableGroupLandingOutbounds(appState, group?.id)
    }
    val landingLabels = landingChoices.associate { it.tag to it.localizedLabel() }
    val initialUserAgent = group?.userAgent ?: DefaultOutboundSubscriptionUserAgent
    val initialUserAgentOption = subscriptionUserAgentOptionFor(initialUserAgent)
    val initialCustomUserAgent = initialUserAgent.takeIf {
        initialUserAgentOption == SubscriptionUserAgentOption.Custom
    }.orEmpty()
    var userAgentOption by remember(editorSession) { mutableStateOf(initialUserAgentOption) }
    var customUserAgent by remember(editorSession) { mutableStateOf(initialCustomUserAgent) }
    var customUserAgentDraft by remember(editorSession) { mutableStateOf(customUserAgent) }
    var showCustomUserAgentDialog by remember(editorSession) { mutableStateOf(false) }
    var updateIntervalInput by remember(editorSession) { mutableStateOf(TextFieldValue(group?.updateInterval.orEmpty())) }
    val updateInterval = updateIntervalInput.text
    var updateViaProxy by remember(editorSession) { mutableStateOf(group?.updateViaProxy == true) }
    var strictImport by remember(editorSession) { mutableStateOf(group?.strictImport == true) }
    var fullConfigImport by remember(editorSession) { mutableStateOf(group?.fullConfigImport == true) }
    var ageSecretKeyInput by remember(editorSession) { mutableStateOf(TextFieldValue(group?.ageSecretKey.orEmpty())) }
    val ageSecretKey = ageSecretKeyInput.text
    val validUrl = url.isBlank() || url.isValidManualSubscriptionUrl()
    val validInterval =
        parseSubscriptionSchedule(updateInterval) !is SubscriptionSchedule.Invalid
    // A blank name is only safe when the subscription URL can supply one on the
    // first successful sync. A local group has no such source, so it still needs
    // a title; a typed name always wins and is never auto-overwritten.
    val hasSubscription = url.isNotBlank()
    val savedAliasFilter = if (hasSubscription) aliasFilter.ifBlank { "" } else group?.aliasFilter.orEmpty()
    val canSave = validUrl && validInterval && (hasSubscription || name.isNotBlank()) &&
        (!hasSubscription || (validAliasFilter && requestHeaders != null))
    val userAgent = userAgentOption.resolveUserAgent(customUserAgent)
    val userAgentLabels = SubscriptionUserAgentOptions.map { option ->
        option.localizedLabel()
    }
    val selectedUserAgentIndex = SubscriptionUserAgentOptions
        .indexOf(userAgentOption)
        .coerceAtLeast(0)
    val selectedUserAgentLabel = userAgentLabels[selectedUserAgentIndex]
    val dirty = name != group?.name.orEmpty() || url != group?.url.orEmpty() ||
        savedAliasFilter != group?.aliasFilter.orEmpty() ||
        requestHeadersText != initialRequestHeaders ||
        detour != group?.detour.orEmpty() ||
        landing != group?.landing.orEmpty() ||
        updateInterval != group?.updateInterval.orEmpty() ||
        userAgent != initialUserAgentOption.resolveUserAgent(initialCustomUserAgent) ||
        ageSecretKey != group?.ageSecretKey.orEmpty() || updateViaProxy != (group?.updateViaProxy == true) ||
        strictImport != (group?.strictImport == true) ||
        fullConfigImport != (group?.fullConfigImport == true)
    SideEffect { onDirtyChanged(show && dirty) }

    val title = stringResource(if (group == null) R.string.outbound_group_add else R.string.outbound_group_edit)
    val cancel: @Composable () -> Unit = {
        AsteriskCancelButton(
            onClick = onDismissRequest,
            enabled = !busy,
        )
    }
    fun saveGroup() {
        if (!canSave || busy) return
        val trimmedUrl = url.trim()
        val storedRequestHeaders = requestHeaders?.withoutImplicitSubscriptionHeaders(
            group?.requestHeaders, defaultRequestHeaders,
        )
        val edited = (group ?: OutboundGroupState(id = 0, name = "")).copy(
            name = name.trim(),
            url = trimmedUrl,
            aliasFilter = savedAliasFilter,
            userAgent = userAgent,
            detour = detour,
            landing = landing,
            updateInterval = updateInterval.trim(),
            requestHeaders = storedRequestHeaders,
            updateViaProxy = updateViaProxy,
            ageSecretKey = ageSecretKey.trim(),
            strictImport = strictImport,
            fullConfigImport = fullConfigImport,
            fullRoutingConfig = if (fullConfigImport) group?.fullRoutingConfig.orEmpty() else "",
        )
        onSave(edited.clearingSubscriptionMetadataChangedFrom(group))
    }
    val save: @Composable () -> Unit = {
        AsteriskSaveButton(
            enabled = canSave && !busy,
            loading = busy,
            onClick = { saveGroup() },
        )
    }
    val formState = remember(editorSession) { LazyListState() }
    val inputFocus = remember(editorSession) { GroupEditorInputFocus() }
    val folded = LocalAdaptiveWindow.current.hasSeparatingFold
    var fieldToRestore by remember(inputFocus, inline, folded) {
        mutableStateOf(inputFocus.field.takeIf { show && inputFocus.imeVisible })
    }
    val form: @Composable () -> Unit = {
        val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        SideEffect { inputFocus.imeVisible = imeVisible }
        val subscriptionVisibility = updateTransition(hasSubscription, label = "subscription fields")
        LazyColumn(
            state = formState,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 720.dp),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            item(key = "name") {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text(stringResource(R.string.outbound_group_name)) },
                    placeholder = {
                        Text(stringResource(R.string.outbound_group_name_placeholder))
                    },
                    singleLine = true,
                    shape = AsteriskShapeTokens.InnerContainer,
                    modifier = Modifier.fillMaxWidth().restoreGroupEditorFocus(
                        field = "name", inputFocus = inputFocus, target = fieldToRestore,
                        onRestored = { fieldToRestore = null },
                    ),
                )
            }
            item(key = "url") {
                Column {
                    Spacer(Modifier.height(GroupEditorSectionSpacing))
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text(stringResource(R.string.outbound_group_url_optional)) },
                        supportingText = if (!validUrl) {
                            { Text(stringResource(R.string.outbound_group_url_invalid)) }
                        } else {
                            null
                        },
                        isError = !validUrl,
                        singleLine = true,
                        shape = AsteriskShapeTokens.InnerContainer,
                        modifier = Modifier.fillMaxWidth().restoreGroupEditorFocus(
                            field = "url", inputFocus = inputFocus, target = fieldToRestore,
                            onRestored = { fieldToRestore = null },
                        ),
                    )
                }
            }
            item(key = "alias-filter") {
                subscriptionVisibility.AnimatedVisibility(
                    visible = { it },
                    enter = AsteriskMotion.contentEnter(),
                    exit = AsteriskMotion.contentExit(),
                ) {
                    Column {
                        Spacer(Modifier.height(GroupEditorSectionSpacing))
                        OutlinedTextField(
                            value = aliasFilterInput,
                            onValueChange = { aliasFilterInput = it },
                            label = { Text(stringResource(R.string.subscription_alias_filter)) },
                            supportingText = if (!validAliasFilter) {
                                { Text(stringResource(R.string.subscription_alias_filter_invalid)) }
                            } else null,
                            isError = !validAliasFilter,
                            singleLine = true,
                            shape = AsteriskShapeTokens.InnerContainer,
                            modifier = Modifier.fillMaxWidth().restoreGroupEditorFocus(
                                field = "alias-filter", inputFocus = inputFocus, target = fieldToRestore,
                                onRestored = { fieldToRestore = null },
                            ),
                        )
                    }
                }
            }
            item(key = "http-warning") {
                AnimatedVisibility(
                    visible = url.startsWith("http://", ignoreCase = true),
                    enter = AsteriskMotion.contentEnter(),
                    exit = AsteriskMotion.contentExit(),
                ) {
                    Column {
                        Spacer(Modifier.height(GroupEditorSectionSpacing))
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            ),
                            shape = AsteriskShapeTokens.InnerContainer,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    stringResource(R.string.outbound_group_http_warning),
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
            item(key = "age-secret-key") {
                subscriptionVisibility.AnimatedVisibility(
                    visible = { it },
                    enter = AsteriskMotion.contentEnter(),
                    exit = AsteriskMotion.contentExit(),
                ) {
                    Column {
                        Spacer(Modifier.height(GroupEditorSectionSpacing))
                        OutlinedTextField(
                            value = ageSecretKeyInput,
                            onValueChange = { ageSecretKeyInput = it },
                            label = { Text(stringResource(R.string.outbound_group_age_secret_key)) },
                            singleLine = true,
                            shape = AsteriskShapeTokens.InnerContainer,
                            modifier = Modifier.fillMaxWidth().restoreGroupEditorFocus(
                                field = "age-secret-key", inputFocus = inputFocus, target = fieldToRestore,
                                onRestored = { fieldToRestore = null },
                            ),
                        )
                    }
                }
            }
            item(key = "subscription-request-headers") {
                subscriptionVisibility.AnimatedVisibility(
                    visible = { it },
                    enter = AsteriskMotion.contentEnter(),
                    exit = AsteriskMotion.contentExit(),
                ) {
                    Column {
                        Spacer(Modifier.height(GroupEditorSectionSpacing))
                        AsteriskNoWrapTextField(
                            state = requestHeadersState,
                            label = { Text(stringResource(R.string.subscription_request_headers)) },
                            isError = requestHeaders == null,
                            supportingText = if (requestHeaders == null) {
                                { Text(stringResource(R.string.subscription_request_headers_invalid)) }
                            } else null,
                            maxLines = 5,
                            shape = AsteriskShapeTokens.InnerContainer,
                            modifier = Modifier.fillMaxWidth().restoreGroupEditorFocus(
                                field = "subscription-request-headers", inputFocus = inputFocus, target = fieldToRestore,
                                onRestored = { fieldToRestore = null },
                            ),
                        )
                    }
                }
            }
            item(key = "subscription-user-agent") {
                subscriptionVisibility.AnimatedVisibility(
                    visible = { it },
                    enter = AsteriskMotion.contentEnter(),
                    exit = AsteriskMotion.contentExit(),
                ) {
                    SettingsDropdownRow(
                        title = stringResource(R.string.outbound_group_user_agent),
                        modifier = Modifier.padding(top = GroupEditorSectionSpacing),
                        horizontalPadding = 0.dp,
                        summary = userAgent
                            .takeUnless { it == selectedUserAgentLabel }
                            .orEmpty(),
                        icon = Icons.Rounded.Language,
                        items = userAgentLabels,
                        selectedIndex = selectedUserAgentIndex,
                        onSelectedIndexChange = { index ->
                            val nextOption = SubscriptionUserAgentOptions[index]
                            if (nextOption == SubscriptionUserAgentOption.Custom) {
                                customUserAgentDraft = customUserAgent.ifBlank { userAgent }
                                showCustomUserAgentDialog = true
                            } else {
                                userAgentOption = nextOption
                            }
                        },
                    )
                }
            }
            item(key = "detour") {
                OutboundGroupProxyDropdown(
                    title = stringResource(R.string.outbound_group_detour),
                    choices = detourLabels,
                    selected = detour,
                    onSelect = { detour = it },
                )
            }
            item(key = "landing-proxy") {
                OutboundGroupProxyDropdown(
                    title = stringResource(R.string.outbound_group_landing_proxy),
                    choices = landingLabels,
                    selected = landing,
                    onSelect = { landing = it },
                )
            }
            item(key = "full-routing-import") {
                SettingsSwitchRow(
                    title = stringResource(R.string.outbound_group_full_routing_import),
                    summary = if (fullConfigImport) {
                        val count = remember(group?.fullRoutingConfig) {
                            nativePolicyGroupTags(group?.fullRoutingConfig.orEmpty()).size
                        }
                        if (group?.fullRoutingConfig.isNullOrBlank()) {
                            stringResource(R.string.outbound_group_builtin_routing_summary)
                        } else {
                            stringResource(R.string.outbound_group_full_routing_loaded, count)
                        }
                    } else stringResource(R.string.outbound_group_full_routing_import_summary),
                    horizontalPadding = 0.dp,
                    icon = Icons.Rounded.Security,
                    checked = fullConfigImport,
                    onCheckedChange = { fullConfigImport = it },
                )
            }
            item(key = "subscription-options") {
                subscriptionVisibility.AnimatedVisibility(
                    visible = { it },
                    enter = AsteriskMotion.contentEnter(),
                    exit = AsteriskMotion.contentExit(),
                ) {
                    Column {
                        Spacer(Modifier.height(GroupEditorSectionSpacing))
                        Column(verticalArrangement = Arrangement.spacedBy(GroupEditorSectionSpacing)) {
                            SettingsSwitchRow(
                                title = stringResource(R.string.outbound_group_update_via_proxy),
                                horizontalPadding = 0.dp,
                                icon = Icons.Rounded.CloudSync,
                                checked = updateViaProxy,
                                onCheckedChange = { updateViaProxy = it },
                            )
                            SettingsSwitchRow(
                                title = stringResource(R.string.outbound_group_strict_import),
                                horizontalPadding = 0.dp,
                                summary = stringResource(
                                    R.string.outbound_group_strict_import_summary,
                                ),
                                icon = Icons.Rounded.Security,
                                checked = strictImport,
                                onCheckedChange = { strictImport = it },
                            )
                            OutlinedTextField(
                                value = updateIntervalInput,
                                onValueChange = { value ->
                                    fun Char.isIntervalDigit() = isDigit() || this == '.'
                                    val text = value.text.filter { it.isIntervalDigit() }
                                    updateIntervalInput = if (text == value.text) value else TextFieldValue(
                                        text = text,
                                        selection = TextRange(
                                            value.text.take(value.selection.start).count { it.isIntervalDigit() },
                                            value.text.take(value.selection.end).count { it.isIntervalDigit() },
                                        ),
                                    )
                                },
                                label = { Text(stringResource(R.string.outbound_group_update_interval)) },
                                isError = !validInterval,
                                supportingText = if (!validInterval) {
                                    { Text(stringResource(R.string.common_error_update_interval)) }
                                } else {
                                    null
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                shape = AsteriskShapeTokens.InnerContainer,
                                modifier = Modifier.fillMaxWidth().restoreGroupEditorFocus(
                                    field = "subscription-options", inputFocus = inputFocus, target = fieldToRestore,
                                    onRestored = { fieldToRestore = null },
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
    if (inline) {
        val sizeMotion = AsteriskMotion.fastSpatial<IntSize>()
        val fadeMotion = AsteriskMotion.fastEffects<Float>()
        AnimatedVisibility(
            visible = show,
            enter = expandHorizontally(sizeMotion, expandFrom = Alignment.End) + AsteriskMotion.fadeEnter(fadeMotion),
            exit = shrinkHorizontally(sizeMotion, shrinkTowards = Alignment.End) + AsteriskMotion.fadeExit(fadeMotion),
            label = "outboundGroupEditorPane",
        ) {
            Surface(
                modifier = modifier.fillMaxHeight(),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = AsteriskShapeTokens.Sheet,
            ) {
                Column {
                    AsteriskSheetHeader(title, cancel, save, compact = true)
                    Box(Modifier.weight(1f)) { form() }
                }
            }
        }
    } else {
        AsteriskModalBottomSheet(
            show = show,
            title = title,
            dismissEnabled = !busy,
            onDismissRequest = onDismissRequest,
            startAction = cancel,
            endAction = save,
        ) { form() }
    }
    CustomSubscriptionUserAgentDialog(
        show = show && showCustomUserAgentDialog,
        value = customUserAgentDraft,
        onValueChange = { customUserAgentDraft = it },
        onDismissRequest = { showCustomUserAgentDialog = false },
        onSave = {
            customUserAgent = customUserAgentDraft.trim()
                .ifBlank { DefaultOutboundSubscriptionUserAgent }
            userAgentOption = SubscriptionUserAgentOption.Custom
            showCustomUserAgentDialog = false
        },
    )
}

@Composable
private fun SubscriptionUserAgentOption.localizedLabel(): String =
    stringResource(
        when (this) {
            SubscriptionUserAgentOption.SingBox -> R.string.outbound_group_user_agent_sing_box
            SubscriptionUserAgentOption.V2rayNg -> R.string.outbound_group_user_agent_v2rayng
            SubscriptionUserAgentOption.ClashMeta -> R.string.outbound_group_user_agent_clash_meta
            SubscriptionUserAgentOption.Custom -> R.string.outbound_group_user_agent_custom
        },
    )

private class GroupEditorInputFocus {
    var field: String? = null
    var requester: FocusRequester? = null
    var imeVisible: Boolean = false
}

@Composable
private fun OutboundGroupProxyDropdown(
    title: String,
    choices: Map<String, String>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val values = listOf("") + choices.keys + listOfNotNull(selected.takeIf { it.isNotBlank() && it !in choices })
    val notSpecified = stringResource(R.string.common_not_specified)
    val unavailable = stringResource(R.string.common_unavailable)
    Column {
        Spacer(Modifier.height(GroupEditorSectionSpacing))
        SettingsDropdownRow(
            title = title,
            horizontalPadding = 0.dp,
            icon = Icons.AutoMirrored.Rounded.AltRoute,
            items = values.map { if (it.isBlank()) notSpecified else choices[it] ?: unavailable },
            selectedIndex = values.indexOf(selected).coerceAtLeast(0),
            onSelectedIndexChange = { index -> onSelect(values[index]) },
        )
    }
}

@Composable
private fun Modifier.restoreGroupEditorFocus(
    field: String,
    inputFocus: GroupEditorInputFocus,
    target: String?,
    onRestored: () -> Unit,
): Modifier {
    val requester = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(target) {
        if (target != field) return@LaunchedEffect
        snapshotFlow { window.isWindowFocused }.first { it }
        withFrameNanos {}
        if (requester.requestFocus()) {
            keyboard?.show()
            onRestored()
        }
    }
    return focusRequester(requester).onFocusChanged { focus ->
        if (focus.isFocused) {
            inputFocus.field = field
            inputFocus.requester = requester
        } else if (inputFocus.requester === requester) {
            inputFocus.field = null
            inputFocus.requester = null
        }
    }
}

@Composable
private fun CustomSubscriptionUserAgentDialog(
    show: Boolean,
    value: String,
    onValueChange: (String) -> Unit,
    onDismissRequest: () -> Unit,
    onSave: () -> Unit,
) {
    if (!show) return
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(R.string.outbound_group_custom_user_agent)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(stringResource(R.string.outbound_group_custom_user_agent)) },
                singleLine = true,
                shape = AsteriskShapeTokens.InnerContainer,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        dismissButton = {
            AsteriskCancelButton(
                onClick = onDismissRequest,
            )
        },
        confirmButton = {
            AsteriskSaveButton(
                onClick = onSave,
            )
        },
    )
}

private fun OutboundGroupState.clearingSubscriptionMetadataChangedFrom(
    previous: OutboundGroupState?,
): OutboundGroupState {
    if (previous == null) return this
    if (url != previous.url) {
        return copy(
            lastUpdateAttemptAtMillis = 0L,
            lastUpdatedAtMillis = 0L,
            lastUpdateStatus = OutboundGroupUpdateStatus.NEVER,
            lastUpdateImportedCount = 0,
            lastUpdateSkippedCount = 0,
            lastUpdateDuplicateCount = 0,
            consecutiveUpdateFailures = 0,
            lastUpdateErrorSummary = "",
            subscriptionEtag = "",
            subscriptionLastModified = "",
            subscriptionInfo = SubscriptionInfo(),
        )
    }
    if (
        fullConfigImport != previous.fullConfigImport ||
        aliasFilter != previous.aliasFilter ||
        userAgent != previous.userAgent ||
        requestHeaders != previous.requestHeaders ||
        updateViaProxy != previous.updateViaProxy ||
        ageSecretKey != previous.ageSecretKey
    ) {
        return copy(
            subscriptionEtag = "",
            subscriptionLastModified = "",
        )
    }
    return this
}

private val GroupEditorSectionSpacing = 12.dp

/** Metered traffic stays on the card; expiry and update details live in the info popup. */
@Composable
private fun OutboundGroupSubscriptionInfo(
    info: SubscriptionInfo,
    modifier: Modifier = Modifier,
) {
    if (!info.hasMeteredQuota) return
    Column(
        modifier = modifier.fillMaxWidth().padding(top = 12.dp, end = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LinearProgressIndicator(
            progress = { info.usageProgress },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.primaryContainer,
        )
        Text(
            text = stringResource(
                R.string.outbound_group_subscription_traffic,
                info.usedBytes.toReadableBytes(maxUnit = utils.ReadableByteUnit.GiB),
                info.totalBytes.toReadableBytes(maxUnit = utils.ReadableByteUnit.GiB),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Levels of the group card's ⋮ menu; the share level is entered from the main one. */
private enum class OutboundGroupCardMenuLevel {
    MAIN,
    SHARE,
}

/** What the group-level QR dialog encodes: a subscription URL and the group it belongs to. */
private data class OutboundShareQrState(
    val title: String,
    val url: String,
)

/** Writes a group's share links into the `text/plain` document the user picked. */
private suspend fun Context.writeOutboundShareDocument(uri: Uri, content: String) {
    withContext(Dispatchers.IO) {
        val stream = contentResolver.openOutputStream(uri)
            ?: error("Unable to open the outbound share document")
        stream.bufferedWriter(Charsets.UTF_8).use { writer -> writer.write(content) }
    }
}
