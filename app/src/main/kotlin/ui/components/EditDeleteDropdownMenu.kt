// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.R
import ui.icons.AsteriskIcons as Icons

/**
 * The overflow menu of an editable list card: Edit, then [additionalItems], then Delete.
 * Choosing Edit or Delete dismisses the menu before running the action.
 */
@Composable
internal fun EditDeleteDropdownMenu(
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    showDividerBeforeDelete: Boolean = true,
    additionalItems: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    val dismiss = { expanded = false }
    Box {
        AsteriskOverflowMenuButton(
            onClick = { expanded = true },
            contentDescription = stringResource(R.string.common_more),
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = dismiss,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_edit)) },
                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                onClick = {
                    dismiss()
                    onEdit()
                },
            )
            additionalItems(dismiss)
            if (showDividerBeforeDelete) {
                HorizontalDivider()
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_delete)) },
                leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                onClick = {
                    dismiss()
                    onDelete()
                },
            )
        }
    }
}
