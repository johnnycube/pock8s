package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/** The apply screen at every width, light and dark: the entry and the editor (M4-8 A4a), the review and its outcomes (A4b). Fixture text only. */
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

    // A Secret's values sealed at entry (A6): fake values only.

    @Test
    fun sealed() = ScreenshotMatrix.capture("apply-sealed") { remember { ApplyFixtures.sealed() }.Screen() }

    @Test
    fun sealedRevealed() = ScreenshotMatrix.capture("apply-sealed-revealed") { remember { ApplyFixtures.sealedRevealed() }.Screen() }

    @Test
    fun sealedLargeFont() = ScreenshotMatrix.captureLargeFont("apply-sealed", height = 2000) {
        remember { ApplyFixtures.sealed() }.Screen()
    }

    @Test
    fun sealedRevealedLargeFont() = ScreenshotMatrix.captureLargeFont("apply-sealed-revealed", height = 2000) {
        remember { ApplyFixtures.sealedRevealed() }.Screen()
    }

    /**
     * Device walks two and three: a phone with the keyboard open (its height left blank), the screen above the shell's
     * dock, which the keyboard covers; the screen ends at the keyboard and the panel folds to its header.
     */
    @Test
    fun sealedKeyboard() = ScreenshotMatrix.capture("apply-sealed-keyboard", sizes = listOf(ScreenshotSize.COMPACT)) {
        AboveDock { remember { ApplyFixtures.sealed() }.Screen(WindowInsets(bottom = KEYBOARD)) }
    }

    /** S9: a value shown and the keyboard open: the panel yields to the editor. */
    @Test
    fun sealedRevealedKeyboard() = ScreenshotMatrix.capture("apply-sealed-revealed-keyboard", sizes = listOf(ScreenshotSize.COMPACT)) {
        AboveDock { remember { ApplyFixtures.sealedRevealed() }.Screen(WindowInsets(bottom = KEYBOARD)) }
    }

    /** S9: the same at twice the font size, which the walk did not reach. */
    @Test
    fun sealedRevealedKeyboardLargeFont() = ScreenshotMatrix.captureLargeFont("apply-sealed-revealed-keyboard", height = 860) {
        AboveDock { remember { ApplyFixtures.sealedRevealed() }.Screen(WindowInsets(bottom = KEYBOARD)) }
    }

    @Test
    fun sealDropped() = ScreenshotMatrix.capture("apply-seal-dropped") {
        remember { ApplyFixtures.sealDropped() }.Screen()
    }

    @Test
    fun sealDroppedLargeFont() = ScreenshotMatrix.captureLargeFont("apply-seal-dropped", height = 1600) {
        remember { ApplyFixtures.sealDropped() }.Screen()
    }

    // The review (A4b): every width, light and dark; fixture text only.

    @Test
    fun reviewNew() = ScreenshotMatrix.capture("apply-review-new") { remember { ApplyFixtures.reviewNew() }.Screen() }

    @Test
    fun reviewChange() = ScreenshotMatrix.capture("apply-review-change") { remember { ApplyFixtures.reviewChange() }.Screen() }

    @Test
    fun reviewGrant() = ScreenshotMatrix.capture("apply-review-grant") { remember { ApplyFixtures.reviewGrant() }.Screen() }

    @Test
    fun conflict() = ScreenshotMatrix.capture("apply-conflict") { remember { ApplyFixtures.conflict() }.Screen() }

    @Test
    fun forced() = ScreenshotMatrix.capture("apply-forced") { remember { ApplyFixtures.forced() }.Screen() }

    @Test
    fun refused() = ScreenshotMatrix.capture("apply-refused") { remember { ApplyFixtures.refused() }.Screen() }

    @Test
    fun applied() = ScreenshotMatrix.capture("apply-applied") { remember { ApplyFixtures.applied() }.Screen() }

    @Test
    fun unknown() = ScreenshotMatrix.capture("apply-unknown", sizes = listOf(ScreenshotSize.COMPACT)) {
        remember { ApplyFixtures.unknown() }.Screen()
    }

    @Test
    fun needsWindow() = ScreenshotMatrix.capture("apply-needs-window", sizes = listOf(ScreenshotSize.COMPACT)) {
        remember { ApplyFixtures.needsWindow() }.Screen()
    }

    @Test
    fun failedRead() = ScreenshotMatrix.capture("apply-failed-read") { remember { ApplyFixtures.failedRead() }.Screen() }

    @Test
    fun reviewLargeFont() = ScreenshotMatrix.captureLargeFont("apply-review-large-font") {
        remember { ApplyFixtures.reviewGrant() }.Screen()
    }

    @Test
    fun conflictLargeFont() = ScreenshotMatrix.captureLargeFont("apply-conflict-large-font") {
        remember { ApplyFixtures.conflict() }.Screen()
    }

    /** The force's typed confirmation at twice the font on a 320 dp phone: the name field whole, not cut (followups 401). */
    @Test
    fun forcedLargeFont() = ScreenshotMatrix.captureLargeFont("apply-forced-large-font", height = 2000) {
        remember { ApplyFixtures.forced() }.Screen()
    }

    @Test
    fun refusedLargeFont() = ScreenshotMatrix.captureLargeFont("apply-refused-large-font") { remember { ApplyFixtures.refused() }.Screen() }

    @Test
    fun startLargeFont() = ScreenshotMatrix.captureLargeFont("apply-start-large-font") { remember { ApplyFixtures.start() }.Screen() }

    @Test
    fun objectsLargeFont() = ScreenshotMatrix.captureLargeFont("apply-objects-large-font") {
        remember { ApplyFixtures.problems() }.Screen()
    }

    /**
     * The default namespace's picker, its content without the dialog around it (a dialog is a second root, which the
     * matrix does not capture): the list, and a typed name no namespace can have.
     */
    @Test
    fun namespacePicker() = ScreenshotMatrix.capture("apply-namespace-picker", sizes = listOf(ScreenshotSize.COMPACT), height = 640) {
        val live = remember { ApplyFixtures.picker() }
        val state by live.viewModel.state.collectAsState()
        Column(Modifier.padding(24.dp)) { NamespacePickerContent(state.copy(namespaces = LISTED), onIntent = {}) }
    }

    @Test
    fun namespacePickerInvalid() =
        ScreenshotMatrix.capture("apply-namespace-picker-invalid", sizes = listOf(ScreenshotSize.COMPACT), height = 640) {
            val live = remember { ApplyFixtures.picker() }
            val state by live.viewModel.state.collectAsState()
            Column(Modifier.padding(24.dp)) {
                NamespacePickerContent(state.copy(namespaces = LISTED), onIntent = {}, initialFilter = "Team_A")
            }
        }

    /** The screen above the shell's dock, as on a phone; the keyboard's insets count from the window's bottom. */
    @Composable
    private fun AboveDock(screen: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { screen() }
            Box(Modifier.fillMaxWidth().height(DOCK))
        }
    }

    private companion object {
        /** The namespaces a cluster lists, the default's among them. */
        val LISTED = NamespaceChoices(
            listOf("default", "kube-system", "shop", "team-a"),
            NamespaceSource.LISTED,
            null,
            null,
            emptyList(),
            emptyList(),
            manualEntry = false,
        )

        /** A phone's keyboard with its suggestion strip, in dp. */
        val KEYBOARD = 320.dp

        /** The shell's dock below the screen, with the navigation bar, in dp. */
        val DOCK = 92.dp
    }
}
