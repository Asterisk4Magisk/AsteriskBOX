// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.editor

import androidx.annotation.StringRes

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
    val type: String,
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
        type = type,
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
        field("server", "Server", required = true),
        field("server_port", "Server port", OutboundFieldKind.INTEGER, required = true),
    )

    private fun tlsFields() = listOf(
        field("tls.enabled", "TLS", OutboundFieldKind.BOOLEAN),
        field("tls.disable_sni", "Disable SNI", OutboundFieldKind.BOOLEAN, conditions = on("tls.enabled")),
        field("tls.server_name", "Server name", conditions = on("tls.enabled")),
        field("tls.insecure", "Allow insecure", OutboundFieldKind.BOOLEAN, conditions = on("tls.enabled")),
        field("tls.alpn", "ALPN", OutboundFieldKind.TEXT_LIST, conditions = on("tls.enabled")),
        select(
            "tls.min_version",
            "Minimum TLS version",
            listOf("", "1.0", "1.1", "1.2", "1.3"),
            conditions = on("tls.enabled"),
        ),
        select(
            "tls.max_version",
            "Maximum TLS version",
            listOf("", "1.0", "1.1", "1.2", "1.3"),
            conditions = on("tls.enabled"),
        ),
        field(
            "tls.cipher_suites",
            "Cipher suites",
            OutboundFieldKind.MULTI_SELECT,
            options = SingBoxTlsCipherSuites,
            conditions = on("tls.enabled"),
        ),
        field(
            "tls.curve_preferences",
            "Curve preferences",
            OutboundFieldKind.MULTI_SELECT,
            options = SingBoxTlsCurvePreferences,
            conditions = on("tls.enabled"),
        ),
        field("tls.certificate_path", "CA certificate path", conditions = on("tls.enabled")),
        field(
            "tls.certificate",
            "CA certificate",
            OutboundFieldKind.MULTILINE,
            conditions = on("tls.enabled"),
        ),
        field(
            "tls.certificate_public_key_sha256",
            "Certificate public key SHA-256",
            OutboundFieldKind.TEXT_LIST,
            conditions = on("tls.enabled"),
        ),
        field("tls.client_certificate_path", "Client certificate path", conditions = on("tls.enabled")),
        field("tls.client_key_path", "Client key path", conditions = on("tls.enabled")),
        field(
            "tls.client_certificate",
            "Client certificate",
            OutboundFieldKind.MULTILINE,
            conditions = on("tls.enabled"),
        ),
        field(
            "tls.client_key",
            "Client key",
            OutboundFieldKind.MULTILINE,
            conditions = on("tls.enabled"),
        ),
        field(
            "tls.fragment",
            "Fragment TLS handshake",
            OutboundFieldKind.BOOLEAN,
            conditions = on("tls.enabled"),
        ),
        field(
            "tls.fragment_fallback_delay",
            "TLS fragment fallback delay",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.fragment"),
            ),
        ),
        field(
            "tls.record_fragment",
            "TLS record fragmentation",
            OutboundFieldKind.BOOLEAN,
            conditions = on("tls.enabled"),
        ),
        field("tls.handshake_timeout", "TLS handshake timeout", conditions = on("tls.enabled")),
        field("tls.ech.enabled", "ECH", OutboundFieldKind.BOOLEAN, conditions = on("tls.enabled")),
        field(
            "tls.ech.config",
            "ECH config",
            OutboundFieldKind.TEXT_LIST,
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.ech.enabled"),
            ),
        ),
        field(
            "tls.ech.config_path",
            "ECH config path",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.ech.enabled"),
            ),
        ),
        field(
            "tls.ech.query_server_name",
            "ECH query server name",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.ech.enabled"),
            ),
        ),
        field("tls.utls.enabled", "uTLS", OutboundFieldKind.BOOLEAN, conditions = on("tls.enabled")),
        select(
            "tls.utls.fingerprint",
            "uTLS fingerprint",
            listOf("", "chrome", "firefox", "edge", "safari", "360", "qq", "ios", "android", "random", "randomized"),
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.utls.enabled"),
            ),
        ),
        field("tls.reality.enabled", "Reality", OutboundFieldKind.BOOLEAN, conditions = on("tls.enabled")),
        field(
            "tls.reality.public_key",
            "Reality public key",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.reality.enabled"),
            ),
        ),
        field(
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
        val grpcIndex = shared.indexOfFirst { it.path == "transport.service_name" } + 1
        return shared.take(grpcIndex) +
            listOf(
                field("transport.authority", "gRPC authority", conditions = onType("grpc")),
                field("transport.multi_mode", "gRPC multi mode", OutboundFieldKind.BOOLEAN, conditions = onType("grpc")),
            ) +
            shared.drop(grpcIndex) +
            listOf(
                select(
                    "transport.mode",
                    "XHTTP mode",
                    listOf("", "auto", "packet-up", "stream-up", "stream-one"),
                    conditions = onType("xhttp"),
                ),
                field(
                    "transport.extra",
                    "XHTTP extra (JSON)",
                    OutboundFieldKind.MULTILINE,
                    conditions = onType("xhttp"),
                ),
                select(
                    "transport.service",
                    "Storage service",
                    listOf("", "google-drive", "s3", "template", "local"),
                    conditions = onType("xdrive"),
                ),
                field("transport.remote_folder", "Remote folder", conditions = onType("xdrive")),
                field(
                    "transport.secrets",
                    "Storage secrets",
                    OutboundFieldKind.TEXT_LIST,
                    conditions = onType("xdrive"),
                ),
                field(
                    "transport.extra",
                    "XDRIVE extra (JSON)",
                    OutboundFieldKind.MULTILINE,
                    conditions = onType("xdrive"),
                ),
                select(
                    "transport.header_type",
                    "Header type",
                    listOf("", "none", "http", "srtp", "utp", "wechat", "dtls", "wireguard", "dns"),
                    conditions = onType("raw", "mkcp"),
                ),
                field("transport.mtu", "MTU", OutboundFieldKind.INTEGER, conditions = onType("mkcp")),
                field("transport.tti", "TTI", OutboundFieldKind.INTEGER, conditions = onType("mkcp")),
                field("transport.seed", "mKCP seed", conditions = onType("mkcp")),
            )
    }

    /** vless only: TLS and REALITY options the VLESS (Xray) plugin adds. */
    private fun vlessXrayTlsFields() = listOf(
        field(
            "tls.pinned_peer_cert_sha256",
            "Pinned peer certificate SHA-256",
            conditions = on("tls.enabled"),
        ),
        field(
            "tls.reality.spider_x",
            "Reality spider X",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.reality.enabled"),
            ),
        ),
        field(
            "tls.reality.mldsa65_verify",
            "Reality ML-DSA-65 verify",
            conditions = listOf(
                OutboundFieldCondition("tls.enabled"),
                OutboundFieldCondition("tls.reality.enabled"),
            ),
        ),
    )

    private fun transportFields(xray: Boolean = false) = listOf(
        select(
            "transport.type",
            "Transport",
            listOf("", "http", "ws", "quic", "grpc", "httpupgrade") +
                if (xray) listOf("xhttp", "mkcp", "raw", "xdrive") else emptyList(),
        ),
        field(
            "transport.host",
            "Host",
            conditions = listOf(
                OutboundFieldCondition(
                    "transport.type",
                    setOf("http", "httpupgrade") + if (xray) setOf("xhttp", "mkcp", "raw") else emptySet(),
                ),
            ),
        ),
        field(
            "transport.path",
            "Path",
            conditions = listOf(
                OutboundFieldCondition(
                    "transport.type",
                    setOf("http", "ws", "httpupgrade") + if (xray) setOf("xhttp", "raw") else emptySet(),
                ),
            ),
        ),
        field(
            "transport.method",
            "HTTP method",
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("http"))),
        ),
        field(
            "transport.headers",
            "Headers",
            OutboundFieldKind.KEY_VALUE,
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("http", "ws", "httpupgrade"))),
        ),
        field(
            "transport.max_early_data",
            "Maximum early data",
            OutboundFieldKind.INTEGER,
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("ws", "httpupgrade"))),
        ),
        field(
            "transport.early_data_header_name",
            "Early data header",
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("ws", "httpupgrade"))),
        ),
        field(
            "transport.service_name",
            "gRPC service name",
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("grpc"))),
        ),
        field(
            "transport.idle_timeout",
            "Idle timeout",
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("http", "grpc"))),
        ),
        field(
            "transport.ping_timeout",
            "Ping timeout",
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("http", "grpc"))),
        ),
        field(
            "transport.permit_without_stream",
            "Permit without stream",
            OutboundFieldKind.BOOLEAN,
            conditions = listOf(OutboundFieldCondition("transport.type", setOf("grpc"))),
        ),
    )

    private fun multiplexFields() = listOf(
        field("multiplex.enabled", "Multiplex", OutboundFieldKind.BOOLEAN),
        select(
            "multiplex.protocol",
            "Multiplex protocol",
            listOf("", "smux", "yamux", "h2mux"),
            conditions = on("multiplex.enabled"),
        ),
        field(
            "multiplex.max_connections",
            "Maximum connections",
            OutboundFieldKind.INTEGER,
            conditions = on("multiplex.enabled"),
        ),
        field(
            "multiplex.min_streams",
            "Minimum streams",
            OutboundFieldKind.INTEGER,
            conditions = on("multiplex.enabled"),
        ),
        field(
            "multiplex.max_streams",
            "Maximum streams",
            OutboundFieldKind.INTEGER,
            conditions = on("multiplex.enabled"),
        ),
        field("multiplex.padding", "Padding", OutboundFieldKind.BOOLEAN, conditions = on("multiplex.enabled")),
        field(
            "multiplex.brutal.enabled",
            "Brutal",
            OutboundFieldKind.BOOLEAN,
            conditions = on("multiplex.enabled"),
        ),
        field(
            "multiplex.brutal.up_mbps",
            "Brutal upload (Mbps)",
            OutboundFieldKind.INTEGER,
            conditions = listOf(
                OutboundFieldCondition("multiplex.enabled"),
                OutboundFieldCondition("multiplex.brutal.enabled"),
            ),
        ),
        field(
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
        http2AndQuicFields("Keep-alive period").map { field ->
            field.copy(conditions = listOf(OutboundFieldCondition("version", setOf("2", "3"))))
        } + quicOnlyFields().map { field ->
            field.copy(conditions = listOf(OutboundFieldCondition("version", setOf("3"))))
        }

    private fun quicFields() = http2AndQuicFields("QUIC keep-alive period") + quicOnlyFields()

    private fun http2AndQuicFields(keepAliveLabel: String) = listOf(
        field("idle_timeout", "Idle timeout"),
        field("keep_alive_period", keepAliveLabel),
        field("stream_receive_window", "Stream receive window"),
        field("connection_receive_window", "Connection receive window"),
        field("max_concurrent_streams", "Maximum concurrent streams", OutboundFieldKind.INTEGER),
    )

    private fun quicOnlyFields() = listOf(
        field("initial_packet_size", "Initial packet size", OutboundFieldKind.INTEGER),
        field(
            "disable_path_mtu_discovery",
            "Disable path MTU discovery",
            OutboundFieldKind.BOOLEAN,
        ),
    )

    private fun dialFields() = listOf(
        field("detour", "Detour outbound", OutboundFieldKind.REFERENCE),
        field("bind_interface", "Bind interface"),
        field("inet4_bind_address", "IPv4 bind address"),
        field("inet6_bind_address", "IPv6 bind address"),
        field("bind_address_no_port", "Bind address without port", OutboundFieldKind.BOOLEAN),
        field("routing_mark", "Routing mark", OutboundFieldKind.INTEGER),
        field("reuse_addr", "Reuse address", OutboundFieldKind.BOOLEAN),
        field("connect_timeout", "Connect timeout"),
        field("tcp_fast_open", "TCP Fast Open", OutboundFieldKind.BOOLEAN),
        field("tcp_multi_path", "TCP MultiPath", OutboundFieldKind.BOOLEAN),
        field("disable_tcp_keep_alive", "Disable TCP keep-alive", OutboundFieldKind.BOOLEAN),
        field("tcp_keep_alive", "TCP keep-alive"),
        field("tcp_keep_alive_interval", "TCP keep-alive interval"),
        field("udp_fragment", "UDP fragmentation", OutboundFieldKind.BOOLEAN),
        field("domain_resolver", "Domain resolver", OutboundFieldKind.REFERENCE),
        select(
            "network_strategy",
            "Network strategy",
            listOf("", "default", "hybrid", "fallback"),
        ),
        field(
            "network_type",
            "Network types",
            OutboundFieldKind.MULTI_SELECT,
            options = SingBoxNetworkTypes,
        ),
        field(
            "fallback_network_type",
            "Fallback network types",
            OutboundFieldKind.MULTI_SELECT,
            options = SingBoxNetworkTypes,
        ),
        field("fallback_delay", "Fallback delay"),
    )

    private fun field(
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

    private fun select(
        path: String,
        label: String,
        options: List<String>,
        conditions: List<OutboundFieldCondition> = emptyList(),
    ) = field(path, label, OutboundFieldKind.SELECT, options = options, conditions = conditions)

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

private val SingBoxNetworkTypes = listOf("wifi", "cellular", "ethernet", "other")

private val SingBoxTlsCurvePreferences = listOf(
    "P256",
    "P384",
    "P521",
    "X25519",
    "X25519MLKEM768",
)

private val SingBoxTlsCipherSuites = listOf(
    "TLS_RSA_WITH_AES_128_CBC_SHA",
    "TLS_RSA_WITH_AES_256_CBC_SHA",
    "TLS_RSA_WITH_AES_128_GCM_SHA256",
    "TLS_RSA_WITH_AES_256_GCM_SHA384",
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
