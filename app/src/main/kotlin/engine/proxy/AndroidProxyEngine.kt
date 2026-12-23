// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.proxy

import android.content.Context
import app.modes.RunModeVpnService
import engine.proxy.mode.AndroidModeProxyEngine
import engine.root.RootModeEngine
import engine.root.runtime.model.RootRuntimeMode
import engine.root.runtime.model.RootRuntimeOwner
import engine.stats.SingBoxTrafficStatsNotificationService
import engine.stats.toSingBoxTrafficStatsRuntime
import engine.singbox.withResolvedSingBoxControlPort
import engine.vpn.VpnSingBoxEngine
import features.logs.AndroidAppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import system.AndroidRootShellGateway

/**
 * Process-wide proxy engine shared by the UI, quick settings tile and broadcast control so
 * that every lifecycle operation is serialized by one mutex. VPN permission handling is
 * caller specific and is therefore supplied per start or restart request.
 */
internal class AndroidProxyEngine(
    context: Context,
    rootAccess: AndroidRootShellGateway,
) : ProxyLifecycleLock {
    private val appContext = context.applicationContext
    private var requestVpnPermission: VpnPermissionRequester = DenyVpnPermission
    private val vpnSingBoxEngine = VpnSingBoxEngine(
        context = appContext,
        requestVpnPermission = { intent -> requestVpnPermission(intent) },
    )
    private val rootEngines = RootModeEngine.createAll(appContext, rootAccess)
    private val rootEnginesByRunMode = rootEngines.associateBy(RootModeEngine::runMode)
    private val operationMutex = Mutex()
    private val mutableRootStatusWatchGeneration = MutableStateFlow(0L)
    private var activeEngine: AndroidModeProxyEngine? = null
    internal val rootStatusWatchGeneration: StateFlow<Long> =
        mutableRootStatusWatchGeneration.asStateFlow()

    suspend fun start(
        request: ProxyEngineStartRequest,
        requestVpnPermission: VpnPermissionRequester = DenyVpnPermission,
    ): ProxyEngineStatus = operationMutex.withLock {
        withVpnPermissionRequester(requestVpnPermission) {
            startUnlocked(request)
        }
    }

    suspend fun stop(preferredRunMode: Int? = null): ProxyEngineStatus = operationMutex.withLock {
        stopUnlocked(preferredRunMode)
    }

    suspend fun stopCurrentRunMode(runMode: Int): ProxyEngineStatus = operationMutex.withLock {
        stopRunModeUnlocked(runMode)
    }

    suspend fun shutdownCurrentRunMode(runMode: Int): ProxyEngineStatus = operationMutex.withLock {
        shutdownRunModeUnlocked(runMode)
    }

    override suspend fun <T> withLifecycleLock(action: suspend () -> T): T =
        operationMutex.withLock { action() }

    suspend fun <T> changeRootCore(
        runMode: Int,
        onRootStopped: () -> Unit,
        action: suspend () -> T,
    ): T = operationMutex.withLock {
        // A resident supervisor also retains the old executable path. Republish on next start.
        if (runMode in rootEnginesByRunMode) {
            shutdownRunModeUnlocked(runMode)
            onRootStopped()
        }
        action()
    }

    suspend fun restart(
        request: ProxyEngineStartRequest,
        requestVpnPermission: VpnPermissionRequester = DenyVpnPermission,
    ): ProxyEngineStatus {
        val status = operationMutex.withLock {
            withVpnPermissionRequester(requestVpnPermission) {
                startUnlocked(request, explicitRestart = true)
            }
        }
        mutableRootStatusWatchGeneration.update { generation -> generation + 1L }
        return status
    }

    /**
     * An explicit [restart] that only runs when the core is still running once the lifecycle
     * lock is held, so a stop from the tile or a broadcast that lands first is not undone by
     * applying a configuration change.
     */
    suspend fun restartIfRunning(
        request: ProxyEngineStartRequest,
        requestVpnPermission: VpnPermissionRequester = DenyVpnPermission,
    ): ProxyEngineStatus {
        val status = operationMutex.withLock {
            val live = statusUnlocked(request.appState.runMode, request.appState)
            if (!live.running) return@withLock live
            withVpnPermissionRequester(requestVpnPermission) {
                startUnlocked(request, explicitRestart = true)
            }
        }
        mutableRootStatusWatchGeneration.update { generation -> generation + 1L }
        return status
    }

    /**
     * Applies a recompiled configuration to a running VPN core in place: the VpnService, its
     * foreground notification and the libbox command server stay up, and only the sing-box
     * instance (including its TUN) is recreated inside them. Falls back to an explicit
     * restart only when the in-place reload fails. Both steps run under [operationMutex], so a stop from the
     * tile or a broadcast cannot slip in between and then be undone by the fallback.
     *
     * Only the VPN engine is consulted, so this path performs no ROOT probing.
     */
    suspend fun reloadVpnOrRestart(
        request: ProxyEngineStartRequest,
        requestVpnPermission: VpnPermissionRequester = DenyVpnPermission,
        reload: suspend () -> Unit,
    ): ProxyEngineStatus = operationMutex.withLock {
        val status = vpnSingBoxEngine.status()
        // Stopped since the caller looked: there is nothing to apply, and starting it here
        // would override the stop.
        if (!status.running) return@withLock status
        try {
            reload()
            return@withLock status.copy(appState = request.appState)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            AndroidAppLogger.warn(LogTag, "VPN configuration reload failed; restarting the service", error)
        }
        withVpnPermissionRequester(requestVpnPermission) {
            startUnlocked(request, explicitRestart = true)
        }
    }

    private suspend fun <T> withVpnPermissionRequester(
        requester: VpnPermissionRequester,
        block: suspend () -> T,
    ): T {
        requestVpnPermission = requester
        return try {
            block()
        } finally {
            requestVpnPermission = DenyVpnPermission
        }
    }

    suspend fun reconfigureServiceControl(nextState: app.AppState): app.AppState {
        val appliedState = operationMutex.withLock {
            val rootEngine = rootEnginesByRunMode[nextState.runMode] ?: return@withLock nextState
            val resolvedState = nextState.withResolvedDynamicLocalProxyPort()
            val wasRunning = withContext(Dispatchers.Default) {
                rootEngine.reconfigureServiceControl(ProxyEngineStartRequest(resolvedState))
            }
            activeEngine = rootEngine.takeIf { wasRunning }
            resolvedState.copy(proxyRunning = wasRunning)
        }
        mutableRootStatusWatchGeneration.update { generation -> generation + 1L }
        return appliedState
    }

    suspend fun status(
        preferredRunMode: Int? = null,
        appState: app.AppState? = null,
    ): ProxyEngineStatus = operationMutex.withLock {
        statusUnlocked(preferredRunMode, appState)
    }

    /** Reads ROOT status without adopting the engine or starting runtime monitors. */
    internal suspend fun readRootStatus(runMode: Int): ProxyEngineStatus = operationMutex.withLock {
        normalizeRootRuntimeStatus(rootEnginesByRunMode.getValue(runMode).readStatus(), ::rootRunMode)
    }

    internal fun observeRootStatus(runMode: Int): Flow<ProxyEngineStatus> {
        val engine = rootEnginesByRunMode[runMode] ?: return emptyFlow()
        return engine.observeStatus().map { status ->
            normalizeRootRuntimeStatus(status, ::rootRunMode)
        }
    }

    private suspend fun startUnlocked(
        request: ProxyEngineStartRequest,
        explicitRestart: Boolean = false,
    ): ProxyEngineStatus = withContext(Dispatchers.Default) {
        val requestedEngine = request.appState.runMode.engine()
        val hasOtherActiveEngine = activeEngine.let { active -> active != null && active !== requestedEngine }
        var rootResumeChecked = false
        // A start that reaches an already running engine does not relaunch the core, so the
        // ports it is running with must be kept instead of being resolved again. The VPN tunnel
        // outlives this process, so a fresh process (no active engine yet) checks it as well.
        if (!explicitRestart && requestedEngine is VpnSingBoxEngine &&
            (activeEngine == null || activeEngine === requestedEngine)
        ) {
            val status = requestedEngine.status()
            if (status.running) {
                activeEngine = requestedEngine
                SingBoxTrafficStatsNotificationService.reconcile(
                    appContext,
                    request.appState.toSingBoxTrafficStatsRuntime(status.runMode ?: request.appState.runMode),
                )
                return@withContext status.copy(appState = request.appState)
            }
        }
        if (shouldResumeRootBeforeResolvingPorts(explicitRestart, hasOtherActiveEngine, requestedEngine is RootModeEngine)) {
            requestedEngine as RootModeEngine
            requestedEngine.resumeIfRunning(request)?.let { status ->
                activeEngine = requestedEngine
                val resumed = status.copy(appState = request.appState)
                SingBoxTrafficStatsNotificationService.reconcile(
                    appContext,
                    request.appState.toSingBoxTrafficStatsRuntime(status.runMode ?: request.appState.runMode),
                )
                return@withContext resumed
            }
            rootResumeChecked = true
        }
        SingBoxTrafficStatsNotificationService.reconcile(appContext, null)
        // A known active engine may still hold the controller port until it is replaced below.
        val ownRuntimeMayHoldPorts = activeEngine != null
        val resolvedRequest = request.copy(
            appState = request.appState
                .withResolvedDynamicLocalProxyPort()
                .withResolvedSingBoxControlPort(verifyAvailability = !ownRuntimeMayHoldPorts),
        )
        val nextEngine = resolvedRequest.appState.runMode.engine()
        val currentEngine = activeEngine ?: findEngineToStop(resolvedRequest.appState.runMode)
        val rootToRootRestart = explicitRestart && currentEngine is RootModeEngine && nextEngine is RootModeEngine
        if (currentEngine != null && currentEngine !== nextEngine && !rootToRootRestart) {
            if (currentEngine is RootModeEngine) currentEngine.shutdown() else currentEngine.stop()
        }
        activeEngine = nextEngine
        try {
            val status = when {
                explicitRestart && nextEngine is RootModeEngine -> nextEngine.restart(resolvedRequest)
                explicitRestart && nextEngine is VpnSingBoxEngine -> nextEngine.restart(resolvedRequest)
                shouldUsePreResolvedRootStart(
                    explicitRestart = explicitRestart,
                    resumeChecked = rootResumeChecked,
                    nextEngineIsRoot = nextEngine is RootModeEngine,
                ) -> (nextEngine as RootModeEngine).startAfterResumeCheck(resolvedRequest)
                else -> nextEngine.start(resolvedRequest)
            }
                .copy(
                    appState = resolvedRequest.appState,
                )
            val runtime = if (status.running) {
                resolvedRequest.appState.toSingBoxTrafficStatsRuntime(
                    runMode = status.runMode ?: resolvedRequest.appState.runMode,
                )
            } else {
                null
            }
            SingBoxTrafficStatsNotificationService.reconcile(appContext, runtime)
            status
        } catch (error: Throwable) {
            SingBoxTrafficStatsNotificationService.reconcile(appContext, null)
            throw error
        }
    }

    private suspend fun stopUnlocked(preferredRunMode: Int? = null): ProxyEngineStatus = withContext(Dispatchers.Default) {
        val engine = findEngineToStop(preferredRunMode)
        val stoppedMode = engine?.runMode
        engine?.stop()
        activeEngine = null
        SingBoxTrafficStatsNotificationService.reconcile(appContext, null)
        ProxyEngineStatus(running = false, runMode = stoppedMode)
    }

    private suspend fun stopRunModeUnlocked(runMode: Int): ProxyEngineStatus = withContext(Dispatchers.Default) {
        val engine = runMode.engine()
        activeEngine
            ?.takeIf { active -> active !== engine }
            ?.stop()
        val status = engine.stop()
        activeEngine = null
        SingBoxTrafficStatsNotificationService.reconcile(appContext, null)
        status
    }

    private suspend fun shutdownRunModeUnlocked(runMode: Int): ProxyEngineStatus =
        withContext(Dispatchers.Default) {
            val engine = runMode.engine()
            activeEngine
                ?.takeIf { active -> active !== engine }
                ?.let { active -> if (active is RootModeEngine) active.shutdown() else active.stop() }
            val status = if (engine is RootModeEngine) engine.shutdown() else engine.stop()
            activeEngine = null
            SingBoxTrafficStatsNotificationService.reconcile(appContext, null)
            status
        }

    private suspend fun findEngineToStop(preferredRunMode: Int?): AndroidModeProxyEngine? {
        activeEngine?.let { return it }
        // All ROOT modes share one supervisor. Keep this snapshot local to the lookup.
        val snapshot = withRootRuntimeProbe(preferredRunMode) {
            rootEngines.first().readStatus().rootSnapshot
        }
        if (snapshot?.owner != RootRuntimeOwner.AsteriskBox) {
            return vpnSingBoxEngine.takeIf { it.status().running }
        }
        preferredRunMode?.let(rootEnginesByRunMode::get)?.let { return it }
        // With no preferred mode, a live VPN takes precedence over an idle monitor.
        if (!snapshot.running && vpnSingBoxEngine.status().running) {
            return vpnSingBoxEngine
        }
        return rootRunMode(snapshot.mode)?.let(rootEnginesByRunMode::get) ?: rootEngines.first()
    }

    private suspend fun statusUnlocked(
        preferredRunMode: Int? = null,
        appState: app.AppState? = null,
    ): ProxyEngineStatus = withContext(Dispatchers.Default) {
        var rootStatus: ProxyEngineStatus? = null

        suspend fun probeRoot(engine: RootModeEngine): ProxyEngineStatus {
            rootStatus?.let { return it }
            return normalizeRootRuntimeStatus(engine.status(), ::rootRunMode).also { rootStatus = it }
        }

        fun accept(status: ProxyEngineStatus, source: AndroidModeProxyEngine): ProxyEngineStatus {
            activeEngine = status.runMode?.let(rootEnginesByRunMode::get) ?: source
            return status.withTrafficStatsReconciled(appState)
        }

        val active = activeEngine
        val activeStatus = when (active) {
            is RootModeEngine -> probeRoot(active)
            else -> active?.status()
        }
        if (activeStatus?.running == true) {
            return@withContext accept(activeStatus, checkNotNull(active))
        }

        var fallbackStatus = activeStatus
        preferredRunMode?.engine()?.let { preferredEngine ->
            val preferredStatus = if (preferredEngine is RootModeEngine) {
                probeRoot(preferredEngine)
            } else {
                preferredEngine.status()
            }
            if (preferredStatus.running) {
                return@withContext accept(preferredStatus, preferredEngine)
            }
            if (preferredStatus.rootSnapshot != null || fallbackStatus?.rootSnapshot == null) {
                fallbackStatus = preferredStatus
            }
        }

        if (rootStatus == null) {
            withRootRuntimeProbe(preferredRunMode) {
                val probeEngine = rootEngines.first()
                probeEngine to probeRoot(probeEngine)
            }?.let { [probeEngine, status] ->
                if (status.running) return@withContext accept(status, probeEngine)
                if (status.rootSnapshot != null && fallbackStatus?.rootSnapshot == null) {
                    fallbackStatus = status
                }
            }
        }

        if (active !== vpnSingBoxEngine && preferredRunMode != RunModeVpnService) {
            val status = vpnSingBoxEngine.status()
            if (status.running) return@withContext accept(status, vpnSingBoxEngine)
        }

        activeEngine = null
        (fallbackStatus ?: ProxyEngineStatus(running = false, runMode = preferredRunMode))
            .withTrafficStatsReconciled(appState)
    }

    private fun rootRunMode(mode: RootRuntimeMode): Int? = rootEngines
        .firstOrNull { engine -> engine.daemonMode.wireValue == mode.wireValue }
        ?.runMode

    private fun Int.engine(): AndroidModeProxyEngine {
        return rootEnginesByRunMode[this] ?: vpnSingBoxEngine
    }

    /**
     * Status reads only stop the traffic stats service. They must not start it: entry points
     * such as the quick settings tile read the status right before a stop request, and the
     * visible UI restores the notification through TrafficStatsNotificationSynchronizer.
     */
    private fun ProxyEngineStatus.withTrafficStatsReconciled(appState: app.AppState?): ProxyEngineStatus {
        if (!running || appState?.enableTrafficStatsNotification == false) {
            SingBoxTrafficStatsNotificationService.reconcile(appContext, null)
        }
        return this
    }
}

internal fun normalizeRootRuntimeStatus(
    probed: ProxyEngineStatus,
    runModeFor: (RootRuntimeMode) -> Int?,
): ProxyEngineStatus {
    val snapshot = probed.rootSnapshot ?: return probed
    val activeRunMode = runModeFor(snapshot.mode) ?: probed.runMode ?: return probed
    return ProxyEngineStatus.fromRootSnapshot(
        localOwner = RootRuntimeOwner.AsteriskBox,
        runMode = activeRunMode,
        snapshot = snapshot,
    )
}

internal suspend fun <T> withRootRuntimeProbe(
    preferredRunMode: Int?,
    probe: suspend () -> T,
): T? = if (preferredRunMode == RunModeVpnService) null else probe()

internal fun shouldResumeRootBeforeResolvingPorts(
    explicitRestart: Boolean,
    hasOtherActiveEngine: Boolean,
    requestedIsRoot: Boolean,
): Boolean = !explicitRestart && !hasOtherActiveEngine && requestedIsRoot

internal fun shouldUsePreResolvedRootStart(
    explicitRestart: Boolean,
    resumeChecked: Boolean,
    nextEngineIsRoot: Boolean,
): Boolean = !explicitRestart && resumeChecked && nextEngineIsRoot

private const val LogTag = "AndroidProxyEngine"
