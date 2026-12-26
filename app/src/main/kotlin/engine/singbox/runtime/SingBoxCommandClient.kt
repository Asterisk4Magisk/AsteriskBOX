// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.runtime

import engine.network.ProxyIpProbeException
import engine.network.ProxyIpProbeRequest
import engine.network.ProxyIpProbeResponse
import engine.proxy.DiagnosticRedaction
import engine.singbox.SingBoxControlConfig
import features.logs.AndroidCoreLogRepository
import features.logs.currentLogTime
import io.nekohasekai.libbox.CommandClashMode
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.CommandConnections
import io.nekohasekai.libbox.CommandGroup
import io.nekohasekai.libbox.CommandLog
import io.nekohasekai.libbox.CommandStatus
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.ConnectionSortByDate
import io.nekohasekai.libbox.ConnectionStateActive
import io.nekohasekai.libbox.Connections
import io.nekohasekai.libbox.LogEntry
import io.nekohasekai.libbox.NetworkQualityTestHandler
import io.nekohasekai.libbox.NetworkQualityTestSession
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.libbox.OutboundGroupItem
import io.nekohasekai.libbox.ProxyIpProbeHandler
import io.nekohasekai.libbox.RemoteConnectionOptions
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.TailscalePingHandler
import io.nekohasekai.libbox.TailscaleStatusHandler
import io.nekohasekai.libbox.newCommandClient
import io.nekohasekai.libbox.newConnections
import io.nekohasekai.libbox.newRemoteCommandClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.milliseconds

internal data class SingBoxCommandTarget(
    val local: Boolean,
    val control: SingBoxControlConfig,
)

internal interface SingBoxCommandListener {
    fun onConnected()
    fun onDisconnected(message: String)
    fun onStatus(status: StatusMessage)
    fun onProxies(proxies: SingBoxProxiesState)
    fun onConnections(connections: SingBoxConnectionsState)
}

internal class SingBoxCommandClient(
    private val target: SingBoxCommandTarget,
    private val listener: SingBoxCommandListener,
) : CommandClientHandler {
    private val access = Any()
    private val logWriter by lazy { SingBoxCommandLogWriter() }
    private var client: CommandClient? = null
    private var connections: Connections? = null
    private val modeMutex = Mutex()
    private val modeStatus = MutableStateFlow(ClashModeStatus(disconnected = true))

    @JvmOverloads
    fun connect(
        modeOnly: Boolean = false,
        includeGroupsAndLogs: Boolean = true,
        includeConnections: Boolean = true,
    ) {
        val commands = buildList {
            if (!modeOnly) {
                add(CommandStatus)
                if (includeGroupsAndLogs) {
                    add(CommandGroup)
                    add(CommandLog)
                }
                if (includeConnections) {
                    add(CommandConnections)
                }
            }
            add(CommandClashMode)
        }
        connect(CommandClientOptions(commands, StatusIntervalNanos))
    }

    fun connectStatusOnly() {
        connect(CommandClientOptions(listOf(CommandStatus), StatusIntervalNanos))
    }

    private fun connect(options: CommandClientOptions) {
        disconnect()
        val nextClient = if (target.local) {
            newCommandClient(this, options)
        } else {
            newRemoteCommandClient(
                this,
                options,
                RemoteConnectionOptions(url = target.control.baseUrl, secret = target.control.secret),
            )
        }
        checkNotNull(nextClient) { "Missing sing-box command client" }
        synchronized(access) {
            client = nextClient
            modeStatus.value = ClashModeStatus()
        }
        try {
            nextClient.connect()
        } catch (error: Throwable) {
            disconnect(nextClient)
            throw error
        }
    }

    fun disconnect() = disconnect(null)

    private fun disconnect(expected: CommandClient?) {
        val previous = synchronized(access) {
            if (expected != null && client !== expected) return
            client.also {
                client = null
                connections?.close()
                connections = null
                modeStatus.value = ClashModeStatus(disconnected = true)
            }
        }
        previous?.use {
            val _ = runCatching { it.disconnect() }
        }
    }

    fun dnsEvents(token: String) = requireClient().streamDnsEvents(token)

    fun subscribeTailscaleStatus(handler: TailscaleStatusHandler) =
        checkNotNull(requireClient().subscribeTailscaleStatus(handler))

    fun setTailscaleExitNode(tag: String, stableId: String) = requireClient().setTailscaleExitNode(tag, stableId)

    fun startTailscalePing(tag: String, ip: String, handler: TailscalePingHandler) =
        checkNotNull(requireClient().startTailscalePing(tag, ip, handler))

    suspend fun probeProxyIp(request: ProxyIpProbeRequest, token: String): ProxyIpProbeResponse {
        val response = CompletableDeferred<ProxyIpProbeResponse>()
        val handler = object : ProxyIpProbeHandler {
            override fun onError(code: String) {
                response.completeExceptionally(ProxyIpProbeException(code))
            }

            override fun onResult(resultJSON: String) {
                response.completeWith(runCatching { ProxyIpProbeJson.decodeFromString(resultJSON) })
            }
        }
        val session = checkNotNull(requireClient().probeProxyIp(request.outboundTag, request.url, token, handler))
        return session.use {
            try {
                response.await()
            } finally {
                it.goClose()
            }
        }
    }

    fun selectOutbound(groupTag: String, outboundTag: String) {
        requireClient().selectOutbound(groupTag, outboundTag)
    }

    /**
     * Measure one outbound with husi's custom URL test options.
     *
     * [CommandClient.urlTestWithOptions] sends the options as protobuf unknown
     * fields on `daemon.StartedService/URLTest`. VPN uses `command.sock` across
     * processes. ROOT uses the configured gRPC endpoint. The call blocks until
     * the daemon stores the result or the measurement fails. The group
     * subscription delivers the result to the UI.
     */
    fun urlTestWithOptions(
        outboundTag: String,
        link: String,
        timeoutMillis: Int,
        unifiedDelay: Boolean,
        ignoreHandshakeTime: Boolean,
    ) {
        requireClient().urlTestWithOptions(
            outboundTag,
            link,
            timeoutMillis,
            unifiedDelay,
            ignoreHandshakeTime,
        )
    }

    /**
     * Start an Apple networkQuality test through the running sing-box.
     *
     * [CommandClient.startNetworkQualityTest] uses the active command channel.
     * The handler receives callbacks until `onResult` or `onError`. Call
     * `goClose()` before releasing the [NetworkQualityTestSession].
     */
    fun startNetworkQualityTest(
        configURL: String,
        outboundTag: String,
        serial: Boolean,
        maxRuntimeSeconds: Int,
        http3: Boolean,
        handler: NetworkQualityTestHandler,
    ): NetworkQualityTestSession = checkNotNull(
        requireClient().startNetworkQualityTest(
            configURL,
            outboundTag,
            serial,
            maxRuntimeSeconds,
            http3,
            handler,
        ),
    )

    fun closeConnection(connectionId: String) {
        requireClient().closeConnection(connectionId)
    }

    fun closeConnections() {
        requireClient().closeConnections()
    }

    /** Reports whether this session's mode subscription already confirms [mode]. */
    suspend fun modeApplied(mode: String): Boolean = modeMutex.withLock {
        val active = requireClient()
        val requested = mode.toOfficialClashMode()
        val status = withTimeoutOrNull(ModeConfirmationTimeoutMillis.milliseconds) {
            modeStatus.first { it.supported != null || it.disconnected }
        } ?: return@withLock false
        !status.disconnected && requireClient() === active && status.current.equals(requested, ignoreCase = true)
    }

    suspend fun setMode(mode: String) = modeMutex.withLock {
        val active = requireClient()
        val requested = mode.toOfficialClashMode()
        val confirmed = withTimeoutOrNull(ModeConfirmationTimeoutMillis.milliseconds) {
            val initial = modeStatus.first { it.supported != null || it.disconnected }
            check(!initial.disconnected && requireClient() === active) { "sing-box API disconnected during mode change" }
            require(initial.supported.orEmpty().any { it.equals(requested, ignoreCase = true) }) {
                "sing-box does not support Clash mode $requested"
            }
            suspendCancellableCoroutine { continuation ->
                // Native calls are blocking; cancellation must cancel the native gRPC context.
                continuation.invokeOnCancellation {
                    disconnect(active)
                }
                Dispatchers.IO.asExecutor().execute {
                    runCatching { active.setClashMode(requested) }.fold(
                        onSuccess = { continuation.resume(Unit) },
                        onFailure = continuation::resumeWithException,
                    )
                }
            }
            // The RPC silently accepts unknown modes. Only the subscription confirms application.
            val applied = modeStatus.first { it.current.equals(requested, ignoreCase = true) || it.disconnected }
            check(!applied.disconnected && requireClient() === active) { "sing-box API disconnected during mode change" }
            true
        }
        check(confirmed == true) { "Timed out confirming sing-box Clash mode $requested" }
    }

    fun reloadService() {
        requireClient().serviceReload()
    }

    fun serviceStartedAtMillis(): Long = requireClient().getStartedAt()

    private fun requireClient(): CommandClient =
        synchronized(access) { client } ?: error("sing-box API is not connected")

    override fun connected() {
        listener.onConnected()
    }

    override fun disconnected(message: String) {
        modeStatus.value = ClashModeStatus(disconnected = true)
        listener.onDisconnected(message)
    }

    override fun writeStatus(message: StatusMessage) {
        listener.onStatus(message)
    }

    override fun initializeClashMode(modeList: List<String>, currentMode: String) {
        modeStatus.update { status ->
            if (status.disconnected) status else status.copy(
                supported = modeList,
                // Android's stack workaround dispatches initialization on a separate goroutine.
                current = status.current.ifEmpty { currentMode },
            )
        }
    }

    override fun updateClashMode(newMode: String) {
        modeStatus.update { if (it.disconnected) it else it.copy(current = newMode) }
    }

    override fun writeGroups(message: List<OutboundGroup>) {
        val groups = mutableListOf<SingBoxProxyGroup>()
        val nodes = linkedMapOf<String, SingBoxProxyNode>()
        for (group in message) {
            val itemNames = mutableListOf<String>()
            for (item in group.items) {
                itemNames += item.tag
                nodes[item.tag] = singBoxProxyNode(
                    name = item.tag,
                    type = item.type,
                    urlTestDelay = item.urlTestDelay,
                    urlTestTime = item.urlTestTime,
                )
            }
            groups += SingBoxProxyGroup(
                name = group.tag,
                type = group.type,
                now = group.selected,
                all = itemNames,
            )
        }
        listener.onProxies(
            SingBoxProxiesState(
                groups = groups,
                nodeByName = nodes,
                updatedAtMillis = System.currentTimeMillis(),
            ),
        )
    }

    override fun writeOutbounds(message: List<OutboundGroupItem>) = Unit

    override fun writeConnectionEvents(events: ConnectionEvents?) {
        if (events == null) return
        val snapshot = synchronized(access) {
            val page = events.use { batch ->
                if (client == null) return
                val active = connections ?: checkNotNull(newConnections()).also { connections = it }
                active.applyEvents(batch)
                active.query(
                    state = ConnectionStateActive.toInt(),
                    order = ConnectionSortByDate.toInt(),
                    search = "",
                    limit = 0,
                )
            }
            val values = ArrayList<SingBoxConnection>(page.items.size)
            var uploadTotal = 0L
            var downloadTotal = 0L
            for (connection in page.items) {
                val process = connection.processInfo.takeIf { connection.hasProcessInfo }
                val packages = process?.packageNames.orEmpty()
                uploadTotal += connection.uplinkTotal
                downloadTotal += connection.downlinkTotal
                values += SingBoxConnection(
                    id = connection.id,
                    network = connection.network.lowercase(),
                    protocol = connection.protocol,
                    inboundType = connection.inboundType,
                    sourceAddress = connection.source,
                    destinationAddress = connection.displayDestination,
                    process = packages.firstOrNull() ?: process?.userName.orEmpty(),
                    processPath = process?.processPath.orEmpty(),
                    uid = process?.userID?.toLong()?.takeIf { it >= 0L },
                    outbound = connection.outbound,
                    outboundType = connection.outboundType,
                    chains = connection.chain,
                    rule = connection.rule,
                    uploadBytes = connection.uplinkTotal,
                    downloadBytes = connection.downlinkTotal,
                    uploadBytesPerSecond = connection.uplink,
                    downloadBytesPerSecond = connection.downlink,
                    startedAtMillis = connection.createdAt.takeIf { it > 0L },
                )
            }
            SingBoxConnectionsState(
                uploadTotalBytes = uploadTotal,
                downloadTotalBytes = downloadTotal,
                connections = values,
                updatedAtMillis = System.currentTimeMillis(),
            )
        }
        listener.onConnections(snapshot)
    }

    override fun setDefaultLogLevel(level: Int) {
        logWriter.setDefaultLogLevel(level)
    }

    override fun clearLogs() {
        logWriter.clear()
    }

    override fun writeLogs(messageList: List<LogEntry>) {
        for (entry in messageList) {
            logWriter.append(
                level = entry.level,
                message = entry.message,
                time = currentLogTime(),
            )
        }
    }

    companion object {
        /** Reads one group snapshot without starting the dashboard's runtime monitor. */
        suspend fun readProxyGroups(target: SingBoxCommandTarget): SingBoxProxiesState? = withContext(Dispatchers.IO) {
            val snapshot = CompletableDeferred<SingBoxProxiesState?>()
            val client = SingBoxCommandClient(
                target = target,
                listener = object : SingBoxCommandListener {
                    override fun onConnected() = Unit
                    override fun onDisconnected(message: String) {
                        snapshot.complete(null)
                    }
                    override fun onStatus(status: StatusMessage) = Unit
                    override fun onProxies(proxies: SingBoxProxiesState) {
                        snapshot.complete(proxies)
                    }
                    override fun onConnections(connections: SingBoxConnectionsState) = Unit
                },
            )
            try {
                client.connect(CommandClientOptions(listOf(CommandGroup), StatusIntervalNanos))
                withTimeoutOrNull(GroupSnapshotTimeoutMillis.milliseconds) { snapshot.await() }
            } finally {
                client.disconnect()
            }
        }

        private val ProxyIpProbeJson = Json { ignoreUnknownKeys = true }
        private const val GroupSnapshotTimeoutMillis = 1_500L
        const val StatusIntervalNanos = 1_000_000_000L
        const val ModeConfirmationTimeoutMillis = 5_000L
    }
}

private data class ClashModeStatus(
    val supported: List<String>? = null,
    val current: String = "",
    val disconnected: Boolean = false,
)

internal fun singBoxProxyNode(
    name: String,
    type: String,
    urlTestDelay: Int,
    urlTestTime: Long,
): SingBoxProxyNode = SingBoxProxyNode(
    name = name,
    type = type,
    delay = urlTestDelay.takeIf { delay -> delay > 0 },
    delayUpdatedAtEpochSeconds = urlTestTime.takeIf { time -> time > 0L },
)

internal class SingBoxCommandLogWriter(
    private val appendPersisted: (level: String, message: String, time: String) -> Unit =
        AndroidCoreLogRepository::appendPersisted,
    private val clearPersisted: () -> Unit = AndroidCoreLogRepository::clear,
) {
    private var defaultLogLevel = SingBoxLogLevelInfo

    fun setDefaultLogLevel(level: Int) {
        defaultLogLevel = level.takeIf { it in SingBoxLogLevelPanic..SingBoxLogLevelTrace }
            ?: SingBoxLogLevelInfo
    }

    fun append(level: Int, message: String, time: String = currentLogTime()) {
        if (level !in SingBoxLogLevelPanic..defaultLogLevel) return
        // sing-tailscale includes the interactive login URL in an info-level log.
        val safeMessage = if ("waiting for authentication:" in message || "endpoint/tailscale[" in message ||
            "tskey-" in message || "auth_key" in message
        ) DiagnosticRedaction.redact(message) else message
        appendPersisted(level.toLogLevelName(), safeMessage, time)
    }

    fun clear() {
        clearPersisted()
    }
}

private fun Int.toLogLevelName(): String = when (this) {
    0 -> "panic"
    1 -> "fatal"
    2 -> "error"
    3 -> "warn"
    4 -> "info"
    5 -> "debug"
    6 -> "trace"
    else -> "info"
}

private const val SingBoxLogLevelPanic = 0
private const val SingBoxLogLevelInfo = 4
private const val SingBoxLogLevelTrace = 6

private fun String.toOfficialClashMode(): String = when (lowercase()) {
    "global" -> "Global"
    "direct" -> "Direct"
    "rule" -> "Rule"
    else -> error("Unknown Clash mode: $this")
}
