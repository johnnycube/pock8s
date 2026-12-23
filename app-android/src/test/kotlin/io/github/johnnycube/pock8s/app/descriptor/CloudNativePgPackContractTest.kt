package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/**
 * The CloudNativePG pack's contract on real CloudNativePG objects (M6-3, step A6a), read and rendered at [AT].
 *
 * The fixtures were recorded on 22 December 2026 from CloudNativePG 1.31.0 (operator image
 * `ghcr.io/cloudnative-pg/cloudnative-pg:1.31.0`, PostgreSQL image `ghcr.io/cloudnative-pg/postgresql:19.0-system-trixie`, all
 * four kinds served at `postgresql.cnpg.io/v1`) and its Barman Cloud plugin v0.16.0 on k3s v1.35.5, installed by
 * `tools/pack-rig.sh` with `POCK8S_RIG_PACKS="cert-manager cloudnative-pg"`, backups going to the rig's S3 store, and the
 * VolumeSnapshot CRDs of external-snapshotter v8.7.1 without a snapshot controller: a healthy cluster of one instance with a
 * native object store (`healthy`, after a restart by its annotation and a reload), the same while it restarted
 * (`restarting`), one with the Barman Cloud plugin (`plugin`), the same hibernated (`hibernated`), one with volume snapshot
 * backups whose backup never ends (`snapshot-backup-running`, no snapshot controller), one whose store refused its keys
 * (`backup-failed`: last backup failed, WAL archiving failing), one asking for a plugin that does not exist
 * (`unknown-plugin`), and one of two instances: healthy, in a switchover asked for by the status patch `kubectl cnpg promote`
 * sends, and failing over after its new primary's pod was deleted. Backups: running and completed by the native store, by
 * the plugin, made by a ScheduledBackup that owns them, made with exactly the pack's Backup now body (`backup-now-completed`),
 * failed on the refused keys, and one by volume snapshot that stays started. ScheduledBackups active and suspended; Poolers
 * active, paused, and one named like its cluster's read-write Service (`inactive`): the operator stops at that clash and
 * never gets further, so its status keeps the first reason it wrote, a Secret that did not exist yet. Recorded on
 * 23 December 2026 from the same versions (`tools/pack-rig.sh` with `POCK8S_RIG_PACKS=cloudnative-pg`): the Backups of two
 * more ScheduledBackups, one with the default `backupOwnerReference` (`none`, `backup-scheduled-unowned`: no owner) and one
 * with `cluster` (`backup-scheduled-cluster-owned`: the Cluster owns it); and a Pooler named like its cluster's read-only
 * Service, made after another Pooler of the same cluster was active, so its auth Secret existed (`name-clash`): the operator
 * finds the Cluster's Service, reports invalid ownership and stops before it writes any status, so the Pooler has none.
 * [LiveCloudNativePgPackTest] checks the same paths against a live install with kubectl as the oracle.
 */
class CloudNativePgPackContractTest : PackContractTest("cloudnative-pg", minimumFixtures = 26, now = AT) {
    /** The operator's phase decides, a hibernated cluster is paused, and a failed backup or archiving is a warning. */
    @Test
    fun aClustersHealthFollowsItsPhaseHibernationAndBackups() {
        val expected = mapOf(
            "cluster-healthy.json" to HealthState.HEALTHY,
            "cluster-two-instances.json" to HealthState.HEALTHY,
            "cluster-plugin.json" to HealthState.HEALTHY,
            "cluster-hibernated.json" to HealthState.SUSPENDED,
            "cluster-restarting.json" to HealthState.PROGRESSING,
            "cluster-switchover.json" to HealthState.PROGRESSING,
            "cluster-failing-over.json" to HealthState.WARNING,
            "cluster-backup-failed.json" to HealthState.WARNING,
            "cluster-unknown-plugin.json" to HealthState.FAILED,
            // A backup that started is no failure.
            "cluster-snapshot-backup-running.json" to HealthState.HEALTHY,
        )
        for ((fixture, health) in expected) assertEquals(health, reading(fixture).health, fixture)
        val healthy = reading("cluster-healthy.json")
        assertEquals(listOf("1", "1", "db-1", "Cluster in healthy state", "19"), healthy.reading.cells)
        assertEquals("ghcr.io/cloudnative-pg/postgresql:19.0-system-trixie", healthy.field("Image"))
        assertEquals("pair-2", reading("cluster-switchover.json").field("Target primary"))
    }

    /**
     * Backup now is `kubectl cnpg backup`'s create: one Backup named `<cluster>-<stamp>` in the Cluster's namespace,
     * labelled with its cluster, by the method the cluster is configured for; a create of an ordinary kind is T2.
     */
    @Test
    fun backupNowCreatesOneBackupNamedAfterTheClusterAndTheStamp() {
        val methods = mapOf(
            "cluster-healthy.json" to ("backup-now" to """"method":"barmanObjectStore""""),
            "cluster-snapshot-backup-running.json" to ("backup-now-snapshot" to """"method":"volumeSnapshot""""),
            "cluster-plugin.json" to (
                "backup-now-plugin" to """"method":"plugin","pluginConfiguration":{"name":"barman-cloud.cloudnative-pg.io"}"""
                ),
        )
        for ((fixture, action) in methods) {
            val (id, method) = action
            val reading = reading(fixture)
            assertEquals(listOf(id, "restart", "hibernate"), reading.reading.actionIds, fixture)
            val content = rig.content(File(rig.fixtures, fixture).readText())
            val plan = assertIs<DescriptorPlan.Planned>(rig.runtime.plan(CLUSTER, "v1", id, content, AT), fixture)
            val request = plan.request
            val cluster = request.names.single().removeSuffix("-20261222223000")
            assertEquals(ActionVerb.CREATE, request.verb)
            assertEquals(BACKUP, request.target)
            assertEquals(NAMESPACE, request.namespace)
            assertEquals(listOf("$cluster-20261222223000"), request.names, fixture)
            assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, RiskClassifier.classify(request, production = true), fixture)
            assertEquals(
                """{"apiVersion":"postgresql.cnpg.io/v1","kind":"Backup","metadata":{"name":"$cluster-20261222223000",""" +
                    """"labels":{"cnpg.io/cluster":"$cluster"}},"spec":{"cluster":{"name":"$cluster"},$method}}""",
                request.body,
                fixture,
            )
        }
        // No backup configured, or only a plugin the operator does not know: no Backup now.
        assertEquals(listOf("restart", "hibernate"), reading("cluster-two-instances.json").reading.actionIds)
        assertEquals(listOf("restart", "hibernate"), reading("cluster-unknown-plugin.json").reading.actionIds)
    }

    /** Restart and hibernation are one merge patch of one annotation each, bound to the uid, T3 as patches of custom kinds. */
    @Test
    fun restartAndHibernationPatchOneAnnotation() {
        val content = rig.content(File(rig.fixtures, "cluster-healthy.json").readText())
        val uid = uidOf("cluster-healthy.json")
        val bodies = mapOf(
            "restart" to """{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":"2026-12-22T22:30:00Z"},"uid":"$uid"}}""",
            "hibernate" to """{"metadata":{"annotations":{"cnpg.io/hibernation":"on"},"uid":"$uid"}}""",
        )
        for ((id, body) in bodies) {
            val request = assertIs<DescriptorPlan.Planned>(rig.runtime.plan(CLUSTER, "v1", id, content, AT), id).request
            assertEquals(ActionVerb.PATCH, request.verb)
            assertEquals(PatchType.MERGE, request.patchType)
            assertEquals(null, request.subresource)
            assertEquals(body, request.body, id)
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(request, production = false), id)
        }
        // A hibernated cluster: only the end of its hibernation, no backup or restart of pods that are not there.
        assertEquals(listOf("wake"), reading("cluster-hibernated.json").reading.actionIds)
    }

    /**
     * A Cluster's primary Pod, its three Services and its two Secrets, by the names CloudNativePG gives them: names only,
     * never a Secret's values. A Backup's Cluster and the ScheduledBackup that made it, by the label CloudNativePG sets
     * whatever the schedule's `backupOwnerReference`: owned by the schedule, by nobody (the default), or by the Cluster.
     */
    @Test
    fun aClusterNamesItsPrimaryServicesAndSecretsAndABackupItsClusterAndSchedule() {
        val healthy = reading("cluster-healthy.json")
        val targets = healthy.relations.associate { relation -> relation.name to relation.refs }
        assertEquals(
            mapOf(
                "Primary" to listOf(RelationRef.Target(GroupKind("", "Pod"), NAMESPACE, "db-1")),
                "Read-write service" to listOf(RelationRef.Target(SERVICE, NAMESPACE, "db-rw")),
                "Read-only service" to listOf(RelationRef.Target(SERVICE, NAMESPACE, "db-ro")),
                "Read service" to listOf(RelationRef.Target(SERVICE, NAMESPACE, "db-r")),
                "App secret" to listOf(RelationRef.Target(GroupKind.SECRET, NAMESPACE, "db-app")),
                "Superuser secret" to listOf(RelationRef.Target(GroupKind.SECRET, NAMESPACE, "db-superuser")),
            ),
            targets,
        )
        val schedules = mapOf(
            "backup-scheduled.json" to "db-daily",
            "backup-scheduled-unowned.json" to "db-unowned",
            "backup-scheduled-cluster-owned.json" to "db-cluster-owned",
        )
        for ((fixture, schedule) in schedules) {
            val scheduled = reading(fixture)
            assertEquals(
                listOf(RelationRef.Target(CLUSTER, NAMESPACE, "db")),
                scheduled.relations.single { it.name == "Cluster" }.refs,
                fixture,
            )
            assertEquals(
                listOf(RelationRef.Target(GroupKind("postgresql.cnpg.io", "ScheduledBackup"), NAMESPACE, schedule)),
                scheduled.relations.single { it.name == "Scheduled by" }.refs,
                fixture,
            )
        }
        // A Backup made by hand has no owner.
        assertEquals(0, reading("backup-now-completed.json").relations.single { it.name == "Scheduled by" }.total)
    }

    /**
     * A Pooler's Deployment and Service are links by name only, and they do not check owners. A Pooler named like one of
     * its Cluster's Services gets no Service of its own, and its "Service" link finds the Cluster's: the inactive Pooler,
     * named like `db-rw`, finds the same target as the Cluster's "Read-write service". Its health does not reliably show
     * the clash: the inactive one reads as failed only because a prerequisite was missing before the operator reached the
     * clash, and the one made when nothing was missing (`pooler-name-clash`, named like `db-ro`) has no phase and no health.
     */
    @Test
    fun aPoolerNamedLikeItsClustersServiceLinksToThatServiceByNameWhateverItsHealth() {
        val inactive = reading("pooler-inactive.json")
        val clusterService = RelationRef.Target(SERVICE, NAMESPACE, "db-rw")
        assertEquals(listOf(clusterService), inactive.relations.single { it.name == "Service" }.refs)
        assertEquals(listOf(clusterService), reading("cluster-healthy.json").relations.single { it.name == "Read-write service" }.refs)
        assertEquals(HealthState.FAILED, inactive.health)
        val clash = reading("pooler-name-clash.json")
        val readOnly = RelationRef.Target(SERVICE, NAMESPACE, "db-ro")
        assertEquals(listOf(readOnly), clash.relations.single { it.name == "Service" }.refs)
        assertEquals(listOf(readOnly), reading("cluster-healthy.json").relations.single { it.name == "Read-only service" }.refs)
        assertEquals(null, clash.health)
        assertEquals(listOf("", ""), clash.reading.cells)
        assertEquals(
            listOf(RelationRef.Target(SERVICE, NAMESPACE, "db-pooler-ro")),
            reading("pooler-active.json").relations.single { it.name == "Service" }.refs,
        )
    }

    /** A Backup's phase, and its error words when it failed. */
    @Test
    fun aBackupsHealthIsItsPhase() {
        assertEquals(HealthState.HEALTHY, reading("backup-now-completed.json").health)
        assertEquals(HealthState.HEALTHY, reading("backup-plugin-completed.json").health)
        assertEquals(HealthState.PROGRESSING, reading("backup-running.json").health)
        assertEquals(HealthState.PROGRESSING, reading("backup-snapshot-started.json").health)
        val failed = reading("backup-failed.json")
        assertEquals(HealthState.FAILED, failed.health)
        assertEquals("exit status 1", failed.field("Error"))
        assertEquals(HealthState.SUSPENDED, reading("scheduledbackup-suspended.json").health)
        assertEquals(null, reading("scheduledbackup-active.json").health)
        assertEquals(HealthState.FAILED, reading("pooler-inactive.json").health)
        assertEquals(HealthState.SUSPENDED, reading("pooler-paused.json").health)
        assertEquals(HealthState.HEALTHY, reading("pooler-active.json").health)
    }

    /** The object's own uid: the first in its file, as `metadata` has no owner references before it. */
    private fun uidOf(fixture: String): String =
        checkNotNull(Regex("\"uid\": \"([^\"]+)\"").find(File(rig.fixtures, fixture).readText())).groupValues[1]

    private companion object {
        val AT: Instant = Instant.parse("2026-12-22T22:30:00Z")
        const val NAMESPACE = "pock8s-a6a-cnpg"
        val CLUSTER = GroupKind("postgresql.cnpg.io", "Cluster")
        val BACKUP = GroupKind("postgresql.cnpg.io", "Backup")
        val SERVICE = GroupKind("", "Service")
    }
}
