package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.TestTimeSource

/**
 * The guard confirms an edit or an apply only on the receipt of an accepted dry run of exactly its bytes (M4-1),
 * issued by itself, at most ten minutes ago, for this cluster and server, with no lock since.
 */
class DryRunReceiptTest {
    private val time = TestTimeSource()
    private val clusters = FakeClusterRepository()
    private val authority = TestWriteAuthority(time, sha256 = fakeSha256, clusters = clusters)
    private val guard = authority.guard
    private val window = authority.window
    private val body = """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"cfg","namespace":"shop"},"data":{"a":"2"}}"""
    private val update = ActionRequest.edit(ActionVerb.UPDATE, GroupKind.CONFIG_MAP, "shop", "cfg", body, RiskTier.T0_READ)

    /** The receipt the guard gives for an accepted dry run of [request] on [cluster]. */
    private suspend fun ActionGuard.receipt(request: ActionRequest, cluster: ClusterProfile = labCluster): DryRunReceipt {
        val ticket = assertNotNull(dryRunTicket(request, cluster))
        assertNotNull(ticket.takeSend(), "the port takes it")
        return assertNotNull(dryRunReceipt(ticket))
    }

    private suspend fun confirm(request: ActionRequest, confirmation: Confirmation, cluster: ClusterProfile = labCluster) =
        guard.confirm(request, cluster, confirmation)

    @Test
    fun anEditIsConfirmedOnTheReceiptOfItsDryRun() = runTest {
        val receipt = guard.receipt(update)
        assertIs<ConfirmOutcome.Permitted>(confirm(update, Confirmation.DiffAccepted(receipt)))
        // A receipt holds for its time, not for one confirmation: a lapsed send is confirmed again without a dry run.
        assertIs<ConfirmOutcome.Permitted>(confirm(update, Confirmation.DiffAccepted(receipt)))
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(update, Confirmation.DiffAccepted()))
    }

    @Test
    fun aReceiptOfAnotherGuardIsRefused() = runTest {
        val other = TestWriteAuthority(time, sha256 = fakeSha256, clusters = clusters).guard
        val foreign = other.receipt(update)
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(update, Confirmation.DiffAccepted(foreign)))
    }

    @Test
    fun aReceiptForOtherBytesIsRefused() = runTest {
        val receipt = guard.receipt(update)
        val edited = update.revised(body = body.replace("\"2\"", "\"3\""))
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(edited, Confirmation.DiffAccepted(receipt)))
        // Nor for another object, another verb, another floor or a takeover.
        for (other in listOf(
            update.revised(names = listOf("other")),
            // Another kind of the same tier, so only the receipt can refuse it (review L5).
            update.revised(target = GroupKind.SERVICE),
            update.revised(target = GroupKind.DEPLOYMENT),
            update.revised(namespace = "kube-system"),
            update.revised(verb = ActionVerb.APPLY),
            update.revised(minimumTier = RiskTier.T2_DESTRUCTIVE_SMALL),
        )) {
            assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(other, Confirmation.DiffAccepted(receipt)), "$other")
        }
    }

    @Test
    fun aReceiptOlderThanTenMinutesIsRefused() = runTest {
        val receipt = guard.receipt(update)
        time += 10.minutes
        assertIs<ConfirmOutcome.Permitted>(confirm(update, Confirmation.DiffAccepted(receipt)))
        time += 1.nanoseconds
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(update, Confirmation.DiffAccepted(receipt)))
    }

    @Test
    fun aReceiptFromBeforeALockIsRefused() = runTest {
        val receipt = guard.receipt(update)
        window.closeAll()
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(update, Confirmation.DiffAccepted(receipt)))
    }

    @Test
    fun aReceiptForAnotherClusterIsRefused() = runTest {
        val receipt = guard.receipt(update)
        val otherLab = labCluster.copy(id = ClusterId("lab-2"))
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(update, Confirmation.DiffAccepted(receipt), otherLab))
        // The same registration pointed at another server since the dry run: what the diff showed is another cluster.
        val stored = assertNotNull(clusters.find(labCluster.id))
        clusters.save(stored.copy(endpoint = Fixtures.endpoint("https://elsewhere.example.com:6443")))
        assertEquals(
            ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN),
            guard.confirm(update, labCluster.id, Confirmation.DiffAccepted(receipt)),
        )
    }

    @Test
    fun onlyAnAcceptedDryRunOfAnEditGetsAReceipt() = runTest {
        // A ticket the port did not take: the dry run never went out.
        assertNull(guard.dryRunReceipt(assertNotNull(guard.dryRunTicket(update, labCluster))))
        // A ticket of another guard.
        val other = TestWriteAuthority(time, sha256 = fakeSha256, clusters = clusters).guard
        val foreign = assertNotNull(other.dryRunTicket(update, labCluster)).also { it.takeSend() }
        assertNull(guard.dryRunReceipt(foreign))
        // Another verb: a delete's dry run is no edit's.
        val delete = ActionRequest(ActionVerb.DELETE, GroupKind.CONFIG_MAP, "shop", listOf("cfg"))
        assertNull(guard.dryRunReceipt(assertNotNull(guard.dryRunTicket(delete, labCluster)).also { it.takeSend() }))
        // A lock between the dry run and its answer.
        val locked = assertNotNull(guard.dryRunTicket(update, labCluster)).also { it.takeSend() }
        window.closeAll()
        assertNull(guard.dryRunReceipt(locked))
    }

    /**
     * Every write confirmed on a diff needs the receipt of its dry run, a create too (M4-8 design, finding 2): a
     * create of one namespaced object of a common kind is T2 and gets the diff confirmation, so without this a diff
     * accepted with no receipt would confirm it.
     */
    @Test
    fun aCreateIsConfirmedOnlyOnTheReceiptOfItsDryRun() = runTest {
        val create = ActionRequest(ActionVerb.CREATE, GroupKind.CONFIG_MAP, "shop", listOf("cfg"), body = body)
        assertEquals(
            GuardDecision.Proceed(RiskTier.T2_DESTRUCTIVE_SMALL, Friction.DiffConfirm(holdToConfirm = false)),
            guard.decide(create, labCluster),
        )
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(create, Confirmation.DiffAccepted()))
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(create, Confirmation.DiffAccepted(guard.receipt(update))))
        val receipt = guard.receipt(create)
        assertIs<ConfirmOutcome.Permitted>(confirm(create, Confirmation.DiffAccepted(receipt)))
        assertEquals(
            ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN),
            confirm(create.revised(body = "{}"), Confirmation.DiffAccepted(receipt)),
        )
        // Wide: the name is typed, with the receipt.
        val wide = ActionRequest(ActionVerb.CREATE, GroupKind.NAMESPACE, null, listOf("shop-2"), body = """{"kind":"Namespace"}""")
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(wide, Confirmation.Typed("shop-2")))
        assertIs<ConfirmOutcome.Permitted>(confirm(wide, Confirmation.Typed("shop-2", guard.receipt(wide))))
    }

    @Test
    fun aRealTicketGetsNoReceipt() = runTest {
        val permit = assertIs<ConfirmOutcome.Permitted>(confirm(update, Confirmation.DiffAccepted(guard.receipt(update)))).permit
        val granted = assertIs<Redemption.Granted>(guard.redeem(permit, update, labCluster))
        assertNotNull(granted.ticket.takeSend())
        assertNull(guard.dryRunReceipt(granted.ticket))
    }

    @Test
    fun theDiffIsHeldOnProduction() = runTest {
        window.openNow(prodCluster.id)
        assertEquals(
            GuardDecision.Proceed(RiskTier.T2_DESTRUCTIVE_SMALL, Friction.DiffConfirm(holdToConfirm = true)),
            guard.decide(update, prodCluster),
        )
        val receipt = guard.receipt(update, prodCluster)
        assertIs<ConfirmOutcome.Rejected>(confirm(update, Confirmation.DiffAccepted(receipt, held = false), prodCluster))
        assertIs<ConfirmOutcome.Permitted>(confirm(update, Confirmation.DiffAccepted(receipt, held = true), prodCluster))
        assertEquals(
            GuardDecision.Proceed(RiskTier.T2_DESTRUCTIVE_SMALL, Friction.DiffConfirm(holdToConfirm = false)),
            guard.decide(update, labCluster),
        )
    }

    /**
     * Opening the window again (re-authentication, the biometric prompt) is no lock and no trip to the background: the
     * receipt holds. A lock does not, also when the window is opened again after it.
     */
    @Test
    fun openingTheWindowAgainKeepsTheReceipt() = runTest {
        window.openNow(prodCluster.id)
        val receipt = guard.receipt(update, prodCluster)
        window.openNow(prodCluster.id)
        assertIs<ConfirmOutcome.Permitted>(confirm(update, Confirmation.DiffAccepted(receipt, held = true), prodCluster))
        window.closeAll()
        window.openNow(prodCluster.id)
        assertEquals(
            ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN),
            confirm(update, Confirmation.DiffAccepted(receipt, held = true), prodCluster),
        )
    }

    @Test
    fun atT3TheNameIsTypedWithTheReceipt() = runTest {
        val secret = ActionRequest.edit(ActionVerb.UPDATE, GroupKind.SECRET, "shop", "db", """{"kind":"Secret"}""", RiskTier.T0_READ)
        val typed = assertIs<GuardDecision.Proceed>(guard.decide(secret, labCluster))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, typed.tier)
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "db", false), typed.friction)
        val receipt = guard.receipt(secret)
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(secret, Confirmation.Typed("db")))
        assertIs<ConfirmOutcome.Rejected>(confirm(secret, Confirmation.DiffAccepted(receipt)))
        assertIs<ConfirmOutcome.Permitted>(confirm(secret, Confirmation.Typed("db", receipt)))
    }

    @Test
    fun anOverwriteIsT3() = runTest {
        val overwrite = update.revised(minimumTier = RiskTier.T3_DESTRUCTIVE_WIDE)
        val decided = assertIs<GuardDecision.Proceed>(guard.decide(overwrite, labCluster))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, decided.tier)
        assertIs<Friction.TypedConfirmation>(decided.friction)
        // The receipt binds the floor: the dry run of the overwrite confirms the overwrite.
        val receipt = guard.receipt(overwrite)
        assertIs<ConfirmOutcome.Rejected>(confirm(overwrite, Confirmation.DiffAccepted(receipt)))
        assertIs<ConfirmOutcome.Permitted>(confirm(overwrite, Confirmation.Typed("cfg", receipt)))
    }

    @Test
    fun forceIsT3AndOnlyOnAnApply() = runTest {
        val apply = ActionRequest.edit(ActionVerb.APPLY, GroupKind.CONFIG_MAP, "shop", "cfg", body, RiskTier.T0_READ)
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, (guard.decide(apply, labCluster) as GuardDecision.Proceed).tier)
        val forced = apply.revised(force = true)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, (guard.decide(forced, labCluster) as GuardDecision.Proceed).tier)
        assertIs<GuardDecision.Refused>(guard.decide(update.revised(force = true), labCluster))
        assertIs<GuardDecision.Refused>(
            guard.decide(
                ActionRequest(
                    ActionVerb.PATCH,
                    GroupKind.CONFIG_MAP,
                    "shop",
                    listOf("cfg"),
                    body = "{}",
                    patchType = PatchType.MERGE,
                ).revised(force = true),
                labCluster,
            ),
        )
        // The permit binds it: a forced apply is not redeemed for the plain one, nor the reverse.
        val permit = assertIs<ConfirmOutcome.Permitted>(confirm(forced, Confirmation.Typed("cfg", guard.receipt(forced)))).permit
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(permit, apply, labCluster))
        // A receipt of the plain apply does not confirm the forced one.
        assertEquals(ConfirmOutcome.Rejected(ActionGuard.DRY_RUN_AGAIN), confirm(forced, Confirmation.Typed("cfg", guard.receipt(apply))))
    }

    @Test
    fun anEditWritesOneWholeObject() = runTest {
        for (malformed in listOf(
            update.revised(names = listOf("a", "b")),
            update.revised(body = null),
            update.revised(body = ""),
            update.revised(subresource = "status"),
            update.revised(patchType = PatchType.MERGE),
        )) {
            assertIs<GuardDecision.Refused>(guard.decide(malformed, labCluster), "$malformed")
        }
    }
}
