// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package app

import androidx.compose.runtime.staticCompositionLocalOf
import android.net.Uri
import data.backup.AppBackupUseCase
import engine.proxy.AndroidProxyEngine
import engine.proxy.ProxyServiceUseCase
import engine.proxy.VpnPermissionRequester
import engine.singbox.runtime.SingBoxRuntimeRepository
import features.logs.CoreLogRepository
import features.monitoring.MonitoringRepository
import features.monitoring.overlay.ConnectionMonitorOverlay
import features.outbound.list.OutboundListProjectionCache
import features.outbound.runtime.OutboundPingRuntimeRepository
import features.outbound.usecase.OutboundRepository
import features.resources.ResourceFileUpdateCoordinator
import features.resources.ResourceFileUseCase
import features.settings.usecase.SwitchRunModeUseCase
import features.settings.usecase.ApplyServiceControlUseCase
import features.enhancement.EnhancementModuleCoordinator
import features.settings.usecase.RootBootScriptUseCase
import features.settings.usecase.RootEbpfProbeUseCase
import features.subscription.usecase.OutboundSubscriptionUpdater
import features.subscription.usecase.SubscriptionInstallConfigUseCase
import kotlinx.coroutines.CoroutineScope
import features.home.HomeServiceOperationState
import system.AndroidPackageProvider
import system.AndroidRootShellGateway
import system.AndroidUserSpaceProvider
import ui.feedback.AndroidToastTipNotifier

internal data class AppServices(
    val appScope: CoroutineScope,
    val homeServiceOperationState: HomeServiceOperationState,
    val proxyEngine: AndroidProxyEngine,
    val rootAccess: AndroidRootShellGateway,
    val userSpaces: AndroidUserSpaceProvider,
    val packageCatalog: AndroidPackageProvider,
    val resourceFileUseCase: ResourceFileUseCase,
    val resourceFileUpdateCoordinator: ResourceFileUpdateCoordinator,
    val appBackupUseCase: AppBackupUseCase,
    val outboundSubscriptionUpdater: OutboundSubscriptionUpdater,
    val subscriptionInstallConfig: SubscriptionInstallConfigUseCase,
    val qrCodeScanner: suspend () -> String?,
    val importFilePicker: suspend () -> Uri?,
    val singBoxRuntime: SingBoxRuntimeRepository,
    val outboundPingRuntime: OutboundPingRuntimeRepository,
    val outboundRepository: OutboundRepository,
    val outboundListProjectionCache: OutboundListProjectionCache,
    val monitoring: MonitoringRepository,
    val connectionMonitorOverlay: ConnectionMonitorOverlay,
    val proxyServiceUseCase: ProxyServiceUseCase,
    val requestVpnPermission: VpnPermissionRequester,
    val requestConnectionOverlayPermission: () -> Boolean,
    val switchRunModeUseCase: SwitchRunModeUseCase,
    val applyServiceControlUseCase: ApplyServiceControlUseCase,
    val enhancementModuleCoordinator: EnhancementModuleCoordinator,
    val rootBootScriptUseCase: RootBootScriptUseCase,
    val rootEbpfProbeUseCase: RootEbpfProbeUseCase,
    val tipNotifier: AndroidToastTipNotifier,
    val logFileCreator: suspend (String) -> Uri?,
    /** Creates the text document a group's share links are exported to. */
    val outboundShareFileCreator: suspend (String) -> Uri?,
    val coreLogRepository: CoreLogRepository,
    val rootLogRepository: CoreLogRepository,
    val logcatRepository: CoreLogRepository,
)

internal val LocalAppServices = staticCompositionLocalOf<AppServices> {
    error("LocalAppServices is not provided")
}
