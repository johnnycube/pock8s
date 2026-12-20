package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The server comparison of a ticket (M4-5): structural, through the parsed address, never as strings, against what
 * kube-kmp's `OutgoingWrite` reports for an attempt: the client's base URL and its configured TLS server name.
 */
class ConfirmedServerTest {
    private fun server(url: String, tls: TlsMode = TlsMode.Verified(TrustRoots.System)): ConfirmedServer =
        ConfirmedServer.of(Fixtures.endpoint(url, tls))

    @Test
    fun theSameServerWrittenDifferentlyIsTheSame() {
        assertTrue(server("https://api.example").admits("https://API.example:443/", null))
        assertTrue(server("https://API.example:443/").admits("https://api.example", null))
        assertTrue(server("https://[::1]:6443").admits("https://[::1]:6443", null))
        assertTrue(server("http://lab.local").admits("http://lab.local:80", null))
        assertTrue(server("https://api.example/k8s/").admits("https://api.example:443/k8s", null))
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
        ).forEach { assertFalse(confirmed.admits(it, null), it) }
    }

    @Test
    fun theConfiguredTlsServerNameCountsAddedOrChanged() {
        val named = server("https://10.0.0.1:6443", TlsMode.Verified(TrustRoots.System, serverName = "API.internal"))
        assertTrue(named.admits("https://10.0.0.1:6443", "api.internal"))
        assertTrue(named.admits("https://10.0.0.1:6443", "Api.Internal"))
        assertFalse(named.admits("https://10.0.0.1:6443", null))
        assertFalse(named.admits("https://10.0.0.1:6443", "other.internal"))
        assertFalse(server("https://10.0.0.1:6443").admits("https://10.0.0.1:6443", "api.internal"))
        // Without verification there is no configured name: the library reports none, and one it reported would differ.
        val skipped = server("https://10.0.0.1:6443", TlsMode.InsecureSkipVerify(Instant.fromEpochSeconds(0)))
        assertTrue(skipped.admits("https://10.0.0.1:6443", null))
        assertFalse(skipped.admits("https://10.0.0.1:6443", "api.internal"))
    }

    @Test
    fun aStoredServerThatDoesNotParseAdmitsNothing() {
        val broken = ConfirmedServer.of(
            Endpoint(Fixtures.endpoint().server.copy(basePath = "/a/../b"), TlsMode.Verified(TrustRoots.System)),
        )
        assertFalse(broken.admits("https://lab.example.com:6443/a/../b", null))
        assertFalse(ConfirmedServer.NOWHERE.admits("https://lab.example.com:6443", null))
    }

    /**
     * The trust is part of the confirmed value, so an edit of it between the confirmation and the send refuses the
     * redemption (M4-5 A2 review L8). [ConfirmedServer.admits] compares the address only: the write channel compares
     * the trust with what kube-kmp reports per attempt, from the CA data the value carries ([ConfirmedServer.trust]).
     * One URL registered twice with another CA is one server, and both get the stricter friction ([sameServer]).
     */
    @Test
    fun theTrustIsPartOfTheValueAndCarriesTheCaData() {
        val pem = "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n"
        val ca = TlsMode.Verified(TrustRoots.CustomCa(pem))
        val crlf = TlsMode.Verified(TrustRoots.CustomCa("-----BEGIN CERTIFICATE-----\r\nAAAA\r\n-----END CERTIFICATE-----"))
        val otherCa = TlsMode.Verified(TrustRoots.CustomCa("-----BEGIN CERTIFICATE-----\nBBBB\n-----END CERTIFICATE-----\n"))
        val withCa = server("https://10.0.0.1:6443", ca)
        assertEquals(withCa, server("https://10.0.0.1:6443", crlf), "whitespace is no other trust")
        assertNotEquals(withCa, server("https://10.0.0.1:6443", otherCa))
        assertNotEquals(withCa, server("https://10.0.0.1:6443"))
        assertNotEquals(withCa, server("https://10.0.0.1:6443", TlsMode.InsecureSkipVerify(Instant.fromEpochSeconds(0))))
        assertTrue(withCa.admits("https://10.0.0.1:6443", null))
        assertEquals(pem, (withCa.trust as ConfirmedTrust.CustomCa).pemBundle, "the stored PEM, for the channel to hash")
        assertEquals(ConfirmedTrust.SystemRoots, server("https://10.0.0.1:6443").trust)
        val skipped = server("https://10.0.0.1:6443", TlsMode.InsecureSkipVerify(Instant.fromEpochSeconds(0)))
        assertEquals(ConfirmedTrust.InsecureSkipVerify, skipped.trust)
        assertEquals(ConfirmedTrust.PlainHttp, server("http://10.0.0.1:8080", TlsMode.PlainHttp(Instant.fromEpochSeconds(0))).trust)
        assertEquals(null, ConfirmedServer.NOWHERE.trust)
        assertFalse("AAAA" in withCa.toString() || "AAAA" in withCa.trust.toString(), "the CA data is never printed")
    }

    /** What "the same server" is for the strictest friction. */
    @Test
    fun sameServerIsTheParsedAddressWhateverTheTrust() {
        val ca = TlsMode.Verified(TrustRoots.CustomCa("-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n"))
        assertTrue(server("https://API.example:443/").sameServer(server("https://api.example", ca)))
        assertTrue(
            server(
                "https://10.0.0.1:6443",
                TlsMode.Verified(TrustRoots.System, serverName = "a"),
            ).sameServer(server("https://10.0.0.1:6443")),
        )
        assertFalse(server("https://api.example").sameServer(server("https://api.example:6443")))
        assertFalse(server("https://api.example/k8s").sameServer(server("https://api.example")))
        assertFalse(ConfirmedServer.NOWHERE.sameServer(ConfirmedServer.NOWHERE))
    }
}
