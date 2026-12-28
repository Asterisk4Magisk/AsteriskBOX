// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package app.modes

import android.os.Build

const val RunModeVpnService = 0
const val RunModeTproxy = 1
const val RunModeTun2Socks = 2
const val RunModeTun = 3
const val RunModeBpf2Socks = 4
const val RunModeEbpf = 5

fun Int.isRootRunMode(): Boolean {
    return supportsRootEbpfMatcher() ||
        this == RunModeTun ||
        this == RunModeBpf2Socks ||
        this == RunModeEbpf
}

fun normalizeRunMode(value: Int): Int = when (value) {
    RunModeTproxy,
    RunModeTun,
    RunModeTun2Socks,
    RunModeBpf2Socks,
    RunModeEbpf,
    -> value

    else -> RunModeVpnService
}

internal fun Int.usesRootSocksBridge(): Boolean = this == RunModeTun2Socks || this == RunModeBpf2Socks

fun Int.supportsRootEbpfMatcher(): Boolean {
    return this == RunModeTproxy || this == RunModeTun2Socks
}

fun Int.isRootSleepSupportAvailable(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isRootRunMode()

// AEN1 mode bits are independent of the application's run-mode identifiers.
internal fun Int.enhancementModeBit(): Int = when (this) {
    RunModeTproxy -> 1
    RunModeTun2Socks -> 2
    RunModeBpf2Socks -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) 4 else 0
    else -> 0
}

fun Int.supportsAppListEnhancement(): Boolean = enhancementModeBit() != 0

const val SingBoxModeRule = 0
const val SingBoxModeGlobal = 1
const val SingBoxModeDirect = 2

const val ProxyAppListModeBlacklist = 0
const val ProxyAppListModeWhitelist = 1
const val ProxyAppListModeGlobal = 2

const val SingBoxProxyLayoutAuto = 0
const val SingBoxProxyLayoutSingle = 1
const val SingBoxProxyLayoutDouble = 2
const val SingBoxProxyLayoutMultiple = 3

const val SingBoxProxyGroupLayoutExpandable = 0
const val SingBoxProxyGroupLayoutTabs = 1

const val SingBoxProxySortDefault = 0
const val SingBoxProxySortName = 1
const val SingBoxProxySortDelay = 2

const val OutboundListLayoutAuto = 0
const val OutboundListLayoutSingle = 1
const val OutboundListLayoutDouble = 2
const val OutboundListLayoutMultiple = 3

const val OutboundListSortDefault = 0
const val OutboundListSortName = 1
const val OutboundListSortLatency = 2
const val OutboundListSortType = 3
