package io.github.johnnycube.pock8s.feature.shell

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Another app's request to open a cluster, in the shell (spec, "Open from another app"): it opens only after the unlock,
 * asks first when the user is in pock8s or work would close, chooses among several, says when none matches, and keeps
 * nothing of it beyond the process.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShellOpenClusterTest {
    private val prodAdmin = Fixtures.cluster(
        id = "prod-admin",
        name = "prod-eu-1 admin",
        code = "PRA",
        endpoint = Fixtures.endpoint("https://PROD-EU-1.example.com.:6443/"),
    )
    private val proxied =
        Fixtures.cluster(id = "proxied", name = "proxied", code = "PRX", endpoint = Fixtures.endpoint("https://rancher.example/k8s/c-1"))
    private val harness = ShellHarness(listOf(ShellHarness.PROD, ShellHarness.STAGING, ShellHarness.LAB, prodAdmin, proxied))
    private val prod = ShellHarness.PROD.id

    /** The shell on the screen, as its lifecycle says once the activity started, unless [onScreen] is false. */
    private fun shellTest(
        savedState: SavedStateHandle = SavedStateHandle(),
        onScreen: Boolean = true,
        block: suspend TestScope.(ShellViewModel) -> Unit,
    ) = runTest(UnconfinedTestDispatcher()) {
        val viewModel = harness.viewModel(backgroundScope, savedState)
        backgroundScope.launch { viewModel.state.collect {} }
        if (onScreen) viewModel.onIntent(ShellIntent.ShellOnScreen(true))
        block(viewModel)
    }

    private fun offer(vararg servers: String?, inFront: Boolean = false) =
        harness.clusterOpens.offer(OpenClusterRequest.of(servers.toList()), inFront)

    private fun ShellViewModel.prompt(): OpenClusterPrompt? = state.value.openCluster

    private fun ShellViewModel.top(): Route = state.value.stack.top

    @Test
    fun `a request that brought a locked pock8s to the front opens after the unlock and says so`() = shellTest { viewModel ->
        offer("https://staging.example.com:6443")
        assertEquals(Route.Home, viewModel.top(), "nothing while locked")
        harness.clusterOpens.unlocked()
        assertNull(viewModel.prompt())
        assertEquals(ShellHarness.STAGING.id, (viewModel.top() as Route.ResourceList).cluster)
        assertEquals("STG", viewModel.state.value.bar.cluster?.code)
        val opened = assertNotNull(viewModel.state.value.openedByRequest, "the notice says another app asked")
        assertEquals(ShellHarness.STAGING.id, opened.id)
        viewModel.onIntent(ShellIntent.DismissNotice)
        assertNull(viewModel.state.value.openedByRequest)
    }

    @Test
    fun `the notice goes with a lock and with the next request`() = shellTest { viewModel ->
        offer("https://staging.example.com:6443")
        harness.clusterOpens.unlocked()
        assertNotNull(viewModel.state.value.openedByRequest)
        harness.clusterOpens.lockBegan(harness.time.markNow())
        assertNull(viewModel.state.value.openedByRequest, "a lock ends it")

        offer("https://staging.example.com:6443")
        harness.clusterOpens.unlocked()
        assertNotNull(viewModel.state.value.openedByRequest)
        offer("https://unknown.example", inFront = true)
        assertIs<OpenClusterPrompt.NotFound>(viewModel.prompt())
        assertNull(viewModel.state.value.openedByRequest, "the next request ends it")
    }

    @Test
    fun `a request while pock8s is unlocked in the background asks first`() = shellTest { viewModel ->
        harness.clusterOpens.unlocked()
        offer("https://staging.example.com:6443", inFront = false)
        assertIs<OpenClusterPrompt.Question>(viewModel.prompt(), "no unlock was given for it")
        assertEquals(Route.Home, viewModel.top())
        assertNull(viewModel.state.value.openedByRequest)
    }

    @Test
    fun `nothing is taken while the shell is off the screen`() = shellTest(onScreen = false) { viewModel ->
        offer("https://staging.example.com:6443")
        harness.clusterOpens.unlocked()
        assertEquals(Route.Home, viewModel.top(), "the activity is stopped: nothing opens behind it")
        assertNull(viewModel.prompt())
        viewModel.onIntent(ShellIntent.ShellOnScreen(true))
        assertEquals(ShellHarness.STAGING.id, (viewModel.top() as Route.ResourceList).cluster)

        viewModel.onIntent(ShellIntent.ShellOnScreen(false))
        offer("https://prod-eu-1.example.com:6443", inFront = true)
        assertNull(viewModel.prompt(), "not shown while the shell is away")
        viewModel.onIntent(ShellIntent.ShellOnScreen(true))
        assertIs<OpenClusterPrompt.Chooser>(viewModel.prompt())
    }

    @Test
    fun `the add flow under the QR scanner is not closed unasked`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.Navigate(Route.ImportCluster))
        // The scanner is an activity of its own on top: the shell's lifecycle stopped.
        viewModel.onIntent(ShellIntent.ShellOnScreen(false))
        offer("https://staging.example.com:6443")
        harness.clusterOpens.unlocked()
        assertNull(viewModel.prompt())
        assertEquals(Route.ImportCluster, viewModel.top())
        // Back from the scanner to the add flow.
        viewModel.onIntent(ShellIntent.ShellOnScreen(true))
        val question = assertIs<OpenClusterPrompt.Question>(viewModel.prompt())
        assertTrue(question.closesWork)
        assertEquals(Route.ImportCluster, viewModel.top())
    }

    @Test
    fun `a request while the user is in pock8s asks first and names the cluster`() = shellTest { viewModel ->
        harness.clusterOpens.unlocked()
        offer("https://staging.example.com:6443", inFront = true)
        val question = assertIs<OpenClusterPrompt.Question>(viewModel.prompt())
        assertEquals("staging", question.cluster.badge.name)
        assertEquals("https://staging.example.com:6443", question.cluster.server)
        assertEquals(CredentialKind.TOKEN, question.cluster.credential)
        assertFalse(question.closesWork)
        assertEquals(Route.Home, viewModel.top(), "nothing moved before the answer")

        viewModel.onIntent(ShellIntent.OpenRequestedCluster(ShellHarness.STAGING.id))
        assertNull(viewModel.prompt())
        assertEquals(ShellHarness.STAGING.id, (viewModel.top() as Route.ResourceList).cluster)
    }

    @Test
    fun `an open palette or picker closes with the opening`() = shellTest { viewModel ->
        harness.clusterOpens.unlocked()
        for (open in listOf<ShellIntent>(ShellIntent.OpenPalette(), ShellIntent.OpenPicker(ContextSlot.NAMESPACE))) {
            viewModel.onIntent(open)
            offer("https://staging.example.com:6443", inFront = true)
            assertIs<OpenClusterPrompt.Question>(viewModel.prompt())
            viewModel.onIntent(ShellIntent.OpenRequestedCluster(ShellHarness.STAGING.id))
            assertNull(viewModel.state.value.palette, "$open")
            assertNull(viewModel.state.value.picker, "$open")
            assertFalse(viewModel.state.value.hasOverlay)
        }
    }

    @Test
    fun `stay here opens nothing`() = shellTest { viewModel ->
        harness.clusterOpens.unlocked()
        offer("https://staging.example.com:6443", inFront = true)
        viewModel.onIntent(ShellIntent.DismissOpenCluster)
        assertNull(viewModel.prompt())
        assertEquals(Route.Home, viewModel.top())
        assertEquals("LAB", viewModel.state.value.bar.cluster?.code)
    }

    @Test
    fun `back closes the question before anything else`() = shellTest { viewModel ->
        harness.clusterOpens.unlocked()
        offer("https://staging.example.com:6443", inFront = true)
        assertTrue(viewModel.state.value.consumesBack)
        assertTrue(viewModel.back())
        assertNull(viewModel.prompt())
        assertEquals(Route.Home, viewModel.top())
    }

    @Test
    fun `a screen that holds input is not closed without a yes also after an unlock`() = shellTest { viewModel ->
        val pod = ObjectRef(GroupKind.POD, "default", "api-1")
        val screens = listOf<Route>(
            Route.Edit(lab, pod),
            Route.Apply(lab, "default"),
            Route.Terminal(lab, pod, "api"),
            Route.PortForward(lab, pod),
            Route.ClusterSettings(lab),
            Route.ClusterLogin(lab),
            Route.ServerTrust(lab),
            Route.ImportCluster,
        )
        for (work in screens) {
            viewModel.onIntent(ShellIntent.Navigate(work))
            offer("https://staging.example.com:6443")
            harness.clusterOpens.unlocked()
            val question = assertIs<OpenClusterPrompt.Question>(viewModel.prompt(), "$work")
            assertTrue(question.closesWork)
            assertEquals(work, viewModel.top())
            viewModel.onIntent(ShellIntent.DismissOpenCluster)
            assertEquals(work, viewModel.top(), "the work stays")
            harness.clusterOpens.lockBegan(harness.time.markNow())
        }
    }

    @Test
    fun `two registrations of one server give the chooser and never a silent pick`() = shellTest { viewModel ->
        offer("https://prod-eu-1.example.com:6443")
        harness.clusterOpens.unlocked()
        val chooser = assertIs<OpenClusterPrompt.Chooser>(viewModel.prompt())
        assertEquals(listOf("https://prod-eu-1.example.com:6443"), chooser.servers)
        assertEquals(setOf(prod, prodAdmin.id), chooser.clusters.map { it.badge.id }.toSet())
        assertEquals(setOf("https://prod-eu-1.example.com:6443"), chooser.clusters.map { it.server }.toSet(), "as the request writes it")
        assertEquals(Route.Home, viewModel.top())

        viewModel.onIntent(ShellIntent.OpenRequestedCluster(ShellHarness.LAB.id))
        assertIs<OpenClusterPrompt.Chooser>(viewModel.prompt(), "a cluster the chooser does not offer is not opened")
        assertEquals(Route.Home, viewModel.top())

        viewModel.onIntent(ShellIntent.OpenRequestedCluster(prodAdmin.id))
        assertNull(viewModel.prompt())
        assertEquals(prodAdmin.id, (viewModel.top() as Route.ResourceList).cluster)
    }

    @Test
    fun `a cluster with a base path is chosen and not opened`() = shellTest { viewModel ->
        offer("https://rancher.example")
        harness.clusterOpens.unlocked()
        val chooser = assertIs<OpenClusterPrompt.Chooser>(viewModel.prompt())
        // One form for both: 443 left out, as the sender writes it; the card keeps its base path.
        assertEquals(listOf("https://rancher.example"), chooser.servers)
        assertEquals(listOf("https://rancher.example/k8s/c-1"), chooser.clusters.map { it.server })
    }

    @Test
    fun `no match says so with the address and does nothing else`() = shellTest { viewModel ->
        offer("https://K8S.unknown.example.:6443/")
        harness.clusterOpens.unlocked()
        val notFound = assertIs<OpenClusterPrompt.NotFound>(viewModel.prompt())
        assertEquals(listOf("https://k8s.unknown.example:6443"), notFound.servers)
        assertEquals(Route.Home, viewModel.top())
        assertEquals(5, harness.repository.clusters.value.size, "no cluster added")
        viewModel.onIntent(ShellIntent.OpenRequestedCluster(prod))
        assertEquals(Route.Home, viewModel.top(), "the notice opens nothing")
        viewModel.onIntent(ShellIntent.DismissOpenCluster)
        assertNull(viewModel.prompt())
    }

    @Test
    fun `hostile entries are only opening the app`() = shellTest { viewModel ->
        offer(
            null,
            "http://staging.example.com:6443",
            "https://user@staging.example.com:6443",
            "https://staging.example.com:6443/api",
            "https://staging.example.com:6443?x",
            "https://staging.example.com:6443#x",
            "https://[fe80::1%25eth0]:6443",
            "https://staging.example.com:65536",
        )
        harness.clusterOpens.unlocked()
        assertNull(viewModel.prompt())
        assertEquals(Route.Home, viewModel.top())
    }

    @Test
    fun `the newest request wins`() = shellTest { viewModel ->
        offer("https://prod-eu-1.example.com:6443")
        offer("https://staging.example.com:6443")
        harness.clusterOpens.unlocked()
        assertEquals(ShellHarness.STAGING.id, (viewModel.top() as Route.ResourceList).cluster)

        offer("https://unknown.example", inFront = true)
        assertIs<OpenClusterPrompt.NotFound>(viewModel.prompt())
        offer("https://staging.example.com:6443", inFront = true)
        assertIs<OpenClusterPrompt.Question>(viewModel.prompt(), "a newer request replaces what was shown")
    }

    @Test
    fun `a request older than a minute at the unlock is gone`() = shellTest { viewModel ->
        offer("https://staging.example.com:6443")
        harness.time += 60.seconds
        harness.clusterOpens.unlocked()
        assertNull(viewModel.prompt())
        assertEquals(Route.Home, viewModel.top())
    }

    @Test
    fun `a lock drops the question and the unlock does not bring it back`() = shellTest { viewModel ->
        harness.clusterOpens.unlocked()
        offer("https://staging.example.com:6443", inFront = true)
        assertIs<OpenClusterPrompt.Question>(viewModel.prompt())
        harness.clusterOpens.lockBegan(harness.time.markNow())
        assertNull(viewModel.prompt())
        harness.clusterOpens.unlocked()
        assertNull(viewModel.prompt())
        assertEquals(Route.Home, viewModel.top())
    }

    @Test
    fun `a lock during the lock drops the request`() = shellTest { viewModel ->
        offer("https://staging.example.com:6443")
        harness.time += 1.seconds
        harness.clusterOpens.lockBegan(harness.time.markNow())
        harness.clusterOpens.unlocked()
        assertEquals(Route.Home, viewModel.top())
    }

    @Test
    fun `nothing of a request is in the saved state so process death ends it`() {
        val savedState = SavedStateHandle()
        shellTest(savedState) { viewModel ->
            harness.clusterOpens.unlocked()
            offer("https://secret-name.example:6443", inFront = true)
            assertIs<OpenClusterPrompt.NotFound>(viewModel.prompt())
            for (key in savedState.keys()) {
                assertFalse("secret-name" in savedState.get<Any>(key).toString(), key)
            }
        }
        // A new process: a new holder, and a ViewModel on the saved state of the old one.
        val restored = ShellHarness()
        runTest(UnconfinedTestDispatcher()) {
            val viewModel = restored.viewModel(backgroundScope, savedState)
            backgroundScope.launch { viewModel.state.collect {} }
            restored.clusterOpens.unlocked()
            assertNull(viewModel.state.value.openCluster)
        }
    }

    private val lab: ClusterId get() = ShellHarness.LAB.id
}
