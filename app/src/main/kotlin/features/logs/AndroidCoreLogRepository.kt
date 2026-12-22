// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.logs

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

internal object AndroidCoreLogRepository : InMemoryCoreLogRepository() {
    private const val LogTag = "AndroidCoreLogRepository"
    private val restoredPreviousLogs = AtomicBoolean(false)
    private var appContext: Context? = null
    private val fileStore = BoundedLogFileStore(
        file = { appContext?.androidCoreLogErrorFile() },
        logTag = LogTag,
        onFailure = { message, error -> AndroidAppLogger.warn(LogTag, message, error) },
    )

    fun initialize(context: Context) {
        appContext = context.applicationContext
        restorePreviousLogs()
    }

    fun appendPersisted(level: String, message: String, time: String) {
        super.append(level, message, time)
        fileStore.appendLine("$time [$level] $message")
    }

    override fun clear() {
        super.clear()
        fileStore.clear()
    }

    override suspend fun refresh() {
        if (appContext == null) return
        val restoredLines = withContext(Dispatchers.IO) {
            readRestoredLines()
        }
        replaceRestoredLines(restoredLines)
    }

    private fun restorePreviousLogs() {
        if (appContext == null) return
        if (!restoredPreviousLogs.compareAndSet(false, true) || entries.value.isNotEmpty()) {
            return
        }

        replaceRestoredLines(readRestoredLines())
    }

    private fun readRestoredLines(): List<RestoredCoreLogLine> {
        var order = 0L
        return fileStore
            .readLastLines()
            .mapNotNull { line ->
                parseCoreLogLine(line, defaultLevel = "error")?.let { parsedLine ->
                    RestoredCoreLogLine(
                        order = order++,
                        parsedLine = parsedLine,
                    )
                }
            }
            .sortedWith(
                compareBy<RestoredCoreLogLine> { it.parsedLine.time.orEmpty() }
                    .thenBy { it.order },
            )
            .takeLast(MaxEntries)
    }

    private fun replaceRestoredLines(restoredLines: List<RestoredCoreLogLine>) {
        replaceEntries(
            restoredLines.mapIndexed { index, restoredLine ->
                val parsedLine = restoredLine.parsedLine
                CoreLogEntry(
                    id = index + 1L,
                    time = parsedLine.time ?: currentLogTime(),
                    level = parsedLine.level,
                    message = parsedLine.message,
                )
            }
        )
    }
}

private data class RestoredCoreLogLine(
    val order: Long,
    val parsedLine: ParsedCoreLogLine,
)

private const val MaxEntries = CoreLogMaxEntries
