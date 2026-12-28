// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.routing

import app.sanitizedRouteNetworkTypes
import app.AppState
import app.SingBoxRouteNetworkStrategies
import app.modes.RunModeVpnService
import engine.singbox.isNonNegativeSingBoxDuration

internal data class RoutingSettingsDraft(
    val routeAutoDetectInterface: Boolean = false,
    val routeOverrideAndroidVpn: Boolean = false,
    val routeDefaultNetworkStrategy: String = "",
    val routeDefaultNetworkTypes: List<String> = emptyList(),
    val routeDefaultFallbackNetworkTypes: List<String> = emptyList(),
    val routeDefaultFallbackDelay: String = "",
    val routeFindProcess: Boolean = true,
) {
    val showNetworkSettings: Boolean
        get() = routeAutoDetectInterface

    val showFallbackSettings: Boolean
        get() = routeAutoDetectInterface && routeDefaultNetworkStrategy == "fallback"

    fun sanitized(): RoutingSettingsDraft =
        copy(
            routeDefaultNetworkStrategy = routeDefaultNetworkStrategy
                .trim()
                .lowercase()
                .takeIf(SingBoxRouteNetworkStrategies::contains)
                .orEmpty(),
            routeDefaultNetworkTypes = routeDefaultNetworkTypes.sanitizedRouteNetworkTypes(),
            routeDefaultFallbackNetworkTypes =
                routeDefaultFallbackNetworkTypes.sanitizedRouteNetworkTypes(),
            routeDefaultFallbackDelay = routeDefaultFallbackDelay.trim(),
        )

    fun hasValidFallbackDelay(): Boolean =
        !showFallbackSettings ||
            routeDefaultFallbackDelay.isBlank() ||
            isNonNegativeSingBoxDuration(routeDefaultFallbackDelay)
}

internal fun AppState.toRoutingSettingsDraft(): RoutingSettingsDraft =
    RoutingSettingsDraft(
        routeAutoDetectInterface = runMode == RunModeVpnService || routeAutoDetectInterface,
        routeOverrideAndroidVpn = runMode != RunModeVpnService && routeOverrideAndroidVpn,
        routeDefaultNetworkStrategy = routeDefaultNetworkStrategy,
        routeDefaultNetworkTypes = routeDefaultNetworkTypes,
        routeDefaultFallbackNetworkTypes = routeDefaultFallbackNetworkTypes,
        routeDefaultFallbackDelay = routeDefaultFallbackDelay,
        routeFindProcess = routeFindProcess,
    ).sanitized()

internal fun AppState.withRoutingSettings(draft: RoutingSettingsDraft): AppState {
    val sanitized = draft.sanitized()
    val vpn = runMode == RunModeVpnService
    return copy(
        routeAutoDetectInterface = if (vpn) routeAutoDetectInterface else sanitized.routeAutoDetectInterface,
        routeOverrideAndroidVpn = if (vpn) routeOverrideAndroidVpn else sanitized.routeOverrideAndroidVpn,
        routeDefaultNetworkStrategy = sanitized.routeDefaultNetworkStrategy,
        routeDefaultNetworkTypes = sanitized.routeDefaultNetworkTypes,
        routeDefaultFallbackNetworkTypes = sanitized.routeDefaultFallbackNetworkTypes,
        routeDefaultFallbackDelay = sanitized.routeDefaultFallbackDelay,
        routeFindProcess = sanitized.routeFindProcess,
    )
}
