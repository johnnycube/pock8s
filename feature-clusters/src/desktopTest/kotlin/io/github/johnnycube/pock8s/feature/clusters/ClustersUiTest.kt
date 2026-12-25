package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterIntent
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterScreen
import io.github.johnnycube.pock8s.feature.clusters.add.AddNotice
import io.github.johnnycube.pock8s.feature.clusters.add.AddStep
import io.github.johnnycube.pock8s.feature.clusters.add.AddTags
import io.github.johnnycube.pock8s.feature.clusters.add.ManualField
import io.github.johnnycube.pock8s.feature.clusters.add.SecretField
import io.github.johnnycube.pock8s.feature.clusters.add.SourceKind
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterTags
import io.github.johnnycube.pock8s.feature.clusters.common.FormField
import io.github.johnnycube.pock8s.feature.clusters.common.SecretFormField
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginIntent
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginScreen
import io.github.johnnycube.pock8s.feature.clusters.login.LoginTags
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsIntent
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.feature.clusters.settings.SettingsNotice
import io.github.johnnycube.pock8s.feature.clusters.settings.SettingsTags
import io.github.johnnycube.pock8s.feature.clusters.trust.TrustTags
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.testing.BackTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.assertOnlyTheSheetIsInReach
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The cluster screens driven by touch, over live ViewModels and the domain-testing fakes. */
@OptIn(ExperimentalTestApi::class)
class ClustersUiTest {
    private val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)
    private val expanded = ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK)

    /** Renders [content] with ViewModels in a scope that ends with the test. */
    private fun live(
        variant: ScreenshotVariant = compact,
        content: @Composable (CoroutineScope) -> Unit,
        block: DesktopComposeUiTest.() -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            ScreenshotMatrix.render(variant, content = { content(scope) }, block = block)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a homelab context suggested as production is unblocked by choosing Lab beside its opt-in`() {
        val harness = ClustersHarness()
        harness.file(ClustersHarness.fiveContexts.single { it.contextName == "homelab" })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.add(scope)
        try {
            ScreenshotMatrix.render(compact, height = 2000, content = { LiveAdd(viewModel) }) {
                viewModel.onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Picked(ClustersHarness.FILE_TEXT)))
                onNodeWithTag(AddTags.optIn("homelab")).performScrollTo().assertIsNotEnabled()
                onNodeWithTag(ClusterTags.environment(Environment.LAB)).performScrollTo().performClick()
                onNodeWithTag(AddTags.optIn("homelab")).performScrollTo().assertIsEnabled().performClick().assertIsOn()
                onNodeWithTag(AddTags.IMPORT).performScrollTo().assertIsEnabled().performClick()
            }
            assertEquals(Environment.LAB, harness.clusters.clusters.value.values.single().profile.environment)
        } finally {
            scope.cancel()
        }
    }

    /**
     * A double tap on the QR code opens one scanner (the SingleFlight wiring, through the screen), and after the second
     * refusal the notice's Open settings goes to the app's settings; a camera allowed there ends the notice.
     */
    @Test
    fun `a double tap scans once, and a lasting refusal offers the settings`() {
        val harness = ClustersHarness()
        val open = CompletableDeferred<Unit>()
        harness.pickers.hold = open
        harness.pickers.qr = PickResult.Failed(PickFailure.CAMERA_SETTINGS)
        harness.pickers.cameraAllowedInSettings = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.add(scope)
        try {
            ScreenshotMatrix.render(compact, content = { LiveAdd(viewModel) }) {
                onNodeWithTag(AddTags.source(SourceKind.QR)).performClick()
                onNodeWithTag(AddTags.source(SourceKind.QR)).performClick()
                assertEquals(1, harness.pickers.qrOpened)
                open.complete(Unit)
                waitForIdle()
                onNodeWithTag(ClusterTags.NOTICE_ACTION).assertIsDisplayed().performClick()
                waitForIdle()
                assertEquals(1, harness.pickers.settingsOpened)
                onNodeWithTag(ClusterTags.NOTICE).assertDoesNotExist()
            }
        } finally {
            scope.cancel()
        }
    }

    /** The one login of two clusters is named, not offered, and a provider that needs the permission asks for it on a tap. */
    @Test
    fun `the review and the login screen say who uses a login`() {
        live(content = { AddClusterScreen(ClustersSamples.addReviewSameLogin(), onIntent = {}) }) {
            onNodeWithTag(AddTags.sameLogin("prod-eu")).performScrollTo()
                .assert(hasText("Uses the same login as dev-frankfurt, staging: the provider, client and scopes are the same."))
            onNodeWithTag(AddTags.share("prod-eu")).assertIsOff()
        }
        live(content = { ClusterLoginScreen(ClustersSamples.loginActive(), onIntent = {}) }) {
            onNodeWithTag(LoginTags.SHARED).performScrollTo().assert(hasText("1 other cluster uses this login."))
        }
    }

    @Test
    fun `the login screen explains the local network and asks on the tap`() {
        val intents = mutableListOf<ClusterLoginIntent>()
        val state = ClustersSamples.loginLocalNetwork(LocalNetworkPermission.NOT_ASKED)
        live(content = { ClusterLoginScreen(state, onIntent = { intents += it }) }) {
            onNodeWithText("login.example.com is on your local network.", substring = true).performScrollTo().assertIsDisplayed()
            onNodeWithTag(LoginTags.GRANT).performScrollTo().performClick()
        }
        assertEquals(listOf<ClusterLoginIntent>(ClusterLoginIntent.GrantLocalNetwork), intents)
    }

    /** A file that did not arrive, one a lock cut off and one beyond the reads allowed at once each say so, in words. */
    @Test
    fun `a file read that did not end says why`() {
        listOf(
            PickFailure.TIMED_OUT to "The file did not arrive within 30 seconds",
            PickFailure.INTERRUPTED to "pock8s locked while the file was read",
            PickFailure.BUSY to "Two files opened earlier have not arrived yet",
        ).forEach { (failure, words) ->
            val harness = ClustersHarness()
            harness.pickers.file = PickResult.Failed(failure)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val viewModel = harness.add(scope)
            try {
                ScreenshotMatrix.render(compact, content = { LiveAdd(viewModel) }) {
                    onNodeWithTag(AddTags.source(SourceKind.FILE)).performClick()
                    waitForIdle()
                    onNodeWithText(words, substring = true).assertIsDisplayed()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    /**
     * The server is the whole host, not cut at a name's length. That it wraps instead of being elided, at twice the font
     * size on 320 dp too, the `add-review-scanned` goldens show: the text's own semantics carry the whole host either way.
     */
    @Test
    fun `the review shows a long server whole`() {
        ScreenshotMatrix.render(compact, height = 2000, content = { AddClusterScreen(ClustersSamples.addReviewScanned(), onIntent = {}) }) {
            onNodeWithTag(AddTags.server("lab-reader")).assert(hasText(ClustersSamples.LONG_SERVER))
        }
    }

    @Test
    fun `a pasted five-context kubeconfig becomes five clusters through the screens`() {
        val harness = ClustersHarness()
        harness.file(*ClustersHarness.fiveContexts.toTypedArray())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.add(scope)
        try {
            ScreenshotMatrix.render(expanded, height = 4000, content = { LiveAdd(viewModel) }) {
                onNodeWithTag(AddTags.source(SourceKind.PASTE)).performClick()
                onNodeWithTag(AddTags.PASTE_FIELD).performTextInput("apiVersion: v1\nkind: Config\n")
                onNodeWithTag(AddTags.PASTE_SUBMIT).performClick()
                // Unrecognised names are suggested as production, which takes no insecure opt-in.
                viewModel.onIntent(AddClusterIntent.SetEnvironment("homelab", Environment.DEVELOPMENT))
                viewModel.onIntent(AddClusterIntent.SetEnvironment("proxy", Environment.DEVELOPMENT))
                onNodeWithTag(AddTags.optIn("homelab")).performScrollTo().performClick()
                onNodeWithTag(AddTags.optIn("proxy")).performScrollTo().performClick()
                onNodeWithTag(AddTags.IMPORT).performScrollTo().assertIsEnabled().performClick()
                onNodeWithTag(AddTags.FINISH).assertExists()
            }
            assertEquals(5, harness.clusters.clusters.value.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a typed secret lives only in a field marked as a password`() {
        val harness = ClustersHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.add(scope)
        try {
            ScreenshotMatrix.render(compact, content = { LiveAdd(viewModel) }) {
                onNodeWithTag(AddTags.source(SourceKind.MANUAL)).performClick()
                onNodeWithTag(AddTags.secret(SecretField.TOKEN)).performScrollTo().performTextInput("typed-token-value")
                // Accessibility services read a password node masked; no other node may carry the value.
                val carriers = onAllNodes(hasText("typed-token-value", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
                assertTrue(carriers.all { SemanticsProperties.Password in it.config })
                onNodeWithTag(AddTags.secret(SecretField.TOKEN)).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the manual form adds nothing until the homelab warning is acknowledged`() {
        val harness = ClustersHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.add(scope)
        try {
            ScreenshotMatrix.render(compact, height = 2600, content = { LiveAdd(viewModel) }) {
                onNodeWithTag(AddTags.source(SourceKind.MANUAL)).performClick()
                onNodeWithTag(AddTags.manual(ManualField.NAME)).performTextInput("pi")
                onNodeWithTag(AddTags.manual(ManualField.SERVER)).performTextInput("https://192.168.1.10:6443")
                onNodeWithTag("add-tls-skip_verify").performScrollTo().performClick()
                onNodeWithTag(AddTags.secret(SecretField.TOKEN)).performScrollTo().performTextInput("t")
                onNodeWithTag(AddTags.MANUAL_SUBMIT).performScrollTo().performClick()
                assertTrue(harness.clusters.clusters.value.isEmpty())
                onNodeWithTag(AddTags.HOMELAB_ACK).performScrollTo().performClick()
                onNodeWithTag(AddTags.MANUAL_SUBMIT).performScrollTo().performClick()
                onNodeWithTag(AddTags.FINISH).assertExists()
            }
            assertTrue(harness.clusters.clusters.value.values.single().insecure)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `pinning takes a tap on the fingerprint screen`() {
        val harness = ClustersHarness(root = Route.Clusters)
        val lab = Fixtures.cluster()
        harness.seed(lab)
        harness.probe.default = Outcome.Success(ProbeResult(ClustersSamples.first, "v1.33.2"))
        live(content = { scope -> LiveTrust(remember { harness.trust(scope, lab.id) }) }) {
            onNodeWithText(ClustersSamples.first.display.substring(0, 19)).assertExists()
            onNodeWithTag(TrustTags.PIN).performScrollTo().performClick()
            onNodeWithTag(TrustTags.PIN).assertDoesNotExist()
        }
        assertEquals(ClustersSamples.first, harness.clusters.clusters.value.getValue(lab.id).endpoint.pin)
    }

    @Test
    fun `a changed CA offers no pin, only accepting with re-authentication`() {
        val harness = ClustersHarness(root = Route.Clusters)
        val lab = Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.Verified(TrustRoots.System, pin = ClustersSamples.first)))
        harness.seed(lab)
        harness.probe.default = Outcome.Success(ProbeResult(ClustersSamples.other))
        harness.prompt.cancel = true
        live(variant = expanded, content = { scope -> LiveTrust(remember { harness.trust(scope, lab.id) }) }) {
            onNodeWithTag(TrustTags.PIN).assertDoesNotExist()
            onNodeWithTag(TrustTags.ACCEPT).performClick()
        }
        assertEquals(1, harness.prompt.asked.size)
        assertEquals(ClustersSamples.first, harness.clusters.clusters.value.getValue(lab.id).endpoint.pin)
    }

    @Test
    fun `consent comes before the login button`() {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.seed(ClustersSamples.oidcCluster)
        harness.seed(ClustersSamples.identity)
        live(content = { scope -> LiveLogin(remember { harness.login(scope, ClustersSamples.oidcCluster.id) }) }) {
            onNodeWithTag(LoginTags.LOG_IN).assertDoesNotExist()
            onNodeWithTag(LoginTags.ALLOW).performScrollTo().performClick()
            onNodeWithTag(LoginTags.LOG_IN).performScrollTo().performClick()
        }
        assertEquals(setOf(ClustersSamples.oidcCluster.endpoint.origin), harness.consent.origins(ClustersSamples.identity.id))
    }

    /** Android's setting can make the login's time longer: the message says the time this login had. */
    @Test
    fun `a login that nobody finished says how long it waited`() {
        for (stage in listOf(LoginStage.NOT_RETURNED, LoginStage.NO_REDIRECT, LoginStage.NO_APP_LINK)) {
            for ((limit, minutes) in listOf(8.minutes to 8, null to 5)) {
                val failure = KubeFailure.LoginFailed(stage, limit = limit)
                val state = ClustersSamples.loginFailed(failure)
                ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
                    ClusterLoginScreen(state, onIntent = {})
                }) {
                    onNodeWithText("within $minutes minutes", substring = true).assertExists("$stage, $limit")
                }
            }
        }
    }

    @Test
    fun `removal needs the named confirmation and Keep keeps the cluster`() {
        val harness = ClustersHarness(root = Route.Clusters)
        val lab = Fixtures.cluster()
        harness.seed(lab)
        harness.navigator.drill(Route.ClusterSettings(lab.id))
        live(content = { scope -> LiveSettings(remember { harness.settings(scope, lab.id) }) }) {
            onNodeWithTag(SettingsTags.REMOVE).performScrollTo().performClick()
            onNodeWithTag(SettingsTags.KEEP).performClick()
            assertTrue(lab.id in harness.clusters.clusters.value)
            // The section on the page and the question both say what goes and what stays (RemoveCluster).
            val consequence = "Removes the cluster, its settings and its credentials from this device. Its lines in the action log " +
                "and the security log stay. Nothing changes on the cluster itself."
            onNodeWithText(consequence).assertExists()
            onNodeWithTag(SettingsTags.REMOVE).performScrollTo().performClick()
            onNodeWithText("Remove homelab").assertExists()
            onNodeWithText(consequence).assertExists()
            onNodeWithTag(SettingsTags.CONFIRM_REMOVE).performClick()
        }
        assertTrue(harness.clusters.clusters.value.isEmpty())
        assertEquals(Route.Clusters, harness.navigator.stack.value.top)
    }

    @Test
    fun `the pock8s link is a checkbox that is off until tapped and only for OIDC clusters`() {
        val harness = ClustersHarness(root = Route.Clusters)
        val cluster = ClustersSamples.oidcCluster
        harness.seed(cluster)
        harness.seed(ClustersSamples.identity)
        harness.seed(Fixtures.cluster(id = "token", name = "token", code = "TOK"))
        live(content = { scope -> LiveSettings(remember { harness.settings(scope, cluster.id) }) }) {
            onNodeWithTag(SettingsTags.APP_LINK).performScrollTo().assertIsOff().performClick()
            onNodeWithTag(SettingsTags.APP_LINK).assertIsOn()
            onNodeWithText(RedirectStyle.APP_LINK_URI, substring = true).assertExists()
        }
        assertEquals(RedirectStyle.APP_LINK, harness.clusters.clusters.value.getValue(cluster.id).loginRedirect)
        live(content = { scope -> LiveSettings(remember { harness.settings(scope, ClusterId("token")) }) }) {
            onNodeWithTag(SettingsTags.NAME).assertExists()
            onNodeWithTag(SettingsTags.APP_LINK).assertDoesNotExist()
        }
    }

    /** On a tablet the login section sits below the server: the address to allow at the provider is reached by scrolling. */
    @Test
    fun `the redirect URI of the pock8s link scrolls into view on a wide window`() {
        val harness = ClustersHarness(root = Route.Clusters)
        val cluster = ClustersSamples.oidcCluster
        harness.seed(cluster)
        harness.seed(ClustersSamples.identity)
        live(expanded, content = { scope -> LiveSettings(remember { harness.settings(scope, cluster.id) }) }) {
            onNodeWithText(RedirectStyle.APP_LINK_URI).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun `the save button waits for a change of name`() {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.seed(Fixtures.cluster(auth = AuthRef.Anonymous))
        live(content = { scope -> LiveSettings(remember { harness.settings(scope, Fixtures.cluster().id) }) }) {
            onNodeWithTag(SettingsTags.SAVE_NAME).assertIsNotEnabled()
            onNodeWithTag(SettingsTags.NAME).performTextReplacement("homelab-2")
            onNodeWithTag(SettingsTags.SAVE_NAME).assertIsEnabled().performClick()
        }
        assertEquals("homelab-2", harness.clusters.clusters.value.values.single().name)
    }

    /** Add stands at the end of a long form: tapped with a field missing, the form scrolls to that field, every time. */
    @Test
    fun `add with a missing field brings that field into view`() {
        val harness = ClustersHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.add(scope)
        try {
            viewModel.onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
            ScreenshotMatrix.render(compact, height = 640, content = { LiveAdd(viewModel) }) {
                repeat(2) {
                    onNodeWithTag(AddTags.MANUAL_SUBMIT).performScrollTo().performClick()
                    waitForIdle()
                    onNodeWithTag(AddTags.manual(ManualField.NAME)).assertIsDisplayed()
                }
                onNodeWithTag(AddTags.manual(ManualField.NAME)).performScrollTo().performTextInput("north")
                onNodeWithTag(AddTags.MANUAL_SUBMIT).performScrollTo().performClick()
                waitForIdle()
                onNodeWithTag(AddTags.manual(ManualField.SERVER)).assertIsDisplayed()
            }
        } finally {
            scope.cancel()
        }
    }

    /** What did not work is said where the user is, not above the fold of a page scrolled down to its button. */
    @Test
    fun `a notice shows while the page is scrolled down`() {
        ScreenshotMatrix.render(compact, height = 640, content = {
            var state by remember { mutableStateOf(ClustersSamples.addManual().copy(notice = null)) }
            AddClusterScreen(state, onIntent = {
                if (it == AddClusterIntent.SubmitManual) state = state.copy(notice = AddNotice.Failed(KubeFailure.Unreachable()))
            })
        }) {
            onNodeWithTag(AddTags.MANUAL_SUBMIT).performScrollTo().performClick()
            waitForIdle()
            onNodeWithTag(ClusterTags.NOTICE).assertIsDisplayed()
        }
        ScreenshotMatrix.render(compact, height = 640, content = {
            var state by remember { mutableStateOf(ClustersSamples.settings()) }
            ClusterSettingsScreen(state, onIntent = {
                if (it == ClusterSettingsIntent.AskRemove) state = state.copy(notice = SettingsNotice.Cancelled)
            })
        }) {
            onNodeWithTag(SettingsTags.REMOVE).performScrollTo().performClick()
            waitForIdle()
            onNodeWithTag(ClusterTags.NOTICE).assertIsDisplayed()
        }
    }

    /** A form keeps what was typed while its model answers late; Back closes the question to remove. */
    @Test
    fun `a field keeps every character while the model answers late`() {
        var value by mutableStateOf("")
        var heard by mutableStateOf(0)
        val typed = mutableListOf<Pair<String, Int>>()
        ScreenshotMatrix.render(compact, content = {
            Column {
                FormField(value, heard, { _, _ -> }, label = "Name", tag = "name")
                SecretFormField(value, heard, { text, edit -> typed += text to edit }, label = "Token", tag = "token")
            }
        }) {
            "homelab".forEachIndexed { index, letter ->
                onNodeWithTag("name").performTextInput(letter.toString())
                onNodeWithTag("token").performTextInput(letter.toString())
                waitForIdle()
                typed.getOrNull(index - 2)?.let { (text, edit) ->
                    value = text
                    heard = edit
                }
                waitForIdle()
            }
            listOf("name" to "homelab", "token" to "•".repeat(7)).forEach { (tag, text) ->
                assertEquals(text, onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            }
        }
    }

    @Test
    fun `system back closes the question to remove a cluster`() {
        val back = BackTester()
        val sent = mutableListOf<ClusterSettingsIntent>()
        ScreenshotMatrix.render(compact, content = {
            back.Provide { ClusterSettingsScreen(ClustersSamples.settings(confirmRemove = true), onIntent = { sent += it }) }
        }) {
            assertTrue(back.press())
            assertEquals(ClusterSettingsIntent.CancelRemove, sent.last())
        }
    }

    @Test
    fun `the question to remove a cluster closes off the settings and has one title`() =
        ScreenshotMatrix.render(compact, content = {
            ClusterSettingsScreen(ClustersSamples.settings(confirmRemove = true), onIntent = {})
        }) {
            assertOnlyTheSheetIsInReach()
            onAllNodes(isHeading()).assertCountEquals(1)
        }

    /** A form's field takes what its ViewModel takes, also between two answers: capitals, lengths, and no letter lost. */
    @Test
    fun `the fields of a new cluster never show what the form drops`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = ClustersHarness().add(scope)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
        val waiting = ArrayDeque<AddClusterIntent>()
        try {
            ScreenshotMatrix.render(compact, height = 2400, content = {
                val state by viewModel.state.collectAsState()
                AddClusterScreen(state, onIntent = { waiting += it })
            }) {
                fun check(tag: String, shown: String) {
                    waitForIdle()
                    assertEquals(shown, shownIn(tag))
                    while (waiting.isNotEmpty()) {
                        viewModel.onIntent(waiting.removeFirst())
                        waitForIdle()
                        assertEquals(shown, shownIn(tag))
                    }
                }
                val code = AddTags.manual(ManualField.CODE)
                "labxy".forEach { onNodeWithTag(code).performTextInput(it.toString()) }
                check(code, "LABX")
                val name = AddTags.manual(ManualField.NAME)
                onNodeWithTag(name).performTextInput("n".repeat(300))
                check(name, "n".repeat(253))
                val server = AddTags.manual(ManualField.SERVER)
                onNodeWithTag(server).performTextInput("s".repeat(2100))
                check(server, "s".repeat(2048))
                val token = AddTags.secret(SecretField.TOKEN)
                onNodeWithTag(token).performTextInput("t".repeat(64 * 1024 + 5))
                viewModel.onIntent(waiting.removeFirst())
                check(token, "")
                onNodeWithText("Longer than 64 KB, so nothing of it was kept.").assertExists()
                assertEquals("LABX", viewModel.state.value.manual[ManualField.CODE])
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the name and code of a cluster never show what is not saved`() {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.seed(ClustersSamples.oidcCluster)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.settings(scope, ClustersSamples.oidcCluster.id)
        val waiting = ArrayDeque<ClusterSettingsIntent>()
        try {
            ScreenshotMatrix.render(compact, height = 2400, content = {
                val state by viewModel.state.collectAsState()
                ClusterSettingsScreen(state, onIntent = { waiting += it })
            }) {
                fun answer() {
                    while (waiting.isNotEmpty()) {
                        viewModel.onIntent(waiting.removeFirst())
                        waitForIdle()
                    }
                }
                onNodeWithTag(SettingsTags.CODE).performTextClearance()
                "labxy".forEach { onNodeWithTag(SettingsTags.CODE).performTextInput(it.toString()) }
                onNodeWithTag(SettingsTags.NAME).performTextReplacement("n".repeat(300))
                waitForIdle()
                assertEquals("LABX", shownIn(SettingsTags.CODE))
                assertEquals("n".repeat(253), shownIn(SettingsTags.NAME))
                answer()
                assertEquals("LABX", shownIn(SettingsTags.CODE))
                onNodeWithTag(SettingsTags.SAVE_NAME).performScrollTo().performClick()
                answer()
                assertEquals("LABX", harness.clusters.clusters.value.getValue(ClustersSamples.oidcCluster.id).profile.code)
                assertEquals("LABX", shownIn(SettingsTags.CODE))
            }
        } finally {
            scope.cancel()
        }
    }

    private fun DesktopComposeUiTest.shownIn(tag: String): String =
        onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    /** What is typed while the cluster is added is not in it, so the fields take nothing. */
    @Test
    fun `the fields of a new cluster are closed while it is added`() {
        val stored = CompletableDeferred<Unit>()
        val harness = ClustersHarness().apply { beforeSave = { stored.await() } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.add(scope)
        try {
            viewModel.onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
            ScreenshotMatrix.render(compact, height = 2400, content = {
                val state by viewModel.state.collectAsState()
                AddClusterScreen(state, viewModel::onIntent)
            }) {
                val name = AddTags.manual(ManualField.NAME)
                val token = AddTags.secret(SecretField.TOKEN)
                onNodeWithTag(name).performTextInput("north")
                onNodeWithTag(AddTags.manual(ManualField.SERVER)).performTextInput("https://north.example.com:6443")
                onNodeWithTag(token).performTextInput("typed")
                onNodeWithTag(AddTags.MANUAL_SUBMIT).performClick()
                waitForIdle()
                assertTrue(viewModel.state.value.busy)
                val fields = listOf(name, AddTags.manual(ManualField.CODE), AddTags.manual(ManualField.PIN), token)
                fields.forEach { onNodeWithTag(it).assertIsNotEnabled() }
                stored.complete(Unit)
                waitForIdle()
                assertEquals(AddStep.DONE, viewModel.state.value.step)
            }
        } finally {
            scope.cancel()
        }
    }
}
