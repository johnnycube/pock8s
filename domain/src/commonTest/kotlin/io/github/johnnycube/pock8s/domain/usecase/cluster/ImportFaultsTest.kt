package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.ImportDecision
import io.github.johnnycube.pock8s.domain.model.ImportResult
import io.github.johnnycube.pock8s.domain.model.ImportReview
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeconfigPreview
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.SecurityLog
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An import of five clusters, with a fault at each of its calls to a store in turn. Whatever the fault, after the sweep of
 * the next unlock every cluster has all it needs, nothing is left without one, and the login from before is as it was.
 */
class ImportFaultsTest {
    private enum class Fault { THROWS_BEFORE, THROWS_AFTER, DIES_BEFORE, DIES_AFTER, CANCELLED }

    /** The process ended: every later call fails too, and nothing catches it. */
    private class Died : Error("the process ended")

    /** The stores, whose call number [at] fails as [fault] says once [armed]. What they hold survives the process. */
    private class Stores(private val at: Int, private val fault: Fault) {
        val clusters = FakeClusterRepository()
        val identities = FakeIdentityRepository()
        val consent = FakeIdentityConsentStore()
        val vault = FakeCredentialVault()

        var armed = false
        var hit: String? = null
        lateinit var job: Job
        private var calls = 0
        private var dead = false

        private suspend fun <T> call(name: String, block: suspend () -> T): T {
            if (!armed) return block()
            if (dead) throw Died()
            val faulty = calls++ == at
            if (faulty) hit = name
            if (faulty && fault == Fault.THROWS_BEFORE) error("fault")
            if (faulty && fault == Fault.DIES_BEFORE) die()
            if (faulty && fault == Fault.CANCELLED) job.cancel()
            yield()
            val result = block()
            if (faulty && fault == Fault.THROWS_AFTER) error("fault")
            if (faulty && fault == Fault.DIES_AFTER) die()
            return result
        }

        private fun die(): Nothing {
            dead = true
            throw Died()
        }

        private val faultyClusters = object : ClusterRepository {
            override fun observeAll(): Flow<List<ClusterConfig>> =
                flow { emit(call("clusters.observeAll") { clusters.observeAll().first() }) }

            override suspend fun find(id: ClusterId) = call("clusters.find") { clusters.find(id) }

            override suspend fun save(config: ClusterConfig) = call("clusters.save") { clusters.save(config) }

            override suspend fun remove(id: ClusterId) = call("clusters.remove") { clusters.remove(id) }

            override suspend fun namedIdentities() = call("clusters.namedIdentities") { clusters.namedIdentities() }

            override suspend fun clustersNaming(identity: IdentityId) =
                call("clusters.clustersNaming") { clusters.clustersNaming(identity) }
        }
        private val faultyIdentities = object : IdentityRepository {
            override fun observeAll(): Flow<List<OidcIdentity>> =
                flow { emit(call("identities.observeAll") { identities.observeAll().first() }) }

            override suspend fun find(id: IdentityId) = call("identities.find") { identities.find(id) }

            override suspend fun save(identity: OidcIdentity) = call("identities.save") { identities.save(identity) }

            override suspend fun remove(id: IdentityId) = call("identities.remove") { identities.remove(id) }
        }
        private val faultyConsent = object : IdentityConsentStore {
            override suspend fun allowed(identity: IdentityId) = call("consent.allowed") { consent.allowed(identity) }

            override suspend fun allow(identity: IdentityId, binding: ServerBinding) =
                call("consent.allow") { consent.allow(identity, binding) }

            override suspend fun revoke(identity: IdentityId, origin: ServerOrigin) =
                call("consent.revoke") { consent.revoke(identity, origin) }

            override suspend fun removeAll(identity: IdentityId) = call("consent.removeAll") { consent.removeAll(identity) }
        }
        private val faultyVault = object : CredentialVault by vault {
            override suspend fun put(ref: VaultRef, secret: VaultSecret) = call("vault.put") { vault.put(ref, secret) }

            override suspend fun delete(ref: VaultRef) = call("vault.delete") { vault.delete(ref) }

            override suspend fun refs() = call("vault.refs") { vault.refs() }
        }
        private val faultyLog = object : SecurityLog by FakeSecurityLog() {
            override suspend fun record(event: SecurityEvent) = call("log.record") {}
        }

        fun import() = ImportKubeconfig(
            faultyClusters,
            faultyIdentities,
            faultyVault,
            ClusterStore(faultyClusters, faultyIdentities, faultyConsent, faultyVault),
            SequentialIds("c"),
            TestTime(),
            faultyLog,
        )

        /** What is wrong with what is stored now. */
        suspend fun problems(): List<String> = buildList {
            val stored = clusters.clusters.value.values
            val named = stored.mapNotNull { (it.auth as? AuthRef.Oidc)?.identity }.toSet()
            (identities.identities.value.keys - named).forEach { add("identity $it without a cluster") }
            val used = stored.flatMap { it.auth.vaultRefs } + named.flatMap { VaultRef.allOf(it) }
            (vault.entries.keys - used.toSet()).forEach { add("$it without an owner") }
            for (cluster in stored) {
                cluster.auth.vaultRefs.filter { it !in vault.entries }.forEach { add("${cluster.name} without $it") }
                val id = (cluster.auth as? AuthRef.Oidc)?.identity ?: continue
                if (identities[id] == null) add("${cluster.name} without its identity")
                val clientSecret = VaultRef.forIdentity(id, VaultRef.Purpose.CLIENT_SECRET)
                if (clientSecret !in vault.entries) add("${cluster.name} without its client secret")
                if (cluster.endpoint.origin !in consent.origins(id)) add("${cluster.name} without its consent")
            }
        }
    }

    private val old = IdentityId("old")
    private val kept = Fixtures.cluster("kept", "kept", endpoint = Fixtures.endpoint("https://kept.example"), auth = AuthRef.Oidc(old))
    private val keptConsent = ServerBinding(kept.endpoint.origin, CaFingerprint("ab".repeat(32)))
    private val keptSecrets = setOf(VaultRef.Purpose.CLIENT_SECRET, VaultRef.Purpose.OIDC_TOKENS).map { VaultRef.forIdentity(old, it) }

    private fun login(name: String, server: String = "https://$name.example"): ContextPreview = Fixtures.oidcContext(name, server)
        .copy(credential = ImportedCredential.Oidc(clientSecret = SecretValue("s"), refreshToken = null, idToken = null))

    private fun withTokens(name: String): ContextPreview = login(name).let {
        it.copy(
            auth = (it.auth as AuthPreview.Oidc).copy(hasEmbeddedTokens = true),
            credential = ImportedCredential.Oidc(SecretValue("s"), SecretValue("r"), SecretValue("i")),
        )
    }

    /** A token, a login, the same login for the server of [kept] and for another, and a login with tokens of its own. */
    private val contexts = listOf(
        Fixtures.tokenContext("t"),
        login("a"),
        login("same", "https://kept.example"),
        login("b"),
        withTokens("e"),
    )

    private suspend fun Stores.storeLoginFromBefore() {
        val auth = login("a").auth as AuthPreview.Oidc
        identities.save(OidcIdentity(old, auth.issuer, auth.clientId, auth.scopes, hasClientSecret = true))
        keptSecrets.forEach { vault.entries[it] = VaultSecret.ClientSecret(SecretValue("s")) }
        clusters.save(kept)
        consent.allow(old, keptConsent)
    }

    private suspend fun Stores.review(): ImportReview {
        val reader = FakeKubeconfigReader(Outcome.Success(KubeconfigPreview(contexts)))
        return (PreviewKubeconfig(reader, clusters, identities)(KubeconfigSource(SecretValue("x"))) as Outcome.Success).value
    }

    private suspend fun TestScope.runImport(stores: Stores): ImportResult? {
        val review = stores.review()
        val decisions = contexts.map {
            ImportDecision(it.contextName, it.contextName, "C" + it.contextName.take(3).uppercase(), Environment.LAB, emptySet(), true)
        }
        stores.armed = true
        var outcome: Outcome<ImportResult>? = null
        stores.job = launch(start = CoroutineStart.LAZY) {
            try {
                outcome = stores.import()(review, decisions)
            } catch (_: Died) {
                // Nothing is told to a process that is gone.
            }
        }
        stores.job.join()
        stores.armed = false
        return (outcome as? Outcome.Success)?.value
    }

    @Test
    fun noFaultLeavesHalfACluster() = runTest {
        val hits = mutableSetOf<String>()
        for (loginFromBefore in listOf(false, true)) {
            for (fault in Fault.entries) {
                var at = 0
                while (true) {
                    val stores = Stores(at, fault)
                    if (loginFromBefore) stores.storeLoginFromBefore()
                    val result = runImport(stores)
                    val hit = stores.hit ?: break
                    hits += hit
                    val where = "$fault at call $at, $hit, with a login from before: $loginFromBefore"
                    ClusterStore(stores.clusters, stores.identities, stores.consent, stores.vault).removeLeftBehind()
                    assertEquals(emptyList(), stores.problems(), where)
                    val reported = result?.imported.orEmpty()
                    assertTrue(reported.all { stores.clusters[it] != null }, "a cluster that is reported is there, $where")
                    if (loginFromBefore) {
                        assertTrue(stores.vault.entries.keys.containsAll(keptSecrets), where)
                        assertTrue(keptConsent in stores.consent.allowed(old), where)
                        assertEquals(kept, stores.clusters[kept.id], where)
                    }
                    at++
                }
            }
        }
        assertTrue(hits.containsAll(listOf("vault.put", "identities.save", "consent.allowed", "clusters.save", "log.record")), "$hits")
    }
}
