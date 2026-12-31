// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.subscription.runtime

import app.SubscriptionInfo
import features.importing.ImportStage
import features.importing.MaxImportErrorPreviewBytes
import features.importing.readImportUtf8WithinLimit
import features.importing.requireImportSizeWithinLimit
import features.importing.requireImportTextWithinLimit
import features.importing.sanitizeImportErrorPreview
import features.outbound.usecase.importer.MihomoProviderRequest
import features.outbound.usecase.importer.containsMihomoProviders
import features.subscription.decodeContentDispositionFilename
import features.subscription.hasSameSubscriptionOrigin
import features.subscription.isSubscriptionRedirect
import features.subscription.resolveSubscriptionRedirect
import features.subscription.resolveSubscriptionRequestHeaders
import features.subscription.toSubscriptionRequestUrl
import features.subscription.usecase.SubscriptionPreparation
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import kage.Age
import kage.crypto.x25519.X25519Identity
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import utils.encodeBase64
import utils.runCancellableHttpRequest

internal class AndroidSubscriptionPreparer(
    private val installationHwid: String,
) {
    suspend fun prepare(
        sourceUrl: String,
        userAgent: String,
        ageSecretKey: String,
        fetchOptions: AndroidSubscriptionFetchOptions,
        etag: String,
        lastModified: String,
    ): SubscriptionPreparation {
        var stage = ImportStage.DOWNLOAD
        return try {
            val downloaded = downloadSubscription(
                sourceUrl = sourceUrl,
                userAgent = userAgent,
                fetchOptions = fetchOptions,
                headers = resolveSubscriptionRequestHeaders(fetchOptions.requestHeaders) {
                    installationHwid
                }.mapValues { [_, value] -> listOf(value) },
                etag = etag,
                lastModified = lastModified,
            )
            if (downloaded !is SubscriptionPreparation.Success) return downloaded

            stage = ImportStage.DECRYPT
            withContext(Dispatchers.Default) {
                val content = requireImportTextWithinLimit(downloaded.content.decryptAgeIfNeeded(ageSecretKey))
                check(content.isNotBlank()) { "Configuration file is empty" }
                // A provider can change independently of the parent subscription's HTTP validators.
                if (containsMihomoProviders(content)) {
                    downloaded.copy(content = content, etag = "", lastModified = "")
                } else {
                    downloaded.copy(content = content)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            SubscriptionPreparation.Failure(stage, error)
        }
    }
}

internal suspend fun fetchMihomoProvider(
    request: MihomoProviderRequest,
    userAgent: String = DefaultUserAgent,
    fetchOptions: AndroidSubscriptionFetchOptions = AndroidSubscriptionFetchOptions(),
): String {
    val result = downloadSubscription(request.url, userAgent, fetchOptions, request.headers)
    return (result as? SubscriptionPreparation.Success)?.content
        ?: error("Provider returned no content")
}

private suspend fun downloadSubscription(
    sourceUrl: String,
    userAgent: String,
    fetchOptions: AndroidSubscriptionFetchOptions,
    headers: Map<String, List<String>>,
    etag: String = "",
    lastModified: String = "",
): SubscriptionPreparation {
    val proxy = fetchOptions.toHttpProxy()
    return try {
        runCancellableHttpRequest { track ->
            requestSubscription(track, sourceUrl, userAgent, proxy, etag, lastModified, headers)
        }
    } catch (error: Throwable) {
        // Disconnecting an in-flight request on cancellation can surface as an IOException.
        currentCoroutineContext().ensureActive()
        throw error
    }
}

private fun requestSubscription(
    track: (HttpURLConnection) -> Unit,
    sourceUrl: String,
    userAgent: String,
    proxy: AndroidSubscriptionProxy?,
    etag: String,
    lastModified: String,
    headers: Map<String, List<String>>,
): SubscriptionPreparation {
    var currentUrl = URI(sourceUrl)
    var currentHeaders = headers
    repeat(10) {
        val url = currentUrl.toSubscriptionRequestUrl()
        val connection = (
            if (proxy == null) url.openConnection() else url.openConnection(proxy.proxy)
        ) as HttpURLConnection
        try {
            track(connection)
            connection.instanceFollowRedirects = false
            connection.connectTimeout = ConnectTimeoutMillis
            connection.readTimeout = ReadTimeoutMillis
            connection.setRequestProperty("Accept", "application/json, text/plain, */*")
            connection.setRequestProperty("User-Agent", userAgent.ifBlank { DefaultUserAgent })
            etag.takeIf(String::isNotBlank)?.let { value ->
                connection.setRequestProperty("If-None-Match", value)
            }
            lastModified.takeIf(String::isNotBlank)?.let { value ->
                connection.setRequestProperty("If-Modified-Since", value)
            }
            proxy?.basicAuthorizationOrNull()?.let { authorization ->
                connection.setRequestProperty("Proxy-Authorization", authorization)
            }
            applySubscriptionRequestHeaders(connection, currentHeaders)
            val responseCode = connection.responseCode
            if (isSubscriptionRedirect(responseCode)) {
                val location = connection.getHeaderField("Location") ?: error("Redirect location missing")
                val nextUrl = resolveSubscriptionRedirect(currentUrl, location)
                if (!currentUrl.hasSameSubscriptionOrigin(nextUrl)) currentHeaders = emptyMap()
                currentUrl = nextUrl
                return@repeat
            }
            val subscriptionInfo = connection
                .getHeaderField(SubscriptionUserInfoHeader)
                .toSubscriptionInfo()
            val remoteName = decodeContentDispositionFilename(
                connection.getHeaderField(ContentDispositionHeader),
            )
            if (responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                return SubscriptionPreparation.NotModified(subscriptionInfo, remoteName)
            }
            if (responseCode !in 200..299) {
                // The server may echo request headers in its error response.
                val message = connection.takeIf { headers.isEmpty() }?.errorStream
                    ?.use { it.readUtf8Preview(MaxImportErrorPreviewBytes) }
                    ?.let(::sanitizeImportErrorPreview)
                    ?.trim()
                    .orEmpty()
                error(
                    buildString {
                        append("Subscription request failed: HTTP ")
                        append(responseCode)
                        if (message.isNotBlank()) append(" ($message)")
                    },
                )
            }
            requireImportSizeWithinLimit(connection.contentLengthLong)
            val responseEtag = connection.getHeaderField(EtagHeader).orEmpty().ifBlank { etag }
            val responseLastModified = connection.getHeaderField(LastModifiedHeader)
                .orEmpty().ifBlank { lastModified }
            val content = connection.inputStream.use(InputStream::readImportUtf8WithinLimit)
            return SubscriptionPreparation.Success(
                content = content,
                subscriptionInfo = subscriptionInfo,
                etag = responseEtag,
                lastModified = responseLastModified,
                remoteName = remoteName,
            )
        } finally {
            connection.disconnect()
        }
    }
    error("Too many subscription redirects")
}

private fun applySubscriptionRequestHeaders(
    connection: HttpURLConnection,
    headers: Map<String, List<String>>,
) {
    headers.forEach { [name, values] ->
        values.forEachIndexed { index, value ->
            if (index == 0) connection.setRequestProperty(name, value)
            else connection.addRequestProperty(name, value)
        }
    }
}

private fun AndroidSubscriptionProxy.basicAuthorizationOrNull(): String? {
    if (username.isBlank() && password.isBlank()) return null
    return "Basic ${"$username:$password".encodeBase64()}"
}

private fun String?.toSubscriptionInfo(): SubscriptionInfo {
    val values = orEmpty()
        .split(';')
        .mapNotNull { item ->
            val separator = item.indexOf('=')
            if (separator <= 0) return@mapNotNull null
            item.substring(0, separator).trim().lowercase() to
                item.substring(separator + 1).trim().toLongOrNull()
        }
        .toMap()
    return SubscriptionInfo(
        uploadBytes = values["upload"]?.coerceAtLeast(0L) ?: 0L,
        downloadBytes = values["download"]?.coerceAtLeast(0L) ?: 0L,
        totalBytes = values["total"]?.coerceAtLeast(0L) ?: 0L,
        expireAtSeconds = values["expire"]?.coerceAtLeast(0L) ?: 0L,
    )
}

private fun InputStream.readUtf8Preview(maxBytes: Int): String {
    val output = ByteArrayOutputStream(minOf(maxBytes, DefaultReadBufferBytes))
    val buffer = ByteArray(DefaultReadBufferBytes)
    var remaining = maxBytes
    while (remaining > 0) {
        val read = read(buffer, 0, minOf(buffer.size, remaining))
        if (read < 0) break
        output.write(buffer, 0, read)
        remaining -= read
    }
    return output.toString(StandardCharsets.UTF_8.name())
}

private fun String.decryptAgeIfNeeded(ageSecretKey: String): String {
    val key = ageSecretKey
        .lineSequence()
        .map(String::trim)
        .firstOrNull { line -> line.startsWith(AgeSecretKeyPrefix) }
        ?: return this
    val trimmed = trimStart()
    if (
        !trimmed.startsWith(AgeHeader) &&
        !trimmed.startsWith(ArmoredAgeHeader)
    ) {
        return this
    }
    val decrypted = ByteArrayOutputStream()
    Age.decryptStream(
        identities = listOf(X25519Identity.decode(key)),
        srcStream = ByteArrayInputStream(toByteArray(StandardCharsets.UTF_8)),
        dstStream = decrypted,
    )
    return decrypted.toString(StandardCharsets.UTF_8.name())
}

private const val SubscriptionUserInfoHeader = "subscription-userinfo"
private const val ContentDispositionHeader = "content-disposition"
private const val EtagHeader = "ETag"
private const val LastModifiedHeader = "Last-Modified"
private const val DefaultUserAgent = "sing-box"
private const val AgeSecretKeyPrefix = "AGE-SECRET-KEY-"
private const val AgeHeader = "age-encryption.org/v1"
private const val ArmoredAgeHeader = "-----BEGIN AGE ENCRYPTED FILE-----"
private const val ConnectTimeoutMillis = 15_000
private const val ReadTimeoutMillis = 30_000
private const val DefaultReadBufferBytes = 8 * 1024
