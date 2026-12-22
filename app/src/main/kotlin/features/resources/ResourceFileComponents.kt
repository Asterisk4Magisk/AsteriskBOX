// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.resources

import ui.layout.LocalAdaptiveWindow
import androidx.compose.ui.platform.LocalDensity
import ui.components.AsteriskCancelButton
import ui.components.AsteriskDropdownAnchor
import ui.components.AsteriskDropdownMenuItem
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.CustomResourceFileState
import app.CustomResourceFileStatus
import app.R
import app.ResourceFileStatus
import ui.components.AsteriskChipTone
import ui.components.AsteriskInfoChip
import ui.components.AsteriskModalBottomSheet
import ui.components.AsteriskOverflowMenuButton
import ui.components.AsteriskSaveButton
import ui.components.AsteriskStatusCard
import ui.components.AsteriskStatusCardHeader
import ui.components.AsteriskTonalButton
import ui.components.sheetBottomInsetPadding
import ui.text.formatTemplate
import utils.ReadableByteUnit
import utils.toReadableBytes
import utils.toReadableDateTimeOrDash
import ui.icons.AsteriskIcons as Icons
import ui.theme.AsteriskMotion
import ui.theme.AsteriskShapeTokens

@Composable
internal fun settingsResourceFileSourceOptions() = listOf(
    stringResource(R.string.settings_resource_files_source_github),
    stringResource(R.string.settings_resource_files_source_custom),
)

@Composable
internal fun ResourceOverviewCard(
    overview: ResourceOverviewState,
    sourceOptions: List<String>,
    selectedSource: Int,
    lastUpdatedAtMillis: Long,
    updating: Boolean,
    onSourceChange: (Int) -> Unit,
    onUpdate: () -> Unit,
    onCancel: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    actionsEnabled: Boolean = true,
) {
    var sourceMenuExpanded by remember { mutableStateOf(false) }
    val safeSource = selectedSource.coerceIn(sourceOptions.indices)
    val statusEffectsMotion = AsteriskMotion.fastEffects<Float>()
    val sourceText = stringResource(R.string.settings_resource_files_source_value, sourceOptions[safeSource])
    val lastCheckText = stringResource(R.string.settings_resource_files_last_check)
        .formatTemplate("time" to lastUpdatedAtMillis.toReadableDateTimeOrDash())
    val wideContent = LocalAdaptiveWindow.current.supportsWideContent
    val inlineSource = wideContent && LocalDensity.current.fontScale <= 1.3f
    val sourceAction: @Composable (Modifier) -> Unit = { actionModifier ->
        TextButton(
            onClick = { sourceMenuExpanded = true },
            enabled = actionsEnabled && !updating,
            modifier = actionModifier,
        ) {
            Text(stringResource(R.string.settings_resource_files_source))
            Spacer(Modifier.width(4.dp))
            AsteriskDropdownAnchor(
                expanded = sourceMenuExpanded,
                onDismissRequest = { sourceMenuExpanded = false },
            ) {
                sourceOptions.forEachIndexed { index, option ->
                    AsteriskDropdownMenuItem(
                        text = option,
                        selected = index == safeSource,
                        onClick = {
                            sourceMenuExpanded = false
                            onSourceChange(index)
                        },
                    )
                }
            }
        }
    }
    AsteriskStatusCard(
        modifier = modifier,
        status = "$sourceText\n$lastCheckText",
        statusRowOffset = if (wideContent) 0.dp else 3.dp,
        controls = {
            if (inlineSource) sourceAction(Modifier)
            AnimatedContent(
                targetState = updating,
                transitionSpec = AsteriskMotion.fadeThrough(statusEffectsMotion),
                label = "resource-update-action",
            ) { isUpdating ->
                if (isUpdating) {
                    AsteriskTonalButton(
                        text = stringResource(R.string.common_cancel),
                        icon = Icons.Rounded.Close,
                        onClick = onCancel,
                    )
                } else {
                    AsteriskTonalButton(
                        text = stringResource(R.string.settings_resource_files_update),
                        icon = Icons.Rounded.Refresh,
                        onClick = onUpdate,
                        enabled = actionsEnabled,
                    )
                }
            }
        },
    ) {
        AsteriskStatusCardHeader(
            action = { buttonModifier ->
                IconButton(onClick = onSettings, modifier = buttonModifier) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = stringResource(R.string.settings_title),
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        ) {
            Icon(
                imageVector = Icons.Rounded.Storage,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.settings_resource_files_overview),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = pluralStringResource(
                R.plurals.settings_resource_files_overview_ready,
                overview.readyCount,
                overview.readyCount,
                overview.totalCount,
                overview.totalSizeBytes.toReadableBytes(maxUnit = ReadableByteUnit.GiB),
            ),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        AnimatedVisibility(
            visible = updating,
            enter = AsteriskMotion.contentEnter(),
            exit = AsteriskMotion.contentExit(),
        ) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (!inlineSource) {
            Box(Modifier.align(Alignment.End)) {
                sourceAction(if (wideContent) Modifier else Modifier.offset(x = 12.dp))
            }
        }
    }
}

@Composable
internal fun CustomResourceSourceEditorSheet(
    show: Boolean,
    directCidrIpv4UrlState: TextFieldState,
    directCidrIpv6UrlState: TextFieldState,
    onDismissRequest: () -> Unit,
    onSave: () -> Unit,
) {
    val sourceUrlStates = listOf(
        directCidrIpv4UrlState,
        directCidrIpv6UrlState,
    )
    val sourceUrlsValid = sourceUrlStates.all { state ->
        state.text.toString().trim().let { url ->
            url.isBlank() || url.isValidHttpResourceUrl()
        }
    }
    val invalidSourceUrlMessage = stringResource(
        R.string.settings_resource_files_custom_url_invalid,
    )
    AsteriskModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.settings_resource_files_source_custom_title),
        startAction = {
            AsteriskCancelButton(
                onClick = onDismissRequest,
            )
        },
        endAction = {
            AsteriskSaveButton(
                enabled = sourceUrlsValid,
                onClick = onSave,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .sheetBottomInsetPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ResourceUrlField(
                    directCidrIpv4UrlState,
                    ResourceFileDirectCidrIpv4Name,
                    invalidSourceUrlMessage,
                )
                ResourceUrlField(
                    directCidrIpv6UrlState,
                    ResourceFileDirectCidrIpv6Name,
                    invalidSourceUrlMessage,
                )
            }
        }
    }
}

@Composable
private fun ResourceUrlField(
    state: TextFieldState,
    label: String,
    invalidUrlMessage: String,
) {
    val value = state.text.toString().trim()
    val invalid = value.isNotBlank() && !value.isValidHttpResourceUrl()
    OutlinedTextField(
        state = state,
        label = { Text(label) },
        lineLimits = TextFieldLineLimits.SingleLine,
        isError = invalid,
        supportingText = if (invalid) {
            { Text(invalidUrlMessage) }
        } else {
            null
        },
        shape = AsteriskShapeTokens.InnerContainer,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun ResourceFileCard(
    fileName: String,
    status: ResourceFileStatus,
    onReplace: () -> Unit,
    modifier: Modifier = Modifier,
    updateState: ResourceFileUpdateDisplayState = ResourceFileUpdateDisplayState.Idle,
    onUpdate: (() -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
    onModify: (() -> Unit)? = null,
    description: String? = null,
    actionsEnabled: Boolean = true,
    inGrid: Boolean = false,
) {
    val actions = buildList {
        onUpdate?.let { add(ResourceMenuEntry(ResourceDisplayAction.Update, it)) }
        add(ResourceMenuEntry(ResourceDisplayAction.Replace, onReplace))
        onModify?.let { add(ResourceMenuEntry(ResourceDisplayAction.Modify, it)) }
        onRestore?.let { add(ResourceMenuEntry(ResourceDisplayAction.Restore, it)) }
    }
    ResourceFileCardSurface(
        fileName = fileName,
        visualKind = resourceVisualKind(fileName),
        status = status,
        modifier = modifier,
        description = description,
        updateState = updateState,
        actionsEnabled = actionsEnabled,
        inGrid = inGrid,
        actions = actions,
    )
}

@Composable
internal fun CustomResourceFileCard(
    fileStatus: CustomResourceFileStatus,
    referenceCount: Int,
    onUpdate: (CustomResourceFileState) -> Unit,
    onReplace: (CustomResourceFileState) -> Unit,
    onEdit: (CustomResourceFileState) -> Unit,
    onPreview: (CustomResourceFileState) -> Unit,
    onModify: (CustomResourceFileState) -> Unit,
    onDelete: (CustomResourceFileState) -> Unit,
    modifier: Modifier = Modifier,
    updateState: ResourceFileUpdateDisplayState = ResourceFileUpdateDisplayState.Idle,
    actionsEnabled: Boolean = true,
    inGrid: Boolean = false,
) {
    val file = fileStatus.file
    val callbacks = mapOf(
        ResourceDisplayAction.Update to { onUpdate(file) },
        ResourceDisplayAction.Replace to { onReplace(file) },
        ResourceDisplayAction.Edit to { onEdit(file) },
        ResourceDisplayAction.Preview to { onPreview(file) },
        ResourceDisplayAction.Modify to { onModify(file) },
        ResourceDisplayAction.Delete to { onDelete(file) },
    )
    ResourceFileCardSurface(
        fileName = file.name,
        visualKind = ResourceVisualKind.Custom,
        status = fileStatus.status,
        referenceCount = referenceCount,
        description = if (file.url.isBlank()) {
            stringResource(R.string.settings_resource_files_local_only)
        } else {
            null
        },
        modifier = modifier,
        updateState = updateState,
        actionsEnabled = actionsEnabled,
        inGrid = inGrid,
        actions = customResourceDisplayActions(file).mapNotNull { action ->
            callbacks[action]?.let { callback -> ResourceMenuEntry(action, callback) }
        },
    )
}

private data class ResourceMenuEntry(
    val action: ResourceDisplayAction,
    val onClick: () -> Unit,
)

@Composable
private fun ResourceFileCardSurface(
    fileName: String,
    visualKind: ResourceVisualKind,
    status: ResourceFileStatus,
    updateState: ResourceFileUpdateDisplayState,
    actionsEnabled: Boolean,
    actions: List<ResourceMenuEntry>,
    modifier: Modifier = Modifier,
    description: String? = null,
    referenceCount: Int? = null,
    inGrid: Boolean,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val updatingDescription = stringResource(R.string.settings_resource_file_updating)
    val primaryAction = if (actionsEnabled && updateState == ResourceFileUpdateDisplayState.Idle) {
        actions.firstOrNull { it.action == ResourceDisplayAction.Modify }
            ?: actions.firstOrNull { it.action == ResourceDisplayAction.Preview && status.exists }
            ?: actions.firstOrNull { it.action == ResourceDisplayAction.Edit }
    } else {
        null
    }
    val clickModifier = if (primaryAction == null) {
        Modifier
    } else {
        Modifier.clip(CardDefaults.shape).clickable(
            onClickLabel = primaryAction.action.label(),
            role = Role.Button,
            onClick = primaryAction.onClick,
        )
    }
    Card(
        modifier = modifier.fillMaxWidth().heightIn(min = 84.dp).then(clickModifier),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 84.dp)
                .padding(
                    start = 14.dp,
                    end = 4.dp,
                    top = if (inGrid) 8.dp else 12.dp,
                    bottom = if (inGrid) 8.dp else 12.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
            ) {
                Icon(
                    imageVector = visualKind.icon(),
                    contentDescription = null,
                    modifier = Modifier.padding(10.dp).size(22.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (inGrid) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!description.isNullOrBlank()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (status.exists || referenceCount != null) {
                    Text(
                        text = status.sizeText(referenceCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (status.exists && !status.isBundledCore) {
                        Text(
                            text = status.updatedAtText(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            ResourceFileStatusChip(
                text = stringResource(
                    if (status.exists) {
                        R.string.settings_resource_files_ready
                    } else {
                        R.string.settings_resource_files_missing
                    },
                ),
                ready = status.exists,
            )
            Box {
                when (updateState) {
                    ResourceFileUpdateDisplayState.Idle -> AsteriskOverflowMenuButton(
                        onClick = { menuExpanded = true },
                        contentDescription = stringResource(R.string.common_more_actions),
                        enabled = actionsEnabled,
                    )

                    ResourceFileUpdateDisplayState.Queued -> IconButton(
                        onClick = {},
                        enabled = false,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Timer,
                            contentDescription = stringResource(
                                R.string.settings_resource_file_update_queued,
                            ),
                        )
                    }

                    ResourceFileUpdateDisplayState.Running -> IconButton(
                        onClick = {},
                        enabled = false,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(20.dp)
                                .semantics { contentDescription = updatingDescription },
                            strokeWidth = 2.dp,
                        )
                    }
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    actions.forEach { entry ->
                        DropdownMenuItem(
                            text = { Text(entry.action.label()) },
                            leadingIcon = { Icon(entry.action.icon(), contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                entry.onClick()
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun ResourceVisualKind.icon(): ImageVector {
    return when (this) {
        ResourceVisualKind.Core -> Icons.Rounded.Memory
        ResourceVisualKind.RuleSet -> Icons.Rounded.Policy
        ResourceVisualKind.Cidr -> Icons.Rounded.Route
        ResourceVisualKind.Custom -> Icons.Rounded.Description
    }
}

private fun ResourceDisplayAction.icon(): ImageVector {
    return when (this) {
        ResourceDisplayAction.Update -> Icons.Rounded.Refresh
        ResourceDisplayAction.Replace -> Icons.Rounded.FileUpload
        ResourceDisplayAction.Restore -> Icons.Rounded.History
        ResourceDisplayAction.Edit -> Icons.Rounded.Edit
        ResourceDisplayAction.Preview -> Icons.Rounded.Visibility
        ResourceDisplayAction.Modify -> Icons.Rounded.Code
        ResourceDisplayAction.Delete -> Icons.Rounded.Delete
    }
}

@Composable
private fun ResourceDisplayAction.label(): String {
    return stringResource(
        when (this) {
            ResourceDisplayAction.Update -> R.string.common_update
            ResourceDisplayAction.Replace -> R.string.common_replace
            ResourceDisplayAction.Restore -> R.string.common_restore
            ResourceDisplayAction.Edit -> R.string.common_edit
            ResourceDisplayAction.Preview -> R.string.settings_resource_files_preview
            ResourceDisplayAction.Modify -> R.string.settings_resource_files_modify
            ResourceDisplayAction.Delete -> R.string.common_delete
        },
    )
}

@Composable
private fun ResourceFileStatusChip(text: String, ready: Boolean) {
    AsteriskInfoChip(
        text = text,
        tone = if (ready) AsteriskChipTone.Primary else AsteriskChipTone.Error,
    )
}

@Composable
internal fun CustomResourceFileEditorSheet(
    show: Boolean,
    nameState: TextFieldState,
    urlState: TextFieldState,
    reservedNames: Set<String>,
    onDismissRequest: () -> Unit,
    onSave: (name: String, url: String) -> Boolean,
) {
    var error by remember { mutableStateOf<CustomResourceDraftError?>(null) }
    AsteriskModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.settings_resource_files_custom_file),
        startAction = {
            AsteriskCancelButton(
                onClick = onDismissRequest,
            )
        },
        endAction = {
            AsteriskSaveButton(
                onClick = {
                    val validation = validateCustomResourceDraft(
                        name = nameState.text.toString(),
                        url = urlState.text.toString(),
                        reservedNames = reservedNames,
                    )
                    error = validation.error
                    if (validation.valid && onSave(validation.name, validation.url)) {
                        onDismissRequest()
                    }
                },
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .sheetBottomInsetPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            OutlinedTextField(
                state = nameState,
                label = { Text(stringResource(R.string.settings_resource_files_custom_name)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                isError = error == CustomResourceDraftError.InvalidName ||
                    error == CustomResourceDraftError.UnsupportedExtension ||
                    error == CustomResourceDraftError.DuplicateName,
                supportingText = error.nameErrorText(),
                shape = AsteriskShapeTokens.InnerContainer,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                state = urlState,
                label = { Text(stringResource(R.string.settings_resource_files_custom_url_optional)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                isError = error == CustomResourceDraftError.InvalidUrl,
                supportingText = if (error == CustomResourceDraftError.InvalidUrl) {
                    { Text(stringResource(R.string.settings_resource_files_custom_url_invalid)) }
                } else {
                    null
                },
                shape = AsteriskShapeTokens.InnerContainer,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun CustomResourceDraftError?.nameErrorText(): (@Composable () -> Unit)? {
    val text = when (this) {
        CustomResourceDraftError.InvalidName -> stringResource(R.string.settings_resource_files_custom_name_invalid)
        CustomResourceDraftError.UnsupportedExtension ->
            stringResource(R.string.settings_resource_files_custom_name_rule_set_required)
        CustomResourceDraftError.DuplicateName -> stringResource(R.string.settings_resource_files_custom_name_duplicate)
        else -> return null
    }
    return { Text(text) }
}

@Composable
private fun ResourceFileStatus.updatedAtText(): String {
    return stringResource(R.string.settings_resource_files_updated_at)
        .formatTemplate("time" to updatedAtMillis.toReadableDateTimeOrDash())
}

@Composable
private fun ResourceFileStatus.sizeText(referenceCount: Int?): String {
    val size = if (exists) sizeBytes.toReadableBytes(maxUnit = ReadableByteUnit.MiB) else "—"
    return if (referenceCount == null) {
        stringResource(R.string.settings_resource_files_size).formatTemplate("size" to size)
    } else {
        stringResource(R.string.settings_resource_files_size_and_references, size, referenceCount)
    }
}
