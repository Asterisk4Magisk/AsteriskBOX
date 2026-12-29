// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package data.backup

import app.AppState
import app.DefaultSingBoxUrlTestIdleTimeout
import app.DefaultSingBoxUrlTestInterval
import app.DefaultSingBoxUrlTestTolerance
import app.DefaultSingBoxUrlTestUrl
import app.OutboundGroupUpdateStatus
import app.SingBoxDnsRuleState
import app.SingBoxDnsServerState
import app.SingBoxRouteRuleState
import app.SingBoxSelectorTypeSelector
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

internal const val AppBackupFormat = "asteriskbox-backup"
internal const val CurrentAppBackupVersion = 2

private val BackupDefaults = AppState()

@Serializable
internal data class AppBackupFile(
    val format: String = "",
    val version: Int = 0,
    val createdAtMillis: Long = 0L,
    val appVersionName: String = "",
    val appVersionCode: Int = 0,
    val data: AppBackupData = AppBackupData(),
)

@Serializable
internal data class AppBackupData(
    val settings: AppBackupSettings = AppBackupSettings(),
    val outboundGroups: List<AppBackupOutboundGroup> = emptyList(),
    val outbounds: List<AppBackupOutbound> = emptyList(),
    val endpoints: List<AppBackupEndpoint> = emptyList(),
    val selectors: List<AppBackupSelector> = emptyList(),
    val routeRules: List<SingBoxRouteRuleState> = emptyList(),
    val dnsServers: List<SingBoxDnsServerState> = emptyList(),
    val dnsRules: List<SingBoxDnsRuleState> = emptyList(),
    val customResourceFiles: List<AppBackupCustomResourceFile> = emptyList(),
    val bundledRuleSetsInitialized: Boolean = false,
    val proxyAppListSelectedApps: List<String> = emptyList(),
)

@Serializable
internal data class AppBackupSettings(
    val colorMode: Int = BackupDefaults.colorMode,
    val languageMode: Int = BackupDefaults.languageMode,
    val seedIndex: Int = BackupDefaults.seedIndex,
    val networkActivityStyle: Int = BackupDefaults.networkActivityStyle,
    val hideRecentTasks: Boolean = BackupDefaults.hideRecentTasks,
    val allowScreenshots: Boolean = BackupDefaults.allowScreenshots,
    val hideLauncherIcon: Boolean = BackupDefaults.hideLauncherIcon,
    val autoHideNavigationBar: Boolean = BackupDefaults.autoHideNavigationBar,
    val navigationBarStyle: Int = BackupDefaults.navigationBarStyle,
    val mainSwitchLocation: Int = BackupDefaults.mainSwitchLocation,
    val quickSettingsTileLongPress: Int = BackupDefaults.quickSettingsTileLongPress,
    val outboundListLayout: Int = BackupDefaults.outboundListLayout,
    val outboundListSort: Int = BackupDefaults.outboundListSort,
    val selectorSelections: Map<String, String> = BackupDefaults.selectorSelections,
    val routeAutoDetectInterface: Boolean = BackupDefaults.routeAutoDetectInterface,
    val routeOverrideAndroidVpn: Boolean = BackupDefaults.routeOverrideAndroidVpn,
    val routeDefaultNetworkStrategy: String = BackupDefaults.routeDefaultNetworkStrategy,
    val routeDefaultNetworkTypes: List<String> = BackupDefaults.routeDefaultNetworkTypes,
    val routeDefaultFallbackNetworkTypes: List<String> = BackupDefaults.routeDefaultFallbackNetworkTypes,
    val routeDefaultFallbackDelay: String = BackupDefaults.routeDefaultFallbackDelay,
    val routeFindProcess: Boolean = BackupDefaults.routeFindProcess,
    val routeFinal: String = BackupDefaults.routeFinal,
    val singBoxMode: Int = BackupDefaults.singBoxMode,
    val singBoxProxyLayout: Int = BackupDefaults.singBoxProxyLayout,
    val singBoxProxyGroupLayout: Int = BackupDefaults.singBoxProxyGroupLayout,
    val singBoxProxySort: Int = BackupDefaults.singBoxProxySort,
    val singBoxControlPort: String = BackupDefaults.singBoxControlPort,
    val singBoxControlSecret: String = BackupDefaults.singBoxControlSecret,
    val enableLocalDns: Boolean = BackupDefaults.enableLocalDns,
    val localProxyPort: String = BackupDefaults.localProxyPort,
    val enableDynamicLocalProxyPort: Boolean = BackupDefaults.enableDynamicLocalProxyPort,
    val localProxyListenAllInterfaces: Boolean = BackupDefaults.localProxyListenAllInterfaces,
    val localProxyUsername: String = BackupDefaults.localProxyUsername,
    val localProxyPassword: String = BackupDefaults.localProxyPassword,
    val enableVpnPrivateAddressBypass: Boolean = BackupDefaults.enableVpnPrivateAddressBypass,
    val enableVpnAppBypass: Boolean = BackupDefaults.enableVpnAppBypass,
    val enableVpnAppendHttpProxy: Boolean = BackupDefaults.enableVpnAppendHttpProxy,
    val enableVpnHevTun: Boolean = BackupDefaults.enableVpnHevTun,
    val tunMtu: String = BackupDefaults.tunMtu,
    val tunVpnDns: String = BackupDefaults.tunVpnDns,
    val tunIpv4Cidr: String = BackupDefaults.tunIpv4Cidr,
    val tunIpv6Cidr: String = BackupDefaults.tunIpv6Cidr,
    val enableConfigOverrideScript: Boolean = BackupDefaults.enableConfigOverrideScript,
    val configOverrideScript: String = BackupDefaults.configOverrideScript,
    val pluginProtocols: List<String> = BackupDefaults.pluginProtocols,
    val coreLogLevel: String = BackupDefaults.coreLogLevel,
    val enableTrafficStatsNotification: Boolean = BackupDefaults.enableTrafficStatsNotification,
    val enableBroadcastControl: Boolean = BackupDefaults.enableBroadcastControl,
    val enableAutoConnect: Boolean = BackupDefaults.enableAutoConnect,
    val enableResourceAutoUpdate: Boolean = BackupDefaults.enableResourceAutoUpdate,
    val enableResourceCoreAutoUpdate: Boolean = BackupDefaults.enableResourceCoreAutoUpdate,
    val resourceAutoUpdateInterval: String = BackupDefaults.resourceAutoUpdateInterval,
    val resourceFileSource: Int = BackupDefaults.resourceFileSource,
    val customResourceFileGeositeCategoryAdsAllUrl: String =
        BackupDefaults.customResourceFileGeositeCategoryAdsAllUrl,
    val customResourceFileGeositeGoogleUrl: String = BackupDefaults.customResourceFileGeositeGoogleUrl,
    val customResourceFileGeositeCnUrl: String = BackupDefaults.customResourceFileGeositeCnUrl,
    val customResourceFileGeoipCnUrl: String = BackupDefaults.customResourceFileGeoipCnUrl,
    val customResourceFileDirectCidrIpv4Url: String = BackupDefaults.customResourceFileDirectCidrIpv4Url,
    val customResourceFileDirectCidrIpv6Url: String = BackupDefaults.customResourceFileDirectCidrIpv6Url,
    val enableSniffer: Boolean = BackupDefaults.enableSniffer,
    val snifferProtocols: List<String> = BackupDefaults.snifferProtocols,
    val snifferTimeout: String = BackupDefaults.snifferTimeout,
    val enableIpv6: Boolean = BackupDefaults.enableIpv6,
    val enableIpv6Prefer: Boolean = BackupDefaults.enableIpv6Prefer,
    val enableFakeIp: Boolean = BackupDefaults.enableFakeIp,
    val dnsFakeIpRange: String = BackupDefaults.dnsFakeIpRange,
    val storeFakeIp: Boolean = BackupDefaults.storeFakeIp,
    val storeDns: Boolean = BackupDefaults.storeDns,
    val dnsFinal: String = BackupDefaults.dnsFinal,
    val routeDefaultDomainResolver: String = BackupDefaults.routeDefaultDomainResolver,
    val dnsCacheCapacity: String = BackupDefaults.dnsCacheCapacity,
    val dnsOptimisticCache: Boolean = BackupDefaults.dnsOptimisticCache,
    val dnsDisableCache: Boolean = BackupDefaults.dnsDisableCache,
    val dnsDisableExpire: Boolean = BackupDefaults.dnsDisableExpire,
    val dnsTimeout: String = BackupDefaults.dnsTimeout,
    val transparentProxyPort: String = BackupDefaults.transparentProxyPort,
    val ebpfLocalDataPlane: String = BackupDefaults.ebpfLocalDataPlane,
    val ebpfSharedDataPlane: String = BackupDefaults.ebpfSharedDataPlane,
    val ebpfLocalDnsMode: String = BackupDefaults.ebpfLocalDnsMode,
    val ebpfSharedDnsMode: String = BackupDefaults.ebpfSharedDnsMode,
    val enableRootEbpfDirectCidrBypass: Boolean = BackupDefaults.enableRootEbpfDirectCidrBypass,
    val enableRootEbpfPrivateAddressBypass: Boolean = BackupDefaults.enableRootEbpfPrivateAddressBypass,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("ebpfBypassRuleSetTags")
    val legacyEbpfBypassRuleSetTags: List<String> = emptyList(),
    val tunBypassRuleSetTags: List<String>? = null,
    val enableRootSleepSupport: Boolean = BackupDefaults.enableRootSleepSupport,
    val enableRootFakeIcmp: Boolean = BackupDefaults.enableRootFakeIcmp,
    val enableRootIpv6Disabler: Boolean = BackupDefaults.enableRootIpv6Disabler,
    val socks5ProxyPort: String = BackupDefaults.socks5ProxyPort,
    val bpf2SocksBridgePort: String = BackupDefaults.bpf2SocksBridgePort,
    val externalInterfaces: List<String> = BackupDefaults.externalInterfaces,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("ebpfSharedNetworkInterfaces")
    val legacyEbpfSharedNetworkInterfaces: List<String> = emptyList(),
    val tunSharedNetworkInterfaces: List<String>? = null,
    val ignoredInterfaces: List<String> = BackupDefaults.ignoredInterfaces,
    val serviceControl: AppBackupServiceControl = AppBackupServiceControl(),
    val privateAddressCidrs: List<String> = BackupDefaults.privateAddressCidrs,
    val proxyAppListMode: Int = BackupDefaults.proxyAppListMode,

    // Global connection-test settings — back up so a restore carries them.
    val connectionTestUrl: String = BackupDefaults.connectionTestUrl,
    val connectionTestConcurrent: Int = BackupDefaults.connectionTestConcurrent,
    val connectionTestTimeoutMillis: Int = BackupDefaults.connectionTestTimeoutMillis,
    val connectionTestUnifiedDelay: Boolean = BackupDefaults.connectionTestUnifiedDelay,
    val connectionTestIgnoreHandshakeTime: Boolean = BackupDefaults.connectionTestIgnoreHandshakeTime,
)

@Serializable
internal data class AppBackupServiceControl(
    val enabled: Boolean = BackupDefaults.serviceControl.enabled,
    val schedule: AppBackupServiceControlSchedule = AppBackupServiceControlSchedule(),
    val wifi: AppBackupServiceControlWifi = AppBackupServiceControlWifi(),
    val keyguard: AppBackupServiceControlKeyguard = AppBackupServiceControlKeyguard(),
)

@Serializable
internal data class AppBackupServiceControlSchedule(
    val enabled: Boolean = BackupDefaults.serviceControl.schedule.enabled,
    val startCron: String = BackupDefaults.serviceControl.schedule.startCron,
    val stopCron: String = BackupDefaults.serviceControl.schedule.stopCron,
)

@Serializable
internal data class AppBackupServiceControlWifi(
    val enabled: Boolean = BackupDefaults.serviceControl.wifi.enabled,
    val connectStart: AppBackupServiceControlWifiRule = AppBackupServiceControlWifiRule(),
    val connectStop: AppBackupServiceControlWifiRule = AppBackupServiceControlWifiRule(),
    val disconnectStart: AppBackupServiceControlWifiRule = AppBackupServiceControlWifiRule(),
    val disconnectStop: AppBackupServiceControlWifiRule = AppBackupServiceControlWifiRule(),
)

@Serializable
internal data class AppBackupServiceControlWifiRule(
    val enabled: Boolean = false,
    val ssids: List<String> = emptyList(),
    val bssids: List<String> = emptyList(),
)

@Serializable
internal data class AppBackupOutboundGroup(
    val id: Int = 0,
    val name: String = "",
    val url: String = "",
    val aliasFilter: String = "",
    val userAgent: String = "",
    val detour: String = "",
    val landing: String = "",
    val updateInterval: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val hwid: String? = null,
    val requestHeaders: Map<String, String>? = null,
    val updateViaProxy: Boolean = false,
    val ageSecretKey: String = "",
    val enabled: Boolean = true,
    val strictImport: Boolean = false,
    val lastUpdateAttemptAtMillis: Long = 0L,
    val lastUpdatedAtMillis: Long = 0L,
    val lastUpdateStatus: String = OutboundGroupUpdateStatus.NEVER.name,
    val lastUpdateImportedCount: Int = 0,
    val lastUpdateSkippedCount: Int = 0,
    val lastUpdateDuplicateCount: Int = 0,
    val consecutiveUpdateFailures: Int = 0,
    val lastUpdateErrorSummary: String = "",
    val subscriptionEtag: String = "",
    val subscriptionLastModified: String = "",
    val subscriptionUploadBytes: Long = 0L,
    val subscriptionDownloadBytes: Long = 0L,
    val subscriptionTotalBytes: Long = 0L,
    val subscriptionExpireAtSeconds: Long = 0L,
)

@Serializable
internal data class AppBackupOutbound(
    val id: Int = 0,
    val groupId: Int = 0,
    val remarks: String = "",
    val type: String = "",
    val json: String = "",
)

@Serializable
internal data class AppBackupEndpoint(
    val id: Int = 0,
    val remarks: String = "",
    val type: String = "",
    val json: String = "",
)

@Serializable
internal data class AppBackupSelector(
    val id: Int = 0,
    val remarks: String = "",
    val outbounds: List<String> = emptyList(),
    val default: String = "",
    val type: String = SingBoxSelectorTypeSelector,
    val url: String = DefaultSingBoxUrlTestUrl,
    val interval: String = DefaultSingBoxUrlTestInterval,
    val tolerance: Int = DefaultSingBoxUrlTestTolerance,
    val idleTimeout: String = DefaultSingBoxUrlTestIdleTimeout,
    val interruptExistConnections: Boolean = true,
    val fallbackEnabled: Boolean = false,
    val fallbackMaxDelay: String = "",
    val nodeNameRegex: String = "",
    val matchOutboundGroupIds: List<Int>? = null,
)

@Serializable
internal data class AppBackupCustomResourceFile(
    val id: Int = 0,
    val name: String = "",
    val url: String = "",
)

internal data class AppBackupRestorePreview(
    val backup: AppBackupFile,
    val restoredState: AppState,
    val warnings: List<AppBackupWarning>,
) {
    val outboundGroupCount: Int
        get() = restoredState.outboundGroups.size

    val outboundCount: Int
        get() = restoredState.outbounds.size

    val endpointCount: Int
        get() = restoredState.endpoints.size

    val selectorCount: Int
        get() = restoredState.selectors.size

    val routeRuleCount: Int
        get() = restoredState.routeRules.size

    val dnsServerCount: Int
        get() = restoredState.dnsServers.size

    val dnsRuleCount: Int
        get() = restoredState.dnsRules.size
}

internal sealed interface AppBackupWarning {
    data class MissingOutboundReferences(
        val count: Int,
    ) : AppBackupWarning

    data class MissingDnsServerReferences(
        val count: Int,
    ) : AppBackupWarning

    data class MissingEndpointReferences(
        val count: Int,
    ) : AppBackupWarning
}

@Serializable
internal data class AppBackupServiceControlKeyguard(
    val enabled: Boolean = false,
    val lockStart: Boolean = false,
    val lockStop: Boolean = false,
    val unlockStart: Boolean = false,
    val unlockStop: Boolean = false,
)
