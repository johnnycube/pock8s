package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.ReauthProofVerifier
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.SecurityAuditLog
import io.github.johnnycube.pock8s.domain.guard.SecuritySettingChange
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome

/**
 * Stands in for the biometric adapter: redeems only proofs it issued, once, for the purpose they were issued for, which
 * is the contract of [ReauthProofVerifier]. Tests get a proof with [issue] after seeing `RequiresReauth`.
 */
class FakeReauthProofVerifier : ReauthProofVerifier {
    private class IssuedProof(override val purpose: ReauthPurpose) : ReauthProof

    private val issued = mutableListOf<ReauthProof>()
    val redeemed: MutableList<ReauthPurpose> = mutableListOf()

    fun issue(purpose: ReauthPurpose): ReauthProof = IssuedProof(purpose).also { issued += it }

    override suspend fun redeem(proof: ReauthProof, purpose: ReauthPurpose): Boolean {
        if (issued.none { it === proof } || proof.purpose != purpose) return false
        issued.remove(proof)
        redeemed += purpose
        return true
    }
}

class FakeSecurityAuditLog : SecurityAuditLog {
    val entries: MutableList<Pair<ClusterId, SecuritySettingChange>> = mutableListOf()

    override suspend fun record(cluster: ClusterId, change: SecuritySettingChange) {
        entries += cluster to change
    }
}

/**
 * Not SHA-256: a deterministic stand-in so the domain tests run without a crypto library. Different inputs give
 * different outputs for any realistic test input, which is all the settings diff needs.
 */
object FakeSha256 : Sha256 {
    override fun digest(input: ByteArray): ByteArray {
        var hash = 1469598103934665603L
        for (byte in input) hash = (hash xor (byte.toLong() and 0xff)) * 1099511628211L
        return ByteArray(32) { index -> (hash ushr ((index % 8) * 8)).toByte() }
    }
}

/** The biometric prompt: issues a proof through [verifier] for the purpose asked, or fails as cancelled. */
class FakeReauthPrompt(private val verifier: FakeReauthProofVerifier) : ReauthPrompt {
    val asked: MutableList<ReauthPurpose> = mutableListOf()
    var cancel: Boolean = false

    override suspend fun authenticate(purpose: ReauthPurpose): Outcome<ReauthProof> {
        asked += purpose
        return if (cancel) Outcome.Failure(KubeFailure.AuthenticationCancelled) else Outcome.Success(verifier.issue(purpose))
    }
}
