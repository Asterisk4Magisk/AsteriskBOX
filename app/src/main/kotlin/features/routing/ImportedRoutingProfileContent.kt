// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.routing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.R
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import utils.stringOrNull

private fun JsonObject?.objects(key: String): List<JsonObject> =
    (this?.get(key) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

@Composable
internal fun ImportedRoutingProfileContent(
    name: String,
    profile: JsonObject?,
    contentPadding: PaddingValues,
    onOpenRouteSettings: () -> Unit,
) {
    val route = profile?.get("route") as? JsonObject
    val rules = route.objects("rules")
    val ruleSets = route.objects("rule_set")
    val groups = profile.objects("outbounds").filter { it.stringOrNull("type") in setOf("selector", "urltest") }
    val dns = profile?.get("dns") as? JsonObject
    val finalTag = route?.stringOrNull("final")?.takeIf(String::isNotBlank)
        ?: (profile.objects("outbounds") + profile.objects("endpoints")).firstOrNull()?.stringOrNull("tag").orEmpty()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "profile") {
            ProfileCard(
                title = stringResource(R.string.routing_imported_profile),
                detail = name + "\n" + stringResource(R.string.routing_imported_profile_summary),
            )
        }
        item(key = "settings") { RoutingSettingsEntryCard(onClick = onOpenRouteSettings) }
        if (profile == null) {
            item(key = "invalid") {
                Text(stringResource(R.string.routing_imported_profile_unavailable))
            }
        } else {
            item(key = "final") {
                ProfileCard(stringResource(R.string.routing_default_outbound), finalTag)
            }
            item(key = "rules-title") {
                Text(stringResource(R.string.routing_imported_rules, rules.size), style = MaterialTheme.typography.titleMedium)
            }
            itemsIndexed(rules, key = { index, _ -> "route-$index" }) { index, rule ->
                val action = rule.stringOrNull("action").orEmpty().ifBlank { "route" }
                val target = rule.stringOrNull("outbound").orEmpty()
                val title = "${index + 1}. $action" + if (target.isBlank()) "" else " → $target"
                ProfileCard(title, rule.toString())
            }
            item(key = "sets-title") {
                Text(stringResource(R.string.routing_imported_rule_sets, ruleSets.size), style = MaterialTheme.typography.titleMedium)
            }
            itemsIndexed(ruleSets, key = { index, _ -> "set-$index" }) { _, ruleSet ->
                val type = ruleSet.stringOrNull("type").orEmpty().ifBlank { "inline" }
                val format = ruleSet.stringOrNull("format").orEmpty()
                ProfileCard(ruleSet.stringOrNull("tag").orEmpty(), listOf(type, format, ruleSet.stringOrNull("update_interval").orEmpty()).filter(String::isNotBlank).joinToString(" · "))
            }
            item(key = "groups-title") {
                Text(stringResource(R.string.routing_imported_groups, groups.size), style = MaterialTheme.typography.titleMedium)
            }
            itemsIndexed(groups, key = { index, _ -> "group-$index" }) { _, group ->
                val members = (group["outbounds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                ProfileCard(group.stringOrNull("tag").orEmpty(), group.stringOrNull("type").orEmpty() + "\n" + members.joinToString(" · "))
            }
            item(key = "dns-title") {
                Text(stringResource(R.string.routing_imported_dns, dns.objects("servers").size, dns.objects("rules").size), style = MaterialTheme.typography.titleMedium)
            }
            itemsIndexed(dns.objects("servers"), key = { index, _ -> "dns-$index" }) { _, server ->
                ProfileCard(server.stringOrNull("tag").orEmpty(), server.stringOrNull("type").orEmpty())
            }
        }
    }
}

@Composable
private fun ProfileCard(title: String, detail: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            if (detail.isNotBlank()) {
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
