// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox

/** The terminal snapshot has [finished] set, with [error] populated on failure. */
internal data class NetworkQualityProgress(
    val downloadCapacityBitsPerSecond: Long = 0L,
    val uploadCapacityBitsPerSecond: Long = 0L,
    val downloadRpm: Int = 0,
    val uploadRpm: Int = 0,
    val idleLatencyMs: Int = 0,
    val elapsedMs: Long = 0L,
    val error: String? = null,
    val finished: Boolean = false,
)
