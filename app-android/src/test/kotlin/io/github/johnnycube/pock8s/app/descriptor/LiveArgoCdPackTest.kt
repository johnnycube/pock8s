package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.descriptors.BuiltInPacks
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PrepareDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreviewDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RunDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The Argo CD pack on a live Argo CD install, with kubectl as the oracle of every path ([LivePackOracle]): the test
 * makes two projects (its own, restricted, and an open one) and Applications on the folders of the rig's git repository
 * in fixed states: synced and healthy, out of sync with a destination by cluster name, degraded, progressing, suspended
 * by a paused Deployment, a path that does not exist, a destination the project does not permit, a sync the API server
 * refuses while it waits to retry and once its retries are spent, two sources of which one is paused and a resource not
 * pruned, and two paused ones that then fail: one whose next sync is refused, one whose path is renamed. An
 * ApplicationSet generates two Applications and one's generator fails; with the rig's progressive syncs on
 * (`POCK8S_IT_ARGO_CD_PROGRESSIVE=1`), a RollingSync waits for its first step. Each is read through the real gateway and
 * the real engine and compared with kubectl; every relation's target must exist but the ones missing on purpose. Then
 * every action of the pack runs: prepared, dry-run by the server (no refresh annotation and no operation set by it), sent
 * through the gate, and its effect checked with kubectl. Refresh and Hard refresh: the controller compares again
 * (`status.reconciledAt` at or after the send) and removes the annotation. Sync on the Application out of sync: first
 * prepared and the Application changed before the send, which the server refuses (the patch carries the version read);
 * then again, and the controller runs the operation, started by `pock8s`, and the Application is synced and healthy.
 *
 * These are the states of the pack's fixtures: with `POCK8S_IT_ARGO_CD_RECORD=<dir>` the test writes each object as
 * `kubectl get -o json` gives it, without its labels, annotations and managed fields, under the fixture's name into
 * `<dir>`, from which `descriptors/packs/fixtures/argo-cd` is recorded again ([ArgoCdPackContractTest]).
 *
 * Needs a throwaway k3d cluster with Argo CD (`POCK8S_RIG_PACKS=argo-cd tools/pack-rig.sh up`): `POCK8S_IT_KUBECONFIG`,
 * `POCK8S_IT_ARGO_CD_CONTEXT` and `POCK8S_IT_ARGO_CD_GIT` (the rig's repository argo.git), else the test is skipped.
 * Everything it makes is labelled `pock8s-it=packs`: its Argo CD objects in the namespace `argocd`, and the namespaces
 * `pock8s-it-packs-argo-*` it deploys to; it sweeps them first and last, so a killed run leaves nothing behind for long.
 */
class LiveArgoCdPackTest {
    private val cluster = LiveFluxCluster(context = System.getenv("POCK8S_IT_ARGO_CD_CONTEXT").orEmpty())
    private val git = System.getenv("POCK8S_IT_ARGO_CD_GIT").orEmpty()
    private val progressive = System.getenv("POCK8S_IT_ARGO_CD_PROGRESSIVE") == "1"
    private val recordDir = System.getenv("POCK8S_IT_ARGO_CD_RECORD").orEmpty().ifBlank { null }?.let(::File)
    private val rig = PackRig("argo-cd", Clock.System)
    private val oracle = LivePackOracle(cluster, rig)

    /** The objects made, by kind and name, and the health each must reach. */
    private val expected: List<Pair<Pair<GroupKind, String>, HealthState?>> get() = listOf(
        (APPLICATION to "healthy") to HealthState.HEALTHY,
        (APPLICATION to "manual") to HealthState.WARNING,
        (APPLICATION to "degraded") to HealthState.FAILED,
        (APPLICATION to "progressing") to HealthState.PROGRESSING,
        (APPLICATION to "suspended") to HealthState.SUSPENDED,
        (APPLICATION to "multi-source") to HealthState.SUSPENDED,
        // Paused, and then failed: Failed wins over the pause.
        (APPLICATION to "suspended-refused") to HealthState.FAILED,
        (APPLICATION to "suspended-broken") to HealthState.FAILED,
        (APPLICATION to "missing-path") to HealthState.FAILED,
        (APPLICATION to "not-permitted") to HealthState.FAILED,
        (APPLICATION to "sync-retrying") to HealthState.PROGRESSING,
        (APPLICATION to "sync-failed") to HealthState.FAILED,
        (APPLICATION to "set-a") to HealthState.HEALTHY,
        (APPLICATION to "set-b") to HealthState.HEALTHY,
        (APPLICATION_SET to "set") to HealthState.HEALTHY,
        (APPLICATION_SET to "set-broken") to HealthState.FAILED,
        (PROJECT to PROJECT_NAME) to null,
        (PROJECT to OPEN_PROJECT) to null,
    ) + if (progressive) listOf((APPLICATION_SET to "waves") to HealthState.PROGRESSING) else emptyList()

    /** The fixture each object is recorded as, before any action ran. */
    private val fixtures: List<Triple<String, GroupKind, String>> get() = listOf(
        Triple("application-healthy", APPLICATION, "healthy"),
        Triple("application-out-of-sync", APPLICATION, "manual"),
        Triple("application-degraded", APPLICATION, "degraded"),
        Triple("application-progressing", APPLICATION, "progressing"),
        Triple("application-suspended", APPLICATION, "suspended"),
        Triple("application-multi-source-out-of-sync", APPLICATION, "multi-source"),
        Triple("application-suspended-sync-failed", APPLICATION, "suspended-refused"),
        Triple("application-suspended-comparison-error", APPLICATION, "suspended-broken"),
        Triple("application-missing-path", APPLICATION, "missing-path"),
        Triple("application-destination-not-permitted", APPLICATION, "not-permitted"),
        Triple("application-sync-retrying", APPLICATION, "sync-retrying"),
        Triple("application-sync-failed", APPLICATION, "sync-failed"),
        Triple("application-generated", APPLICATION, "set-a"),
        Triple("applicationset-healthy", APPLICATION_SET, "set"),
        Triple("applicationset-error", APPLICATION_SET, "set-broken"),
        Triple("appproject-restricted", PROJECT, PROJECT_NAME),
        Triple("appproject-open", PROJECT, OPEN_PROJECT),
    ) + if (progressive) listOf(Triple("applicationset-rolling-sync-progressing", APPLICATION_SET, "waves")) else emptyList()

    @Test
    fun theArgoCdPackReadsAsKubectlDoesAndItsActionsWorkOnRealArgoCd() = runBlocking<Unit> {
        cluster.assumeCluster()
        assumeTrue("POCK8S_IT_ARGO_CD_GIT is not set", git.isNotBlank())
        sweep()
        try {
            withTimeout(20.minutes) {
                cluster.kubectl("apply", "-f", "-", input = objects())
                awaitStates()
                cluster.withSession { authority, session, id ->
                    val types = served(session)
                    println("[LiveArgoCdPackTest] Argo CD on ${cluster.context}:\n${versions(types)}")
                    for ((key, health) in expected) {
                        val (kind, name) = key
                        oracle.compare(session, types.getValue(kind), ARGOCD, name, health, MISSING)
                    }
                    for ((fixture, kind, name) in fixtures) record(fixture, kind, name)
                    actions(authority, session, id, types)
                }
            }
        } finally {
            sweep()
        }
    }

    private fun versions(types: Map<GroupKind, ResourceType>): String {
        val image = cluster.kubectl(
            "get",
            "statefulset",
            "argocd-application-controller",
            "-n",
            ARGOCD,
            "-o",
            "jsonpath={.spec.template.spec.containers[0].image}",
        )
        return image + "\n" + types.values.joinToString("\n") { "${it.plural}.${it.gvk.group} served ${it.gvk.version}" }
    }

    /** Each kind of the pack as discovery serves it, and the pack applied to it. */
    private suspend fun served(session: ClusterSession): Map<GroupKind, ResourceType> {
        val catalog = session.discovery.catalog().filterIsInstance<DiscoveryState.Ready>().first().catalog
        return rig.descriptors.associate { descriptor ->
            val type = catalog.find(descriptor.match) ?: fail("${descriptor.match} is not served")
            assertIs<KindComfort.Applied>(rig.runtime.catalog.value.comfortFor(descriptor.match, type.gvk.version), descriptor.name)
            descriptor.match to type
        }
    }

    /** Waits until each Application and ApplicationSet says the state it must reach. */
    private suspend fun awaitStates() {
        val states = mapOf(
            "healthy" to "Synced Healthy",
            "manual" to "OutOfSync Missing",
            "degraded" to "Synced Degraded",
            "progressing" to "Synced Progressing",
            "suspended" to "Synced Suspended",
            "suspended-refused" to "Synced Suspended",
            "suspended-broken" to "Synced Suspended",
            "multi-source" to "OutOfSync Suspended",
            "set-a" to "Synced Healthy",
            "set-b" to "Synced Healthy",
        )
        for ((name, state) in states) {
            LiveFluxCluster.eventually("$name: $state", attempts = 600) {
                Unit.takeIf { app(name, "{.status.sync.status} {.status.health.status}") == state }
            }
        }
        // Both paused Applications fail now: the next sync of one is refused, the other's path is renamed.
        for ((name, path) in mapOf("suspended-refused" to "suspended-refused", "suspended-broken" to "absent")) {
            cluster.kubectl(
                "patch", "applications.argoproj.io", name, "-n", ARGOCD, "--type", "merge",
                "-p", """{"spec":{"source":{"path":"$path"}}}""",
            )
        }
        LiveFluxCluster.eventually("suspended-refused: its sync refused", attempts = 600) {
            Unit.takeIf { app("suspended-refused", "{.status.operationState.phase} {.status.sync.status}") == "Failed OutOfSync" }
        }
        val conditions = mapOf(
            "missing-path" to "ComparisonError",
            "suspended-broken" to "ComparisonError",
            "not-permitted" to "InvalidSpecError",
        )
        for ((name, condition) in conditions) {
            LiveFluxCluster.eventually("$name: $condition", attempts = 600) {
                Unit.takeIf { app(name, "{.status.conditions[*].type}") == condition }
            }
        }
        for (name in listOf("suspended-refused", "suspended-broken")) {
            println("[LiveArgoCdPackTest] $name: Argo CD's health ${app(name, "{.status.health.status}")}")
        }
        LiveFluxCluster.eventually("sync-failed: its retries spent", attempts = 600) {
            Unit.takeIf { app(name = "sync-failed", template = "{.status.operationState.phase}") == "Failed" }
        }
        LiveFluxCluster.eventually("sync-retrying: waits to retry", attempts = 600) {
            Unit.takeIf { app("sync-retrying", "{.status.operationState.phase} {.status.operationState.retryCount}") == "Running 1" }
        }
        for ((name, health) in mapOf("set" to "Healthy", "set-broken" to "Degraded")) {
            LiveFluxCluster.eventually("$name: $health", attempts = 600) {
                Unit.takeIf {
                    oracle.jsonpath(APPLICATION_SET, ARGOCD, name, "{.status.health.status}", missingIsEmpty = true) == health
                }
            }
        }
        if (progressive) {
            LiveFluxCluster.eventually("waves: its rollout progressing", attempts = 600) {
                Unit.takeIf {
                    oracle.jsonpath(
                        APPLICATION_SET,
                        ARGOCD,
                        "waves",
                        "{.status.conditions[?(@.type==\"RolloutProgressing\")].status}",
                        missingIsEmpty = true,
                    ) == "True"
                }
            }
        }
    }

    /**
     * Every action of the pack, dry run first with no annotation or operation set by it, then sent, then its effect: Refresh
     * and Hard refresh on the healthy Application, Sync on the one out of sync, after a Sync refused as the Application
     * changed between its preview and its send.
     */
    private suspend fun actions(
        authority: TestWriteAuthority,
        session: ClusterSession,
        id: ClusterId,
        types: Map<GroupKind, ResourceType>,
    ) {
        val fakes = FakeClusterSessions()
        val sessions = object : ClusterSessions by fakes {
            override suspend fun open(id: ClusterId): Outcome<ClusterSession> = Outcome.Success(session)
        }
        val log = FakeActionLogStore()
        val prepare = PrepareDescriptorAction(sessions, rig.runtime, Clock.System, BuiltInPacks(), cluster.sha256)
        val preview = PreviewDescriptorAction(
            authority.previewWrite(authority.clusters, sessions, log, Clock.System, SequentialIds()),
            PlanWrite(authority.clusters, authority.guard, FakeClusterSettingsStore()),
            authority.guard,
        )
        val run =
            RunDescriptorAction(authority.writeGate(authority.clusters, sessions, log, Clock.System, SequentialIds()), authority.guard)
        val ran = mutableSetOf<String>()

        /** Prepares [actionId] on the Application [name] and has the server dry-run it, which changes nothing. */
        suspend fun previewed(name: String, actionId: String): DescriptorActionPreview.Ready {
            val what = "$actionId on $name"
            val prepared = when (val preparation = prepare(id, ObjectRef(APPLICATION, ARGOCD, name), actionId)) {
                is DescriptorActionPreparation.Ready -> preparation.action
                else -> fail("$what is not offered: $preparation")
            }
            val before = app(name, EFFECTS)
            val ready = assertIs<DescriptorActionPreview.Ready>(preview(id, prepared), "$what: the server's dry run")
            assertEquals(before, app(name, EFFECTS), "$what: the dry run changed the Application")
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier, "$what: a patch of a custom kind is T3")
            assertIs<Friction.TypedConfirmation>(ready.friction, what)
            return ready
        }

        /**
         * Runs [actionId] on the Application [name]; returns when it was sent. A Sync is bound to the version it was
         * prepared at, and the controller writes the Application's status at any time: one refused as changed since is
         * prepared again, at most three times.
         */
        suspend fun act(name: String, actionId: String): Instant {
            val what = "$actionId on $name"
            repeat(3) { attempt ->
                val ready = previewed(name, actionId)
                // reconciledAt has whole seconds.
                val sent = Instant.fromEpochSeconds(Clock.System.now().epochSeconds)
                val result = assertIs<WriteProgress.Finished>(run(id, ready, Confirmation.Typed(name)).last(), what).result
                if (result == WriteResult.Accepted()) {
                    ran += actionId
                    return sent
                }
                println("[LiveArgoCdPackTest] $what, attempt ${attempt + 1}: $result")
                assertIs<WriteResult.Failed>(result, what)
            }
            fail("$what was refused three times")
        }

        /** The controller compared again after [sent] and took the annotation away. */
        suspend fun refreshed(name: String, sent: Instant) {
            LiveFluxCluster.eventually("$name compared again", attempts = 240) {
                val reconciled = app(name, "{.status.reconciledAt}").ifEmpty { null }?.let(Instant::parse)
                val annotation = app(name, "{.metadata.annotations.argocd\\.argoproj\\.io/refresh}")
                Unit.takeIf { reconciled != null && reconciled >= sent && annotation.isEmpty() }
            }
        }

        refreshed("healthy", act("healthy", "refresh"))
        refreshed("healthy", act("healthy", "hard-refresh"))
        oracle.compare(session, types.getValue(APPLICATION), ARGOCD, "healthy", HealthState.HEALTHY, MISSING)

        // Sync on an Application that changed after its preview (as when the controller starts an operation of its own
        // then): the patch carries the version read, so the server refuses it and nothing is merged.
        val stale = previewed("manual", "sync")
        cluster.kubectl("annotate", "applications.argoproj.io", "manual", "-n", ARGOCD, "pock8s-it/changed=after-the-preview")
        val refused = assertIs<WriteProgress.Finished>(run(id, stale, Confirmation.Typed("manual")).last()).result
        println("[LiveArgoCdPackTest] Sync on a changed Application: $refused")
        assertIs<WriteResult.Failed>(refused, "a Sync of an Application changed since its preview")
        assertEquals("", app("manual", "{.operation}"), "the refused Sync set no operation")

        // Sync: the controller runs the operation the pack set, to the target revision, and clears the field after.
        act("manual", "sync")
        LiveFluxCluster.eventually("manual synced", attempts = 600) {
            Unit.takeIf {
                app(
                    "manual",
                    "{.status.operationState.operation.initiatedBy.username} {.status.operationState.phase} " +
                        "{.status.sync.status} {.status.health.status}",
                ) == "pock8s Succeeded Synced Healthy" && app("manual", "{.operation}").isEmpty()
            }
        }
        record("application-synced-by-sync", APPLICATION, "manual")
        // The session keeps a lookup's answers for 30 seconds: the ConfigMap not found before the sync is found after.
        delay(LOOKUP_CACHE)
        oracle.compare(session, types.getValue(APPLICATION), ARGOCD, "manual", HealthState.HEALTHY, MISSING - MANUAL_CONFIG_MAP)

        assertEquals(setOf("refresh", "hard-refresh", "sync"), ran)
        assertTrue(
            log.entries.isNotEmpty() && log.entries.all { it.origin?.startsWith("argo-cd pack: argo-cd-application/") == true },
            "the log names the pack",
        )
    }

    private fun app(name: String, template: String) = oracle.jsonpath(APPLICATION, ARGOCD, name, template, missingIsEmpty = true)

    /**
     * With `POCK8S_IT_ARGO_CD_RECORD` set, writes the object as the fixture [fixture]: `kubectl get -o json`, its metadata cut
     * to what the pack reads and what names the object (no labels, annotations or managed fields).
     */
    private fun record(fixture: String, kind: GroupKind, name: String) {
        val dir = recordDir ?: return
        val text = cluster.kubectl("get", PLURALS.getValue(kind), name, "-n", ARGOCD, "-o", "json")
        val obj = Json.parseToJsonElement(text).jsonObject
        val metadata = JsonObject(obj.getValue("metadata").jsonObject.filterKeys { it in RECORDED_METADATA })
        val recorded = JsonObject(obj.mapValues { (key, value) -> if (key == "metadata") metadata else value })
        dir.mkdirs()
        File(dir, "$fixture.json").writeText(PRETTY.encodeToString(JsonObject.serializer(), recorded) + "\n")
    }

    /** Deletes what this test made, also what a killed run left, and waits until it is gone. */
    private fun sweep() {
        for (kind in listOf("applicationsets.argoproj.io", "applications.argoproj.io", "appprojects.argoproj.io")) {
            cluster.kubectl("delete", kind, "-n", ARGOCD, "-l", LABEL, "--ignore-not-found", "--wait=true", "--timeout=300s")
        }
        cluster.kubectl("delete", "namespace", "-l", LABEL, "--ignore-not-found", "--wait=true", "--timeout=300s")
    }

    private fun application(
        name: String,
        path: String,
        syncPolicy: String? = "{automated: {prune: true, selfHeal: true}}",
        namespace: String = "$PREFIX-$name",
        destination: String = "server: https://kubernetes.default.svc",
    ): String {
        val policy = syncPolicy?.let { "\n  syncPolicy: $it" }.orEmpty()
        val head = """
            ---
            apiVersion: argoproj.io/v1alpha1
            kind: Application
            metadata: {name: $name, namespace: $ARGOCD, labels: {pock8s-it: packs}}
            spec:
              project: $PROJECT_NAME
              source: {repoURL: '$git', targetRevision: main, path: $path}
              destination: {$destination, namespace: $namespace}
        """.trimIndent()
        return head + policy + "\n"
    }

    private fun objects(): String = NAMESPACES.joinToString("") { namespace ->
        "---\napiVersion: v1\nkind: Namespace\nmetadata: {name: $PREFIX-$namespace, labels: {pock8s-it: packs}}\n"
    } + """
        ---
        apiVersion: argoproj.io/v1alpha1
        kind: AppProject
        metadata: {name: $PROJECT_NAME, namespace: $ARGOCD, labels: {pock8s-it: packs}}
        spec:
          description: The live pack test's project
          sourceRepos: ['$git']
          destinations:
            - {server: https://kubernetes.default.svc, namespace: '$PREFIX-*'}
        ---
        apiVersion: argoproj.io/v1alpha1
        kind: AppProject
        metadata: {name: $OPEN_PROJECT, namespace: $ARGOCD, labels: {pock8s-it: packs}}
        spec:
          description: Any repository, any destination, cluster-scoped kinds allowed
          sourceRepos: ['*']
          destinations: [{server: '*', namespace: '*'}]
          clusterResourceWhitelist: [{group: '*', kind: '*'}]
          orphanedResources: {warn: true}
        ---
        apiVersion: v1
        kind: ConfigMap
        metadata:
          name: pock8s-it-extra
          namespace: $PREFIX-multi-source
          labels: {pock8s-it: packs}
          annotations:
            argocd.argoproj.io/tracking-id: 'multi-source:/ConfigMap:$PREFIX-multi-source/pock8s-it-extra'
        data: {left: behind}
    """.trimIndent() + "\n" +
        application("healthy", "healthy", "{automated: {prune: true, selfHeal: true}, syncOptions: [ApplyOutOfSyncOnly=true]}") +
        application("manual", "healthy", syncPolicy = null, destination = "name: in-cluster") +
        application("degraded", "degraded") +
        application("progressing", "progressing") +
        application("suspended", "suspended") +
        application("suspended-refused", "suspended", "{automated: {}, retry: {limit: 1}}") +
        application("suspended-broken", "suspended") +
        application("missing-path", "absent") +
        application("not-permitted", "healthy", namespace = ELSEWHERE) +
        application("sync-failed", "invalid", "{automated: {prune: true, selfHeal: true}, retry: {limit: 1}}") +
        application(
            "sync-retrying",
            "invalid",
            "{automated: {prune: true, selfHeal: true}, retry: {limit: 5, backoff: {duration: 1h, factor: 1, maxDuration: 1h}}}",
        ) +
        """
        ---
        apiVersion: argoproj.io/v1alpha1
        kind: Application
        metadata: {name: multi-source, namespace: $ARGOCD, labels: {pock8s-it: packs}}
        spec:
          project: $PROJECT_NAME
          sources:
            - {repoURL: '$git', targetRevision: main, path: healthy}
            - {repoURL: '$git', targetRevision: main, path: suspended}
          destination: {server: https://kubernetes.default.svc, namespace: $PREFIX-multi-source}
          syncPolicy: {automated: {}}
        ---
        apiVersion: argoproj.io/v1alpha1
        kind: ApplicationSet
        metadata: {name: set, namespace: $ARGOCD, labels: {pock8s-it: packs}}
        spec:
          generators:
            - list: {elements: [{env: a}, {env: b}]}
          template:
            metadata: {name: 'set-{{env}}', labels: {pock8s-it: packs}}
            spec:
              project: $PROJECT_NAME
              source: {repoURL: '$git', targetRevision: main, path: healthy}
              destination: {server: https://kubernetes.default.svc, namespace: '$PREFIX-set-{{env}}'}
              syncPolicy: {automated: {}}
        ---
        apiVersion: argoproj.io/v1alpha1
        kind: ApplicationSet
        metadata: {name: set-broken, namespace: $ARGOCD, labels: {pock8s-it: packs}}
        spec:
          generators:
            - git: {repoURL: '${git.replace("argo.git", "nope.git")}', revision: main, directories: [{path: '*'}]}
          syncPolicy: {applicationsSync: create-only}
          template:
            metadata: {name: 'set-broken-{{path.basename}}', labels: {pock8s-it: packs}}
            spec:
              project: $PROJECT_NAME
              source: {repoURL: '$git', targetRevision: main, path: '{{path}}'}
              destination: {server: https://kubernetes.default.svc, namespace: $PREFIX-set-broken}
        """.trimIndent() + "\n" + if (progressive) WAVES.replace("\$GIT", git) else ""

    private companion object {
        const val ARGOCD = "argocd"
        const val LABEL = "pock8s-it=packs"
        const val PREFIX = "pock8s-it-packs-argo"
        const val PROJECT_NAME = "pock8s-it-packs"
        const val OPEN_PROJECT = "pock8s-it-packs-open"

        /** A namespace the project does not permit: never made, and never written to. */
        const val ELSEWHERE = "pock8s-it-elsewhere"
        val NAMESPACES = listOf(
            "healthy", "manual", "degraded", "progressing", "suspended", "suspended-refused", "suspended-broken", "multi-source",
            "missing-path", "sync-failed", "sync-retrying", "set-a", "set-b", "wave-1", "wave-2",
        )
        val LOOKUP_CACHE = 31.seconds

        /** A RollingSync in two steps: the Application of the first never becomes healthy, so the second waits. */
        val WAVES = """
            ---
            apiVersion: argoproj.io/v1alpha1
            kind: ApplicationSet
            metadata: {name: waves, namespace: argocd, labels: {pock8s-it: packs}}
            spec:
              generators:
                - list: {elements: [{path: progressing, wave: '1'}, {path: healthy, wave: '2'}]}
              strategy:
                type: RollingSync
                rollingSync:
                  steps:
                    - matchExpressions: [{key: wave, operator: In, values: ['1']}]
                    - matchExpressions: [{key: wave, operator: In, values: ['2']}]
              template:
                metadata: {name: 'waves-{{wave}}', labels: {pock8s-it: packs, wave: '{{wave}}'}}
                spec:
                  project: pock8s-it-packs
                  source: {repoURL: '${'$'}GIT', targetRevision: main, path: '{{path}}'}
                  destination: {server: https://kubernetes.default.svc, namespace: 'pock8s-it-packs-argo-wave-{{wave}}'}
        """.trimIndent() + "\n"

        /** What the actions may change on an Application: the dry run must leave both as they were. */
        const val EFFECTS = "{.metadata.annotations.argocd\\.argoproj\\.io/refresh}|{.operation}"
        val APPLICATION = GroupKind("argoproj.io", "Application")
        val APPLICATION_SET = GroupKind("argoproj.io", "ApplicationSet")
        val PROJECT = GroupKind("argoproj.io", "AppProject")
        val PLURALS = mapOf(
            APPLICATION to "applications.argoproj.io",
            APPLICATION_SET to "applicationsets.argoproj.io",
            PROJECT to "appprojects.argoproj.io",
        )
        val RECORDED_METADATA =
            setOf("creationTimestamp", "finalizers", "generation", "name", "namespace", "ownerReferences", "resourceVersion", "uid")
        val PRETTY = Json {
            prettyPrint = true
            prettyPrintIndent = "  "
        }
        val MANUAL_CONFIG_MAP = ObjectRef(GroupKind("", "ConfigMap"), "$PREFIX-manual", "pock8s-it-argo")

        /**
         * The relations' targets that do not exist on purpose: the ConfigMap of the Application not synced yet, the Services
         * the API server refuses, and the namespace the project does not permit.
         */
        val MISSING: Set<ObjectRef> = setOf(
            MANUAL_CONFIG_MAP,
            ObjectRef(GroupKind("", "Service"), "$PREFIX-sync-failed", "pock8s-it-invalid"),
            ObjectRef(GroupKind("", "Service"), "$PREFIX-sync-retrying", "pock8s-it-invalid"),
            ObjectRef(GroupKind("", "Namespace"), null, ELSEWHERE),
        )
    }
}
