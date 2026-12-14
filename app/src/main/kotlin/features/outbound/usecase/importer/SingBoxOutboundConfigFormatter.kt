// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase.importer

import android.content.Context
import engine.singbox.config.parseSingBoxJson
import engine.singbox.plugin.PluginOutbounds
import engine.singbox.plugin.withoutXrayVlessExtensions
import engine.singbox.plugin.xrayOnlyVlessFeatures
import features.outbound.model.asOutboundConfig
import features.resources.runtime.skipsBundledCoreConfigCheck
import io.nekohasekai.libbox.Libbox
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import utils.stringOrNull

internal fun interface SingBoxOutboundConfigFormatter {
    fun format(outbound: JsonObject): JsonObject
}

private object LibboxSingBoxOutboundConfigFormatter : SingBoxOutboundConfigFormatter {
    override fun format(outbound: JsonObject): JsonObject {
        val formatted = Libbox.formatConfig(outbound.asOutboundConfig().toString()).value
        val entries = parseSingBoxJson(formatted)["outbounds"] as? JsonArray
        return requireNotNull(entries?.singleOrNull() as? JsonObject) {
            "Expected one formatted sing-box outbound"
        }
    }
}

/** A custom ROOT core may accept fields the bundled core rejects. */
internal object PassthroughSingBoxOutboundConfigFormatter : SingBoxOutboundConfigFormatter {
    override fun format(outbound: JsonObject): JsonObject = outbound
}

/** Plugin-only types and Xray VLESS extensions are handled before the core sees them. */
internal class PluginAwareSingBoxOutboundConfigFormatter(
    private val delegate: SingBoxOutboundConfigFormatter,
) : SingBoxOutboundConfigFormatter {
    override fun format(outbound: JsonObject): JsonObject =
        if (outbound.isPluginBackedOutbound()) outbound else delegate.format(outbound)
}

private fun JsonObject.isPluginBackedOutbound(): Boolean {
    val type = stringOrNull("type") ?: return false
    if (type == PluginOutbounds.vless.outboundType) {
        return xrayOnlyVlessFeatures().isNotEmpty() || withoutXrayVlessExtensions() != this
    }
    return PluginOutbounds.pluginOnly.any { it.outboundType == type }
}

internal fun Context.singBoxOutboundConfigFormatter(runMode: Int): SingBoxOutboundConfigFormatter =
    if (skipsBundledCoreConfigCheck(runMode)) {
        PassthroughSingBoxOutboundConfigFormatter
    } else {
        PluginAwareSingBoxOutboundConfigFormatter(LibboxSingBoxOutboundConfigFormatter)
    }
