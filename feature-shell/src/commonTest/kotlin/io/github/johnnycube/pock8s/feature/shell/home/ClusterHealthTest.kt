package io.github.johnnycube.pock8s.feature.shell.home

import io.github.johnnycube.pock8s.domain.model.AttentionItem
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.NodeCount
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.SummaryGap
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

/** What a cluster row of Home says, for every state a cluster can be in (backlog M7-1). Never colour alone: a word each. */
class ClusterHealthTest {
    private val now = Fixtures.Now
    private val lab = ClusterId("lab")

    private fun item(state: HealthState) =
        AttentionItem(lab, ObjectRef(GroupKind.POD, "shop", "api-$state"), HealthVerdict(state, "reason"))

    private fun summary(vararg attention: AttentionItem, gaps: List<SummaryGap> = emptyList()) = ClusterSummary(
        checkedAt = now,
        serverVersion = "v1.34.2",
        latency = 31.milliseconds,
        nodes = NodeCount(3, 3),
        attention = attention.toList(),
        failed = attention.count { it.verdict.state == HealthState.FAILED },
        warnings = attention.count { it.verdict.state == HealthState.WARNING },
        gaps = gaps,
    )

    private val remembered = LastKnownSummary(now - 2.days, "v1.33.0", NodeCount(2, 3), failed = 1, warnings = 0)

    @Test
    fun aClusterNobodyAskedIsNotCheckedAndOneBeingAskedForTheFirstTimeIsChecking() {
        assertEquals(ClusterHealth(HealthState.UNKNOWN, HealthWord.NotChecked), ClusterHealth.of(null))
        assertEquals(
            ClusterHealth(HealthState.PROGRESSING, HealthWord.Checking, checking = true),
            ClusterHealth.of(ClusterStatus(checking = true)),
        )
    }

    @Test
    fun anAnswerCountsWhatItFoundAndShowsItsLatency() {
        val healthy = ClusterHealth.of(ClusterStatus(summary = summary()))
        assertEquals(HealthState.HEALTHY to HealthWord.Healthy, healthy.state to healthy.word)
        assertEquals(31.milliseconds, healthy.latency)
        assertEquals(false, healthy.stale)

        val problems = summary(item(HealthState.FAILED), item(HealthState.WARNING), item(HealthState.PROGRESSING))
        val bad = ClusterHealth.of(ClusterStatus(summary = problems))
        assertEquals(HealthState.FAILED, bad.state)
        assertEquals(HealthWord.Problems(failed = 1, warnings = 1, progressing = 1), bad.word)
    }

    @Test
    fun numbersKeptFromAnEarlierRunAreShownWithTheirAgeAndTheStateTheyHad() {
        val health = ClusterHealth.of(ClusterStatus(lastKnown = remembered))
        assertEquals(HealthState.FAILED, health.state)
        assertEquals(HealthWord.Problems(1, 0), health.word)
        assertTrue(health.stale)
        assertEquals(now - 2.days, health.checkedAt)
        assertNull(health.latency, "a latency of an earlier run says nothing about now")
    }

    @Test
    fun anUnreachableClusterKeepsItsLastKnownNumbersAndMayBeAskedAgain() {
        val health = ClusterHealth.of(ClusterStatus(failure = KubeFailure.Unreachable(), lastKnown = remembered))
        assertEquals(HealthState.UNKNOWN to HealthWord.Unreachable, health.state to health.word)
        assertEquals(remembered, health.numbers)
        assertTrue(health.stale)
        assertNull(health.resolution)
        assertEquals(HealthWord.TimedOut, ClusterHealth.of(ClusterStatus(failure = KubeFailure.Timeout)).word)
    }

    @Test
    fun aLoginAndACertificateAreResolvedByTheUserLocalNetworkAccessInPlace() {
        val login = ClusterHealth.of(ClusterStatus(failure = KubeFailure.LoginRequired(IdentityId("corp"))))
        assertEquals(HealthWord.LoginNeeded to FailureResolution.LOGIN, login.word to login.resolution)

        val rotated = KubeFailure.CaChanged(CaFingerprint("ab".repeat(32)), CaFingerprint("cd".repeat(32)))
        val changed = ClusterHealth.of(ClusterStatus(failure = rotated))
        assertEquals(
            Triple(HealthState.WARNING, HealthWord.CertificateChanged, FailureResolution.SERVER_TRUST),
            Triple(changed.state, changed.word, changed.resolution),
        )

        val unpinned = ClusterHealth.of(ClusterStatus(failure = KubeFailure.TlsUntrusted(notPinnedYet = true)))
        assertEquals(HealthWord.NotTrustedYet to FailureResolution.SERVER_TRUST, unpinned.word to unpinned.resolution)
        val unverified = ClusterHealth.of(ClusterStatus(failure = KubeFailure.TlsUntrusted()))
        assertEquals(HealthWord.CertificateUntrusted, unverified.word, "a chain that does not verify is another matter")

        val origin = (ServerAddress.parse("https://192.168.1.10:6443") as ServerAddress.Parsed.Valid).address.origin
        val local = ClusterHealth.of(ClusterStatus(failure = KubeFailure.LocalNetworkDenied(origin, LocalNetworkPermission.DENIED)))
        assertEquals(HealthWord.LocalNetwork, local.word)
        assertNull(local.resolution, "its action asks in place, there is no screen to open")
    }

    /** A Healthy with the green glyph promises a look at the whole cluster; an account that may list nothing had none. */
    @Test
    fun anAnswerThatCouldReadNoListIsNoAccessNotHealthy() {
        val refused = listOf(GroupKind.NODE, GroupKind.POD, GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)
            .map { SummaryGap.Forbidden(it, KubeFailure.Forbidden(AccessQuery("list", it.group, it.kind.lowercase() + "s"), null)) }

        val health = ClusterHealth.of(ClusterStatus(summary = summary(gaps = refused)))

        assertEquals(HealthState.UNKNOWN to HealthWord.NoAccess, health.state to health.word)
        assertEquals(refused, health.gaps, "and says which permissions are missing")
    }

    /** Lists that timed out or failed say nothing about permissions: "No access" would send the user to the wrong fix. */
    @Test
    fun listsThatAllFailedForAnotherReasonAreNotReadNotNoAccess() {
        val timedOut = listOf(GroupKind.NODE, GroupKind.POD, GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)
            .map { SummaryGap.Failed(it, KubeFailure.Timeout) }
        val mixed = timedOut.take(4) +
            SummaryGap.Forbidden(GroupKind.DAEMON_SET, KubeFailure.Forbidden(AccessQuery("list", "apps", "daemonsets"), null))

        val health = ClusterHealth.of(ClusterStatus(summary = summary(gaps = timedOut)))
        assertEquals(HealthState.UNKNOWN to HealthWord.ListsNotRead, health.state to health.word)
        assertEquals(HealthWord.ListsNotRead, ClusterHealth.of(ClusterStatus(summary = summary(gaps = mixed))).word)
    }

    @Test
    fun aPartialAnswerThatFoundNothingSaysSoWithoutTheHealthyGlyph() {
        val truncated = SummaryGap.Truncated(GroupKind.POD, 512, 20_431)

        val fresh = ClusterHealth.of(ClusterStatus(summary = summary(gaps = listOf(truncated))))
        val kept = ClusterHealth.of(ClusterStatus(lastKnown = remembered.copy(failed = 0, partial = true)))

        assertEquals(HealthState.UNKNOWN to HealthWord.NothingFound, fresh.state to fresh.word)
        assertEquals(HealthState.UNKNOWN to HealthWord.NothingFound, kept.state to kept.word)
        val whole = ClusterHealth.of(ClusterStatus(summary = summary()))
        assertEquals(HealthState.HEALTHY to HealthWord.Healthy, whole.state to whole.word, "healthy needs every list read")
    }

    @Test
    fun aPartialAnswerNamesItsGapsAndARememberedOneKnowsOnlyThatItWasPartial() {
        val gap = SummaryGap.Truncated(GroupKind.POD, 500, 20_000)
        val fresh = ClusterHealth.of(ClusterStatus(summary = summary(gaps = listOf(gap))))
        assertEquals(listOf<SummaryGap>(gap), fresh.gaps)
        assertTrue(fresh.partial)

        val kept = ClusterHealth.of(ClusterStatus(lastKnown = remembered.copy(partial = true)))
        assertTrue(kept.partial)
        assertEquals(emptyList(), kept.gaps)
    }

    /** Findings H2 and M1: neither says the server is untrusted, and each has its own way on. */
    @Test
    fun aClientKeyAndAMissingCredentialAreNamedAndResolvedByTheUser() {
        val key = ClusterHealth.of(ClusterStatus(failure = KubeFailure.ClientKeyNeedsAuthentication))
        assertEquals(
            Triple(HealthState.UNKNOWN, HealthWord.ConfirmationNeeded, FailureResolution.CONFIRM_IDENTITY),
            Triple(key.state, key.word, key.resolution),
        )
        val missing = ClusterHealth.of(ClusterStatus(failure = KubeFailure.CredentialMissing))
        assertEquals(HealthWord.CredentialMissing to FailureResolution.ADD_CREDENTIAL, missing.word to missing.resolution)
    }
}
