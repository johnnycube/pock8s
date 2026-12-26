package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterScreen
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustScreen
import io.github.johnnycube.pock8s.feature.clusters.trust.TrustPhase
import io.github.johnnycube.pock8s.ui.speech.ANNOUNCEMENT_TAG
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertEquals

/** The steps of one screen: the button that was pressed goes with its step, and a screen reader is on the next one's title. */
@OptIn(ExperimentalTestApi::class)
class ClusterStepsReaderTest {
    @Test
    fun eachStepOfAddingAClusterStartsAtItsTitle() = runDesktopComposeUiTest(width = 412, height = 900) {
        val reader = TestReader().also { it.attach(this) }
        var state by mutableStateOf(ClustersSamples.addChoose())
        setContent { Pock8sTheme(ThemeVariant.DARK) { reader.ProvideScreen { AddClusterScreen(state, onIntent = {}) } } }
        readerSettles()
        assertEquals(emptyList(), reader.brought, "the shell brings the reader to a screen that opens")
        state = ClustersSamples.addPaste()
        readerSettles()
        assertEquals("Paste a kubeconfig", reader.on)
        state = ClustersSamples.addReview()
        readerSettles()
        assertEquals("Review the kubeconfig", reader.on)
        onNodeWithTag(ANNOUNCEMENT_TAG).assertContentDescriptionEquals("4 of 6 contexts will be added.")
        state = ClustersSamples.addDone()
        readerSettles()
        assertEquals("4 clusters added.", reader.on)
    }

    @Test
    fun theAnswerOfTheServerIsReadAfterAccessWasGranted() = runDesktopComposeUiTest(width = 412, height = 900) {
        val reader = TestReader().also { it.attach(this) }
        val answered = ClustersSamples.trustFirstUse()
        var state by mutableStateOf(ClustersSamples.trustLocalNetwork(LocalNetworkPermission.NOT_ASKED))
        setContent { Pock8sTheme(ThemeVariant.DARK) { reader.ProvideScreen { ServerTrustScreen(state, onIntent = {}) } } }
        readerSettles()
        assertEquals(emptyList(), reader.brought)
        state = state.copy(phase = TrustPhase.Checking)
        readerSettles()
        assertEquals(emptyList(), reader.brought, "while it asks")
        state = answered
        readerSettles()
        assertEquals("First connection", reader.on)
    }
}
