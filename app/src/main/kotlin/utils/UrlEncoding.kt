// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package utils

import java.net.URLDecoder
import java.net.URLEncoder

internal fun String.decodeUrlComponentPreservingPlus(): String {
    return runCatching {
        decodeUrlComponentPreservingPlusStrict()
    }.getOrElse { this }
}

/** Decode a URL component once; malformed percent escapes remain an error to strict importers. */
internal fun String.decodeUrlComponentPreservingPlusStrict(): String =
    URLDecoder.decode(replace("+", "%2B"), Charsets.UTF_8.name())

/** Percent-encode one URL component; a space becomes `%20`, never `+`. */
internal fun String.encodeUrlComponent(): String =
    URLEncoder.encode(this, Charsets.UTF_8.name()).replace("+", "%20")

/** Keep order and repeated keys. Only the first '=' separates a name from its value. */
internal fun parseUrlQueryPairs(
    rawQuery: String?,
    decode: (String) -> String = String::decodeUrlComponentPreservingPlus,
): List<Pair<String, String>> {
    if (rawQuery.isNullOrBlank()) return emptyList()
    return rawQuery.split('&').map { part ->
        decode(part.substringBefore('=')) to decode(part.substringAfter('=', ""))
    }
}

/** Try aliases in order, using the first occurrence of each case-insensitive name. */
internal fun Map<String, List<String>>.param(vararg names: String): String =
    names.firstNotNullOfOrNull { name ->
        entries.firstOrNull { entry -> entry.key.equals(name, ignoreCase = true) }
            ?.value
            ?.firstOrNull()
            ?.takeIf(String::isNotBlank)
    }.orEmpty()
