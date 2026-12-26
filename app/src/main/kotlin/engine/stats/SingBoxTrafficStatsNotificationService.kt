// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.stats

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import app.R
import engine.singbox.SingBoxControlConfig
import engine.singbox.runtime.SingBoxCommandClient
import engine.singbox.runtime.SingBoxCommandListener
import engine.singbox.runtime.SingBoxCommandTarget
import engine.singbox.runtime.SingBoxConnectionsState
import engine.singbox.runtime.SingBoxProxiesState
import engine.singbox.runtime.SingBoxTrafficSample
import engine.vpn.AndroidLibboxRuntime
import features.logs.AndroidAppLogger
import features.singbox.ProxySelectionActivity
import features.quicksettings.RootQuickSettingsOperationService
import io.nekohasekai.libbox.StatusMessage
import java.math.BigInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.channels.awaitClose
import system.ScreenInteractiveObserver
import utils.toReadableBytes
import kotlin.time.Duration.Companion.milliseconds

private const val ActionStart = "engine.stats.action.START"
private const val ActionStop = "engine.stats.action.STOP"
private const val ExtraHost = "host"
private const val ExtraPort = "port"
private const val ExtraSecret = "secret"
private const val ExtraLocal = "local"
private const val ChannelId = "singBox_traffic_stats"
private const val NotificationId = 3001
private const val LogTag = "SingBoxTrafficStats"
private const val StreamRestartDelayMillis = 1_000L
private const val MaxConsecutiveFailures = 5

class SingBoxTrafficStatsNotificationService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.IO)
    private val monitor = TrafficStatsMonitor(serviceScope)
    private var activeRuntime: SingBoxTrafficStatsRuntime? = null
    private var foregroundStarted = false
    private var latestStartId = 0
    private var lastSnapshot = TrafficStatsSnapshot()
    private val screenObserver = ScreenInteractiveObserver(this, ::onScreenInteractiveChanged)
    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }
    private val speedIcon by lazy { TrafficSpeedNotificationIcon(resources.displayMetrics.density) }
    private val stopProxyIntent by lazy { RootQuickSettingsOperationService.stopFromNotificationIntent(this) }
    private val contentIntent by lazy {
        PendingIntent.getActivity(
            this,
            0,
            ProxySelectionActivity.launchIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (intent?.action == ActionStop) {
            stopStats()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        // Runtime values are supplied by the owning proxy engine because resolved API
        // options can include dynamic ports that are not safe to reconstruct after a
        // sticky service restart.
        val runtime = if (intent?.action == ActionStart) {
            // Every startForegroundService() request must reach startForeground() before the
            // service may stop, including requests superseded by a later stop request.
            if (!foregroundStarted && !startForegroundNotification(startId)) {
                intent.acknowledgeTrafficStatsStart()
                return START_NOT_STICKY
            }
            // The app process waits for this before it may stop the service.
            intent.acknowledgeTrafficStatsStart()
            intent.readRuntime()
        } else {
            intent?.readRuntime()
        }
        if (runtime == null) {
            stopStats()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (activeRuntime == runtime && (monitor.isActive || !screenObserver.isInteractive)) {
            return START_NOT_STICKY
        }

        if (activeRuntime != runtime) lastSnapshot = TrafficStatsSnapshot()
        activeRuntime = runtime
        if (!startForegroundNotification(startId)) return START_NOT_STICKY
        screenObserver.register()
        if (screenObserver.isInteractive) startMonitor(runtime)
        return START_NOT_STICKY
    }

    // Sampling pauses while the screen is off. The core keeps counting, so the totals it
    // reports after resuming already include that time.
    private fun onScreenInteractiveChanged(interactive: Boolean) {
        val runtime = activeRuntime ?: return
        if (!interactive) {
            monitor.cancel()
            updateNotification(lastSnapshot.copy(upSpeed = 0L, downSpeed = 0L))
        } else if (!monitor.isActive) {
            startMonitor(runtime)
        }
    }

    private fun startForegroundNotification(startId: Int): Boolean {
        return tryStartTrafficStatsService(
            start = {
                startForegroundCompat(buildNotification(TrafficStatsSnapshot()))
                foregroundStarted = true
            },
            onFailure = { error ->
                AndroidAppLogger.warn(LogTag, "Failed to start traffic stats foreground service", error)
                stopStats()
                stopSelf(startId)
            },
        )
    }

    override fun onDestroy() {
        stopStats()
        serviceJob.cancel()
        super.onDestroy()
    }

    private fun startMonitor(runtime: SingBoxTrafficStatsRuntime) {
        // Created on the main thread, which owns lastSnapshot and every accept() call.
        val accumulator = TrafficStatsAccumulator(lastSnapshot.totalUp, lastSnapshot.totalDown)
        monitor.start {
            var consecutiveFailures = 0
            var failureLogged = false

            while (currentCoroutineContext().isActive) {
                val result = runCatching {
                    // The service runs in the `:service` process, apart from the app's runtime
                    // repository, so it owns its traffic stream.
                    commandTraffic(runtime).collect { sample ->
                        consecutiveFailures = 0
                        publish { updateNotification(accumulator.accept(sample)) }
                        failureLogged = false
                    }
                }

                result.onFailure { error ->
                    if (error is CancellationException) throw error
                    if (!failureLogged) {
                        failureLogged = true
                        AndroidAppLogger.warn(LogTag, "Traffic stats update failed", error)
                    }
                }
                currentCoroutineContext().ensureActive()
                consecutiveFailures += 1
                if (consecutiveFailures >= MaxConsecutiveFailures) {
                    AndroidAppLogger.warn(
                        LogTag,
                        "Traffic stats notification stopped | failures=$consecutiveFailures",
                    )
                    publish {
                        stopStats()
                        // A newer start request keeps the service alive and is still
                        // required to reach startForeground().
                        stopSelf(latestStartId)
                    }
                    return@start
                }
                delay(StreamRestartDelayMillis.milliseconds)
            }
        }
    }

    private fun commandTraffic(runtime: SingBoxTrafficStatsRuntime): Flow<SingBoxTrafficSample> = callbackFlow {
        // The local command socket needs libbox, which the `:service` process sets up on demand.
        if (runtime.local) AndroidLibboxRuntime.setup(this@SingBoxTrafficStatsNotificationService)
        val client = SingBoxCommandClient(
            target = SingBoxCommandTarget(local = runtime.local, control = runtime.control),
            listener = object : SingBoxCommandListener {
                override fun onConnected() = Unit

                override fun onDisconnected(message: String) {
                    close(IllegalStateException(message.ifBlank { "sing-box API disconnected" }))
                }

                override fun onStatus(status: StatusMessage) {
                    trySend(
                        SingBoxTrafficSample(
                            up = status.uplink,
                            down = status.downlink,
                            totalUp = status.uplinkTotal,
                            totalDown = status.downlinkTotal,
                        ),
                    )
                }

                override fun onProxies(proxies: SingBoxProxiesState) = Unit

                override fun onConnections(connections: SingBoxConnectionsState) = Unit
            },
        )
        client.connectStatusOnly()
        awaitClose { client.disconnect() }
    }

    private fun updateNotification(snapshot: TrafficStatsSnapshot) {
        lastSnapshot = snapshot
        notificationManager.notify(NotificationId, buildNotification(snapshot))
    }

    private fun buildNotification(
        snapshot: TrafficStatsSnapshot,
    ): Notification {
        val speedLine = getString(
            R.string.proxy_traffic_stats_notification_speed,
            "${snapshot.upSpeed.toReadableBytes(keepTrailingZero = true)}/s",
            "${snapshot.downSpeed.toReadableBytes(keepTrailingZero = true)}/s",
        )
        val trafficLine = getString(
            R.string.proxy_traffic_stats_notification_traffic,
            snapshot.totalUp.toReadableBytes(keepTrailingZero = true),
            snapshot.totalDown.toReadableBytes(keepTrailingZero = true),
        )
        val content = trafficStatsNotificationContent(
            appName = getString(R.string.app_name),
            speedLine = speedLine,
            trafficLine = trafficLine,
        )
        return Notification.Builder(this, ChannelId)
            .setSmallIcon(speedIcon.create(snapshot.upSpeed + snapshot.downSpeed))
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
            }
            .setContentTitle(content.title)
            .setContentText(content.summary)
            .setStyle(Notification.BigTextStyle().bigText(content.expandedText))
            .setContentIntent(contentIntent)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_qs_proxy),
                    getString(R.string.home_service_stop),
                    stopProxyIntent,
                ).build(),
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
    }

    private fun stopStats() {
        screenObserver.unregister()
        monitor.cancel()
        activeRuntime = null
        lastSnapshot = TrafficStatsSnapshot()
        stopForegroundCompat()
        foregroundStarted = false
        notificationManager.cancel(NotificationId)
    }

    private fun createNotificationChannel() {
        notificationManager.createNotificationChannel(
            NotificationChannel(
                ChannelId,
                getString(R.string.proxy_traffic_stats_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NotificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NotificationId, notification)
        }
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    companion object {
        private val requests = TrafficStatsServiceRequests()

        internal fun reconcile(context: Context, runtime: SingBoxTrafficStatsRuntime?) {
            if (runtime == null) {
                stop(context)
            } else {
                start(context, runtime)
            }
        }

        internal fun start(context: Context, runtime: SingBoxTrafficStatsRuntime) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, SingBoxTrafficStatsNotificationService::class.java).apply {
                action = ActionStart
                putRuntime(runtime)
            }
            requests.start { acknowledgement ->
                intent.putTrafficStatsStartAcknowledgement(acknowledgement)
                tryStartTrafficStatsService(
                    start = { ContextCompat.startForegroundService(appContext, intent) },
                    onFailure = { error ->
                        AndroidAppLogger.warn(LogTag, "Failed to request traffic stats foreground service start", error)
                    },
                )
            }
        }

        internal fun stop(context: Context) {
            val appContext = context.applicationContext
            val stopRequested = requests.stop {
                appContext.stopService(Intent(appContext, SingBoxTrafficStatsNotificationService::class.java).apply {
                    action = ActionStop
                })
            }
            // Without a start since the last stop, that stop already removed the notification.
            if (stopRequested) appContext.getSystemService(NotificationManager::class.java).cancel(NotificationId)
        }
    }
}

internal data class TrafficStatsSnapshot(
    val upSpeed: Long = 0L,
    val downSpeed: Long = 0L,
    val totalUp: Long = 0L,
    val totalDown: Long = 0L,
)

private data class TrafficSpeedSample(
    val up: Long,
    val down: Long,
)

internal class TrafficStatsAccumulator(
    private var totalUp: Long = 0L,
    private var totalDown: Long = 0L,
) {
    private val speedSamples = ArrayDeque<TrafficSpeedSample>(TrafficSpeedWindowSamples)

    fun accept(sample: SingBoxTrafficSample): TrafficStatsSnapshot {
        // A reload can reset the core's counters without closing the status stream.
        val nextUp = sample.totalUp ?: (totalUp + sample.up.coerceAtLeast(0L))
        val nextDown = sample.totalDown ?: (totalDown + sample.down.coerceAtLeast(0L))
        val invalidDelta = sample.up < 0L || sample.down < 0L
        if (invalidDelta || nextUp < totalUp || nextDown < totalDown) speedSamples.clear()
        totalUp = nextUp
        totalDown = nextDown
        if (invalidDelta) {
            // Keep the reset interval out of the moving average.
            return TrafficStatsSnapshot(
                upSpeed = sample.up.coerceAtLeast(0L),
                downSpeed = sample.down.coerceAtLeast(0L),
                totalUp = totalUp,
                totalDown = totalDown,
            )
        }
        if (speedSamples.size == TrafficSpeedWindowSamples) speedSamples.removeFirst()
        speedSamples.addLast(TrafficSpeedSample(up = sample.up, down = sample.down))
        return TrafficStatsSnapshot(
            upSpeed = speedSamples.averageOf(TrafficSpeedSample::up),
            downSpeed = speedSamples.averageOf(TrafficSpeedSample::down),
            totalUp = totalUp,
            totalDown = totalDown,
        )
    }

    private fun ArrayDeque<TrafficSpeedSample>.averageOf(
        value: (TrafficSpeedSample) -> Long,
    ): Long {
        val sum = fold(BigInteger.ZERO) { total, sample ->
            total.add(BigInteger.valueOf(value(sample)))
        }
        return sum.divide(BigInteger.valueOf(size.toLong())).toLong()
    }
}

private const val TrafficSpeedWindowSamples = 3

private fun Intent.putRuntime(runtime: SingBoxTrafficStatsRuntime) {
    putExtra(ExtraHost, runtime.control.host)
    putExtra(ExtraPort, runtime.control.port)
    putExtra(ExtraSecret, runtime.control.secret)
    putExtra(ExtraScheme, runtime.control.scheme)
    putExtra(ExtraLocal, runtime.local)
}

private fun Intent.readRuntime(): SingBoxTrafficStatsRuntime? {
    val host = getStringExtra(ExtraHost)?.takeIf(String::isNotBlank) ?: return null
    val port = getIntExtra(ExtraPort, 0).takeIf { value -> value in 1..65535 } ?: return null
    return SingBoxTrafficStatsRuntime(
        control = SingBoxControlConfig(
            host = host,
            port = port,
            secret = getStringExtra(ExtraSecret).orEmpty(),
            scheme = getStringExtra(ExtraScheme).orEmpty().takeIf { it in setOf("http", "https") } ?: "http",
        ),
        local = getBooleanExtra(ExtraLocal, true),
    )
}

private const val ExtraScheme = "singBox_control_scheme"
