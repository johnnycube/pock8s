package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.WritePolicy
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
    private val window = WriteWindow(time)
    private val guard = ActionGuard(window, fakeSha256, time)

    private fun request(
        verb: ActionVerb,
        target: GroupKind = GroupKind("apps", "Deployment"),
        names: List<String> = listOf("api"),
        owned: Boolean = false,
        namespace: String? = "shop",
    ) = ActionRequest(verb, target, namespace, names, ownedByController = owned, replicas = if (verb == ActionVerb.SCALE) 2 else null)

    private fun proceed(tier: RiskTier, friction: Friction, delay: Duration = Duration.ZERO) = GuardDecision.Proceed(tier, friction, delay)

    @Test
    fun readsNeverNeedAWindow() {
        assertEquals(proceed(RiskTier.T0_READ, Friction.None), guard.decide(request(ActionVerb.LOGS), prodCluster))
    }

    @Test
    fun productionIsReadOnlyUntilTheWindowOpens() {
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.SCALE), prodCluster))
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.EXEC, GroupKind.POD), prodCluster))
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.PORT_FORWARD, GroupKind.POD), prodCluster))
        window.open(prodCluster.id)
        assertEquals(
            proceed(RiskTier.T1_REVERSIBLE, Friction.ConfirmSheet(holdToConfirm = true)),
            guard.decide(request(ActionVerb.SCALE), prodCluster),
        )
    }

    @Test
    fun aWindowOnOneClusterDoesNotOpenAnother() {
        val otherProd = ClusterProfile(ClusterId("prod-us"), "prod-us", "PUS", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
        window.open(prodCluster.id)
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
            proceed(RiskTier.T2_DESTRUCTIVE_SMALL, Friction.DiffConfirm),
            guard.decide(request(ActionVerb.APPLY, GroupKind("", "ConfigMap")), labCluster),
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
        window.open(prodCluster.id)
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
    fun aWriteWithoutItsObjectsIsRefused() {
        assertIs<GuardDecision.Refused>(guard.decide(request(ActionVerb.RESTART, names = emptyList()), labCluster))
        // A namespaced create may use generateName. A cluster-scoped one is wide and must name what it creates.
        assertIs<GuardDecision.Proceed>(guard.decide(request(ActionVerb.CREATE, names = emptyList()), labCluster))
        assertIs<GuardDecision.Refused>(guard.decide(request(ActionVerb.CREATE, names = emptyList(), namespace = null), labCluster))
    }
}

class GuardPermitTest {
    private val time = TestTimeSource()
    private val window = WriteWindow(time)
    private val guard = ActionGuard(window, fakeSha256, time)
    private val scale = ActionRequest(ActionVerb.SCALE, GroupKind("apps", "Deployment"), "shop", listOf("api"), replicas = 3)
    private val deleteDeployment = ActionRequest(ActionVerb.DELETE, GroupKind("apps", "Deployment"), "shop", listOf("api"))
    private val deletePod = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf("api-1"), ownedByController = true)
    private val apply = ActionRequest(ActionVerb.APPLY, GroupKind("", "ConfigMap"), "shop", listOf("cfg"), body = """{"data":{"a":"1"}}""")

    private suspend fun permit(request: ActionRequest, cluster: ClusterProfile, confirmation: Confirmation): GuardPermit =
        assertIs<ConfirmOutcome.Permitted>(guard.confirm(request, cluster, confirmation)).permit

    @Test
    fun noPermitWithoutTheMatchingConfirmation() = runTest {
        // T3 needs the typed name. Tapping a sheet, or typing something else, is not enough.
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(deleteDeployment, labCluster, Confirmation.Implicit))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(deleteDeployment, labCluster, Confirmation.Sheet(held = true)))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(deleteDeployment, labCluster, Confirmation.Typed("ap")))
        permit(deleteDeployment, labCluster, Confirmation.Typed("api"))

        // Hold to confirm on production cannot be replaced by a tap.
        window.open(prodCluster.id)
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(scale, prodCluster, Confirmation.Sheet(held = false)))
        permit(scale, prodCluster, Confirmation.Sheet(held = true))

        // Apply is confirmed by the diff.
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(apply, labCluster, Confirmation.Sheet(held = true)))
        permit(apply, labCluster, Confirmation.DiffAccepted)
    }

    @Test
    fun readsAndClosedWindowsGetNoPermit() = runTest {
        val logs = ActionRequest(ActionVerb.LOGS, GroupKind.POD, "shop", listOf("api-1"))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(logs, labCluster, Confirmation.Implicit))
        assertEquals(ConfirmOutcome.RequiresWriteWindow, guard.confirm(scale, prodCluster, Confirmation.Sheet(held = true)))
    }

    @Test
    fun aPermitIsSingleUse() = runTest {
        val permit = permit(scale, labCluster, Confirmation.Implicit)
        assertEquals(Redemption.Granted, guard.redeem(permit, scale, labCluster))
        assertEquals(Redemption.Refused(Redemption.Reason.UNKNOWN_OR_USED), guard.redeem(permit, scale, labCluster))
    }

    @Test
    fun aPermitIsBoundToWhatWasConfirmed() = runTest {
        val permit = permit(apply, labCluster, Confirmation.DiffAccepted)
        val otherBody = apply.copy(body = """{"data":{"a":"2"}}""")
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(permit, otherBody, labCluster))
        // A failed redemption burns the permit, so a retry needs a new confirmation.
        assertEquals(Redemption.Refused(Redemption.Reason.UNKNOWN_OR_USED), guard.redeem(permit, apply, labCluster))

        val forLab = permit(scale, labCluster, Confirmation.Implicit)
        val otherLab = labCluster.copy(id = ClusterId("lab-2"))
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(forLab, scale, otherLab))

        val forApi = permit(scale, labCluster, Confirmation.Implicit)
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(forApi, scale.copy(names = listOf("db")), labCluster))
        val forShop = permit(scale, labCluster, Confirmation.Implicit)
        val otherNamespace = scale.copy(namespace = "kube-system")
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(forShop, otherNamespace, labCluster))
    }

    @Test
    fun permitsExpireWithinSeconds() = runTest {
        val permit = permit(scale, labCluster, Confirmation.Implicit)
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
        assertEquals(Redemption.Granted, guard.redeem(onTime, deletePod, labCluster))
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
        window.open(prodCluster.id)
        val onProd = permit(scale, prodCluster, Confirmation.Sheet(held = true))
        val onLab = permit(scale, labCluster, Confirmation.Implicit)
        window.closeAll()
        assertEquals(Redemption.Refused(Redemption.Reason.CANCELLED), guard.redeem(onProd, scale, prodCluster))
        assertEquals(Redemption.Refused(Redemption.Reason.CANCELLED), guard.redeem(onLab, scale, labCluster))
    }

    @Test
    fun theWindowIsCheckedAgainAtSendTime() = runTest {
        window.open(prodCluster.id)
        val closed = permit(scale, prodCluster, Confirmation.Sheet(held = true))
        window.close(prodCluster.id)
        assertEquals(Redemption.Refused(Redemption.Reason.WINDOW_CLOSED), guard.redeem(closed, scale, prodCluster))

        // A window closed and opened again is a new window. Permits of the old one are gone.
        window.open(prodCluster.id)
        val reopened = permit(scale, prodCluster, Confirmation.Sheet(held = true))
        window.close(prodCluster.id)
        window.open(prodCluster.id)
        assertEquals(Redemption.Refused(Redemption.Reason.WINDOW_CLOSED), guard.redeem(reopened, scale, prodCluster))
    }

    @Test
    fun theRiskIsCheckedAgainAtSendTime() = runTest {
        // Between confirmation and send, the pod lost its owner, so the delete is no longer self-healing.
        val permit = permit(deletePod, labCluster, Confirmation.Sheet(held = false))
        time += 5.seconds
        val orphan = deletePod.copy(ownedByController = false)
        assertEquals(Redemption.Refused(Redemption.Reason.RISK_CHANGED), guard.redeem(permit, orphan, labCluster))

        // The cluster became production with an open policy: friction rose, so the confirmation no longer counts.
        val scalePermit = permit(scale, labCluster, Confirmation.Implicit)
        val nowProduction = labCluster.copy(environment = Environment.PRODUCTION, writePolicy = WritePolicy.OPEN)
        assertEquals(Redemption.Refused(Redemption.Reason.RISK_CHANGED), guard.redeem(scalePermit, scale, nowProduction))
    }

    @Test
    fun concurrentRedemptionsGrantExactlyOnce() = runTest {
        val permit = permit(scale, labCluster, Confirmation.Implicit)
        val results = withContext(Dispatchers.Default) {
            (1..64).map { async { guard.redeem(permit, scale, labCluster) } }.awaitAll()
        }
        assertEquals(1, results.count { it == Redemption.Granted })
    }
}
