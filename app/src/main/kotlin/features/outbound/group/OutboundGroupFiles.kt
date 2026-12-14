// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.group

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.DefaultOutboundSubscriptionUserAgent
import features.importing.readImportUtf8WithinLimit
import features.subscription.SubscriptionInstallConfig
import features.subscription.parseSubscriptionDeepLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI

/**
 * Reads a picked file and derives a group name from it: the display name without its
 * extension, falling back to the URI's last segment so a file provider that publishes no
 * name still yields a usable group.
 */
internal data class GroupImportFile(
    val content: String,
    val groupName: String,
)

internal fun Context.readGroupImportFile(uri: Uri): GroupImportFile {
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
    } ?: throw IllegalArgumentException("Unable to open the import file")
    require(content.isNotBlank()) { "The import file is empty" }
    val groupName = displayName
        ?.substringBeforeLast('.', missingDelimiterValue = displayName)
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?: "Imported"
    return GroupImportFile(content = content, groupName = groupName)
}

/**
 * Turns scanned QR content into an install request. Hosted deep links are accepted as
 * they are; a bare http(s) link is treated as a plain sing-box subscription.
 * Anything else (a single node link, free text) is rejected.
 */
internal fun subscriptionInstallConfigFromScan(raw: String): SubscriptionInstallConfig? {
    parseSubscriptionDeepLink(raw)?.let { return it }
    val trimmed = raw.trim()
    if (trimmed.isBlank() || trimmed.any(Char::isWhitespace)) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) return null
    return SubscriptionInstallConfig(
        name = "",
        url = trimmed,
        userAgent = DefaultOutboundSubscriptionUserAgent,
    )
}

/** Writes a group's share links into the `text/plain` document the user picked. */
internal suspend fun Context.writeOutboundShareDocument(uri: Uri, content: String) {
    withContext(Dispatchers.IO) {
        val stream = contentResolver.openOutputStream(uri)
            ?: error("Unable to open the outbound share document")
        stream.bufferedWriter(Charsets.UTF_8).use { writer -> writer.write(content) }
    }
}
