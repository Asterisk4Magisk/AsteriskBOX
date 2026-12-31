// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.endpoint

import features.importing.ImportIssue
import features.importing.ImportIssueReason
import features.importing.ImportMutation
import features.importing.ImportOutcome
import features.importing.requireImportTextWithinLimit

internal object EndpointImportPipeline {
    fun parseFileOutcome(
        content: String,
        fileName: String?,
    ): ImportOutcome<ImportedSingBoxEndpoint> {
        val outcome = parseOutcome(content)
        val remarks = endpointImportRemarksFromFileName(fileName)
        if (remarks.isBlank() || outcome.accepted.size != 1) return outcome
        return outcome.copy(accepted = listOf(outcome.accepted.single().copy(remarks = remarks)))
    }

    fun parseOutcome(content: String): ImportOutcome<ImportedSingBoxEndpoint> {
        require(content.isNotBlank()) { "Endpoint import content is empty" }
        val candidate = requireImportTextWithinLimit(content).trim().removePrefix("\uFEFF")
        if (candidate.looksLikeJsonDocument()) {
            return runCatching {
                SingBoxEndpointImporter.parseImportOutcome(candidate)
            }.getOrElse {
                ImportOutcome(
                    detectedCount = 0,
                    accepted = emptyList(),
                    issues = listOf(
                        ImportIssue(
                            reason = ImportIssueReason.INVALID_DOCUMENT,
                            message = "Invalid sing-box endpoint JSON document",
                        ),
                    ),
                )
            }
        }
        return WireGuardEndpointParser.parseUrlOutcomeOrNull(candidate)
            ?: WireGuardEndpointParser.parseConfigOutcomeOrNull(candidate)
            ?: OpenVpnEndpointParser.parseOutcomeOrNull(candidate)
            ?: OpenConnectEndpointParser.parseOutcomeOrNull(candidate)
            ?: throw IllegalArgumentException("No supported endpoint format found")
    }
}

internal fun endpointImportFailure(
    reason: ImportIssueReason,
    message: String,
) = ImportOutcome<ImportedSingBoxEndpoint>(
    detectedCount = 1,
    accepted = emptyList(),
    issues = listOf(ImportIssue(reason, sourceIndex = 0, message = message)),
)

internal fun endpointImportRemarksFromFileName(fileName: String?): String {
    val simpleName = fileName.orEmpty()
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .trim()
    if (simpleName.isBlank()) return ""
    val extensionSeparator = simpleName.lastIndexOf('.')
    if (extensionSeparator <= 0) return simpleName
    return simpleName.substring(0, extensionSeparator).trim().ifBlank { simpleName }
}

internal fun ignoredEndpointOptionMutations(
    profile: String,
    optionNames: Iterable<String>,
): List<ImportMutation> = optionNames
    .map { it.trim().lowercase() }
    .filter(String::isNotBlank)
    .distinct()
    .map { option ->
        ImportMutation(
            message = "Ignored unsupported $profile option: $option",
        )
    }

private fun String.looksLikeJsonDocument(): Boolean {
    if (firstOrNull() == '{') return true
    if (firstOrNull() != '[') return false
    val nextToken = drop(1).firstOrNull { character -> !character.isWhitespace() }
        ?: return true
    return nextToken in setOf('{', '[', '"', ']', '-', 't', 'f', 'n') ||
        nextToken.isDigit()
}
