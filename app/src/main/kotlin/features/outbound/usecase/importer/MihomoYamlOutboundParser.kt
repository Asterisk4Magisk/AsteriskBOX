// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import engine.singbox.echPem
import engine.singbox.normalizeCertificateFingerprint
import engine.singbox.plugin.requireSupportedByVlessPlugin
import engine.singbox.plugin.withPreferredVlessImportFlow
import engine.singbox.plugin.xrayOnlyVlessFeatures
import features.importing.ImportIssue
import features.importing.ImportIssueReason
import features.importing.ImportOutcome
import features.importing.importParseError
import features.importing.requireImportCandidateCount
import features.outbound.model.Hysteria2DefaultStunServers
import features.outbound.model.ImportedSingBoxOutbound
import features.outbound.model.NaiveQuicCongestionControls
import features.outbound.model.OutboundImportFormat
import features.outbound.model.hysteria2HopSeconds
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.snakeyaml.engine.v2.api.Load
import utils.decodePaddedBase64OrNull
import utils.encodeBase64
import utils.putIfNotBlank
import utils.putIfPositive
import utils.putIfTrue
import utils.putStringArrayIfNotEmpty
import utils.stringOrNull
import java.net.URI

// Only types with a YAML converter may be accepted, including plugin outbounds.
private val MihomoOutboundTypes = setOf(
    "http", "socks", "naive", "shadowsocks", "vmess", "vless", "trojan", "hysteria", "hysteria2",
    "tuic", "anytls", "shadowtls", "snell", "ssh", "mieru", "shadowquic", "sudoku",
)
private val V2RayTypes = setOf("vmess", "vless", "trojan")

private val TlsOptionFields = listOf("name-cert-verify", "fingerprint", "certificate")

private val MihomoProxiesHeader = Regex("""(?m)^\s*(?:proxies|proxy-providers)\s*:""", RegexOption.IGNORE_CASE)

internal object MihomoYamlOutboundParser {
    suspend fun parseOutcomeOrNull(
        content: String,
        jsonFormatter: SingBoxOutboundConfigFormatter,
        providerContext: MihomoProviderImportContext,
    ): ImportOutcome<ImportedSingBoxOutbound>? {
        val loader = Load(MihomoYamlImportLoadSettings)
        val loaded = runCatching { loader.loadFromString(content) }.getOrNull()
        if (loaded is List<*> && loaded.any {
                it is Map<*, *> && "type" in it && ("server" in it || "realm-opts" in it)
            }
        ) {
            return parseProxies(loaded, providerContext.options, jsonFormatter)
        }
        val root = loaded as? Map<*, *> ?: return if (MihomoProxiesHeader.containsMatchIn(content)) {
            invalidRecognizedOutboundDocument(
                format = OutboundImportFormat.YAML,
                message = "Invalid Mihomo YAML import document",
            )
        } else {
            null
        }
        if ("proxies" !in root && "proxy-providers" !in root) {
            if (!root.looksLikeMihomoProxy()) return null
            return parseProxies(listOf(root), providerContext.options, jsonFormatter)
        }
        val proxies = if ("proxies" !in root) emptyList<Any>() else root["proxies"] as? List<*>
            ?: return invalidRecognizedOutboundDocument(
                format = OutboundImportFormat.YAML,
                message = "Mihomo YAML proxies must be a list",
            )
        val direct = parseProxies(proxies, providerContext.options, jsonFormatter)
        return importMihomoProviders(root, direct, jsonFormatter, providerContext)
    }

    fun parseProxies(
        source: List<*>,
        options: List<MihomoProviderOptions>,
        formatter: SingBoxOutboundConfigFormatter,
    ): ImportOutcome<ImportedSingBoxOutbound> {
        // Check before provider filtering and deduplication can reduce the count.
        requireImportCandidateCount(source.size)
        val issues = mutableListOf<ImportIssue>()
        val mappings = source.mapIndexedNotNull { index, value ->
            if (value is Map<*, *>) {
                IndexedValue(index, value)
            } else {
                issues += importParseError(
                    reason = ImportIssueReason.INVALID_ENTRY,
                    sourceIndex = index,
                    message = "Mihomo proxy entry must be a mapping",
                )
                null
            }
        }
        val proxies = options.fold(mappings) { nodes, option -> option.applyToYaml(nodes) }
        val detectedCount = proxies.size + issues.size
        val accepted = proxies.mapNotNull { [index, proxy] ->
            val sourceType = proxy.stringOrEmpty("type").lowercase()
            val type = canonicalMihomoOutboundType(sourceType)
            if (type !in MihomoOutboundTypes) {
                issues += importParseError(
                    reason = ImportIssueReason.UNSUPPORTED_TYPE,
                    sourceIndex = index,
                    detectedType = sourceType.ifBlank { null },
                    message = "Mihomo proxy type is not supported",
                )
                return@mapNotNull null
            }
            val converted = runCatching { proxy.toSingBoxOutbound(sourceType, type) }
                .getOrElse {
                    issues += importParseError(
                        reason = ImportIssueReason.INVALID_FIELD,
                        sourceIndex = index,
                        detectedType = type,
                        message = "Mihomo proxy fields are invalid",
                    )
                    return@mapNotNull null
                }
            if (converted == null) {
                issues += importParseError(
                    reason = ImportIssueReason.UNSUPPORTED_OPTION,
                    sourceIndex = index,
                    detectedType = type,
                    message = "Mihomo proxy uses an unsupported option",
                )
                return@mapNotNull null
            }
            runCatching {
                val outbound = if (type == "vless") proxy.prepareVless(converted) else converted
                SingBoxOutboundImporter.parsePreparedOutbound(outbound, index, formatter)
            }.getOrElse {
                issues += importParseError(
                    reason = ImportIssueReason.INVALID_ENTRY,
                    sourceIndex = index,
                    detectedType = type,
                    message = "Mihomo proxy could not be normalized",
                )
                null
            }
        }
        return ImportOutcome(
            format = OutboundImportFormat.YAML,
            detectedCount = detectedCount,
            accepted = accepted,
            issues = issues,
        )
    }

    private fun Map<*, *>.prepareVless(converted: JsonObject): JsonObject {
        val preferred = converted.withPreferredVlessImportFlow()
        if (preferred.xrayOnlyVlessFeatures().isEmpty()) return preferred
        preferred.requireSupportedByVlessPlugin("Mihomo")
        require(preferred.stringOrNull("packet_encoding") != "packetaddr")
        val tls = preferred["tls"] as? JsonObject ?: return preferred
        if (!stringOrEmpty("client-fingerprint").equals("none", true)) return preferred
        // Xray needs an explicit "unsafe" fingerprint to use standard TLS instead of Chrome.
        val standardTls = buildJsonObject {
            put("enabled", true)
            put("fingerprint", "unsafe")
        }
        return JsonObject(preferred + ("tls" to JsonObject(tls + ("utls" to standardTls))))
    }

    private fun Map<*, *>.toSingBoxOutbound(sourceType: String, type: String): JsonObject? {
        val server = get("server")?.let { requiredScalar("server") }.orEmpty()
        val realm = map("realm-opts").takeIf { type == "hysteria2" && it.bool("enable") }
        val port = get("port")?.toString()?.toInt() ?: 0
        val ports = stringList("ports")
        val serverPorts = if (ports.isEmpty()) {
            emptyList()
        } else {
            if (type != "hysteria" && type != "hysteria2") return null
            normalizePortRanges(ports.joinToString(",")).ifEmpty { return null }
        }
        if (realm == null) {
            require(server.isNotBlank()) { "Mihomo proxy server is required" }
            require(port in 1..65535 || (port == 0 && serverPorts.isNotEmpty())) { "Mihomo proxy port is invalid" }
        } else if (serverPorts.isNotEmpty()) return null
        val pluginName = stringOrEmpty("plugin")
        val plugin = if (type == "shadowsocks" && pluginName.isNotBlank()) {
            canonicalShadowsocksPlugin(pluginName) ?: return null
        } else null
        val network = stringOrEmpty("network").ifBlank { stringOrEmpty("transport") }.lowercase()
        if (type == "naive" && network.isNotBlank()) return null
        val transport = if (type in V2RayTypes) {
            when (val transportType = canonicalV2RayTransport(network)) {
                "tcp" -> null
                null -> when {
                    type != "vless" -> return null
                    network in setOf("xhttp", "splithttp") -> xhttpTransport()
                    network in setOf("kcp", "mkcp") -> mkcpTransport()
                    else -> return null
                }
                else -> buildTransport(network, transportType, isVless = type == "vless") ?: return null
            }
        } else null
        if (type == "trojan" && map("ss-opts").bool("enabled")) return null
        if (type == "tuic" && stringOrEmpty("token").isNotBlank()) return null
        if (type == "vless" && stringOrEmpty("flow") !in setOf("", "xtls-rprx-vision", "xtls-rprx-vision-udp443")) return null
        if (hasUnsupportedSecurityLayers()) return null
        val ipVersion = stringOrEmpty("ip-version").lowercase()
        if (ipVersion.isNotBlank() && ipVersion !in MihomoIpPreferences) return null
        val tlsEnabled = usesMihomoTls(type)
        if (hasUnsupportedTlsOptions(type, tlsEnabled)) return null
        val name = stringOrEmpty("name").ifBlank { realm?.requiredScalar("realm-id") ?: "$type-$server:$port" }
        if (type == "hysteria" &&
            stringOrEmpty("protocol").isNotBlank() &&
            !stringOrEmpty("protocol").equals("udp", ignoreCase = true)
        ) return null
        return buildJsonObject {
            put("type", type)
            put("tag", name)
            if (realm == null) {
                put("server", server)
                putServerPorts(port, serverPorts)
            } else {
                put("realm", buildRealm(realm))
            }
            putIfTrue("tcp_fast_open", bool("tfo"))
            putIfTrue("tcp_multi_path", bool("mptcp"))
            putIfNotBlank("bind_interface", stringOrEmpty("interface-name"))
            putIfPositive("routing_mark", intOrZero("routing-mark"))
            putIfNotBlank("detour", stringOrEmpty("dialer-proxy"))
            when (type) {
                "socks" -> {
                    putIfNotBlank("version", if (sourceType == "socks") stringOrEmpty("version") else "5")
                    putIfNotBlank("username", stringOrEmpty("username"))
                    putIfNotBlank("password", stringOrEmpty("password"))
                    putIfNotBlank("network", stringOrEmpty("network"))
                    putUdpOverTcp(this@toSingBoxOutbound)
                }
                "http" -> {
                    putIfNotBlank("username", stringOrEmpty("username"))
                    putIfNotBlank("password", stringOrEmpty("password"))
                    putIfNotBlank("path", stringOrEmpty("path"))
                    headers()?.let { put("headers", it) }
                }
                "naive" -> {
                    putIfNotBlank("username", stringOrEmpty("username"))
                    putIfNotBlank("password", stringOrEmpty("password"))
                    val rawConcurrency = firstValue(
                        "insecure-concurrency",
                        "insecure_concurrency",
                    )
                    val concurrency = rawConcurrency?.toString()?.toIntOrNull()
                    require(rawConcurrency == null || concurrency != null && concurrency >= 0) {
                        "Mihomo Naive insecure concurrency is invalid"
                    }
                    concurrency?.takeIf { it > 0 }?.let {
                        put("insecure_concurrency", it)
                    }
                    naiveExtraHeaders()?.let { put("extra_headers", it) }
                    if (bool("udp-over-tcp") || bool("udp_over_tcp")) {
                        val udpOverTcpVersion = naiveYamlUdpOverTcpVersion()
                        put("udp_over_tcp", buildJsonObject {
                            put("enabled", true)
                            udpOverTcpVersion?.let { put("version", it) }
                        })
                    }
                    putIfTrue("quic", bool("quic"))
                    val congestionControl = stringOrEmpty("quic-congestion-control")
                        .ifBlank { stringOrEmpty("quic_congestion_control") }
                        .lowercase()
                    require(congestionControl in NaiveQuicCongestionControls) {
                        "Unsupported Naive QUIC congestion control"
                    }
                    putIfNotBlank("quic_congestion_control", congestionControl)
                }
                "shadowsocks" -> {
                    val method = requiredScalar(if ("cipher" in this@toSingBoxOutbound) "cipher" else "method")
                    put("method", method)
                    if (method != "none") put("password", requiredScalar("password"))
                    if (plugin != null) {
                        put("plugin", plugin)
                        put("plugin_opts", map("plugin-opts").shadowsocksPluginOptions(plugin))
                    }
                    putIfNotBlank("network", stringOrEmpty("network"))
                    putUdpOverTcp(this@toSingBoxOutbound)
                }
                "vmess" -> {
                    put("uuid", requiredScalar("uuid"))
                    putIfNotBlank("security", stringOrEmpty("cipher").ifBlank { stringOrEmpty("security") })
                    putIfPositive(
                        "alter_id",
                        get("alterId")?.toString()?.toIntOrNull() ?: intOrZero("alter-id"),
                    )
                    putIfTrue("global_padding", bool("global-padding"))
                    putIfTrue("authenticated_length", bool("authenticated-length"))
                    putPacketEncoding(packetEncoding(type))
                }
                "trojan" -> put("password", requiredScalar("password"))
                "hysteria" -> {
                    val auth = stringOrEmpty("auth")
                    if (auth.isNotBlank()) {
                        put("auth", requireNotNull(auth.decodePaddedBase64OrNull()).encodeBase64())
                    } else {
                        putIfNotBlank("auth_str", stringOrEmpty("auth-str"))
                    }
                    putIfNotBlank("obfs", stringOrEmpty("obfs"))
                    putHysteriaBandwidth("up", get("up") ?: get("upmbps"))
                    putHysteriaBandwidth("down", get("down") ?: get("downmbps"))
                    hopIntervals("hop-interval").let { [minimum, _] ->
                        putIfNotBlank("hop_interval", minimum)
                    }
                    putModernQuicFields(this@toSingBoxOutbound)
                }
                "vless" -> {
                    put("uuid", requiredScalar("uuid"))
                    putIfNotBlank("flow", stringOrEmpty("flow"))
                    putPacketEncoding(packetEncoding(type))
                    // VLESS Encryption runs on the VLESS (Xray) plugin.
                    putIfNotBlank(
                        "encryption",
                        stringOrEmpty("encryption").takeUnless { it.equals("none", ignoreCase = true) }.orEmpty(),
                    )
                }
                "shadowtls" -> {
                    putIfPositive("version", intOrZero("version"))
                    putIfNotBlank("password", stringOrEmpty("password"))
                }
                "tuic" -> {
                    put("uuid", requiredScalar("uuid"))
                    put("password", requiredScalar("password"))
                    putIfNotBlank("congestion_control", stringOrEmpty("congestion-controller"))
                    putIfNotBlank("udp_relay_mode", stringOrEmpty("udp-relay-mode"))
                    putIfTrue("udp_over_stream", bool("udp-over-stream"))
                    putIfTrue("zero_rtt_handshake", bool("reduce-rtt"))
                    putIfNotBlank("heartbeat", millisecondsDuration("heartbeat-interval"))
                    putModernQuicFields(this@toSingBoxOutbound)
                }
                "hysteria2" -> {
                    put("password", requiredScalar(if ("password" in this@toSingBoxOutbound) "password" else "auth"))
                    putHysteria2Obfs(
                        stringOrEmpty("obfs").lowercase(),
                        stringOrEmpty("obfs-password"),
                        stringOrEmpty("obfs-min-packet-size"),
                        stringOrEmpty("obfs-max-packet-size"),
                    )
                    putIfPositive("up_mbps", bandwidthMbps(get("up") ?: get("upmbps")))
                    putIfPositive("down_mbps", bandwidthMbps(get("down") ?: get("downmbps")))
                    if (serverPorts.usesPortHopping()) {
                        val [minimum, maximum] = hopIntervals("hop-interval")
                        if (minimum.isNotBlank()) {
                            val from = hysteria2HopSeconds(minimum)
                            if (maximum.isNotBlank()) require(hysteria2HopSeconds(maximum) >= from)
                        }
                        putIfNotBlank("hop_interval", minimum)
                        putIfNotBlank("hop_interval_max", maximum)
                    }
                    putIfNotBlank("bbr_profile", stringOrEmpty("bbr-profile"))
                    if (this@toSingBoxOutbound.containsKey("disable-chrome-parrot")) {
                        put("disable_chrome_parrot", bool("disable-chrome-parrot"))
                    }
                    putModernQuicFields(this@toSingBoxOutbound)
                }
                "anytls" -> {
                    put("password", requiredScalar("password"))
                    putIfNotBlank(
                        "client_metadata",
                        stringOrEmpty("client-metadata").ifBlank { stringOrEmpty("client_metadata") },
                    )
                    putIfNotBlank(
                        "idle_session_check_interval",
                        secondsDuration("idle-session-check-interval"),
                    )
                    putIfNotBlank(
                        "idle_session_timeout",
                        secondsDuration("idle-session-timeout"),
                    )
                    putIfPositive("min_idle_session", intOrZero("min-idle-session"))
                }
                "snell" -> putMihomoSnell(this@toSingBoxOutbound)
                "mieru" -> putMihomoMieru(this@toSingBoxOutbound)
                "shadowquic" -> putMihomoShadowQuic(this@toSingBoxOutbound)
                "sudoku" -> putMihomoSudoku(this@toSingBoxOutbound)
                "ssh" -> {
                    put("user", stringOrEmpty("username").ifBlank { requiredScalar("user") })
                    val hostKeys = stringList("host-key")
                    require(hostKeys.all { key -> key.trim().contains(' ') })
                    putIfNotBlank("password", stringOrEmpty("password"))
                    putStringArrayIfNotEmpty("private_key", stringList("private-key"))
                    putIfNotBlank("private_key_passphrase", stringOrEmpty("private-key-passphrase"))
                    putStringArrayIfNotEmpty("host_key", hostKeys)
                    putStringArrayIfNotEmpty("host_key_algorithms", stringList("host-key-algorithms"))
                    putIfNotBlank("client_version", stringOrEmpty("client-version"))
                    putStringArrayIfNotEmpty("cipher", stringList("cipher"))
                    putStringArrayIfNotEmpty("mac", stringList("mac"))
                    putStringArrayIfNotEmpty("kex_algorithm", stringList("kex-algorithm"))
                }
            }
            if (containsKey("udp") && !bool("udp") && (type in V2RayTypes || type == "socks" || type == "shadowsocks")) {
                put("network", "tcp")
            }
            if (tlsEnabled) put("tls", buildTls(this@toSingBoxOutbound, type))
            transport?.let { put("transport", it) }
            if (type == "shadowsocks" || type in V2RayTypes) {
                buildMultiplex(map("smux"))?.let { put("multiplex", it) }
            }
        }
    }

    private fun buildRealm(options: Map<*, *>): JsonObject = with(options) {
        val url = URI(requiredScalar("server-url"))
        require(url.scheme in setOf("https", "http") && !url.host.isNullOrBlank())
        // The rendezvous client has its own TLS policy, separate from the HY2 connection.
        require(
            !requestsTls() && !hasTlsOptions("http") && tlsServerName().isBlank() &&
                stringOrEmpty("client-fingerprint").isBlank() && stringList("alpn").isEmpty(),
        )
        buildJsonObject {
            put("server_url", url.toASCIIString())
            put("realm_id", requiredScalar("realm-id"))
            putIfNotBlank("token", stringOrEmpty("token"))
            putStringArrayIfNotEmpty("stun_servers", stringList("stun-servers").ifEmpty { Hysteria2DefaultStunServers })
        }
    }

    private fun buildEch(ech: Map<*, *>, type: String): JsonObject? {
        if ("enable" in ech && !ech.bool("enable")) return null
        val configs = ech.stringList("config")
        val path = if (type == "naive") ech.stringOrEmpty("config-path") else ""
        val queryName = ech.stringOrEmpty("query-server-name")
        if (!ech.bool("enable") && configs.isEmpty() && path.isBlank() && (type != "naive" || queryName.isBlank())) {
            return null
        }
        return buildJsonObject {
            put("enabled", true)
            if (configs.isNotEmpty()) {
                val dns = configs.singleOrNull()?.takeIf { type == "vless" && "://" in it }
                putStringArrayIfNotEmpty("config", listOf(dns ?: echPem(configs)))
            }
            putIfNotBlank("config_path", path)
            putIfNotBlank("query_server_name", queryName)
        }
    }

    private fun buildTls(proxy: Map<*, *>, type: String): JsonObject {
        val serverName = proxy.tlsServerName()
        val reality = proxy.map("reality-opts")
        val ech = buildEch(proxy.map("ech-opts"), type)
        return buildJsonObject {
            put("enabled", true)
            if (type == "naive") {
                putIfNotBlank("server_name", serverName.ifBlank { proxy.stringOrEmpty("name-cert-verify") })
                ech?.let { put("ech", it) }
                return@buildJsonObject
            }
            putIfNotBlank("server_name", serverName)
            if (reality.isEmpty()) putIfNotBlank("certificate_server_name", proxy.stringOrEmpty("name-cert-verify"))
            proxy.stringOrEmpty("fingerprint").takeIf(String::isNotBlank)?.let {
                put("certificate_pin_sha256", normalizeCertificateFingerprint(it))
            }
            putIfTrue("insecure", reality.isEmpty() && proxy.bool("skip-cert-verify"))
            putIfTrue("disable_sni", proxy.bool("disable-sni"))
            putStringArrayIfNotEmpty("alpn", proxy.stringList("alpn"))
            val fingerprint = proxy.clientFingerprint(reality = reality.isNotEmpty())
            if (fingerprint.isNotBlank()) {
                put("utls", buildJsonObject {
                    put("enabled", true)
                    put("fingerprint", fingerprint)
                })
            }
            if (reality.isNotEmpty()) {
                put("reality", buildJsonObject {
                    put("enabled", true)
                    putIfNotBlank("public_key", reality.stringOrEmpty("public-key"))
                    putIfNotBlank("short_id", reality.stringOrEmpty("short-id"))
                    if (type == "vless") {
                        putIfNotBlank("spider_x", reality.stringOrEmpty("spider-x"))
                        putIfNotBlank("mldsa65_verify", reality.stringOrEmpty("mldsa65-verify"))
                    }
                })
            }
            if (ech != null) {
                require(reality.isEmpty()) { "REALITY and ECH cannot be combined" }
                put("ech", ech)
            }
            val certificate = proxy.stringOrEmpty("certificate")
            if (certificate.isNotBlank()) {
                val privateKey = proxy.stringOrEmpty("private-key")
                if ("-----BEGIN" in certificate) {
                    put("client_certificate", certificate)
                    put("client_key", privateKey)
                } else {
                    put("client_certificate_path", certificate)
                    put("client_key_path", privateKey)
                }
            }
        }
    }

    private fun buildMultiplex(options: Map<*, *>): JsonObject? {
        if (!options.bool("enabled")) return null
        return buildJsonObject {
            put("enabled", true)
            options.stringOrEmpty("protocol")
                .takeIf { it in setOf("smux", "yamux", "h2mux") }
                ?.let { put("protocol", it) }
            putIfPositive("max_connections", options.intOrZero("max-connections"))
            putIfPositive("min_streams", options.intOrZero("min-streams"))
            putIfPositive("max_streams", options.intOrZero("max-streams"))
            putIfTrue("padding", options.bool("padding"))
            val brutal = options.map("brutal-opts")
            if (brutal.bool("enabled")) {
                put("brutal", buildJsonObject {
                    put("enabled", true)
                    putIfPositive("up_mbps", bandwidthMbps(brutal["up"]))
                    putIfPositive("down_mbps", bandwidthMbps(brutal["down"]))
                })
            }
        }
    }

    private fun Map<*, *>.buildTransport(network: String, sourceType: String, isVless: Boolean): JsonObject? {
        val options = map("$network-opts").ifEmpty {
            if (sourceType == "http") map("h2-opts").ifEmpty { map("http-opts") } else map("$sourceType-opts")
        }
        // Validate the same options we emit, including transport aliases.
        when (sourceType) {
            "quic" -> if (options.isNotEmpty()) return null
            "http" -> if (options.stringList("path").size > 1) return null
        }
        val normalizedType = if (sourceType == "ws" && options.bool("v2ray-http-upgrade")) {
            "httpupgrade"
        } else {
            sourceType
        }
        return buildJsonObject {
            put("type", normalizedType)
            when (normalizedType) {
                "http" -> {
                    val hosts = options.stringList("host").ifEmpty { options.headerValues("Host") }
                    putStringArrayIfNotEmpty("host", hosts)
                    putIfNotBlank("path", options.stringList("path").firstOrNull().orEmpty())
                    putIfNotBlank("method", options.stringOrEmpty("method"))
                    putIfNotBlank("idle_timeout", options.stringOrEmpty("idle-timeout"))
                    putIfNotBlank("ping_timeout", options.stringOrEmpty("ping-timeout"))
                    options.headers(excludeHost = true)?.let { put("headers", it) }
                }
                "ws" -> {
                    val rawPath = options.stringOrEmpty("path")
                    val [path, pathEarlyData] = extractWebSocketPathEarlyData(rawPath)
                    val hasPathEarlyData = path != rawPath
                    putIfNotBlank("path", path)
                    options.headers()?.let { put("headers", it) }
                    putIfPositive("max_early_data", if (hasPathEarlyData) pathEarlyData else options.intOrZero("max-early-data"))
                    putIfNotBlank(
                        "early_data_header_name",
                        if (hasPathEarlyData) "Sec-WebSocket-Protocol" else options.stringOrEmpty("early-data-header-name"),
                    )
                }
                "grpc" -> {
                    val mode = options.stringOrEmpty("mode").lowercase()
                    val authority = options.stringOrEmpty("authority")
                    if (mode !in setOf("", "gun", "multi")) return null
                    if (!isVless && (authority.isNotBlank() || mode == "multi")) return null
                    putIfNotBlank("authority", authority)
                    putIfTrue("multi_mode", mode == "multi")
                    putIfNotBlank(
                        "service_name",
                        options.stringOrEmpty("grpc-service-name").ifBlank {
                            options.stringOrEmpty("service-name")
                        },
                    )
                    putIfNotBlank("idle_timeout", options.stringOrEmpty("idle-timeout"))
                    putIfNotBlank("ping_timeout", options.stringOrEmpty("ping-timeout"))
                    putIfTrue("permit_without_stream", options.bool("permit-without-stream"))
                }
                "httpupgrade" -> {
                    putIfNotBlank(
                        "host",
                        options.stringList("host").firstOrNull()
                            ?: options.headerValues("Host").firstOrNull().orEmpty(),
                    )
                    putIfNotBlank("path", options.stringOrEmpty("path"))
                    options.headers(excludeHost = true)?.let { put("headers", it) }
                }
            }
        }
    }

    private fun Map<*, *>.hasUnsupportedTlsOptions(type: String, enabled: Boolean): Boolean {
        if (type !in TlsCapableOutboundTypes) return enabled || hasTlsOptions(type)
        if (type == "naive") return hasUnsupportedNaiveTlsOptions()
        val reality = map("reality-opts")
        // Explicit plaintext can inherit inactive TLS defaults from a YAML anchor.
        if (type in setOf("vmess", "vless", "http") && containsKey("tls") && !bool("tls")) {
            return enabled || reality.isNotEmpty() || map("ech-opts").bool("enable")
        }
        if (stringOrEmpty("certificate").isBlank() != stringOrEmpty("private-key").isBlank()) return true
        if (reality.isNotEmpty()) {
            if (type !in V2RayTypes) return true
            if (reality.stringOrEmpty("public-key").isBlank() || stringOrEmpty("fingerprint").isNotBlank()) return true
        }
        return !enabled && hasTlsOptions(type)
    }

    private fun Map<*, *>.hasTlsOptions(type: String): Boolean =
        TlsOptionFields.any { key -> stringOrEmpty(key).isNotBlank() } ||
            (type != "ssh" && stringOrEmpty("private-key").isNotBlank()) ||
            bool("skip-cert-verify") ||
            bool("disable-sni") ||
            map("reality-opts").isNotEmpty() ||
            map("ech-opts").let { it.isNotEmpty() && ("enable" !in it || it.bool("enable")) }
}
