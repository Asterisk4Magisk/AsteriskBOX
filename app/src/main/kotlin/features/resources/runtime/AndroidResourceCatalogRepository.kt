// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.resources.runtime

import features.resources.ResourceCatalogEntry
import features.resources.ResourceCatalogSource
import features.resources.ResourceFileUpdateOptions
import java.net.HttpURLConnection
import java.net.URI
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

internal class AndroidResourceCatalogRepository {
    suspend fun load(
        source: ResourceCatalogSource,
        options: ResourceFileUpdateOptions,
    ): List<ResourceCatalogEntry> {
        val json = fetchCatalogText(source.apiUrl, options)
        return parseResourceCatalog(source, json)
    }

    private suspend fun fetchCatalogText(
        url: String,
        options: ResourceFileUpdateOptions,
    ): String = withContext(Dispatchers.IO) {
        val coroutineContext = currentCoroutineContext()
        options.withResourceProxy { proxy ->
            val connection = URI.create(url).toHttpConnection(proxy, GitHubTreeRequestHeaders)
            val cancellationHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
                if (cause is CancellationException) connection.disconnect()
            }
            try {
                connection.requireSuccessfulResponse()
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader -> reader.readText() }
            } finally {
                cancellationHandle?.dispose()
                connection.disconnect()
            }
        }
    }
}

private fun HttpURLConnection.requireSuccessfulResponse() {
    val code = responseCode
    if (code !in 200..299) error("HTTP $code")
}

private val GitHubTreeRequestHeaders = mapOf(
    "Accept" to "application/vnd.github+json",
    "X-GitHub-Api-Version" to "2026-03-10",
)
