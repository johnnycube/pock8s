package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.data.kube.KubeDescriptorTexts
import io.github.johnnycube.pock8s.descriptors.BuiltInPacks
import io.github.johnnycube.pock8s.descriptors.DescriptorsRuntime
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.RelationState
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.DeclaredRequests
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescribedObject
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.LoadDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedList
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedObject
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PrepareDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreviewDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RunDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveResourceList
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The demo's certificates through the app's own steps and the cert-manager pack it ships. */
internal class DemoPackRig(private val kit: DemoKit) {
    private val runtime = DescriptorsRuntime(kit.clock).also { LoadDescriptors(KubeDescriptorTexts(), BuiltInPacks(), it)() }
    private val ids = SequentialIds("pack")
    private val list = ObserveDescribedList(kit.sessions, runtime, ObserveResourceList(kit.sessions, kit.clock))
    private val one = ObserveDescribedObject(kit.sessions, runtime)
    val prepare = PrepareDescriptorAction(kit.sessions, runtime, kit.clock, BuiltInPacks(), FakeSha256)
    val preview = PreviewDescriptorAction(
        kit.authority.previewWrite(kit.clusters, kit.sessions, DemoActionLog(kit.log), kit.clock, ids),
        PlanWrite(kit.clusters, kit.authority.guard, FakeClusterSettingsStore()),
        kit.authority.guard,
    )
    val run = RunDescriptorAction(kit.gate, kit.authority.guard)

    suspend fun table(kind: GroupKind): ListState.Ready {
        val described = list(ClusterId.DEMO, ListQuery(kind, NamespaceScope.All)).first { it.state is ListState.Ready }
        assertIs<KindComfort.Applied>(described.comfort, "$kind")
        assertEquals(0, described.unread)
        return described.state as ListState.Ready
    }

    /** The detail once nothing of it is still looked up. */
    suspend fun detail(ref: ObjectRef): DescribedObject {
        val details = kit.session().resources.observe(ref).map { (it as? ObjectState.Ready)?.detail }
        return one(ClusterId.DEMO, ref.kind, details).first { read ->
            read.sections.isNotEmpty() && read.relations.none { row -> row.targets.any { it.state == RelationState.Resolving } }
        }
    }

    /** Renew as the app does it: rendered, tried without effect, confirmed with what its plan asks for, sent. */
    suspend fun renew(ref: ObjectRef): WriteProgress {
        val action = assertIs<DescriptorActionPreparation.Ready>(prepare(ClusterId.DEMO, ref, "renew")).action
        val before = kit.session().everything()
        val ready = assertIs<DescriptorActionPreview.Ready>(preview(ClusterId.DEMO, action))
        assertEquals(before, kit.session().everything(), "the dry run changes nothing")
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier)
        val typed = Confirmation.Typed(assertIs<Friction.TypedConfirmation>(ready.friction).text)
        return run(ClusterId.DEMO, ready, typed).toList().last()
    }
}

internal val WEB_CERTIFICATE = ObjectRef(GroupKind("cert-manager.io", "Certificate"), "shop", "web")

@OptIn(ExperimentalCoroutinesApi::class)
class DemoCertificatesTest {
    @Test
    fun thePackDescribesEveryKindAndAllIsWell() = runTest {
        val rig = DemoPackRig(DemoKit(this))
        val counts = listOf("Certificate" to 2, "CertificateRequest" to 2, "Issuer" to 1, "ClusterIssuer" to 1)
        for ((kind, count) in counts) {
            val table = rig.table(GroupKind("cert-manager.io", kind)).table
            assertEquals(count, table.rows.size, kind)
            assertEquals(setOf(HealthState.HEALTHY), table.rows.map { it.health.state }.toSet(), kind)
        }
        val certificates = rig.table(WEB_CERTIFICATE.kind).table
        assertTrue(certificates.columns.map { it.name }.containsAll(listOf("Ready", "Secret", "Expires", "Renews", "Revision")))
    }

    /** The issuer leads on, and the Secret is one the account may not read: nothing of the detail leads nowhere. */
    @Test
    fun theDetailShowsTheCertificateAndItsIssuer() = runTest {
        val kit = DemoKit(this)
        val rig = DemoPackRig(kit)
        val detail = rig.detail(WEB_CERTIFICATE)
        assertEquals(listOf("Certificate", "Issuance"), detail.sections.map { it.name })
        assertEquals(HealthState.HEALTHY, detail.health)
        val relations = detail.relations.associate { it.name to it.targets.single() }
        assertEquals(RelationState.Found, relations.getValue("Issuer").state)
        assertIs<RelationState.Forbidden>(relations.getValue("Secret").state)
        val issuer = rig.detail(checkNotNull(relations.getValue("Issuer").ref))
        assertIs<RelationState.Forbidden>(issuer.relations.single().targets.single().state)
        val request = rig.detail(ObjectRef(DemoCatalog.CERTIFICATE_REQUEST, "shop", "web-1"))
        assertEquals(setOf<RelationState>(RelationState.Found), request.relations.flatMap { row -> row.targets.map { it.state } }.toSet())
        val renew = detail.actions.single()
        assertEquals("renew", renew.id)
        assertEquals(AccessAnswer.Allowed, kit.session().accessCache.answer("shop", renew.permission.query))
    }

    /**
     * Whether it is a CA is said of both, as their charts write it. The Issuing condition is there only while cert-manager works on the
     * next certificate, as on a real cluster, so its fields are empty before a renewal and filled during one.
     */
    @Test
    fun theFieldsOfTheCertificateAreThoseOfARealOne() = runTest {
        val kit = DemoKit(this)
        val rig = DemoPackRig(kit)
        suspend fun field(name: String, of: ObjectRef = WEB_CERTIFICATE) =
            rig.detail(of).sections.flatMap { it.entries }.single { it.label == name }.value
        assertEquals(listOf("false", "true"), listOf(WEB_CERTIFICATE, WEB_CERTIFICATE.copy(name = "shop-ca")).map { field("CA", it) })
        assertEquals("", field("Issuing reason"))
        kit.openWindow()
        rig.renew(WEB_CERTIFICATE)
        assertEquals("ManuallyTriggered", field("Issuing reason"))
    }

    /** What the pack renders is what the demo takes, and it is the next revision that comes of it. */
    @Test
    fun renewIssuesTheNextRevision() = runTest {
        val kit = DemoKit(this)
        val rig = DemoPackRig(kit)
        val action = assertIs<DescriptorActionPreparation.Ready>(rig.prepare(ClusterId.DEMO, WEB_CERTIFICATE, "renew")).action
        assertEquals(DescriptorActionPreview.RequiresWriteWindow, rig.preview(ClusterId.DEMO, action))
        kit.openWindow()
        assertEquals(ACCEPTED, rig.renew(WEB_CERTIFICATE))

        val waiting = rig.detail(WEB_CERTIFICATE)
        assertEquals(HealthState.PROGRESSING, waiting.health)
        assertEquals(emptyList(), waiting.actions, "not offered again while it runs")
        val again = rig.prepare(ClusterId.DEMO, WEB_CERTIFICATE, "renew")
        assertEquals(DescriptorActionPreparation.Refused(PlanRefusal.NOT_OFFERED), again)

        val asked = kit.clock.now()
        testScheduler.advanceTimeBy(4.seconds)
        val certificate = assertIs<ObjectState.Ready>(kit.session().resources.observe(WEB_CERTIFICATE).first()).detail
        val status = checkNotNull(certificate.status as? FieldNode.Fields)
        assertEquals(FieldNode.Numeric("2"), status["revision"])
        assertEquals(FieldNode.Text((asked + 3.seconds).toString()), status["notBefore"])
        assertEquals(HealthState.HEALTHY, rig.detail(WEB_CERTIFICATE).health)
        val requests = kit.session().table(DemoCatalog.CERTIFICATE_REQUEST).rows.map { it.ref.name }
        assertEquals(listOf("shop-ca-1", "web-2"), requests)
        val events = assertIs<EventsState.Ready>(kit.session().events.watch(SHOP, WEB_CERTIFICATE).first()).events
        assertEquals(setOf("Requested", "Issuing"), events.map { it.reason }.toSet())
        assertEquals(ACCEPTED, rig.renew(WEB_CERTIFICATE), "and once more")
    }

    /** An open list sees the renewal through without being asked again. */
    @Test
    fun anOpenDetailFollowsTheRenewal() = runTest {
        val kit = DemoKit(this)
        kit.openWindow()
        DemoPackRig(kit).renew(WEB_CERTIFICATE)
        val before = testScheduler.currentTime
        kit.session().resources.observe(WEB_CERTIFICATE).first { (it as ObjectState.Ready).detail.conditions.size == 1 }
        assertTrue(testScheduler.currentTime - before in 1..3_100)
    }

    /** Only the pack's own text renews; every other patch of a Certificate, and Renew of another object, does nothing. */
    @Test
    fun noOtherPatchIsTaken() = runTest {
        val kit = DemoKit(this)
        val uid = DemoMeta.uid(WEB_CERTIFICATE)
        val time = "2026-12-05T10:00:00Z"
        fun body(of: String = uid, type: String = "Issuing", at: String = time) =
            """[{"op":"test","path":"/metadata/uid","value":"$of"},{"op":"add","path":"/status/conditions/-","value":{"type":"$type",""" +
                """"status":"True","reason":"ManuallyTriggered","message":"Certificate re-issuance manually triggered",""" +
                """"lastTransitionTime":"$at"}}]"""
        fun patch(
            body: String?,
            verb: ActionVerb = ActionVerb.PATCH,
            kind: GroupKind = WEB_CERTIFICATE.kind,
            subresource: String? = "status",
            type: PatchType? = PatchType.JSON,
            expected: String? = uid,
        ) = ActionRequest(verb, kind, "shop", listOf("web"), subresource, type, body)
            .let { request -> expected?.let { DeclaredRequests.onObject(request, it) } ?: request }
        suspend fun sent(request: ActionRequest) = kit.session().writes.send(kit.authority.ticket(ClusterId.DEMO, request))
        val before = kit.session().everything()
        val unsupported = listOf(
            patch(body(type = "Ready")),
            patch(body(of = "another")),
            patch(body(at = "2026-12-05T10:00:00Z\"")),
            patch(body(at = "\",\"x\":\"aaaaaaaaaaaa\"")),
            patch(body().dropLast(1) + ",{}]"),
            patch(""),
            patch(null),
            patch(body(), subresource = null),
            patch(body(), type = PatchType.MERGE),
            patch(body(), expected = null),
            patch(body(), kind = GroupKind.DEPLOYMENT),
        )
        for (request in unsupported) assertEquals(WriteResult.Unsupported(ActionVerb.PATCH), sent(request), "$request ${request.body}")
        val changed = sent(patch(body(of = "another"), expected = "another"))
        assertEquals(WriteResult.Failed(KubeFailure.Changed(WEB_CERTIFICATE)), changed)
        assertEquals(before, kit.session().everything())

        assertEquals(WriteResult.Accepted(), sent(patch(body())))
        assertEquals(WriteResult.Failed(KubeFailure.Changed(WEB_CERTIFICATE)), sent(patch(body())), "it is on its way already")
    }

    /** A certificate is described and never shown: no kind of the demo holds one, or a key. */
    @Test
    fun noKeyAndNoCertificateIsShown() = runTest {
        val kit = DemoKit(this)
        assertNull(DemoCatalog.kinds.find(GroupKind.SECRET))
        for (kind in listOf(DemoCatalog.CERTIFICATE, DemoCatalog.CERTIFICATE_REQUEST, DemoCatalog.ISSUER)) {
            for (row in kit.session().table(kind).rows) {
                val policy = SecretMasking.policyFor(kind)
                assertTrue("BEGIN" !in kit.session().resources.yaml(row.ref, policy).value())
            }
        }
    }
}
