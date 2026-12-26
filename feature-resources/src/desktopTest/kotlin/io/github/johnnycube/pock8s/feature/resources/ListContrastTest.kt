package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.ui.testing.AtPhoneDensity
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.TEXT_CONTRAST
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.assertFadedWhileLoading
import io.github.johnnycube.pock8s.ui.testing.drawnContrast
import io.github.johnnycube.pock8s.ui.testing.drawnTextContrasts
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What a list says in muted words is still readable: measured as drawn, in every theme. The one exception is deliberate:
 * the rows of the namespace just left are faded below 4.5:1 while the new one loads, because they are about to be replaced
 * and must not pass for the new one's. They take no tap and no focus, and the bar and a screen reader say that it loads
 * ([assertFadedWhileLoading]).
 */
@OptIn(ExperimentalTestApi::class)
class ListContrastTest {
    @Test
    fun theLastKnownRowsOfAnUnreachableClusterAreReadable() {
        val state = ListFixtures.unreachable()
        for (size in listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
            state.rows.take(3).forEach { row -> assertReadable(state, hasTestTag(rowTag(row.key)), size) }
        }
    }

    @Test
    fun theRowsOfTheNamespaceBeforeAreFadedUnderTheBar() {
        val state =
            ResourceListState(
                clusterId = ListFixtures.lab,
                kindLabel = "pods",
                scope = NamespaceScope.Named("kube-system"),
                cluster = "LAB",
                now = ListFixtures.now,
            )
        for (size in listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
            everyTheme(state, size, previous = ListFixtures.ready()) { theme ->
                assertFadedWhileLoading(theme, hasTestTag(LIST_STALE_TAG), "Loading pods in kube-system")
            }
        }
    }

    /** What an action is that the cluster denies, with the permission it needs under it. */
    @Test
    fun aDeniedActionOfTheSheetIsReadable() =
        assertReadable(ListFixtures.withSheetOf(AccessRoles.narrow), hasTestTag(ACTION_SHEET_TAG), ScreenshotSize.COMPACT)

    /** The selector a drill brought along is no control, but it says which rows these are. */
    @Test
    fun theSelectorOfADrillIsReadable() {
        val state = ListFixtures.ready().let { it.copy(filter = it.filter.copy(routeSelector = "app=web")) }
        everyTheme(state, ScreenshotSize.COMPACT) { theme ->
            val ratio = onNode(hasText("app=web", substring = true), useUnmergedTree = true).drawnContrast()
            assertTrue(ratio >= TEXT_CONTRAST, "$theme: $ratio")
        }
    }

    private fun assertReadable(
        state: ResourceListState,
        within: SemanticsMatcher,
        size: ScreenshotSize,
    ) = everyTheme(state, size) { theme ->
        val lines = drawnTextContrasts(within)
        assertTrue(lines.isNotEmpty(), "no text found")
        val faint = lines.filterValues { it < TEXT_CONTRAST }
        assertTrue(faint.isEmpty(), "$theme, $size: below $TEXT_CONTRAST:1: $faint")
    }

    private fun everyTheme(
        state: ResourceListState,
        size: ScreenshotSize,
        previous: ResourceListState? = null,
        block: DesktopComposeUiTest.(ScreenshotTheme) -> Unit,
    ) = ScreenshotTheme.entries.forEach { theme ->
        runDesktopComposeUiTest(width = size.width * 3, height = size.height * 3, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            setContent {
                AtPhoneDensity { Themed(ScreenshotVariant(size, theme)) { ResourceListScreen(state, onIntent = {}, previous = previous) } }
            }
            block(theme)
        }
    }
}
