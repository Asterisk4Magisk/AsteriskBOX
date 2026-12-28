// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.config

import android.content.Context
import android.os.Process
import app.AppState
import app.ManagedApiServiceTag
import app.ManagedDirectOutboundTag
import app.ManagedGlobalSelectorTag
import app.ManagedLocalInboundTag
import app.ManagedRootInboundTag
import app.ManagedTunInboundTag
import app.effectiveFakeIpEnabled
import app.managedRuleSetChoices
import app.modes.RunModeEbpf
import app.modes.RunModeTun
import app.modes.RunModeVpnService
import app.modes.isRootRunMode
import app.modes.usesRootSocksBridge
import app.withCanonicalManagedTagReferences
import app.withPrunedDnsServerReferences
import app.withResolvedSelectorRegexMembers
import app.withUnavailableManagedRuleSetsDisabled
import engine.proxy.FlowMetadataInboundTag
import engine.proxy.LocalProxyOptions
import engine.proxy.flowMetadataOptions
import engine.proxy.flowMetadataPort
import app.modes.RunModeBpf2Socks
import engine.root.config.bpf2SocksBridgePortValue
import engine.singbox.plugin.PluginOutboundPlan
import engine.singbox.plugin.PluginTarget
import engine.singbox.plugin.compilePluginOutbounds
import engine.singbox.plugin.pluginTarget
import engine.singbox.singBoxControlConfig
import features.resources.resourceAutoUpdateIntervalMillis
import features.resources.runtime.singBoxHostsFiles
import features.resources.runtime.singBoxRuleSetFiles
import features.resources.runtime.skipsBundledCoreConfigCheck
import features.resources.singBoxRuleSetFormatOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import utils.hasNonBlankString
import utils.objectValue
import java.io.File

internal const val APP_GLOBAL_SELECTOR = ManagedGlobalSelectorTag
internal const val APP_LOCAL_INBOUND = ManagedLocalInboundTag
internal const val APP_TUN_INBOUND = ManagedTunInboundTag
internal const val APP_DIRECT_OUTBOUND = ManagedDirectOutboundTag
internal const val APP_ROOT_INBOUND = ManagedRootInboundTag

internal object SingBoxConfigCompiler {
    fun compile(
        context: Context,
        appState: AppState,
        runMode: Int = appState.runMode,
        exposePorts: Boolean = true,
        customResourceFileOverrides: Map<Int, File> = emptyMap(),
    ): String = compileForRuntime(context, appState, runMode, exposePorts, customResourceFileOverrides).config

    internal data class CompiledSingBoxConfig(
        val config: String,
        /** Plugin processes the config's plugin outbounds hand off to; empty without any. */
        val pluginPlans: List<PluginOutboundPlan>,
        val pluginTarget: PluginTarget,
        val flowMetadata: LocalProxyOptions?,
    )

    /**
     * Compiles the config together with its plugin processes: their ports are
     * allocated by this compilation, so a start or reload publishes both.
     */
    fun compileForRuntime(
        context: Context,
        appState: AppState,
        runMode: Int = appState.runMode,
        exposePorts: Boolean = true,
        customResourceFileOverrides: Map<Int, File> = emptyMap(),
    ): CompiledSingBoxConfig {
        val generated = generate(context, appState, runMode, exposePorts, customResourceFileOverrides)
        val overridden = applySingBoxConfigOverride(
            generated, appState.enableConfigOverrideScript, appState.configOverrideScript,
        )
        val root = if (runMode == RunModeTun || runMode == RunModeEbpf) {
            overridden.withRootInboundSelfBypass(Process.myUid())
        } else {
            overridden
        }
        // Plugin outbounds are compiled after the script so it can add them like any other outbound.
        val pluginTarget = context.pluginTarget(runMode)
        val bridge = if (exposePorts) appState.flowMetadataPort(runMode)?.let(context::flowMetadataOptions) else null
        val reservedPorts = buildSet {
            bridge?.port?.let(::add)
            if (runMode == RunModeBpf2Socks) add(appState.bpf2SocksBridgePortValue())
            add(appState.singBoxControlConfig().port)
        }
        val compiled = compilePluginOutbounds(root, appState.pluginProtocols, pluginTarget, reservedPorts)
        val config = if (bridge == null) compiled.root else compiled.root.withFlowMetadata(bridge)
        val runtime = if (runMode == RunModeVpnService) config.withVpnSocketProtection() else config
        val encoded = if (bridge == null) encodeSingBoxJson(runtime) else runtime.toString()
        if (!context.skipsBundledCoreConfigCheck(runMode)) SingBoxConfigChecker.check(runtime, encoded)
        return CompiledSingBoxConfig(encoded, compiled.plans, pluginTarget, bridge)
    }

    internal fun generate(
        context: Context,
        appState: AppState,
        runMode: Int = appState.runMode,
        exposePorts: Boolean = true,
        customResourceFileOverrides: Map<Int, File> = emptyMap(),
    ): JsonObject {
        val canonicalState = appState.withCanonicalManagedTagReferences()
        val filesByName = context.singBoxRuleSetFiles(canonicalState.customResourceFiles)
            .associateByTo(linkedMapOf()) { file -> file.name.lowercase() }
        canonicalState.customResourceFiles.forEach { customFile ->
            customResourceFileOverrides[customFile.id]
                ?.takeIf { file -> file.isFile && file.length() > 0L }
                ?.let { file -> filesByName[customFile.name.lowercase()] = file }
        }
        val hostsResourcePaths = context.singBoxHostsFiles(
            canonicalState.customResourceFiles,
            customResourceFileOverrides,
        ).mapValues { [_, file] -> file.absolutePath }
        val choicesByFileName = canonicalState
            .managedRuleSetChoices(filesByName.keys)
            .associateBy { choice -> choice.fileName }
        val customFilesByFileName = canonicalState.customResourceFiles
            .associateBy { file -> file.name.lowercase() }
        val coreUpdateInterval = resourceAutoUpdateIntervalMillis(
            enabled = canonicalState.enableResourceCoreAutoUpdate,
            hours = canonicalState.resourceAutoUpdateInterval,
        )?.let { millis -> "${millis / 1_000L}s" }
        val remoteDetour = APP_GLOBAL_SELECTOR.takeIf { exposePorts }
        val managedRuleSets = choicesByFileName.values.mapNotNull { choice ->
            val fileName = choice.fileName.lowercase()
            val file = filesByName[fileName] ?: return@mapNotNull null
            val format = choice.fileName.singBoxRuleSetFormatOrNull() ?: return@mapNotNull null
            val remoteUrl = customFilesByFileName[fileName]
                ?.takeUnless { customFile -> customFile.id in customResourceFileOverrides }
                ?.url?.trim()
                ?.takeIf { url ->
                    url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
                }
            SingBoxManagedRuleSet(
                tag = choice.tag,
                path = file.absolutePath,
                format = format,
                remote = if (remoteUrl != null && coreUpdateInterval != null) {
                    SingBoxManagedRuleSet.Remote(remoteUrl, coreUpdateInterval, remoteDetour)
                } else {
                    null
                },
            )
        }.distinctBy(SingBoxManagedRuleSet::tag)
        val runtimeState = canonicalState
            .withUnavailableManagedRuleSetsDisabled(
                managedRuleSets.mapTo(mutableSetOf(), SingBoxManagedRuleSet::tag),
            )
            .withPrunedDnsServerReferences()
        // Keep the stored ROOT tag stable while targeting the actual inbound in route and DNS rules.
        val rootInboundTag = if (runMode.usesRootSocksBridge()) {
            FlowMetadataInboundTag
        } else {
            APP_ROOT_INBOUND
        }
        return compileGeneratedRoot(
            appState = runtimeState.withCanonicalManagedTagReferences(rootInboundTag).withResolvedSelectorRegexMembers(),
            runMode = runMode,
            exposePorts = exposePorts,
            managedRuleSets = managedRuleSets,
            hostsResourcePaths = hostsResourcePaths,
            rootUidPolicy = if (runMode == RunModeEbpf || runMode == RunModeTun) {
                context.resolveRootInboundUidPolicy(runtimeState)
            } else {
                RootInboundUidPolicy()
            },
        )
    }

    private fun compileGeneratedRoot(
        appState: AppState,
        runMode: Int,
        exposePorts: Boolean,
        managedRuleSets: List<SingBoxManagedRuleSet>,
        rootUidPolicy: RootInboundUidPolicy,
        hostsResourcePaths: Map<Int, String>,
    ): JsonObject {
        val dnsResult = SingBoxDnsCompiler.compile(appState, hostsResourcePaths)
        val inbounds = SingBoxInboundCompiler.compile(
            appState = appState,
            runMode = runMode,
            exposePorts = exposePorts,
            rootUidPolicy = rootUidPolicy,
            availableRuleSetTags = managedRuleSets.mapTo(linkedSetOf(), SingBoxManagedRuleSet::tag),
        )
        val outboundResult = SingBoxOutboundCompiler.compile(appState)
        val route = SingBoxRouteCompiler.compile(
            appState = appState,
            runMode = runMode,
            managedRuleSets = managedRuleSets,
            availableOutboundTags = outboundResult.availableTags,
            dnsEnabled = dnsResult != null,
            defaultDomainResolver = dnsResult?.defaultDomainResolver,
        )
        // Preserve the key order seen by override scripts and bytewise config comparisons.
        val routeFirst = managedRuleSets.isNotEmpty()
        val runtime = buildJsonObject {
            if (routeFirst) put("route", route)
            putJsonObject("log") {
                put("level", appState.coreLogLevel)
            }
            put("inbounds", inbounds)
            put("endpoints", outboundResult.endpoints)
            put("outbounds", outboundResult.outbounds)
            if (exposePorts && runMode.isRootRunMode()) {
                putJsonArray("services") {
                    add(compileApiService(appState))
                }
            }
            dnsResult?.let { put("dns", it.dns) }
            if (!routeFirst) put("route", route)
            compileExperimental(appState)?.let { put("experimental", it) }
        }
        SingBoxDeprecatedConfigValidator.validate(runtime)
        return runtime
    }
}

// Apply after overrides and plugin expansion. Both native TUN and HEV rely on libbox
// installing the platform protect(fd) callback on the sockets that actually dial out.
private fun JsonObject.withVpnSocketProtection(): JsonObject {
    val route = objectValue("route") ?: buildJsonObject {}
    checkVpnDialers(this["outbounds"] as? JsonArray, "outbounds")
    checkVpnDialers(this["endpoints"] as? JsonArray, "endpoints")
    checkVpnDialers(objectValue("dns")?.get("servers") as? JsonArray, "dns.servers")
    val vpnRoute = route.updated("auto_detect_interface", JsonPrimitive(true))
        .updated("override_android_vpn", null)
    return updated("route", vpnRoute)
}

private fun checkVpnDialers(entries: JsonArray?, path: String) {
    entries?.forEachIndexed { index, entry ->
        val dialer = entry as? JsonObject ?: return@forEachIndexed
        // Explicit bindings skip the protected default dialer. Do not silently discard them.
        for (field in listOf("bind_interface", "inet4_bind_address", "inet6_bind_address", "netns")) {
            require(!dialer.hasNonBlankString(field)) {
                "VPN socket protection is incompatible with $path[$index].$field"
            }
        }
    }
}

private fun compileApiService(appState: AppState): JsonObject {
    val control = appState.singBoxControlConfig()
    return buildJsonObject {
        put("type", "api")
        put("tag", ManagedApiServiceTag)
        put("listen", control.host)
        put("listen_port", control.port)
        if (control.secret.isNotEmpty()) {
            put("secret", control.secret)
        }
    }
}

private fun compileExperimental(appState: AppState): JsonObject? {
    // The FakeIP store only matters while the managed FakeIP server is compiled.
    val storeFakeIp = appState.storeFakeIp && appState.effectiveFakeIpEnabled
    // The cache also retains the ROOT mode and downloaded remote rule sets across restarts.
    val useCacheFile = appState.runMode.isRootRunMode() || storeFakeIp ||
        appState.storeDns || appState.enableResourceCoreAutoUpdate
    if (!useCacheFile) return null
    return buildJsonObject {
        putJsonObject("cache_file") {
            put("enabled", true)
            if (storeFakeIp) put("store_fakeip", true)
            if (appState.storeDns) put("store_dns", true)
        }
    }
}
