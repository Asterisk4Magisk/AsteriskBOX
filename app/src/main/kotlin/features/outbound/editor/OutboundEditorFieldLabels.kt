// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.editor

import androidx.annotation.StringRes
import app.R

@StringRes
internal fun outboundFieldLabelResource(label: String): Int = when (label) {
    "0-RTT handshake" -> R.string.outbound_field_zero_rtt_handshake
    "Allow insecure" -> R.string.outbound_field_allow_insecure
    "ALPN" -> R.string.outbound_field_alpn
    "GSO" -> R.string.outbound_field_gso
    "MTU" -> R.string.outbound_field_mtu
    "Mieru transport" -> R.string.outbound_field_mieru_transport
    "Multiplexing level" -> R.string.outbound_field_multiplexing_level
    "Traffic pattern (JSON)" -> R.string.outbound_field_traffic_pattern
    "Initial MTU" -> R.string.outbound_field_initial_mtu
    "Blackhole detection" -> R.string.outbound_field_blackhole_detection
    "Certificates" -> R.string.outbound_field_certificates
    "Extra paths" -> R.string.outbound_field_extra_paths
    "Keep-alive interval" -> R.string.outbound_field_keep_alive_interval
    "Max paths" -> R.string.outbound_field_max_paths
    "Min MTU" -> R.string.outbound_field_min_mtu
    "MTU discovery" -> R.string.outbound_field_mtu_discovery
    "Pinned certificate SHA-256" -> R.string.outbound_field_pinned_cert_sha256
    "Sub-protocol" -> R.string.outbound_field_sub_protocol
    "Zero-RTT" -> R.string.outbound_field_zero_rtt
    "Alter ID" -> R.string.outbound_field_alter_id
    "Authenticated length" -> R.string.outbound_field_authenticated_length
    "Authentication bytes" -> R.string.outbound_field_authentication_bytes
    "Authentication string" -> R.string.outbound_field_authentication_string
    "BBR profile" -> R.string.outbound_field_bbr_profile
    "Bind address without port" -> R.string.outbound_field_bind_address_without_port
    "Bind interface" -> R.string.outbound_field_bind_interface
    "Brutal" -> R.string.outbound_field_brutal
    "Brutal download (Mbps)" -> R.string.outbound_field_brutal_download_mbps
    "Brutal upload (Mbps)" -> R.string.outbound_field_brutal_upload_mbps
    "CA certificate" -> R.string.outbound_field_ca_certificate
    "CA certificate path" -> R.string.outbound_field_ca_certificate_path
    "Certificate public key SHA-256" -> R.string.outbound_field_certificate_public_key_sha256
    "Cipher suites" -> R.string.outbound_field_cipher_suites
    "Ciphers" -> R.string.outbound_field_ciphers
    "Client certificate" -> R.string.outbound_field_client_certificate
    "Client certificate path" -> R.string.outbound_field_client_certificate_path
    "Client key" -> R.string.outbound_field_client_key
    "Client key path" -> R.string.outbound_field_client_key_path
    "Client metadata" -> R.string.outbound_field_client_metadata
    "Client version" -> R.string.outbound_field_client_version
    "Congestion control" -> R.string.outbound_field_congestion_control
    "Connect timeout" -> R.string.outbound_field_connect_timeout
    "Connection receive window" -> R.string.outbound_field_connection_receive_window
    "Connection rotation interval" -> R.string.outbound_field_connection_rotation_interval
    "Connection reuse" -> R.string.outbound_field_connection_reuse
    "Curve preferences" -> R.string.outbound_field_curve_preferences
    "Custom tables" -> R.string.outbound_field_custom_tables
    "Detour outbound" -> R.string.outbound_field_detour_outbound
    "Disable Chrome QUIC fingerprint parroting" ->
        R.string.outbound_field_disable_chrome_quic_fingerprint_parroting
    "Disable HTTP mask" -> R.string.outbound_field_disable_http_mask
    "Disable path MTU discovery" -> R.string.outbound_field_disable_path_mtu_discovery
    "Disable SNI" -> R.string.outbound_field_disable_sni
    "Disable TCP keep-alive" -> R.string.outbound_field_disable_tcp_keep_alive
    "Domain resolver" -> R.string.outbound_field_domain_resolver
    "Download bandwidth" -> R.string.outbound_field_download_bandwidth
    "Download bandwidth (Mbps)" -> R.string.outbound_field_download_bandwidth_mbps
    "Early data header" -> R.string.outbound_field_early_data_header
    "ECH" -> R.string.outbound_field_ech
    "ECH config" -> R.string.outbound_field_ech_config
    "ECH config path" -> R.string.outbound_field_ech_config_path
    "ECH query server name" -> R.string.outbound_field_ech_query_server_name
    "Encryption method" -> R.string.outbound_field_encryption_method
    "Extra headers" -> R.string.outbound_field_extra_headers
    "Fallback delay" -> R.string.outbound_field_fallback_delay
    "Fallback network types" -> R.string.outbound_field_fallback_network_types
    "Flow" -> R.string.outbound_field_flow
    "Global padding" -> R.string.outbound_field_global_padding
    "gRPC service name" -> R.string.outbound_field_grpc_service_name
    "gRPC authority" -> R.string.outbound_field_grpc_authority
    "gRPC multi mode" -> R.string.outbound_field_grpc_multi_mode
    "Header type" -> R.string.outbound_field_header_type
    "Pinned peer certificate SHA-256" -> R.string.outbound_field_pinned_peer_cert_sha256
    "Reality ML-DSA-65 verify" -> R.string.outbound_field_reality_mldsa65_verify
    "Reality spider X" -> R.string.outbound_field_reality_spider_x
    "TTI" -> R.string.outbound_field_tti
    "VLESS Encryption" -> R.string.outbound_field_vless_encryption
    "XDRIVE extra (JSON)" -> R.string.outbound_field_xdrive_extra
    "XHTTP extra (JSON)" -> R.string.outbound_field_xhttp_extra
    "Storage service" -> R.string.outbound_field_storage_service
    "Storage endpoint" -> R.string.outbound_field_storage_endpoint
    "Storage secrets" -> R.string.outbound_field_storage_secrets
    "XHTTP mode" -> R.string.outbound_field_xhttp_mode
    "Xray finalmask (JSON)" -> R.string.outbound_field_xray_finalmask
    "Xray stream settings (JSON)" -> R.string.outbound_field_xray_stream_settings
    "Headers" -> R.string.outbound_field_headers
    "Heartbeat interval" -> R.string.outbound_field_heartbeat_interval
    "Host" -> R.string.outbound_field_host
    "Host key algorithms" -> R.string.outbound_field_host_key_algorithms
    "Host keys" -> R.string.outbound_field_host_keys
    "HTTP mask mode" -> R.string.outbound_field_http_mask_mode
    "HTTP mask TLS" -> R.string.outbound_field_http_mask_tls
    "HTTP method" -> R.string.outbound_field_http_method
    "HTTP version" -> R.string.outbound_field_http_version
    "Disable HTTP version fallback" -> R.string.outbound_field_http_disable_version_fallback
    "Idle session check interval" -> R.string.outbound_field_idle_session_check_interval
    "Idle session timeout" -> R.string.outbound_field_idle_session_timeout
    "Idle timeout" -> R.string.outbound_field_idle_timeout
    "Initial packet size" -> R.string.outbound_field_initial_packet_size
    "Insecure concurrency" -> R.string.outbound_field_insecure_concurrency
    "IPv4 bind address" -> R.string.outbound_field_ipv4_bind_address
    "IPv6 bind address" -> R.string.outbound_field_ipv6_bind_address
    "Key" -> R.string.outbound_field_key
    "Server public key (v2)" -> R.string.outbound_field_server_public_key
    "Padding rate (0–1)" -> R.string.outbound_field_padding_rate
    "Session count" -> R.string.outbound_field_session_count
    "Enable httpht" -> R.string.outbound_field_enable_httpht
    "httpht URL" -> R.string.outbound_field_httpht_url
    "Keep-alive period" -> R.string.outbound_field_keep_alive_period
    "Key exchange algorithms" -> R.string.outbound_field_key_exchange_algorithms
    "MAC algorithms" -> R.string.outbound_field_mac_algorithms
    "Maximum connections" -> R.string.outbound_field_maximum_connections
    "Maximum concurrent streams" -> R.string.outbound_field_maximum_concurrent_streams
    "Maximum early data" -> R.string.outbound_field_maximum_early_data
    "Maximum packet size" -> R.string.outbound_field_maximum_packet_size
    "Maximum port hopping interval" -> R.string.outbound_field_maximum_port_hopping_interval
    "Maximum streams" -> R.string.outbound_field_maximum_streams
    "Maximum TLS version" -> R.string.outbound_field_maximum_tls_version
    "Minimum idle sessions" -> R.string.outbound_field_minimum_idle_sessions
    "Minimum packet size" -> R.string.outbound_field_minimum_packet_size
    "Minimum streams" -> R.string.outbound_field_minimum_streams
    "Minimum TLS version" -> R.string.outbound_field_minimum_tls_version
    "Multiplex" -> R.string.outbound_field_multiplex
    "Multiplex mode" -> R.string.outbound_field_multiplex_mode
    "Multiplex protocol" -> R.string.outbound_field_multiplex_protocol
    "Network" -> R.string.outbound_field_network
    "Network strategy" -> R.string.outbound_field_network_strategy
    "Network types" -> R.string.outbound_field_network_types
    "Obfuscation" -> R.string.outbound_field_obfuscation
    "Obfuscation host" -> R.string.outbound_field_obfuscation_host
    "Obfuscation mode" -> R.string.outbound_field_obfuscation_mode
    "Obfuscation password" -> R.string.outbound_field_obfuscation_password
    "Packet encoding" -> R.string.outbound_field_packet_encoding
    "Padding" -> R.string.outbound_field_padding
    "Password" -> R.string.outbound_field_password
    "Path" -> R.string.outbound_field_path
    "Permit without stream" -> R.string.outbound_field_permit_without_stream
    "Ping timeout" -> R.string.outbound_field_ping_timeout
    "Plugin" -> R.string.outbound_field_plugin
    "Plugin options" -> R.string.outbound_field_plugin_options
    "Port hopping interval" -> R.string.outbound_field_port_hopping_interval
    "Pre-shared key" -> R.string.outbound_field_pre_shared_key
    "Private key" -> R.string.outbound_field_private_key
    "Private key passphrase" -> R.string.outbound_field_private_key_passphrase
    "Private key path" -> R.string.outbound_field_private_key_path
    "Pure downlink" -> R.string.outbound_field_pure_downlink
    "QUIC congestion control" -> R.string.outbound_field_quic_congestion_control
    "QUIC keep-alive period" -> R.string.outbound_field_quic_keep_alive_period
    "Reality" -> R.string.outbound_field_reality
    "Reality public key" -> R.string.outbound_field_reality_public_key
    "Reality short ID" -> R.string.outbound_field_reality_short_id
    "Request path" -> R.string.outbound_field_request_path
    "Reuse address" -> R.string.outbound_field_reuse_address
    "Routing mark" -> R.string.outbound_field_routing_mark
    "Security" -> R.string.outbound_field_security
    "Server" -> R.string.outbound_field_server
    "Server name" -> R.string.outbound_field_server_name
    "Server port" -> R.string.outbound_field_server_port
    "Server ports" -> R.string.outbound_field_server_ports
    "ShadowTLS version" -> R.string.outbound_field_shadowtls_version
    "Snell version" -> R.string.outbound_field_snell_version
    "SOCKS version" -> R.string.outbound_field_socks_version
    "Stream receive window" -> R.string.outbound_field_stream_receive_window
    "Table mode" -> R.string.outbound_field_table_mode
    "TCP Fast Open" -> R.string.outbound_field_tcp_fast_open
    "TCP keep-alive" -> R.string.outbound_field_tcp_keep_alive
    "TCP keep-alive interval" -> R.string.outbound_field_tcp_keep_alive_interval
    "TCP MultiPath" -> R.string.outbound_field_tcp_multipath
    "TLS" -> R.string.outbound_field_tls
    "TLS fragment fallback delay" -> R.string.outbound_field_tls_fragment_fallback_delay
    "TLS handshake timeout" -> R.string.outbound_field_tls_handshake_timeout
    "TLS fragmentation" -> R.string.outbound_field_tls_fragmentation
    "Traffic shaping mode" -> R.string.outbound_field_traffic_shaping_mode
    "Transport" -> R.string.outbound_field_transport
    "UDP fragmentation" -> R.string.outbound_field_udp_fragmentation
    "UDP over stream" -> R.string.outbound_field_udp_over_stream
    "UDP over TCP" -> R.string.outbound_field_udp_over_tcp
    "UDP over TCP version" -> R.string.outbound_field_udp_over_tcp_version
    "UDP relay mode" -> R.string.outbound_field_udp_relay_mode
    "Upload bandwidth" -> R.string.outbound_field_upload_bandwidth
    "Upload bandwidth (Mbps)" -> R.string.outbound_field_upload_bandwidth_mbps
    "Use QUIC" -> R.string.outbound_field_use_quic
    "User" -> R.string.outbound_field_user
    "User key" -> R.string.outbound_field_user_key
    "Username" -> R.string.outbound_field_username
    "uTLS" -> R.string.outbound_field_utls
    "uTLS fingerprint" -> R.string.outbound_field_utls_fingerprint
    "UUID" -> R.string.outbound_field_uuid
    else -> error("Missing outbound field string resource: $label")
}
