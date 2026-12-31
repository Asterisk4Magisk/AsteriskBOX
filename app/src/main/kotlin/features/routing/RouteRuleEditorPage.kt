// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.routing

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalIsWideScreen
import app.LocalNavigator
import app.SingBoxRouteRuleState
import app.collectAppState
import app.managedInboundTags
import app.managedRuleSetChoices
import app.nextAvailableRouteRuleId
import app.navigation.Route
import engine.singbox.config.APP_GLOBAL_SELECTOR
import engine.singbox.config.withoutInactiveFields
import features.resources.runtime.singBoxRuleSetFiles
import features.singbox.rememberChildRuleEditor
import features.singbox.rememberRuleCommit
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import app.R
import ui.components.EditorPagePane
import ui.components.managedInboundChoices
import ui.layout.EditorListItem

private val RouteRuleSaver = Saver<SingBoxRouteRuleState, String>(
    save = { Json.encodeToString(SingBoxRouteRuleState.serializer(), it) },
    restore = { Json.decodeFromString(SingBoxRouteRuleState.serializer(), it) },
)

@Composable
internal fun RouteRuleEditorPage(
    padding: PaddingValues,
    ruleId: Int,
    initialDraft: SingBoxRouteRuleState?,
    resultKey: String,
    nested: Boolean,
) {
    val appState by LocalAppStateStore.current.collectAppState()
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val tipNotifier = LocalAppServices.current.tipNotifier
    val scope = rememberCoroutineScope()
    val isWideScreen = LocalIsWideScreen.current
    val focusManager = LocalFocusManager.current
    var activeRuleId by rememberSaveable(ruleId) { mutableIntStateOf(ruleId) }
    val stored = appState.routeRules.firstOrNull { rule -> rule.id == activeRuleId }
    val initial = (initialDraft ?: stored ?: SingBoxRouteRuleState(
        id = appState.nextAvailableRouteRuleId(),
        outbound = APP_GLOBAL_SELECTOR,
    )).withoutInactiveFields()
    var editorRule by rememberSaveable(activeRuleId, initialDraft, resultKey, stateSaver = RouteRuleSaver) {
        mutableStateOf(initial)
    }
    var returningResult by remember(activeRuleId, resultKey) { mutableStateOf(false) }
    val saveFailedMessage = stringResource(R.string.routing_save_failed)
    val outboundChoices = managedOutboundChoices(appState)
    val inboundChoices = managedInboundChoices(managedInboundTags(appState))
    val ruleSetChoices = remember(appState.customResourceFiles) {
        appState.managedRuleSetChoices(
            context.singBoxRuleSetFiles(appState.customResourceFiles).map { file -> file.name },
        ).map { choice -> choice.tag to choice.remarks }
    }

    LaunchedEffect(activeRuleId, stored, nested) {
        if (!nested && activeRuleId != 0 && stored == null) {
            tipNotifier.show(saveFailedMessage)
            navigator.pop()
        }
    }

    val editChild = rememberChildRuleEditor<SingBoxRouteRuleState>(
        onSaved = { editorRule = editorRule.withSavedLogicalRule(it) },
    ) { child, key ->
        Route.RouteRuleEdit(initialDraft = child, resultKey = key, nested = true)
    }
    val commit = rememberRuleCommit(appState, "save_route_rule", saveFailedMessage, onSuccess = navigator::pop)
    val saving = returningResult || commit.pendingRuleId != null

    fun save(saved: SingBoxRouteRuleState) {
        if (saving) return
        if (nested) {
            if (resultKey.isNotBlank()) {
                returningResult = true
                navigator.setResult(resultKey, saved.sanitized())
            }
            return
        }
        if (activeRuleId != 0 && stored == null) {
            scope.launch { tipNotifier.show(saveFailedMessage) }
            return
        }
        commit.submit(activeRuleId, appState.withSavedRouteRule(rule = saved, isNew = activeRuleId == 0))
    }

    val unnamedRule = stringResource(R.string.routing_edit_rule)
    RouteRuleEditorScaffold(
        outerPadding = padding,
        isWideScreen = isWideScreen,
        current = editorRule,
        onEditorChange = { editorRule = it },
        outboundChoices = outboundChoices,
        inboundChoices = inboundChoices,
        ruleSetChoices = ruleSetChoices,
        saving = saving,
        onDismiss = navigator::pop,
        onSave = ::save,
        onEditChild = editChild,
        nested = nested,
        editorPane = if (nested) null else EditorPagePane(
            title = stringResource(R.string.settings_routing_management),
            entries = appState.routeRules.mapIndexed { index, rule ->
                EditorListItem(rule.id, rule.remarks.ifBlank { "$unnamedRule ${index + 1}" })
            },
            selectedId = activeRuleId,
            selectionEnabled = editorRule == initial,
            onSelect = { selectedId ->
                if (selectedId != activeRuleId) {
                    focusManager.clearFocus(force = true)
                    activeRuleId = selectedId
                }
            },
        ),
    )
}
