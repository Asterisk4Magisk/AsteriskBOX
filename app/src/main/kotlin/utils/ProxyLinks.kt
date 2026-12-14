// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package utils

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

internal data class ShareUriEndpoint(
    val host: String,
    val port: Int,
)

internal fun buildShareUri(
    scheme: String,
    endpoint: ShareUriEndpoint,
    encodedUserInfo: String? = null,
    path: String = "",
    parameters: List<Pair<String, String>> = emptyList(),
    remarks: String,
    authorityPort: String = endpoint.port.toString(),
): String = buildString {
    append(scheme)
    append("://")
    encodedUserInfo?.takeIf(String::isNotBlank)?.let { append(it).append('@') }
    append(if (':' in endpoint.host) "[${endpoint.host}]" else endpoint.host)
    if (authorityPort.isNotEmpty()) append(':').append(authorityPort)
    if (path.isNotBlank()) {
        if (!path.startsWith('/')) append('/')
        append(encodeShareComponent(path).replace("%2F", "/"))
    }
    if (parameters.isNotEmpty()) {
        append('?')
        parameters.forEachIndexed { index, (name, value) ->
            if (index > 0) append('&')
            append(encodeShareComponent(name))
            append('=')
            append(encodeShareComponent(value))
        }
    }
    remarks.takeIf(String::isNotBlank)?.let {
        append('#')
        append(encodeShareComponent(it))
    }
}

internal fun encodeShareCredentials(username: String, password: String): String? = when {
    username.isBlank() && password.isBlank() -> null
    password.isBlank() -> encodeShareComponent(username)
    else -> encodeShareComponent(username) + ":" + encodeShareComponent(password)
}

/** URI components leave the RFC 3986 unreserved characters unescaped. */
internal fun encodeShareComponent(value: String): String =
    value.encodeUrlComponent().replace("*", "%2A").replace("%7E", "~")

internal fun JsonObject.requireOnlyShareFields(vararg allowed: String) {
    val unsupported = entries.firstOrNull { (name, value) ->
        name !in allowed && value.isMeaningfulShareValue()
    }
    require(unsupported == null) { "Unsupported share field: ${unsupported?.key}" }
}

internal fun JsonObject.hasMeaningfulFieldBesides(vararg ignored: String): Boolean =
    entries.any { (name, value) -> name !in ignored && value.isMeaningfulShareValue() }

internal fun JsonElement?.isMeaningfulShareValue(): Boolean = when (this) {
    null,
    JsonNull -> false
    is JsonArray -> any(JsonElement::isMeaningfulShareValue)
    is JsonObject -> values.any(JsonElement::isMeaningfulShareValue)
    is JsonPrimitive -> when {
        booleanOrNull != null -> booleanOrNull == true
        intOrNull != null -> intOrNull != 0
        else -> !contentOrNull.isNullOrBlank()
    }
}

internal fun normalizeCertificateFingerprint(value: String): String {
    val hex = value.trim().replace(":", "").lowercase()
    require(hex.matches(Regex("[0-9a-f]{64}"))) { "Invalid SHA-256 certificate fingerprint" }
    return hex
}

private const val EchBegin = "-----BEGIN ECH CONFIGS-----"
private const val EchEnd = "-----END ECH CONFIGS-----"

// Older BOX links may contain a whole PEM block or one ech parameter per PEM line.
internal fun echBase64(configs: List<String>): String {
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

internal fun echPem(configs: List<String>): String {
    val body = echBase64(configs).chunked(64).joinToString("\n")
    return "$EchBegin\n$body\n$EchEnd"
}

internal fun echLinkValue(configs: List<String>, allowDns: Boolean): String {
    val dns = configs.singleOrNull()?.takeIf { "://" in it }
    if (dns == null) return echBase64(configs)
    require(allowDns) { "DNS ECH requires Xray" }
    return dns
}
