// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound

import app.AppState
import engine.singbox.config.parseSingBoxJson
import engine.singbox.config.builtInPolicyGroupTags
import engine.singbox.config.prepareFullRoutingProfile
import features.importing.ImportOutcome
import features.importing.requireImportCandidateCount
import features.importing.requireImportTextWithinLimit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import utils.stringOrNull

internal data class FullRoutingImport(
    val config: String,
    val outcome: ImportOutcome<ImportedSingBoxOutbound>,
)

// Detect complete profiles before the node-only parser can discard route and policy groups.
internal fun detectFullRoutingContent(content: String): String? {
    val trimmed = content.trim().removePrefix("\uFEFF")
    fun isProfile(candidate: String): Boolean {
        val root = runCatching { parseSingBoxJson(candidate) }.getOrNull() ?: return false
        return root["route"] is JsonObject && root["outbounds"] is JsonArray
    }
    if (trimmed.startsWith("{")) return trimmed.takeIf(::isProfile)
    val compact = trimmed.filterNot(Char::isWhitespace)
    if (compact.length < 16 || !compact.matches(Regex("[A-Za-z0-9_+/=-]+"))) return null
    val decoded = decodeBase64ImportPayload(compact) ?: return null
    return decoded.trim().removePrefix("\uFEFF").takeIf(::isProfile)
}

internal fun nativePolicyGroupTags(config: String): List<String> {
    if (config.isBlank()) return emptyList()
    val root = runCatching { parseSingBoxJson(config) }.getOrNull() ?: return emptyList()
    return (root["outbounds"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        .filter { it.stringOrNull("type") in setOf("selector", "urltest") }
        .mapNotNull { it.stringOrNull("tag")?.takeIf(String::isNotBlank) }
}

internal fun AppState.activeNativePolicyGroupTags(): List<String> =
    outboundGroups.firstOrNull { it.enabled && it.fullConfigImport && it.fullRoutingConfig.isNotBlank() }
        ?.let { nativePolicyGroupTags(it.fullRoutingConfig) } ?: builtInPolicyGroupTags(this)

// The editable node list is a convenience projection; never rewrite the native rule graph.
internal fun parseFullRoutingImport(content: String): FullRoutingImport {
    requireImportTextWithinLimit(content, 1024 * 1024)
    val profile = prepareFullRoutingProfile(parseSingBoxJson(content.trim().removePrefix("\uFEFF")))
    val outbounds = profile["outbounds"] as JsonArray
    requireImportCandidateCount(outbounds.size)
    val nodes = outbounds.mapIndexedNotNull { index, element ->
        val outbound = element as JsonObject
        val type = outbound.stringOrNull("type").orEmpty()
        if (type !in SupportedSingBoxProxyOutboundTypes) return@mapIndexedNotNull null
        val tag = outbound.stringOrNull("tag").orEmpty()
        ImportedSingBoxOutbound(
            sourceIndex = index,
            sourceTag = tag,
            remarks = tag,
            type = type,
            json = outbound.toString(),
        )
    }
    val encoded = profile.toString()
    requireImportTextWithinLimit(encoded, 1024 * 1024)
    return FullRoutingImport(
        config = encoded,
        outcome = ImportOutcome(
            format = OutboundImportFormat.JSON,
            detectedCount = nodes.size,
            accepted = nodes,
        ),
    )
}
