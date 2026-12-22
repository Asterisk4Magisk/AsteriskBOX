// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.singbox

import android.content.Context
import app.AppState
import engine.singbox.config.validateSingBoxRuntimeConfiguration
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
