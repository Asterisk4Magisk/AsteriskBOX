// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import features.importing.ImportIssue
import features.importing.ImportIssueReason
import features.importing.ImportLimitException
import features.importing.ImportOutcome
import features.importing.importParseError
import features.importing.requireImportCandidateCount
import features.outbound.model.ImportedSingBoxOutbound
import features.outbound.model.OutboundImportFormat
import features.outbound.model.SupportedSingBoxProxyOutboundTypes
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.snakeyaml.engine.v2.api.Load
import utils.echPem
import utils.normalizeCertificateFingerprint
import utils.putIfNotBlank
import utils.putIfPositive
import utils.putIfTrue
import utils.putStringArrayIfNotEmpty

private fun canonicalMihomoOutboundType(sourceType: String): String =
    when (sourceType.lowercase()) {
        "socks", "socks5" -> "socks"
        "ss" -> "shadowsocks"
        "hy1" -> "hysteria"
        "hy2" -> "hysteria2"
        else -> sourceType.lowercase()
    }

private val MihomoProxiesHeader = Regex("""(?m)^\s*(?:proxies|proxy-providers)\s*:""", RegexOption.IGNORE_CASE)

internal object MihomoYamlOutboundParser {
    suspend fun parseOutcomeOrNull(
        content: String,
        jsonFormatter: SingBoxOutboundConfigFormatter,
        providerContext: MihomoProviderImportContext,
    ): ImportOutcome<ImportedSingBoxOutbound>? {
        val loader = Load(MihomoYamlImportLoadSettings)
        val loaded = runCatching { loader.loadFromString(content) as? Map<*, *> }
        val root = loaded.getOrNull() ?: return if (MihomoProxiesHeader.containsMatchIn(content)) {
            invalidRecognizedOutboundDocument(
                format = OutboundImportFormat.YAML,
                message = "Invalid Mihomo YAML import document",
            )
        } else {
            null
        }
        if ("proxies" !in root && "proxy-providers" !in root) return null
        val proxies = if ("proxies" !in root) emptyList<Any>() else root["proxies"] as? List<*>
            ?: return invalidRecognizedOutboundDocument(
                format = OutboundImportFormat.YAML,
                message = "Mihomo YAML proxies must be a list",
            )
        return importMihomoProviders(root, parseProxies(proxies, providerContext.options), jsonFormatter, providerContext)
    }

    fun parseProxies(
        source: List<*>,
        options: List<MihomoProviderOptions> = emptyList(),
    ): ImportOutcome<ImportedSingBoxOutbound> {
        requireImportCandidateCount(source.size)
        val proxies = options.fold(source) { nodes, option -> option.applyToYaml(nodes) }
        try {
            requireImportCandidateCount(proxies.size)
        } catch (_: ImportLimitException) {
            return tooManyOutboundCandidates(
                format = OutboundImportFormat.YAML,
                detectedCount = proxies.size,
            )
        }
        val issues = mutableListOf<ImportIssue>()
        val accepted = proxies.mapIndexedNotNull { index, value ->
            val proxy = value as? Map<*, *>
            if (proxy == null) {
                issues += importParseError(
                    reason = ImportIssueReason.INVALID_ENTRY,
                    sourceIndex = index,
                    message = "Mihomo proxy entry must be a mapping",
                )
                return@mapIndexedNotNull null
            }
            val sourceType = proxy.stringOrEmpty("type").lowercase()
            val type = canonicalMihomoOutboundType(sourceType)
            if (type !in SupportedSingBoxProxyOutboundTypes) {
                issues += importParseError(
                    reason = ImportIssueReason.UNSUPPORTED_TYPE,
                    sourceIndex = index,
                    detectedType = sourceType.ifBlank { null },
                    message = "Mihomo proxy type is not supported",
                )
                return@mapIndexedNotNull null
            }
            val converted = runCatching { proxy.toSingBoxOutbound() }
                .getOrElse {
                    issues += importParseError(
                        reason = ImportIssueReason.INVALID_FIELD,
                        sourceIndex = index,
                        detectedType = type,
                        message = "Mihomo proxy fields are invalid",
                    )
                    return@mapIndexedNotNull null
                }
            if (converted == null) {
                issues += importParseError(
                    reason = ImportIssueReason.UNSUPPORTED_OPTION,
                    sourceIndex = index,
                    detectedType = type,
                    message = "Mihomo proxy uses an unsupported option",
                )
                return@mapIndexedNotNull null
            }
            runCatching {
                SingBoxOutboundImporter.parsePreparedOutbound(converted, index)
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
            detectedCount = proxies.size,
            accepted = accepted,
            issues = issues,
        )
    }

    private fun Map<*, *>.toSingBoxOutbound(): JsonObject? {
        val sourceType = stringOrEmpty("type").lowercase()
        val type = canonicalMihomoOutboundType(sourceType)
        if (type !in SupportedSingBoxProxyOutboundTypes) return null
        val server = stringOrEmpty("server")
        val port = intOrZero("port")
        require(server.isNotBlank()) { "Mihomo proxy server is required" }
        require(port in 1..65535) { "Mihomo proxy port is invalid" }
        if (type == "shadowsocks" && !isSupportedShadowsocksPlugin(stringOrEmpty("plugin"))) return null
        val network = stringOrEmpty("network").ifBlank { stringOrEmpty("transport") }.lowercase()
        if (type == "naive" && network.isNotBlank()) return null
        if (type in setOf("vmess", "vless", "trojan") &&
            network.isNotBlank() &&
            canonicalV2RayTransport(network) == null &&
            // XHTTP runs on the VLESS (Xray) plugin.
            !(type == "vless" && network == "xhttp")
        ) return null
        if (type == "trojan" && map("ss-opts").bool("enabled")) return null
        if (type == "tuic" && stringOrEmpty("token").isNotBlank()) return null
        if (stringOrEmpty("fingerprint").isNotBlank() && type !in TlsCapableOutboundTypes) return null
        if (
            listOf("shadow-tls-opts", "restls-opts", "jls-opts", "tlsmirror-opts")
                .any { option -> map(option).isNotEmpty() }
        ) return null
        val realityOptions = map("reality-opts")
        if (realityOptions.bool("support-x25519mlkem768")) return null
        if (realityOptions.isNotEmpty() && realityOptions.stringOrEmpty("public-key").isBlank()) return null
        val ipVersion = stringOrEmpty("ip-version").lowercase()
        if (ipVersion.isNotBlank() && ipVersion != "dual") return null
        if (stringOrEmpty("fingerprint").isNotBlank() && realityOptions.isNotEmpty()) return null
        if (type == "naive" && hasUnsupportedNaiveTlsOptions()) return null
        val certificate = stringOrEmpty("certificate")
        val privateKey = stringOrEmpty("private-key")
        if (
            type in TlsCapableOutboundTypes &&
            certificate.isBlank() != privateKey.isBlank()
        ) return null
        val tlsRequested = requestsTls(type)
        val tlsEnabled = bool("tls") ||
            stringOrEmpty("security").let { security ->
                security.equals("tls", ignoreCase = true) ||
                    security.equals("reality", ignoreCase = true)
            } ||
            type in setOf(
                "naive",
                "trojan",
                "hysteria",
                "hysteria2",
                "tuic",
                "anytls",
                "shadowtls",
            )
        if (type !in TlsCapableOutboundTypes && tlsRequested) return null
        if (type in TlsCapableOutboundTypes && tlsRequested && !tlsEnabled) return null
        if (hasUnsupportedTransportOptions(network)) return null
        val name = stringOrEmpty("name").ifBlank { "$type-$server:$port" }
        val snellVersion = intOrZero("version").takeIf { it > 0 } ?: 4
        if (type == "snell" && (snellVersion !in 4..5 ||
                stringOrEmpty("obfs-opts", "mode") !in setOf("", "none", "http"))) return null
        if (type == "hysteria" &&
            stringOrEmpty("protocol").isNotBlank() &&
            !stringOrEmpty("protocol").equals("udp", ignoreCase = true)
        ) return null
        if (type == "hysteria2" &&
            stringOrEmpty("obfs").isNotBlank() &&
            stringOrEmpty("obfs").lowercase() !in setOf("salamander", "gecko")
        ) return null
        val serverPorts = if (type == "hysteria" || type == "hysteria2") {
            portRanges("ports")
        } else {
            emptyList()
        }
        if (stringList("ports").isNotEmpty() && serverPorts.isEmpty()) return null
        return buildJsonObject {
            put("type", type)
            put("tag", name)
            put("server", server)
            putServerPorts(port, serverPorts)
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
                    val udpOverTcp = bool("udp-over-tcp") || bool("udp_over_tcp")
                    val udpOverTcpVersion = naiveYamlUdpOverTcpVersion()
                    require(udpOverTcpVersion == null || udpOverTcp) {
                        "Mihomo Naive UDP over TCP version requires UDP over TCP"
                    }
                    if (udpOverTcp) {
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
                    putIfNotBlank("method", stringOrEmpty("cipher").ifBlank { stringOrEmpty("method") })
                    putIfNotBlank("password", stringOrEmpty("password"))
                    val plugin = stringOrEmpty("plugin")
                    val pluginOptions = map("plugin-opts")
                    if (plugin.isNotBlank()) {
                        val normalizedPlugin = normalizeShadowsocksPlugin(
                            plugin,
                            pluginOptions.entries.joinToString(";") { (key, value) ->
                                "$key=$value"
                            },
                        )
                        checkNotNull(normalizedPlugin)
                        put("plugin", normalizedPlugin.first)
                        putIfNotBlank("plugin_opts", normalizedPlugin.second)
                    }
                    putIfNotBlank("network", stringOrEmpty("network"))
                    putUdpOverTcp(this@toSingBoxOutbound)
                }
                "vmess" -> {
                    putIfNotBlank("uuid", stringOrEmpty("uuid"))
                    putIfNotBlank("security", stringOrEmpty("cipher").ifBlank { stringOrEmpty("security") })
                    putIfPositive(
                        "alter_id",
                        get("alterId")?.toString()?.toIntOrNull() ?: intOrZero("alter-id"),
                    )
                    putIfTrue("global_padding", bool("global-padding"))
                    putIfTrue("authenticated_length", bool("authenticated-length"))
                    putPacketEncoding(stringOrEmpty("packet-encoding"))
                }
                "trojan" -> putIfNotBlank("password", stringOrEmpty("password"))
                "hysteria" -> {
                    putIfNotBlank("auth_str", stringOrEmpty("auth-str").ifBlank { stringOrEmpty("auth") })
                    putIfNotBlank("obfs", stringOrEmpty("obfs"))
                    putHysteriaBandwidth("up", get("up") ?: get("upmbps"))
                    putHysteriaBandwidth("down", get("down") ?: get("downmbps"))
                    hopIntervals("hop-interval").let { (minimum, _) ->
                        putIfNotBlank("hop_interval", minimum)
                    }
                    putModernQuicFields(this@toSingBoxOutbound)
                }
                "vless" -> {
                    putIfNotBlank("uuid", stringOrEmpty("uuid"))
                    putIfNotBlank("flow", stringOrEmpty("flow"))
                    putPacketEncoding(stringOrEmpty("packet-encoding"))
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
                    putIfNotBlank("uuid", stringOrEmpty("uuid"))
                    putIfNotBlank("password", stringOrEmpty("password"))
                    putIfNotBlank("congestion_control", stringOrEmpty("congestion-controller"))
                    putIfNotBlank("udp_relay_mode", stringOrEmpty("udp-relay-mode"))
                    putIfTrue("udp_over_stream", bool("udp-over-stream"))
                    putIfTrue("zero_rtt_handshake", bool("reduce-rtt"))
                    putIfNotBlank("heartbeat", millisecondsDuration("heartbeat-interval"))
                    putModernQuicFields(this@toSingBoxOutbound)
                }
                "hysteria2" -> {
                    putIfNotBlank("password", stringOrEmpty("password").ifBlank { stringOrEmpty("auth") })
                    val obfs = stringOrEmpty("obfs")
                    val obfsPassword = stringOrEmpty("obfs-password")
                    if (obfs.isNotBlank() || obfsPassword.isNotBlank()) {
                        put("obfs", buildJsonObject {
                            putIfNotBlank("type", obfs)
                            putIfNotBlank("password", obfsPassword)
                            putIfPositive(
                                "min_packet_size",
                                this@toSingBoxOutbound.intOrZero("obfs-min-packet-size"),
                            )
                            putIfPositive(
                                "max_packet_size",
                                this@toSingBoxOutbound.intOrZero("obfs-max-packet-size"),
                            )
                        })
                    }
                    putIfPositive("up_mbps", bandwidthMbps(get("up") ?: get("upmbps")))
                    putIfPositive("down_mbps", bandwidthMbps(get("down") ?: get("downmbps")))
                    hopIntervals("hop-interval").let { (minimum, maximum) ->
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
                    putIfNotBlank("password", stringOrEmpty("password"))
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
                "snell" -> {
                    put("version", snellVersion)
                    putIfNotBlank("psk", stringOrEmpty("psk"))
                    putIfNotBlank("userkey", stringOrEmpty("userkey"))
                    putIfTrue("reuse", bool("reuse"))
                    putIfNotBlank("obfs_mode", stringOrEmpty("obfs-opts", "mode"))
                    putIfNotBlank("obfs_host", stringOrEmpty("obfs-opts", "host"))
                }
                "ssh" -> {
                    putIfNotBlank("user", stringOrEmpty("username").ifBlank { stringOrEmpty("user") })
                    putIfNotBlank("password", stringOrEmpty("password"))
                    putStringArrayIfNotEmpty("private_key", stringList("private-key"))
                    putIfNotBlank("private_key_passphrase", stringOrEmpty("private-key-passphrase"))
                    putStringArrayIfNotEmpty("host_key", stringList("host-key"))
                    putStringArrayIfNotEmpty("host_key_algorithms", stringList("host-key-algorithms"))
                    putIfNotBlank("client_version", stringOrEmpty("client-version"))
                    putStringArrayIfNotEmpty("cipher", stringList("cipher"))
                    putStringArrayIfNotEmpty("mac", stringList("mac"))
                    putStringArrayIfNotEmpty("kex_algorithm", stringList("kex-algorithm"))
                }
            }
            if (containsKey("udp") && !bool("udp") &&
                type in setOf("socks", "shadowsocks", "vmess", "vless", "trojan")
            ) {
                put("network", "tcp")
            }
            val tls = if (type == "naive") {
                buildNaiveTls(this@toSingBoxOutbound)
            } else {
                buildTls(this@toSingBoxOutbound, type)
            }
            tls?.let { put("tls", it) }
            buildTransport(this@toSingBoxOutbound)?.let { put("transport", it) }
            if (type in setOf("shadowsocks", "vmess", "trojan", "vless")) {
                buildMultiplex(this@toSingBoxOutbound)?.let { put("multiplex", it) }
            }
        }
    }

    private fun buildNaiveTls(proxy: Map<*, *>): JsonObject = buildJsonObject {
        put("enabled", true)
        putIfNotBlank(
            "server_name",
            proxy.stringOrEmpty("servername")
                .ifBlank { proxy.stringOrEmpty("sni") }
                .ifBlank { proxy.stringOrEmpty("name-cert-verify") },
        )
        val ech = proxy.map("ech-opts")
        val echConfig = ech.stringList("config")
        val echConfigPath = ech.stringOrEmpty("config-path")
        val echQueryServerName = ech.stringOrEmpty("query-server-name")
        if (
            ech.bool("enable") ||
            echConfig.isNotEmpty() ||
            echConfigPath.isNotBlank() ||
            echQueryServerName.isNotBlank()
        ) {
            put("ech", buildJsonObject {
                put("enabled", true)
                if (echConfig.isNotEmpty()) putStringArrayIfNotEmpty("config", listOf(echPem(echConfig)))
                putIfNotBlank("config_path", echConfigPath)
                putIfNotBlank("query_server_name", echQueryServerName)
            })
        }
    }

    private fun buildTls(proxy: Map<*, *>, type: String): JsonObject? {
        val serverName = proxy.stringOrEmpty("servername")
            .ifBlank { proxy.stringOrEmpty("sni") }
        val enabled = proxy.bool("tls") ||
            proxy.stringOrEmpty("security").let { security ->
                security.equals("tls", ignoreCase = true) ||
                    security.equals("reality", ignoreCase = true)
            } ||
            type in setOf("trojan", "hysteria", "hysteria2", "tuic", "anytls", "shadowtls")
        val insecure = proxy.bool("skip-cert-verify")
        val fingerprint = proxy.stringOrEmpty("client-fingerprint")
        val disableSni = proxy.bool("disable-sni")
        val reality = proxy.map("reality-opts")
        val ech = proxy.map("ech-opts")
        val certificate = proxy.stringOrEmpty("certificate").takeIf {
            type in TlsCapableOutboundTypes
        }.orEmpty()
        val privateKey = proxy.stringOrEmpty("private-key").takeIf {
            type in TlsCapableOutboundTypes
        }.orEmpty()
        if (!enabled) return null
        return buildJsonObject {
            put("enabled", true)
            putIfNotBlank("server_name", serverName)
            putIfNotBlank("certificate_server_name", proxy.stringOrEmpty("name-cert-verify"))
            proxy.stringOrEmpty("fingerprint").takeIf(String::isNotBlank)?.let {
                put("certificate_pin_sha256", normalizeCertificateFingerprint(it))
            }
            putIfTrue("insecure", insecure)
            putIfTrue("disable_sni", disableSni)
            val alpn = proxy.stringList("alpn")
            if (alpn.isNotEmpty()) put("alpn", JsonArray(alpn.map(::JsonPrimitive)))
            if (fingerprint.isNotBlank() && type !in setOf("hysteria", "hysteria2", "tuic")) {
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
                })
            }
            if (ech.isNotEmpty() && (ech.bool("enable") || ech.stringList("config").isNotEmpty())) {
                require(reality.isEmpty()) { "REALITY and ECH cannot be combined" }
                put("ech", buildJsonObject {
                    put("enabled", true)
                    val configs = ech.stringList("config")
                    if (configs.isNotEmpty()) {
                        val dns = configs.singleOrNull()?.takeIf { type == "vless" && "://" in it }
                        putStringArrayIfNotEmpty("config", listOf(dns ?: echPem(configs)))
                    }
                    putIfNotBlank("query_server_name", ech.stringOrEmpty("query-server-name"))
                })
            }
            if (certificate.isNotBlank()) {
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

    private fun buildMultiplex(proxy: Map<*, *>): JsonObject? {
        val options = proxy.map("smux")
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

    private fun buildTransport(proxy: Map<*, *>): JsonObject? {
        val network = proxy.stringOrEmpty("network")
            .ifBlank { proxy.stringOrEmpty("transport") }
            .lowercase()
        if (network == "xhttp" && proxy.stringOrEmpty("type").equals("vless", ignoreCase = true)) {
            val options = proxy.map("xhttp-opts")
            return buildJsonObject {
                put("type", "xhttp")
                putIfNotBlank("path", options.stringOrEmpty("path"))
                putIfNotBlank("host", options.stringOrEmpty("host"))
                putIfNotBlank("mode", options.stringOrEmpty("mode"))
            }
        }
        val sourceType = canonicalV2RayTransport(network) ?: return null
        if (sourceType == "tcp") return null
        val options = proxy.map("$network-opts").ifEmpty {
            when (sourceType) {
                "ws" -> proxy.map("ws-opts")
                "grpc" -> proxy.map("grpc-opts")
                "http" -> proxy.map("h2-opts").ifEmpty { proxy.map("http-opts") }
                "httpupgrade" -> proxy.map("httpupgrade-opts")
                else -> emptyMap()
            }
        }
        val normalizedType = if (sourceType == "ws" && options.bool("v2ray-http-upgrade")) {
            "httpupgrade"
        } else {
            sourceType
        }
        if (normalizedType !in setOf("http", "ws", "quic", "grpc", "httpupgrade")) return null
        return buildJsonObject {
            put("type", normalizedType)
            when (normalizedType) {
                "http" -> {
                    options.stringList("host").takeIf(List<String>::isNotEmpty)?.let { hosts ->
                        put("host", JsonArray(hosts.map(::JsonPrimitive)))
                    }
                    putIfNotBlank("path", options.stringList("path").firstOrNull().orEmpty())
                    putIfNotBlank("method", options.stringOrEmpty("method"))
                    putIfNotBlank("idle_timeout", options.stringOrEmpty("idle-timeout"))
                    putIfNotBlank("ping_timeout", options.stringOrEmpty("ping-timeout"))
                    options.headers()?.let { put("headers", it) }
                }
                "ws" -> {
                    val (path, pathEarlyData) = extractWebSocketPathEarlyData(options.stringOrEmpty("path"))
                    val hasPathEarlyData = path != options.stringOrEmpty("path")
                    putIfNotBlank("path", path)
                    options.headers()?.let { put("headers", it) }
                    putIfPositive("max_early_data", if (hasPathEarlyData) pathEarlyData else options.intOrZero("max-early-data"))
                    putIfNotBlank(
                        "early_data_header_name",
                        if (hasPathEarlyData) "Sec-WebSocket-Protocol" else options.stringOrEmpty("early-data-header-name"),
                    )
                }
                "grpc" -> {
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
                    options.headers(excludedNames = setOf("host"))?.let { put("headers", it) }
                }
                "quic" -> Unit
            }
        }
    }

    private fun Map<*, *>.requestsTls(type: String): Boolean =
        bool("tls") ||
            stringOrEmpty("security").let { security ->
                security.equals("tls", ignoreCase = true) ||
                    security.equals("reality", ignoreCase = true)
            } ||
            listOf(
                "servername",
                "sni",
                "name-cert-verify",
                "fingerprint",
                "client-fingerprint",
                "certificate",
            ).any { key -> stringOrEmpty(key).isNotBlank() } ||
            (type != "ssh" && stringOrEmpty("private-key").isNotBlank()) ||
            bool("skip-cert-verify") ||
            bool("disable-sni") ||
            map("reality-opts").isNotEmpty() ||
            map("ech-opts").isNotEmpty()

    private fun Map<*, *>.hasUnsupportedTransportOptions(network: String): Boolean {
        val normalized = if (network == "h2") "http" else network
        val options = map("$network-opts").ifEmpty {
            when (normalized) {
                "http" -> map("h2-opts").ifEmpty { map("http-opts") }
                "ws" -> map("ws-opts")
                "grpc" -> map("grpc-opts")
                "httpupgrade" -> map("httpupgrade-opts")
                "quic" -> map("quic-opts")
                else -> emptyMap()
            }
        }
        return when (normalized) {
            "grpc" -> options.stringOrEmpty("authority").isNotBlank() ||
                options.stringOrEmpty("mode").let { it.isNotBlank() && !it.equals("gun", true) }
            "quic" -> options.isNotEmpty()
            else -> false
        }
    }
}
