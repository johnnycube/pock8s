package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.feature.shell.picker.PickerContent
import io.github.johnnycube.pock8s.feature.shell.picker.PickerContents
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.feature.shell.picker.PickerValue
import io.github.johnnycube.pock8s.feature.shell.picker.SectionKind
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a screen reader hears of the pickers. */
class SpokenPickerTest {
    private fun shell(
        state: ShellState,
        size: ScreenshotSize = ScreenshotSize.COMPACT,
        block: DesktopComposeUiTest.() -> Unit,
    ) = ScreenshotMatrix.render(
        ScreenshotVariant(size, ScreenshotTheme.DARK),
        content = { ShellScreen(state, onIntent = {}) },
        block = block,
    )

    /**
     * Android leaves out what is scrolled out of view, so a row says its words itself: those of the texts in it are gone with
     * the text's line, and then it was "Button" alone. This reads the row without its children.
     */
    private fun DesktopComposeUiTest.own(tag: String): SemanticsConfiguration {
        onNodeWithTag(PickerTags.LIST).performScrollToNode(hasTestTag(tag))
        return onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config
    }

    private fun SemanticsConfiguration.words(): String? = getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

    private fun namespace(name: String) = PickerTags.row(SectionKind.ALL, PickerValue.Namespace(NamespaceScope.Named(name)))

    @Test
    fun `a row says its words itself and not only by what is drawn in it`() {
        ScreenshotSize.entries.forEach { size ->
            shell(ShellSamples.namespacePicker, size) {
                assertEquals("cert-manager", own(namespace("cert-manager")).words())
                assertEquals(
                    "All namespaces",
                    own(PickerTags.row(SectionKind.SCOPE, PickerValue.Namespace(NamespaceScope.All))).words(),
                )
                assertEquals("My access, payments", own(PickerTags.MY_ACCESS).words())
                assertEquals("Helm releases", own(PickerTags.HELM).words())
            }
            shell(ShellSamples.clusterPicker, size) {
                val row = own(PickerTags.row(SectionKind.ALL, PickerValue.Cluster(ShellHarness.STAGING.id)))
                assertEquals("STG, staging, Staging, ${ShellHarness.STAGING.endpoint.origin}", row.words())
            }
        }
    }

    /** What is drawn in the row is then silent, or it would be said twice. */
    @Test
    fun `a row's words are said once`() = shell(ShellSamples.namespacePicker) {
        val tag = namespace("cert-manager")
        own(tag)
        val row = onNodeWithTag(tag).fetchSemanticsNode()
        assertEquals("cert-manager", row.config.words())
    }

    @Test
    fun `only the current value says whether it is selected`() = shell(ShellSamples.namespacePicker) {
        assertEquals(true, own(namespace("payments")).getOrNull(SemanticsProperties.Selected))
        assertNull(own(namespace("shop")).getOrNull(SemanticsProperties.Selected))
    }

    @Test
    fun `the counter of restricted kinds says whether they are shown`() = shell(ShellSamples.kindPicker) {
        val closed = own(PickerTags.RESTRICTED)
        assertNotNull(closed.getOrNull(SemanticsActions.Expand))
        onNodeWithTag(PickerTags.RESTRICTED).performSemanticsAction(SemanticsActions.Expand)
        waitForIdle()
        assertNotNull(own(PickerTags.RESTRICTED).getOrNull(SemanticsActions.Collapse))
    }

    private fun choices(source: NamespaceSource, names: List<String> = listOf("payments")) = PickerContents.namespaces(
        NamespaceChoices(
            names = names,
            source = source,
            current = NamespaceScope.Named("payments"),
            previous = null,
            favourites = listOf("payments"),
            recents = emptyList(),
            manualEntry = false,
        ),
    )

    private fun DesktopComposeUiTest.said(): String {
        val texts = mutableListOf<String>()
        fun walk(node: androidx.compose.ui.semantics.SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { texts += it.text }
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.let { texts += it }
            node.children.forEach(::walk)
        }
        walk(onNodeWithTag(ShellTags.ROOT).fetchSemanticsNode())
        return texts.joinToString("; ")
    }

    private fun picker(content: PickerContent) = ShellSamples.listShown.copy(picker = content)

    @Test
    fun `the star names its row with every hidden character spelled out`() =
        shell(picker(choices(NamespaceSource.LISTED, listOf("pay\u202Ements")))) {
            val said = said()
            assertTrue("Add pay‹U+202E›ments to favourites" in said, said)
            assertTrue('\u202E' !in said, said)
        }

    /** A cluster-admin whose list was on its way read "Your permissions do not allow listing namespaces". */
    @Test
    fun `while the namespaces load the picker says so and nothing of permissions`() {
        shell(picker(choices(NamespaceSource.LOADING))) {
            val said = said()
            assertTrue("permissions" !in said, said)
            assertTrue("Loading the namespaces" in said, said)
            val favourite = PickerTags.row(SectionKind.FAVOURITES, PickerValue.Namespace(NamespaceScope.Named("payments")))
            assertEquals("payments", own(favourite).words(), "what is known can be chosen meanwhile")
        }
    }

    /** The list is read again and the cluster answers: nothing is unreachable. */
    @Test
    fun `while the namespaces load again the picker does not call the cluster unreachable`() =
        shell(picker(choices(NamespaceSource.STALE, listOf("payments", "shop")))) {
            val said = said()
            assertTrue("unreachable" !in said.lowercase(), said)
            assertTrue("Loading the namespaces" in said, said)
            own(namespace("shop"))
        }
}
