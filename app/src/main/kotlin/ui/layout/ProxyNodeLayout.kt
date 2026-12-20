// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package ui.layout

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal class ProxyNodeLayout(columns: Int, singleColumnSpacing: Dp = 12.dp) {
    val compact = columns > 1
    val rowSpacing = if (compact) 10.dp else singleColumnSpacing
    val columnSpacing = if (compact) 8.dp else singleColumnSpacing
    val topPadding = if (compact) 10.dp else 14.dp
    private val endPadding = 10.dp
    val cardPadding = PaddingValues(
        start = if (columns == 2) 12.dp else 10.dp,
        top = topPadding,
        end = endPadding,
        bottom = if (columns >= 3) 8.dp else 10.dp,
    )
    val chipPadding = if (columns >= 3) 4.dp else 6.dp
    val delaySlotHeight = 24.dp
    val delayEndPadding = when (columns) {
        1 -> 8.dp
        2 -> 2.dp
        else -> 0.dp
    }

    val selectedIconSize = 20.dp

    val titleStyle: TextStyle
        @Composable get() = if (compact) {
            MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp, lineHeight = 17.sp)
        } else {
            MaterialTheme.typography.titleMedium
        }

    // Split 14dp around the 24dp footer: 4/10dp in two columns, 6/8dp in three.
    fun cardHeight(titleLineHeight: Dp): Dp = if (compact) {
        maxOf(82.dp, topPadding + titleLineHeight * 2 + delaySlotHeight + 14.dp)
    } else {
        112.dp
    }

    fun selectedIconEndInset(titleLineHeight: Dp): Dp =
        (topPadding - endPadding + (titleLineHeight - selectedIconSize) / 2)
            .coerceAtLeast(0.dp)
}
