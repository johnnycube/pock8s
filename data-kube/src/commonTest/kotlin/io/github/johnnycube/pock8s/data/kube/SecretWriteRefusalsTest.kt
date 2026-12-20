package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.EditFixtures.Rig
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRETS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRET_REF
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.EditRequests
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertIs

/**
 * A refused write to a Secret that exists hides the server's free text (M4-8 A3 review), so the refusal is judged on the
 * server's own answer, once, before that text is hidden (M4-8 A4b re-review): RBAC's 403 and a 403 without a message
 * stay a missing permission through the gateway's own mapping, for every verb that writes such a Secret, dry run and
 * send alike; never a refusal by the cluster's admission checks.
 */
class SecretWriteRefusalsTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    private fun forbidden(message: String?) =
        KubeException.Api(KubeStatus(code = 403, status = "Failure", reason = "Forbidden", message = message))

    private fun rbac(verb: String) =
        "secrets \"db\" is forbidden: User \"ada\" cannot $verb resource \"secrets\" in API group \"\" in the namespace \"team-a\""

    @Test
    fun rbacsAndABlank403OnAnExistingSecretStayAMissingPermission() = runTest {
        val rig = Rig().apply {
            client.server = lab.endpoint.server.url
            client.put(SECRETS_RESOURCE, EditFixtures.secret())
        }
        val base = rig.open(SECRET_REF)
        val body = rig.ready(base, base.text.replace("team: payments", "team: billing")).body
        val authority = TestWriteAuthority(clusters = FakeClusterRepository(listOf(lab)))
        val writes = writeChannel(
            lab.id,
            ClientHolder { rig.client },
            authority.guard,
            FakeDiscoveryPort(DiscoveryState.Ready(EditFixtures.CATALOG)),
            fingerprints = rig.masking.fingerprints,
        ).writes
        val label = StandardFixtures.request(
            ActionVerb.LABEL,
            GroupKind.SECRET,
            "team-a",
            "db",
            StandardChange.Metadata(MetadataField.LABELS, mapOf("tier" to "web"), emptySet()),
        )
        val patch = ActionRequest(
            ActionVerb.PATCH,
            GroupKind.SECRET,
            "team-a",
            listOf("db"),
            patchType = PatchType.MERGE,
            body = """{"metadata":{"labels":{"tier":"gold"}}}""",
        )
        val requests = listOf(
            Triple(label, Verb.PATCH, "patch"),
            Triple(patch, Verb.PATCH, "patch"),
            Triple(ActionRequest(ActionVerb.DELETE, GroupKind.SECRET, "team-a", listOf("db")), Verb.DELETE, "delete"),
            Triple(ActionRequest(ActionVerb.UPDATE, GroupKind.SECRET, "team-a", listOf("db"), body = body), Verb.UPDATE, "update"),
            Triple(EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "db", body), Verb.PATCH, "patch"),
        )
        for ((request, verb, rbacVerb) in requests) {
            for (dryRun in listOf(true, false)) {
                for (message in listOf(rbac(rbacVerb), "", null)) {
                    rig.client.failNext(verb, forbidden(message))
                    val result = writes.send(authority.ticket(lab.id, request, dryRun))
                    val failed = assertIs<WriteResult.Failed>(result, "${request.verb} dryRun=$dryRun [$message]")
                    assertIs<KubeFailure.Forbidden>(failed.failure, "${request.verb} dryRun=$dryRun [$message]: ${failed.failure}")
                }
            }
        }
    }
}
