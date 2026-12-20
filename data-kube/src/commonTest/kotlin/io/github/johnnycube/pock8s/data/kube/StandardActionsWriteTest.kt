package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.testing.FakeCall
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.OwnerRef
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.write.ActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * What each standard action puts on the wire (spec, "The standard actions"), through the gate and the write adapter,
 * against the library's fake client: method, path with the dry-run flag, content type and body, as kubectl sends them.
 */
class StandardActionsWriteTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    private val deployments = GroupVersionResource("apps", "v1", "deployments")
    private val replicaSets = GroupVersionResource("apps", "v1", "replicasets")
    private val nodes = GroupVersionResource("", "v1", "nodes")
    private val cronJobs = GroupVersionResource("batch", "v1", "cronjobs")

    private inner class Rig(scope: TestScope) {
        val client = serving(lab)

        /**
         * Runs whenever the adapter asks the session's discovery for a kind, after it claimed the ticket and before its
         * reads: what happens on the phone while the adapter prepares the request. (A hook inside the client's reads would
         * need a client of its own that writes, which these tests cannot build without kube-kmp's writes artifact.)
         */
        var whilePreparing: suspend () -> Unit = {}
        private val discovery = object : DiscoveryPort {
            private val ready = FakeDiscoveryPort(DiscoveryState.Ready(CATALOG))

            override fun catalog() = flow {
                whilePreparing()
                emitAll(ready.catalog())
            }

            override suspend fun refresh() = ready.refresh()
        }
        val time = scope.testScheduler.timeSource
        val clusters = FakeClusterRepository(listOf(lab))
        val authority = TestWriteAuthority(time, sha256 = FakeSha256, clusters = clusters)
        val window = authority.window
        val guard = authority.guard
        val sessions = FakeClusterSessions(time).apply {
            session(lab.id).writes.delegate =
                writeChannel(lab.id, ClientHolder { client }, guard, discovery).writes
        }
        private val prepare = PrepareAction(sessions, TestTime(), SequentialIds("a1b2c"))

        /** A delete as the domain builds it: only `PrepareAction` reads the facts its tier rests on (M4-2 review M2). */
        suspend fun readDelete(detail: ObjectDetail, propagation: Propagation): ActionRequest {
            sessions.session(lab.id).resources.obj(detail.ref).value = ObjectState.Ready(detail)
            val prepared = prepare(lab.id, detail.ref, StandardAction.DELETE, ActionInput.DeleteWith(propagation))
            return (prepared as ActionPreparation.Ready).request
        }
        val log = FakeActionLogStore()
        val gate = authority.writeGate(clusters, sessions, log, TestTime(), SequentialIds())
        val preview = authority.previewWrite(clusters, sessions, log, TestTime(), SequentialIds())

        suspend fun send(request: ActionRequest, confirmation: Confirmation = Confirmation.Implicit()): WriteResult =
            (gate(lab.id, request, confirmation).last() as WriteProgress.Finished).result

        val writes: List<FakeCall> get() = client.calls.filter { it.verb in setOf(Verb.CREATE, Verb.PATCH, Verb.DELETE, Verb.UPDATE) }
    }

    private fun reviewed(verb: ActionVerb, kind: GroupKind, namespace: String?, name: String, change: StandardChange) =
        StandardFixtures.request(verb, kind, namespace, name, change)

    private fun api(verb: ActionVerb, change: StandardChange) = reviewed(verb, GroupKind.DEPLOYMENT, "shop", "api", change)

    private val runNow =
        reviewed(ActionVerb.RUN_NOW, GroupKind.CRON_JOB, "shop", "nightly", StandardChange.RunJob("nightly-manual-a1b2c", "uid-nightly"))

    private fun obj(json: String) = KubeObject.parse(json.trimIndent())

    private val deployment get() = obj(
        """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"api","namespace":"shop","uid":"uid-api",
        "annotations":{"deployment.kubernetes.io/revision":"3"}},
        "spec":{"replicas":3,"selector":{"matchLabels":{"app":"api"}},
        "template":{"metadata":{"labels":{"app":"api"}},"spec":{"containers":[{"name":"api","image":"api:3"}]}}}}""",
    )

    private fun replicaSet(name: String, revision: Int, image: String, ownerUid: String = "uid-api") = obj(
        """{"apiVersion":"apps/v1","kind":"ReplicaSet","metadata":{"name":"$name","namespace":"shop","uid":"uid-$name",
        "labels":{"app":"api","pod-template-hash":"h$revision"},
        "annotations":{"deployment.kubernetes.io/revision":"$revision","kubernetes.io/change-cause":"to $image"},
        "ownerReferences":[{"apiVersion":"apps/v1","kind":"Deployment","name":"api","uid":"$ownerUid","controller":true}]},
        "spec":{"replicas":0,"selector":{"matchLabels":{"app":"api","pod-template-hash":"h$revision"}},
        "template":{"metadata":{"labels":{"app":"api","pod-template-hash":"h$revision"}},
        "spec":{"containers":[{"name":"api","image":"$image"}]}}}}""",
    )

    private val apiRef = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
    private val pods = GroupVersionResource("", "v1", "pods")

    private fun pod(
        uid: String,
        finalizers: String = "[]",
        owner: String = """{"apiVersion":"apps/v1","kind":"ReplicaSet","name":"api-h3","uid":"uid-api-h3","controller":true}""",
    ) = obj(
        """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"api-1","namespace":"shop","uid":"$uid","finalizers":$finalizers,
        "ownerReferences":[$owner]},"spec":{"containers":[{"name":"api","image":"api:3"}]}}""",
    )

    private val node get() = obj("""{"apiVersion":"v1","kind":"Node","metadata":{"name":"node-1","uid":"uid-node-1"},"spec":{}}""")

    private fun cronJob(uid: String = "uid-nightly") = obj(
        """{"apiVersion":"batch/v1","kind":"CronJob","metadata":{"name":"nightly","namespace":"shop","uid":"$uid"},
        "spec":{"schedule":"0 3 * * *","jobTemplate":{"metadata":{"labels":{"team":"ops"},"annotations":{"note":"keep"}},
        "spec":{"template":{"spec":{"restartPolicy":"Never","containers":[{"name":"run","image":"busybox"}]}}}}}}""",
    )

    @Test
    fun restartPauseAndResumeAreStrategicMergePatchesOfTheDeployment() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(deployments, deployment)
        val restart = api(ActionVerb.RESTART, StandardChange.Restart("2026-12-08T10:00:00Z"))
        assertEquals(WriteResult.Accepted(), rig.send(restart))
        assertEquals(WriteResult.Accepted(), rig.send(api(ActionVerb.PAUSE_ROLLOUT, StandardChange.Paused(true))))
        assertEquals(WriteResult.Accepted(), rig.send(api(ActionVerb.RESUME_ROLLOUT, StandardChange.Paused(false))))
        val (restarted, paused, resumed) = rig.writes
        assertEquals("/apis/apps/v1/namespaces/shop/deployments/api?fieldManager=pock8s", restarted.path)
        assertEquals("application/strategic-merge-patch+json", restarted.contentType)
        assertEquals(
            """{"spec":{"template":{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":"2026-12-08T10:00:00Z"}}}}}""",
            restarted.body,
        )
        assertEquals("""{"spec":{"paused":true}}""", paused.body)
        assertEquals("""{"spec":{"paused":null}}""", resumed.body)
        assertEquals("application/strategic-merge-patch+json", resumed.contentType)
    }

    @Test
    fun cordonAndUncordonPatchTheNode() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(nodes, node)
        rig.send(reviewed(ActionVerb.CORDON, GroupKind.NODE, null, "node-1", StandardChange.Unschedulable(true)))
        rig.send(reviewed(ActionVerb.UNCORDON, GroupKind.NODE, null, "node-1", StandardChange.Unschedulable(false)))
        val (cordon, uncordon) = rig.writes
        assertEquals("/api/v1/nodes/node-1?fieldManager=pock8s", cordon.path)
        assertEquals("application/strategic-merge-patch+json", cordon.contentType)
        assertEquals("""{"spec":{"unschedulable":true}}""", cordon.body)
        assertEquals("""{"spec":{"unschedulable":null}}""", uncordon.body)
    }

    @Test
    fun suspendAndResumeAreMergePatchesOfTheCronJob() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(cronJobs, cronJob())
        rig.send(reviewed(ActionVerb.SUSPEND, GroupKind.CRON_JOB, "shop", "nightly", StandardChange.Suspended(true)))
        rig.send(reviewed(ActionVerb.RESUME, GroupKind.CRON_JOB, "shop", "nightly", StandardChange.Suspended(false)))
        val (suspend, resume) = rig.writes
        assertEquals("/apis/batch/v1/namespaces/shop/cronjobs/nightly?fieldManager=pock8s", suspend.path)
        assertEquals("application/merge-patch+json", suspend.contentType)
        assertEquals("""{"spec":{"suspend":true}}""", suspend.body)
        assertEquals("""{"spec":{"suspend":false}}""", resume.body)
    }

    @Test
    fun aMetadataEditSetsAndRemovesWithNull() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(deployments, deployment)
        val change = StandardChange.Metadata(MetadataField.ANNOTATIONS, mapOf("note" to "say \"hi\" = ok"), setOf("old"))
        rig.send(reviewed(ActionVerb.ANNOTATE, GroupKind.DEPLOYMENT, "shop", "api", change), Confirmation.Sheet(held = false))
        val labels = StandardChange.Metadata(MetadataField.LABELS, mapOf("tier" to "web"), emptySet())
        rig.send(reviewed(ActionVerb.LABEL, GroupKind.DEPLOYMENT, "shop", "api", labels), Confirmation.Sheet(held = false))
        val (annotate, label) = rig.writes
        assertEquals("application/merge-patch+json", annotate.contentType)
        assertEquals("""{"metadata":{"annotations":{"note":"say \"hi\" = ok","old":null}}}""", annotate.body)
        assertEquals("""{"metadata":{"labels":{"tier":"web"}}}""", label.body)
    }

    @Test
    fun aDeleteCarriesItsPropagationAndTheUidItRead() = runTest(timeout = 30.seconds) {
        val rig = Rig(this)
        rig.client.put(deployments, deployment)
        val delete = rig.readDelete(ObjectDetail(apiRef, "uid-api", "1"), Propagation.FOREGROUND)
        // A foreground delete answers with the object still there, marked for deletion: the outcome is pending.
        assertEquals(WriteProgress.Finished(WriteResult.Accepted(pending = true)), rig.preview(lab.id, delete))
        val dry = rig.writes.single()
        assertTrue("dryRun=All" in dry.path, dry.path)
        val body = Json.parseToJsonElement(checkNotNull(dry.body)).jsonObject
        assertEquals("Foreground", body["propagationPolicy"]?.jsonPrimitive?.content)
        assertEquals("uid-api", body["preconditions"]?.jsonObject?.get("uid")?.jsonPrimitive?.content)

        // Without a change, a delete still names kubectl's default rather than the resource's own.
        val plain = StandardFixtures.request(delete.verb, delete.target, delete.namespace, delete.names.single(), null)
        rig.send(plain, Confirmation.Typed("api"))
        val sent = Json.parseToJsonElement(checkNotNull(rig.writes.last().body)).jsonObject
        assertEquals("Background", sent["propagationPolicy"]?.jsonPrimitive?.content)
        assertNull(sent["preconditions"])
    }

    /**
     * M4-2 review M2: the tier of a delete rests on what `PrepareAction` read. The adapter reads the object again and
     * sends nothing when it is another object (uid), has finalizers now, or another controller.
     */
    @Test
    fun aDeleteOfAnObjectThatChangedSinceItWasReadSendsNothing() = runTest(timeout = 30.seconds) {
        val rig = Rig(this)
        val podRef = ObjectRef(GroupKind.POD, "shop", "api-1")
        val owner = OwnerRef(ObjectRef(GroupKind.REPLICA_SET, "shop", "api-h3"), "uid-api-h3", controller = true)
        val delete = rig.readDelete(ObjectDetail(podRef, "uid-api-1", "1", owners = listOf(owner)), Propagation.BACKGROUND)
        val changed = WriteResult.Failed(KubeFailure.Changed(podRef))

        rig.client.put(pods, pod(uid = "uid-api-1", finalizers = """["example.com/keep"]"""))
        assertEquals(changed, rig.send(delete, Confirmation.Sheet(held = false)))
        rig.client.put(pods, pod(uid = "uid-recreated"))
        assertEquals(changed, rig.send(delete, Confirmation.Sheet(held = false)))
        rig.client.put(
            pods,
            pod(
                uid = "uid-api-1",
                owner = """{"apiVersion":"kubevirt.io/v1","kind":"VirtualMachineInstance","name":"db","uid":"u","controller":true}""",
            ),
        )
        assertEquals(changed, rig.send(delete, Confirmation.Sheet(held = false)))
        assertTrue(rig.writes.isEmpty())

        rig.client.put(pods, pod(uid = "uid-api-1"))
        assertEquals(WriteResult.Accepted(), rig.send(delete, Confirmation.Sheet(held = false)))
        assertEquals(Verb.DELETE, rig.writes.single().verb)
    }

    @Test
    fun runNowCreatesTheJobFromTheCronJobsTemplate() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(cronJobs, cronJob())
        val run = runNow
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), rig.preview(lab.id, run))
        assertTrue("dryRun=All" in rig.writes.single().path)
        assertEquals(WriteResult.Accepted(), rig.send(run, Confirmation.Sheet(held = false)))
        val calls = rig.client.calls.map { it.verb }
        assertEquals(listOf(Verb.GET, Verb.CREATE, Verb.GET, Verb.CREATE), calls, "the CronJob is read before each create")
        val create = rig.writes.last()
        assertEquals("/apis/batch/v1/namespaces/shop/jobs?fieldManager=pock8s", create.path)
        val job = Json.parseToJsonElement(checkNotNull(create.body)).jsonObject
        val metadata = job.getValue("metadata").jsonObject
        assertEquals("Job", job["kind"]?.jsonPrimitive?.content)
        assertEquals("nightly-manual-a1b2c", metadata["name"]?.jsonPrimitive?.content)
        assertEquals("manual", metadata.getValue("annotations").jsonObject["cronjob.kubernetes.io/instantiate"]?.jsonPrimitive?.content)
        assertEquals("keep", metadata.getValue("annotations").jsonObject["note"]?.jsonPrimitive?.content)
        assertEquals("ops", metadata.getValue("labels").jsonObject["team"]?.jsonPrimitive?.content)
        val owner = metadata.getValue("ownerReferences").jsonArray.single().jsonObject
        assertEquals("CronJob", owner["kind"]?.jsonPrimitive?.content)
        assertEquals("uid-nightly", owner["uid"]?.jsonPrimitive?.content)
        assertEquals("true", owner["controller"]?.jsonPrimitive?.content)
        // As kubectl's `create job` (M4-2 review M3): blocking the owner's deletion needs `cronjobs/finalizers`.
        assertFalse("blockOwnerDeletion" in owner, "$owner")
        assertEquals(cronJob().objectAt("spec", "jobTemplate", "spec"), job["spec"] as JsonObject)
    }

    /**
     * M4-2 review M4: the app locks while the adapter prepares a run now (the kind, the CronJob), after the ticket was
     * claimed. Since step A3 kube-kmp also asks the ticket right before the request leaves (data-kube-writes'
     * `KubeWriteChannelsTest`).
     */
    @Test
    fun aLockWhileTheAdapterPreparesSendsNothing() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(cronJobs, cronJob())
        rig.whilePreparing = { rig.window.closeAll() }
        assertEquals(WriteResult.Lapsed, rig.send(runNow, Confirmation.Sheet(held = false)))
        assertEquals(listOf(Verb.GET), rig.client.calls.map { it.verb })

        // The same for an undo and a delete.
        rig.client.put(deployments, deployment)
        rig.client.put(replicaSets, replicaSet("api-h2", 2, "api:2"))
        val undo = api(ActionVerb.UNDO_ROLLOUT, StandardChange.UndoTo(2, "api-h2", "uid-api"))
        assertEquals(WriteResult.Lapsed, rig.send(undo, Confirmation.Sheet(held = false)))
        rig.whilePreparing = {}
        val delete = rig.readDelete(ObjectDetail(apiRef, "uid-api", "1"), Propagation.BACKGROUND)
        rig.whilePreparing = { rig.window.closeAll() }
        assertEquals(WriteResult.Lapsed, rig.send(delete, Confirmation.Typed("api")))
        assertTrue(rig.writes.isEmpty())
    }

    @Test
    fun runNowOfARecreatedCronJobSendsNothing() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(cronJobs, cronJob(uid = "uid-new"))
        val run = runNow
        assertEquals(
            WriteResult.Failed(KubeFailure.Changed(ObjectRef(GroupKind.CRON_JOB, "shop", "nightly"))),
            rig.send(run, Confirmation.Sheet(held = false)),
        )
        assertTrue(rig.writes.isEmpty())
        assertEquals("FAILED", rig.log.entries.last().outcome.name)
    }

    @Test
    fun anUndoPutsTheRevisionsTemplateBackAfterTestingTheUid() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(deployments, deployment)
        rig.client.put(replicaSets, replicaSet("api-h2", 2, "api:2"), replicaSet("api-h3", 3, "api:3"))
        val undo = api(ActionVerb.UNDO_ROLLOUT, StandardChange.UndoTo(2, "api-h2", "uid-api"))
        assertEquals(WriteResult.Accepted(), rig.send(undo, Confirmation.Sheet(held = false)))
        val patch = rig.writes.single()
        assertEquals("/apis/apps/v1/namespaces/shop/deployments/api?fieldManager=pock8s", patch.path)
        assertEquals("application/json-patch+json", patch.contentType)
        val ops = Json.parseToJsonElement(checkNotNull(patch.body)).jsonArray.map { it.jsonObject }
        assertEquals(listOf("test", "replace", "replace"), ops.map { it["op"]?.jsonPrimitive?.content })
        assertEquals("uid-api", ops[0]["value"]?.jsonPrimitive?.content)
        assertEquals("/spec/template", ops[1]["path"]?.jsonPrimitive?.content)
        // kubectl's second op (M4-2 review L2): the revision's annotations come back, the Deployment keeps its bookkeeping.
        assertEquals("/metadata/annotations", ops[2]["path"]?.jsonPrimitive?.content)
        assertEquals(
            Json.parseToJsonElement("""{"deployment.kubernetes.io/revision":"3","kubernetes.io/change-cause":"to api:2"}"""),
            ops[2]["value"],
        )
        val template = ops[1].getValue("value").jsonObject
        val labels = template.getValue("metadata").jsonObject.getValue("labels").jsonObject
        assertFalse("pod-template-hash" in labels, "the hash label stays with the ReplicaSet")
        val containers = template.getValue("spec").jsonObject.getValue("containers").jsonArray
        assertEquals("api:2", containers[0].jsonObject["image"]?.jsonPrimitive?.content)
        // The fake applied it: the Deployment runs revision 2's image again.
        val stored = rig.client.get(ResourceRef(deployments, true).obj("api", "shop"))
        assertEquals("api:2", imageOf(stored))
    }

    /** As `kubectl rollout restart` and `undo` (M4-2 review L1, L2): a paused rollout is resumed first. */
    @Test
    fun aRestartOrAnUndoOfAPausedDeploymentSendsNothing() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        val paused = obj(deployment.raw.toString().replace(""""spec":{"replicas":3""", """"spec":{"paused":true,"replicas":3"""))
        assertEquals(true, paused.boolean("spec", "paused"))
        rig.client.put(deployments, paused)
        rig.client.put(replicaSets, replicaSet("api-h2", 2, "api:2"))
        val changed = WriteResult.Failed(KubeFailure.Changed(apiRef))
        assertEquals(changed, rig.send(api(ActionVerb.RESTART, StandardChange.Restart("2026-12-08T10:00:00Z"))))
        val undo = api(ActionVerb.UNDO_ROLLOUT, StandardChange.UndoTo(2, "api-h2", "uid-api"))
        assertEquals(changed, rig.send(undo, Confirmation.Sheet(held = false)))
        assertTrue(rig.writes.isEmpty())
    }

    private fun imageOf(obj: KubeObject): String? =
        obj.arrayAt("spec", "template", "spec", "containers")?.firstOrNull()?.jsonObject?.get("image")?.jsonPrimitive?.content

    @Test
    fun anUndoToAReplicaSetThatIsNoLongerTheDeploymentsSendsNothing() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(deployments, deployment)
        rig.client.put(replicaSets, replicaSet("api-h2", 2, "api:2", ownerUid = "uid-someone-else"))
        val undo = api(ActionVerb.UNDO_ROLLOUT, StandardChange.UndoTo(2, "api-h2", "uid-api"))
        assertEquals(
            WriteResult.Failed(KubeFailure.Changed(ObjectRef(GroupKind.REPLICA_SET, "shop", "api-h2"))),
            rig.send(undo, Confirmation.Sheet(held = false)),
        )
        // A revision that moved on (the controller renumbers a template it reuses) sends nothing either.
        rig.client.put(replicaSets, replicaSet("api-h2", 4, "api:2"))
        assertEquals(
            WriteResult.Failed(KubeFailure.Changed(ObjectRef(GroupKind.REPLICA_SET, "shop", "api-h2"))),
            rig.send(undo, Confirmation.Sheet(held = false)),
        )
        assertTrue(rig.writes.isEmpty())
    }

    /**
     * A run now's create is not wrapped by a Secret's scrub, so the channel's last catch tells an admission refusal as one
     * (M4-8 A4b review L5): a webhook's 403 is no missing permission, a quota's 403 neither, RBAC's own 403 still is.
     */
    @Test
    fun anAdmissionRefusalOfARunNowIsOneRefusal() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(cronJobs, cronJob())
        val webhook = "jobs.batch \"nightly-manual-a1b2c\" is forbidden: admission webhook \"jobs.example.com\" denied the request: no"
        val quota = "jobs.batch \"nightly-manual-a1b2c\" is forbidden: exceeded quota: jobs, requested: count/jobs.batch=1"
        for ((message, byWebhook) in listOf(webhook to true, quota to false)) {
            rig.client.failNext(
                Verb.CREATE,
                KubeException.Api(KubeStatus(code = 403, status = "Failure", reason = "Forbidden", message = message)),
            )
            assertEquals(
                WriteResult.Failed(KubeFailure.AdmissionDenied(403, message, byWebhookOrPolicy = byWebhook)),
                rig.send(runNow, Confirmation.Sheet(held = false)),
                message,
            )
        }
        val rbac = "jobs.batch is forbidden: User \"ada\" cannot create resource \"jobs\" in API group \"batch\" in the namespace \"shop\""
        rig.client.failNext(
            Verb.CREATE,
            KubeException.Api(KubeStatus(code = 403, status = "Failure", reason = "Forbidden", message = rbac)),
        )
        val failed = rig.send(runNow, Confirmation.Sheet(held = false))
        assertTrue(failed is WriteResult.Failed && failed.failure is KubeFailure.Forbidden, "$failed")
    }

    @Test
    fun aStandardActionWhoseAnswerIsLostIsUnknownAndAFailedReadIsAFailure() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(nodes, node)
        rig.client.failNext(Verb.PATCH, KubeException.Transport(TransportFailure.ConnectionLost))
        val cordon = reviewed(ActionVerb.CORDON, GroupKind.NODE, null, "node-1", StandardChange.Unschedulable(true))
        assertEquals(WriteResult.Unknown(UnknownReason.CONNECTION_LOST), rig.send(cordon))
        assertEquals("UNKNOWN", rig.log.entries.last().outcome.name)

        // The read before a run now went wrong: nothing was created, so it is a plain failure.
        rig.client.failNext(Verb.GET, KubeException.Transport(TransportFailure.ConnectionLost))
        val run = runNow
        val result = rig.send(run, Confirmation.Sheet(held = false))
        assertTrue(result is WriteResult.Failed, "$result")
        assertTrue(rig.client.calls.none { it.verb == Verb.CREATE })
    }

    @Test
    fun theScaleOfPrepareActionPatchesTheScaleSubresource() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.client.put(deployments, deployment)
        val scale = ActionRequest(
            ActionVerb.SCALE,
            GroupKind.DEPLOYMENT,
            "shop",
            listOf("api"),
            subresource = "scale",
            patchType = PatchType.MERGE,
            body = """{"spec":{"replicas":0}}""",
            replicas = 0,
        )
        assertEquals(WriteResult.Accepted(), rig.send(scale))
        val call = rig.writes.single()
        assertEquals("/apis/apps/v1/namespaces/shop/deployments/api/scale?fieldManager=pock8s", call.path)
        assertEquals("application/merge-patch+json", call.contentType)
        assertEquals("""{"spec":{"replicas":0}}""", call.body)
    }

    private companion object {
        val VERBS = setOf("get", "list", "watch", "create", "update", "patch", "delete")

        fun type(group: String, kind: String, plural: String, namespaced: Boolean, subresources: Set<String> = emptySet()) =
            ResourceType(GroupVersionKind(GroupKind(group, kind), "v1"), plural, namespaced, VERBS, subresources = subresources)

        val CATALOG = KindCatalog(
            listOf(
                KubeFixtures.DEPLOYMENTS,
                type("apps", "ReplicaSet", "replicasets", namespaced = true, setOf("scale", "status")),
                type("", "Node", "nodes", namespaced = false, setOf("status")),
                type("batch", "CronJob", "cronjobs", namespaced = true, setOf("status")),
                type("batch", "Job", "jobs", namespaced = true, setOf("status")),
                type("", "Pod", "pods", namespaced = true, setOf("status")),
            ),
        )
    }
}
