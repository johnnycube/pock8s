package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterOpenMatch
import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class FindClustersByServerTest {
    private val viewer =
        Fixtures.cluster(id = "viewer", name = "cluster viewer", code = "CV", endpoint = Fixtures.endpoint("https://k8s.example:6443"))
    private val admin =
        Fixtures.cluster(id = "admin", name = "cluster admin", code = "CA", endpoint = Fixtures.endpoint("https://K8S.Example.:6443/"))
    private val web = Fixtures.cluster(id = "web", name = "web", code = "WEB", endpoint = Fixtures.endpoint("https://web.example"))
    private val v6 = Fixtures.cluster(id = "v6", name = "v6", code = "V6", endpoint = Fixtures.endpoint("https://[fd00:0:0:0::1]:6443"))
    private val proxied = Fixtures.cluster(
        id = "proxy",
        name = "proxied",
        code = "PRX",
        endpoint = Fixtures.endpoint("https://rancher.example/k8s/clusters/c-1"),
    )
    private val plain = Fixtures.cluster(
        id = "plain",
        name = "plain",
        code = "PLN",
        endpoint = Fixtures.endpoint("http://plain.example:8080", TlsMode.PlainHttp(Instant.parse("2026-12-01T00:00:00Z"))),
    )

    private fun find(vararg clusters: ClusterConfig) = FindClustersByServer(FakeClusterRepository(clusters.toList()))

    private fun request(vararg servers: String?) = OpenClusterRequest.of(servers.toList())

    @Test
    fun oneMatchOpens() = runTest {
        val find = find(viewer, web, v6)
        assertEquals(ClusterOpenMatch.One(viewer), find(request("https://k8s.example:6443")))
        assertEquals(ClusterOpenMatch.One(viewer), find(request("https://K8s.Example.:6443/")))
        assertEquals(ClusterOpenMatch.One(web), find(request("https://web.example:443")), "a missing port is 443 on both sides")
        assertEquals(ClusterOpenMatch.One(v6), find(request("https://[FD00::0001]:6443")), "IPv6 by value")
    }

    @Test
    fun twoRegistrationsOfOneServerGiveTheChoice() = runTest {
        val match = find(viewer, web, admin)(request("https://k8s.example:6443"))
        // In the order of the cluster list, as Home shows them.
        assertEquals(ClusterOpenMatch.Several(request("https://k8s.example:6443").servers, listOf(admin, viewer)), match)
    }

    @Test
    fun aBasePathIsNeverOpenedWithoutAChoice() = runTest {
        val match = find(viewer, proxied)(request("https://rancher.example"))
        assertEquals(ClusterOpenMatch.Several(request("https://rancher.example").servers, listOf(proxied)), match)
    }

    @Test
    fun noneNamesTheServersAndNothingElse() = runTest {
        val find = find(viewer, web, plain)
        val servers = listOf("https://k8s.example", "https://k8s.example:443", "https://other.example:6443", "https://plain.example:8080")
        for (server in servers) {
            assertEquals(ClusterOpenMatch.None(request(server).servers), find(request(server)), server)
        }
    }

    @Test
    fun httpNeverMatches() = runTest {
        assertEquals(ClusterOpenMatch.NothingAsked, find(plain)(request("http://plain.example:8080")), "refused before it is compared")
        val plainRequest = request("https://plain.example:8080")
        assertEquals(ClusterOpenMatch.None(plainRequest.servers), find(plain)(plainRequest))
    }

    @Test
    fun noValidServerOnlyOpensTheApp() = runTest {
        val find = find(viewer)
        assertEquals(ClusterOpenMatch.NothingAsked, find(request()))
        assertEquals(ClusterOpenMatch.NothingAsked, find(request(null, "http://k8s.example:6443", "https://user@k8s.example:6443")))
    }

    @Test
    fun severalServersFindEveryClusterOnce() = runTest {
        val match = find(viewer, web, admin)(request("https://web.example", "https://k8s.example:6443", "https://web.example:443"))
        assertEquals(listOf(admin, viewer, web), (match as ClusterOpenMatch.Several).clusters)
    }

    /** The demo has no server: a request that names the one in its row finds what a request for an unknown server finds. */
    @Test
    fun theDemoIsNeverFound() = runTest {
        val demo = Fixtures.cluster(id = ClusterId.DEMO.value, name = "demo", code = "DEMO", endpoint = viewer.endpoint)
        val asked = request("https://k8s.example:6443")
        assertEquals(ClusterOpenMatch.None(asked.servers), find(demo)(asked))
        assertEquals(ClusterOpenMatch.One(viewer), find(demo, viewer)(asked), "a real cluster of the same address is the only one")
    }
}
