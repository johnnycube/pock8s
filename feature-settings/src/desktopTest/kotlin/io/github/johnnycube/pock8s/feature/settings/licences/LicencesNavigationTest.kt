package io.github.johnnycube.pock8s.feature.settings.licences

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.johnnycube.pock8s.feature.settings.StackNavigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The two Licences routes on the real index and texts, hosted as the shell hosts them: each route in the saveable state of
 * its own, a text beside its list on an expanded window. The shell's `PaneLayout` is tested in its own module.
 */
@OptIn(ExperimentalTestApi::class)
class LicencesNavigationTest {
    private val phone = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
    private val tablet = ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.LIGHT)
    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun navigator() = StackNavigator().apply {
        navigate(Route.Settings)
        drill(Route.Licences)
    }

    @Composable
    private fun Host(navigator: StackNavigator, scope: CoroutineScope, wide: Boolean) {
        val stack by navigator.stack.collectAsState()
        val holder = rememberSaveableStateHolder()
        val top = stack.top
        val below = stack.routes.getOrNull(stack.routes.lastIndex - 1)
        // The shell keeps a ViewModel per route in the activity's store, so the list is not read again when it returns.
        val list = remember { LicenceFiles.useCases.viewModel(navigator, scope) }
        val texts = remember { mutableMapOf<String, LicenceTextViewModel>() }
        val pane: @Composable (Route) -> Unit = { route ->
            holder.SaveableStateProvider(route.toString()) {
                when (route) {
                    Route.Licences -> LicencesRoute(list)
                    is Route.LicenceText ->
                        LicenceTextRoute(texts.getOrPut(route.entry) { LicenceFiles.useCases.textViewModel(route.entry, navigator, scope) })
                    else -> Unit
                }
            }
        }
        if (wide && top is Route.LicenceText && below == Route.Licences) {
            Row {
                Box(Modifier.weight(0.4f).fillMaxHeight()) { pane(below) }
                Box(Modifier.weight(0.6f).fillMaxHeight()) { pane(top) }
            }
        } else {
            pane(top)
        }
    }

    private fun lastWords(file: String): String =
        LicenceFiles.files.first {
            it.name == file
        }.readLines().last { it.isNotBlank() }.trim().split(Regex("\\s+")).takeLast(4).joinToString(" ")

    /** Every entry, on a phone and on a tablet: its row opens its texts, each under its file name, to the last words. */
    @Test
    fun everyEntryOpensEveryOneOfItsTextsFromTheScreen() {
        for (variant in listOf(phone, tablet)) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val navigator = navigator()
            ScreenshotMatrix.render(variant, content = { Host(navigator, scope, variant == tablet) }) {
                for (entry in LicenceFiles.entries) {
                    onNodeWithTag(LicencesTags.item(entry.id)).performScrollTo().performClick()
                    waitForIdle()
                    assertEquals(Route.LicenceText(entry.id), navigator.stack.value.top)
                    for (file in entry.texts) {
                        onNode(
                            hasText(file) and isHeading and hasAnyAncestor(hasTestTag(LicencesTags.TEXT)),
                        ).performScrollTo().assertIsDisplayed()
                        onAllNodes(
                            hasText(lastWords(file), substring = true) and hasAnyAncestor(hasTestTag(LicencesTags.TEXT)),
                        )[0].performScrollTo().assertIsDisplayed()
                    }
                    if (variant == phone) {
                        navigator.back()
                        waitForIdle()
                    }
                }
            }
            scope.cancel()
        }
    }

    /** On a tablet a tap on another entry replaces the text, so one Back leaves the texts for the list. */
    @Test
    fun besideTheListAnotherEntryReplacesTheTextAndBackLeavesInOneStep() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val navigator = navigator()
        ScreenshotMatrix.render(tablet, content = { Host(navigator, scope, wide = true) }) {
            onNodeWithTag(LicencesTags.item("kube-kmp")).performClick()
            onNodeWithTag(LicencesTags.item("okhttp")).performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf(Route.Settings, Route.Licences, Route.LicenceText("okhttp")), navigator.stack.value.routes)
            onNode(hasText("MPL-2.0.txt") and isHeading).performScrollTo().assertIsDisplayed()
            // The arrow of the text pane follows the stack: it closes the text.
            onAllNodesWithTag(LicencesTags.BACK)[1].performClick()
            waitForIdle()
            assertEquals(Route.Licences, navigator.stack.value.top)
        }
        scope.cancel()
    }

    /** K4: the list keeps its place after a text closes; a text of another entry starts at the top. */
    @Test
    fun theListKeepsItsPlaceAfterATextClosesAndANewTextStartsAtTheTop() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val navigator = navigator()
        val short = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)
        ScreenshotMatrix.render(short, height = 480, content = { Host(navigator, scope, wide = false) }) {
            val last = LicenceFiles.entries.last()
            onNodeWithTag(LicencesTags.item(last.id)).performScrollTo()
            onNodeWithTag(LicencesTags.item("pock8s")).assertIsNotDisplayed()
            onNodeWithTag(LicencesTags.item(last.id)).performClick()
            waitForIdle()
            // The new text starts at the top: its first file name is on screen without scrolling.
            onNode(hasText(last.texts.first()) and isHeading).assertIsDisplayed()
            onAllNodes(
                hasText(lastWords(last.texts.last()), substring = true) and hasAnyAncestor(hasTestTag(LicencesTags.TEXT)),
            )[0].performScrollTo()
            navigator.back()
            waitForIdle()
            onNodeWithTag(LicencesTags.item(last.id)).assertIsDisplayed()
            onNodeWithTag(LicencesTags.item("pock8s")).assertIsNotDisplayed()
        }
        scope.cancel()
    }

    /** A text opened again resumes where it was, a text opened for the first time starts at the top. */
    @Test
    fun aTextOpenedAgainResumesAndANewOneStartsAtTheTop() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val navigator = navigator()
        ScreenshotMatrix.render(phone, content = { Host(navigator, scope, wide = false) }) {
            onNodeWithTag(LicencesTags.item("okhttp")).performScrollTo().performClick()
            val last = LicenceFiles.entry("okhttp").texts.last()
            onAllNodes(hasText(lastWords(last), substring = true) and hasAnyAncestor(hasTestTag(LicencesTags.TEXT)))[0].performScrollTo()
            navigator.back()
            waitForIdle()
            onNodeWithTag(LicencesTags.item("okhttp")).performScrollTo().performClick()
            waitForIdle()
            onAllNodes(hasText(lastWords(last), substring = true) and hasAnyAncestor(hasTestTag(LicencesTags.TEXT)))[0].assertIsDisplayed()
            navigator.back()
            waitForIdle()
            onNodeWithTag(LicencesTags.item("kube-kmp")).performScrollTo().performClick()
            waitForIdle()
            onNode(hasText(LicenceFiles.entry("kube-kmp").texts.first()) and isHeading).assertIsDisplayed()
        }
        scope.cancel()
    }
}
