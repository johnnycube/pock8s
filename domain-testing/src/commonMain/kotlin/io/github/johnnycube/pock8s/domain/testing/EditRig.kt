package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.edit.ApplyEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.PreviewEdit
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow

/**
 * The edit use cases as the app's graph wires them, on fake sessions of a lab cluster (open, no window) and a
 * production one (behind its write window), with one write authority: for the tests of the screens and the
 * confirmation sheet. The gateway's edit port is [FakeEditPort] per session ([edits]); what reaches the cluster is in
 * [writes]. Every dry run goes through the guard, which gives the real receipt. A second write authority, like
 * [TestWriteAuthority]: test compilations only.
 */
@WriteAuthorityFixture
class EditRig(val time: TestTime = TestTime()) {
    val verifier: FakeReauthProofVerifier = FakeReauthProofVerifier()
    val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    val clusters: FakeClusterRepository = FakeClusterRepository(listOf(lab, prod))
    val authority: TestWriteAuthority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    val sessions: FakeClusterSessions = FakeClusterSessions(time)
    val log: FakeActionLogStore = FakeActionLogStore()

    val openEdit = authority.openEdit(sessions)
    val prepareEdit = authority.prepareEdit(sessions)
    val previewEdit: PreviewEdit = PreviewEdit(
        authority.previewWrite(clusters, sessions, log, time, SequentialIds()),
        PlanWrite(clusters, authority.guard, FakeClusterSettingsStore()),
        authority.editFloors,
    )
    val applyEdit: ApplyEdit = ApplyEdit(authority.writeGate(clusters, sessions, log, time, SequentialIds()))
    val readEditConflict = authority.readEditConflict(sessions)
    val rebaseEdit = authority.rebaseEdit(sessions)
    val observeClusters: ObserveClusters = ObserveClusters(clusters)

    /** What the user's biometric prompt answers: a proof by default; set to cancel or fail it. */
    var reauth: suspend (ReauthPurpose) -> Outcome<ReauthProof> =
        { purpose -> Outcome.Success(verifier.issue(purpose)) }

    val requestWriteWindow: RequestWriteWindow = RequestWriteWindow(clusters, { purpose -> reauth(purpose) }, authority.openWriteWindow)

    fun edits(cluster: ClusterId = lab.id): FakeEditPort = sessions.session(cluster).edits

    fun writes(cluster: ClusterId = lab.id): FakeWritePort = sessions.session(cluster).writes

    /** Opens [cluster]'s write window, as the biometric prompt would. */
    suspend fun openWindow(cluster: ClusterId = prod.id) {
        val opened = authority.openWriteWindow(cluster, verifier.issue(ReauthPurpose.OpenWriteWindow(cluster)))
        check(opened is OpenWriteWindow.Result.Opened) { "the window did not open: $opened" }
    }
}
