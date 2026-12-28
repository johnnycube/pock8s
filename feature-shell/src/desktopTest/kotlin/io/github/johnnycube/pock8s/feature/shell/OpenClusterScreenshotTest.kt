package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.RequestedServer
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Another app's request to open a cluster, over the shell (spec, "Open from another app"): the question, the chooser
 * and the notice, in the matrix and with twice the font size on a 320 dp phone, where nothing may be cut.
 */
@OptIn(ExperimentalTestApi::class)
class OpenClusterScreenshotTest {
    private fun choice(config: io.github.johnnycube.pock8s.domain.model.ClusterConfig, credential: CredentialKind) =
        OpenClusterChoice(ShellBadges.cluster(config), RequestedServer.display(config.endpoint.server), credential)

    private val prodAdmin = Fixtures.cluster(
        id = "prod-admin",
        name = "prod-eu-1 admin (break glass)",
        code = "PRA",
        environment = Environment.PRODUCTION,
        endpoint = Fixtures.endpoint("https://prod-eu-1.example.com:6443"),
        auth = AuthRef.Oidc(IdentityId("corp")),
    )

    private val question = ShellSamples.listShown.copy(
        openCluster = OpenClusterPrompt.Question(choice(ShellHarness.STAGING, CredentialKind.TOKEN), closesWork = true),
    )

    private val chooser = ShellSamples.home.copy(
        openCluster = OpenClusterPrompt.Chooser(
            servers = listOf("https://prod-eu-1.example.com:6443"),
            clusters = listOf(choice(ShellHarness.PROD, CredentialKind.CERTIFICATE), choice(prodAdmin, CredentialKind.OIDC)),
            closesWork = false,
        ),
    )

    private val none = ShellSamples.home.copy(
        openCluster = OpenClusterPrompt.NotFound(listOf("https://api.a-rather-long-cluster-name.k8s.internal.example.com:16443")),
    )

    /** A registered name holding direction marks and an address of the full 255 characters: shown whole, marked. */
    private val hostile = ShellSamples.home.copy(
        openCluster = OpenClusterPrompt.Chooser(
            servers = listOf("https://" + "a".repeat(63) + "." + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(50) + ":6443"),
            clusters = listOf(
                OpenClusterChoice(
                    ShellBadges.cluster(prodAdmin).copy(name = "prod‮gnp.evil‬ admin"),
                    "https://prod-eu-1.example.com:6443/k8s/clusters/c-m-1234",
                    CredentialKind.UNSUPPORTED,
                ),
            ),
            closesWork = true,
        ),
    )

    private fun capture(name: String, state: ShellState) {
        ScreenshotMatrix.capture(name) { ShellScreen(state, onIntent = {}) }
        ScreenshotMatrix.captureLargeFont(name) { ShellScreen(state, onIntent = {}) }
    }

    /** A picture of the guide: the request came while the user looked at a list. */
    private fun captureOverList(name: String, state: ShellState) {
        ScreenshotMatrix.capture(name, interact = { assertListBehind() }) { OverSampleList(state) }
        ScreenshotMatrix.captureLargeFont(name) { OverSampleList(state) }
    }

    @Test fun question() = captureOverList("shell-open-cluster-question", question)

    @Test fun chooser() = capture("shell-open-cluster-chooser", chooser)

    @Test fun none() = capture("shell-open-cluster-none", none)

    @Test fun hostile() = capture("shell-open-cluster-hostile", hostile)

    /** The notice after a request opened a cluster without a question, with a long name. */
    @Test fun opened() = captureOverList(
        "shell-open-cluster-opened",
        ShellSamples.listShown.copy(
            openedByRequest = ShellBadges.cluster(prodAdmin).copy(name = "prod-eu-1 admin (break glass) for the payments team"),
        ),
    )

    @Test
    fun `the buttons answer, and only Back and Esc act while it asks`() {
        val sent = mutableListOf<ShellIntent>()
        for (size in ScreenshotSize.entries) {
            sent.clear()
            val variant = ScreenshotVariant(size, ScreenshotTheme.DARK)
            ScreenshotMatrix.render(variant, content = { ShellScreen(question, onIntent = { sent += it }) }) {
                mainClock.advanceTimeBy(TAP_GUARD.inWholeMilliseconds)
                onNodeWithTag(OpenClusterTags.OPEN).assertIsDisplayed().performClick()
                onNodeWithTag(OpenClusterTags.STAY).assertIsDisplayed().performClick()
                // A shell key: it would select all namespaces behind the question, so it does nothing.
                onNodeWithTag(ShellTags.ROOT).performKeyInput { pressKey(Key.Zero) }
                // Esc is the open sheet's own and dismisses it, as the shell's Back would.
                onNodeWithTag(ShellTags.ROOT).performKeyInput { pressKey(Key.Escape) }
            }
            assertEquals(
                listOf(
                    ShellIntent.OpenRequestedCluster(ShellHarness.STAGING.id),
                    ShellIntent.DismissOpenCluster,
                    ShellIntent.DismissOpenCluster,
                ),
                sent.withoutLifecycle(),
                "$size",
            )
        }
    }

    /** At twice the font size on the narrowest phone the hostile chooser scrolls: its row and its buttons are reachable. */
    @Test
    fun `nothing is out of reach with large text`() {
        val sent = mutableListOf<ShellIntent>()
        runDesktopComposeUiTest(ScreenshotMatrix.LARGE_FONT_WIDTH, 1600, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                    Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)) {
                        ShellScreen(hostile, onIntent = { sent += it })
                    }
                }
            }
            mainClock.advanceTimeBy(TAP_GUARD.inWholeMilliseconds)
            onNodeWithTag(OpenClusterTags.STAY).assertIsDisplayed()
            onNodeWithTag(OpenClusterTags.choice("PRA")).performScrollTo().assertIsDisplayed().performClick()
        }
        assertEquals(listOf<ShellIntent>(ShellIntent.OpenRequestedCluster(ClusterId("prod-admin"))), sent.withoutLifecycle())
    }

    /** The word stands on the demo's card, in the question and in the chooser, and on no other card. */
    @Test
    fun `the card of the demo cluster says Demo`() {
        val demo = choice(ShellHarness.DEMO, CredentialKind.NONE)
        val lab = choice(ShellHarness.LAB, CredentialKind.TOKEN)
        val prompts = listOf(
            OpenClusterPrompt.Question(demo, closesWork = false),
            OpenClusterPrompt.Chooser(listOf(demo.server), listOf(demo, lab), closesWork = false),
        )
        val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)
        for (prompt in prompts) {
            val state = ShellSamples.home.copy(openCluster = prompt)
            ScreenshotMatrix.render(compact, content = { ShellScreen(state, onIntent = {}) }) {
                // One node says it, and that node is the card with the demo's code.
                onNode(hasText("Demo") and hasAnyAncestor(hasTestTag(OpenClusterTags.OVERLAY)))
                    .assertIsDisplayed()
                    .assert(hasText("DEMO"))
            }
        }
    }

    @Test
    fun `a chooser row opens its cluster`() {
        val sent = mutableListOf<ShellIntent>()
        val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)
        ScreenshotMatrix.render(compact, content = { ShellScreen(chooser, onIntent = { sent += it }) }) {
            mainClock.advanceTimeBy(TAP_GUARD.inWholeMilliseconds)
            onNodeWithTag(OpenClusterTags.choice("PRA")).assertHasClickAction().performClick()
        }
        assertEquals(listOf<ShellIntent>(ShellIntent.OpenRequestedCluster(ClusterId("prod-admin"))), sent.withoutLifecycle())
    }

    /**
     * A newer request swaps the prompt under the finger. A tap on the buttons or rows counts only once the prompt has
     * been on the screen for [TAP_GUARD], after it appeared and after its content changed.
     */
    @Test
    fun `a tap in the first half second of a prompt is ignored`() {
        val sent = mutableListOf<ShellIntent>()
        var state by mutableStateOf(question)
        runDesktopComposeUiTest(400, 860, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            mainClock.autoAdvance = false
            setContent {
                Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) { ShellScreen(state, onIntent = { sent += it }) }
            }
            mainClock.advanceTimeByFrame()
            onNodeWithTag(OpenClusterTags.OPEN).performClick()
            onNodeWithTag(OpenClusterTags.STAY).performClick()
            assertEquals(emptyList(), sent.withoutLifecycle(), "too early")
            mainClock.advanceTimeBy(TAP_GUARD.inWholeMilliseconds)
            onNodeWithTag(OpenClusterTags.OPEN).performClick()
            assertEquals(listOf<ShellIntent>(ShellIntent.OpenRequestedCluster(ShellHarness.STAGING.id)), sent.withoutLifecycle())

            // The newest request wins: another prompt in its place, and the guard starts again.
            sent.clear()
            state = chooser
            mainClock.advanceTimeByFrame()
            onNodeWithTag(OpenClusterTags.choice("PRA")).performClick()
            onNodeWithTag(OpenClusterTags.STAY).performClick()
            assertEquals(emptyList(), sent.withoutLifecycle(), "too early for the new prompt")
            mainClock.advanceTimeBy(TAP_GUARD.inWholeMilliseconds)
            onNodeWithTag(OpenClusterTags.choice("PRA")).performClick()
            assertEquals(listOf<ShellIntent>(ShellIntent.OpenRequestedCluster(ClusterId("prod-admin"))), sent.withoutLifecycle())
        }
    }

    /** The shell says when it comes on the screen and when it leaves it, by the lifecycle it is composed in. */
    @Test
    fun `the shell reports when its lifecycle starts and stops`() {
        val sent = mutableListOf<ShellIntent>()
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.currentState = Lifecycle.State.CREATED
        runDesktopComposeUiTest(400, 860, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                        ShellScreen(ShellSamples.home, onIntent = { sent += it })
                    }
                }
            }
            waitForIdle()
            assertEquals(emptyList(), sent.filterIsInstance<ShellIntent.ShellOnScreen>(), "created, not started")
            owner.registry.currentState = Lifecycle.State.RESUMED
            waitForIdle()
            assertEquals(listOf(ShellIntent.ShellOnScreen(true)), sent.filterIsInstance<ShellIntent.ShellOnScreen>())
            owner.registry.currentState = Lifecycle.State.CREATED
            waitForIdle()
            assertEquals(
                listOf(ShellIntent.ShellOnScreen(true), ShellIntent.ShellOnScreen(false)),
                sent.filterIsInstance<ShellIntent.ShellOnScreen>(),
            )
        }
    }

    private fun List<ShellIntent>.withoutLifecycle() = filterNot { it is ShellIntent.ShellOnScreen }
}
