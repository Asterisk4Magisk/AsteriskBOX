// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.logs

internal data class FailureLogContext(
    val operation: String,
    val source: String? = null,
    val stage: String? = null,
    val logTag: String = DefaultFailureLogTag,
) {
    init {
        require(operation.isLogToken()) { "Failure operation must be a log token" }
        require(source == null || source.isLogToken()) { "Failure source must be a log token" }
        require(stage == null || stage.isLogToken()) { "Failure stage must be a log token" }
        require(logTag.isNotBlank() && logTag.all(Char::isLetterOrDigit)) {
            "Failure log tag must be alphanumeric"
        }
    }

    internal fun message(): String = buildString {
        append("Operation failed | operation=")
        append(operation)
        source?.let { value ->
            append(" | source=")
            append(value)
        }
        stage?.let { value ->
            append(" | stage=")
            append(value)
        }
    }
}

internal fun reportFailure(
    context: FailureLogContext,
    error: Throwable? = null,
) {
    AndroidAppLogger.error(context.logTag, context.message(), error)
}

private fun String.isLogToken(): Boolean =
    isNotBlank() && all { character ->
        character in 'a'..'z' || character in '0'..'9' || character == '_'
    }

internal val GenericUserActionFailureContext = FailureLogContext(
    operation = "user_action",
)

private const val DefaultFailureLogTag = "Failure"
