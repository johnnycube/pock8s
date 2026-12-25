package io.github.johnnycube.pock8s.ui.speech

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.chips.CommandButton
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.TokenKey
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.guard.DelayedWriteSnackbar
import io.github.johnnycube.pock8s.ui.guard.ReadOnlyNotice
import io.github.johnnycube.pock8s.ui.guard.WriteConfirmation
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What a screen reader hears of the shared parts: every name once, titles as headings, no noun as an action. */
@OptIn(ExperimentalTestApi::class)
class ScreenReaderTest {
    private val target = WriteTarget("PRD", "prod-eu-1", Environment.PRODUCTION, "shop", "Pod", listOf("web-1"))

    private fun test(content: @Composable () -> Unit, block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 500, height = 900, testTimeout = 5.minutes) {
            setContent { Pock8sTheme { Column { content() } } }
            waitForIdle()
            block()
        }

    private fun ComposeUiTest.state(tag: String): String? =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    @Test
    fun aStatusIsSaidOnce() = test({
        StatusBadge(HealthState.HEALTHY, Modifier.testTag("word"))
        StatusBadge(HealthState.FAILED, Modifier.testTag("reason"), reason = "CrashLoopBackOff")
        StatusBadge(HealthState.WARNING, Modifier.testTag("same"), reason = "warning")
    }) {
        assertNull(state("word"), "the word is drawn")
        assertEquals("Failed", state("reason"))
        assertNull(state("same"), "the reason is the word")
    }

    @Test
    fun aSwatchNamesItsEnvironmentUnlessTheNameIsBesideIt() = test({
        EnvironmentSwatch(Environment.PRODUCTION, Modifier.testTag("alone"))
        EnvironmentTag(Environment.STAGING, Modifier.testTag("tag"))
    }) {
        onNodeWithTag("alone").assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Production")))
        onNodeWithTag("tag").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
    }

    @Test
    fun aWaitingDeleteSaysTheEnvironmentWithItsSentence() = test({
        DelayedWriteSnackbar("Deleting pod web-1", Environment.PRODUCTION, "PRD", 5.seconds, 5.seconds, onCancel = {})
    }) {
        onNodeWithContentDescription("Production").assert(hasText("Deleting pod web-1"))
    }

    @Test
    fun theTitleOfAConfirmationIsAHeading() {
        test({ WriteConfirmation(target, "The pod is deleted.", "Delete pod", Friction.ConfirmSheet(holdToConfirm = false), {}, {}) }) {
            onNode(hasText("Delete pod") and isHeading()).assertExists()
        }
        test({ ReadOnlyNotice(target, 10, {}, {}) }) { onNode(hasText("PRD", substring = true) and isHeading()).assertExists() }
    }

    /** "Double-tap to Settings" is no sentence: without a label of its own the reader says "double-tap to activate". */
    @Test
    fun aControlsNameIsNotItsAction() = test({
        IconAction(Pock8sIcons.Settings, "Settings", {}, Modifier.testTag("icon"))
        CommandButton("Command palette", {}, Modifier.testTag("command"))
        TokenKey("@", "Cluster", {}, Modifier.testTag("key"))
    }) {
        listOf("icon", "command", "key").forEach {
            assertNull(onNodeWithTag(it).fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label, it)
        }
    }
}
