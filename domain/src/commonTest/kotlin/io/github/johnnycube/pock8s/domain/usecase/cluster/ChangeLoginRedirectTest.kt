package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChangeLoginRedirectTest {
    private val identity = OidcIdentity(IdentityId("i1"), "https://login.example.com", "kubernetes", listOf("openid"))
    private val lab = Fixtures.cluster(auth = AuthRef.Oidc(identity.id))
    private val twin = Fixtures.cluster(id = "twin", name = "twin", code = "TWN", auth = AuthRef.Oidc(identity.id))
    private val token = Fixtures.cluster(id = "token", name = "token", code = "TOK")
    private val clusters = FakeClusterRepository(listOf(lab, twin, token))
    private val log = FakeSecurityLog()
    private val time = TestTime()
    private val change = ChangeLoginRedirect(clusters, log, time)

    @Test
    fun theLoopbackRedirectIsTheDefault() {
        assertEquals(RedirectStyle.LOOPBACK, lab.loginRedirect)
    }

    @Test
    fun theAppLinkIsChosenPerClusterAndChangesNothingElse() = runTest {
        assertEquals(Outcome.Success(Unit), change(lab.id, RedirectStyle.APP_LINK))
        assertEquals(lab.copy(loginRedirect = RedirectStyle.APP_LINK), clusters.find(lab.id))
        assertEquals(twin, clusters.find(twin.id), "another cluster of the same identity keeps its own setting")

        change(lab.id, RedirectStyle.LOOPBACK)
        assertEquals(lab, clusters.find(lab.id))
    }

    /** Where the login comes back is a security setting: the log says when it changed, without the address. */
    @Test
    fun aChangeIsLoggedBeforeItIsSavedAndNoChangeIsNot() = runTest {
        change(lab.id, RedirectStyle.APP_LINK)
        change(lab.id, RedirectStyle.APP_LINK)
        change(lab.id, RedirectStyle.LOOPBACK)
        assertEquals(
            listOf(
                SecurityEvent(time.now(), SecurityEventKind.LOGIN_REDIRECT_CHANGED, lab.id, "LOOPBACK -> APP_LINK"),
                SecurityEvent(time.now(), SecurityEventKind.LOGIN_REDIRECT_CHANGED, lab.id, "APP_LINK -> LOOPBACK"),
            ),
            log.events,
        )
        assertTrue(log.events.none { "https" in it.detail })
    }

    @Test
    fun aChangeThatCannotBeLoggedIsNotSaved() = runTest {
        log.failure = IllegalStateException("disk full")
        assertIs<Outcome.Failure>(change(lab.id, RedirectStyle.APP_LINK))
        assertEquals(lab, clusters.find(lab.id))
    }

    @Test
    fun theLoginScreenSeesTheClustersRedirect() = runTest {
        val observe =
            ObserveClusterIdentity(clusters, FakeIdentityRepository(listOf(identity)), FakeIdentityConsentStore(), FakeOidcLogin())
        assertEquals(RedirectStyle.LOOPBACK, observe(lab.id).first()?.redirect)
        change(lab.id, RedirectStyle.APP_LINK)
        assertEquals(RedirectStyle.APP_LINK, observe(lab.id).first()?.redirect)
        assertEquals(RedirectStyle.LOOPBACK, observe(twin.id).first()?.redirect)
    }

    @Test
    fun onlyOidcClustersHaveALoginRedirect() = runTest {
        assertIs<KubeFailure.Unexpected>((change(token.id, RedirectStyle.APP_LINK) as Outcome.Failure).failure)
        assertEquals(token, clusters.find(token.id))
        assertEquals(Outcome.Failure(KubeFailure.UnknownCluster(ClusterId("gone"))), change(ClusterId("gone"), RedirectStyle.APP_LINK))
    }
}
