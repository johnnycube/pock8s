package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.descriptors.BuiltInPacks
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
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
import org.junit.Assume.assumeTrue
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
 * The CloudNativePG pack on a live CloudNativePG install, with kubectl as the oracle of every path ([LivePackOracle]):
 * the test makes clusters, backups, scheduled backups (owning their Backups, owning none, and leaving them to the
 * Cluster) and a pooler in fixed states (healthy, WAL archiving failing on refused keys, an unknown plugin, a suspended
 * schedule, paused by hibernation), and then a second pooler named like the cluster's read-only Service, which the
 * operator stops at with no status (no health, and its Service link finds the Cluster's Service), reads each through
 * the real gateway and the real engine and compares it with kubectl; every relation's target must exist but the ones
 * missing on purpose (the superuser Secrets of clusters without superuser access, the Pods of a hibernated cluster, the
 * Deployment of the clashing pooler). Then every action of the pack runs: prepared, dry-run by the server (the cluster
 * checked untouched, no Backup made), sent through the gate, and its effect checked with kubectl. Backup now by each
 * backup method: the Backup `<cluster>-<stamp>` exists with the cluster's name, its label and the method, and the
 * object store's and the plugin's complete (the snapshot's is only admitted: the rig has no snapshot controller).
 * Restart replaces the instance's Pod and the cluster comes back healthy; hibernation deletes the Pod, and its end
 * starts it again.
 *
 * Needs a throwaway k3d cluster with CloudNativePG (`POCK8S_RIG_PACKS="cert-manager cloudnative-pg" tools/pack-rig.sh up`):
 * `POCK8S_IT_KUBECONFIG`, `POCK8S_IT_CNPG_CONTEXT` and `POCK8S_IT_CNPG_STORE` (the rig's S3 store), else the test is skipped.
 * `POCK8S_IT_CNPG_BARMAN_CLOUD=1` says the rig installed the Barman Cloud plugin; without it the plugin's cluster and its
 * Backup now are left out, and the test says so. Everything it makes lives in the namespace `pock8s-it-packs-cnpg`,
 * labelled `pock8s-it=packs` and swept first and last, so a killed run leaves nothing behind for long.
 */
class LiveCloudNativePgPackTest {
    private val cluster = LiveFluxCluster(context = System.getenv("POCK8S_IT_CNPG_CONTEXT").orEmpty())
    private val store = System.getenv("POCK8S_IT_CNPG_STORE").orEmpty()
    private val plugin = System.getenv("POCK8S_IT_CNPG_BARMAN_CLOUD") == "1"
    private val rig = PackRig("cloudnative-pg", Clock.System)

    /**
     * A folder of the store's bucket for this run alone: barman refuses to archive WAL into a folder that holds an earlier
     * cluster's, and the rig's store keeps what earlier runs wrote.
     */
    private val run = "run-${Clock.System.now().toEpochMilliseconds().toString(36)}"
    private val oracle = LivePackOracle(cluster, rig)

    /** The objects made, by kind and name, and the health each must reach. */
    private fun expected(): List<Pair<Pair<GroupKind, String>, HealthState?>> = listOfNotNull(
        (CLUSTER to "db") to HealthState.HEALTHY,
        (CLUSTER to "snap") to HealthState.HEALTHY,
        ((CLUSTER to "plug") to HealthState.HEALTHY).takeIf { plugin },
        // The store refuses its keys: WAL archiving fails beside a healthy phase.
        (CLUSTER to "lost") to HealthState.WARNING,
        (CLUSTER to "unknown-plugin") to HealthState.FAILED,
        (POOLER to "db-pooler") to HealthState.HEALTHY,
        (SCHEDULED_BACKUP to "db-daily") to null,
        (SCHEDULED_BACKUP to "db-unowned") to null,
        (SCHEDULED_BACKUP to "db-cluster-owned") to null,
        (SCHEDULED_BACKUP to "db-suspended") to HealthState.SUSPENDED,
    )

    @Test
    fun theCloudNativePgPackReadsAsKubectlDoesAndItsActionsWorkOnRealCloudNativePg() = runBlocking<Unit> {
        cluster.assumeCluster()
        assumeTrue("POCK8S_IT_CNPG_STORE is not set", store.isNotBlank())
        if (!plugin) println("[LiveCloudNativePgPackTest] no Barman Cloud plugin in the rig: its cluster and Backup now are left out")
        sweep()
        try {
            withTimeout(20.minutes) {
                cluster.kubectl("apply", "-f", "-", input = objects())
                awaitStates()
                // Made once db-pooler is active, so the pooler's auth Secret exists and no prerequisite is missing.
                cluster.kubectl("apply", "-f", "-", input = clashingPooler())
                awaitClash()
                cluster.withSession { authority, session, id ->
                    val types = served(session)
                    println("[LiveCloudNativePgPackTest] CloudNativePG on ${cluster.context}:\n${versions(types)}")
                    for ((key, health) in expected()) {
                        val (kind, name) = key
                        oracle.compare(session, types.getValue(kind), NAMESPACE, name, health, MISSING)
                    }
                    nameClash(session, types)
                    // The Backup each ScheduledBackup made at once: owned by the schedule, by nobody, and by the
                    // Cluster. Each links back to its schedule.
                    for (schedule in SCHEDULES) {
                        val scheduled = cluster.kubectl(
                            "get",
                            "backups.postgresql.cnpg.io",
                            "-n",
                            NAMESPACE,
                            "-l",
                            "cnpg.io/scheduled-backup=$schedule",
                            "-o",
                            "jsonpath={.items[0].metadata.name}",
                        )
                        awaitBackup(scheduled, "completed")
                        oracle.compare(session, types.getValue(BACKUP), NAMESPACE, scheduled, HealthState.HEALTHY, MISSING)
                        val link = rig.runtime.readObject(
                            BACKUP,
                            "v1",
                            rig.content(
                                cluster.kubectl(
                                    "get",
                                    "backups.postgresql.cnpg.io",
                                    scheduled,
                                    "-n",
                                    NAMESPACE,
                                    "-o",
                                    "json",
                                ),
                            ),
                        ).relations.single { it.name == "Scheduled by" }.refs
                        assertEquals(listOf(RelationRef.Target(SCHEDULED_BACKUP, NAMESPACE, schedule)), link, scheduled)
                    }
                    actions(authority, session, id, types)
                }
            }
        } finally {
            sweep()
        }
    }

    private fun versions(types: Map<GroupKind, ResourceType>): String {
        val images = cluster.kubectl(
            "get",
            "deployments",
            "-n",
            "cnpg-system",
            "-o",
            "jsonpath={range .items[*]}{.spec.template.spec.containers[0].image}{\"\\n\"}{end}",
        )
        return images + "\n" + types.values.joinToString("\n") { "${it.plural}.${it.gvk.group} served ${it.gvk.version}" }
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

    /** Waits until each object says the state it must reach. */
    private suspend fun awaitStates() {
        val clusters = listOfNotNull("db", "snap", "plug".takeIf { plugin }, "lost")
        for (name in clusters) awaitCluster(name, "Cluster in healthy state")
        for (name in clusters - "lost") {
            LiveFluxCluster.eventually("$name: WAL archiving works", attempts = 600) {
                Unit.takeIf { clusterPath(name, ARCHIVING) == "True" }
            }
        }
        awaitCluster("unknown-plugin", "Cluster cannot proceed to reconciliation due to an unknown plugin being required")
        LiveFluxCluster.eventually("lost: WAL archiving failing", attempts = 600) {
            Unit.takeIf { clusterPath("lost", ARCHIVING) == "False" }
        }
        LiveFluxCluster.eventually("db-pooler active", attempts = 600) {
            Unit.takeIf { oracle.jsonpath(POOLER, NAMESPACE, "db-pooler", "{.status.phase}", missingIsEmpty = true) == "active" }
        }
        for (schedule in SCHEDULES) {
            LiveFluxCluster.eventually("$schedule's first backup", attempts = 600) {
                Unit.takeIf { oracle.jsonpath(SCHEDULED_BACKUP, NAMESPACE, schedule, "{.status.lastScheduleTime}").isNotEmpty() }
            }
        }
    }

    /** Waits until the operator reported that `db-ro`'s Service is not the pooler's own. */
    private suspend fun awaitClash() {
        LiveFluxCluster.eventually("db-ro: invalid ownership", attempts = 600) {
            Unit.takeIf {
                cluster.kubectl(
                    "get",
                    "events",
                    "-n",
                    NAMESPACE,
                    "--field-selector",
                    "involvedObject.name=$CLASH,reason=InvalidOwnership",
                    "-o",
                    "name",
                ).isNotBlank()
            }
        }
    }

    /**
     * The Pooler named like db's read-only Service: the operator stops at the clash before it writes any status, so the
     * Pooler has no phase and no health, and its Service link finds db's own Service, which the Cluster owns.
     */
    private suspend fun nameClash(session: ClusterSession, types: Map<GroupKind, ResourceType>) {
        assertEquals("", oracle.jsonpath(POOLER, NAMESPACE, CLASH, "{.status.phase}"), "$CLASH has a phase")
        oracle.compare(session, types.getValue(POOLER), NAMESPACE, CLASH, null, MISSING)
        val reading = rig.runtime.readObject(
            POOLER,
            "v1",
            rig.content(cluster.kubectl("get", "poolers.postgresql.cnpg.io", CLASH, "-n", NAMESPACE, "-o", "json")),
        )
        assertEquals(null, reading.health, CLASH)
        assertEquals(listOf(RelationRef.Target(SERVICE, NAMESPACE, CLASH)), reading.relations.single { it.name == "Service" }.refs)
        val owner = oracle.jsonpath(SERVICE, NAMESPACE, CLASH, "{.metadata.ownerReferences[?(@.controller==true)].kind}")
        assertEquals("Cluster", owner, "$CLASH: the Service found is the Cluster's")
    }

    private suspend fun awaitCluster(name: String, phase: String) {
        LiveFluxCluster.eventually("$name: $phase", attempts = 900) { Unit.takeIf { clusterPath(name, "{.status.phase}") == phase } }
    }

    /** Waits until the Backup [name] reached [phase]; a failed one fails the test with its error at once. */
    private suspend fun awaitBackup(name: String, phase: String) {
        LiveFluxCluster.eventually("backup $name $phase", attempts = 600) {
            val now = oracle.jsonpath(BACKUP, NAMESPACE, name, "{.status.phase}", missingIsEmpty = true)
            if (now == "failed") fail("backup $name failed: ${oracle.jsonpath(BACKUP, NAMESPACE, name, "{.status.error}")}")
            Unit.takeIf { now == phase }
        }
    }

    /**
     * Every action of the pack, each offered for its state only, dry run first with the cluster checked untouched and no
     * Backup made, then sent, then its effect.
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
        val all = rig.descriptor(CLUSTER).actions.map { it.id }

        /** Runs [actionId] on the Cluster [name], the only one of the offered actions of its kind; returns the call's name. */
        suspend fun act(name: String, actionId: String, offered: Set<String>): String {
            val what = "$actionId on $name"
            val ref = ObjectRef(CLUSTER, NAMESPACE, name)
            for (other in all - offered) {
                assertIs<DescriptorActionPreparation.Refused>(prepare(id, ref, other), "$what: $other is not offered as well")
            }
            val prepared = when (val preparation = prepare(id, ref, actionId)) {
                is DescriptorActionPreparation.Ready -> preparation.action
                else -> fail("$what is not offered: $preparation")
            }
            val before = clusterPath(name, EFFECTS)
            val backups = backupNames()
            val ready = assertIs<DescriptorActionPreview.Ready>(preview(id, prepared), "$what: the server's dry run")
            assertEquals(before, clusterPath(name, EFFECTS), "$what: the dry run changed the cluster")
            assertEquals(backups, backupNames(), "$what: the dry run made a Backup")
            val confirmation = if (prepared.call.verb == ActionVerb.CREATE) {
                assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, ready.tier, "$what: a create of one Backup is T2")
                // A create confirms on the dry run's diff, with the receipt of that dry run.
                val diff = assertIs<Friction.DiffConfirm>(ready.friction, what)
                Confirmation.DiffAccepted(checkNotNull(ready.receipt) { "$what: no receipt of the dry run" }, held = diff.holdToConfirm)
            } else {
                assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier, "$what: a patch of a custom kind is T3")
                assertIs<Friction.TypedConfirmation>(ready.friction, what)
                Confirmation.Typed(name)
            }
            assertEquals(WriteProgress.Finished(WriteResult.Accepted()), run(id, ready, confirmation).last(), what)
            ran += actionId
            return checkNotNull(prepared.call.name)
        }

        /** Backup now on [name] by [actionId]: the Backup `<cluster>-<stamp>` exists as the pack wrote it. */
        suspend fun backupNow(name: String, actionId: String, method: String, completes: Boolean) {
            val backup = act(name, actionId, setOf(actionId, "restart", "hibernate"))
            assertTrue(Regex("$name-[0-9]{14}").matches(backup), backup)
            val spec = oracle.jsonpath(
                BACKUP,
                NAMESPACE,
                backup,
                "{.spec.cluster.name} {.spec.method} {.metadata.labels.cnpg\\.io/cluster}",
            )
            assertEquals("$name $method $name", spec, backup)
            if (completes) {
                awaitBackup(backup, "completed")
                oracle.compare(session, types.getValue(BACKUP), NAMESPACE, backup, HealthState.HEALTHY, MISSING)
            } else {
                // No snapshot controller: admitted, and it never completes.
                LiveFluxCluster.eventually("$backup started", attempts = 240) {
                    Unit.takeIf { oracle.jsonpath(BACKUP, NAMESPACE, backup, "{.status.phase}").isNotEmpty() }
                }
            }
        }

        backupNow("db", "backup-now", "barmanObjectStore", completes = true)
        if (plugin) backupNow("plug", "backup-now-plugin", "plugin", completes = true)
        backupNow("snap", "backup-now-snapshot", "volumeSnapshot", completes = false)

        // Restart: the operator restarts the one instance, a new Pod, and the cluster is healthy again.
        val pod = oracle.jsonpath(POD, NAMESPACE, "db-1", "{.metadata.uid}")
        act("db", "restart", setOf("backup-now", "restart", "hibernate"))
        LiveFluxCluster.eventually("db-1 restarted", attempts = 600) {
            Unit.takeIf {
                oracle.jsonpath(POD, NAMESPACE, "db-1", "{.metadata.uid}", missingIsEmpty = true).let {
                    it.isNotEmpty() &&
                        it != pod
                }
            }
        }
        assertNotEquals("", clusterPath("db", "{.metadata.annotations.kubectl\\.kubernetes\\.io/restartedAt}"))
        awaitCluster("db", "Cluster in healthy state")
        oracle.compare(session, types.getValue(CLUSTER), NAMESPACE, "db", HealthState.HEALTHY, MISSING)

        // Hibernation: the Pod goes, the volume stays; only its end is offered then, and it brings the Pod back.
        act("db", "hibernate", setOf("backup-now", "restart", "hibernate"))
        LiveFluxCluster.eventually("db hibernated", attempts = 600) {
            Unit.takeIf {
                clusterPath("db", HIBERNATED) == "True" &&
                    oracle.jsonpath(POD, NAMESPACE, "db-1", "{.metadata.name}", missingIsEmpty = true).isEmpty()
            }
        }
        assertNotEquals("", cluster.kubectl("get", "persistentvolumeclaims", "db-1", "-n", NAMESPACE, "-o", "name"))
        // The session keeps a lookup's answers for 30 seconds: the Pod found before the hibernation is found until then.
        delay(LOOKUP_CACHE)
        oracle.compare(session, types.getValue(CLUSTER), NAMESPACE, "db", HealthState.SUSPENDED, MISSING + HIBERNATED_POD)
        act("db", "wake", setOf("wake"))
        LiveFluxCluster.eventually("db awake", attempts = 900) {
            Unit.takeIf { clusterPath("db", HIBERNATED) != "True" && clusterPath("db", "{.status.readyInstances}") == "1" }
        }
        awaitCluster("db", "Cluster in healthy state")
        delay(LOOKUP_CACHE)
        oracle.compare(session, types.getValue(CLUSTER), NAMESPACE, "db", HealthState.HEALTHY, MISSING)

        val wanted =
            setOfNotNull("backup-now", "backup-now-plugin".takeIf { plugin }, "backup-now-snapshot", "restart", "hibernate", "wake")
        assertEquals(wanted, ran)
        assertTrue(
            log.entries.isNotEmpty() && log.entries.all { it.origin?.startsWith("cloudnative-pg pack: cloudnative-pg-cluster/") == true },
            "the log names the pack",
        )
    }

    private fun clusterPath(name: String, template: String) = oracle.jsonpath(CLUSTER, NAMESPACE, name, template, missingIsEmpty = true)

    private fun backupNames(): String = cluster.kubectl("get", "backups.postgresql.cnpg.io", "-n", NAMESPACE, "-o", "name")

    /** Deletes what this test made, also what a killed run left, and waits until it is gone. */
    private fun sweep() {
        cluster.kubectl("delete", "namespace", "-l", LABEL, "--ignore-not-found", "--wait=true", "--timeout=300s")
    }

    private fun objects(): String = """
        apiVersion: v1
        kind: Namespace
        metadata: {name: $NAMESPACE, labels: {pock8s-it: packs}}
        ---
        apiVersion: v1
        kind: Secret
        metadata: {name: store, namespace: $NAMESPACE}
        stringData: {ACCESS_KEY_ID: pock8s-it, ACCESS_SECRET_KEY: pock8s-it-store-key}
        ---
        apiVersion: v1
        kind: Secret
        metadata: {name: wrong, namespace: $NAMESPACE}
        stringData: {ACCESS_KEY_ID: pock8s-it, ACCESS_SECRET_KEY: not-the-store-key}
        ---
        apiVersion: postgresql.cnpg.io/v1
        kind: Cluster
        metadata: {name: db, namespace: $NAMESPACE}
        spec:
          instances: 1
          enableSuperuserAccess: true
          storage: {size: 1Gi}
          backup:
            barmanObjectStore:
              destinationPath: s3://backups/$run/db
              endpointURL: $store
              s3Credentials:
                accessKeyId: {name: store, key: ACCESS_KEY_ID}
                secretAccessKey: {name: store, key: ACCESS_SECRET_KEY}
        ---
        apiVersion: postgresql.cnpg.io/v1
        kind: Cluster
        metadata: {name: lost, namespace: $NAMESPACE}
        spec:
          instances: 1
          storage: {size: 1Gi}
          backup:
            barmanObjectStore:
              destinationPath: s3://backups/$run/lost
              endpointURL: $store
              s3Credentials:
                accessKeyId: {name: wrong, key: ACCESS_KEY_ID}
                secretAccessKey: {name: wrong, key: ACCESS_SECRET_KEY}
        ---
        apiVersion: postgresql.cnpg.io/v1
        kind: Cluster
        metadata: {name: snap, namespace: $NAMESPACE}
        spec:
          instances: 1
          storage: {size: 1Gi}
          backup:
            volumeSnapshot: {className: pock8s-it-none}
        ---
        apiVersion: postgresql.cnpg.io/v1
        kind: Cluster
        metadata: {name: unknown-plugin, namespace: $NAMESPACE}
        spec:
          instances: 1
          storage: {size: 1Gi}
          plugins:
            - {name: backup.pock8s-it.example}
        ---
        apiVersion: postgresql.cnpg.io/v1
        kind: Pooler
        metadata: {name: db-pooler, namespace: $NAMESPACE}
        spec:
          cluster: {name: db}
          instances: 1
          type: rw
          pgbouncer: {poolMode: session}
        ---
        apiVersion: postgresql.cnpg.io/v1
        kind: ScheduledBackup
        metadata: {name: db-daily, namespace: $NAMESPACE}
        spec:
          schedule: '0 0 3 * * *'
          immediate: true
          backupOwnerReference: self
          cluster: {name: db}
        ---
        apiVersion: postgresql.cnpg.io/v1
        kind: ScheduledBackup
        metadata: {name: db-unowned, namespace: $NAMESPACE}
        spec:
          schedule: '0 0 5 * * *'
          immediate: true
          cluster: {name: db}
        ---
        apiVersion: postgresql.cnpg.io/v1
        kind: ScheduledBackup
        metadata: {name: db-cluster-owned, namespace: $NAMESPACE}
        spec:
          schedule: '0 0 6 * * *'
          immediate: true
          backupOwnerReference: cluster
          cluster: {name: db}
        ---
        apiVersion: postgresql.cnpg.io/v1
        kind: ScheduledBackup
        metadata: {name: db-suspended, namespace: $NAMESPACE}
        spec:
          schedule: '0 0 4 * * *'
          suspend: true
          cluster: {name: db}
    """.trimIndent() + if (plugin) "\n---\n" + pluginObjects() else ""

    private fun clashingPooler(): String = """
        apiVersion: postgresql.cnpg.io/v1
        kind: Pooler
        metadata: {name: $CLASH, namespace: $NAMESPACE}
        spec:
          cluster: {name: db}
          instances: 1
          type: ro
          pgbouncer: {poolMode: session}
    """.trimIndent()

    private fun pluginObjects(): String = """
        apiVersion: barmancloud.cnpg.io/v1
        kind: ObjectStore
        metadata: {name: store, namespace: $NAMESPACE}
        spec:
          configuration:
            destinationPath: s3://backups/$run/plug
            endpointURL: $store
            s3Credentials:
              accessKeyId: {name: store, key: ACCESS_KEY_ID}
              secretAccessKey: {name: store, key: ACCESS_SECRET_KEY}
        ---
        apiVersion: postgresql.cnpg.io/v1
        kind: Cluster
        metadata: {name: plug, namespace: $NAMESPACE}
        spec:
          instances: 1
          storage: {size: 1Gi}
          plugins:
            - name: barman-cloud.cloudnative-pg.io
              isWALArchiver: true
              parameters: {barmanObjectName: store}
    """.trimIndent()

    private companion object {
        const val NAMESPACE = "pock8s-it-packs-cnpg"
        const val LABEL = "pock8s-it=packs"
        const val ARCHIVING = "{.status.conditions[?(@.type==\"ContinuousArchiving\")].status}"
        val LOOKUP_CACHE = 31.seconds
        const val HIBERNATED = "{.status.conditions[?(@.type==\"cnpg.io/hibernation\")].status}"

        /** What the actions may change on the cluster: the dry run must leave all of it as it was. */
        const val EFFECTS = "{.metadata.annotations}{.status.phase}{.status.lastSuccessfulBackup}"
        val CLUSTER = GroupKind("postgresql.cnpg.io", "Cluster")
        val BACKUP = GroupKind("postgresql.cnpg.io", "Backup")
        val SCHEDULED_BACKUP = GroupKind("postgresql.cnpg.io", "ScheduledBackup")
        val POOLER = GroupKind("postgresql.cnpg.io", "Pooler")
        val POD = GroupKind("", "Pod")
        val SERVICE = GroupKind("", "Service")

        /** The Pooler named like db's read-only Service. */
        const val CLASH = "db-ro"

        /** The ScheduledBackups that make a Backup at once, by backupOwnerReference: self, none (the default), cluster. */
        val SCHEDULES = listOf("db-daily", "db-unowned", "db-cluster-owned")

        /**
         * The relations' targets that do not exist on purpose: the superuser Secrets of the clusters without superuser access,
         * the Pod and Services of the cluster that never starts, the primary Pods of clusters that have none, and the
         * Deployment of the Pooler named like a Service, which the operator never makes.
         */
        val MISSING: Set<ObjectRef> = (
            listOf("snap", "plug", "lost", "unknown-plugin").map { ObjectRef(GroupKind.SECRET, NAMESPACE, "$it-superuser") } +
                listOf("-rw", "-ro", "-r").map { ObjectRef(GroupKind("", "Service"), NAMESPACE, "unknown-plugin$it") } +
                ObjectRef(GroupKind.SECRET, NAMESPACE, "unknown-plugin-app") +
                ObjectRef(GroupKind("apps", "Deployment"), NAMESPACE, CLASH)
            ).toSet()

        /** A hibernated cluster's primary Pod is gone on purpose. */
        val HIBERNATED_POD: Set<ObjectRef> = setOf(ObjectRef(GroupKind("", "Pod"), NAMESPACE, "db-1"))
    }
}
