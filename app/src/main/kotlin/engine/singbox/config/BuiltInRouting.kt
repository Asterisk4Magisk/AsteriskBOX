// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.config

import app.AppState
import app.DefaultSingBoxUrlTestUrl
import app.managedOutboundGroupSelectorTag
import features.settings.isValidConnectionTestUrl
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import utils.stringOrNull

private const val Manual = "手动选择"
private const val Automatic = "自动选择"

private data class Business(val tag: String, val domains: List<String>, val cidrs: List<String> = emptyList())

// Suffixes are deliberately explicit: route only known service domains, not
// unrelated traffic sharing a CDN. IP-only traffic falls through to the default.
private val businesses = listOf(
    Business("🤖 AI", listOf("openai.com", "chatgpt.com", "oaistatic.com", "oaiusercontent.com",
        "anthropic.com", "claude.ai", "claudeusercontent.com", "perplexity.ai",
        "gemini.google.com", "aistudio.google.com", "generativelanguage.googleapis.com", "grok.com", "x.ai")),
    Business("📲 TELEGRAM", listOf("telegram.org", "telegram.me", "t.me", "telegra.ph", "telegram.dog", "telesco.pe"),
        listOf("149.154.160.0/20", "91.108.4.0/22", "91.108.8.0/22", "91.108.12.0/22",
            "91.108.16.0/22", "91.108.20.0/22", "91.108.56.0/22")),
    Business("🐦 X", listOf("x.com", "twitter.com", "t.co", "twimg.com", "twittervideo.com")),
    Business("🎥 TIKTOK", listOf("tiktok.com", "tiktokv.com", "tiktokcdn.com", "tiktokcdn-us.com",
        "musical.ly", "muscdn.com", "byteoversea.com", "ibytedtos.com", "ibyteimg.com")),
    Business("🎵 SPOTIFY", listOf("spotify.com", "spotifycdn.com", "spotifycdn.net", "scdn.co", "spoti.fi")),
    Business("📹 YOUTUBE", listOf("youtube.com", "youtu.be", "googlevideo.com", "ytimg.com", "youtube-nocookie.com",
        "youtube.googleapis.com", "youtubei.googleapis.com")),
    Business("GOOGLE", listOf("google.com", "googleapis.com", "gstatic.com", "googleusercontent.com", "google.co.jp",
        "google.com.hk", "gmail.com", "googleadservices.com", "ggpht.com")),
    Business("NETFLIX", listOf("netflix.com", "netflix.net", "nflxvideo.net", "nflximg.net", "nflxext.com", "nflxso.net")),
    Business("GITHUB", listOf("github.com", "github.io", "githubusercontent.com", "githubassets.com", "githubcopilot.com")),
)

private data class Region(val tag: String, val pattern: Regex)

private val regions = listOf(
    Region("🇭🇰 香港", Regex("香港|🇭🇰|Hong.?Kong|(?<![A-Za-z])HK(?![A-Za-z])", RegexOption.IGNORE_CASE)),
    Region("🇹🇼 台湾", Regex("台湾|臺灣|🇹🇼|Taiwan|(?<![A-Za-z])TW(?![A-Za-z])", RegexOption.IGNORE_CASE)),
    Region("🇯🇵 日本", Regex("日本|东京|大阪|🇯🇵|Japan|Tokyo|Osaka|(?<![A-Za-z])JP(?![A-Za-z])", RegexOption.IGNORE_CASE)),
    Region("🇸🇬 新加坡", Regex("新加坡|狮城|🇸🇬|Singapore|(?<![A-Za-z])SG(?![A-Za-z])", RegexOption.IGNORE_CASE)),
    Region("🇺🇸 美国", Regex("美国|美國|洛杉矶|凤凰城|🇺🇸|United.?States|Los.?Angeles|(?<![A-Za-z])US(?![A-Za-z])", RegexOption.IGNORE_CASE)),
    Region("🇰🇷 韩国", Regex("韩国|韓國|首尔|🇰🇷|Korea|Seoul|(?<![A-Za-z])KR(?![A-Za-z])", RegexOption.IGNORE_CASE)),
)

internal fun builtInPolicyGroupTags(state: AppState): List<String> {
    val ids = state.outboundGroups.filter { it.enabled && it.fullConfigImport && it.fullRoutingConfig.isBlank() }
        .mapTo(mutableSetOf()) { it.id }
    if (state.outbounds.none { it.groupId in ids }) return emptyList()
    return listOf(Manual, Automatic) + businesses.map { it.tag } + regions.map { it.tag }
}

private fun JsonObject.array(key: String): List<JsonObject> =
    (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

private fun JsonObject.members(): List<String> =
    (this["outbounds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }

private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

/** Generate real core outbounds and matching route actions from the stored node groups.
 * This does not modify node credentials, persisted node tags or imported native profiles. */
internal fun applyBuiltInRouting(generated: JsonObject, state: AppState): JsonObject {
    if (builtInPolicyGroupTags(state).isEmpty()) return generated
    val enabledGroups = state.outboundGroups.filter { it.enabled && it.fullConfigImport && it.fullRoutingConfig.isBlank() }
    val original = generated.array("outbounds")
    val byTag = original.mapNotNull { item -> item.stringOrNull("tag")?.let { it to item } }.toMap()
    val sourceSelectors = enabledGroups.map { managedOutboundGroupSelectorTag(it.id, it.name) }
        .filter { it in byTag }
    // Use compiled group members so configured landing proxies and detours remain effective.
    val nodes = sourceSelectors.flatMap { byTag[it]?.members().orEmpty() }.distinct().filter { tag ->
        val type = byTag[tag]?.stringOrNull("type")
        type != null && type !in setOf("direct", "selector", "urltest", "block", "dns")
    }
    if (nodes.isEmpty()) return generated

    val additions = mutableListOf<JsonObject>()
    val reserved = byTag.keys.toMutableSet()
    fun add(item: JsonObject) {
        val tag = requireNotNull(item.stringOrNull("tag"))
        require(reserved.add(tag)) { "Built-in routing tag conflicts with an existing outbound" }
        additions += item
    }
    fun selector(tag: String, members: List<String>, default: String) {
        val distinct = members.distinct()
        add(buildSelectorOutbound(tag, distinct,
            state.selectorSelections[tag]?.takeIf(distinct::contains) ?: default, true))
    }

    val testUrl = state.connectionTestUrl.trim().takeIf(::isValidConnectionTestUrl) ?: DefaultSingBoxUrlTestUrl
    add(buildJsonObject {
        put("type", "urltest")
        put("tag", Automatic)
        put("outbounds", strings(nodes))
        put("url", testUrl)
        put("interval", "5m")
        put("tolerance", 50)
        put("idle_timeout", "30m")
    })
    selector(Manual, listOf(Automatic) + nodes + APP_DIRECT_OUTBOUND, Automatic)
    val remarks = state.outbounds.associate { it.tag to it.remarks }
    val regionTags = regions.mapNotNull { region ->
        val members = nodes.filter { node -> region.pattern.containsMatchIn(remarks[node] ?: node) }
        if (members.isEmpty()) null else {
            selector(region.tag, members, members.first())
            region.tag
        }
    }
    val businessMembers = listOf(Manual, Automatic) + regionTags + sourceSelectors + APP_DIRECT_OUTBOUND
    businesses.forEach { business -> selector(business.tag, businessMembers, Manual) }

    val outbounds = original.map { item ->
        if (item.stringOrNull("tag") != APP_GLOBAL_SELECTOR) item else {
            val members = (listOf(Manual, Automatic) + item.members()).distinct()
            JsonObject(item.toMutableMap().apply {
                put("outbounds", strings(members))
                put("default", JsonPrimitive(state.selectorSelections[APP_GLOBAL_SELECTOR]?.takeIf(members::contains) ?: Manual))
            })
        }
    } + additions
    val route = generated["route"] as? JsonObject ?: error("Missing managed route")
    val existing = route.array("rules")
    val rules = buildList {
        if (existing.none { it.stringOrNull("action") == "sniff" }) {
            add(buildJsonObject { put("action", "sniff") })
        }
        // Managed user rules and global/direct mode overrides take precedence.
        addAll(existing)
        add(buildJsonObject {
            put("ip_is_private", true)
            put("action", "route")
            put("outbound", APP_DIRECT_OUTBOUND)
        })
        businesses.forEach { business ->
            add(buildJsonObject {
                put("domain_suffix", strings(business.domains))
                put("action", "route")
                put("outbound", business.tag)
            })
            if (business.cidrs.isNotEmpty()) add(buildJsonObject {
                put("ip_cidr", strings(business.cidrs))
                put("action", "route")
                put("outbound", business.tag)
            })
        }
        add(buildJsonObject {
            put("domain_suffix", strings(listOf("cn")))
            put("action", "route")
            put("outbound", APP_DIRECT_OUTBOUND)
        })
    }
    val oldFinal = route.stringOrNull("final")
    val effectiveFinal = if (oldFinal.isNullOrBlank() || oldFinal == APP_GLOBAL_SELECTOR) Manual else oldFinal
    val updatedRoute = JsonObject(route.toMutableMap().apply {
        put("rules", JsonArray(rules))
        put("final", JsonPrimitive(effectiveFinal))
    })
    return generated.updated("outbounds", JsonArray(outbounds)).updated("route", updatedRoute)
        .also(SingBoxDeprecatedConfigValidator::validate)
}
