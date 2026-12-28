package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterDraft
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.DraftCredential
import io.github.johnnycube.pock8s.domain.model.DraftTls
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportRejection
import io.github.johnnycube.pock8s.domain.model.ImportResult
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddClusterTest {
    private val clusters = FakeClusterRepository()
    private val identities = FakeIdentityRepository()
    private val consent = FakeIdentityConsentStore()
    private val vault = FakeCredentialVault()
    private val log = FakeSecurityLog()
    private val time = TestTime()
    private val store = ClusterStore(clusters, identities, consent, vault)
    private val import = ImportKubeconfig(clusters, identities, vault, store, SequentialIds("c"), time, log)
    private val add = AddCluster(import)
    private val pin = CaFingerprint("ab".repeat(32))

    private fun draft(
        server: String = "https://k3s.home.arpa:6443",
        tls: DraftTls = DraftTls.Verified(),
        credential: DraftCredential = DraftCredential.Token(SecretValue("s3cr3t")),
        environment: Environment = Environment.LAB,
        name: String = "k3s",
    ) = ClusterDraft(name, "K3S", environment, server, tls, credential = credential)

    private suspend fun run(draft: ClusterDraft): ImportResult = assertIs<Outcome.Success<ImportResult>>(add(draft)).value

    @Test
    fun aTokenClusterLandsBehindTheWriteWindowWithTheTokenInTheVaultOnly() = runTest {
        val id = run(draft()).imported.single()
        val config = assertNotNull(clusters[id])
        assertEquals(WritePolicy.WRITE_WINDOW, config.profile.writePolicy)
        assertEquals("k3s", config.name)
        assertNull(config.sourceContext)
        val ref = VaultRef.forCluster(id, VaultRef.Purpose.TOKEN)
        assertEquals(AuthRef.Token(ref), config.auth)
        assertEquals(VaultSecret.BearerToken(SecretValue("s3cr3t")), vault.entries[ref])
        assertTrue("s3cr3t" !in config.toString())
    }

    @Test
    fun aPinTypedInIsPinnedAtOnceAndLogged() = runTest {
        val id = run(draft(tls = DraftTls.Verified(caPem = "-----BEGIN CERTIFICATE-----", pin = pin))).imported.single()
        val tls = assertIs<TlsMode.Verified>(clusters[id]?.endpoint?.tls)
        assertIs<TrustRoots.CustomCa>(tls.roots)
        assertEquals(pin, tls.pin)
        assertTrue(log.events.any { it.kind == SecurityEventKind.CA_PINNED && it.cluster == id })
    }

    /** One save with the pin in it: no moment, and no failing second save, leaves the cluster stored without its pin. */
    @Test
    fun theRowIsNeverStoredWithoutTheTypedPin() = runTest {
        val saved = mutableListOf<ClusterConfig>()
        val recording = object : ClusterRepository by clusters {
            override suspend fun save(config: ClusterConfig) {
                saved += config
                clusters.save(config)
            }
        }
        val store = ClusterStore(recording, identities, consent, vault)
        val add = AddCluster(ImportKubeconfig(recording, identities, vault, store, SequentialIds("c"), time, log))
        val oidc = DraftCredential.Oidc("https://login.example.com/realms/ops", "kubernetes", listOf("openid"))
        assertIs<Outcome.Success<ImportResult>>(add(draft(credential = oidc, tls = DraftTls.Verified(pin = pin))))
        assertTrue(saved.isNotEmpty())
        saved.forEach { config ->
            assertEquals(pin, config.endpoint.pin)
            assertNull(config.sourceContext)
        }
    }

    /**
     * Every save after the first fails, as a database that fills up after the row went in: the cluster is stored with its pin
     * and its login's consent bound to it, as nothing saves the row a second time.
     */
    @Test
    fun aSaveThatWouldFailAfterTheFirstLeavesTheClusterPinned() = runTest {
        var saves = 0
        val fillsUp = object : ClusterRepository by clusters {
            override suspend fun save(config: ClusterConfig) {
                if (++saves > 1) throw IllegalStateException("SQLITE_FULL")
                clusters.save(config)
            }
        }
        val store = ClusterStore(fillsUp, identities, consent, vault)
        val add = AddCluster(ImportKubeconfig(fillsUp, identities, vault, store, SequentialIds("c"), time, log))
        val oidc = DraftCredential.Oidc("https://login.example.com/realms/ops", "kubernetes", listOf("openid"))
        val added = assertIs<Outcome.Success<ImportResult>>(add(draft(credential = oidc, tls = DraftTls.Verified(pin = pin))))
        val id = added.value.imported.single()
        val config = assertNotNull(clusters[id])
        assertEquals(pin, config.endpoint.pin)
        assertNull(config.sourceContext)
        val identity = assertIs<AuthRef.Oidc>(config.auth).identity
        assertEquals(setOf(ServerBinding(config.endpoint.origin, pin)), consent.allowed(identity))
    }

    /** A save that fails keeps nothing: no cluster, no login, no consent bound to the typed pin, no secret. */
    @Test
    fun aFailingSaveLeavesNeitherTheClusterNorItsPinnedConsent() = runTest {
        clusters.failSave = KubeFailure.Unexpected("disk full")
        val oidc = DraftCredential.Oidc(
            "https://login.example.com/realms/ops",
            "kubernetes",
            listOf("openid"),
            clientSecret = SecretValue("client-secret"),
        )
        val result = run(draft(credential = oidc, tls = DraftTls.Verified(pin = pin)))
        assertIs<ImportRejection.Failed>(result.rejected.values.single())
        assertTrue(clusters.clusters.value.isEmpty())
        assertTrue(identities.identities.value.isEmpty())
        assertTrue(consent.bindings.isEmpty())
        assertTrue(vault.entries.isEmpty())
        // The pin is in the log before the save is tried, as on the trust screen; the import is not.
        assertEquals(listOf(SecurityEventKind.CA_PINNED), log.events.map { it.kind })
    }

    @Test
    fun plainHttpWithACredentialIsBlocked() = runTest {
        val result = run(draft(server = "http://10.0.0.5:8080", tls = DraftTls.PlainHttp))
        val rejection = assertIs<ImportRejection.Blocked>(result.rejected.values.single())
        assertTrue(ImportIssue.CredentialsOverPlainHttp in rejection.issues)
        assertTrue(vault.entries.isEmpty())
    }

    @Test
    fun anonymousPlainHttpIsTheHomelabOptIn() = runTest {
        val id = run(draft(server = "http://10.0.0.5:8080", tls = DraftTls.PlainHttp, credential = DraftCredential.None)).imported.single()
        assertIs<TlsMode.PlainHttp>(clusters[id]?.endpoint?.tls)
        assertTrue(log.events.any { it.kind == SecurityEventKind.INSECURE_TLS_ACCEPTED })
    }

    @Test
    fun productionNeverSkipsVerification() = runTest {
        val result = run(draft(tls = DraftTls.InsecureSkipVerify, environment = Environment.PRODUCTION))
        val rejection = assertIs<ImportRejection.Invalid>(result.rejected.values.single())
        assertEquals(listOf(ClusterViolation.PRODUCTION_INSECURE_TLS), rejection.violations)
        assertTrue(clusters.clusters.value.isEmpty())
    }

    @Test
    fun anInvalidServerOrAnEmptyTokenBlocks() = runTest {
        assertIs<ImportRejection.Blocked>(run(draft(server = "https://user@host")).rejected.values.single())
        val empty = run(draft(credential = DraftCredential.Token(SecretValue("  "))))
        val issues = assertIs<ImportRejection.Blocked>(empty.rejected.values.single()).issues
        assertTrue(issues.single() is ImportIssue.InvalidCredential)
    }

    @Test
    fun aDuplicateNameIsRejected() = runTest {
        clusters.save(Fixtures.cluster(name = "k3s"))
        val rejection = assertIs<ImportRejection.Invalid>(run(draft(name = "K3S")).rejected.values.single())
        assertEquals(listOf(ClusterViolation.DUPLICATE_NAME), rejection.violations)
    }

    @Test
    fun theDemosNameIsNotGivenToAClusterTypedInByHand() = runTest {
        val rejection = assertIs<ImportRejection.Failed>(run(draft(name = "DEMO")).rejected.values.single())
        assertEquals(KubeFailure.Unexpected("The name demo and the code DEMO belong to the demo cluster"), rejection.failure)
        assertTrue(clusters.clusters.value.isEmpty() && vault.entries.isEmpty())
    }

    @Test
    fun anOidcClusterGetsItsOwnLoginIdentityAllowedForItsServerAndPin() = runTest {
        val oidc = DraftCredential.Oidc("https://login.example.com/realms/ops", "kubernetes", listOf("openid", "email"))
        val id = run(draft(credential = oidc, tls = DraftTls.Verified(pin = pin))).imported.single()
        val auth = assertIs<AuthRef.Oidc>(clusters[id]?.auth)
        assertEquals(IdentityOrigin.LOGIN, identities[auth.identity]?.origin)
        assertEquals(setOf(ServerBinding(clusters[id]!!.endpoint.origin, pin)), consent.allowed(auth.identity))
    }
}
