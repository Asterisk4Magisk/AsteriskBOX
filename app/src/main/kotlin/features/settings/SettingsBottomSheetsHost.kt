// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.AppState
import app.LocalAppServices
import app.modes.RunModeBpf2Socks
import app.modes.RunModeEbpf
import app.modes.RunModeTproxy
import app.modes.RunModeTun2Socks
import app.modes.RunModeVpnService
import app.modes.isRootRunMode
import engine.singbox.config.validateSingBoxRuntimeConfiguration
import features.logs.FailureLogContext
import features.logs.reportFailure
import features.settings.servicecontrol.ServiceControlOperationState
import features.settings.sheets.TunBypassRuleSetBottomSheet
import features.settings.sheets.TunSharedNetworkBottomSheet
import features.settings.sheets.ExternalInterfacesBottomSheet
import features.settings.sheets.IgnoredInterfacesBottomSheet
import features.settings.sheets.ConnectionTestSettingsBottomSheet
import features.settings.sheets.LocalProxySettingsBottomSheet
import features.settings.sheets.NetworkQualitySettingsSheet
import features.settings.sheets.NetworkQualityTestSheet
import features.settings.sheets.PersonalizationSettingsBottomSheet
import features.settings.sheets.PrivateAddressBottomSheet
import features.settings.sheets.SnifferSettingsBottomSheet
import features.settings.sheets.ServiceControlBottomSheet
import features.settings.sheets.TunSettingsBottomSheet
import features.settings.sheets.rememberNetworkQualityTestController
import features.settings.sheets.sanitizeTunBypassRuleSetTags
import features.settings.sheets.sanitizeTunSharedNetworkInterfaces
import features.settings.sheets.sanitizeExternalInterfaces
import features.settings.sheets.sanitizeIgnoredInterfaceSelectors
import features.settings.sheets.sanitizePrivateAddressCidrs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.R

@Composable
internal fun SettingsBottomSheetsHost(
    appState: AppState,
    sheetState: SettingsSheetState,
    tunBypassRuleSetChoices: List<Pair<String, String>>,
    colorModeOptions: List<String>,
    keyColorOptions: List<String>,
    chartStyleOptions: List<String>,
    updateAppState: ((AppState) -> AppState) -> Unit,
) {
    val context = LocalContext.current
    val services = LocalAppServices.current
    val tipNotifier = services.tipNotifier
    val scope = rememberCoroutineScope()
    val validationFailedMessage = stringResource(R.string.settings_sing_box_validation_failed)
    var validating by remember { mutableStateOf(false) }
    val serviceControlSaving by ServiceControlOperationState.saving.collectAsState()
    val serviceControlError by ServiceControlOperationState.error.collectAsState()
    val applyServiceControl = services.applyServiceControlUseCase
    val serviceControlFailedMessage = stringResource(R.string.settings_service_control_save_failed)

    fun validateAndCommit(
        operation: String,
        transform: (AppState) -> AppState,
        close: () -> Unit,
    ) {
        if (validating) return
        val candidateState = transform(appState)
        validating = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    validateSingBoxRuntimeConfiguration(context, candidateState)
                }
                var committed = false
                updateAppState { current ->
                    if (current === appState) {
                        committed = true
                        candidateState
                    } else {
                        current
                    }
                }
                if (committed) {
                    close()
                } else {
                    tipNotifier.show(validationFailedMessage)
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                reportFailure(
                    context = FailureLogContext(
                        operation = operation,
                        stage = "validate",
                    ),
                    error = error,
                )
                tipNotifier.show(validationFailedMessage)
            } finally {
                validating = false
            }
        }
    }

    ConnectionTestSettingsBottomSheet(
        show = sheetState.showConnectionTestSettings,
        draft = sheetState.connectionTestSettingsDraft,
        onDraftChange = { sheetState.connectionTestSettingsDraft = it },
        onDismissRequest = { sheetState.showConnectionTestSettings = false },
        onSave = { draft ->
            updateAppState { state -> state.withConnectionTestSettings(draft) }
            sheetState.showConnectionTestSettings = false
        },
    )
    LocalProxySettingsBottomSheet(
        show = sheetState.showLocalProxySettings,
        saving = validating,
        showBpf2SocksBridgePort = appState.runMode == RunModeBpf2Socks,
        showInboundProxyPort = appState.runMode == RunModeTproxy ||
            appState.runMode == RunModeTun2Socks ||
            appState.runMode == RunModeBpf2Socks,
        useTun2SocksProxyPort = appState.runMode == RunModeTun2Socks,
        useBpf2SocksProxyPort = appState.runMode == RunModeBpf2Socks,
        lockInboundProxyPort = (appState.runMode == RunModeTproxy ||
            appState.runMode == RunModeTun2Socks ||
            appState.runMode == RunModeBpf2Socks) &&
            appState.proxyRunning,
        inboundProxyPort = when (appState.runMode) {
            RunModeTun2Socks -> {
                sheetState.localProxySettingsDraft.socks5ProxyPort
            }
            RunModeBpf2Socks -> {
                sheetState.localProxySettingsDraft.socks5ProxyPort
            }
            else -> {
                sheetState.localProxySettingsDraft.transparentProxyPort
            }
        },
        bpf2SocksBridgePort = sheetState.localProxySettingsDraft.bpf2SocksBridgePort,
        port = sheetState.localProxySettingsDraft.port,
        enableDynamicPort = sheetState.localProxySettingsDraft.enableDynamicPort,
        listenAllInterfaces = sheetState.localProxySettingsDraft.listenAllInterfaces,
        username = sheetState.localProxySettingsDraft.username,
        password = sheetState.localProxySettingsDraft.password,
        onInboundProxyPortChange = {
            sheetState.localProxySettingsDraft = when (appState.runMode) {
                RunModeTun2Socks -> {
                    sheetState.localProxySettingsDraft.copy(socks5ProxyPort = it)
                }
                RunModeBpf2Socks -> {
                    sheetState.localProxySettingsDraft.copy(socks5ProxyPort = it)
                }
                else -> {
                    sheetState.localProxySettingsDraft.copy(transparentProxyPort = it)
                }
            }
        },
        onBpf2SocksBridgePortChange = {
            sheetState.localProxySettingsDraft = sheetState.localProxySettingsDraft.copy(bpf2SocksBridgePort = it)
        },
        onPortChange = {
            sheetState.localProxySettingsDraft = sheetState.localProxySettingsDraft.copy(
                port = it,
            )
        },
        onEnableDynamicPortChange = {
            sheetState.localProxySettingsDraft = sheetState.localProxySettingsDraft.copy(enableDynamicPort = it)
        },
        onListenAllInterfacesChange = {
            sheetState.localProxySettingsDraft = sheetState.localProxySettingsDraft.copy(listenAllInterfaces = it)
        },
        onUsernameChange = {
            sheetState.localProxySettingsDraft = sheetState.localProxySettingsDraft.copy(username = it)
        },
        onPasswordChange = {
            sheetState.localProxySettingsDraft = sheetState.localProxySettingsDraft.copy(password = it)
        },
        onDismissRequest = { sheetState.showLocalProxySettings = false },
        onSave = { inboundProxyPort, bpf2SocksBridgePort, port, enableDynamicPort, listenAllInterfaces, username, password ->
            validateAndCommit(
                operation = "save_local_proxy_settings",
                transform = { state ->
                    val lockInboundProxyPort = (state.runMode == RunModeTproxy ||
                        state.runMode == RunModeTun2Socks ||
                        state.runMode == RunModeBpf2Socks) &&
                        state.proxyRunning
                    state.copy(
                        transparentProxyPort = when {
                            lockInboundProxyPort -> state.transparentProxyPort
                            state.runMode == RunModeTproxy -> inboundProxyPort
                            else -> state.transparentProxyPort
                        },
                        socks5ProxyPort = when {
                            lockInboundProxyPort -> state.socks5ProxyPort
                            state.runMode == RunModeTun2Socks ||
                                state.runMode == RunModeBpf2Socks -> inboundProxyPort
                            else -> state.socks5ProxyPort
                        },
                        bpf2SocksBridgePort = when {
                            lockInboundProxyPort -> state.bpf2SocksBridgePort
                            state.runMode == RunModeBpf2Socks -> bpf2SocksBridgePort
                            else -> state.bpf2SocksBridgePort
                        },
                        localProxyPort = port,
                        enableDynamicLocalProxyPort = enableDynamicPort,
                        localProxyListenAllInterfaces = listenAllInterfaces,
                        localProxyUsername = username,
                        localProxyPassword = password,
                    )
                },
                close = { sheetState.showLocalProxySettings = false },
            )
        },
    )
    TunSettingsBottomSheet(
        show = sheetState.showTunSettings,
        saving = validating,
        mtu = sheetState.tunSettingsDraft.mtu,
        vpnDns = sheetState.tunSettingsDraft.vpnDns,
        ipv4Cidr = sheetState.tunSettingsDraft.ipv4Cidr,
        ipv6Cidr = sheetState.tunSettingsDraft.ipv6Cidr,
        showVpnDns = appState.runMode == RunModeVpnService,
        onMtuChange = {
            sheetState.tunSettingsDraft = sheetState.tunSettingsDraft.copy(mtu = it)
        },
        onVpnDnsChange = { sheetState.tunSettingsDraft = sheetState.tunSettingsDraft.copy(vpnDns = it) },
        onIpv4CidrChange = { sheetState.tunSettingsDraft = sheetState.tunSettingsDraft.copy(ipv4Cidr = it) },
        onIpv6CidrChange = { sheetState.tunSettingsDraft = sheetState.tunSettingsDraft.copy(ipv6Cidr = it) },
        onDismissRequest = { sheetState.showTunSettings = false },
        onSave = { mtu, vpnDns, ipv4Cidr, ipv6Cidr ->
            validateAndCommit(
                operation = "save_tun_settings",
                transform = { state ->
                    state.copy(
                        tunMtu = mtu,
                        tunVpnDns = if (state.runMode == RunModeVpnService) vpnDns else state.tunVpnDns,
                        tunIpv4Cidr = ipv4Cidr,
                        tunIpv6Cidr = ipv6Cidr,
                    )
                },
                close = { sheetState.showTunSettings = false },
            )
        },
    )
    SnifferSettingsBottomSheet(
        show = sheetState.showSnifferSettings,
        saving = validating,
        draft = sheetState.snifferSettingsDraft,
        onDraftChange = { sheetState.snifferSettingsDraft = it },
        onDismissRequest = { sheetState.showSnifferSettings = false },
        onSave = { draft ->
            validateAndCommit(
                operation = "save_sniffer_settings",
                transform = { state ->
                    state.copy(
                        enableSniffer = draft.enableSniffer,
                        snifferProtocols = draft.snifferProtocols,
                        snifferTimeout = draft.snifferTimeout,
                    )
                },
                close = { sheetState.showSnifferSettings = false },
            )
        },
    )
    ExternalInterfacesBottomSheet(
        show = sheetState.showExternalInterfaces,
        selectedInterfaces = sheetState.externalInterfacesDraft,
        onSelectedInterfacesChange = { sheetState.externalInterfacesDraft = it.sanitizeExternalInterfaces() },
        onDismissRequest = { sheetState.showExternalInterfaces = false },
        onSave = { interfaces ->
            updateAppState { state -> state.copy(externalInterfaces = interfaces.sanitizeExternalInterfaces()) }
            sheetState.showExternalInterfaces = false
        },
    )
    if (sheetState.showServiceControl) {
        DisposableEffect(Unit) {
            val observation = ServiceControlOperationState.observeSheet()
            onDispose { observation.close() }
        }
    }
    ServiceControlBottomSheet(
        show = sheetState.showServiceControl,
        saving = serviceControlSaving,
        draft = sheetState.serviceControlDraft,
        runtimeError = serviceControlError,
        onDraftChange = {
            ServiceControlOperationState.clearError()
            sheetState.serviceControlDraft = it
        },
        onDismissRequest = {
            if (!serviceControlSaving) sheetState.showServiceControl = false
        },
        onSave = { draft ->
            if (!serviceControlSaving) {
                ServiceControlOperationState.launch(services.appScope) {
                    try {
                        val applied = applyServiceControl.apply(appState, draft)
                        updateAppState { current ->
                            val updated = current.copy(
                                serviceControl = applied.serviceControl,
                                proxyRunning = applied.proxyRunning,
                                localProxyPort = applied.localProxyPort,
                            )
                            if (applied.runMode.isRootRunMode()) updated.copy(pendingConfigRestart = false) else updated
                        }
                        sheetState.showServiceControl = false
                    } catch (error: Throwable) {
                        if (error is CancellationException) throw error
                        reportFailure(
                            context = FailureLogContext(
                                operation = "save_service_control",
                                stage = "restart_asteriskd",
                            ),
                            error = error,
                        )
                        val message = error.message?.takeIf(String::isNotBlank)
                            ?: serviceControlFailedMessage
                        if (!ServiceControlOperationState.reportError(message)) {
                            tipNotifier.show(message)
                        }
                    }
                }
            }
        },
    )
    IgnoredInterfacesBottomSheet(
        show = sheetState.showIgnoredInterfaces,
        selectedInterfaces = sheetState.ignoredInterfacesDraft,
        onSelectedInterfacesChange = {
            sheetState.ignoredInterfacesDraft = it.sanitizeIgnoredInterfaceSelectors()
        },
        onDismissRequest = { sheetState.closeIgnoredInterfaces() },
        onSave = { interfaces ->
            updateAppState { state ->
                state.copy(ignoredInterfaces = interfaces)
            }
            sheetState.closeIgnoredInterfaces()
        },
    )
    PrivateAddressBottomSheet(
        show = sheetState.showPrivateAddresses,
        selectedCidrs = sheetState.privateAddressCidrsDraft,
        onSelectedCidrsChange = { sheetState.privateAddressCidrsDraft = it.sanitizePrivateAddressCidrs() },
        onDismissRequest = { sheetState.showPrivateAddresses = false },
        onSave = { cidrs ->
            updateAppState { state -> state.copy(privateAddressCidrs = cidrs.sanitizePrivateAddressCidrs()) }
            sheetState.showPrivateAddresses = false
        },
    )
    TunBypassRuleSetBottomSheet(
        show = sheetState.showTunBypassRuleSets,
        saving = validating,
        choices = tunBypassRuleSetChoices,
        selectedTags = sheetState.tunBypassRuleSetTagsDraft,
        onSelectedTagsChange = { tags ->
            sheetState.tunBypassRuleSetTagsDraft = sanitizeTunBypassRuleSetTags(tags)
        },
        onDismissRequest = { sheetState.showTunBypassRuleSets = false },
        onSave = { tags ->
            validateAndCommit(
                operation = "save_root_bypass_rule_sets",
                transform = { state ->
                    state.copy(tunBypassRuleSetTags = sanitizeTunBypassRuleSetTags(tags))
                },
                close = { sheetState.showTunBypassRuleSets = false },
            )
        },
    )
    TunSharedNetworkBottomSheet(
        show = sheetState.showTunSharedNetwork,
        showEbpfOptions = appState.runMode == RunModeEbpf,
        enableLocalDns = appState.enableLocalDns,
        ebpfSharedDataPlane = sheetState.ebpfSharedDataPlaneDraft,
        ebpfSharedDnsMode = sheetState.ebpfSharedDnsModeDraft,
        onEbpfSharedDataPlaneChange = { sheetState.ebpfSharedDataPlaneDraft = it },
        onEbpfSharedDnsModeChange = { sheetState.ebpfSharedDnsModeDraft = it },
        interfaces = sheetState.tunSharedNetworkInterfacesDraft,
        onInterfacesChange = { interfaces ->
            sheetState.tunSharedNetworkInterfacesDraft =
                interfaces.sanitizeTunSharedNetworkInterfaces()
        },
        onDismissRequest = { sheetState.showTunSharedNetwork = false },
        onSave = { interfaces, dataPlane, dnsMode ->
            updateAppState { state ->
                state.copy(
                    tunSharedNetworkInterfaces = interfaces.sanitizeTunSharedNetworkInterfaces(),
                    ebpfSharedDataPlane = if (state.runMode == RunModeEbpf) dataPlane else state.ebpfSharedDataPlane,
                    ebpfSharedDnsMode = if (state.runMode == RunModeEbpf) dnsMode else state.ebpfSharedDnsMode,
                )
            }
            sheetState.showTunSharedNetwork = false
        },
    )

    // Apple networkQuality test — overlays the Settings page rather than
    // pushing a new route. The primary sheet owns outbound selection and the
    // Start/Cancel action; its settings icon opens a second sheet for the
    // four test parameters (config URL, max runtime, serial, HTTP/3).
    val networkQualityController = rememberNetworkQualityTestController()
    NetworkQualityTestSheet(
        controller = networkQualityController,
        show = sheetState.showNetworkQualityTest,
        onDismiss = {
            networkQualityController.close()
            sheetState.showNetworkQualityTest = false
        },
    )
    NetworkQualitySettingsSheet(
        controller = networkQualityController,
        onDismissRequest = { networkQualityController.showSettings = false },
    )

    // Appearance > 个性化 — apply-immediately popup for theme, accent colour,
    // network activity chart style and the auto-hide navigation bar switch.
    PersonalizationSettingsBottomSheet(
        show = sheetState.showPersonalizationSettings,
        colorModeOptions = colorModeOptions,
        colorMode = appState.colorMode,
        keyColorOptions = keyColorOptions,
        seedIndex = appState.seedIndex,
        chartStyleOptions = chartStyleOptions,
        networkActivityStyle = appState.networkActivityStyle,
        navigationBarStyle = appState.navigationBarStyle,
        mainSwitchLocation = appState.mainSwitchLocation,
        quickSettingsTileLongPress = appState.quickSettingsTileLongPress,
        autoHideNavigationBar = appState.autoHideNavigationBar,
        onColorModeChange = { index ->
            updateAppState { state -> state.copy(colorMode = index) }
        },
        onSeedIndexChange = { index ->
            updateAppState { state -> state.copy(seedIndex = index) }
        },
        onNetworkActivityStyleChange = { index ->
            updateAppState { state -> state.copy(networkActivityStyle = index) }
        },
        onNavigationBarStyleChange = { style ->
            updateAppState { state -> state.copy(navigationBarStyle = style) }
        },
        onMainSwitchLocationChange = { location ->
            updateAppState { state -> state.copy(mainSwitchLocation = location) }
        },
        onQuickSettingsTileLongPressChange = { action ->
            updateAppState { state -> state.copy(quickSettingsTileLongPress = action) }
        },
        onAutoHideNavigationBarChange = { enabled ->
            updateAppState { state -> state.copy(autoHideNavigationBar = enabled) }
        },
        onDismissRequest = { sheetState.showPersonalizationSettings = false },
    )
}
