package io.github.johnnycube.pock8s.app.descriptor

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.AppGraph
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorSource
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KeptFields
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.DeclaredRequests
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Descriptors through the real graph (M6-1): the built-in packs and a user's file read by the gateway's YAML reader,
 * loaded into the app's one runtime. A plain `Application`, so no Keystore is needed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class DescriptorWiringTest {
    private val graph: AppGraph = createGraphFactory<AppGraph.Factory>().create(ApplicationProvider.getApplicationContext<Application>())

    /** M6-1's acceptance test: a YAML descriptor with `as: colour` at line 12 is refused with its line and field. */
    @Test
    fun `a descriptor with an unknown column type is refused at its line`() {
        graph.loadDescriptors(listOf(DescriptorSource(DescriptorOrigin.USER, "widget.yaml", COLOUR_DESCRIPTOR)))
        val broken = graph.descriptorRuntime.catalog.value.broken.single()
        // Rendered by ui-kit as "line 12: spec.columns[1].as: is unknown. Use text, status, flag, age, number"
        // (`DescriptorProblemTextTest` pins those words for this very problem).
        assertEquals(
            DescriptorProblem(DescriptorProblem.Code.UNKNOWN_VALUE, "spec.columns[1].as", 12, listOf("text, status, flag, age, number")),
            broken.problem,
        )
        assertEquals("widget.yaml", broken.source)
        assertEquals("widget", broken.name)
    }

    /** What `FluxPackTest` checked on a hand-kept JSON copy, now on the embedded YAML itself. */
    @Test
    fun `the built-in packs load and every action is one wide patch of the object itself or one create beside it`() {
        graph.loadDescriptors()
        val catalog = graph.descriptorRuntime.catalog.value
        assertEquals(emptyList(), catalog.broken)
        assertEquals(emptyList(), catalog.conflicts)
        assertEquals(BUILT_IN, catalog.entries.map { it.name })
        for (entry in catalog.entries) {
            val pack = entry.name.substringBeforeLast('-')
            assertEquals("$pack pack", entry.source)
            assertIs<KindComfort.Applied>(catalog.comfortFor(entry.kind, "v1"))
            val yaml = "apiVersion: ${entry.kind.group}/v1\nkind: ${entry.kind.kind}\n" +
                "metadata:\n  name: a\n  namespace: flux\n  uid: uid-a\n  resourceVersion: \"1\"\n"
            val content = assertIs<DescriptorTextReading.Read>(texts().read(yaml)).trees.single().content
            for (action in entry.actions) {
                val planned =
                    assertIs<DescriptorPlan.Planned>(
                        graph.descriptorRuntime.plan(entry.kind, "v1", action.id, content, NOW),
                        "${entry.name}/${action.id}",
                    )
                // CloudNativePG's Backup now creates one Backup in the Cluster's namespace: an ordinary kind, T2.
                if (action.id.startsWith("backup-now")) {
                    assertEquals(ActionVerb.CREATE, planned.request.verb, "${entry.name}/${action.id}")
                    assertEquals(GroupKind("postgresql.cnpg.io", "Backup"), planned.request.target)
                    assertEquals("flux", planned.request.namespace)
                    assertEquals(listOf("a-20261213100000"), planned.request.names)
                    assertEquals(null, planned.preview.subresource)
                    assertEquals(
                        RiskTier.T2_DESTRUCTIVE_SMALL,
                        RiskClassifier.classify(planned.request, production = true),
                        "${entry.name}/${action.id}",
                    )
                    continue
                }
                assertEquals(ActionVerb.PATCH, planned.request.verb)
                assertEquals(entry.kind, planned.request.target)
                // Flux's and Argo CD's actions patch the object, cert-manager's Renew its status, as cmctl does.
                assertEquals(if (pack == "cert-manager") "status" else null, planned.preview.subresource, "${entry.name}/${action.id}")
                // Bound to the object it was rendered for, for the API server's check (0.5 A4a re-review).
                assertTrue("uid-a" in checkNotNull(planned.request.body), "${entry.name}/${action.id}")
                // Custom kinds: a patch of one is wide unless it is a reviewed pack patch, which only the domain's binding to
                // the uid it read makes it. Bound, each of Flux's actions is its row, T2; cert-manager's Renew has no row, and a
                // status patch is wide on every kind.
                assertEquals(
                    RiskTier.T3_DESTRUCTIVE_WIDE,
                    RiskClassifier.classify(planned.request, production = true),
                    "${entry.name}/${action.id}",
                )
                assertEquals(
                    if (pack == "flux") RiskTier.T2_DESTRUCTIVE_SMALL else RiskTier.T3_DESTRUCTIVE_WIDE,
                    RiskClassifier.classify(DeclaredRequests.onObject(planned.request, "uid-a"), production = true),
                    "${entry.name}/${action.id}",
                )
            }
        }
    }

    /**
     * M6-2: Flux's printer columns already have a Ready, and so has cert-manager's Certificate; the pack's status column
     * takes its place on line one and the server's moves to the wide set, so a list does not show two of them.
     */
    @Test
    fun `the flux pack's ready column replaces the server's`() {
        graph.loadDescriptors()
        val withReady = graph.descriptorRuntime.catalog.value.entries
            .filter { it.name.startsWith("flux-") || it.name == "cert-manager-certificate" }
        assertEquals(4, withReady.size)
        for (entry in withReady) {
            val ready = entry.columns.first()
            assertEquals("Ready" to "Ready", ready.name to ready.replaces, entry.name)
            assertEquals(io.github.johnnycube.pock8s.domain.descriptor.CellFormat.STATUS, ready.format)
        }
    }

    /**
     * A2 re-review, H1: a list row keeps only what the pack's columns and health read. A Kustomization with 300 objects in
     * its inventory stays under the row's node cap and shows its Ready, Revision and Suspended, and its health.
     */
    @Test
    fun `a kustomization with a large inventory keeps its columns and health`() {
        graph.loadDescriptors()
        val runtime = graph.descriptorRuntime
        val kustomization = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")
        val keep = runtime.keep(kustomization, "v1")
        assertEquals(
            setOf("status.conditions", "status.lastAppliedRevision", "spec.suspend"),
            keep.map { path -> path.steps.joinToString(".") { (it as ObjectPath.Step.Key).name } }.toSet(),
        )
        val entries = (1..300).joinToString("") { "\n      - {id: apps_web-${it}_apps_Deployment, v: v1}" }
        val yaml = """
            apiVersion: kustomize.toolkit.fluxcd.io/v1
            kind: Kustomization
            metadata: {name: apps, namespace: flux-system}
            spec: {suspend: false, path: ./apps}
            status:
              lastAppliedRevision: main@sha1:abc
              conditions:
                - {type: Ready, status: "True", reason: ReconciliationSucceeded}
              inventory:
                entries:
        """.trimIndent() + entries + "\n"
        val content = assertIs<FieldNode.Fields>(assertIs<DescriptorTextReading.Read>(texts().read(yaml)).trees.single().content)
        assertTrue(KeptFields.nodes(content) > KeptFields.MAX_NODES, "the whole object is past the cap")
        val kept = KeptFields.of(content, keep)
        assertTrue(KeptFields.nodes(kept) <= KeptFields.MAX_NODES, "the kept part is not")
        val reading = runtime.read(kustomization, "v1", kept)
        assertEquals(listOf("True", "main@sha1:abc", "false"), reading.cells)
        assertEquals(HealthState.HEALTHY, reading.health)
        assertEquals(false, reading.overBudget)
    }

    @Test
    fun `the app holds one runtime`() {
        assertSame(graph.descriptorRuntime, graph.descriptorRuntime)
        graph.loadDescriptors()
        assertEquals(BUILT_IN.size, graph.descriptorRuntime.catalog.value.entries.size)
    }

    private fun texts() = io.github.johnnycube.pock8s.data.kube.KubeDescriptorTexts()

    private companion object {
        val NOW: Instant = Instant.parse("2026-12-13T10:00:00Z")
        val BUILT_IN = listOf(
            "argo-cd-application",
            "argo-cd-applicationset",
            "argo-cd-appproject",
            "cert-manager-certificate",
            "cert-manager-certificaterequest",
            "cert-manager-issuer",
            "cert-manager-clusterissuer",
            // Read-only: no actions, so the loop over actions above has nothing to plan for them.
            "cilium-networkpolicy",
            "cilium-clusterwidenetworkpolicy",
            "cilium-endpoint",
            "cilium-node",
            "cilium-identity",
            "cilium-loadbalancerippool",
            "cloudnative-pg-cluster",
            "cloudnative-pg-backup",
            "cloudnative-pg-scheduledbackup",
            "cloudnative-pg-pooler",
            "flux-kustomization",
            "flux-helmrelease",
            "flux-gitrepository",
        )

        /** `as: colour` stands at line 12. */
        val COLOUR_DESCRIPTOR = """
            apiVersion: descriptors.pock8s.johnnycube.github.io/v1alpha1
            kind: ResourceDescriptor
            metadata:
              name: widget
            spec:
              match: {group: example.com, kind: Widget}
              columns:
                - name: Ready
                  path: .status.ready
                # The size, as the author wants it shown.
                - name: Size
                  as: colour
                  path: .spec.size
        """.trimIndent() + "\n"
    }
}
