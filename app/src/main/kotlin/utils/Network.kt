// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package utils

import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

private val HttpHeaderName = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")

internal fun String.isHttpHeaderName(): Boolean = HttpHeaderName.matches(this)

internal fun String.isHttpHeaderValue(): Boolean = none { it == '\r' || it == '\n' || it == '\u0000' }

private val HttpStatus = Regex("""(?i)\bHTTP\s+(\d{3})\b""")

internal fun Throwable.isTransientDownloadFailure(): Boolean =
    isTransientConnectionFailure() ||
        HttpStatus.find(message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.let(::isRetryableHttpStatus) == true

private fun Throwable.isTransientConnectionFailure(): Boolean =
    this is SocketException || this is SocketTimeoutException || this is UnknownHostException

private fun isRetryableHttpStatus(code: Int): Boolean =
    code == 408 || code == 429 || code in 500..599

/** Disconnect blocking HTTP I/O when its owning coroutine is cancelled. */
internal suspend fun <T> runCancellableHttpRequest(
    block: (track: (HttpURLConnection) -> Unit) -> T,
): T = withContext(Dispatchers.IO) {
    coroutineScope {
        val connection = AtomicReference<HttpURLConnection?>()
        val owner = coroutineContext
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                connection.getAndSet(null)?.disconnect()
            }
        }
        try {
            owner.ensureActive()
            block { active ->
                connection.set(active)
                if (!owner.isActive) {
                    connection.getAndSet(null)?.disconnect()
                    owner.ensureActive()
                }
            }
        } finally {
            cancellation.cancel()
        }
    }
}
