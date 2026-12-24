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
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * Stands in for the biometric adapter: redeems only proofs it issued, once, for the purpose they were issued for, and
 * not after [revokeAll], which is the contract of [ReauthProofVerifier]. Tests get a proof with [issue] after seeing
 * `RequiresReauth`; its age counts on [time].
 */
class FakeReauthProofVerifier(private val time: TimeSource.WithComparableMarks = TimeSource.Monotonic) : ReauthProofVerifier {
    private class IssuedProof(override val purpose: ReauthPurpose, val issuedAt: ComparableTimeMark) : ReauthProof

    private val issued = mutableListOf<IssuedProof>()
    val redeemed: MutableList<ReauthPurpose> = mutableListOf()

    /** How often [revokeAll] ran: each lock and trip to the background of a window on this verifier. */
    var revocations: Int = 0
        private set

    fun issue(purpose: ReauthPurpose): ReauthProof = IssuedProof(purpose, time.markNow()).also { issued += it }

    override suspend fun redeem(proof: ReauthProof, purpose: ReauthPurpose): Boolean {
        val held = issued.firstOrNull { it === proof } ?: return false
        if (held.purpose != purpose) return false
        issued.remove(held)
        redeemed += purpose
        return true
    }

    override fun ageOf(proof: ReauthProof): Duration? = issued.firstOrNull { it === proof }?.issuedAt?.elapsedNow()

    override fun revokeAll() {
        revocations++
        issued.clear()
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

    /** Why the prompt does not pass, when it is not a cancel. */
    var failure: KubeFailure? = null

    override suspend fun authenticate(purpose: ReauthPurpose): Outcome<ReauthProof> {
        asked += purpose
        failure?.let { return Outcome.Failure(it) }
        return if (cancel) Outcome.Failure(KubeFailure.AuthenticationCancelled) else Outcome.Success(verifier.issue(purpose))
    }
}
