package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.data.kube.KubeDescriptorTexts
import io.github.johnnycube.pock8s.descriptors.BuiltInPacks
import io.github.johnnycube.pock8s.descriptors.DescriptorsRuntime
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.LoadDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PrepareDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreviewDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RunDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * The Flux pack's Suspend and Resume of a Kustomization end to end with the real descriptor engine: the embedded pack
 * renders the call, the domain vets, tiers and dry-runs it, the gate sends it through the gateway's write channel, and
 * the cluster holds the change. Only here are the engine and the gateway both on the classpath: data-kube may not
 * depend on `descriptors`.
 *
 * Against a throwaway k3d cluster that serves Flux's CRDs, with or without its controllers ([LiveFluxCluster]: skipped
 * without one). The Kustomization's source does not exist, so nothing it names is ever applied. `kubectl`, always on the
 * test's kubeconfig and context, only arranges, reads back and cleans up the namespace `pock8s-it-flux`.
 */
class LivePackActionTest {
    private val cluster = LiveFluxCluster()
    private val namespace = "pock8s-it-flux"
    private val sha256 = cluster.sha256

    @Test
    fun suspendAndResumeAKustomizationWithTheFluxPack() = runBlocking<Unit> {
        cluster.assumeCluster()
        withTimeout(5.minutes) {
            cluster.withSession { authority, session, id ->
                try {
                    kubectl("create", "namespace", namespace)
                    kubectl("apply", "-f", "-", input = KUSTOMIZATION.replace("NAMESPACE", namespace))
                    actions(authority, session, id)
                } finally {
                    kubectl("delete", "namespace", namespace, "--ignore-not-found", "--wait=false")
                }
            }
        }
    }

    private suspend fun actions(authority: TestWriteAuthority, session: ClusterSession, id: ClusterId) {
        val fakes = FakeClusterSessions()
        // The real session for every read and write: discovery, the object, the write channel.
        val sessions = object : ClusterSessions by fakes {
            override suspend fun open(id: ClusterId): Outcome<ClusterSession> = Outcome.Success(session)
        }
        val runtime = DescriptorsRuntime()
        LoadDescriptors(KubeDescriptorTexts(), BuiltInPacks(), runtime)()
        val log = FakeActionLogStore()
        val prepare = PrepareDescriptorAction(sessions, runtime, Clock.System, BuiltInPacks(), sha256)
        val preview = PreviewDescriptorAction(
            authority.previewWrite(authority.clusters, sessions, log, Clock.System, SequentialIds()),
            PlanWrite(authority.clusters, authority.guard, FakeClusterSettingsStore()),
            authority.guard,
        )
        val run =
            RunDescriptorAction(authority.writeGate(authority.clusters, sessions, log, Clock.System, SequentialIds()), authority.guard)
        val ref = ObjectRef(KIND, namespace, "web")
        val uid = kubectl("get", "kustomizations.kustomize.toolkit.fluxcd.io", "web", "-n", namespace, "-o", "jsonpath={.metadata.uid}")

        for ((action, expected) in listOf("suspend" to "true", "resume" to "false")) {
            // The engine reads the object as the cluster holds it now: Resume is offered once the suspend arrived.
            val prepared = eventually("$action offered") {
                (prepare(id, ref, action) as? DescriptorActionPreparation.Ready)?.action
            }
            val body = checkNotNull(prepared.call.body)
            assertEquals("""{"spec":{"suspend":$expected},"metadata":{"uid":"$uid"}}""", body, "the engine's exact call")
            val ready = assertIs<DescriptorActionPreview.Ready>(preview(id, prepared), action)
            assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, ready.tier, "Flux's reviewed row")
            assertEquals(Friction.ConfirmSheet(holdToConfirm = false), ready.friction)
            assertEquals(WriteProgress.Finished(WriteResult.Accepted()), run(id, ready, Confirmation.Sheet(held = false)).last(), action)
            assertEquals(expected, suspendField(), action)
        }
        assertTrue(log.entries.all { it.origin?.startsWith("flux pack: flux-kustomization/") != false })
        assertEquals(setOf("suspend", "resume"), log.entries.mapNotNull { it.origin?.substringAfter('/')?.substringBefore(' ') }.toSet())

        // After a lock the send is refused and the dry run asked again: nothing reaches the server.
        val reconcile = assertIs<DescriptorActionPreparation.Ready>(prepare(id, ref, "reconcile")).action
        val again = assertIs<DescriptorActionPreview.Ready>(preview(id, reconcile))
        authority.window.closeAll()
        assertEquals(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN), run(id, again, Confirmation.Sheet(held = false)).last())
        assertEquals("", kubectl("get", "kustomizations.kustomize.toolkit.fluxcd.io", "web", "-n", namespace, "-o", REQUESTED_AT))
    }

    private fun suspendField() = kubectl(
        "get",
        "kustomizations.kustomize.toolkit.fluxcd.io",
        "web",
        "-n",
        namespace,
        "-o",
        "jsonpath={.spec.suspend}",
    )

    private fun kubectl(vararg args: String, input: String? = null): String = cluster.kubectl(*args, input = input)

    private suspend fun <T : Any> eventually(what: String, probe: suspend () -> T?): T = LiveFluxCluster.eventually(what, probe = probe)

    private companion object {
        const val REQUESTED_AT = "jsonpath={.metadata.annotations.reconcile\\.fluxcd\\.io/requestedAt}"
        val KIND = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")

        /** Flux's required fields only; no controller runs, so nothing reconciles it. */
        val KUSTOMIZATION = """
            {"apiVersion":"kustomize.toolkit.fluxcd.io/v1","kind":"Kustomization","metadata":{"name":"web","namespace":"NAMESPACE"},
             "spec":{"interval":"10m","path":"./","prune":false,"suspend":false,"sourceRef":{"kind":"GitRepository","name":"web"}}}
        """.trimIndent()
    }
}
