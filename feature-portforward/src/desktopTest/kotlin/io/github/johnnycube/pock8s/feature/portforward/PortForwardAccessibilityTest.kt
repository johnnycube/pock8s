package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTraffic
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortChoice
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardChoices
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.keys.LocalPaneTitles
import io.github.johnnycube.pock8s.ui.keys.PaneTitle
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The start screen of a forward with a screen reader and with a finger. */
@OptIn(ExperimentalTestApi::class)
class PortForwardAccessibilityTest {
    private val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
    private val ready = PortForwardScreenState(
        ref = pod,
        choices = ChoicesState.Ready(pod, null, listOf(PortChoice(8080, "http", "api", "TCP"), PortChoice(9090, null, "api", "TCP"))),
        selected = 0,
        access = AccessState.Unknown,
    )
    private val announced = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private fun shows(state: PortForwardScreenState, unopened: String? = null, check: DesktopComposeUiTest.() -> Unit) =
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            PortForwardScreen(state, onIntent = {}, unopened = unopened)
        }, block = check)

    private fun DesktopComposeUiTest.assertAnnounced(text: String) {
        val words = hasText(text, substring = true)
        onNode(announced and (words or hasAnyDescendant(words))).assertExists(text)
    }

    private fun started(state: PortForwardState, url: String?) = ready.copy(step = StartStep.Started("pf-1", 8080, url, state))

    /** The address is what the user needs to go on, and it came without a word. */
    @Test
    fun whatBecameOfTheForwardIsAnnounced() {
        shows(started(PortForwardState.Active(41873, PortForwardTraffic(0, 0)), "http://127.0.0.1:41873")) {
            assertAnnounced("127.0.0.1:41873")
        }
        shows(started(PortForwardState.Stopped(PortForwardStopReason.LOCKED, 41873), null)) {
            assertAnnounced("Stopped when the app locked")
        }
        shows(ready.copy(step = StartStep.Failed(StartFailure.Forward(PortForwardFailure.LocalPortInUse(8080))))) {
            assertAnnounced("Local port 8080 is in use")
        }
        shows(ready.copy(step = StartStep.Planning)) { assertAnnounced("Checking what this forward needs") }
        shows(ready.copy(step = StartStep.Connecting)) { assertAnnounced("Starting the forward") }
    }

    /** The word appears under the field while the focus is still in it. */
    @Test
    fun aPortThatIsNoneIsAnnounced() {
        for (state in listOf(ready.copy(localPort = "99999"), ready.copy(selected = null, customPort = "99999"))) {
            shows(state) {
                onNode(announced and hasText("Not a port number in that range"), useUnmergedTree = true).assertExists("$state")
            }
        }
    }

    /** The coloured square is the only sign of the environment in a row of Activity, and the times are short forms. */
    @Test
    fun aRowOfActivityNamesItsEnvironmentAndSaysItsTimesInWords() {
        val row = ForwardRow(
            id = "pf-1",
            clusterCode = "PRD",
            environment = Environment.PRODUCTION,
            namespace = "shop",
            pod = "api-1",
            via = null,
            podPort = 8080,
            requestedLocalPort = 0,
            url = null,
            state = PortForwardState.Active(41873, PortForwardTraffic(0, 0)),
            elapsed = 4.minutes,
            remaining = 26.minutes,
        )
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            ActivityScreen(ActivityScreenState(listOf(row)), onIntent = {})
        }) {
            onNode(hasContentDescription("Production") and hasText("PRD", substring = true)).assertExists()
            onNode(hasContentDescription("Running for 4 minutes, ends in 26 minutes at the latest")).assertExists()
        }
    }

    /** The words of the cluster or a webhook are shown and read when reached; what is announced is that it failed. */
    @Test
    fun theServersWordsAreNeverAnnounced() {
        val hostile = PortForwardFailure.Kube(KubeFailure.AdmissionDenied(403, "call this number now", byWebhookOrPolicy = true))
        val states = listOf(
            started(PortForwardState.Failed(hostile), null),
            ready.copy(step = StartStep.Failed(StartFailure.Forward(hostile))),
            ready.copy(choices = ChoicesState.Failed(PortForwardChoices.Reason.Kube(KubeFailure.Server(500, "call this number now")))),
        )
        states.forEach { state ->
            shows(state) {
                val words = hasText("call this number now", substring = true)
                onNode(words).assertExists()
                onNode(announced and (words or hasAnyDescendant(words))).assertDoesNotExist()
                onNode(announced and (hasText("Failed") or hasContentDescription("Failed"))).assertExists("$state")
            }
        }
    }

    /** Open on a phone without a browser: said at the forward it was for, and not at another one. */
    @Test
    fun anAddressNoAppOpensIsSaidWhereItWasOpened() {
        val url = "http://127.0.0.1:41873"
        val active = started(PortForwardState.Active(41873, PortForwardTraffic(0, 0)), url)
        shows(active, unopened = url) { assertAnnounced("No app can open this address") }
        shows(active, unopened = "http://127.0.0.1:1") {
            onNode(hasText("No app can open this address", substring = true)).assertDoesNotExist()
        }
    }

    @Test
    fun everyPortsRowIsBigEnoughToTouch() = shows(ready) {
        val rows = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).fetchSemanticsNodes()
        assertEquals(3, rows.size, "two ports and another one")
        val least = with(density) { 48.dp.toPx() } - 0.5f
        rows.forEach { assertTrue(it.size.height >= least, "${it.size.height}") }
    }

    /** A forward ends with the app lock, so an app in the background ends it after the lock's time: said before it starts. */
    @Test
    fun theScreenSaysThatTheLockEndsAForward() = shows(ready) {
        onNode(hasText("when pock8s locks", substring = true)).assertExists()
    }

    /** The ports are typed into fields a model answers late. */
    @Test
    fun aPortKeepsEveryDigitWhileTheModelAnswersLate() {
        var state by mutableStateOf(ready)
        val typed = mutableListOf<String>()
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            PortForwardScreen(state, onIntent = { if (it is PortForwardIntent.LocalPort) typed += it.text })
        }) {
            "18080".forEachIndexed { index, digit ->
                onNodeWithTag(LOCAL_PORT_TAG).performTextInput(digit.toString())
                waitForIdle()
                typed.getOrNull(index - 2)?.let { state = state.copy(localPort = it) }
                waitForIdle()
            }
            assertEquals("18080", onNodeWithTag(LOCAL_PORT_TAG).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        }
    }

    /** The form gives way to the address, and Start to nothing: a screen reader is on what became of it. */
    @Test
    fun aStartedForwardIsReadWhereTheFormWas() {
        var state by mutableStateOf(ready)
        val reader = TestReader()
        val variant = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
        ScreenshotMatrix.render(variant, content = { reader.ProvideScreen { PortForwardScreen(state, onIntent = {}) } }) {
            reader.attach(this)
            readerSettles()
            assertEquals(emptyList(), reader.brought)
            state = ready.copy(step = StartStep.Connecting)
            readerSettles()
            assertEquals(emptyList(), reader.brought, "while it starts")
            state = started(PortForwardState.Active(41873, PortForwardTraffic(0, 0)), "http://127.0.0.1:41873")
            readerSettles()
            assertTrue("127.0.0.1:41873" in reader.on.orEmpty(), "${reader.on}")
        }
    }

    /**
     * A start that fails without a question before it leaves the form where it was: the focus is on Start again and the reader
     * stays, as nothing new is on the screen. After a question the form is a new step.
     */
    @Test
    fun aStartThatFailsIsNoNewStepUnlessAQuestionCameBefore() {
        val failed = StartStep.Failed(StartFailure.Forward(PortForwardFailure.LocalPortInUse(8080)))
        val question = WriteTarget("PRD", "prod-eu", Environment.PRODUCTION, "shop", "Pod", listOf(pod.name))
        var state by mutableStateOf(ready)
        val reader = TestReader()
        val variant = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
        ScreenshotMatrix.render(variant, content = {
            reader.ProvideScreen {
                // As the shell gives it to a screen whose title is not the route's.
                Box {
                    LocalPaneTitles.current?.let { PaneTitle(PANE, it) }
                    PortForwardScreen(state, onIntent = {})
                }
            }
        }) {
            reader.attach(this)
            onRoot().performKeyInput { pressKey(Key.Tab) }
            onNodeWithTag(START_TAG).requestFocus()
            for (step in listOf(StartStep.Planning, StartStep.Connecting, failed)) {
                state = ready.copy(step = step)
                readerSettles()
            }
            assertEquals(emptyList(), reader.brought)
            onNodeWithTag(START_TAG).assertIsFocused()
            for (step in listOf(StartStep.NeedsWindow(question), StartStep.Connecting, failed)) {
                state = ready.copy(step = step)
                readerSettles()
            }
            assertEquals(PANE, reader.on)
            assertEquals(2, reader.brought.distinct().size, "the question, then the form: ${reader.brought}")
        }
    }

    private companion object {
        const val PANE = "Forward of a pod"
    }
}
