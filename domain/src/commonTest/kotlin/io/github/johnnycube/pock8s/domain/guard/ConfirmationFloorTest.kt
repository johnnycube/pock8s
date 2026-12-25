package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.TestTimeSource

/**
 * What each friction takes for an answer, with the answers of the releases before the typed one written out: a hold is also
 * answered by the exact text, and by nothing else that was refused before. The guard gives both ways to every hold and
 * knows no setting, so this is the floor whatever a cluster's settings say.
 */
class ConfirmationFloorTest {
    private val time = TestTimeSource()
    private val authority = TestWriteAuthority(time, sha256 = fakeSha256)
    private val guard = authority.guard

    /** The kinds of friction of the releases before, as their own names: the guard's types may change, this table may not. */
    private enum class Asks { NOTHING, TAP, HOLD, DIFF_TAP, DIFF_HOLD, TEXT }

    private class Case(val name: String, val request: ActionRequest, val cluster: ClusterProfile, val asks: Asks, val text: String)

    /** Holds because of its write window alone, as every imported cluster does at first. */
    private val stagingCluster = ClusterProfile(ClusterId("stage"), "staging", "STG", Environment.STAGING, WritePolicy.WRITE_WINDOW)

    /** Holds because of its environment alone. */
    private val openProdCluster = ClusterProfile(ClusterId("prod-open"), "prod-open", "PRO", Environment.PRODUCTION, WritePolicy.OPEN)

    private val deployment = GroupKind("apps", "Deployment")
    private val body = """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"cfg","namespace":"shop"},"data":{"a":"2"}}"""
    private val scale = ActionRequest(ActionVerb.SCALE, deployment, "shop", listOf("api"), replicas = 2)
    private val patch = ActionRequest(ActionVerb.LABEL, deployment, "shop", listOf("api"))
        .revised(change = StandardChange.Metadata(MetadataField.LABELS, mapOf("tier" to "web"), emptySet()))
    private val bulk = scale.revised(names = listOf("api", "web", "worker"))
    private val edit = ActionRequest.edit(ActionVerb.UPDATE, GroupKind.CONFIG_MAP, "shop", "cfg", body, RiskTier.T0_READ)
    private val apply = ActionRequest.edit(ActionVerb.APPLY, GroupKind.CONFIG_MAP, "shop", "cfg", body, RiskTier.T0_READ)
    private val pod = readDelete(GroupKind.POD, "shop", "api-1", controller = GroupKind.REPLICA_SET)
    private val job = readDelete(GroupKind("batch", "Job"), "shop", "nightly")
    private val pods = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf("api-1", "api-2", "api-3"))
    private val forward = PortForwardRequests.request(PortForwardTarget(ObjectRef(GroupKind.POD, "shop", "api-1"), podPort = 8080))
    private val namespace = ActionRequest(ActionVerb.DELETE, GroupKind.NAMESPACE, null, listOf("shop"))

    private val cases = listOf(
        Case("scale, lab", scale, labCluster, Asks.NOTHING, "api"),
        Case("label, lab", patch, labCluster, Asks.TAP, "api"),
        Case("scale of three, lab", bulk, labCluster, Asks.TAP, "3"),
        Case("edit, lab", edit, labCluster, Asks.DIFF_TAP, "cfg"),
        Case("apply, lab", apply, labCluster, Asks.DIFF_TAP, "cfg"),
        Case("delete of a controlled pod, lab", pod, labCluster, Asks.TAP, "api-1"),
        Case("delete of a job, lab", job, labCluster, Asks.TAP, "nightly"),
        Case("delete of three pods, lab", pods, labCluster, Asks.TEXT, "3"),
        Case("delete of a namespace, lab", namespace, labCluster, Asks.TEXT, "shop"),
        Case("scale, production", scale, prodCluster, Asks.HOLD, "api"),
        Case("label, production", patch, prodCluster, Asks.HOLD, "api"),
        Case("scale of three, production", bulk, prodCluster, Asks.HOLD, "3"),
        Case("edit, production", edit, prodCluster, Asks.DIFF_HOLD, "cfg"),
        Case("apply, production", apply, prodCluster, Asks.DIFF_HOLD, "cfg"),
        Case("delete of a controlled pod, production", pod, prodCluster, Asks.HOLD, "api-1"),
        Case("delete of a job, production", job, prodCluster, Asks.HOLD, "nightly"),
        Case("delete of three pods, production", pods, prodCluster, Asks.TEXT, "3"),
        Case("delete of a namespace, production", namespace, prodCluster, Asks.TEXT, "shop"),
        Case("shell, production", execRequest(), prodCluster, Asks.TEXT, "api"),
        Case("port-forward, production", forward, prodCluster, Asks.TEXT, "8080"),
    ) + listOf(stagingCluster, openProdCluster).flatMap { cluster ->
        listOf(
            Case("scale, ${cluster.name}", scale, cluster, Asks.HOLD, "api"),
            Case("label, ${cluster.name}", patch, cluster, Asks.HOLD, "api"),
            Case("edit, ${cluster.name}", edit, cluster, Asks.DIFF_HOLD, "cfg"),
            Case("apply, ${cluster.name}", apply, cluster, Asks.DIFF_HOLD, "cfg"),
            Case("delete of a controlled pod, ${cluster.name}", pod, cluster, Asks.HOLD, "api-1"),
            Case("delete of a namespace, ${cluster.name}", namespace, cluster, Asks.TEXT, "shop"),
            Case("shell, ${cluster.name}", execRequest(), cluster, Asks.TEXT, "api"),
        )
    }

    /** A shell on production asks for a window whatever the cluster's policy, so every cluster but the lab's gets one. */
    private fun openWindows() = listOf(prodCluster, stagingCluster, openProdCluster).forEach { authority.window.openNow(it.id) }

    /** What the releases before took. */
    private fun takenBefore(case: Case, answer: Confirmation): Boolean = when (case.asks) {
        Asks.NOTHING -> answer is Confirmation.Implicit
        Asks.TAP -> answer is Confirmation.Sheet
        Asks.HOLD -> answer is Confirmation.Sheet && answer.held
        Asks.DIFF_TAP -> answer is Confirmation.DiffAccepted
        Asks.DIFF_HOLD -> answer is Confirmation.DiffAccepted && answer.held
        Asks.TEXT -> answer is Confirmation.Typed && answer.text.trim() == case.text
    }

    /** With the receipt of an accepted dry run where the request needs one, so only the answer decides. */
    private suspend fun answers(case: Case): List<Confirmation> {
        val receipt = if (case.request.verb == ActionVerb.UPDATE || case.request.verb == ActionVerb.APPLY) {
            val ticket = assertNotNull(guard.dryRunTicket(case.request, case.cluster))
            assertNotNull(ticket.takeSend())
            assertNotNull(guard.dryRunReceipt(ticket))
        } else {
            null
        }
        val texts = listOf(" ${case.text} ", case.text.uppercase() + "x", case.text.dropLast(1), "", " ", "Deployment", "4") + case.text
        return listOf(
            Confirmation.Implicit(),
            Confirmation.Sheet(held = false),
            Confirmation.Sheet(held = true),
            Confirmation.DiffAccepted(receipt, held = false),
            Confirmation.DiffAccepted(receipt, held = true),
        ) + texts.map { Confirmation.Typed(it, receipt) }
    }

    @Test
    fun everyAnswerTakenBeforeIsStillTakenAndTheOnlyNewOneIsTheExactText() = runTest {
        openWindows()
        for (case in cases) {
            for (answer in answers(case)) {
                val holds = case.asks == Asks.HOLD || case.asks == Asks.DIFF_HOLD
                val typed = holds && answer is Confirmation.Typed && answer.text.trim() == case.text
                val permitted = guard.confirm(case.request, case.cluster, answer) is ConfirmOutcome.Permitted
                assertEquals(takenBefore(case, answer) || typed, permitted, "${case.name}: $answer")
            }
        }
    }

    @Test
    fun aTappedSheetNeverAnswersAHold() = runTest {
        authority.window.openNow(prodCluster.id)
        for (answer in listOf(Confirmation.Sheet(held = false), Confirmation.DiffAccepted(held = false), Confirmation.Implicit())) {
            assertIs<ConfirmOutcome.Rejected>(guard.confirm(scale, prodCluster, answer), "$answer")
        }
    }

    @Test
    fun aTypedTextNeverAnswersASheetWithoutAHold() = runTest {
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(patch, labCluster, Confirmation.Typed("api")))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(scale, labCluster, Confirmation.Typed("api")))
    }

    /** An edit whose hold is typed still needs the dry run the user saw. */
    @Test
    fun theTextOfAnEditNeedsItsDryRunToo() = runTest {
        authority.window.openNow(prodCluster.id)
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), guard.confirm(edit, prodCluster, Confirmation.Typed("cfg")))
    }

    /** The permit binds the guard's own friction, which knows no setting: a change of it between the two takes nothing back. */
    @Test
    fun aPermitFromATypedHoldRedeems() = runTest {
        authority.window.openNow(prodCluster.id)
        val permitted = assertIs<ConfirmOutcome.Permitted>(guard.confirm(scale, prodCluster, Confirmation.Typed("api")))
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true), permitted.permit.friction)
        assertIs<Redemption.Granted>(guard.redeem(permitted.permit, scale, prodCluster))
    }

    /** The text for a hold is added to the guard's friction for the sheet; none of the guard's own decisions carries one. */
    @Test
    fun theGuardsOwnDecisionsCarryNoText() {
        openWindows()
        for (case in cases) {
            val friction = assertIs<GuardDecision.Proceed>(guard.decide(case.request, case.cluster), case.name).friction
            val typed = when (friction) {
                is Friction.ConfirmSheet -> friction.typed
                is Friction.DiffConfirm -> friction.typed
                else -> null
            }
            assertNull(typed, case.name)
        }
    }
}
