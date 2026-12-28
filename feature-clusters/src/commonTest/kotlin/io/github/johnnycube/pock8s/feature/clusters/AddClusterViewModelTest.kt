package io.github.johnnycube.pock8s.feature.clusters

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterIntent
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterViewModel
import io.github.johnnycube.pock8s.feature.clusters.add.AddNotice
import io.github.johnnycube.pock8s.feature.clusters.add.AddStep
import io.github.johnnycube.pock8s.feature.clusters.add.ChoiceError
import io.github.johnnycube.pock8s.feature.clusters.add.HomelabRules
import io.github.johnnycube.pock8s.feature.clusters.add.ManualAuth
import io.github.johnnycube.pock8s.feature.clusters.add.ManualForm
import io.github.johnnycube.pock8s.feature.clusters.add.ManualTls
import io.github.johnnycube.pock8s.feature.clusters.add.OptInBlock
import io.github.johnnycube.pock8s.feature.clusters.add.PasteState
import io.github.johnnycube.pock8s.feature.clusters.add.ResultRow
import io.github.johnnycube.pock8s.feature.clusters.add.ReviewRow
import io.github.johnnycube.pock8s.feature.clusters.add.SourceKind
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The add-cluster flow from a kubeconfig file to stored clusters, over the domain-testing fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class AddClusterViewModelTest {
    private fun addTest(
        harness: ClustersHarness = ClustersHarness(),
        saved: SavedStateHandle = SavedStateHandle(),
        block: suspend TestScope.(ClustersHarness, AddClusterViewModel) -> Unit,
    ) = runTest(UnconfinedTestDispatcher()) {
        val viewModel = harness.add(backgroundScope, saved)
        backgroundScope.launch { viewModel.state.collect {} }
        block(harness, viewModel)
    }

    private fun AddClusterViewModel.load(content: SecretValue = ClustersHarness.FILE_TEXT) =
        onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Picked(content)))

    private fun AddClusterViewModel.row(context: String): ReviewRow = assertNotNull(
        state.value.review?.rows?.firstOrNull { it.contextName == context },
    )

    @Test
    fun `importing a five-context kubeconfig creates five clusters`() = addTest { harness, viewModel ->
        harness.file(*ClustersHarness.fiveContexts.toTypedArray())
        viewModel.load()

        val review = assertNotNull(viewModel.state.value.review)
        assertEquals(AddStep.REVIEW, viewModel.state.value.step)
        assertEquals(listOf("prod-eu", "staging", "dev", "homelab", "proxy"), review.rows.map { it.contextName })
        // The two homelab contexts wait for their opt-in. Their names say nothing, so they are suggested as production,
        // which never takes an insecure opt-in: the user says what they are first, then ticks it.
        assertEquals(listOf(true, true, true, false, false), review.rows.map { it.willImport })
        assertEquals(OptInBlock.PRODUCTION, viewModel.row("homelab").optInBlock(InsecureOptIn.INSECURE_SKIP_VERIFY))
        viewModel.onIntent(AddClusterIntent.SetEnvironment("homelab", Environment.DEVELOPMENT))
        viewModel.onIntent(AddClusterIntent.SetEnvironment("proxy", Environment.DEVELOPMENT))
        viewModel.onIntent(AddClusterIntent.SetOptIn("homelab", InsecureOptIn.INSECURE_SKIP_VERIFY, true))
        viewModel.onIntent(AddClusterIntent.SetOptIn("proxy", InsecureOptIn.PLAIN_HTTP, true))
        assertEquals(5, viewModel.state.value.review?.importCount)

        viewModel.onIntent(AddClusterIntent.Import)

        val stored = harness.clusters.clusters.value.values
        assertEquals(5, stored.size)
        assertEquals(setOf("prod-eu", "staging", "dev", "homelab", "proxy"), stored.map { it.name }.toSet())
        assertTrue(stored.all { it.profile.writePolicy == WritePolicy.WRITE_WINDOW })
        assertEquals(AddStep.DONE, viewModel.state.value.step)
        assertEquals(5, viewModel.state.value.result.filterIsInstance<ResultRow.Imported>().size)
        assertNull(viewModel.state.value.review)
    }

    /** What escapes a coroutine of the screen ends the app. */
    private fun withoutCrash(harness: ClustersHarness, block: (AddClusterViewModel) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val escaped = mutableListOf<Throwable>()
        val handler = CoroutineExceptionHandler { _, failure -> escaped += failure }
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler) + handler)
        val viewModel = harness.add(scope)
        scope.launch { viewModel.state.collect {} }
        block(viewModel)
        scope.cancel()
        assertEquals(emptyList(), escaped)
    }

    @Test
    fun `a security log that cannot be written does not end the import`() {
        val harness = ClustersHarness()
        withoutCrash(harness) { viewModel ->
            harness.file(Fixtures.tokenContext("a"), Fixtures.tokenContext("b"))
            viewModel.load()
            harness.log.failure = IllegalStateException("disk full")
            viewModel.onIntent(AddClusterIntent.Import)
            assertEquals(AddStep.DONE, viewModel.state.value.step)
            assertEquals(2, harness.clusters.clusters.value.size)
        }
    }

    @Test
    fun `clusters that cannot be read are a failure of the import and not the end of the app`() {
        val harness = ClustersHarness()
        withoutCrash(harness) { viewModel ->
            harness.file(Fixtures.tokenContext("a"))
            viewModel.load()
            harness.clustersUnreadable = true
            viewModel.onIntent(AddClusterIntent.Import)
            assertIs<AddNotice.Failed>(viewModel.state.value.notice)
            assertFalse(viewModel.state.value.busy)
        }
    }

    @Test
    fun `the result names the next steps of each cluster`() = addTest { harness, viewModel ->
        harness.file(*ClustersHarness.fiveContexts.toTypedArray())
        viewModel.load()
        viewModel.onIntent(AddClusterIntent.SetEnvironment("homelab", Environment.DEVELOPMENT))
        viewModel.onIntent(AddClusterIntent.SetOptIn("homelab", InsecureOptIn.INSECURE_SKIP_VERIFY, true))
        viewModel.onIntent(AddClusterIntent.Import)

        val rows = viewModel.state.value.result.filterIsInstance<ResultRow.Imported>().associateBy { it.name }
        assertTrue(assertNotNull(rows["prod-eu"]).needsTrust)
        assertTrue(assertNotNull(rows["dev"]).needsLogin)
        assertTrue(assertNotNull(rows["homelab"]).insecure)
        assertFalse(assertNotNull(rows["homelab"]).needsTrust)
        assertEquals(1, viewModel.state.value.dropped)

        val dev = assertNotNull(rows["dev"])
        viewModel.onIntent(AddClusterIntent.OpenLogin(dev.id))
        assertEquals(Route.ClusterLogin(dev.id), harness.navigator.stack.value.top)
    }

    @Test
    fun `blocked contexts are shown with their findings and never imported`() = addTest { harness, viewModel ->
        harness.file(
            Fixtures.tokenContext("lab"),
            Fixtures.tokenContext("sso", issues = listOf(ImportIssue.FileReference("token-file"))),
            ClustersHarness.context(
                "leaky",
                "http://10.0.0.9:8080",
                io.github.johnnycube.pock8s.domain.model.AuthPreview.Token,
                io.github.johnnycube.pock8s.domain.model.ImportedCredential.Token(SecretValue("t")),
                io.github.johnnycube.pock8s.domain.model.TlsPreview(io.github.johnnycube.pock8s.domain.model.TlsPreviewMode.PLAIN_HTTP),
                listOf(ImportIssue.PlainHttp),
            ),
        )
        viewModel.load()
        assertEquals(listOf(ImportIssue.FileReference("token-file")), viewModel.row("sso").blockers)
        assertTrue(ImportIssue.CredentialsOverPlainHttp in viewModel.row("leaky").blockers)
        viewModel.onIntent(AddClusterIntent.SetEnvironment("leaky", Environment.DEVELOPMENT))
        assertEquals(OptInBlock.CREDENTIALS, viewModel.row("leaky").optInBlock(InsecureOptIn.PLAIN_HTTP))

        viewModel.onIntent(AddClusterIntent.Select("sso", true))
        viewModel.onIntent(AddClusterIntent.SetOptIn("leaky", InsecureOptIn.PLAIN_HTTP, true))
        assertFalse(viewModel.row("sso").willImport)
        assertFalse(viewModel.row("leaky").willImport)

        viewModel.onIntent(AddClusterIntent.Import)
        assertEquals(listOf("lab"), harness.clusters.clusters.value.values.map { it.name })
        assertEquals(2, viewModel.state.value.dropped)
    }

    @Test
    fun `skip-verify cannot be chosen for an OIDC login and is withdrawn when one is chosen`() {
        assertEquals(
            OptInBlock.LOGIN,
            HomelabRules.block(InsecureOptIn.INSECURE_SKIP_VERIFY, Environment.LAB, sendsCredentials = true, login = true),
        )
        assertNull(HomelabRules.block(InsecureOptIn.INSECURE_SKIP_VERIFY, Environment.LAB, sendsCredentials = true, login = false))
        val form = ManualForm(tls = ManualTls.SKIP_VERIFY, homelabAcknowledged = true)
        assertEquals(form, form.normalised())
        assertEquals(ManualTls.VERIFIED, form.copy(auth = ManualAuth.OIDC).normalised().tls)
    }

    @Test
    fun `homelab opt-ins are unavailable for production and withdrawn when a context becomes production`() = addTest { harness, viewModel ->
        harness.file(*ClustersHarness.fiveContexts.toTypedArray())
        viewModel.load()
        viewModel.onIntent(AddClusterIntent.SetEnvironment("homelab", Environment.DEVELOPMENT))
        viewModel.onIntent(AddClusterIntent.SetOptIn("homelab", InsecureOptIn.INSECURE_SKIP_VERIFY, true))
        assertTrue(viewModel.row("homelab").willImport)

        viewModel.onIntent(AddClusterIntent.SetEnvironment("homelab", Environment.PRODUCTION))
        val row = viewModel.row("homelab")
        assertEquals(OptInBlock.PRODUCTION, row.optInBlock(InsecureOptIn.INSECURE_SKIP_VERIFY))
        assertTrue(row.choice.optIns.isEmpty())
        assertTrue(ChoiceError.OPT_IN_MISSING in row.errors)
        assertFalse(viewModel.state.value.review!!.canImport)

        viewModel.onIntent(AddClusterIntent.SetOptIn("homelab", InsecureOptIn.INSECURE_SKIP_VERIFY, true))
        assertTrue(viewModel.row("homelab").choice.optIns.isEmpty())

        // Deselecting the production homelab lets the rest go; nothing insecure reaches production.
        viewModel.onIntent(AddClusterIntent.Select("homelab", false))
        viewModel.onIntent(AddClusterIntent.Import)
        assertTrue(harness.clusters.clusters.value.values.none { it.profile.isProduction && it.insecure })
    }

    /** The import refuses both, so the review says it at the field, also when a cluster has the name already. */
    @Test
    fun `the name and the code of the demo wait for others`() = addTest { harness, viewModel ->
        harness.file(Fixtures.tokenContext("a"), Fixtures.tokenContext("b"))
        viewModel.load()
        viewModel.onIntent(AddClusterIntent.Rename("a", " Demo "))
        viewModel.onIntent(AddClusterIntent.Recode("b", "DEMO"))
        assertEquals(setOf(ChoiceError.DEMO_NAME), viewModel.row("a").errors)
        assertEquals(setOf(ChoiceError.DEMO_CODE), viewModel.row("b").errors)
        assertFalse(viewModel.state.value.review!!.canImport)
        viewModel.onIntent(AddClusterIntent.Import)
        assertTrue(harness.clusters.clusters.value.isEmpty())

        viewModel.onIntent(AddClusterIntent.Rename("a", "demo-2"))
        viewModel.onIntent(AddClusterIntent.Recode("b", "DEM"))
        assertTrue(viewModel.state.value.review!!.canImport)
    }

    @Test
    fun `duplicate names wait for a rename`() = addTest { harness, viewModel ->
        harness.clusters.save(Fixtures.cluster(name = "lab"))
        harness.file(Fixtures.tokenContext("a"), Fixtures.tokenContext("b"))
        viewModel.load()
        viewModel.onIntent(AddClusterIntent.Rename("a", "LAB"))
        viewModel.onIntent(AddClusterIntent.Rename("b", "north"))
        viewModel.onIntent(AddClusterIntent.Recode("b", "b"))
        assertEquals(setOf(ChoiceError.DUPLICATE_NAME), viewModel.row("a").errors)
        assertEquals(setOf(ChoiceError.INVALID_CODE), viewModel.row("b").errors)
        assertFalse(viewModel.state.value.review!!.canImport)

        viewModel.onIntent(AddClusterIntent.Import)
        assertEquals(1, harness.clusters.clusters.value.size)

        viewModel.onIntent(AddClusterIntent.Rename("a", "attic"))
        viewModel.onIntent(AddClusterIntent.Recode("b", "nor"))
        viewModel.onIntent(AddClusterIntent.Import)
        assertEquals(setOf("lab", "attic", "north"), harness.clusters.clusters.value.values.map { it.name }.toSet())
        assertEquals("NOR", harness.clusters.clusters.value.values.first { it.name == "north" }.profile.code)
    }

    @Test
    fun `no secret reaches the state or the saved state`() {
        val saved = SavedStateHandle()
        addTest(saved = saved) { harness, viewModel ->
            harness.file(*ClustersHarness.fiveContexts.toTypedArray())
            viewModel.onIntent(AddClusterIntent.Choose(SourceKind.PASTE))
            viewModel.onIntent(AddClusterIntent.Paste("token: pasted-secret"))
            viewModel.onIntent(AddClusterIntent.SubmitPaste)
            val dump = viewModel.state.value.toString()
            listOf("token-of-prod-eu", "key-of-staging", "token-of-homelab", "pasted-secret").forEach { secret ->
                assertFalse(secret in dump, secret)
                assertFalse(saved.keys().any { key -> secret in saved.get<Any?>(key).toString() }, secret)
            }
        }
    }

    @Test
    fun `oversized and binary content never reaches the reader`() = addTest { harness, viewModel ->
        viewModel.load(SecretValue("x".repeat(KubeconfigLimits.MAX_CHARS + 1)))
        assertEquals(AddNotice.TooLarge, viewModel.state.value.notice)
        viewModel.load(SecretValue("apiVersion: v1\u0000\u0001"))
        assertEquals(AddNotice.NotText, viewModel.state.value.notice)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.PASTE))
        viewModel.onIntent(AddClusterIntent.Paste("y".repeat(KubeconfigLimits.MAX_CHARS + 10)))
        assertTrue(viewModel.state.value.paste.tooLarge)
        viewModel.onIntent(AddClusterIntent.SubmitPaste)
        assertEquals(AddNotice.TooLarge, viewModel.state.value.notice)
        assertTrue(harness.reader.reads.isEmpty())
    }

    @Test
    fun `a file that is not a kubeconfig says so and the platform failures are named`() = addTest { harness, viewModel ->
        harness.reader.result = Outcome.Failure(KubeFailure.InvalidKubeconfig("not a kubeconfig"))
        viewModel.load()
        assertEquals(AddNotice.NotKubeconfig, viewModel.state.value.notice)
        viewModel.onIntent(AddClusterIntent.Picked(SourceKind.QR, PickResult.Failed(PickFailure.CAMERA_DENIED)))
        assertEquals(AddNotice.CameraDenied, viewModel.state.value.notice)
        viewModel.onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Failed(PickFailure.TIMED_OUT)))
        assertEquals(AddNotice.FileTimedOut, viewModel.state.value.notice)
        viewModel.onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Failed(PickFailure.BUSY)))
        assertEquals(AddNotice.FileBusy, viewModel.state.value.notice)
        viewModel.onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Failed(PickFailure.INTERRUPTED)))
        assertEquals(AddNotice.FileInterrupted, viewModel.state.value.notice)
        viewModel.onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Cancelled))
        assertEquals(AddStep.CHOOSE, viewModel.state.value.step)
    }

    @Test
    fun `the choices survive a new ViewModel on the same saved state`() {
        val saved = SavedStateHandle()
        val harness = ClustersHarness()
        harness.file(*ClustersHarness.fiveContexts.toTypedArray())
        runTest(UnconfinedTestDispatcher()) {
            val first = harness.add(backgroundScope, saved)
            first.load()
            first.onIntent(AddClusterIntent.Rename("prod-eu", "frankfurt"))
            first.onIntent(AddClusterIntent.SetEnvironment("prod-eu", Environment.STAGING))
            first.onIntent(AddClusterIntent.Select("dev", false))
        }
        runTest(UnconfinedTestDispatcher()) {
            val second = harness.add(backgroundScope, saved)
            backgroundScope.launch { second.state.collect {} }
            // The review held the file's secrets and was not saved: it is lost and says so.
            assertEquals(AddStep.CHOOSE, second.state.value.step)
            assertEquals(AddNotice.ReviewLost, second.state.value.notice)
            second.load()
            assertEquals("frankfurt", second.row("prod-eu").choice.name)
            assertEquals(Environment.STAGING, second.row("prod-eu").choice.environment)
            assertFalse(second.row("dev").choice.selected)
        }
    }

    @Test
    fun `a locked vault drops the review and the typed secrets`() = addTest { harness, viewModel ->
        harness.file(Fixtures.tokenContext("lab"))
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
        viewModel.onIntent(AddClusterIntent.EditSecret(io.github.johnnycube.pock8s.feature.clusters.add.SecretField.TOKEN, "typed-token"))
        viewModel.load()
        assertEquals(AddStep.REVIEW, viewModel.state.value.step)

        harness.vault.lock()

        assertNull(viewModel.state.value.review)
        assertEquals(AddStep.CHOOSE, viewModel.state.value.step)
        assertEquals(AddNotice.ReviewLost, viewModel.state.value.notice)
        assertTrue(viewModel.state.value.manual.secrets.token.isEmpty)
    }

    @Test
    fun `leaving the flow forgets everything`() {
        val saved = SavedStateHandle()
        addTest(saved = saved) { harness, viewModel ->
            harness.file(Fixtures.tokenContext("lab"))
            viewModel.onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
            viewModel.onIntent(AddClusterIntent.EditManual(io.github.johnnycube.pock8s.feature.clusters.add.ManualField.NAME, "half"))
            viewModel.load()
            harness.navigator.navigate(Route.Home)
            assertEquals(AddStep.CHOOSE, viewModel.state.value.step)
            assertNull(viewModel.state.value.review)
            assertEquals("", viewModel.state.value.manual[io.github.johnnycube.pock8s.feature.clusters.add.ManualField.NAME])
            assertTrue(saved.keys().none { it.startsWith("add.") && saved.get<Any?>(it) != null })
        }
    }

    @Test
    fun `file and QR run the platform pickers and the camera is asked for only by the QR choice`() = addTest { harness, viewModel ->
        harness.file(Fixtures.tokenContext("lab"))
        harness.pickers.qr = PickResult.Picked(ClustersHarness.FILE_TEXT)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.FILE))
        assertEquals(1, harness.pickers.fileOpened)
        assertEquals(0, harness.pickers.qrOpened)
        assertEquals(AddStep.CHOOSE, viewModel.state.value.step)

        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.QR))
        assertEquals(1, harness.pickers.qrOpened)
        assertEquals(AddStep.REVIEW, viewModel.state.value.step)
        assertEquals(SourceKind.QR, viewModel.state.value.source)
    }

    /** The wiring of the one-at-a-time rule: a second tap while a picker or the scanner is open starts nothing. */
    @Test
    fun `a second tap while a pick or a scan runs opens nothing`() = addTest { harness, viewModel ->
        harness.file(Fixtures.tokenContext("lab"))
        val open = CompletableDeferred<Unit>()
        harness.pickers.hold = open
        harness.pickers.file = PickResult.Picked(ClustersHarness.FILE_TEXT)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.FILE))
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.FILE))
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.QR))
        assertEquals(1, harness.pickers.fileOpened)
        assertEquals(0, harness.pickers.qrOpened)

        open.complete(Unit)
        assertEquals(AddStep.REVIEW, viewModel.state.value.step)
        assertEquals(1, harness.reader.reads.size, "one pick, one reading")

        viewModel.onIntent(AddClusterIntent.Back)
        harness.pickers.hold = null
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.QR))
        assertEquals(1, harness.pickers.qrOpened, "once the pick is over, the next tap opens the scanner")
    }

    /** Worded as poctos's: a series is too large, anything else that is no kubeconfig says so without quoting it. */
    @Test
    fun `a QR code that holds no kubeconfig gets the scan's own reasons`() = addTest { harness, viewModel ->
        harness.pickers.qr = PickResult.Failed(PickFailure.SCAN_TOO_LARGE)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.QR))
        assertEquals(AddNotice.ScanTooLarge, viewModel.state.value.notice)

        harness.pickers.qr = PickResult.Failed(PickFailure.SCAN_NOT_KUBECONFIG)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.QR))
        assertEquals(AddNotice.ScanNotKubeconfig, viewModel.state.value.notice)

        // A text the reader refuses, or one with a control character: the same reason, not the file's.
        harness.reader.result = Outcome.Failure(KubeFailure.InvalidKubeconfig("wifi:"))
        harness.pickers.qr = PickResult.Picked(SecretValue("WIFI:S:home;T:WPA;P:hunter2;;"))
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.QR))
        assertEquals(AddNotice.ScanNotKubeconfig, viewModel.state.value.notice)
        viewModel.onIntent(AddClusterIntent.Picked(SourceKind.QR, PickResult.Picked(SecretValue("kind: Config\u0007"))))
        assertEquals(AddNotice.ScanNotKubeconfig, viewModel.state.value.notice)
        assertFalse("hunter2" in viewModel.state.value.toString())
    }

    /** After the second refusal Android no longer asks: the notice offers the settings, and a camera allowed there ends it. */
    @Test
    fun `a camera refused for good offers the settings`() = addTest { harness, viewModel ->
        harness.pickers.qr = PickResult.Failed(PickFailure.CAMERA_SETTINGS)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.QR))
        assertEquals(AddNotice.CameraSettings, viewModel.state.value.notice)

        viewModel.onIntent(AddClusterIntent.OpenCameraSettings)
        assertEquals(1, harness.pickers.settingsOpened)
        assertEquals(AddNotice.CameraSettings, viewModel.state.value.notice, "still refused after the settings")

        harness.pickers.cameraAllowedInSettings = true
        viewModel.onIntent(AddClusterIntent.OpenCameraSettings)
        assertNull(viewModel.state.value.notice)
    }

    /** A reading that ends after the vault locked leaves no review behind the lock screen. */
    @Test
    fun `a kubeconfig read across a lock leaves no review`() = addTest { harness, viewModel ->
        harness.file(Fixtures.tokenContext("lab"))
        // The yield lets the ViewModel hear the vault's lock before the reading ends, as it does on a device: then only
        // the check after the reading keeps the review away.
        harness.reader.whileReading = {
            harness.vault.lock()
            yield()
        }
        harness.pickers.qr = PickResult.Picked(ClustersHarness.FILE_TEXT)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.QR))
        assertEquals(1, harness.reader.reads.size)
        assertNull(viewModel.state.value.review)
        assertEquals(AddStep.CHOOSE, viewModel.state.value.step)
        assertEquals(AddNotice.ReviewLost, viewModel.state.value.notice)
        assertFalse(viewModel.state.value.busy)
    }

    /**
     * The second gate: what the pickers hand back while the vault is locked reaches no state, neither a kubeconfig nor
     * a failure (in poctos, with the outer gate taken out, a non-text result reached the locked screen).
     * Only the notice that a lock cut a read off passes, to be read after the unlock.
     */
    @Test
    fun `nothing the pickers hand back reaches a locked import but the lock's own notice`() = addTest { harness, viewModel ->
        harness.file(Fixtures.tokenContext("lab"))
        harness.vault.lock()
        listOf(
            PickResult.Failed(PickFailure.UNREADABLE),
            PickResult.Failed(PickFailure.TIMED_OUT),
            PickResult.Failed(PickFailure.BUSY),
            PickResult.Failed(PickFailure.CAMERA_DENIED),
            PickResult.Picked(ClustersHarness.FILE_TEXT),
        ).forEach { result ->
            harness.pickers.file = result
            viewModel.onIntent(AddClusterIntent.Choose(SourceKind.FILE))
            assertNull(viewModel.state.value.notice, "$result reached the locked import")
            assertNull(viewModel.state.value.review)
        }
        assertTrue(harness.reader.reads.isEmpty(), "a kubeconfig was read behind the lock")
        harness.pickers.file = PickResult.Failed(PickFailure.INTERRUPTED)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.FILE))
        assertEquals(AddNotice.FileInterrupted, viewModel.state.value.notice)
    }

    /** A provider that delivers slowly: the screen says that it reads, and no second source opens meanwhile. */
    @Test
    fun `a file being read shows as reading and holds the other sources`() = addTest { harness, viewModel ->
        harness.file(Fixtures.tokenContext("lab"))
        val delivered = CompletableDeferred<Unit>()
        harness.pickers.holdRead = delivered
        harness.pickers.file = PickResult.Picked(ClustersHarness.FILE_TEXT)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.FILE))
        assertTrue(viewModel.state.value.busy)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.QR))
        assertEquals(0, harness.pickers.qrOpened)

        delivered.complete(Unit)
        assertEquals(AddStep.REVIEW, viewModel.state.value.step)
        assertFalse(viewModel.state.value.busy)
    }

    /** The provider answered nothing in time, or the pick was cancelled: the reading ends with it. */
    @Test
    fun `a read that fails ends the reading`() = addTest { harness, viewModel ->
        val delivered = CompletableDeferred<Unit>()
        harness.pickers.holdRead = delivered
        harness.pickers.file = PickResult.Failed(PickFailure.UNREADABLE)
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.FILE))
        assertTrue(viewModel.state.value.busy)
        delivered.complete(Unit)
        assertFalse(viewModel.state.value.busy)
        assertEquals(AddNotice.Unreadable, viewModel.state.value.notice)
    }

    @Test
    fun `a pasted kubeconfig goes to the review`() = addTest { harness, viewModel ->
        harness.file(Fixtures.tokenContext("lab"))
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.PASTE))
        viewModel.onIntent(AddClusterIntent.Paste("apiVersion: v1\nkind: Config\n"))
        assertEquals(3, viewModel.state.value.paste.lines)
        viewModel.onIntent(AddClusterIntent.SubmitPaste)
        assertEquals(AddStep.REVIEW, viewModel.state.value.step)
        assertEquals("apiVersion: v1\nkind: Config\n", harness.reader.reads.single().content.reveal())
    }

    @Test
    fun `back from the review returns to the paste with the text and the choices kept`() = addTest { harness, viewModel ->
        harness.file(Fixtures.tokenContext("lab"))
        val text = "apiVersion: v1\nkind: Config\n"
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.PASTE))
        viewModel.onIntent(AddClusterIntent.Paste(text))
        viewModel.onIntent(AddClusterIntent.SubmitPaste)
        viewModel.onIntent(AddClusterIntent.Rename("lab", "my-lab"))
        assertTrue(viewModel.state.value.backStaysInFlow)

        viewModel.onIntent(AddClusterIntent.Back)

        assertEquals(AddStep.PASTE, viewModel.state.value.step)
        assertNull(viewModel.state.value.review)
        assertEquals(text, viewModel.state.value.paste.text.toSecret().reveal())
        assertEquals(listOf(SourceKind.PASTE), listOfNotNull(viewModel.state.value.source))
        viewModel.onIntent(AddClusterIntent.SubmitPaste)
        assertEquals("my-lab", viewModel.row("lab").choice.name)
    }

    @Test
    fun `a changed paste does not inherit the choices made for the previous one`() = addTest { harness, viewModel ->
        harness.file(Fixtures.tokenContext("lab"))
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.PASTE))
        viewModel.onIntent(AddClusterIntent.Paste("apiVersion: v1\n"))
        viewModel.onIntent(AddClusterIntent.SubmitPaste)
        val suggested = viewModel.row("lab").choice.environment
        val other = Environment.entries.first { it != suggested }
        viewModel.onIntent(AddClusterIntent.SetEnvironment("lab", other))
        viewModel.onIntent(AddClusterIntent.Back)
        viewModel.onIntent(AddClusterIntent.Paste("apiVersion: v1\nkind: Config\n"))
        viewModel.onIntent(AddClusterIntent.SubmitPaste)
        assertEquals(suggested, viewModel.row("lab").choice.environment)
    }

    @Test
    fun `back from a file review returns to the sources and back there leaves the flow`() = addTest(
        ClustersHarness(root = Route.ImportCluster),
    ) { harness, viewModel ->
        harness.file(Fixtures.tokenContext("lab"))
        assertFalse(viewModel.state.value.backStaysInFlow)
        viewModel.load()
        assertTrue(viewModel.state.value.backStaysInFlow)
        viewModel.onIntent(AddClusterIntent.Back)
        assertEquals(AddStep.CHOOSE, viewModel.state.value.step)
        assertFalse(viewModel.state.value.backStaysInFlow)
        viewModel.onIntent(AddClusterIntent.Back)
        assertEquals(Route.Home, harness.navigator.stack.value.top)
    }

    @Test
    fun `sharing a login with a new server is off until the user consents`() = addTest { harness, viewModel ->
        harness.file(Fixtures.oidcContext("a", "https://a.example.com"), Fixtures.oidcContext("b", "https://b.example.com"))
        viewModel.load()
        val b = viewModel.row("b")
        assertEquals(listOf("a"), b.identityReuse?.sharedWithContexts)
        assertFalse(b.choice.share)
        viewModel.onIntent(AddClusterIntent.Share("b", true))
        viewModel.onIntent(AddClusterIntent.Import)
        val stored = harness.clusters.clusters.value.values.associateBy { it.name }
        assertEquals(stored.getValue("a").auth, stored.getValue("b").auth)
        assertIs<AuthRef.Oidc>(stored.getValue("a").auth)
        assertIs<TlsMode.Verified>(stored.getValue("b").endpoint.tls)
    }

    @Test
    fun `a login is shared only with contexts that are added`() = addTest { harness, viewModel ->
        harness.file(
            Fixtures.oidcContext("dev", "https://dev.example.com"),
            Fixtures.oidcContext("test", "https://test.example.com"),
            Fixtures.oidcContext("prod", "https://prod.example.com"),
        )
        viewModel.load()
        assertEquals(listOf("dev", "test"), viewModel.row("prod").identityReuse?.sharedWithContexts)
        viewModel.onIntent(AddClusterIntent.Select("dev", false))
        assertEquals(listOf("test"), viewModel.row("prod").identityReuse?.sharedWithContexts)
        assertNull(viewModel.row("test").identityReuse, "the first that is added has the login for itself")
        viewModel.onIntent(AddClusterIntent.Select("test", false))
        assertNull(viewModel.row("prod").identityReuse)
        viewModel.onIntent(AddClusterIntent.Select("dev", true))
        assertEquals(listOf("dev"), viewModel.row("prod").identityReuse?.sharedWithContexts)
    }

    /** Regression: its start was kept, and one backspace later it was read as the whole kubeconfig. */
    @Test
    fun `nothing of an oversized paste is kept`() = addTest { harness, viewModel ->
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.PASTE))
        viewModel.onIntent(AddClusterIntent.Paste("apiVersion: v1\n" + "y".repeat(KubeconfigLimits.MAX_CHARS), edit = 1))
        assertEquals(PasteState(tooLarge = true), viewModel.state.value.paste)
        assertEquals(1, viewModel.state.value.typed)
        viewModel.onIntent(AddClusterIntent.SubmitPaste)
        assertTrue(harness.reader.reads.isEmpty())
        assertTrue(viewModel.state.value.paste.tooLarge, "until another text comes")

        harness.file(*ClustersHarness.fiveContexts.toTypedArray())
        viewModel.onIntent(AddClusterIntent.Paste("y".repeat(KubeconfigLimits.MAX_CHARS), edit = 2))
        assertFalse(viewModel.state.value.paste.tooLarge)
        viewModel.onIntent(AddClusterIntent.SubmitPaste)
        assertEquals(AddStep.REVIEW, viewModel.state.value.step)
    }

    @Test
    fun `the demo is offered while it is not there and added and opened on the tap alone`() = addTest { harness, viewModel ->
        assertTrue(viewModel.state.value.demoOffered)
        assertTrue(harness.clusters.clusters.value.isEmpty(), "the screen that opens adds nothing")

        viewModel.onIntent(AddClusterIntent.TryDemo)
        assertEquals(setOf(ClusterId.DEMO), harness.clusters.clusters.value.keys)
        assertEquals(ClusterId.DEMO, harness.navigation.selection.value.active)
        assertEquals(GroupKind.DEPLOYMENT, harness.navigation.state(ClusterId.DEMO).value.kind)
        assertFalse(viewModel.state.value.demoOffered, "there is one demo cluster")
    }

    @Test
    fun `beside real clusters the demo is offered too and not while the clusters cannot be read`() {
        addTest(ClustersHarness().apply { seed(Fixtures.cluster()) }) { _, viewModel -> assertTrue(viewModel.state.value.demoOffered) }
        addTest(ClustersHarness().apply { seed(ClustersHarness.DEMO) }) { _, viewModel -> assertFalse(viewModel.state.value.demoOffered) }
        addTest(ClustersHarness().apply { clustersUnreadable = true }) { _, viewModel -> assertFalse(viewModel.state.value.demoOffered) }
    }

    @Test
    fun `a second tap while the demo is stored starts nothing`() = addTest { harness, viewModel ->
        var saves = 0
        val stored = CompletableDeferred<Unit>()
        harness.beforeSave = {
            saves++
            stored.await()
        }
        repeat(2) { viewModel.onIntent(AddClusterIntent.TryDemo) }
        stored.complete(Unit)
        assertEquals(1, saves)
    }

    @Test
    fun `a demo that could not be stored is said and can be tried again`() = addTest { harness, viewModel ->
        harness.beforeSave = { error("disk full") }
        viewModel.onIntent(AddClusterIntent.TryDemo)
        assertTrue(viewModel.state.value.demoFailed && viewModel.state.value.demoOffered)
        assertNull(harness.navigation.selection.value.active)

        harness.beforeSave = {}
        viewModel.onIntent(AddClusterIntent.TryDemo)
        assertFalse(viewModel.state.value.demoFailed)
        assertEquals(ClusterId.DEMO, harness.navigation.selection.value.active)
    }
}
