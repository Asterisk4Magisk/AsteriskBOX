// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ui.theme.AsteriskMotion

@Composable
internal fun ManagementCardGrid(
    contentPadding: PaddingValues,
    state: LazyGridState = rememberLazyGridState(),
    content: LazyGridScope.(multiColumn: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val direction = LocalLayoutDirection.current
        val gap = 12.dp
        val minimumWidth = 300.dp
        val multiColumn = with(LocalDensity.current) {
            val width = constraints.maxWidth -
                contentPadding.calculateLeftPadding(direction).roundToPx() -
                contentPadding.calculateRightPadding(direction).roundToPx()
            width >= minimumWidth.roundToPx() * 2 + gap.roundToPx()
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minimumWidth),
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(if (multiColumn) 10.dp else 12.dp),
        ) { content(multiColumn) }
    }
}

@Composable
internal fun ManagementCardContent(
    title: String,
    multiColumn: Boolean,
    menu: (@Composable () -> Unit)?,
    status: String? = null,
    footer: @Composable () -> Unit,
) {
    val titleStyle = if (multiColumn) {
        MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp)
    } else {
        MaterialTheme.typography.titleMedium
    }
    // Large fonts can scale the glyphs faster than the line height. Leave room for two CJK lines.
    val headingHeight = with(LocalDensity.current) {
        maxOf(titleStyle.lineHeight.toDp(), titleStyle.fontSize.toDp() * 1.4f) * 2
    }
    val padding = if (multiColumn) {
        PaddingValues(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 10.dp)
    } else {
        PaddingValues(start = 16.dp, top = 16.dp, end = if (menu != null) 56.dp else 16.dp, bottom = 16.dp)
    }
    Box(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding)
                .animateContentSize(AsteriskMotion.contentSize()),
            verticalArrangement = Arrangement.spacedBy(if (multiColumn) 6.dp else 12.dp),
        ) {
            // Reserve two lines above the chips, including the optional status.
            Column(
                Modifier
                    .heightIn(min = if (multiColumn) headingHeight else 0.dp)
                    .padding(end = if (multiColumn && menu != null) 38.dp else 0.dp),
            ) {
                Text(
                    text = title,
                    style = titleStyle,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (multiColumn) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (status != null) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            footer()
        }
        if (menu != null) {
            val alignment = if (multiColumn) Alignment.TopEnd else Alignment.CenterEnd
            Box(Modifier.align(alignment).padding(end = 4.dp)) { menu() }
        }
    }
}
