// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.list

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.R
import app.modes.OutboundListLayoutAuto
import app.modes.OutboundListLayoutDouble
import app.modes.OutboundListLayoutMultiple
import app.modes.OutboundListLayoutSingle
import app.modes.OutboundListSortDefault
import app.modes.OutboundListSortLatency
import app.modes.OutboundListSortName
import app.modes.OutboundListSortType
import ui.components.AsteriskDropdownMenuItem
import ui.theme.AsteriskMotion
import ui.icons.AsteriskIcons as Icons

private enum class OutboundOptionsMenuLevel {
    MAIN,
    LAYOUT,
    SORT,
    DELETE,
}

@Composable
internal fun OutboundOptionsMenu(
    layout: Int,
    sort: Int,
    pingRunning: Boolean,
    onPing: () -> Unit,
    onLayoutChange: (Int) -> Unit,
    onSortChange: (Int) -> Unit,
    toolsEnabled: Boolean,
    onCopyAllUrls: () -> Unit,
    onDeleteOutbounds: (OutboundBatchDeleteAction) -> Unit,
    onInteractionCountChange: (Int) -> Unit = {},
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    TrackOutboundInteraction(expanded, onInteractionCountChange)
    var level by rememberSaveable { mutableStateOf(OutboundOptionsMenuLevel.MAIN) }
    val dismissMenu = {
        expanded = false
        level = OutboundOptionsMenuLevel.MAIN
    }
    val layoutLabel = stringResource(
        when (layout) {
            OutboundListLayoutSingle -> R.string.outbound_option_layout_single
            OutboundListLayoutDouble -> R.string.outbound_option_layout_double
            OutboundListLayoutMultiple -> R.string.outbound_option_layout_multiple
            else -> R.string.outbound_option_layout_auto
        },
    )
    val sortLabel = stringResource(
        when (sort) {
            OutboundListSortName -> R.string.outbound_sort_remarks
            OutboundListSortLatency -> R.string.outbound_sort_latency
            OutboundListSortType -> R.string.outbound_sort_type
            else -> R.string.outbound_sort_original
        },
    )
    val menuSpatialMotion = AsteriskMotion.fastSpatial<IntOffset>()
    val menuSizeMotion = AsteriskMotion.fastSpatial<IntSize>()
    val menuEffectsMotion = AsteriskMotion.fastEffects<Float>()
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Rounded.MoreVert, stringResource(R.string.outbound_options))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = dismissMenu,
            modifier = Modifier.width(OutboundOptionsMenuWidth),
        ) {
            AnimatedContent(
                targetState = level,
                modifier = Modifier.fillMaxWidth(),
                transitionSpec = AsteriskMotion.horizontalSlideFade(
                    spatialSpec = menuSpatialMotion,
                    effectsSpec = menuEffectsMotion,
                    sizeSpec = menuSizeMotion,
                ) {
                    if (targetState == OutboundOptionsMenuLevel.MAIN) -1 else 1
                },
                contentAlignment = Alignment.TopStart,
                label = "outbound-options-level",
            ) { currentLevel ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    when (currentLevel) {
                        OutboundOptionsMenuLevel.MAIN -> {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.outbound_ping_group)) },
                                leadingIcon = {
                                    if (pingRunning) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    } else {
                                        Icon(Icons.Rounded.Speed, contentDescription = null)
                                    }
                                },
                                enabled = !pingRunning,
                                onClick = {
                                    dismissMenu()
                                    onPing()
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(stringResource(R.string.outbound_option_layout))
                                        Text(
                                            layoutLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                },
                                leadingIcon = {
                                    Icon(Icons.Rounded.ViewModule, contentDescription = null)
                                },
                                trailingIcon = {
                                    Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                                },
                                onClick = { level = OutboundOptionsMenuLevel.LAYOUT },
                            )
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(stringResource(R.string.outbound_sort))
                                        Text(
                                            sortLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = null)
                                },
                                trailingIcon = {
                                    Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                                },
                                onClick = { level = OutboundOptionsMenuLevel.SORT },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.outbound_copy_all_urls)) },
                                leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                                enabled = toolsEnabled,
                                onClick = {
                                    dismissMenu()
                                    onCopyAllUrls()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.outbound_delete_proxy_servers)) },
                                leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                                trailingIcon = { Icon(Icons.Rounded.ChevronRight, contentDescription = null) },
                                enabled = toolsEnabled,
                                onClick = { level = OutboundOptionsMenuLevel.DELETE },
                            )
                        }

                        OutboundOptionsMenuLevel.DELETE -> {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.outbound_delete_proxy_servers)) },
                                leadingIcon = { Icon(Icons.Rounded.ChevronLeft, contentDescription = null) },
                                onClick = { level = OutboundOptionsMenuLevel.MAIN },
                            )
                            HorizontalDivider()
                            OutboundBatchDeleteAction.entries.forEach { action ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(action.titleResource)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = when (action) {
                                                OutboundBatchDeleteAction.DUPLICATES -> Icons.Rounded.ContentCopy
                                                OutboundBatchDeleteAction.INVALID -> Icons.Rounded.ErrorOutline
                                                OutboundBatchDeleteAction.ALL -> Icons.Rounded.Delete
                                            },
                                            contentDescription = null,
                                        )
                                    },
                                    enabled = toolsEnabled,
                                    onClick = {
                                        dismissMenu()
                                        onDeleteOutbounds(action)
                                    },
                                )
                            }
                        }

                        OutboundOptionsMenuLevel.LAYOUT -> {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.outbound_option_layout)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.ChevronLeft, contentDescription = null)
                                },
                                onClick = { level = OutboundOptionsMenuLevel.MAIN },
                            )
                            HorizontalDivider()
                            listOf(
                                Triple(
                                    OutboundListLayoutAuto,
                                    R.string.outbound_option_layout_auto,
                                    Icons.Rounded.AutoAwesome,
                                ),
                                Triple(
                                    OutboundListLayoutSingle,
                                    R.string.outbound_option_layout_single,
                                    Icons.Rounded.ViewAgenda,
                                ),
                                Triple(
                                    OutboundListLayoutDouble,
                                    R.string.outbound_option_layout_double,
                                    Icons.Rounded.ViewColumn,
                                ),
                                Triple(
                                    OutboundListLayoutMultiple,
                                    R.string.outbound_option_layout_multiple,
                                    Icons.Rounded.GridView,
                                ),
                            ).forEach { (value, label, _) ->
                                AsteriskDropdownMenuItem(
                                    text = stringResource(label),
                                    selected = layout == value,
                                    onClick = {
                                        dismissMenu()
                                        onLayoutChange(value)
                                    },
                                )
                            }
                        }

                        OutboundOptionsMenuLevel.SORT -> {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.outbound_sort)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.ChevronLeft, contentDescription = null)
                                },
                                onClick = { level = OutboundOptionsMenuLevel.MAIN },
                            )
                            HorizontalDivider()
                            listOf(
                                Triple(
                                    OutboundListSortDefault,
                                    R.string.outbound_sort_original,
                                    Icons.AutoMirrored.Rounded.Sort,
                                ),
                                Triple(
                                    OutboundListSortName,
                                    R.string.outbound_sort_remarks,
                                    Icons.Rounded.SortByAlpha,
                                ),
                                Triple(
                                    OutboundListSortLatency,
                                    R.string.outbound_sort_latency,
                                    Icons.Rounded.Speed,
                                ),
                                Triple(
                                    OutboundListSortType,
                                    R.string.outbound_sort_type,
                                    Icons.Rounded.Tune,
                                ),
                            ).forEach { (value, label, _) ->
                                AsteriskDropdownMenuItem(
                                    text = stringResource(label),
                                    selected = sort == value,
                                    onClick = {
                                        dismissMenu()
                                        onSortChange(value)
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
internal fun OutboundMenuItem(
    text: String,
    icon: ImageVector?,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = {
            if (icon == null) {
                Spacer(Modifier.size(24.dp))
            } else {
                Icon(icon, contentDescription = null)
            }
        },
        enabled = enabled,
        onClick = onClick,
    )
}

private val OutboundOptionsMenuWidth = 224.dp
