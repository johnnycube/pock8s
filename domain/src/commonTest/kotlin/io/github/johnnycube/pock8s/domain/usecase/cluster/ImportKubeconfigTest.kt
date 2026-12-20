package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.ImportDecision
import io.github.johnnycube.pock8s.domain.model.ImportRejection
import io.github.johnnycube.pock8s.domain.model.ImportResult
import io.github.johnnycube.pock8s.domain.model.ImportReview
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigPreview
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TlsPreview
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeKubeconfigReader
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ImportKubeconfigTest {
    private val clusters = FakeClusterRepository()
    private val identities = FakeIdentityRepository()
    private val consent = FakeIdentityConsentStore()
    private val vault = FakeCredentialVault()
    private val log = FakeSecurityLog()
    private val import = import()

    private fun import(clusters: ClusterRepository = this.clusters, vault: CredentialVault = this.vault): ImportKubeconfig {
        val store = ClusterStore(clusters, identities, consent, vault)
        return ImportKubeconfig(clusters, identities, vault, store, SequentialIds("c"), TestTime(), log)
    }

    private suspend fun review(vararg contexts: ContextPreview): ImportReview {
        val reader = FakeKubeconfigReader(Outcome.Success(KubeconfigPreview(contexts.toList())))
        return (PreviewKubeconfig(reader, clusters, identities)(KubeconfigSource(SecretValue("x"))) as Outcome.Success).value
    }

    private fun decide(context: String, environment: Environment = Environment.LAB, vararg optIns: InsecureOptIn, share: Boolean = false) =
        ImportDecision(context, context, "C${context.take(2).uppercase()}", environment, optIns.toSet(), share)

    private fun stored(id: ClusterId) = assertNotNull(clusters[id])

    private suspend fun run(review: ImportReview, vararg decisions: ImportDecision): ImportResult =
        (import(review, decisions.toList()) as Outcome.Success).value

    @Test
    fun importsBehindTheWriteWindowWithTheTokenInTheVault() = runTest {
        val result = run(review(Fixtures.tokenContext("prod-eu")), decide("prod-eu", Environment.LAB))
        val id = result.imported.single()
        val config = stored(id)
        assertEquals(WritePolicy.WRITE_WINDOW, config.profile.writePolicy)
        val ref = VaultRef.forCluster(id, VaultRef.Purpose.TOKEN)
        assertEquals(AuthRef.Token(ref), config.auth)
        assertEquals(VaultSecret.BearerToken(SecretValue("token-of-prod-eu")), vault.entries[ref])
        assertIs<TlsMode.Verified>(config.endpoint.tls).also { assertIs<TrustRoots.CustomCa>(it.roots) }
        assertEquals(listOf(SecurityEventKind.CLUSTER_IMPORTED), log.events.map { it.kind })
    }

    @Test
    fun aLockedVaultStopsTheWholeImport() = runTest {
        val review = review(Fixtures.tokenContext("lab"))
        vault.lock()
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), import(review, listOf(decide("lab"))))
        assertTrue(clusters.clusters.value.isEmpty())
    }

    @Test
    fun insecureTlsNeedsTheOptInAndNeverOnProduction() = runTest {
        val review = review(Fixtures.tokenContext("lab", tls = TlsPreview(TlsPreviewMode.INSECURE_SKIP_VERIFY)))
        assertEquals(ImportRejection.OptInMissing(setOf(InsecureOptIn.INSECURE_SKIP_VERIFY)), run(review, decide("lab")).rejected["lab"])
        assertEquals(
            ImportRejection.Invalid(listOf(ClusterViolation.PRODUCTION_INSECURE_TLS)),
            run(review, decide("lab", Environment.PRODUCTION, InsecureOptIn.INSECURE_SKIP_VERIFY)).rejected["lab"],
        )
        assertTrue(vault.entries.isEmpty())

        val result = run(review, decide("lab", Environment.LAB, InsecureOptIn.INSECURE_SKIP_VERIFY))
        assertIs<TlsMode.InsecureSkipVerify>(stored(result.imported.single()).endpoint.tls)
        assertEquals(listOf(SecurityEventKind.CLUSTER_IMPORTED, SecurityEventKind.INSECURE_TLS_ACCEPTED), log.events.map { it.kind })
    }

    @Test
    fun blockedAndUnknownContextsAreRejectedOneByOne() = runTest {
        val http = Fixtures.tokenContext("pi", server = "http://pi.local", tls = TlsPreview(TlsPreviewMode.PLAIN_HTTP))
        val result = run(
            review(http, Fixtures.tokenContext("ok")),
            decide("pi", Environment.LAB, InsecureOptIn.PLAIN_HTTP),
            decide("ok"),
            decide("nope"),
        )
        assertEquals(1, result.imported.size)
        assertIs<ImportRejection.Blocked>(result.rejected["pi"])
        assertEquals(ImportRejection.UnknownContext, result.rejected["nope"])
    }

    @Test
    fun namesStayUniqueWithinOneImport() = runTest {
        val review = review(Fixtures.tokenContext("a"), Fixtures.tokenContext("b"))
        val result = run(review, decide("a"), ImportDecision("b", "a", "CB", Environment.LAB))
        assertEquals(ImportRejection.Invalid(listOf(ClusterViolation.DUPLICATE_NAME)), result.rejected["b"])
    }

    @Test
    fun aFailedVaultWriteLeavesNothingBehind() = runTest {
        vault.failingPuts += VaultRef.forCluster(ClusterId("c-1"), VaultRef.Purpose.TOKEN)
        val result = run(review(Fixtures.tokenContext("lab")), decide("lab"))
        assertIs<ImportRejection.Failed>(result.rejected["lab"])
        assertTrue(clusters.clusters.value.isEmpty())
        assertTrue(vault.entries.isEmpty())
    }

    /** A vault that gives way as the app's does, so its caller's cancellation shows in it; the first put cancels [importing]. */
    private class CancellingVault(private val vault: FakeCredentialVault) : CredentialVault by vault {
        var importing: Job? = null

        override suspend fun put(ref: VaultRef, secret: VaultSecret): Outcome<Unit> {
            yield()
            return vault.put(ref, secret).also {
                importing?.cancel()
                yield()
            }
        }

        override suspend fun delete(ref: VaultRef) {
            yield()
            vault.delete(ref)
        }
    }

    @Test
    fun aCancelledImportLeavesNoCredentialWithoutItsCluster() = runTest {
        val cancelling = CancellingVault(vault)
        val import = import(vault = cancelling)
        val review = review(Fixtures.tokenContext("a"), Fixtures.tokenContext("b"))
        val importing = launch(start = CoroutineStart.LAZY) { import(review, listOf(decide("a"), decide("b"))) }
        cancelling.importing = importing
        importing.join()
        assertTrue(importing.isCancelled)
        val named = clusters.clusters.value.values.map { assertIs<AuthRef.Token>(it.auth).vault }
        assertEquals(named.toSet(), vault.entries.keys.toSet())
        assertEquals(1, named.size, "the first cluster is whole, the second was not begun")
    }

    @Test
    fun embeddedOidcTokensBecomeAnUnverifiedIdentityOfTheirOwn() = runTest {
        val result = run(review(Fixtures.oidcContext("a", "https://a.example", embeddedTokens = true)), decide("a"))
        val auth = assertIs<AuthRef.Oidc>(stored(result.imported.single()).auth)
        val identity = identities.identities.value.getValue(auth.identity)
        assertEquals(IdentityOrigin.IMPORTED_TOKENS, identity.origin)
        assertIs<VaultSecret.OidcTokens>(vault.entries[VaultRef.forIdentity(identity.id, VaultRef.Purpose.OIDC_TOKENS)])
        assertEquals(setOf(stored(result.imported.single()).endpoint.origin), consent.origins(identity.id))
    }

    @Test
    fun oneLoginIsSharedOnlyWhenTheUserAgreedPerServer() = runTest {
        val contexts = arrayOf(Fixtures.oidcContext("a", "https://a.example"), Fixtures.oidcContext("b", "https://b.example"))
        val separate = run(review(*contexts), decide("a"), decide("b"))
        val separateIdentities = separate.imported.map { (stored(it).auth as AuthRef.Oidc).identity }.toSet()
        assertEquals(2, separateIdentities.size)

        clusters.clusters.value = emptyMap()
        val shared = run(review(*contexts), decide("a", share = true), decide("b", share = true))
        val sharedIdentities = shared.imported.map { (stored(it).auth as AuthRef.Oidc).identity }.toSet()
        assertEquals(1, sharedIdentities.size)
        assertEquals(2, consent.origins(sharedIdentities.single()).size)
        assertTrue(SecurityEventKind.SERVER_CONSENT_GRANTED in log.events.map { it.kind })
    }

    private fun withClientSecret(name: String) = Fixtures.oidcContext(name, "https://$name.example")
        .copy(credential = ImportedCredential.Oidc(clientSecret = SecretValue("secret"), refreshToken = null, idToken = null))

    private fun clientSecret(id: IdentityId) = VaultRef.forIdentity(id, VaultRef.Purpose.CLIENT_SECRET)

    /** Refuses the row of the first cluster only, as a database that was busy for a moment. */
    private inner class RefusesTheFirst : ClusterRepository by clusters {
        private var refused = false

        override suspend fun save(config: ClusterConfig) {
            if (!refused) {
                refused = true
                error("disk full")
            }
            clusters.save(config)
        }
    }

    @Test
    fun aClusterNeverSharesTheLoginOfOneThatCouldNotBeStored() = runTest {
        val review = review(withClientSecret("a"), withClientSecret("b"))
        val decisions = listOf(decide("a", share = true), decide("b", share = true))
        val result = (import(RefusesTheFirst())(review, decisions) as Outcome.Success).value
        assertEquals(setOf("a"), result.rejected.keys)
        val identity = (stored(result.imported.single()).auth as AuthRef.Oidc).identity
        assertEquals(setOf(identity), identities.identities.value.keys, "the first one's identity is gone")
        assertEquals(setOf(identity), consent.bindings.keys.toSet())
        assertEquals(setOf(clientSecret(identity)), vault.entries.keys.toSet(), "and this one has its client secret")
    }

    @Test
    fun aFailedSaveLeavesNoIdentityAndNoConsentBehind() = runTest {
        val result = (import(RefusesTheFirst())(review(withClientSecret("a")), listOf(decide("a"))) as Outcome.Success).value
        assertIs<ImportRejection.Failed>(result.rejected["a"])
        assertTrue(identities.identities.value.isEmpty())
        assertTrue(consent.bindings.isEmpty())
        assertTrue(vault.entries.isEmpty())
        assertTrue(log.events.isEmpty(), "nothing was imported or allowed")
    }

    /** The credential stays until the sweep after the next unlock; the import still says what came of each cluster. */
    @Test
    fun aVaultThatCannotDeleteDoesNotEndTheImport() = runTest {
        val sticky = object : CredentialVault by vault {
            override suspend fun delete(ref: VaultRef) = error("no space")
        }
        val review = review(Fixtures.tokenContext("a"), Fixtures.tokenContext("b"))
        val result = (import(RefusesTheFirst(), sticky)(review, listOf(decide("a"), decide("b"))) as Outcome.Success).value
        assertIs<ImportRejection.Failed>(result.rejected["a"])
        assertEquals(1, result.imported.size)
        ClusterStore(clusters, identities, consent, vault).removeLeftBehind()
        assertEquals(stored(result.imported.single()).auth.vaultRefs, vault.entries.keys.toSet())
    }

    @Test
    fun aFailingLogDoesNotEndTheImport() = runTest {
        log.failure = IllegalStateException("disk full")
        val result = run(review(withClientSecret("a"), withClientSecret("b")), decide("a"), decide("b", share = true))
        assertEquals(2, result.imported.size)
        assertEquals(result.imported.toSet(), clusters.clusters.value.keys)
    }

    @Test
    fun aDatabaseThatCannotBeReadIsAFailure() = runTest {
        val review = review(Fixtures.tokenContext("a"))
        val broken = object : ClusterRepository by clusters {
            override fun observeAll(): Flow<List<ClusterConfig>> = flow { error("cannot open") }
        }
        assertIs<Outcome.Failure>(import(broken)(review, listOf(decide("a"))))
        assertTrue(vault.entries.isEmpty())
    }

    /** Up to 0.4.1 a failed import left such an identity in the database. */
    @Test
    fun aStoredLoginWhoseClientSecretIsGoneIsNotShared() = runTest {
        val first = run(review(withClientSecret("a")), decide("a"))
        val broken = (stored(first.imported.single()).auth as AuthRef.Oidc).identity
        vault.entries.remove(clientSecret(broken))
        val second = run(review(withClientSecret("b")), decide("b", share = true))
        val fresh = (stored(second.imported.single()).auth as AuthRef.Oidc).identity
        assertNotEquals(broken, fresh)
        assertTrue(clientSecret(fresh) in vault.entries)

        val third = run(review(withClientSecret("c")), decide("c", share = true))
        assertEquals(AuthRef.Oidc(fresh), stored(third.imported.single()).auth, "a whole one is")
    }
}
