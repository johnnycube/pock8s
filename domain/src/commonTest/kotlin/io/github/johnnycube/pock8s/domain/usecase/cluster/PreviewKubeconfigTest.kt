package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.IdentityReuse
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportReview
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigPreview
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.TlsPreview
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeKubeconfigReader
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreviewKubeconfigTest {
    private val reader = FakeKubeconfigReader()
    private val clusters = FakeClusterRepository(listOf(Fixtures.cluster(id = "c1", name = "homelab")))
    private val identities = FakeIdentityRepository()
    private val preview = PreviewKubeconfig(reader, clusters, identities)
    private val source = KubeconfigSource(SecretValue("apiVersion: v1"))

    private suspend fun review(vararg contexts: ContextPreview): ImportReview {
        reader.result = Outcome.Success(KubeconfigPreview(contexts.toList()))
        return (preview(source) as Outcome.Success).value
    }

    @Test
    fun suggestsUniqueNamesCodesAndEnvironments() = runTest {
        val candidates = review(
            Fixtures.tokenContext("homelab"),
            Fixtures.tokenContext("prod-eu"),
            Fixtures.tokenContext("prod-eu"),
        ).candidates
        assertEquals(listOf("homelab-2", "prod-eu", "prod-eu-2"), candidates.map { it.suggestedName })
        assertEquals("HOM", candidates[0].suggestedCode)
        assertEquals(Environment.PRODUCTION, candidates[1].suggestedEnvironment)
        assertTrue(candidates.all { it.importable })
    }

    @Test
    fun suggestedCodesDifferFromEachOtherAndFromStoredClusters() = runTest {
        // ctx-a and ctx-b both shorten to CTX; the stored homelab cluster already uses LAB.
        val candidates = review(Fixtures.tokenContext("ctx-a"), Fixtures.tokenContext("ctx-b"), Fixtures.tokenContext("lab")).candidates
        assertEquals(listOf("CTX", "CTX2", "LAB2"), candidates.map { it.suggestedCode })
        assertTrue(candidates.all { ClusterProfile.isValidCode(it.suggestedCode) })
    }

    /** The import refuses the demo's name for any other cluster, so the review does not begin with it. */
    @Test
    fun theDemosNameAndCodeAreNotSuggested() = runTest {
        val candidates = review(Fixtures.tokenContext("demo"), Fixtures.tokenContext("Demo")).candidates
        assertEquals(listOf("demo-2", "Demo-3"), candidates.map { it.suggestedName })
        assertEquals(listOf("DEM", "DEM2"), candidates.map { it.suggestedCode })
    }

    @Test
    fun credentialsOverPlainHttpAndBadUrlsBlock() = runTest {
        val http = Fixtures.tokenContext("pi", server = "http://pi.local:8080", tls = TlsPreview(TlsPreviewMode.PLAIN_HTTP))
        val broken = Fixtures.tokenContext("broken", server = "not a url")
        val candidates = review(http, broken).candidates
        assertEquals(listOf(ImportIssue.CredentialsOverPlainHttp), candidates[0].blockers)
        assertTrue(candidates[1].blockers.single() is ImportIssue.InvalidServerUrl)
        assertFalse(candidates.any { it.importable })
    }

    @Test
    fun insecureTlsNeedsAnExplicitOptIn() = runTest {
        val skip = Fixtures.tokenContext("lab", tls = TlsPreview(TlsPreviewMode.INSECURE_SKIP_VERIFY))
        val candidate = review(skip).candidates.single()
        assertEquals(setOf(InsecureOptIn.INSECURE_SKIP_VERIFY), candidate.requiredOptIns)
        assertTrue(candidate.importable)
    }

    @Test
    fun aLoopbackServerIsANoteAndABrokenCredentialBlocks() = runTest {
        val k3d = Fixtures.tokenContext("k3d", server = "https://0.0.0.0:41245", issues = listOf(ImportIssue.LoopbackServer("0.0.0.0")))
        val broken = Fixtures.tokenContext(
            "broken",
            issues = listOf(ImportIssue.InvalidCredential("client certificate without key"), ImportIssue.ImpersonationIgnored),
        )
        val candidates = review(k3d, broken).candidates
        assertTrue(candidates[0].importable)
        assertEquals(listOf(ImportIssue.InvalidCredential("client certificate without key")), candidates[1].blockers)
    }

    @Test
    fun anIssuerOverHttpBlocks() = runTest {
        val candidate = review(Fixtures.oidcContext("a", "https://a.example", issuer = "http://login.example.com")).candidates.single()
        assertEquals(listOf(ImportIssue.IssuerNotHttps), candidate.blockers)
    }

    /** The gateway never sends a login to such a server, so the cluster could be added and never opened. */
    @Test
    fun anOidcLoginWithSkipVerifyBlocks() = runTest {
        val context = Fixtures.oidcContext("a", "https://a.example").copy(
            tls = TlsPreview(TlsPreviewMode.INSECURE_SKIP_VERIFY),
            issues = listOf(ImportIssue.InsecureSkipVerify),
        )
        assertEquals(listOf(ImportIssue.LoginNeedsVerifiedTls), review(context).candidates.single().blockers)
    }

    @Test
    fun offersToShareALoginBetweenContextsWithTheSameSettings() = runTest {
        val candidates = review(
            Fixtures.oidcContext("a", "https://a.example"),
            Fixtures.oidcContext("b", "https://b.example"),
            Fixtures.oidcContext("c", "https://c.example", clientId = "other"),
        ).candidates
        assertNull(candidates[0].identityReuse)
        assertEquals(IdentityReuse(null, listOf("a"), emptyList()), candidates[1].identityReuse)
        assertNull(candidates[2].identityReuse)
    }

    @Test
    fun offersAnExistingLoginButNeverImportedTokens() = runTest {
        val login = OidcIdentity(IdentityId("i1"), "https://login.example.com/realms/ops", "kubernetes", listOf("openid", "email"))
        val imported = login.copy(id = IdentityId("i2"), origin = IdentityOrigin.IMPORTED_TOKENS)
        identities.identities.value = mapOf(login.id to login, imported.id to imported)
        clusters.save(Fixtures.cluster(id = "c2", name = "other", auth = AuthRef.Oidc(login.id)))
        val candidates = review(
            Fixtures.oidcContext("a", "https://a.example"),
            Fixtures.oidcContext("t", "https://t.example", embeddedTokens = true),
        )
            .candidates
        assertEquals(IdentityReuse(login.id, emptyList(), listOf("other")), candidates[0].identityReuse)
        // Tokens from a file are an unverified identity of their own (decision 0001).
        assertNull(candidates[1].identityReuse)
    }

    @Test
    fun readerFailuresPassThrough() = runTest {
        reader.result = Outcome.Failure(KubeFailure.InvalidKubeconfig("not yaml"))
        assertEquals(Outcome.Failure(KubeFailure.InvalidKubeconfig("not yaml")), preview(source))
    }
}
