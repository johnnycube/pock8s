package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.announcements
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a screen reader hears of the Helm releases: ages in words, the title of a refusal as a heading. */
@OptIn(ExperimentalTestApi::class)
class SpokenHelmTest {
    @Test
    fun aReleaseSaysItsAgeInWords() = uiTest(compactLight) {
        setContent { Themed(compactLight) { HelmListScreen(HelmScreens.list(), onIntent = {}) } }
        onNodeWithTag(helmRowTag("ingress", "ingress-nginx"))
            .assert(hasContentDescription("updated 30 minutes ago", substring = true))
    }

    @Test
    fun theTitleOfARefusalIsAHeading() = uiTest(compactLight) {
        setContent { Themed(compactLight) { HelmListScreen(HelmScreens.forbiddenList(), onIntent = {}) } }
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        onNode(hasText("No permission to list Helm releases") and heading).assertExists()
    }

    @Test
    fun aListThatMayNotBeReadIsSaidOnce() = uiTest(compactLight) {
        var shown by mutableStateOf(HelmScreens.list())
        setContent { Themed(compactLight) { HelmListScreen(shown, onIntent = {}) } }
        readerSettles()
        assertEquals(emptyList(), announcements())
        shown = HelmScreens.forbiddenList()
        mainClock.advanceTimeBy(200)
        assertEquals(listOf("No permission to list Helm releases"), announcements())
        repeat(5) { readerSettles() }
        assertEquals(emptyList(), announcements(), "once")
    }

    /** The word of the status was a stop of its own in each row. */
    @Test
    fun aReleaseIsOneStop() = uiTest(compactLight) {
        setContent { Themed(compactLight) { HelmListScreen(HelmScreens.list(), onIntent = {}) } }
        onNode(hasAnyAncestor(hasTestTag(helmRowTag("ingress", "ingress-nginx")))).assertDoesNotExist()
    }
}
