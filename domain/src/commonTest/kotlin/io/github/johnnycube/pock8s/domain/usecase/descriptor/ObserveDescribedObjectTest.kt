package io.github.johnnycube.pock8s.domain.usecase.descriptor

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.descriptor.BrokenDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.ComfortAction
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DeclaredCall
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.descriptor.RelationReading
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.descriptor.SectionField
import io.github.johnnycube.pock8s.domain.descriptor.SectionReading
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.model.DescribedRelation
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.NotLookedUp
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.RelationLimits
import io.github.johnnycube.pock8s.domain.model.RelationState
import io.github.johnnycube.pock8s.domain.model.RelationTarget
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.CallPermission
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ObserveDescribedObjectTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val session = sessions.session(cluster)
    private val widget = Fixtures.widgets.groupKind
    private val entry = ComfortEntry(widget, "widget", DescriptorOrigin.BUILT_IN, "pack-0", relations = listOf("Source"))
    private val runtime = FakeDescriptorRuntime(ComfortCatalog(listOf(entry), revision = 1))
    private val observe = ObserveDescribedObject(sessions, runtime)
    private val ref = ObjectRef(widget, "shop", "w1")
    private val details = MutableStateFlow<ObjectDetail?>(detail("1"))

    private val configMap = GroupKind("", "ConfigMap")
    private val present = ObjectRef(configMap, "shop", "settings")
    private val gone = ObjectRef(configMap, "shop", "gone")
    private val secret = ObjectRef(GroupKind.SECRET, "vault", "token")
    private val far = ObjectRef(configMap, "far", "x")

    private fun detail(version: String, size: String = "3") = ObjectDetail(
        ref,
        uid = "u1",
        resourceVersion = version,
        content = FieldNode.Fields(listOf(Field("spec", FieldNode.Fields(listOf(Field("size", FieldNode.Numeric(size))))))),
    )

    private fun target(ref: ObjectRef) = RelationRef.Target(ref.kind, ref.namespace, ref.name)

    /** As the gateway reports a 403: without whom it refused, which the session is asked for. */
    private val forbidden = KubeFailure.Forbidden(AccessQuery("list", "", "secrets"), "vault")

    @Test
    fun relationStatesShowInPlace() = runTest {
        session.discovery.ready(Fixtures.catalog)
        session.resources.lookupAnswers[present] = LookupAnswer.Found
        session.resources.lookupAnswers[secret] = LookupAnswer.Forbidden(forbidden)
        session.access.subject = Fixtures.ada
        session.resources.lookupAnswers[far] = LookupAnswer.Failed(KubeFailure.Unreachable("no route"))
        session.resources.lookupGate = CompletableDeferred()
        runtime.objectReadings[widget] = ComfortReading(
            sections = listOf(SectionReading("Storage", listOf(SectionField("Size", "3")))),
            relations = listOf(
                RelationReading(
                    "Source",
                    listOf(
                        target(present),
                        target(gone),
                        target(secret),
                        target(far),
                        RelationRef.NotAllowed("RoleBinding.rbac"),
                        RelationRef.Unreadable,
                    ),
                ),
            ),
        )
        observe(cluster, widget, details).test {
            val resolving = awaitItem()
            assertEquals(KindComfort.Applied(entry), resolving.comfort)
            assertEquals(listOf(SectionReading("Storage", listOf(SectionField("Size", "3")))), resolving.sections)
            assertEquals(
                listOf(
                    RelationState.Resolving,
                    RelationState.Resolving,
                    RelationState.Resolving,
                    RelationState.Resolving,
                    RelationState.NotAllowed("RoleBinding.rbac"),
                    RelationState.Unreadable,
                ),
                resolving.relations.single().targets.map { it.state },
            )
            session.resources.lookupGate?.complete(Unit)
            val resolved = awaitItem().relations.single()
            assertEquals(
                DescribedRelation(
                    "Source",
                    listOf(
                        RelationTarget(present, RelationState.Found),
                        RelationTarget(gone, RelationState.Missing),
                        RelationTarget(secret, RelationState.Forbidden(MissingPermission(forbidden.query, "vault", Fixtures.ada))),
                        RelationTarget(far, RelationState.Unreachable(KubeFailure.Unreachable("no route"))),
                        RelationTarget(null, RelationState.NotAllowed("RoleBinding.rbac")),
                        RelationTarget(null, RelationState.Unreadable),
                    ),
                    total = 6,
                ),
                resolved,
            )
            // A not-allowed or unreadable entry is never looked up.
            assertEquals(listOf(listOf(present, gone, secret, far)), session.resources.lookups)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The reviewer's plant "100 references leading to 100 GETs": 50 targets shown, in 8 reads, the rest counted or cut. */
    @Test
    fun theCapsHoldWhateverTheObjectHolds() = runTest {
        session.discovery.ready(Fixtures.catalog)
        // 20 relations of 10 targets each, every target in a namespace of its own.
        runtime.objectReadings[widget] = ComfortReading(
            relations = (1..20).map { relation ->
                RelationReading("R$relation", (1..10).map { RelationRef.Target(configMap, "ns-$relation-$it", "o") }, total = 30)
            },
        )
        val described = observe(cluster, widget, details).first {
            it.relations.isNotEmpty() &&
                it.relations[0].targets[0].state != RelationState.Resolving
        }
        assertEquals(RelationLimits.MAX_RELATIONS, described.relations.size)
        assertEquals(RelationLimits.MAX_TARGETS, described.relations.sumOf { it.shown })
        assertEquals(30, described.relations[0].total)
        assertEquals(0, described.relations[5].shown)
        val looked = session.resources.lookups.single()
        assertTrue(looked.size <= RelationLimits.MAX_TARGETS)
        assertEquals(RelationLimits.MAX_READS, looked.map { it.kind to it.namespace }.distinct().size)
        // Targets past the reads are shown as cut, never looked up.
        val cut = described.relations.flatMap {
            it.targets
        }.filter { it.state == RelationState.Cut(NotLookedUp.READS) }.mapNotNull { it.ref }
        assertTrue(cut.isNotEmpty() && cut.none { it in looked })
    }

    @Test
    fun aTargetNamedTwiceIsOneLookup() = runTest {
        session.discovery.ready(Fixtures.catalog)
        runtime.objectReadings[widget] = ComfortReading(
            relations = listOf(RelationReading("A", listOf(target(present))), RelationReading("B", listOf(target(present)))),
        )
        observe(cluster, widget, details).first { it.relations.isNotEmpty() && it.relations[1].targets[0].state == RelationState.Missing }
        assertEquals(listOf(listOf(present)), session.resources.lookups)
    }

    @Test
    fun anUpdateWithTheSameTargetsLooksNothingUpAgain() = runTest {
        session.discovery.ready(Fixtures.catalog)
        runtime.objectReader = { _, content ->
            val size = (content.at("spec", "size") as FieldNode.Numeric).literal
            val name = if (size == "9") "other" else "settings"
            ComfortReading(
                sections = listOf(SectionReading("S", listOf(SectionField("Size", size)))),
                relations = listOf(RelationReading("Source", listOf(RelationRef.Target(configMap, "shop", name)))),
            )
        }
        val seen = MutableStateFlow<DescribedObject?>(null)
        backgroundScope.launch { observe(cluster, widget, details).collect { seen.value = it } }
        runCurrent()
        assertEquals(RelationState.Missing, seen.value?.relations?.single()?.targets?.single()?.state)
        details.value = detail("2", size = "4")
        runCurrent()
        assertEquals("4", seen.value?.sections?.single()?.entries?.single()?.value)
        assertEquals(1, session.resources.lookups.size)
        details.value = detail("3", size = "9")
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(listOf(listOf(present), listOf(ObjectRef(configMap, "shop", "other"))), session.resources.lookups)
    }

    /** Review of A3, item 3: a relation whose count changes but whose targets stay is not looked up again. */
    @Test
    fun aChangedCountWithTheSameTargetsLooksNothingUp() = runTest {
        session.discovery.ready(Fixtures.catalog)
        runtime.objectReader = { _, content ->
            val size = (content.at("spec", "size") as FieldNode.Numeric).literal
            ComfortReading(relations = listOf(RelationReading("Source", listOf(target(present)), total = 100 + size.toInt())))
        }
        val seen = MutableStateFlow<DescribedObject?>(null)
        backgroundScope.launch { observe(cluster, widget, details).collect { seen.value = it } }
        runCurrent()
        repeat(5) {
            details.value = detail("${it + 2}", size = "$it")
            advanceTimeBy(5_000)
        }
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(104, seen.value?.relations?.single()?.total)
        assertEquals(RelationState.Missing, seen.value?.relations?.single()?.targets?.single()?.state)
        assertEquals(listOf(listOf(present)), session.resources.lookups)
    }

    /** Review of A3, item 3: targets that change fast are looked up in rounds, the latest set each time, never in a burst. */
    @Test
    fun rapidChangesAreLookedUpInRounds() = runTest {
        session.discovery.ready(Fixtures.catalog)
        runtime.objectReader = { _, content ->
            val size = (content.at("spec", "size") as FieldNode.Numeric).literal
            ComfortReading(relations = listOf(RelationReading("Source", listOf(RelationRef.Target(configMap, "shop", "o-$size")))))
        }
        val seen = MutableStateFlow<DescribedObject?>(null)
        backgroundScope.launch { observe(cluster, widget, details).collect { seen.value = it } }
        runCurrent()
        repeat(10) {
            details.value = detail("${it + 2}", size = "${it + 10}")
            advanceTimeBy(100)
        }
        assertEquals(1, session.resources.lookups.size, "one round so far: ${session.resources.lookups}")
        assertEquals(RelationState.Resolving, seen.value?.relations?.single()?.targets?.single()?.state)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(
            listOf(listOf(ObjectRef(configMap, "shop", "o-3")), listOf(ObjectRef(configMap, "shop", "o-19"))),
            session.resources.lookups,
        )
        assertEquals(RelationState.Missing, seen.value?.relations?.single()?.targets?.single()?.state)
    }

    /** Review of A3, item 5: a target in the scope its kind has; a namespaced kind without a namespace is not looked up. */
    @Test
    fun aTargetIsLookedUpInTheScopeOfItsKind() = runTest {
        session.discovery.ready(Fixtures.catalog)
        val node = Fixtures.nodes.groupKind
        runtime.objectReadings[widget] = ComfortReading(
            relations = listOf(
                RelationReading("Nodes", listOf(RelationRef.Target(node, "shop", "n1"), RelationRef.Target(GroupKind.POD, null, "p"))),
            ),
        )
        val described = observe(cluster, widget, details).first {
            it.relations.isNotEmpty() && it.relations.single().targets.none { target -> target.state == RelationState.Resolving }
        }
        assertEquals(
            listOf(RelationTarget(ObjectRef(node, null, "n1"), RelationState.Missing), RelationTarget(null, RelationState.Unreadable)),
            described.relations.single().targets,
        )
        assertEquals(listOf(listOf(ObjectRef(node, null, "n1"))), session.resources.lookups)
    }

    /** Review of A3, item 4: a target past the first page and one over the read's size say why they were not looked up. */
    @Test
    fun aTargetNotLookedUpSaysWhy() = runTest {
        session.discovery.ready(Fixtures.catalog)
        session.resources.lookupAnswers[present] = LookupAnswer.NotLooked(NotLookedUp.PAGE)
        session.resources.lookupAnswers[far] = LookupAnswer.NotLooked(NotLookedUp.SIZE)
        runtime.objectReadings[widget] = ComfortReading(relations = listOf(RelationReading("Source", listOf(target(present), target(far)))))
        val described = observe(cluster, widget, details).first {
            it.relations.isNotEmpty() && it.relations.single().targets.none { target -> target.state == RelationState.Resolving }
        }
        assertEquals(
            listOf(RelationState.Cut(NotLookedUp.PAGE), RelationState.Cut(NotLookedUp.SIZE)),
            described.relations.single().targets.map { it.state },
        )
    }

    @Test
    fun aBrokenOrMismatchedDescriptorReadsAndLooksUpNothing() = runTest {
        session.discovery.ready(Fixtures.catalog)
        val problem = DescriptorProblem(DescriptorProblem.Code.YAML_SYNTAX, line = 3)
        val broken = BrokenDescriptor(DescriptorOrigin.USER, "mine.yaml", 0, "widget", widget, problem)
        runtime.publish(ComfortCatalog(listOf(entry), broken = listOf(broken), revision = 2))
        runtime.objectReadings[widget] = ComfortReading(relations = listOf(RelationReading("Source", listOf(target(present)))))
        assertEquals(DescribedObject(KindComfort.Broken(broken)), observe(cluster, widget, details).first())
        runtime.publish(ComfortCatalog(listOf(entry.copy(versions = setOf("v1beta1"))), revision = 3))
        assertEquals(KindComfort.Mismatch(entry.copy(versions = setOf("v1beta1")), "v1"), observe(cluster, widget, details).first().comfort)
        assertEquals(0, runtime.readObjectCount)
        assertTrue(session.resources.lookups.isEmpty())
    }

    @Test
    fun anObjectPastTheBudgetIsSaidUnread() = runTest {
        session.discovery.ready(Fixtures.catalog)
        runtime.objectReadings[widget] = ComfortReading(overBudget = true)
        assertEquals(DescribedObject(KindComfort.Applied(entry), unread = true), observe(cluster, widget, details).first())
    }

    @Test
    fun noDescriptorIsTheGenericDetail() = runTest {
        session.discovery.ready(Fixtures.catalog)
        assertEquals(DescribedObject(), observe(cluster, GroupKind.DEPLOYMENT, details).first())
        val other = Fixtures.cluster(id = "other").id
        sessions.failures[other] = KubeFailure.Unauthorized
        assertEquals(DescribedObject(), observe(other, widget, details).first())
    }

    /**
     * 0.5 step A4b: the pack's actions whose `when` holds now, each with the permission its call needs on this object, asked
     * in its namespace and by its name, with the subresource of a status patch; an imported descriptor offers none.
     */
    @Test
    fun aPacksActionsComeWithThePermissionTheirCallNeeds() = runTest {
        session.discovery.ready(Fixtures.catalog)
        val suspend = ComfortAction("suspend", "Suspend", DeclaredCall(ActionVerb.PATCH, widget, patchType = PatchType.MERGE))
        val renew = ComfortAction("renew", "Renew", DeclaredCall(ActionVerb.PATCH, widget, "status", PatchType.MERGE))
        val resume = ComfortAction("resume", "Resume", DeclaredCall(ActionVerb.PATCH, widget, patchType = PatchType.MERGE))
        val packed = entry.copy(actions = listOf(suspend, renew, resume))
        runtime.publish(ComfortCatalog(listOf(packed), revision = 2))
        runtime.objectReadings[widget] = ComfortReading(actionIds = listOf("suspend", "renew"))
        val described = observe(cluster, widget, details).first { it.actions.isNotEmpty() }
        assertEquals("pack-0", described.pack)
        assertEquals(
            listOf(
                DescribedAction("suspend", "Suspend", CallPermission(AccessQuery("patch", "example.com", "widgets", name = "w1"), "shop")),
                DescribedAction(
                    "renew",
                    "Renew",
                    CallPermission(AccessQuery("patch", "example.com", "widgets", "status", "w1"), "shop"),
                ),
            ),
            described.actions,
        )

        runtime.publish(ComfortCatalog(listOf(packed.copy(origin = DescriptorOrigin.USER, actions = emptyList())), revision = 3))
        val imported = observe(cluster, widget, details).first { it.comfort is KindComfort.Applied }
        assertEquals(emptyList(), imported.actions)
        assertEquals(null, imported.pack)
    }
}
