package io.github.johnnycube.pock8s.domain.usecase.edit

import io.github.johnnycube.pock8s.domain.edit.deployment
import io.github.johnnycube.pock8s.domain.edit.deploymentKeys
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwnership
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PreparedEdit
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeEditPort
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import kotlin.test.assertIs

/** One authority, one lab and one production cluster, and the edit use cases on them, as the app's graph wires them. */
internal class EditHarness {
    val time = TestTime()
    val verifier = FakeReauthProofVerifier()
    val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    val clusters = FakeClusterRepository(listOf(lab, prod))
    val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    val sessions = FakeClusterSessions(time)
    val log = FakeActionLogStore()
    private val previewWrite = authority.previewWrite(clusters, sessions, log, time, SequentialIds())
    val gate = authority.writeGate(clusters, sessions, log, time, SequentialIds())

    val open = authority.openEdit(sessions)
    val prepare = authority.prepareEdit(sessions)
    val preview = PreviewEdit(previewWrite, PlanWrite(clusters, authority.guard, FakeClusterSettingsStore()), authority.editFloors)
    val apply = ApplyEdit(gate)
    val readConflict = authority.readEditConflict(sessions)
    val rebase = authority.rebaseEdit(sessions)

    fun edits(cluster: ClusterId = lab.id): FakeEditPort = sessions.session(cluster).edits

    fun writes(cluster: ClusterId = lab.id) = sessions.session(cluster).writes

    suspend fun openWindow(cluster: ClusterId = prod.id) {
        assertIs<OpenWriteWindow.Result.Opened>(authority.openWriteWindow(cluster, verifier.issue(ReauthPurpose.OpenWriteWindow(cluster))))
    }

    /** [content] as the gateway would prepare it from a text: the body stands for its canonical JSON. */
    fun prepared(base: EditBase, content: FieldNode.Fields, body: String = "{\"edited\":${content.hashCode()}}"): PreparedEdit =
        PreparedEdit.of(base, body, content)

    /** Makes the fake gateway prepare every text as [content]. */
    fun preparesAs(content: FieldNode.Fields, cluster: ClusterId = lab.id, body: String = "{\"edited\":${content.hashCode()}}") {
        edits(cluster).prepared = { base, _ -> EditPreparation.Ready(prepared(base, content, body)) }
    }

    companion object {
        val WEB: ObjectRef = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")

        fun base(
            content: FieldNode.Fields = deployment(),
            resourceVersion: String = "100",
            uid: String = "u-1",
            ownership: FieldOwnership = FieldOwnership.NONE,
            ref: ObjectRef = WEB,
            truncated: Boolean = false,
        ): EditBase = EditBase.of(
            ref, "apps/v1", uid, resourceVersion, text = "yaml of $resourceVersion", content = content, ownership = ownership,
            listKeys = deploymentKeys, statusSubresource = true, truncated = truncated,
        )
    }
}
