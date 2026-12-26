// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.subscription.runtime

import features.subscription.hasSameSubscriptionOrigin
import features.subscription.isSubscriptionRedirect
import features.subscription.resolveSubscriptionRedirect
import features.subscription.toSubscriptionRequestUrl

import features.subscription.resolveSubscriptionRequestHeaders
import app.SubscriptionInfo
import engine.singbox.config.SingBoxConfigChecker
import engine.singbox.config.encodeSingBoxJson
import engine.singbox.config.parseSingBoxJson
import features.outbound.usecase.importer.MihomoProviderRequest
import features.outbound.usecase.importer.containsMihomoProviders
import features.importing.MaxImportErrorPreviewBytes
import features.importing.readImportUtf8WithinLimit
import features.importing.requireImportSizeWithinLimit
import features.importing.requireImportTextWithinLimit
import features.importing.sanitizeImportErrorPreview
import features.subscription.usecase.SubscriptionSyncStage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import features.subscription.decodeContentDispositionFilename
import utils.encodeBase64
import utils.runCancellableHttpRequest
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import kage.Age
import kage.crypto.x25519.X25519Identity
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal sealed interface AndroidSubscriptionPreparation {
    data class Success(
        val content: String,
        val subscriptionInfo: SubscriptionInfo,
        val etag: String = "",
        val lastModified: String = "",
        val remoteName: String? = null,
    ) : AndroidSubscriptionPreparation

    data class NotModified(
        val subscriptionInfo: SubscriptionInfo,
        val etag: String,
        val lastModified: String,
        val remoteName: String? = null,
    ) : AndroidSubscriptionPreparation

    data class Failure(
        val stage: SubscriptionSyncStage,
        val error: Throwable,
        val content: String? = null,
        val subscriptionInfo: SubscriptionInfo? = null,
        val etag: String = "",
        val lastModified: String = "",
        val remoteName: String? = null,
    ) : AndroidSubscriptionPreparation
}

internal class AndroidSubscriptionPreparer(
    private val installationHwid: String,
) {
    suspend fun fetchProvider(
        request: MihomoProviderRequest,
        userAgent: String,
        fetchOptions: AndroidSubscriptionFetchOptions,
    ): String = fetchMihomoProvider(request, userAgent, fetchOptions)

    suspend fun prepare(
        sourceContent: String?,
        sourceUrl: String,
        userAgent: String,
        ageSecretKey: String,
        fetchOptions: AndroidSubscriptionFetchOptions,
        etag: String = "",
        lastModified: String = "",
        verifyConfiguration: Boolean = true,
        onStage: (SubscriptionSyncStage) -> Unit = {},
    ): AndroidSubscriptionPreparation {
        var stage = if (sourceContent == null) {
            SubscriptionSyncStage.Downloading
        } else {
            SubscriptionSyncStage.Decrypting
        }
        var downloaded: DownloadedSubscription? = null
        var downloadedRawName: String? = null
        var decryptedContent: String? = null
        return try {
            val source = if (sourceContent == null) {
                onStage(SubscriptionSyncStage.Downloading)
                stage = SubscriptionSyncStage.Downloading
                val proxy = fetchOptions.toHttpProxy()
                runCancellableHttpRequest { track ->
                    downloadSubscription(
                        track = track,
                        sourceUrl = sourceUrl,
                        userAgent = userAgent,
                        headers = resolveSubscriptionRequestHeaders(
                            fetchOptions.requestHeaders,
                            { installationHwid },
                        ).mapValues { [_, value] -> listOf(value) },
                        proxy = proxy,
                        etag = etag,
                        lastModified = lastModified,
                    )
                }.also { result ->
                    downloaded = result
                    if (result is DownloadedSubscription.NotModified) {
                        return AndroidSubscriptionPreparation.NotModified(
                            subscriptionInfo = result.subscriptionInfo,
                            etag = result.etag,
                            lastModified = result.lastModified,
                            remoteName = result.remoteName,
                        )
                    }
                }.let { result ->
                    downloadedRawName = (result as DownloadedSubscription.Content).remoteName
                    result.content
                }
            } else {
                requireImportTextWithinLimit(sourceContent)
            }

            onStage(SubscriptionSyncStage.Decrypting)
            stage = SubscriptionSyncStage.Decrypting
            decryptedContent = withContext(Dispatchers.Default) {
                requireImportTextWithinLimit(source.decryptAgeIfNeeded(ageSecretKey))
            }.takeIf(String::isNotBlank)
                ?: error("Configuration file is empty")

            if (verifyConfiguration) {
                onStage(SubscriptionSyncStage.Verifying)
                stage = SubscriptionSyncStage.Verifying
                decryptedContent = withContext(Dispatchers.Default) {
                    val root = parseSingBoxJson(decryptedContent)
                    val normalized = encodeSingBoxJson(root)
                    SingBoxConfigChecker.check(root, normalized)
                    normalized
                }
            }

            val hasProviders = !verifyConfiguration && containsMihomoProviders(decryptedContent)

            AndroidSubscriptionPreparation.Success(
                content = decryptedContent,
                subscriptionInfo = downloaded?.subscriptionInfo ?: SubscriptionInfo(),
                etag = if (hasProviders) "" else downloaded?.etag.orEmpty(),
                lastModified = if (hasProviders) "" else downloaded?.lastModified.orEmpty(),
                remoteName = downloadedRawName,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            AndroidSubscriptionPreparation.Failure(
                stage = stage,
                error = error,
                content = decryptedContent,
                subscriptionInfo = downloaded?.subscriptionInfo,
                etag = downloaded?.etag.orEmpty(),
                lastModified = downloaded?.lastModified.orEmpty(),
                remoteName = downloadedRawName,
            )
        }
        }
}

internal suspend fun fetchMihomoProvider(
    request: MihomoProviderRequest,
    userAgent: String = DefaultUserAgent,
    fetchOptions: AndroidSubscriptionFetchOptions = AndroidSubscriptionFetchOptions(),
): String {
    val proxy = fetchOptions.toHttpProxy()
    return runCancellableHttpRequest { track ->
        val result = downloadSubscription(
            track, request.url, userAgent,
            proxy,
            etag = "", lastModified = "", headers = request.headers,
        )
        (result as? DownloadedSubscription.Content)?.content
            ?: error("Provider returned no content")
    }
}

private sealed interface DownloadedSubscription {
    val subscriptionInfo: SubscriptionInfo
    val etag: String
    val lastModified: String

    data class Content(
        val content: String,
        override val subscriptionInfo: SubscriptionInfo,
        override val etag: String,
        override val lastModified: String,
        val remoteName: String? = null,
    ) : DownloadedSubscription

    data class NotModified(
        override val subscriptionInfo: SubscriptionInfo,
        override val etag: String,
        override val lastModified: String,
        val remoteName: String? = null,
    ) : DownloadedSubscription
}

private fun downloadSubscription(
    track: (HttpURLConnection) -> Unit,
    sourceUrl: String,
    userAgent: String,
    proxy: AndroidSubscriptionProxy?,
    etag: String,
    lastModified: String,
    headers: Map<String, List<String>>,
): DownloadedSubscription {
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
            val responseEtag = connection.getHeaderField(EtagHeader).orEmpty().ifBlank { etag }
            val responseLastModified = connection
                .getHeaderField(LastModifiedHeader)
                .orEmpty()
                .ifBlank { lastModified }
            val subscriptionInfo = connection
                .getHeaderField(SubscriptionUserInfoHeader)
                .toSubscriptionInfo()
            val remoteName = decodeContentDispositionFilename(
                connection.getHeaderField(ContentDispositionHeader),
            )
            if (responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                return DownloadedSubscription.NotModified(
                    subscriptionInfo = subscriptionInfo,
                    etag = responseEtag,
                    lastModified = responseLastModified,
                    remoteName = remoteName,
                )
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
            val content = connection.inputStream.use(InputStream::readImportUtf8WithinLimit)
            return DownloadedSubscription.Content(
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
