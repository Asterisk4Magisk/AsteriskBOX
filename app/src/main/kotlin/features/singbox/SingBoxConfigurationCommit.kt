// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.singbox

import android.content.Context
import app.AppState
import engine.singbox.config.validateSingBoxRuntimeConfiguration
import features.logs.FailureLogContext
import features.logs.reportFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun validateAndCommitSingBoxConfiguration(
    context: Context,
    baseState: AppState,
    candidateState: AppState,
    updateAppState: ((AppState) -> AppState) -> Unit,
): Boolean {
    withContext(Dispatchers.IO) {
        validateSingBoxRuntimeConfiguration(context, candidateState)
    }
    var committed = false
    updateAppState { current ->
        if (current === baseState) {
            committed = true
            candidateState
        } else {
            current
        }
    }
    return committed
}

internal suspend fun tryCommitRuleConfiguration(
    context: Context,
    baseState: AppState,
    candidateState: AppState,
    updateAppState: ((AppState) -> AppState) -> Unit,
    operation: String,
    validate: () -> Unit = {},
): Boolean = try {
    validate()
    validateAndCommitSingBoxConfiguration(context, baseState, candidateState, updateAppState)
} catch (error: CancellationException) {
    throw error
} catch (error: Throwable) {
    reportFailure(FailureLogContext(operation = operation, stage = "validate"), error)
    false
}
