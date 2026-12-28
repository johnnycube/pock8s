package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.ImportDecision
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportRejection
import io.github.johnnycube.pock8s.domain.model.ImportResult
import io.github.johnnycube.pock8s.domain.model.ImportReview
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigPreview
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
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
        assertEquals(listOf(SecurityEventKind.INSECURE_TLS_ACCEPTED, SecurityEventKind.CLUSTER_IMPORTED), log.events.map { it.kind })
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

    /** Also while there is no demo: the question before a write shows only a cluster's name and code. */
    @Test
    fun noImportedClusterGetsTheNameOrTheCodeOfTheDemo() = runTest {
        val review = review(Fixtures.tokenContext("a"), Fixtures.tokenContext("b"), Fixtures.tokenContext("c"))
        val result = run(
            review,
            ImportDecision("a", " Demo ", "CA", Environment.LAB),
            ImportDecision("b", "b", "DEMO", Environment.LAB),
            ImportDecision("c", "demo-2", "DEM", Environment.LAB),
        )
        val refused = mapOf<String, ImportRejection>(
            "a" to ImportRejection.Failed(KubeFailure.PolicyViolation(listOf(ClusterViolation.NAME_OF_THE_DEMO))),
            "b" to ImportRejection.Failed(KubeFailure.PolicyViolation(listOf(ClusterViolation.CODE_OF_THE_DEMO))),
        )
        assertEquals(refused, result.rejected)
        assertEquals(listOf("demo-2"), clusters.clusters.value.values.map { it.name })
        assertEquals(1, vault.entries.size, "nothing of the refused ones is kept")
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

    private fun identityOf(id: ClusterId): IdentityId = assertIs<AuthRef.Oidc>(stored(id).auth).identity

    private fun oidc(name: String) = Fixtures.oidcContext(name, "https://$name.example")

    /** Spec "OIDC session rules", rule 10: one login for the same settings, and consent per server. */
    @Test
    fun clustersWithTheSameSettingsUseOneLoginAndEachServerIsAllowedByTheUser() = runTest {
        val result = run(review(oidc("a"), oidc("b"), oidc("c")), decide("a"), decide("b"), decide("c", share = true))
        val (a, b, c) = result.imported
        assertEquals(1, setOf(identityOf(a), identityOf(b), identityOf(c)).size)
        assertEquals(setOf(identityOf(a)), identities.identities.value.keys)
        assertEquals(
            setOf(stored(a).endpoint.origin, stored(c).endpoint.origin),
            consent.origins(identityOf(a)),
            "the server the login was made for and the one the user allowed; the gate asks for the other",
        )
        assertEquals(listOf(c), log.events.filter { it.kind == SecurityEventKind.SERVER_CONSENT_GRANTED }.map { it.cluster })
    }

    @Test
    fun aStoredLoginWithTheSameSettingsIsUsedAndItsServersStayAsTheyWere() = runTest {
        val a = run(review(oidc("a")), decide("a")).imported.single()
        val b = run(review(oidc("b")), decide("b")).imported.single()
        assertEquals(identityOf(a), identityOf(b))
        assertEquals(setOf(stored(a).endpoint.origin), consent.origins(identityOf(a)))
    }

    private fun withClientSecret(name: String) = Fixtures.oidcContext(name, "https://$name.example")
        .copy(credential = ImportedCredential.Oidc(clientSecret = SecretValue("secret"), refreshToken = null, idToken = null))

    private fun withClientSecret(name: String, secret: String) = oidc(name)
        .copy(credential = ImportedCredential.Oidc(clientSecret = SecretValue(secret), refreshToken = null, idToken = null))

    /** One login has one client secret: a file cannot replace the one other clusters log in with. */
    @Test
    fun anotherClientSecretForTheSameLoginIsRefused() = runTest {
        val a = run(review(withClientSecret("a")), decide("a")).imported.single()
        val again = run(review(withClientSecret("b"), withClientSecret("c", "other")), decide("b"), decide("c"))
        assertEquals(identityOf(a), identityOf(again.imported.single()))
        assertEquals(ImportRejection.ClientSecretDiffers, again.rejected["c"])
        val held = VaultSecret.ClientSecret(SecretValue("secret"))
        assertEquals(mapOf<VaultRef, VaultSecret>(clientSecret(identityOf(a)) to held), vault.entries.toMap())
    }

    @Test
    fun aClientSecretForALoginThatHasNoneIsRefused() = runTest {
        run(review(oidc("a")), decide("a"))
        assertEquals(ImportRejection.ClientSecretDiffers, run(review(withClientSecret("b")), decide("b")).rejected["b"])
        assertTrue(vault.entries.isEmpty())
    }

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

    /** The line that a cluster was imported is the app's own note: without it the import goes on. */
    @Test
    fun aFailingLogDoesNotEndAnImportThatGivesNoTrust() = runTest {
        log.failure = IllegalStateException("disk full")
        val result = run(review(withClientSecret("a"), Fixtures.tokenContext("t")), decide("a"), decide("t"))
        assertEquals(2, result.imported.size)
        assertEquals(result.imported.toSet(), clusters.clusters.value.keys)
    }

    /** Trust that cannot be logged is not given, here as on the trust and the consent screen. */
    @Test
    fun trustThatCannotBeLoggedIsNotGiven() = runTest {
        val insecure = Fixtures.tokenContext("pi", tls = TlsPreview(TlsPreviewMode.INSECURE_SKIP_VERIFY))
        val a = run(review(oidc("a")), decide("a")).imported.single()
        val before = vault.entries.toMap()
        log.failure = IllegalStateException("disk full")
        val result = run(
            review(insecure, oidc("b")),
            decide("pi", Environment.LAB, InsecureOptIn.INSECURE_SKIP_VERIFY),
            decide("b", share = true),
        )
        assertIs<ImportRejection.Failed>(result.rejected["pi"])
        assertIs<ImportRejection.Failed>(result.rejected["b"])
        assertEquals(setOf(a), clusters.clusters.value.keys)
        assertEquals(before, vault.entries.toMap())
        assertEquals(setOf(stored(a).endpoint.origin), consent.origins(identityOf(a)))
    }

    /** Fixed words, as R8 renames the classes: the log is kept and exported. */
    @Test
    fun theLogNamesTheInsecureModeInAFixedWord() = runTest {
        val skip = Fixtures.tokenContext("pi", tls = TlsPreview(TlsPreviewMode.INSECURE_SKIP_VERIFY))
        val http = Fixtures.tokenContext("h", server = "http://h.local", tls = TlsPreview(TlsPreviewMode.PLAIN_HTTP))
            .copy(auth = AuthPreview.Anonymous, credential = null)
        run(
            review(skip, http),
            decide("pi", Environment.LAB, InsecureOptIn.INSECURE_SKIP_VERIFY),
            decide("h", Environment.LAB, InsecureOptIn.PLAIN_HTTP),
        )
        assertEquals(
            listOf("InsecureSkipVerify", "PlainHttp"),
            log.events.filter { it.kind == SecurityEventKind.INSECURE_TLS_ACCEPTED }.map { it.detail },
        )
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

    /** After Reset vault. The cluster would join a login that stops before the browser, whatever the user does. */
    @Test
    fun aLoginThatLostItsClientSecretTakesNoClusterWithoutOne() = runTest {
        run(review(withClientSecret("a")), decide("a"))
        vault.entries.clear()
        assertEquals(ImportRejection.ClientSecretLost, run(review(oidc("b")), decide("b")).rejected["b"])
        assertEquals(1, clusters.clusters.value.size)
        run(review(withClientSecret("c")), decide("c"))
        assertEquals(1, run(review(oidc("b")), decide("b")).imported.size, "it is back")
    }

    /** The provider names one of the two byte for byte, so the cluster would never log in, or take the login from the others. */
    @Test
    fun anIssuerWrittenAnotherWayIsRefusedWithTheOneTheAppHas() = runTest {
        val issuer = "https://auth.example.com/application/o/k8s"
        val typed = Fixtures.oidcContext("a", "https://a.example", issuer = issuer)
        val corrected = Fixtures.oidcContext("b", "https://b.example", issuer = "$issuer/")
        val result = run(review(typed, corrected), decide("a"), decide("b"))
        assertEquals(mapOf<String, ImportRejection>("b" to ImportRejection.IssuerDiffers(issuer)), result.rejected)

        val later = review(corrected)
        assertEquals(listOf<ImportIssue>(ImportIssue.LoginIssuerDiffers(issuer)), later.candidates.single().blockers)
        assertIs<ImportRejection.Blocked>(run(later, decide("b")).rejected["b"])

        // Once there are both, as older versions stored them, each context uses the one written its way.
        val other = OidcIdentity(IdentityId("other"), "$issuer/", "kubernetes", listOf("openid", "email"))
        identities.save(other)
        val both = run(review(corrected, typed.copy(contextName = "c")), decide("b"), decide("c"))
        assertEquals(listOf(other.id, identityOf(result.imported.single())), both.imported.map(::identityOf))
    }

    /** The review said that pock8s asks for this server; the first context was then not stored, and nobody was asked. */
    @Test
    fun aLoginLeftToOneContextStillAsksForItsServer() = runTest {
        for (share in listOf(false, true)) {
            clusters.clusters.value = emptyMap()
            identities.identities.value = emptyMap()
            val decisions = listOf(decide("a"), decide("b", share = share))
            val result = (import(RefusesTheFirst())(review(oidc("a"), oidc("b")), decisions) as Outcome.Success).value
            val b = result.imported.single()
            assertEquals(if (share) setOf(stored(b).endpoint.origin) else emptySet(), consent.origins(identityOf(b)))
        }
    }

    /** As a failed import up to 0.4.0 left it. The file that has the secret gives it back; no second login is made. */
    @Test
    fun aClientSecretTheVaultHasLostComesBackWithTheImport() = runTest {
        val a = run(review(withClientSecret("a")), decide("a")).imported.single()
        vault.entries.clear()
        val b = run(review(withClientSecret("b")), decide("b", share = true)).imported.single()
        assertEquals(identityOf(a), identityOf(b))
        assertEquals(setOf(clientSecret(identityOf(a))), vault.entries.keys.toSet())
    }
}
