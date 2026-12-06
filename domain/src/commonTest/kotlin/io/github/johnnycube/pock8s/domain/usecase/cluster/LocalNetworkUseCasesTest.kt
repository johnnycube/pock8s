package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun origin(host: String) = ServerOrigin(ServerScheme.HTTPS, host, 6443)

class CheckLocalNetworkTest {
    private val access = FakeLocalNetworkAccess(LocalNetworkPermission.NOT_ASKED)
    private val check = CheckLocalNetwork(access)

    @Test
    fun aLanAddressIsDeniedWithThePermissionThatSaysWhatToDo() = runTest {
        val blocking = listOf(LocalNetworkPermission.NOT_ASKED, LocalNetworkPermission.DENIED, LocalNetworkPermission.DENIED_PERMANENTLY)
        for (permission in blocking) {
            access.permission = permission
            assertEquals(KubeFailure.LocalNetworkDenied(origin("192.168.10.100"), permission), check(origin("192.168.10.100")))
        }
    }

    @Test
    fun aLanAddressThatAVpnCarriesIsNotGated() = runTest {
        access.viaVpn += "192.168.10.100"
        assertNull(check(origin("192.168.10.100")))
    }

    @Test
    fun theFailureIsResolvedInPlaceNotByAScreen() {
        val denied = KubeFailure.LocalNetworkDenied(origin("10.0.2.2"), LocalNetworkPermission.NOT_ASKED)
        assertEquals(FailureResolution.LOCAL_NETWORK, denied.resolution)
        assertEquals(false, denied.isConnectivity)
    }

    @Test
    fun loopbackIsNeverGatedSoTheLoginRedirectWorks() = runTest {
        assertNull(check(origin("127.0.0.1")))
        assertNull(check(origin("localhost")))
        assertNull(check(origin("::1")))
        assertTrue(access.lookups.isEmpty())
    }

    @Test
    fun namesAndOtherAddressesAskThePlatform() = runTest {
        access.localNames += "k3s.home.arpa"
        assertEquals(LocalNetworkPermission.NOT_ASKED, check(origin("k3s.home.arpa"))?.permission)
        assertNull(check(origin("kube.example.com")))
        assertNull(check(origin("140.82.121.3")))
        assertEquals(listOf("k3s.home.arpa", "kube.example.com", "140.82.121.3"), access.lookups)
    }

    @Test
    fun mdnsNamesAreDenied() = runTest {
        assertEquals(origin("k3s.local"), check(origin("k3s.local"))?.server)
    }

    @Test
    fun withAccessOrWithoutTheGateNothingIsCheckedOrResolved() = runTest {
        for (permission in listOf(LocalNetworkPermission.GRANTED, LocalNetworkPermission.NOT_REQUIRED)) {
            access.permission = permission
            assertNull(check(origin("192.168.10.100")))
            assertNull(check(origin("k3s.home.arpa")))
        }
        assertTrue(access.lookups.isEmpty())
    }
}

class RequestLocalNetworkAccessTest {
    private val access = FakeLocalNetworkAccess(LocalNetworkPermission.NOT_ASKED)
    private val sessions = FakeClusterSessions()
    private val clusters = FakeClusterRepository()
    private val request = RequestLocalNetworkAccess(access, sessions, clusters)

    @Test
    fun theFirstTapShowsTheSystemDialog() = runTest {
        assertEquals(LocalNetworkPermission.GRANTED, request())
        assertEquals(1, access.requests)
        assertEquals(0, access.settingsOpened)
    }

    @Test
    fun aDenialCanBeAskedAgainAndReportsWhatFollows() = runTest {
        access.permission = LocalNetworkPermission.DENIED
        access.onRequest = LocalNetworkPermission.DENIED_PERMANENTLY
        assertEquals(LocalNetworkPermission.DENIED_PERMANENTLY, request())
        assertEquals(1, access.requests)
    }

    @Test
    fun afterDontAskAgainOnlyTheSettingsAreLeft() = runTest {
        access.permission = LocalNetworkPermission.DENIED_PERMANENTLY
        assertEquals(LocalNetworkPermission.GRANTED, request())
        assertEquals(0, access.requests)
        assertEquals(1, access.settingsOpened)
    }

    @Test
    fun withoutTheGateNothingIsShown() = runTest {
        access.permission = LocalNetworkPermission.NOT_REQUIRED
        assertEquals(LocalNetworkPermission.NOT_REQUIRED, request())
        assertEquals(0, access.requests + access.settingsOpened)
    }

    @Test
    fun theClustersTheGateRefusedOpenAgainAndLiveSessionsStay() = runTest {
        clusters.save(Fixtures.cluster(id = "lab", endpoint = Fixtures.endpoint("https://192.168.10.100:6443")))
        clusters.save(Fixtures.cluster(id = "cloud", endpoint = Fixtures.endpoint("https://kube.example.com:6443")))
        sessions.open(ClusterId("cloud"))
        request()
        assertEquals(listOf(ClusterId("lab")), sessions.renewed)
    }
}
