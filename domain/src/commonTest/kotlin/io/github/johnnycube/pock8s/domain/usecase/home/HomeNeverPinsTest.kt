package io.github.johnnycube.pock8s.domain.usecase.home

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.SessionPolicy
import io.github.johnnycube.pock8s.domain.model.SummaryPolicy
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSummaryStore
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Owner decision, 22 December 2026: a CA is trusted only on the server trust screen, never silently. Home reads through
 * the real [DefaultClusterSessions], so a cluster with verified TLS and no pin is "Not trusted yet" without any contact.
 */
class HomeNeverPinsTest {
    private val pin = CaFingerprint("aa".repeat(32))
    private val identity = IdentityId("ops")
    private val time = TestTime()
    private val factory = FakeClusterSessionFactory()
    private val clusters = FakeClusterRepository()
    private val consent = FakeIdentityConsentStore()
    private val store = FakeClusterSummaryStore()
    private val sessions = DefaultClusterSessions(
        factory,
        clusters,
        consent,
        FakeCredentialVault(),
        time,
        CheckLocalNetwork(FakeLocalNetworkAccess()),
        SessionPolicy(3, 5.minutes),
    )
    private val refresh = RefreshClusterSummaries(
        sessions,
        clusters,
        FakeNavigationStateStore(),
        store,
        time,
        time,
        SummaryPolicy(reachTimeout = 4.seconds, readTimeout = 8.seconds, pageLimit = 500, maxAttention = 50, parallelReads = 2),
    )

    private suspend fun add(id: String, pinned: Boolean, oidc: Boolean = false): ClusterConfig {
        val endpoint = Fixtures.endpoint("https://$id.example.com:6443").let { if (pinned) it.withPin(pin) else it }
        val base = Fixtures.cluster(id = id, name = id, endpoint = endpoint)
        val config = if (oidc) base.copy(auth = AuthRef.Oidc(identity)) else base
        clusters.save(config)
        // An OIDC identity allowed on this server before its CA was known: the first pin would bind the consent to it.
        if (oidc) consent.allow(identity, ServerBinding(config.endpoint.origin))
        return config
    }

    private suspend fun assertUntouched(unpinned: List<ClusterConfig>, consentBefore: Set<ServerBinding>) {
        unpinned.forEach { assertEquals(it, clusters[it.id], "no pin saved for ${it.id.value}") }
        assertEquals(consentBefore, consent.allowed(identity), "the consent is as it was")
        assertTrue(unpinned.none { config -> factory.configs.any { it.id == config.id } }, "no session built")
        assertTrue(unpinned.none { it.id in store.summaries.value.keys }, "nothing kept")
    }

    @Test
    fun homeOnAnUnpinnedClusterContactsNothingAndSaysNotTrustedYet() = runTest {
        val new = add("new", pinned = false, oidc = true)
        val before = consent.allowed(identity)

        val result = refresh(listOf(new.id)).toList().single()

        assertEquals(Outcome.Failure(KubeFailure.TlsUntrusted(notPinnedYet = true)), result.outcome)
        assertUntouched(listOf(new), before)
    }

    @Test
    fun aRefreshOfAllClustersPinsNoneOfTheUnpinnedOnesAndReadsThePinnedOne() = runTest {
        val unpinned = listOf(add("new", pinned = false, oidc = true), add("other", pinned = false), add("third", pinned = false))
        val lab = add("lab", pinned = true)
        val before = consent.allowed(identity)

        val results = refresh((unpinned + lab).map(ClusterConfig::id)).toList().associate { it.cluster to it.outcome }

        unpinned.forEach {
            assertEquals(Outcome.Failure(KubeFailure.TlsUntrusted(notPinnedYet = true)), results[it.id], it.id.value)
        }
        assertIs<Outcome.Success<*>>(results[lab.id], "a pinned cluster is read as before")
        assertEquals(listOf(lab.id), factory.configs.map { it.id }.distinct())
        assertUntouched(unpinned, before)
        assertEquals(setOf(ClusterId("lab")), store.summaries.value.keys)
    }
}
