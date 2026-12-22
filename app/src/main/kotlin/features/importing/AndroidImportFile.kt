// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.importing

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns

internal data class ImportFile(
    val content: String,
    val displayName: String?,
)

internal fun Context.readImportFile(uri: Uri, openErrorMessage: String? = null): ImportFile {
    val displayName = runCatching {
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    }.getOrNull()
        ?.takeIf(String::isNotBlank)
        ?: uri.lastPathSegment
    val content = contentResolver.openInputStream(uri)?.use { input ->
        input.readImportUtf8WithinLimit()
    } ?: throw IllegalArgumentException(openErrorMessage)
    return ImportFile(content, displayName)
}
