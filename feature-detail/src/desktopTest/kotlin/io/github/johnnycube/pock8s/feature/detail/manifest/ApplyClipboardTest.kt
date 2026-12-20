package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.reveal.revealCopyTag
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.ui.clipboard.LocalTextCopier
import io.github.johnnycube.pock8s.ui.clipboard.TextCopier
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The clipboard is read once, on the Paste button's tap, as the terminal reads it: never when the screen opens, comes
 * back or recomposes. A manifest may hold a Secret's values; another app's clipboard is not the screen's to look at.
 */
@OptIn(ExperimentalTestApi::class)
class ApplyClipboardTest {
    /**
     * A text that may hold a Secret and is not taken says so in one way (A6 third review): "Not taken." and a whole
     * sentence, whether the reader could not read it or a value could not be sealed.
     */
    @Test
    fun aTextNotTakenSaysSoInOneWay() = uiTest(compactLight) {
        val live = ApplyFixtures.start()
        setContent { Themed(compactLight) { live.Screen() } }
        listOf(
            ManifestProblem(ManifestProblem.Kind.SYNTAX, 3) to
                "Not taken. The text may hold a Secret's values, and pock8s cannot read it to seal them.",
            ManifestProblem(ManifestProblem.Kind.SECRET_VALUE_REFERENCED, 7, 10, "data.extra") to "Not taken. A Secret's value behind",
        ).forEach { (problem, said) ->
            live.server.port.sealing = { _, _ -> ManifestSealing.Refused(problem) }
            live.paste("kind: Secret\n")
            waitForIdle()
            onNodeWithText(said, substring = true).assertExists(problem.kind.name)
            onNodeWithText("Not taken:", substring = true).assertDoesNotExist()
            live.viewModel.onIntent(ApplyIntent.DismissNotice)
            waitForIdle()
        }
    }

    @Test
    fun theScreenReadsTheClipboardOnlyOnTheTap() = uiTest(compactLight) {
        val live = ApplyFixtures.start()
        live.clipboard = ApplyCluster.TWO
        setContent { Themed(compactLight) { live.Screen() } }
        waitForIdle()
        assertEquals(0, live.clipboardReads)

        onNodeWithTag(APPLY_PASTE_TAG).performClick()

        assertEquals(1, live.clipboardReads)
        assertEquals(ApplyCluster.TWO, live.editor.text)
    }

    /**
     * Replace from clipboard with a manifest in the editor (A4a re-review): the screen asks first and reads nothing until
     * the confirmation's Replace is tapped, then reads once; Back to editing reads nothing and keeps the text.
     */
    @Test
    fun replaceFromTheClipboardReadsOnlyOnTheConfirmingTap() = uiTest(compactLight) {
        val live = ApplyFixtures.start()
        setContent { Themed(compactLight) { live.Screen() } }
        live.paste(ApplyCluster.TWO)
        waitForIdle()
        live.clipboard = ApplyCluster.THREE

        fun ask() {
            onNodeWithTag(APPLY_MORE_TAG).performClick()
            onNodeWithText("Replace from clipboard").performClick()
            waitForIdle()
        }
        ask()
        onNodeWithText("Replace the manifest?").assertExists()
        assertEquals(0, live.clipboardReads, "the menu and the dialog read nothing")
        onNodeWithText("Back to editing").performClick()
        waitForIdle()
        onNodeWithText("Replace the manifest?").assertDoesNotExist()
        assertEquals(0, live.clipboardReads, "Back to editing reads nothing")
        assertEquals(ApplyCluster.TWO, live.editor.text)

        ask()
        onNodeWithText("Replace").performClick()
        waitForIdle()
        assertEquals(1, live.clipboardReads, "exactly one read, on the confirming tap")
        assertEquals(ApplyCluster.THREE, live.editor.text)
        onNodeWithText("Replace the manifest?").assertDoesNotExist()
    }

    /**
     * A6 review, item 11: the offer to clear the clipboard goes when the clipboard changed or the app was in the
     * background (the copier says either), since its words would no longer be true; after a paste not taken it says so.
     */
    @Test
    fun theOfferToClearGoesWhenTheClipboardChanged() = uiTest(compactLight) {
        val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val copier = object : TextCopier {
            override fun copy(text: String, sensitive: Boolean) = Unit

            override val clipboardChanges: Flow<Unit> = changes
        }
        val intents = mutableListOf<ApplyIntent>()
        setContent {
            Themed(compactLight) {
                CompositionLocalProvider(LocalTextCopier provides copier) { ClearClipboardOffer(true, { true }, { intents += it }) }
            }
        }
        waitForIdle()
        onNodeWithText("The clipboard still holds the text you pasted, which may hold a Secret's values.").assertExists()
        assertTrue(intents.isEmpty())
        changes.tryEmit(Unit)
        waitForIdle()
        assertEquals(listOf<ApplyIntent>(ApplyIntent.DismissClearClipboard), intents)
    }

    /** The one read is in the route's Paste callback; no effect, lifecycle hook or ViewModel of the package reads it. */
    @Test
    fun noCodeOfTheScreenReadsTheClipboardInAnEffect() {
        val sources = File("src/commonMain/kotlin/io/github/johnnycube/pock8s/feature/detail/manifest").listFiles()!!
            .filter { it.name.endsWith(".kt") }
        assertTrue(sources.size >= 4, sources.toString())
        val reads = sources.flatMap { file ->
            file.readLines().filter { "getText(" in it || "getClipEntry(" in it }.map { file.name to it.trim() }
        }
        assertEquals(listOf("ApplyRoute.kt" to "onPaste = { viewModel.onIntent(ApplyIntent.Paste(clipboard.getText()?.text)) },"), reads)
        val route = sources.single { it.name == "ApplyRoute.kt" }.readText()
        val effects = listOf(
            "LaunchedEffect",
            "DisposableEffect",
            "SideEffect",
            "LifecycleResumeEffect",
            "LifecycleStartEffect",
            "ON_RESUME",
        )
        for (effect in effects) {
            assertTrue(effect !in route, "$effect in ApplyRoute.kt")
        }
    }

    /** The manifest may hold a Secret's values: no code of the screen logs or prints anything, so none of it can. */
    @Test
    fun noCodeOfTheScreenLogsOrPrints() {
        val sources = File("src/commonMain/kotlin/io/github/johnnycube/pock8s/feature/detail/manifest").listFiles()!!
            .filter { it.name.endsWith(".kt") }
        val calls = Regex("""\b(println|print|Log\.[a-z]+|logger|Logger|Napier|System\.out|System\.err|printStackTrace|console)\b""")
        val found = sources.flatMap { file -> file.readLines().filter { calls.containsMatchIn(it) }.map { "${file.name}: ${it.trim()}" } }
        assertEquals(emptyList(), found)
    }

    /**
     * Second device walk: Copy below a shown sealed value said nothing. It says when the clipboard clears the value, as
     * Copy on a Secret's overview does, and that nothing was copied when the system refused the copy.
     */
    @Test
    fun copyOfASealedValueSaysWhenTheClipboardClearsItOrThatItWasRefused() = uiTest(compactLight) {
        val live = ApplyFixtures.sealedRevealed()
        setContent { Themed(compactLight) { live.Screen() } }
        val copy = revealCopyTag(ObjectPath.of("data", "password"))
        onNodeWithTag(copy, useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(1, live.copies.size)
        onNodeWithText("Copied. pock8s clears it from the clipboard after 60 seconds", substring = true).assertExists()

        live.copyTaken = false
        onNodeWithTag(copy, useUnmergedTree = true).performClick()
        waitForIdle()
        onNodeWithText("The value could not be copied. The clipboard is as it was.").assertExists()
        onNodeWithText("Copied. pock8s clears it", substring = true).assertDoesNotExist()
    }

    /**
     * Third device walk, S9: "Copied…" stayed after the lock had cleared the clipboard. It goes when the copier says the
     * copy left the clipboard: cleared, replaced, or the app locked.
     */
    @Test
    fun theCopiedNoticeGoesWhenTheCopyLeavesTheClipboard() = uiTest(compactLight) {
        val held = MutableStateFlow(false)
        val copier = object : TextCopier {
            override fun copy(text: String, sensitive: Boolean) = Unit

            override val sensitiveCopyHeld: StateFlow<Boolean> = held
        }
        val live = ApplyFixtures.sealedRevealed()
        setContent { Themed(compactLight) { CompositionLocalProvider(LocalTextCopier provides copier) { live.Screen() } } }
        held.value = true
        onNodeWithTag(revealCopyTag(ObjectPath.of("data", "password")), useUnmergedTree = true).performClick()
        waitForIdle()
        onNodeWithText("Copied. pock8s clears it from the clipboard", substring = true).assertExists()

        held.value = false
        waitForIdle()
        onNodeWithText("Copied. pock8s clears it from the clipboard", substring = true).assertDoesNotExist()
    }
}
