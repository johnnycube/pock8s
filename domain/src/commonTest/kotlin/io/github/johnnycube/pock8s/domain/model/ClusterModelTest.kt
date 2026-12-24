package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ClusterModelTest {
    private val acknowledged = Instant.parse("2026-12-01T00:00:00Z")

    @Test
    fun suggestsEnvironmentFromWholeNameParts() {
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("prod-eu"))
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("k8s_PRD_1"))
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("live"))
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("admin@prod2"))
        assertEquals(Environment.STAGING, Environment.suggestFor("staging-west"))
        assertEquals(Environment.DEVELOPMENT, Environment.suggestFor("dev"))
        // Substrings must not trigger: "delivery" contains "live", "product" starts with "prod".
        assertEquals(Environment.DEVELOPMENT, Environment.suggestFor("delivery-dev"))
        assertEquals(Environment.STAGING, Environment.suggestFor("product-uat"))
    }

    @Test
    fun aNameItDoesNotRecogniseIsProduction() {
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("homelab"))
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("delivery-cluster"))
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("minikube"))
    }

    @Test
    fun importsStartBehindTheWriteWindowWhateverTheName() {
        assertEquals(WritePolicy.WRITE_WINDOW, WritePolicy.IMPORT_DEFAULT)
    }

    @Test
    fun loweringIsMeasuredByStrictness() {
        assertTrue(Environment.LAB.strictness < Environment.PRODUCTION.strictness)
        assertTrue(WritePolicy.OPEN.strictness < WritePolicy.WRITE_WINDOW.strictness)
    }

    @Test
    fun codeIsValidatedAndDerived() {
        assertTrue(ClusterProfile.isValidCode("PRD"))
        assertFalse(ClusterProfile.isValidCode("TOOLONG"))
        assertFalse(ClusterProfile.isValidCode("p"))
        assertEquals("HOM", ClusterProfile.defaultCode("homelab"))
        assertEquals("K8", ClusterProfile.defaultCode("k8"))
        assertEquals("AX", ClusterProfile.defaultCode("a"))
    }

    @Test
    fun anInvalidStoredProfileLoadsWithoutCrashingAndIsReported() {
        val config = Fixtures.cluster(code = "TOOLONG")
        assertEquals(listOf(ClusterViolation.INVALID_CODE), ClusterRules.violations(config))
    }

    @Test
    fun productionNeverAllowsInsecureTls() {
        val insecure = Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(acknowledged))
        assertEquals(
            listOf(ClusterViolation.PRODUCTION_INSECURE_TLS),
            ClusterRules.violations(Fixtures.cluster(environment = Environment.PRODUCTION, endpoint = insecure)),
        )
        assertEquals(emptyList(), ClusterRules.violations(Fixtures.cluster(environment = Environment.LAB, endpoint = insecure)))
    }

    @Test
    fun plainHttpNeverCarriesCredentials() {
        val http = Fixtures.endpoint("http://pi.local:8080", TlsMode.PlainHttp(acknowledged))
        assertEquals(listOf(ClusterViolation.CREDENTIALS_OVER_PLAIN_HTTP), ClusterRules.violations(Fixtures.cluster(endpoint = http)))
        assertEquals(emptyList(), ClusterRules.violations(Fixtures.cluster(endpoint = http, auth = AuthRef.Anonymous)))
    }

    @Test
    fun tlsModeMustFitTheScheme() {
        val mismatch = Fixtures.endpoint("http://pi.local:8080", TlsMode.Verified(TrustRoots.System))
        assertTrue(
            ClusterViolation.SCHEME_MISMATCH in ClusterRules.violations(Fixtures.cluster(endpoint = mismatch, auth = AuthRef.Anonymous)),
        )
        val httpsAsPlain = Fixtures.endpoint("https://a.example", TlsMode.PlainHttp(acknowledged))
        assertTrue(ClusterViolation.SCHEME_MISMATCH in ClusterRules.violations(Fixtures.cluster(endpoint = httpsAsPlain)))
    }

    @Test
    fun anOidcLoginNeedsVerifiedTls() {
        val skip = Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(Instant.parse("2026-12-05T00:00:00Z")))
        val login = AuthRef.Oidc(IdentityId("i1"))
        assertEquals(
            listOf(ClusterViolation.LOGIN_NEEDS_VERIFIED_TLS),
            ClusterRules.violations(Fixtures.cluster(endpoint = skip, auth = login)),
        )
        assertEquals(emptyList(), ClusterRules.violations(Fixtures.cluster(endpoint = skip)))
        assertEquals(emptyList(), ClusterRules.violations(Fixtures.cluster(auth = login)))
    }

    @Test
    fun defaultNamespaceMustBeADnsLabel() {
        assertEquals(
            listOf(ClusterViolation.INVALID_DEFAULT_NAMESPACE),
            ClusterRules.violations(Fixtures.cluster(defaultNamespace = "Shop_1")),
        )
        assertEquals(emptyList(), ClusterRules.violations(Fixtures.cluster(defaultNamespace = "shop-1")))
    }

    @Test
    fun parsesServerAddresses() {
        val valid = ServerAddress.parse("https://K8S.Example.com:6443/base/") as ServerAddress.Parsed.Valid
        assertEquals(ServerOrigin(ServerScheme.HTTPS, "k8s.example.com", 6443), valid.address.origin)
        assertEquals("/base", valid.address.basePath)
        assertEquals(443, (ServerAddress.parse("https://a.example") as ServerAddress.Parsed.Valid).address.origin.port)
        assertEquals(80, (ServerAddress.parse("http://a.example") as ServerAddress.Parsed.Valid).address.origin.port)
        val ipv6 = ServerAddress.parse("https://[fd00::1]:6443") as ServerAddress.Parsed.Valid
        assertEquals("fd00::1", ipv6.address.origin.host)
        assertEquals("https://[fd00::1]:6443", ipv6.address.url)
    }

    @Test
    fun rejectsServerAddressesTheLibraryRejects() {
        listOf(
            "k8s.example.com",
            "ftp://a.example",
            "https://user:pw@a.example",
            "https://a.example/?x=1",
            "https://a.example/#frag",
            "https://a.example:99999",
            "https://:6443",
            "https://a.example/../x",
        ).forEach { assertTrue(ServerAddress.parse(it) is ServerAddress.Parsed.Invalid, it) }
    }

    @Test
    fun normalisesFingerprints() {
        val hex = "ab".repeat(32)
        assertEquals(CaFingerprint(hex), CaFingerprint.parse(hex.uppercase().chunked(2).joinToString(":")))
        assertNull(CaFingerprint.parse("abcd"))
        assertEquals(16, CaFingerprint(hex).display.split(' ').size)
    }

    @Test
    fun bindingCoversItsOriginAndPinnedCaOnly() {
        val pin = CaFingerprint("aa".repeat(32))
        val other = CaFingerprint("bb".repeat(32))
        val endpoint = Fixtures.endpoint(tls = TlsMode.Verified(TrustRoots.System, pin = pin))
        assertTrue(ServerBinding(endpoint.origin).covers(endpoint))
        assertTrue(ServerBinding(endpoint.origin, pin).covers(endpoint))
        assertFalse(ServerBinding(endpoint.origin, other).covers(endpoint))
        assertFalse(ServerBinding(Fixtures.endpoint("https://evil.example").origin).covers(endpoint))
    }

    @Test
    fun secretValuesNeverPrint() {
        val secret = SecretValue("hunter2")
        assertEquals("SecretValue(***)", secret.toString())
        assertFalse("hunter2" in VaultSecret.BearerToken(secret).toString())
        assertEquals(SecretValue("hunter2"), secret)
        assertFalse(SecretValue("hunter3") == secret)
    }

    @Test
    fun vaultRefsAreDerivedFromTheirOwner() {
        assertEquals(VaultRef("cluster/lab/token"), VaultRef.forCluster(ClusterId("lab"), VaultRef.Purpose.TOKEN))
        assertEquals(VaultRef("identity/i1/oidc_tokens"), VaultRef.forIdentity(IdentityId("i1"), VaultRef.Purpose.OIDC_TOKENS))
    }
}
