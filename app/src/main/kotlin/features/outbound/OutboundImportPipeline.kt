// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound

import features.importing.importParseError
import utils.decodePaddedBase64OrNull
import engine.singbox.config.SingBoxJson
import engine.singbox.config.SingBoxImportJson
import features.importing.ImportFormat
import features.importing.ImportIssue
import features.importing.ImportIssueReason
import features.importing.ImportIssueSeverity
import features.importing.ImportLimitException
import features.importing.ImportOutcome
import features.importing.ImportStage
import features.importing.MaxImportBytes
import features.importing.requireImportCandidateCount
import features.importing.requireImportTextWithinLimit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.snakeyaml.engine.v2.api.Load
import java.net.URI
import utils.decodeUrlComponentPreservingPlus
import utils.encodeBase64
import utils.intOrZero
import utils.stringOrEmpty

internal enum class OutboundImportFormat(
    override val id: String,
) : ImportFormat {
    JSON("json"),
    YAML("yaml"),
    URL("url"),
}

internal data class OutboundImportResult(
    val format: OutboundImportFormat,
    val outbounds: List<ImportedSingBoxOutbound>,
)

private fun canonicalV2RayTransport(transport: String): String? =
    when (transport.lowercase()) {
        "", "tcp", "raw" -> "tcp"
        "http", "h2", "http2" -> "http"
        "ws", "websocket" -> "ws"
        "quic" -> "quic"
        "grpc" -> "grpc"
        "httpupgrade", "http-upgrade", "http_upgrade" -> "httpupgrade"
        else -> null
    }

/** Link transport names only the VLESS (Xray) plugin implements. */
private val VlessXrayLinkTransportTypes = setOf("xhttp", "splithttp", "kcp", "mkcp", "xdrive")

private fun canonicalMihomoOutboundType(sourceType: String): String =
    when (sourceType.lowercase()) {
        "socks", "socks5" -> "socks"
        "ss" -> "shadowsocks"
        "hy1" -> "hysteria"
        "hy2" -> "hysteria2"
        else -> sourceType.lowercase()
    }

private fun canonicalProxyUrlOutboundType(scheme: String): String =
    when (scheme.lowercase()) {
        "http", "https" -> "http"
        "socks", "socks4", "socks4a", "socks5", "socks5h" -> "socks"
        "hy1" -> "hysteria"
        "hy2", "hysteria2+realm", "hysteria2+realm+http" -> "hysteria2"
        "naive", "naive+https", "naive+quic" -> "naive"
        else -> scheme.lowercase()
    }

private val TlsCapableOutboundTypes =
    setOf(
        "http",
        "naive",
        "vmess",
        "vless",
        "trojan",
        "hysteria",
        "hysteria2",
        "shadowtls",
        "tuic",
        "anytls",
    )

private val NaiveQuicCongestionControls = setOf("", "bbr", "bbr2", "cubic", "reno")

private val NaiveUrlQueryParameters = setOf(
    "security",
    "tls",
    "sni",
    "peer",
    "servername",
    "ech",
    "insecure-concurrency",
    "insecure_concurrency",
    "extra-headers",
    "extra_headers",
    "udp-over-tcp",
    "udp_over_tcp",
    "udp-over-tcp-version",
    "udp_over_tcp_version",
    "quic",
    "quic-congestion-control",
    "quic_congestion_control",
    "padding",
)

/**
 * A single import entry point shared by QR code, clipboard, files and subscriptions.
 *
 * Payload decoding is intentionally performed before format detection. Detection order is stable:
 * sing-box JSON, Mihomo YAML, then conventional proxy URLs.
 */
internal object OutboundImportPipeline {
    suspend fun parse(
        content: String,
        jsonFormatter: SingBoxOutboundConfigFormatter =
            LibboxSingBoxOutboundConfigFormatter,
    ): OutboundImportResult {
        val outcome = parseOutcome(content, jsonFormatter)
        if (outcome.accepted.isEmpty()) {
            throw IllegalArgumentException(
                outcome.issues.firstOrNull()?.message ?: "No supported proxy outbounds found",
            )
        }
        return OutboundImportResult(
            format = outcome.format as OutboundImportFormat,
            outbounds = outcome.accepted,
        )
    }

    suspend fun parseOutcome(
        content: String,
        jsonFormatter: SingBoxOutboundConfigFormatter =
            LibboxSingBoxOutboundConfigFormatter,
        providerContext: MihomoProviderImportContext = MihomoProviderImportContext(),
    ): ImportOutcome<ImportedSingBoxOutbound> {
        require(content.isNotBlank()) { "Outbound import content is empty" }
        requireImportTextWithinLimit(content)
        val candidates = buildList {
            add(content.trim().removePrefix("\uFEFF"))
            decodeBase64Payload(content)?.let { decoded ->
                if (decoded !in this) add(decoded)
            }
        }
        candidates.forEach { candidate ->
            if (candidate.isJsonDocument()) {
                return runCatching {
                    providerContext.options.fold(SingBoxOutboundImporter.parseImportOutcome(candidate, jsonFormatter)) { result, options ->
                        options.apply(result)
                    }
                }.getOrElse {
                    invalidRecognizedOutboundDocument(
                        format = OutboundImportFormat.JSON,
                        message = "Invalid sing-box JSON import document",
                    )
                }
            }
        }
        candidates.forEach { candidate ->
            MihomoYamlOutboundParser.parseOutcomeOrNull(candidate, jsonFormatter, providerContext)?.let { return it }
        }
        candidates.forEach { candidate ->
            ProxyUrlOutboundParser.parseOutcomeOrNull(candidate)?.let { parsed ->
                return providerContext.options.fold(parsed) { result, options -> options.apply(result) }
            }
        }
        throw IllegalArgumentException("No supported proxy outbounds found")
    }
}

private fun String.isJsonDocument(): Boolean =
    runCatching { SingBoxImportJson.parseToJsonElement(this) }
        .getOrNull()
        .let { element -> element is JsonObject || element is JsonArray } ||
        looksLikeJsonContainer()

private fun String.looksLikeJsonContainer(): Boolean {
    var trimmed = trimStart()
    while (trimmed.startsWith("//") || trimmed.startsWith("/*")) {
        val end = if (trimmed.startsWith("//")) trimmed.indexOf('\n') else {
            trimmed.indexOf("*/", 2).takeIf { it >= 0 }?.plus(2) ?: -1
        }
        if (end < 0) return false
        trimmed = trimmed.substring(end).trimStart()
    }
    if (trimmed.firstOrNull() == '{') return true
    if (trimmed.firstOrNull() != '[') return false
    val nextToken = trimmed.drop(1).firstOrNull { character -> !character.isWhitespace() }
        ?: return true
    return nextToken in setOf('{', '[', '"', ']', '-', 't', 'f', 'n') ||
        nextToken.isDigit()
}

private fun invalidRecognizedOutboundDocument(
    format: OutboundImportFormat,
    message: String,
): ImportOutcome<ImportedSingBoxOutbound> = ImportOutcome(
    format = format,
    detectedCount = 0,
    accepted = emptyList(),
    issues = listOf(
        ImportIssue(
            reason = ImportIssueReason.INVALID_DOCUMENT,
            severity = ImportIssueSeverity.ERROR,
            stage = ImportStage.PARSE,
            message = message,
        ),
    ),
)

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
                SingBoxOutboundImporter.parsePreparedOutbounds(listOf(converted))
                    .single()
                    .copy(sourceIndex = index)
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
        if (type == "snell" && snellVersion != 4) return null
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
            putServerPorts(type, port, serverPorts)
            putIfTrue("tcp_fast_open", bool("tfo"))
            putIfTrue("tcp_multi_path", bool("mptcp"))
            putNotBlank("bind_interface", stringOrEmpty("interface-name"))
            putPositive("routing_mark", intOrZero("routing-mark"))
            putNotBlank("detour", stringOrEmpty("dialer-proxy"))
            when (type) {
                "socks" -> {
                    putNotBlank("version", if (sourceType == "socks") stringOrEmpty("version") else "5")
                    putNotBlank("username", stringOrEmpty("username"))
                    putNotBlank("password", stringOrEmpty("password"))
                    putNotBlank("network", stringOrEmpty("network"))
                    putUdpOverTcp(this@toSingBoxOutbound)
                }
                "http" -> {
                    putNotBlank("username", stringOrEmpty("username"))
                    putNotBlank("password", stringOrEmpty("password"))
                    putNotBlank("path", stringOrEmpty("path"))
                    headers()?.let { put("headers", it) }
                }
                "naive" -> {
                    putNotBlank("username", stringOrEmpty("username"))
                    putNotBlank("password", stringOrEmpty("password"))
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
                    putNotBlank("quic_congestion_control", congestionControl)
                }
                "shadowsocks" -> {
                    putNotBlank("method", stringOrEmpty("cipher").ifBlank { stringOrEmpty("method") })
                    putNotBlank("password", stringOrEmpty("password"))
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
                        putNotBlank("plugin_opts", normalizedPlugin.second)
                    }
                    putNotBlank("network", stringOrEmpty("network"))
                    putUdpOverTcp(this@toSingBoxOutbound)
                }
                "vmess" -> {
                    putNotBlank("uuid", stringOrEmpty("uuid"))
                    putNotBlank("security", stringOrEmpty("cipher").ifBlank { stringOrEmpty("security") })
                    putPositive(
                        "alter_id",
                        get("alterId")?.toString()?.toIntOrNull() ?: intOrZero("alter-id"),
                    )
                    putIfTrue("global_padding", bool("global-padding"))
                    putIfTrue("authenticated_length", bool("authenticated-length"))
                    putPacketEncoding(stringOrEmpty("packet-encoding"))
                }
                "trojan" -> putNotBlank("password", stringOrEmpty("password"))
                "hysteria" -> {
                    putNotBlank("auth_str", stringOrEmpty("auth-str").ifBlank { stringOrEmpty("auth") })
                    putNotBlank("obfs", stringOrEmpty("obfs"))
                    putHysteriaBandwidth("up", get("up") ?: get("upmbps"))
                    putHysteriaBandwidth("down", get("down") ?: get("downmbps"))
                    hopIntervals("hop-interval").let { (minimum, _) ->
                        putNotBlank("hop_interval", minimum)
                    }
                    putModernQuicFields(this@toSingBoxOutbound)
                }
                "vless" -> {
                    putNotBlank("uuid", stringOrEmpty("uuid"))
                    putNotBlank("flow", stringOrEmpty("flow"))
                    putPacketEncoding(stringOrEmpty("packet-encoding"))
                    // VLESS Encryption runs on the VLESS (Xray) plugin.
                    putNotBlank(
                        "encryption",
                        stringOrEmpty("encryption").takeUnless { it.equals("none", ignoreCase = true) }.orEmpty(),
                    )
                }
                "shadowtls" -> {
                    putPositive("version", intOrZero("version"))
                    putNotBlank("password", stringOrEmpty("password"))
                }
                "tuic" -> {
                    putNotBlank("uuid", stringOrEmpty("uuid"))
                    putNotBlank("password", stringOrEmpty("password"))
                    putNotBlank("congestion_control", stringOrEmpty("congestion-controller"))
                    putNotBlank("udp_relay_mode", stringOrEmpty("udp-relay-mode"))
                    putIfTrue("udp_over_stream", bool("udp-over-stream"))
                    putIfTrue("zero_rtt_handshake", bool("reduce-rtt"))
                    putNotBlank("heartbeat", millisecondsDuration("heartbeat-interval"))
                    putModernQuicFields(this@toSingBoxOutbound)
                }
                "hysteria2" -> {
                    putNotBlank("password", stringOrEmpty("password").ifBlank { stringOrEmpty("auth") })
                    val obfs = stringOrEmpty("obfs")
                    val obfsPassword = stringOrEmpty("obfs-password")
                    if (obfs.isNotBlank() || obfsPassword.isNotBlank()) {
                        put("obfs", buildJsonObject {
                            putNotBlank("type", obfs)
                            putNotBlank("password", obfsPassword)
                            putPositive(
                                "min_packet_size",
                                this@toSingBoxOutbound.intOrZero("obfs-min-packet-size"),
                            )
                            putPositive(
                                "max_packet_size",
                                this@toSingBoxOutbound.intOrZero("obfs-max-packet-size"),
                            )
                        })
                    }
                    putPositive("up_mbps", bandwidthMbps(get("up") ?: get("upmbps")))
                    putPositive("down_mbps", bandwidthMbps(get("down") ?: get("downmbps")))
                    hopIntervals("hop-interval").let { (minimum, maximum) ->
                        putNotBlank("hop_interval", minimum)
                        putNotBlank("hop_interval_max", maximum)
                    }
                    putNotBlank("bbr_profile", stringOrEmpty("bbr-profile"))
                    if (this@toSingBoxOutbound.containsKey("disable-chrome-parrot")) {
                        put("disable_chrome_parrot", bool("disable-chrome-parrot"))
                    }
                    putModernQuicFields(this@toSingBoxOutbound)
                }
                "anytls" -> {
                    putNotBlank("password", stringOrEmpty("password"))
                    putNotBlank(
                        "client_metadata",
                        stringOrEmpty("client-metadata").ifBlank { stringOrEmpty("client_metadata") },
                    )
                    putNotBlank(
                        "idle_session_check_interval",
                        secondsDuration("idle-session-check-interval"),
                    )
                    putNotBlank(
                        "idle_session_timeout",
                        secondsDuration("idle-session-timeout"),
                    )
                    putPositive("min_idle_session", intOrZero("min-idle-session"))
                }
                "snell" -> {
                    put("version", snellVersion)
                    putNotBlank("psk", stringOrEmpty("psk"))
                    putNotBlank("userkey", stringOrEmpty("userkey"))
                    putIfTrue("reuse", bool("reuse"))
                    putNotBlank("obfs_mode", stringOrEmpty("obfs-opts", "mode"))
                    putNotBlank("obfs_host", stringOrEmpty("obfs-opts", "host"))
                }
                "ssh" -> {
                    putNotBlank("user", stringOrEmpty("username").ifBlank { stringOrEmpty("user") })
                    putNotBlank("password", stringOrEmpty("password"))
                    putListable("private_key", stringList("private-key"))
                    putNotBlank("private_key_passphrase", stringOrEmpty("private-key-passphrase"))
                    putListable("host_key", stringList("host-key"))
                    putListable("host_key_algorithms", stringList("host-key-algorithms"))
                    putNotBlank("client_version", stringOrEmpty("client-version"))
                    putListable("cipher", stringList("cipher"))
                    putListable("mac", stringList("mac"))
                    putListable("kex_algorithm", stringList("kex-algorithm"))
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
        putNotBlank(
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
                putListable("config", echConfig)
                putNotBlank("config_path", echConfigPath)
                putNotBlank("query_server_name", echQueryServerName)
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
            putNotBlank("server_name", serverName)
            putNotBlank("certificate_server_name", proxy.stringOrEmpty("name-cert-verify"))
            proxy.stringOrEmpty("fingerprint").takeIf(String::isNotBlank)?.let {
                put("certificate_pin_sha256", normalizeCertificateFingerprint(it))
            }
            putIfTrue("insecure", insecure)
            putIfTrue("disable_sni", disableSni)
            val alpn = proxy.stringList("alpn")
            if (alpn.isNotEmpty()) put("alpn", JsonArray(alpn.map(::JsonPrimitive)))
            if (fingerprint.isNotBlank()) {
                put("utls", buildJsonObject {
                    put("enabled", true)
                    put("fingerprint", fingerprint)
                })
            }
            if (reality.isNotEmpty()) {
                put("reality", buildJsonObject {
                    put("enabled", true)
                    putNotBlank("public_key", reality.stringOrEmpty("public-key"))
                    putNotBlank("short_id", reality.stringOrEmpty("short-id"))
                })
            }
            if (ech.isNotEmpty() && (ech.bool("enable") || ech.stringList("config").isNotEmpty())) {
                put("ech", buildJsonObject {
                    put("enabled", true)
                    putListable("config", ech.stringList("config"))
                    putNotBlank("query_server_name", ech.stringOrEmpty("query-server-name"))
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
            putPositive("max_connections", options.intOrZero("max-connections"))
            putPositive("min_streams", options.intOrZero("min-streams"))
            putPositive("max_streams", options.intOrZero("max-streams"))
            putIfTrue("padding", options.bool("padding"))
            val brutal = options.map("brutal-opts")
            if (brutal.bool("enabled")) {
                put("brutal", buildJsonObject {
                    put("enabled", true)
                    putPositive("up_mbps", bandwidthMbps(brutal["up"]))
                    putPositive("down_mbps", bandwidthMbps(brutal["down"]))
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
                putNotBlank("path", options.stringOrEmpty("path"))
                putNotBlank("host", options.stringOrEmpty("host"))
                putNotBlank("mode", options.stringOrEmpty("mode"))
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
                    putNotBlank("path", options.stringList("path").firstOrNull().orEmpty())
                    putNotBlank("method", options.stringOrEmpty("method"))
                    putNotBlank("idle_timeout", options.stringOrEmpty("idle-timeout"))
                    putNotBlank("ping_timeout", options.stringOrEmpty("ping-timeout"))
                    options.headers()?.let { put("headers", it) }
                }
                "ws" -> {
                    val (path, pathEarlyData) = extractWebSocketPathEarlyData(options.stringOrEmpty("path"))
                    val hasPathEarlyData = path != options.stringOrEmpty("path")
                    putNotBlank("path", path)
                    options.headers()?.let { put("headers", it) }
                    putPositive("max_early_data", if (hasPathEarlyData) pathEarlyData else options.intOrZero("max-early-data"))
                    putNotBlank(
                        "early_data_header_name",
                        if (hasPathEarlyData) "Sec-WebSocket-Protocol" else options.stringOrEmpty("early-data-header-name"),
                    )
                }
                "grpc" -> {
                    putNotBlank(
                        "service_name",
                        options.stringOrEmpty("grpc-service-name").ifBlank {
                            options.stringOrEmpty("service-name")
                        },
                    )
                    putNotBlank("idle_timeout", options.stringOrEmpty("idle-timeout"))
                    putNotBlank("ping_timeout", options.stringOrEmpty("ping-timeout"))
                    putIfTrue("permit_without_stream", options.bool("permit-without-stream"))
                }
                "httpupgrade" -> {
                    putNotBlank(
                        "host",
                        options.stringList("host").firstOrNull()
                            ?: options.headerValues("Host").firstOrNull().orEmpty(),
                    )
                    putNotBlank("path", options.stringOrEmpty("path"))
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

private object ProxyUrlOutboundParser {
    private val urlPattern = Regex(
        """(?i)(?:socks(?:4a?|5h?)?|https?|ss|vmess|vless|trojan|hysteria|hy1|shadowtls|tuic|hysteria2(?:\+realm(?:\+http)?)?|hy2|anytls|snell|ssh|tor|naive(?:\+(?:https|quic))?|wg|wireguard|awg|warp|mierus|sq|shadowquic|juicity|sudoku)://[^\s<>"']+""",
    )

    fun parseOutcomeOrNull(content: String): ImportOutcome<ImportedSingBoxOutbound>? {
        val links = buildList {
            content.lineSequence().forEachIndexed { lineIndex, line ->
                urlPattern.findAll(line).forEach { match ->
                    add(
                        IndexedProxyLink(
                            sourceIndex = lineIndex,
                            value = match.value.trim().trimEnd(',', ';'),
                        ),
                    )
                }
            }
        }
        if (links.isEmpty()) return null
        try {
            requireImportCandidateCount(links.size)
        } catch (_: ImportLimitException) {
            return tooManyOutboundCandidates(
                format = OutboundImportFormat.URL,
                detectedCount = links.size,
            )
        }
        val issues = mutableListOf<ImportIssue>()
        val accepted = links.mapIndexedNotNull { candidateIndex, indexedLink ->
            val scheme = indexedLink.value.substringBefore("://").lowercase()
            if (scheme in RejectedOutboundUrlSchemes) {
                issues += importParseError(
                    reason = ImportIssueReason.UNSUPPORTED_TYPE,
                    sourceIndex = indexedLink.sourceIndex,
                    detectedType = scheme,
                    message = "This URL scheme is not supported for outbound import",
                )
                return@mapIndexedNotNull null
            }
            val converted = runCatching {
                parseLink(indexedLink.value, candidateIndex)
            }.getOrElse {
                issues += importParseError(
                    reason = ImportIssueReason.INVALID_FIELD,
                    sourceIndex = indexedLink.sourceIndex,
                    detectedType = scheme,
                    message = "Proxy URL fields are invalid",
                )
                return@mapIndexedNotNull null
            }
            if (converted == null) {
                issues += importParseError(
                    reason = ImportIssueReason.UNSUPPORTED_OPTION,
                    sourceIndex = indexedLink.sourceIndex,
                    detectedType = scheme,
                    message = "Proxy URL uses an unsupported option",
                )
                return@mapIndexedNotNull null
            }
            runCatching {
                SingBoxOutboundImporter.parsePreparedOutbounds(listOf(converted))
                    .single()
                    .copy(sourceIndex = indexedLink.sourceIndex)
            }.getOrElse {
                issues += importParseError(
                    reason = ImportIssueReason.INVALID_ENTRY,
                    sourceIndex = indexedLink.sourceIndex,
                    detectedType = scheme,
                    message = "Proxy URL could not be normalized",
                )
                null
            }
        }
        return ImportOutcome(
            format = OutboundImportFormat.URL,
            detectedCount = links.size,
            accepted = accepted,
            issues = issues,
        )
    }

    private fun parseLink(link: String, index: Int): JsonObject? {
        val scheme = link.substringBefore("://").lowercase()
        if (scheme == "vmess" && '@' !in link.substringAfter("://").substringBefore('#')) {
            return parseLegacyVmess(link, index)
        }
        if (scheme == "ss") return parseShadowsocks(link, index)
        if (scheme in PluginShareLinkSchemes) return parsePluginShareLink(link)
        if (scheme == "hysteria2+realm" || scheme == "hysteria2+realm+http") {
            return parseHysteria2Realm(link, index)
        }
        val hopping = parsePortHoppingAuthority(link, scheme)
        val uri = URI(hopping?.normalizedLink ?: link)
        val query = parseQuery(uri.rawQuery)
        val type = canonicalProxyUrlOutboundType(scheme)
        if (type !in SupportedSingBoxProxyOutboundTypes) return null
        val host = (uri.host ?: extractBracketAwareHost(uri.rawAuthority))
            ?.removeSurrounding("[", "]")
        val port = uri.port.takeIf { it > 0 } ?: defaultPort(scheme)
        require(!host.isNullOrBlank()) { "Proxy URL server is required" }
        require(port in 1..65535) { "Proxy URL port is invalid" }
        val credentials = splitUserInfo(
            rawUserInfo = uri.rawUserInfo,
            decodeBase64Credentials = type !in setOf("vmess", "vless"),
        )
        val authentication = decodeComponent(uri.rawUserInfo)
        if (type == "hysteria" &&
            query.first("protocol").isNotBlank() &&
            !query.first("protocol").equals("udp", ignoreCase = true)
        ) return null
        if (type == "snell" && query.intOrZero("version").takeIf { it > 0 } != 4) return null
        val transportType = query.first("type", "network").lowercase()
        val normalizedTransportType = canonicalV2RayTransport(transportType)
        // vless keeps the Xray-only link options for the VLESS (Xray) plugin.
        val isVless = type == "vless"
        if (type in setOf("vmess", "vless", "trojan") &&
            transportType.isNotBlank() &&
            normalizedTransportType == null &&
            !(isVless && transportType in VlessXrayLinkTransportTypes)
        ) {
            throw IllegalArgumentException("Unsupported V2Ray transport: $transportType")
        }
        if (
            !isVless &&
            normalizedTransportType == "tcp" &&
            query.first("headerType", "header_type").let { header ->
                header.isNotBlank() && !header.equals("none", ignoreCase = true)
            }
        ) return null
        if (!isVless &&
            normalizedTransportType == "grpc" &&
            (
                query.first("authority").isNotBlank() ||
                    query.first("mode").let { mode ->
                        mode.isNotBlank() && !mode.equals("gun", ignoreCase = true)
                    }
            )
        ) return null
        if (normalizedTransportType == "quic" &&
            listOf("quicSecurity", "key", "headerType", "header_type")
                .any { key -> query.first(key).isNotBlank() }
        ) return null
        if (
            !isVless &&
            listOf("pcs", "pqv", "fm")
                .any { key -> query.first(key).isNotBlank() }
        ) return null
        if (query.first("pinSHA256").isNotBlank() && type != "hysteria2") return null
        if (type == "naive") validateNaiveUrlOptions(query)
        val security = query.first("security", "tls")
        val tlsEnabled = scheme == "https" ||
            type in setOf(
                "naive",
                "trojan",
                "hysteria",
                "hysteria2",
                "shadowtls",
                "tuic",
                "anytls",
            ) ||
            security.equals("tls", ignoreCase = true) ||
            security.equals("reality", ignoreCase = true) ||
            query.bool("tls")
        val tlsOptionsPresent =
            listOf(
                "sni",
                "peer",
                "serverName",
                "servername",
                "allowInsecure",
                "allow_insecure",
                "insecure",
                "skip-cert-verify",
                "fp",
                "fingerprint",
                "pbk",
                "public-key",
                "public_key",
                "sid",
                "short-id",
                "short_id",
                "ech",
                "vcn",
                "pinSHA256",
            ).any { key -> query.values(key).isNotEmpty() }
        if (type !in TlsCapableOutboundTypes && (tlsEnabled || tlsOptionsPresent)) return null
        if (type in TlsCapableOutboundTypes && tlsOptionsPresent && !tlsEnabled) return null
        if (security.equals("reality", ignoreCase = true) &&
            query.first("pbk", "public-key", "public_key").isBlank()
        ) return null
        val vlessEncryption = query.first("encryption")
        if (type in setOf("vmess", "vless") && credentials.first.isBlank()) return null
        // Match NG: presence (including an empty value) wins over lower-priority sources.
        val selectedPorts = query["mport"]?.firstOrNull() ?: query["ports"]?.firstOrNull()
        val serverPorts = if (type == "hysteria2" && selectedPorts != null) {
            if (selectedPorts.isBlank()) emptyList() else normalizeHysteria2Ports(selectedPorts).also {
                require(it.isNotEmpty()) { "Invalid Hysteria2 port hopping range" }
            }
        } else hopping?.serverPorts.orEmpty()
        val tag = decodeComponent(uri.rawFragment).ifBlank { "$type-${index + 1}" }
        return buildJsonObject {
            put("type", type)
            put("tag", tag)
            put("server", host)
            putServerPorts(type, port, serverPorts)
            when (type) {
                "socks" -> {
                    put("version", when (scheme) {
                        "socks4" -> "4"
                        "socks4a" -> "4a"
                        else -> "5"
                    })
                    putNotBlank("username", credentials.first)
                    putNotBlank("password", credentials.second)
                }
                "http" -> {
                    putNotBlank("username", credentials.first)
                    putNotBlank("password", credentials.second)
                    putNotBlank("path", decodeComponent(uri.rawPath))
                }
                "naive" -> {
                    putNotBlank("username", credentials.first)
                    putNotBlank("password", credentials.second)
                    val rawConcurrency = query.first(
                        "insecure-concurrency",
                        "insecure_concurrency",
                    )
                    val concurrency = rawConcurrency.toIntOrNull()
                    require(
                        rawConcurrency.isBlank() ||
                            concurrency != null && concurrency >= 0,
                    ) {
                        "Naive URL insecure concurrency is invalid"
                    }
                    concurrency?.takeIf { it > 0 }?.let {
                        put("insecure_concurrency", it)
                    }
                    parseNaiveExtraHeaders(query)?.let { put("extra_headers", it) }
                    val udpOverTcp = query.naiveBoolean(
                        "UDP over TCP",
                        "udp-over-tcp",
                        "udp_over_tcp",
                    ) ?: false
                    val udpOverTcpVersion = query.naiveUdpOverTcpVersion()
                    require(udpOverTcpVersion == null || udpOverTcp) {
                        "Naive URL UDP over TCP version requires UDP over TCP"
                    }
                    if (udpOverTcp) {
                        put("udp_over_tcp", buildJsonObject {
                            put("enabled", true)
                            udpOverTcpVersion?.let { put("version", it) }
                        })
                    }
                    val queryQuic = query.naiveBoolean("QUIC", "quic")
                    require(scheme != "naive+quic" || queryQuic != false) {
                        "naive+quic URL cannot disable QUIC"
                    }
                    if (scheme == "naive+quic" || queryQuic == true) {
                        put("quic", true)
                    }
                    val congestionControl = query.first(
                        "quic-congestion-control",
                        "quic_congestion_control",
                    ).lowercase()
                    require(congestionControl in NaiveQuicCongestionControls) {
                        "Unsupported Naive QUIC congestion control"
                    }
                    putNotBlank("quic_congestion_control", congestionControl)
                }
                "vmess" -> {
                    put("uuid", credentials.first)
                    put(
                        "security",
                        query.first("encryption", "scy").ifBlank { "auto" },
                    )
                    putPositive("alter_id", query.intOrZero("alterId", "alter-id", "aid"))
                    putPacketEncoding(query.first("packetEncoding", "packet_encoding"))
                }
                "trojan" -> putNotBlank("password", authentication)
                "hysteria" -> {
                    putNotBlank("auth_str", authentication.ifBlank { query.first("auth") })
                    putNotBlank("obfs", query.first("obfsParam", "obfs-param"))
                    putPositive("up_mbps", query.intOrZero("upmbps", "up"))
                    putPositive("down_mbps", query.intOrZero("downmbps", "down"))
                }
                "vless" -> {
                    putNotBlank("uuid", credentials.first)
                    putNotBlank("flow", query.first("flow"))
                    putPacketEncoding(
                        query.first("packetEncoding", "packet_encoding"),
                        noneDisablesEncoding = true,
                    )
                    putNotBlank("encryption", vlessEncryption.takeUnless { it.equals("none", ignoreCase = true) }.orEmpty())
                    vlessXrayFinalmask(query)?.let { mask -> put("xray_finalmask", mask) }
                }
                "shadowtls" -> {
                    putNotBlank("password", authentication)
                    putPositive("version", query.intOrZero("version"))
                }
                "tuic" -> {
                    putNotBlank("uuid", credentials.first)
                    putNotBlank("password", credentials.second)
                    putNotBlank("congestion_control", query.first("congestion_control", "congestion-controller"))
                    putNotBlank("udp_relay_mode", query.first("udp_relay_mode", "udp-relay-mode"))
                    putIfTrue("zero_rtt_handshake", query.bool("allow_insecure_0rtt", "reduce-rtt"))
                }
                "hysteria2" -> {
                    putNotBlank("password", authentication)
                    putHysteria2LinkOptions(query)
                    query.first("mportHopInt", "hop-interval").takeIf(String::isNotBlank)?.let { interval ->
                        val bounds = interval.split('-', limit = 2).map(::hysteria2HopSeconds)
                        require(bounds.first() <= bounds.last()) { "Invalid hop interval range" }
                        put("hop_interval", "${bounds.first()}s")
                        if (bounds.size == 2) put("hop_interval_max", "${bounds.last()}s")
                    }
                }
                "anytls" -> {
                    putNotBlank("password", authentication)
                    putNotBlank(
                        "client_metadata",
                        query.first("client-metadata", "client_metadata"),
                    )
                }
                "snell" -> {
                    putNotBlank("psk", authentication)
                    put("version", 4)
                    putNotBlank("obfs_mode", query.first("obfs", "obfs_mode"))
                    putNotBlank("obfs_host", query.first("obfs-host", "obfs_host"))
                }
                "ssh" -> {
                    putNotBlank("user", credentials.first)
                    putNotBlank("password", credentials.second)
                    putNotBlank("private_key_path", query.first("private_key_path", "private-key-path"))
                    putNotBlank("private_key_passphrase", query.first("private_key_passphrase"))
                }
            }
            val tls = if (type == "naive") {
                buildNaiveUrlTls(query)
            } else {
                buildUrlTls(type, scheme, query)
            }
            (if (isVless) tls?.withVlessXrayTls(query) else tls)?.let { put("tls", it) }
            if (isVless) {
                (vlessXrayLinkTransport(query) ?: buildUrlTransport(query)?.withVlessLinkHeaders(query))
                    ?.let { put("transport", it) }
            } else if (type != "naive") {
                buildUrlTransport(query)?.let { put("transport", it) }
            }
        }
    }

    private fun parseHysteria2Realm(link: String, index: Int): JsonObject {
        val uri = URI(link)
        require(!uri.host.isNullOrBlank() && (uri.port == -1 || uri.port in 1..65535)) {
            "Invalid Hysteria2 Realm rendezvous address"
        }
        val realmId = decodeComponent(uri.rawPath.orEmpty().removePrefix("/"))
        require(realmId.isNotBlank()) { "Hysteria2 Realm name is required" }
        val query = parseQuery(uri.rawQuery)
        // The pinned core has no configurable local UDP port for Realm connections.
        require(query["lport"] == null || query["lport"]?.singleOrNull() == "0") {
            "Hysteria2 Realm local port is not supported by this core"
        }
        require(query.first("mport", "ports", "mportHopInt", "hop-interval").isBlank()) {
            "Hysteria2 Realm does not use port hopping"
        }
        val rendezvousScheme = if (uri.scheme.equals("hysteria2+realm+http", true)) "http" else "https"
        val serverUrl = URI(rendezvousScheme, null, uri.host, uri.port, null, null, null).toASCIIString()
        return buildJsonObject {
            put("type", "hysteria2")
            put("tag", decodeComponent(uri.rawFragment).ifBlank { "hysteria2-${index + 1}" })
            putNotBlank("password", query.first("auth"))
            put("realm", buildJsonObject {
                put("server_url", serverUrl)
                put("realm_id", realmId)
                putNotBlank("token", decodeComponent(uri.rawUserInfo))
                // sing-quic requires explicit STUN servers, even when the URI uses Hysteria's defaults.
                val servers = query.values("stun").ifEmpty { Hysteria2DefaultStunServers }
                put("stun_servers", JsonArray(servers.map(::JsonPrimitive)))
            })
            putHysteria2LinkOptions(query)
            put("tls", checkNotNull(buildUrlTls("hysteria2", uri.scheme, query)))
        }
    }

    private fun parseLegacyVmess(link: String, index: Int): JsonObject {
        val encoded = link.substringAfter("://").substringBefore('#')
        val decoded = decodeBase64(encoded)
            ?: throw IllegalArgumentException("Invalid VMess URL payload")
        val source = SingBoxJson.parseToJsonElement(decoded) as? JsonObject
            ?: throw IllegalArgumentException("VMess URL payload must be JSON")
        val server = source.stringOrEmpty("add")
        val port = source.intOrZero("port")
        require(server.isNotBlank() && port in 1..65535) { "Invalid VMess server" }
        require(source.stringOrEmpty("v").let { it.isBlank() || it == "2" }) {
            "Unsupported VMess URL version"
        }
        require(source.stringOrEmpty("id").isNotBlank()) { "VMess UUID is required" }
        val fragment = decodeComponent(link.substringAfter('#', ""))
        val tag = source.stringOrEmpty("ps").ifBlank { fragment }.ifBlank { "vmess-${index + 1}" }
        val tlsMode = source.stringOrEmpty("tls").lowercase()
        require(tlsMode.isBlank() || tlsMode in setOf("tls", "reality")) {
            "Unsupported VMess TLS mode"
        }
        val tlsEnabled = tlsMode in setOf("tls", "reality") || source.stringOrEmpty("pbk").isNotBlank()
        val sourceTransportType = source.stringOrEmpty("net").lowercase().ifBlank { "tcp" }
        val transportType = canonicalV2RayTransport(sourceTransportType)
        requireNotNull(transportType) { "Unsupported VMess transport" }
        val headerType = source.stringOrEmpty("type")
        require(
            transportType !in setOf("tcp", "raw") ||
                headerType.isBlank() ||
                headerType.equals("none", ignoreCase = true),
        ) { "Unsupported VMess TCP header" }
        require(
            transportType != "grpc" ||
                (
                    source.stringOrEmpty("host").isBlank() &&
                        headerType.let {
                            it.isBlank() ||
                                it.equals("none", true) ||
                                it.equals("gun", true)
                        }
                    ),
        ) { "Unsupported VMess gRPC options" }
        require(
            transportType != "quic" ||
                (
                    headerType.isBlank() &&
                        source.stringOrEmpty("host").isBlank() &&
                        source.stringOrEmpty("path").isBlank()
                    ),
        ) { "Unsupported VMess QUIC options" }
        require(
            listOf("pcs", "vcn", "pqv", "spx")
                .none { field -> source.stringOrEmpty(field).isNotBlank() },
        ) { "Unsupported VMess security option" }
        require(tlsMode != "reality" || source.stringOrEmpty("pbk").isNotBlank()) {
            "VMess Reality public key is required"
        }
        val queryLike = mapOf(
            "security" to listOf(tlsMode),
            "sni" to listOf(source.stringOrEmpty("sni")),
            "type" to listOf(transportType),
            "path" to listOf(source.stringOrEmpty("path")),
            "host" to listOf(source.stringOrEmpty("host")),
            "serviceName" to listOf(
                source.stringOrEmpty("serviceName").ifBlank { source.stringOrEmpty("path") },
            ),
            "fp" to listOf(source.stringOrEmpty("fp")),
            "alpn" to listOf(source.stringOrEmpty("alpn")),
            "insecure" to listOf(source.stringOrEmpty("insecure")),
            "pbk" to listOf(source.stringOrEmpty("pbk")),
            "sid" to listOf(source.stringOrEmpty("sid")),
        )
        return buildJsonObject {
            put("type", "vmess")
            put("tag", tag)
            put("server", server)
            put("server_port", port)
            putNotBlank("uuid", source.stringOrEmpty("id"))
            putNotBlank("security", source.stringOrEmpty("scy").ifBlank { "auto" })
            putPositive("alter_id", source.intOrZero("aid"))
            if (tlsEnabled) buildUrlTls("vmess", "vmess", queryLike)?.let { put("tls", it) }
            buildUrlTransport(queryLike)?.let { put("transport", it) }
        }
    }

    private fun parseShadowsocks(link: String, index: Int): JsonObject? {
        val body = link.substringAfter("://")
        val fragment = decodeComponent(body.substringAfter('#', ""))
        val withoutFragment = body.substringBefore('#')
        val beforeQuery = withoutFragment.substringBefore('?')
        val rawQuery = withoutFragment.substringAfter('?', "")
        val decodedFull = if ('@' !in beforeQuery) decodeBase64(beforeQuery) else null
        val authority = decodedFull ?: beforeQuery
        val userInfo = authority.substringBeforeLast('@', "")
        val endpoint = authority.substringAfterLast('@', authority)
        val decodedUserInfo = decodeBase64(userInfo) ?: decodeComponent(userInfo)
        val method = decodedUserInfo.substringBefore(':')
        val password = decodedUserInfo.substringAfter(':', "")
        val endpointUri = URI("ss://$endpoint")
        val host = endpointUri.host ?: extractBracketAwareHost(endpoint)
        val port = endpointUri.port
        require(!host.isNullOrBlank() && port in 1..65535) { "Invalid Shadowsocks URL" }
        val query = parseQuery(rawQuery)
        val pluginValue = query.first("plugin")
        val plugin = if (pluginValue.isBlank()) {
            null
        } else {
            normalizeShadowsocksPlugin(
                pluginValue.substringBefore(';'),
                pluginValue.substringAfter(';', ""),
            ) ?: return null
        }
        return buildJsonObject {
            put("type", "shadowsocks")
            put("tag", fragment.ifBlank { "shadowsocks-${index + 1}" })
            put("server", host)
            put("server_port", port)
            putNotBlank("method", method)
            putNotBlank("password", password)
            if (plugin != null) {
                put("plugin", plugin.first)
                putNotBlank("plugin_opts", plugin.second)
            }
        }
    }

    private fun buildUrlTls(
        type: String,
        scheme: String,
        query: Map<String, List<String>>,
    ): JsonObject? {
        val security = query.first("security", "tls")
        val enabled = scheme == "https" ||
            type in setOf("trojan", "hysteria", "hysteria2", "shadowtls", "tuic", "anytls") ||
            security.equals("tls", true) ||
            security.equals("reality", true) ||
            query.bool("tls")
        val serverName = query.first("sni", "peer", "serverName", "servername")
        val insecure = query.bool(
            "allowInsecure",
            "allow_insecure",
            "insecure",
            "skip-cert-verify",
        )
        val fingerprint = query.first("fp", "fingerprint")
        val realityPublicKey = query.first("pbk", "public-key", "public_key")
        val realityShortId = query.first("sid", "short-id", "short_id")
        if (!enabled) return null
        return buildJsonObject {
            put("enabled", true)
            putNotBlank("server_name", serverName)
            putNotBlank("certificate_server_name", query.first("vcn"))
            if (type == "hysteria2") {
                val pins = query.values("pinSHA256")
                require(pins.size <= 1) { "Multiple certificate fingerprints are not supported" }
                pins.singleOrNull()?.let { fingerprint ->
                    val hex = normalizeCertificateFingerprint(fingerprint)
                    val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                    put("certificate_sha256", JsonArray(listOf(JsonPrimitive(bytes.encodeBase64()))))
                }
            }
            putIfTrue("insecure", insecure)
            query.values("alpn")
                .flatMap { value -> value.split(',') }
                .filter(String::isNotBlank)
                .takeIf(List<String>::isNotEmpty)
                ?.let { values -> put("alpn", JsonArray(values.map(::JsonPrimitive))) }
            // sing-quic requires a QUIC-capable TLS config. A TCP uTLS fingerprint fails at dial time.
            if (type != "hysteria2" && fingerprint.isNotBlank()) {
                put("utls", buildJsonObject {
                    put("enabled", true)
                    put("fingerprint", fingerprint)
                })
            }
            if (realityPublicKey.isNotBlank()) {
                put("reality", buildJsonObject {
                    put("enabled", true)
                    put("public_key", realityPublicKey)
                    putNotBlank("short_id", realityShortId)
                })
            }
            query.values("ech").takeIf(List<String>::isNotEmpty)?.let { configs ->
                put("ech", buildJsonObject {
                    put("enabled", true)
                    val values = if (type == "hysteria2") listOf(hysteria2EchPem(configs)) else configs
                    put("config", JsonArray(values.map(::JsonPrimitive)))
                })
            }
        }
    }

    private fun buildNaiveUrlTls(query: Map<String, List<String>>): JsonObject =
        buildJsonObject {
            put("enabled", true)
            putNotBlank(
                "server_name",
                query.first("sni", "peer", "serverName", "servername"),
            )
            query.allValues("ech")
                .filter(String::isNotBlank)
                .takeIf(List<String>::isNotEmpty)
                ?.let { configs ->
                put("ech", buildJsonObject {
                    put("enabled", true)
                    put("config", JsonArray(configs.map(::JsonPrimitive)))
                })
            }
        }

    private fun validateNaiveUrlOptions(query: Map<String, List<String>>) {
        val unsupportedParameter = query.keys.firstOrNull { name ->
            name.lowercase() !in NaiveUrlQueryParameters
        }
        require(unsupportedParameter == null) {
            "Unsupported Naive URL parameter: $unsupportedParameter"
        }
        query.allValues("security").forEach { security ->
            require(security.isBlank() || security.equals("tls", ignoreCase = true)) {
                "Naive URL only supports TLS"
            }
        }
        query.allValues("tls").forEach { tls ->
            require(
                tls.isBlank() ||
                    tls == "1" ||
                    tls.equals("true", ignoreCase = true) ||
                    tls.equals("tls", ignoreCase = true),
            ) {
                "Naive URL requires TLS"
            }
        }
    }

    private fun parseNaiveExtraHeaders(
        query: Map<String, List<String>>,
    ): JsonObject? {
        val encodedHeaders = query.first("extra-headers", "extra_headers")
        if (encodedHeaders.isBlank()) return null
        val headers = linkedMapOf<String, String>()
        encodedHeaders
            .replace("\r\n", "\n")
            .split('\n')
            .filter(String::isNotBlank)
            .forEach { line ->
                val separator = line.indexOf(':')
                require(separator > 0) { "Invalid Naive extra header" }
                val name = line.substring(0, separator).trim()
                require(name.isHttpHeaderName()) { "Invalid Naive extra header name" }
                headers[name] = line.substring(separator + 1).trim()
            }
        require(headers.isNotEmpty()) { "Naive extra headers are empty" }
        return buildJsonObject {
            headers.forEach { (name, value) -> put(name, value) }
        }
    }

    private fun buildUrlTransport(query: Map<String, List<String>>): JsonObject? {
        val type = canonicalV2RayTransport(query.first("type", "network")) ?: return null
        if (type == "tcp") return null
        return buildJsonObject {
            put("type", type)
            when (type) {
                "http" -> {
                    query.values("host")
                        .flatMap { value -> value.split(',') }
                        .filter(String::isNotBlank)
                        .takeIf(List<String>::isNotEmpty)
                        ?.let { hosts -> put("host", JsonArray(hosts.map(::JsonPrimitive))) }
                    putNotBlank("path", query.first("path"))
                    putNotBlank("method", query.first("method"))
                }
                "ws" -> {
                    val (path, pathEarlyData) = extractWebSocketPathEarlyData(query.first("path"))
                    putNotBlank("path", path)
                    query.first("host").takeIf(String::isNotBlank)?.let { host ->
                        put("headers", buildJsonObject { put("Host", host) })
                    }
                    val explicitEarlyData = query.first("ed", "max-early-data")
                    putPositive(
                        "max_early_data",
                        if (explicitEarlyData.isNotBlank()) query.intOrZero("ed", "max-early-data") else pathEarlyData,
                    )
                    putNotBlank(
                        "early_data_header_name",
                        query.first("eh", "early-data-header-name").ifBlank {
                            if (pathEarlyData > 0) "Sec-WebSocket-Protocol" else ""
                        },
                    )
                }
                "grpc" -> {
                    putNotBlank(
                        "service_name",
                        query.first("serviceName", "service_name", "service-name"),
                    )
                }
                "httpupgrade" -> {
                    putNotBlank("host", query.first("host"))
                    putNotBlank("path", query.first("path"))
                }
                "quic" -> Unit
            }
        }
    }
}

private fun decodeBase64Payload(content: String): String? {
    val compact = content.trim().filterNot(Char::isWhitespace)
    if (compact.length < 16 || !compact.matches(Regex("""[A-Za-z0-9_+/=-]+"""))) return null
    return decodeBase64ImportPayload(compact)?.takeIf { decoded ->
        decoded.isNotBlank() && decoded.count(Char::isISOControl) <= decoded.length / 20
    }
}

private val MihomoProxiesHeader = Regex("""(?m)^\s*(?:proxies|proxy-providers)\s*:""", RegexOption.IGNORE_CASE)

internal fun decodeBase64ImportPayload(
    value: String,
    maxDecodedBytes: Int = MaxImportBytes,
): String? {
    return value.decodePaddedBase64OrNull()?.let { decoded ->
        if (decoded.size > maxDecodedBytes) {
            throw ImportLimitException(
                reason = ImportIssueReason.INPUT_TOO_LARGE,
                message = "Decoded import content exceeds the allowed size",
            )
        }
        decoded.decodeToString()
    }
}

private fun decodeBase64(value: String): String? =
    value.decodePaddedBase64OrNull()?.decodeToString()

private data class IndexedProxyLink(
    val sourceIndex: Int,
    val value: String,
)

private val RejectedOutboundUrlSchemes =
    setOf("tor", "wg", "wireguard", "awg", "warp")

private fun tooManyOutboundCandidates(
    format: OutboundImportFormat,
    detectedCount: Int,
): ImportOutcome<ImportedSingBoxOutbound> = ImportOutcome(
    format = format,
    detectedCount = detectedCount,
    accepted = emptyList(),
    issues = listOf(
        ImportIssue(
            reason = ImportIssueReason.TOO_MANY_CANDIDATES,
            severity = ImportIssueSeverity.ERROR,
            stage = ImportStage.PARSE,
            message = "Import contains too many outbound candidates",
        ),
    ),
)

// Xray-style WS paths carry early data in the query; sing-box needs explicit fields.
// Keep unrelated query components byte-for-byte (including order and escaping).
private fun extractWebSocketPathEarlyData(path: String): Pair<String, Int> {
    val fragmentIndex = path.indexOf('#').takeIf { it >= 0 } ?: path.length
    val queryIndex = path.indexOf('?').takeIf { it in 0 until fragmentIndex }
        ?: return path to 0
    val parts = path.substring(queryIndex + 1, fragmentIndex).split('&')
    val earlyDataPart = parts.firstOrNull { decodeComponent(it.substringBefore('=')) == "ed" }
        ?: return path to 0
    val earlyData = decodeComponent(earlyDataPart.substringAfter('=', "")).toIntOrNull()
        ?: return path to 0
    val remaining = parts.filterNot { decodeComponent(it.substringBefore('=')) == "ed" }
    val cleanPath = path.substring(0, queryIndex) +
        (if (remaining.isEmpty()) "" else "?" + remaining.joinToString("&")) +
        path.substring(fragmentIndex)
    return cleanPath to earlyData
}

private fun parseQuery(rawQuery: String?): Map<String, List<String>> {
    if (rawQuery.isNullOrBlank()) return emptyMap()
    return rawQuery.split('&')
        .mapNotNull { part ->
            val key = decodeComponent(part.substringBefore('='))
            if (key.isBlank()) null else key to decodeComponent(part.substringAfter('=', ""))
        }
        .groupBy({ it.first }, { it.second })
}

private data class PortHoppingLink(
    val normalizedLink: String,
    val serverPorts: List<String>,
)

private fun parsePortHoppingAuthority(link: String, scheme: String): PortHoppingLink? {
    if (scheme != "hysteria2" && scheme != "hy2") return null
    val authorityStart = link.indexOf("://").takeIf { it >= 0 }?.plus(3) ?: return null
    val authorityEnd = sequenceOf(
        link.indexOf('/', authorityStart),
        link.indexOf('?', authorityStart),
        link.indexOf('#', authorityStart),
    ).filter { it >= 0 }.minOrNull() ?: link.length
    val authority = link.substring(authorityStart, authorityEnd)
    val userInfo = authority.substringBeforeLast('@', "")
    val endpoint = authority.substringAfterLast('@')
    val separator = if (endpoint.startsWith('[')) {
        val hostEnd = endpoint.indexOf(']')
        require(hostEnd > 0) { "Invalid Hysteria2 IPv6 address" }
        when {
            hostEnd == endpoint.lastIndex -> -1
            endpoint[hostEnd + 1] == ':' -> hostEnd + 1
            else -> error("Invalid Hysteria2 endpoint")
        }
    } else {
        require(endpoint.count { it == ':' } <= 1) { "Hysteria2 IPv6 addresses must use brackets" }
        endpoint.indexOf(':')
    }
    if (separator < 0) return null
    val host = endpoint.substring(0, separator)
    val portList = endpoint.substring(separator + 1)
    val serverPorts = normalizeHysteria2Ports(portList)
    require(serverPorts.isNotEmpty()) { "Invalid Hysteria2 port hopping range" }
    if (',' !in portList && '-' !in portList) return null
    val firstPort = serverPorts.firstOrNull()
        ?.substringBefore(':')
        ?.toIntOrNull()
        ?.takeIf { it in 1..65535 }
        ?: return null
    val normalizedAuthority = buildString {
        if (userInfo.isNotBlank()) append(userInfo).append('@')
        append(host).append(':').append(firstPort)
    }
    return PortHoppingLink(
        normalizedLink = link.replaceRange(authorityStart, authorityEnd, normalizedAuthority),
        serverPorts = serverPorts,
    )
}

private fun JsonObjectBuilder.putServerPorts(type: String, port: Int, ranges: List<String>) {
    val single = ranges.singleOrNull()
    if (ranges.isEmpty()) {
        put("server_port", port)
    } else if (type == "hysteria2" && single != null && single.substringBefore(':') == single.substringAfter(':')) {
        put("server_port", single.substringBefore(':').toInt())
    } else {
        // sing-quic expects a colon in every server_ports entry, including individual ports.
        put("server_ports", JsonArray(ranges.map { range ->
            JsonPrimitive(if (type == "hysteria2" && ':' !in range) "$range:$range" else range)
        }))
    }
}

private fun normalizeHysteria2Ports(value: String): List<String> {
    if (value.isBlank()) return emptyList()
    val items = value.split(',').map(String::trim)
    val portOrRange = Regex("[0-9]{1,5}(?:-[0-9]{1,5})?")
    if (items.any { !it.matches(portOrRange) }) return emptyList()
    return normalizePortRanges(items.joinToString(","))
}

// https://v2.hysteria.network/docs/advanced/Realms/#stun-servers
internal val Hysteria2DefaultStunServers = listOf(
    "stun.nextcloud.com:3478",
    "stun.sip.us:3478",
    "global.stun.twilio.com:3478",
)

internal fun validateGeckoPacketSizes(min: String, max: String) {
    val lower = min.ifBlank { "512" }.toInt()
    val upper = max.ifBlank { "1200" }.toInt()
    require(lower in 1..2048 && upper in lower..2048) { "Invalid Gecko packet size range" }
}

internal fun hysteria2HopSeconds(value: String): Long {
    val duration = Duration.parseOrNull(if (value.all(Char::isDigit)) "${value}s" else value)
    // sing-quic enforces the lower bound only when opening a hopping connection.
    require(
        duration != null && duration >= 5.seconds &&
            duration.inWholeSeconds <= Long.MAX_VALUE / 1_000_000_000 &&
            duration == duration.inWholeSeconds.seconds
    ) { "Invalid Hysteria2 hop interval" }
    return duration.inWholeSeconds
}

private const val EchBegin = "-----BEGIN ECH CONFIGS-----"
private const val EchEnd = "-----END ECH CONFIGS-----"

// Older BOX links may contain a whole PEM block or one ech parameter per PEM line.
internal fun hysteria2EchBase64(configs: List<String>): String {
    val text = configs.joinToString("\n").trim()
    val body = if (text.startsWith(EchBegin) && text.endsWith(EchEnd)) {
        text.removePrefix(EchBegin).removeSuffix(EchEnd)
    } else {
        require(configs.size == 1) { "Expected one ECH config list" }
        text
    }
    val bytes = body.decodePaddedBase64OrNull()
    require(bytes != null && bytes.isNotEmpty()) { "Invalid ECH config list" }
    return bytes.encodeBase64()
}

private fun hysteria2EchPem(configs: List<String>): String {
    val body = hysteria2EchBase64(configs).chunked(64).joinToString("\n")
    return "$EchBegin\n$body\n$EchEnd"
}

internal fun normalizeCertificateFingerprint(value: String): String {
    val hex = value.trim().replace(":", "").lowercase()
    require(hex.matches(Regex("[0-9a-f]{64}"))) { "Invalid SHA-256 certificate fingerprint" }
    return hex
}

private fun splitUserInfo(
    rawUserInfo: String?,
    decodeBase64Credentials: Boolean,
): Pair<String, String> {
    val raw = rawUserInfo.orEmpty()
    if (':' in raw) {
        return decodeComponent(raw.substringBefore(':')) to
            decodeComponent(raw.substringAfter(':', ""))
    }
    val decoded = if (decodeBase64Credentials) {
        decodeBase64(decodeComponent(raw))?.takeIf { ':' in it }
    } else {
        null
    }
    return if (decoded != null) {
        decoded.substringBefore(':') to decoded.substringAfter(':', "")
    } else {
        decodeComponent(raw) to ""
    }
}

private fun normalizePortRanges(value: String): List<String> =
    value.split(',')
        .map(String::trim)
        .filter(String::isNotBlank)
        .let { items ->
            val result = mutableListOf<String>()
            items.forEach { item ->
                val normalized = item.replace(Regex("""^(\d+)-(\d+)$"""), "$1:$2")
                val bounds = normalized.split(':')
                    .mapNotNull(String::toIntOrNull)
                when (bounds.size) {
                    1 if bounds[0] in 1..65535 -> Unit
                    2 if bounds[0] in 1..65535 &&
                            bounds[1] in bounds[0]..65535 -> Unit

                    else -> return emptyList()
                }
                result += normalized
            }
            result
        }

private fun extractBracketAwareHost(authority: String?): String? {
    val endpoint = authority?.substringAfterLast('@') ?: return null
    return if (endpoint.startsWith('[')) endpoint.substringAfter('[').substringBefore(']')
    else endpoint.substringBeforeLast(':', endpoint)
}

private fun defaultPort(scheme: String): Int = when (scheme) {
    "http" -> 80
    "https", "hysteria2", "hy2", "naive", "naive+https", "naive+quic" -> 443
    "ssh" -> 22
    else -> -1
}

private fun String.isHttpHeaderName(): Boolean =
    isNotBlank() && all { character ->
        character.isLetterOrDigit() || character in "!#$%&'*+-.^_`|~"
    }

private fun decodeComponent(value: String?): String {
    if (value.isNullOrBlank()) return ""
    return value.decodeUrlComponentPreservingPlus()
}

private fun Map<String, List<String>>.first(vararg names: String): String =
    names.firstNotNullOfOrNull { name ->
        entries.firstOrNull { entry -> entry.key.equals(name, ignoreCase = true) }
            ?.value
            ?.firstOrNull()
            ?.takeIf(String::isNotBlank)
    }.orEmpty()

private fun Map<String, List<String>>.values(vararg names: String): List<String> =
    names.firstNotNullOfOrNull { name ->
        entries.firstOrNull { entry -> entry.key.equals(name, ignoreCase = true) }
            ?.value
            ?.filter(String::isNotBlank)
            ?.takeIf(List<String>::isNotEmpty)
    }.orEmpty()

private fun Map<String, List<String>>.allValues(vararg names: String): List<String> =
    entries
        .filter { entry -> names.any { name -> entry.key.equals(name, ignoreCase = true) } }
        .flatMap { entry -> entry.value }

private fun Map<String, List<String>>.naiveBoolean(
    label: String,
    vararg names: String,
): Boolean? {
    val values = allValues(*names)
    if (values.isEmpty()) return null
    val parsed = values.map { value ->
        when {
            value == "1" || value.equals("true", ignoreCase = true) -> true
            value == "0" || value.equals("false", ignoreCase = true) -> false
            else -> throw IllegalArgumentException("Naive URL $label is invalid")
        }
    }
    require(parsed.distinct().size == 1) {
        "Naive URL $label has conflicting values"
    }
    return parsed.first()
}

private fun Map<String, List<String>>.naiveUdpOverTcpVersion(): Int? {
    val values = allValues("udp-over-tcp-version", "udp_over_tcp_version")
    if (values.isEmpty()) return null
    require(values.size == 1) {
        "Naive URL UDP over TCP version must be specified once"
    }
    return values.single().toIntOrNull()?.takeIf { it in 1..2 }
        ?: throw IllegalArgumentException("Naive URL UDP over TCP version is invalid")
}

private fun Map<String, List<String>>.intOrZero(vararg names: String): Int =
    first(*names).filter(Char::isDigit).toIntOrNull() ?: 0

private fun Map<String, List<String>>.bool(vararg names: String): Boolean =
    first(*names).let { it == "1" || it.equals("true", true) }

private fun JsonObjectBuilder.putHysteria2LinkOptions(query: Map<String, List<String>>) {
    val password = query.first("obfs-password", "obfs_password")
    val min = query.first("minPacketSize", "obfs-min-packet-size")
    val max = query.first("maxPacketSize", "obfs-max-packet-size")
    val obfs = query.first("obfs").trim().lowercase()
    // NG and v2rayNG also encode Gecko as Salamander with packet sizes.
    val type = when {
        (obfs.isEmpty() || obfs == "salamander") && (min.isNotBlank() || max.isNotBlank()) -> "gecko"
        obfs.isNotEmpty() -> obfs
        password.isNotBlank() -> "salamander"
        else -> "none"
    }
    if (type != "none") {
        require(type == "salamander" || type == "gecko") { "Unsupported Hysteria2 obfuscation" }
        require(password.isNotBlank()) { "Missing Hysteria2 obfuscation password" }
        put("obfs", buildJsonObject {
            put("type", type)
            put("password", password)
            if (type == "gecko") {
                validateGeckoPacketSizes(min, max)
                if (min.isNotBlank()) put("min_packet_size", min.toInt())
                if (max.isNotBlank()) put("max_packet_size", max.toInt())
            }
        })
    }
    putPositive("up_mbps", bandwidthMbps(query.first("upmbps", "up"), minimumPositive = 1))
    putPositive("down_mbps", bandwidthMbps(query.first("downmbps", "down"), minimumPositive = 1))
    // Only an explicit link value is copied; an absent one gets the import default.
    if (query.first("disable_chrome_parrot").isNotBlank()) {
        put("disable_chrome_parrot", query.bool("disable_chrome_parrot"))
    }
}

private fun Map<*, *>.stringOrEmpty(name: String): String = get(name)?.toString().orEmpty()

private fun Map<*, *>.stringOrEmpty(parent: String, name: String): String =
    map(parent).stringOrEmpty(name)

private fun Map<*, *>.firstValue(vararg names: String): Any? =
    names.firstNotNullOfOrNull { name ->
        entries.firstOrNull { entry ->
            entry.key?.toString()?.equals(name, ignoreCase = true) == true
        }?.value
    }

private fun Map<*, *>.naiveYamlUdpOverTcpVersion(): Int? {
    val rawVersion = firstValue(
        "udp-over-tcp-version",
        "udp_over_tcp_version",
    ) ?: return null
    return rawVersion.toString().toIntOrNull()?.takeIf { it in 1..2 }
        ?: throw IllegalArgumentException("Mihomo Naive UDP over TCP version is invalid")
}

private fun Map<*, *>.intOrZero(name: String): Int = when (val value = get(name)) {
    is Number -> value.toInt()
    else -> value?.toString()?.toIntOrNull() ?: 0
}

private fun Map<*, *>.bool(name: String): Boolean = when (val value = get(name)) {
    is Boolean -> value
    is Number -> value.toInt() != 0
    else -> value?.toString()?.let { it == "1" || it.equals("true", true) } == true
}

private fun Map<*, *>.map(name: String): Map<*, *> = get(name) as? Map<*, *> ?: emptyMap<Any?, Any?>()

private fun Map<*, *>.hasUnsupportedNaiveTlsOptions(): Boolean {
    val tlsValue = firstValue("tls")
    val security = stringOrEmpty("security")
    return tlsValue != null && !bool("tls") ||
        security.isNotBlank() && !security.equals("tls", ignoreCase = true) ||
        bool("skip-cert-verify") ||
        bool("disable-sni") ||
        stringOrEmpty("client-fingerprint").isNotBlank() ||
        stringOrEmpty("fingerprint").isNotBlank() ||
        stringOrEmpty("name-cert-verify").let { name ->
            name.isNotBlank() && !name.equals(stringOrEmpty("servername").ifBlank { stringOrEmpty("sni") }.ifBlank { stringOrEmpty("server") }, true)
        } ||
        stringList("alpn").isNotEmpty() ||
        map("reality-opts").isNotEmpty() ||
        stringOrEmpty("certificate").isNotBlank() ||
        stringOrEmpty("private-key").isNotBlank()
}

private fun Map<*, *>.naiveExtraHeaders(): JsonObject? {
    val rawHeaders = firstValue("extra-headers", "extra_headers") ?: return null
    val headers = rawHeaders as? Map<*, *>
        ?: throw IllegalArgumentException("Mihomo Naive extra headers must be a mapping")
    if (headers.isEmpty()) return null
    return buildJsonObject {
        headers.forEach { (key, value) ->
            val name = key?.toString()?.trim().orEmpty()
            require(name.isHttpHeaderName()) {
                "Mihomo Naive extra header name is invalid"
            }
            when (value) {
                is Iterable<*> -> {
                    val values = value.mapNotNull { item ->
                        item?.toString()?.takeIf(String::isNotBlank)
                    }
                    require(values.isNotEmpty()) {
                        "Mihomo Naive extra header value is required"
                    }
                    put(name, JsonArray(values.map(::JsonPrimitive)))
                }
                null -> throw IllegalArgumentException(
                    "Mihomo Naive extra header value is required",
                )
                else -> put(name, value.toString())
            }
        }
    }
}

private fun Map<*, *>.stringList(name: String): List<String> = when (val value = get(name)) {
    is Iterable<*> -> value.mapNotNull { item -> item?.toString()?.takeIf(String::isNotBlank) }
    null -> emptyList()
    else -> listOf(value.toString()).filter(String::isNotBlank)
}

private fun Map<*, *>.headerValues(name: String): List<String> {
    val headers = map("headers")
    val value = headers.entries
        .firstOrNull { entry -> entry.key?.toString()?.equals(name, ignoreCase = true) == true }
        ?.value
    return when (value) {
        is Iterable<*> -> value.mapNotNull { item ->
            item?.toString()?.takeIf(String::isNotBlank)
        }
        null -> emptyList()
        else -> listOf(value.toString()).filter(String::isNotBlank)
    }
}

private fun Map<*, *>.headers(excludedNames: Set<String> = emptySet()): JsonObject? {
    val headers = map("headers")
    if (headers.isEmpty()) return null
    return buildJsonObject {
        headers.forEach { (key, value) ->
            if (key == null || value == null) return@forEach
            if (excludedNames.any { name -> key.toString().equals(name, ignoreCase = true) }) {
                return@forEach
            }
            when (value) {
                is Iterable<*> -> {
                    val values = value.mapNotNull { item ->
                        item?.toString()?.takeIf(String::isNotBlank)
                    }
                    if (values.isNotEmpty()) {
                        put(key.toString(), JsonArray(values.map(::JsonPrimitive)))
                    }
                }
                else -> value.toString().takeIf(String::isNotBlank)?.let { text ->
                    put(key.toString(), text)
                }
            }
        }
    }.takeIf(JsonObject::isNotEmpty)
}

private fun canonicalShadowsocksPlugin(plugin: String): String? =
    when (plugin.lowercase()) {
        "obfs", "obfs-local", "simple-obfs" -> "obfs-local"
        "v2ray", "v2ray-plugin" -> "v2ray-plugin"
        else -> null
    }

private fun isSupportedShadowsocksPlugin(plugin: String): Boolean =
    plugin.isBlank() || canonicalShadowsocksPlugin(plugin) != null

private fun normalizeShadowsocksPlugin(
    plugin: String,
    options: String,
): Pair<String, String>? {
    val normalizedName = canonicalShadowsocksPlugin(plugin) ?: return null
    if (normalizedName != "obfs-local") return normalizedName to options
    val normalizedOptions = options.split(';')
        .map(String::trim)
        .filter(String::isNotBlank).joinToString(";") { option ->
            val key = option.substringBefore('=')
            val value = option.substringAfter('=', "")
            when {
                key.equals("mode", ignoreCase = true) -> "obfs=$value"
                key.equals("host", ignoreCase = true) -> "obfs-host=$value"
                else -> option
            }
        }
    return normalizedName to normalizedOptions
}

private fun Map<*, *>.portRanges(name: String): List<String> =
    normalizePortRanges(stringList(name).joinToString(","))

private fun Map<*, *>.hopIntervals(name: String): Pair<String, String> {
    val value = get(name)?.toString()?.trim().orEmpty()
    if (value.isBlank()) return "" to ""
    val range = Regex("""^(\d+(?:\.\d+)?)s?-(\d+(?:\.\d+)?)s?$""")
        .matchEntire(value)
    return if (range != null) {
        "${range.groupValues[1]}s" to "${range.groupValues[2]}s"
    } else {
        value.asSecondsDuration() to ""
    }
}

private fun Map<*, *>.secondsDuration(name: String): String =
    get(name)?.toString()?.trim().orEmpty().asSecondsDuration()

private fun Map<*, *>.millisecondsDuration(name: String): String {
    val value = get(name)?.toString()?.trim().orEmpty()
    if (value.isBlank()) return ""
    if (value.any(Char::isLetter)) return value
    val milliseconds = value.toLongOrNull() ?: return ""
    return if (milliseconds % 1_000L == 0L) {
        "${milliseconds / 1_000L}s"
    } else {
        "${milliseconds}ms"
    }
}

private fun String.asSecondsDuration(): String {
    if (isBlank()) return ""
    return if (any(Char::isLetter)) this else "${this}s"
}

internal fun bandwidthMbps(value: Any?, minimumPositive: Int = 0): Int {
    if (value is Number) return value.toInt().coerceAtLeast(0)
    val text = value?.toString()?.trim().orEmpty()
    text.toIntOrNull()?.let { return it.coerceAtLeast(0) }
    val match = Regex(
        """^(\d+(?:\.\d+)?)\s*([KMGT]?)([bB])ps$""",
        RegexOption.IGNORE_CASE,
    ).matchEntire(text) ?: return 0
    val amount = match.groupValues[1].toDoubleOrNull() ?: return 0
    if (amount == 0.0) return 0
    val prefixFactor = when (match.groupValues[2].uppercase()) {
        "K" -> 0.001
        "M" -> 1.0
        "G" -> 1_000.0
        "T" -> 1_000_000.0
        else -> 0.000001
    }
    val byteFactor = if (match.groupValues[3] == "B") 8.0 else 1.0
    return kotlin.math.round(amount * prefixFactor * byteFactor)
        .toInt()
        .coerceAtLeast(minimumPositive)
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putHysteriaBandwidth(
    name: String,
    value: Any?,
) {
    when (value) {
        is Number -> putPositive("${name}_mbps", value.toInt())
        null -> Unit
        else -> {
            val text = value.toString().trim()
            val numeric = text.toIntOrNull()
            if (numeric != null) {
                putPositive("${name}_mbps", numeric)
            } else {
                putNotBlank(name, text)
            }
        }
    }
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putUdpOverTcp(proxy: Map<*, *>) {
    if (!proxy.bool("udp-over-tcp")) return
    val version = proxy.intOrZero("udp-over-tcp-version")
    if (version > 0) {
        put("udp_over_tcp", buildJsonObject {
            put("enabled", true)
            put("version", version)
        })
    } else {
        put("udp_over_tcp", true)
    }
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putModernQuicFields(proxy: Map<*, *>) {
    val streamWindow = proxy.intOrZero("max-stream-receive-window")
        .takeIf { it > 0 }
        ?: proxy.intOrZero("recv-window-conn")
    val connectionWindow = proxy.intOrZero("max-connection-receive-window")
        .takeIf { it > 0 }
        ?: proxy.intOrZero("recv-window")
    putPositive("stream_receive_window", streamWindow)
    putPositive("connection_receive_window", connectionWindow)
    if (proxy.bool("disable-mtu-discovery") || proxy.bool("disable_mtu_discovery")) {
        put("disable_path_mtu_discovery", true)
    }
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putListable(
    name: String,
    values: List<String>,
) {
    if (values.isNotEmpty()) put(name, JsonArray(values.map(::JsonPrimitive)))
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putPacketEncoding(
    value: String,
    noneDisablesEncoding: Boolean = false,
) {
    val encoding = value.trim()
    if (!encoding.equals("none", ignoreCase = true)) {
        putNotBlank("packet_encoding", encoding)
    } else if (noneDisablesEncoding) {
        // A VLESS share link can use "none" to disable encapsulation. Omission enables XUDP.
        put("packet_encoding", "")
    }
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putNotBlank(name: String, value: String) {
    if (value.isNotBlank()) put(name, value)
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putPositive(name: String, value: Int) {
    if (value > 0) put(name, value)
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putIfTrue(name: String, value: Boolean) {
    if (value) put(name, true)
}
