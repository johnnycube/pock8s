package io.github.johnnycube.pock8s.feature.detail.reveal

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.Fixtures.text
import io.github.johnnycube.pock8s.feature.detail.DetailFixtures
import io.github.johnnycube.pock8s.feature.detail.DetailHarness
import io.github.johnnycube.pock8s.feature.detail.DetailIntent
import io.github.johnnycube.pock8s.feature.detail.DetailScreen
import io.github.johnnycube.pock8s.feature.detail.DetailState
import io.github.johnnycube.pock8s.feature.detail.DetailViewModel
import io.github.johnnycube.pock8s.feature.detail.DetailViewState
import io.github.johnnycube.pock8s.feature.detail.yaml.rememberYamlViewerState
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.io.encoding.Base64

/**
 * A Secret whose values are shown, built by the real ViewModel over fakes. Every value is obviously test data
 * (`FAKE-…`); the hostile Secret's keys and values carry bidi overrides, zero-width and control characters.
 */
internal object RevealFixtures {
    const val UID = "uid-secret-db"

    fun key(vararg keys: String): ObjectPath = ObjectPath(keys.map(ObjectPath.Step::Key))

    val PASSWORD = key("data", "password")
    val CERT = key("data", "ca.crt")
    val CONFIG = key("data", "config.yaml")
    val TOKEN = key("data", "token")
    val USER = key("stringData", "user")

    val KAPP = key("metadata", "annotations", "kapp.k14s.io/original")
    val OWNER = key("metadata", "annotations", "example.com/owner")
    private val APPLIED = key("metadata", "annotations", SecretMasking.LAST_APPLIED)

    /** Values as stored: `data` in base64, `stringData` as text. */
    val values: Map<ObjectPath, String> = mapOf(
        PASSWORD to b64("FAKE-test-password"),
        CERT to "//79/A==",
        CONFIG to b64("FAKE: test-only\nlevel: \"not a real secret\"\n"),
        TOKEN to b64("FAKE-test-token-0000"),
        USER to "FAKE-test-user",
    )

    /** [values] and three annotations: kapp's copy of the Secret, kubectl's, and one of no known tool. */
    val annotated: Map<ObjectPath, String> = values + mapOf(
        KAPP to "{\"data\":{\"password\":\"FAKE-kapp-copy\"}}",
        APPLIED to "{\"data\":{\"password\":\"FAKE-kubectl-copy\"}}",
        OWNER to "FAKE-test-owner",
    )

    fun b64(text: String): String = Base64.Default.encode(text.encodeToByteArray())

    /** The Secret as the page read it: [stored] by path. */
    fun detail(stored: Map<ObjectPath, String> = values, uid: String = UID, version: String = "9"): ObjectDetail {
        fun section(name: String) = FieldNode.Fields(
            stored.filterKeys { (it.steps.first() as ObjectPath.Step.Key).name == name }
                .map { (path, value) -> Field((path.steps.last() as ObjectPath.Step.Key).name, text(value)) },
        )
        val annotations = section("metadata")
        return Fixtures.secretDetail().copy(
            uid = uid,
            resourceVersion = version,
            annotations = annotations.entries.associate { it.name to (it.value as FieldNode.Text).value },
            content = fields(
                "metadata" to fields("name" to text("db"), "annotations" to annotations),
                "type" to text("Opaque"),
                "data" to section("data"),
                "stringData" to section("stringData"),
            ),
        )
    }

    /**
     * The overview after one passed verification and a Show on each of [shown], then [after]. [stored] is what the
     * cluster holds, [page] what the page read.
     */
    fun revealed(
        shown: List<ObjectPath> = listOf(PASSWORD, CERT, CONFIG, USER),
        stored: Map<ObjectPath, String> = values,
        page: Map<ObjectPath, String> = stored,
        after: DetailViewModel.(DetailHarness) -> Unit = {},
    ): DetailState {
        var harness: DetailHarness? = null
        return DetailFixtures.state(
            DetailHarness.secret,
            act = {
                shown.forEach { onIntent(DetailIntent.ShowValue(it)) }
                after(harness!!)
            },
        ) {
            harness = this
            secretValues.uid = UID
            secretValues.values.putAll(stored)
            obj(DetailHarness.secret).value = ObjectState.Ready(detail(page))
        }
    }

    /** The live ViewModel over a Secret with [stored], for tests that tap. */
    fun live(stored: Map<ObjectPath, String> = values): DetailFixtures.Live = DetailFixtures.Live(DetailHarness.secret) {
        secretValues.uid = UID
        secretValues.values.putAll(stored)
        obj(DetailHarness.secret).value = ObjectState.Ready(detail(stored))
    }

    /** Keys and values that try to reorder, hide or control what is drawn. */
    val hostile: Map<ObjectPath, String> = mapOf(
        key("data", "pass‮word") to b64("FAKE-‮test-reversed"),
        key("data", "​zero-width") to b64("FAKE-\u001B[31mred\u001B[0m-test"),
        key("data", "crlf") to b64("FAKE-test-line-one\r\nFAKE-test-line-two"),
        key("stringData", "nul") to "FAKE-test\u0000after-nul",
    )

    /** More than the 16 KiB a screen draws. */
    val large: Map<ObjectPath, String> = mapOf(key("data", "bundle") to b64("FAKE-test-bundle-line\n".repeat(1200)))

    /**
     * The detail scrolled to its Data section: on one column it comes after the summary ([SUMMARY_ITEMS]), on two columns
     * the trees start their own column.
     */
    @Composable
    fun Screen(
        state: DetailState,
        size: ScreenshotSize,
        onIntent: (DetailIntent) -> Unit = {},
        onCopySecret: (String) -> Boolean = { true },
        atSummary: Boolean = false,
    ) {
        val twoColumns = size == ScreenshotSize.EXPANDED
        val yaml = rememberYamlViewerState()
        val view = remember { DetailViewState(LazyListState(if (twoColumns || atSummary) 0 else SUMMARY_ITEMS), LazyListState(0), yaml) }
        val compact = size == ScreenshotSize.COMPACT
        DetailScreen(
            state,
            onIntent,
            onBack = if (compact) ({}) else null,
            onClose = if (compact) null else ({}),
            view = view,
            onCopySecret = onCopySecret,
        )
    }

    /** Actions, the metadata's title and body, the conditions' title and "none", the labels' and annotations' toggles. */
    private const val SUMMARY_ITEMS = 7
}
