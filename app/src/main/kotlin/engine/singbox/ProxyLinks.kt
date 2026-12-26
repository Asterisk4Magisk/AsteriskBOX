// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import utils.decodePaddedBase64OrNull
import utils.encodeBase64
import utils.encodeUrlComponent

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
        parameters.forEachIndexed { index, [name, value] ->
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
    val unsupported = entries.firstOrNull { [name, value] ->
        name !in allowed && value.isMeaningfulShareValue()
    }
    require(unsupported == null) { "Unsupported share field: ${unsupported?.key}" }
}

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

internal val SingBoxTlsFingerprints = setOf(
    "chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq", "random", "randomized",
)

// The VLESS plugin uses the same Xray fingerprints as AsteriskNG.
internal val TlsFingerprints = SingBoxTlsFingerprints + setOf(
    "randomizednoalpn", "unsafe",
    "hellogolang", "hellorandomized", "hellorandomizedalpn", "hellorandomizednoalpn",
    "hellochrome_auto", "hellochrome_155", "hellochrome_133", "hellochrome_131", "hellochrome_120",
    "hellochrome_106_shuffle", "hellochrome_102", "hellochrome_100", "hellochrome_96", "hellochrome_87",
    "hellochrome_83", "hellochrome_72", "hellochrome_70", "hellochrome_62", "hellochrome_58",
    "hellochrome_120_pq", "hellochrome_115_pq_psk", "hellochrome_115_pq",
    "hellochrome_114_padding_psk_shuf", "hellochrome_112_psk_shuf", "hellochrome_100_psk",
    "hellofirefox_auto", "hellofirefox_148", "hellofirefox_120", "hellofirefox_105", "hellofirefox_102",
    "hellofirefox_99", "hellofirefox_65", "hellofirefox_63", "hellofirefox_56", "hellofirefox_55",
    "hellosafari_auto", "hellosafari_26_3", "hellosafari_16_0",
    "helloios_auto", "helloios_14", "helloios_13", "helloios_12_1", "helloios_11_1",
    "helloandroid_11_okhttp", "helloedge_auto", "helloedge_106", "helloedge_85",
    "hello360_auto", "hello360_11_0", "hello360_7_5", "helloqq_auto", "helloqq_11_1",
)

internal fun String.canonicalTlsFingerprint(): String = when (val name = lowercase()) {
    "chrome_psk", "chrome_psk_shuffle", "chrome_padding_psk_shuffle", "chrome_pq", "chrome_pq_psk" -> "chrome"
    else -> name
}

internal fun String.checkedTlsFingerprint(): String = canonicalTlsFingerprint().also { name ->
    require(name.isEmpty() || name in TlsFingerprints) { "Unsupported TLS fingerprint" }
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
