// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.group

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.AppState
import app.DefaultOutboundSubscriptionUserAgent
import app.OutboundGroupState
import app.OutboundGroupUpdateStatus
import app.R
import app.SubscriptionInfo
import app.selectableGroupDetourOutbounds
import app.selectableGroupLandingOutbounds
import data.AppSettingsPreferences
import features.settings.SettingsDropdownRow
import features.settings.SettingsSwitchRow
import features.subscription.SubscriptionSchedule
import features.subscription.SubscriptionUserAgentOption
import features.subscription.SubscriptionUserAgentOptions
import features.subscription.compileSubscriptionAliasFilter
import features.subscription.defaultSubscriptionRequestHeaders
import features.subscription.formatSubscriptionRequestHeaders
import features.subscription.isValidManualSubscriptionUrl
import features.subscription.parseSubscriptionRequestHeaders
import features.subscription.parseSubscriptionSchedule
import features.subscription.resolveUserAgent
import features.subscription.subscriptionUserAgentOptionFor
import features.subscription.withoutImplicitSubscriptionHeaders
import kotlinx.coroutines.flow.first
import ui.components.AsteriskCancelButton
import ui.components.AsteriskModalBottomSheet
import ui.components.AsteriskNoWrapTextField
import ui.components.AsteriskSaveButton
import ui.components.AsteriskSheetHeader
import ui.components.localizedLabel
import ui.components.sheetBottomInsetPadding
import ui.layout.LocalAdaptiveWindow
import ui.theme.AsteriskMotion
import ui.theme.AsteriskShapeTokens
import ui.icons.AsteriskIcons as Icons

@Composable
internal fun OutboundGroupEditorSheet(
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
        strictImport != (group?.strictImport == true)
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
            if (!inline) {
                item { Spacer(Modifier.sheetBottomInsetPadding()) }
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
