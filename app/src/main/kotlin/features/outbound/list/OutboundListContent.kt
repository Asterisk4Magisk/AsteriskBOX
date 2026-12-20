// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.list

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.OutboundState
import app.R
import features.outbound.runtime.OutboundPingRuntimeState
import features.outbound.share.OutboundShareAction
import features.outbound.share.OutboundShareUrlResult
import sh.calvin.reorderable.ReorderableItem
import ui.components.longPressReorderDragHandle
import ui.components.rememberAsteriskReorderableLazyGridState
import ui.components.verticalReorderScrollThresholdPadding
import ui.layout.ProxyNodeLayout
import androidx.compose.foundation.lazy.grid.items as gridItems
import ui.icons.AsteriskIcons as Icons

@Composable
internal fun OutboundPage(
    outbounds: List<OutboundListItem>,
    contentPadding: PaddingValues,
    dragScrollThresholdBottomPadding: androidx.compose.ui.unit.Dp,
    hasQuery: Boolean,
    columns: Int,
    reorderEnabled: Boolean,
    pingState: OutboundPingRuntimeState,
    onMove: (fromIndex: Int, toIndex: Int) -> Unit,
    onDragStarted: () -> Unit,
    onDragStopped: () -> Unit,
    onEdit: (OutboundState) -> Unit,
    onShare: (OutboundState, OutboundShareAction, OutboundShareUrlResult) -> Unit,
    onPing: (OutboundState) -> Unit,
    onDelete: (OutboundState) -> Unit,
    onInteractionCountChange: (Int) -> Unit = {},
) {
    val gridState = rememberLazyGridState()
    val layout = remember(columns) { ProxyNodeLayout(columns, singleColumnSpacing = OutboundGridSpacingDp.dp) }
    val reorderableState = rememberAsteriskReorderableLazyGridState(
        lazyGridState = gridState,
        itemCount = outbounds.size,
        scrollThresholdPadding = verticalReorderScrollThresholdPadding(
            contentPadding = contentPadding,
            bottomPadding = dragScrollThresholdBottomPadding,
        ),
        onMove = onMove,
    )
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(layout.rowSpacing),
        horizontalArrangement = Arrangement.spacedBy(layout.columnSpacing),
    ) {
        if (outbounds.isEmpty()) {
            item(
                key = "empty",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = OutboundEmptyStateMinHeight)
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = if (hasQuery) Icons.Rounded.SearchOff else Icons.Rounded.Router,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(48.dp),
                    )
                    Text(
                        text = stringResource(
                            if (hasQuery) R.string.outbound_search_empty else R.string.outbound_empty,
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    Text(
                        text = stringResource(
                            if (hasQuery) R.string.outbound_search_empty_summary
                            else R.string.outbound_empty_summary,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        } else {
            gridItems(
                items = outbounds,
                key = OutboundListItem::id,
                contentType = { "outbound" },
            ) { item ->
                val outbound = item.outbound
                ReorderableItem(
                    state = reorderableState.reorderableState,
                    key = outbound.id,
                    enabled = reorderEnabled,
                    modifier = Modifier.fillMaxWidth(),
                    animateItemModifier = Modifier.animateItem(),
                ) { isDragging ->
                    OutboundCard(
                        onInteractionCountChange = onInteractionCountChange,
                        item = item,
                        layout = layout,
                        pingState = pingState,
                        isDragging = isDragging && reorderEnabled,
                        onEdit = { onEdit(outbound) },
                        onShare = { action, result -> onShare(outbound, action, result) },
                        onPing = { onPing(outbound) },
                        onDelete = { onDelete(outbound) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .longPressReorderDragHandle(
                                scope = this,
                                enabled = reorderEnabled && outbounds.size > 1,
                                state = reorderableState,
                                onDragStarted = onDragStarted,
                                onDragStopped = onDragStopped,
                            ),
                    )
                }
            }
        }
    }
}

private val OutboundEmptyStateMinHeight = 320.dp
