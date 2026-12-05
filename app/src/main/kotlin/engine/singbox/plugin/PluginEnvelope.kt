// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package engine.singbox.plugin

import android.content.Context
import app.modes.isRootRunMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import utils.writeAtomically
import java.io.File

/**
 * The envelope the core reads beside its config: the VPN service on every start
 * and reload, the ROOT core through `-c`. A reload therefore always runs the
 * plugin set compiled with the config it reloads.
 */
internal const val PluginEnvelopeFileName = "plugin.json"

/**
 * VPN and ROOT keep separate plugin directories: a ROOT core writes root-owned
 * files there, which the VPN core could not replace.
 */
internal fun Context.pluginTarget(runMode: Int): PluginTarget {
    val root = runMode.isRootRunMode()
    val directory = File(noBackupFilesDir, if (root) "plugin-root" else "plugin-vpn")
    return PluginTarget(
        workingDir = directory.absolutePath,
        protectPath = if (root) null else File(directory, "protect.sock").absolutePath,
    )
}

/**
 * Builds the envelope for [plans]; empty when there are none. A plugin that is
 * not installed fails here, before anything is published, instead of leaving
 * an outbound that can never connect.
 */
internal fun Context.buildPluginEnvelope(plans: List<PluginOutboundPlan>, target: PluginTarget): String {
    if (plans.isEmpty()) return ""
    val plugins = PluginRegistry.resolve(this, plans.map(PluginOutboundPlan::requirement))
    val envelope = buildJsonObject {
        put("workingDir", target.workingDir)
        target.protectPath?.let { path ->
            put("protectPath", path)
            put("verifyPeer", true)
        }
        put("plugins", buildPluginProcesses(plans, plugins))
    }
    // The core owns the files; the app process only provides the directory.
    File(target.workingDir).mkdirs()
    return envelope.toString()
}

internal fun buildPluginProcesses(
    plans: List<PluginOutboundPlan>,
    plugins: Map<String, InstalledPlugin>,
): JsonArray = buildJsonArray {
    val batchedRequirements = setOf(PluginOutbounds.vless, PluginOutbounds.sudoku, PluginOutbounds.shadowQuic, PluginOutbounds.naive)
    val batches = plans.filter { it.requirement in batchedRequirements }
        .groupBy { it.requirement.pluginId }.toMutableMap()
    plans.forEach { plan ->
        val id = plan.requirement.pluginId
        val executable = plugins.getValue(id).executable
        if (plan.requirement !in batchedRequirements) {
            addPluginProcess("$id-${plan.socksPort}", executable, plan.commandArguments, plan.environment, plan.files)
            return@forEach
        }
        val batch = batches.remove(id) ?: return@forEach
        // Each plan appends its config after any per-node certificate files.
        val configs = batch.map { Json.parseToJsonElement(it.files.last().content).jsonObject }
        when (plan.requirement) {
            PluginOutbounds.shadowQuic -> {
                val config = buildJsonObject {
                    put("inbounds", JsonArray(configs.map { it.getValue("inbound") }))
                    put("outbounds", JsonArray(configs.map { it.getValue("outbound") }))
                    put("log-level", configs.first().getValue("log-level"))
                }
                val certificates = batch.flatMap { it.files.dropLast(1) }
                val file = PluginFile("$id-batch.yaml", config.toString())
                addPluginProcess(id, executable, listOf("-c", $$"${file:$${file.name}}"), emptyMap(), certificates + file)
            }

            PluginOutbounds.naive -> addNaiveProcesses(id, executable, configs)

            else -> {
                val config = buildJsonObject { put("proxies", JsonArray(configs)) }
                val fileName = "$id-batch.json"
                addPluginProcess(
                    id,
                    executable,
                    listOf("-c", $$"${file:$$fileName}"),
                    emptyMap(),
                    listOf(PluginFile(fileName, config.toString())),
                )
            }
        }
    }
}

private fun JsonArrayBuilder.addNaiveProcesses(id: String, executable: File, configs: List<JsonObject>) {
    val perProxyFields = setOf("listen", "proxy", "host-resolver-rules")
    val groups = configs.groupBy { config -> config.filterKeys { it !in perProxyFields } }
    groups.entries.forEachIndexed { index, (settings, group) ->
        val config = buildJsonObject {
            settings.forEach { (key, value) -> put(key, value) }
            put("listen", JsonArray(group.map { it.getValue("listen") }))
            put("proxy", JsonArray(group.map { it.getValue("proxy") }))
            // Every rule maps its upstream host to the same BOX loopback address.
            val resolverRules = group.map { it.getValue("host-resolver-rules").jsonPrimitive.content }
            put("host-resolver-rules", resolverRules.distinct().joinToString(", "))
        }
        val name = "$id-${index + 1}"
        val fileName = "$name-batch.json"
        addPluginProcess(name, executable, listOf($$"${file:$$fileName}"), emptyMap(), listOf(PluginFile(fileName, config.toString())))
    }
}

private fun JsonArrayBuilder.addPluginProcess(
    name: String,
    executable: File,
    arguments: List<String>,
    environment: Map<String, String>,
    files: List<PluginFile>,
) {
    addJsonObject {
        put("name", name)
        putJsonArray("command") {
            add(executable.absolutePath)
            arguments.forEach(::add)
        }
        putJsonObject("environment") {
            environment.forEach { (key, value) -> put(key, value) }
        }
        putJsonArray("files") {
            files.forEach { file ->
                addJsonObject {
                    put("name", file.name)
                    put("content", file.content)
                }
            }
        }
    }
}

/** Writes the envelope beside the config, or removes it when there is none. */
internal fun publishPluginEnvelope(configDirectory: File, content: String) {
    val envelope = File(configDirectory, PluginEnvelopeFileName)
    if (content.isEmpty()) {
        envelope.delete()
        return
    }
    writeAtomically(envelope) { output -> output.write(content.toByteArray(Charsets.UTF_8)) }
}
