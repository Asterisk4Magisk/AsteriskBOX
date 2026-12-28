// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.root.config

import android.content.ComponentName
import android.content.Context
import app.AppState
import app.modes.supportsAppListEnhancement
import app.modes.isRootSleepSupportAvailable
import app.effectiveFakeIpEnabled
import engine.network.normalizedFakeIpIpv4Pool
import engine.network.toPortOrNull
import engine.proxy.ProxyEngineStartRequest
import engine.singbox.config.SingBoxConfigCompiler
import engine.singbox.plugin.buildPluginEnvelope
import engine.singbox.prepareSingBoxCoreLogPaths
import features.quicksettings.QuickSettingsTileRefreshReceiver
import features.resources.runtime.SingBoxResourceFilePaths
import features.resources.runtime.singBoxResourceFilePaths
import java.io.File

internal class RootConfigBuildContext(
    private val androidContext: Context,
    val appState: AppState,
    val resourceFilePaths: SingBoxResourceFilePaths,
) {
    private val compiled by lazy { SingBoxConfigCompiler.compileForRuntime(androidContext, appState) }
    val bridgeOptions get() = checkNotNull(compiled.flowMetadata)

    fun buildRootStartConfig(): RootStartConfig {
        // ROOT plugins cannot protect sockets: they dial a loopback mapping inbound.
        val pluginOptions = androidContext.buildPluginEnvelope(compiled.pluginPlans, compiled.pluginTarget)
        return appState.toRootStartConfig(
            runtimeEventReceiver = ComponentName(androidContext, QuickSettingsTileRefreshReceiver::class.java)
                .flattenToString(),
            singBoxConfigBytes = compiled.config.toByteArray(Charsets.UTF_8),
            pluginOptionsBytes = pluginOptions.toByteArray(Charsets.UTF_8),
            resourceFilePaths = resourceFilePaths,
        )
    }

    fun buildRootIptablesConfig(): RootIptablesConfig {
        return RootIptablesConfig().withAppSettings(context = androidContext, appState = appState)
    }
}

internal fun Context.prepareRootConfigBuildContext(request: ProxyEngineStartRequest): RootConfigBuildContext {
    applicationContext.prepareSingBoxCoreLogPaths()
    return RootConfigBuildContext(
        androidContext = applicationContext,
        appState = request.appState,
        resourceFilePaths = singBoxResourceFilePaths(),
    )
}

private fun AppState.toRootStartConfig(
    runtimeEventReceiver: String,
    singBoxConfigBytes: ByteArray,
    pluginOptionsBytes: ByteArray,
    resourceFilePaths: SingBoxResourceFilePaths,
): RootStartConfig {
    val dataDirectory = File(resourceFilePaths.dataDir)
    return RootStartConfig(
        singBoxConfigBytes = singBoxConfigBytes,
        pluginOptionsBytes = pluginOptionsBytes,
        runtimePaths = RootConfigRuntimePaths(
            coreExecutablePath = resourceFilePaths.singBoxCorePath,
            coreConfigPath = File(dataDirectory, "config.json").absolutePath,
            matcherExecutablePath = resourceFilePaths.bpfMatcherPath,
            bpf2SocksExecutablePath = resourceFilePaths.bpf2socksPath,
            hevSocks5TunnelExecutablePath = resourceFilePaths.hevSocks5TunnelPath,
            workingDirectory = resourceFilePaths.dataDir,
            statePath = File(dataDirectory, "asteriskd.state").absolutePath,
            logPath = File(File(dataDirectory, "logs"), "asteriskd.log").absolutePath,
        ),
        directCidrIpv4Path = resourceFilePaths.directCidrIpv4Path,
        directCidrIpv6Path = resourceFilePaths.directCidrIpv6Path,
        enableIpv6 = enableIpv6,
        enableRootIpv6Disabler = enableRootIpv6Disabler,
        enableAppListEnhancement = enableAppListEnhancement && runMode.supportsAppListEnhancement(),
        enableLocalDns = enableLocalDns,
        enableFakeIp = effectiveFakeIpEnabled,
        fakeIpIpv4Pool = rootFakeIpIpv4Pool(),
        enableBoot = enableRootBootScript,
        serviceControl = serviceControl,
        sleepSupport = enableRootSleepSupport && runMode.isRootSleepSupportAvailable(),
        runtimeEventReceiver = runtimeEventReceiver,
    )
}

internal fun AppState.bpf2SocksBridgePortValue(): Int {
    return bpf2SocksBridgePort.toPortOrNull() ?: RootBpf2SocksDefaultBridgePort
}

private fun AppState.rootFakeIpIpv4Pool(): String = dnsFakeIpRange.normalizedFakeIpIpv4Pool()
