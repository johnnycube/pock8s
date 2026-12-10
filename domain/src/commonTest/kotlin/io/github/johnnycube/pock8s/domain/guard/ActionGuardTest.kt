package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class ActionGuardDecisionTest {
    private val time = TestTimeSource()
    private val authority = TestWriteAuthority(time, sha256 = fakeSha256)
    private val window = authority.window
    private val guard = authority.guard

    private fun request(
        verb: ActionVerb,
        target: GroupKind = GroupKind("apps", "Deployment"),
        names: List<String> = listOf("api"),
        owned: Boolean = false,
        namespace: String? = "shop",
    ) = if (verb == ActionVerb.DELETE && names.size == 1) {
        readDelete(target, namespace, names.single(), controller = if (owned) GroupKind.REPLICA_SET else null)
    } else {
        ActionRequest(verb, target, namespace, names, replicas = if (verb == ActionVerb.SCALE) 2 else null)
    }

    private fun proceed(tier: RiskTier, friction: Friction, delay: Duration = Duration.ZERO) = GuardDecision.Proceed(tier, friction, delay)

    @Test
    fun readsNeverNeedAWindow() {
        assertEquals(proceed(RiskTier.T0_READ, Friction.None), guard.decide(request(ActionVerb.LOGS), prodCluster))
    }

    @Test
    fun productionIsReadOnlyUntilTheWindowOpens() {
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.SCALE), prodCluster))
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(execRequest(), prodCluster))
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.PORT_FORWARD, GroupKind.POD), prodCluster))
        window.openNow(prodCluster.id)
        assertEquals(
            proceed(RiskTier.T1_REVERSIBLE, Friction.ConfirmSheet(holdToConfirm = true)),
            guard.decide(request(ActionVerb.SCALE), prodCluster),
        )
    }

    @Test
    fun aWindowOnOneClusterDoesNotOpenAnother() {
        val otherProd = ClusterProfile(ClusterId("prod-us"), "prod-us", "PUS", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
        window.openNow(prodCluster.id)
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.SCALE), otherProd))
    }

    @Test
    fun frictionOutsideProduction() {
        assertEquals(proceed(RiskTier.T1_REVERSIBLE, Friction.UndoSnackbar), guard.decide(request(ActionVerb.SCALE), labCluster))
        assertEquals(
            proceed(RiskTier.T2_DESTRUCTIVE_SMALL, Friction.ConfirmSheet(holdToConfirm = false), 5.seconds),
            guard.decide(request(ActionVerb.DELETE, GroupKind.POD, owned = true), labCluster),
        )
        assertEquals(
            proceed(RiskTier.T2_DESTRUCTIVE_SMALL, Friction.DiffConfirm(holdToConfirm = false)),
            guard.decide(request(ActionVerb.APPLY, GroupKind("", "ConfigMap")).revised(body = """{"kind":"ConfigMap"}"""), labCluster),
        )
        assertEquals(
            proceed(
                RiskTier.T3_DESTRUCTIVE_WIDE,
                Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "api", showOwnedObjectCounts = false),
                5.seconds,
            ),
            guard.decide(request(ActionVerb.DELETE), labCluster),
        )
    }

    @Test
    fun frictionInsideTheProductionWindow() {
        window.openNow(prodCluster.id)
        assertEquals(
            proceed(RiskTier.T2_DESTRUCTIVE_SMALL, Friction.ConfirmSheet(holdToConfirm = true), 5.seconds),
            guard.decide(request(ActionVerb.DELETE, GroupKind.POD, owned = true), prodCluster),
        )
        assertEquals(
            proceed(
                RiskTier.T3_DESTRUCTIVE_WIDE,
                Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_COUNT, "4", showOwnedObjectCounts = true),
                5.seconds,
            ),
            guard.decide(request(ActionVerb.DELETE, GroupKind.POD, names = listOf("a", "b", "c", "d")), prodCluster),
        )
    }

    @Test
    fun aClusterBehindAWindowGetsProductionFrictionWhateverItsEnvironment() {
        // Review M6: every import starts behind a window, so an unrecognised name is treated as production.
        val imported = labCluster.copy(writePolicy = WritePolicy.WRITE_WINDOW)
        window.openNow(imported.id)
        val scale = guard.decide(request(ActionVerb.SCALE), imported)
        assertEquals(proceed(RiskTier.T1_REVERSIBLE, Friction.ConfirmSheet(holdToConfirm = true)), scale)
        assertEquals(
            proceed(RiskTier.T2_DESTRUCTIVE_SMALL, Friction.ConfirmSheet(holdToConfirm = true), 5.seconds),
            guard.decide(request(ActionVerb.DELETE, GroupKind.POD, owned = true), imported),
        )
        // A scale without a count could be to zero there: the name is typed (M4-2 review L3).
        val blind = request(ActionVerb.SCALE).revised(replicas = null)
        val decided = guard.decide(blind, imported) as GuardDecision.Proceed
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, decided.tier)
        assertIs<Friction.TypedConfirmation>(decided.friction)
    }

    /** M4-2 review L3, the reviewer's probe: on production a scale to zero asks for more than a scale to one. */
    @Test
    fun onProductionAScaleToZeroAsksForTheNameAndAScaleToOneForTheHold() {
        val production = labCluster.copy(environment = Environment.PRODUCTION, writePolicy = WritePolicy.OPEN)
        fun scale(n: Int) = ActionRequest(
            ActionVerb.SCALE, GroupKind.DEPLOYMENT, "shop", listOf("web"), subresource = "scale", patchType = PatchType.MERGE,
            body = """{"spec":{"replicas":$n}}""", replicas = n,
        )
        val zero = assertIs<GuardDecision.Proceed>(guard.decide(scale(0), production))
        val one = assertIs<GuardDecision.Proceed>(guard.decide(scale(1), production))
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web", true), zero.friction)
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true), one.friction)
    }

    @Test
    fun aRequestWhosePartsContradictEachOtherIsRefused() {
        val deployment = GroupKind("apps", "Deployment")
        val scaleBody = """{"spec":{"replicas":2}}"""
        fun scale(body: String?, replicas: Int? = 2, type: PatchType? = PatchType.MERGE) = ActionRequest(
            ActionVerb.SCALE, deployment, "shop", listOf("api"), subresource = "scale", patchType = type, body = body, replicas = replicas,
        )
        assertIs<GuardDecision.Proceed>(guard.decide(scale(scaleBody), labCluster))
        // The body is what the server gets; the count is what the tier is made of. They must agree.
        assertIs<GuardDecision.Refused>(guard.decide(scale("""{"spec":{"replicas":0}}"""), labCluster))
        assertIs<GuardDecision.Refused>(guard.decide(scale(scaleBody, replicas = null), labCluster))
        assertIs<GuardDecision.Refused>(guard.decide(scale("""{"spec":{"replicas":2},"x":{"replicas":0}}"""), labCluster))
        val jsonPatch = scale("""[{"op":"replace","path":"/spec/replicas","value":0}]""", type = PatchType.JSON)
        assertIs<GuardDecision.Refused>(guard.decide(jsonPatch, labCluster))
        // The scale subresource takes a scale only, and a delete or a create takes no subresource.
        val patchScale = scale(scaleBody).revised(verb = ActionVerb.PATCH, replicas = null)
        assertIs<GuardDecision.Refused>(guard.decide(patchScale, labCluster))
        val deleteStatus = request(ActionVerb.DELETE, GroupKind.POD, owned = true).revised(subresource = "status")
        assertIs<GuardDecision.Refused>(guard.decide(deleteStatus, labCluster))
        assertIs<GuardDecision.Refused>(guard.decide(request(ActionVerb.CREATE).revised(subresource = "eviction"), labCluster))
    }

    @Test
    fun aWriteWithoutItsObjectsIsRefused() {
        assertIs<GuardDecision.Refused>(guard.decide(request(ActionVerb.RESTART, names = emptyList()), labCluster))
        // A namespaced create may use generateName. A cluster-scoped one is wide and must name what it creates.
        assertIs<GuardDecision.Proceed>(guard.decide(request(ActionVerb.CREATE, names = emptyList()), labCluster))
        assertIs<GuardDecision.Refused>(guard.decide(request(ActionVerb.CREATE, names = emptyList(), namespace = null), labCluster))
    }

    /**
     * A blank name would make the typed confirmation of a wide delete answerable by an empty field. No Kubernetes object
     * has a blank name or spaces around it, so the guard refuses the request.
     */
    @Test
    fun aBlankNameIsRefusedSoNothingTypedCanConfirm() {
        for (name in listOf("", " ", "\t", "\u3000", " api", "api\n")) {
            assertIs<GuardDecision.Refused>(guard.decide(request(ActionVerb.DELETE, names = listOf(name)), labCluster), "'$name'")
            assertIs<GuardDecision.Refused>(guard.decide(request(ActionVerb.DELETE, names = listOf("api", name)), labCluster), "'$name'")
            assertIs<GuardDecision.Refused>(guard.decide(request(ActionVerb.RESTART, names = listOf(name)), labCluster), "'$name'")
        }
    }

    /**
     * A shell on production is confirmed by typing its container's name, so the container gets the
     * same care as a name: blank, padded or not a name Kubernetes allows is refused, on every cluster. A shell without
     * one at all (no body the gateway could read) is refused too.
     */
    @Test
    fun aShellIsConfirmedByItsContainerWhichMustBeAName() {
        window.openNow(prodCluster.id)
        val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.CONTAINER_NAME, "api", true)
        assertEquals(proceed(RiskTier.T3_DESTRUCTIVE_WIDE, typed), guard.decide(execRequest(pod = "api-7d9c8f6b5-x2kqz"), prodCluster))
        for (container in listOf(" ", "\t", "\u3000", " api", "api ", "API", "a/b")) {
            for (cluster in listOf(prodCluster, labCluster)) {
                assertIs<GuardDecision.Refused>(guard.decide(execRequest(container = container), cluster), "'$container'")
            }
        }
        for (cluster in listOf(prodCluster, labCluster)) {
            assertIs<GuardDecision.Refused>(guard.decide(ActionRequest(ActionVerb.EXEC, GroupKind.POD, "shop", listOf("api-1")), cluster))
        }
    }
}

class GuardPermitTest {
    private val time = TestTimeSource()
    private val authority = TestWriteAuthority(time, sha256 = fakeSha256)
    private val window = authority.window
    private val guard = authority.guard
    private val scale = ActionRequest(ActionVerb.SCALE, GroupKind("apps", "Deployment"), "shop", listOf("api"), replicas = 3)
    private val deleteDeployment = ActionRequest(ActionVerb.DELETE, GroupKind("apps", "Deployment"), "shop", listOf("api"))
    private val deletePod = readDelete(GroupKind.POD, "shop", "api-1", controller = GroupKind.REPLICA_SET)
    private val create = ActionRequest(ActionVerb.CREATE, GroupKind("", "ConfigMap"), "shop", listOf("cfg"), body = """{"data":{"a":"1"}}""")

    private suspend fun permit(request: ActionRequest, cluster: ClusterProfile, confirmation: Confirmation): GuardPermit =
        assertIs<ConfirmOutcome.Permitted>(guard.confirm(request, cluster, confirmation)).permit

    @Test
    fun noPermitWithoutTheMatchingConfirmation() = runTest {
        // T3 needs the typed name. Tapping a sheet, or typing something else, is not enough.
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(deleteDeployment, labCluster, Confirmation.Implicit()))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(deleteDeployment, labCluster, Confirmation.Sheet(held = true)))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(deleteDeployment, labCluster, Confirmation.Typed("ap")))
        permit(deleteDeployment, labCluster, Confirmation.Typed("api"))

        // Hold to confirm on production cannot be replaced by a tap.
        window.openNow(prodCluster.id)
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(scale, prodCluster, Confirmation.Sheet(held = false)))
        permit(scale, prodCluster, Confirmation.Sheet(held = true))

        // A create is confirmed by the diff; an edit or an apply needs its dry run's receipt too (DryRunReceiptTest).
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(create, labCluster, Confirmation.Sheet(held = true)))
        permit(create, labCluster, Confirmation.DiffAccepted())
    }

    @Test
    fun readsAndClosedWindowsGetNoPermit() = runTest {
        val logs = ActionRequest(ActionVerb.LOGS, GroupKind.POD, "shop", listOf("api-1"))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(logs, labCluster, Confirmation.Implicit()))
        assertEquals(ConfirmOutcome.RequiresWriteWindow, guard.confirm(scale, prodCluster, Confirmation.Sheet(held = true)))
    }

    @Test
    fun aPermitIsSingleUse() = runTest {
        val permit = permit(scale, labCluster, Confirmation.Implicit())
        assertIs<Redemption.Granted>(guard.redeem(permit, scale, labCluster))
        assertEquals(Redemption.Refused(Redemption.Reason.UNKNOWN_OR_USED), guard.redeem(permit, scale, labCluster))
    }

    @Test
    fun aPermitIsBoundToWhatWasConfirmed() = runTest {
        val permit = permit(create, labCluster, Confirmation.DiffAccepted())
        val otherBody = create.revised(body = """{"data":{"a":"2"}}""")
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(permit, otherBody, labCluster))
        // A failed redemption burns the permit, so a retry needs a new confirmation.
        assertEquals(Redemption.Refused(Redemption.Reason.UNKNOWN_OR_USED), guard.redeem(permit, create, labCluster))

        val forLab = permit(scale, labCluster, Confirmation.Implicit())
        val otherLab = labCluster.copy(id = ClusterId("lab-2"))
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(forLab, scale, otherLab))

        val forApi = permit(scale, labCluster, Confirmation.Implicit())
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(forApi, scale.revised(names = listOf("db")), labCluster))
        val forShop = permit(scale, labCluster, Confirmation.Implicit())
        val otherNamespace = scale.revised(namespace = "kube-system")
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(forShop, otherNamespace, labCluster))
    }

    @Test
    fun permitsExpireWithinSeconds() = runTest {
        val permit = permit(scale, labCluster, Confirmation.Implicit())
        time += ActionGuard.DEFAULT_PERMIT_LIFETIME
        assertEquals(Redemption.Refused(Redemption.Reason.EXPIRED), guard.redeem(permit, scale, labCluster))
    }

    @Test
    fun aDeleteCannotBeSentBeforeItsCancelDelay() = runTest {
        val early = permit(deletePod, labCluster, Confirmation.Sheet(held = false))
        time += 4.seconds
        assertEquals(Redemption.Refused(Redemption.Reason.NOT_YET_SENDABLE), guard.redeem(early, deletePod, labCluster))

        val onTime = permit(deletePod, labCluster, Confirmation.Sheet(held = false))
        time += 5.seconds
        assertIs<Redemption.Granted>(guard.redeem(onTime, deletePod, labCluster))
    }

    @Test
    fun theSnackbarCancelsAPendingPermit() = runTest {
        val permit = permit(deletePod, labCluster, Confirmation.Sheet(held = false))
        guard.cancel(permit)
        time += 5.seconds
        assertEquals(Redemption.Refused(Redemption.Reason.UNKNOWN_OR_USED), guard.redeem(permit, deletePod, labCluster))
    }

    @Test
    fun lockingCancelsEveryPendingPermit() = runTest {
        window.openNow(prodCluster.id)
        val onProd = permit(scale, prodCluster, Confirmation.Sheet(held = true))
        val onLab = permit(scale, labCluster, Confirmation.Implicit())
        window.closeAll()
        assertEquals(Redemption.Refused(Redemption.Reason.CANCELLED), guard.redeem(onProd, scale, prodCluster))
        assertEquals(Redemption.Refused(Redemption.Reason.CANCELLED), guard.redeem(onLab, scale, labCluster))
    }

    @Test
    fun theWindowIsCheckedAgainAtSendTime() = runTest {
        window.openNow(prodCluster.id)
        val closed = permit(scale, prodCluster, Confirmation.Sheet(held = true))
        window.close(prodCluster.id)
        assertEquals(Redemption.Refused(Redemption.Reason.WINDOW_CLOSED), guard.redeem(closed, scale, prodCluster))

        // A window closed and opened again is a new window. Permits of the old one are gone.
        window.openNow(prodCluster.id)
        val reopened = permit(scale, prodCluster, Confirmation.Sheet(held = true))
        window.close(prodCluster.id)
        window.openNow(prodCluster.id)
        assertEquals(Redemption.Refused(Redemption.Reason.WINDOW_CLOSED), guard.redeem(reopened, scale, prodCluster))
    }

    @Test
    fun theRiskIsCheckedAgainAtSendTime() = runTest {
        // The facts a delete's tier rests on are part of what the permit binds: other facts are another request.
        val permit = permit(deletePod, labCluster, Confirmation.Sheet(held = false))
        time += 5.seconds
        val orphan = readDelete(GroupKind.POD, "shop", "api-1", controller = null)
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(permit, orphan, labCluster))

        // The cluster became production with an open policy: friction rose, so the confirmation no longer counts.
        val scalePermit = permit(scale, labCluster, Confirmation.Implicit())
        val nowProduction = labCluster.copy(environment = Environment.PRODUCTION, writePolicy = WritePolicy.OPEN)
        assertEquals(Redemption.Refused(Redemption.Reason.RISK_CHANGED), guard.redeem(scalePermit, scale, nowProduction))
    }

    @Test
    fun concurrentRedemptionsGrantExactlyOnce() = runTest {
        val permit = permit(scale, labCluster, Confirmation.Implicit())
        val results = withContext(Dispatchers.Default) {
            (1..64).map { async { guard.redeem(permit, scale, labCluster) } }.awaitAll()
        }
        assertEquals(1, results.count { it is Redemption.Granted })
    }
}
