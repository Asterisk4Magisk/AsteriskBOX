// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.lifecycle.lifecycleScope
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import app.modes.RunModeVpnService
import com.journeyapps.barcodescanner.ScanContract
import data.AppSettingsPreferences
import engine.vpn.AndroidVpnPermissionRequester
import features.settings.locale.localizedAppContext
import features.qr.AndroidQrCodeScanRequester
import features.importing.ImportOperation
import features.importing.ImportSource
import features.importing.ImportStage
import features.importing.reportImportFailure
import features.boot.BootAutoConnect
import features.subscription.parseSubscriptionDeepLink
import features.subscription.usecase.OutboundSubscriptionUpdateResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import system.AndroidDocumentLauncher
import system.AndroidLauncherIcon
import system.setRecentTasksHidden
import ui.feedback.AndroidToastTipNotifier

class MainActivity : ComponentActivity() {
    private var pendingAutoConnect = false
    private var overlayPermissionPending = false

    private val vpnPermissionRequester = AndroidVpnPermissionRequester {
        appString(R.string.error_vpn_permission_launcher_missing)
    }

    private val qrCodeScanRequester = AndroidQrCodeScanRequester(
        hasCameraPermission = {
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        },
        permissionDeniedMessage = {
            appString(R.string.error_qr_camera_permission_denied)
        },
        missingLauncherMessage = {
            appString(R.string.error_qr_scan_launcher_missing)
        },
    )

    private val resourceFilePicker = AndroidDocumentLauncher<Array<String>>(
        missingLauncherMessage = {
            appString(R.string.error_resource_file_picker_missing)
        },
    )

    private val logFileCreator = AndroidDocumentLauncher<String>(
        missingLauncherMessage = {
            appString(R.string.error_log_export_launcher_missing)
        },
    )
    private val backupFileCreator = AndroidDocumentLauncher<String>(
        missingLauncherMessage = {
            appString(R.string.error_backup_file_creator_missing)
        },
    )
    private val outboundShareFileCreator = AndroidDocumentLauncher<String>(
        missingLauncherMessage = {
            appString(R.string.error_outbound_group_share_file_creator_missing)
        },
    )
    private val startupPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {}

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        vpnPermissionRequester.complete(result.resultCode == RESULT_OK)
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (overlayPermissionPending) {
            overlayPermissionPending = false
            if (Settings.canDrawOverlays(this)) {
                val overlay = (application as AsteriskApplication).connectionMonitorOverlay
                if (!overlay.show(this)) {
                    lifecycleScope.launch {
                        AndroidToastTipNotifier(application).show(appString(R.string.monitor_overlay_open_failed))
                    }
                }
            }
        }
    }

    private val qrCodePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        qrCodeScanRequester.completeCameraPermission(granted)
    }

    private val qrCodeScanLauncher = registerForActivityResult(ScanContract()) { result ->
        qrCodeScanRequester.completeScan(result.contents)
    }

    private val resourceFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        resourceFilePicker.complete(uri)
    }

    private val logFileCreatorLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        logFileCreator.complete(uri)
    }

    private val backupFileCreatorLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        backupFileCreator.complete(uri)
    }

    private val outboundShareFileCreatorLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        outboundShareFileCreator.complete(uri)
    }

    private fun requestConnectionOverlayPermission(): Boolean {
        if (overlayPermissionPending) return true
        overlayPermissionPending = true
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.fromParts("package", packageName, null),
        )
        if (runCatching { overlayPermissionLauncher.launch(intent) }.isSuccess) return true
        overlayPermissionPending = false
        return false
    }

    private fun appString(@StringRes id: Int, vararg args: Any): String {
        val languageMode = (application as AsteriskApplication).stateStore.state.value.languageMode
        return applicationContext.localizedAppContext(languageMode).getString(id, *args)
    }

    override fun attachBaseContext(newBase: Context) {
        val settings = AppSettingsPreferences(newBase).load()
        super.attachBaseContext(
            newBase.localizedAppContext(settings.languageMode, settings.colorMode),
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (overlayPermissionPending) outState.putBoolean(OverlayPermissionPendingKey, true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        overlayPermissionPending = savedInstanceState?.getBoolean(OverlayPermissionPendingKey) == true
        super.onCreate(savedInstanceState)
        observeRecentTasksVisibility()
        observeScreenshotProtection()
        observeLauncherIconVisibility()
        vpnPermissionRequester.registerLauncher { intent ->
            vpnPermissionLauncher.launch(intent)
        }
        qrCodeScanRequester.registerPermissionLauncher { permission ->
            qrCodePermissionLauncher.launch(permission)
        }
        qrCodeScanRequester.registerScanLauncher { options ->
            qrCodeScanLauncher.launch(options)
        }
        resourceFilePicker.registerLauncher { mimeTypes ->
            resourceFilePickerLauncher.launch(mimeTypes)
        }
        logFileCreator.registerLauncher { fileName ->
            logFileCreatorLauncher.launch(fileName)
        }
        backupFileCreator.registerLauncher { fileName ->
            backupFileCreatorLauncher.launch(fileName)
        }
        outboundShareFileCreator.registerLauncher { fileName ->
            outboundShareFileCreatorLauncher.launch(fileName)
        }
        showAppContent()
        requestStartupPermissions()
        if (savedInstanceState == null) {
            readAutoConnectRequest(intent)
            handleExternalIntent(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!pendingAutoConnect) return
        pendingAutoConnect = false
        lifecycleScope.launch {
            val notifier = AndroidToastTipNotifier(application)
            BootAutoConnect.connect(applicationContext, vpnPermissionRequester::request)
                .onSuccess { running ->
                    if (running) notifier.show(appString(R.string.proxy_service_started))
                }
                .onFailure { error ->
                    notifier.showStartFailure(error, RunModeVpnService)
                }
        }
    }

    /**
     * The auto connect notification lands here when the VPN consent is missing: the activity is
     * the only place that may show the system consent dialog, so the request is completed after
     * the user answers it. A launch from recents or a restored activity replays the original
     * intent, so only a fresh delivery counts as a request.
     */
    private fun readAutoConnectRequest(intent: Intent?) {
        if (intent?.action != BootAutoConnect.ActionConnectAfterConsent) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        intent.action = null
        pendingAutoConnect = true
    }

    private fun observeRecentTasksVisibility() {
        applyAppStateWhileStarted(AppState::hideRecentTasks) { value -> setRecentTasksHidden(value) }
    }

    private fun observeLauncherIconVisibility() {
        applyAppStateWhileStarted(AppState::hideLauncherIcon) { hidden ->
            AndroidLauncherIcon.setHidden(applicationContext, hidden)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleExternalIntent(intent)
        readAutoConnectRequest(intent)
    }

    private fun handleExternalIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val raw = intent.dataString ?: return
        val application = application as AsteriskApplication
        val notifier = AndroidToastTipNotifier(application)
        val config = parseSubscriptionDeepLink(raw)
        application.appScope.launch {
            if (config == null) {
                notifier.show(appString(R.string.subscription_install_link_invalid))
                return@launch
            }
            try {
                when (val result = application.subscriptionInstallConfig.install(config)) {
                    is OutboundSubscriptionUpdateResult.Success -> notifier.show(
                        appString(
                            R.string.import_result_summary,
                            result.outcome.accepted.size,
                            result.outcome.skippedCount,
                            result.outcome.duplicateCount,
                        ),
                    )
                    is OutboundSubscriptionUpdateResult.Partial -> notifier.show(
                        appString(R.string.import_result_partial_title) + "\n" +
                            appString(
                                R.string.import_result_summary,
                                result.outcome.accepted.size,
                                result.outcome.skippedCount,
                                result.outcome.duplicateCount,
                            ),
                    )
                    OutboundSubscriptionUpdateResult.NotModified -> notifier.show(
                        appString(R.string.outbound_group_sync_not_modified),
                    )
                    is OutboundSubscriptionUpdateResult.Failed -> {
                        reportImportFailure(
                            ImportOperation.OUTBOUND_SUBSCRIPTION,
                            ImportSource.SUBSCRIPTION,
                            result.stage,
                            result.error,
                        )
                        notifier.show(appString(R.string.subscription_install_failed))
                    }
                    is OutboundSubscriptionUpdateResult.Cancelled -> notifier.show(
                        appString(R.string.subscription_install_failed),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                reportImportFailure(
                    ImportOperation.OUTBOUND_SUBSCRIPTION,
                    ImportSource.SUBSCRIPTION,
                    ImportStage.COMMIT,
                    error,
                )
                notifier.show(appString(R.string.subscription_install_failed))
            }
        }
    }

    override fun onDestroy() {
        vpnPermissionRequester.complete(false)
        vpnPermissionRequester.registerLauncher(null)
        qrCodeScanRequester.completeCameraPermission(false)
        qrCodeScanRequester.completeScan(null)
        qrCodeScanRequester.registerPermissionLauncher(null)
        qrCodeScanRequester.registerScanLauncher(null)
        resourceFilePicker.registerLauncher(null)
        logFileCreator.registerLauncher(null)
        backupFileCreator.registerLauncher(null)
        outboundShareFileCreator.registerLauncher(null)
        super.onDestroy()
    }

    private fun requestStartupPermissions() {
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
                add(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (permissions.isNotEmpty()) {
            startupPermissionLauncher.launch(permissions.toTypedArray())
        }
    }

    private fun showAppContent() {
        enableEdgeToEdge()
        setContent {
            val composeView = LocalView.current
            SideEffect {
                // Compose handles IME insets; let Android resize instead of panning native editors.
                composeView.isScrollContainer = true
            }
            App(
                padding = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues(),
                qrCodeScanner = qrCodeScanRequester::scan,
                resourceFilePicker = { resourceFilePicker.request(arrayOf("*/*")) },
                backupFilePicker = { resourceFilePicker.request(BackupFileMimeTypes) },
                backupFileCreator = backupFileCreator::request,
                logFileCreator = logFileCreator::request,
                outboundShareFileCreator = outboundShareFileCreator::request,
                requestVpnPermission = vpnPermissionRequester::request,
                requestConnectionOverlayPermission = ::requestConnectionOverlayPermission,
            )
        }
    }

}

private val BackupFileMimeTypes = arrayOf(
    "application/json",
    "text/json",
    "text/plain",
)

private const val OverlayPermissionPendingKey = "connectionOverlayPermissionPending"
