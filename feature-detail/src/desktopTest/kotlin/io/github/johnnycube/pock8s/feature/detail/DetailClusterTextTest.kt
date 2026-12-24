package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealBar
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealFixtures
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealModel
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealNotice
import io.github.johnnycube.pock8s.feature.detail.reveal.ValueProblem
import io.github.johnnycube.pock8s.feature.detail.reveal.ValueProblemText
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a cluster can put into a detail and must not break it: values that repeat where Kubernetes expects them once, keys that
 * look like a path, and a server's message with control and direction characters.
 */
@OptIn(ExperimentalTestApi::class)
class DetailClusterTextTest {
    private fun DesktopComposeUiTest.show(state: DetailState) =
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }

    private fun overview(change: OverviewModel.() -> OverviewModel): DetailState =
        DetailFixtures.deploymentOverview().let { it.copy(overview = checkNotNull(it.overview).change()) }

    @Test
    fun conditionsAndFinalizersThatRepeatAreAllShown() = uiTest(compactLight) {
        val condition = ConditionModel("Synced", "True", null, null, HealthState.HEALTHY)
        show(overview { copy(conditions = listOf(condition, condition), finalizers = listOf("example.com/a", "example.com/a")) })

        val list = onNodeWithTag(OVERVIEW_TAG)
        list.performScrollToNode(hasText("Synced"))
        assertEquals(2, onAllNodes(hasText("Synced")).fetchSemanticsNodes().size)
        list.performScrollToNode(hasText("example.com/a"))
        waitForIdle()
        assertEquals(2, onAllNodes(hasText("example.com/a")).fetchSemanticsNodes().size)
    }

    /** `a.b` beside `a` with a `b`, and a key `[0]` beside a list's first item: every line is its own, also when it folds. */
    @Test
    fun aKeyThatLooksLikeAPathIsItsOwnLine() = uiTest(compactLight) {
        val spec = FieldTree.lines(dotted)
        assertEquals(spec.size, spec.map { it.id }.toSet().size, "${spec.map { it.id }}")
        show(overview { copy(spec = spec) })

        val list = onNodeWithTag(OVERVIEW_TAG)
        list.performScrollToNode(hasText("nested"))
        onNodeWithText("dotted").assertIsDisplayed()
        onNodeWithText("nested").assertIsDisplayed()
    }

    private val dotted = Fixtures.fields(
        "a.b" to FieldNode.Text("dotted"),
        "a" to Fixtures.fields("b" to FieldNode.Text("nested")),
        "a\\.b" to FieldNode.Text("escaped"),
        "" to Fixtures.fields("c" to FieldNode.Text("under an empty key")),
        "c" to FieldNode.Text("beside it"),
        ".c" to FieldNode.Text("dot first"),
    )

    @Test
    fun containersAndEventsThatRepeatAreAllShown() = uiTest(compactLight) {
        val container = DetailFixtures.podOverview(DetailTab.CONTAINERS).let {
            it.copy(containers = it.containers.take(1) + it.containers.take(1))
        }
        val event = EventGroupModel("BackOff", EventType.WARNING, 1, null, "again")
        setContent {
            Themed(compactLight) {
                Column {
                    Box(Modifier.weight(1f)) {
                        DetailFixtures.Screen(container, ScreenshotSize.COMPACT)
                    }
                    Box(Modifier.weight(1f)) {
                        DetailFixtures.Screen(
                            DetailFixtures.deploymentEvents().copy(events = EventsTabState.Ready(listOf(event, event))),
                            ScreenshotSize.COMPACT,
                        )
                    }
                }
            }
        }
        assertEquals(2, onAllNodesWithTag(containerTag(container.containers.first().name)).fetchSemanticsNodes().size)
        assertEquals(2, onAllNodes(hasText("BackOff")).fetchSemanticsNodes().size)
    }

    @Test
    fun aServersMessageIsDrawnAsUntrustedTextWhereverADetailSaysIt() = uiTest(compactLight) {
        val failure = KubeFailure.Server(500, "no\u202Eway\u0007" + "x".repeat(100_000))
        setContent {
            Themed(compactLight) {
                Column {
                    RevealBar(RevealModel(notice = RevealNotice.Failed(failure)), "db", onHide = {})
                    ValueProblemText(RevealFixtures.PASSWORD, ValueProblem.Failed(failure))
                    DetailFixtures.Screen(
                        DetailFixtures.deploymentOverview().copy(message = DetailMessage.DrillFailed(failure)),
                        ScreenshotSize.COMPACT,
                    )
                }
            }
        }
        val said = onAllNodes(hasText("no‹U+202E›way‹U+0007›", substring = true)).fetchSemanticsNodes()
        assertEquals(3, said.size)
        assertTrue(said.all { it.config[SemanticsProperties.Text].joinToString().length < 10_000 }, "cut")
        val raw = SemanticsMatcher("has a raw control character") { node ->
            val texts = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            texts.any { '\u202E' in it }
        }
        assertEquals(0, onAllNodes(raw, useUnmergedTree = true).fetchSemanticsNodes().size)
        val announced = said.count { it.config.getOrNull(SemanticsProperties.LiveRegion) != null }
        assertEquals(2, announced, "the reveal's status and the message bar are announced")
    }

    @Test
    fun anObjectNeverLoadedDoesNotPromiseALastKnownState() = uiTest(compactLight) {
        show(DetailFixtures.unreachableWithoutData())
        onNodeWithText("Nothing was loaded yet", substring = true).assertIsDisplayed()
        assertEquals(0, onAllNodes(hasText("last known", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun aShownValueNoLongerReadsHidden() = uiTest(compactLight) {
        setContent { Themed(compactLight) { RevealFixtures.Screen(RevealFixtures.revealed(), ScreenshotSize.COMPACT) } }
        val row = hasTestTag(treeLineTag("other.data.password"))
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(row)
        val text = onNode(row).fetchSemanticsNode().config
        val words = text.getOrNull(SemanticsProperties.Text).orEmpty().joinToString() +
            text.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
        assertTrue("hidden" !in words.lowercase() && "shown" in words, words)
        assertTrue(onAllNodes(hasContentDescription("Value hidden", substring = true)).fetchSemanticsNodes().isNotEmpty(), "the others")
    }
}
