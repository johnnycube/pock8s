package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.GuardDecision
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.guard.openNow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSettingsRead
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class PlanWriteTest {
    private val time = TestTimeSource()
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    // One repository for the plan and the guard, as in the app's graph: the guard decides from its own.
    private val authority = TestWriteAuthority(time, sha256 = FakeSha256, clusters = FakeClusterRepository(listOf(prod, lab)))
    private val window = authority.window
    private val settings = FakeClusterSettingsStore()
    private val plan = PlanWrite(authority.clusters, authority.guard, settings)
    private val deleteNamespace = ActionRequest(ActionVerb.DELETE, GroupKind.NAMESPACE, null, listOf("shop"))

    @Test
    fun aProductionClusterNeedsItsWindowFirst() = runTest {
        assertEquals(WritePlan.NeedsWriteWindow(prod.profile), plan(prod.id, deleteNamespace))
    }

    @Test
    fun theStoredProfileDecidesTheFriction() = runTest {
        assertEquals(
            WritePlan.Ready(
                lab.profile,
                deleteNamespace,
                RiskTier.T3_DESTRUCTIVE_WIDE,
                Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "shop", showOwnedObjectCounts = false),
                5.seconds,
            ),
            plan(lab.id, deleteNamespace),
        )
    }

    private val scale = ActionRequest(ActionVerb.SCALE, GroupKind.DEPLOYMENT, "shop", listOf("api"), replicas = 2)
    private val label = ActionRequest(ActionVerb.LABEL, GroupKind.DEPLOYMENT, "shop", listOf("api"))
        .revised(change = StandardChange.Metadata(MetadataField.LABELS, mapOf("tier" to "web"), emptySet()))
    private val restart = ActionRequest(ActionVerb.RESTART, GroupKind.DEPLOYMENT, "shop", listOf("api"))
        .revised(change = StandardChange.Restart("2026-12-25T10:00:00Z"))
    private val body = """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"cfg","namespace":"shop"},"data":{"a":"2"}}"""
    private val edit = ActionRequest.edit(ActionVerb.UPDATE, GroupKind.CONFIG_MAP, "shop", "cfg", body, RiskTier.T0_READ)
    private val apply = ActionRequest.edit(ActionVerb.APPLY, GroupKind.CONFIG_MAP, "shop", "cfg", body, RiskTier.T0_READ)
    private val scaleThree = scale.revised(names = listOf("a", "b", "c"))

    private fun name(text: String) =
        Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, text, showOwnedObjectCounts = true)

    private suspend fun ready(cluster: ClusterId, request: ActionRequest) = assertIs<WritePlan.Ready>(plan(cluster, request))

    private suspend fun friction(request: ActionRequest) = ready(prod.id, request).friction

    /** The setting adds the text to a friction that holds, and changes nothing else of what the guard decided. */
    @Test
    fun aPlanOnlyAddsTheTextToAHeldFriction() = runTest {
        window.openNow(prod.id)
        val requests = listOf(scale, label, restart, scaleThree, edit, apply, deleteNamespace)
        for (answer in HoldAnswer.entries) {
            for (cluster in listOf(prod, lab)) {
                for (request in requests) {
                    settings.setHoldAnswer(cluster.id, answer)
                    val own = assertIs<GuardDecision.Proceed>(authority.guard.decide(request, cluster.id))
                    val planned = ready(cluster.id, request)
                    val where = "$answer, ${cluster.profile.name}, $request"
                    assertEquals(own.tier, planned.tier, where)
                    assertEquals(own.cancelDelay, planned.cancelDelay, where)
                    val (untyped, typed) = when (val asked = planned.friction) {
                        is Friction.ConfirmSheet -> asked.copy(typed = null) to asked.typed
                        is Friction.DiffConfirm -> asked.copy(typed = null) to asked.typed
                        else -> asked to null
                    }
                    assertEquals(own.friction, untyped, where)
                    assertEquals(cluster === prod && request !== deleteNamespace && answer != HoldAnswer.HOLD, typed != null, where)
                }
            }
        }
    }

    @Test
    fun aDamagedDocumentAndAFailedReadAskForTheText() = runTest {
        window.openNow(prod.id)
        settings.reads.value = mapOf(prod.id to ClusterSettingsRead.Damaged)
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true, typed = name("api")), friction(scale))
        settings.reads.value = emptyMap()
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true), friction(scale))
        settings.readFailure = IllegalStateException("the database is gone")
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true, typed = name("api")), friction(scale))
    }

    /** The diff of an edit or an apply is held as a sheet is, and typed as one. */
    @Test
    fun aHeldDiffAsksForTheObjectsName() = runTest {
        window.openNow(prod.id)
        for (request in listOf(edit, apply)) {
            settings.setHoldAnswer(prod.id, HoldAnswer.HOLD)
            assertEquals(Friction.DiffConfirm(holdToConfirm = true), friction(request))
            settings.setHoldAnswer(prod.id, HoldAnswer.TYPE)
            assertEquals(Friction.DiffConfirm(holdToConfirm = true, typed = name("cfg")), friction(request))
            settings.damage(prod.id)
            assertEquals(Friction.DiffConfirm(holdToConfirm = true, typed = name("cfg")), friction(request))
        }
    }

    /** Where nothing is held the setting changes nothing, so a slow store delays no such write. */
    @Test
    fun aWriteWithoutAHoldWaitsForNoSetting() = runTest {
        window.openNow(prod.id)
        settings.silent = true
        for (request in listOf(scale, label, edit, deleteNamespace)) ready(lab.id, request)
        ready(prod.id, deleteNamespace)
        assertEquals(0, testScheduler.currentTime)
    }

    @Test
    fun aStoreThatNeverAnswersAsksForTheText() = runTest {
        window.openNow(prod.id)
        settings.silent = true
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true, typed = name("api")), friction(scale))
        assertEquals(PlanWrite.SETTING_WAIT.inWholeMilliseconds, testScheduler.currentTime, "the sheet waits no longer than this")
    }

    @Test
    fun severalObjectsAskForTheirCount() = runTest {
        window.openNow(prod.id)
        settings.setHoldAnswer(prod.id, HoldAnswer.TYPE)
        val count = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_COUNT, "3", showOwnedObjectCounts = true)
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true, typed = count), friction(scaleThree))
    }

    @Test
    fun aScaleAndARestartAskForTheObjectsName() = runTest {
        window.openNow(prod.id)
        settings.setHoldAnswer(prod.id, HoldAnswer.TYPE)
        for (request in listOf(scale, restart)) {
            assertEquals(Friction.ConfirmSheet(holdToConfirm = true, typed = name("api")), friction(request))
        }
    }

    @Test
    fun unknownClustersAndNamelessWritesAreNotPlanned() = runTest {
        assertEquals(WritePlan.Failed(KubeFailure.UnknownCluster(ClusterId("gone"))), plan(ClusterId("gone"), deleteNamespace))
        assertIs<WritePlan.Refused>(plan(lab.id, deleteNamespace.revised(names = emptyList())))
    }
}
