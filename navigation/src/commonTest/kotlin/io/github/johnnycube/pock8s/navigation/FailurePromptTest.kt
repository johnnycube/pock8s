package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The owner's report after v0.1.0: "login expired" must lead to the login by itself, once, and never bounce back. */
class FailurePromptTest {
    private val lab = ClusterId("lab")
    private val list = Route.ResourceList(lab, GroupKind.POD, NamespaceScope.All)
    private val loginRequired = KubeFailure.LoginRequired(IdentityId("i1"))
    private val origin = ServerOrigin(ServerScheme.HTTPS, "lab.example.com", 6443)

    private class StackNavigator(root: Route) : Navigator {
        val mutableStack = MutableStateFlow(DrillStack(root))
        override val stack: StateFlow<DrillStack> = mutableStack
        val drilled = mutableListOf<Route>()

        override fun navigate(route: Route) {
            mutableStack.value = DrillStack(route)
        }

        override fun drill(route: Route) {
            drilled += route
            mutableStack.value = mutableStack.value.push(route)
        }

        override fun back(): Boolean = mutableStack.value.canPop.also { mutableStack.value = mutableStack.value.pop() }

        override fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?) {
            mutableStack.value = mutableStack.value.withLabelFilter(list, selector)
        }

        override fun reset(root: Route) = navigate(root)
    }

    @Test
    fun failuresOnlyTheUserCanResolveOpenTheirScreen() {
        assertEquals(Route.ClusterLogin(lab), Route.resolving(lab, loginRequired))
        assertEquals(Route.ClusterLogin(lab), Route.resolving(lab, KubeFailure.ConsentRequired(IdentityId("i1"), origin, 0)))
        assertEquals(Route.ServerTrust(lab), Route.resolving(lab, KubeFailure.TlsUntrusted()))
        val pin = CaFingerprint("aa".repeat(32))
        assertEquals(Route.ServerTrust(lab), Route.resolving(lab, KubeFailure.CaChanged(pin, CaFingerprint("bb".repeat(32)))))
        assertNull(Route.resolving(lab, KubeFailure.Timeout))
        assertNull(Route.resolving(lab, KubeFailure.VaultLocked))
    }

    @Test
    fun theLoginOpensOnceAndBackingOutDoesNotBounce() {
        val navigator = StackNavigator(list)
        val prompt = FailurePrompt(navigator)

        prompt.failed(lab, loginRequired)
        assertEquals(Route.ClusterLogin(lab), navigator.stack.value.top)
        navigator.back()
        prompt.failed(lab, loginRequired)
        prompt.failed(lab, KubeFailure.Timeout)
        prompt.failed(lab, loginRequired)

        assertEquals(listOf<Route>(Route.ClusterLogin(lab)), navigator.drilled)
        assertEquals(list, navigator.stack.value.top)
    }

    @Test
    fun dataInBetweenMakesTheNextFailureANewOccurrence() {
        val navigator = StackNavigator(list)
        val prompt = FailurePrompt(navigator)
        prompt.failed(lab, loginRequired)
        navigator.back()
        prompt.recovered()
        prompt.failed(lab, loginRequired)
        navigator.back()
        prompt.failed(lab, KubeFailure.TlsUntrusted())
        assertEquals(listOf<Route>(Route.ClusterLogin(lab), Route.ClusterLogin(lab), Route.ServerTrust(lab)), navigator.drilled)
    }

    @Test
    fun onlyACurrentScreenOfThatClusterOpensIt() {
        val home = StackNavigator(Route.Home)
        FailurePrompt(home).failed(lab, loginRequired)
        val other = StackNavigator(Route.ResourceList(ClusterId("other"), GroupKind.POD, NamespaceScope.All))
        FailurePrompt(other).failed(lab, loginRequired)
        val settings = StackNavigator(list).apply { drill(Route.ClusterSettings(lab)) }
        FailurePrompt(settings).failed(lab, loginRequired)

        assertEquals(emptyList<Route>(), home.drilled)
        assertEquals(emptyList<Route>(), other.drilled)
        assertEquals(listOf<Route>(Route.ClusterSettings(lab)), settings.drilled)
    }

    /** The phone's prompt comes only on a tap; the missing credential has a screen like the login. */
    @Test
    fun theMissingCredentialOpensItsScreenAndThePromptNever() {
        val navigator = StackNavigator(list)
        val prompt = FailurePrompt(navigator)
        assertEquals(Route.ConfirmIdentity(lab), Route.resolving(lab, KubeFailure.ClientKeyNeedsAuthentication))
        prompt.failed(lab, KubeFailure.ClientKeyNeedsAuthentication)
        assertEquals(emptyList<Route>(), navigator.drilled)
        prompt.failed(lab, KubeFailure.CredentialMissing)
        assertEquals(listOf<Route>(Route.ClusterCredential(lab)), navigator.drilled)
    }
}
