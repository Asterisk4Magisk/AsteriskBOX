// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

@file:OptIn(
    kotlinx.coroutines.FlowPreview::class,
)

package features.singbox

import androidx.compose.foundation.layout.fillMaxHeight
import android.os.SystemClock
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.AppServices
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalHomeServiceControl
import app.LocalIsWideScreen
import app.LocalMainDestinationState
import app.LocalNavigator
import app.LocalUpdateAppState
import app.R
import app.collectAppState
import app.modes.MainSwitchLocationHomeCard
import app.modes.NetworkActivityStyleLines
import app.modes.RunModeBpf2Socks
import app.modes.RunModeEbpf
import app.modes.RunModeTproxy
import app.modes.RunModeTun
import app.modes.RunModeTun2Socks
import app.modes.RunModeVpnService
import app.modes.SingBoxModeDirect
import app.modes.SingBoxModeGlobal
import app.modes.SingBoxModeRule
import app.navigation.MainDestination
import engine.singbox.config.APP_DIRECT_OUTBOUND
import engine.singbox.config.APP_GLOBAL_SELECTOR
import engine.singbox.runtime.SingBoxProxiesState
import engine.singbox.runtime.SingBoxRuntimeRepository
import engine.singbox.runtime.SingBoxRuntimeState
import engine.singbox.runtime.SingBoxTrafficSample
import engine.singbox.runtime.SingBoxTrafficState
import engine.singbox.runtime.canStartProxyDelayTest
import engine.singbox.runtime.allDelayTestingBaselines
import features.home.HomeControllerState
import features.home.HomeModeRuntimeAction
import features.home.HomeMonitoringOverviewState
import features.home.HomeNetworkActivityState
import features.home.HomeServiceOperation
import features.home.HomeNetworkRowKind
import features.home.HomeNetworkSampleLimit
import features.home.HomeServiceStatus
import features.home.HomeUnavailableValue
import features.home.buildHomeControllerState
import features.home.buildHomeModeChange
import features.home.buildHomeModeOperationState
import features.home.buildHomeMonitoringOverviewState
import features.home.buildHomeNetworkActivityState
import ui.charts.buildNetworkActivityLineBands
import features.home.formatHomeRuntimeBytes
import features.home.formatHomeServiceUptime
import features.monitoring.MonitoringIntent
import features.monitoring.ObserveMonitoring
import features.monitoring.resource.ProcessStatsSourceKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import ui.layout.LocalAdaptiveWindow
import ui.charts.DottedWaveformDotRadius
import ui.charts.buildNetworkActivityWaveform
import ui.charts.drawDottedWaveform
import ui.charts.drawSmoothAreaLine
import ui.charts.rememberDottedWaveformRamp
import ui.components.AsteriskFocusSurface
import ui.components.AsteriskPageCard
import ui.components.AsteriskScaffold
import ui.components.AsteriskSegmentItem
import ui.components.AsteriskSegmentedControl
import ui.components.AsteriskTopAppBar
import ui.layout.pageContentPaddingWithCutout
import ui.layout.pageListPadding
import ui.theme.AsteriskMotion
import ui.theme.FocusDensity
import utils.toReadableBytes
import kotlin.time.Duration.Companion.milliseconds
import app.navigation.Route as AppRoute
import ui.icons.AsteriskIcons as Icons

private data class HomeTrafficPresentation(
    val traffic: SingBoxTrafficState,
    val samples: List<SingBoxTrafficSample>,
)

private fun AppServices.homeTrafficPresentationSnapshot(): HomeTrafficPresentation {
    val runtimeState = singBoxRuntime.state.value
    return HomeTrafficPresentation(
        traffic = runtimeState.traffic,
        samples = singBoxRuntime.trafficHistorySnapshot(HomeNetworkSampleLimit),
    )
}

private fun AppServices.homeMonitoringOverviewSnapshot() =
    buildHomeMonitoringOverviewState(monitoring.state.value)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SingBoxDashboardPage(
    padding: PaddingValues,
) {
    val appState by LocalAppStateStore.current.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val services = LocalAppServices.current
    val trafficPresentation by remember(services.singBoxRuntime) {
        services.singBoxRuntime.state
            .map { state -> state.traffic }
            .sample(HomeUiSampleIntervalMillis.milliseconds)
            .map { traffic ->
                HomeTrafficPresentation(
                    traffic = traffic,
                    samples = services.singBoxRuntime.trafficHistorySnapshot(HomeNetworkSampleLimit),
                )
            }
            .distinctUntilChanged()
    }.collectAsState(initial = services.homeTrafficPresentationSnapshot())
    val monitoringOverviewState by remember(services.monitoring) {
        services.monitoring.state
            .map(::buildHomeMonitoringOverviewState)
            .distinctUntilChanged()
    }.collectAsState(initial = services.homeMonitoringOverviewSnapshot())
    val navigator = LocalNavigator.current
    val isWideScreen = LocalIsWideScreen.current
    val listState = rememberLazyListState()
    ObserveMonitoring(MonitoringIntent.Home)
    val serviceControl = LocalHomeServiceControl.current
    val showServiceSwitch = appState.mainSwitchLocation == MainSwitchLocationHomeCard
    val serviceOperationInProgress = serviceControl.serviceOperationInProgress
    val modeOperationInProgress = serviceControl.modeOperationInProgress
    val controllerState = remember(appState.proxyRunning, appState.runMode, appState.singBoxMode) {
        buildHomeControllerState(appState)
    }
    val networkActivityState = remember(appState.proxyRunning, trafficPresentation) {
        buildHomeNetworkActivityState(
            appState = appState,
            traffic = trafficPresentation.traffic,
            networkSamples = trafficPresentation.samples,
        )
    }
    val latestAppState = rememberUpdatedState(appState)

    val modeFailedMessage = stringResource(R.string.home_mode_change_failed)
    val mainDestinationState = LocalMainDestinationState.current

    fun changeMode(mode: Int) {
        if (serviceControl.busy) return
        val stateSnapshot = latestAppState.value
        val modeChange = buildHomeModeChange(
            appState = stateSnapshot,
            currentMode = stateSnapshot.singBoxMode,
            requestedMode = mode,
        ) ?: return
        val previousMode = stateSnapshot.singBoxMode
        if (modeChange.persistSelection) {
            updateAppState { state -> state.copy(singBoxMode = mode) }
        }
        if (modeChange.runtimeAction != HomeModeRuntimeAction.None) {
            val operationState = buildHomeModeOperationState(modeChange.runtimeAction)
            serviceControl.modeOperationInProgress = operationState.modeOperationInProgress
            services.appScope.launch {
                try {
                    val failure = when (modeChange.runtimeAction) {
                        HomeModeRuntimeAction.None -> null
                        HomeModeRuntimeAction.PatchRuntime ->
                            services.singBoxRuntime.patchMode(modeChange.runtimeAppState).exceptionOrNull()
                    }
                    failure?.let { error ->
                        if (modeChange.persistSelection) {
                            updateAppState { state ->
                                if (state.singBoxMode == mode) {
                                    state.copy(singBoxMode = previousMode)
                                } else {
                                    state
                                }
                            }
                        }
                        services.tipNotifier.showError(error, modeFailedMessage)
                    }
                } finally {
                    serviceControl.modeOperationInProgress = false
                }
            }
        }
    }

    AsteriskScaffold(
        topBar = {
            AsteriskTopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
            )
        },
    ) { innerPadding ->
        val contentPadding = pageContentPaddingWithCutout(
            innerPadding = innerPadding,
            outerPadding = padding,
            isWideScreen = isWideScreen,
        )
        val listPadding = pageListPadding(contentPadding)

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = listPadding,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("overview") {
                BoxWithConstraints(HomeContentModifier) {
                    val sideBySide = LocalAdaptiveWindow.current.showTwoColumns &&
                        maxWidth >= 690.dp && LocalDensity.current.fontScale <= 1.3f
                    val stackActivityHeading = sideBySide && maxWidth < NetworkActivityInlineHeadingWidth
                    FlowRow(
                        modifier = Modifier.fillMaxWidth()
                            .animateContentSize(animationSpec = AsteriskMotion.contentSize()),
                        maxItemsInEachRow = if (sideBySide) 2 else 1,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(if (isWideScreen) 12.dp else 16.dp),
                    ) {
                        val tileModifier = Modifier.weight(1f)
                            .then(if (sideBySide) Modifier.fillMaxRowHeight() else Modifier)
                        Box(tileModifier) {
                            HomeControllerCard(
                                fillRow = sideBySide,
                                controllerState = controllerState,
                                showServiceSwitch = showServiceSwitch,
                                serviceOperationInProgress = serviceOperationInProgress,
                                modeOperationInProgress = modeOperationInProgress,
                                onModeSelected = ::changeMode,
                                onOpenProxies = {
                                    mainDestinationState?.select(MainDestination.Proxies)
                                },
                            )
                        }
                        Box(tileModifier) {
                            NetworkActivityCard(
                                fillRow = sideBySide,
                                networkActivityState = networkActivityState,
                                chartStyle = appState.networkActivityStyle,
                                stackHeading = stackActivityHeading,
                                awaitingSamples = appState.proxyRunning ||
                                    serviceControl.operation == HomeServiceOperation.Starting,
                            )
                        }
                    }
                }
            }
            item("monitoring") {
                // Equal row weights use the tallest card's intrinsic height for all four cards.
                Column(
                    modifier = HomeContentModifier.height(IntrinsicSize.Max),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MonitoringEntryCard(
                            title = stringResource(R.string.home_monitor_resource),
                            icon = Icons.Rounded.Memory,
                            onClick = { navigator.push(AppRoute.ResourceMonitor) },
                            modifier = Modifier.weight(1f),
                        ) {
                            TileInlineMetric(
                                label = stringResource(R.string.monitor_resource_card_cpu),
                                value = homeResourceCpuText(monitoringOverviewState),
                            )
                            Spacer(Modifier.height(6.dp))
                            TileInlineMetric(
                                label = stringResource(R.string.monitor_resource_card_memory),
                                value = homeResourceMemoryText(monitoringOverviewState),
                            )
                        }
                        MonitoringEntryCard(
                            title = stringResource(R.string.home_monitor_connections),
                            icon = Icons.Rounded.Lan,
                            onClick = { navigator.push(AppRoute.ConnectionsMonitor) },
                            modifier = Modifier.weight(1f),
                        ) {
                            TileInlineMetric(
                                label = stringResource(R.string.monitor_filter_direct),
                                value = monitoringOverviewState.directConnectionCount
                                    ?.takeIf { monitoringOverviewState.serviceRunning }?.toString() ?: HomeUnavailableValue,
                            )
                            Spacer(Modifier.height(6.dp))
                            TileInlineMetric(
                                label = stringResource(R.string.monitor_filter_proxy),
                                value = monitoringOverviewState.proxyConnectionCount
                                    ?.takeIf { monitoringOverviewState.serviceRunning }?.toString() ?: HomeUnavailableValue,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MonitoringEntryCard(
                            title = stringResource(R.string.home_monitor_traffic),
                            icon = Icons.Rounded.DataUsage,
                            onClick = { navigator.push(AppRoute.TrafficMonitor) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = stringResource(R.string.home_traffic_today),
                                    modifier = Modifier.alignByBaseline(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = monitoringValueText(monitoringOverviewState.todayTrafficBytes.toReadableBytes()),
                                    modifier = Modifier.weight(1f).alignByBaseline(),
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontSize = 22.sp,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.End,
                                    maxLines = 1,
                                    softWrap = false,
                                    autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 22.sp),
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                TrafficMetric(
                                    label = stringResource(R.string.home_accumulated_upload),
                                    value = formatHomeRuntimeBytes(networkActivityState.accumulatedUploadBytes),
                                )
                                TrafficMetric(
                                    label = stringResource(R.string.home_accumulated_download),
                                    value = formatHomeRuntimeBytes(networkActivityState.accumulatedDownloadBytes),
                                )
                            }
                        }
                        MonitoringEntryCard(
                            title = stringResource(R.string.home_monitor_network),
                            icon = Icons.Rounded.Public,
                            onClick = { navigator.push(AppRoute.NetworkMonitor) },
                            modifier = Modifier.weight(1f),
                        ) {
                            val [ipv4, ipv6] = homeNetworkValues(monitoringOverviewState)
                            TileStackedMetric(label = stringResource(R.string.common_ipv4), value = ipv4)
                            Spacer(Modifier.height(2.dp))
                            TileStackedMetric(label = stringResource(R.string.common_ipv6), value = ipv6)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeControllerCard(
    fillRow: Boolean,
    controllerState: HomeControllerState,
    showServiceSwitch: Boolean,
    serviceOperationInProgress: Boolean,
    modeOperationInProgress: Boolean,
    onModeSelected: (Int) -> Unit,
    onOpenProxies: () -> Unit,
) {
    val uptime = rememberServiceUptimeText()
    // The runtime line keeps its slot when the service is down, so the status
    // card never changes height between running and stopped states.
    val runtimeText = uptime ?: HomeServiceUptimePlaceholder
    val serviceEnabled = controllerState.serviceStatus == HomeServiceStatus.Enabled
    val serviceControl = LocalHomeServiceControl.current
    val operationLabelRes = serviceControl.inProgressLabelRes
        .takeUnless { !showServiceSwitch && serviceControl.operation == HomeServiceOperation.Applying }
    val serviceStatus = stringResource(
        operationLabelRes ?: if (serviceEnabled) R.string.home_service_enabled else R.string.home_service_disabled,
    )
    val colors = MaterialTheme.colorScheme
    val colorAnimationSpec = AsteriskMotion.effects<Color>()
    // Stopped uses the error scheme so the hero reads as "needs attention".
    val heroContainer by animateColorAsState(
        targetValue = if (serviceEnabled) colors.primary else colors.error,
        animationSpec = colorAnimationSpec,
        label = "home-service-container-color",
    )
    val heroContent by animateColorAsState(
        targetValue = if (serviceEnabled) colors.onPrimary else colors.onError,
        animationSpec = colorAnimationSpec,
        label = "home-service-content-color",
    )
    val modeChipContainer by animateColorAsState(
        targetValue = if (serviceEnabled) colors.secondaryContainer else colors.onError,
        animationSpec = colorAnimationSpec,
        label = "home-service-mode-chip-container-color",
    )
    val modeChipContent by animateColorAsState(
        targetValue = if (serviceEnabled) colors.onSecondaryContainer else colors.error,
        animationSpec = colorAnimationSpec,
        label = "home-service-mode-chip-content-color",
    )
    // The secondary layer is the base card: the accent card sits inside it and
    // the strip below that inner card is the "chin" holding the mode switch.
    Surface(
        modifier = HomeContentModifier.then(if (fillRow) Modifier.fillMaxHeight() else Modifier),
        shape = RoundedCornerShape(HomeChinOuterRadius),
        color = homeChinBaseColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(HomeChinInset),
            verticalArrangement = Arrangement.spacedBy(HomeChinStripPadding),
        ) {
            AsteriskFocusSurface(
                title = serviceStatus,
                modifier = Modifier.fillMaxWidth(),
                density = FocusDensity.Large,
                // The runtime now sits where the mode label used to be: right under
                // the service status line.
                summary = runtimeText,
                // Monospace keeps the --:--:-- placeholder exactly as wide as the
                // running clock, so the card never resizes when the service starts.
                summaryStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                summaryContentDescription = uptime
                    ?.let { value -> stringResource(R.string.home_service_uptime, value) }
                    ?: serviceStatus,
                stateIcon = if (serviceEnabled) Icons.Rounded.VpnLock else Icons.Rounded.PublicOff,
                // The inner card is the accent one, matching the accent color
                // picked in Settings > Personalization.
                containerColor = heroContainer,
                contentColor = heroContent,
                // Inset by exactly the radius difference, so the gap to the
                // base card stays even along the straight edges and around the
                // corner arcs alike.
                shapeOverride = RoundedCornerShape(HomeChinInnerRadius),
                primaryAction = {
                    if (showServiceSwitch) {
                        HomeServiceSwitch(
                            checked = serviceEnabled,
                            containerColor = heroContainer,
                            contentColor = heroContent,
                        )
                    } else {
                        ServiceModeChip(
                            modeLabel = runModeLabel(controllerState.runMode),
                            containerColor = modeChipContainer,
                            contentColor = modeChipContent,
                        )
                    }
                },
                forcePrimaryActionStacked = shouldStackHomeServiceRuntimeSummary(),
            )
            HomeCurrentNodeRow(
                singBoxMode = controllerState.singBoxMode,
                serviceEnabled = serviceEnabled,
                onOpenProxies = onOpenProxies,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(),
            ) {
                AsteriskSegmentedControl(
                    items = homeModeOptions().map { option ->
                        AsteriskSegmentItem(value = option.mode, label = option.label)
                    },
                    selectedValue = controllerState.singBoxMode,
                    onSelected = onModeSelected,
                    enabled = !serviceOperationInProgress && !modeOperationInProgress,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    checkedContainerColor = MaterialTheme.colorScheme.primary,
                    checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    textStyle = MaterialTheme.typography.labelMedium,
                    // Fill the 48dp touch target so it adds no invisible vertical gap.
                    minHeight = 48.dp,
                )
            }
        }
    }
}

/** The slice of the runtime the current-node row reads; it changes only with the proxy snapshot or a test. */
private data class HomeNodeRuntime(
    val running: Boolean = false,
    val proxies: SingBoxProxiesState = SingBoxProxiesState(),
    val delayTestingBaselines: Map<String, Long> = emptyMap(),
    val delayFailedNodes: Set<String> = emptySet(),
)

private fun SingBoxRuntimeRepository.homeNodeRuntimeSnapshot() = state.value.toHomeNodeRuntime()

private fun SingBoxRuntimeState.toHomeNodeRuntime() = HomeNodeRuntime(
    running = running,
    proxies = proxies,
    delayTestingBaselines = allDelayTestingBaselines,
    delayFailedNodes = delayFailureBaselines.keys,
)

/**
 * Current node: caption + alias, no surface of its own, opening the proxy tab. Kept apart from the
 * hero so a proxy snapshot or a delay test recomposes only this row. Rule mode names the default
 * route's group, since individual connections can match other rules.
 */
@Composable
private fun HomeCurrentNodeRow(
    singBoxMode: Int,
    serviceEnabled: Boolean,
    onOpenProxies: () -> Unit,
) {
    val services = LocalAppServices.current
    val singBoxRuntime = services.singBoxRuntime
    // The unsampled flow pushes a traffic sample every second; map it down first.
    val runtime by remember(singBoxRuntime) {
        singBoxRuntime.state
            .map { state -> state.toHomeNodeRuntime() }
            .distinctUntilChanged()
    }.collectAsState(initial = singBoxRuntime.homeNodeRuntimeSnapshot())
    val appState by LocalAppStateStore.current.collectAppState()
    val latestAppState = rememberUpdatedState(appState)
    val directMode = singBoxMode == SingBoxModeDirect
    val outbound = remember(runtime.proxies, singBoxMode, appState.routeFinal) {
        runtime.proxies.homeOutbound(singBoxMode, appState.routeFinal)
    }
    val currentOutbound = outbound.node
    // The runtime reports managed tags (outbound_7_...), so map the active one
    // back to the alias the user gave the node.
    val currentOutboundAlias = remember(currentOutbound, appState) {
        managedOutboundAlias(appState, currentOutbound)
    }
    val groupLabel = remember(outbound.group, appState) {
        managedOutboundAlias(appState, outbound.group)
    }
    val outboundLabel = when {
        directMode -> stringResource(R.string.sing_box_mode_direct)
        currentOutbound == APP_DIRECT_OUTBOUND -> stringResource(R.string.routing_direct)
        currentOutbound == APP_GLOBAL_SELECTOR -> stringResource(R.string.routing_global)
        !currentOutboundAlias.isNullOrBlank() -> currentOutboundAlias
        else -> stringResource(R.string.home_current_outbound_none)
    }
    val title = when {
        singBoxMode != SingBoxModeRule -> stringResource(R.string.home_current_node_title)
        outbound.group == APP_GLOBAL_SELECTOR -> stringResource(R.string.routing_global)
        else -> groupLabel ?: stringResource(R.string.common_unknown)
    }
    val testableNode = outbound.testableNode?.takeIf { serviceEnabled && runtime.running }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Reserve the delay chip's 48dp touch target plus the row's vertical padding.
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onOpenProxies)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Dns,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = outboundLabel,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (testableNode != null) {
            val node = runtime.proxies.nodeByName[testableNode]
            // Same resolution as the proxy list, so both show one status for the node.
            val status = resolveSingBoxProxyDelayStatus(
                nodeName = testableNode,
                delay = node?.delay,
                delayUpdatedAtEpochSeconds = node?.delayUpdatedAtEpochSeconds,
                testingBaselines = runtime.delayTestingBaselines,
                failedNodes = runtime.delayFailedNodes,
            )
            NodeDelayChip(
                status = status,
                delayMs = node?.delay,
                onClick = {
                    if (singBoxRuntime.state.value.canStartProxyDelayTest(testableNode)) {
                        services.appScope.launch {
                            singBoxRuntime.testProxyDelay(latestAppState.value, testableNode)
                        }
                    }
                },
            )
            Spacer(Modifier.width(6.dp))
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun homeChinBaseColor(): Color = lerp(
    MaterialTheme.colorScheme.secondaryContainer,
    MaterialTheme.colorScheme.surface,
    0.55f,
)

@Composable
private fun NetworkActivityCard(
    networkActivityState: HomeNetworkActivityState,
    chartStyle: Int,
    fillRow: Boolean,
    stackHeading: Boolean,
    awaitingSamples: Boolean,
) {
    val cardModifier = if (fillRow) {
        val minimumHeight = if (stackHeading) 216.dp else 184.dp
        HomeContentModifier.fillMaxHeight().heightIn(min = minimumHeight)
    } else {
        HomeContentModifier
    }
    AsteriskPageCard(modifier = cardModifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillRow) Modifier.fillMaxHeight() else Modifier)
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            if (stackHeading) {
                NetworkActivityTitle()
                Spacer(Modifier.height(4.dp))
                NetworkActivityRates(state = networkActivityState)
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    NetworkActivityTitle(modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    NetworkActivityRates(
                        state = networkActivityState,
                        modifier = Modifier.weight(1.6f),
                        arrangement = Arrangement.End,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            val plotModifier = Modifier.fillMaxWidth().then(
                if (fillRow) Modifier.weight(1f)
                else Modifier.height(
                    if (LocalIsWideScreen.current && !networkActivityState.hasNetworkSamples) 80.dp
                    else NetworkActivityChartHeight,
                ),
            )
            when {
                !networkActivityState.hasNetworkSamples -> Box(
                    modifier = plotModifier,
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (fillRow && awaitingSamples) R.string.home_waiting_for_network_samples
                            else R.string.home_no_network_activity,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                chartStyle == NetworkActivityStyleLines -> NetworkActivityLineChart(
                    state = networkActivityState,
                    reserveAxisSpace = fillRow,
                    modifier = plotModifier,
                )

                else -> NetworkActivityChart(
                    state = networkActivityState,
                    reserveAxisSpace = fillRow,
                    modifier = plotModifier,
                )
            }
        }
    }
}

@Composable
private fun NetworkActivityTitle(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.home_network_activity),
        modifier = modifier,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun NetworkActivityRates(
    state: HomeNetworkActivityState,
    modifier: Modifier = Modifier,
    arrangement: Arrangement.Horizontal = Arrangement.Start,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = arrangement,
    ) {
        NetworkSpeedValue(
            icon = Icons.Rounded.ArrowUpward,
            iconDescription = stringResource(R.string.monitor_connections_upload),
            tint = MaterialTheme.colorScheme.tertiary,
            value = formatHomeSpeed(state.uploadBytesPerSecond),
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(NetworkSpeedPairSpacing))
        NetworkSpeedValue(
            icon = Icons.Rounded.ArrowDownward,
            iconDescription = stringResource(R.string.monitor_connections_download),
            tint = MaterialTheme.colorScheme.primary,
            value = formatHomeSpeed(state.downloadBytesPerSecond),
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
private fun NetworkActivityAxisLabel(
    scaleBytes: Long,
    reserveSpace: Boolean,
    modifier: Modifier = Modifier,
) {
    if (scaleBytes <= 0L && !reserveSpace) return
    Text(
        text = if (scaleBytes > 0L) formatHomeSpeed(scaleBytes) else "",
        modifier = modifier.heightIn(min = NetworkActivityAxisLabelHeight),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        lineHeight = 14.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}

/**
 * Line variant of the network activity chart: download and upload are drawn as two smooth curves on
 * one shared scale (each taller than the other by exactly their ratio, since both are bytes per
 * second), and each curve carries a decorative gradient down to the baseline.
 */
@Composable
private fun NetworkActivityLineChart(
    state: HomeNetworkActivityState,
    reserveAxisSpace: Boolean,
    modifier: Modifier = Modifier,
) {
    val samples = state.networkSamples
    val bands = remember(samples) { buildNetworkActivityLineBands(samples, NetworkActivitySlotCount, download = { it.down }, upload = { it.up }) }
    val downloadColor = MaterialTheme.colorScheme.primary
    val uploadColor = MaterialTheme.colorScheme.tertiary
    Column(modifier = modifier) {
        // Both curves share one scale, so the axis carries one label: the top of that scale.
        // It gets a thin row of its own so the plot keeps the full card width.
        NetworkActivityAxisLabel(
            scaleBytes = bands.scaleBytes,
            reserveSpace = reserveAxisSpace,
            modifier = Modifier.align(Alignment.End),
        )
        Canvas(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (bands.sampleCount == 0) return@Canvas
            val strokeWidth = NetworkActivityAreaStrokeWidth.toPx()
            drawSmoothAreaLine(values = bands.downloadEdge, color = downloadColor, strokeWidth = strokeWidth)
            drawSmoothAreaLine(values = bands.uploadEdge, color = uploadColor, strokeWidth = strokeWidth)
        }
    }
}

/** Latency readout for the active node: tap re-tests it. */
@Composable
private fun NodeDelayChip(
    status: SingBoxProxyDelayStatus,
    delayMs: Int?,
    onClick: () -> Unit,
) {
    val text = when (status) {
        SingBoxProxyDelayStatus.Testing -> stringResource(R.string.sing_box_proxies_delay_testing)
        SingBoxProxyDelayStatus.NotTested -> stringResource(R.string.sing_box_proxies_delay_not_tested)
        SingBoxProxyDelayStatus.Failed -> stringResource(R.string.sing_box_proxies_delay_status_failed)
        SingBoxProxyDelayStatus.Measured -> stringResource(R.string.monitor_milliseconds, delayMs ?: 0)
    }
    val tint = when (status) {
        SingBoxProxyDelayStatus.Testing, SingBoxProxyDelayStatus.NotTested -> MaterialTheme.colorScheme.onSurfaceVariant
        SingBoxProxyDelayStatus.Failed -> singBoxDelayTint(-1)
        SingBoxProxyDelayStatus.Measured -> singBoxDelayTint(delayMs)
    }
    Row(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun NetworkSpeedValue(
    icon: ImageVector,
    iconDescription: String,
    tint: Color,
    value: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = iconDescription,
            tint = tint,
            modifier = Modifier.size(NetworkSpeedIconSize),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = value,
            // Tabular figures keep the two rates from jittering as digits change.
            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 22.sp),
        )
    }
}

@Composable
private fun NetworkActivityChart(
    state: HomeNetworkActivityState,
    reserveAxisSpace: Boolean,
    modifier: Modifier = Modifier,
) {
    val samples = state.networkSamples
    val waveform = remember(samples) {
        buildNetworkActivityWaveform(samples, NetworkActivitySlotCount, download = { it.down }, upload = { it.up })
    }
    val downloadRamp = rememberDottedWaveformRamp(MaterialTheme.colorScheme.primary)
    val uploadRamp = rememberDottedWaveformRamp(MaterialTheme.colorScheme.tertiary)
    Column(modifier = modifier) {
        NetworkActivityAxisLabel(
            scaleBytes = waveform.downloadScaleBytes,
            reserveSpace = reserveAxisSpace,
            modifier = Modifier.align(Alignment.End),
        )
        Canvas(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (waveform.sampleCount == 0) return@Canvas
            val dotRadius = DottedWaveformDotRadius.toPx()
            drawDottedWaveform(
                amplitudes = waveform.download,
                slotCount = NetworkActivitySlotCount,
                dotRadius = dotRadius,
                direction = NetworkActivityDownloadDirection,
                ramp = downloadRamp,
                verticalDotPitch = dotRadius * NetworkActivityVerticalPitchScale,
            )
            drawDottedWaveform(
                amplitudes = waveform.upload,
                slotCount = NetworkActivitySlotCount,
                dotRadius = dotRadius,
                direction = NetworkActivityUploadDirection,
                ramp = uploadRamp,
                verticalDotPitch = dotRadius * NetworkActivityVerticalPitchScale,
            )
        }
        // The far edge of each half owns its own scale, so a slow upload never
        // inherits the download range.
        NetworkActivityAxisLabel(
            scaleBytes = waveform.uploadScaleBytes,
            reserveSpace = reserveAxisSpace,
            modifier = Modifier.align(Alignment.End),
        )
    }
}

@Composable
private fun MonitoringEntryCard(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = modifier.heightIn(min = HomeMonitoringTileHeight),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            // Caption-sized title next to its glyph: the numbers below are what the tile is for.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

/** Label above its value, e.g. the two addresses on the network tile. */
@Composable
private fun TileStackedMetric(label: String, value: String) {
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = "$label $value"
        },
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = value,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Full-width rows share a trailing value edge and align text by its baseline. */
@Composable
private fun TileInlineMetric(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(
            text = label,
            modifier = Modifier.alignByBaseline(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = monitoringValueText(value),
            modifier = Modifier.weight(1f).alignByBaseline(),
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = 22.sp),
        )
    }
}

/** Keep the existing byte and CPU formatting, with quieter, smaller units. */
@Composable
private fun monitoringValueText(value: String): AnnotatedString {
    val unitStart = value.indexOf(' ').takeIf { it >= 0 } ?: value.indexOf('%')
    return buildAnnotatedString {
        if (unitStart < 0) {
            append(value)
        } else {
            append(value.substring(0, unitStart))
            withStyle(
                SpanStyle(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            ) {
                append(value.substring(unitStart))
            }
        }
    }
}

@Composable
private fun TrafficMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = "$label $value"
        },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f).alignByBaseline(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = monitoringValueText(value),
            modifier = Modifier.alignByBaseline(),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 12.sp),
        )
    }
}

@Composable
private fun runModeLabel(runMode: Int): String {
    return stringResource(
        when (runMode) {
            RunModeTproxy -> R.string.home_run_mode_tproxy
            RunModeTun -> R.string.home_run_mode_tun
            RunModeTun2Socks -> R.string.home_run_mode_tun2socks
            RunModeBpf2Socks -> R.string.home_run_mode_bpf2socks
            RunModeEbpf -> R.string.home_run_mode_ebpf
            else -> R.string.settings_run_mode_vpn_service
        },
    )
}

@Composable
private fun homeResourceCpuText(monitoringState: HomeMonitoringOverviewState): String {
    if (!monitoringState.serviceRunning) return stringResource(R.string.home_value_unavailable)
    return monitoringState.resourceCpuPercent
        ?.let { value -> "%.1f%%".format(value) }
        ?: stringResource(R.string.home_value_unavailable)
}

@Composable
private fun homeResourceMemoryText(monitoringState: HomeMonitoringOverviewState): String {
    if (!monitoringState.serviceRunning) return stringResource(R.string.home_value_unavailable)
    return monitoringState.resourceMemoryBytes
        ?.toReadableBytes()
        ?: stringResource(R.string.home_value_unavailable)
}

@Composable
private fun homeNetworkValues(homeState: HomeMonitoringOverviewState): Pair<String, String> {
    val unavailable = stringResource(R.string.home_value_unavailable)
    val ipv4 = homeState.networkRows
        .firstOrNull { row -> row.kind == HomeNetworkRowKind.Ipv4 }
        ?.value ?: unavailable
    val ipv6 = homeState.networkRows
        .firstOrNull { row -> row.kind == HomeNetworkRowKind.Ipv6 }
        ?.value ?: unavailable
    return ipv4 to ipv6
}

@Composable
private fun homeModeOptions(): List<HomeModeOption> {
    return listOf(
        HomeModeOption(
            SingBoxModeRule,
            stringResource(R.string.sing_box_mode_rule),
        ),
        HomeModeOption(
            SingBoxModeGlobal,
            stringResource(R.string.sing_box_mode_global),
        ),
        HomeModeOption(
            SingBoxModeDirect,
            stringResource(R.string.sing_box_mode_direct),
        ),
    )
}

@Composable
private fun formatHomeSpeed(bytes: Long?): String {
    return if (bytes == null) {
        formatHomeRuntimeBytes(null)
    } else {
        stringResource(R.string.monitor_speed_per_second, formatHomeRuntimeBytes(bytes))
    }
}

private data class HomeModeOption(
    val mode: Int,
    val label: String,
)

private const val HomeUiSampleIntervalMillis = 1_000L

private const val HomeServiceUptimePlaceholder = "--:--:--"

// The x-axis keeps this many fixed columns no matter how many samples are buffered; the newest
// sample sits in the rightmost column. It mirrors the sample limit of the home traffic state.
// The lattice pitch doubles as the vertical step, so a wide card would only get a few rows; this
// keeps rows at 2.6 dot diameters instead, which is fine enough to read a burst.
private const val NetworkActivityVerticalPitchScale = 2.6f

private const val NetworkActivitySlotCount = HomeNetworkSampleLimit

private val HomeMonitoringTileHeight = 126.dp

private val NetworkActivityChartHeight = 120.dp
private val NetworkActivityInlineHeadingWidth = 852.dp

/** One thin row per axis label; the plot keeps everything else. */
private val NetworkActivityAxisLabelHeight = 14.dp
private val NetworkSpeedIconSize = 18.dp
private val NetworkSpeedPairSpacing = 14.dp
private val NetworkActivityAreaStrokeWidth = 2.dp

// Download grows upwards from the middle, upload grows downwards; both share the same x positions.
private const val NetworkActivityDownloadDirection = -1f
private const val NetworkActivityUploadDirection = 1f

private val HomeContentModifier = Modifier
    .widthIn(max = 1120.dp)
    .fillMaxWidth()

// The secondary base card, the accent card nested inside it, and the inset
// that leaves the chin strip visible below the inner card.
private val HomeChinOuterRadius = 28.dp
private val HomeChinInnerRadius = 22.dp
// Equal to outer - inner radius, so the ring between the two cards is even
// along the edges and around the rounded corners.
private val HomeChinInset = 6.dp
private val HomeChinStripPadding = 6.dp

@Composable
private fun shouldStackHomeServiceRuntimeSummary(): Boolean =
    LocalWindowInfo.current.containerSize.width / LocalDensity.current.density < 360f

@Composable
private fun rememberServiceUptimeText(): String? {
    val appState by LocalAppStateStore.current.collectAppState()
    val services = LocalAppServices.current
    val uptimeMillis by produceState<Long?>(null, appState.proxyRunning, appState.runMode) {
        value = null
        if (!appState.proxyRunning) return@produceState
        if (appState.runMode == RunModeVpnService) {
            services.monitoring.state.first { state ->
                state.resource.source == ProcessStatsSourceKind.VpnProcess && state.resource.uptimeMillis != null
            }
        } else {
            services.singBoxRuntime.state.first { it.serviceStartedAtMillis > 0L }
        }
        while (true) {
            value = if (appState.runMode == RunModeVpnService) {
                val resource = services.monitoring.state.value.resource
                resource.uptimeMillis
                    .takeIf { resource.source == ProcessStatsSourceKind.VpnProcess }
                    ?.let { it + (SystemClock.elapsedRealtime() - resource.uptimeMeasuredAtElapsedMillis).coerceAtLeast(0L) }
            } else {
                services.singBoxRuntime.state.value.serviceStartedAtMillis
                    .takeIf { it > 0L }
                    ?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) }
            }
            delay(1_000L.milliseconds)
        }
    }
    if (!appState.proxyRunning) return null
    return formatHomeServiceUptime(uptimeMillis)
}

@Composable
private fun HomeServiceSwitch(
    checked: Boolean,
    containerColor: Color,
    contentColor: Color,
) {
    val control = LocalHomeServiceControl.current
    val label = stringResource(
        control.inProgressLabelRes
            ?: if (checked) R.string.home_service_stop else R.string.home_service_start,
    )
    val checkedTrackColor = MaterialTheme.colorScheme.secondaryContainer

    Switch(
        checked = checked,
        onCheckedChange = { control.toggleService() },
        modifier = Modifier.semantics { contentDescription = label },
        enabled = !control.busy,
        thumbContent = {
            Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                if (control.serviceOperationInProgress) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = LocalContentColor.current,
                        strokeWidth = 2.dp,
                    )
                } else if (checked) {
                    Icon(imageVector = Icons.Rounded.Check, contentDescription = null)
                }
            }
        },
        colors = SwitchDefaults.colors(
            checkedThumbColor = containerColor,
            checkedTrackColor = checkedTrackColor,
            checkedIconColor = contentColor,
            uncheckedThumbColor = contentColor,
            uncheckedTrackColor = Color.Transparent,
            uncheckedBorderColor = contentColor,
            disabledCheckedThumbColor = containerColor,
            disabledCheckedTrackColor = checkedTrackColor,
            disabledCheckedIconColor = contentColor,
            disabledUncheckedThumbColor = contentColor,
            disabledUncheckedTrackColor = Color.Transparent,
            disabledUncheckedBorderColor = contentColor,
            disabledUncheckedIconColor = containerColor,
        ),
    )
}

@Composable
private fun ServiceModeChip(
    modeLabel: String,
    containerColor: Color,
    contentColor: Color,
) {
    // Muted chip: secondaryContainer on onSecondaryContainer.
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = modeLabel,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}
