// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.settings

import app.AppState
import app.SingBoxDnsServerState
import app.modes.RunModeBpf2Socks
import app.modes.RunModeTproxy
import app.modes.usesRootSocksBridge
import engine.singbox.DefaultSingBoxSnifferProtocols
import engine.singbox.DefaultSingBoxSnifferTimeout

internal data class TunSettingsDraft(
    val mtu: String = "",
    val vpnDns: String = "",
    val ipv4Cidr: String = "",
    val ipv6Cidr: String = "",
)

internal fun AppState.toTunSettingsDraft(): TunSettingsDraft {
    return TunSettingsDraft(
        mtu = tunMtu,
        vpnDns = tunVpnDns,
        ipv4Cidr = tunIpv4Cidr,
        ipv6Cidr = tunIpv6Cidr,
    )
}

internal data class LocalProxySettingsDraft(
    val transparentProxyPort: String = "",
    val bpf2SocksBridgePort: String = "",
    val socks5ProxyPort: String = "",
    val port: String = "",
    val enableDynamicPort: Boolean = false,
    val listenAllInterfaces: Boolean = false,
    val username: String = "",
    val password: String = "",
)

internal fun AppState.toLocalProxySettingsDraft(): LocalProxySettingsDraft {
    return LocalProxySettingsDraft(
        transparentProxyPort = transparentProxyPort,
        bpf2SocksBridgePort = bpf2SocksBridgePort,
        socks5ProxyPort = socks5ProxyPort,
        port = localProxyPort,
        enableDynamicPort = enableDynamicLocalProxyPort,
        listenAllInterfaces = localProxyListenAllInterfaces,
        username = localProxyUsername,
        password = localProxyPassword,
    )
}

internal fun AppState.withLocalProxySettings(draft: LocalProxySettingsDraft, editedRunMode: Int): AppState {
    if (runMode != editedRunMode) return this
    val updated = if (proxyRunning) this else copy(
        transparentProxyPort = if (runMode == RunModeTproxy) draft.transparentProxyPort.trim() else transparentProxyPort,
        bpf2SocksBridgePort = if (runMode == RunModeBpf2Socks) draft.bpf2SocksBridgePort.trim() else bpf2SocksBridgePort,
        socks5ProxyPort = if (runMode.usesRootSocksBridge()) draft.socks5ProxyPort.trim() else socks5ProxyPort,
    )
    return updated.copy(
        localProxyPort = draft.port.trim(),
        enableDynamicLocalProxyPort = draft.enableDynamicPort,
        localProxyListenAllInterfaces = draft.listenAllInterfaces,
        localProxyUsername = draft.username.trim(),
        localProxyPassword = draft.password,
    )
}

internal data class DnsSettingsDraft(
    val enableLocalDns: Boolean = true,
    val dnsFinal: String = "",
    val routeDefaultDomainResolver: String = "",
    val dnsCacheCapacity: String = "",
    val dnsOptimisticCache: Boolean = false,
    val dnsDisableCache: Boolean = false,
    val dnsDisableExpire: Boolean = false,
    val dnsTimeout: String = "",
    val enableFakeIp: Boolean = false,
    val dnsFakeIpRange: String = engine.network.DefaultFakeIpIpv4Pool,
    val storeFakeIp: Boolean = true,
    val storeDns: Boolean = false,
    val dnsServers: List<SingBoxDnsServerState> = emptyList(),
    val nextDnsServerId: Int = 1,
    val dnsServerTagReplacements: Map<String, String> = emptyMap(),
    val dnsPreferredByTagReplacements: Map<String, String> = emptyMap(),
)

internal fun AppState.toDnsSettingsDraft(): DnsSettingsDraft {
    return DnsSettingsDraft(
        enableLocalDns = enableLocalDns,
        dnsFinal = dnsFinal,
        routeDefaultDomainResolver = routeDefaultDomainResolver,
        dnsCacheCapacity = dnsCacheCapacity,
        dnsOptimisticCache = dnsOptimisticCache,
        dnsDisableCache = dnsDisableCache,
        dnsDisableExpire = dnsDisableExpire,
        dnsTimeout = dnsTimeout,
        enableFakeIp = enableFakeIp,
        dnsFakeIpRange = dnsFakeIpRange,
        storeFakeIp = storeFakeIp,
        storeDns = storeDns,
        dnsServers = dnsServers,
        nextDnsServerId = nextDnsServerId,
    )
}

internal data class SnifferSettingsDraft(
    val enableSniffer: Boolean = true,
    val snifferProtocols: List<String> = DefaultSingBoxSnifferProtocols,
    val snifferTimeout: String = DefaultSingBoxSnifferTimeout,
)

internal fun AppState.toSnifferSettingsDraft(): SnifferSettingsDraft {
    return SnifferSettingsDraft(
        enableSniffer = enableSniffer,
        snifferProtocols = snifferProtocols,
        snifferTimeout = snifferTimeout,
    )
}

