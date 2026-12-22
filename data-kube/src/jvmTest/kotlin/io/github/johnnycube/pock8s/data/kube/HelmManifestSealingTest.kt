package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.fail

/**
 * Review A10, item 5: the real seal on the manifests Helm 3.22.2 and Helm 4.3.3 stored for the fixture chart of
 * `data-helm` (`src/jvmTest/resources/helm`, the same release decoded): a leading `---`, `# Source:` comments, a blank
 * document between Helm 4's, a Secret with `data` and `stringData`. Every value of the Secret becomes a token, the rest
 * stays; and the limits of the seal ([ManifestTexts.MAX_TEXT_BYTES], [ManifestTexts.MAX_OBJECTS]) withhold a larger chart.
 */
class HelmManifestSealingTest {
    private fun manifest(name: String): String =
        requireNotNull(HelmManifestSealingTest::class.java.getResource("/helm/$name.manifest.yaml")).readText()

    private fun sealed(text: String): SecretSealing.Result.Sealed = when (val result = SecretSealing.seal(text, NONCE)) {
        is SecretSealing.Result.Sealed -> result
        else -> fail("$result")
    }

    @Test
    fun theManifestsOfHelm3AndHelm4AreSealedWhole() {
        for ((name, value) in listOf("h3-v1" to V1, "h3-v2" to V2, "h4-v1" to V1, "h4-v2" to V2)) {
            val text = manifest(name)
            assertContains(text, "# Source: a10demo/templates/secret.yaml", message = name)
            assertContains(text, value, message = "$name holds the value in clear before the seal")

            val sealed = sealed(text)

            assertEquals(
                listOf(ObjectPath.of("data", "password"), ObjectPath.of("stringData", "token")),
                sealed.values.map { it.path },
                name,
            )
            assertFalse(value in sealed.text, "$name: no value of the Secret is left")
            assertFalse(value.encodeToByteArray().let(kotlin.io.encoding.Base64.Default::encode) in sealed.text, name)
            assertContains(sealed.text, EditTexts.token(NONCE, 0))
            assertContains(sealed.text, EditTexts.token(NONCE, 1))
            assertContains(sealed.text, "# Source: a10demo/templates/configmap.yaml", message = "comments stay")
            assertContains(sealed.text, "  greeting: \"", message = "$name: a ConfigMap is not sealed")
            assertFalse(value in sealed.toString())
        }
        assertContains(manifest("h4-v1"), "\n\n---\n", message = "Helm 4 puts a blank line between documents")
    }

    @Test
    fun aBlankDocumentAndALeadingSeparatorChangeNothing() {
        val text = "---\n---\n# Source: x\n\n" + manifest("h3-v2") + "---\n# Source: a10demo/templates/empty.yaml\n"
        assertEquals(2, sealed(text).values.size)
    }

    /**
     * What the seal's limits mean for a large chart: a manifest above 512 KiB or of more than 100 documents is withheld
     * whole, not shown in part (docs/spec.md, "Helm releases"). Not raised now: a chart that large is shown without its
     * manifest, with the reason.
     */
    @Test
    fun aChartBeyondTheSealsLimitsIsWithheldWhole() {
        val documents = List(ManifestTexts.MAX_OBJECTS + 1) { index ->
            "---\n# Source: big/templates/cm.yaml\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: cm-$index\n"
        }.joinToString("")
        val many = SecretSealing.seal(manifest("h3-v2") + documents, NONCE)
        assertEquals(ManifestProblem.Kind.TOO_MANY_DOCUMENTS, assertIs<SecretSealing.Result.Refused>(many).problem.kind)

        val padding = "# " + "x".repeat(1000) + "\n"
        val large = manifest("h3-v2") + padding.repeat(ManifestTexts.MAX_TEXT_BYTES / padding.length + 1)
        val refused = assertIs<SecretSealing.Result.Refused>(SecretSealing.seal(large, NONCE))
        assertEquals(ManifestProblem.Kind.TOO_LARGE, refused.problem.kind)
        assertFalse(V2 in refused.toString())
    }

    private companion object {
        const val NONCE = "0123456789abcdef0123456789abcdef"

        /** The fixtures' values (made up), in clear in `stringData` and base64 in `data`. */
        const val V1 = "fixture-user-value-not-real"
        const val V2 = "fixture-user-value-two"
    }
}
