// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.routing

import androidx.compose.runtime.mutableStateMapOf
import features.dns.DnsConfigurationMatchEditor
import engine.singbox.config.DnsConfigurationMatchFields
import engine.singbox.config.mapDnsConfigurationTags
import engine.singbox.config.DnsConfigurationServerTypes
import features.dns.dnsServerTypeLabel
import features.dns.hasValidDnsConfigurationMatchers

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import ui.components.SectionedLazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import ui.components.AsteriskScaffold
import androidx.compose.material3.Text
import ui.components.AsteriskTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import app.SingBoxRouteResolveOptions
import app.SingBoxRouteRuleActionReject
import app.SingBoxRouteRuleActionResolve
import app.SingBoxRouteRuleActionRoute
import app.SingBoxRouteRuleLogicalModeAnd
import app.SingBoxRouteRuleLogicalModeOr
import app.SingBoxRouteRuleState
import app.SingBoxRouteRuleTypeDefault
import app.SingBoxRouteRuleTypeLogical
import app.collectAppState
import app.managedInboundTags
import app.managedRuleSetChoices
import app.selectablePreferredByRouteEndpoints
import engine.singbox.singBoxRuleMatcherValueError
import app.selectableManagedOutbounds
import engine.network.isCidrAddress
import engine.singbox.config.APP_GLOBAL_SELECTOR
import engine.singbox.config.withoutInactiveFields
import features.proxy.app.AppPackagePickerAction
import features.resources.runtime.singBoxRuleSetFiles
import features.settings.SettingsDropdownRow
import features.singbox.tryCommitRuleConfiguration
import kotlinx.coroutines.launch
import app.R
import ui.components.AsteriskInfoChip
import ui.components.EditorPagePane
import ui.components.EditorPageScaffold
import ui.components.ReferenceSelectionCard
import ui.components.RuleEditorChipGroupCard
import ui.components.RuleEditorChoice
import ui.components.RuleEditorChoiceCard
import ui.components.RuleEditorSectionTitle
import ui.components.RuleEditorSwitchCard
import ui.components.RuleEditorTextField
import ui.components.StringListEditor
import ui.components.WarningConfirmDialog
import ui.components.localizedLabel
import ui.components.RuleManagementCard
import ui.components.RuleManagementGrid
import ui.components.reorderByIds
import ui.components.managedInboundChoices
import ui.components.singBoxOptionLabel
import ui.components.singBoxProtocolChoices
import ui.components.singBoxProtocolLabel
import ui.layout.pageContentPaddingWithCutout
import ui.layout.pageListPadding
import ui.theme.AsteriskMotion
import ui.icons.AsteriskIcons as Icons

@Composable
internal fun RoutingManagementPage(
    padding: PaddingValues,
) {
    val appState by LocalAppStateStore.current.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val tipNotifier = LocalAppServices.current.tipNotifier
    val scope = rememberCoroutineScope()
    val isWideScreen = LocalIsWideScreen.current
    var editingRouteSettings by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SingBoxRouteRuleState?>(null) }
    var pendingEnableRuleId by remember { mutableStateOf<Int?>(null) }
    var savingRouteSettings by remember { mutableStateOf(false) }
    val settingsSaveFailedMessage = stringResource(R.string.routing_settings_save_failed)
    val enableFailedMessage = stringResource(R.string.routing_rule_enable_failed)
    val outboundChoices = managedOutboundChoices(appState)
    val outboundLabels = outboundChoices.associate { choice -> choice.value to choice.label }
    val unavailableLabel = stringResource(R.string.common_unavailable)
    val globalLabel = stringResource(R.string.routing_global)
    val inboundChoices = managedInboundChoices(managedInboundTags(appState))
    val ruleSetChoices = remember(appState.customResourceFiles) {
        appState.managedRuleSetChoices(
            context.singBoxRuleSetFiles(appState.customResourceFiles).map { file -> file.name },
        ).map { choice -> choice.tag to choice.remarks }
    }
    val ruleReferenceLabels = buildMap {
        putAll(outboundLabels)
        putAll(inboundChoices)
        putAll(ruleSetChoices)
        appState.dnsServers.forEach { server ->
            put(server.tag, server.remarks.ifBlank { dnsServerTypeLabel(server.type) })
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
                    operation = "enable_route_rule",
                ) {
                    val tags = candidateState.dnsServers.filter { it.type in DnsConfigurationServerTypes }
                        .mapTo(mutableSetOf()) { it.tag }
                    val rule = candidateState.routeRules.first { it.id == ruleId }
                    require(rule.hasValidDnsConfigurationMatchers(tags)) {
                        "Invalid DNS configuration matcher reference"
                    }
                    require(rule.hasValidResolveOptions(candidateState)) { "Invalid route resolve options" }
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
                        Text(stringResource(R.string.routing_title))
                        val countMotion = AsteriskMotion.fastEffects<Float>()
                        AnimatedContent(
                            targetState = appState.routeRules.size,
                            transitionSpec = AsteriskMotion.fadeThrough(countMotion),
                            label = "routing-rule-count",
                        ) { count ->
                            Text(
                                text = pluralStringResource(R.plurals.routing_rule_count, count, count),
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
                    IconButton(
                        onClick = { navigator.push(app.navigation.Route.RouteRuleEdit()) },
                    ) {
                        Icon(Icons.Rounded.Add, stringResource(R.string.routing_add_rule))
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
        RoutingRuleGrid(
            rules = appState.routeRules,
            pendingEnableRuleId = pendingEnableRuleId,
            contentPadding = pageListPadding(contentPadding, bottomExtra = 24.dp),
            finalOutbound = appState.routeFinal.ifBlank { APP_GLOBAL_SELECTOR },
            outboundChoices = outboundChoices,
            referenceLabels = ruleReferenceLabels,
            unavailableLabel = unavailableLabel,
            globalLabel = globalLabel,
            onOpenRouteSettings = { editingRouteSettings = true },
            onFinalOutboundChange = { outbound ->
                updateAppState { state -> state.copy(routeFinal = outbound) }
            },
            onReorder = { orderedIds ->
                updateAppState { state ->
                    state.copy(routeRules = state.routeRules.reorderByIds(orderedIds, SingBoxRouteRuleState::id))
                }
            },
            onEnabledChange = { rule, enabled ->
                if (enabled) {
                    val baseState = appState
                    validateAndCommitEnable(
                        ruleId = rule.id,
                        baseState = baseState,
                        candidateState = baseState.withRouteRuleEnabled(rule.id, enabled = true),
                    )
                } else {
                    updateAppState { state ->
                        state.withRouteRuleEnabled(rule.id, enabled = false)
                    }
                }
            },
            onEdit = { rule ->
                navigator.push(app.navigation.Route.RouteRuleEdit(ruleId = rule.id))
            },
            onDelete = { pendingDelete = it },
        )

        RoutingSettingsSheet(
            show = editingRouteSettings,
            initialDraft = appState.toRoutingSettingsDraft(),
            saving = savingRouteSettings,
            onDismiss = { editingRouteSettings = false },
            onSave = { saved ->
                if (!savingRouteSettings) {
                    val baseState = appState
                    val candidateState = baseState.withRoutingSettings(saved)
                    savingRouteSettings = true
                    scope.launch {
                        try {
                            val committed = tryCommitRuleConfiguration(
                                context, baseState, candidateState, updateAppState,
                                operation = "save_route_settings",
                            )
                            if (committed) {
                                editingRouteSettings = false
                            } else {
                                tipNotifier.show(settingsSaveFailedMessage)
                            }
                        } finally {
                            savingRouteSettings = false
                        }
                    }
                }
            },
        )
    }

    WarningConfirmDialog(
        show = pendingDelete != null,
        title = stringResource(R.string.routing_delete_title),
        summary = stringResource(
            R.string.routing_delete_message,
            pendingDelete?.remarks?.takeIf(String::isNotBlank)
                ?: stringResource(R.string.routing_unnamed_rule),
        ),
        dismissText = stringResource(R.string.common_cancel),
        confirmText = stringResource(R.string.common_delete),
        onDismissRequest = { pendingDelete = null },
        onConfirm = {
            val ruleId = pendingDelete?.id
            if (ruleId != null) {
                updateAppState { state ->
                    state.copy(routeRules = state.routeRules.filterNot { rule -> rule.id == ruleId })
                }
            }
            pendingDelete = null
        },
    )
}

@Composable
internal fun managedOutboundChoices(appState: AppState): List<RuleEditorChoice> {
    return selectableManagedOutbounds(appState)
        .map { choice ->
            RuleEditorChoice(
                value = choice.tag,
                label = choice.localizedLabel(),
            )
        }
        .distinctBy(RuleEditorChoice::value)
}

@Composable
private fun RoutingRuleGrid(
    rules: List<SingBoxRouteRuleState>,
    pendingEnableRuleId: Int?,
    contentPadding: PaddingValues,
    finalOutbound: String,
    outboundChoices: List<RuleEditorChoice>,
    referenceLabels: Map<String, String>,
    unavailableLabel: String,
    globalLabel: String,
    onOpenRouteSettings: () -> Unit,
    onFinalOutboundChange: (String) -> Unit,
    onReorder: (List<Int>) -> Unit,
    onEnabledChange: (SingBoxRouteRuleState, Boolean) -> Unit,
    onEdit: (SingBoxRouteRuleState) -> Unit,
    onDelete: (SingBoxRouteRuleState) -> Unit,
) {
    RuleManagementGrid(
        rules = rules,
        ruleId = SingBoxRouteRuleState::id,
        contentPadding = contentPadding,
        onReorder = onReorder,
        settings = {
            RoutingSettingsEntryCard(onClick = onOpenRouteSettings)
        },
        extraHeader = {
            RuleEditorChoiceCard(
                title = stringResource(R.string.routing_default_outbound),
                summary = stringResource(R.string.routing_default_outbound_summary),
                choices = outboundChoices,
                selectedValue = finalOutbound,
                missingLabel = { value ->
                    app.visibleManagedReference(
                        value = value,
                        labels = outboundChoices.associate { choice ->
                            choice.value to choice.label
                        },
                        unavailableLabel = unavailableLabel,
                    )
                },
                onSelected = onFinalOutboundChange,
            )
        },
        emptyState = { RoutingEmptyState() },
    ) { rule, isDragging, dragHandle ->
        RouteRuleCard(
            rule = rule,
            displayedEnabled = rule.enabled || pendingEnableRuleId == rule.id,
            enablePending = pendingEnableRuleId == rule.id,
            referenceLabels = referenceLabels,
            unavailableLabel = unavailableLabel,
            globalLabel = globalLabel,
            isDragging = isDragging,
            onEnabledChange = { enabled -> onEnabledChange(rule, enabled) },
            onEdit = { onEdit(rule) },
            onDelete = { onDelete(rule) },
            modifier = dragHandle,
        )
    }
}

@Composable
private fun RoutingEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 240.dp)
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.AltRoute,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = stringResource(R.string.routing_empty),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            text = stringResource(R.string.routing_empty_summary),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun RouteRuleCard(
    rule: SingBoxRouteRuleState,
    displayedEnabled: Boolean,
    enablePending: Boolean,
    referenceLabels: Map<String, String>,
    unavailableLabel: String,
    globalLabel: String,
    isDragging: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RuleManagementCard(
        title = rule.remarks.ifBlank { stringResource(R.string.routing_unnamed_rule) },
        summary = when (rule.action) {
            SingBoxRouteRuleActionReject -> stringResource(R.string.routing_action_reject)
            SingBoxRouteRuleActionResolve -> {
                val label = stringResource(R.string.routing_action_resolve)
                val server = rule.resolveOptions.server
                if (server.isBlank()) label else {
                    stringResource(
                        R.string.settings_dns_summary_pair,
                        label,
                        app.visibleManagedReference(server, referenceLabels, unavailableLabel),
                    )
                }
            }
            else -> routeRuleOutboundLabel(
                rule = rule,
                labels = referenceLabels,
                unavailableLabel = unavailableLabel,
                globalLabel = globalLabel,
            )
        },
        displayedEnabled = displayedEnabled,
        enablePending = enablePending,
        isDragging = isDragging,
        onEnabledChange = onEnabledChange,
        onEdit = onEdit,
        onDelete = onDelete,
        modifier = modifier,
    ) {
        rule.routeRuleCardMatches().forEach { match ->
            AsteriskInfoChip(
                text = routeRuleMatchChipLabel(
                    match = match,
                    referenceLabels = referenceLabels,
                    unavailableLabel = unavailableLabel,
                ),
                emphasized = rule.invert,
            )
        }
    }
}

@Composable
internal fun RouteRuleEditorScaffold(
    outerPadding: PaddingValues,
    isWideScreen: Boolean,
    rule: SingBoxRouteRuleState,
    outboundChoices: List<RuleEditorChoice>,
    inboundChoices: List<Pair<String, String>>,
    ruleSetChoices: List<Pair<String, String>>,
    saving: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (SingBoxRouteRuleState) -> Unit,
    onEditChild: (SingBoxRouteRuleState, SingBoxRouteRuleState) -> Unit,
    nested: Boolean = false,
    editorPane: EditorPagePane? = null,
) {
    var draft by remember(rule.id) {
        mutableStateOf<SingBoxRouteRuleState?>(rule.withoutInactiveFields())
    }
    var typeGeneration by remember(rule.id) { mutableIntStateOf(0) }
    val activePendingDnsMatchers = remember(rule.id, draft?.type, typeGeneration) {
        mutableStateMapOf<String, Boolean>()
    }
    val appState by LocalAppStateStore.current.collectAppState()
    val preferredByChoices = selectablePreferredByRouteEndpoints(appState).map { it.tag to it.remarks }
    val invalidMatcherMessage = stringResource(R.string.settings_dns_rule_value_invalid)
    val configurationTags = appState.dnsServers.filter { it.type in DnsConfigurationServerTypes }
        .mapTo(mutableSetOf()) { it.tag }
    var pendingChildDelete by remember { mutableStateOf<SingBoxRouteRuleState?>(null) }
    LaunchedEffect(rule) {
        draft = rule.withoutInactiveFields()
        pendingChildDelete = null
    }
    val fieldEffectsMotion = AsteriskMotion.effects<Float>()
    val fieldSizeMotion = AsteriskMotion.contentSize()
    val unavailableLabel = stringResource(R.string.common_unavailable)
    val outboundLabels = outboundChoices.associate { choice -> choice.value to choice.label }
    EditorPageScaffold(
        outerPadding = outerPadding,
        isWideScreen = isWideScreen,
        topExtra = 0.dp,
        title = {
            Text(
                stringResource(
                    when {
                        nested && draft?.remarks?.isNotBlank() == true -> {
                            R.string.routing_edit_condition
                        }
                        nested -> R.string.routing_new_condition
                        draft?.remarks?.isNotBlank() == true -> R.string.routing_edit_rule
                        else -> R.string.routing_new_rule
                    },
                ),
            )
        },
        saving = saving,
        saveEnabled = draft != null &&
            (nested || draft?.hasValidResolveOptions(appState) == true) &&
            draft?.hasValidDnsConfigurationMatchers(configurationTags) == true &&
            draft?.hasValidAdditionalRouteMatchers(preferredByChoices.map { it.first }.toSet()) == true &&
            (draft?.type == SingBoxRouteRuleTypeLogical || activePendingDnsMatchers.values.none { it }),
        onBack = onDismiss,
        onSave = { draft?.let(onSave) },
        editorPane = editorPane?.copy(selectionEnabled = editorPane.selectionEnabled && draft == rule.withoutInactiveFields() && activePendingDnsMatchers.values.none { it }),
        formMaxWidth = 800.dp,
    ) { contentPadding ->
        draft?.let { current ->
            AnimatedContent(
                targetState = current.type to typeGeneration,
                modifier = Modifier.fillMaxWidth(),
                transitionSpec = AsteriskMotion.fadeThrough(
                    effectsSpec = fieldEffectsMotion,
                    sizeSpec = fieldSizeMotion,
                ),
                contentAlignment = Alignment.TopStart,
                label = "routing-rule-type-fields",
            ) { [visibleType, visibleGeneration] ->
                val pendingDnsMatchers =
                    if (visibleType == current.type && visibleGeneration == typeGeneration) {
                        activePendingDnsMatchers
                    } else {
                        // Keep outgoing animation callbacks separate from active save validation.
                        remember(visibleType, visibleGeneration) { mutableStateMapOf() }
                    }
                SectionedLazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = contentPadding,
                    itemSpacing = 14.dp,
                ) {
                sectionTitleItem(key = "basic-title") {
                    RuleEditorSectionTitle(stringResource(R.string.rule_section_basic), topPadding = 0.dp)
                }
                item(key = "name") {
                    RuleEditorTextField(
                        value = current.remarks,
                        onValueChange = { draft = current.copy(remarks = it) },
                        label = stringResource(
                            if (nested) {
                                R.string.routing_condition_name
                            } else {
                                R.string.routing_rule_remarks
                            },
                        ),
                        errorText = null,
                    )
                }
                item(key = "type") {
                    RuleEditorChoiceCard(
                        title = stringResource(R.string.routing_rule_type),
                        summary = "",
                        choices = listOf(
                            RuleEditorChoice(
                                SingBoxRouteRuleTypeDefault,
                                singBoxOptionLabel(
                                    stringResource(R.string.routing_rule_type_default),
                                    SingBoxRouteRuleTypeDefault,
                                ),
                            ),
                            RuleEditorChoice(
                                SingBoxRouteRuleTypeLogical,
                                singBoxOptionLabel(
                                    stringResource(R.string.routing_rule_type_logical),
                                    SingBoxRouteRuleTypeLogical,
                                ),
                            ),
                        ),
                        selectedValue = current.type,
                        onSelected = { value ->
                            // A rapid round trip must not reuse an outgoing editor's pending input.
                            if (value != current.type) typeGeneration += 1
                            draft = current.copy(type = value).withoutInactiveFields()
                        },
                    )
                }
                if (!nested) {
                    item(key = "action") {
                        RuleEditorChoiceCard(
                            title = stringResource(R.string.routing_action),
                            summary = "",
                            choices = listOf(
                                SingBoxRouteRuleActionRoute to R.string.routing_action_route,
                                SingBoxRouteRuleActionResolve to R.string.routing_action_resolve,
                                SingBoxRouteRuleActionReject to R.string.routing_action_reject,
                            ).map { [value, label] ->
                                RuleEditorChoice(value, singBoxOptionLabel(stringResource(label), value))
                            },
                            selectedValue = current.action,
                            onSelected = { value ->
                                draft = current.copy(action = value).withoutInactiveFields()
                            },
                        )
                    }
                    item(key = "action-fields") {
                        AnimatedContent(
                            targetState = current.action,
                            modifier = Modifier.fillMaxWidth(),
                            transitionSpec = AsteriskMotion.fadeThrough(
                                effectsSpec = fieldEffectsMotion,
                                sizeSpec = fieldSizeMotion,
                            ),
                            contentAlignment = Alignment.TopStart,
                            label = "routing-action-fields",
                        ) { visibleAction ->
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (visibleAction == SingBoxRouteRuleActionRoute) {
                                    RuleEditorChoiceCard(
                                        title = stringResource(R.string.routing_outbound),
                                        summary = "",
                                        choices = outboundChoices,
                                        selectedValue = current.outbound.ifBlank {
                                            APP_GLOBAL_SELECTOR
                                        },
                                        onSelected = { value ->
                                            draft = current.copy(outbound = value)
                                        },
                                        missingLabel = { value ->
                                            app.visibleManagedReference(
                                                value = value,
                                                labels = outboundLabels,
                                                unavailableLabel = unavailableLabel,
                                            )
                                        },
                                    )
                                } else if (visibleAction == SingBoxRouteRuleActionResolve) {
                                    RouteResolveFields(appState, current.resolveOptions) { options ->
                                        draft = current.copy(resolveOptions = options)
                                    }
                                } else {
                                    RuleEditorChoiceCard(
                                        title = stringResource(R.string.routing_reject_method),
                                        summary = "",
                                        choices = listOf(
                                            RuleEditorChoice(
                                                "default",
                                                singBoxOptionLabel(
                                                    stringResource(R.string.common_default),
                                                    "default",
                                                ),
                                            ),
                                            RuleEditorChoice(
                                                "drop",
                                                singBoxOptionLabel(
                                                    stringResource(R.string.routing_reject_drop),
                                                    "drop",
                                                ),
                                            ),
                                            RuleEditorChoice(
                                                "reply",
                                                singBoxOptionLabel(
                                                    stringResource(R.string.routing_reject_reply),
                                                    "reply",
                                                ),
                                            ),
                                        ),
                                        selectedValue = current.rejectMethod,
                                        onSelected = { value ->
                                            draft = current.copy(
                                                rejectMethod = value,
                                                rejectNoDrop =
                                                    current.rejectNoDrop && value != "drop",
                                            )
                                        },
                                    )
                                    AnimatedVisibility(
                                        visible = current.rejectMethod != "drop",
                                        enter = AsteriskMotion.contentEnter(),
                                        exit = AsteriskMotion.contentExit(),
                                    ) {
                                        RuleEditorSwitchCard(
                                            title = stringResource(
                                                R.string.routing_reject_no_drop,
                                            ),
                                            checked = current.rejectNoDrop,
                                            onCheckedChange = { checked ->
                                                draft = current.copy(rejectNoDrop = checked)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                item(key = "invert") {
                    RuleEditorSwitchCard(
                        title = stringResource(R.string.routing_invert),
                        checked = current.invert,
                        onCheckedChange = { checked -> draft = current.copy(invert = checked) },
                    )
                }
                if (visibleType == SingBoxRouteRuleTypeLogical) {
                    sectionTitleItem(key = "logic-title") {
                        RuleEditorSectionTitle(stringResource(R.string.rule_section_logic), topPadding = 0.dp)
                    }
                    item(key = "logic-mode") {
                        val modes = listOf(
                            SingBoxRouteRuleLogicalModeAnd,
                            SingBoxRouteRuleLogicalModeOr,
                        )
                        SettingsDropdownRow(
                            title = stringResource(R.string.routing_logical_mode),
                            horizontalPadding = 0.dp,
                            icon = Icons.Rounded.AccountTree,
                            items = listOf(
                                singBoxOptionLabel(
                                    stringResource(R.string.routing_logical_mode_and),
                                    SingBoxRouteRuleLogicalModeAnd,
                                ),
                                singBoxOptionLabel(
                                    stringResource(R.string.routing_logical_mode_or),
                                    SingBoxRouteRuleLogicalModeOr,
                                ),
                            ),
                            selectedIndex = modes.indexOf(current.logicalMode).coerceAtLeast(0),
                            onSelectedIndexChange = { index ->
                                draft = current.copy(logicalMode = modes[index])
                            },
                        )
                    }
                    item(key = "logic-conditions") {
                        RouteLogicalChildrenCard(
                            rules = current.logicalRules,
                            onAdd = {
                                onEditChild(
                                    current,
                                    SingBoxRouteRuleState(
                                        id = current.nextLogicalRouteRuleId(),
                                    ),
                                )
                            },
                            onEdit = { child ->
                                onEditChild(current, child)
                            },
                            onEnabledChange = { child, enabled ->
                                draft = current.copy(
                                    logicalRules = current.logicalRules.map { candidate ->
                                        if (candidate.id == child.id) {
                                            candidate.copy(enabled = enabled)
                                        } else {
                                            candidate
                                        }
                                    },
                                )
                            },
                            onDelete = { child -> pendingChildDelete = child },
                        )
                    }
                } else {
                    sectionTitleItem(key = "network-title") {
                    RuleEditorSectionTitle(stringResource(R.string.rule_section_network), topPadding = 0.dp)
                }
                item(key = "ip-version") {
                    val versions = listOf(0, 4, 6)
                    SettingsDropdownRow(
                        title = routeRuleMatcherLabel("ip_version"),
                        horizontalPadding = 0.dp,
                        icon = Icons.Rounded.Language,
                        items = listOf(
                            stringResource(R.string.routing_ip_version_any),
                            singBoxOptionLabel(
                                stringResource(R.string.common_ipv4),
                                "4",
                            ),
                            singBoxOptionLabel(
                                stringResource(R.string.common_ipv6),
                                "6",
                            ),
                        ),
                        selectedIndex = versions.indexOf(current.ipVersion).coerceAtLeast(0),
                        onSelectedIndexChange = { index ->
                            draft = current.copy(ipVersion = versions[index])
                        },
                    )
                }
                item(key = "network") {
                    RuleEditorChipGroupCard(
                        title = routeRuleMatcherLabel("network"),
                        choices = listOf(
                            "tcp" to singBoxOptionLabel(
                                stringResource(R.string.common_tcp),
                                "tcp",
                            ),
                            "udp" to singBoxOptionLabel(
                                stringResource(R.string.common_udp),
                                "udp",
                            ),
                            "icmp" to singBoxOptionLabel(
                                stringResource(R.string.routing_network_icmp),
                                "icmp",
                            ),
                        ),
                        selected = current.network.toSet(),
                        onToggle = { value ->
                            draft = current.copy(network = current.network.toggle(value))
                        },
                    )
                }
                item(key = "inbound") {
                    ReferenceSelectionCard(
                        title = routeRuleMatcherLabel("inbound"),
                        emptyText = stringResource(R.string.managed_inbound_empty),
                        choices = inboundChoices,
                        selected = current.inbound.toSet(),
                        onToggle = { value ->
                            draft = current.copy(inbound = current.inbound.toggle(value))
                        },
                    )
                }
                item(key = "protocol") {
                    ReferenceSelectionCard(
                        title = routeRuleMatcherLabel("protocol"),
                        emptyText = stringResource(R.string.common_not_specified),
                        choices = singBoxProtocolChoices(),
                        selected = current.protocol.toSet(),
                        onToggle = { value ->
                            draft = current.copy(protocol = current.protocol.toggle(value))
                        },
                    )
                }
                item(key = "auth_user") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("auth_user"),
                        values = current.authUser,
                        onChange = { draft = current.copy(authUser = it) },
                        validate = { value -> singBoxRuleMatcherValueError("auth_user", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["auth_user"] = it },
                    )
                }
                item(key = "client") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("client"),
                        values = current.client,
                        onChange = { draft = current.copy(client = it) },
                        validate = { value -> singBoxRuleMatcherValueError("client", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["client"] = it },
                    )
                }
                sectionTitleItem(key = "destination-title") {
                    RuleEditorSectionTitle(stringResource(R.string.rule_section_destination), topPadding = 0.dp)
                }
                item(key = "ip-private") {
                    RuleEditorSwitchCard(
                        title = routeRuleMatcherLabel("ip_is_private"),
                        checked = current.ipIsPrivate,
                        onCheckedChange = { checked -> draft = current.copy(ipIsPrivate = checked) },
                    )
                }
                item(key = "rule-sets") {
                    RouteRuleSetCard(
                        choices = ruleSetChoices,
                        selected = current.ruleSet.toSet(),
                        onToggle = { value ->
                            draft = current.copy(ruleSet = current.ruleSet.toggle(value))
                        },
                    )
                }
                item(key = "preferred-by") {
                    ReferenceSelectionCard(
                        title = routeRuleMatcherLabel("preferred_by"),
                        emptyText = stringResource(R.string.routing_preferred_by_empty),
                        choices = preferredByChoices,
                        selected = current.preferredBy.toSet(),
                        onToggle = { draft = current.copy(preferredBy = current.preferredBy.toggle(it)) },
                    )
                }
                item(key = "domain") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("domain"),
                        values = current.domain,
                        onChange = { draft = current.copy(domain = it) },
                    )
                }
                item(key = "domain-suffix") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("domain_suffix"),
                        values = current.domainSuffix,
                        onChange = { draft = current.copy(domainSuffix = it) },
                    )
                }
                item(key = "domain-keyword") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("domain_keyword"),
                        values = current.domainKeyword,
                        onChange = { draft = current.copy(domainKeyword = it) },
                    )
                }
                item(key = "domain-regex") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("domain_regex"),
                        values = current.domainRegex,
                        onChange = { draft = current.copy(domainRegex = it) },
                    )
                }
                item(key = "ip-cidr") {
                    val invalidMessage = stringResource(R.string.routing_cidr_invalid)
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("ip_cidr"),
                        values = current.ipCidr,
                        onChange = { draft = current.copy(ipCidr = it) },
                        validate = { value -> if (isCidrAddress(value)) null else invalidMessage },
                    )
                }
                item(key = "port") {
                    val invalidMessage = stringResource(R.string.routing_port_invalid)
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("port"),
                        values = current.port,
                        onChange = { draft = current.copy(port = it) },
                        validate = { value -> if (isRoutePort(value)) null else invalidMessage },
                    )
                }
                item(key = "port-range") {
                    val invalidMessage = stringResource(R.string.routing_port_range_invalid)
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("port_range"),
                        values = current.portRange,
                        onChange = { draft = current.copy(portRange = it) },
                        validate = { value -> if (isRoutePortRange(value)) null else invalidMessage },
                    )
                }
                sectionTitleItem(key = "source-title") {
                    RuleEditorSectionTitle(stringResource(R.string.rule_section_source), topPadding = 0.dp)
                }
                item(key = "source-ip-private") {
                    RuleEditorSwitchCard(
                        title = routeRuleMatcherLabel("source_ip_is_private"),
                        checked = current.sourceIpIsPrivate,
                        onCheckedChange = { checked ->
                            draft = current.copy(sourceIpIsPrivate = checked)
                        },
                    )
                }
                item(key = "source-ip-cidr") {
                    val invalidMessage = stringResource(R.string.routing_cidr_invalid)
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("source_ip_cidr"),
                        values = current.sourceIpCidr,
                        onChange = { draft = current.copy(sourceIpCidr = it) },
                        validate = { value -> if (isCidrAddress(value)) null else invalidMessage },
                    )
                }
                item(key = "source-port") {
                    val invalidMessage = stringResource(R.string.routing_port_invalid)
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("source_port"),
                        values = current.sourcePort,
                        onChange = { draft = current.copy(sourcePort = it) },
                        validate = { value -> if (isRoutePort(value)) null else invalidMessage },
                    )
                }
                item(key = "source-port-range") {
                    val invalidMessage = stringResource(R.string.routing_port_range_invalid)
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("source_port_range"),
                        values = current.sourcePortRange,
                        onChange = { draft = current.copy(sourcePortRange = it) },
                        validate = { value -> if (isRoutePortRange(value)) null else invalidMessage },
                    )
                }
                item(key = "source_mac_address") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("source_mac_address"),
                        values = current.sourceMacAddress,
                        onChange = { draft = current.copy(sourceMacAddress = it) },
                        validate = { value -> singBoxRuleMatcherValueError("source_mac_address", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["source_mac_address"] = it },
                    )
                }
                item(key = "source_hostname") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("source_hostname"),
                        values = current.sourceHostname,
                        onChange = { draft = current.copy(sourceHostname = it) },
                        validate = { value -> singBoxRuleMatcherValueError("source_hostname", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["source_hostname"] = it },
                    )
                }
                sectionTitleItem(key = "dns-title") {
                    RuleEditorSectionTitle(stringResource(R.string.rule_section_dns), topPadding = 0.dp)
                }
                items(DnsConfigurationMatchFields.toList(), key = { it }) { field ->
                    DnsConfigurationMatchEditor(
                        editorKey = current.id,
                        field = field,
                        title = routeRuleMatcherLabel(field),
                        dnsServers = appState.dnsServers,
                        values = if (field == "dns_server_address") current.dnsServerAddress else current.dnsSearchDomain,
                        onValuesChange = { values ->
                            draft = if (field == "dns_server_address") current.copy(dnsServerAddress = values)
                            else current.copy(dnsSearchDomain = values)
                        },
                        onPendingChange = { pendingDnsMatchers[field] = it },
                    )
                }
                sectionTitleItem(key = "process-title") {
                    RuleEditorSectionTitle(stringResource(R.string.rule_section_process), topPadding = 0.dp)
                }
                item(key = "process_name") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("process_name"),
                        values = current.processName,
                        onChange = { draft = current.copy(processName = it) },
                        validate = { value -> singBoxRuleMatcherValueError("process_name", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["process_name"] = it },
                    )
                }
                item(key = "process_path") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("process_path"),
                        values = current.processPath,
                        onChange = { draft = current.copy(processPath = it) },
                        validate = { value -> singBoxRuleMatcherValueError("process_path", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["process_path"] = it },
                    )
                }
                item(key = "process_path_regex") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("process_path_regex"),
                        values = current.processPathRegex,
                        onChange = { draft = current.copy(processPathRegex = it) },
                        validate = { value -> singBoxRuleMatcherValueError("process_path_regex", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["process_path_regex"] = it },
                    )
                }
                item(key = "user") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("user"),
                        values = current.user,
                        onChange = { draft = current.copy(user = it) },
                        validate = { value -> singBoxRuleMatcherValueError("user", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["user"] = it },
                    )
                }
                item(key = "user_id") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("user_id"),
                        values = current.userId,
                        onChange = { draft = current.copy(userId = it) },
                        validate = { value -> singBoxRuleMatcherValueError("user_id", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["user_id"] = it },
                    )
                }
                item(key = "package-name") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("package_name"),
                        values = current.packageName,
                        onChange = { draft = current.copy(packageName = it) },
                        headerActions = {
                            AppPackagePickerAction(
                                values = current.packageName,
                                excludeSelf = true,
                                onValuesChange = { draft = current.copy(packageName = it) },
                            )
                        },
                    )
                }
                item(key = "package_name_regex") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("package_name_regex"),
                        values = current.packageNameRegex,
                        onChange = { draft = current.copy(packageNameRegex = it) },
                        validate = { value -> singBoxRuleMatcherValueError("package_name_regex", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["package_name_regex"] = it },
                    )
                }
                sectionTitleItem(key = "environment-title") {
                    RuleEditorSectionTitle(stringResource(R.string.rule_section_environment), topPadding = 0.dp)
                }
                item(key = "network_is_expensive") {
                    RuleEditorSwitchCard(
                        title = routeRuleMatcherLabel("network_is_expensive"),
                        checked = current.networkIsExpensive,
                        onCheckedChange = { draft = current.copy(networkIsExpensive = it) },
                    )
                }
                item(key = "network-type") {
                    RuleEditorChipGroupCard(
                        title = routeRuleMatcherLabel("network_type"),
                        choices = listOf(
                            "wifi" to singBoxOptionLabel(
                                stringResource(R.string.routing_network_type_wifi),
                                "wifi",
                            ),
                            "cellular" to singBoxOptionLabel(
                                stringResource(R.string.routing_network_type_cellular),
                                "cellular",
                            ),
                            "ethernet" to singBoxOptionLabel(
                                stringResource(R.string.routing_network_type_ethernet),
                                "ethernet",
                            ),
                            "other" to singBoxOptionLabel(
                                stringResource(R.string.routing_network_type_other),
                                "other",
                            ),
                        ),
                        selected = current.networkType.toSet(),
                        onToggle = { value ->
                            draft = current.copy(networkType = current.networkType.toggle(value))
                        },
                    )
                }
                item(key = "network_interface_address") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("network_interface_address"),
                        description = stringResource(R.string.settings_dns_rule_map_values_summary),
                        values = current.networkInterfaceAddress,
                        onChange = { draft = current.copy(networkInterfaceAddress = it) },
                        validate = { value -> singBoxRuleMatcherValueError("network_interface_address", value, invalidMatcherMessage) },
                        onPendingChange = { pendingDnsMatchers["network_interface_address"] = it },
                    )
                }
                item(key = "wifi-ssid") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("wifi_ssid"),
                        values = current.wifiSsid,
                        onChange = { draft = current.copy(wifiSsid = it) },
                    )
                }
                item(key = "wifi-bssid") {
                    RouteStringList(
                        key = current.id,
                        title = routeRuleMatcherLabel("wifi_bssid"),
                        values = current.wifiBssid,
                        onChange = { draft = current.copy(wifiBssid = it) },
                    )
                }
                }
            }
        }
    }
    }

    WarningConfirmDialog(
        show = pendingChildDelete != null,
        title = stringResource(R.string.routing_delete_condition_title),
        summary = stringResource(
            R.string.routing_delete_condition_message,
            pendingChildDelete?.remarks?.takeIf(String::isNotBlank)
                ?: stringResource(R.string.routing_unnamed_condition),
        ),
        dismissText = stringResource(R.string.common_cancel),
        confirmText = stringResource(R.string.common_delete),
        onDismissRequest = { pendingChildDelete = null },
        onConfirm = {
            val childId = pendingChildDelete?.id
            if (childId != null) {
                draft = draft?.copy(
                    logicalRules = draft?.logicalRules.orEmpty().filterNot { child ->
                        child.id == childId
                    },
                )
            }
            pendingChildDelete = null
        },
    )
}

@Composable
private fun RouteResolveFields(
    appState: AppState,
    options: SingBoxRouteResolveOptions,
    onChange: (SingBoxRouteResolveOptions) -> Unit,
) {
    val default = RuleEditorChoice("", stringResource(R.string.common_default))
    val unavailable = stringResource(R.string.common_unavailable)
    RuleEditorChoiceCard(
        title = stringResource(R.string.settings_dns_domain_resolver),
        summary = stringResource(R.string.routing_resolve_summary),
        choices = listOf(default) + appState.dnsServers.map { server ->
            RuleEditorChoice(server.tag, server.remarks.ifBlank { dnsServerTypeLabel(server.type) })
        },
        selectedValue = options.server,
        onSelected = { onChange(options.copy(server = it)) },
        missingLabel = { unavailable },
    )
    RuleEditorChoiceCard(
        title = stringResource(R.string.routing_resolve_strategy),
        summary = "",
        choices = listOf(default) + listOf(
            "prefer_ipv4" to R.string.routing_resolve_prefer_ipv4,
            "prefer_ipv6" to R.string.routing_resolve_prefer_ipv6,
            "ipv4_only" to R.string.routing_resolve_ipv4_only,
            "ipv6_only" to R.string.routing_resolve_ipv6_only,
        ).map { [value, label] ->
            RuleEditorChoice(value, singBoxOptionLabel(stringResource(label), value))
        },
        selectedValue = options.strategy,
        onSelected = { onChange(options.copy(strategy = it)) },
    )
    RuleEditorSwitchCard(
        title = singBoxOptionLabel(stringResource(R.string.routing_resolve_route_only), "route_only"),
        checked = options.routeOnly,
        onCheckedChange = { onChange(options.copy(routeOnly = it)) },
    )
    RuleEditorSwitchCard(
        title = stringResource(R.string.settings_dns_disable_cache),
        checked = options.disableCache,
        onCheckedChange = { onChange(options.copy(disableCache = it)) },
    )
    RuleEditorTextField(
        value = options.timeout,
        onValueChange = { onChange(options.copy(timeout = it)) },
        label = stringResource(R.string.settings_dns_rule_timeout),
        errorText = if (!options.hasValidTimeout()) {
            stringResource(R.string.settings_dns_duration_invalid)
        } else {
            null
        },
    )
}

@Composable
private fun RouteLogicalChildrenCard(
    rules: List<SingBoxRouteRuleState>,
    onAdd: () -> Unit,
    onEdit: (SingBoxRouteRuleState) -> Unit,
    onEnabledChange: (SingBoxRouteRuleState, Boolean) -> Unit,
    onDelete: (SingBoxRouteRuleState) -> Unit,
) {
    LogicalRuleConditionsCard(
        rules = rules,
        stableId = SingBoxRouteRuleState::id,
        animationLabel = "routing-logical-conditions",
        isEnabled = SingBoxRouteRuleState::enabled,
        isLogical = { rule -> rule.type == SingBoxRouteRuleTypeLogical },
        remarks = SingBoxRouteRuleState::remarks,
        summary = { rule -> routeRuleMatchSummary(rule) },
        onAdd = onAdd,
        onEdit = onEdit,
        onEnabledChange = onEnabledChange,
        onDelete = onDelete,
    )
}

@Composable
private fun RouteRuleSetCard(
    choices: List<Pair<String, String>>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
) {
    ReferenceSelectionCard(
        title = routeRuleMatcherLabel("rule_set"),
        emptyText = stringResource(R.string.routing_rule_sets_empty),
        choices = choices,
        selected = selected,
        onToggle = onToggle,
    )
}

@Composable
private fun RouteStringList(
    key: Int,
    title: String,
    values: List<String>,
    onChange: (List<String>) -> Unit,
    validate: (String) -> String? = { null },
    onPendingChange: ((Boolean) -> Unit)? = null,
    description: String? = null,
    headerActions: @Composable RowScope.() -> Unit = {},
) {
    StringListEditor(
        editorKey = key,
        title = title,
        values = values,
        description = description,
        onValuesChange = onChange,
        emptyText = stringResource(R.string.routing_list_empty),
        validateInput = validate,
        onPendingChange = onPendingChange,
        horizontalPadding = 0.dp,
        headerActions = headerActions,
    )
}

@Composable
private fun routeRuleMatcherLabel(field: String): String {
    val labelResource = RouteRuleMatcherLabelResources[field] ?: R.string.common_unknown
    return singBoxOptionLabel(stringResource(labelResource), field)
}

@Composable
private fun routeRuleMatchChipLabel(
    match: RouteRuleCardMatch,
    referenceLabels: Map<String, String>,
    unavailableLabel: String,
): String {
    if (match.field == "all") {
        return stringResource(R.string.routing_match_all)
    }
    if (match.field == "logical") {
        val modeLabel = stringResource(
            if (match.values.firstOrNull() == SingBoxRouteRuleLogicalModeOr) {
                R.string.routing_logical_mode_or_short
            } else {
                R.string.routing_logical_mode_and_short
            },
        )
        val count = match.values.getOrNull(1)?.toIntOrNull() ?: 0
        val conditionCount = pluralStringResource(
            R.plurals.routing_condition_count,
            count,
            count,
        )
        return stringResource(R.string.routing_logical_summary, modeLabel, conditionCount)
    }

    val label = match.officialFieldName?.let { field ->
        routeRuleMatcherLabel(field)
    } ?: stringResource(R.string.common_unknown)
    val values = match.values.take(2).map { value ->
        routeRuleMatchValueLabel(
            field = match.field,
            value = value,
            referenceLabels = referenceLabels,
            unavailableLabel = unavailableLabel,
        )
    }
    return if (values.isEmpty()) {
        label
    } else {
        stringResource(R.string.routing_match_summary, label, values.joinToString(", "))
    }
}

@Composable
private fun routeRuleMatchValueLabel(
    field: String,
    value: String,
    referenceLabels: Map<String, String>,
    unavailableLabel: String,
): String = when (field) {
    in DnsConfigurationMatchFields -> mapDnsConfigurationTags(listOf(value)) { tag ->
        app.visibleManagedReference(tag, referenceLabels, unavailableLabel)
    }.single()
    "inbound",
    "rule_set",
    "preferred_by",
    -> app.visibleManagedReference(value, referenceLabels, unavailableLabel)
    "protocol" -> singBoxOptionLabel(singBoxProtocolLabel(value), value)
    "ip_version" -> singBoxOptionLabel(
        stringResource(
            if (value == "4") R.string.common_ipv4 else R.string.common_ipv6,
        ),
        value,
    )
    "network" -> singBoxOptionLabel(
        stringResource(
            when (value) {
                "tcp" -> R.string.common_tcp
                "udp" -> R.string.common_udp
                else -> R.string.routing_network_icmp
            },
        ),
        value,
    )
    "network_type" -> singBoxOptionLabel(
        stringResource(
            when (value) {
                "wifi" -> R.string.routing_network_type_wifi
                "cellular" -> R.string.routing_network_type_cellular
                "ethernet" -> R.string.routing_network_type_ethernet
                else -> R.string.routing_network_type_other
            },
        ),
        value,
    )
    else -> value
}

@Composable
private fun routeRuleMatchSummary(rule: SingBoxRouteRuleState): String {
    if (rule.type == SingBoxRouteRuleTypeLogical) {
        val modeLabel = stringResource(
            if (rule.logicalMode == SingBoxRouteRuleLogicalModeOr) {
                R.string.routing_logical_mode_or_short
            } else {
                R.string.routing_logical_mode_and_short
            },
        )
        val conditionCount = pluralStringResource(
            R.plurals.routing_condition_count,
            rule.logicalRules.size,
            rule.logicalRules.size,
        )
        return stringResource(R.string.routing_logical_summary, modeLabel, conditionCount)
    }
    val count = rule.matcherCount()
    return if (count == 0) {
        stringResource(R.string.routing_match_all)
    } else {
        pluralStringResource(R.plurals.routing_match_count, count, count)
    }
}

private fun SingBoxRouteRuleState.matcherCount(): Int =
    routeRuleCardMatches().count { it.field != "all" && it.field != "logical" }

private fun <T> List<T>.toggle(value: T): List<T> =
    if (value in this) filterNot { item -> item == value } else this + value
