package io.github.johnnycube.pock8s.feature.palette

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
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
import kotlin.test.assertTrue

/** The palette's line takes kinds, names and namespaces: technical text the keyboard is asked not to suggest from or learn. */
class PalettePrivacyTest {
    @Test
    fun theLineSitsInsideTheKeyboardPrivacy() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = PaletteHarness().viewModel(scope)
        val privacy = MarkingKeyboardPrivacy()
        try {
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
                val state by viewModel.state.collectAsState()
                privacy.Provide { PaletteScreen(state, viewModel::onIntent, onCopy = {}) }
            }) {
                onNode(
                    hasTestTag(PaletteTags.INPUT) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG)),
                ).assertExists()
                // A command line, never words: the keyboard is asked for keys only.
                onNode(hasTestTag(PaletteTags.INPUT) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.KEYS_ONLY_TAG))).assertExists()
                assertTrue(privacy.wrapped >= 1)
            }
        } finally {
            scope.cancel()
        }
    }
}
