package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.WritePolicy

/**
 * The settings of one cluster that the guard rails rest on.
 *
 * A guard-side snapshot, not the stored model: the caller maps its profile into it before and after an
 * edit, and the guard compares the two. Diffing whole snapshots means a new field cannot be changed
 * without the guard seeing it, once it is added here.
 */
data class SecuritySettings(
    val environment: Environment,
    val writePolicy: WritePolicy,
    /** `insecure-skip-tls-verify` or a plain `http://` server, opted into per cluster. */
    val insecureTls: Boolean,
    val server: String,
    /** SHA-256 fingerprint of the CA the cluster's kubeconfig supplies, if any. */
    val caFingerprint: String?,
    /** SHA-256 of the pinned CA public key, if any. */
    val pinnedSpki: String?,
)

sealed interface SecuritySettingChange {
    data class EnvironmentChange(val from: Environment, val to: Environment) : SecuritySettingChange

    data class WritePolicyChange(val from: WritePolicy, val to: WritePolicy) : SecuritySettingChange

    data class InsecureTlsChange(val enabled: Boolean) : SecuritySettingChange

    data class ServerChange(val from: String, val to: String) : SecuritySettingChange

    data class CaChange(val from: String?, val to: String?) : SecuritySettingChange

    data class PinChange(val from: String?, val to: String?) : SecuritySettingChange
}

/**
 * Classifies settings changes like actions. Lowering protection removes the guard rails for every later
 * action on the cluster, so it is treated as wide: [RiskTier.T3_DESTRUCTIVE_WIDE] means re-authentication
 * and an entry in the audit log. Raising protection is free.
 */
object SecuritySettingsClassifier {
    fun changes(before: SecuritySettings, after: SecuritySettings): List<SecuritySettingChange> = buildList {
        if (before.environment != after.environment) add(SecuritySettingChange.EnvironmentChange(before.environment, after.environment))
        if (before.writePolicy != after.writePolicy) add(SecuritySettingChange.WritePolicyChange(before.writePolicy, after.writePolicy))
        if (before.insecureTls != after.insecureTls) add(SecuritySettingChange.InsecureTlsChange(after.insecureTls))
        if (before.server != after.server) add(SecuritySettingChange.ServerChange(before.server, after.server))
        if (before.caFingerprint != after.caFingerprint) add(SecuritySettingChange.CaChange(before.caFingerprint, after.caFingerprint))
        if (before.pinnedSpki != after.pinnedSpki) add(SecuritySettingChange.PinChange(before.pinnedSpki, after.pinnedSpki))
    }

    fun tier(change: SecuritySettingChange): RiskTier = if (lowersProtection(change)) RiskTier.T3_DESTRUCTIVE_WIDE else RiskTier.T0_READ

    private fun lowersProtection(change: SecuritySettingChange): Boolean = when (change) {
        is SecuritySettingChange.EnvironmentChange -> strictness(change.to) < strictness(change.from)
        is SecuritySettingChange.WritePolicyChange -> change.from == WritePolicy.WRITE_WINDOW && change.to == WritePolicy.OPEN
        is SecuritySettingChange.InsecureTlsChange -> change.enabled
        // A new server, CA or pin can point the stored credentials at someone else, whichever way it changes.
        is SecuritySettingChange.ServerChange, is SecuritySettingChange.CaChange, is SecuritySettingChange.PinChange -> true
    }

    private fun strictness(environment: Environment): Int = when (environment) {
        Environment.PRODUCTION -> 3
        Environment.STAGING -> 2
        Environment.DEVELOPMENT -> 1
        Environment.LAB -> 0
    }
}

/** Append-only record of security relevant settings changes. Implemented next to the local action log. */
fun interface SecurityAuditLog {
    suspend fun record(cluster: ClusterId, change: SecuritySettingChange)
}

sealed interface SettingsDecision {
    /** Save the new settings. Changes that needed a proof are already logged. */
    data class Allowed(val changes: List<SecuritySettingChange>) : SettingsDecision

    /** Prompt for re-authentication for [purpose], then call again with the proof. */
    data class RequiresReauth(val purpose: ReauthPurpose.ChangeSecuritySettings) : SettingsDecision

    /** The proof was forged, used, stale or issued for other changes. */
    data object ProofRejected : SettingsDecision

    /** No proof makes this allowed. */
    data class Forbidden(val reason: String) : SettingsDecision
}

/**
 * Authorises an edit of the settings in [SecuritySettings]. Settings screens call it before they save.
 *
 * Production never runs with insecure TLS: not by enabling it on production, and not by promoting an
 * insecure cluster to production.
 */
class AuthorizeSecuritySettings(private val verifier: ReauthProofVerifier, private val audit: SecurityAuditLog) {
    suspend operator fun invoke(
        cluster: ClusterId,
        before: SecuritySettings,
        after: SecuritySettings,
        proof: ReauthProof?,
    ): SettingsDecision {
        if (after.environment == Environment.PRODUCTION && after.insecureTls) {
            return SettingsDecision.Forbidden("A production cluster never skips TLS verification")
        }
        val changes = SecuritySettingsClassifier.changes(before, after)
        val sensitive = changes.filter { SecuritySettingsClassifier.tier(it) != RiskTier.T0_READ }
        if (sensitive.isEmpty()) return SettingsDecision.Allowed(changes)

        val purpose = ReauthPurpose.ChangeSecuritySettings(cluster, sensitive)
        if (proof == null) return SettingsDecision.RequiresReauth(purpose)
        if (!verifier.redeem(proof, purpose)) return SettingsDecision.ProofRejected
        // Logged before the caller saves: a change that cannot be logged must not happen.
        sensitive.forEach { audit.record(cluster, it) }
        return SettingsDecision.Allowed(changes)
    }
}
