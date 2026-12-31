// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.dns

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
import app.SingBoxDnsRuleState
import app.collectAppState
import app.managedInboundTags
import app.managedRuleSetChoices
import app.navigation.Route
import app.nextAvailableDnsRuleId
import app.selectablePreferredByDnsServers
import engine.singbox.config.sanitized
import features.resources.runtime.singBoxRuleSetFiles
import features.singbox.rememberChildRuleEditor
import features.singbox.rememberRuleCommit
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import app.R
import ui.components.EditorPagePane
import ui.components.managedInboundChoices
import ui.layout.EditorListItem

private val DnsRuleSaver = Saver<SingBoxDnsRuleState, String>(
    save = { Json.encodeToString(SingBoxDnsRuleState.serializer(), it) },
    restore = { Json.decodeFromString(SingBoxDnsRuleState.serializer(), it) },
)

@Composable
internal fun DnsRuleEditorPage(
    padding: PaddingValues,
    ruleId: Int,
    initialDraft: SingBoxDnsRuleState?,
    resultKey: String,
    nested: Boolean,
    topLevelRuleId: Int,
) {
    val appState by LocalAppStateStore.current.collectAppState()
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val tipNotifier = LocalAppServices.current.tipNotifier
    val scope = rememberCoroutineScope()
    val isWideScreen = LocalIsWideScreen.current
    val focusManager = LocalFocusManager.current
    var activeRuleId by rememberSaveable(ruleId) { mutableIntStateOf(ruleId) }
    val stored = appState.dnsRules.firstOrNull { rule -> rule.id == activeRuleId }
    val serverChoices = appState.dnsServers.map { server ->
        server.tag to server.remarks.ifBlank { dnsServerTypeLabel(server.type) }
    } + if (appState.enableFakeIp) listOf(features.dns.ManagedFakeIpDnsTag to "FakeIP") else emptyList()
    val serverTags = serverChoices.map { choice -> choice.first }
    val initial = initialDraft ?: stored ?: SingBoxDnsRuleState(
        id = appState.nextAvailableDnsRuleId(),
        server = appState.dnsFinal
            .takeIf(serverTags::contains)
            ?: serverTags.firstOrNull().orEmpty(),
    )
    var editorRule by rememberSaveable(activeRuleId, initialDraft, resultKey, stateSaver = DnsRuleSaver) {
        mutableStateOf(initial)
    }
    var returningResult by remember(activeRuleId, resultKey) { mutableStateOf(false) }
    val saveFailedMessage = stringResource(R.string.dns_rule_save_failed)
    val ruleSetChoices = remember(appState.customResourceFiles) {
        appState.managedRuleSetChoices(
            context.singBoxRuleSetFiles(appState.customResourceFiles).map { file -> file.name },
        ).map { choice -> choice.tag to choice.remarks }
    }
    val inboundChoices = managedInboundChoices(managedInboundTags(appState))
    val preferredByChoices = selectablePreferredByDnsServers(appState).map { choice ->
        choice.tag to choice.remarks.ifBlank {
            appState.dnsServers
                .firstOrNull { server -> server.tag == choice.tag }
                ?.let { server -> dnsServerTypeLabel(server.type) }
                .orEmpty()
        }
    }
    val evaluationOwnerId = if (nested) topLevelRuleId else activeRuleId
    val editorIndex = if (evaluationOwnerId == 0) {
        null
    } else {
        appState.dnsRules.indexOfFirst { rule -> rule.id == evaluationOwnerId }
            .takeIf { index -> index >= 0 }
    }
    val matchResponseChoices = selectableDnsMatchResponseValues(
        rules = appState.dnsRules,
        currentIndex = editorIndex,
    ).mapIndexed { index, choice ->
        choice to choice.remarks.ifBlank {
            stringResource(R.string.dns_rule_evaluation_fallback, index + 1)
        }
    }

    LaunchedEffect(activeRuleId, stored, nested) {
        if (!nested && activeRuleId != 0 && stored == null) {
            tipNotifier.show(saveFailedMessage)
            navigator.pop()
        }
    }

    val editChild = rememberChildRuleEditor<SingBoxDnsRuleState>(
        onSaved = { editorRule = editorRule.withSavedLogicalRule(it) },
    ) { child, key ->
        Route.DnsRuleEdit(initialDraft = child, resultKey = key, nested = true, topLevelRuleId = evaluationOwnerId)
    }
    val commit = rememberRuleCommit(appState, "save_dns_rule", saveFailedMessage, onSuccess = navigator::pop)
    val saving = returningResult || commit.pendingRuleId != null

    fun save(saved: SingBoxDnsRuleState) {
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
        commit.submit(activeRuleId, appState.withSavedDnsRule(rule = saved, isNew = activeRuleId == 0))
    }

    val unnamedRule = stringResource(R.string.settings_dns_edit_rule)
    DnsRuleEditorScaffold(
        outerPadding = padding,
        isWideScreen = isWideScreen,
        editor = DnsRuleEditorState(
            index = editorIndex,
            rule = editorRule,
        ),
        serverChoices = serverChoices,
        inboundChoices = inboundChoices,
        preferredByChoices = preferredByChoices,
        matchResponseChoices = matchResponseChoices,
        ruleSetChoices = ruleSetChoices,
        saving = saving,
        onEditorChange = { editorRule = it },
        onDismissRequest = navigator::pop,
        onSave = ::save,
        onEditChild = editChild,
        nested = nested,
        editorPane = if (nested) null else EditorPagePane(
            title = stringResource(R.string.settings_dns_management),
            entries = appState.dnsRules.mapIndexed { index, rule ->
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
