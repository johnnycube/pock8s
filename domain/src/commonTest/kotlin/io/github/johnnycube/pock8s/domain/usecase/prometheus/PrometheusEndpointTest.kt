package io.github.johnnycube.pock8s.domain.usecase.prometheus

import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpointField
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What an endpoint may be: names the API server accepts and a plain path, never a URL. */
class PrometheusEndpointTest {
    private val endpoint = PrometheusEndpoint("monitoring", "vmselect-main", "8481", "/select/0/prometheus")

    @Test
    fun namesAndTheNameTheServerAuthorizes() {
        assertTrue(endpoint.isValid)
        assertEquals("monitoring/vmselect-main:8481/select/0/prometheus", endpoint.label)
        assertEquals("vmselect-main:8481", endpoint.proxyName)
        assertTrue(endpoint.copy(pathPrefix = "").isValid)
    }

    @Test
    fun oneWrongValueMakesItInvalid() {
        val wrong = listOf(
            endpoint.copy(namespace = ""),
            endpoint.copy(namespace = "a/b"),
            endpoint.copy(service = "Prom"),
            endpoint.copy(service = "9prom"),
            endpoint.copy(service = "https:prom"),
            endpoint.copy(port = "0"),
            endpoint.copy(port = "65536"),
            endpoint.copy(port = ""),
        )
        for (value in wrong) assertFalse(value.isValid, value.label)
    }

    @Test
    fun aPathPrefixIsPlainSegmentsOnly() {
        val good = listOf("", "/a", "/select/0/prometheus", "/A-b_c~d.e", "/a".repeat(8))
        for (value in good) assertTrue(PrometheusLimits.isPathPrefix(value), value)
        val bad = listOf(
            "a", "/", "/a/", "//a", "/a//b", "/..", "/a/../b", "/.", "/a?b", "/a#b", "/a%2fb", "/a b", "/a\\b", "/a:b",
            "https://prometheus.example", "/a".repeat(9), "/" + "a".repeat(64), ("/" + "a".repeat(49)).repeat(4) + "b",
        )
        for (value in bad) assertFalse(PrometheusLimits.isPathPrefix(value), value)
    }

    @Test
    fun whatIsTypedIsCleanedTheSameWayEverywhere() {
        assertEquals("monitoring", PrometheusEndpointField.NAMESPACE.clean(" Monitoring\n"))
        assertEquals("a".repeat(63), PrometheusEndpointField.SERVICE.clean("a".repeat(70)))
        assertEquals("http-web", PrometheusEndpointField.PORT.clean("HTTP-web\t"))
        assertEquals("/Select/0", PrometheusEndpointField.PATH_PREFIX.clean(" /Select/0 "), "the case of a path counts")
        assertEquals(200, PrometheusEndpointField.PATH_PREFIX.clean("/".repeat(300)).length)
    }
}
