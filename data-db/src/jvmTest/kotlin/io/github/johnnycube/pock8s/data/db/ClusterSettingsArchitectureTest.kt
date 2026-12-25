package io.github.johnnycube.pock8s.data.db

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The rules of the settings document that no type holds, over the main sources: which members it has, that none is secret,
 * that its text is measured before it is parsed, and who may write it. A setting that needs re-authentication is not one of
 * these: it stays outside the document, or is written by a use case that takes the proof. Lists of words, not proofs.
 */
class ClusterSettingsArchitectureTest {
    private val root = File(".").canonicalFile.let { if (it.name == "data-db") it.parentFile else it }

    private val sources: Map<String, String> = root.listFiles().orEmpty()
        .filter { it.name != "domain-testing" }.map { it.resolve("src") }.filter { it.isDirectory }
        .flatMap { src -> src.listFiles().orEmpty().filter { it.name == "main" || it.name.endsWith("Main") } }
        .flatMap { it.walkTopDown().filter { file -> file.isFile && file.extension == "kt" } }
        .associate { it.relativeTo(root).invariantSeparatorsPath to it.readText() }

    private val codec = sources.getValue("$DB/ClusterSettingsCodec.kt")
    private val model = sources.getValue("$DOMAIN/model/ClusterSettings.kt")

    @Test
    fun `the members of the document are these and none names a secret or an address`() {
        val names = Regex("""const val [A-Z_]+ = "([^"]+)"""").findAll(codec).map { it.groupValues[1] }.toList()
        val expected = listOf(
            "version", "metrics", "mode", "endpoint", "namespace", "service", "port", "pathPrefix", "dismissedWarning",
            "confirmation", "hold",
        )
        assertEquals(expected, names)
        val secret = listOf("token", "password", "secret", "credential", "bearer", "cert", "key", "auth", "header", "url", "host")
        assertEquals(emptyList(), names.filter { name -> secret.any { it in name.lowercase() } })
        val credentials = Regex("""import .*(Credential|AuthRef|Vault|Token|Oidc|kubekmp).*""")
        for (text in listOf(codec, model)) assertEquals(emptyList(), credentials.findAll(text).map { it.value }.toList())
    }

    @Test
    fun `the text is measured before it is parsed and no message of the parser is kept`() {
        val parsers = sources.filterKeys { it.startsWith("data-db/") }.filterValues { "parseToJsonElement" in it }
        assertEquals(setOf("$DB/ClusterSettingsCodec.kt"), parsers.keys)
        assertEquals(1, Regex("parseToJsonElement").findAll(codec).count())
        assertTrue(codec.indexOf("JsonShape.within(") in 0 until codec.indexOf("Json.parseToJsonElement"))
        assertTrue(Regex("""\.(message|localizedMessage|cause)\b""").find(codec) == null)
    }

    @Test
    fun `only these use cases change the document`() {
        val holders = sources.filterValues { Regex("""\bClusterSettingsStore\b""").containsMatchIn(it) }.keys
        assertEquals(WRITERS + READERS + setOf("$DOMAIN/port/PrometheusPorts.kt", "$DB/SqlClusterSettingsStore.kt", APP), holders)
        for (path in READERS + APP) assertTrue(Regex("""\b(settings|store)\w*\.update\b""").find(sources.getValue(path)) == null, path)
        for (path in WRITERS) assertTrue("ReauthProof" !in sources.getValue(path), "$path: a proof needs a use case of its own")
    }

    private companion object {
        const val DB = "data-db/src/commonMain/kotlin/io/github/johnnycube/pock8s/data/db"
        const val DOMAIN = "domain/src/commonMain/kotlin/io/github/johnnycube/pock8s/domain"
        const val APP = "app-android/src/main/kotlin/io/github/johnnycube/pock8s/app/AppGraph.kt"
        val WRITERS = setOf(
            "$DOMAIN/usecase/prometheus/PrometheusSettings.kt",
            "$DOMAIN/usecase/write/ConfirmationSettings.kt",
        )
        val READERS = setOf(
            "$DOMAIN/usecase/prometheus/ObservePrometheus.kt",
            "$DOMAIN/usecase/prometheus/PrometheusDetections.kt",
            "$DOMAIN/usecase/write/PlanWrite.kt",
        )
    }
}
