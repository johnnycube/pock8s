package io.github.johnnycube.pock8s.app.descriptor

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.AppGraph
import io.github.johnnycube.pock8s.data.kube.KubeDescriptorTexts
import io.github.johnnycube.pock8s.descriptors.BuiltInPacks
import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PrepareDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreviewDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RunDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Every action of every built-in pack through the whole chain: the graph's real descriptor engine renders the call,
 * `PrepareDescriptorAction` vets it (the uid check included), `PreviewDescriptorAction` dry-runs it and
 * `RunDescriptorAction` sends it through the gate to a fake write channel. The bytes dry-run and sent are the Call block's
 * (`CallPreview`), Flux's actions are their reviewed rows, T2 on the sheet, every other pack's patch is T3 with the
 * typed name, a create beside the object T2 on its diff, and the log names the pack with its fingerprint.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class PackActionChainTest {
    private val graph: AppGraph = createGraphFactory<AppGraph.Factory>().create(ApplicationProvider.getApplicationContext<Application>())
    private val sha256 = Sha256 { MessageDigest.getInstance("SHA-256").digest(it) }

    @Test
    fun `every pack action is vetted, dry-run and sent exactly as the call block shows it`() = runBlocking {
        graph.loadDescriptors()
        val runtime = graph.descriptorRuntime
        val entries = runtime.catalog.value.entries
        val time = TestTime(Instant.parse("2026-12-22T09:30:00Z"))
        val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
        val clusters = FakeClusterRepository(listOf(lab))
        val authority = TestWriteAuthority(time, FakeReauthProofVerifier(time), sha256, clusters)
        val sessions = FakeClusterSessions(time)
        val session = sessions.session(lab.id)
        val verbs = setOf("get", "list", "watch", "patch", "update", "create")
        session.discovery.ready(
            KindCatalog(entries.map { ResourceType(GroupVersionKind(it.kind, "v1"), it.kind.kind.lowercase() + "s", true, verbs) }),
        )
        val log = FakeActionLogStore()
        val prepare = PrepareDescriptorAction(sessions, runtime, time, BuiltInPacks(), sha256)
        val preview = PreviewDescriptorAction(
            authority.previewWrite(clusters, sessions, log, time, SequentialIds()),
            PlanWrite(clusters, authority.guard, FakeClusterSettingsStore()),
            authority.guard,
        )
        val run = RunDescriptorAction(authority.writeGate(clusters, sessions, log, time, SequentialIds()), authority.guard)
        val fingerprints = BuiltInPacks().sources().associate { source ->
            source.label to MessageDigest.getInstance("SHA-256").digest(source.text.encodeToByteArray())
                .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        }

        var actions = 0
        for (entry in entries) {
            for (action in entry.actions) {
                // Each action on an object its `when` holds for: resume on a suspended one, the others on a running one;
                // cert-manager's Renew on a ready Certificate without an Issuing condition, the one after a failure on
                // one whose Issuing=False stands at the place the action names.
                val ref = ObjectRef(entry.kind, "flux-system", "${entry.name}-${action.id}")
                val uid = "uid-${entry.name}-${action.id}"
                val extra = when {
                    action.id == "resume" -> "spec:\n  suspend: true\n"
                    action.id.startsWith("renew-after-failure-") -> failedIssuance(action.id.substringAfterLast('-').toInt())
                    action.id == "renew" -> "status:\n  conditions:\n    - {type: Ready, status: 'True', reason: Ready}\n"
                    // CloudNativePG: Backup now for the backup method the Cluster has, End hibernation on a hibernated one.
                    action.id == "backup-now" -> "spec:\n  backup:\n    barmanObjectStore: {destinationPath: 's3://b/c'}\n"
                    action.id == "backup-now-snapshot" -> "spec:\n  backup:\n    volumeSnapshot: {className: csi}\n"
                    action.id == "backup-now-plugin" -> "spec:\n  plugins:\n    - {name: barman-cloud.cloudnative-pg.io}\n"
                    action.id == "wake" -> "  annotations: {cnpg.io/hibernation: 'on'}\n"
                    else -> "spec:\n  suspend: false\n"
                }
                session.resources.obj(ref).value = ObjectState.Ready(ObjectDetail(ref, uid, "1", content = content(ref, uid, extra)))
                val name = "${entry.name}/${action.id}"

                val prepared = assertIs<DescriptorActionPreparation.Ready>(prepare(lab.id, ref, action.id), name).action
                val call: CallPreview = prepared.call
                val ready = assertIs<DescriptorActionPreview.Ready>(preview(lab.id, prepared), name)
                // Flux's are their reviewed rows: T2, the sheet without a hold off production. CloudNativePG's Backup
                // now is a create beside the object, T2 on the dry run's diff. Any other pack's action is a patch of a
                // custom kind without a row: T3 with the typed name.
                val confirmation = when {
                    entry.source == "flux pack" -> {
                        assertTrue("\"$uid\"" in checkNotNull(call.body), "$name: bound to the object's uid")
                        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, ready.tier, name)
                        assertEquals(Friction.ConfirmSheet(holdToConfirm = false), ready.friction, name)
                        Confirmation.Sheet(held = false)
                    }
                    action.id.startsWith("backup-now") -> {
                        // A create of one Backup in the Cluster's namespace, named <cluster>-<stamp>: T2, confirmed on the dry
                        // run's diff with its receipt.
                        assertTrue("\"${ref.name}-20261222093000\"" in checkNotNull(call.body), "$name: ${call.body}")
                        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, ready.tier, name)
                        val diff = assertIs<Friction.DiffConfirm>(ready.friction, name)
                        Confirmation.DiffAccepted(checkNotNull(ready.receipt) { "$name: no receipt" }, held = diff.holdToConfirm)
                    }
                    else -> {
                        assertTrue("\"$uid\"" in checkNotNull(call.body), "$name: bound to the object's uid")
                        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier, name)
                        assertEquals(ref.name, assertIs<Friction.TypedConfirmation>(ready.friction, name).text, name)
                        Confirmation.Typed(ref.name)
                    }
                }

                val sent = run(lab.id, ready, confirmation).last()
                assertEquals(WriteProgress.Finished(WriteResult.Accepted()), sent, name)
                val dryRun = session.writes.dryRuns.last()
                val request = session.writes.sent.last()
                assertEquals(call, CallPreview.of(dryRun), "$name: the dry run is the Call block's")
                assertEquals(call, CallPreview.of(request), "$name: the send is the Call block's")
                assertEquals(call.body, request.body, name)
                actions++
            }
        }
        assertEquals(entries.sumOf { it.actions.size }, actions)
        assertEquals(
            21,
            actions,
            "reconcile, suspend and resume of three Flux kinds; cert-manager's Renew in three places; CloudNativePG's three " +
                "Backup now, restart, hibernate and end hibernation; Argo CD's refresh, hard refresh and sync; none of Cilium's",
        )
        val origins = log.entries.mapNotNull { it.origin }.toSet()
        val expected = entries.flatMap { e ->
            val pack = "${e.name.substringBeforeLast('-')} pack"
            e.actions.map { "$pack: ${e.name}/${it.id} sha256:${fingerprints.getValue(pack)}" }
        }
        assertEquals(expected.toSet(), origins)
    }

    /** A status whose Issuing=False condition stands at [place], beside Ready=False. */
    private fun failedIssuance(place: Int): String {
        val issuing = "    - {type: Issuing, status: 'False', reason: Failed}\n"
        val ready = "    - {type: Ready, status: 'False', reason: DoesNotExist}\n"
        return "status:\n  conditions:\n" + if (place == 0) issuing + ready else ready + issuing
    }

    private fun content(ref: ObjectRef, uid: String, extra: String) = assertIs<DescriptorTextReading.Read>(
        KubeDescriptorTexts().read(
            "apiVersion: ${ref.kind.group}/v1\nkind: ${ref.kind.kind}\n" +
                "metadata:\n  name: ${ref.name}\n  namespace: ${ref.namespace}\n  uid: $uid\n  resourceVersion: \"1\"\n" + extra,
        ),
    ).trees.single().content
}
