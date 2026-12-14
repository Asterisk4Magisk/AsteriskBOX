// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.group

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import app.OutboundGroupState
import app.OutboundGroupUpdateStatus
import app.R
import app.SubscriptionInfo
import ui.components.AsteriskActionButton
import ui.components.animateDraggedCardLift
import ui.components.draggedCardLift
import ui.theme.AsteriskMotion
import ui.theme.AsteriskShapeTokens
import utils.toReadableBytes
import utils.toReadableDateOrDash
import utils.toReadableDateTimeOrDash
import ui.icons.AsteriskIcons as Icons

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
