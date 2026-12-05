package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val homelab = SecuritySettings(
    environment = Environment.LAB,
    writePolicy = WritePolicy.WRITE_WINDOW,
    insecureTls = false,
    server = "https://10.0.0.2:6443",
    caFingerprint = "sha256:aa",
    pinnedSpki = "sha256:bb",
)
private val production = homelab.copy(environment = Environment.PRODUCTION)

class SecuritySettingsClassifierTest {
    @Test
    fun listsEveryChangedSetting() {
        val after = homelab.copy(writePolicy = WritePolicy.OPEN, server = "https://10.0.0.3:6443", pinnedSpki = null)
        assertEquals(
            listOf(
                SecuritySettingChange.WritePolicyChange(WritePolicy.WRITE_WINDOW, WritePolicy.OPEN),
                SecuritySettingChange.ServerChange("https://10.0.0.2:6443", "https://10.0.0.3:6443"),
                SecuritySettingChange.PinChange("sha256:bb", null),
            ),
            SecuritySettingsClassifier.changes(homelab, after),
        )
        assertTrue(SecuritySettingsClassifier.changes(homelab, homelab).isEmpty())
    }

    @Test
    fun loweringProtectionNeedsReauthenticationRaisingDoesNot() {
        fun tier(change: SecuritySettingChange) = SecuritySettingsClassifier.tier(change)
        val wide = RiskTier.T3_DESTRUCTIVE_WIDE
        assertEquals(wide, tier(SecuritySettingChange.EnvironmentChange(Environment.PRODUCTION, Environment.STAGING)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(SecuritySettingChange.EnvironmentChange(Environment.DEVELOPMENT, Environment.LAB)))
        assertEquals(RiskTier.T0_READ, tier(SecuritySettingChange.EnvironmentChange(Environment.LAB, Environment.PRODUCTION)))
        assertEquals(wide, tier(SecuritySettingChange.WritePolicyChange(WritePolicy.WRITE_WINDOW, WritePolicy.OPEN)))
        assertEquals(RiskTier.T0_READ, tier(SecuritySettingChange.WritePolicyChange(WritePolicy.OPEN, WritePolicy.WRITE_WINDOW)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(SecuritySettingChange.InsecureTlsChange(enabled = true)))
        assertEquals(RiskTier.T0_READ, tier(SecuritySettingChange.InsecureTlsChange(enabled = false)))
        // Trust anchors change in either direction need re-authentication, as a swapped server can harvest tokens.
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(SecuritySettingChange.ServerChange("a", "b")))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(SecuritySettingChange.CaChange(null, "sha256:cc")))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(SecuritySettingChange.PinChange("sha256:bb", "sha256:dd")))
    }
}

class AuthorizeSecuritySettingsTest {
    private val cluster = ClusterId("lab")
    private val verifier = FakeVerifier()
    private val audit = FakeAuditLog()
    private val authorize = AuthorizeSecuritySettings(verifier, audit)
    private val openPolicy = SecuritySettingChange.WritePolicyChange(WritePolicy.WRITE_WINDOW, WritePolicy.OPEN)

    @Test
    fun raisingProtectionNeedsNoProofAndIsNotLogged() = runTest {
        val decision = authorize(cluster, homelab, production, proof = null)
        val promotion = SecuritySettingChange.EnvironmentChange(Environment.LAB, Environment.PRODUCTION)
        assertEquals(SettingsDecision.Allowed(listOf(promotion)), decision)
        assertTrue(audit.entries.isEmpty())
    }

    @Test
    fun aSettingsDowngradeNeedsAProof() = runTest {
        val after = homelab.copy(writePolicy = WritePolicy.OPEN)
        val needed = assertIs<SettingsDecision.RequiresReauth>(authorize(cluster, homelab, after, proof = null))
        assertEquals(ReauthPurpose.ChangeSecuritySettings(cluster, listOf(openPolicy)), needed.purpose)
        assertTrue(audit.entries.isEmpty())

        assertEquals(SettingsDecision.ProofRejected, authorize(cluster, homelab, after, ForgedProof(needed.purpose)))

        val proof = verifier.issue(needed.purpose)
        assertEquals(SettingsDecision.Allowed(listOf(openPolicy)), authorize(cluster, homelab, after, proof))
        assertEquals(listOf<Pair<ClusterId, SecuritySettingChange>>(cluster to openPolicy), audit.entries)
    }

    @Test
    fun aProofCoversExactlyTheChangesItWasIssuedFor() = runTest {
        val proof = verifier.issue(ReauthPurpose.ChangeSecuritySettings(cluster, listOf(openPolicy)))
        val more = homelab.copy(writePolicy = WritePolicy.OPEN, insecureTls = true)
        assertEquals(SettingsDecision.ProofRejected, authorize(cluster, homelab, more, proof))
        assertTrue(audit.entries.isEmpty())
    }

    @Test
    fun aWindowProofDoesNotChangeSettings() = runTest {
        val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(cluster))
        assertEquals(SettingsDecision.ProofRejected, authorize(cluster, homelab, homelab.copy(writePolicy = WritePolicy.OPEN), proof))
    }

    @Test
    fun productionNeverRunsWithInsecureTls() = runTest {
        val purpose = ReauthPurpose.ChangeSecuritySettings(cluster, listOf(SecuritySettingChange.InsecureTlsChange(true)))
        assertIs<SettingsDecision.Forbidden>(authorize(cluster, production, production.copy(insecureTls = true), verifier.issue(purpose)))
        // Nor can an insecure cluster be promoted to production while it stays insecure.
        val insecureLab = homelab.copy(insecureTls = true)
        assertIs<SettingsDecision.Forbidden>(authorize(cluster, insecureLab, insecureLab.copy(environment = Environment.PRODUCTION), null))
        assertFalse(verifier.redeemed.isNotEmpty())
    }
}
