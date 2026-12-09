package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The server comparison of a ticket (M4-5): structural, through the parsed address, never as strings. */
class ConfirmedServerTest {
    private val SYSTEM = TlsMode.Verified(TrustRoots.System)

    private fun named(name: String) = TlsMode.Verified(TrustRoots.System, serverName = name)

    private fun server(url: String, tls: TlsMode = TlsMode.Verified(TrustRoots.System)): ConfirmedServer =
        ConfirmedServer.of(Fixtures.endpoint(url, tls))

    @Test
    fun theSameServerWrittenDifferentlyIsTheSame() {
        assertTrue(server("https://api.example").admits("https://API.example:443/", SYSTEM))
        assertTrue(server("https://API.example:443/").admits("https://api.example", SYSTEM))
        assertTrue(server("https://[::1]:6443").admits("https://[::1]:6443", SYSTEM))
        assertTrue(server("http://lab.local").admits("http://lab.local:80", SYSTEM))
        assertTrue(server("https://api.example/k8s/").admits("https://api.example:443/k8s", SYSTEM))
    }

    @Test
    fun anyOtherHostPortSchemeOrPathIsAnotherServer() {
        val confirmed = server("https://api.example:6443/k8s")
        listOf(
            "https://api.example.org:6443/k8s",
            "https://api.example:6444/k8s",
            "http://api.example:6443/k8s",
            "https://api.example:6443",
            "https://api.example:6443/other",
            "https://[::1]:6443/k8s",
            "not a url",
            "",
        ).forEach { assertFalse(confirmed.admits(it, SYSTEM), it) }
    }

    @Test
    fun theConfiguredTlsServerNameCountsAddedOrChanged() {
        val named = server("https://10.0.0.1:6443", TlsMode.Verified(TrustRoots.System, serverName = "API.internal"))
        assertTrue(named.admits("https://10.0.0.1:6443", named("api.internal")))
        assertTrue(named.admits("https://10.0.0.1:6443", named("Api.Internal")))
        assertFalse(named.admits("https://10.0.0.1:6443", SYSTEM))
        assertFalse(named.admits("https://10.0.0.1:6443", named("other.internal")))
        assertFalse(server("https://10.0.0.1:6443").admits("https://10.0.0.1:6443", named("api.internal")))
        // Without verification there is no configured name to compare.
        val skipped = server("https://10.0.0.1:6443", TlsMode.InsecureSkipVerify(Instant.fromEpochSeconds(0)))
        assertTrue(skipped.admits("https://10.0.0.1:6443", TlsMode.InsecureSkipVerify(Instant.fromEpochSeconds(9))))
        assertFalse(skipped.admits("https://10.0.0.1:6443", SYSTEM))
    }

    @Test
    fun aStoredServerThatDoesNotParseAdmitsNothing() {
        val broken = ConfirmedServer.of(Endpoint(Fixtures.endpoint().server.copy(basePath = "/a/../b"), TlsMode.Verified(TrustRoots.System)))
        assertFalse(broken.admits("https://lab.example.com:6443/a/../b", SYSTEM))
        assertFalse(ConfirmedServer.NOWHERE.admits("https://lab.example.com:6443", SYSTEM))
    }

    /** M4-5 A2 review L8: the trust counts too, so one URL registered with another CA or without verification differs. */
    @Test
    fun anotherTrustIsAnotherServer() {
        val ca = TlsMode.Verified(TrustRoots.CustomCa("-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n"))
        val withCa = server("https://10.0.0.1:6443", ca)
        val crlf = TlsMode.Verified(TrustRoots.CustomCa("-----BEGIN CERTIFICATE-----\r\nAAAA\r\n-----END CERTIFICATE-----"))
        assertTrue(withCa.admits("https://10.0.0.1:6443", crlf))
        assertTrue(withCa.admits("https://10.0.0.1:6443", ca.copy(pin = CaFingerprint("ab".repeat(32)))), "a pin set later")
        val otherCa = "-----BEGIN CERTIFICATE-----\nBBBB\n-----END CERTIFICATE-----\n"
        assertFalse(withCa.admits("https://10.0.0.1:6443", TlsMode.Verified(TrustRoots.CustomCa(otherCa))))
        assertFalse(withCa.admits("https://10.0.0.1:6443", SYSTEM))
        assertFalse(withCa.admits("https://10.0.0.1:6443", TlsMode.InsecureSkipVerify(Instant.fromEpochSeconds(0))))
        assertFalse(server("https://10.0.0.1:6443").admits("https://10.0.0.1:6443", ca))
        assertFalse(server("http://10.0.0.1:6443", TlsMode.PlainHttp(Instant.fromEpochSeconds(0))).admits("http://10.0.0.1:6443", SYSTEM))
    }
}
