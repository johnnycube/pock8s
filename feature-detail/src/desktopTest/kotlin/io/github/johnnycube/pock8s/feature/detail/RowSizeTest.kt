package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.github.johnnycube.pock8s.feature.detail.yaml.yamlLineTag
import io.github.johnnycube.pock8s.ui.layout.LocalLargeRows
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The rows of a detail in the two sizes of the app's setting. */
@OptIn(ExperimentalTestApi::class)
class RowSizeTest {
    private fun shown(state: DetailState, large: Boolean, block: DesktopComposeUiTest.() -> Unit) = uiTest(compactLight) {
        setContent {
            Themed(compactLight) {
                CompositionLocalProvider(LocalLargeRows provides large) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) }
            }
        }
        waitForIdle()
        block()
    }

    private val SemanticsNodeInteraction.high: Dp get() = getUnclippedBoundsInRoot().height

    private fun rowOf(name: String) = SemanticsMatcher("the row of $name") { node ->
        val label = node.config.getOrNull(SemanticsActions.OnClick)?.label
        label in listOf("Describe $name", "Expand $name", "Collapse $name")
    }

    /** The row that a tap on describes or folds [name]. */
    private fun DesktopComposeUiTest.row(name: String): SemanticsNodeInteraction {
        val matcher = rowOf(name)
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(matcher)
        return onAllNodes(matcher).onFirst()
    }

    @Test
    fun withLargeRowsEveryRowThatTakesATapIsFortyEightHigh() = shown(DetailFixtures.deploymentOverview(), large = true) {
        for (name in ROWS) assertTrue(row(name).high >= 48.dp, "$name: ${row(name).high}")
    }

    /** A row is 23 dp high in this font; with the space between them the next one begins at least 24 dp further down. */
    @Test
    fun withCompactRowsTheNextRowIsTwentyFourFurtherDown() = shown(DetailFixtures.deploymentOverview(), large = false) {
        for (name in ROWS) assertTrue(row(name).high <= 47.dp, "$name: ${row(name).high}")
        for ((name, next) in NEIGHBOURS) {
            row(next)
            val from = onAllNodes(rowOf(name)).onFirst().getUnclippedBoundsInRoot().top
            val to = onAllNodes(rowOf(next)).onFirst().getUnclippedBoundsInRoot().top
            assertTrue(to - from >= 24.dp, "from $name to $next: ${to - from}")
        }
    }

    /** The mask and Show share the row with the key: they wrap there, and stand in the middle of it too. */
    @Test
    fun withLargeRowsAHiddenValuesRowIsFortyEightHigh() = shown(DetailFixtures.secretOverview(), large = true) {
        assertTrue(row("password").high >= 48.dp, "${row("password").high}")
    }

    @Test
    fun withLargeRowsOnlyYamlLinesThatFoldGrow() {
        fun heights(large: Boolean): List<Dp> {
            var heights = emptyList<Dp>()
            shown(DetailFixtures.deploymentYaml(), large) { heights = (0..4).map { onNodeWithTag(yamlLineTag(it)).high } }
            return heights
        }
        val compact = heights(false)
        val large = heights(true)
        assertEquals(1, compact.toSet().size, "all lines alike: $compact")
        val grown = large.filter { it != compact.first() }
        assertTrue(grown.isNotEmpty() && grown.size < large.size && grown.all { it >= 48.dp }, "$large")
    }

    private companion object {
        /** A metadata row, a condition, a branch and a value of the tree. */
        val ROWS = listOf("Namespace", "Available", "selector", "replicas")

        /** Two rows of the metadata, two conditions, and two of the tree, one under the other. */
        val NEIGHBOURS = listOf("UID" to "Resource version", "Available" to "Progressing", "replicas" to "selector")
    }
}
