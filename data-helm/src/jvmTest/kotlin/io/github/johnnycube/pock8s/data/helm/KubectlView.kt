package io.github.johnnycube.pock8s.data.helm

import io.github.johnnycube.pock8s.domain.testing.LiveClusterGuard
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.TimeUnit

/** What `kubectl config view -o json` says about a context, for [LiveClusterGuard]: this module has no reader of kubeconfigs. */
internal object KubectlView {
    private const val TIMEOUT_SECONDS = 60L

    /** The kubeconfig [path] as [kubectl] prints it: its answer alone, without the warnings it writes beside it. */
    fun json(path: String, kubectl: List<String> = listOf("kubectl")): String {
        val process = ProcessBuilder(kubectl + listOf("--kubeconfig", path, "config", "view", "-o", "json"))
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) { "kubectl config view did not end" }
        check(process.exitValue() == 0) { "kubectl config view failed" }
        return output
    }

    /** Null when the context, its cluster or its user is missing or there twice. */
    fun target(json: String, context: String): LiveClusterGuard.Target? {
        val config = Json.parseToJsonElement(json).jsonObject
        val entry = config.entry("contexts", "context", context) ?: return null
        val cluster = config.entry("clusters", "cluster", entry.text("cluster")) ?: return null
        val user = config.entry("users", "user", entry.text("user")) ?: return null
        return LiveClusterGuard.Target(
            server = cluster.text("server").orEmpty(),
            proxied = cluster.has("proxy-url"),
            plugin = user.has("exec") || user.has("auth-provider"),
        )
    }

    private fun JsonObject.entry(list: String, kind: String, name: String?): JsonObject? = (this[list] as? JsonArray).orEmpty()
        .map { it.jsonObject }
        .singleOrNull { it.text("name") == name && name != null }
        ?.get(kind) as? JsonObject

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.has(key: String): Boolean = this[key].let { it != null && it != JsonNull }
}
