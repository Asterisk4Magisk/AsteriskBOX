// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.vpn

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.IpPrefix
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.ProxyInfo
import android.net.VpnService
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.ErrnoException
import android.system.OsConstants
import app.modes.ProxyAppListModeBlacklist
import app.modes.ProxyAppListModeGlobal
import app.modes.ProxyAppListModeWhitelist
import engine.network.NetworkCidrAddress
import engine.network.PrivateAddressRoutes
import engine.proxy.LocalProxyLoopbackAddress
import features.logs.AndroidAppLogger
import io.nekohasekai.libbox.AutoRedirectHandlerRef
import io.nekohasekai.libbox.AutoRedirectSession
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.DNSModeDisabled
import io.nekohasekai.libbox.InterfaceTypeCellular
import io.nekohasekai.libbox.InterfaceTypeEthernet
import io.nekohasekai.libbox.InterfaceTypeOther
import io.nekohasekai.libbox.InterfaceTypeWIFI
import io.nekohasekai.libbox.InterfaceUpdateListenerRef
import io.nekohasekai.libbox.LocalDNSExchangeResult
import io.nekohasekai.libbox.LocalDNSLookupResult
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListenerRef
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import system.AndroidNetworks
import system.getInstalledApplicationsCompat
import utils.toTrimmedNonEmptyDistinctList
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.net.UnknownHostException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.findConnectionOwner as findLegacyConnectionOwner

internal class AndroidLibboxPlatformInterface(
    private val service: VpnService,
) : PlatformInterface {
    private val connectivityManager =
        service.getSystemService(ConnectivityManager::class.java)
    private val networks = AndroidNetworks.get(service)
    private val packageCache = AndroidVpnPackageCache(service)
    private var activeConfig: VpnServiceStartConfig? = null
    private var tunFileDescriptor: ParcelFileDescriptor? = null
    @Volatile
    private var defaultNetwork: Network? = null
    private var defaultListener: InterfaceUpdateListenerRef? = null
    private var defaultNetworkCallback: ConnectivityManager.NetworkCallback? = null

    fun prepare(config: VpnServiceStartConfig) {
        packageCache.start()
        activeConfig = config
    }

    fun closeTun() {
        closeDefaultInterfaceMonitor(null)
        packageCache.close()
        closeTunDescriptor()
    }

    private fun closeTunDescriptor() {
        runCatching { tunFileDescriptor?.close() }
            .onFailure { error -> AndroidAppLogger.warn(LogTag, "Failed to close VPN TUN", error) }
        tunFileDescriptor = null
    }

    fun applicationOverride(policy: VpnApplicationPolicy): VpnApplicationOverride {
        val selfPackage = service.packageName
        return when (policy.mode) {
            ProxyAppListModeWhitelist -> {
                val included = policy.packageNames
                    .filterNot { it.trim() == selfPackage }
                    .toTrimmedNonEmptyDistinctList()
                if (included.isEmpty()) {
                    VpnApplicationOverride(
                        excludePackages = installedPackageNames(),
                    )
                } else {
                    VpnApplicationOverride(includePackages = included)
                }
            }

            ProxyAppListModeBlacklist -> VpnApplicationOverride(
                excludePackages = (policy.packageNames + selfPackage).toTrimmedNonEmptyDistinctList(),
            )

            ProxyAppListModeGlobal -> VpnApplicationOverride(
                excludePackages = listOf(selfPackage),
            )

            else -> VpnApplicationOverride()
        }
    }

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        check(service.protect(fd)) { "android: failed to protect socket" }
    }

    override fun openTun(options: TunOptions): Int {
        check(VpnService.prepare(service) == null) { "android: missing VPN permission" }
        val config = activeConfig ?: error("android: VPN configuration is unavailable")
        val inet4Addresses = options.inet4Address
        val inet6Addresses = options.inet6Address

        val builder = service.Builder()
            .setSession(config.sessionName)
            .setMtu(options.mtu)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }
        (inet4Addresses + inet6Addresses).forEach { prefix ->
            builder.addAddress(prefix.address, prefix.prefix)
        }

        if (options.autoRoute) {
            if (options.dnsMode != DNSModeDisabled) {
                options.dnsServerAddress.forEach { address -> builder.addDnsServer(address) }
            }
            builder.applyRoutes(
                options = options,
                hasIpv4 = inet4Addresses.isNotEmpty(),
                hasIpv6 = inet6Addresses.isNotEmpty(),
                bypassPrivateAddresses = config.bypassPrivateAddresses,
            )
            options.includePackage.forEachInstalledApplication { packageName ->
                builder.addAllowedApplication(packageName)
            }
            options.excludePackage.forEachInstalledApplication { packageName ->
                builder.addDisallowedApplication(packageName)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when {
                options.httpProxyEnabled -> {
                    builder.setHttpProxy(
                        ProxyInfo.buildDirectProxy(
                            options.httpProxyServer,
                            options.httpProxyServerPort,
                            options.httpProxyBypassDomain,
                        ),
                    )
                }

                config.appendHttpProxyOptions.enabled -> {
                    builder.setHttpProxy(
                        ProxyInfo.buildDirectProxy(
                            LocalProxyLoopbackAddress,
                            config.appendHttpProxyOptions.port,
                        ),
                    )
                }
            }
        }

        closeTunDescriptor()
        val descriptor = builder.establish()
            ?: error("android: the application is not prepared or VPN permission was revoked")
        tunFileDescriptor = descriptor
        return descriptor.fd
    }

    private fun VpnService.Builder.applyRoutes(
        options: TunOptions,
        hasIpv4: Boolean,
        hasIpv6: Boolean,
        bypassPrivateAddresses: Boolean,
    ) {
        if (bypassPrivateAddresses) {
            // Use libbox's effective ranges so its own route exclusions are preserved.
            val routes = options.inet4RouteRange + options.inet6RouteRange
            routes.forEach { route ->
                PrivateAddressRoutes.excludeFrom(NetworkCidrAddress(route.address, route.prefix))
                    .forEach { remaining -> addRoute(remaining.address, remaining.prefixLength) }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val inet4Routes = options.inet4RouteAddress
            val inet6Routes = options.inet6RouteAddress
            if (inet4Routes.isEmpty() && hasIpv4) {
                addRoute("0.0.0.0", 0)
            } else {
                inet4Routes.forEach { addRoute(IpPrefix(InetAddress.getByName(it.address), it.prefix)) }
            }
            if (inet6Routes.isEmpty() && hasIpv6) {
                addRoute("::", 0)
            } else {
                inet6Routes.forEach { addRoute(IpPrefix(InetAddress.getByName(it.address), it.prefix)) }
            }
            options.inet4RouteExcludeAddress.forEach {
                excludeRoute(IpPrefix(InetAddress.getByName(it.address), it.prefix))
            }
            options.inet6RouteExcludeAddress.forEach {
                excludeRoute(IpPrefix(InetAddress.getByName(it.address), it.prefix))
            }
        } else {
            options.inet4RouteRange.forEach { addRoute(it.address, it.prefix) }
            options.inet6RouteRange.forEach { addRoute(it.address, it.prefix) }
        }
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        val uid = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            findLegacyConnectionOwner(
                ipProtocol,
                sourceAddress,
                sourcePort,
                destinationAddress,
                destinationPort,
            ).userId
        } else {
            val ownerUid = connectivityManager.getConnectionOwnerUid(
                ipProtocol,
                InetSocketAddress(sourceAddress, sourcePort),
                InetSocketAddress(destinationAddress, destinationPort),
            )
            check(ownerUid != Process.INVALID_UID) { "android: connection owner not found" }
            ownerUid
        }
        val packages = packageCache.packagesForUid(uid)
        return ConnectionOwner(
            userId = uid,
            userName = packages.firstOrNull().orEmpty(),
            processPath = "",
            processPaths = emptyList(),
            androidPackageNames = packages,
        )
    }

    @Synchronized
    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        closeDefaultInterfaceMonitor(null)
        if (listener == null) return
        defaultListener = listener
        // The app default can be our own TUN. libbox needs the underlying network for dialing and DNS.
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = updateDefaultInterface(listener, network)
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                updateDefaultInterface(listener, network)

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                updateDefaultInterface(listener, network)

            override fun onLost(network: Network) {
                if (network == defaultNetwork) updateDefaultInterface(listener, null)
            }
        }
        defaultNetworkCallback = callback
        connectivityManager.requestNetwork(request, callback)
        updateDefaultInterface(listener, currentNetwork())
    }

    @Synchronized
    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        listener?.close()
        defaultListener?.close()
        defaultListener = null
        defaultNetworkCallback?.let { callback ->
            val _ = runCatching { connectivityManager.unregisterNetworkCallback(callback) }
        }
        defaultNetworkCallback = null
        defaultNetwork = null
    }

    private fun currentNetwork(): Network? = defaultNetwork ?: connectivityManager.activeNetwork?.takeIf {
        connectivityManager.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) == true
    }

    @Synchronized
    private fun updateDefaultInterface(listener: InterfaceUpdateListenerRef, network: Network?) {
        // Android can deliver a queued callback after unregistration.
        if (listener !== defaultListener) return
        defaultNetwork = network
        val interfaceName = network
            ?.let(connectivityManager::getLinkProperties)
            ?.interfaceName
            .orEmpty()
        val index = runCatching { NetworkInterface.getByName(interfaceName)?.index ?: -1 }.getOrDefault(-1)
        listener.updateDefaultInterface(interfaceName, index, false, false)
    }

    override fun getInterfaces(): List<LibboxNetworkInterface> {
        val androidNetworks = networks.snapshot().mapNotNull { network ->
            val linkProperties = connectivityManager.getLinkProperties(network) ?: return@mapNotNull null
            val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return@mapNotNull null
            linkProperties.interfaceName.orEmpty() to (linkProperties to capabilities)
        }.toMap()
        return NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map { networkInterface ->
            val [properties, capabilities] = androidNetworks[networkInterface.name] ?: (null to null)
            LibboxNetworkInterface(
                index = networkInterface.index,
                name = networkInterface.name,
                mtu = runCatching { networkInterface.mtu }.getOrDefault(0),
                addresses = networkInterface.interfaceAddresses.map { it.toPrefix() },
                flags = networkInterface.toFlags(),
                type = capabilities?.toLibboxInterfaceType() ?: InterfaceTypeOther,
                dnsServer = properties?.dnsServers.orEmpty().mapNotNull { it.hostAddress },
                dnsSearchDomain = properties?.domains.toDnsSearchDomains(),
                gateway = properties?.routes.orEmpty().filter { it.isDefaultRoute }
                    .mapNotNull { it.gateway?.hostAddress }.distinct(),
                metered = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false,
            )
        }
    }

    override fun underNetworkExtension(): Boolean = false
    override fun underAppStore(): Boolean = false
    override fun includeAllNetworks(): Boolean = false
    override fun clearDNSCache() = Unit
    override fun localDNSTransport(): LocalDNSTransport =
        AndroidLocalDnsTransport(service.applicationContext, ::currentNetwork)
    override fun startNeighborMonitor(listener: NeighborUpdateListenerRef?) {
        listener?.close()
    }
    override fun closeNeighborMonitor(listener: NeighborUpdateListenerRef?) {
        listener?.close()
    }
    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell(): Unit = unsupported("platform shell")
    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: List<String>,
        term: String,
        rows: Int,
        cols: Int,
    ): ShellSession = unsupported("platform shell")

    override fun readSystemSSHHostKey(): String = unsupported("system SSH host key")
    override fun lookupSFTPServer(): String = unsupported("SFTP server")
    override fun lookupUser(username: String): PlatformUser = unsupported("platform user")
    override fun usePlatformAutoRedirect(): Boolean = false
    override fun createAutoRedirectListener(inet6: Boolean): Int = unsupported("platform auto redirect listener")
    override fun createAutoRedirect(options: ByteArray, handler: AutoRedirectHandlerRef?): AutoRedirectSession {
        handler?.close()
        return unsupported("platform auto redirect")
    }

    override fun usePlatformBridge(): Boolean = false
    override fun createBridge(options: BridgeOptions): BridgeSession = unsupported("platform bridge")
    override fun registerMyInterface(name: String) = Unit

    override fun readWIFIState(): WIFIState {
        val wifiInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            networks.snapshot().firstNotNullOfOrNull { network ->
                connectivityManager.getNetworkCapabilities(network)?.transportInfo as? WifiInfo
            }
        } else {
            // WifiInfo moved to NetworkCapabilities in Android 12.
            @Suppress("DEPRECATION")
            service.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo
        } ?: return WIFIState("", "")
        val ssid = wifiInfo.ssid
            .orEmpty()
            .removeSurrounding("\"")
            .takeUnless { it == "<unknown ssid>" }
            .orEmpty()
        return WIFIState(ssid, wifiInfo.bssid.orEmpty())
    }

    override fun tailscaleHostname(): String = "${Build.MANUFACTURER} ${Build.MODEL}"

    override fun sendNotification(notification: Notification) {
        AndroidAppLogger.info(
            LogTag,
            listOf(notification.title, notification.body).filter(String::isNotBlank).joinToString(": "),
        )
    }

    override fun cancelNotification(identifier: String, typeID: Int) = Unit

    private fun installedPackageNames(): List<String> =
        service.packageManager.getInstalledApplicationsCompat()
            .map(ApplicationInfo::packageName)
            .toTrimmedNonEmptyDistinctList()

    private fun List<String>.forEachInstalledApplication(block: (String) -> Unit) {
        toTrimmedNonEmptyDistinctList().forEach { packageName ->
            try {
                block(packageName)
            } catch (_: PackageManager.NameNotFoundException) {
                AndroidAppLogger.warn(LogTag, "VPN application is not installed: $packageName")
            }
        }
    }

    private fun NetworkCapabilities.toLibboxInterfaceType(): Int = when {
        hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
            InterfaceTypeWIFI
        hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
            InterfaceTypeCellular
        hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
            InterfaceTypeEthernet
        else -> InterfaceTypeOther
    }

    private fun NetworkInterface.toFlags(): Int {
        var value = 0
        if (isUp) value = 0 or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
        if (isLoopback) value = value or OsConstants.IFF_LOOPBACK
        if (isPointToPoint) value = value or OsConstants.IFF_POINTOPOINT
        if (supportsMulticast()) value = value or OsConstants.IFF_MULTICAST
        return value
    }

    private fun InterfaceAddress.toPrefix(): String {
        val host = if (address is Inet6Address) {
            Inet6Address.getByAddress(address.address).hostAddress
        } else {
            address.hostAddress
        }
        return "$host/$networkPrefixLength"
    }

    private fun <T> unsupported(feature: String): T =
        throw UnsupportedOperationException("android: $feature is not supported")

    private companion object {
        const val LogTag = "AndroidLibboxPlatform"
    }
}

// LinkProperties exposes the DNS search list as a space-separated string.
private fun String?.toDnsSearchDomains(): List<String> =
    orEmpty().split(Regex("\\s+")).filter(String::isNotEmpty).distinct()

private class AndroidLocalDnsTransport(
    private val applicationContext: Context,
    private val currentNetwork: () -> Network?,
) : LocalDNSTransport {
    private var resolver: DnsResolver? = null

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    @Synchronized
    private fun dnsResolver(): DnsResolver = resolver ?: run {
        if (Build.VERSION.SDK_INT >= 37) {
            DnsResolver(applicationContext, null)
        } else {
            // The context-based constructor is available from Android 17.
            @Suppress("DEPRECATION")
            DnsResolver.getInstance()
        }
    }.also { resolver = it }

    override fun raw(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    override suspend fun exchange(message: ByteArray): LocalDNSExchangeResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            error("android: raw DNS exchange requires Android 10")
        }
        return exchangeRaw(message)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun exchangeRaw(message: ByteArray): LocalDNSExchangeResult {
        val network = currentNetwork()
            ?: error("android: default network is unavailable")
        return suspendCancellableCoroutine { continuation ->
            val cancellation = CancellationSignal()
            continuation.invokeOnCancellation { cancellation.cancel() }
            dnsResolver().rawQuery(
                network,
                message,
                DnsResolver.FLAG_NO_RETRY,
                Dispatchers.IO.asExecutor(),
                cancellation,
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(answer: ByteArray, rcode: Int) {
                        continuation.resume(LocalDNSExchangeResult(answer, rcode, 0))
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        val cause = error.cause
                        if (cause is ErrnoException) {
                            continuation.resume(LocalDNSExchangeResult(byteArrayOf(), 0, cause.errno))
                        } else {
                            continuation.resumeWithException(error)
                        }
                    }
                },
            )
        }
    }

    override suspend fun lookup(network: String, domain: String): LocalDNSLookupResult {
        val defaultNetwork = currentNetwork()
            ?: error("android: default network is unavailable")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return lookupWithDnsResolver(defaultNetwork, network, domain)
        }
        return withContext(Dispatchers.IO) {
            try {
                val answer = defaultNetwork.getAllByName(domain)
                LocalDNSLookupResult(answer.mapNotNull { it.hostAddress }, 0, 0)
            } catch (_: UnknownHostException) {
                LocalDNSLookupResult(emptyList(), DnsRcodeNameError, 0)
            }
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun lookupWithDnsResolver(
        defaultNetwork: Network,
        network: String,
        domain: String,
    ): LocalDNSLookupResult {
        return suspendCancellableCoroutine { continuation ->
            val cancellation = CancellationSignal()
            continuation.invokeOnCancellation { cancellation.cancel() }
            val callback = object : DnsResolver.Callback<Collection<InetAddress>> {
                override fun onAnswer(answer: Collection<InetAddress>, rcode: Int) {
                    continuation.resume(LocalDNSLookupResult(answer.mapNotNull { it.hostAddress }, rcode, 0))
                }

                override fun onError(error: DnsResolver.DnsException) {
                    val cause = error.cause
                    if (cause is ErrnoException) {
                        continuation.resume(LocalDNSLookupResult(emptyList(), 0, cause.errno))
                    } else {
                        continuation.resumeWithException(error)
                    }
                }
            }
            val queryType = when {
                network.endsWith("4") -> DnsResolver.TYPE_A
                network.endsWith("6") -> DnsResolver.TYPE_AAAA
                else -> null
            }
            if (queryType == null) {
                dnsResolver().query(
                    defaultNetwork,
                    domain,
                    DnsResolver.FLAG_NO_RETRY,
                    Dispatchers.IO.asExecutor(),
                    cancellation,
                    callback,
                )
            } else {
                dnsResolver().query(
                    defaultNetwork,
                    domain,
                    queryType,
                    DnsResolver.FLAG_NO_RETRY,
                    Dispatchers.IO.asExecutor(),
                    cancellation,
                    callback,
                )
            }
        }
    }

    private companion object {
        const val DnsRcodeNameError = 3
    }
}
