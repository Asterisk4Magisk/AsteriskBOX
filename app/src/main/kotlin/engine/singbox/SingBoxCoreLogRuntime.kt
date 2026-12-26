// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox

import android.content.Context
import features.logs.AndroidAppLogger
import features.logs.androidCoreLogErrorFile
import java.io.File

internal data class SingBoxCoreLogPaths(
    val errorLogPath: String,
)

internal fun Context.prepareSingBoxCoreLogPaths(): SingBoxCoreLogPaths {
    return SingBoxCoreLogPaths(
        errorLogPath = androidCoreLogErrorFile().absolutePath,
    )
}

internal fun SingBoxCoreLogPaths.logDirectoryPath(): String {
    return File(errorLogPath).parentFile?.absolutePath
        ?: error("SingBox log directory is unavailable")
}

internal fun clearCoreLogFilesAsApp(logPaths: List<String>, logTag: String) {
    logPaths
        .filter(String::isNotBlank)
        .forEach { logPath ->
            runCatching {
                File(logPath).apply {
                    parentFile?.mkdirs()
                    writeText("")
                }
            }.onFailure { error ->
                AndroidAppLogger.warn(logTag, "Failed to clear SingBox log file: $logPath", error)
            }
        }
}
