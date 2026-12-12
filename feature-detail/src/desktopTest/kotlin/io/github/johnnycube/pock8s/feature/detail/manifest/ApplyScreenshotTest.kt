package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.runtime.remember
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/** The apply screen at every width, light and dark, up to "ready for review" (M4-8 A4a). Fixture text only. */
class ApplyScreenshotTest {
    @Test
    fun start() = ScreenshotMatrix.capture("apply-start") { remember { ApplyFixtures.start() }.Screen() }

    @Test
    fun notStored() = ScreenshotMatrix.capture("apply-not-stored") { remember { ApplyFixtures.notStored() }.Screen() }

    @Test
    fun problems() = ScreenshotMatrix.capture("apply-problems") { remember { ApplyFixtures.problems() }.Screen() }

    @Test
    fun serverFields() = ScreenshotMatrix.capture("apply-server-fields") { remember { ApplyFixtures.serverFields() }.Screen() }

    /** After "Remove the server's fields": the lines' places marked in the gutter, and the field left to remove by hand. */
    @Test
    fun serverFieldsRemoved() = ScreenshotMatrix.capture("apply-server-fields-removed") { remember { ApplyFixtures.removed() }.Screen() }

    @Test
    fun three() = ScreenshotMatrix.capture("apply-three") { remember { ApplyFixtures.three() }.Screen() }

    /** Every status with its glyph and word, drawn from state: the list open on every width. */
    @Test
    fun statuses() = ScreenshotMatrix.capture("apply-statuses", height = 1400) {
        val state = remember { ApplyFixtures.statusesState() }
        val editor = remember { ApplyFixtures.statusesEditor() }
        ApplyScreen(state, editor, onIntent = {}, onPaste = {}, onOpenFile = {})
    }

    /** On a phone, the list as a sheet over the editor with Previous and Next. */
    @Test
    fun compactSheet() = ScreenshotMatrix.capture("apply-sheet", sizes = listOf(ScreenshotSize.COMPACT)) {
        remember { ApplyFixtures.three().apply { viewModel.onIntent(ApplyIntent.ShowList(true)) } }.Screen()
    }

    @Test
    fun startLargeFont() = ScreenshotMatrix.captureLargeFont("apply-start-large-font") { remember { ApplyFixtures.start() }.Screen() }

    @Test
    fun objectsLargeFont() = ScreenshotMatrix.captureLargeFont("apply-objects-large-font") {
        remember { ApplyFixtures.problems() }.Screen()
    }
}
