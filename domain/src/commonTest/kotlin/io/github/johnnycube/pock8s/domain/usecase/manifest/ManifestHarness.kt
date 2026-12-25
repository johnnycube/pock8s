package io.github.johnnycube.pock8s.domain.usecase.manifest

import io.github.johnnycube.pock8s.domain.edit.obj
import io.github.johnnycube.pock8s.domain.edit.text
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwnership
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PreparedManifest
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeManifestPort
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import kotlin.test.assertIs

/** One authority, one lab and one production cluster, and the manifest use cases on them, as the app's graph wires them. */
internal class ManifestHarness {
    val time = TestTime()
    val verifier = FakeReauthProofVerifier()
    val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    val clusters = FakeClusterRepository(listOf(lab, prod))
    val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    val sessions = FakeClusterSessions(time)
    val log = FakeActionLogStore()
    private val previewWrite = authority.previewWrite(clusters, sessions, log, time, SequentialIds())
    private val plan = PlanWrite(clusters, authority.guard, FakeClusterSettingsStore())
    val gate = authority.writeGate(clusters, sessions, log, time, SequentialIds())

    val read = authority.readManifest(sessions)
    val prepare = authority.prepareManifest(sessions)
    val preview = PreviewManifest(previewWrite, plan)
    val force = authority.forceManifest(previewWrite, plan)
    val leave = LeaveFieldsToOwners(sessions)
    val removeServerFields = RemoveServerFields(sessions)
    val apply = ApplyManifest(gate, sessions)

    fun manifests(cluster: ClusterId = lab.id): FakeManifestPort = sessions.session(cluster).manifests

    fun writes(cluster: ClusterId = lab.id) = sessions.session(cluster).writes

    suspend fun openWindow(cluster: ClusterId = prod.id) {
        assertIs<OpenWriteWindow.Result.Opened>(authority.openWriteWindow(cluster, verifier.issue(ReauthPurpose.OpenWriteWindow(cluster))))
    }

    /** Makes the fake gateway prepare every document as [prepared] makes it. */
    fun preparesAs(cluster: ClusterId = lab.id, prepared: (ManifestDocument) -> PreparedManifest) {
        manifests(cluster).prepared = { ManifestPreparation.Ready(prepared(it)) }
    }

    companion object {
        const val TEXT = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings\ndata:\n  mode: fast\n"
        val SETTINGS: ObjectRef = ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")

        /** The lab cluster's id: what `ReadManifest` binds a document to there. */
        val LAB: ClusterId = ClusterId("lab")

        fun document(
            target: ObjectRef? = SETTINGS,
            apiVersion: String? = "v1",
            problems: List<ManifestProblem> = emptyList(),
            index: Int = 0,
            text: String = TEXT,
            defaultNamespace: String? = "shop",
            cluster: ClusterId? = LAB,
        ): ManifestDocument {
            val read = ManifestDocument.of(text, defaultNamespace, index, 1..6, apiVersion, target, namespaceFromDefault = true, problems)
            return cluster?.let(read::boundTo) ?: read
        }

        /** [ref] as a manifest names it, with [data] and anything [more] adds. */
        fun tree(
            ref: ObjectRef = SETTINGS,
            apiVersion: String = "v1",
            data: FieldNode.Fields = obj("mode" to text("fast")),
            metadata: List<Pair<String, FieldNode>> = emptyList(),
            vararg more: Pair<String, FieldNode>,
        ): FieldNode.Fields = obj(
            "apiVersion" to text(apiVersion),
            "kind" to text(ref.kind.kind),
            "metadata" to obj(
                *listOfNotNull("name" to text(ref.name), ref.namespace?.let { "namespace" to text(it) }).toTypedArray(),
                *metadata.toTypedArray(),
            ),
            "data" to data,
            *more,
        )

        /** The object as it is on the cluster, read for the diff. */
        fun live(
            ref: ObjectRef = SETTINGS,
            resourceVersion: String = "7",
            content: FieldNode.Fields = tree(ref, metadata = listOf("uid" to text("u-1"), "resourceVersion" to text(resourceVersion))),
            ownership: FieldOwnership = FieldOwnership.NONE,
            truncated: Boolean = false,
        ): EditBase = EditBase.of(ref, "v1", "u-1", resourceVersion, "yaml", content, ownership, truncated = truncated)

        fun prepared(
            document: ManifestDocument,
            live: EditBase? = null,
            content: FieldNode.Fields = tree(metadata = live?.let { listOf("resourceVersion" to text(it.resourceVersion)) }.orEmpty()),
            body: String = "{\"manifest\":${content.hashCode()}}",
            ref: ObjectRef = document.target ?: SETTINGS,
            apiVersion: String = document.apiVersion ?: "v1",
        ): PreparedManifest = PreparedManifest.of(document, apiVersion, ref, live, body, content)
    }
}
