// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.R
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import ui.layout.rememberRuleGridColumns
import ui.theme.AsteriskMotion
import ui.theme.AsteriskShapeTokens

@Composable
internal fun <T> RuleManagementGrid(
    rules: List<T>,
    ruleId: (T) -> Int,
    contentPadding: PaddingValues,
    onReorder: (List<Int>) -> Unit,
    settings: @Composable () -> Unit,
    extraHeader: (@Composable () -> Unit)? = null,
    emptyState: @Composable () -> Unit,
    card: @Composable (T, Boolean, Modifier) -> Unit,
) {
    val preview = rememberReorderPreview(
        items = rules,
        key = ruleId,
        itemIndexOffset = if (extraHeader == null) 1 else 2,
    ) { ids ->
        onReorder(ids)
        true
    }
    val gridState = rememberLazyGridState()
    val reorderableState = rememberReorderableLazyGridState(
        lazyGridState = gridState,
        scrollThresholdPadding = verticalReorderScrollThresholdPadding(contentPadding),
    ) { from, to -> preview.onMove(from.index, to.index) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(rememberRuleGridColumns(maxWidth, contentPadding)),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "settings", span = { GridItemSpan(maxLineSpan) }) { settings() }
            if (extraHeader != null) {
                item(key = "extra-header", span = { GridItemSpan(maxLineSpan) }) { extraHeader() }
            }
            if (rules.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) { emptyState() }
            } else {
                items(preview.items, key = ruleId, contentType = { "rule" }) { rule ->
                    ReorderableItem(
                        state = reorderableState,
                        key = ruleId(rule),
                        modifier = Modifier.fillMaxWidth(),
                        animateItemModifier = Modifier.animateItem(),
                    ) { isDragging ->
                        val dragHandle = Modifier
                            .fillMaxWidth()
                            .longPressReorderDragHandle(
                                scope = this,
                                enabled = rules.size > 1,
                                preview = preview,
                            )
                        card(rule, isDragging, dragHandle)
                    }
                }
            }
        }
    }
}

@Composable
internal fun RuleManagementEmptyState(
    icon: ImageVector,
    title: String,
    summary: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 240.dp)
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            text = summary,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
internal fun RuleManagementCard(
    title: String,
    summary: String,
    displayedEnabled: Boolean,
    enablePending: Boolean,
    isDragging: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    matches: @Composable () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val containerColor by animateColorAsState(
        targetValue = if (isDragging) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = AsteriskMotion.effects(),
        label = "rule-card-color",
    )
    val lift = animateDraggedCardLift(isDragging, label = "rule-card")
    Card(
        onClick = onEdit,
        modifier = modifier
            .heightIn(min = 120.dp)
            .draggedCardLift(lift, cornerRadius = AsteriskShapeTokens.ListCardRadius)
            .alpha(if (displayedEnabled) 1f else 0.68f),
        shape = AsteriskShapeTokens.ListCard,
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp)
                .padding(start = 18.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 14.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    matches()
                }
            }
            Switch(
                checked = displayedEnabled,
                onCheckedChange = if (enablePending) null else onEnabledChange,
            )
            Box {
                AsteriskOverflowMenuButton(
                    onClick = { menuExpanded = true },
                    contentDescription = stringResource(R.string.common_more),
                )
                EditDeleteDropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    onEdit = onEdit,
                    onDelete = onDelete,
                )
            }
        }
    }
}
