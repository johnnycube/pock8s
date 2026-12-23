package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ManifestSeals
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthProofVerifier
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.RevealFactory
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.IdGenerator
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import io.github.johnnycube.pock8s.domain.usecase.edit.EditFloors
import io.github.johnnycube.pock8s.domain.usecase.edit.OpenEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.PrepareEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.ReadEditConflict
import io.github.johnnycube.pock8s.domain.usecase.edit.RebaseEdit
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.manifest.ForceManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.PrepareManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.ReadManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.SealManifest
import io.github.johnnycube.pock8s.domain.usecase.reveal.OpenSealedReveal
import io.github.johnnycube.pock8s.domain.usecase.reveal.OpenSecretReveal
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealSealedValue
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealSecretValue
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PreviewWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import kotlinx.coroutines.CoroutineScope
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * Marks the test fixture that builds a write authority of its own ([TestWriteAuthority]).
 *
 * `domain-testing` is on the classpath of the debug app too (its demo clusters), so the fixture must not be callable from
 * main code. The marker is internal: no source outside this module can name it, so `@OptIn` does not compile there.
 * Suppressing the error does: a plain suppression of the opt-in usage error on the call compiles, since the compiler's
 * check of suppressed errors, which the root build file makes an error, backs only the visibility errors (M4-5 design 2,
 * E1). Only the domain's suppression scan (`noModuleSuppressesTheVisibilityChecks`) stops it. Only the compiler flag opts in, and the root build file sets it for
 * test compilations alone; `WriteGateArchitectureTest` keeps it out of every other build file.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Builds a second write authority. Test source sets only; main code gets the app's one authority from its graph.",
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.CONSTRUCTOR)
internal annotation class WriteAuthorityFixture

/**
 * A write authority of its own for a test: a [window] with its fixed [verifier], the [guard] on it that reads profiles
 * from [clusters], the [openWriteWindow] of the window, and the gate and the dry run on the guard. Main code cannot build
 * any of them: their constructors are private, and the app's graph builds its one authority. Each instance is a second
 * authority to every other one, so a ticket of one is refused by a port bound to another ([WriteTicket.claim]).
 *
 * The gate and the dry run take a repository of their own, as the app's do; a test passes [clusters], or another one to
 * show that a gate's repository changes nothing about what the guard allows.
 */
@WriteAuthorityFixture
class TestWriteAuthority(
    time: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    val verifier: ReauthProofVerifier = FakeReauthProofVerifier(),
    sha256: Sha256 = FakeSha256,
    val clusters: ClusterRepository = FakeClusterRepository(),
    windowDuration: Duration = WriteWindow.DEFAULT_DURATION,
    permitLifetime: Duration = ActionGuard.DEFAULT_PERMIT_LIFETIME,
    revealDuration: Duration = SecretReveals.DEFAULT_DURATION,
    /** Where the reveal authority's watchers run (they wipe values at the lock and the timeout); none by default. */
    revealScope: CoroutineScope? = null,
) {
    val window: WriteWindow = WriteWindow.forTests(verifier, time, windowDuration)
    val guard: ActionGuard = ActionGuard.forTests(window, clusters, sha256, time, permitLifetime)
    val openWriteWindow: OpenWriteWindow = OpenWriteWindow.forTests(window)

    /** Locks the app as `LockApp` does on this authority's [window], with no session, forward or vault of the test's own. */
    suspend fun lockApp() =
        LockApp(FakeClusterSessions(), FakeConnectionPool(), FakeCredentialVault(), idlePortForwards(), window, FakeTokenRefreshes())()

    /**
     * The reveal authority of this window (M4-12): its grants are refused by a gateway bound to any other, the app's
     * included. A fake gateway takes them when its `reveals` is this.
     */
    val secretReveals: SecretReveals = SecretReveals.forTests(window, clusters, time, revealDuration, revealScope)
    val openSecretReveal: OpenSecretReveal = OpenSecretReveal.forTests(secretReveals)

    /**
     * What the read gateway makes revealed values with: [secretReveals]' own factory, the only one a gateway bound to it
     * accepts (M4-12, review of R1 L5). A factory of no authority is `RevealFactory.forTests()`.
     */
    val reveals: RevealFactory = secretReveals.factoryForTests()

    /** The reveal's read on [sessions], logging to [log], with [secretReveals]: its constructor is private. */
    fun revealSecretValue(sessions: ClusterSessions, log: SecurityLog, clock: Clock): RevealSecretValue =
        RevealSecretValue.forTests(sessions, log, clock, secretReveals)

    /** The opener of a manifest's sealed Secret's reveal (M4-8 A6), on [secretReveals]. */
    val openSealedReveal: OpenSealedReveal = OpenSealedReveal.forTests(secretReveals)

    /** The reveal of a manifest's sealed value, logging to [log], with [secretReveals]: its constructor is private. */
    fun revealSealedValue(log: SecurityLog, clock: Clock): RevealSealedValue = RevealSealedValue.forTests(log, clock, secretReveals)

    /**
     * The authority over a manifest's sealed values (M4-8 A6), on [window]: seals it makes are dropped at the window's
     * lock ([WriteWindow] `locked`, through `LockApp`). Its watchers run on the reveal's scope; with none, a seal is only checked.
     */
    val manifestSeals: ManifestSeals = ManifestSeals.forTests(window, revealScope)

    /** What the read gateway seals a manifest's values with: [manifestSeals]' own factory. */
    val seals: SealFactory = manifestSeals.factoryForTests()

    /** The sealing of a manifest's text on [sessions] with [manifestSeals]: its constructor is private. */
    fun sealManifest(sessions: ClusterSessions): SealManifest = SealManifest.forTests(sessions, manifestSeals)

    /** What the read gateway makes edits with, for a fake gateway and a test's own bases and edits (M4-1). */
    val edits: EditFactory = EditFactory.forTests()

    /** The floors of the edit use cases of this authority (M4-1 review L1). */
    val editFloors: EditFloors = EditFloors.forTests()

    /** The edit use cases on [sessions] with this authority's [editFloors]: their constructors are private (N1). */
    fun openEdit(sessions: ClusterSessions): OpenEdit = OpenEdit.forTests(sessions, editFloors)

    fun prepareEdit(sessions: ClusterSessions): PrepareEdit = PrepareEdit.forTests(sessions)

    fun readEditConflict(sessions: ClusterSessions): ReadEditConflict = ReadEditConflict.forTests(sessions)

    fun rebaseEdit(sessions: ClusterSessions): RebaseEdit = RebaseEdit.forTests(sessions, editFloors)

    /** The manifest use cases whose constructors are private (M4-8): on [sessions], or on this authority's dry run. */
    fun readManifest(sessions: ClusterSessions): ReadManifest = ReadManifest.forTests(sessions, manifestSeals)

    fun prepareManifest(sessions: ClusterSessions): PrepareManifest = PrepareManifest.forTests(sessions, manifestSeals)

    fun forceManifest(preview: PreviewWrite, plan: PlanWrite): ForceManifest = ForceManifest.forTests(preview, plan)

    fun writeGate(
        clusters: ClusterRepository,
        sessions: ClusterSessions,
        log: ActionLogStore,
        clock: Clock,
        ids: IdGenerator,
    ): WriteGate = WriteGate.forTests(clusters, sessions, guard, log, clock, ids)

    fun previewWrite(
        clusters: ClusterRepository,
        sessions: ClusterSessions,
        log: ActionLogStore,
        clock: Clock,
        ids: IdGenerator,
    ): PreviewWrite = PreviewWrite.forTests(clusters, sessions, guard, log, clock, ids)

    /**
     * A ticket straight from [guard], without a permit, a confirmation or a window: the shape of the forged ticket the
     * review of 9 December 2026 sent. A port of this authority sends it; a port of any other refuses it. Its server is the
     * one [clusters] holds for [cluster], as the guard reads it; for a cluster it does not know, none is admitted.
     */
    suspend fun ticket(cluster: ClusterId, request: ActionRequest, dryRun: Boolean = false): WriteTicket =
        guard.ticketForTests(cluster, request, dryRun)
}
