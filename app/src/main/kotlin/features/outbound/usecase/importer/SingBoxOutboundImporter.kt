// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import app.isManagedSingBoxTag
import engine.singbox.config.SingBoxDeprecatedConfigValidator
import engine.singbox.config.SingBoxJson
import engine.singbox.config.normalizedOutboundOptions
import engine.singbox.plugin.invalidSudokuField
import engine.singbox.plugin.normalizedVlessTransport
import engine.singbox.plugin.withPreferredVlessImportFlow
import features.importing.ImportIssue
import features.importing.ImportIssueReason
import features.importing.ImportIssueSeverity
import features.importing.ImportMutation
import features.importing.ImportMutationCode
import features.importing.ImportOutcome
import features.importing.ImportStage
import features.importing.importParseError
import features.importing.requireImportCandidateCount
import features.outbound.model.ImportedSingBoxOutbound
import features.outbound.model.OutboundImportFormat
import features.outbound.model.SupportedSingBoxProxyOutboundTypes
import features.outbound.model.asOutboundConfig
import features.outbound.model.withHysteria2ChromeParrotDefault
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import utils.stringOrNull

internal object SingBoxOutboundImporter {
    fun parseImportOutcome(
        element: JsonElement,
        formatter: SingBoxOutboundConfigFormatter,
    ): ImportOutcome<ImportedSingBoxOutbound> {
        val mutations = mutableListOf<ImportMutation>()
        val outbounds = when (element) {
            is JsonObject -> {
                if ("outbounds" in element) {
                    element.keys
                        .filterNot { key -> key == "outbounds" }
                        .forEach { _ ->
                            mutations += ImportMutation(
                                code = ImportMutationCode.IGNORED_SECTION,
                                message = "Ignored a top-level sing-box section",
                            )
                        }
                    element["outbounds"] as? JsonArray
                        ?: throw IllegalArgumentException(
                            "sing-box configuration must contain an outbounds array",
                        )
                } else {
                    JsonArray(listOf(element))
                }
            }
            is JsonArray -> element
            else -> throw IllegalArgumentException("Outbound import must be a JSON object or array")
        }
        val issues = mutableListOf<ImportIssue>()
        try {
            requireImportCandidateCount(outbounds.size)
        } catch (_: IllegalArgumentException) {
            return ImportOutcome(
                format = OutboundImportFormat.JSON,
                detectedCount = outbounds.size,
                accepted = emptyList(),
                issues = listOf(
                    ImportIssue(
                        reason = ImportIssueReason.TOO_MANY_CANDIDATES,
                        severity = ImportIssueSeverity.ERROR,
                        stage = ImportStage.PARSE,
                        message = "Import contains too many outbound candidates",
                    ),
                ),
                mutations = mutations,
            )
        }
        var ignoredExpectedCount = 0
        val accepted = outbounds.mapIndexedNotNull { index, item ->
            val outbound = item as? JsonObject
            if (outbound == null) {
                issues += importParseError(
                    reason = ImportIssueReason.INVALID_ENTRY,
                    sourceIndex = index,
                    message = "Outbound entry must be a JSON object",
                )
                return@mapIndexedNotNull null
            }
            val type = outbound.stringOrNull("type")
            if (type.isNullOrBlank()) {
                issues += importParseError(
                    reason = ImportIssueReason.INVALID_FIELD,
                    sourceIndex = index,
                    message = "Outbound entry has no type",
                )
                return@mapIndexedNotNull null
            }
            if (type in ExpectedIgnoredSingBoxOutboundTypes) {
                ignoredExpectedCount += 1
                return@mapIndexedNotNull null
            }
            if (type !in SupportedSingBoxProxyOutboundTypes) {
                issues += importParseError(
                    reason = ImportIssueReason.UNSUPPORTED_TYPE,
                    sourceIndex = index,
                    detectedType = type,
                    message = "Outbound type is not supported",
                )
                return@mapIndexedNotNull null
            }
            runCatching {
                parsePreparedOutbound(outbound, index, formatter)
            }.getOrElse {
                issues += importParseError(
                    reason = ImportIssueReason.INVALID_ENTRY,
                    sourceIndex = index,
                    detectedType = type,
                    message = "Outbound entry could not be normalized",
                )
                null
            }
        }
        val detectedCount = outbounds.size - ignoredExpectedCount
        if (detectedCount == 0) {
            issues += ImportIssue(
                reason = ImportIssueReason.NO_SUPPORTED_ITEMS,
                severity = ImportIssueSeverity.ERROR,
                stage = ImportStage.PARSE,
                message = "No importable proxy outbounds were found",
            )
        }
        return ImportOutcome(
            format = OutboundImportFormat.JSON,
            detectedCount = detectedCount,
            accepted = accepted,
            issues = issues,
            mutations = mutations,
        )
    }

    fun parsePreparedOutbound(
        outbound: JsonObject,
        sourceIndex: Int,
        formatter: SingBoxOutboundConfigFormatter = PassthroughSingBoxOutboundConfigFormatter,
    ): ImportedSingBoxOutbound {
        // Resolve the flow before plugin detection and defaults before formatting drops explicit false.
        val prepared = outbound.normalizedOutboundOptions()
            .normalizedVlessTransport()
            .withPreferredVlessImportFlow()
            .withHysteria2ChromeParrotDefault()
        if (prepared.stringOrNull("type") == "sudoku") {
            require(prepared.invalidSudokuField() == null) { "Invalid Sudoku options" }
        }
        val normalized = formatter.format(prepared)
        SingBoxDeprecatedConfigValidator.validate(normalized.asOutboundConfig())
        val type = normalized.stringOrNull("type")
        require(type != null && type in SupportedSingBoxProxyOutboundTypes) {
            "Formatted outbound at index $sourceIndex has an unsupported type"
        }
        val tag = normalized.stringOrNull("tag").orEmpty()
        val remarks = tag
            .takeUnless(::isManagedSingBoxTag)
            ?.takeIf(String::isNotBlank)
            ?: "$type-${sourceIndex + 1}"
        return ImportedSingBoxOutbound(
            sourceIndex = sourceIndex,
            sourceTag = tag,
            remarks = remarks,
            type = type,
            json = SingBoxJson.encodeToString(JsonElement.serializer(), normalized),
        )
    }
}

private val ExpectedIgnoredSingBoxOutboundTypes = setOf(
    "selector",
    "urltest",
    "direct",
)
