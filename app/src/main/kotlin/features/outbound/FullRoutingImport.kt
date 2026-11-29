// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound

import engine.singbox.config.parseSingBoxJson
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
