// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.resources.runtime

import kotlin.coroutines.cancellation.CancellationException

internal class ResourceFileBatchDownloadFailedException(
    val succeededCount: Int,
    val failedCount: Int,
    cause: Throwable,
) : RuntimeException("$failedCount resource file downloads failed", cause)

internal suspend fun <T> runResourceFileBatch(
    targets: List<T>,
    execute: suspend (T) -> Unit,
) {
    var failedCount = 0
    var firstFailure: Throwable? = null
    for (target in targets) {
        try {
            execute(target)
        } catch (error: Throwable) {
            if (error is CancellationException || error is AndroidResourceFileDownloadCancelledException) throw error
            if (firstFailure == null) firstFailure = error
            failedCount++
        }
    }
    if (firstFailure != null) {
        throw ResourceFileBatchDownloadFailedException(targets.size - failedCount, failedCount, firstFailure)
    }
}
