package io.github.johnnycube.pock8s.domain.status

import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlin.test.Test
import kotlin.test.assertEquals

class ConditionHealthTest {
    private fun ready(status: String, reason: String? = null) = ConditionView("Ready", status, reason)

    @Test
    fun readyTrueIsHealthy() {
        assertEquals(HealthState.HEALTHY, ConditionHealth.evaluate(listOf(ready("True"))).state)
        assertEquals(HealthState.HEALTHY, ConditionHealth.evaluate(listOf(ConditionView("Available", "True"))).state)
    }

    @Test
    fun readyFalseIsFailedWithItsReason() {
        val verdict = ConditionHealth.evaluate(listOf(ready("False", "InstallFailed")))
        assertEquals(HealthState.FAILED, verdict.state)
        assertEquals("InstallFailed", verdict.reason)
    }

    @Test
    fun reconcilingTurnsNotReadyIntoProgressing() {
        val conditions = listOf(ready("False", "Progressing"), ConditionView("Reconciling", "True"))
        assertEquals(HealthState.PROGRESSING, ConditionHealth.evaluate(conditions).state)
    }

    @Test
    fun stalledWinsOverEverythingButSuspended() {
        val conditions = listOf(ready("True"), ConditionView("Stalled", "True", "RetriesExceeded"))
        assertEquals(HealthState.FAILED, ConditionHealth.evaluate(conditions).state)
        assertEquals(HealthState.SUSPENDED, ConditionHealth.evaluate(conditions, suspended = true).state)
    }

    @Test
    fun staleObservedGenerationIsProgressing() {
        val verdict = ConditionHealth.evaluate(listOf(ready("True")), generation = 5, observedGeneration = 4)
        assertEquals(HealthState.PROGRESSING, verdict.state)
    }

    @Test
    fun unknownStatusAndMissingConditions() {
        assertEquals(HealthState.PROGRESSING, ConditionHealth.evaluate(listOf(ready("Unknown"))).state)
        assertEquals(HealthVerdict.None, ConditionHealth.evaluate(emptyList()))
        assertEquals(HealthVerdict.None, ConditionHealth.evaluate(listOf(ConditionView("Synced", "True"))))
        assertEquals(null, HealthVerdict.None.shown)
    }

    @Test
    fun rollUpShowsTheStateThatNeedsMostAttention() {
        assertEquals(HealthState.FAILED, HealthState.worstOf(listOf(HealthState.HEALTHY, HealthState.FAILED, HealthState.WARNING)))
        assertEquals(HealthState.HEALTHY, HealthState.worstOf(listOf(HealthState.HEALTHY)))
        assertEquals(HealthState.UNKNOWN, HealthState.worstOf(emptyList()))
    }
}

class PodHealthTest {
    private fun running(name: String = "app", ready: Boolean = true, restarts: Int = 0) =
        ContainerFacts(name, ready, restarts, ContainerState.Running)

    private fun waiting(reason: String, restarts: Int = 0) =
        ContainerFacts("app", ready = false, restartCount = restarts, state = ContainerState.Waiting(reason))

    private fun pod(
        phase: String?,
        vararg containers: ContainerFacts,
        init: List<ContainerFacts> = emptyList(),
        reason: String? = null,
        conditions: List<ConditionView> = emptyList(),
    ) = HealthRules.evaluate(HealthInput(GroupKind.POD, conditions, facts = KindFacts.Pod(phase, reason, containers.toList(), init)))

    @Test
    fun completedPodIsHealthyNotFailed() {
        val completed = ContainerFacts("app", ready = false, state = ContainerState.Terminated("Completed", 0))
        // Ready=False is what the generic rule would see; the pod strategy must not.
        val verdict = HealthRules.evaluate(
            HealthInput(
                GroupKind.POD,
                listOf(ConditionView("Ready", "False", "PodCompleted")),
                facts = KindFacts.Pod("Succeeded", containers = listOf(completed)),
            ),
        )
        assertEquals(HealthVerdict(HealthState.HEALTHY, "Completed"), verdict)
    }

    @Test
    fun startingPodIsProgressing() {
        assertEquals(HealthVerdict(HealthState.PROGRESSING, "ContainersNotReady"), pod("Running", running(ready = false)))
        assertEquals(HealthVerdict(HealthState.PROGRESSING, "ContainerCreating"), pod("Pending", waiting("ContainerCreating")))
        assertEquals(HealthVerdict(HealthState.PROGRESSING, "Pending"), pod("Pending"))
    }

    @Test
    fun crashLoopSurfacesAsTheReason() {
        assertEquals(
            HealthVerdict(HealthState.FAILED, "CrashLoopBackOff"),
            pod("Running", running("sidecar"), waiting("CrashLoopBackOff", restarts = 7)),
        )
        assertEquals(HealthVerdict(HealthState.FAILED, "ImagePullBackOff"), pod("Pending", waiting("ImagePullBackOff")))
    }

    @Test
    fun runningAndReadyIsHealthy() {
        assertEquals(HealthVerdict(HealthState.HEALTHY, "Running"), pod("Running", running(), running("sidecar", restarts = 2)))
    }

    @Test
    fun notReadyAfterARestartIsAWarning() {
        assertEquals(HealthVerdict(HealthState.WARNING, "NotReady"), pod("Running", running(ready = false, restarts = 1)))
    }

    @Test
    fun terminatedWithAnErrorIsFailed() {
        val crashed = ContainerFacts("app", ready = false, restartCount = 1, state = ContainerState.Terminated("OOMKilled", 137))
        assertEquals(HealthVerdict(HealthState.FAILED, "OOMKilled"), pod("Running", crashed))
        assertEquals(HealthVerdict(HealthState.FAILED, "Evicted"), pod("Failed", reason = "Evicted"))
        assertEquals(
            HealthVerdict(HealthState.FAILED, "Error"),
            pod("Failed", ContainerFacts("app", false, 0, ContainerState.Terminated("Error", 1))),
        )
    }

    @Test
    fun unschedulablePodIsAWarning() {
        val verdict = pod("Pending", conditions = listOf(ConditionView("PodScheduled", "False", "Unschedulable")))
        assertEquals(HealthVerdict(HealthState.WARNING, "Unschedulable"), verdict)
    }

    @Test
    fun initContainersShowProgressAndFailures() {
        val done = ContainerFacts("migrate", ready = false, state = ContainerState.Terminated("Completed", 0))
        val runningInit = ContainerFacts("wait", ready = false, state = ContainerState.Running)
        assertEquals(
            HealthVerdict(HealthState.PROGRESSING, "Init:1/2"),
            pod("Pending", waiting("PodInitializing"), init = listOf(done, runningInit)),
        )
        val crashing = ContainerFacts("migrate", ready = false, restartCount = 3, state = ContainerState.Waiting("CrashLoopBackOff"))
        assertEquals(
            HealthVerdict(HealthState.FAILED, "Init:CrashLoopBackOff"),
            pod("Pending", waiting("PodInitializing"), init = listOf(crashing)),
        )
        // A native sidecar keeps running as an init container and counts as done once ready.
        val sidecar = ContainerFacts("proxy", ready = true, state = ContainerState.Running)
        assertEquals(HealthVerdict(HealthState.HEALTHY, "Running"), pod("Running", running(), init = listOf(done, sidecar)))
    }

    @Test
    fun unknownPhaseAndTerminating() {
        assertEquals(HealthState.UNKNOWN, pod("Unknown").state)
        val deleting = HealthRules.evaluate(
            HealthInput(GroupKind.POD, deleting = true, facts = KindFacts.Pod("Running", containers = listOf(running()))),
        )
        assertEquals(HealthVerdict(HealthState.PROGRESSING, "Terminating"), deleting)
    }
}

class ReplicaHealthTest {
    private fun eval(
        kind: GroupKind = GroupKind.DEPLOYMENT,
        replicas: KindFacts.Replicas,
        conditions: List<ConditionView> = emptyList(),
        suspended: Boolean = false,
        generation: Long? = null,
        observed: Long? = null,
    ) = HealthRules.evaluate(HealthInput(kind, conditions, generation, observed, suspended, facts = replicas))

    @Test
    fun allReplicasReadyIsHealthy() {
        for (kind in listOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET, GroupKind.REPLICA_SET)) {
            assertEquals(HealthVerdict(HealthState.HEALTHY, "Ready"), eval(kind, KindFacts.Replicas(3, 3, 3, 3)), kind.toString())
        }
    }

    @Test
    fun rolloutIsProgressing() {
        assertEquals(HealthVerdict(HealthState.PROGRESSING, "2/3 ready"), eval(replicas = KindFacts.Replicas(3, 2, 1, 2)))
        assertEquals(HealthVerdict(HealthState.PROGRESSING, "3/3 ready"), eval(replicas = KindFacts.Replicas(3, 3, 1, 3)))
        assertEquals(
            HealthVerdict(HealthState.PROGRESSING, "Waiting for the controller"),
            eval(replicas = KindFacts.Replicas(3, 3, 3, 3), generation = 4, observed = 3),
        )
    }

    @Test
    fun progressDeadlineExceededIsFailed() {
        val conditions = listOf(ConditionView("Progressing", "False", "ProgressDeadlineExceeded"), ConditionView("Available", "True"))
        assertEquals(
            HealthVerdict(HealthState.FAILED, "ProgressDeadlineExceeded"),
            eval(replicas = KindFacts.Replicas(3, 2, 1, 2), conditions = conditions),
        )
    }

    @Test
    fun replicaFailureIsFailed() {
        val conditions = listOf(ConditionView("ReplicaFailure", "True", "FailedCreate"))
        assertEquals(HealthVerdict(HealthState.FAILED, "FailedCreate"), eval(GroupKind.REPLICA_SET, KindFacts.Replicas(3, 0), conditions))
    }

    @Test
    fun unavailableWithoutProgressIsAWarning() {
        val conditions = listOf(ConditionView("Available", "False", "MinimumReplicasUnavailable"), ConditionView("Progressing", "Unknown"))
        assertEquals(
            HealthVerdict(HealthState.WARNING, "MinimumReplicasUnavailable"),
            eval(replicas = KindFacts.Replicas(3, 1, 3, 1), conditions = conditions),
        )
    }

    @Test
    fun pausedAndScaledToZero() {
        assertEquals(HealthVerdict(HealthState.SUSPENDED, "Paused"), eval(replicas = KindFacts.Replicas(3, 1), suspended = true))
        assertEquals(HealthVerdict(HealthState.HEALTHY, "Scaled to zero"), eval(replicas = KindFacts.Replicas(0, 0)))
    }
}

class JobAndNodeHealthTest {
    @Test
    fun jobConditionsDecide() {
        fun job(conditions: List<ConditionView>, facts: KindFacts.Job? = null, suspended: Boolean = false) =
            HealthRules.evaluate(HealthInput(GroupKind.JOB, conditions, suspended = suspended, facts = facts))
        assertEquals(HealthVerdict(HealthState.HEALTHY, "Completed"), job(listOf(ConditionView("Complete", "True"))))
        assertEquals(
            HealthVerdict(HealthState.FAILED, "BackoffLimitExceeded"),
            job(listOf(ConditionView("Failed", "True", "BackoffLimitExceeded"))),
        )
        assertEquals(
            HealthVerdict(HealthState.PROGRESSING, "Running"),
            job(emptyList(), KindFacts.Job(active = 1, succeeded = 0, failed = 0)),
        )
        assertEquals(HealthState.WARNING, job(emptyList(), KindFacts.Job(active = 0, succeeded = 0, failed = 2)).state)
        assertEquals(HealthState.SUSPENDED, job(emptyList(), suspended = true).state)
    }

    @Test
    fun cronJobIsScheduledOrSuspended() {
        assertEquals(HealthState.HEALTHY, HealthRules.evaluate(HealthInput(GroupKind.CRON_JOB)).state)
        assertEquals(HealthState.SUSPENDED, HealthRules.evaluate(HealthInput(GroupKind.CRON_JOB, suspended = true)).state)
    }

    @Test
    fun nodeReadyAndPressure() {
        fun node(vararg conditions: ConditionView, cordoned: Boolean = false) =
            HealthRules.evaluate(HealthInput(GroupKind.NODE, conditions.toList(), facts = KindFacts.Node(cordoned)))
        val ready = ConditionView("Ready", "True", "KubeletReady")
        assertEquals(HealthVerdict(HealthState.HEALTHY, "Ready"), node(ready))
        assertEquals(HealthVerdict(HealthState.FAILED, "NotReady"), node(ConditionView("Ready", "False")))
        assertEquals(HealthVerdict(HealthState.UNKNOWN, "NodeStatusUnknown"), node(ConditionView("Ready", "Unknown", "NodeStatusUnknown")))
        assertEquals(HealthVerdict(HealthState.WARNING, "DiskPressure"), node(ready, ConditionView("DiskPressure", "True")))
        assertEquals(HealthVerdict(HealthState.SUSPENDED, "SchedulingDisabled"), node(ready, cordoned = true))
    }

    @Test
    fun unknownKindsFallBackToConditionsAndDescriptorsWin() {
        val crd = GroupKind("example.com", "Widget")
        assertEquals(HealthState.HEALTHY, HealthRules.evaluate(HealthInput(crd, listOf(ConditionView("Ready", "True")))).state)
        assertEquals(HealthVerdict.None, HealthRules.evaluate(HealthInput(crd)))
        val descriptor = HealthStrategy { HealthVerdict(HealthState.WARNING, "from descriptor") }
        assertEquals(HealthVerdict(HealthState.WARNING, "from descriptor"), HealthRules.evaluate(HealthInput(crd), descriptor))
        // A pod has health even when none of it could be read; a ConfigMap has none.
        assertEquals(HealthVerdict.Unknown, HealthRules.evaluate(HealthInput(GroupKind.POD)))
        assertEquals(HealthVerdict.Unknown, HealthRules.withoutStatus(GroupKind.POD))
        // Seen on an emulator: "?" and "Unknown" on kinds that have no health.
        listOf(GroupKind.SECRET, GroupKind.CONFIG_MAP, GroupKind.SERVICE).forEach {
            assertEquals(HealthVerdict.None, HealthRules.withoutStatus(it), "$it")
        }
        // Without facts a core kind still gets the generic tier instead of a guess.
        assertEquals(HealthState.HEALTHY, HealthRules.evaluate(HealthInput(GroupKind.POD, listOf(ConditionView("Ready", "True")))).state)
    }
}
