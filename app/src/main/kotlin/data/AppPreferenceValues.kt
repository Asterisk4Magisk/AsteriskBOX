// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package data

import app.AppState

internal sealed interface AppPreferenceValue {
    data class IntValue(val value: Int) : AppPreferenceValue
    data class BooleanValue(val value: Boolean) : AppPreferenceValue
    data class StringValue(val value: String) : AppPreferenceValue
}

internal fun changedPreferenceValues(
    previous: AppState,
    next: AppState,
): Map<String, AppPreferenceValue> {
    val previousValues = previous.preferenceValues()
    return next.preferenceValues().filter { [key, value] -> previousValues[key] != value }
}

internal fun AppState.preferenceValues(): Map<String, AppPreferenceValue> = buildMap {
    fun int(key: String, value: Int) = put(key, AppPreferenceValue.IntValue(value))
    fun boolean(key: String, value: Boolean) = put(key, AppPreferenceValue.BooleanValue(value))
    fun string(key: String, value: String) = put(key, AppPreferenceValue.StringValue(value))
    fun stringList(key: String, value: List<String>) = string(key, StringListJson.encode(value))
    fun serviceControlWifiRule(
        rule: features.settings.servicecontrol.ServiceControlWifiRule,
        enabledKey: String,
        ssidsKey: String,
        bssidsKey: String,
    ) {
        boolean(enabledKey, rule.enabled)
        stringList(ssidsKey, rule.ssids)
        stringList(bssidsKey, rule.bssids)
    }

    int(KeyColorMode, colorMode)
    int(KeyNetworkActivityStyle, networkActivityStyle)
    int(KeyLanguageMode, languageMode)
    int(KeySeedIndex, seedIndex)
    boolean(KeyHideRecentTasks, hideRecentTasks)
    boolean(KeyAllowScreenshots, allowScreenshots)
    boolean(KeyHideLauncherIcon, hideLauncherIcon)
    boolean(KeyAutoHideNavigationBar, autoHideNavigationBar)
    int(KeyNavigationBarStyle, navigationBarStyle)
    int(KeyMainSwitchLocation, mainSwitchLocation)
    int(KeyQuickSettingsTileLongPress, quickSettingsTileLongPress)
    int(KeyOutboundListLayout, outboundListLayout)
    int(KeyOutboundListSort, outboundListSort)
    string(KeySelectorSelections, StringMapJson.encode(selectorSelections))
    boolean(KeyRouteAutoDetectInterface, routeAutoDetectInterface)
    boolean(KeyRouteOverrideAndroidVpn, routeOverrideAndroidVpn)
    string(KeyRouteDefaultNetworkStrategy, routeDefaultNetworkStrategy)
    stringList(KeyRouteDefaultNetworkTypes, routeDefaultNetworkTypes)
    stringList(KeyRouteDefaultFallbackNetworkTypes, routeDefaultFallbackNetworkTypes)
    string(KeyRouteDefaultFallbackDelay, routeDefaultFallbackDelay)
    boolean(KeyRouteFindProcess, routeFindProcess)
    string(KeyRouteFinal, routeFinal)
    int(KeyRunMode, runMode)
    int(KeySingBoxMode, singBoxMode)
    int(KeySingBoxProxyLayout, singBoxProxyLayout)
    int(KeySingBoxProxyGroupLayout, singBoxProxyGroupLayout)
    int(KeySingBoxProxySort, singBoxProxySort)
    string(KeySingBoxControlPort, singBoxControlPort)
    string(KeySingBoxControlSecret, singBoxControlSecret)
    boolean(KeyEnableLocalDns, enableLocalDns)
    string(KeyLocalProxyPort, localProxyPort)
    boolean(KeyEnableDynamicLocalProxyPort, enableDynamicLocalProxyPort)
    boolean(KeyLocalProxyListenAllInterfaces, localProxyListenAllInterfaces)
    string(KeyLocalProxyUsername, localProxyUsername)
    string(KeyLocalProxyPassword, localProxyPassword)
    boolean(KeyEnableVpnPrivateAddressBypass, enableVpnPrivateAddressBypass)
    boolean(KeyEnableVpnAppBypass, enableVpnAppBypass)
    boolean(KeyEnableVpnAppendHttpProxy, enableVpnAppendHttpProxy)
    boolean(KeyEnableVpnHevTun, enableVpnHevTun)
    string(KeyTunMtu, tunMtu)
    string(KeyTunVpnDns, tunVpnDns)
    string(KeyTunIpv4Cidr, tunIpv4Cidr)
    string(KeyTunIpv6Cidr, tunIpv6Cidr)
    boolean(KeyEnableConfigOverrideScript, enableConfigOverrideScript)
    string(KeyConfigOverrideScript, configOverrideScript)
    stringList(KeyPluginProtocols, pluginProtocols)
    string(KeyCoreLogLevel, coreLogLevel)
    boolean(KeyEnableTrafficStatsNotification, enableTrafficStatsNotification)
    boolean(KeyEnableBroadcastControl, enableBroadcastControl)
    boolean(KeyEnableAutoConnect, enableAutoConnect)
    boolean(KeyEnableResourceAutoUpdate, enableResourceAutoUpdate)
    boolean(KeyEnableResourceCoreAutoUpdate, enableResourceCoreAutoUpdate)
    string(KeyResourceAutoUpdateInterval, resourceAutoUpdateInterval)
    int(KeyResourceFileSource, resourceFileSource)
    string(KeyCustomResourceFileGeositeCategoryAdsAllUrl, customResourceFileGeositeCategoryAdsAllUrl)
    string(KeyCustomResourceFileGeositeGoogleUrl, customResourceFileGeositeGoogleUrl)
    string(KeyCustomResourceFileGeositeCnUrl, customResourceFileGeositeCnUrl)
    string(KeyCustomResourceFileGeoipCnUrl, customResourceFileGeoipCnUrl)
    string(KeyCustomResourceFileDirectCidrIpv4Url, customResourceFileDirectCidrIpv4Url)
    string(KeyCustomResourceFileDirectCidrIpv6Url, customResourceFileDirectCidrIpv6Url)
    boolean(KeyEnableSniffer, enableSniffer)
    stringList(KeySnifferProtocols, snifferProtocols)
    string(KeySnifferTimeout, snifferTimeout)
    boolean(KeyEnableIpv6, enableIpv6)
    boolean(KeyEnableIpv6Prefer, enableIpv6Prefer)
    string(KeyDnsFinal, dnsFinal)
    string(KeyRouteDefaultDomainResolver, routeDefaultDomainResolver)
    string(KeyDnsCacheCapacity, dnsCacheCapacity)
    boolean(KeyDnsOptimisticCache, dnsOptimisticCache)
    boolean(KeyDnsDisableCache, dnsDisableCache)
    boolean(KeyDnsDisableExpire, dnsDisableExpire)
    string(KeyDnsTimeout, dnsTimeout)
    boolean(KeyEnableFakeIp, enableFakeIp)
    string(KeyDnsFakeIpRange, dnsFakeIpRange)
    boolean(KeyStoreFakeIp, storeFakeIp)
    boolean(KeyStoreDns, storeDns)
    string(KeyTransparentProxyPort, transparentProxyPort)
    boolean(KeyEnableRootBootScript, enableRootBootScript)
    boolean(KeyEnableAppListEnhancement, enableAppListEnhancement)
    boolean(KeyEnableRootEbpfRules, enableRootEbpfRules)
    boolean(KeyEnableRootEbpfDirectCidrBypass, enableRootEbpfDirectCidrBypass)
    boolean(KeyEnableRootEbpfPrivateAddressBypass, enableRootEbpfPrivateAddressBypass)
    string(KeyEbpfLocalDataPlane, ebpfLocalDataPlane)
    string(KeyEbpfSharedDataPlane, ebpfSharedDataPlane)
    string(KeyEbpfLocalDnsMode, ebpfLocalDnsMode)
    string(KeyEbpfSharedDnsMode, ebpfSharedDnsMode)
    stringList(KeyTunBypassRuleSetTags, tunBypassRuleSetTags)
    boolean(KeyEnableRootSleepSupport, enableRootSleepSupport)
    boolean(KeyEnableRootFakeIcmp, enableRootFakeIcmp)
    boolean(KeyEnableRootIpv6Disabler, enableRootIpv6Disabler)
    string(KeySocks5ProxyPort, socks5ProxyPort)
    string(KeyBpf2SocksBridgePort, bpf2SocksBridgePort)
    boolean(KeyServiceControlEnabled, serviceControl.enabled)
    boolean(KeyServiceControlKeyguardEnabled, serviceControl.keyguard.enabled)
    boolean(KeyServiceControlKeyguardLockStart, serviceControl.keyguard.lockStart)
    boolean(KeyServiceControlKeyguardLockStop, serviceControl.keyguard.lockStop)
    boolean(KeyServiceControlKeyguardUnlockStart, serviceControl.keyguard.unlockStart)
    boolean(KeyServiceControlKeyguardUnlockStop, serviceControl.keyguard.unlockStop)
    boolean(KeyServiceControlScheduleEnabled, serviceControl.schedule.enabled)
    string(KeyServiceControlScheduleStartCron, serviceControl.schedule.startCron)
    string(KeyServiceControlScheduleStopCron, serviceControl.schedule.stopCron)
    boolean(KeyServiceControlWifiEnabled, serviceControl.wifi.enabled)
    serviceControlWifiRule(
        serviceControl.wifi.connectStart,
        KeyServiceControlWifiConnectStartEnabled,
        KeyServiceControlWifiConnectStartSsids,
        KeyServiceControlWifiConnectStartBssids,
    )
    serviceControlWifiRule(
        serviceControl.wifi.connectStop,
        KeyServiceControlWifiConnectStopEnabled,
        KeyServiceControlWifiConnectStopSsids,
        KeyServiceControlWifiConnectStopBssids,
    )
    serviceControlWifiRule(
        serviceControl.wifi.disconnectStart,
        KeyServiceControlWifiDisconnectStartEnabled,
        KeyServiceControlWifiDisconnectStartSsids,
        KeyServiceControlWifiDisconnectStartBssids,
    )
    serviceControlWifiRule(
        serviceControl.wifi.disconnectStop,
        KeyServiceControlWifiDisconnectStopEnabled,
        KeyServiceControlWifiDisconnectStopSsids,
        KeyServiceControlWifiDisconnectStopBssids,
    )
    stringList(KeyExternalInterfaces, externalInterfaces)
    stringList(KeyTunSharedNetworkInterfaces, tunSharedNetworkInterfaces)
    stringList(KeyIgnoredInterfaces, ignoredInterfaces)
    stringList(KeyPrivateAddressCidrs, privateAddressCidrs)
    int(KeyProxyAppListMode, proxyAppListMode)

    // Global connection-test settings — keyed for SharedPreferences.
    string(KeyConnectionTestUrl, connectionTestUrl)
    int(KeyConnectionTestConcurrent, connectionTestConcurrent)
    int(KeyConnectionTestTimeoutMillis, connectionTestTimeoutMillis)
    boolean(KeyConnectionTestUnifiedDelay, connectionTestUnifiedDelay)
    boolean(KeyConnectionTestIgnoreHandshakeTime, connectionTestIgnoreHandshakeTime)
}
