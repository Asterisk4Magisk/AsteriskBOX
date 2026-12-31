// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.runtime

import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

internal data class SingBoxDelayTestPlan(
    // Outbound tags submitted to the daemon, one measurement each — the
    // delay test walks the tree down to its leaf outbounds, husi style.
    val leafTargetNames: List<String>,
    // Every name the UI awaits, including nested groups; a nested group
    // resolves through its selected leaf's URL test history.
    val targetNames: Set<String>,
    val selectedLeaves: Map<String, String> = emptyMap(),
)

/**
 * Single-node tests share the scheduler, including an already running automatic probe.
 * One group batch may run alongside them; starting that batch still preempts the probe.
 */
internal class SingBoxDelayTestRunGate {
    private val lock = Any()
    private data class Entry(val nodeName: String?, val probe: Job?)
    private val owners = mutableMapOf<Any, Entry>()

    suspend fun acquire(nodeName: String? = null): SingBoxDelayTestRunLease {
        while (true) {
            val probe = synchronized(lock) {
                check(owners.values.none { it.nodeName == nodeName }) { "sing-box delay test is already running" }
                val automatic = owners.values.firstNotNullOfOrNull(Entry::probe)
                if (nodeName != null || automatic == null) return take(nodeName, probe = null)
                automatic
            }
            probe.cancelAndJoin()
        }
    }

    /** Takes the gate for [probe] only when it is free; the probe never waits or preempts. */
    fun tryAcquirePreemptible(probe: Job, nodeName: String): SingBoxDelayTestRunLease? = synchronized(lock) {
        if (owners.isNotEmpty()) null else take(nodeName, probe)
    }

    private fun take(nodeName: String?, probe: Job?): SingBoxDelayTestRunLease {
        val token = Any()
        owners[token] = Entry(nodeName, probe)
        return SingBoxDelayTestRunLease(this, token)
    }

    internal fun release(token: Any) {
        synchronized(lock) {
            owners.remove(token)
        }
    }
}

/**
 * Rate limit for background probes, per target: the same tag is probed at most once per
 * [intervalMillis], while a different tag is always let through. Lives with the runtime, not the
 * UI, so recreating the activity does not reset it.
 */
internal class SingBoxDelayProbeThrottle(private val intervalMillis: Long) {
    private val lock = Any()
    private var lastTarget: String? = null
    private var lastAtMillis = 0L

    fun take(target: String, nowMillis: Long): Boolean = synchronized(lock) {
        if (target == lastTarget && nowMillis - lastAtMillis < intervalMillis) return false
        lastTarget = target
        lastAtMillis = nowMillis
        true
    }
}

internal class SingBoxDelayTestRunLease internal constructor(
    private val gate: SingBoxDelayTestRunGate,
    private val token: Any,
) {
    private val lock = Any()
    private var released = false

    fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            gate.release(token)
        }
    }
}

internal inline fun <T> runDelayTestCatching(block: () -> T): Result<T> =
    runCatching(block).onFailure { error ->
        if (error is CancellationException) throw error
    }

internal fun buildSingBoxDelayTestPlan(
    proxies: SingBoxProxiesState,
    rootGroupName: String,
): SingBoxDelayTestPlan {
    val groupsByName = proxies.groups.associateBy(SingBoxProxyGroup::name)
    require(groupsByName.containsKey(rootGroupName)) {
        "sing-box group is unavailable: $rootGroupName"
    }

    val visitedGroupNames = linkedSetOf<String>()
    val leafTargetNames = linkedSetOf<String>()
    val targetNames = linkedSetOf<String>()

    fun isGroup(name: String): Boolean {
        return name in groupsByName || proxies.nodeByName[name]?.type.isSingBoxDelayGroupType()
    }

    fun visit(groupName: String) {
        if (!visitedGroupNames.add(groupName)) return
        val group = groupsByName[groupName] ?: return
        group.all.forEach { memberName ->
            targetNames += memberName
            if (isGroup(memberName)) {
                visit(memberName)
            } else {
                leafTargetNames += memberName
            }
        }
    }

    visit(rootGroupName)

    return SingBoxDelayTestPlan(
        leafTargetNames = leafTargetNames.toList(),
        targetNames = targetNames,
        selectedLeaves = targetNames.mapNotNull { name -> proxies.delayTestLeaf(name)?.let { name to it } }.toMap(),
    )
}

internal fun buildSingBoxProxyDelayTestPlan(
    proxies: SingBoxProxiesState,
    proxyName: String,
): SingBoxDelayTestPlan {
    val leaf = requireNotNull(proxies.delayTestLeaf(proxyName)) {
        "sing-box proxy is unavailable: $proxyName"
    }
    require(proxies.nodeByName.containsKey(leaf)) { "sing-box proxy is unavailable: $leaf" }
    val targets = setOf(proxyName, leaf)
    return SingBoxDelayTestPlan(
        leafTargetNames = listOf(leaf),
        targetNames = targets,
        selectedLeaves = mapOf(proxyName to leaf),
    )
}

internal fun SingBoxProxiesState.delayTestLeaf(name: String): String? {
    var current = name
    val visited = mutableSetOf<String>()
    repeat(groups.size + 1) {
        val group = groups.firstOrNull { it.name == current } ?: return current
        if (!visited.add(group.name) || group.now.isBlank()) return null
        current = group.now
    }
    return null
}

internal fun SingBoxRuntimeState.delayBaselineSeconds(name: String): Long = maxOf(
    proxies.nodeByName[name]?.delayUpdatedAtEpochSeconds ?: Long.MIN_VALUE,
    delayFailureBaselines[name] ?: Long.MIN_VALUE,
)

internal fun SingBoxProxyNode.freshDelayAfter(baselineSeconds: Long): Int? =
    delay?.takeIf { it >= 0 && (delayUpdatedAtEpochSeconds ?: Long.MIN_VALUE) > baselineSeconds }

internal fun singBoxDelayTimestampWaitMillis(baselineSeconds: Long, nowMillis: Long): Long {
    val nowSeconds = nowMillis / 1_000L
    return if (baselineSeconds < nowSeconds) 0L else (nowSeconds + 1L) * 1_000L - nowMillis + 1L
}

// Each blocking URL test submits one leaf. Only its first fresh history entry ends the wait.
internal suspend fun awaitSingBoxLeafDelay(
    runtimeStates: Flow<SingBoxRuntimeState>,
    leafName: String,
    baselineSeconds: Long,
    timeoutMillis: Long,
): Int? = withTimeoutOrNull(timeoutMillis.milliseconds) {
    runtimeStates.mapNotNull { runtime ->
        check(runtime.running) { "sing-box API disconnected during delay test" }
        runtime.proxies.nodeByName[leafName]?.freshDelayAfter(baselineSeconds)
    }.firstOrNull()
}

internal fun SingBoxDelayTestPlan.finish(
    delays: Map<String, Int>,
): SingBoxDelayResult {
    val resolved = targetNames.mapNotNull { name ->
        (delays[name] ?: selectedLeaves[name]?.let(delays::get))?.let { name to it }
    }.toMap()
    return SingBoxDelayResult(delays = resolved, failedTargets = targetNames - resolved.keys)
}

internal fun mergeSingBoxDelayFailures(
    currentFailureBaselines: Map<String, Long>,
    result: SingBoxDelayResult,
    runBaselines: Map<String, Long>,
): Map<String, Long> {
    val merged = currentFailureBaselines.toMutableMap()
    result.delays.keys.forEach(merged::remove)
    result.failedTargets.forEach { name ->
        merged[name] = maxOf(
            currentFailureBaselines[name] ?: Long.MIN_VALUE,
            runBaselines[name] ?: Long.MIN_VALUE,
        )
    }
    return merged
}

private fun String?.isSingBoxDelayGroupType(): Boolean {
    val normalized = this.orEmpty()
        .trim()
        .lowercase()
        .replace("-", "")
        .replace("_", "")
        .replace(" ", "")
    return normalized in SingBoxDelayGroupTypes
}

private val SingBoxDelayGroupTypes = setOf(
    "select",
    "selector",
    "urltest",
    "fallback",
)
