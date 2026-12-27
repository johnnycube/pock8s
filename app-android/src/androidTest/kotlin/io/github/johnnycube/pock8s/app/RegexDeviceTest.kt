package io.github.johnnycube.pock8s.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.johnnycube.pock8s.descriptors.DescriptorEngine
import io.github.johnnycube.pock8s.descriptors.DescriptorLoadResult
import io.github.johnnycube.pock8s.descriptors.DescriptorLoader
import io.github.johnnycube.pock8s.descriptors.ObjectDocument
import io.github.johnnycube.pock8s.descriptors.PlanResult
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ResourceType
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The app's regexes on the device's engine. `java.util.regex` on Android is ICU's engine, which refuses patterns the
 * JDK takes: a bare `}` in `SecretSealing`'s placeholder pattern failed that object's class initialisation, so Apply
 * YAML crashed at the first paste, keystroke or opened file, while every JVM test passed. The JVM's
 * `AndroidRegexArchitectureTest` walks every regex literal by ICU's rules; this test runs them on the real engine, so the
 * next device run fails loudly instead of the app.
 *
 * Needs no PIN, no unlock and no cluster: `./gradlew :app-android:connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class RegexDeviceTest {
    private val loader = javaClass.classLoader

    @Test
    fun everyPatternTheAppShipsCompiles() {
        val refused = PATTERNS.mapNotNull { pattern ->
            runCatching { Regex(pattern) }.exceptionOrNull()?.let { "$pattern: ${it::class.simpleName} ${it.message}" }
        }
        assertEquals(emptyList(), refused)
    }

    /** The pattern of the crash matches here as on the JDK: the escaped braces are literals. */
    @Test
    fun thePlaceholderPatternMatchesAsOnTheJdk() {
        assertTrue(PLACEHOLDER in PATTERNS, "SecretSealing's pattern is in the list")
        val placeholder = Regex(PLACEHOLDER, RegexOption.DOT_MATCHES_ALL)
        listOf("\${DB_PASSWORD}", "$(cat /run/x)", "{{ .Values.password }}", "<password>", "%{pass}", "__PASSWORD__").forEach {
            assertTrue(placeholder.containsMatchIn(it), it)
        }
        listOf("FAKE-device-value", "pa}ss", "{{ half").forEach { assertFalse(placeholder.containsMatchIn(it), it) }
    }

    /** The classes of the manifest's path load: their regexes are compiled when the class is initialised. */
    @Test
    fun theManifestPathsObjectsLoad() {
        MANIFEST_PATH.forEach { name -> Class.forName(name, true, loader) }
    }

    /**
     * A small Secret manifest through `SecretSealing.seal`, the entry the gateway's `seal` takes for every paste, keystroke
     * and opened file (`SealManifest`); the object is internal to data-kube, so it is reached by name.
     */
    @Test
    fun aSecretManifestIsSealed() {
        val sealing = Class.forName(SECRET_SEALING, true, loader)
        val instance = sealing.getField("INSTANCE").get(null)
        val seal = sealing.methods.single { it.name == "seal" && it.parameterCount == 4 }
        val result = seal.invoke(instance, SECRET_MANIFEST, NONCE, 0, false)
        assertEquals("Sealed", result.javaClass.simpleName)
        val text = result.javaClass.getMethod("getText").invoke(result) as String
        assertFalse(VALUE in text, "the value left the text")
    }

    /** `ManifestChecks.check` on the read objects of a manifest, as the gateway's `read` calls it. */
    @Test
    fun aManifestIsChecked() {
        val texts = Class.forName(MANIFEST_TEXTS, true, loader)
        val textsInstance = texts.getField("INSTANCE").get(null)
        val stream = texts.methods.single { it.name == "decode" }.invoke(textsInstance, CONFIG_MANIFEST)
        assertEquals("Stream", stream.javaClass.simpleName)
        val objects = texts.methods.single { it.name == "objects" }.invoke(textsInstance, stream) as List<*>
        val checks = Class.forName(MANIFEST_CHECKS, true, loader)
        val check = checks.methods.single { it.name == "check" && it.parameterCount == 5 }
        val catalog = KindCatalog(
            listOf(ResourceType(GroupVersionKind(GroupKind.CONFIG_MAP, "v1"), "configmaps", namespaced = true, verbs = setOf("get"))),
        )
        val checked = check.invoke(checks.getField("INSTANCE").get(null), objects, catalog, "default", null, null) as List<*>
        assertEquals(1, checked.size)
    }

    /** A descriptor's `{{ now }}` rendered (`Templates`, whose pattern held a bare `}` as well). */
    @Test
    fun aDescriptorTemplateRenders() {
        val loaded = assertIs<DescriptorLoadResult.Loaded>(DescriptorLoader.load(DESCRIPTOR, DescriptorOrigin.BUILT_IN))
        val descriptor = loaded.descriptor
        val obj = ObjectDocument.parse(KUSTOMIZATION) ?: error("not an object")
        val planned = assertIs<PlanResult.Planned>(DescriptorEngine.plan(descriptor, descriptor.actions.single(), obj, NOW))
        assertTrue(NOW in planned.call.body.orEmpty(), planned.call.body)
    }

    private companion object {
        const val SECRET_SEALING = "io.github.johnnycube.pock8s.data.kube.SecretSealing"
        const val MANIFEST_TEXTS = "io.github.johnnycube.pock8s.data.kube.ManifestTexts"
        const val MANIFEST_CHECKS = "io.github.johnnycube.pock8s.data.kube.ManifestChecks"

        val MANIFEST_PATH = listOf(
            SECRET_SEALING,
            MANIFEST_TEXTS,
            MANIFEST_CHECKS,
            "io.github.johnnycube.pock8s.data.kube.EditTexts",
            "io.github.johnnycube.pock8s.domain.usecase.manifest.SealManifest",
            "io.github.johnnycube.pock8s.ui.yaml.MaskedTokens",
        )

        const val NONCE = "0123456789abcdef0123456789abcdef"
        const val VALUE = "FAKE-device-value"
        const val SECRET_MANIFEST = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\nstringData:\n  password: $VALUE\n"
        const val CONFIG_MANIFEST = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings\ndata:\n  mode: fast\n"
        const val NOW = "2026-12-13T10:00:00Z"

        const val PLACEHOLDER = """^\s*(\$\{[^\}]*\}|\$\([^)]*\)|\{\{.*\}\}|<[^<>]+>|%\{[^\}]*\}|__[A-Za-z0-9_.-]+__)\s*$"""

        const val DESCRIPTOR = """{"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
 "metadata": {"name": "device-kustomization"},
 "spec": {
   "match": {"group": "kustomize.toolkit.fluxcd.io", "kind": "Kustomization"},
   "actions": [
     {"id": "reconcile", "label": "Reconcile", "call": {"verb": "patch", "type": "merge"},
      "body": {"metadata": {"annotations": {"reconcile.fluxcd.io/requestedAt": "{{ now }}"}}}}]}}"""

        /** With a uid, as every object read from a server has one: the engine plans no patch for an object without it. */
        const val KUSTOMIZATION = """{"apiVersion": "kustomize.toolkit.fluxcd.io/v1", "kind": "Kustomization",
 "metadata": {"name": "apps", "namespace": "flux-system", "uid": "uid-apps"}}"""

        /** Every pattern of the code the app ships, as `AndroidRegexArchitectureTest` finds it; that test keeps it equal. */
        val PATTERNS = listOf(
            " {2,}",
            "(: |- )xmasked:([0-9]+|\\?)x\$",
            "([0-9]{1,9})(?: \\(([0-9smhdy]+) ago\\))?",
            "([0-9]{1,9})([smhdy])(?:([0-9]{1,9})([smhdy]))?",
            "([0-9]{1,9})/([0-9]{1,9})",
            "([A-Za-z0-9][-A-Za-z0-9_.]*)?[A-Za-z0-9]",
            "-----BEGIN ([A-Z0-9 ]+)-----([A-Za-z0-9+/=\\s]+)-----END \\1-----",
            "[-+]?(\\.?[0-9].*|0x.*|\\.inf|\\.nan)",
            "[0-9]+[smhdy](?:[0-9]+[smhdy])?",
            "[0-9a-f]{32}",
            "[1-9][0-9]{0,4}",
            "[A-Za-z0-9._~-]{1,63}",
            "[A-Za-z0-9_./@\$-][^:#\\n\\r\\t\"'\\\\]*(?<! )",
            "[\\s,]+",
            "[^.?!:;)\"'\\s] {2,}\\S",
            "[^a-z0-9]+",
            "[a-z0-9]([-a-z0-9.]*[a-z0-9])?",
            "[a-z0-9]([-a-z0-9]*[a-z0-9])?",
            "[a-z0-9]([-a-z0-9]*[a-z0-9])?(\\.[a-z0-9]([-a-z0-9]*[a-z0-9])?)*",
            "[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?",
            "[a-z]([-a-z0-9]*[a-z0-9])?",
            "[a-z_]{1,32}",
            "\\((?:[0-9]+[smhdy](?:[0-9]+[smhdy])?) ago\\)",
            "\\Qx\\E",
            "\\Qx\\E:[0-9]+\u27eb",
            "\\S+",
            "\\s+",
            "\\s/",
            "\\s{2,}",
            "\\{\\{\\s*([A-Za-z0-9_.-]*)\\s*\\}\\}",
            "^(0|[1-9][0-9]{0,18})\$",
            "^(0|[1-9][0-9]{0,2})\$",
            "^(0|[1-9][0-9]{0,5})([smhd])\$",
            "^(?:Secret \"(?:[^\"\\\\]|\\\\.)*\" is invalid: |\\Qx\\E)",
            "^(?:[a-z0-9.-]+(?: \"(?:[^\"\\\\]|\\\\.)*\")? is forbidden: |forbidden: )?(?:(?:\\Qx\\E)?User \"|user \"[^\n]*is attempting to grant RBAC permissions not currently held)",
            "^(?:[a-z0-9.-]+(?: \"(?:[^\"\\\\]|\\\\.)*\")? is forbidden: |forbidden: )?(?:admission webhook|ValidatingAdmissionPolicy)",
            "^(?:[a-z0-9.-]+(?: \"(?:[^\"\\\\]|\\\\.)*\")? is forbidden: |forbidden: )?(ValidatingAdmissionPolicy '[a-z0-9](?:[-a-z0-9.]{0,251}[a-z0-9])?'(?: with binding '[a-z0-9](?:[-a-z0-9.]{0,251}[a-z0-9])?')? denied request:|admission webhook \"[a-z0-9](?:[-a-z0-9.]{0,251}[a-z0-9])?\" denied the request:|failed to create typed patch object)",
            "^(?:[a-z0-9.-]+(?: \"(?:[^\"\\\\]|\\\\.)*\")? is forbidden: |forbidden: )?User \"(?:[^\"\\\\]|\\\\.)*\" cannot ([a-z]+) resource ",
            "^(?:[a-z0-9.-]+(?: \"(?:[^\"\\\\]|\\\\.)*\")? is forbidden: |forbidden: )?user \"[^\n]*\\Qx\\E",
            "^(dev|development|test|sandbox)\\d*\$",
            "^(prod|production|prd|live)\\d*\$",
            "^(stage|staging|stg|preprod|uat)\\d*\$",
            "^[-+]?(\\d[\\d_]*)(\\.\\d+)?([eE][-+]?\\d+)?\$|^0x[0-9a-fA-F]+\$|^[-+]?\\.(inf|Inf|INF)\$|^\\.(nan|NaN|NAN)\$",
            "^[0-9a-f]{64}\$",
            "^[1-9][0-9]{0,4}\$",
            "^[A-Z0-9]{2,4}\$",
            "^\\s*\\{\\s*\"kind\"\\s*:\\s*\"Table\"",
            "^[A-Za-z0-9./_-]+\$",
            "^[A-Za-z0-9]([A-Za-z0-9._:-]{0,251}[A-Za-z0-9])?\$",
            "^[a-z0-9.-]{1,63}\$",
            "^[a-z0-9]([-a-z0-9]*[a-z0-9])?\$",
            "^[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?\$",
            "^[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?\$",
            "^[a-z][a-z0-9-]{0,31}\$",
            "^[a-z][a-z0-9-]{0,62}\$",
            "^\\s*([-*]|\\d+\\.) ",
            "^\\s*(\\\$\\{[^\\}]*\\}|\\\$\\([^)]*\\)|\\{\\{.*\\}\\}|<[^<>]+>|%\\{[^\\}]*\\}|__[A-Za-z0-9_.-]+__)\\s*\$",
            "^admission webhook \"[a-z0-9](?:[-a-z0-9.]{0,251}[a-z0-9])?\" denied the request(?:: | without explanation\$)",
            "^more than [0-9]+ documents\$",
            "^v[0-9]+((alpha|beta)[0-9]+)?\$",
            "^\u27eamasked:([0-9a-f]{32}):(0|[1-9][0-9]{0,8})\u27eb\$",
            "admission webhook \"[a-z0-9](?:[-a-z0-9.]{0,251}[a-z0-9])?\" denied the request without explanation",
            "at offset (\\d+)",
            "x",
            "xmasked:[0-9a-f]{32}:(?:0|[1-9][0-9]{0,8})x",
        )
    }
}
