package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.app.descriptor.PackRig.Companion.kindWord
import io.github.johnnycube.pock8s.descriptors.BuiltInPacks
import io.github.johnnycube.pock8s.descriptors.Condition
import io.github.johnnycube.pock8s.descriptors.RelationSource
import io.github.johnnycube.pock8s.descriptors.ResourceDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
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
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The Flux pack on a live Flux install (M6-3, step A5), with kubectl as the oracle of every path: the test makes Flux
 * objects in fixed states (ready, progressing, failed, suspended), reads each through the real gateway (its list row with the kept
 * subtrees, and its detail) into the real engine, and compares every column, the health, every section field and every
 * relation with what `kubectl get -o jsonpath` says of the same path at the same resourceVersion; each relation's
 * targets must exist, by the gateway's lookup and by kubectl. Then each of the pack's actions runs on a test object:
 * prepared, dry-run by the server (and the object checked untouched), sent through the gate, and its effect checked with
 * kubectl, down to the controller's answer (`status.lastHandledReconcileAt` for Reconcile).
 *
 * Needs [LiveFluxCluster]'s cluster with Flux's controllers running (`tools/pack-rig.sh up`). With
 * `POCK8S_IT_FLUX_REGISTRY` (the registry as the cluster reaches it, which the rig fills) it also makes ready and
 * progressing Kustomizations and HelmReleases from the OCI artifacts there, and with `POCK8S_IT_FLUX_GIT` (the URL of the
 * rig's git repository) a ready GitRepository; without them, only failed and suspended objects, so each health rule is
 * checked live only with both. A GitRepository has no progressing rule. Everything lives in namespaces labelled
 * `pock8s-it=packs`, swept first and last, so a killed run leaves nothing behind for long.
 */
class LivePacksTest {
    private val cluster = LiveFluxCluster()
    private val rig = PackRig("flux")
    private val registry = System.getenv("POCK8S_IT_FLUX_REGISTRY").orEmpty()
    private val git = System.getenv("POCK8S_IT_FLUX_GIT").orEmpty()

    /** The objects made and the health each must reach. */
    private val expected: Map<Pair<GroupKind, String>, HealthState> = buildMap {
        put(GIT to "failed", HealthState.FAILED)
        put(GIT to "paused", HealthState.SUSPENDED)
        put(KUSTOMIZATION to "failed", HealthState.FAILED)
        put(KUSTOMIZATION to "paused", HealthState.SUSPENDED)
        put(HELM_RELEASE to "failed", HealthState.FAILED)
        put(HELM_RELEASE to "paused", HealthState.SUSPENDED)
        if (registry.isNotBlank()) {
            put(KUSTOMIZATION to "ready", HealthState.HEALTHY)
            put(HELM_RELEASE to "ready", HealthState.HEALTHY)
            put(HELM_RELEASE to "chartref", HealthState.HEALTHY)
            // Each waits 10 minutes for a Deployment that never becomes ready: progressing while the test reads them.
            put(KUSTOMIZATION to "slow", HealthState.PROGRESSING)
            put(HELM_RELEASE to "slow", HealthState.PROGRESSING)
        }
        if (git.isNotBlank()) put(GIT to "ready", HealthState.HEALTHY)
    }

    @Test
    fun theFluxPackReadsAsKubectlDoesAndItsActionsWorkOnRealFlux() = runBlocking<Unit> {
        cluster.assumeCluster()
        sweep()
        try {
            withTimeout(12.minutes) {
                cluster.kubectl("create", "namespace", NAMESPACE)
                cluster.kubectl("label", "namespace", NAMESPACE, LABEL)
                cluster.kubectl("apply", "-f", "-", input = objects())
                awaitStates()
                cluster.withSession { authority, session, id ->
                    val types = served(session)
                    println("[LivePacksTest] Flux on ${cluster.context}:\n${versions(types)}")
                    for ((key, health) in expected) {
                        compare(session, types.getValue(key.first), key.second, health)
                    }
                    actions(authority, session, id, types)
                }
            }
        } finally {
            sweep()
        }
    }

    /** The Flux controllers' images and the versions their CRDs serve, for the report of the run. */
    private fun versions(types: Map<GroupKind, ResourceType>): String {
        val images = cluster.kubectl(
            "get",
            "deployments",
            "-n",
            "flux-system",
            "-o",
            "jsonpath={range .items[*]}{.spec.template.spec.containers[0].image}{\"\\n\"}{end}",
        )
        val crds = types.values.joinToString("\n") { type ->
            val crd = "${type.plural}.${type.gvk.group}"
            "$crd served ${cluster.kubectl("get", "crd", crd, "-o", "jsonpath={.spec.versions[?(@.served==true)].name}")}"
        }
        return "$images\n$crds"
    }

    /** Each kind of the pack as discovery serves it, and the pack applied to it: not mismatched, not broken. */
    private suspend fun served(session: ClusterSession): Map<GroupKind, ResourceType> {
        val catalog = session.discovery.catalog().filterIsInstance<DiscoveryState.Ready>().first().catalog
        return rig.descriptors.associate { descriptor ->
            val type = catalog.find(descriptor.match) ?: fail("${descriptor.match} is not served")
            assertIs<KindComfort.Applied>(rig.runtime.catalog.value.comfortFor(descriptor.match, type.gvk.version), descriptor.name)
            descriptor.match to type
        }
    }

    /**
     * Waits until each object's conditions say the health it must reach. Progressing is Reconciling=True with
     * Ready=Unknown: a controller also sets Reconciling=True beside Ready=False (helm-controller while the release's
     * chart is not built yet), which the pack reads as failed, so Reconciling alone is no progressing state.
     */
    private suspend fun awaitStates() {
        for ((key, health) in expected) {
            val (kind, name) = key
            val wanted = awaitedConditions(health) ?: continue
            val template = wanted.joinToString(NEWLINE) { it.first }
            val values = wanted.map { it.second }
            LiveFluxCluster.eventually("$name ${kind.kind} ${wanted.joinToString { "${it.first}=${it.second}" }}", attempts = 360) {
                Unit.takeIf { jsonpath(kind, name, template).split('\n') == values }
            }
        }
    }

    /**
     * One object read by the gateway and the engine, and by kubectl at the same resourceVersion: a read while the object
     * changed between the two is read again.
     */
    private suspend fun compare(session: ClusterSession, type: ResourceType, name: String, health: HealthState) {
        val kind = type.gvk.groupKind
        val descriptor = rig.descriptor(kind)
        var problems: List<String> = emptyList()
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) delay(2.seconds)
            problems = differences(session, type, descriptor, name, health)
            if (problems.isEmpty()) return
        }
        fail("${kind.kind} $name differs from kubectl:\n${problems.joinToString("\n")}")
    }

    private suspend fun differences(
        session: ClusterSession,
        type: ResourceType,
        descriptor: ResourceDescriptor,
        name: String,
        health: HealthState,
    ): List<String> {
        val kind = type.gvk.groupKind
        val version = type.gvk.version
        val ref = ObjectRef(kind, NAMESPACE, name)
        val detail = session.resources.observe(ref).filterIsInstance<ObjectState.Ready>().first().detail
        val reading = rig.runtime.readObject(kind, version, detail.content)
        val row = session.resources.watchTable(type, NamespaceScope.Named(NAMESPACE), keep = rig.runtime.keep(kind, version))
            .mapNotNull { state -> (state as? ListState.Ready)?.table?.rows?.firstOrNull { it.ref.name == name } }
            .first()
        val rowReading = rig.runtime.read(kind, version, row.kept ?: fail("$name: the row kept nothing"))

        // kubectl reads every path of the descriptor in one call, each on a line of its own, after the resourceVersion.
        val paths = (
            descriptor.columns.map { it.path.expression } +
                descriptor.health.flatMap { rule -> conditionPaths(rule.condition) } +
                descriptor.sections.flatMap { section -> section.entries.map { it.path.expression } }
            ).distinct()
        val lines = jsonpath(kind, name, (listOf(".metadata.resourceVersion") + paths).joinToString(NEWLINE) { "{$it}" }).split('\n')
        if (lines.first() != detail.resourceVersion || row.resourceVersion != detail.resourceVersion) {
            return listOf("changed while read: ${lines.first()}, ${detail.resourceVersion}, ${row.resourceVersion}")
        }
        val oracle = paths.zip(lines.drop(1) + List(paths.size) { "" }).toMap()

        val problems = mutableListOf<String>()
        fun check(what: String, engine: Any?, kubectl: Any?) {
            if (engine != kubectl) problems += "$what: engine '$engine', kubectl '$kubectl'"
        }
        check("the row's reading", rowReading.cells to rowReading.health, reading.cells to reading.health)
        descriptor.columns.forEachIndexed { index, column ->
            check("column ${column.name}", reading.cells[index], oracle.getValue(column.path.expression))
        }
        check("health", reading.health, PackRig.expectedHealth(descriptor) { oracle.getValue(it).ifEmpty { null } })
        check("the state made", reading.health, health)
        descriptor.sections.forEachIndexed { s, section ->
            section.entries.forEachIndexed { e, field ->
                check("${section.name} / ${field.label}", reading.sections[s].entries[e].value, oracle.getValue(field.path.expression))
            }
        }
        problems += relations(session, descriptor, kind, name, reading)
        return problems
    }

    private fun conditionPaths(condition: Condition): List<String> = when (condition) {
        is Condition.AllOf -> condition.conditions.flatMap(::conditionPaths)
        is Condition.AnyOf -> condition.conditions.flatMap(::conditionPaths)
        is Condition.Equals -> listOf(condition.path.expression)
        is Condition.NotEquals -> listOf(condition.path.expression)
        is Condition.Exists -> listOf(condition.path.expression)
        is Condition.In -> listOf(condition.path.expression)
    }

    /**
     * Each relation's references as kubectl reads the same path, and each target found by the gateway's lookup and by
     * kubectl.
     */
    private suspend fun relations(
        session: ClusterSession,
        descriptor: ResourceDescriptor,
        kind: GroupKind,
        name: String,
        reading: ComfortReading,
    ): List<String> {
        val problems = mutableListOf<String>()
        descriptor.relations.forEachIndexed { index, relation ->
            val read = reading.relations[index]
            val path = relation.source.path.expression
            val expected: List<String> = when (relation.source) {
                is RelationSource.FluxInventory -> {
                    val ids = jsonpath(kind, name, "{$path[*].id}").split(' ').filter { it.isNotEmpty() }
                    // `<namespace>_<name>_<group>_<kind>`, as cli-utils writes it.
                    ids.map { id ->
                        val parts = id.split('_')
                        val group = parts[parts.size - 2]
                        "${if (group.isEmpty()) parts.last() else "${parts.last()}.$group"} ${parts.first()}/${parts[1]}"
                    }
                }
                else -> {
                    val words = jsonpath(kind, name, "{$path.kind}$NEWLINE{$path.namespace}$NEWLINE{$path.name}").split('\n')
                    val refKind = words.getOrElse(0) { "" }
                    if (refKind.isEmpty()) {
                        emptyList()
                    } else {
                        val group = relation.kinds.single { it.kind == refKind }.group
                        listOf("$refKind.$group ${words.getOrElse(1) { "" }.ifEmpty { NAMESPACE }}/${words.getOrElse(2) { "" }}")
                    }
                }
            }
            val targets = read.refs.filterIsInstance<RelationRef.Target>()
            val engine = targets.map { "${kindWord(it.kind)} ${it.namespace}/${it.name}" }
            if (engine != expected || read.total != expected.size) {
                problems += "relation ${relation.name}: engine $engine of ${read.total}, kubectl $expected"
            }
            val answers = session.resources.lookup(targets.map { ObjectRef(it.kind, it.namespace, it.name) })
            for (target in targets) {
                val ref = ObjectRef(target.kind, target.namespace, target.name)
                if (answers[ref] != LookupAnswer.Found) problems += "relation ${relation.name}: ${target.name} is ${answers[ref]}"
                val scope = target.namespace?.let { listOf("-n", it) }.orEmpty()
                val found = cluster.kubectl(
                    *(
                        listOf(
                            "get",
                            kindWord(target.kind),
                            target.name,
                        ) + scope + listOf("--ignore-not-found", "-o", "name")
                        ).toTypedArray(),
                )
                if (found.isEmpty()) problems += "relation ${relation.name}: kubectl finds no ${target.name}"
            }
        }
        return problems
    }

    /**
     * Each action of the pack on one object per kind, in an order that offers each: Reconcile, Suspend, Resume. The
     * server's dry run first, with the object checked untouched after it, then the send, then its effect.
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
            PlanWrite(authority.clusters, authority.guard),
            authority.guard,
        )
        val run =
            RunDescriptorAction(authority.writeGate(authority.clusters, sessions, log, Clock.System, SequentialIds()), authority.guard)
        val ran = mutableSetOf<String>()
        for (descriptor in rig.descriptors) {
            val kind = descriptor.match
            val name = if (expected.containsKey(kind to "ready")) "ready" else "failed"
            val ref = ObjectRef(kind, NAMESPACE, name)
            val uid = jsonpath(kind, name, "{.metadata.uid}")
            for (action in descriptor.actions) {
                val what = "${descriptor.name}/${action.id} on $name"
                // Read as the cluster holds it now: Resume is offered once the suspend arrived.
                val prepared = LiveFluxCluster.eventually("$what offered") {
                    (prepare(id, ref, action.id) as? DescriptorActionPreparation.Ready)?.action
                }
                val body = checkNotNull(prepared.call.body)
                val before = jsonpath(kind, name, EFFECTS)
                val ready = assertIs<DescriptorActionPreview.Ready>(preview(id, prepared), "$what: the server's dry run")
                // The reviewed row of the action (step A5b): T2, the sheet without a hold off production.
                assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, ready.tier, "$what: Flux's reviewed row")
                assertEquals(Friction.ConfirmSheet(holdToConfirm = false), ready.friction, what)
                assertEquals(before, jsonpath(kind, name, EFFECTS), "$what: the dry run changed the object")
                when (action.id) {
                    "reconcile" -> {
                        val at = Regex(""""reconcile\.fluxcd\.io/requestedAt":"([^"]+)"""").find(body)?.groupValues?.get(1)
                            ?: fail("$what: no requestedAt in $body")
                        assertEquals("""{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"$at"},"uid":"$uid"}}""", body, what)
                        assertNotEquals(at, jsonpath(kind, name, HANDLED), "$what: handled before it was sent")
                        send(run, id, ready, what)
                        // The controller's answer: it handled exactly this request.
                        LiveFluxCluster.eventually("$what handled", attempts = 240) { Unit.takeIf { jsonpath(kind, name, HANDLED) == at } }
                    }
                    "suspend", "resume" -> {
                        val suspend = action.id == "suspend"
                        assertEquals("""{"spec":{"suspend":$suspend},"metadata":{"uid":"$uid"}}""", body, what)
                        send(run, id, ready, what)
                        assertEquals("$suspend", jsonpath(kind, name, "{.spec.suspend}"), what)
                        if (suspend) {
                            // Suspended, the object reads as such through the gateway and kubectl alike.
                            compare(session, types.getValue(kind), name, HealthState.SUSPENDED)
                        }
                    }
                    else -> fail("$what: no check for this action")
                }
                ran += "${descriptor.name}/${action.id}"
            }
        }
        assertEquals(rig.descriptors.flatMap { d -> d.actions.map { "${d.name}/${it.id}" } }.toSet(), ran)
        assertTrue(
            log.entries.isNotEmpty() && log.entries.all {
                it.origin?.startsWith("flux pack: flux-") == true
            },
            "the log names the pack",
        )
    }

    private suspend fun send(run: RunDescriptorAction, id: ClusterId, ready: DescriptorActionPreview.Ready, what: String) {
        assertEquals(WriteProgress.Finished(WriteResult.Accepted()), run(id, ready, Confirmation.Sheet(held = false)).last(), what)
    }

    private fun jsonpath(kind: GroupKind, name: String, template: String): String =
        cluster.kubectl("get", kindWord(kind), name, "-n", NAMESPACE, "-o", "jsonpath=$template")

    /**
     * Deletes what this test made, also what a killed run left, and waits until it is gone: up to 12 minutes, since Flux
     * may finish waiting for the progressing objects (10 minutes) before it removes them.
     */
    private fun sweep() {
        cluster.kubectl("delete", "namespace", "-l", LABEL, "--ignore-not-found", "--wait=true", "--timeout=720s")
    }

    private fun objects(): String = buildString {
        append(
            """
            apiVersion: source.toolkit.fluxcd.io/v1
            kind: GitRepository
            metadata: {name: failed, namespace: $NAMESPACE}
            spec: {interval: 10m, timeout: 5s, url: "http://pock8s-it-nowhere.invalid/demo.git", ref: {branch: main}}
            ---
            apiVersion: source.toolkit.fluxcd.io/v1
            kind: GitRepository
            metadata: {name: paused, namespace: $NAMESPACE}
            spec: {interval: 10m, suspend: true, url: "http://pock8s-it-nowhere.invalid/demo.git", ref: {branch: main}}
            ---
            apiVersion: kustomize.toolkit.fluxcd.io/v1
            kind: Kustomization
            metadata: {name: failed, namespace: $NAMESPACE}
            spec: {interval: 10m, path: ./, prune: false, sourceRef: {kind: GitRepository, name: failed}}
            ---
            apiVersion: kustomize.toolkit.fluxcd.io/v1
            kind: Kustomization
            metadata: {name: paused, namespace: $NAMESPACE}
            spec: {interval: 10m, path: ./, prune: false, suspend: true, sourceRef: {kind: GitRepository, name: failed}}
            ---
            apiVersion: source.toolkit.fluxcd.io/v1
            kind: HelmRepository
            metadata: {name: nowhere, namespace: $NAMESPACE}
            spec: {interval: 10m, type: oci, url: "oci://pock8s-it-nowhere.invalid/charts"}
            ---
            apiVersion: helm.toolkit.fluxcd.io/v2
            kind: HelmRelease
            metadata: {name: failed, namespace: $NAMESPACE}
            spec:
              interval: 10m
              chart: {spec: {chart: pock8s-it-demo, version: 0.1.0, sourceRef: {kind: HelmRepository, name: nowhere}}}
            ---
            apiVersion: helm.toolkit.fluxcd.io/v2
            kind: HelmRelease
            metadata: {name: paused, namespace: $NAMESPACE}
            spec:
              interval: 10m
              suspend: true
              chart: {spec: {chart: pock8s-it-demo, version: 0.1.0, sourceRef: {kind: HelmRepository, name: nowhere}}}

            """.trimIndent(),
        )
        if (registry.isNotBlank()) {
            append(
                """

                ---
                apiVersion: source.toolkit.fluxcd.io/v1
                kind: OCIRepository
                metadata: {name: manifests, namespace: $NAMESPACE}
                spec: {interval: 10m, url: "oci://$registry/pock8s-it/manifests", ref: {tag: v1}, insecure: true}
                ---
                apiVersion: source.toolkit.fluxcd.io/v1
                kind: OCIRepository
                metadata: {name: chart, namespace: $NAMESPACE}
                spec:
                  interval: 10m
                  url: "oci://$registry/pock8s-it/charts/pock8s-it-demo"
                  ref: {tag: 0.1.0}
                  insecure: true
                  layerSelector: {mediaType: "application/vnd.cncf.helm.chart.content.v1.tar+gzip", operation: copy}
                ---
                apiVersion: source.toolkit.fluxcd.io/v1
                kind: HelmRepository
                metadata: {name: charts, namespace: $NAMESPACE}
                spec: {interval: 10m, type: oci, url: "oci://$registry/pock8s-it/charts", insecure: true}
                ---
                apiVersion: kustomize.toolkit.fluxcd.io/v1
                kind: Kustomization
                metadata: {name: ready, namespace: $NAMESPACE}
                spec:
                  interval: 10m
                  path: ./
                  prune: true
                  targetNamespace: $NAMESPACE
                  sourceRef: {kind: OCIRepository, name: manifests}
                ---
                apiVersion: helm.toolkit.fluxcd.io/v2
                kind: HelmRelease
                metadata: {name: ready, namespace: $NAMESPACE}
                spec:
                  interval: 10m
                  chart: {spec: {chart: pock8s-it-demo, version: 0.1.0, sourceRef: {kind: HelmRepository, name: charts}}}
                ---
                apiVersion: helm.toolkit.fluxcd.io/v2
                kind: HelmRelease
                metadata: {name: chartref, namespace: $NAMESPACE}
                spec: {interval: 10m, chartRef: {kind: OCIRepository, name: chart}}
                ---
                apiVersion: source.toolkit.fluxcd.io/v1
                kind: OCIRepository
                metadata: {name: slow, namespace: $NAMESPACE}
                spec: {interval: 10m, url: "oci://$registry/pock8s-it/slow", ref: {tag: v1}, insecure: true}
                ---
                apiVersion: kustomize.toolkit.fluxcd.io/v1
                kind: Kustomization
                metadata: {name: slow, namespace: $NAMESPACE}
                spec:
                  interval: 10m
                  path: ./
                  prune: true
                  wait: true
                  timeout: 10m
                  targetNamespace: $NAMESPACE
                  sourceRef: {kind: OCIRepository, name: slow}
                ---
                apiVersion: helm.toolkit.fluxcd.io/v2
                kind: HelmRelease
                metadata: {name: slow, namespace: $NAMESPACE}
                spec:
                  interval: 10m
                  timeout: 10m
                  chart: {spec: {chart: pock8s-it-slow, version: 0.1.0, sourceRef: {kind: HelmRepository, name: charts}}}

                """.trimIndent(),
            )
        }
        if (git.isNotBlank()) {
            append(
                """

                ---
                apiVersion: source.toolkit.fluxcd.io/v1
                kind: GitRepository
                metadata: {name: ready, namespace: $NAMESPACE}
                spec: {interval: 10m, timeout: 60s, url: "$git", ref: {branch: main}}

                """.trimIndent(),
            )
        }
    }

    internal companion object {
        /** The conditions, in order, whose values say [health], or null for a state the test does not wait for. */
        fun awaitedConditions(health: HealthState): List<Pair<String, String>>? = when (health) {
            HealthState.HEALTHY -> listOf(READY to "True")
            HealthState.FAILED -> listOf(READY to "False")
            HealthState.PROGRESSING -> listOf(RECONCILING to "True", READY to "Unknown")
            else -> null
        }

        const val NAMESPACE = "pock8s-it-packs-flux"
        const val LABEL = "pock8s-it=packs"
        const val ATTEMPTS = 5
        const val NEWLINE = "{\"\\n\"}"
        const val READY = "{.status.conditions[?(@.type==\"Ready\")].status}"
        const val RECONCILING = "{.status.conditions[?(@.type==\"Reconciling\")].status}"
        const val HANDLED = "{.status.lastHandledReconcileAt}"

        /** What an action of the pack may change: the dry run must leave all of it as it was. */
        const val EFFECTS = "{.metadata.annotations}{.spec.suspend}{.metadata.generation}"
        val GIT = GroupKind("source.toolkit.fluxcd.io", "GitRepository")
        val KUSTOMIZATION = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")
        val HELM_RELEASE = GroupKind("helm.toolkit.fluxcd.io", "HelmRelease")
    }
}
