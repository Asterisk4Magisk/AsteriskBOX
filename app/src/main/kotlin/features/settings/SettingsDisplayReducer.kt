// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.settings

internal enum class SettingsSectionId {
    Theme,
    General,
    Core,
    Advanced,
    Proxy,
    Vpn,
    Tproxy,
    Tun,
    Tun2Socks,
    Bpf2Socks,
    Apps,
    Privacy,
    Logs,
    BackupRestore,
    About,
}

internal data class SettingsSearchItem(
    val section: SettingsSectionId,
    val title: String,
    val summary: String = "",
)

internal enum class SettingsSearchFocusStatus {
    Idle,
    Matches,
    NoResults,
}

internal data class SettingsSearchFocusState(
    val status: SettingsSearchFocusStatus,
    val matchCount: Int,
)

internal fun reduceSettingsSearchFocusState(
    query: String,
    matchCount: Int,
): SettingsSearchFocusState = when {
    query.isBlank() -> SettingsSearchFocusState(SettingsSearchFocusStatus.Idle, 0)
    matchCount > 0 -> SettingsSearchFocusState(SettingsSearchFocusStatus.Matches, matchCount)
    else -> SettingsSearchFocusState(SettingsSearchFocusStatus.NoResults, 0)
}

internal fun matchesSettingsQuery(title: String, summary: String, query: String): Boolean {
    val term = query.trim()
    return term.isEmpty() ||
        title.contains(term, ignoreCase = true) ||
        summary.contains(term, ignoreCase = true)
}
