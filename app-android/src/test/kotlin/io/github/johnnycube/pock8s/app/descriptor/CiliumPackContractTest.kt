package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Cilium pack's contract (M6-3, step A6c), read and rendered at [PackRig.NOW].
 *
 * Unlike the other packs' fixtures, these are not recorded from a running operator: the owner chose to check Cilium by
 * fixtures only. They were written from the CRDs of Cilium v1.20.6 (all six kinds served at `cilium.io/v2`) and from what
 * that release's agent and operator write into them, as `descriptors/packs/fixtures/cilium/README.md` says, and
 * [LiveCiliumFixturesTest] has the API server admit each of them unchanged on a k3d cluster with only the CRDs. Network
 * policies: valid ones of each rule shape (from endpoints, L7 HTTP and DNS-aware egress, default deny with deny rules,
 * CIDRs, several rules in `specs`), one the operator has not checked yet and one it found invalid; clusterwide: a host
 * policy with an egress rule to the API server, DNS egress for every pod, deny rules with default deny, L7 HTTP with DNS-aware egress and an invalid port range. Endpoints: ready (one dual-stack), creating, waiting for an
 * identity, not ready, and ready while Envoy rejects its policy. Nodes: ready, dual-stack, still being set up, and one
 * the operator has no pod CIDR left for. Identities of three endpoints, and load balancer IP pools that are ready,
 * dual-stack (more addresses than a Long counts), conflicting, disabled and exhausted.
 */
class CiliumPackContractTest : PackContractTest("cilium", minimumFixtures = 30) {
    /** The pack is read-only: no descriptor declares an action, so no fixture offers one. */
    @Test
    fun thePackOffersNoActions() {
        assertEquals(emptyList(), rig.descriptors.flatMap { it.actions })
        for (file in fixtureFiles()) assertEquals(emptyList(), reading(file.name).reading.actionIds, file.name)
    }

    /** An endpoint's folded state decides; Envoy's rejection of its policy turns a ready one into a warning. */
    @Test
    fun anEndpointsHealthFollowsItsState() {
        val expected = mapOf(
            "ciliumendpoint-ready.json" to HealthState.HEALTHY,
            "ciliumendpoint-ready-dual-stack.json" to HealthState.HEALTHY,
            "ciliumendpoint-creating.json" to HealthState.PROGRESSING,
            "ciliumendpoint-waiting-for-identity.json" to HealthState.PROGRESSING,
            "ciliumendpoint-not-ready.json" to HealthState.FAILED,
            "ciliumendpoint-envoy-rejected.json" to HealthState.WARNING,
        )
        for ((fixture, health) in expected) assertEquals(health, reading(fixture).health, fixture)
        val ready = reading("ciliumendpoint-ready.json")
        assertEquals(listOf("ready", "21849", "10.0.1.23", "", "172.18.0.3"), ready.reading.cells)
        // The agent writes the node's IP there, not its name.
        assertEquals("172.18.0.3", ready.cell("Node IP"))
        assertEquals("http", ready.field("First name"))
        assertEquals("8080", ready.field("Its port"))
        val dual = reading("ciliumendpoint-ready-dual-stack.json")
        assertEquals("fd00:10:0:2::8e1", dual.cell("IPv6"))
        assertTrue(reading("ciliumendpoint-envoy-rejected.json").field("Last problem").startsWith("Envoy rejected"))
    }

    /** An endpoint links its Pod by its own name, its identity by number and its service account by name. */
    @Test
    fun anEndpointLinksItsPodIdentityAndServiceAccount() {
        val ready = reading("ciliumendpoint-ready.json")
        assertEquals(
            mapOf(
                "Pod" to listOf(RelationRef.Target(GroupKind("", "Pod"), "shop", "web-7c9d8f6b5-x2kqp")),
                "Identity" to listOf(RelationRef.Target(IDENTITY, "shop", "21849")),
                "Service account" to listOf(RelationRef.Target(GroupKind("", "ServiceAccount"), "shop", "web")),
            ),
            ready.relations.associate { it.name to it.refs },
        )
        // Without an identity yet: no identity target, the Pod still.
        val waiting = reading("ciliumendpoint-waiting-for-identity.json")
        assertEquals(0, waiting.relations.single { it.name == "Identity" }.total)
        assertEquals(1, waiting.relations.single { it.name == "Pod" }.total)
        // The identity the endpoint names is the fixture of that number.
        val identity = reading("ciliumidentity-web.json")
        assertEquals(listOf("shop", "web", "web"), identity.reading.cells)
        assertEquals(null, identity.health)
        assertEquals(
            listOf(RelationRef.Target(GroupKind("", "Namespace"), null, "shop")),
            identity.relations.single().refs,
        )
    }

    /** The operator's Valid condition decides a policy's health; one it has not checked has none. */
    @Test
    fun aPolicysHealthIsItsValidCondition() {
        val expected = mapOf(
            "ciliumnetworkpolicy-valid.json" to HealthState.HEALTHY,
            "ciliumnetworkpolicy-several-rules.json" to HealthState.HEALTHY,
            "ciliumnetworkpolicy-invalid-node-selector.json" to HealthState.FAILED,
            "ciliumnetworkpolicy-not-checked.json" to null,
            "ciliumclusterwidenetworkpolicy-host.json" to HealthState.HEALTHY,
            "ciliumclusterwidenetworkpolicy-invalid-port-range.json" to HealthState.FAILED,
            "ciliumclusterwidenetworkpolicy-deny.json" to HealthState.HEALTHY,
            "ciliumclusterwidenetworkpolicy-l7.json" to HealthState.HEALTHY,
        )
        for ((fixture, health) in expected) assertEquals(health, reading(fixture).health, fixture)
        assertEquals(
            "CiliumNetworkPolicy rule cannot have NodeSelector, use CiliumClusterwideNetworkPolicy instead",
            reading("ciliumnetworkpolicy-invalid-node-selector.json").field("Message"),
        )
        val l7 = reading("ciliumnetworkpolicy-l7.json")
        assertEquals(
            listOf("world", "8443", "GET", "/v1/.*"),
            listOf("First entity", "First port", "First HTTP method", "First HTTP path").map { l7.field("Ingress", it) },
        )
        assertEquals("api.payments.example.com", l7.field("First DNS name"))
        assertEquals("443", l7.field("Egress", "First port"))
        // A policy of several rules shows its validation, its rules are in the YAML.
        val several = reading("ciliumnetworkpolicy-several-rules.json")
        assertEquals("True", several.field("Valid"))
        assertEquals("", several.field("Ingress", "First port"))
    }

    /** A policy shows which endpoints it applies to, and a clusterwide one its deny and L7 rules as a namespaced one does. */
    @Test
    fun aPolicyShowsWhatItSelectsAndWhatItDenies() {
        assertEquals("web", reading("ciliumnetworkpolicy-valid.json").field("First endpoint label value"))
        val deny = reading("ciliumclusterwidenetworkpolicy-deny.json")
        assertEquals(
            listOf("world", "169.254.169.254/32", "true", "true"),
            listOf("First denied ingress entity", "First denied egress CIDR", "Default deny for ingress", "Default deny for egress")
                .map { deny.field("Deny", it) },
        )
        assertEquals("10.0.0.0/8", deny.field("Ingress", "First CIDR"))
        assertEquals("10.0.0.0/8", deny.field("Egress", "First CIDR"))
        val l7 = reading("ciliumclusterwidenetworkpolicy-l7.json")
        assertEquals(
            listOf("prometheus", "GET", "/metrics"),
            listOf("First peer's label value", "First HTTP method", "First HTTP path").map { l7.field("Ingress", it) },
        )
        assertEquals("telemetry.example.com", l7.field("First DNS name"))
        assertEquals("*.telemetry.example.com", l7.field("First DNS pattern"))
        // A host policy that lets nodes reach the API server: its only egress rule is to an entity.
        val host = reading("ciliumclusterwidenetworkpolicy-host.json")
        assertEquals("kube-apiserver", host.field("Egress", "First entity"))
        assertEquals("cluster", host.field("Ingress", "First entity"))
    }

    /** A policy's summary never reads a header match's value or a TLS secret: no path of the pack goes there. */
    @Test
    fun noPathReadsWhereAPolicyMayHoldASecret() {
        val text = File(PackRig.packsDir, "cilium.yaml").readText()
        for (word in listOf("headerMatches", "headers", "secret", "terminatingTLS", "originatingTLS")) {
            assertTrue(Regex("path: [^\\n]*$word", RegexOption.IGNORE_CASE).find(text) == null, word)
        }
    }

    /** A node's operator error fails it; one with its router address is healthy; one with neither has no health yet. */
    @Test
    fun aNodesHealthIsTheOperatorsErrorOrItsAddresses() {
        assertEquals(HealthState.HEALTHY, reading("ciliumnode-ready.json").health)
        assertEquals(HealthState.HEALTHY, reading("ciliumnode-dual-stack.json").health)
        assertEquals(HealthState.FAILED, reading("ciliumnode-allocator-full.json").health)
        assertEquals(null, reading("ciliumnode-registering.json").health)
        val ready = reading("ciliumnode-ready.json")
        assertEquals(listOf("172.18.0.3", "10.0.1.38", "10.0.1.0/24"), ready.reading.cells)
        assertEquals(listOf(RelationRef.Target(GroupKind("", "Node"), null, "worker-1")), ready.relations.single().refs)
        assertEquals("allocator full", reading("ciliumnode-allocator-full.json").field("Operator error"))
    }

    /** A conflict fails a pool, a disabled one is paused, an exhausted one a warning. */
    @Test
    fun aPoolsHealthFollowsLbIpamsConditions() {
        assertEquals(HealthState.HEALTHY, reading("ciliumloadbalancerippool-ready.json").health)
        assertEquals(HealthState.FAILED, reading("ciliumloadbalancerippool-conflict.json").health)
        assertEquals(HealthState.SUSPENDED, reading("ciliumloadbalancerippool-disabled.json").health)
        assertEquals(HealthState.WARNING, reading("ciliumloadbalancerippool-exhausted.json").health)
        assertEquals(listOf("false", "False", "253", "3"), reading("ciliumloadbalancerippool-ready.json").reading.cells)
        // An IPv6 block counts beyond a Long: the count stays exact (the list keeps it as text, ListDescription.cellOf).
        val dual = reading("ciliumloadbalancerippool-dual-stack.json")
        assertEquals(HealthState.HEALTHY, dual.health)
        assertEquals("18446744073709551626", dual.cell("Available"))
        assertEquals("18446744073709551632", dual.field("Total"))
    }

    private companion object {
        val IDENTITY = GroupKind("cilium.io", "CiliumIdentity")
    }
}
