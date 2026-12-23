package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.ui.context.ContextTags
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test

/**
 * The context pickers' search takes cluster, namespace and kind names: technical text the keyboard is asked not to
 * suggest from or learn, in each of the three pickers.
 */
class PickerPrivacyTest {
    @Test
    fun theSearchOfEveryPickerSitsInsideTheKeyboardPrivacy() =
        listOf(ContextTags.CLUSTER, ContextTags.NAMESPACE, ContextTags.KIND).forEach { chip ->
            shell { onNodeWithTag(chip).performClick() }
        }

    private fun shell(open: DesktopComposeUiTest.() -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = ShellHarness().viewModel(scope)
        val privacy = MarkingKeyboardPrivacy()
        try {
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
                privacy.Provide { LiveShell(viewModel) }
            }) {
                open()
                waitForIdle()
                onNode(
                    hasTestTag(PickerTags.SEARCH) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG)),
                ).assertExists()
                // Gboard kept its strip of suggestions in the kind picker with the two flags alone (emulator check S11).
                onNode(hasTestTag(PickerTags.SEARCH) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.KEYS_ONLY_TAG))).assertExists()
            }
        } finally {
            scope.cancel()
        }
    }
}
