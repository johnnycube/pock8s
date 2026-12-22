package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The cert-manager pack's contract on real cert-manager objects (M6-3, step A5c), read and rendered at [AT], 44 minutes
 * after most of them were made: past the renewal time of the certificate of one hour, before its end.
 *
 * The fixtures were recorded on 22 December 2026 from cert-manager v1.22.0 (controller, cainjector and webhook images
 * `quay.io/jetstack/cert-manager-*:v1.22.0`, all four kinds served at `cert-manager.io/v1`) on k3s v1.35.5, installed by
 * `tools/pack-rig.sh` with `POCK8S_RIG_PACKS=cert-manager`: a self-signed ClusterIssuer, a CA Certificate from it and a CA
 * Issuer of that CA; a ClusterIssuer and an Issuer whose CA Secret does not exist; a ready Certificate, the same after a
 * renew by the pack's call (`certificate-renewed`, revision 2), one of a lifetime of one hour (`short-lived`), one waiting
 * for the broken Issuer (`issuing`), one whose CertificateRequest for an issuer of another group was denied, as that
 * issuer's approver would (`failed`, its Issuing condition after Ready, and `failed-issuing-first`, before), and one renewed by the pack's call after its Issuer lost its CA Secret
 * (`renewal-pending`, with its pending request of revision 2); a CertificateRequest made by hand for the self-signed
 * issuer without the private key annotation, which cert-manager fails. Recorded the same way in a second run: a
 * Certificate whose `issuerRef` names only the Issuer's name (`issuer-by-name`) and its request, and a Certificate made
 * while cert-manager's controller was scaled to zero, so it has no status (`no-status`). [LiveCertManagerPackTest]
 * checks the same paths against a live install with kubectl as the oracle.
 */
class CertManagerPackContractTest : PackContractTest("cert-manager", minimumFixtures = 21, now = AT) {
    /**
     * A certificate of one hour is within 15 days of its end from the start, which alone is no warning: cert-manager
     * renews it at its renewal time. Past that time without a renewal it is a warning.
     */
    @Test
    fun aShortLivedCertificateIsAWarningOnlyPastItsRenewalTime() {
        fun healthAt(time: String): HealthState? {
            val rig = PackRig("cert-manager", Instant.parse(time))
            val content = rig.content(File(rig.fixtures, "certificate-short-lived.json").readText())
            return rig.runtime.readObject(CERTIFICATE, "v1", content).health
        }
        // renewalTime 2026-12-22T19:36:13Z, notAfter 2026-12-22T19:56:13Z.
        assertEquals(HealthState.HEALTHY, healthAt("2026-12-22T18:57:00Z"))
        assertEquals(HealthState.HEALTHY, healthAt("2026-12-22T19:36:12Z"))
        assertEquals(HealthState.WARNING, healthAt("2026-12-22T19:36:13Z"))
        assertEquals(HealthState.FAILED, healthAt("2026-12-22T19:56:13Z"))
        val short = reading("certificate-short-lived.json")
        assertEquals("True", short.cell("Ready"))
        assertEquals(HealthState.WARNING, short.health)
        assertEquals(HealthState.HEALTHY, reading("certificate-ready.json").health)
    }

    /** Without a renewal time (cert-manager has not worked it out), within 15 days of notAfter is the warning. */
    @Test
    fun withoutARenewalTimeTheLast15DaysAreAWarning() {
        val json = Json.parseToJsonElement(File(rig.fixtures, "certificate-ready.json").readText()).jsonObject
        val status = JsonObject(json.getValue("status").jsonObject - "renewalTime")
        val withoutRenewalTime = rig.content(JsonObject(json + ("status" to status)).toString())
        fun healthAt(time: String): HealthState? {
            val rig = PackRig("cert-manager", Instant.parse(time))
            return rig.runtime.readObject(CERTIFICATE, "v1", withoutRenewalTime).health
        }
        // notAfter 2027-03-22T18:56:13Z.
        assertEquals(HealthState.HEALTHY, healthAt("2027-03-07T18:56:12Z"))
        assertEquals(HealthState.WARNING, healthAt("2027-03-07T18:56:13Z"))
    }

    /**
     * A ready certificate past the renewal time cert-manager worked out from renewBefore is a warning (cert-manager did
     * not renew it), and past its notAfter it has failed, whatever its Ready condition still says.
     */
    @Test
    fun aCertificatePastItsRenewalTimeIsAWarningAndPastItsEndHasFailed() {
        fun healthAt(time: String): HealthState? {
            val rig = PackRig("cert-manager", Instant.parse(time))
            val content = rig.content(File(rig.fixtures, "certificate-ready.json").readText())
            return rig.runtime.readObject(CERTIFICATE, "v1", content).health
        }
        // renewalTime 2027-02-20T18:56:13Z, notAfter 2027-03-22T18:56:13Z.
        assertEquals(HealthState.HEALTHY, healthAt("2027-02-20T18:56:12Z"))
        assertEquals(HealthState.WARNING, healthAt("2027-02-20T18:56:13Z"))
        assertEquals(HealthState.WARNING, healthAt("2027-03-22T18:56:12Z"))
        assertEquals(HealthState.FAILED, healthAt("2027-03-22T18:56:13Z"))
    }

    /**
     * Renew is cmctl's call: one JSON patch of the status subresource that adds the Issuing condition, bound to the
     * object's uid, always T3. It is offered only while there is no Issuing condition: the server refuses a second one.
     */
    @Test
    fun renewAddsTheIssuingConditionToTheStatusAsT3() {
        val ready = reading("certificate-ready.json")
        assertEquals(listOf("renew"), ready.reading.actionIds)
        val content = rig.content(File(rig.fixtures, "certificate-ready.json").readText())
        val plan = assertIs<DescriptorPlan.Planned>(rig.runtime.plan(CERTIFICATE, "v1", "renew", content, AT))
        val request = plan.request
        assertEquals("status", request.subresource)
        assertEquals(PatchType.JSON, request.patchType)
        assertEquals(listOf("web"), request.names)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(request, production = false))
        assertEquals(
            """[{"op":"test","path":"/metadata/uid","value":"d9817815-d1ce-464a-9465-e0eb5ef3174d"},""" +
                """{"op":"add","path":"/status/conditions/-","value":{"type":"Issuing","status":"True",""" +
                """"reason":"ManuallyTriggered","message":"Certificate re-issuance manually triggered",""" +
                """"lastTransitionTime":"2026-12-22T19:40:00Z"}}]""",
            request.body,
        )
        // Issuing already: progressing while far from its end, and no renew on top.
        val pending = reading("certificate-renewal-pending.json")
        assertEquals(HealthState.PROGRESSING, pending.health)
        assertEquals(emptyList(), pending.reading.actionIds)
        assertEquals(HealthState.PROGRESSING, reading("certificate-issuing.json").health)
    }

    /**
     * After a failed issuance cert-manager keeps Issuing=False and backs off. The pack's second Renew replaces that
     * condition at its place, the first or the second, whichever cert-manager wrote it at (both were recorded), and the
     * patch tests the place first, so a condition moved since is refused by the server. `LiveCertManagerPackTest` sends
     * both on every run.
     */
    @Test
    fun aFailedCertificateRenewsByReplacingItsIssuingConditionAtItsPlace() {
        for ((fixture, place) in listOf("certificate-failed.json" to 1, "certificate-failed-issuing-first.json" to 0)) {
            val failed = reading(fixture)
            assertEquals(HealthState.FAILED, failed.health, fixture)
            assertEquals(listOf("renew-after-failure-$place"), failed.reading.actionIds, fixture)
            assertEquals("1", failed.field("Failed attempts"), fixture)
            val content = rig.content(File(rig.fixtures, fixture).readText())
            val plan = rig.runtime.plan(CERTIFICATE, "v1", "renew-after-failure-$place", content, AT)
            val request = assertIs<DescriptorPlan.Planned>(plan, fixture).request
            val body = checkNotNull(request.body)
            assertTrue(body.startsWith("""[{"op":"test","path":"/metadata/uid","""), body)
            assertTrue(""""op":"test","path":"/status/conditions/$place/type","value":"Issuing"""" in body, body)
            assertTrue(""""op":"replace","path":"/status/conditions/$place"""" in body, body)
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(request, production = false))
            // Its issuer is of another group: shown as not allowed, never looked up as cert-manager's Issuer.
            assertEquals(
                listOf(RelationRef.NotAllowed("ExampleIssuer.issuer.pock8s-a5c.example")),
                failed.relations.single { it.name == "Issuer" }.refs,
            )
        }
    }

    /** A Certificate's Secret by `spec.secretName`; a request's Certificate by its owner reference and its revision. */
    @Test
    fun aCertificateNamesItsSecretAndARequestItsCertificateAndRevision() {
        val ready = reading("certificate-ready.json")
        assertEquals(
            listOf(RelationRef.Target(GroupKind.SECRET, NAMESPACE, "web-tls")),
            ready.relations.single { it.name == "Secret" }.refs,
        )
        assertEquals(
            listOf(RelationRef.Target(ISSUER, NAMESPACE, "ca")),
            ready.relations.single { it.name == "Issuer" }.refs,
        )
        val request = reading("certificaterequest-renewal-pending.json")
        assertEquals("2", request.cell("Revision"))
        assertEquals(HealthState.PROGRESSING, request.health)
        assertEquals(
            listOf(RelationRef.Target(CERTIFICATE, NAMESPACE, "stuck")),
            request.relations.single { it.name == "Certificate" }.refs,
        )
        assertEquals(HealthState.FAILED, reading("certificaterequest-denied.json").health)
        assertEquals(HealthState.FAILED, reading("certificaterequest-failed.json").health)
    }

    /**
     * A Certificate cert-manager has not read yet has no conditions to add Issuing to: the server would refuse the patch
     * after the typed confirmation, so Renew is not offered. Recorded with cert-manager's controller scaled to zero.
     */
    @Test
    fun renewIsNotOfferedOnACertificateWithoutConditions() {
        val fresh = reading("certificate-no-status.json")
        assertEquals(emptyList(), fresh.reading.actionIds)
        assertEquals(null, fresh.health)
    }

    /**
     * cert-manager reads an `issuerRef` that names no kind as an Issuer of the Certificate's namespace: the relation finds
     * it, on the Certificate and on its request alike.
     */
    @Test
    fun anIssuerRefWithOnlyANameIsTheIssuerOfTheNamespace() {
        for (fixture in listOf("certificate-issuer-by-name.json", "certificaterequest-issuer-by-name.json")) {
            assertEquals(
                listOf(RelationRef.Target(ISSUER, NAMESPACE, "ca")),
                reading(fixture).relations.single { it.name == "Issuer" }.refs,
                fixture,
            )
        }
    }

    private companion object {
        val AT: Instant = Instant.parse("2026-12-22T19:40:00Z")
        const val NAMESPACE = "pock8s-a5c-cm"
        val CERTIFICATE = GroupKind("cert-manager.io", "Certificate")
        val ISSUER = GroupKind("cert-manager.io", "Issuer")
    }
}
