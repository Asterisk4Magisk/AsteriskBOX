// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import engine.singbox.config.SingBoxImportJson
import features.importing.ImportIssue
import features.importing.ImportIssueReason
import features.importing.ImportIssueSeverity
import features.importing.ImportLimitException
import features.importing.ImportOutcome
import features.importing.ImportStage
import features.importing.MaxImportBytes
import features.importing.requireImportTextWithinLimit
import features.outbound.model.ImportedSingBoxOutbound
import features.outbound.model.OutboundImportFormat
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import utils.decodePaddedBase64OrNull

/**
 * A single import entry point shared by QR code, clipboard, files and subscriptions.
 *
 * Payload decoding is intentionally performed before format detection. Detection order is stable:
 * sing-box JSON, Mihomo YAML, then conventional proxy URLs.
 */
internal object OutboundImportPipeline {
    suspend fun parseOutcome(
        content: String,
        jsonFormatter: SingBoxOutboundConfigFormatter,
        providerContext: MihomoProviderImportContext = MihomoProviderImportContext(),
    ): ImportOutcome<ImportedSingBoxOutbound> {
        require(content.isNotBlank()) { "Outbound import content is empty" }
        requireImportTextWithinLimit(content)
        val candidates = buildList {
            add(content.trim().removePrefix("\uFEFF"))
            decodeBase64Payload(content)?.let { decoded ->
                if (decoded !in this) add(decoded)
            }
        }
        candidates.forEach { candidate ->
            val element = runCatching { SingBoxImportJson.parseToJsonElement(candidate) }.getOrNull()
            // A JSON-formatted Mihomo node still needs port, transport and TLS conversion.
            if (element is JsonObject && element.looksLikeMihomoProxy()) return@forEach
            if (element is JsonObject && "outbounds" !in element && "type" !in element &&
                ("proxies" in element || "proxy-providers" in element)
            ) return@forEach
            if (element is JsonArray && element.isNotEmpty() &&
                element.all { it is JsonObject && it.looksLikeMihomoProxy() }
            ) return@forEach
            if (element is JsonObject || element is JsonArray) {
                return runCatching {
                    val parsed = SingBoxOutboundImporter.parseImportOutcome(element, jsonFormatter)
                    providerContext.options.fold(parsed) { result, options -> options.apply(result) }
                }.getOrElse { invalidJsonDocument() }
            }
            if (candidate.looksLikeJsonContainer()) {
                return MihomoYamlOutboundParser.parseOutcomeOrNull(candidate, jsonFormatter, providerContext)
                    ?: invalidJsonDocument()
            }
        }
        candidates.forEach { candidate ->
            MihomoYamlOutboundParser.parseOutcomeOrNull(candidate, jsonFormatter, providerContext)?.let { return it }
        }
        candidates.forEach { candidate ->
            ProxyUrlOutboundParser.parseOutcomeOrNull(candidate)?.let { parsed ->
                return providerContext.options.fold(parsed) { result, options -> options.apply(result) }
            }
        }
        throw IllegalArgumentException("No supported proxy outbounds found")
    }
}

private fun invalidJsonDocument() = invalidRecognizedOutboundDocument(
    format = OutboundImportFormat.JSON,
    message = "Invalid sing-box JSON import document",
)

private fun String.looksLikeJsonContainer(): Boolean {
    var trimmed = trimStart()
    while (trimmed.startsWith("//") || trimmed.startsWith("/*")) {
        val end = if (trimmed.startsWith("//")) trimmed.indexOf('\n') else {
            trimmed.indexOf("*/", 2).takeIf { it >= 0 }?.plus(2) ?: -1
        }
        if (end < 0) return false
        trimmed = trimmed.substring(end).trimStart()
    }
    if (trimmed.firstOrNull() == '{') return true
    if (trimmed.firstOrNull() != '[') return false
    val nextToken = trimmed.drop(1).firstOrNull { character -> !character.isWhitespace() }
        ?: return true
    return nextToken in setOf('{', '[', '"', ']', '-', 't', 'f', 'n') ||
        nextToken.isDigit()
}

internal fun invalidRecognizedOutboundDocument(
    format: OutboundImportFormat,
    message: String,
): ImportOutcome<ImportedSingBoxOutbound> = ImportOutcome(
    format = format,
    detectedCount = 0,
    accepted = emptyList(),
    issues = listOf(
        ImportIssue(
            reason = ImportIssueReason.INVALID_DOCUMENT,
            severity = ImportIssueSeverity.ERROR,
            stage = ImportStage.PARSE,
            message = message,
        ),
    ),
)

private fun decodeBase64Payload(content: String): String? {
    val compact = content.trim().filterNot(Char::isWhitespace)
    if (compact.length < 16 || !compact.matches(Regex("""[A-Za-z0-9_+/=-]+"""))) return null
    return decodeBase64ImportPayload(compact)?.takeIf { decoded ->
        decoded.isNotBlank() && decoded.count(Char::isISOControl) <= decoded.length / 20
    }
}

internal fun decodeBase64ImportPayload(
    value: String,
    maxDecodedBytes: Int = MaxImportBytes,
): String? {
    return value.decodePaddedBase64OrNull()?.let { decoded ->
        if (decoded.size > maxDecodedBytes) {
            throw ImportLimitException(
                reason = ImportIssueReason.INPUT_TOO_LARGE,
                message = "Decoded import content exceeds the allowed size",
            )
        }
        decoded.decodeToString()
    }
}

internal fun tooManyOutboundCandidates(
    format: OutboundImportFormat,
    detectedCount: Int,
): ImportOutcome<ImportedSingBoxOutbound> = ImportOutcome(
    format = format,
    detectedCount = detectedCount,
    accepted = emptyList(),
    issues = listOf(
        ImportIssue(
            reason = ImportIssueReason.TOO_MANY_CANDIDATES,
            severity = ImportIssueSeverity.ERROR,
            stage = ImportStage.PARSE,
            message = "Import contains too many outbound candidates",
        ),
    ),
)
