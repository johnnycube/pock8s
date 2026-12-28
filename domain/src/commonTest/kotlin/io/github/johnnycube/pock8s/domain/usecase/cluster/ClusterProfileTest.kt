package io.github.johnnycube.pock8s.domain.usecase.cluster

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeReauthPrompt
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RenameClusterTest {
    private val clusters = FakeClusterRepository(listOf(Fixtures.cluster(), Fixtures.cluster(id = "prod", name = "prod-eu", code = "PRD")))
    private val rename = RenameCluster(clusters)

    @Test
    fun renamesAndRecodesTrimmed() = runTest {
        assertEquals(Outcome.Success(Unit), rename(ClusterId("lab"), "  basement ", "BSM"))
        assertEquals("basement", clusters[ClusterId("lab")]?.name)
        assertEquals("BSM", clusters[ClusterId("lab")]?.profile?.code)
    }

    @Test
    fun refusesBlankDuplicateAndInvalidCode() = runTest {
        assertEquals(KubeFailure.PolicyViolation(listOf(ClusterViolation.BLANK_NAME)), rename(ClusterId("lab"), " ", "LAB").failureOrNull())
        assertEquals(
            KubeFailure.PolicyViolation(listOf(ClusterViolation.DUPLICATE_NAME)),
            rename(ClusterId("lab"), "PROD-EU", "LAB").failureOrNull(),
        )
        assertEquals(
            KubeFailure.PolicyViolation(listOf(ClusterViolation.INVALID_CODE)),
            rename(ClusterId("lab"), "lab", "x").failureOrNull(),
        )
        assertEquals("homelab", clusters[ClusterId("lab")]?.name)
    }

    @Test
    fun keepingItsOwnNameIsNoDuplicate() = runTest {
        assertEquals(Outcome.Success(Unit), rename(ClusterId("lab"), "HomeLab", "LAB"))
    }

    @Test
    fun theDemoKeepsItsNameAndCode() = runTest {
        val demo = Fixtures.cluster(id = ClusterId.DEMO.value, name = "demo", code = "DEMO")
        clusters.save(demo)
        assertIs<KubeFailure.Unexpected>(rename(demo.id, "production", "PRD").failureOrNull())
        assertEquals(demo, clusters[demo.id])
    }

    /** Also while there is no demo. A cluster that has had its name or code for long can still change the other one. */
    @Test
    fun noOtherClusterGetsTheNameOrTheCodeOfTheDemo() = runTest {
        val lab = ClusterId("lab")
        val name = ClusterViolation.NAME_OF_THE_DEMO
        val code = ClusterViolation.CODE_OF_THE_DEMO
        mapOf(
            ("demo" to "LAB") to listOf(name),
            (" Demo " to "LAB") to listOf(name),
            ("homelab" to "DEMO") to listOf(code),
            ("homelab" to " DEMO ") to listOf(code),
            ("demo" to "DEMO") to listOf(name, code),
        ).forEach { (names, violations) ->
            assertEquals(KubeFailure.PolicyViolation(violations), rename(lab, names.first, names.second).failureOrNull(), "$names")
        }
        assertEquals("homelab" to "LAB", clusters[lab]?.profile?.let { it.name to it.code })
        for ((name, code) in listOf("demo-2" to "DEM", "my demo" to "DEM2")) assertEquals(Outcome.Success(Unit), rename(lab, name, code))
        val old = Fixtures.cluster(id = "old", name = "demo", code = "DEMO")
        clusters.save(old)
        assertEquals(KubeFailure.PolicyViolation(listOf(name)), rename(old.id, "Demo", "DEMO").failureOrNull())
        assertEquals(Outcome.Success(Unit), rename(old.id, "demo", "OLD"))
        assertEquals(Outcome.Success(Unit), rename(old.id, "old", "OLD"))
    }
}

class ObserveClusterIdentityTest {
    private val identity = OidcIdentity(IdentityId("i1"), "https://login.example.com/realms/ops", "kubernetes", listOf("openid"))
    private val lab = Fixtures.cluster(auth = AuthRef.Oidc(identity.id))
    private val clusters = FakeClusterRepository(listOf(lab, Fixtures.cluster(id = "b", name = "b", auth = AuthRef.Oidc(identity.id))))
    private val identities = FakeIdentityRepository(listOf(identity))
    private val consent = FakeIdentityConsentStore()
    private val oidc = FakeOidcLogin()
    private val observe = ObserveClusterIdentity(clusters, identities, consent, oidc)

    @Test
    fun namesTheIdentityTheServerAndTheOtherClustersAndFollowsTheSession() = runTest {
        observe(lab.id).test {
            val first = assertNotNull(awaitItem())
            assertEquals("login.example.com", first.issuerHost)
            assertEquals(lab.endpoint.origin, first.server)
            assertEquals(1, first.otherClusters)
            assertFalse(first.serverAllowed)
            assertEquals(IdentitySession.LoggedOut, first.session)

            oidc.sessionOf(identity.id).value = IdentitySession.Active(null, account = "ada@example.com")
            assertEquals(IdentitySession.Active(null, "ada@example.com"), awaitItem()?.session)
        }
    }

    @Test
    fun aGrantedServerIsAllowed() = runTest {
        consent.allow(identity.id, ServerBinding(lab.endpoint.origin))
        observe(lab.id).test {
            assertTrue(assertNotNull(awaitItem()).serverAllowed)
        }
    }

    @Test
    fun aTokenClusterHasNoIdentity() = runTest {
        clusters.save(Fixtures.cluster(id = "tok", name = "tok"))
        observe(ClusterId("tok")).test { assertNull(awaitItem()) }
    }
}

class ReauthenticateTest {
    @Test
    fun asksThePromptForExactlyThatPurpose() = runTest {
        val verifier = FakeReauthProofVerifier()
        val prompt = FakeReauthPrompt(verifier)
        val purpose = ReauthPurpose.OpenWriteWindow(ClusterId("lab"))
        val proof = assertNotNull(Reauthenticate(prompt)(purpose).getOrNull())
        assertEquals(listOf<ReauthPurpose>(purpose), prompt.asked)
        assertTrue(verifier.redeem(proof, purpose))
    }

    @Test
    fun aCancelledPromptIsAFailure() = runTest {
        val prompt = FakeReauthPrompt(FakeReauthProofVerifier()).apply { cancel = true }
        assertEquals(
            KubeFailure.AuthenticationCancelled,
            Reauthenticate(prompt)(ReauthPurpose.OpenWriteWindow(ClusterId("x"))).failureOrNull(),
        )
    }
}

class ObserveVaultStateTest {
    @Test
    fun followsTheVault() = runTest {
        val vault = FakeCredentialVault()
        val observe = ObserveVaultState(vault)
        assertEquals(VaultState.Unlocked, observe().value)
        vault.lock()
        assertEquals(VaultState.Locked, observe().value)
    }
}
