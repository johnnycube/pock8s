package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.config.Kubeconfig
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterHits
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNames
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SearchPolicy
import io.github.johnnycube.pock8s.domain.model.SearchStatus
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.LiveClusterGuard
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import io.github.johnnycube.pock8s.domain.usecase.search.SearchAcrossClusters
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Backlog M7-2, the acceptance test for real: "Object found across three clusters". Three throwaway k3d clusters, named
 * by `POCK8S_IT_SEARCH_KUBECONFIGS` (three kubeconfig files, comma separated, each with one context that
 * [LiveClusterGuard] takes;
 * skipped when unset), each holding a ConfigMap `needle-<n>`, are searched through the real session gate and gateway, as
 * a service account bound to the `view` ClusterRole. Beside them:
 *
 * - `nobody`: the third cluster as a service account without any binding: every list refused, "No permission".
 * - `closed`: a port nothing listens on: "Not reachable", given up at once.
 * - `unpinned`: the second cluster's server, never pinned: "Not trusted yet", and its CA stays unpinned.
 * - `oidc`: the first cluster's server for an OIDC identity that is allowed there but has never logged in: "Sign in".
 *   No browser opens ([FakeLoginBrowser] stays untouched), and no session is created for it.
 *
 * A live session on the first cluster is the user's: the search borrows it and leaves it as it was. Everything the
 * test makes is labelled for [KubectlAdmin.sweep] and swept at the start and the end.
 */
class LiveSearchTest {
    private val paths = System.getenv("POCK8S_IT_SEARCH_KUBECONFIGS").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    private val namespace = "pock8s-it-search"
    private val suite = KubectlAdmin.suiteOf(namespace)
    private val vault = FakeCredentialVault()
    private val identities = FakeIdentityRepository()
    private val consent = FakeIdentityConsentStore()
    private val browser = FakeLoginBrowser()
    private val clusters = FakeClusterRepository()
    private val gateway = KubeGateway.create(
        GatewayPorts(vault, identities, consent, clusters, browser),
        clientKeys = { _ -> Outcome.Failure(KubeFailure.Unexpected("no client key")) },
        channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
        masking = KubeFixtures.editMasking(),
        reveals = TestWriteAuthority().secretReveals,
    )
    private val sessions = DefaultClusterSessions(
        gateway.sessionFactory,
        clusters,
        consent,
        vault,
        TimeSource.Monotonic,
        CheckLocalNetwork(FakeLocalNetworkAccess()),
    )
    private val policy = SearchPolicy.Default
    private val search = SearchAcrossClusters(sessions, clusters, FakeNavigationStateStore(), TimeSource.Monotonic, policy)
    private val admins = mutableListOf<KubectlAdmin>()

    @AfterTest
    fun tearDown() {
        runBlocking {
            admins.forEach { it.sweep(suite) }
            sessions.disposeAll()
            gateway.close()
        }
    }

    @Test
    fun anObjectIsFoundAcrossThreeClustersAndNoQuestionIsAsked() = runBlocking<Unit> {
        assumeTrue("POCK8S_IT_SEARCH_KUBECONFIGS names no three kubeconfigs", paths.size == 3)
        val contexts = paths.map { path -> contextOf(path) }
        contexts.forEachIndexed { index, (path, context) ->
            admins += KubectlAdmin(path, context.contextName).also { setUp(it, index + 1) }
        }
        val endpoints = contexts.map { (_, context) -> pinnedEndpoint(context) }

        val found = endpoints.mapIndexed { index, endpoint ->
            save("search-${index + 1}", endpoint, token("search-${index + 1}", admins[index].token(namespace, "searcher")))
        }
        val nobody = save("nobody", endpoints[2], token("nobody", admins[2].token(namespace, "nobody")))
        val closedPort = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val closed = save("closed", away(closedPort, endpoints[0]), token("closed", "not-a-token"))
        val identity = OidcIdentity(IdentityId("never-logged-in"), "https://login.invalid/realms/ops", "kubernetes", listOf("openid"))
        identities.save(identity)
        val oidcPin = requireNotNull(endpoints[0].pin)
        consent.allow(identity.id, ServerBinding(endpoints[0].origin, oidcPin))
        val oidc = save("oidc", endpoints[0], AuthRef.Oidc(identity.id))
        // The second server as a new registration that has never been pinned: the search must not pin it.
        val unpinned = save("unpinned", endpoints[1].withPin(null), token("unpinned", "not-sent"))
        val working = (sessions.open(found[0].id) as Outcome.Success).value

        val started = TimeSource.Monotonic.markNow()
        val emissions = mutableListOf<List<ClusterNames>>()
        withTimeout(60.seconds) { search().collect { emissions += it } }
        val took = started.elapsedNow()
        val rows = emissions.last().associate { names -> names.cluster to ClusterHits.of(names, "needle", policy.kinds, policy.maxHits) }
        println(
            "LiveSearchTest: took $took; " + emissions.last().joinToString { names ->
                val count = (names as? ClusterNames.Ready)?.names?.size
                "${names.cluster.value}=${rows.getValue(names.cluster).status}${count?.let { " ($it names)" }.orEmpty()}"
            },
        )

        found.forEachIndexed { index, cluster ->
            val row = rows.getValue(cluster.id)
            assertEquals(listOf(ObjectRef(GroupKind.CONFIG_MAP, namespace, "needle-${index + 1}")), row.hits, cluster.name)
            // `view` lists neither Secrets nor Nodes: the row says the search was partial, never that it saw everything.
            assertEquals(SearchStatus.PARTIAL, row.status, cluster.name)
        }
        assertEquals(SearchStatus.FORBIDDEN, rows.getValue(nobody.id).status)
        assertEquals(SearchStatus.UNREACHABLE, rows.getValue(closed.id).status)
        val signIn = rows.getValue(oidc.id)
        assertEquals(SearchStatus.SIGN_IN, signIn.status, "${signIn.failure}")
        assertTrue(browser.opened.isEmpty(), "no login page was opened")
        assertEquals(SearchStatus.NOT_TRUSTED_YET, rows.getValue(unpinned.id).status)
        assertEquals(null, clusters.find(unpinned.id)?.endpoint?.pin, "the search pinned no CA")
        // Opening it pins nothing either: only the trust screen does (owner decision of 22 December 2026).
        assertEquals(Outcome.Failure(KubeFailure.TlsUntrusted(notPinnedYet = true)), sessions.open(unpinned.id))
        assertEquals(null, clusters.find(unpinned.id)?.endpoint?.pin, "the open pinned no CA")

        // The live session the user works in was borrowed, not replaced, and nothing else became live.
        assertEquals(listOf(found[0].id), sessions.live.value.map { it.clusterId })
        assertSame(working, sessions.live.value.single())
        assertTrue(emissions.first().first() is ClusterNames.Searching, "the live cluster is asked first")
        assertTrue(took < 30.seconds, "took $took")
    }

    private suspend fun setUp(admin: KubectlAdmin, index: Int) {
        admin.sweep(suite)
        val label = KubectlAdmin.itLabel(suite)
        admin.applyAny("""{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace","labels":{$label}}}""")
        for (account in listOf("searcher", "nobody")) {
            admin.applyAny(
                """{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"$account","namespace":"$namespace"}}""",
            )
        }
        admin.applyAny(
            """{"apiVersion":"rbac.authorization.k8s.io/v1","kind":"ClusterRoleBinding",
                "metadata":{"name":"$namespace-view","labels":{$label}},
                "roleRef":{"apiGroup":"rbac.authorization.k8s.io","kind":"ClusterRole","name":"view"},
                "subjects":[{"kind":"ServiceAccount","name":"searcher","namespace":"$namespace"}]}""",
        )
        admin.applyAny(
            """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"needle-$index","namespace":"$namespace"},"data":{"a":"b"}}""",
        )
        admin.applyAny(
            """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"needle-secret-$index","namespace":"$namespace"},
                "stringData":{"value":"not for the search"}}""",
        )
    }

    private fun token(id: String, value: String): AuthRef.Token {
        val ref = VaultRef.forCluster(ClusterId(id), VaultRef.Purpose.TOKEN)
        vault.entries[ref] = VaultSecret.BearerToken(SecretValue(value))
        return AuthRef.Token(ref)
    }

    private suspend fun save(id: String, endpoint: Endpoint, auth: AuthRef): ClusterConfig =
        Fixtures.cluster(id = id, name = id, endpoint = endpoint, auth = auth).also { clusters.save(it) }

    private fun away(port: Int, like: Endpoint): Endpoint {
        val address = (ServerAddress.parse("https://127.0.0.1:$port") as ServerAddress.Parsed.Valid).address
        return Endpoint(address, like.tls).withPin(like.pin)
    }

    private suspend fun contextOf(path: String): Pair<String, ContextPreview> {
        // The file's one context, whose name the guard then judges with the rest of the file before anything is sent.
        val named =
            checkNotNull(Kubeconfig.fromYaml(LiveClusterGuard.text(path)).contexts.singleOrNull()) { "each kubeconfig has one context" }
        val read = gateway.kubeconfigReader.read(KubeconfigSource(SecretValue(KubectlAdmin.taken(path, named.name))))
        val context = (read as Outcome.Success).value.contexts.single()
        return path to context
    }

    /** The guard takes a loopback server only; 127.0.0.1 is the one in the certificate k3d makes. */
    private suspend fun pinnedEndpoint(context: ContextPreview): Endpoint {
        val address = requireNotNull(context.serverAddress)
        val local = (ServerAddress.parse("https://127.0.0.1:${address.origin.port}") as ServerAddress.Parsed.Valid).address
        val endpoint = Endpoint(local, TlsMode.Verified(TrustRoots.CustomCa(requireNotNull(context.tls.caPem))))
        return when (val result = gateway.connectionProbe.probe(endpoint)) {
            is Outcome.Success -> endpoint.withPin(result.value.caFingerprint)
            is Outcome.Failure -> fail("probe failed: ${result.failure}")
        }
    }
}
