package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.core.StatusCause
import io.github.johnnycube.kubekmp.core.StatusDetails
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MAX_SERVER_TEXT
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Which refusals the channel tells as admission's (M4-8 A4b review, M2), from the reviewer's probes: a webhook's or a
 * policy's by the words the API server starts it with, for a group with hyphens too; and every 403 that is not RBAC's
 * own words, since PodSecurity, ResourceQuota, LimitRanger and a namespace being terminated answer 403 and none of them is
 * a permission the user lacks. Only a webhook's or a policy's is told as admission control's; every other one as the
 * cluster's, in neutral words (re-review L-a). The real texts are checked live in A5.
 */
class AdmissionTest {
    private fun api(code: Int, message: String) = KubeException.Api(KubeStatus(code = code, status = "Failure", message = message))

    @Test
    fun aPolicyOrAWebhookIsAdmissionInAGroupWithHyphensToo() {
        val messages = listOf(
            "configmaps \"s\" is forbidden: ValidatingAdmissionPolicy 'p' with binding 'b' denied request: no",
            "certificates.cert-manager.io \"web\" is forbidden: ValidatingAdmissionPolicy 'p' with binding 'b' denied request: no",
            "externalsecrets.external-secrets.io \"db\" is forbidden: admission webhook \"w.example.com\" denied the request: no",
            "certificates.cert-manager.io \"web\" is forbidden: ValidatingAdmissionPolicy 'p' denied request: no",
        )
        // Not only a 403, which is admission's whenever it is not RBAC's: a webhook may answer 409 or 422 as well.
        for (message in messages) {
            for (code in listOf(403, 409, 422)) {
                assertEquals(
                    KubeFailure.AdmissionDenied(code, message, byWebhookOrPolicy = true),
                    Admission.denial(api(code, message)),
                    "$code $message",
                )
            }
        }
    }

    @Test
    fun onlyTheLeadingWordsMakeARefusalAdmissions() {
        assertNull(
            Admission.denial(api(409, "Operation cannot be fulfilled on configmaps \"admission webhook\": the object has been modified")),
        )
        assertNull(Admission.denial(api(403, "configmaps \"s\" is forbidden: User \"admission webhook\" cannot patch resource")))
        assertNull(Admission.denial(api(409, " admission webhook \"w\" denied the request: x")))
    }

    @Test
    fun a403IsAMissingPermissionOnlyInRbacsOwnWords() {
        val rbac = listOf(
            "configmaps \"s\" is forbidden: User \"ada\" cannot patch resource \"configmaps\" in API group \"\" in the namespace \"shop\"",
            "configmaps is forbidden: User \"system:serviceaccount:ci:deployer\" cannot create resource \"configmaps\" in API group \"\" " +
                "in the namespace \"shop\"",
            "certificates.cert-manager.io \"web\" is forbidden: User \"ada\" cannot patch resource \"certificates\" in API group " +
                "\"cert-manager.io\" in the namespace \"shop\"",
            "forbidden: User \"ada\" cannot get path \"/apis\"",
            "",
            "   ",
        )
        for (message in rbac) assertNull(Admission.denial(api(403, message)), message)

        // The reviewer's probe took PodSecurity as no admission's; the decision on 403s makes it the cluster's refusal in its
        // words, never called admission control's.
        val refusals = listOf(
            "pods \"p\" is forbidden: violates PodSecurity \"restricted:latest\": runAsNonRoot != true (pod or container \"app\" " +
                "must set securityContext.runAsNonRoot=true)",
            "pods \"p\" is forbidden: exceeded quota: compute, requested: limits.cpu=2, used: limits.cpu=3, limited: limits.cpu=4",
            "pods \"p\" is forbidden: [maximum cpu usage per Container is 1, but limit is 2]",
            "configmaps \"s\" is forbidden: unable to create new content in namespace shop because it is being terminated",
            "deployments.apps is forbidden: exceeded quota: objects, requested: count/deployments.apps=1",
        )
        for (message in refusals) {
            assertEquals(KubeFailure.AdmissionDenied(403, message, byWebhookOrPolicy = false), Admission.denial(api(403, message)), message)
        }
        // Another code without admission's words keeps its meaning (a 422 is the API server's own, a 409 a conflict).
        assertNull(Admission.denial(api(422, "pods \"p\" is invalid: spec.containers: Required value")))
    }

    @Test
    fun aRefusalOfASecretThatExistsKeepsThePolicysNameAndHidesTheRest() {
        val secret = Json.parseToJsonElement("""{"apiVersion":"v1","kind":"Secret","stringData":{"p":"hunter2-long"}}""").jsonObject
        val values = SecretValues.of(secret, GroupKind.SECRET).overStored()
        fun shown(message: String): KubeFailure.AdmissionDenied? = api(403, message).let { Admission.denial(it, values.scrubbed(it)) }

        val bound = "secrets \"db\" is forbidden: ValidatingAdmissionPolicy 'pw.example.com' with binding 'b' denied request: old was x"
        assertEquals(
            "ValidatingAdmissionPolicy 'pw.example.com' with binding 'b' denied request: ${SecretValues.HIDDEN_MESSAGE}",
            assertNotNull(shown(bound)).message,
        )
        val unbound = "secrets \"db\" is forbidden: ValidatingAdmissionPolicy 'pw.example.com' denied request: old was x"
        assertEquals(
            "ValidatingAdmissionPolicy 'pw.example.com' denied request: ${SecretValues.HIDDEN_MESSAGE}",
            assertNotNull(shown(unbound)).message,
        )
        val podSecurity = "secrets \"db\" is forbidden: exceeded quota: secrets, requested: count/secrets=1, old value x"
        val quota = assertNotNull(shown(podSecurity))
        assertEquals(SecretValues.HIDDEN_MESSAGE, quota.message)
        assertFalse("old value" in quota.message)
        assertFalse(quota.byWebhookOrPolicy, "the policy's name is gone, and so is the claim that admission control refused it")
        assertTrue(assertNotNull(shown(bound)).byWebhookOrPolicy)
    }

    /**
     * RBAC's other shapes (the reviewer's probes D3): an escalation check in lower case, the owner-reference check's
     * sentence before RBAC's words, a name holding an escaped quote, and the reviewer's further RBAC texts. A proxy in
     * front of the API server that answers a Status of its own is the cluster's refusal; one that answers no Status
     * carries no message and is a missing permission.
     */
    @Test
    fun rbacsOtherShapesStayAMissingPermission() {
        val rbac = listOf(
            "roles.rbac.authorization.k8s.io \"r\" is forbidden: user \"ada\" (groups=[\"system:authenticated\"]) is attempting to " +
                "grant RBAC permissions not currently held:\n{APIGroups:[\"\"], Resources:[\"secrets\"], Verbs:[\"get\"]}",
            "pods \"p\" is forbidden: cannot set blockOwnerDeletion if an ownerReference refers to a resource you can't set " +
                "finalizers on: User \"ada\" cannot update resource \"replicasets/finalizers\" in API group \"apps\" in the namespace \"shop\"",
            "widgets.example.com \"a\\\"b\" is forbidden: User \"ada\" cannot patch resource \"widgets\" in API group \"example.com\" " +
                "in the namespace \"shop\"",
            "deployments.apps \"web\" is forbidden: User \"system:serviceaccount:ci:deployer\" cannot patch resource " +
                "\"deployments/scale\" in API group \"apps\" in the namespace \"shop\"",
            "users \"bob\" is forbidden: User \"ada\" cannot impersonate resource \"users\" in API group \"\" at the cluster scope",
            "pods \"p\" is forbidden: User \"system:node:n1\" cannot patch resource \"pods\" in API group \"\" in the namespace " +
                "\"shop\": node \"n1\" can only update pod status",
            "configmaps \"s\" is forbidden: User \"ada@corp\" cannot patch resource \"configmaps\" in API group \"\" in the namespace " +
                "\"shop\": User does not have access to the resource in Azure. Update role assignment to allow access.",
            "forbidden: User \"\" cannot get path \"/\"",
            "\n",
        )
        for (message in rbac) assertNull(Admission.denial(api(403, message)), message)
        assertNull(Admission.denial(KubeException.Api(KubeStatus(code = 403, status = "Failure", reason = "Forbidden"))), "no Status")

        // The escalation's words without RBAC's sentence, or after another lead, are no missing permission.
        val others = listOf(
            "access denied by the gateway",
            "roles.rbac.authorization.k8s.io \"r\" is forbidden: user \"ada\" is not allowed here",
            "pods \"p\" is forbidden: cannot set blockOwnerDeletion: refused",
        )
        for (message in others) {
            assertEquals(KubeFailure.AdmissionDenied(403, message, byWebhookOrPolicy = false), Admission.denial(api(403, message)), message)
        }
    }

    /**
     * The refusals k3s 1.37.3 sent (M4-8 A5, recorded by `LiveManifestTest` against `pock8s-test` and by hand in the
     * probes before it, whose names the last lines keep), word for word but where a line says otherwise: Pod Security's
     * list of fields is shortened, and a policy's 422 on a custom resource was not recorded (only its 403 was), so that
     * line is the recorded 403's text with the other code. The webhook's were recorded on ConfigMaps. A webhook's message
     * has no `is forbidden:` lead and its code is the webhook's own (400 for one without explanation, 401 too); a policy's
     * has the lead, with reason Forbidden (403) or Invalid (422). Pod
     * Security, a quota, a limit range and a terminating namespace are the cluster's refusal; RBAC's words, a service
     * account's, the escalation check's with its groups, and 1.37's constrained impersonation's, a missing permission.
     */
    @Test
    fun theTextsK3s137SentAreClassifiedAsTheyWereRecorded() {
        val webhook = "admission webhook \"probe.pock8s-it-mf.example\" denied the request"
        for (code in listOf(400, 401, 403, 409, 422)) {
            val message = "$webhook: pock8s-it webhook says no with code$code"
            assertEquals(
                KubeFailure.AdmissionDenied(code, message, byWebhookOrPolicy = true),
                Admission.denial(api(code, message)),
                message,
            )
        }
        val silent = "$webhook without explanation"
        assertEquals(KubeFailure.AdmissionDenied(400, silent, byWebhookOrPolicy = true), Admission.denial(api(400, silent)))
        assertNull(Admission.denial(api(500, "$webhook: pock8s-it webhook says no with code500")), "a 5xx stays unknown")
        val unreachable = "Internal error occurred: failed calling webhook \"down.pock8s-it-mf.example\": failed to call webhook: Post " +
            "\"https://172.26.0.1:1/validate?timeout=5s\": dial tcp 172.26.0.1:1: connect: connection refused"
        assertNull(Admission.denial(api(500, unreachable)))

        fun policy(label: String) =
            "ValidatingAdmissionPolicy 'pock8s-it-mf-policy-$label' with binding 'pock8s-it-mf-policy-$label' denied request: " +
                "pock8s-it $label says no"
        val policies = listOf(
            403 to "configmaps \"c-forbidden\" is forbidden: " + policy("forbidden"),
            422 to "configmaps \"c-invalid\" is forbidden: " + policy("invalid"),
            403 to "gadgets.pock8s-it-mf.example \"g1\" is forbidden: " + policy("forbidden"),
            // Not recorded: the custom resource's text with the code of reason Invalid.
            422 to "gadgets.pock8s-it-mf.example \"g1\" is forbidden: " + policy("forbidden"),
        )
        for ((code, message) in policies) {
            assertEquals(
                KubeFailure.AdmissionDenied(code, message, byWebhookOrPolicy = true),
                Admission.denial(api(code, message)),
                message,
            )
        }

        val cluster = listOf(
            "pods \"small\" is forbidden: violates PodSecurity \"restricted:latest\": allowPrivilegeEscalation != false (container " +
                "\"main\" must set securityContext.allowPrivilegeEscalation=false)",
            "configmaps \"over\" is forbidden: exceeded quota: quota, requested: configmaps=1, used: configmaps=1, limited: configmaps=1",
            "pods \"big\" is forbidden: maximum cpu usage per Container is 100m, but limit is 1",
            "configmaps \"late\" is forbidden: unable to create new content in namespace pock8s-it-mf-cluster-gone because it is being " +
                "terminated",
        )
        for (message in cluster) {
            assertEquals(KubeFailure.AdmissionDenied(403, message, byWebhookOrPolicy = false), Admission.denial(api(403, message)), message)
        }

        val user = "system:serviceaccount:pock8s-it-probe:limited"
        val groups = "(groups=[\"system:serviceaccounts\" \"system:serviceaccounts:pock8s-it-probe\" \"system:authenticated\"])"
        val rbac = listOf(
            "secrets \"s1\" is forbidden: User \"$user\" cannot patch resource \"secrets\" in API group \"\" in the namespace " +
                "\"pock8s-it-probe\"",
            "configmaps \"newone\" is forbidden: User \"$user\" cannot create resource \"configmaps\" in API group \"\" in the namespace " +
                "\"pock8s-it-probe\"",
            "roles.rbac.authorization.k8s.io \"more\" is forbidden: user \"$user\" $groups is attempting to grant RBAC permissions not " +
                "currently held:\n{APIGroups:[\"\"], Resources:[\"secrets\"], Verbs:[\"delete\"]}",
            "configmaps is forbidden: User \"$user\" cannot impersonate-on:user-info:list resource \"configmaps\" in API group \"\" " +
                "in the namespace \"pock8s-it-probe\"",
        )
        for (message in rbac) assertNull(Admission.denial(api(403, message)), message)
        assertEquals(listOf("patch", "create", null, null), rbac.map { SecretValues.rbacVerb(api(403, it)) })
        assertEquals(listOf(false, false, true, false), rbac.map { SecretValues.escalation(api(403, it)) })
    }

    /** M16: a webhook's message reaches a sheet, so a megabyte of it is cut. */
    @Test
    fun aLongRefusalIsCut() {
        val message = "admission webhook \"a.b.c\" denied the request: " + "x".repeat(1_000_000)
        val denied = assertIs<KubeFailure.AdmissionDenied>(Admission.denial(api(403, message)))
        assertEquals(MAX_SERVER_TEXT, denied.message.length)
    }

    /** M16: each cause is cut, so the number of them must be too. */
    @Test
    fun aLongListOfCausesIsCut() {
        fun refused(code: Int, message: String, causes: Int) = KubeException.Api(
            KubeStatus(
                code = code,
                message = message,
                details = StatusDetails(causes = List(causes) { StatusCause("FieldValueInvalid", "no $it", "data.k$it") }),
            ),
        )
        val webhook = "admission webhook \"a.b.c\" denied the request: no"
        fun denied(causes: Int) = assertIs<KubeFailure.AdmissionDenied>(Admission.denial(refused(403, webhook, causes))).causes
        fun invalid(causes: Int) =
            assertIs<KubeFailure.Invalid>(EditAnswers.failure(refused(422, "bad", causes), ActionVerb.UPDATE, versioned = true)).causes
        for (cut in listOf(denied(50_000), invalid(50_000))) {
            assertEquals(MAX_INVALID_CAUSES, cut.size)
            assertEquals(InvalidCause("data.k48", "FieldValueInvalid", "no 48"), cut[48])
            assertEquals("and 49951 more", cut.last().message)
        }
        assertEquals("no 49", denied(MAX_INVALID_CAUSES).last().message)
        assertEquals("no 49", invalid(MAX_INVALID_CAUSES).last().message)
    }
}
