package io.github.johnnycube.pock8s.domain.guard

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.WritePolicy

/**
 * The settings of one cluster that the guard rails rest on.
 *
 * A guard-side snapshot, not the stored model: [of] maps a [ClusterConfig] into it before and after an
 * edit, and the guard compares the two. Diffing whole snapshots means a new field cannot be changed
 * without the guard seeing it, once it is added here and in [of].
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
    /** `tls-server-name`: the name the certificate is verified against. Changing it changes whom we trust. */
    val serverName: String? = null,
    /** Exec and port-forward need the write window and a confirmation. Turning it off lowers protection. */
    val execCountsAsWrite: Boolean = true,
) {
    companion object {
        /**
         * The settings of [config]. [caFingerprint] is the SHA-256 of the stored PEM bundle, so any edit of the custom
         * CA shows up as a change without the PEM itself entering the audit log.
         */
        fun of(config: ClusterConfig, sha256: Sha256): SecuritySettings {
            val tls = config.endpoint.tls
            val customCa = ((tls as? TlsMode.Verified)?.roots as? TrustRoots.CustomCa)?.pemBundle
            return SecuritySettings(
                environment = config.profile.environment,
                writePolicy = config.profile.writePolicy,
                insecureTls = tls.isInsecure,
                server = config.endpoint.server.url,
                caFingerprint = customCa?.let { pem ->
                    sha256.digest(pem.encodeToByteArray()).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                },
                pinnedSpki = config.endpoint.pin?.sha256Hex,
                serverName = (tls as? TlsMode.Verified)?.serverName,
                execCountsAsWrite = config.profile.execCountsAsWrite,
            )
        }
    }
}

sealed interface SecuritySettingChange {
    data class EnvironmentChange(val from: Environment, val to: Environment) : SecuritySettingChange

    data class WritePolicyChange(val from: WritePolicy, val to: WritePolicy) : SecuritySettingChange

    data class InsecureTlsChange(val enabled: Boolean) : SecuritySettingChange

    data class ServerChange(val from: String, val to: String) : SecuritySettingChange

    data class CaChange(val from: String?, val to: String?) : SecuritySettingChange

    data class PinChange(val from: String?, val to: String?) : SecuritySettingChange

    data class ServerNameChange(val from: String?, val to: String?) : SecuritySettingChange

    /** Whether exec and port-forward count as writes on the cluster. */
    data class ExecPolicyChange(val countsAsWrite: Boolean) : SecuritySettingChange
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
        if (before.serverName != after.serverName) add(SecuritySettingChange.ServerNameChange(before.serverName, after.serverName))
        if (before.execCountsAsWrite != after.execCountsAsWrite) add(SecuritySettingChange.ExecPolicyChange(after.execCountsAsWrite))
    }

    fun tier(change: SecuritySettingChange): RiskTier = if (lowersProtection(change)) RiskTier.T3_DESTRUCTIVE_WIDE else RiskTier.T0_READ

    private fun lowersProtection(change: SecuritySettingChange): Boolean = when (change) {
        is SecuritySettingChange.EnvironmentChange -> strictness(change.to) < strictness(change.from)
        is SecuritySettingChange.WritePolicyChange -> change.from == WritePolicy.WRITE_WINDOW && change.to == WritePolicy.OPEN
        is SecuritySettingChange.InsecureTlsChange -> change.enabled
        is SecuritySettingChange.ExecPolicyChange -> !change.countsAsWrite
        // A new server, CA or pin can point the stored credentials at someone else, whichever way it changes.
        is SecuritySettingChange.ServerChange,
        is SecuritySettingChange.CaChange,
        is SecuritySettingChange.PinChange,
        is SecuritySettingChange.ServerNameChange,
        -> true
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
@Inject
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
