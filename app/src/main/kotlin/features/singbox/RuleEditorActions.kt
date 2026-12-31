// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.singbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.AppState
import app.LocalAppServices
import app.LocalNavigator
import app.LocalUpdateAppState
import app.navigation.Route
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

/** The request key is restored with the nested route, even after process recreation. */
@Composable
internal fun <T : Any> rememberChildRuleEditor(
    onSaved: (T) -> Unit,
    route: (child: T, resultKey: String) -> Route,
): (T) -> Unit {
    val navigator = LocalNavigator.current
    var requestKey by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(requestKey) {
        val key = requestKey ?: return@LaunchedEffect
        if (navigator.hasResultRequest(key)) {
            onSaved(navigator.observeResult<T>(key).first())
            navigator.clearResult(key)
        }
        requestKey = null
    }
    return { child ->
        val key = UUID.randomUUID().toString()
        requestKey = key
        navigator.navigateForResult(route(child, key), key)
    }
}

internal class RuleCommit(
    val pendingRuleId: Int?,
    val submit: (ruleId: Int, candidate: AppState) -> Unit,
)

@Composable
internal fun rememberRuleCommit(
    baseState: AppState,
    operation: String,
    failureMessage: String,
    onSuccess: () -> Unit = {},
    validate: (AppState, Int) -> Unit = { _, _ -> },
): RuleCommit {
    val context = LocalContext.current
    val update = LocalUpdateAppState.current
    val notifier = LocalAppServices.current.tipNotifier
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<Int?>(null) }
    return RuleCommit(pending) { id, candidate ->
        if (pending != null) return@RuleCommit
        pending = id
        scope.launch {
            try {
                val committed = tryCommitRuleConfiguration(context, baseState, candidate, update, operation) {
                    validate(candidate, id)
                }
                if (committed) onSuccess() else notifier.show(failureMessage)
            } finally {
                pending = null
            }
        }
    }
}
