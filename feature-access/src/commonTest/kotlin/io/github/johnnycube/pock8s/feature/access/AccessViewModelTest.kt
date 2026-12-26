package io.github.johnnycube.pock8s.feature.access

import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.rbac.AccessRow
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AccessViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.access(harness: AccessHarness, namespace: String = AccessHarness.NAMESPACE): AccessViewModel {
        val viewModel = harness.viewModel(dispatcher, namespace)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    private fun TestScope.ready(role: AccessRole): AccessScreenState = access(AccessHarness(role)).state.value

    private fun AccessScreenState.line(resource: String): AccessRow? = rows.firstOrNull { it.resource == resource }

    /** The three roles render what `kubectl auth can-i --list` prints for them. */
    @Test
    fun clusterAdminMayDoEverything() = runTest(dispatcher) {
        val state = ready(AccessRoles.clusterAdmin)
        assertEquals(AccessPhase.Ready, state.phase)
        assertEquals("system:admin", state.subject?.username)
        assertEquals(AccessRow("*.*", listOf("*")), state.rows.first())
        assertEquals(AccessRow("", listOf("*"), nonResourceUrl = "*"), state.rows[1])
        assertFalse(state.incomplete)
        // For an admin to paste: it lists what this subject may do, not what the admin may.
        assertEquals("kubectl auth can-i --list -n shop --as=system:admin --as-group=system:masters", state.command)
    }

    @Test
    fun theNamespaceViewerReadsButHasNoSecretsAndNoWrites() = runTest(dispatcher) {
        val state = ready(AccessRoles.namespaceViewer)
        assertEquals("system:serviceaccount:shop:viewer", state.subject?.username)
        assertEquals(listOf("get", "list", "watch"), state.line("pods/log")?.verbs)
        assertEquals(listOf("get", "list", "watch"), state.line("deployments.apps")?.verbs)
        assertNull(state.line("secrets"))
        val writes = setOf("patch", "delete", "update", "*")
        assertTrue(state.rows.filterNot { it.isNonResource }.none { row -> row.verbs.any { it in writes } })
    }

    @Test
    fun theNarrowRoleShowsItsPartialVerbsAndItsNamedObject() = runTest(dispatcher) {
        val state = ready(AccessRoles.narrow)
        assertEquals(listOf("get", "patch"), state.line("deployments.apps/scale")?.verbs)
        assertEquals(listOf("get", "list", "watch"), state.line("pods")?.verbs)
        assertNull(state.line("pods/log"), "this role reads pods but not their logs")
        assertEquals(AccessRow("configmaps", listOf("get"), resourceName = "app-config"), state.line("configmaps"))
    }

    @Test
    fun anIncompleteReviewSaysSoWithTheServersReason() = runTest(dispatcher) {
        val harness = AccessHarness()
        val rules = AccessRoles.narrow.rules.copy(incomplete = true, evaluationError = AccessHarness.WEBHOOK_REASON)
        harness.session.access.rules["shop"] = rules
        val state = access(harness).state.value
        assertTrue(state.incomplete)
        assertEquals(AccessHarness.WEBHOOK_REASON, state.evaluationError)
        assertNull(state.subject, "this server does not say who the credential is")
    }

    @Test
    fun theFirstReviewIsLoadingWithoutRules() = runTest(dispatcher) {
        val harness = AccessHarness(AccessRoles.namespaceViewer)
        harness.session.access.gate = CompletableDeferred()
        val viewModel = access(harness)
        assertEquals(AccessContent.Loading, viewModel.state.value.content)
        harness.session.access.gate?.complete(Unit)
        assertEquals(AccessContent.Rules, viewModel.state.value.content)
    }

    @Test
    fun refreshAsksTheServerAgainAndKeepsTheRulesMeanwhile() = runTest(dispatcher) {
        val harness = AccessHarness(AccessRoles.namespaceViewer)
        val viewModel = access(harness)
        val before = viewModel.state.value.rows
        val gate = CompletableDeferred<Unit>().also { harness.session.access.gate = it }
        harness.session.actAs(AccessRoles.narrow, "shop")

        viewModel.onIntent(AccessIntent.Refresh)

        assertEquals(AccessPhase.Loading, viewModel.state.value.phase)
        assertEquals(AccessContent.Rules, viewModel.state.value.content)
        assertEquals(before, viewModel.state.value.rows)
        gate.complete(Unit)
        assertEquals(AccessPhase.Ready, viewModel.state.value.phase)
        assertEquals("system:serviceaccount:shop:scaler", viewModel.state.value.subject?.username)
        assertEquals(2, harness.session.access.rulesCalls)
    }

    /** Spec, runtime 403: a denial anywhere in the app forgets the cached review, and this screen reads the new one. */
    @Test
    fun aDenialElsewhereReloadsTheList() = runTest(dispatcher) {
        val harness = AccessHarness(AccessRoles.namespaceViewer)
        val viewModel = access(harness)
        harness.session.actAs(AccessRoles.narrow, "shop")
        harness.session.accessCache.invalidate("shop")
        assertNull(viewModel.state.value.rows.firstOrNull { it.resource == "pods/log" })
    }

    @Test
    fun aFailedReviewOffersARetryThatAsksAgain() = runTest(dispatcher) {
        val harness = AccessHarness(AccessRoles.namespaceViewer)
        harness.session.access.failure = KubeFailureException(KubeFailure.Server(500, "etcdserver: request timed out"))
        val viewModel = access(harness)
        assertEquals(AccessPhase.Failed(KubeFailure.Server(500, "etcdserver: request timed out")), viewModel.state.value.phase)
        assertTrue(viewModel.state.value.rows.isEmpty())

        harness.session.access.failure = null
        viewModel.onIntent(AccessIntent.Retry)

        assertEquals(AccessPhase.Ready, viewModel.state.value.phase)
        assertTrue(viewModel.state.value.rows.isNotEmpty())
    }

    @Test
    fun aClusterThatNeedsALoginOpensItOnceAndOffersItAfterwards() = runTest(dispatcher) {
        val harness = AccessHarness()
        harness.navigator.navigate(Route.Access(harness.cluster, "shop"))
        harness.sessions.failures[harness.cluster] = KubeFailure.LoginRequired(IdentityId("ada"))
        val viewModel = access(harness)
        assertIs<AccessPhase.Failed>(viewModel.state.value.phase)
        assertEquals(1, harness.navigator.drilled.size)

        harness.navigator.back()
        viewModel.onIntent(AccessIntent.Resolve)
        assertEquals(2, harness.navigator.drilled.size)
        assertEquals(harness.navigator.drilled.first(), harness.navigator.drilled.last())
    }

    @Test
    fun localNetworkAccessIsAskedForInPlace() = runTest(dispatcher) {
        val harness = AccessHarness()
        val origin = ServerOrigin(ServerScheme.HTTPS, "172.30.0.11", 6443)
        harness.localNetwork.permission = LocalNetworkPermission.DENIED
        harness.sessions.failures[harness.cluster] = KubeFailure.LocalNetworkDenied(origin, LocalNetworkPermission.DENIED)
        val viewModel = access(harness)
        assertTrue(harness.navigator.drilled.isEmpty())

        viewModel.onIntent(AccessIntent.Resolve)

        assertEquals(1, harness.localNetwork.requests)
    }

    /** The session is live: only the refresh of its login was refused, by a token endpoint on the LAN of a public issuer. */
    @Test
    fun aLiveSessionWhoseLoginWasRefusedLoadsAgainOnceAccessIsGranted() = runTest(dispatcher) {
        val harness = AccessHarness(AccessRoles.namespaceViewer)
        val tokenEndpoint = ServerOrigin(ServerScheme.HTTPS, "192.168.10.20", 8443)
        val refused = KubeFailure.LocalNetworkDenied(tokenEndpoint, LocalNetworkPermission.DENIED)
        harness.localNetwork.permission = LocalNetworkPermission.DENIED
        harness.session.access.failure = KubeFailureException(refused)
        val viewModel = access(harness)
        assertEquals(AccessPhase.Failed(refused), viewModel.state.value.phase)

        harness.sessions.scriptNew = { it.actAs(AccessRoles.namespaceViewer, AccessHarness.NAMESPACE) }
        viewModel.onIntent(AccessIntent.Resolve)

        assertEquals(AccessPhase.Ready, viewModel.state.value.phase)
    }

    @Test
    fun aNamespaceThatIsNoValidNameHasNoCommandToCopy() = runTest(dispatcher) {
        val harness = AccessHarness()
        harness.session.actAs(AccessRoles.namespaceViewer, "shop; rm -rf ~")
        val state = access(harness, namespace = "shop; rm -rf ~").state.value
        assertEquals(AccessPhase.Ready, state.phase)
        assertNull(state.command)
    }

    /**
     * The command asks for the subject (`--as`, and `--as-group` where the server would not add the group itself). When
     * the server does not say who the credential is, or a word of the answer is not plain, there is no command.
     */
    @Test
    fun theCommandToCopyAsksForTheSubjectAndIsMissingWithoutOne() = runTest(dispatcher) {
        fun commandFor(subject: AccessSubject?): String? {
            val harness = AccessHarness(AccessRoles.namespaceViewer)
            harness.session.access.subject = subject
            val state = access(harness).state.value
            assertEquals(AccessPhase.Ready, state.phase)
            return state.command
        }
        val list = "kubectl auth can-i --list -n shop"
        assertEquals("$list --as=system:serviceaccount:shop:viewer", commandFor(AccessRoles.namespaceViewer.subject))
        assertEquals("$list --as=ada@example.com --as-group=platform", commandFor(Fixtures.ada))
        assertNull(commandFor(null))
        assertNull(commandFor(AccessSubject("ada; id", listOf("system:authenticated"))))
        assertNull(commandFor(AccessSubject("-rf", listOf("system:authenticated"))))
        assertNull(commandFor(Fixtures.ada.copy(groups = listOf("plat form", "system:authenticated"))))
        assertNull(commandFor(AccessSubject("https://issuer.example#sub", listOf("system:authenticated"))))
    }

    /** Restored after the process died: the route is there before the cluster list has loaded. */
    @Test
    fun theClusterIsNamedByItsCodeOnceTheListIsThereAndNeverByItsId() = runTest(dispatcher) {
        val harness = AccessHarness(AccessRoles.namespaceViewer)
        val saved = harness.clusters.clusters.value
        harness.clusters.clusters.value = emptyMap()
        val viewModel = harness.viewModel(dispatcher, label = null)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        assertEquals(AccessPhase.Ready, viewModel.state.value.phase)
        assertNull(viewModel.state.value.cluster)
        harness.clusters.clusters.value = saved
        assertEquals("LAB", viewModel.state.value.cluster)
    }
}
