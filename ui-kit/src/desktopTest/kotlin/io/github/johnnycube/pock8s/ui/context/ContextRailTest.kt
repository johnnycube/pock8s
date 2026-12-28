package io.github.johnnycube.pock8s.ui.context

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ContextRailTest {
    private fun badge(code: String) = ClusterBadge(ClusterId("id-$code"), code, "cluster-$code", Environment.LAB, readOnly = false)

    /**
     * A tile is its cluster's or its kind's, not a place in the list that the next one moves into: one that goes above the
     * focused tile, as a cluster removed or a kind no longer pinned, leaves the focus where it was. As in poctos.
     */
    @Test
    fun theFocusStaysOnItsTileWhenOneAboveGoes() = runDesktopComposeUiTest(width = 400, height = 900) {
        var clusters by mutableStateOf(listOf("PRD", "STG", "LAB", "DEV").map(::badge))
        var kinds by mutableStateOf(
            listOf(
                KindBadge(GroupKind.POD, "po", "pods"),
                KindBadge(GroupKind.DEPLOYMENT, "deploy", "deployments"),
                KindBadge(GroupKind.NODE, "no", "nodes"),
            ),
        )
        setContent {
            Pock8sTheme(ThemeVariant.DARK) { ContextRail(ContextBarState(), RailState(clusters, kinds), ContextBarActions()) }
        }
        val lab = onNodeWithTag(ContextTags.railCluster("LAB"))
        lab.performSemanticsAction(SemanticsActions.RequestFocus)
        lab.assertIsFocused()
        clusters = clusters.drop(1)
        waitForIdle()
        lab.assertIsFocused()
        onNodeWithTag(ContextTags.railCluster("DEV")).assertIsNotFocused()

        val deploy = onNodeWithTag(ContextTags.railKind("deploy"))
        deploy.performSemanticsAction(SemanticsActions.RequestFocus)
        kinds = kinds.drop(1)
        waitForIdle()
        deploy.assertIsFocused()
    }

    /** At twice the font size "Clusters" went from edge to edge of the rail. */
    @Test
    fun theHeadingsStayInsideTheRailAtTwiceTheFont() = ScreenshotMatrix.renderWindow(400, 900, fontScale = 2f, content = {
        ContextRail(ContextBarState(), RailState(listOf(badge("DEMO")), emptyList()), ContextBarActions())
    }) {
        val heading = onNodeWithText("Clusters", useUnmergedTree = true)
        val bounds = heading.getUnclippedBoundsInRoot()
        assertTrue(bounds.left >= 8.dp && bounds.right <= Dimensions.RailWidth - 8.dp, "$bounds")
        assertTrue(heading.fetchSemanticsNode().size.width > 40, "and is there")
    }

    /** The mark is a word a screen reader hears first; a cluster that is not the demo has neither. */
    @Test
    fun theDemoClusterIsSaidInWords() = runDesktopComposeUiTest(width = 200, height = 800) {
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                ContextRail(
                    ContextBarState(),
                    RailState(listOf(badge("DEMO").copy(demo = true), badge("LAB")), emptyList()),
                    ContextBarActions(),
                )
            }
        }
        fun said(code: String) =
            onNodeWithTag(ContextTags.railCluster(code)).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue(said("DEMO").startsWith("Demo cluster DEMO "), said("DEMO"))
        assertTrue(said("LAB").startsWith("Cluster LAB "), said("LAB"))
        onAllNodesWithText("Demo", useUnmergedTree = true).assertCountEquals(1)
    }
}
