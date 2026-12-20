// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.list

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.OutboundState
import app.R
import features.outbound.runtime.OutboundPingRuntimeState
import features.outbound.share.AvailableOutboundShareUrl
import features.outbound.share.OutboundShareAction
import features.outbound.share.OutboundShareUrlResult
import features.outbound.share.encodeOutboundShareUrl
import features.outbound.share.mieruClientShareUrl
import features.outbound.share.outboundShareActions
import features.singbox.displaySingBoxProtocolName
import ui.components.AsteriskExpressiveCard
import ui.components.AsteriskInfoChip
import ui.components.AsteriskOverflowMenuButton
import ui.components.OverflowMenuButtonSlotSize
import ui.components.animateDraggedCardLift
import ui.components.draggedCardLift
import ui.isInDarkTheme
import ui.layout.ProxyNodeLayout
import ui.theme.AsteriskMotion
import ui.theme.AsteriskShapeTokens
import ui.icons.AsteriskIcons as Icons

private enum class OutboundCardMenuLevel {
    MAIN,
    SHARE,
}

@Composable
internal fun OutboundCard(
    item: OutboundListItem,
    layout: ProxyNodeLayout,
    pingState: OutboundPingRuntimeState,
    isDragging: Boolean,
    onEdit: () -> Unit,
    onShare: (OutboundShareAction, OutboundShareUrlResult) -> Unit,
    onPing: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onInteractionCountChange: (Int) -> Unit = {},
) {
    TrackOutboundInteraction(isDragging, onInteractionCountChange)
    val outbound = item.outbound
    val compact = layout.compact
    val titleStyle = layout.titleStyle
    val titleLineHeight = with(LocalDensity.current) { titleStyle.lineHeight.toDp() }
    val labelStyle = if (compact) {
        MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 14.sp)
    } else {
        MaterialTheme.typography.labelSmall
    }
    val pinging = outbound.id in pingState.runningIds
    val shareUrlResult = remember(outbound.json, outbound.remarks) {
        encodeOutboundShareUrl(outbound.json, outbound.remarks)
    }
    val containerColor by animateColorAsState(
        targetValue = if (isDragging) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = AsteriskMotion.effects(),
        label = "outbound-card-color",
    )
    val lift = animateDraggedCardLift(isDragging, label = "outbound-drag")
    AsteriskExpressiveCard(
        onClick = onEdit,
        modifier = modifier
            .fillMaxWidth()
            .height(layout.cardHeight(titleLineHeight))
            .draggedCardLift(lift, cornerRadius = AsteriskShapeTokens.PageCardRadius),
        containerColor = containerColor,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(layout.cardPadding),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.padding(
                        top = if (compact) 0.dp else 2.dp,
                        // The compact button extends 36dp from the edge, including 10dp of card padding.
                        end = if (compact) 26.dp else OverflowMenuButtonSlotSize,
                    ),
                ) {
                    Text(
                        text = outbound.remarks.ifBlank { outbound.type },
                        style = titleStyle,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = if (compact) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    item.endpointSummary?.takeUnless { compact }?.let { summary ->
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (compact) 24.dp else 28.dp)
                        .padding(end = layout.delayEndPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    AsteriskInfoChip(
                        text = outbound.type.displaySingBoxProtocolName(compact = compact),
                        modifier = Modifier.weight(1f, fill = false),
                        horizontalPadding = layout.chipPadding,
                        textStyle = labelStyle,
                    )
                    OutboundPingStatus(
                        latencyMillis = item.pingLatencyMillis(pingState),
                        pinging = pinging,
                        textStyle = if (compact) labelStyle else MaterialTheme.typography.labelMedium,
                    )
                }
            }
            OutboundCardMenu(
                modifier = Modifier.align(Alignment.TopEnd),
                compact = compact,
                buttonModifier = if (compact) {
                    Modifier.offset(
                        x = 4.dp,
                        y = layout.topPadding + titleLineHeight / 2 - OverflowMenuButtonSlotSize / 2,
                    )
                } else {
                    Modifier.offset(x = 2.dp, y = 2.dp)
                },
                onInteractionCountChange = onInteractionCountChange,
                pingEnabled = item.pingHost != null && !pinging,
                shareUrlResult = shareUrlResult,
                outbound = outbound,
                onEdit = onEdit,
                onShare = onShare,
                onPing = onPing,
                onDelete = onDelete,
            )
        }
    }
}

@Composable
private fun OutboundCardMenu(
    compact: Boolean,
    pingEnabled: Boolean,
    shareUrlResult: OutboundShareUrlResult,
    outbound: OutboundState,
    onEdit: () -> Unit,
    onShare: (OutboundShareAction, OutboundShareUrlResult) -> Unit,
    onPing: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    buttonModifier: Modifier = Modifier,
    onInteractionCountChange: (Int) -> Unit = {},
) {
    var menuExpanded by remember { mutableStateOf(false) }
    TrackOutboundInteraction(menuExpanded, onInteractionCountChange)
    var level by remember { mutableStateOf(OutboundCardMenuLevel.MAIN) }
    val dismissMenu = {
        menuExpanded = false
        level = OutboundCardMenuLevel.MAIN
    }
    val menuSpatialMotion = AsteriskMotion.fastSpatial<IntOffset>()
    val menuSizeMotion = AsteriskMotion.fastSpatial<IntSize>()
    val menuEffectsMotion = AsteriskMotion.fastEffects<Float>()
    Box(modifier = modifier) {
        AsteriskOverflowMenuButton(
            onClick = { menuExpanded = true },
            contentDescription = stringResource(R.string.common_more),
            modifier = buttonModifier,
            compact = compact,
        )
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = dismissMenu,
            modifier = Modifier.width(OutboundCardMenuWidth),
        ) {
            AnimatedContent(
                targetState = level,
                modifier = Modifier.fillMaxWidth(),
                transitionSpec = AsteriskMotion.horizontalSlideFade(
                    spatialSpec = menuSpatialMotion,
                    effectsSpec = menuEffectsMotion,
                    sizeSpec = menuSizeMotion,
                ) {
                    if (targetState == OutboundCardMenuLevel.MAIN) -1 else 1
                },
                contentAlignment = Alignment.TopStart,
                label = "outbound-card-menu-level",
            ) { currentLevel ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    when (currentLevel) {
                        OutboundCardMenuLevel.MAIN -> {
                            OutboundMenuItem(
                                text = stringResource(R.string.outbound_ping),
                                icon = Icons.Rounded.Speed,
                                enabled = pingEnabled,
                                onClick = {
                                    dismissMenu()
                                    onPing()
                                },
                            )
                            HorizontalDivider()
                            OutboundMenuItem(
                                text = stringResource(R.string.common_edit),
                                icon = Icons.Rounded.Edit,
                                onClick = {
                                    dismissMenu()
                                    onEdit()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.common_share)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Link, contentDescription = null)
                                },
                                trailingIcon = {
                                    Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                                },
                                onClick = { level = OutboundCardMenuLevel.SHARE },
                            )
                            OutboundMenuItem(
                                text = stringResource(R.string.common_delete),
                                icon = Icons.Rounded.Delete,
                                onClick = {
                                    dismissMenu()
                                    onDelete()
                                },
                            )
                        }

                        OutboundCardMenuLevel.SHARE -> {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.common_share)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.ChevronLeft, contentDescription = null)
                                },
                                onClick = { level = OutboundCardMenuLevel.MAIN },
                            )
                            HorizontalDivider()
                            if (outbound.type == "mieru") {
                                remember(outbound.json, outbound.remarks) {
                                    mieruClientShareUrl(outbound.json, outbound.remarks)
                                }?.let { fullUrl ->
                                    OutboundMenuItem(
                                        text = stringResource(R.string.outbound_share_mieru_full_url),
                                        icon = Icons.Rounded.Link,
                                        onClick = {
                                            dismissMenu()
                                            onShare(OutboundShareAction.URL, AvailableOutboundShareUrl(fullUrl))
                                        },
                                    )
                                }
                            }
                            outboundShareActions(shareUrlResult).forEach { action ->
                                val label = when (action) {
                                    OutboundShareAction.QR_CODE -> R.string.outbound_share_qr
                                    OutboundShareAction.URL -> R.string.outbound_share_url
                                    OutboundShareAction.JSON -> R.string.outbound_share_json
                                }
                                val icon = when (action) {
                                    OutboundShareAction.QR_CODE -> Icons.Rounded.QrCodeScanner
                                    OutboundShareAction.URL -> Icons.Rounded.Link
                                    OutboundShareAction.JSON -> Icons.Rounded.ContentCopy
                                }
                                OutboundMenuItem(
                                    text = stringResource(label),
                                    icon = icon,
                                    onClick = {
                                        dismissMenu()
                                        onShare(action, shareUrlResult)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OutboundPingStatus(
    latencyMillis: Long?,
    pinging: Boolean,
    textStyle: TextStyle,
) {
    if (pinging) {
        val description = stringResource(R.string.outbound_ping_running)
        CircularProgressIndicator(
            modifier = Modifier
                .size(18.dp)
                .semantics { contentDescription = description },
            strokeWidth = 2.dp,
        )
        return
    }
    latencyMillis ?: return
    Text(
        text = if (latencyMillis >= 0L) {
            stringResource(R.string.outbound_ping_latency, latencyMillis)
        } else {
            stringResource(R.string.outbound_ping_failed)
        },
        style = textStyle,
        fontWeight = FontWeight.Medium,
        color = outboundPingColor(latencyMillis),
        maxLines = 1,
    )
}

@Composable
private fun outboundPingColor(latencyMillis: Long): Color {
    val darkTheme = isInDarkTheme()
    return when {
        latencyMillis < 0L -> if (darkTheme) Color(0xFFF12522) else Color(0xFFE94634)
        latencyMillis < 100L -> if (darkTheme) Color(0xFF6BD58A) else Color(0xFF128A3C)
        latencyMillis < 200L -> if (darkTheme) Color(0xFFFFC857) else Color(0xFFD18A00)
        latencyMillis < 300L -> if (darkTheme) Color(0xFFFF9B63) else Color(0xFFE06400)
        else -> if (darkTheme) Color(0xFFF12522) else Color(0xFFE94634)
    }
}

private val OutboundCardMenuWidth = 224.dp
