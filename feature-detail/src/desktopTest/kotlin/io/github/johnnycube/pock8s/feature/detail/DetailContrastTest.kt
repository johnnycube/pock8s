package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.ui.testing.AtPhoneDensity
import io.github.johnnycube.pock8s.ui.testing.MARK_CONTRAST
import io.github.johnnycube.pock8s.ui.testing.PHONE_DENSITY
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.TEXT_CONTRAST
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.drawnContrast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An action the cluster denies takes a tap, for its hint: its name is readable, and the lock before it, the one mark that
 * tells it from an allowed action, stands out. Measured as drawn, in every theme.
 */
@OptIn(ExperimentalTestApi::class)
class DetailContrastTest {
    @Test
    fun aLockedActionOfAPackIsReadable() = everyTheme(DetailFixtures.packActionsBlocked()) { theme ->
        assertLocked(theme, "Suspend", hasTestTag(packActionTag("suspend")))
        assertLocked(theme, "Reconcile", hasTestTag(packActionTag("reconcile")))
        assertEquals(1.0, lockOf("Resume", hasTestTag(packActionTag("resume"))), "$theme: an allowed action has no lock")
    }

    @Test
    fun aLockedStandardActionIsReadable() = everyTheme(DetailFixtures.deploymentAs(AccessRoles.narrow)) { theme ->
        assertLocked(theme, "Logs", hasTestTag(LOGS_ACTION_TAG))
        for (name in listOf("Restart", "Edit YAML", "Delete")) assertLocked(theme, name, write(name))
        assertEquals(1.0, lockOf("Scale", write("Scale")), "$theme: an allowed action has no lock")
    }

    @Test
    fun aLockedEditOnTheYamlTabIsReadable() = everyTheme(DetailFixtures.deploymentYamlAs(AccessRoles.narrow)) { theme ->
        assertLocked(theme, "Edit YAML", hasTestTag(YAML_EDIT_TAG))
    }

    private fun write(name: String) = hasText(name) and hasClickAction() and hasAnyAncestor(hasTestTag(WRITE_ACTIONS_TAG))

    private fun DesktopComposeUiTest.assertLocked(theme: ScreenshotTheme, name: String, button: SemanticsMatcher) {
        val word = onNode(nameOf(name), useUnmergedTree = true).drawnContrast()
        assertTrue(word >= TEXT_CONTRAST, "$theme: the name $name: $word")
        val lock = lockOf(name, button)
        assertTrue(lock >= MARK_CONTRAST, "$theme: the lock of $name: $lock")
    }

    /** What stands out most where a lock has its inner half, before the name; 1 where that is bare, as without a lock. */
    private fun DesktopComposeUiTest.lockOf(name: String, button: SemanticsMatcher): Double {
        val at = onNode(button).fetchSemanticsNode().boundsInRoot
        val word: Rect = onNode(nameOf(name), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.translate(-at.left, -at.top)
        val columns = (word.left - LOCK_START * PHONE_DENSITY).toInt() until (word.left - LOCK_END * PHONE_DENSITY).toInt()
        return onNode(button).captureToImage().toPixelMap().drawnContrast(columns, word.top.toInt() until word.bottom.toInt())
    }

    /** The word on the button, not the same word in the lines under the actions. */
    private fun nameOf(name: String) = hasText(name) and hasAnyAncestor(hasClickAction())

    private fun everyTheme(state: DetailState, block: DesktopComposeUiTest.(ScreenshotTheme) -> Unit) =
        ScreenshotTheme.entries.forEach { theme ->
            val size = ScreenshotSize.COMPACT
            runDesktopComposeUiTest(width = size.width * 3, height = size.height * 3, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                setContent { AtPhoneDensity { Themed(ScreenshotVariant(size, theme)) { DetailFixtures.Screen(state, size) } } }
                block(theme)
            }
        }

    private companion object {
        /**
         * Dp before the name. The lock is 16 dp wide and ends 6 dp before it; its outer half is where a button without a
         * lock has its edge.
         */
        const val LOCK_START = 14
        const val LOCK_END = 6
    }
}
