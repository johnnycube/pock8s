package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.descriptors.BuiltInPacks
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PrepareDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreviewDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RunDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * The cert-manager pack on a live cert-manager install, with kubectl as the oracle of every path ([LivePackOracle]):
 * the test makes issuers, certificates and requests in fixed states (ready, failed, issuing, of a short life, denied,
 * and one whose `issuerRef` names no kind), reads each through the real gateway and the real engine and compares it
 * with kubectl; every relation's target must exist but the Secrets that are missing on purpose. Then Renew runs on a
 * ready Certificate and on two failed ones: prepared, dry-run by the server (the object checked untouched), sent
 * through the gate, and its effect checked with kubectl down to cert-manager's answer, a new CertificateRequest of the
 * next revision, issued, and the Certificate at that revision. cert-manager writes a failed Certificate's Issuing
 * condition first or second, whichever of its controllers came first; when both failed ones have it at the same place,
 * the test swaps the second one's conditions by a status patch, so each run sends the Renew of both places.
 *
 * Needs a throwaway k3d cluster with cert-manager (`POCK8S_RIG_PACKS=cert-manager tools/pack-rig.sh up`):
 * `POCK8S_IT_KUBECONFIG` and `POCK8S_IT_CERT_MANAGER_CONTEXT`, else the test is skipped. The denied request needs an
 * issuer kind of another group to exist, so the test makes a CustomResourceDefinition `exampleissuers` of the group
 * `issuer.pock8s-it.example`. Everything it makes is labelled `pock8s-it=packs` (the namespace, the ClusterIssuers, the
 * CRD) and swept first and last, so a killed run leaves nothing behind for long.
 */
class LiveCertManagerPackTest {
    private val cluster = LiveFluxCluster(context = System.getenv("POCK8S_IT_CERT_MANAGER_CONTEXT").orEmpty())
    private val rig = PackRig("cert-manager", Clock.System)
    private val oracle = LivePackOracle(cluster, rig)

    /** The objects made, by kind, namespace (null: cluster-wide) and name, and the health each must reach. */
    private val expected: List<Pair<Triple<GroupKind, String?, String>, HealthState>> = listOf(
        Triple(CLUSTER_ISSUER, null, SELF_SIGNED) to HealthState.HEALTHY,
        Triple(CLUSTER_ISSUER, null, MISSING_CA) to HealthState.FAILED,
        Triple(ISSUER, NAMESPACE, "ca") to HealthState.HEALTHY,
        Triple(ISSUER, NAMESPACE, "missing-ca") to HealthState.FAILED,
        Triple(CERTIFICATE, NAMESPACE, "ca") to HealthState.HEALTHY,
        Triple(CERTIFICATE, NAMESPACE, "web") to HealthState.HEALTHY,
        // One hour of life: within 15 days of its end from the start, but before its renewal time it is healthy.
        Triple(CERTIFICATE, NAMESPACE, "short") to HealthState.HEALTHY,
        // An issuerRef with only a name: cert-manager's Issuer of the namespace.
        Triple(CERTIFICATE, NAMESPACE, "bare") to HealthState.HEALTHY,
        Triple(CERTIFICATE, NAMESPACE, "waiting") to HealthState.PROGRESSING,
        Triple(CERTIFICATE, NAMESPACE, "external") to HealthState.FAILED,
        Triple(CERTIFICATE, NAMESPACE, "external-b") to HealthState.FAILED,
        Triple(CERTIFICATE_REQUEST, NAMESPACE, "web-1") to HealthState.HEALTHY,
        Triple(CERTIFICATE_REQUEST, NAMESPACE, "bare-1") to HealthState.HEALTHY,
        Triple(CERTIFICATE_REQUEST, NAMESPACE, "waiting-1") to HealthState.PROGRESSING,
        Triple(CERTIFICATE_REQUEST, NAMESPACE, "external-1") to HealthState.FAILED,
        Triple(CERTIFICATE_REQUEST, NAMESPACE, "manual") to HealthState.FAILED,
    )

    @Test
    fun theCertManagerPackReadsAsKubectlDoesAndRenewWorksOnRealCertManager() = runBlocking<Unit> {
        cluster.assumeCluster()
        sweep()
        try {
            withTimeout(10.minutes) {
                cluster.kubectl("apply", "-f", "-", input = objects())
                awaitStates()
                cluster.withSession { authority, session, id ->
                    val types = served(session)
                    println("[LiveCertManagerPackTest] cert-manager on ${cluster.context}:\n${versions(types)}")
                    for ((key, health) in expected) {
                        val (kind, namespace, name) = key
                        oracle.compare(session, types.getValue(kind), namespace, name, health, MISSING)
                    }
                    actions(authority, session, id)
                }
            }
        } finally {
            sweep()
        }
    }

    private fun versions(types: Map<GroupKind, ResourceType>): String {
        val images = cluster.kubectl(
            "get",
            "deployments",
            "-n",
            "cert-manager",
            "-o",
            "jsonpath={range .items[*]}{.spec.template.spec.containers[0].image}{\"\\n\"}{end}",
        )
        return images + "\n" + types.values.joinToString("\n") { "${it.plural}.${it.gvk.group} served ${it.gvk.version}" }
    }

    /** Each kind of the pack as discovery serves it, and the pack applied to it. */
    private suspend fun served(session: ClusterSession): Map<GroupKind, ResourceType> {
        val catalog = session.discovery.catalog().filterIsInstance<DiscoveryState.Ready>().first().catalog
        return rig.descriptors.associate { descriptor ->
            val type = catalog.find(descriptor.match) ?: fail("${descriptor.match} is not served")
            assertIs<KindComfort.Applied>(rig.runtime.catalog.value.comfortFor(descriptor.match, type.gvk.version), descriptor.name)
            descriptor.match to type
        }
    }

    /** Waits until each object's conditions say the state it must reach; the denied request is denied by the test. */
    private suspend fun awaitStates() {
        // As the approver of the external issuer would: the request names an issuer cert-manager does not approve for.
        for (request in listOf("external-1", "external-b-1")) deny(request)
        val wanted = mapOf(
            Triple(CLUSTER_ISSUER, null, SELF_SIGNED) to (READY to "True"),
            Triple(CLUSTER_ISSUER, null, MISSING_CA) to (READY to "False"),
            Triple(ISSUER, NAMESPACE, "ca") to (READY to "True"),
            Triple(ISSUER, NAMESPACE, "missing-ca") to (READY to "False"),
            Triple(CERTIFICATE, NAMESPACE, "ca") to (READY to "True"),
            Triple(CERTIFICATE, NAMESPACE, "web") to (READY to "True"),
            Triple(CERTIFICATE, NAMESPACE, "short") to (READY to "True"),
            Triple(CERTIFICATE, NAMESPACE, "bare") to (READY to "True"),
            Triple(CERTIFICATE, NAMESPACE, "waiting") to (ISSUING to "True"),
            Triple(CERTIFICATE, NAMESPACE, "external") to (ISSUING to "False"),
            Triple(CERTIFICATE, NAMESPACE, "external-b") to (ISSUING to "False"),
            Triple(CERTIFICATE_REQUEST, NAMESPACE, "web-1") to (READY to "True"),
            Triple(CERTIFICATE_REQUEST, NAMESPACE, "bare-1") to (READY to "True"),
            Triple(CERTIFICATE_REQUEST, NAMESPACE, "waiting-1") to (READY_REASON to "Pending"),
            Triple(CERTIFICATE_REQUEST, NAMESPACE, "manual") to (READY_REASON to "Failed"),
        )
        for ((key, condition) in wanted) {
            val (kind, namespace, name) = key
            LiveFluxCluster.eventually("$name ${kind.kind} ${condition.first}=${condition.second}", attempts = 360) {
                Unit.takeIf { oracle.jsonpath(kind, namespace, name, condition.first, missingIsEmpty = true) == condition.second }
            }
        }
    }

    /** Denies the request [name] once cert-manager made it, as an approver would. */
    private suspend fun deny(name: String) {
        LiveFluxCluster.eventually("$name made", attempts = 240) {
            cluster.kubectl("get", "certificaterequests.cert-manager.io", "-n", NAMESPACE, "--ignore-not-found", "-o", "name", name)
                .ifEmpty { null }
        }
        cluster.kubectl(
            "patch", "certificaterequests.cert-manager.io", name, "-n", NAMESPACE, "--subresource=status", "--type=json",
            "-p",
            """[{"op":"add","path":"/status","value":{}},{"op":"add","path":"/status/conditions","value":[{"type":"Denied",""" +
                """"status":"True","reason":"pock8s-it","message":"Denied by the test","lastTransitionTime":"2026-12-22T00:00:00Z"}]}]""",
        )
    }

    /** The place of a failed Certificate's Issuing condition among its conditions: 0 or 1. */
    private fun issuingPlace(name: String): Int = if (certificate(name, "{.status.conditions[0].type}") == "Issuing") 0 else 1

    /**
     * Puts `external-b`'s Issuing condition at the other place than `external`'s, by a status patch that swaps its two
     * conditions (each kept as it is), so the run sends Renew at both places. cert-manager sets a condition where it
     * stands, so the order stays. The patch tests the resourceVersion read, and is read and sent again after a change.
     */
    private suspend fun issuingAtBothPlaces(): Pair<Int, Int> {
        val first = issuingPlace("external")
        LiveFluxCluster.eventually("external-b's Issuing condition at place ${1 - first}", attempts = 60) {
            if (issuingPlace("external-b") == first) {
                println("[LiveCertManagerPackTest] both at place $first: swapping external-b's conditions")
                val version = certificate("external-b", "{.metadata.resourceVersion}")
                val conditions = Json.parseToJsonElement(certificate("external-b", "{.status.conditions}")).jsonArray
                check(conditions.size == 2) { "external-b has the conditions $conditions" }
                val swapped = JsonArray(conditions.reversed())
                runCatching {
                    cluster.kubectl(
                        "patch", "certificates.cert-manager.io", "external-b", "-n", NAMESPACE, "--subresource=status", "--type=json",
                        "-p",
                        """[{"op":"test","path":"/metadata/resourceVersion","value":"$version"},""" +
                            """{"op":"replace","path":"/status/conditions","value":$swapped}]""",
                    )
                }
            }
            Unit.takeIf { issuingPlace("external-b") == 1 - first && certificate("external-b", ISSUING) == "False" }
        }
        return first to 1 - first
    }

    /**
     * Renew on the ready Certificate `web`, then on the failed ones, `external` and `external-b`, at both places: each
     * offered for its state only, dry run first with the object checked untouched, then sent, then cert-manager's answer.
     */
    private suspend fun actions(authority: TestWriteAuthority, session: ClusterSession, id: ClusterId) {
        val fakes = FakeClusterSessions()
        val sessions = object : ClusterSessions by fakes {
            override suspend fun open(id: ClusterId): Outcome<ClusterSession> = Outcome.Success(session)
        }
        val log = FakeActionLogStore()
        val prepare = PrepareDescriptorAction(sessions, rig.runtime, Clock.System, BuiltInPacks(), cluster.sha256)
        val preview = PreviewDescriptorAction(
            authority.previewWrite(authority.clusters, sessions, log, Clock.System, SequentialIds()),
            PlanWrite(authority.clusters, authority.guard, FakeClusterSettingsStore()),
            authority.guard,
        )
        val run =
            RunDescriptorAction(authority.writeGate(authority.clusters, sessions, log, Clock.System, SequentialIds()), authority.guard)
        val ran = mutableSetOf<String>()

        val renews = rig.descriptor(CERTIFICATE).actions.map { it.id }

        /** Renews [name] by [actionId], the one of the Certificate's actions offered on it now. */
        suspend fun renew(name: String, actionId: String): String {
            val what = "$actionId on $name"
            val ref = ObjectRef(CERTIFICATE, NAMESPACE, name)
            for (other in renews - actionId) {
                assertIs<DescriptorActionPreparation.Refused>(prepare(id, ref, other), "$what: $other is not offered as well")
            }
            val prepared = when (val preparation = prepare(id, ref, actionId)) {
                is DescriptorActionPreparation.Ready -> preparation.action
                else -> fail("$what is not offered: $preparation, conditions ${certificate(name, "{.status.conditions}")}")
            }
            val body = checkNotNull(prepared.call.body)
            val uid = certificate(name, "{.metadata.uid}")
            assertTrue(body.startsWith("""[{"op":"test","path":"/metadata/uid","value":"$uid"}"""), "$what: $body")
            assertTrue(""""reason":"ManuallyTriggered"""" in body, "$what: $body")
            val before = certificate(name, EFFECTS)
            val ready = assertIs<DescriptorActionPreview.Ready>(preview(id, prepared), "$what: the server's dry run")
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier, "$what: a status patch is T3")
            assertIs<Friction.TypedConfirmation>(ready.friction, what)
            assertEquals(before, certificate(name, EFFECTS), "$what: the dry run changed the object")
            assertEquals(
                WriteProgress.Finished(WriteResult.Accepted()),
                run(id, ready, Confirmation.Typed(name)).last(),
                what,
            )
            ran += actionId
            return what
        }

        // A ready certificate at revision 1: cert-manager issues revision 2 through a new request web-2.
        assertEquals("1", certificate("web", "{.status.revision}"))
        val renewed = renew("web", "renew")
        LiveFluxCluster.eventually("$renewed: web-2 issued and the Certificate at revision 2", attempts = 240) {
            Unit.takeIf {
                request("web-2", "{.metadata.annotations.cert-manager\\.io/certificate-revision}") == "2" &&
                    request("web-2", READY) == "True" && certificate("web", "{.status.revision}") == "2"
            }
        }
        assertEquals("web", request("web-2", "{.metadata.ownerReferences[0].name}"))
        oracle.compare(session, served(session).getValue(CERTIFICATE), NAMESPACE, "web", HealthState.HEALTHY)

        // A failed one keeps Issuing=False and backs off; Renew replaces the condition and cert-manager asks again at once.
        // cert-manager writes Issuing before or after Ready, whichever of its controllers comes first: the action of that
        // place, and the other place on the second failed Certificate.
        val places = issuingAtBothPlaces()
        println("[LiveCertManagerPackTest] the failed Certificates' Issuing conditions are at places $places")
        for ((name, place) in listOf("external" to places.first, "external-b" to places.second)) {
            val denied = request("$name-1", "{.metadata.uid}")
            assertEquals(place, issuingPlace(name), name)
            val retried = renew(name, "renew-after-failure-$place")
            LiveFluxCluster.eventually("$retried: a new request", attempts = 240) {
                Unit.takeIf {
                    // Each request as its Certificate's name and its uid.
                    val requests = cluster.kubectl(
                        "get",
                        "certificaterequests.cert-manager.io",
                        "-n",
                        NAMESPACE,
                        "-o",
                        "jsonpath={range .items[*]}{.metadata.annotations.cert-manager\\.io/certificate-name} {.metadata.uid}{\"\\n\"}{end}",
                    ).split('\n').filter { it.startsWith("$name ") }.map { it.substringAfter(' ') }
                    requests.isNotEmpty() && requests.none { it == denied }
                }
            }
            assertNotEquals("False", certificate(name, ISSUING), "$name: the back-off ended")
        }

        assertEquals(setOf("renew", "renew-after-failure-0", "renew-after-failure-1"), ran)
        assertTrue(
            log.entries.isNotEmpty() && log.entries.all { it.origin?.startsWith("cert-manager pack: cert-manager-") == true },
            "the log names the pack",
        )
    }

    private fun certificate(name: String, template: String) = oracle.jsonpath(CERTIFICATE, NAMESPACE, name, template)

    /** A request that cert-manager has not made yet reads as empty. */
    private fun request(name: String, template: String) =
        oracle.jsonpath(CERTIFICATE_REQUEST, NAMESPACE, name, template, missingIsEmpty = true)

    /** Deletes what this test made, also what a killed run left, and waits until it is gone. */
    private fun sweep() {
        cluster.kubectl("delete", "namespace", "-l", LABEL, "--ignore-not-found", "--wait=true", "--timeout=300s")
        cluster.kubectl("delete", "clusterissuers.cert-manager.io", "-l", LABEL, "--ignore-not-found", "--wait=true", "--timeout=120s")
        cluster.kubectl("delete", "customresourcedefinitions", "-l", LABEL, "--ignore-not-found", "--wait=true", "--timeout=120s")
    }

    /** The CSR of the recorded request that cert-manager failed: no key of it exists anywhere. */
    private fun csr(): String {
        val content = rig.content(File(rig.fixtures, "certificaterequest-failed.json").readText())
        return ((content["spec"] as FieldNode.Fields)["request"] as FieldNode.Text).value
    }

    private fun objects(): String = """
        apiVersion: v1
        kind: Namespace
        metadata: {name: $NAMESPACE, labels: {pock8s-it: packs}}
        ---
        apiVersion: apiextensions.k8s.io/v1
        kind: CustomResourceDefinition
        metadata: {name: exampleissuers.issuer.pock8s-it.example, labels: {pock8s-it: packs}}
        spec:
          group: issuer.pock8s-it.example
          names: {kind: ExampleIssuer, plural: exampleissuers, singular: exampleissuer}
          scope: Namespaced
          versions:
            - name: v1
              served: true
              storage: true
              schema: {openAPIV3Schema: {type: object, x-kubernetes-preserve-unknown-fields: true}}
        ---
        apiVersion: cert-manager.io/v1
        kind: ClusterIssuer
        metadata: {name: $SELF_SIGNED, labels: {pock8s-it: packs}}
        spec: {selfSigned: {}}
        ---
        apiVersion: cert-manager.io/v1
        kind: ClusterIssuer
        metadata: {name: $MISSING_CA, labels: {pock8s-it: packs}}
        spec: {ca: {secretName: pock8s-it-nowhere}}
        ---
        apiVersion: cert-manager.io/v1
        kind: Certificate
        metadata: {name: ca, namespace: $NAMESPACE}
        spec:
          isCA: true
          commonName: pock8s-it test CA
          secretName: ca
          privateKey: {algorithm: ECDSA, size: 256}
          issuerRef: {name: $SELF_SIGNED, kind: ClusterIssuer, group: cert-manager.io}
        ---
        apiVersion: cert-manager.io/v1
        kind: Issuer
        metadata: {name: ca, namespace: $NAMESPACE}
        spec: {ca: {secretName: ca}}
        ---
        apiVersion: cert-manager.io/v1
        kind: Issuer
        metadata: {name: missing-ca, namespace: $NAMESPACE}
        spec: {ca: {secretName: nowhere}}
        ---
        apiVersion: cert-manager.io/v1
        kind: Certificate
        metadata: {name: web, namespace: $NAMESPACE}
        spec: {secretName: web-tls, dnsNames: [web.pock8s-it.example], issuerRef: {name: ca, kind: Issuer}}
        ---
        apiVersion: cert-manager.io/v1
        kind: Certificate
        metadata: {name: short, namespace: $NAMESPACE}
        spec: {secretName: short-tls, duration: 1h, dnsNames: [short.pock8s-it.example], issuerRef: {name: ca, kind: Issuer}}
        ---
        apiVersion: cert-manager.io/v1
        kind: Certificate
        metadata: {name: bare, namespace: $NAMESPACE}
        spec: {secretName: bare-tls, dnsNames: [bare.pock8s-it.example], issuerRef: {name: ca}}
        ---
        apiVersion: cert-manager.io/v1
        kind: Certificate
        metadata: {name: waiting, namespace: $NAMESPACE}
        spec: {secretName: waiting-tls, dnsNames: [waiting.pock8s-it.example], issuerRef: {name: missing-ca, kind: Issuer}}
        ---
        apiVersion: cert-manager.io/v1
        kind: Certificate
        metadata: {name: external, namespace: $NAMESPACE}
        spec:
          secretName: external-tls
          dnsNames: [external.pock8s-it.example]
          issuerRef: {name: elsewhere, kind: ExampleIssuer, group: issuer.pock8s-it.example}
        ---
        apiVersion: cert-manager.io/v1
        kind: Certificate
        metadata: {name: external-b, namespace: $NAMESPACE}
        spec:
          secretName: external-b-tls
          dnsNames: [external-b.pock8s-it.example]
          issuerRef: {name: elsewhere, kind: ExampleIssuer, group: issuer.pock8s-it.example}
        ---
        apiVersion: cert-manager.io/v1
        kind: CertificateRequest
        metadata: {name: manual, namespace: $NAMESPACE}
        spec:
          request: ${csr()}
          issuerRef: {name: $SELF_SIGNED, kind: ClusterIssuer, group: cert-manager.io}
          usages: [digital signature, server auth]

    """.trimIndent()

    private companion object {
        const val NAMESPACE = "pock8s-it-packs-cm"
        const val LABEL = "pock8s-it=packs"
        const val SELF_SIGNED = "pock8s-it-cm-selfsigned"
        const val MISSING_CA = "pock8s-it-cm-missing-ca"
        const val READY = "{.status.conditions[?(@.type==\"Ready\")].status}"
        const val READY_REASON = "{.status.conditions[?(@.type==\"Ready\")].reason}"
        const val ISSUING = "{.status.conditions[?(@.type==\"Issuing\")].status}"

        /** What Renew may change: the dry run must leave all of it as it was. */
        const val EFFECTS = "{.status.conditions}{.status.revision}{.status.nextPrivateKeySecretName}"
        val CERTIFICATE = GroupKind("cert-manager.io", "Certificate")
        val CERTIFICATE_REQUEST = GroupKind("cert-manager.io", "CertificateRequest")
        val ISSUER = GroupKind("cert-manager.io", "Issuer")
        val CLUSTER_ISSUER = GroupKind("cert-manager.io", "ClusterIssuer")

        /** The relations' targets that do not exist on purpose: an issuer's CA Secret, and the Secrets never issued. */
        val MISSING: Set<ObjectRef> = setOf("nowhere", "waiting-tls", "external-tls", "external-b-tls")
            .map { ObjectRef(GroupKind.SECRET, NAMESPACE, it) }.toSet()
    }
}
