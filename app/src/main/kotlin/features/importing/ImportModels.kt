// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.importing

internal enum class ImportIssueReason {
    INPUT_TOO_LARGE,
    TOO_MANY_CANDIDATES,
    INVALID_DOCUMENT,
    INVALID_ENTRY,
    INVALID_FIELD,
    UNSUPPORTED_TYPE,
    UNSUPPORTED_OPTION,
    UNSAFE_EXTERNAL_REFERENCE,
    NO_SUPPORTED_ITEMS,
    NETWORK_ERROR,
    STRICT_MODE_REJECTED,
}

internal data class ImportIssue(
    val reason: ImportIssueReason,
    val sourceIndex: Int? = null,
    val message: String,
)

internal data class ImportMutation(
    val sourceIndex: Int? = null,
    val message: String,
)

internal class ImportOutcome<T>(
    val detectedCount: Int,
    accepted: List<T>,
    val duplicateCount: Int = 0,
    issues: List<ImportIssue> = emptyList(),
    mutations: List<ImportMutation> = emptyList(),
    priorOmittedDetailCount: Int = 0,
) {
    val accepted: List<T> = accepted.toList()
    val issues: List<ImportIssue> = issues.take(MaxTransientImportDetails)
    val mutations: List<ImportMutation> = mutations.take(
        (MaxTransientImportDetails - this.issues.size).coerceAtLeast(0),
    )
    val omittedDetailCount: Int =
        priorOmittedDetailCount +
            issues.size + mutations.size - this.issues.size - this.mutations.size

    val skippedCount: Int = detectedCount - this.accepted.size - duplicateCount
    val isCleanSuccess: Boolean =
        this.accepted.isNotEmpty() &&
            skippedCount == 0 &&
            duplicateCount == 0 &&
            this.issues.isEmpty() &&
            this.mutations.isEmpty()

    init {
        require(detectedCount >= 0) { "Detected candidate count must not be negative" }
        require(duplicateCount >= 0) { "Duplicate candidate count must not be negative" }
        require(priorOmittedDetailCount >= 0) {
            "Prior omitted detail count must not be negative"
        }
        require(skippedCount >= 0) {
            "Detected candidate count must include accepted and duplicate candidates"
        }
    }

    fun copy(
        detectedCount: Int = this.detectedCount,
        accepted: List<T> = this.accepted,
        duplicateCount: Int = this.duplicateCount,
        issues: List<ImportIssue> = this.issues,
        mutations: List<ImportMutation> = this.mutations,
    ) = ImportOutcome(
        detectedCount = detectedCount,
        accepted = accepted,
        duplicateCount = duplicateCount,
        issues = issues,
        mutations = mutations,
        priorOmittedDetailCount = omittedDetailCount,
    )
}

internal const val MaxTransientImportDetails = 100
