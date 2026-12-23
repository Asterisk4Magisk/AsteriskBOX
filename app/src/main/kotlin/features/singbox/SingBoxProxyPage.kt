// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.singbox

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.AppState
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalIsWideScreen
import app.LocalUpdateAppState
import app.ManagedOutboundChoice
import app.R
import app.collectAppState
import app.isManagedSingBoxTag
import app.managedOutboundGroupLandingTag
import app.outboundSelectionTag
import app.managedOutboundGroupSelectorTag
import app.modes.SingBoxProxyGroupLayoutExpandable
import app.modes.SingBoxProxyGroupLayoutTabs
import app.modes.SingBoxProxyLayoutAuto
import app.modes.SingBoxProxyLayoutDouble
import app.modes.SingBoxProxyLayoutMultiple
import app.modes.SingBoxProxyLayoutSingle
import app.modes.SingBoxProxySortDefault
import app.modes.SingBoxProxySortDelay
import app.modes.SingBoxProxySortName
import app.selectableManagedOutbounds
import app.withSelectorSelection
import engine.singbox.config.APP_GLOBAL_SELECTOR
import engine.singbox.config.parseSingBoxJson
import engine.singbox.plugin.PluginOutbounds
import engine.singbox.plugin.xrayOnlyVlessFeatures
import engine.singbox.runtime.SingBoxProxiesState
import engine.singbox.runtime.canStartUserDelayTest
import engine.singbox.runtime.canStartProxyDelayTest
import engine.singbox.runtime.allDelayTestingBaselines
import engine.singbox.runtime.SingBoxProxyGroup
import engine.singbox.runtime.SingBoxProxyNode
import engine.singbox.runtime.SingBoxRuntimeRepository
import engine.singbox.runtime.SingBoxRuntimeState
import features.proxy.ProxyGroupLocator
import features.proxy.ProxySearchTypes
import features.proxy.proxyNodeTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import ui.components.AsteriskDropdownMenuItem
import ui.components.AsteriskExpansionIndicator
import ui.components.AsteriskExpressiveCard
import ui.components.AsteriskFilterChip
import ui.components.AsteriskModalBottomSheet
import ui.components.AsteriskOverflowMenuButton
import ui.components.AsteriskScaffold
import ui.components.AsteriskSearchTopAppBar
import ui.components.AsteriskSelectionCard
import ui.components.AsteriskTopBarControls
import ui.components.ProxyNodeDelayLine
import ui.components.localizedLabel
import ui.components.sheetBottomInsetPadding
import ui.feedback.AndroidToastTipNotifier
import ui.isInDarkTheme
import ui.layout.LocalAdaptiveWindow
import ui.layout.ProxyNodeLayout
import ui.layout.pageContentPaddingWithCutout
import ui.layout.pageListPadding
import ui.theme.AsteriskMotion
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import ui.icons.AsteriskIcons as Icons

private data class SingBoxProxyPageRuntimeState(
    val proxies: SingBoxProxiesState,
    val proxiesRefreshing: Boolean,
    val delayTestingTarget: String?,
    val nodeDelayTesting: Set<String>,
    val userDelayTestAllowed: Boolean,
    val delayTestingCompleted: Int,
    val delayTestingTotal: Int,
    val delayTestingBaselines: Map<String, Long>,
    val delayFailedNodes: Set<String>,
    val lastError: String,
)

private fun SingBoxRuntimeState.toProxyPageRuntimeState() = SingBoxProxyPageRuntimeState(
    proxies = proxies,
    proxiesRefreshing = proxiesRefreshing,
    delayTestingTarget = delayTestingTarget,
    nodeDelayTesting = nodeDelayTesting.keys,
    userDelayTestAllowed = canStartUserDelayTest,
    delayTestingCompleted = delayTestingCompleted,
    delayTestingTotal = delayTestingTotal,
    delayTestingBaselines = allDelayTestingBaselines,
    delayFailedNodes = delayFailureBaselines.keys,
    lastError = lastError,
)

private data class SingBoxDelaySortSnapshot(
    val proxies: SingBoxProxiesState,
    val baselines: Map<String, Long>,
    val failedNodes: Set<String>,
)

@Composable
fun SingBoxProxyPage(
    padding: PaddingValues,
) {
    val isWideScreen = LocalIsWideScreen.current
    val appState by LocalAppStateStore.current.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val services = LocalAppServices.current
    SingBoxProxyContent(
        padding = padding,
        appState = appState,
        updateAppState = updateAppState,
        runtime = services.singBoxRuntime,
        appScope = services.appScope,
        tipNotifier = services.tipNotifier,
        isWideScreen = isWideScreen,
    )
}

@Composable
internal fun SingBoxProxyContent(
    padding: PaddingValues,
    appState: AppState,
    updateAppState: ((AppState) -> AppState) -> Unit,
    runtime: SingBoxRuntimeRepository,
    appScope: CoroutineScope,
    tipNotifier: AndroidToastTipNotifier,
    isWideScreen: Boolean,
    topBarHeader: @Composable () -> Unit = {},
    navigationIcon: @Composable () -> Unit = {},
    extraActions: @Composable () -> Unit = {},
    containerColor: Color = MaterialTheme.colorScheme.background,
) {
    val initialRuntimeState = remember(runtime) { runtime.state.value.toProxyPageRuntimeState() }
    val runtimeState by remember(runtime) {
        runtime.state
            .map(SingBoxRuntimeState::toProxyPageRuntimeState)
            .distinctUntilChanged()
    }.collectAsState(initial = initialRuntimeState)
    val scope = rememberCoroutineScope()
    val runtimeUnavailableMessage = stringResource(R.string.sing_box_proxies_runtime_unavailable)
    val selectFailedMessage = stringResource(R.string.sing_box_proxies_select_failed)
    val delayFailedMessage = stringResource(R.string.sing_box_proxies_delay_failed)

    LaunchedEffect(
        runtime,
        appState.proxyRunning,
        appState.runMode,
    ) {
        if (appState.proxyRunning) {
            runtime.refreshProxies(appState)
        }
    }
    val runtimeProxies = runtimeState.proxies
    val runtimeHasProxySnapshot = runtimeProxies.groups.isNotEmpty()
    val contentState = resolveSingBoxProxyContentState(
        serviceRunning = appState.proxyRunning,
        hasProxyGroups = runtimeHasProxySnapshot,
        refreshing = runtimeState.proxiesRefreshing,
    )
    val proxies = if (contentState == SingBoxProxyContentState.ServiceStopped) {
        SingBoxProxiesState()
    } else {
        runtimeProxies
    }
    val globalGroupName = stringResource(R.string.routing_global)
    val unavailableLabel = stringResource(R.string.common_unavailable)
    val outboundChoices = selectableManagedOutbounds(appState)
    val landingTagsByMember = remember(appState.outbounds) {
        appState.outbounds.associate { it.tag to managedOutboundGroupLandingTag(it.id) }
    }
    val runtimeTags = remember(proxies.groups) {
        proxies.groups.flatMap { group -> listOf(group.name) + group.all }.distinct()
    }
    val choicesByTag = buildMap {
        outboundChoices.forEach { choice ->
            put(choice.tag, choice)
            landingTagsByMember[choice.tag]?.let { put(it, choice) }
        }
        runtimeTags.forEach { tag ->
            if (tag !in this) get(appState.outboundSelectionTag(tag))?.let { put(tag, it) }
        }
    }
    // Plugin outbounds run as core `socks` outbounds; show the protocol they carry.
    val outboundProtocolTypes = remember(
        appState.outboundGroups, appState.outbounds, appState.selectors, appState.pluginProtocols, runtimeTags,
    ) {
        val types = appState.outbounds.associate { it.tag to it.type } + appState.selectors.associate { it.tag to it.type }
        val landings = appState.outboundGroups.associate { it.id to it.landing }
        buildMap {
            appState.outbounds.forEach { outbound ->
                types[landings[outbound.groupId]]?.let { type -> put(managedOutboundGroupLandingTag(outbound.id), type) }
                val plugin = PluginOutbounds.requirementFor(outbound.type, appState.pluginProtocols) {
                    runCatching { parseSingBoxJson(outbound.json).xrayOnlyVlessFeatures().isNotEmpty() }
                        .getOrDefault(false)
                }
                if (plugin != null) {
                    put(outbound.tag, outbound.type)
                }
            }
            runtimeTags.forEach { tag ->
                val source = appState.outboundSelectionTag(tag)
                if (tag != source && landingTagsByMember[source] != tag) types[source]?.let { put(tag, it) }
            }
        }
    }
    val outboundDisplayNames = choicesByTag.mapValues { [_, choice] ->
        choice.localizedLabel()
    }
    val outboundDisplayNamesWithoutGroup = choicesByTag.mapValues { [_, choice] ->
        choice.localizedLabel(includeGroupName = false)
    }
    val managedGroupNames = appState.outboundGroups.associate { group ->
        managedOutboundGroupSelectorTag(group.id, group.name) to group.name
    }
    fun groupNodeDisplayNames(group: SingBoxProxyGroup?) = if (
        group != null && group.name in managedGroupNames
    ) {
        outboundDisplayNamesWithoutGroup
    } else {
        outboundDisplayNames
    }
    val visibleGroups = remember(
        proxies.groups,
        managedGroupNames,
        globalGroupName,
        outboundDisplayNames,
        unavailableLabel,
    ) {
        prioritizeGlobalSingBoxProxyGroup(proxies).groups.map { group ->
            group.copy(
                displayName = managedGroupNames[group.name]
                    ?: globalGroupName.takeIf { group.name == APP_GLOBAL_SELECTOR }
                    ?: outboundDisplayNames[group.name]
                    ?: group.name.visibleRuntimeName(unavailableLabel),
            )
        }
    }
    val visibleProxies = remember(proxies, visibleGroups) { proxies.copy(groups = visibleGroups) }
    val visibleGroupsByName = remember(visibleGroups) { visibleGroups.associateBy(SingBoxProxyGroup::name) }
    val jumpToGroupLabel = stringResource(R.string.sing_box_proxies_jump_to_group)
    val runtimeAvailable = contentState == SingBoxProxyContentState.Ready
    val runtimeErrorDetails = stringResource(
        R.string.common_error_details,
        runtimeUnavailableMessage,
        runtimeState.lastError,
    )
    val groupNames = remember(visibleGroups) { visibleGroups.map(SingBoxProxyGroup::name) }
    var selectedGroupName by rememberSaveable { mutableStateOf(groupNames.firstOrNull().orEmpty()) }
    val resolvedSelectedGroupName = selectedGroupName.takeIf { groupName -> groupName in groupNames }
        ?: groupNames.firstOrNull().orEmpty()
    val testingTarget = runtimeState.delayTestingTarget
    val delaySortEnabled = appState.singBoxProxySort == SingBoxProxySortDelay
    val refreshDelaySort = delaySortEnabled && (testingTarget != null || runtimeState.nodeDelayTesting.isNotEmpty())
    val latestDelaySort = rememberUpdatedState(
        SingBoxDelaySortSnapshot(visibleProxies, runtimeState.delayTestingBaselines, runtimeState.delayFailedNodes),
    )
    var delaySortSnapshot by remember { mutableStateOf<SingBoxDelaySortSnapshot?>(null) }
    LaunchedEffect(refreshDelaySort) {
        if (!refreshDelaySort) {
            delaySortSnapshot = null
            return@LaunchedEffect
        }
        delaySortSnapshot = latestDelaySort.value
        while (true) {
            delay(3_000L.milliseconds)
            delaySortSnapshot = latestDelaySort.value
        }
    }
    val sortSnapshot = if (refreshDelaySort) delaySortSnapshot ?: latestDelaySort.value else latestDelaySort.value
    val sortOrderKey: Any = if (delaySortEnabled) sortSnapshot else Unit
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val selectedGroup = visibleGroupsByName[resolvedSelectedGroupName]
    val groupLayout = if (appState.singBoxProxyGroupLayout == SingBoxProxyGroupLayoutExpandable) {
        SingBoxProxyGroupLayoutExpandable
    } else {
        SingBoxProxyGroupLayoutTabs
    }
    val window = LocalAdaptiveWindow.current
    val topBarGroup = selectedGroup?.takeIf {
        groupLayout == SingBoxProxyGroupLayoutTabs && window.hasSeparatingFold && window.height < 480.dp
    }
    val proxyLayout = resolveSingBoxProxyLayout(appState.singBoxProxyLayout, isWideScreen)
    val columns = resolveSingBoxProxyColumns(proxyLayout)
    val nodeLayout = remember(columns) { ProxyNodeLayout(columns) }
    var pendingSelections by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val selectionRequests = remember { mutableMapOf<String, Any>() }
    val locator = remember(appState.proxyRunning, groupLayout) { ProxyGroupLocator() }
    locator.ObserveGroups(groupNames)
    var searchResetTrigger by remember { mutableIntStateOf(0) }
    var expandedGroupNames by rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    val keyword = searchQuery.trim()
    val visibleSearchMetadataKey: Any = if (keyword.isEmpty()) {
        Unit
    } else {
        val types = remember { ProxySearchTypes<String, SingBoxProxyNode>(SingBoxProxyNode::type) }
        remember(visibleProxies.nodeByName) { types.snapshot(visibleProxies.nodeByName) }
    }
    var searchCollapsedGroupNames by remember(keyword) { mutableStateOf<Set<String>>(emptySet()) }
    val resolvedSelectedGroupIndex = groupNames.indexOf(resolvedSelectedGroupName).coerceAtLeast(0)
    val groupPagerState = key(groupNames, groupLayout) {
        rememberPagerState(
            initialPage = resolvedSelectedGroupIndex,
            pageCount = { groupNames.size.coerceAtLeast(1) },
        )
    }
    val pagerMotion = AsteriskMotion.spatial<Float>()
    val contentEffectsMotion = AsteriskMotion.effects<Float>()

    LaunchedEffect(groupNames) {
        pendingSelections = pendingSelections.filterKeys { groupName -> groupName in groupNames }
        expandedGroupNames = expandedGroupNames.filter { groupName -> groupName in groupNames }.toSet()
        if (selectedGroupName !in groupNames) {
            selectedGroupName = groupNames.firstOrNull().orEmpty()
        }
        val lastIndex = groupNames.lastIndex
        if (groupLayout == SingBoxProxyGroupLayoutTabs && lastIndex >= 0 && groupPagerState.currentPage > lastIndex) {
            groupPagerState.scrollToPage(lastIndex)
        }
    }

    LaunchedEffect(resolvedSelectedGroupName, groupNames, groupLayout) {
        if (groupLayout != SingBoxProxyGroupLayoutTabs) return@LaunchedEffect
        val selectedIndex = groupNames.indexOf(resolvedSelectedGroupName)
        if (
            selectedIndex >= 0 &&
            !groupPagerState.isScrollInProgress &&
            groupPagerState.currentPage != selectedIndex
        ) {
            groupPagerState.animateScrollToPage(
                page = selectedIndex,
                animationSpec = pagerMotion,
            )
        }
    }

    LaunchedEffect(groupPagerState, groupNames) {
        if (groupLayout != SingBoxProxyGroupLayoutTabs) return@LaunchedEffect
        snapshotFlow { groupPagerState.targetPage }
            .collect { page ->
                groupNames.getOrNull(page)?.let { groupName ->
                    if (selectedGroupName != groupName) {
                        selectedGroupName = groupName
                    }
                }
            }
    }

    fun requireRuntime(): Boolean {
        if (!runtimeAvailable) {
            val message = runtimeState.lastError.takeIf(String::isNotBlank)
                ?.let { runtimeErrorDetails }
                ?: runtimeUnavailableMessage
            scope.launch { tipNotifier.show(message) }
            return false
        }
        return true
    }

    fun selectProxy(group: SingBoxProxyGroup, node: SingBoxProxyNode) {
        if (!isSingBoxProxyGroupSelectable(group)) return
        if (!requireRuntime()) return
        val pendingProxyName = pendingSelections[group.name]
        if (pendingProxyName == node.name || (pendingProxyName == null && group.now == node.name)) return
        pendingSelections = pendingSelections + (group.name to node.name)
        val request = Any()
        selectionRequests[group.name] = request
        // Finish the DNS transaction even if this page leaves composition.
        appScope.launch(Dispatchers.Main.immediate) {
            runtime.selectProxy(appState, group.name, node.name)
                .onSuccess {
                    if (selectionRequests[group.name] === request) {
                        pendingSelections = pendingSelections - group.name
                        selectionRequests.remove(group.name)
                    }
                    if (isSingBoxProxySelectionPersistent(group)) {
                        updateAppState { state ->
                            state.withSelectorSelection(group.name, node.name)
                        }
                    }
                }
                .onFailure { error ->
                    if (selectionRequests[group.name] === request) {
                        pendingSelections = pendingSelections - group.name
                        selectionRequests.remove(group.name)
                    }
                    tipNotifier.showError(error, selectFailedMessage)
                }
        }
    }

    fun testGroup(group: SingBoxProxyGroup) {
        if (!requireRuntime() || !runtimeState.userDelayTestAllowed) return
        val groupName = group.name
        appScope.launch {
            runtime.testGroupDelay(appState, groupName)
                .onFailure { error -> tipNotifier.showError(error, delayFailedMessage) }
        }
    }

    fun testProxy(node: SingBoxProxyNode) {
        if (!requireRuntime() || !runtime.state.value.canStartProxyDelayTest(node.name)) return
        val proxyName = node.name
        appScope.launch {
            runtime.testProxyDelay(appState, proxyName)
                .onFailure { error -> tipNotifier.showError(error, delayFailedMessage) }
        }
    }

    fun clearSearchForJump(name: String): Boolean {
        val group = visibleGroupsByName[name] ?: return false
        val current = (pendingSelections[name] ?: group.now).takeIf(String::isNotBlank)
        val shouldClear = shouldClearSearchForProxyGroupJump(
            groupLayout = groupLayout,
            query = searchQuery,
            targetGroup = group,
            targetNodeName = current,
            visibleProxies = visibleProxies,
            displayNames = groupNodeDisplayNames(group),
            protocolTypes = outboundProtocolTypes,
        )
        if (!shouldClear) return false
        searchQuery = ""
        searchResetTrigger++
        return true
    }

    fun jumpToProxyGroup(group: SingBoxProxyGroup) {
        clearSearchForJump(group.name)
        selectedGroupName = group.name
        if (groupLayout == SingBoxProxyGroupLayoutExpandable) {
            expandedGroupNames = expandedGroupNames + group.name
            searchCollapsedGroupNames = searchCollapsedGroupNames - group.name
        }
        locator.locate(group.name, jumpQuery = searchQuery)
    }

    AsteriskScaffold(
        containerColor = containerColor,
        topBar = {
            Column {
                topBarHeader()
                AsteriskSearchTopAppBar(
                    query = searchQuery,
                    onQueryChange = { query ->
                        if (searchQuery != query) {
                            searchQuery = query
                            locator.cancel()
                        }
                    },
                    searchResetTrigger = searchResetTrigger,
                    placeholder = stringResource(R.string.sing_box_proxies_search),
                    searchAvailable = contentState != SingBoxProxyContentState.ServiceStopped,
                    title = { Text(stringResource(R.string.sing_box_proxies_title)) },
                    navigationIcon = navigationIcon,
                    beforeSearch = {
                        if (topBarGroup != null) {
                            ProxyGroupActions(
                                canLocate = (pendingSelections[topBarGroup.name] ?: topBarGroup.now).isNotBlank(),
                                testing = !runtimeState.userDelayTestAllowed && testingTarget == topBarGroup.name,
                                delayTestEnabled = runtimeAvailable && runtimeState.userDelayTestAllowed,
                                onLocate = { locator.locate(topBarGroup.name) },
                                onDelayTest = { testGroup(topBarGroup) },
                            )
                        }
                    },
                    actions = {
                        extraActions()
                        AnimatedVisibility(
                            visible = contentState != SingBoxProxyContentState.ServiceStopped,
                            enter = AsteriskMotion.fadeEnter(contentEffectsMotion),
                            exit = AsteriskMotion.fadeExit(contentEffectsMotion),
                        ) {
                            SingBoxProxyOptionsMenu(
                                groupLayout = groupLayout,
                                layout = appState.singBoxProxyLayout,
                                sort = resolveSingBoxProxySort(appState.singBoxProxySort),
                                onGroupLayoutChange = { layout ->
                                    updateAppState { state -> state.copy(singBoxProxyGroupLayout = layout) }
                                },
                                onLayoutChange = { layout ->
                                    updateAppState { state ->
                                        state.copy(singBoxProxyLayout = layout)
                                    }
                                },
                                onSortChange = { sort ->
                                    updateAppState { state ->
                                        state.copy(singBoxProxySort = sort)
                                    }
                                },
                            )
                        }
                    },
                )
                AnimatedVisibility(
                    visible = groupLayout == SingBoxProxyGroupLayoutTabs &&
                        contentState != SingBoxProxyContentState.ServiceStopped && visibleProxies.groups.size > 1,
                    enter = AsteriskMotion.contentEnter(),
                    exit = AsteriskMotion.contentExit(),
                ) {
                    AsteriskTopBarControls(alignEndToAppBarActions = true) {
                        if (visibleProxies.groups.size > 1) {
                            ProxyGroupTabs(
                                groups = visibleProxies.groups,
                                selectedGroupName = resolvedSelectedGroupName,
                                onSelectedGroupNameChange = { groupName ->
                                    locator.cancel()
                                    selectedGroupName = groupName
                                },
                                onReselectCurrentGroup = { locator.locate(resolvedSelectedGroupName) },
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        val contentPadding = pageContentPaddingWithCutout(
            innerPadding = innerPadding,
            outerPadding = padding,
            isWideScreen = isWideScreen,
        )
        val expandable = groupLayout == SingBoxProxyGroupLayoutExpandable && visibleProxies.groups.isNotEmpty()
        val floatingGroup = selectedGroup?.takeUnless { expandable || topBarGroup != null }
        val listPadding = pageListPadding(contentPadding, bottomExtra = if (floatingGroup == null) 12.dp else 104.dp)

        AnimatedContent(
            targetState = contentState == SingBoxProxyContentState.ServiceStopped,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = AsteriskMotion.fadeThrough(contentEffectsMotion),
            label = "proxy-service-availability",
        ) { serviceStopped ->
            if (serviceStopped) {
                SingBoxProxyServiceStoppedState(
                    modifier = Modifier.padding(contentPadding),
                )
            } else {
                Box {
                    if (expandable) {
                        // Selection is read from the live group and does not affect member order.
                        val groupStructure = remember(visibleGroups) { visibleGroups.map { it.copy(now = "") } }
                        val sections = remember(
                            groupStructure,
                            visibleSearchMetadataKey,
                            outboundProtocolTypes,
                            sortOrderKey,
                            keyword,
                            appState.singBoxProxySort,
                            managedGroupNames,
                            outboundDisplayNames,
                            outboundDisplayNamesWithoutGroup,
                        ) {
                            reduceSingBoxProxyGroupSections(
                                proxies = visibleProxies,
                                sortProxies = sortSnapshot.proxies,
                                query = keyword,
                                sort = appState.singBoxProxySort,
                                displayNamesForGroup = ::groupNodeDisplayNames,
                                protocolTypes = outboundProtocolTypes,
                                testingBaselines = sortSnapshot.baselines,
                                failedNodes = sortSnapshot.failedNodes,
                            )
                        }
                        fun isExpanded(group: SingBoxProxyGroup) = if (keyword.isNotEmpty()) {
                            group.name !in searchCollapsedGroupNames
                        } else {
                            group.name in expandedGroupNames
                        }
                        val gridState = rememberLazyGridState()
                        var previousKeyword by remember { mutableStateOf(keyword) }
                        LaunchedEffect(keyword) {
                            if (previousKeyword != keyword) {
                                previousKeyword = keyword
                                if (locator.pendingGroup == null) gridState.scrollToItem(0)
                            }
                        }
                        locator.ObserveGrid(
                            grid = gridState,
                            columns = columns,
                            query = searchQuery,
                            clearSearchIfNeeded = ::clearSearchForJump,
                        ) { name ->
                            resolveExpandableProxyLocateTarget(
                                sections = sections,
                                targetGroupName = name,
                                currentNodeName = pendingSelections[name] ?: visibleGroupsByName[name]?.now,
                                columns = columns,
                                isExpanded = ::isExpanded,
                            )
                        }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = listPadding,
                            verticalArrangement = Arrangement.spacedBy(nodeLayout.rowSpacing),
                            horizontalArrangement = Arrangement.spacedBy(nodeLayout.columnSpacing),
                        ) {
                            if (sections.isEmpty()) {
                                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                                    SingBoxProxyEmptyCard()
                                }
                            }
                            sections.forEach { [sampledGroup, nodes] ->
                                val group = visibleGroupsByName[sampledGroup.name] ?: sampledGroup
                                val expanded = isExpanded(group)
                                val currentName = pendingSelections[group.name] ?: group.now
                                val displayNames = groupNodeDisplayNames(group)
                                item(
                                    key = "group:${group.name}",
                                    contentType = "group",
                                    span = { GridItemSpan(maxLineSpan) },
                                ) {
                                    SingBoxProxyGroupCard(
                                        group = group,
                                        currentDisplayName = displayNames[currentName]
                                            ?: currentName.visibleRuntimeName(unavailableLabel),
                                        expanded = expanded,
                                        testing = !runtimeState.userDelayTestAllowed && testingTarget == group.name,
                                        testingCompleted = runtimeState.delayTestingCompleted,
                                        testingTotal = runtimeState.delayTestingTotal,
                                        delayTestEnabled = runtimeAvailable && runtimeState.userDelayTestAllowed,
                                        canLocate = currentName in nodes,
                                        pulseHighlightId = locator.highlightId(group.name),
                                        onToggle = {
                                            selectedGroupName = group.name
                                            if (keyword.isNotEmpty()) {
                                                searchCollapsedGroupNames = if (expanded) searchCollapsedGroupNames + group.name
                                                    else searchCollapsedGroupNames - group.name
                                            } else {
                                                expandedGroupNames = if (expanded) expandedGroupNames - group.name
                                                    else expandedGroupNames + group.name
                                            }
                                        },
                                        onLocate = {
                                            selectedGroupName = group.name
                                            expandedGroupNames = expandedGroupNames + group.name
                                            searchCollapsedGroupNames = searchCollapsedGroupNames - group.name
                                            locator.locate(group.name)
                                        },
                                        onDelayTest = { testGroup(group) },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = AsteriskMotion.contentFade(),
                                            placementSpec = AsteriskMotion.contentPlacement(),
                                            fadeOutSpec = AsteriskMotion.fastEffects(),
                                        ),
                                    )
                                }
                                if (expanded) {
                                    if (nodes.isEmpty()) {
                                        item(key = "empty:${group.name}", span = { GridItemSpan(maxLineSpan) }) {
                                            SingBoxProxyEmptyCard(
                                                modifier = Modifier.animateItem(
                                                    fadeInSpec = AsteriskMotion.contentFade(),
                                                    placementSpec = AsteriskMotion.contentPlacement(),
                                                    fadeOutSpec = AsteriskMotion.fastEffects(),
                                                ),
                                            )
                                        }
                                    }
                                    itemsIndexed(
                                        items = nodes,
                                        key = { index, name -> singBoxProxyNodeGridItemKey(name, index, delaySortEnabled, group.name) },
                                        contentType = { _, _ -> "node" },
                                    ) { _, nodeName ->
                                        val node = proxies.node(nodeName)
                                        val jumpTargetGroup = resolveJumpTargetProxyGroup(node.name, visibleGroupsByName)
                                        val selectionBehavior = resolveSingBoxProxySelectionBehavior(group, runtimeAvailable)
                                        val onSelect: (() -> Unit)? = if (selectionBehavior.canSelect) {
                                            { selectProxy(group, node) }
                                        } else {
                                            null
                                        }
                                        SingBoxProxyNodeCard(
                                            node = node,
                                            choice = choicesByTag[node.name],
                                            includeGroupName = group.name !in managedGroupNames,
                                            protocolType = outboundProtocolTypes[node.name] ?: node.type,
                                            selected = isSingBoxProxyNodeCurrent(group, node.name, pendingSelections),
                                            selectionEnabled = selectionBehavior.cardEnabled,
                                            delayTestEnabled = runtimeAvailable,
                                            layout = nodeLayout,
                                            delayStatus = resolveSingBoxProxyDelayStatus(
                                                nodeName = node.name,
                                                delay = node.delay,
                                                delayUpdatedAtEpochSeconds = node.delayUpdatedAtEpochSeconds,
                                                testingBaselines = runtimeState.delayTestingBaselines,
                                                failedNodes = runtimeState.delayFailedNodes,
                                            ),
                                            testing = node.name in runtimeState.nodeDelayTesting || node.name in runtimeState.delayTestingBaselines,
                                            onSelect = onSelect,
                                            onDelayTest = { testProxy(node) },
                                            pulseHighlightId = locator.highlightId(group.name, node.name),
                                            onLongClick = jumpTargetGroup?.let { target -> { jumpToProxyGroup(target) } },
                                            onLongClickLabel = jumpTargetGroup?.let { jumpToGroupLabel },
                                            modifier = Modifier.animateItem(
                                                fadeInSpec = AsteriskMotion.contentFade(),
                                                placementSpec = AsteriskMotion.contentPlacement(),
                                                fadeOutSpec = AsteriskMotion.fastEffects(),
                                            ).fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    } else SingBoxProxyGroupPager(
                        state = groupPagerState,
                        modifier = Modifier.fillMaxSize(),
                        onUserDragStart = { locator.cancel() },
                    ) { page ->
                        val group = visibleProxies.groups.getOrNull(page)
                        val pageDisplayNames = groupNodeDisplayNames(group)
                        val pageNodes = remember(
                            group?.name,
                            group?.all,
                            visibleSearchMetadataKey,
                            outboundProtocolTypes,
                            sortOrderKey,
                            keyword,
                            appState.singBoxProxySort,
                            pageDisplayNames,
                        ) {
                            reduceSingBoxProxyNodeNames(
                                group = group,
                                proxies = visibleProxies,
                                sortProxies = sortSnapshot.proxies,
                                query = keyword,
                                sort = resolveSingBoxProxySort(appState.singBoxProxySort),
                                displayNames = pageDisplayNames,
                                testingBaselines = sortSnapshot.baselines,
                                failedNodes = sortSnapshot.failedNodes,
                                protocolTypes = outboundProtocolTypes,
                            )
                        }
                        val selectedNodeName = (pendingSelections[group?.name] ?: group?.now).orEmpty().takeIf(String::isNotBlank)
                        val pageGridState = rememberLazyGridState()
                        locator.ObserveGrid(
                            grid = pageGridState,
                            columns = columns,
                            query = searchQuery,
                            clearSearchIfNeeded = ::clearSearchForJump,
                            pager = groupPagerState,
                            page = page,
                            pageGroup = group?.name,
                        ) {
                            val index = selectedNodeName?.let(pageNodes::indexOf) ?: -1
                            if (index < 0) null else proxyNodeTarget(0, index, columns, pageNodes[index])
                        }

                        Box(Modifier.fillMaxSize()) {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(columns),
                                state = pageGridState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = listPadding,
                                verticalArrangement = Arrangement.spacedBy(nodeLayout.rowSpacing),
                                horizontalArrangement = Arrangement.spacedBy(nodeLayout.columnSpacing),
                            ) {
                                if (group == null) {
                                    item(
                                        key = "empty",
                                        span = { GridItemSpan(maxLineSpan) },
                                    ) {
                                        if (contentState == SingBoxProxyContentState.Loading) {
                                            SingBoxProxyLoadingCard()
                                        } else {
                                            SingBoxProxyEmptyCard()
                                        }
                                    }
                                } else if (pageNodes.isEmpty()) {
                                    item(
                                        key = "group_empty:${group.name}",
                                        span = { GridItemSpan(maxLineSpan) },
                                    ) {
                                        SingBoxProxyEmptyCard()
                                    }
                                } else {
                                    itemsIndexed(
                                        items = pageNodes,
                                        key = { index, name -> singBoxProxyNodeGridItemKey(name, index, delaySortEnabled, group.name) },
                                    ) { _, nodeName ->
                                        val node = proxies.node(nodeName)
                                        val jumpTargetGroup = resolveJumpTargetProxyGroup(node.name, visibleGroupsByName)
                                        val selectionBehavior =
                                            resolveSingBoxProxySelectionBehavior(
                                                group = group,
                                                runtimeAvailable = runtimeAvailable,
                                            )
                                        val onSelect: (() -> Unit)? =
                                            if (selectionBehavior.canSelect) {
                                                { selectProxy(group, node) }
                                            } else {
                                                null
                                            }
                                        SingBoxProxyNodeCard(
                                            modifier = Modifier
                                                .animateItem()
                                                .fillMaxWidth(),
                                            node = node,
                                            choice = choicesByTag[node.name],
                                            includeGroupName = group.name !in managedGroupNames,
                                            protocolType = outboundProtocolTypes[node.name] ?: node.type,
                                            selected = isSingBoxProxyNodeCurrent(
                                                group = group,
                                                nodeName = node.name,
                                                pendingSelections = pendingSelections,
                                            ),
                                            selectionEnabled = selectionBehavior.cardEnabled,
                                            delayTestEnabled = runtimeAvailable,
                                            layout = nodeLayout,
                                            delayStatus = resolveSingBoxProxyDelayStatus(
                                                nodeName = node.name,
                                                delay = node.delay,
                                                delayUpdatedAtEpochSeconds =
                                                    node.delayUpdatedAtEpochSeconds,
                                                testingBaselines =
                                                    runtimeState.delayTestingBaselines,
                                                failedNodes = runtimeState.delayFailedNodes,
                                            ),
                                            testing = node.name in runtimeState.nodeDelayTesting || node.name in runtimeState.delayTestingBaselines,
                                            onSelect = onSelect,
                                            onDelayTest = { testProxy(node) },
                                            pulseHighlightId = locator.highlightId(group.name, node.name),
                                            onLongClick = jumpTargetGroup?.let { target -> { jumpToProxyGroup(target) } },
                                            onLongClickLabel = jumpTargetGroup?.let { jumpToGroupLabel },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    floatingGroup?.let { group ->
                        ProxyFloatingActions(
                            runtimeAvailable = runtimeAvailable && runtimeState.userDelayTestAllowed,
                            testing = !runtimeState.userDelayTestAllowed && testingTarget == group.name,
                            testingCompleted = runtimeState.delayTestingCompleted,
                            testingTotal = runtimeState.delayTestingTotal,
                            canLocate = (pendingSelections[group.name] ?: group.now).isNotBlank(),
                            onLocate = { locator.locate(group.name) },
                            onDelayTest = { testGroup(group) },
                            bottomPadding = contentPadding.calculateBottomPadding(),
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxyGroupActions(
    canLocate: Boolean,
    testing: Boolean,
    delayTestEnabled: Boolean,
    onLocate: () -> Unit,
    onDelayTest: () -> Unit,
) {
    IconButton(onClick = onLocate, enabled = canLocate, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Rounded.MyLocation, stringResource(R.string.sing_box_proxies_locate_selected))
    }
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        if (testing) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            IconButton(onClick = onDelayTest, enabled = delayTestEnabled) {
                Icon(Icons.Rounded.Speed, stringResource(R.string.sing_box_proxies_group_test))
            }
        }
    }
}

@Composable
private fun SingBoxProxyGroupCard(
    group: SingBoxProxyGroup,
    currentDisplayName: String,
    expanded: Boolean,
    testing: Boolean,
    testingCompleted: Int,
    testingTotal: Int,
    delayTestEnabled: Boolean,
    canLocate: Boolean,
    onToggle: () -> Unit,
    onLocate: () -> Unit,
    onDelayTest: () -> Unit,
    modifier: Modifier = Modifier,
    pulseHighlightId: Long = 0L,
) {
    val expansionState = stringResource(
        if (expanded) R.string.sing_box_proxies_group_expanded else R.string.sing_box_proxies_group_collapsed,
    )
    AsteriskExpressiveCard(
        selected = expanded,
        onClick = onToggle,
        highlightTrigger = pulseHighlightId,
        modifier = modifier.fillMaxWidth().semantics {
            role = Role.Button
            stateDescription = expansionState
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = group.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (testing && testingTotal > 0) {
                        stringResource(
                            R.string.sing_box_proxies_delay_testing_progress,
                            testingCompleted.coerceAtMost(testingTotal),
                            testingTotal,
                        )
                    } else {
                        "${group.type.displaySingBoxProtocolName()} · ${group.all.size}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (currentDisplayName.isNotBlank()) {
                    Text(
                        text = currentDisplayName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProxyGroupActions(
                    canLocate = canLocate,
                    testing = testing,
                    delayTestEnabled = delayTestEnabled,
                    onLocate = onLocate,
                    onDelayTest = onDelayTest,
                )
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    AsteriskExpansionIndicator(expanded = expanded)
                }
            }
        }
    }
}

@Composable
private fun SingBoxProxyServiceStoppedState(
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            modifier = Modifier.size(72.dp),
            shape = ui.theme.AsteriskShapeTokens.Pill,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                )
            }
        }
        Text(
            text = stringResource(R.string.sing_box_proxies_service_stopped_title),
            modifier = Modifier.padding(top = 20.dp),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.sing_box_proxies_service_stopped_summary),
            modifier = Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ProxyGroupTabs(
    groups: List<SingBoxProxyGroup>,
    selectedGroupName: String,
    onSelectedGroupNameChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    onReselectCurrentGroup: () -> Unit = {},
) {
    if (groups.isEmpty()) return
    val tabScrollState = rememberScrollState()
    var availableWidthPx by remember { mutableIntStateOf(0) }
    var contentWidthPx by remember { mutableIntStateOf(0) }
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var tabBounds by remember { mutableStateOf<Map<String, ProxyGroupTabBounds>>(emptyMap()) }
    var showGroupPicker by remember { mutableStateOf(false) }
    // Compare with the full row, so reserving button space cannot keep it visible
    // after the groups fit again (for example, after rotating or filtering).
    val hasOverflow = availableWidthPx in 1..<contentWidthPx
    val selectedBounds = tabBounds[selectedGroupName]

    LaunchedEffect(hasOverflow) {
        if (!hasOverflow) showGroupPicker = false
    }

    fun selectGroup(group: SingBoxProxyGroup) {
        showGroupPicker = false
        if (group.name == selectedGroupName) {
            onReselectCurrentGroup()
        } else {
            onSelectedGroupNameChange(group.name)
        }
    }

    LaunchedEffect(selectedGroupName, selectedBounds, viewportWidthPx, tabScrollState.maxValue) {
        if (selectedBounds == null || viewportWidthPx <= 0) return@LaunchedEffect
        val targetScroll = resolveProxyTabScrollTarget(
            visibleStart = tabScrollState.value,
            viewportWidth = viewportWidthPx,
            tabStart = selectedBounds.leftPx,
            tabEnd = selectedBounds.leftPx + selectedBounds.widthPx,
            maxScroll = tabScrollState.maxValue,
        )
        if (targetScroll != tabScrollState.value) {
            tabScrollState.animateScrollTo(targetScroll)
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { size -> availableWidthPx = size.width },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .onSizeChanged { size -> viewportWidthPx = size.width }
                .horizontalScroll(tabScrollState),
        ) {
            Row(
                modifier = Modifier.onSizeChanged { size -> contentWidthPx = size.width },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                groups.forEach { group ->
                    AsteriskFilterChip(
                        selected = group.name == selectedGroupName,
                        onClick = { selectGroup(group) },
                        label = group.displayName,
                        modifier = Modifier
                            .semantics { selected = group.name == selectedGroupName }
                            .onGloballyPositioned { coordinates ->
                                val bounds = ProxyGroupTabBounds(
                                    leftPx = coordinates.positionInParent().x.roundToInt(),
                                    widthPx = coordinates.size.width,
                                )
                                if (tabBounds[group.name] != bounds) {
                                    tabBounds = tabBounds + (group.name to bounds)
                                }
                            },
                    )
                }
            }
        }
        if (hasOverflow) {
            IconButton(
                onClick = { showGroupPicker = true },
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = stringResource(R.string.sing_box_proxies_expand_groups),
                )
            }
        }
    }

    AsteriskModalBottomSheet(
        show = showGroupPicker && hasOverflow,
        onDismissRequest = { showGroupPicker = false },
        title = stringResource(R.string.sing_box_proxies_groups),
    ) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .sheetBottomInsetPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            groups.forEach { group ->
                AsteriskFilterChip(
                    selected = group.name == selectedGroupName,
                    onClick = { selectGroup(group) },
                    label = group.displayName,
                    modifier = Modifier.semantics { selected = group.name == selectedGroupName },
                )
            }
        }
    }
}

internal fun resolveProxyTabScrollTarget(
    visibleStart: Int,
    viewportWidth: Int,
    tabStart: Int,
    tabEnd: Int,
    maxScroll: Int,
): Int {
    val visibleEnd = visibleStart + viewportWidth
    return when {
        tabStart < visibleStart -> tabStart
        tabEnd > visibleEnd -> tabEnd - viewportWidth
        else -> visibleStart
    }.coerceIn(0, maxScroll)
}

private data class ProxyGroupTabBounds(
    val leftPx: Int,
    val widthPx: Int,
)

@Composable
private fun SingBoxProxyOptionsMenu(
    groupLayout: Int,
    layout: Int,
    sort: Int,
    onGroupLayoutChange: (Int) -> Unit,
    onLayoutChange: (Int) -> Unit,
    onSortChange: (Int) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var level by rememberSaveable { mutableStateOf(ProxyOptionsLevel.Main) }
    val dismissMenu = {
        expanded = false
        level = ProxyOptionsLevel.Main
    }
    val layoutLabel = stringResource(
        when (layout) {
            SingBoxProxyLayoutSingle -> R.string.sing_box_proxies_option_layout_single
            SingBoxProxyLayoutDouble -> R.string.sing_box_proxies_option_layout_double
            SingBoxProxyLayoutMultiple -> R.string.sing_box_proxies_option_layout_multiple
            else -> R.string.sing_box_proxies_option_layout_auto
        },
    )
    val sortLabel = stringResource(
        when (sort) {
            SingBoxProxySortName -> R.string.sing_box_proxies_option_sort_name
            SingBoxProxySortDelay -> R.string.sing_box_proxies_option_sort_delay
            else -> R.string.common_default
        },
    )
    val groupLayoutLabel = stringResource(
        if (groupLayout == SingBoxProxyGroupLayoutExpandable) {
            R.string.sing_box_proxies_option_group_layout_expandable
        } else {
            R.string.sing_box_proxies_option_group_layout_tabs
        },
    )
    val menuSpatialMotion = AsteriskMotion.fastSpatial<IntOffset>()
    val menuSizeMotion = AsteriskMotion.fastSpatial<IntSize>()
    val menuEffectsMotion = AsteriskMotion.fastEffects<Float>()
    Box {
        AsteriskOverflowMenuButton(
            onClick = { expanded = true },
            contentDescription = stringResource(R.string.sing_box_proxies_options),
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = dismissMenu,
            modifier = Modifier.width(SingBoxProxyOptionsMenuWidth),
        ) {
            AnimatedContent(
                targetState = level,
                modifier = Modifier.fillMaxWidth(),
                transitionSpec = AsteriskMotion.horizontalSlideFade(
                    spatialSpec = menuSpatialMotion,
                    effectsSpec = menuEffectsMotion,
                    sizeSpec = menuSizeMotion,
                ) {
                    if (targetState == ProxyOptionsLevel.Main) -1 else 1
                },
                contentAlignment = Alignment.TopStart,
                label = "proxy-options-level",
            ) { currentLevel ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    when (currentLevel) {
                ProxyOptionsLevel.Main -> {
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(stringResource(R.string.sing_box_proxies_option_group_layout))
                                Text(
                                    groupLayoutLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        onClick = { level = ProxyOptionsLevel.GroupLayout },
                        leadingIcon = { Icon(Icons.Rounded.ViewAgenda, contentDescription = null) },
                        trailingIcon = { Icon(Icons.Rounded.ChevronRight, contentDescription = null) },
                    )
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(stringResource(R.string.sing_box_proxies_option_layout))
                                Text(
                                    layoutLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        onClick = { level = ProxyOptionsLevel.Layout },
                        leadingIcon = { Icon(Icons.Rounded.ViewModule, contentDescription = null) },
                        trailingIcon = { Icon(Icons.Rounded.ChevronRight, contentDescription = null) },
                    )
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(stringResource(R.string.sing_box_proxies_option_sort))
                                Text(
                                    sortLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        onClick = { level = ProxyOptionsLevel.Sort },
                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = null) },
                        trailingIcon = { Icon(Icons.Rounded.ChevronRight, contentDescription = null) },
                    )
                }

                ProxyOptionsLevel.GroupLayout -> {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sing_box_proxies_option_group_layout)) },
                        onClick = { level = ProxyOptionsLevel.Main },
                        leadingIcon = { Icon(Icons.Rounded.ChevronLeft, contentDescription = null) },
                    )
                    HorizontalDivider()
                    listOf(
                        SingBoxProxyGroupLayoutTabs to R.string.sing_box_proxies_option_group_layout_tabs,
                        SingBoxProxyGroupLayoutExpandable to R.string.sing_box_proxies_option_group_layout_expandable,
                    ).forEach { [value, label] ->
                        AsteriskDropdownMenuItem(
                            text = stringResource(label),
                            selected = groupLayout == value,
                            onClick = {
                                dismissMenu()
                                onGroupLayoutChange(value)
                            },
                        )
                    }
                }

                ProxyOptionsLevel.Layout -> {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sing_box_proxies_option_layout)) },
                        onClick = { level = ProxyOptionsLevel.Main },
                        leadingIcon = { Icon(Icons.Rounded.ChevronLeft, contentDescription = null) },
                    )
                    HorizontalDivider()
                    listOf(
                        Triple(
                            SingBoxProxyLayoutAuto,
                            R.string.sing_box_proxies_option_layout_auto,
                            Icons.Rounded.AutoAwesome,
                        ),
                        Triple(
                            SingBoxProxyLayoutSingle,
                            R.string.sing_box_proxies_option_layout_single,
                            Icons.Rounded.ViewAgenda,
                        ),
                        Triple(
                            SingBoxProxyLayoutDouble,
                            R.string.sing_box_proxies_option_layout_double,
                            Icons.Rounded.ViewColumn,
                        ),
                        Triple(
                            SingBoxProxyLayoutMultiple,
                            R.string.sing_box_proxies_option_layout_multiple,
                            Icons.Rounded.GridView,
                        ),
                    ).forEach { [value, label, _] ->
                        AsteriskDropdownMenuItem(
                            text = stringResource(label),
                            selected = layout == value,
                            onClick = {
                                dismissMenu()
                                onLayoutChange(value)
                            },
                        )
                    }
                }

                ProxyOptionsLevel.Sort -> {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sing_box_proxies_option_sort)) },
                        onClick = { level = ProxyOptionsLevel.Main },
                        leadingIcon = { Icon(Icons.Rounded.ChevronLeft, contentDescription = null) },
                    )
                    HorizontalDivider()
                    listOf(
                        Triple(
                            SingBoxProxySortDefault,
                            R.string.common_default,
                            Icons.AutoMirrored.Rounded.Sort,
                        ),
                        Triple(
                            SingBoxProxySortName,
                            R.string.sing_box_proxies_option_sort_name,
                            Icons.Rounded.SortByAlpha,
                        ),
                        Triple(
                            SingBoxProxySortDelay,
                            R.string.sing_box_proxies_option_sort_delay,
                            Icons.Rounded.Speed,
                        ),
                    ).forEach { [value, label, _] ->
                        AsteriskDropdownMenuItem(
                            text = stringResource(label),
                            selected = sort == value,
                            onClick = {
                                dismissMenu()
                                onSortChange(value)
                            },
                        )
                    }
                }
                    }
                }
            }
        }
    }
}

private enum class ProxyOptionsLevel {
    Main,
    GroupLayout,
    Layout,
    Sort,
}

private val SingBoxProxyOptionsMenuWidth = 224.dp

@Composable
private fun SingBoxProxyNodeCard(
    node: SingBoxProxyNode,
    choice: ManagedOutboundChoice?,
    includeGroupName: Boolean,
    protocolType: String,
    selected: Boolean,
    selectionEnabled: Boolean,
    delayTestEnabled: Boolean,
    layout: ProxyNodeLayout,
    delayStatus: SingBoxProxyDelayStatus,
    testing: Boolean,
    onSelect: (() -> Unit)?,
    onDelayTest: () -> Unit,
    modifier: Modifier = Modifier,
    pulseHighlightId: Long = 0L,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val compact = layout.compact
    val protocol = protocolType.displaySingBoxProtocolName(compact)
    val displayName = choice?.localizedLabel(includeGroupName, displayedType = protocol)
        ?: node.name.visibleRuntimeName(stringResource(R.string.common_unavailable))
    val titleStyle = layout.titleStyle
    val titleLineHeight = with(LocalDensity.current) { titleStyle.lineHeight.toDp() }
    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxSize().padding(layout.cardPadding),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = displayName,
                    modifier = Modifier.weight(1f),
                    style = titleStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selected) {
                    // Center the icon on the title's first line.
                    Box(
                        modifier = Modifier
                            .padding(end = layout.selectedIconEndInset(titleLineHeight))
                            .height(titleLineHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.requiredSize(layout.selectedIconSize),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            val displayedStatus = if (testing) SingBoxProxyDelayStatus.Testing else delayStatus
            ProxyNodeDelayLine(
                protocol = protocol,
                delayText = delayText(displayedStatus, node.delay),
                delayColor = delayColor(displayedStatus, node.delay),
                selected = selected,
                testing = testing,
                enabled = delayTestEnabled,
                layout = layout,
                onClick = onDelayTest,
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel,
            )
        }
    }
    val cardModifier = modifier
        .height(layout.cardHeight(titleLineHeight))
        .semantics { this.selected = selected }
    AsteriskSelectionCard(
        selected = selected,
        enabled = selectionEnabled,
        onClick = onSelect,
        onLongClick = onLongClick,
        onLongClickLabel = onLongClickLabel,
        highlightTrigger = pulseHighlightId,
        modifier = cardModifier,
    ) {
        content()
    }
}

@Composable
private fun delayText(delayStatus: SingBoxProxyDelayStatus, delay: Int?): String {
    return when (delayStatus) {
        SingBoxProxyDelayStatus.NotTested ->
            stringResource(R.string.sing_box_proxies_delay_not_tested)
        SingBoxProxyDelayStatus.Testing ->
            stringResource(R.string.sing_box_proxies_delay_testing)
        SingBoxProxyDelayStatus.Measured -> delay?.let { measuredDelay ->
            stringResource(R.string.monitor_milliseconds, measuredDelay)
        } ?: stringResource(R.string.sing_box_proxies_delay_not_tested)
        SingBoxProxyDelayStatus.Failed ->
            stringResource(R.string.sing_box_proxies_delay_status_failed)
    }.trim()
}

private fun String.visibleRuntimeName(unavailableLabel: String): String {
    return if (isManagedSingBoxTag(this)) {
        unavailableLabel
    } else {
        this
    }
}

@Composable
private fun ProxyFloatingActions(
    runtimeAvailable: Boolean,
    testing: Boolean,
    testingCompleted: Int,
    testingTotal: Int,
    canLocate: Boolean,
    onLocate: () -> Unit,
    onDelayTest: () -> Unit,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(
            end = 20.dp,
            bottom = bottomPadding + SingBoxFloatingToolbarBottomSpacing,
        ),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canLocate) {
            FloatingActionButton(
                onClick = onLocate,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shape = CircleShape,
                modifier = Modifier.size(56.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MyLocation,
                    contentDescription = stringResource(R.string.sing_box_proxies_locate_selected),
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        ExtendedFloatingActionButton(
            onClick = { if (runtimeAvailable && !testing) onDelayTest() },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(
                alpha = if (runtimeAvailable && !testing) 1f else 0.45f,
            ),
            icon = {
                // Fixed 24.dp slot: the spinner (20.dp) and the glyph (24.dp)
                // must occupy the same footprint, or the button length
                // changes when the test starts/stops.
                Box(
                    modifier = Modifier.size(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    } else {
                        DelayToolbarGlyph()
                    }
                }
            },
            text = {
                // The text slot is pinned to a fixed width — the wider of
                // "整组测试" and the widest progress value ("total/total") —
                // and centered, so the button length is IDENTICAL whether
                // it shows the label or the ticking progress. softWrap off:
                // the numbers must never fold onto a second line.
                val labelText = stringResource(R.string.sing_box_proxies_group_test)
                val testingInProgress = testing && testingTotal > 0
                val progressText = if (testingInProgress) {
                    stringResource(
                        R.string.sing_box_proxies_delay_testing_progress,
                        testingCompleted.coerceAtMost(testingTotal),
                        testingTotal,
                    )
                } else {
                    null
                }
                val widestProgressText = if (testingInProgress) {
                    stringResource(
                        R.string.sing_box_proxies_delay_testing_progress,
                        testingTotal,
                        testingTotal,
                    )
                } else {
                    null
                }
                val textMeasurer = rememberTextMeasurer()
                val textStyle = LocalTextStyle.current
                val slotWidthPx = remember(textMeasurer, labelText, widestProgressText, textStyle) {
                    val labelWidth = textMeasurer.measure(labelText, textStyle).size.width
                    val progressWidth = widestProgressText?.let { widest ->
                        textMeasurer.measure(widest, textStyle).size.width
                    } ?: 0
                    maxOf(labelWidth, progressWidth)
                }
                val density = LocalDensity.current
                Text(
                    text = progressText ?: labelText,
                    modifier = Modifier.width(with(density) { slotWidthPx.toDp() }),
                    textAlign = TextAlign.Center,
                    softWrap = false,
                    maxLines = 1,
                )
            },
        )
    }
}

@Composable
private fun DelayToolbarGlyph() {
    Icon(
        imageVector = Icons.Rounded.Speed,
        contentDescription = stringResource(R.string.sing_box_proxies_group_test),
    )
}

@Composable
private fun SingBoxProxyEmptyCard(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.common_empty),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 16.dp),
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SingBoxProxyLoadingCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 3.dp,
        )
        Text(
            text = stringResource(R.string.sing_box_proxies_loading),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun delayColor(
    delayStatus: SingBoxProxyDelayStatus,
    delay: Int?,
): Color {
    val darkTheme = isInDarkTheme()
    return when (delayStatus) {
        SingBoxProxyDelayStatus.NotTested, SingBoxProxyDelayStatus.Testing -> MaterialTheme.colorScheme.onSurfaceVariant
        SingBoxProxyDelayStatus.Failed -> if (darkTheme) Color(0xFFF12522) else Color(0xFFE94634)
        SingBoxProxyDelayStatus.Measured -> singBoxDelayTint(delay)
    }
}

private val SingBoxFloatingToolbarBottomSpacing = 16.dp
