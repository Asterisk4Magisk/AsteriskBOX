// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.logs

import android.content.Context
import features.resources.runtime.singBoxResourceFilesDir
import java.io.File

internal fun Context.androidCoreLogErrorFile(): File {
    return File(androidSingBoxLogDirectory(), "error.log")
}

internal fun Context.androidAppLogcatFile(): File {
    return File(androidSingBoxLogDirectory(), "logcat.log")
}

private fun Context.androidSingBoxLogDirectory(): File {
    return File(singBoxResourceFilesDir(), "logs").apply {
        mkdirs()
    }
}
