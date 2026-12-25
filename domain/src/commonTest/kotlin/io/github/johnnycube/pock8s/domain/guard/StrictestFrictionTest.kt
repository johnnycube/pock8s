package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.TestTimeSource

/**
 * A write gets the strictest friction of every registration of its server: the write channel binds a write to the
 * confirmed server, not to the credentials, so a read-only registration marked lab next to a production admin one of
 * the same API server must not be a weaker way to write.
 */
class StrictestFrictionTest {
    private val time = TestTimeSource()
    private val authority = TestWriteAuthority(time, sha256 = fakeSha256)
    private val guard = authority.guard
    private val scale = ActionRequest(ActionVerb.SCALE, GroupKind("apps", "Deployment"), "shop", listOf("api"), replicas = 3)

    private val admin = ClusterId("prod-admin")
    private val view = ClusterId("prod-view")

    private suspend fun register(
        id: ClusterId,
        server: String,
        environment: Environment,
        writePolicy: WritePolicy,
        tls: TlsMode = TlsMode.Verified(TrustRoots.System),
    ) {
        authority.clusters.save(
            Fixtures.cluster(
                id = id.value,
                environment = environment,
                writePolicy = writePolicy,
                endpoint = Fixtures.endpoint(server, tls),
            ),
        )
    }

    private suspend fun twoRegistrationsOfOneServer() {
        register(admin, "https://api.example.com:6443", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
        // The same server written differently, with a CA of its own: still the same server.
        register(
            view,
            "https://API.example.com:6443/",
            Environment.LAB,
            WritePolicy.OPEN,
            TlsMode.Verified(TrustRoots.CustomCa("-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n")),
        )
    }

    @Test
    fun aLabRegistrationOfAProductionServerNeedsProductionFrictionAndItsWindow() = runTest {
        twoRegistrationsOfOneServer()
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(scale, view))
        assertEquals(ConfirmOutcome.RequiresWriteWindow, guard.confirm(scale, view, Confirmation.Implicit()))
        // The admin registration's window opens nothing for the view: the window is the one written through.
        authority.window.openNow(admin)
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(scale, view))
        authority.window.openNow(view)
        assertEquals(GuardDecision.Proceed(RiskTier.T1_REVERSIBLE, Friction.ConfirmSheet(holdToConfirm = true)), guard.decide(scale, view))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(scale, view, Confirmation.Implicit()))
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(scale, view, Confirmation.Sheet(held = false)))
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(scale, view, Confirmation.Sheet(held = true))).permit
        val granted = assertIs<Redemption.Granted>(guard.redeem(permit, scale, view))
        assertEquals(view, granted.ticket.cluster)
    }

    @Test
    fun theProductionRegistrationKeepsItsOwnFriction() = runTest {
        twoRegistrationsOfOneServer()
        authority.window.openNow(admin)
        assertEquals(GuardDecision.Proceed(RiskTier.T1_REVERSIBLE, Friction.ConfirmSheet(holdToConfirm = true)), guard.decide(scale, admin))
    }

    @Test
    fun aRegistrationOfAnotherServerKeepsItsOwnFriction() = runTest {
        register(admin, "https://api.example.com:6443", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
        // Another port, another base path: other servers.
        register(view, "https://api.example.com:6444", Environment.LAB, WritePolicy.OPEN)
        register(ClusterId("rancher"), "https://api.example.com:6443/k8s/clusters/c-1", Environment.LAB, WritePolicy.OPEN)
        assertEquals(GuardDecision.Proceed(RiskTier.T1_REVERSIBLE, Friction.UndoSnackbar), guard.decide(scale, view))
        assertEquals(GuardDecision.Proceed(RiskTier.T1_REVERSIBLE, Friction.UndoSnackbar), guard.decide(scale, ClusterId("rancher")))
    }

    @Test
    fun aShellCountsAsAWriteIfItDoesOnAnyRegistrationOfTheServer() = runTest {
        register(admin, "https://api.example.com:6443", Environment.STAGING, WritePolicy.OPEN)
        register(view, "https://api.example.com:6443", Environment.LAB, WritePolicy.OPEN)
        authority.clusters.save(
            checkNotNull(authority.clusters.find(view)).let {
                it.copy(profile = it.profile.copy(execCountsAsWrite = false))
            },
        )
        val shell = execRequest()
        // On its own, the view's shell would be a read (T0); its sibling counts a shell as a write.
        assertIs<GuardDecision.Proceed>(guard.decide(shell, view)).also { assertEquals(RiskTier.T1_REVERSIBLE, it.tier) }
    }

    @Test
    fun aStricterRegistrationAddedAfterTheConfirmationRefusesTheRedemption() = runTest {
        register(view, "https://api.example.com:6443", Environment.LAB, WritePolicy.OPEN)
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(scale, view, Confirmation.Implicit())).permit
        register(admin, "https://api.example.com:6443", Environment.PRODUCTION, WritePolicy.OPEN)
        assertEquals(Redemption.Refused(Redemption.Reason.RISK_CHANGED), guard.redeem(permit, scale, view))
    }

    @Test
    fun aDryRunNeedsTheStrictestWindowToo() = runTest {
        twoRegistrationsOfOneServer()
        assertEquals(null, guard.dryRunTicket(scale, view))
        authority.window.openNow(view)
        assertEquals(true, guard.dryRunTicket(scale, view)?.dryRun)
    }

    @Test
    fun thePlanNamesTheRegistrationAndAsksForTheStrictestFriction() = runTest {
        twoRegistrationsOfOneServer()
        val plan = PlanWrite(authority.clusters, guard, FakeClusterSettingsStore())
        val needs = assertIs<WritePlan.NeedsWriteWindow>(plan(view, scale))
        assertEquals(Environment.LAB, needs.cluster.environment)
        assertEquals(view, needs.cluster.id)
        authority.window.openNow(view)
        val ready = assertIs<WritePlan.Ready>(plan(view, scale))
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true), ready.friction)
    }
}
