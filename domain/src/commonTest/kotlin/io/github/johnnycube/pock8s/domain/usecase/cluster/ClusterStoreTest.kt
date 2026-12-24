package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** No credential in the vault without a cluster or an identity, however an import ends, and none taken from one that is stored. */
class ClusterStoreTest {
    private val clusters = FakeClusterRepository()
    private val identities = FakeIdentityRepository()
    private val consent = FakeIdentityConsentStore()
    private val vault = FakeCredentialVault()

    private val secret = VaultSecret.BearerToken(SecretValue("t"))
    private val lab = Fixtures.cluster("lab")
    private val labToken = VaultRef.forCluster(lab.id, VaultRef.Purpose.TOKEN)

    private val dex = OidcIdentity(IdentityId("dex"), "https://dex.example.com", "pock8s", listOf("openid"), hasClientSecret = true)
    private val dexSecret = VaultRef.forIdentity(dex.id, VaultRef.Purpose.CLIENT_SECRET)
    private val dexTokens = VaultRef.forIdentity(dex.id, VaultRef.Purpose.OIDC_TOKENS)
    private val oidc = Fixtures.cluster("oidc", name = "oidc", auth = AuthRef.Oidc(dex.id))
    private val newLogin = ClusterStore.Login.New(dex, ServerBinding(oidc.endpoint.origin))

    private fun store(
        clusters: ClusterRepository = this.clusters,
        identities: IdentityRepository = this.identities,
        vault: CredentialVault = this.vault,
        consent: IdentityConsentStore = this.consent,
    ) = ClusterStore(clusters, identities, consent, vault)

    private fun saving(save: suspend (ClusterConfig) -> Unit) = object : ClusterRepository by clusters {
        override suspend fun save(config: ClusterConfig) = save(config)
    }

    @Test
    fun aSaveThatThrowsIsAFailureWithoutItsTextAndTakesAllBack() = runTest {
        val store = store(saving { throw IllegalArgumentException("row: ${it.endpoint}") })
        val failure = assertIs<Outcome.Failure>(store.store(oidc, mapOf(dexSecret to secret), newLogin)).failure
        assertFalse("example.com" in failure.toString(), "the cause's text may quote the row")
        assertTrue(vault.entries.isEmpty())
        assertTrue(identities.identities.value.isEmpty())
        assertTrue(consent.bindings.isEmpty())
    }

    /** An error is no failure to show and goes on, but not before the credential is gone. */
    @Test
    fun anErrorGoesOnAfterTheCredentialWasTakenBack() = runTest {
        val store = store(saving { throw NotImplementedError("out of memory, say") })
        assertFailsWith<NotImplementedError> { store.store(lab, mapOf(labToken to secret)) }
        assertTrue(vault.entries.isEmpty())
    }

    @Test
    fun aSaveThatFailsAfterItWroteLeavesNoRow() = runTest {
        val store = store(
            saving {
                clusters.save(it)
                error("after the write")
            },
        )
        assertIs<Outcome.Failure>(store.store(oidc, mapOf(dexSecret to secret), newLogin))
        assertTrue(clusters.clusters.value.isEmpty())
        assertTrue(identities.identities.value.isEmpty())
        assertTrue(vault.entries.isEmpty())
    }

    @Test
    fun aPutThatWroteAndThenFailedIsTakenBackToo() = runTest {
        for (end in listOf<() -> Outcome<Unit>>({ Outcome.Failure(KubeFailure.Unexpected("x")) }, { error("x") })) {
            val failing = object : CredentialVault by vault {
                override suspend fun put(ref: VaultRef, secret: VaultSecret): Outcome<Unit> {
                    vault.put(ref, secret)
                    return end()
                }
            }
            assertIs<Outcome.Failure>(store(vault = failing).store(lab, mapOf(labToken to secret)))
            assertTrue(vault.entries.isEmpty())
            assertTrue(clusters.clusters.value.isEmpty())
        }
    }

    /** A row that stays keeps its credential, its identity and the consent: without them it would be a cluster that cannot connect. */
    @Test
    fun aRowThatCannotBeRemovedKeepsWhatItNeeds() = runTest {
        for (failure in listOf(IllegalStateException("disk full"), NotImplementedError("out of memory, say"))) {
            val broken = object : ClusterRepository by clusters {
                override suspend fun save(config: ClusterConfig) {
                    clusters.save(config)
                    error("after the write")
                }

                override suspend fun remove(id: ClusterId) = throw failure
            }
            val store = store(broken)
            assertIs<Outcome.Failure>(store.store(oidc, mapOf(dexSecret to secret), newLogin))
            store.removeLeftBehind()
            assertEquals(oidc, clusters[oidc.id])
            assertEquals(dex, identities[dex.id])
            assertEquals(setOf(oidc.endpoint.origin), consent.origins(dex.id))
            assertEquals(setOf(dexSecret), vault.entries.keys.toSet())
        }
    }

    /** The same for an identity that stays: a later import may share it, and needs its client secret then. */
    @Test
    fun anIdentityThatCannotBeRemovedKeepsItsSecret() = runTest {
        val stuck = object : IdentityRepository by identities {
            override suspend fun remove(id: IdentityId) = error("disk full")
        }
        val store = store(saving { error("disk full") }, stuck)
        assertIs<Outcome.Failure>(store.store(oidc, mapOf(dexSecret to secret), newLogin))
        store.removeLeftBehind()
        assertEquals(dex, identities[dex.id])
        assertEquals(setOf(dexSecret), vault.entries.keys.toSet())
    }

    /** A full disk refuses the save and the removal, and still reads: there is no row, so the credential goes at once. */
    @Test
    fun aCredentialGoesAtOnceWhenTheDatabaseOnlyReads() = runTest {
        val full = object : ClusterRepository by clusters {
            override suspend fun save(config: ClusterConfig) = error("disk full")

            override suspend fun remove(id: ClusterId) = error("disk full")
        }
        assertIs<Outcome.Failure>(store(full).store(lab, mapOf(labToken to secret)))
        assertTrue(vault.entries.isEmpty())
    }

    /** Nobody can tell whether there is a row: the credential waits for the sweep, which finds none once the database reads. */
    @Test
    fun aCredentialWhoseRowIsInDoubtWaitsForTheSweep() = runTest {
        val broken = object : ClusterRepository by clusters {
            override suspend fun save(config: ClusterConfig) = error("cannot open")

            override suspend fun remove(id: ClusterId) = error("cannot open")

            override suspend fun find(id: ClusterId): ClusterConfig? = throw NotImplementedError("out of memory, say")
        }
        val store = store(broken)
        assertIs<Outcome.Failure>(store.store(lab, mapOf(labToken to secret)))
        assertEquals(setOf(labToken), vault.entries.keys.toSet())
        store.removeLeftBehind()
        assertTrue(vault.entries.isEmpty())
    }

    /** The other clusters of a shared login keep it, with its secret and their own consent. */
    @Test
    fun aFailedClusterTakesOnlyItsOwnConsentFromASharedLogin() = runTest {
        identities.save(dex)
        vault.entries[dexSecret] = secret
        val pinned = ServerBinding(lab.endpoint.origin, CaFingerprint("ab".repeat(32)))
        consent.allow(dex.id, pinned)
        val store = store(
            saving {
                clusters.save(it)
                error("disk full")
            },
        )
        for (binding in listOf(ServerBinding(oidc.endpoint.origin), ServerBinding(lab.endpoint.origin))) {
            assertIs<Outcome.Failure>(store.store(oidc, emptyMap(), ClusterStore.Login.Shared(dex.id, binding)))
            assertEquals(setOf(pinned), consent.allowed(dex.id))
        }
        assertEquals(dex, identities[dex.id])
        assertEquals(setOf(dexSecret), vault.entries.keys.toSet())
    }

    /** The vault file cannot be written a second time, or the process ended between the parts: the next unlock cleans. */
    @Test
    fun whatCouldNotBeTakenBackGoesWithTheNextSweepAndNothingElseDoes() = runTest {
        var stuck = true
        val sticky = object : CredentialVault by vault {
            override suspend fun delete(ref: VaultRef) = if (stuck) error("disk full") else vault.delete(ref)
        }
        val store = store(saving { if (it == oidc) clusters.save(it) else error("disk full") }, vault = sticky)
        assertEquals(Outcome.Success(Unit), store.store(oidc, mapOf(dexSecret to secret), newLogin))
        assertIs<Outcome.Failure>(store.store(lab, mapOf(labToken to secret)))
        val gone = VaultRef.forIdentity(IdentityId("gone"), VaultRef.Purpose.OIDC_TOKENS)
        val foreign = listOf("something/else", "cluster/lab/other", "other/lab/token").map(::VaultRef)
        (foreign + gone).forEach { vault.entries[it] = secret }
        store.removeLeftBehind()
        assertEquals(setOf(dexSecret, labToken, gone) + foreign, vault.entries.keys.toSet())
        stuck = false
        store.removeLeftBehind()
        assertEquals(setOf(dexSecret) + foreign, vault.entries.keys.toSet())
    }

    /** Reading the consent fails once, and the database works again for what takes the cluster back. */
    @Test
    fun aConsentThatCannotBeReadIsNotTakenFromTheOtherCluster() = runTest {
        identities.save(dex)
        val pinned = ServerBinding(lab.endpoint.origin, CaFingerprint("ab".repeat(32)))
        consent.allow(dex.id, pinned)
        val unread = object : IdentityConsentStore by consent {
            override suspend fun allowed(identity: IdentityId): Set<ServerBinding> = error("busy")
        }
        val shared = ClusterStore.Login.Shared(dex.id, ServerBinding(lab.endpoint.origin))
        assertIs<Outcome.Failure>(store(consent = unread).store(oidc, emptyMap(), shared))
        assertEquals(setOf(pinned), consent.allowed(dex.id))
        assertTrue(clusters.clusters.value.isEmpty())
    }

    /** The user has not allowed the server yet: the cluster is stored, and the session gate asks. */
    @Test
    fun aSharedLoginWithoutAConsentAllowsNothing() = runTest {
        identities.save(dex)
        assertEquals(Outcome.Success(Unit), store().store(oidc, emptyMap(), ClusterStore.Login.Shared(dex.id, null)))
        assertEquals(oidc, clusters[oidc.id])
        assertTrue(consent.allowed(dex.id).isEmpty())
    }

    /** Spec, "OIDC session rules", rule 10, held under the lock: whatever a caller looked up before, there is no second one. */
    @Test
    fun aSecondLoginWithTheSameSettingsIsRefused() = runTest {
        identities.save(dex.copy(id = IdentityId("first"), issuer = "https://DEX.example.com:443/", scopes = emptyList()))
        assertIs<Outcome.Failure>(store().store(oidc, mapOf(dexSecret to secret), newLogin))
        assertEquals(setOf(IdentityId("first")), identities.identities.value.keys)
        assertTrue(clusters.clusters.value.isEmpty())
        assertTrue(vault.entries.isEmpty())

        val fromFile = ClusterStore.Login.New(dex.copy(origin = IdentityOrigin.IMPORTED_TOKENS), ServerBinding(oidc.endpoint.origin))
        assertEquals(Outcome.Success(Unit), store().store(oidc, emptyMap(), fromFile), "tokens from a file are apart")
    }

    /** The import knows no CA yet. The one the consent is bound to stays, or a server with another CA would get the login. */
    @Test
    fun sharingALoginForAServerItHasKeepsTheCaOfTheConsent() = runTest {
        identities.save(dex)
        val pinned = ServerBinding(oidc.endpoint.origin, CaFingerprint("ab".repeat(32)))
        consent.allow(dex.id, pinned)
        val shared = ClusterStore.Login.Shared(dex.id, ServerBinding(oidc.endpoint.origin))
        assertEquals(Outcome.Success(Unit), store().store(oidc, emptyMap(), shared))
        assertEquals(setOf(pinned), consent.allowed(dex.id))
    }

    /** A process that ended just before the cluster's row, or an import that 0.4.0 cancelled there. */
    @Test
    fun theSweepTakesAnIdentityNoClusterNamesWithItsSecrets() = runTest {
        identities.save(dex)
        consent.allow(dex.id, ServerBinding(lab.endpoint.origin))
        listOf(dexSecret, dexTokens).forEach { vault.entries[it] = secret }
        store().removeLeftBehind()
        assertTrue(identities.identities.value.isEmpty())
        assertTrue(consent.bindings.isEmpty())
        assertTrue(vault.entries.isEmpty())
    }

    /** The identity goes also when the vault has nothing of it, as a public client's that nobody logged in with. */
    @Test
    fun theSweepTakesAnIdentityWithoutSecretsToo() = runTest {
        identities.save(dex)
        store().removeLeftBehind()
        assertTrue(identities.identities.value.isEmpty())
    }

    /** An identity that a cluster names keeps its entries, also when its own row is lost. */
    @Test
    fun theSweepKeepsWhatAnIdentityOrAClusterUses() = runTest {
        identities.save(dex)
        clusters.save(oidc)
        val unnamed = IdentityId("row-lost")
        clusters.save(lab)
        clusters.save(Fixtures.cluster("other", name = "other", auth = AuthRef.Oidc(unnamed)))
        val used = setOf(labToken, dexSecret, dexTokens, VaultRef.forIdentity(unnamed, VaultRef.Purpose.OIDC_TOKENS))
        used.forEach { vault.entries[it] = secret }
        store().removeLeftBehind()
        assertEquals(used, vault.entries.keys.toSet())
    }

    /**
     * A damaged row reads as an unsupported login, but its identity column still names the login: the sweep goes by the column
     * (second review of import-whole, item A), so the login and its secrets stay for the row.
     */
    @Test
    fun theSweepKeepsTheIdentityARowNamesWhenTheRowReadsAsAnotherLogin() = runTest {
        identities.save(dex)
        clusters.save(oidc)
        listOf(dexSecret, dexTokens).forEach { vault.entries[it] = secret }
        val damaged = object : ClusterRepository by clusters {
            override fun observeAll(): Flow<List<ClusterConfig>> = clusters.observeAll().map { all ->
                all.map { it.copy(auth = AuthRef.Unsupported(UnsupportedAuth.AuthProvider("OIDX"))) }
            }
        }
        store(damaged).removeLeftBehind()
        assertEquals(dex, identities[dex.id])
        assertEquals(setOf(dexSecret, dexTokens), vault.entries.keys.toSet())
    }

    /** Back or a lock during the sweep does not stop it half way: what it began to remove goes all the way. */
    @Test
    fun aCancelledSweepStillRemovesWhatItBegan() = runTest {
        identities.save(dex)
        consent.allow(dex.id, ServerBinding(lab.endpoint.origin))
        listOf(dexSecret, dexTokens, labToken).forEach { vault.entries[it] = secret }
        val gate = CompletableDeferred<Unit>()
        val slow = object : IdentityRepository by identities {
            override suspend fun remove(id: IdentityId) {
                gate.await()
                identities.remove(id)
            }
        }
        val sweep = launch { store(identities = slow).removeLeftBehind() }
        runCurrent()
        sweep.cancel()
        gate.complete(Unit)
        sweep.join()
        assertTrue(identities.identities.value.isEmpty())
        assertTrue(consent.bindings.isEmpty())
        assertTrue(vault.entries.isEmpty())
    }

    /** Clusters or identities that cannot be read say nothing about the credentials: none is deleted, and nothing crashes. */
    @Test
    fun aDatabaseThatCannotBeReadDeletesNothing() = runTest {
        vault.entries[labToken] = secret
        vault.entries[dexTokens] = secret
        identities.save(dex)
        val noClusters = object : ClusterRepository by clusters {
            override fun observeAll(): Flow<List<ClusterConfig>> = flow { error("cannot open") }
        }
        val noIdentities = object : IdentityRepository by identities {
            override fun observeAll(): Flow<List<OidcIdentity>> = flow { error("cannot open") }
        }
        store(noClusters).removeLeftBehind()
        store(identities = noIdentities).removeLeftBehind()
        assertEquals(setOf(labToken, dexTokens), vault.entries.keys.toSet())
        assertEquals(dex, identities[dex.id])
    }

    /** An import from before the lock may still write its row while the next unlock sweeps. */
    @Test
    fun theSweepNeverTakesTheCredentialOfAnImportBetweenItsParts() = runTest {
        val saving = CompletableDeferred<Unit>()
        val store = store(
            saving {
                saving.await()
                clusters.save(it)
            },
        )
        launch { store.store(lab, mapOf(labToken to secret)) }
        runCurrent()
        assertEquals(setOf(labToken), vault.entries.keys.toSet(), "the first part")
        launch { store.removeLeftBehind() }
        runCurrent()
        saving.complete(Unit)
        runCurrent()
        assertEquals(setOf(labToken), vault.entries.keys.toSet())
        assertEquals(lab, clusters[lab.id])
    }

    /** A removal waits for an import that shares the login and has not written its row yet. */
    @Test
    fun aRemovalNeverTakesTheLoginOfAnImportBetweenItsParts() = runTest {
        identities.save(dex)
        clusters.save(oidc)
        val second = Fixtures.cluster("second", name = "second", auth = AuthRef.Oidc(dex.id))
        val saving = CompletableDeferred<Unit>()
        val store = store(
            saving {
                saving.await()
                clusters.save(it)
            },
        )
        launch { store.store(second, emptyMap(), ClusterStore.Login.Shared(dex.id, ServerBinding(second.endpoint.origin))) }
        runCurrent()
        launch { assertEquals(Outcome.Success(false), store.remove(oidc)) }
        runCurrent()
        saving.complete(Unit)
        runCurrent()
        assertEquals(setOf(second.id), clusters.clusters.value.keys)
        assertEquals(dex, identities[dex.id])
        assertEquals(setOf(second.endpoint.origin), consent.origins(dex.id))
    }

    /** A login or a refresh stores its tokens at any moment of the sweep, which holds no lock against them. */
    @Test
    fun theSweepNeverTakesTheTokensALoginStoresMeanwhile() = runTest {
        identities.save(dex)
        clusters.save(oidc)
        vault.entries[labToken] = secret
        val before = object : CredentialVault by vault {
            override suspend fun refs(): Set<VaultRef> = vault.refs().also { vault.put(dexTokens, secret) }
        }
        val after = object : CredentialVault by vault {
            override suspend fun refs(): Set<VaultRef> {
                vault.put(dexTokens, secret)
                return vault.refs()
            }
        }
        for (login in listOf(before, after)) {
            vault.entries.remove(dexTokens)
            store(vault = login).removeLeftBehind()
            assertEquals(setOf(dexTokens), vault.entries.keys.toSet())
        }
    }

    /** The import of a login and the first tokens of it, at every moment of a sweep. */
    @Test
    fun theSweepNeverTakesALoginThatIsImportedMeanwhile() = runTest {
        for (sweepAt in 0..12) {
            for (importAt in 0..12) {
                clusters.remove(oidc.id)
                identities.remove(dex.id)
                vault.entries.clear()
                vault.entries[labToken] = secret
                val store = ClusterStore(Yielding.of(clusters), Yielding.of(identities), consent, Yielding.of(vault))
                launch {
                    repeat(sweepAt) { yield() }
                    store.removeLeftBehind()
                }
                launch {
                    repeat(importAt) { yield() }
                    store.store(oidc, mapOf(dexSecret to secret), newLogin)
                    vault.put(dexTokens, secret)
                }
                runCurrent()
                assertEquals(setOf(dexSecret, dexTokens), vault.entries.keys - labToken, "sweep at $sweepAt, import at $importAt")
                assertEquals(dex, identities[dex.id])
            }
        }
    }

    /** Stores that let another coroutine in before every call, as the real ones do. */
    private object Yielding {
        fun of(clusters: ClusterRepository) = object : ClusterRepository by clusters {
            override fun observeAll() = clusters.observeAll().onStart { yield() }

            override suspend fun save(config: ClusterConfig) = yield().also { clusters.save(config) }
        }

        fun of(identities: IdentityRepository) = object : IdentityRepository by identities {
            override fun observeAll() = identities.observeAll().onStart { yield() }

            override suspend fun save(identity: OidcIdentity) = yield().also { identities.save(identity) }
        }

        fun of(vault: CredentialVault) = object : CredentialVault by vault {
            override suspend fun put(ref: VaultRef, secret: VaultSecret): Outcome<Unit> = vault.put(ref, secret).also { yield() }

            override suspend fun refs(): Set<VaultRef> = yield().let { vault.refs() }
        }
    }
}
