// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import engine.singbox.config.SingBoxJson
import features.importing.ImportIssue
import features.importing.ImportIssueReason
import features.importing.ImportLimitException
import features.importing.ImportMutation
import features.importing.ImportMutationCode
import features.importing.ImportOutcome
import features.importing.importParseError
import features.importing.requireImportCandidateCount
import features.outbound.model.Hysteria2DefaultStunServers
import features.outbound.model.ImportedSingBoxOutbound
import features.outbound.model.OutboundImportFormat
import features.outbound.model.SupportedSingBoxProxyOutboundTypes
import features.outbound.model.hysteria2HopSeconds
import features.outbound.share.PluginShareLinkSchemes
import features.outbound.share.parsePluginShareLink
import features.outbound.share.vlessXrayFinalmask
import features.outbound.share.vlessXrayLinkTransport
import features.outbound.share.withVlessLinkHeaders
import features.outbound.share.withVlessXrayTls
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import utils.decodePaddedBase64StringOrNull
import utils.echPem
import utils.encodeBase64
import utils.encodeShareCredentials
import utils.intOrZero
import utils.isHttpHeaderName
import utils.normalizeCertificateFingerprint
import utils.param
import utils.putIfNotBlank
import utils.putIfPositive
import utils.putIfTrue
import utils.stringOrEmpty
import java.net.URI

/** Link transport names only the VLESS (Xray) plugin implements. */
private val VlessXrayLinkTransportTypes = setOf("xhttp", "splithttp", "kcp", "mkcp", "xdrive")

private fun canonicalProxyUrlOutboundType(scheme: String): String =
    when (scheme.lowercase()) {
        "http", "https" -> "http"
        "socks", "socks4", "socks4a", "socks5", "socks5h" -> "socks"
        "hy1" -> "hysteria"
        "hy2", "hy2+realm", "hy2+realm+http", "hysteria2+realm", "hysteria2+realm+http" -> "hysteria2"
        "naive", "naive+https", "naive+quic" -> "naive"
        else -> scheme.lowercase()
    }

private val HttpProxyOptions = setOf(
    "type", "network", "headertype", "header_type", "security", "tls", "sni", "peer", "servername",
    "fp", "fingerprint", "alpn", "ech", "pcs", "vcn", "allowinsecure", "allow_insecure", "allow-insecure",
    "insecure", "skip-cert-verify", "skip_cert_verify",
)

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

internal object ProxyUrlOutboundParser {
    private val urlPattern = Regex(
        """(?i)(?<![a-z0-9+._-])(?:socks(?:4a?|5h?)?|https?|ss|vmess|vless|trojan|hysteria|hy1|""" +
            """shadowtls|tuic|(?:hysteria2|hy2)(?:\+realm(?:\+http)?)?|anytls|snell|ssh|tor|""" +
            """naive(?:\+(?:https|quic))?|wg|wireguard|awg|warp|""" +
            """mierus?|sq|shadowquic|juicity|sudoku)://[^\s<>"']+""",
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
        val mutations = mutableListOf<ImportMutation>()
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
                    message = when {
                        it is MissingHysteriaBandwidth -> "Hysteria requires positive upmbps and downmbps"
                        scheme in setOf("mieru", "mierus") ->
                            "Expected one Mieru profile, server and port with a password and standard handshake"
                        scheme == "tuic" -> "Check TUIC v5 URL fields, including UUID and password"
                        else -> "Proxy URL fields are invalid"
                    },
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
                SingBoxOutboundImporter.parsePreparedOutbound(converted, indexedLink.sourceIndex)
                    .also {
                        if ((converted["transport"] as? JsonObject)?.stringOrEmpty("type") == "xdrive") {
                            mutations += ImportMutation(
                                ImportMutationCode.DEFAULT_APPLIED, indexedLink.sourceIndex,
                                "XDRIVE links omit storage settings and secrets. Complete them after import.",
                            )
                        }
                    }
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
            mutations = mutations,
            accepted = accepted,
            issues = issues,
        )
    }

    private fun parseLink(link: String, index: Int): JsonObject? {
        val scheme = link.substringBefore("://").lowercase()
        if (scheme == "vmess" && '@' !in link.substringAfter("://").substringBefore('#')) {
            return parseLegacyVmess(link, index)
        }
        if (scheme in setOf("socks", "socks5", "socks5h")) {
            val body = link.substringAfter("://").substringBefore('#')
            if (body.none { it in ":@?" }) {
                val decoded = body.decodePaddedBase64StringOrNull()
                if (decoded != null && '@' in decoded) {
                    val credentials = decoded.substringBeforeLast('@')
                    val endpoint = decoded.substringAfterLast('@')
                    require(':' in credentials && ':' in endpoint && endpoint.none { it in "/?#" })
                    val user = encodeShareCredentials(credentials.substringBefore(':'), credentials.substringAfter(':'))
                    return parseLink("$scheme://${requireNotNull(user)}@$endpoint#" + link.substringAfter('#', ""), index)
                }
            }
        }
        if (scheme == "ss") return parseShadowsocks(link, index)
        if (scheme in PluginShareLinkSchemes) return parsePluginShareLink(link)
        if (scheme in setOf("hysteria2+realm", "hysteria2+realm+http", "hy2+realm", "hy2+realm+http")) {
            return parseHysteria2Realm(link, index)
        }
        val hopping = parsePortHoppingAuthority(link, scheme)
        val uri = parseProxyUri(hopping?.normalizedLink ?: link)
        val query = parseQuery(uri.rawQuery)
        val type = canonicalProxyUrlOutboundType(scheme)
        if (type !in SupportedSingBoxProxyOutboundTypes) return null
        if (type == "http" && uri.rawUserInfo.isNullOrBlank() &&
            query.keys.any { it.lowercase() !in HttpProxyOptions }
        ) return null
        val host = uri.host?.removeSurrounding("[", "]")
        val port = if (uri.port == -1) defaultPort(scheme) else uri.port
        require(!host.isNullOrBlank()) { "Proxy URL server is required" }
        require(port in 1..65535) { "Proxy URL port is invalid" }
        val credentials = splitUserInfo(
            rawUserInfo = uri.rawUserInfo,
            decodeBase64Credentials = type !in setOf("vmess", "vless"),
        )
        val authentication = decodeComponent(uri.rawUserInfo)
        if (type == "hysteria" &&
            query.param("protocol").isNotBlank() &&
            !query.param("protocol").equals("udp", ignoreCase = true)
        ) return null
        if (type == "snell" && (query.param("version") !in setOf("4", "5") ||
                query.param("obfs", "obfs_mode") !in setOf("", "none", "http"))) return null
        val transportType = query.param("type", "network").lowercase()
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
            query.param("headerType", "header_type").let { header ->
                header.isNotBlank() && !header.equals("none", ignoreCase = true)
            }
        ) return null
        if (!isVless &&
            normalizedTransportType == "grpc" &&
            (
                query.param("authority").isNotBlank() ||
                    query.param("mode").let { mode ->
                        mode.isNotBlank() && !mode.equals("gun", ignoreCase = true)
                    }
            )
        ) return null
        if (normalizedTransportType == "quic" &&
            listOf("quicSecurity", "key", "headerType", "header_type")
                .any { key -> query.param(key).isNotBlank() }
        ) return null
        if (
            !isVless &&
            listOf("pqv", "fm")
                .any { key -> query.param(key).isNotBlank() }
        ) return null
        if (query.param("pinSHA256").isNotBlank() && type != "hysteria2") return null
        if (type == "naive") validateNaiveUrlOptions(query)
        val tlsEnabled = isUrlTlsEnabled(type, scheme, query)
        val tlsOptionsPresent = query.insecureTls() ||
            listOf(
                "sni",
                "peer",
                "serverName",
                "servername",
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
                "pcs",
                "pinSHA256",
            ).any { key -> query.values(key).isNotEmpty() }
        if (type !in TlsCapableOutboundTypes && (tlsEnabled || tlsOptionsPresent)) return null
        if (type in TlsCapableOutboundTypes && tlsOptionsPresent && !tlsEnabled) return null
        if (query.allValues("security", "tls").any { it.equals("reality", ignoreCase = true) } &&
            query.param("pbk", "public-key", "public_key").isBlank()
        ) return null
        val vlessEncryption = query.param("encryption")
        if (type in setOf("vmess", "vless") && credentials.first.isBlank()) return null
        // Match NG: presence (including an empty value) wins over lower-priority sources.
        val selectedPorts = query["mport"]?.firstOrNull() ?: query["ports"]?.firstOrNull()
        val serverPorts = if (type in setOf("hysteria", "hysteria2") && selectedPorts != null) {
            if (selectedPorts.isBlank()) emptyList() else normalizeHysteria2Ports(selectedPorts).also {
                require(it.isNotEmpty()) { "Invalid Hysteria2 port hopping range" }
            }
        } else hopping?.serverPorts.orEmpty()
        val tag = decodeComponent(uri.rawFragment).ifBlank { "$type-${index + 1}" }
        return buildJsonObject {
            put("type", type)
            put("tag", tag)
            put("server", host)
            putServerPorts(port, serverPorts)
            when (type) {
                "socks" -> {
                    put("version", when (scheme) {
                        "socks4" -> "4"
                        "socks4a" -> "4a"
                        else -> "5"
                    })
                    putIfNotBlank("username", credentials.first)
                    putIfNotBlank("password", credentials.second)
                }
                "http" -> {
                    putIfNotBlank("username", credentials.first)
                    putIfNotBlank("password", credentials.second)
                    putIfNotBlank("path", decodeComponent(uri.rawPath))
                }
                "naive" -> {
                    putIfNotBlank("username", credentials.first)
                    putIfNotBlank("password", credentials.second)
                    val rawConcurrency = query.param(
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
                    val congestionControl = query.param(
                        "quic-congestion-control",
                        "quic_congestion_control",
                    ).lowercase()
                    require(congestionControl in NaiveQuicCongestionControls) {
                        "Unsupported Naive QUIC congestion control"
                    }
                    putIfNotBlank("quic_congestion_control", congestionControl)
                }
                "vmess" -> {
                    put("uuid", credentials.first)
                    put(
                        "security",
                        query.param("encryption", "scy").ifBlank {
                            query.param("security").lowercase().takeIf { it in VmessUrlCiphers } ?: "auto"
                        },
                    )
                    putIfPositive("alter_id", query.intOrZero("alterId", "alter-id", "aid"))
                    putPacketEncoding(query.param("packetEncoding", "packet_encoding"))
                }
                "trojan" -> putIfNotBlank("password", authentication)
                "hysteria" -> {
                    putIfNotBlank("auth_str", authentication.ifBlank { query.param("auth") })
                    val obfs = query.param("obfsParam", "obfs-param").ifBlank {
                        query.param("obfs").also { require(!it.equals("xplus", true)) }
                    }
                    putIfNotBlank("obfs", obfs)
                    val up = bandwidthMbps(query.param("upmbps", "up"), minimumPositive = 1)
                    val down = bandwidthMbps(query.param("downmbps", "down"), minimumPositive = 1)
                    if (up <= 0 || down <= 0) throw MissingHysteriaBandwidth()
                    put("up_mbps", up)
                    put("down_mbps", down)
                    query.param("mportHopInt", "hop-interval", "hop_interval").takeIf(String::isNotBlank)?.let {
                        put("hop_interval", "${hysteria2HopSeconds(it)}s")
                    }
                }
                "vless" -> {
                    putIfNotBlank("uuid", credentials.first)
                    putIfNotBlank("flow", query.param("flow"))
                    putPacketEncoding(
                        query.param("packetEncoding", "packet_encoding"),
                        noneDisablesEncoding = true,
                    )
                    putIfNotBlank("encryption", vlessEncryption.takeUnless { it.equals("none", ignoreCase = true) }.orEmpty())
                    vlessXrayFinalmask(query)?.let { mask -> put("xray_finalmask", mask) }
                }
                "shadowtls" -> {
                    putIfNotBlank("password", authentication)
                    putIfPositive("version", query.intOrZero("version"))
                }
                "tuic" -> {
                    require(':' in uri.rawUserInfo.orEmpty() && credentials.second.isNotBlank() &&
                        java.util.UUID.fromString(credentials.first).toString().equals(credentials.first, true)
                    ) { "TUIC v5 UUID and password are required" }
                    putIfNotBlank("uuid", credentials.first)
                    putIfNotBlank("password", credentials.second)
                    putIfNotBlank(
                        "congestion_control",
                        query.param("congestion_control", "congestion-controller", "congestion_controller", "congestion-control"),
                    )
                    putIfNotBlank("udp_relay_mode", query.param("udp_relay_mode", "udp-relay-mode"))
                    putIfTrue(
                        "zero_rtt_handshake",
                        query.bool("zero_rtt_handshake", "zero-rtt-handshake", "allow_insecure_0rtt", "reduce-rtt", "reduce_rtt"),
                    )
                }
                "hysteria2" -> {
                    putIfNotBlank("password", authentication)
                    putHysteria2LinkOptions(query)
                    query.param("mportHopInt", "hop-interval").takeIf(String::isNotBlank)?.let { interval ->
                        val bounds = interval.split('-', limit = 2).map(::hysteria2HopSeconds)
                        require(bounds.first() <= bounds.last()) { "Invalid hop interval range" }
                        put("hop_interval", "${bounds.first()}s")
                        if (bounds.size == 2) put("hop_interval_max", "${bounds.last()}s")
                    }
                }
                "anytls" -> {
                    putIfNotBlank("password", authentication)
                    putIfNotBlank(
                        "client_metadata",
                        query.param("client-metadata", "client_metadata"),
                    )
                }
                "snell" -> {
                    putIfNotBlank("psk", authentication)
                    put("version", query.intOrZero("version"))
                    putIfNotBlank("obfs_mode", query.param("obfs", "obfs_mode"))
                    putIfNotBlank("obfs_host", query.param("obfs-host", "obfs_host"))
                }
                "ssh" -> {
                    putIfNotBlank("user", credentials.first)
                    putIfNotBlank("password", credentials.second)
                    putIfNotBlank("private_key_path", query.param("private_key_path", "private-key-path"))
                    putIfNotBlank("private_key_passphrase", query.param("private_key_passphrase"))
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
            } else if (type in setOf("vmess", "trojan")) {
                buildUrlTransport(query)?.withVlessLinkHeaders(query)?.let { put("transport", it) }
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
        require(query.param("mport", "ports", "mportHopInt", "hop-interval").isBlank()) {
            "Hysteria2 Realm does not use port hopping"
        }
        val rendezvousScheme = if (uri.scheme.endsWith("+realm+http", true)) "http" else "https"
        val serverUrl = URI(rendezvousScheme, null, uri.host, uri.port, null, null, null).toASCIIString()
        return buildJsonObject {
            put("type", "hysteria2")
            put("tag", decodeComponent(uri.rawFragment).ifBlank { "hysteria2-${index + 1}" })
            putIfNotBlank("password", query.param("auth"))
            put("realm", buildJsonObject {
                put("server_url", serverUrl)
                put("realm_id", realmId)
                putIfNotBlank("token", decodeComponent(uri.rawUserInfo))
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
        val decoded = encoded.decodePaddedBase64StringOrNull()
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
        require(tlsMode.isBlank() || tlsMode in setOf("none", "tls", "reality")) {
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
            listOf("pqv", "spx")
                .none { field -> source.stringOrEmpty(field).isNotBlank() },
        ) { "Unsupported VMess security option" }
        require(tlsMode != "reality" || source.stringOrEmpty("pbk").isNotBlank()) {
            "VMess Reality public key is required"
        }
        val queryLike = mapOf(
            "security" to listOf(if (source.stringOrEmpty("pbk").isNotBlank()) "reality" else tlsMode),
            "sni" to listOf(source.stringOrEmpty("sni")),
            "type" to listOf(transportType),
            "headers" to listOf((source["headers"] as? JsonObject)?.toString() ?: source.stringOrEmpty("headers")),
            "path" to listOf(source.stringOrEmpty("path")),
            "host" to listOf(source.stringOrEmpty("host")),
            "serviceName" to listOf(
                source.stringOrEmpty("serviceName").ifBlank { source.stringOrEmpty("path") },
            ),
            "fp" to listOf(source.stringOrEmpty("fp")),
            "alpn" to listOf(source.stringOrEmpty("alpn")),
            "insecure" to listOf(source.stringOrEmpty("insecure")),
            "allowInsecure" to listOf(source.stringOrEmpty("allowInsecure")),
            "allow_insecure" to listOf(source.stringOrEmpty("allow_insecure")),
            "skip-cert-verify" to listOf(source.stringOrEmpty("skip-cert-verify")),
            "pcs" to listOf(source.stringOrEmpty("pcs")),
            "vcn" to listOf(source.stringOrEmpty("vcn")),
            "ech" to listOf(source.stringOrEmpty("ech")),
            "pbk" to listOf(source.stringOrEmpty("pbk")),
            "sid" to listOf(source.stringOrEmpty("sid")),
        )
        require(tlsEnabled || !queryLike.insecureTls() && listOf("pcs", "vcn", "ech").all { queryLike.param(it).isBlank() })
        return buildJsonObject {
            put("type", "vmess")
            put("tag", tag)
            put("server", server)
            put("server_port", port)
            putIfNotBlank("uuid", source.stringOrEmpty("id"))
            putIfNotBlank("security", source.stringOrEmpty("scy").ifBlank { "auto" })
            putIfPositive("alter_id", source.intOrZero("aid"))
            if (tlsEnabled) buildUrlTls("vmess", "vmess", queryLike)?.let { put("tls", it) }
            buildUrlTransport(queryLike)?.withVlessLinkHeaders(queryLike)?.let { put("transport", it) }
        }
    }

    private fun parseShadowsocks(link: String, index: Int): JsonObject? {
        val body = link.substringAfter("://")
        val fragment = decodeComponent(body.substringAfter('#', ""))
        val withoutFragment = body.substringBefore('#')
        val beforeQuery = withoutFragment.substringBefore('?')
        val rawQuery = withoutFragment.substringAfter('?', "")
        val decodedFull = if ('@' !in beforeQuery) beforeQuery.decodePaddedBase64StringOrNull() else null
        val authority = decodedFull ?: beforeQuery
        val userInfo = authority.substringBeforeLast('@', "")
        val endpoint = authority.substringAfterLast('@', authority)
        val decodedUserInfo = userInfo.decodePaddedBase64StringOrNull() ?: decodeComponent(userInfo)
        val method = decodedUserInfo.substringBefore(':')
        val password = decodedUserInfo.substringAfter(':', "")
        val endpointUri = URI("ss://$endpoint")
        val host = (endpointUri.host ?: extractBracketAwareHost(endpoint))?.removeSurrounding("[", "]")
        val port = endpointUri.port
        require(!host.isNullOrBlank() && port in 1..65535) { "Invalid Shadowsocks URL" }
        val query = parseQuery(rawQuery)
        val pluginValue = query.param("plugin")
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
            putIfNotBlank("method", method)
            putIfNotBlank("password", password)
            val uot = query.param("uot", "udp-over-tcp", "udp_over_tcp").lowercase()
            require(uot in setOf("", "true", "false", "1", "0"))
            val version = query.param("udp-over-tcp-version", "udp_over_tcp_version")
            if (uot in setOf("true", "1")) {
                require(version in setOf("", "1", "2"))
                put("udp_over_tcp", buildJsonObject {
                    put("enabled", true)
                    version.toIntOrNull()?.let { put("version", it) }
                })
            } else require(version.isBlank())
            if (plugin != null) {
                put("plugin", plugin.first)
                putIfNotBlank("plugin_opts", plugin.second)
            }
        }
    }

    private fun isUrlTlsEnabled(type: String, scheme: String, query: Map<String, List<String>>): Boolean {
        val required = scheme == "https" ||
            type in setOf("naive", "hysteria", "hysteria2", "shadowtls", "tuic", "anytls")
        // Some VMess clients put the cipher in security and use a separate TLS flag.
        val values = query.allValues("security").filter(String::isNotBlank).map { it.lowercase() }.distinct()
        require(values.size <= 1) { "Conflicting security options" }
        val security = values.filterNot { type == "vmess" && it in VmessUrlCiphers }
        val flags = (security + query.allValues("tls")).filter(String::isNotBlank).map { value ->
            when (value.lowercase()) {
                "tls", "reality", "true", "1", "yes", "on" -> true
                "none", "false", "0", "no", "off" -> false
                else -> throw IllegalArgumentException("Invalid TLS option")
            }
        }.distinct()
        require(flags.size <= 1 && !(required && flags.singleOrNull() == false)) { "Conflicting TLS options" }
        return flags.singleOrNull() ?: (required || type == "trojan")
    }

    private fun Map<String, List<String>>.insecureTls(): Boolean =
        bool("allowInsecure", "allow_insecure", "allow-insecure", "insecure", "skip-cert-verify", "skip_cert_verify")

    private fun buildUrlTls(
        type: String,
        scheme: String,
        query: Map<String, List<String>>,
    ): JsonObject? {
        if (!isUrlTlsEnabled(type, scheme, query)) return null
        val serverName = query.param("sni", "peer", "serverName", "servername")
        val insecure = query.insecureTls()
        val fingerprint = query.param("fp", "fingerprint")
        val realityPublicKey = query.param("pbk", "public-key", "public_key")
        val realityShortId = query.param("sid", "short-id", "short_id")
        return buildJsonObject {
            put("enabled", true)
            putIfNotBlank("server_name", serverName)
            if (type == "tuic") putIfTrue("disable_sni", query.bool("disable_sni", "disable-sni"))
            val names = query.values("vcn")
            val pins = query.values("pcs")
            require(names.size <= 1 && pins.size <= 1)
            require(realityPublicKey.isBlank() || names.isEmpty() && pins.isEmpty() && query.values("ech").isEmpty())
            require(type == "vless" || ',' !in query.param("vcn"))
            putIfNotBlank("certificate_server_name", query.param("vcn"))
            if (pins.isNotEmpty()) {
                require(!insecure)
                val hashes = pins.single().split(',').map(::normalizeCertificateFingerprint)
                if (hashes.size > 1) {
                    require(type == "vless")
                    put("pinned_peer_cert_sha256", hashes.joinToString(","))
                } else {
                    require(type in setOf("vless", "vmess", "trojan", "http", "anytls"))
                    put("certificate_pin_sha256", hashes.single())
                }
            }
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
            require(type !in setOf("tuic", "hysteria") || fingerprint.isBlank())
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
                    putIfNotBlank("short_id", realityShortId)
                })
            }
            query.values("ech").takeIf(List<String>::isNotEmpty)?.let { configs ->
                put("ech", buildJsonObject {
                    put("enabled", true)
                    val dns = configs.singleOrNull()?.takeIf { type == "vless" && "://" in it }
                    put("config", JsonArray(listOf(JsonPrimitive(dns ?: echPem(configs)))))
                })
            }
        }
    }

    private fun buildNaiveUrlTls(query: Map<String, List<String>>): JsonObject =
        buildJsonObject {
            put("enabled", true)
            putIfNotBlank(
                "server_name",
                query.param("sni", "peer", "serverName", "servername"),
            )
            query.allValues("ech")
                .filter(String::isNotBlank)
                .takeIf(List<String>::isNotEmpty)
                ?.let { configs ->
                put("ech", buildJsonObject {
                    put("enabled", true)
                    put("config", JsonArray(listOf(JsonPrimitive(echPem(configs)))))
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
        val encodedHeaders = query.param("extra-headers", "extra_headers")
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
        val type = canonicalV2RayTransport(query.param("type", "network")) ?: return null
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
                    putIfNotBlank("path", query.param("path"))
                    putIfNotBlank("method", query.param("method"))
                }
                "ws" -> {
                    val (path, pathEarlyData) = extractWebSocketPathEarlyData(query.param("path"))
                    putIfNotBlank("path", path)
                    query.param("host").takeIf(String::isNotBlank)?.let { host ->
                        put("headers", buildJsonObject { put("Host", host) })
                    }
                    val explicitEarlyData = query.param("ed", "max-early-data")
                    putIfPositive(
                        "max_early_data",
                        if (explicitEarlyData.isNotBlank()) query.intOrZero("ed", "max-early-data") else pathEarlyData,
                    )
                    putIfNotBlank(
                        "early_data_header_name",
                        query.param("eh", "early-data-header-name").ifBlank {
                            if (pathEarlyData > 0) "Sec-WebSocket-Protocol" else ""
                        },
                    )
                }
                "grpc" -> {
                    putIfNotBlank(
                        "service_name",
                        query.param("serviceName", "service_name", "service-name"),
                    )
                }
                "httpupgrade" -> {
                    putIfNotBlank("host", query.param("host"))
                    putIfNotBlank("path", query.param("path"))
                }
                "quic" -> Unit
            }
        }
    }
}

private data class IndexedProxyLink(
    val sourceIndex: Int,
    val value: String,
)

private val RejectedOutboundUrlSchemes =
    setOf("tor", "wg", "wireguard", "awg", "warp")
