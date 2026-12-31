// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox

import android.content.Context
import app.AppState
import app.modes.SingBoxModeDirect
import app.modes.SingBoxModeGlobal
import engine.singbox.config.SingBoxConfigCompiler
import engine.singbox.config.encodeSingBoxJson
import engine.singbox.config.parseSingBoxJson
import features.resources.runtime.singBoxResourceFilesDir
import java.io.File

internal fun loadSingBoxConfigPreview(context: Context, appState: AppState): String {
    val content = if (appState.proxyRunning) {
        File(context.singBoxResourceFilesDir(), "config.json").readText()
    } else {
        SingBoxConfigCompiler.compileForRuntime(context, appState).config
    }
    return encodeSingBoxJson(parseSingBoxJson(content))
}

internal fun AppState.singBoxModeName(): String = when (singBoxMode) {
    SingBoxModeGlobal -> "global"
    SingBoxModeDirect -> "direct"
    else -> "rule"
}
