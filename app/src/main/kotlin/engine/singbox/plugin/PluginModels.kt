// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.plugin

import java.io.File
import java.io.FileNotFoundException

/** Local listen address every plugin exposes its SOCKS inbound on. */
internal const val PluginSocksHost = "127.0.0.1"

/** SagerNet-era contract; husi and its plugins keep the same identifiers. */
internal object PluginContract {
    const val ActionNativePlugin = "io.nekohasekai.sagernet.plugin.ACTION_NATIVE_PLUGIN"
    const val MetadataKeyId = "io.nekohasekai.sagernet.plugin.id"
    const val MetadataKeyExecutablePath = "io.nekohasekai.sagernet.plugin.executable_path"
}

/** One installed plugin package the app can run. */
internal data class InstalledPlugin(
    val pluginId: String,
    val packageName: String,
    val versionName: String,
    val publisher: String,
    val executable: File,
)

/** Plugin requirement declared by an outbound type (see [PluginOutbounds]). */
internal data class PluginRequirement(
    val outboundType: String,
    val pluginId: String,
    val displayName: String,
    val downloadUrl: String,
    /** False when the plugin binary cannot hand sockets back (VPN needs mapping). */
    val canSelfProtect: Boolean = true,
)

/** [message] is user-facing: a start fails with it. */
internal class PluginNotFoundException(
    val requirement: PluginRequirement,
    message: String,
) : FileNotFoundException(message)

/** Latest release of the abox-plugin repository, which carries every plugin APK. */
internal const val AboxPluginReleases = "https://github.com/Asterisk4Magisk/abox-plugin/releases/latest"

/** Known plugin-backed outbound types, in display order. */
internal object PluginOutbounds {
    val mieru = PluginRequirement(
        outboundType = "mieru",
        pluginId = "mieru-plugin",
        displayName = "Mieru",
        downloadUrl = "https://github.com/xchacha20-poly1305/husi/releases?q=plugin-mieru",
    )
    val shadowQuic = PluginRequirement(
        outboundType = "shadowquic",
        pluginId = "shadowquic-plugin",
        displayName = "ShadowQUIC",
        downloadUrl = "https://github.com/xchacha20-poly1305/husi/releases?q=plugin-shadowquic",
    )
    val juicity = PluginRequirement(
        outboundType = "juicity",
        pluginId = "juicity-plugin",
        displayName = "Juicity",
        downloadUrl = "https://github.com/xchacha20-poly1305/husi/releases?q=plugin-juicity",
    )
    val sudoku = PluginRequirement(
        outboundType = "sudoku",
        pluginId = "sudoku-plugin",
        displayName = "Sudoku",
        downloadUrl = AboxPluginReleases,
    )
    val vless = PluginRequirement(
        outboundType = "vless",
        pluginId = "vless-plugin",
        displayName = "VLESS (Xray)",
        downloadUrl = AboxPluginReleases,
    )
    val hysteria2 = PluginRequirement(
        outboundType = "hysteria2",
        pluginId = "hysteria2-plugin",
        displayName = "Hysteria2",
        downloadUrl = "https://github.com/xchacha20-poly1305/husi/releases?q=plugin-hysteria2",
    )
    val naive = PluginRequirement(
        outboundType = "naive",
        pluginId = "naive-plugin",
        displayName = "NaiveProxy",
        downloadUrl = "https://github.com/klzgrad/naiveproxy/releases",
        // NaiveProxy has no protect-socket handoff, so its sockets must stay on
        // loopback and the core dials the real server.
        canSelfProtect = false,
    )

    /** Types that only exist as plugins. */
    val pluginOnly: List<PluginRequirement> = listOf(mieru, shadowQuic, juicity, sudoku)

    /** Types the core also implements and for which the user can enable a plugin. */
    val switchable: List<PluginRequirement> = listOf(hysteria2, naive)

    val all: List<PluginRequirement> = pluginOnly + vless + switchable

    /**
     * The plugin that serves [outboundType], or null when the core serves it.
     * [pluginProtocols] lists the enabled switchable implementations.
     * VLESS uses its plugin automatically for outbounds with Xray-only features.
     */
    fun requirementFor(
        outboundType: String,
        pluginProtocols: Collection<String>,
        requiresVlessPlugin: () -> Boolean,
    ): PluginRequirement? {
        if (outboundType == vless.outboundType) return vless.takeIf { requiresVlessPlugin() }
        return pluginOnly.firstOrNull { requirement -> requirement.outboundType == outboundType }
            ?: switchable.firstOrNull { requirement ->
                requirement.outboundType == outboundType && outboundType in pluginProtocols
            }
    }
}
