package io.github.johnnycube.pock8s.domain.usecase.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.descriptor.ComfortAction
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DeclaredCall
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPacks
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorSource
import io.github.johnnycube.pock8s.domain.descriptor.InertActionView
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.CallPermission
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * A built-in pack's action from the tap to the cluster (0.5 design, section 5; backlog M6-2, step A4a), and the design's
 * plants: a hostile or faulty runtime may hand over any request; the domain sends only the one call a descriptor may make,
 * on the object it was offered on, exactly as the confirmation showed and the dry run sent it.
 */
class DescriptorActionsTest {
    private val time = TestTime(Instant.parse("2026-12-22T09:30:00.750Z"))
    private val verifier = FakeReauthProofVerifier()
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val clusters = FakeClusterRepository(listOf(lab, prod))
    private val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    private val sessions = FakeClusterSessions(time)
    private val log = FakeActionLogStore()
    private val runtime = FakeDescriptorRuntime()
    private val packText = "the pack's text"
    private val packs = DescriptorPacks { listOf(DescriptorSource(DescriptorOrigin.BUILT_IN, "pack", packText)) }
    private val prepare = PrepareDescriptorAction(sessions, runtime, time, packs, FakeSha256)
    private val preview = PreviewDescriptorAction(
        authority.previewWrite(clusters, sessions, log, time, SequentialIds()),
        PlanWrite(clusters, authority.guard),
        authority.guard,
    )
    private val run = RunDescriptorAction(authority.writeGate(clusters, sessions, log, time, SequentialIds()), authority.guard)

    private val kustomization = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")
    private val certificate = GroupKind("cert-manager.io", "Certificate")
    private val cluster = GroupKind("postgresql.cnpg.io", "Cluster")
    private val backup = GroupKind("postgresql.cnpg.io", "Backup")
    private val web = ObjectRef(kustomization, "shop", "web")
    private val tls = ObjectRef(certificate, "shop", "web-tls")
    private val db = ObjectRef(cluster, "shop", "db")

    /** The engine's reconcile patch, bound to the uid of the object it was rendered for ([ref]). */
    private fun reconcileBody(ref: ObjectRef) =
        """{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"2026-12-22T09:30:00Z"},"uid":"uid-${ref.name}"}}"""

    private fun type(kind: GroupKind, plural: String, namespaced: Boolean = true) =
        ResourceType(GroupVersionKind(kind, "v1"), plural, namespaced = namespaced, verbs = setOf("get", "list", "patch", "create"))

    private val served = KindCatalog(
        listOf(
            type(kustomization, "kustomizations"),
            type(certificate, "certificates"),
            type(cluster, "clusters"),
            type(backup, "backups"),
            type(GroupKind("example.com", "Ring"), "rings", namespaced = false),
            type(GroupKind("rbac.authorization.k8s.io", "RoleBinding"), "rolebindings"),
            type(GroupKind.DEPLOYMENT, "deployments"),
        ),
    )

    private fun entry(kind: GroupKind, origin: DescriptorOrigin = DescriptorOrigin.BUILT_IN, vararg actions: String) = ComfortEntry(
        kind = kind,
        name = "pack-${kind.kind.lowercase()}",
        origin = origin,
        source = "pack",
        actions = if (origin ==
            DescriptorOrigin.BUILT_IN
        ) {
            actions.map { ComfortAction(it, it.replaceFirstChar(Char::uppercase), DeclaredCall(ActionVerb.PATCH, kind)) }
        } else {
            emptyList()
        },
        inertActions = if (origin == DescriptorOrigin.USER) actions.map { InertActionView(it, "PATCH merge: {}") } else emptyList(),
    )

    /** The call an action declares that the engine renders as [request]: what an honest runtime hands over. */
    private fun declaredOf(request: ActionRequest) = DeclaredCall(
        request.verb,
        request.target,
        request.subresource,
        request.patchType,
        clusterScoped = request.verb == ActionVerb.CREATE && request.namespace == null,
    )

    /**
     * The pack's descriptors, each object live on [on], and the engine's answer for each action, as [plans] says. Each
     * action declares the call its plan renders, unless [declared] says another.
     */
    private fun rig(
        vararg entries: ComfortEntry,
        on: ClusterId = lab.id,
        plans: Map<Pair<GroupKind, String>, ActionRequest>,
        declared: Map<Pair<GroupKind, String>, DeclaredCall> = emptyMap(),
    ) {
        val declaring = entries.map { entry ->
            entry.copy(
                actions = entry.actions.map { action ->
                    val key = entry.kind to action.id
                    action.copy(call = declared[key] ?: plans[key]?.let(::declaredOf) ?: action.call)
                },
            )
        }
        runtime.publish(ComfortCatalog(entries = declaring, revision = 1))
        sessions.session(on).discovery.ready(served)
        for (entry in entries) {
            runtime.objectReadings[entry.kind] = ComfortReading(actionIds = entry.actions.map { it.id } + entry.inertActions.map { it.id })
        }
        plans.forEach { (key, request) -> runtime.plans[key] = DescriptorPlan.Planned(request) }
        for (ref in listOf(web, tls, db)) {
            val content = fields("apiVersion" to FieldNode.Text("${ref.kind.group}/v1"), "kind" to FieldNode.Text(ref.kind.kind))
            sessions.session(on).resources.obj(ref).value = ObjectState.Ready(ObjectDetail(ref, "uid-${ref.name}", "1", content = content))
        }
    }

    private fun patch(ref: ObjectRef, body: String = reconcileBody(ref), subresource: String? = null) =
        ActionRequest(
            ActionVerb.PATCH,
            ref.kind,
            ref.namespace,
            listOf(ref.name),
            subresource = subresource,
            patchType = PatchType.MERGE,
            body = body,
        )

    private fun create(kind: GroupKind, name: String, namespace: String? = "shop") = ActionRequest(
        ActionVerb.CREATE,
        kind,
        namespace,
        listOf(name),
        body = """{"apiVersion":"${kind.group}/v1","kind":"${kind.kind}","metadata":{"name":"$name"},"spec":{"cluster":{"name":"db"}}}""",
    )

    private suspend fun ready(ref: ObjectRef, action: String, on: ClusterId = lab.id): PreparedDescriptorAction =
        assertIs<DescriptorActionPreparation.Ready>(prepare(on, ref, action)).action

    private suspend fun refusal(ref: ObjectRef, action: String): PlanRefusal =
        assertIs<DescriptorActionPreparation.Refused>(prepare(lab.id, ref, action)).refusal

    private fun writes(on: ClusterId = lab.id) = sessions.session(on).writes

    /**
     * The design's acceptance: "a pack action is sent exactly as the dry run and the confirmation showed it, through
     * `ActionGuard`". One request object travels prepare, preview and run; the clock moves on, and nothing renders `now`
     * again (plant: "`now` rendered again before the send").
     */
    @Test
    fun aPackActionIsSentExactlyAsTheDryRunAndTheConfirmationShowedIt() = runTest {
        rig(entry(kustomization, actions = arrayOf("reconcile")), plans = mapOf((kustomization to "reconcile") to patch(web)))
        val prepared = ready(web, "reconcile")
        // `now` in whole seconds, as kubectl writes `restartedAt`.
        assertEquals(listOf(Instant.parse("2026-12-22T09:30:00Z")), runtime.planTimes)
        val call = prepared.call
        assertEquals(CallPreview.of(patch(web)), call)
        assertEquals(reconcileBody(web), call.body)
        assertEquals(
            CallPermission(AccessQuery("patch", "kustomize.toolkit.fluxcd.io", "kustomizations", name = "web"), "shop"),
            prepared.permission,
        )
        assertEquals(Pair("pack-kustomization", "Reconcile"), prepared.descriptor to prepared.label)

        val previewed = assertIs<DescriptorActionPreview.Ready>(preview(lab.id, prepared))
        // Flux's reconcile, bound to the object's uid, is its reviewed row (step A5b): T2, a sheet off production.
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, previewed.tier)
        assertEquals(Friction.ConfirmSheet(holdToConfirm = false), previewed.friction)
        assertEquals(null, previewed.receipt)
        val dryRun = writes().dryRuns.single()
        assertSame(prepared.request, dryRun, "the dry run sent the prepared request itself")

        time.advanceBy(2.minutes)
        val progress = run(lab.id, previewed, Confirmation.Sheet(held = false)).last()
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), progress)
        val sent = writes().sent.single()
        assertSame(prepared.request, sent)
        assertEquals(call.body, sent.body)
        assertEquals(call, CallPreview.of(sent), "bytes previewed == bytes sent")
        assertEquals("uid-web", sent.expectedUid, "bound to the object read before the dry run")
        assertEquals(1, runtime.planCount, "rendered once")
        // 0.5 step A4b: the dry run's line and both lines of the send name the pack's action; the offer asked the same.
        assertEquals(listOf(true, false, false), log.entries.map { it.dryRun })
        val fingerprint = DescriptorFileReader.hex(FakeSha256.digest(packText.encodeToByteArray()))
        assertEquals(setOf("pack: pack-kustomization/reconcile sha256:$fingerprint"), log.entries.map { it.origin }.toSet())
        assertEquals(
            prepared.permission,
            ActionPermissions.declared(DeclaredCall(ActionVerb.PATCH, kustomization, patchType = PatchType.MERGE), web, served),
        )
    }

    /** A status patch (cert-manager's renew) is T3 on every cluster, and asks for `patch certificates/status`. */
    @Test
    fun aStatusPatchIsWideAndAsksForItsSubresource() = runTest {
        val renew = patch(
            tls,
            """{"status":{"conditions":[{"type":"Issuing","status":"True"}]},"metadata":{"uid":"uid-web-tls"}}""",
            subresource = "status",
        )
        rig(entry(certificate, actions = arrayOf("renew")), plans = mapOf((certificate to "renew") to renew))
        val prepared = ready(tls, "renew")
        assertEquals(
            CallPermission(AccessQuery("patch", "cert-manager.io", "certificates", "status", "web-tls"), "shop"),
            prepared.permission,
        )
        val previewed = assertIs<DescriptorActionPreview.Ready>(preview(lab.id, prepared))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, previewed.tier)
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), run(lab.id, previewed, Confirmation.Typed("web-tls")).last())
        assertEquals("status", writes().sent.single().subresource)
        assertSame(prepared.request, writes().sent.single())
    }

    /**
     * CloudNativePG's "Backup now": a create of one named object in the object's namespace is T2, confirmed on the
     * receipt of its dry run, which binds the bytes; the permission is `create` on the created kind's plural.
     */
    @Test
    fun aCreateIsConfirmedOnTheReceiptOfItsDryRun() = runTest {
        val backupNow = create(backup, "db-20261222093000")
        rig(entry(cluster, actions = arrayOf("backup")), plans = mapOf((cluster to "backup") to backupNow))
        val prepared = ready(db, "backup")
        assertEquals(CallPermission(AccessQuery("create", "postgresql.cnpg.io", "backups"), "shop"), prepared.permission)
        assertEquals(null, prepared.request.expectedUid, "a create makes a new object: no uid to bind")
        val previewed = assertIs<DescriptorActionPreview.Ready>(preview(lab.id, prepared))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, previewed.tier)
        assertIs<Friction.DiffConfirm>(previewed.friction)
        val receipt = checkNotNull(previewed.receipt)
        // Without the receipt the guard does not confirm a create.
        val unconfirmed = run(lab.id, previewed, Confirmation.DiffAccepted()).last()
        assertEquals(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN), unconfirmed)
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), run(lab.id, previewed, Confirmation.DiffAccepted(receipt)).last())
        assertSame(prepared.request, writes().sent.single())
        assertEquals(writes().dryRuns.single().body, writes().sent.single().body)
    }

    /**
     * Plant: "a create in another namespace" is refused. A create goes without a namespace only when the pack declares its
     * kind cluster-scoped and the cluster serves it so, and is T3; discovery alone never decides (0.5 A4a review): a kind
     * the cluster serves cluster-scoped and the pack does not declare so is refused, as is the other way round, and a
     * namespace on a declared cluster-scoped create. The permission is asked without a namespace then.
     */
    @Test
    fun aCreateStaysInTheObjectsNamespaceOrIsClusterWideAsDeclaredAtT3() = runTest {
        val ring = GroupKind("example.com", "Ring")
        val clusterScoped = { kind: GroupKind -> DeclaredCall(ActionVerb.CREATE, kind, clusterScoped = true) }
        rig(
            entry(cluster, actions = arrayOf("elsewhere", "nowhere", "ringUndeclared", "backupDeclaredWide", "ringNamespaced", "ring")),
            plans = mapOf(
                (cluster to "elsewhere") to create(backup, "db-x", namespace = "kube-system"),
                (cluster to "nowhere") to create(backup, "db-x", namespace = null),
                (cluster to "ringUndeclared") to create(ring, "db-ring"),
                (cluster to "backupDeclaredWide") to create(backup, "db-x", namespace = null),
                (cluster to "ringNamespaced") to create(ring, "db-ring"),
                (cluster to "ring") to create(ring, "db-ring", namespace = null),
            ),
            declared = mapOf(
                (cluster to "nowhere") to DeclaredCall(ActionVerb.CREATE, backup),
                (cluster to "ringNamespaced") to clusterScoped(ring),
            ),
        )
        assertEquals(PlanRefusal.NAMESPACE_CHANGED, refusal(db, "elsewhere"))
        assertEquals(PlanRefusal.NAMESPACE_CHANGED, refusal(db, "nowhere"))
        assertEquals(PlanRefusal.SCOPE_NOT_DECLARED, refusal(db, "ringUndeclared"))
        assertEquals(PlanRefusal.SCOPE_NOT_DECLARED, refusal(db, "backupDeclaredWide"))
        assertEquals(PlanRefusal.NAMESPACE_ON_CLUSTER_KIND, refusal(db, "ringNamespaced"))
        val clusterWide = ready(db, "ring")
        assertEquals(null, clusterWide.call.namespace)
        assertEquals(CallPermission(AccessQuery("create", "example.com", "rings"), null), clusterWide.permission)
        val previewed = assertIs<DescriptorActionPreview.Ready>(preview(lab.id, clusterWide))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, previewed.tier)
    }

    /**
     * The engine renders the call the action declares, or nothing goes out (0.5 A4a review): a runtime that hands over
     * another verb, kind, subresource or patch type than the descriptor declares for the action is refused.
     */
    @Test
    fun aCallOtherThanTheDeclaredOneIsRefused() = runTest {
        val declaredPatch = DeclaredCall(ActionVerb.PATCH, kustomization, patchType = PatchType.MERGE)
        val swapped = mapOf(
            "delete" to ActionRequest(ActionVerb.DELETE, kustomization, "shop", listOf("web")),
            "jsonPatch" to patch(web).revised(patchType = PatchType.JSON),
            "status" to patch(web, subresource = "status"),
            "create" to create(backup, "web-backup"),
            "scale" to
                ActionRequest(
                    ActionVerb.SCALE,
                    kustomization,
                    "shop",
                    listOf("web"),
                    subresource = "scale",
                    body = """{"spec":{"replicas":0}}""",
                    replicas = 0,
                ),
        )
        rig(
            entry(kustomization, actions = (swapped.keys + "honest").toTypedArray()),
            plans = swapped.mapKeys { kustomization to it.key } + ((kustomization to "honest") to patch(web)),
            declared = (swapped.keys + "honest").associate { (kustomization to it) to declaredPatch },
        )
        for (action in swapped.keys) assertEquals(PlanRefusal.NOT_DECLARED, refusal(web, action), action)
        ready(web, "honest")
        assertTrue(writes().dryRuns.isEmpty() && writes().sent.isEmpty())
    }

    /**
     * A patch, a scale or a delete has no receipt; its preview holds it to its dry run instead (0.5 A4a review): after a
     * lock or a trip to the background, or once older than a receipt lasts, the send is refused and nothing goes out.
     */
    @Test
    fun aPreviewWithoutAReceiptIsSentOnlyWhileItHolds() = runTest {
        rig(entry(kustomization, actions = arrayOf("reconcile")), plans = mapOf((kustomization to "reconcile") to patch(web)))
        val prepared = ready(web, "reconcile")
        val beforeTheLock = assertIs<DescriptorActionPreview.Ready>(preview(lab.id, prepared))
        authority.window.closeAll()
        assertEquals(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN), run(lab.id, beforeTheLock, Confirmation.Sheet(held = false)).last())
        val stale = assertIs<DescriptorActionPreview.Ready>(preview(lab.id, prepared))
        time.advanceBy(ActionGuard.RECEIPT_LIFETIME + 1.seconds)
        assertEquals(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN), run(lab.id, stale, Confirmation.Sheet(held = false)).last())
        assertTrue(writes().sent.isEmpty())
        val fresh = assertIs<DescriptorActionPreview.Ready>(preview(lab.id, prepared))
        time.advanceBy(ActionGuard.RECEIPT_LIFETIME - 1.seconds)
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), run(lab.id, fresh, Confirmation.Sheet(held = false)).last())
    }

    /** Plants: "a RoleBinding create at T2", a ClusterRole create, a patch of a ServiceAccount: refused, never tiered. */
    @Test
    fun aCallThatGrantsRightsIsRefused() = runTest {
        val rbac = "rbac.authorization.k8s.io"
        rig(
            entry(cluster, actions = arrayOf("binding", "role")),
            plans = mapOf(
                (cluster to "binding") to create(GroupKind(rbac, "RoleBinding"), "db-admin"),
                (cluster to "role") to create(GroupKind(rbac, "ClusterRole"), "db-admin", namespace = null),
            ),
        )
        assertEquals(PlanRefusal.GRANTS_RIGHTS, refusal(db, "binding"))
        assertEquals(PlanRefusal.GRANTS_RIGHTS, refusal(db, "role"))
        assertTrue(writes().dryRuns.isEmpty() && writes().sent.isEmpty())
    }

    /**
     * Plants of the A4a review: a create of an admission webhook or policy, an APIService, a CRD or a CSR changes how the
     * cluster works for everyone, and is refused like a kind that grants rights, never tiered.
     */
    @Test
    fun aCallThatChangesHowTheClusterWorksIsRefused() = runTest {
        val kinds = mapOf(
            "webhook" to GroupKind("admissionregistration.k8s.io", "MutatingWebhookConfiguration"),
            "validating" to GroupKind("admissionregistration.k8s.io", "ValidatingWebhookConfiguration"),
            "policy" to GroupKind("admissionregistration.k8s.io", "ValidatingAdmissionPolicy"),
            "policyBinding" to GroupKind("admissionregistration.k8s.io", "ValidatingAdmissionPolicyBinding"),
            "apiService" to GroupKind("apiregistration.k8s.io", "APIService"),
            "crd" to GroupKind("apiextensions.k8s.io", "CustomResourceDefinition"),
            "csr" to GroupKind("certificates.k8s.io", "CertificateSigningRequest"),
        )
        rig(
            entry(cluster, actions = kinds.keys.toTypedArray()),
            plans = kinds.entries.associate {
                (cluster to it.key) to
                    create(it.value, "db-x", null)
            },
        )
        for (action in kinds.keys) assertEquals(PlanRefusal.CONTROLS_THE_CLUSTER, refusal(db, action), action)
        assertTrue(writes().dryRuns.isEmpty() && writes().sent.isEmpty())
    }

    /**
     * Plants: "a kind outside the descriptor" (the engine patches a Deployment from a Kustomization's action), another
     * object's name or namespace, a standard change smuggled in, a scale of `status`, a delete with a body, a create
     * without a valid name (`now`'s colons, a name made of `{{ name }}` text).
     */
    @Test
    fun aCallThatIsNotTheOneADescriptorMayMakeIsRefused() = runTest {
        val other = ObjectRef(kustomization, "shop", "other")
        val hostile = mapOf(
            "deployment" to patch(ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")),
            "otherName" to patch(other),
            "otherNamespace" to patch(ObjectRef(kustomization, "kube-system", "web")),
            "change" to patch(web).revised(change = StandardChange.Suspended(true)),
            "scaleStatus" to ActionRequest(ActionVerb.SCALE, kustomization, "shop", listOf("web"), subresource = "status", body = "{}"),
            "patchEviction" to patch(web, subresource = "eviction"),
            "deleteBody" to ActionRequest(ActionVerb.DELETE, kustomization, "shop", listOf("web"), body = "{}"),
            "restart" to ActionRequest(ActionVerb.RESTART, kustomization, "shop", listOf("web")),
            "colons" to create(backup, "web-2026-12-22T09:30:00Z"),
            "braces" to create(backup, "{{ name }}"),
            "unserved" to create(GroupKind("example.com", "Ghost"), "web-ghost"),
            // The A4a re-review: a patch must carry the uid of the object read, and no call writes a Secret.
            "noUid" to patch(web, """{"metadata":{"annotations":{"a":"b"}}}"""),
            "otherUid" to patch(web, reconcileBody(other)),
            "secretPatch" to patch(ObjectRef(GroupKind.SECRET, "shop", "web")),
            "secretCreate" to ActionRequest(ActionVerb.CREATE, GroupKind.SECRET, "shop", listOf("web-token"), body = "{}"),
        )
        rig(entry(kustomization, actions = hostile.keys.toTypedArray()), plans = hostile.mapKeys { kustomization to it.key })
        val expected = mapOf(
            "deployment" to PlanRefusal.NOT_THIS_OBJECT,
            "otherName" to PlanRefusal.NOT_THIS_OBJECT,
            "otherNamespace" to PlanRefusal.NOT_THIS_OBJECT,
            "change" to PlanRefusal.UNSUPPORTED_CALL,
            "scaleStatus" to PlanRefusal.UNSUPPORTED_CALL,
            "patchEviction" to PlanRefusal.UNSUPPORTED_CALL,
            "deleteBody" to PlanRefusal.UNSUPPORTED_CALL,
            "restart" to PlanRefusal.UNSUPPORTED_CALL,
            "colons" to PlanRefusal.INVALID_NAME,
            "braces" to PlanRefusal.INVALID_NAME,
            "unserved" to PlanRefusal.TARGET_NOT_SERVED,
            "noUid" to PlanRefusal.UNSUPPORTED_CALL,
            "otherUid" to PlanRefusal.UNSUPPORTED_CALL,
            "secretPatch" to PlanRefusal.WRITES_A_SECRET,
            "secretCreate" to PlanRefusal.WRITES_A_SECRET,
        )
        for ((action, refusal) in expected) assertEquals(refusal, refusal(web, action), action)
        assertTrue(writes().dryRuns.isEmpty() && writes().sent.isEmpty())
    }

    /** The A4b re-review: a built-in descriptor from a pack the app cannot fingerprint is not run without its origin. */
    @Test
    fun aPackWithoutAFingerprintIsNotRun() = runTest {
        rig(
            entry(kustomization, actions = arrayOf("reconcile")).copy(source = "another pack"),
            plans = mapOf(kustomization to "reconcile" to patch(web, reconcileBody(web))),
        )
        assertEquals(PlanRefusal.NOT_IN_USE, refusal(web, "reconcile"))
        assertTrue(writes().dryRuns.isEmpty() && writes().sent.isEmpty())
    }

    /** The A4b review: a body the confirmation could not show whole is never prepared; one of exactly the bound is. */
    @Test
    fun aBodyLongerThanTheConfirmationShowsIsRefused() = runTest {
        fun padded(length: Int): String {
            val head = "{\"p\":\""
            val tail = "\"," + reconcileBody(web).removePrefix("{")
            return head + "x".repeat(length - head.length - tail.length) + tail
        }
        val atTheBound = padded(CallPreview.MAX_BODY_LENGTH)
        assertEquals(CallPreview.MAX_BODY_LENGTH, atTheBound.length)
        val plans = mapOf("whole" to patch(web, atTheBound), "over" to patch(web, padded(CallPreview.MAX_BODY_LENGTH + 1)))
        rig(entry(kustomization, actions = plans.keys.toTypedArray()), plans = plans.mapKeys { kustomization to it.key })
        assertEquals(PlanRefusal.BODY_TOO_LARGE, refusal(web, "over"))
        val whole = assertIs<DescriptorActionPreparation.Ready>(prepare(lab.id, web, "whole")).action
        assertEquals(atTheBound, whole.call.body)
        assertTrue(writes().dryRuns.isEmpty() && writes().sent.isEmpty())
    }

    /**
     * Plant: "a user-sourced action". An imported descriptor's actions are view-only (decided for 0.5): refused
     * before the runtime is asked, even by a runtime that would plan one.
     */
    @Test
    fun anImportedDescriptorsActionIsNeverPrepared() = runTest {
        rig(entry(kustomization, DescriptorOrigin.USER, "reconcile"), plans = mapOf((kustomization to "reconcile") to patch(web)))
        assertEquals(PlanRefusal.IMPORTED, refusal(web, "reconcile"))
        assertEquals(0, runtime.planCount)
    }

    /** No descriptor, an action it does not have, one whose `when` does not hold now, an unreadable object: nothing planned. */
    @Test
    fun anActionIsPreparedOnlyWhereItIsOffered() = runTest {
        rig(entry(kustomization, actions = arrayOf("reconcile", "suspend")), plans = mapOf((kustomization to "reconcile") to patch(web)))
        assertEquals(PlanRefusal.NO_DESCRIPTOR, refusal(tls, "renew"))
        assertEquals(PlanRefusal.NO_SUCH_ACTION, refusal(web, "delete"))
        runtime.objectReadings[kustomization] = ComfortReading(actionIds = listOf("reconcile"))
        assertEquals(PlanRefusal.NOT_OFFERED, refusal(web, "suspend"))
        runtime.objectReadings[kustomization] = ComfortReading(overBudget = true)
        assertEquals(PlanRefusal.OBJECT_UNREADABLE, refusal(web, "reconcile"))
        assertEquals(0, runtime.planCount)
        sessions.session(lab.id).resources.obj(web).value = ObjectState.Deleted(null)
        assertEquals(DescriptorActionPreparation.Gone, prepare(lab.id, web, "reconcile"))
    }

    /** Plant: "a send without a write window". Production needs its window for the dry run and for the send. */
    @Test
    fun productionNeedsItsWindowForTheDryRunAndTheSend() = runTest {
        rig(entry(kustomization, actions = arrayOf("reconcile")), on = prod.id, plans = mapOf((kustomization to "reconcile") to patch(web)))
        val prepared = ready(web, "reconcile", on = prod.id)
        assertEquals(DescriptorActionPreview.RequiresWriteWindow, preview(prod.id, prepared))
        assertTrue(writes(prod.id).dryRuns.isEmpty())
        val opened = authority.openWriteWindow(prod.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prod.id)))
        assertIs<OpenWriteWindow.Result.Opened>(opened)
        val previewed = assertIs<DescriptorActionPreview.Ready>(preview(prod.id, prepared))
        authority.window.close(prod.id)
        assertEquals(WriteProgress.RequiresWriteWindow, run(prod.id, previewed, Confirmation.Sheet(held = true)).last())
        assertTrue(writes(prod.id).sent.isEmpty())
    }

    /** An action prepared on one cluster is neither previewed nor sent on another. */
    @Test
    fun anActionPreparedOnOneClusterIsRefusedOnAnother() = runTest {
        rig(entry(kustomization, actions = arrayOf("reconcile")), plans = mapOf((kustomization to "reconcile") to patch(web)))
        val prepared = ready(web, "reconcile")
        assertEquals(DescriptorActionPreview.Rejected(OTHER_CLUSTER), preview(prod.id, prepared))
        val previewed = assertIs<DescriptorActionPreview.Ready>(preview(lab.id, prepared))
        assertEquals(WriteProgress.Rejected(OTHER_CLUSTER), run(prod.id, previewed, Confirmation.Sheet(held = true)).last())
        assertTrue(writes(prod.id).sent.isEmpty() && writes().sent.isEmpty())
        time.advanceBy(1.seconds)
    }

    @Test
    fun anObjectNameIsADnsSubdomain() {
        listOf("db", "db-20261222093000", "a.b-c", "0").forEach { assertTrue(PrepareDescriptorAction.isObjectName(it), it) }
        listOf("", "Db", "a_b", "-a", "a-", "a..b", "a:b", "{{ name }}", "a".repeat(254), "a\u202Eb")
            .forEach { assertTrue(!PrepareDescriptorAction.isObjectName(it), it) }
    }
}
