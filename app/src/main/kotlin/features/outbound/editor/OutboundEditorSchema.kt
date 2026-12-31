// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.editor

import androidx.annotation.StringRes
import app.SingBoxRouteNetworkTypes
import engine.singbox.TlsFingerprints
import features.outbound.model.XhttpModes

internal enum class OutboundFieldKind {
    TEXT,
    INTEGER,
    BOOLEAN,
    SELECT,
    MULTI_SELECT,
    REFERENCE,
    TEXT_LIST,
    KEY_VALUE,
    MULTILINE,
}

internal enum class OutboundEditorSection {
    SERVER,
    PROTOCOL,
    HTTP_VERSION_OPTIONS,
    TLS,
    TRANSPORT,
    MULTIPLEX,
    QUIC,
    DIAL,
}

internal data class OutboundFieldCondition(
    val path: String,
    val values: Set<String> = setOf("true"),
)

internal data class OutboundFieldSpec(
    val path: String,
    @param:StringRes val labelRes: Int,
    val kind: OutboundFieldKind = OutboundFieldKind.TEXT,
    val required: Boolean = false,
    val options: List<String> = emptyList(),
    val conditions: List<OutboundFieldCondition> = emptyList(),
)

internal data class OutboundSectionSpec(
    val section: OutboundEditorSection,
    val fields: List<OutboundFieldSpec>,
)

internal data class OutboundEditorSchema(
    val title: String,
    val sections: List<OutboundSectionSpec>,
) {
    val fields: List<OutboundFieldSpec>
        get() = sections.flatMap(OutboundSectionSpec::fields)
}

internal data class OutboundEditorDescriptor(
    val type: String,
    val title: String,
)

internal object OutboundEditorRegistry {
    val descriptors: List<OutboundEditorDescriptor> = listOf(
        OutboundEditorDescriptor("socks", "SOCKS"),
        OutboundEditorDescriptor("http", "HTTP"),
        OutboundEditorDescriptor("naive", "NaiveProxy"),
        OutboundEditorDescriptor("shadowsocks", "Shadowsocks"),
        OutboundEditorDescriptor("vmess", "VMess"),
        OutboundEditorDescriptor("trojan", "Trojan"),
        OutboundEditorDescriptor("hysteria", "Hysteria"),
        OutboundEditorDescriptor("vless", "VLESS"),
        OutboundEditorDescriptor("shadowtls", "ShadowTLS"),
        OutboundEditorDescriptor("tuic", "TUIC"),
        OutboundEditorDescriptor("hysteria2", "Hysteria 2"),
        OutboundEditorDescriptor("anytls", "AnyTLS"),
        OutboundEditorDescriptor("snell", "Snell"),
        OutboundEditorDescriptor("ssh", "SSH"),
        OutboundEditorDescriptor("mieru", "Mieru"),
        OutboundEditorDescriptor("shadowquic", "ShadowQUIC"),
        OutboundEditorDescriptor("juicity", "Juicity"),
        OutboundEditorDescriptor("sudoku", "Sudoku"),
    )
    private val schemaCache = mutableMapOf<String, OutboundEditorSchema>()

    fun descriptor(type: String): OutboundEditorDescriptor =
        descriptors.firstOrNull { it.type == type }
            ?: throw IllegalArgumentException("Unsupported outbound type: $type")

    @Synchronized
    fun schema(type: String): OutboundEditorSchema =
        schemaCache.getOrPut(type) { createSchema(type) }

    private fun createSchema(type: String): OutboundEditorSchema = when (type) {
        "socks" -> schema(type, descriptor(type).title, socksOutboundFields())
        "http" -> schema(type, descriptor(type).title, httpOutboundFields(), tls = true)
        "naive" -> schema(
            type,
            descriptor(type).title,
            naiveOutboundFields(),
            tls = true,
            tlsFieldSpecs = naiveTlsFields(),
        )
        "shadowsocks" -> schema(
            type,
            descriptor(type).title,
            shadowsocksOutboundFields(),
            multiplex = true,
        )
        "vmess" -> schema(
            type,
            descriptor(type).title,
            vmessOutboundFields(),
            tls = true,
            transport = true,
            multiplex = true,
        )
        "trojan" -> schema(
            type,
            descriptor(type).title,
            trojanOutboundFields(),
            tls = true,
            transport = true,
            multiplex = true,
        )
        "hysteria" -> schema(
            type,
            descriptor(type).title,
            hysteriaOutboundFields(),
            tls = true,
            quic = true,
        )
        "vless" -> schema(
            type,
            descriptor(type).title,
            vlessOutboundFields(),
            tls = true,
            transport = true,
            multiplex = true,
            tlsFieldSpecs = tlsFields() + vlessXrayTlsFields(),
            transportFieldSpecs = vlessTransportFields(),
        )
        "shadowtls" -> schema(type, descriptor(type).title, shadowTlsOutboundFields(), tls = true)
        "tuic" -> schema(
            type,
            descriptor(type).title,
            tuicOutboundFields(),
            tls = true,
            quic = true,
        )
        "hysteria2" -> schema(
            type,
            descriptor(type).title,
            hysteria2OutboundFields(),
            tls = true,
            quic = true,
            additionalQuicFields = hysteria2QuicFields(),
        )
        "anytls" -> schema(type, descriptor(type).title, anyTlsOutboundFields(), tls = true)
        "snell" -> schema(type, descriptor(type).title, snellOutboundFields())
        "mieru" -> schema(type, descriptor(type).title, mieruOutboundFields())
        "shadowquic" -> schema(type, descriptor(type).title, shadowQuicOutboundFields())
        "juicity" -> schema(type, descriptor(type).title, juicityOutboundFields())
        "sudoku" -> schema(type, descriptor(type).title, sudokuOutboundFields())
        "ssh" -> schema(type, descriptor(type).title, sshOutboundFields())
        else -> throw IllegalArgumentException("Unsupported outbound type: $type")
    }

    private fun schema(
        type: String,
        title: String,
        protocolFields: List<OutboundFieldSpec>,
        tls: Boolean = false,
        transport: Boolean = false,
        multiplex: Boolean = false,
        quic: Boolean = false,
        tlsFieldSpecs: List<OutboundFieldSpec>? = null,
        transportFieldSpecs: List<OutboundFieldSpec>? = null,
        additionalQuicFields: List<OutboundFieldSpec> = emptyList(),
    ): OutboundEditorSchema = OutboundEditorSchema(
        title = title,
        sections = buildList {
            add(OutboundSectionSpec(OutboundEditorSection.SERVER, serverFields()))
            add(OutboundSectionSpec(OutboundEditorSection.PROTOCOL, protocolFields))
            if (type == "http") {
                add(OutboundSectionSpec(OutboundEditorSection.HTTP_VERSION_OPTIONS, httpVersionFields()))
            }
            if (tls) {
                add(
                    OutboundSectionSpec(
                        OutboundEditorSection.TLS,
                        tlsFieldSpecs ?: tlsFields(),
                    ),
                )
            }
            if (transport) {
                add(OutboundSectionSpec(OutboundEditorSection.TRANSPORT, transportFieldSpecs ?: transportFields()))
            }
            if (multiplex) add(OutboundSectionSpec(OutboundEditorSection.MULTIPLEX, multiplexFields()))
            if (quic) {
                add(
                    OutboundSectionSpec(
                        OutboundEditorSection.QUIC,
                        quicFields() + additionalQuicFields,
                    ),
                )
            }
            add(OutboundSectionSpec(OutboundEditorSection.DIAL, dialFields()))
        },
    )

    private fun serverFields() = listOf(
        outboundField("server", "Server", required = true),
        outboundField("server_port", "Server port", OutboundFieldKind.INTEGER, required = true),
    )

    private fun tlsFields() = listOf(
        outboundField("tls.enabled", "TLS", OutboundFieldKind.BOOLEAN),
        outboundField("tls.disable_sni", "Disable SNI", OutboundFieldKind.BOOLEAN, conditions = on("tls.enabled")),
        outboundField("tls.server_name", "Server name", conditions = on("tls.enabled")),
        outboundField("tls.insecure", "Allow insecure", OutboundFieldKind.BOOLEAN, conditions = on("tls.enabled")),
        outboundField("tls.alpn", "ALPN", OutboundFieldKind.TEXT_LIST, conditions = on("tls.enabled")),
        outboundSelect(
            "tls.min_version",
            "Minimum TLS version",
            TlsVersions,
            conditions = on("tls.enabled"),
        ),
        outboundSelect(
            "tls.max_version",
            "Maximum TLS version",
            TlsVersions,
            conditions = on("tls.enabled"),
        ),
        outboundField(
            "tls.cipher_suites",
            "Cipher suites",
            OutboundFieldKind.MULTI_SELECT,
            options = SingBoxTlsCipherSuites,
            conditions = on("tls.enabled"),
        ),
        outboundField(
            "tls.curve_preferences",
            "Curve preferences",
            OutboundFieldKind.MULTI_SELECT,
            options = SingBoxTlsCurvePreferences,
            conditions = on("tls.enabled"),
        ),
        outboundField("tls.certificate_path", "CA certificate path", conditions = on("tls.enabled")),
        outboundField(
            "tls.certificate",
            "CA certificate",
            OutboundFieldKind.MULTILINE,
            conditions = on("tls.enabled"),
        ),
        outboundField(
            "tls.certificate_public_key_sha256",
            "Certificate public key SHA-256",
            OutboundFieldKind.TEXT_LIST,
            conditions = on("tls.enabled"),
        ),
        outboundField("tls.client_certificate_path", "Client certificate path", conditions = on("tls.enabled")),
        outboundField("tls.client_key_path", "Client key path", conditions = on("tls.enabled")),
        outboundField(
            "tls.client_certificate",
            "Client certificate",
            OutboundFieldKind.MULTILINE,
            conditions = on("tls.enabled"),
        ),
        outboundField(
            "tls.client_key",
            "Client key",
            OutboundFieldKind.MULTILINE,
            conditions = on("tls.enabled"),
        ),
        outboundSelect(
            "tls.fragment",
            "TLS fragmentation",
            listOf("", "segment", "disorder", "record"),
            conditions = on("tls.enabled"),
        ),
        outboundField(
            "tls.fragment_fallback_delay",
            "TLS fragment fallback delay",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.fragment", setOf("segment")),
            ),
        ),
        outboundField("tls.handshake_timeout", "TLS handshake timeout", conditions = on("tls.enabled")),
        outboundField("tls.ech.enabled", "ECH", OutboundFieldKind.BOOLEAN, conditions = on("tls.enabled")),
        outboundField(
            "tls.ech.config",
            "ECH config",
            OutboundFieldKind.TEXT_LIST,
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.ech.enabled"),
            ),
        ),
        outboundField(
            "tls.ech.config_path",
            "ECH config path",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.ech.enabled"),
            ),
        ),
        outboundField(
            "tls.ech.query_server_name",
            "ECH query server name",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.ech.enabled"),
            ),
        ),
        outboundField("tls.utls.enabled", "uTLS", OutboundFieldKind.BOOLEAN, conditions = on("tls.enabled")),
        outboundSelect(
            "tls.utls.fingerprint",
            "uTLS fingerprint",
            listOf("") + TlsFingerprints,
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.utls.enabled"),
            ),
        ),
        outboundField("tls.reality.enabled", "Reality", OutboundFieldKind.BOOLEAN, conditions = on("tls.enabled")),
        outboundField(
            "tls.reality.public_key",
            "Reality public key",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.reality.enabled"),
            ),
        ),
        outboundField(
            "tls.reality.short_id",
            "Reality short ID",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.reality.enabled"),
            ),
        ),
    )

    /** vless only: the shared transports plus the ones the VLESS (Xray) plugin adds. */
    private fun vlessTransportFields(): List<OutboundFieldSpec> {
        fun onType(vararg types: String) = listOf(OutboundFieldCondition("transport.type", types.toSet()))
        val shared = transportFields(xray = true)
        val hostIndex = shared.indexOfFirst { it.path == "transport.host" }
        val grpcIndex = shared.indexOfFirst { it.path == "transport.service_name" }
        return shared.take(hostIndex) +
            listOf(
                outboundSelect(
                    "transport.header_type",
                    "Header type",
                    listOf("", "none", "http"),
                    conditions = onType("raw"),
                ),
                outboundSelect(
                    "transport.mode",
                    "XHTTP mode",
                    XhttpModes,
                    conditions = onType("xhttp"),
                ),
            ) +
            shared.subList(hostIndex, grpcIndex) +
            listOf(
                outboundField("transport.multi_mode", "gRPC multi mode", OutboundFieldKind.BOOLEAN, conditions = onType("grpc")),
                shared[grpcIndex],
                outboundField("transport.authority", "gRPC authority", conditions = onType("grpc")),
            ) +
            shared.drop(grpcIndex + 1) +
            listOf(
                outboundField(
                    "transport.extra",
                    "XHTTP extra (JSON)",
                    OutboundFieldKind.MULTILINE,
                    conditions = onType("xhttp"),
                ),
                outboundSelect(
                    "transport.service",
                    "Storage service",
                    listOf("", "google-drive", "s3", "db", "template", "local"),
                    conditions = onType("xdrive"),
                ),
                outboundField("transport.endpoint", "Storage endpoint", conditions = onType("xdrive")),
                outboundField(
                    "transport.secrets",
                    "Storage secrets",
                    OutboundFieldKind.TEXT_LIST,
                    conditions = onType("xdrive"),
                ),
                outboundField(
                    "transport.extra",
                    "XDRIVE extra (JSON)",
                    OutboundFieldKind.MULTILINE,
                    conditions = onType("xdrive"),
                ),
                outboundField("transport.mtu", "MTU", OutboundFieldKind.INTEGER, conditions = onType("mkcp")),
                outboundField("transport.tti", "TTI", OutboundFieldKind.INTEGER, conditions = onType("mkcp")),
            )
    }

    /** vless only: TLS and REALITY options the VLESS (Xray) plugin adds. */
    private fun vlessXrayTlsFields() = listOf(
        outboundField(
            "tls.pinned_peer_cert_sha256",
            "Pinned peer certificate SHA-256",
            conditions = on("tls.enabled"),
        ),
        outboundField(
            "tls.reality.spider_x",
            "Reality spider X",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.reality.enabled"),
            ),
        ),
        outboundField(
            "tls.reality.mldsa65_verify",
            "Reality ML-DSA-65 verify",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.reality.enabled"),
            ),
        ),
    )

    private fun transportFields(xray: Boolean = false) = listOf(
        outboundSelect(
            "transport.type",
            "Transport",
            listOf("", "http", "ws", "quic", "grpc", "httpupgrade") +
                if (xray) listOf("xhttp", "mkcp", "raw", "xdrive") else emptyList(),
        ),
        outboundField(
            "transport.host",
            "Host",
            conditions = listOf(
                OutboundFieldCondition(
                    "transport.type",
                    setOf("http", "httpupgrade") + if (xray) setOf("xhttp", "raw") else emptySet(),
                ),
            ),
        ),
        outboundField(
            "transport.path",
            "Path",
            conditions = listOf(
                OutboundFieldCondition(
                    "transport.type",
                    setOf("http", "ws", "httpupgrade") + if (xray) setOf("xhttp", "raw") else emptySet(),
                ),
            ),
        ),
        outboundField(
            "transport.method",
            "HTTP method",
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("http"))),
        ),
        outboundField(
            "transport.headers",
            "Headers",
            OutboundFieldKind.KEY_VALUE,
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("http", "ws", "httpupgrade"))),
        ),
        outboundField(
            "transport.max_early_data",
            "Maximum early data",
            OutboundFieldKind.INTEGER,
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("ws", "httpupgrade"))),
        ),
        outboundField(
            "transport.early_data_header_name",
            "Early data header",
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("ws", "httpupgrade"))),
        ),
        outboundField(
            "transport.service_name",
            "gRPC service name",
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("grpc"))),
        ),
        outboundField(
            "transport.idle_timeout",
            "Idle timeout",
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("http", "grpc"))),
        ),
        outboundField(
            "transport.ping_timeout",
            "Ping timeout",
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("http", "grpc"))),
        ),
        outboundField(
            "transport.permit_without_stream",
            "Permit without stream",
            OutboundFieldKind.BOOLEAN,
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("grpc"))),
        ),
    )

    private fun multiplexFields() = listOf(
        outboundField("multiplex.enabled", "Multiplex", OutboundFieldKind.BOOLEAN),
        outboundSelect(
            "multiplex.protocol",
            "Multiplex protocol",
            listOf("", "smux", "yamux", "h2mux"),
            conditions = on("multiplex.enabled"),
        ),
        outboundField(
            "multiplex.max_connections",
            "Maximum connections",
            OutboundFieldKind.INTEGER,
            conditions = on("multiplex.enabled"),
        ),
        outboundField(
            "multiplex.min_streams",
            "Minimum streams",
            OutboundFieldKind.INTEGER,
            conditions = on("multiplex.enabled"),
        ),
        outboundField(
            "multiplex.max_streams",
            "Maximum streams",
            OutboundFieldKind.INTEGER,
            conditions = on("multiplex.enabled"),
        ),
        outboundField("multiplex.padding", "Padding", OutboundFieldKind.BOOLEAN, conditions = on("multiplex.enabled")),
        outboundField(
            "multiplex.brutal.enabled",
            "Brutal",
            OutboundFieldKind.BOOLEAN,
            conditions = on("multiplex.enabled"),
        ),
        outboundField(
            "multiplex.brutal.up_mbps",
            "Brutal upload (Mbps)",
            OutboundFieldKind.INTEGER,
            conditions = listOf(
                OutboundFieldCondition("multiplex.enabled"),
                OutboundFieldCondition("multiplex.brutal.enabled"),
            ),
        ),
        outboundField(
            "multiplex.brutal.down_mbps",
            "Brutal download (Mbps)",
            OutboundFieldKind.INTEGER,
            conditions = listOf(
                OutboundFieldCondition("multiplex.enabled"),
                OutboundFieldCondition("multiplex.brutal.enabled"),
            ),
        ),
    )

    private fun httpVersionFields() =
        http2AndQuicFields("Keep-alive period").plus(
            outboundField("connection_rotation_interval", "Connection rotation interval"),
        ).map { field ->
            field.copy(conditions = listOf(OutboundFieldCondition("version", setOf("2", "3"))))
        } + quicOnlyFields().map { field ->
            field.copy(conditions = listOf(OutboundFieldCondition("version", setOf("3"))))
        }

    private fun quicFields() = http2AndQuicFields("QUIC keep-alive period") + quicOnlyFields()

    private fun http2AndQuicFields(keepAliveLabel: String) = listOf(
        outboundField("idle_timeout", "Idle timeout"),
        outboundField("keep_alive_period", keepAliveLabel),
        outboundField("stream_receive_window", "Stream receive window"),
        outboundField("connection_receive_window", "Connection receive window"),
        outboundField("max_concurrent_streams", "Maximum concurrent streams", OutboundFieldKind.INTEGER),
    )

    private fun quicOnlyFields() = listOf(
        outboundField("initial_packet_size", "Initial packet size", OutboundFieldKind.INTEGER),
        outboundField(
            "disable_path_mtu_discovery",
            "Disable path MTU discovery",
            OutboundFieldKind.BOOLEAN,
        ),
    )

    private fun dialFields() = listOf(
        outboundField("detour", "Detour outbound", OutboundFieldKind.REFERENCE),
        outboundField("bind_interface", "Bind interface"),
        outboundField("inet4_bind_address", "IPv4 bind address"),
        outboundField("inet6_bind_address", "IPv6 bind address"),
        outboundField("bind_address_no_port", "Bind address without port", OutboundFieldKind.BOOLEAN),
        outboundField("routing_mark", "Routing mark", OutboundFieldKind.INTEGER),
        outboundField("reuse_addr", "Reuse address", OutboundFieldKind.BOOLEAN),
        outboundField("connect_timeout", "Connect timeout"),
        outboundField("tcp_fast_open", "TCP Fast Open", OutboundFieldKind.BOOLEAN),
        outboundField("tcp_multi_path", "TCP MultiPath", OutboundFieldKind.BOOLEAN),
        outboundField("disable_tcp_keep_alive", "Disable TCP keep-alive", OutboundFieldKind.BOOLEAN),
        outboundField("tcp_keep_alive", "TCP keep-alive"),
        outboundField("tcp_keep_alive_interval", "TCP keep-alive interval"),
        outboundField("udp_fragment", "UDP fragmentation", OutboundFieldKind.BOOLEAN),
        outboundField("domain_resolver", "Domain resolver", OutboundFieldKind.REFERENCE),
        outboundSelect(
            "network_strategy",
            "Network strategy",
            listOf("", "default", "hybrid", "fallback"),
        ),
        outboundField(
            "network_type",
            "Network types",
            OutboundFieldKind.MULTI_SELECT,
            options = SingBoxRouteNetworkTypes,
        ),
        outboundField(
            "fallback_network_type",
            "Fallback network types",
            OutboundFieldKind.MULTI_SELECT,
            options = SingBoxRouteNetworkTypes,
        ),
        outboundField("fallback_delay", "Fallback delay"),
    )

    private fun on(path: String) = listOf(OutboundFieldCondition(path))
}

internal fun outboundField(
    path: String,
    label: String,
    kind: OutboundFieldKind = OutboundFieldKind.TEXT,
    required: Boolean = false,
    options: List<String> = emptyList(),
    conditions: List<OutboundFieldCondition> = emptyList(),
) = OutboundFieldSpec(
    path = path,
    labelRes = outboundFieldLabelResource(label),
    kind = kind,
    required = required,
    options = options,
    conditions = conditions,
)

internal fun outboundSelect(
    path: String,
    label: String,
    options: List<String>,
    required: Boolean = false,
    conditions: List<OutboundFieldCondition> = emptyList(),
) = outboundField(
    path = path,
    label = label,
    kind = OutboundFieldKind.SELECT,
    required = required,
    options = options,
    conditions = conditions,
)

internal fun outboundNetworkField() = outboundSelect("network", "Network", listOf("", "tcp", "udp"))

private val TlsVersions = listOf("", "1.0", "1.1", "1.2", "1.3")

private val SingBoxTlsCurvePreferences = listOf(
    "P256",
    "P384",
    "P521",
    "X25519",
    "X25519MLKEM768",
)

private val SingBoxTlsCipherSuites = listOf(
    "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA",
    "TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA",
    "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA",
    "TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA",
    "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256",
    "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384",
    "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
    "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384",
    "TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256",
    "TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256",
)

internal val MandatoryTlsOutboundTypes = setOf(
    "naive",
    "hysteria",
    "shadowtls",
    "tuic",
    "hysteria2",
    "anytls",
)
