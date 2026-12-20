package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.MetadataEdit
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.GuardDecision
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.StandardActions
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.guard.fakeSha256
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.OwnerRef
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PrepareActionTest {
    private val cluster = Fixtures.cluster().id
    private val sessions = FakeClusterSessions()
    private val clock = TestTime()
    private val prepare = PrepareAction(sessions, clock, SequentialIds("f00ba4"))
    private val resources get() = sessions.session(cluster).resources

    private val deploymentRef = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
    private val nodeRef = ObjectRef(GroupKind.NODE, null, "node-1")
    private val cronRef = ObjectRef(GroupKind.CRON_JOB, "shop", "nightly")
    private val podRef = ObjectRef(GroupKind.POD, "shop", "api-1")

    private fun live(detail: ObjectDetail) {
        resources.obj(detail.ref).value = ObjectState.Ready(detail)
    }

    private fun detail(
        ref: ObjectRef,
        spec: FieldNode.Fields = fields(),
        owners: List<OwnerRef> = emptyList(),
        finalizers: List<String> = emptyList(),
    ) = ObjectDetail(ref, "uid-${ref.name}", "1", owners = owners, finalizers = finalizers, content = fields("spec" to spec))

    private suspend fun ready(ref: ObjectRef, action: StandardAction, input: ActionInput = ActionInput.None): ActionPreparation.Ready =
        assertIs<ActionPreparation.Ready>(prepare(cluster, ref, action, input))

    @Test
    fun aScaleNamesItsCountAndOffersTheCountBeforeAsUndo() = runTest(timeout = 10.seconds) {
        live(Fixtures.deploymentDetail())
        val prepared = ready(deploymentRef, StandardAction.SCALE, ActionInput.Replicas(5))
        assertEquals(
            ActionRequest(
                ActionVerb.SCALE,
                GroupKind.DEPLOYMENT,
                "shop",
                listOf("api"),
                subresource = "scale",
                patchType = PatchType.MERGE,
                body = """{"spec":{"replicas":5}}""",
                replicas = 5,
            ),
            prepared.request,
        )
        assertEquals(3, prepared.facts.replicasBefore)
        assertEquals(InverseAction(StandardAction.SCALE, ActionInput.Replicas(3)), prepared.inverse)
    }

    @Test
    fun aScaleOutsideItsRangeIsRefused() = runTest(timeout = 10.seconds) {
        live(Fixtures.deploymentDetail())
        for (count in listOf(-1, PrepareAction.MAX_REPLICAS + 1)) {
            assertEquals(
                ActionPreparation.Refused(ActionPreparation.Reason.INVALID_INPUT),
                prepare(cluster, deploymentRef, StandardAction.SCALE, ActionInput.Replicas(count)),
            )
        }
    }

    @Test
    fun aRestartStampsTheTimeInWholeSeconds() = runTest(timeout = 10.seconds) {
        live(Fixtures.deploymentDetail())
        val prepared = ready(deploymentRef, StandardAction.RESTART)
        assertEquals(StandardChange.Restart(PrepareAction.rfc3339(clock.now())), prepared.request.change)
        assertTrue((prepared.request.change as StandardChange.Restart).restartedAt.matches(Regex("""\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ""")))
        assertNull(prepared.inverse, "a restart has no inverse")
    }

    @Test
    fun theTogglesReadTheObjectAndOfferTheirInverse() = runTest(timeout = 10.seconds) {
        live(detail(nodeRef))
        val cordon = ready(nodeRef, StandardAction.CORDON)
        assertEquals(StandardChange.Unschedulable(true), cordon.request.change)
        assertEquals(InverseAction(StandardAction.UNCORDON, ActionInput.None), cordon.inverse)
        assertEquals(
            ActionPreparation.Refused(ActionPreparation.Reason.ALREADY_DONE),
            prepare(cluster, nodeRef, StandardAction.UNCORDON, ActionInput.None),
        )

        live(detail(cronRef, fields("suspend" to FieldNode.Bool(true))))
        assertEquals(StandardChange.Suspended(false), ready(cronRef, StandardAction.RESUME).request.change)
        assertIs<ActionPreparation.Refused>(prepare(cluster, cronRef, StandardAction.SUSPEND, ActionInput.None))

        live(detail(deploymentRef, fields("paused" to FieldNode.Bool(true))))
        assertEquals(StandardChange.Paused(false), ready(deploymentRef, StandardAction.RESUME_ROLLOUT).request.change)
    }

    @Test
    fun anUndoNamesARevisionOfTheHistoryAndTheDeploymentsUid() = runTest(timeout = 10.seconds) {
        live(detail(deploymentRef))
        resources.histories[deploymentRef] = Outcome.Success(
            listOf(
                RolloutRevision(3, "api-7c9", null, listOf("api:3"), null, current = true),
                RolloutRevision(2, "api-5d4", null, listOf("api:2"), "rollout of 2", current = false),
            ),
        )
        val prepared = ready(deploymentRef, StandardAction.UNDO_ROLLOUT, ActionInput.Revision(2))
        assertEquals(StandardChange.UndoTo(2, "api-5d4", "uid-api"), prepared.request.change)
        assertEquals(2L, prepared.facts.revision?.revision)
        for (revision in listOf(3L, 9L)) {
            assertEquals(
                ActionPreparation.Refused(ActionPreparation.Reason.NO_SUCH_REVISION),
                prepare(cluster, deploymentRef, StandardAction.UNDO_ROLLOUT, ActionInput.Revision(revision)),
                "revision $revision",
            )
        }
    }

    @Test
    fun aPausedDeploymentIsNotUndone() = runTest(timeout = 10.seconds) {
        live(detail(deploymentRef, fields("paused" to FieldNode.Bool(true))))
        assertEquals(
            ActionPreparation.Refused(ActionPreparation.Reason.PAUSED),
            prepare(cluster, deploymentRef, StandardAction.UNDO_ROLLOUT, ActionInput.Revision(1)),
        )
    }

    @Test
    fun runNowNamesAJobAfterTheCronJob() = runTest(timeout = 10.seconds) {
        live(detail(cronRef))
        val prepared = ready(cronRef, StandardAction.RUN_NOW)
        val change = assertIs<StandardChange.RunJob>(prepared.request.change)
        // The last five letters and digits of the id: "f00ba4-1" gives "0ba41".
        assertEquals("nightly-manual-0ba41", change.jobName)
        assertTrue(StandardActions.isJobName(change.jobName), change.jobName)
        assertEquals("uid-nightly", change.cronJobUid)

        val long = ObjectRef(GroupKind.CRON_JOB, "shop", "a".repeat(52))
        live(detail(long))
        val longJob = (ready(long, StandardAction.RUN_NOW).request.change as StandardChange.RunJob).jobName
        assertTrue(longJob.length <= StandardActions.MAX_JOB_NAME && StandardActions.isJobName(longJob), longJob)
    }

    @Test
    fun aMetadataEditIsReadLineByLine() = runTest(timeout = 10.seconds) {
        live(detail(podRef))
        val prepared = ready(podRef, StandardAction.EDIT_LABELS, ActionInput.MetadataLines("tier=web\n\n  canary-  \n"))
        assertEquals(StandardChange.Metadata(MetadataField.LABELS, mapOf("tier" to "web"), setOf("canary")), prepared.request.change)
        val refused = prepare(cluster, podRef, StandardAction.EDIT_LABELS, ActionInput.MetadataLines("tier=web\nbad value=x y"))
        assertEquals(ActionPreparation.InvalidEdit(MetadataEdit.Refused(2, MetadataEdit.Problem.KEY)), refused)
    }

    @Test
    fun aDeleteReadsOwnersFinalizersAndUidFromTheLiveObject() = runTest(timeout = 10.seconds) {
        val owner = OwnerRef(ObjectRef(GroupKind.REPLICA_SET, "shop", "api-5d4"), "uid-rs", controller = true)
        live(detail(podRef, owners = listOf(owner)))
        val owned = ready(podRef, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.BACKGROUND))
        assertEquals(
            StandardChange.Delete.read(podRef, Propagation.BACKGROUND, "uid-api-1", GroupKind.REPLICA_SET, hasFinalizers = false),
            owned.request.change,
        )
        assertTrue(owned.facts.replacedByController)

        live(detail(podRef, finalizers = listOf("example.com/keep")))
        val kept = ready(podRef, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.ORPHAN))
        assertEquals(StandardChange.Delete.read(podRef, Propagation.ORPHAN, "uid-api-1", null, hasFinalizers = true), kept.request.change)
        assertFalse(kept.facts.replacedByController)
        assertTrue(kept.facts.hasFinalizers)
    }

    /**
     * M4-2 review M1, the reviewer's probe as a regression test: a KubeVirt launcher pod has a controller, but nothing
     * recreates it as it was. Its delete is wide, and the screen does not promise a replacement.
     */
    @Test
    fun aPodOfAVirtualMachineIsNotASmallDelete() = runTest(timeout = 10.seconds) {
        val launcher = ObjectRef(GroupKind.POD, "vms", "virt-launcher-db-x7k2p")
        val vmi = OwnerRef(ObjectRef(GroupKind("kubevirt.io", "VirtualMachineInstance"), "vms", "db"), "uid-vmi", controller = true)
        live(detail(launcher, owners = listOf(vmi)))
        val prepared = ready(launcher, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.BACKGROUND))
        assertFalse(prepared.facts.replacedByController)
        val lab = ClusterProfile(ClusterId("lab"), "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
        val decision = TestWriteAuthority(sha256 = fakeSha256).guard.decide(prepared.request, lab)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, assertIs<GuardDecision.Proceed>(decision).tier)
    }

    /** M4-2 review L1: as `kubectl rollout restart`, a paused rollout is resumed first. */
    @Test
    fun aRestartOfAPausedDeploymentIsRefused() = runTest(timeout = 10.seconds) {
        live(detail(deploymentRef, spec = fields("paused" to FieldNode.Bool(true))))
        assertEquals(
            ActionPreparation.Refused(ActionPreparation.Reason.PAUSED),
            prepare(cluster, deploymentRef, StandardAction.RESTART, ActionInput.None),
        )
    }

    @Test
    fun anObjectThatIsGoneOrUnreadableIsNotActedOn() = runTest(timeout = 10.seconds) {
        resources.obj(podRef).value = ObjectState.Deleted(null)
        val gone = prepare(cluster, podRef, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.BACKGROUND))
        assertEquals(ActionPreparation.Refused(ActionPreparation.Reason.GONE), gone)
        val forbidden = KubeFailure.Forbidden(AccessQuery("get", "", "pods", name = "api-1"), "shop")
        resources.obj(podRef).value = ObjectState.Forbidden(forbidden)
        val denied = prepare(cluster, podRef, StandardAction.EDIT_LABELS, ActionInput.MetadataLines("a=b"))
        assertEquals(ActionPreparation.Failed(forbidden), denied)
    }

    @Test
    fun anObjectThatNeverArrivesEndsInATimeout() = runTest(timeout = 30.seconds) {
        val waiting = async { prepare(cluster, podRef, StandardAction.RESTART, ActionInput.None) }
        advanceTimeBy(PrepareAction.READ_WAIT + 1.seconds)
        assertEquals(ActionPreparation.Failed(KubeFailure.Timeout), waiting.await())
    }

    @Test
    fun anActionWithoutItsInputOrOnTheWrongKindIsNotOffered() = runTest(timeout = 10.seconds) {
        live(detail(podRef))
        val notOffered = ActionPreparation.Refused(ActionPreparation.Reason.NOT_OFFERED)
        assertEquals(notOffered, prepare(cluster, podRef, StandardAction.SCALE, ActionInput.None))
        assertEquals(notOffered, prepare(cluster, podRef, StandardAction.CORDON, ActionInput.None))
        assertEquals(notOffered, prepare(cluster, podRef, StandardAction.RESTART, ActionInput.None))
        assertEquals(notOffered, prepare(cluster, podRef, StandardAction.UNDO_ROLLOUT, ActionInput.Revision(1)))
    }
}
