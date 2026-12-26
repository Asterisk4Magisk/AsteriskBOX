// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import app.R
import ui.theme.AsteriskMotion

@Composable
internal fun AsteriskNavigationRail(
    tabs: List<AsteriskNavigationTab>,
    expanded: Boolean,
    onToggle: () -> Unit,
    serviceAction: (@Composable () -> Unit)?,
) {
    val expansion by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = AsteriskMotion.spatial(),
        label = "navigation-rail-expansion",
    )
    val progress = expansion.coerceIn(0f, 1f)
    val safeInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Box(Modifier.fillMaxHeight().windowInsetsPadding(safeInsets.only(WindowInsetsSides.Start))) {
        Column(
            Modifier
                .width(lerp(80.dp, 240.dp, progress))
                .fillMaxHeight()
                .windowInsetsPadding(safeInsets.only(WindowInsetsSides.Vertical))
                .verticalScroll(rememberScrollState())
                .padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Keep the toggle in place as the power button moves from below it to the end.
            val actionTop = lerp(64.dp, 0.dp, progress)
            Box(Modifier.fillMaxWidth().height(if (serviceAction == null) 64.dp else 64.dp + actionTop)) {
                RailToggle(expanded, onToggle)
                if (serviceAction != null) {
                    Box(Modifier.align(Alignment.TopEnd).padding(top = actionTop, end = lerp(8.dp, 16.dp, progress))) {
                        serviceAction()
                    }
                }
            }
            Column(Modifier.selectableGroup()) {
                tabs.forEach { tab -> RailItem(tab, progress) }
            }
        }
        VerticalDivider(
            modifier = Modifier.align(Alignment.CenterEnd),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
    }
}

@Composable
private fun RailToggle(expanded: Boolean, onToggle: () -> Unit) {
    val label = stringResource(if (expanded) R.string.nav_collapse_sidebar else R.string.nav_expand_sidebar)
    IconButton(
        onClick = onToggle,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp).size(48.dp).semantics { contentDescription = label },
    ) {
        val color = LocalContentColor.current
        Canvas(Modifier.size(26.dp)) {
            val unit = size.width / 26f
            val stroke = 1.8f * unit
            drawRoundRect(
                color, Offset(2 * unit, 3 * unit), Size(22 * unit, 20 * unit),
                CornerRadius(5 * unit), style = Stroke(stroke),
            )
            val divider = if (layoutDirection == LayoutDirection.Ltr) 10 * unit else 16 * unit
            drawLine(color, Offset(divider, 3 * unit), Offset(divider, 23 * unit), stroke)
            val dot = if (layoutDirection == LayoutDirection.Ltr) 6 * unit else 20 * unit
            for (y in 8..18 step 5) drawCircle(color, unit, Offset(dot, y * unit))
        }
    }
}

@Composable
private fun RailItem(tab: AsteriskNavigationTab, progress: Float) {
    val color = navigationItemContentColor(tab.selected)
    val radius = 16.dp
    val margin = lerp(6.dp, 12.dp, progress)
    Layout(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = margin)
            .clip(RoundedCornerShape(radius))
            .asteriskNavigationSelection(tab.selected, cornerRadius = radius)
            .selectable(selected = tab.selected, role = Role.Tab, onClick = tab.onClick),
        content = {
            Icon(tab.icon, contentDescription = null, modifier = Modifier.size(26.dp), tint = color)
            Text(
                text = tab.label,
                style = lerp(MaterialTheme.typography.labelMedium, MaterialTheme.typography.titleMedium, progress),
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val icon = measurables[0].measure(loose)
        val iconCenter = (40.dp - margin).roundToPx()
        val labelStart = iconCenter + icon.width / 2 + 16.dp.roundToPx()
        val labelWidth = (width - lerp(0, labelStart + 14.dp.roundToPx(), progress)).coerceAtLeast(0)
        val label = measurables[1].measure(loose.copy(maxWidth = labelWidth))
        val gap = 4.dp.roundToPx()
        val stack = icon.height + gap + label.height
        val collapsedHeight = maxOf(76.dp.roundToPx(), stack + 16.dp.roundToPx())
        val expandedHeight = maxOf(56.dp.roundToPx(), label.height + 16.dp.roundToPx())
        val height = lerp(collapsedHeight, expandedHeight, progress)
        layout(width, height) {
            val top = (collapsedHeight - stack) / 2
            icon.placeRelative(
                iconCenter - icon.width / 2,
                lerp(top, (expandedHeight - icon.height) / 2, progress),
            )
            // Move the label clear of the icon before lifting it into the same row.
            val horizontal = (progress * 1.5f).coerceAtMost(1f)
            val vertical = (progress * 1.5f - 0.5f).coerceAtLeast(0f)
            label.placeRelative(
                lerp(iconCenter - label.width / 2, labelStart, horizontal),
                lerp(top + icon.height + gap, (expandedHeight - label.height) / 2, vertical),
            )
        }
    }
}
