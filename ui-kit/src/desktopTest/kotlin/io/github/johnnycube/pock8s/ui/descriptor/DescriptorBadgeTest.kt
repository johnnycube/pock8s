package io.github.johnnycube.pock8s.ui.descriptor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.descriptor.BrokenDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DescriptorBadgeTest {
    private val kustomization = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")

    private fun entry(
        origin: DescriptorOrigin,
        name: String,
        source: String,
        replaces: String? = null,
        versions: Set<String> = emptySet(),
    ) =
        ComfortEntry(
            kind = kustomization,
            name = name,
            origin = origin,
            source = source,
            versions = versions,
            replacesBuiltIn = replaces,
            aliases = emptyList(),
            columns = emptyList(),
            sections = emptyList(),
            actions = emptyList(),
            inertActions = emptyList(),
        )

    private val builtIn = KindComfort.Applied(entry(DescriptorOrigin.BUILT_IN, "flux-kustomization", "flux pack"))
    private val yours = KindComfort.Applied(
        entry(DescriptorOrigin.USER, "my-kustomization", "kustomization.yaml", replaces = "flux-kustomization"),
    )
    private val broken = KindComfort.Broken(
        BrokenDescriptor(
            origin = DescriptorOrigin.USER,
            source = "kustomization.yaml",
            document = 0,
            name = "my-kustomization",
            kind = kustomization,
            problem = DescriptorProblem(
                DescriptorProblem.Code.UNKNOWN_VALUE,
                "spec.columns[1].as",
                12,
                listOf("text, status, flag, age, number"),
            ),
        ),
    )
    private val mismatch = KindComfort.Mismatch(
        entry(DescriptorOrigin.BUILT_IN, "flux-kustomization", "flux pack", versions = setOf("v1beta2", "v1beta1")),
        served = "v1",
    )

    @Test
    fun everyStateOfADescriptor() = ScreenshotMatrix.capture("descriptor-badge", height = 420) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            DescriptorBadge(builtIn)
            DescriptorBadge(yours)
            DescriptorBadge(broken)
            DescriptorBadge(mismatch)
            DescriptorBadge(KindComfort.None)
        }
    }

    /** A screen reader hears the state in words: in use, broken, other versions. Nothing at all for no descriptor. */
    @Test
    fun theStateIsSaidInWords() {
        val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
        val expected = listOf(
            builtIn to "Descriptor",
            yours to "Descriptor",
            broken to "Descriptor not used, broken:",
            mismatch to "Descriptor not used, other versions:",
        )
        for ((comfort, word) in expected) {
            ScreenshotMatrix.render(compact, content = { _ -> DescriptorBadge(comfort) }) {
                val states = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
                    .fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.StateDescription) }
                assertEquals(listOf(word), states, "$comfort")
            }
        }
        ScreenshotMatrix.render(compact, content = { _ -> DescriptorBadge(KindComfort.None) }) {
            val said = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes() +
                onAllNodes(
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes()
            assertTrue(said.isEmpty(), "$said")
        }
    }

    /** A broken or mismatched descriptor always says the generic view is shown, on a line of its own (A1 review, L2). */
    @Test
    fun aDescriptorNotInUseSaysTheGenericViewIsShown() {
        val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
        val long = KindComfort.Broken(
            broken.descriptor.copy(
                problem = DescriptorProblem(DescriptorProblem.Code.UNKNOWN_FIELD, "x".repeat(300), 1, listOf("y".repeat(300))),
            ),
        )
        for (comfort in listOf(broken, mismatch, long)) {
            ScreenshotMatrix.render(compact, content = { _ -> DescriptorBadge(comfort) }) {
                onNode(hasText("The generic view is shown."), useUnmergedTree = true).assertIsDisplayed()
            }
        }
        for (comfort in listOf(builtIn, yours)) {
            ScreenshotMatrix.render(compact, content = { _ -> DescriptorBadge(comfort) }) {
                assertTrue(onAllNodes(hasText("The generic view is shown."), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            }
        }
    }

    /** A problem's text is a file's words: a bidi override shows as a visible mark, never turns the line around. */
    @Test
    fun aProblemsWordsAreShownAsUntrustedText() {
        val hostile = KindComfort.Broken(
            (broken.descriptor).copy(
                source = "evil\u202Eyaml.txt",
                problem = DescriptorProblem(
                    DescriptorProblem.Code.MUST_BE_FOUND,
                    "kind",
                    3,
                    listOf("ResourceDescriptor", "is \u202Eunknown"),
                ),
            ),
        )
        val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
        ScreenshotMatrix.render(compact, content = { _ -> DescriptorBadge(hostile) }) {
            val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
                .fetchSemanticsNodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            assertTrue(texts.none { "\u202E" in it }, "$texts")
        }
    }

    /** M6-4 review item 1: a user's file is matched by its whole hash and shown by its first 16 digits. */
    @Test
    fun aUsersFileIsShownByTheFirstSixteenDigitsOfItsHash() {
        val hash = "0123456789abcdef" + "f".repeat(48)
        assertEquals("sha256:0123456789abcdef", sourceText("sha256:$hash"))
        assertEquals("flux", sourceText("flux"))
        assertEquals("sha256:short", sourceText("sha256:short"))
    }
}
