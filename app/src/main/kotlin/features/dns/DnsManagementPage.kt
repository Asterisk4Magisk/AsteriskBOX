// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.dns

import engine.singbox.config.DnsConfigurationServerTypes

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import ui.components.AsteriskScaffold
import androidx.compose.material3.Text
import ui.components.AsteriskTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.AppState
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalIsWideScreen
import app.LocalNavigator
import app.LocalUpdateAppState
import app.SingBoxDnsRuleState
import app.SingBoxDnsRuleTypeLogical
import app.collectAppState
import app.managedInboundTags
import app.managedReferenceRemarks
import app.managedRuleSetChoices
import app.selectableDetourOutbounds
import app.selectableDnsEndpoints
import app.selectablePreferredByDnsServers
import app.withPrunedDnsEvaluationReferences
import features.resources.runtime.singBoxRuleSetFiles
import features.settings.SettingsActionRow
import features.settings.SettingsSectionCard
import features.settings.toDnsSettingsDraft
import features.singbox.tryCommitRuleConfiguration
import kotlinx.coroutines.launch
import app.R
import ui.components.AsteriskInfoChip
import ui.components.WarningConfirmDialog
import ui.components.RuleManagementCard
import ui.components.RuleManagementGrid
import ui.components.reorderByIds
import ui.components.managedInboundChoices
import ui.layout.pageContentPaddingWithCutout
import ui.layout.pageListPadding
import ui.theme.AsteriskMotion
import ui.icons.AsteriskIcons as Icons

@Composable
internal fun DnsManagementPage(
    padding: PaddingValues,
    initiallyOpenDnsSettings: Boolean = false,
) {
    val appState by LocalAppStateStore.current.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val tipNotifier = LocalAppServices.current.tipNotifier
    val scope = rememberCoroutineScope()
    val isWideScreen = LocalIsWideScreen.current
    var showDnsSettings by remember { mutableStateOf(initiallyOpenDnsSettings) }
    var dnsSettingsDraft by remember { mutableStateOf(appState.toDnsSettingsDraft()) }
    var pendingDelete by remember { mutableStateOf<SingBoxDnsRuleState?>(null) }
    var pendingEnableRuleId by remember { mutableStateOf<Int?>(null) }
    var savingDnsSettings by remember { mutableStateOf(false) }
    val enableFailedMessage = stringResource(R.string.dns_rule_enable_failed)
    val validationFailedMessage = stringResource(R.string.settings_sing_box_validation_failed)
    val serverChoices = appState.dnsServers.map { server ->
        server.tag to server.remarks.ifBlank { dnsServerTypeLabel(server.type) }
    } + if (appState.enableFakeIp) listOf(features.dns.ManagedFakeIpDnsTag to "FakeIP") else emptyList()
    val ruleSetChoices = remember(appState.customResourceFiles) {
        appState.managedRuleSetChoices(
            context.singBoxRuleSetFiles(appState.customResourceFiles).map { file -> file.name },
        ).map { choice -> choice.tag to choice.remarks }
    }
    val inboundChoices = managedInboundChoices(managedInboundTags(appState))
    val preferredByChoices = selectablePreferredByDnsServers(appState)
        .map { choice ->
            choice.tag to choice.remarks.ifBlank {
                appState.dnsServers
                    .firstOrNull { server -> server.tag == choice.tag }
                    ?.let { server -> dnsServerTypeLabel(server.type) }
                    .orEmpty()
            }
        }
    val matchResponseChoices = selectableDnsMatchResponseValues(
        rules = appState.dnsRules,
        currentIndex = null,
    ).mapIndexed { index, choice ->
        choice to choice.remarks.ifBlank {
            stringResource(R.string.dns_rule_evaluation_fallback, index + 1)
        }
    }
    val unavailableLabel = stringResource(R.string.common_unavailable)
    val visibleReferenceLabels = buildMap {
        putAll(appState.managedReferenceRemarks())
        putAll(serverChoices)
        putAll(ruleSetChoices)
        putAll(inboundChoices)
        putAll(preferredByChoices)
        matchResponseChoices.forEach { [choice, label] ->
            put(choice.value, label)
        }
    }

    fun validateAndCommitEnable(
        ruleId: Int,
        baseState: AppState,
        candidateState: AppState,
    ) {
        if (pendingEnableRuleId != null) return
        pendingEnableRuleId = ruleId
        scope.launch {
            try {
                val committed = tryCommitRuleConfiguration(
                    context, baseState, candidateState, updateAppState,
                    operation = "enable_dns_rule",
                ) {
                    val tags = candidateState.dnsServers.filter { it.type in DnsConfigurationServerTypes }
                        .mapTo(mutableSetOf()) { it.tag }
                    require(candidateState.dnsRules.first { it.id == ruleId }.hasValidDnsConfigurationMatchers(tags)) {
                        "Invalid DNS configuration matcher reference"
                    }
                }
                if (!committed) tipNotifier.show(enableFailedMessage)
            } finally {
                if (pendingEnableRuleId == ruleId) pendingEnableRuleId = null
            }
        }
    }

    AsteriskScaffold(
        topBar = {
            AsteriskTopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.settings_dns_management))
                        val countMotion = AsteriskMotion.fastEffects<Float>()
                        AnimatedContent(
                            targetState = appState.dnsRules.size,
                            transitionSpec = AsteriskMotion.fadeThrough(countMotion),
                            label = "dns-rule-count",
                        ) { count ->
                            Text(
                                text = pluralStringResource(R.plurals.dns_rule_count, count, count),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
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
                    IconButton(onClick = { navigator.push(app.navigation.Route.DnsRuleEdit()) }) {
                        Icon(Icons.Rounded.Add, stringResource(R.string.settings_dns_add_rule))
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
        DnsRuleGrid(
            rules = appState.dnsRules,
            referenceLabels = visibleReferenceLabels,
            unavailableLabel = unavailableLabel,
            contentPadding = pageListPadding(contentPadding, bottomExtra = 24.dp),
            pendingEnableRuleId = pendingEnableRuleId,
            onOpenDnsSettings = {
                dnsSettingsDraft = appState.toDnsSettingsDraft()
                showDnsSettings = true
            },
            onReorder = { orderedIds ->
                updateAppState { state ->
                    state.copy(dnsRules = state.dnsRules.reorderByIds(orderedIds, SingBoxDnsRuleState::id))
                        .withPrunedDnsEvaluationReferences()
                }
            },
            onEnabledChange = { rule, enabled ->
                if (enabled) {
                    val baseState = appState
                    validateAndCommitEnable(
                        ruleId = rule.id,
                        baseState = baseState,
                        candidateState = baseState
                            .withDnsRuleEnabled(rule.id, enabled = true)
                            .withPrunedDnsEvaluationReferences(),
                    )
                } else {
                    updateAppState { state ->
                        state.withDnsRuleEnabled(rule.id, enabled = false)
                            .withPrunedDnsEvaluationReferences()
                    }
                }
            },
            onEdit = { rule ->
                navigator.push(app.navigation.Route.DnsRuleEdit(rule.id))
            },
            onDelete = { pendingDelete = it },
        )

        DnsSettingsBottomSheet(
            show = showDnsSettings,
            saving = savingDnsSettings,
            draft = dnsSettingsDraft,
            outboundProxyChoices = selectableDetourOutbounds(
                state = appState,
                excludedTag = "",
                includeGlobalSelector = true,
            ),
            endpointChoicesByServerType = mapOf(
                "tailscale" to selectableDnsEndpoints(appState, "tailscale"),
                "openconnect" to selectableDnsEndpoints(appState, "openconnect"),
                "openvpn" to selectableDnsEndpoints(appState, "openvpn"),
            ),
            onDraftChange = { dnsSettingsDraft = it },
            onDismissRequest = { showDnsSettings = false },
            onSave = { savedDraft ->
                if (!savingDnsSettings) {
                    val baseState = appState
                    val candidateState = baseState.withDnsSettings(savedDraft)
                    savingDnsSettings = true
                    scope.launch {
                        try {
                            val committed = tryCommitRuleConfiguration(
                                context, baseState, candidateState, updateAppState,
                                operation = "save_dns_settings",
                            )
                            if (committed) {
                                showDnsSettings = false
                            } else {
                                tipNotifier.show(validationFailedMessage)
                            }
                        } finally {
                            savingDnsSettings = false
                        }
                    }
                }
            },
        )
    }

    WarningConfirmDialog(
        show = pendingDelete != null,
        title = stringResource(R.string.dns_rule_delete_title),
        summary = stringResource(
            R.string.dns_rule_delete_message,
            pendingDelete?.let { rule ->
                rule.remarks.ifBlank { dnsRuleActionLabel(rule.action) }
            }.orEmpty(),
        ),
        dismissText = stringResource(R.string.common_cancel),
        confirmText = stringResource(R.string.common_delete),
        onDismissRequest = { pendingDelete = null },
        onConfirm = {
            val ruleId = pendingDelete?.id
            if (ruleId != null) {
                updateAppState { state ->
                    state.copy(dnsRules = state.dnsRules.filterNot { rule -> rule.id == ruleId })
                        .withPrunedDnsEvaluationReferences()
                }
            }
            pendingDelete = null
        },
    )
}

@Composable
private fun DnsRuleGrid(
    rules: List<SingBoxDnsRuleState>,
    referenceLabels: Map<String, String>,
    unavailableLabel: String,
    contentPadding: PaddingValues,
    pendingEnableRuleId: Int?,
    onOpenDnsSettings: () -> Unit,
    onReorder: (List<Int>) -> Unit,
    onEnabledChange: (SingBoxDnsRuleState, Boolean) -> Unit,
    onEdit: (SingBoxDnsRuleState) -> Unit,
    onDelete: (SingBoxDnsRuleState) -> Unit,
) {
    RuleManagementGrid(
        rules = rules,
        ruleId = SingBoxDnsRuleState::id,
        contentPadding = contentPadding,
        onReorder = onReorder,
        settings = {
            SettingsSectionCard(bottomPadding = 0.dp) {
                SettingsActionRow(
                    title = stringResource(R.string.settings_dns),
                    summary = stringResource(R.string.dns_settings_entry_summary),
                    icon = Icons.Rounded.Tune,
                    onClick = onOpenDnsSettings,
                )
            }
        },
        emptyState = { DnsRuleEmptyState() },
    ) { rule, isDragging, dragHandle ->
        DnsRuleCard(
            rule = rule,
            displayedEnabled = rule.enabled || pendingEnableRuleId == rule.id,
            enablePending = pendingEnableRuleId == rule.id,
            referenceLabels = referenceLabels,
            unavailableLabel = unavailableLabel,
            isDragging = isDragging,
            onEnabledChange = { enabled -> onEnabledChange(rule, enabled) },
            onEdit = { onEdit(rule) },
            onDelete = { onDelete(rule) },
            modifier = dragHandle,
        )
    }
}

@Composable
private fun DnsRuleEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 240.dp)
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Policy,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = stringResource(R.string.dns_rules_empty),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            text = stringResource(R.string.dns_rules_empty_summary),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun DnsRuleCard(
    rule: SingBoxDnsRuleState,
    displayedEnabled: Boolean,
    enablePending: Boolean,
    referenceLabels: Map<String, String>,
    unavailableLabel: String,
    isDragging: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val presentation = rule
        .withVisibleManagedReferences(
            labels = referenceLabels,
            unavailableLabel = unavailableLabel,
        )
        .toDnsRuleCardPresentation()
    val actionLabel = dnsRuleActionLabel(presentation.action)
    val actionSummary = presentation.target?.let { target ->
        stringResource(R.string.settings_dns_summary_pair, actionLabel, target)
    } ?: actionLabel
    RuleManagementCard(
        title = rule.remarks.ifBlank { stringResource(R.string.routing_unnamed_rule) },
        summary = actionSummary,
        displayedEnabled = displayedEnabled,
        enablePending = enablePending,
        isDragging = isDragging,
        onEnabledChange = onEnabledChange,
        onEdit = onEdit,
        onDelete = onDelete,
        modifier = modifier,
    ) {
        if (presentation.type == SingBoxDnsRuleTypeLogical) {
            AsteriskInfoChip(
                text = dnsRuleMatchSummary(rule),
                emphasized = rule.invert,
            )
        } else {
            presentation.matchRules.forEach { matchRule ->
                AsteriskInfoChip(
                    text = dnsRuleSummary(matchRule),
                    emphasized = rule.invert,
                )
            }
        }
    }
}
