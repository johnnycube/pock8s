package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** An Issuer that signs with the CA in [caSecret], or a ClusterIssuer that signs with the certificate's own key. */
internal data class DemoIssuer(override val meta: DemoMeta, val caSecret: String?) : DemoObject

/** A Certificate of cert-manager. Its Secret is only named: the demo has no key and no certificate. */
internal data class DemoCertificate(
    override val meta: DemoMeta,
    val commonName: String,
    val dnsNames: List<String>,
    val issuer: ObjectRef,
    val secret: String,
    val isCa: Boolean,
    val issuedAt: Instant,
    val revision: Int = 1,
    /** Since when somebody waits for the next one, after Renew. */
    val renewing: Instant? = null,
    /** How long each one lasts. One that signs others lasts longer than those it signs. */
    val lasts: Duration = LASTS,
) : DemoObject {
    /** When the certificate that was asked for is there. */
    val due: Instant? get() = renewing?.plus(ISSUED_IN)

    fun at(now: Instant): DemoCertificate {
        val issued = due?.takeIf { it <= now } ?: return this
        return copy(meta = meta.copy(version = meta.version + 1), issuedAt = issued, revision = revision + 1, renewing = null)
    }

    companion object {
        /** cert-manager's defaults: ninety days, renewed after two thirds of them. */
        val LASTS = 90.days

        /** From Renew to the new certificate. */
        val ISSUED_IN = 3.seconds

        const val CONTROLLER = "system:serviceaccount:kube-system:cert-manager"
    }
}

/** The request behind the certificate there is now; cert-manager keeps no older one unless it is told to. */
internal data class DemoCertificateRequest(override val meta: DemoMeta, val issuer: ObjectRef) : DemoObject {
    companion object {
        fun of(certificate: DemoCertificate): DemoCertificateRequest {
            val owner = certificate.ref
            val annotations = mapOf(
                "cert-manager.io/certificate-name" to owner.name,
                "cert-manager.io/certificate-revision" to certificate.revision.toString(),
            )
            val name = "${owner.name}-${certificate.revision}"
            val meta = DemoMeta(
                DemoCatalog.CERTIFICATE_REQUEST,
                owner.namespace,
                name,
                certificate.issuedAt,
                annotations = annotations,
                owner = owner,
                generation = 1,
            )
            return DemoCertificateRequest(meta, certificate.issuer)
        }
    }
}

/**
 * The one patch the demo takes: Renew of the cert-manager pack, which adds the Issuing condition to a Certificate's status. The
 * request carries it as a text, so the text is compared with the only one it may be; none is read or carried out.
 */
internal object DemoRenewal {
    const val REASON = "ManuallyTriggered"
    const val MESSAGE = "Certificate re-issuance manually triggered"

    fun isAskedBy(request: ActionRequest): Boolean {
        val uid = request.expectedUid ?: return false
        val body = request.body ?: return false
        val shape = request.verb == ActionVerb.PATCH && request.patchType == PatchType.JSON && request.subresource == "status" &&
            request.target == DemoCatalog.CERTIFICATE && request.change == null && !request.force
        val before = BEFORE.replace(UID, uid)
        val time = body.removePrefix(before).removeSuffix(AFTER)
        return shape && body == before + time + AFTER && time.length == TIME && time.none { it == '"' || it == '\\' }
    }

    private const val UID = "{uid}"

    /** A time in whole seconds in UTC. */
    private const val TIME = 20
    private const val BEFORE = """[{"op":"test","path":"/metadata/uid","value":"$UID"},""" +
        """{"op":"add","path":"/status/conditions/-","value":{"type":"Issuing","status":"True","reason":"$REASON",""" +
        """"message":"$MESSAGE","lastTransitionTime":""""
    private const val AFTER = "\"}}]"
}
