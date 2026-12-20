package io.github.johnnycube.pock8s.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What pock8s reads of another app's request to open a cluster (spec, "Open from another app"). Any app on the phone can
 * send one, so every entry is hostile until [RequestedServer.parse] has read it, and the registered side is read by the
 * same host rules.
 */
class OpenClusterRequestTest {
    private fun url(text: String): String? = RequestedServer.parse(text)?.url

    private fun address(server: String): ServerAddress = (ServerAddress.parse(server) as ServerAddress.Parsed.Valid).address

    /** What poctos sends (its `KubernetesServer.url`) reads back as itself. */
    @Test
    fun theSendersFormsReadBackAsThemselves() {
        for (sent in listOf(
            "https://10.64.4.2:6443",
            "https://k8s.example:6443",
            "https://k8s.example",
            "https://[fd00:64::2]:6443",
            "https://[fd00:64::2]",
            "https://xn--bcher-kva.example:6443",
        )) {
            assertEquals(sent, url(sent), sent)
        }
    }

    @Test
    fun aMissingPortIs443AsKubectlReadsIt() {
        assertEquals(RequestedServer.parse("https://k8s.example"), RequestedServer.parse("https://k8s.example:443"))
        assertEquals("https://k8s.example", url("https://k8s.example:443"))
        assertEquals(443, RequestedServer.parse("https://k8s.example")?.port)
        assertEquals(6443, RequestedServer.parse("https://k8s.example:6443")?.port)
    }

    @Test
    fun caseOneTrailingDotAndOneTrailingSlashAreNormalised() {
        assertEquals("https://k8s.example:6443", url("HTTPS://K8s.Example.:6443/"))
        assertEquals("https://k8s.example:6443", url("https://k8s.example:6443/"))
        assertEquals("https://[fd00::ab]:6443", url("https://[FD00::AB]:6443"))
        assertNull(url("https://k8s.example..:6443"))
        assertNull(url("https://k8s.example:6443//"))
        assertNull(url("https://10.0.0.1.:6443"), "an address has no trailing dot")
    }

    @Test
    fun ipv6IsReadByItsValue() {
        val canonical = "https://[fd00::1]:6443"
        for (spelling in listOf("https://[fd00:0:0:0:0:0:0:1]:6443", "https://[FD00::0001]:6443", "https://[fd00:0000::1]:6443")) {
            assertEquals(canonical, url(spelling), spelling)
        }
        assertEquals("https://[::ffff:a00:1]", url("https://[::ffff:10.0.0.1]"))
        assertEquals("https://[1:0:0:1::]", url("https://[1:0:0:1:0:0:0:0]"), "the longer run of zeros is the one left out")
        assertEquals("https://[1:2:3:4:5:6:7:8]", url("https://[1:2:3:4:5:6:7:8]"))
    }

    @Test
    fun onlyHttpsIsRead() {
        for (text in listOf(
            "http://k8s.example:6443", "HTTP://k8s.example", "ftp://k8s.example", "k8s.example:6443", "//k8s.example", "https:/k8s.example",
            "https:k8s.example", "httpss://k8s.example", " https://k8s.example", "https://", "https:///", "",
        )) {
            assertNull(url(text), text)
        }
    }

    @Test
    fun userInfoPathsQueriesAndFragmentsAreRefused() {
        for (text in listOf(
            "https://user@k8s.example", "https://user:pw@k8s.example:6443", "https://@k8s.example", "https://k8s.example:6443/api",
            "https://k8s.example/base/", "https://k8s.example:6443/?x=1", "https://k8s.example?x", "https://k8s.example#x",
            "https://k8s.example:6443#", "https://k8s.example/..", "https://k8s.example\\@evil.example", "https://k8s.example%2f@evil",
        )) {
            assertNull(url(text), text)
        }
    }

    @Test
    fun thePortIsARealOne() {
        assertNotNull(url("https://k8s.example:1"))
        assertNotNull(url("https://k8s.example:65535"))
        val ports = listOf("0", "65536", "99999", "100000", "-1", "+443", " 443", "443 ", "0443", "6443a", "", "0x1bb", "4294967739", "٤٤٣")
        for (port in ports) {
            assertNull(url("https://k8s.example:$port"), port)
        }
        assertNull(url("https://k8s.example:6443:6443"))
    }

    @Test
    fun zoneIdsAndBrokenBracketsAreRefused() {
        for (text in listOf(
            "https://[fe80::1%eth0]:6443", "https://[fe80::1%25eth0]:6443", "https://fe80::1", "https://fd00::1:6443", "https://[fd00::1",
            "https://fd00::1]", "https://[fd00::1]x", "https://[fd00::1]6443", "https://[k8s.example]", "https://[10.0.0.1]",
            "https://[]", "https://[[fd00::1]]", "https://k8s[.example", "https://[1::2::3]", "https://[fd00::12345]",
        )) {
            assertNull(url(text), text)
        }
    }

    @Test
    fun controlsBidiAndNonAsciiAreRefused() {
        for (host in listOf(
            "k8s\u0000.example", "k8s\t.example", "k8s\n.example", "k8s\r.example", "k8s\u007f.example", "k8s\u0085.example",
            "k8s‮.example", "k8s⁦.example", "k8s​.example", "k8s‏.example", "k8s\uFEFF.example",
            // Look-alikes: a Cyrillic letter, a full-width letter, an ideographic full stop, the Kelvin sign, full-width digits.
            "k8ѕ.example", "ｋ8s.example", "k8s。example", "K8s.example", "１０.0.0.1", "bücher.example",
            "k8s example", "k8s_api.example", "-k8s.example", "k8s-.example", "k8s..example", ".k8s.example", "k8s.1", "127.1",
            "2130706433", "0x7f000001", "k8s.0x1f", "10.0.0.256", "10.0.0.01", "1.2.3.4.5",
        )) {
            assertNull(url("https://$host:6443"), host)
        }
    }

    @Test
    fun theLengthIsCappedBeforeAnythingIsRead() {
        val label = "a".repeat(63)
        // 8 for https:// and 5 for :6443 leave 242 characters under the cap.
        val longest = "https://$label.$label.$label.${"a".repeat(50)}:6443"
        assertEquals(RequestedServer.MAX_LENGTH, longest.length)
        assertEquals(longest, url(longest))
        assertNull(url(longest.replace(":6443", "a:6443")), "256 characters")
        assertNull(url("https://a$label.example"), "a label of 64")
        assertNull(url("https://" + "a.".repeat(1_000_000)))
        assertNull(url("https://k8s.example/" + "x".repeat(10_000_000)))
    }

    /** As poctos's sender refuses them (owner decision in the S5 review): the phone itself and no address name no cluster. */
    @Test
    fun loopbackAndNoAddressAreRefused() {
        listOf(
            "localhost", "LOCALHOST", "localhost.", "k8s.localhost", "127.0.0.1", "127.255.0.9", "0.0.0.0",
            "[::1]", "[0:0:0:0:0:0:0:1]", "[0000::0001]", "[::]", "[::ffff:127.0.0.1]", "[::ffff:7f00:1]", "[::ffff:0.0.0.0]",
            "[::127.0.0.1]",
        ).forEach { host ->
            assertNull(url("https://$host"), host)
            assertNull(url("https://$host:6443"), host)
        }
        assertEquals("https://localhost.example:6443", url("https://localhost.example:6443"), "only the last label makes a local name")
        assertEquals("https://[::ffff:a00:1]", url("https://[::ffff:10.0.0.1]"))
        assertEquals("https://128.0.0.1", url("https://128.0.0.1"))
    }

    /** The chooser's cards show a registered server in the request's form: 443 left out, the base path kept. */
    @Test
    fun aRegisteredServerIsShownAsARequestWritesIt() {
        assertEquals("https://k8s.example", RequestedServer.display(address("https://K8S.Example.:443/")))
        assertEquals("https://k8s.example:6443", RequestedServer.display(address("https://k8s.example:6443")))
        assertEquals("https://rancher.example/k8s/c-1", RequestedServer.display(address("https://rancher.example:443/k8s/c-1")))
        assertEquals("https://[fd00::1]:6443", RequestedServer.display(address("https://[FD00:0::1]:6443")))
        assertEquals("http://plain.example:80", RequestedServer.display(address("http://plain.example")), "http keeps its port")
    }

    @Test
    fun atMostEightEntriesAreReadNullsAndRepeatsSkipped() {
        val nine = (1..9).map { "https://c$it.example" }
        assertEquals((1..8).map { "https://c$it.example" }, OpenClusterRequest.of(nine).servers.map { it.url })
        assertEquals(OpenClusterRequest.MAX_SERVERS, 8)

        val mixed = listOf(null, "http://a.example", "https://a.example", "https://A.example:443/", null, "https://b.example:6443")
        assertEquals(listOf("https://a.example", "https://b.example:6443"), OpenClusterRequest.of(mixed).servers.map { it.url })

        // The cap counts the entries sent, nulls and refused ones too: the ninth is never read.
        val late = List(8) { null } + "https://late.example"
        assertTrue(OpenClusterRequest.of(late).isEmpty)
        assertTrue(OpenClusterRequest.of(emptyList()).isEmpty)
        assertTrue(OpenClusterRequest.of(List(100_000) { "x".repeat(300) }).isEmpty)
    }

    @Test
    fun nothingOfTheAddressIsInToString() {
        val request = OpenClusterRequest.of(listOf("https://secret-name.example"))
        assertFalse("secret-name" in request.toString())
    }

    @Test
    fun aRegisteredClusterMatchesByOrigin() {
        val server = RequestedServer.parse("https://k8s.example:6443")!!
        assertTrue(server.matches(address("https://k8s.example:6443")))
        assertTrue(server.matches(address("https://K8S.example.:6443/")))
        assertTrue(server.matches(address("https://k8s.example:6443/base/path")), "the origin; the base path goes to the chooser")
        assertFalse(server.matches(address("http://k8s.example:6443")), "http never matches")
        assertFalse(server.matches(address("https://k8s.example")))
        assertFalse(server.matches(address("https://k8s.example:443")))
        assertFalse(server.matches(address("https://other.example:6443")))
        assertFalse(server.matches(address("https://k8s.example.other:6443")))

        val default = RequestedServer.parse("https://k8s.example")!!
        assertTrue(default.matches(address("https://k8s.example:443")), "a missing port is 443, never 6443")
        assertTrue(default.matches(address("https://k8s.example")))
        assertFalse(default.matches(address("https://k8s.example:6443")))

        val v6 = RequestedServer.parse("https://[fd00::1]:6443")!!
        assertTrue(v6.matches(address("https://[FD00:0:0::0001]:6443")))
        assertFalse(v6.matches(address("https://[fd00::2]:6443")))
        assertFalse(v6.matches(address("https://[fd00::1%25eth0]:6443")), "a registered zone id matches nothing")
        assertFalse(
            RequestedServer.parse("https://xn--bcher-kva.example")!!.matches(address("https://bücher.example")),
            "a registered host outside ASCII matches nothing",
        )
    }
}
