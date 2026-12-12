package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.time.Duration

/** Not a hash, but injective, which is all the permit binding needs in a test. */
internal val fakeSha256 = Sha256 { input -> input.copyOf() }

internal val prodCluster = ClusterProfile(ClusterId("prod"), "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
internal val labCluster = ClusterProfile(ClusterId("lab"), "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

/** A shell in the container `api` of the pod `api-1`, as `OpenExecSession` asks for one. */
internal fun execRequest(pod: String = "api-1", container: String = "api", namespace: String = "shop"): ActionRequest =
    ExecRequests.request(ExecTarget(ObjectRef(GroupKind.POD, namespace, pod), container))

/**
 * The guard reads a cluster's profile from its own repository, never from the caller. These tests state a profile at the
 * call, so they store it in the guard's repository first, as a settings change would, then call with the cluster's id.
 */
internal suspend fun ActionGuard.confirm(request: ActionRequest, profile: ClusterProfile, confirmation: Confirmation): ConfirmOutcome =
    confirm(request, stored(profile), confirmation)

internal suspend fun ActionGuard.redeem(permit: GuardPermit, request: ActionRequest, profile: ClusterProfile): Redemption =
    redeem(permit, request, stored(profile))

internal suspend fun ActionGuard.dryRunTicket(request: ActionRequest, profile: ClusterProfile): WriteTicket? =
    dryRunTicket(request, stored(profile))

private suspend fun ActionGuard.stored(profile: ClusterProfile): ClusterId {
    clusters.save(Fixtures.cluster(id = profile.id.value).copy(profile = profile))
    return profile.id
}

/** Opens a window as [OpenWriteWindow] does after a good proof, with no lock in between. */
internal fun WriteWindow.openNow(cluster: ClusterId): OpenWindow = checkNotNull(open(cluster, lockEpoch))

/** A proof the fake verifier issued. Features cannot build one the verifier accepts. */
internal class FakeProof(override val purpose: ReauthPurpose) : ReauthProof

/** A proof a feature forged by implementing the interface itself. */
internal class ForgedProof(override val purpose: ReauthPurpose) : ReauthProof

/** Stands in for the biometric adapter: accepts only proofs it issued, once, for the purpose they were issued for. */
internal class FakeVerifier : ReauthProofVerifier {
    private val issued = mutableListOf<ReauthProof>()
    val redeemed = mutableListOf<ReauthPurpose>()

    fun issue(purpose: ReauthPurpose): ReauthProof = FakeProof(purpose).also { issued += it }

    override suspend fun redeem(proof: ReauthProof, purpose: ReauthPurpose): Boolean {
        val known = issued.any { it === proof }
        if (!known || proof.purpose != purpose) return false
        issued.removeAll { it === proof }
        redeemed += purpose
        return true
    }

    override fun ageOf(proof: ReauthProof): Duration? = if (issued.any { it === proof }) Duration.ZERO else null

    override fun revokeAll() {
        issued.clear()
    }
}

internal class FakeAuditLog : SecurityAuditLog {
    val entries = mutableListOf<Pair<ClusterId, SecuritySettingChange>>()

    override suspend fun record(cluster: ClusterId, change: SecuritySettingChange) {
        entries += cluster to change
    }
}
