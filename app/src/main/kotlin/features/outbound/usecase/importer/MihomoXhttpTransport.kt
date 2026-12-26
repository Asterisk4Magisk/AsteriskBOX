// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import engine.singbox.normalizeCertificateFingerprint
import features.outbound.model.XhttpModes
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import utils.isHttpHeaderName
import utils.putIfNotBlank
import utils.putStringArrayIfNotEmpty

// The VLESS plugin forwards transport.extra to Xray, including an independent download stream.
internal fun Map<*, *>.xhttpTransport(): JsonObject {
    val options = map("xhttp-opts")
    val download = options.map("download-settings")
    require(download.isEmpty() || options.stringOrEmpty("mode") != "stream-one")
    return buildJsonObject {
        put("type", "xhttp")
        putXhttpSettings(options, this@xhttpTransport, download)
    }
}

private fun JsonObjectBuilder.putXhttpSettings(
    options: Map<*, *>,
    proxy: Map<*, *>,
    download: Map<*, *> = emptyMap<Any, Any>(),
) {
    val mode = options.stringOrEmpty("mode")
    require(mode in XhttpModes)
    putIfNotBlank("mode", mode)
    putIfNotBlank("path", options.stringOrEmpty("path"))
    putIfNotBlank("host", options.stringOrEmpty("host").ifBlank { options.headerValues("Host").firstOrNull().orEmpty() })
    val extra = buildJsonObject {
        val headers = buildJsonObject {
            options.map("headers").forEach { [name, value] ->
                require(name is String && name.isHttpHeaderName())
                val text = value.checkedHeaderValue()
                if (!name.equals("Host", true)) put(name, text)
            }
        }
        if (headers.isNotEmpty()) put("headers", headers)
        putXhttpFields(options, XhttpFields)
        val reuse = options.map("reuse-settings").ifEmpty { options.map("xmux") }
        if (reuse.isNotEmpty()) putJsonObject("xmux") {
            putXhttpFields(reuse, XhttpReuseFields)
        }
        if (download.isNotEmpty()) {
            put("downloadSettings", proxy.xhttpDownload(options, download))
        }
    }
    if (extra.isNotEmpty()) put("extra", extra)
}

private fun Map<*, *>.xhttpDownload(options: Map<*, *>, download: Map<*, *>): JsonObject {
    require(download.stringOrEmpty("network") in setOf("", "xhttp", "splithttp"))
    val connection = buildMap<Any?, Any?> {
        putAll(this@xhttpDownload)
        putAll(download)
    }
    val overrides = download.map("xhttp-opts").ifEmpty { download }
    val settings = buildMap<Any?, Any?> {
        putAll(options)
        putAll(overrides)
        if ("host" !in overrides && overrides.headerValues("Host").isEmpty() && "host" !in options) {
            options.headerValues("Host").firstOrNull()?.let { put("host", it) }
        }
    }
    require(!download.hasUnsupportedSecurityLayers())
    return buildJsonObject {
        put("address", connection.requiredScalar("server"))
        put("port", connection.requiredScalar("port").toInt().also { require(it in 1..65535) })
        put("method", "xhttp")
        putXhttpSecurity(connection)
        putJsonObject("xhttpSettings") { putXhttpSettings(settings, connection) }
    }
}

private fun JsonObjectBuilder.putXhttpSecurity(proxy: Map<*, *>): Unit = with(proxy) {
    val reality = map("reality-opts")
    val ech = map("ech-opts")
    if (!requestsTls()) {
        require(reality.isEmpty() && !ech.bool("enable"))
        return@with
    }
    require(stringOrEmpty("certificate").isBlank() && stringOrEmpty("private-key").isBlank())
    val security = if (reality.isEmpty()) "tls" else "reality"
    val fingerprint = clientFingerprint(reality = reality.isNotEmpty(), disabledValue = "unsafe")
    put("security", security)
    putJsonObject(security + "Settings") {
        putIfNotBlank("serverName", tlsServerName())
        putIfNotBlank("fingerprint", fingerprint)
        if (reality.isNotEmpty()) {
            require(!ech.bool("enable"))
            put("password", reality.requiredScalar("public-key"))
            putIfNotBlank("shortId", reality.stringOrEmpty("short-id"))
            putIfNotBlank("spiderX", reality.stringOrEmpty("spider-x"))
            putIfNotBlank("mldsa65Verify", reality.stringOrEmpty("mldsa65-verify"))
        } else {
            require(!bool("skip-cert-verify"))
            putStringArrayIfNotEmpty("alpn", stringList("alpn"))
            putIfNotBlank("verifyPeerCertByName", stringOrEmpty("name-cert-verify"))
            stringOrEmpty("fingerprint").takeIf(String::isNotBlank)?.let {
                put("pinnedPeerCertSha256", normalizeCertificateFingerprint(it))
            }
            if (ech.bool("enable")) put("echConfigList", ech.requiredScalar("config"))
        }
    }
}

private fun JsonObjectBuilder.putXhttpFields(options: Map<*, *>, fields: Map<String, String>) {
    for ([source, target] in fields) {
        if (source !in options) continue
        val value = options.requiredScalar(source)
        when (target) {
            "noGRPCHeader", "noSSEHeader", "xPaddingObfsMode" -> put(target, options.bool(source))
            "hKeepAlivePeriod", "scMaxBufferedPosts", "serverMaxHeaderBytes" -> put(target, value.toLong())
            else -> put(target, value)
        }
    }
}

private val XhttpFields = mapOf(
    "x-padding-bytes" to "xPaddingBytes",
    "x-padding-obfs-mode" to "xPaddingObfsMode",
    "x-padding-key" to "xPaddingKey",
    "x-padding-header" to "xPaddingHeader",
    "x-padding-placement" to "xPaddingPlacement",
    "x-padding-method" to "xPaddingMethod",
    "uplink-http-method" to "uplinkHTTPMethod",
    "session-placement" to "sessionIDPlacement",
    "session-key" to "sessionIDKey",
    "seq-placement" to "seqPlacement",
    "seq-key" to "seqKey",
    "uplink-data-placement" to "uplinkDataPlacement",
    "uplink-data-key" to "uplinkDataKey",
    "uplink-chunk-size" to "uplinkChunkSize",
    "no-grpc-header" to "noGRPCHeader",
    "no-sse-header" to "noSSEHeader",
    "sc-max-each-post-bytes" to "scMaxEachPostBytes",
    "sc-min-posts-interval-ms" to "scMinPostsIntervalMs",
    "sc-max-buffered-posts" to "scMaxBufferedPosts",
    "sc-stream-up-server-secs" to "scStreamUpServerSecs",
    "server-max-header-bytes" to "serverMaxHeaderBytes",
    "session-table" to "sessionIDTable",
    "session-length" to "sessionIDLength",
)

private val XhttpReuseFields = mapOf(
    "max-concurrency" to "maxConcurrency",
    "max-connections" to "maxConnections",
    "c-max-reuse-times" to "cMaxReuseTimes",
    "h-max-request-times" to "hMaxRequestTimes",
    "h-max-reusable-secs" to "hMaxReusableSecs",
    "h-keep-alive-period" to "hKeepAlivePeriod",
)
