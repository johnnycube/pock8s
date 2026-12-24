package io.github.johnnycube.pock8s.feature.shell.home

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.SummaryGap
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.usecase.home.readNothing
import io.github.johnnycube.pock8s.domain.usecase.home.refusedEverything
import kotlin.time.Duration
import kotlin.time.Instant

/** The one word a cluster row leads with, after its glyph. Words, not colours: every one has its own text. */
sealed interface HealthWord {
    /** Nothing is known: never asked since the cluster was added, and nothing kept from an earlier run. */
    data object NotChecked : HealthWord

    /** Being asked now, and nothing is known yet. */
    data object Checking : HealthWord

    data object Healthy : HealthWord

    /** A partial answer found nothing that needs attention: not the same as healthy, the rest was not looked at. */
    data object NothingFound : HealthWord

    /** [progressing] counts workloads below desired that are neither failed nor warning, for example in a rollout. */
    data class Problems(val failed: Int, val warnings: Int, val progressing: Int = 0) : HealthWord

    data object Unreachable : HealthWord

    data object TimedOut : HealthWord

    data object LoginNeeded : HealthWord

    /** The client certificate needs the phone\'s prompt again before its key signs. */
    data object ConfirmationNeeded : HealthWord

    /** The vault has no credential for the cluster. */
    data object CredentialMissing : HealthWord

    data object CertificateChanged : HealthWord

    data object CertificateUntrusted : HealthWord

    /** No CA pin yet, so Home did not contact the cluster: the user pins it on "First connection", from a tap. */
    data object NotTrustedYet : HealthWord

    data object LocalNetwork : HealthWord

    /** The account may read nothing Home needs: the cluster refused its version, or every one of the lists. */
    data object NoAccess : HealthWord

    /** None of the lists could be read, and not because the account may not: they timed out or failed. */
    data object ListsNotRead : HealthWord

    /** Any other failure, said in the words every screen uses for it. */
    data class Failed(val failure: KubeFailure) : HealthWord
}

/**
 * What one cluster row says, decided once for every window size (spec, "Home across clusters": status, version, nodes
 * ready, failed and warning counts, latency, age of data).
 *
 * [numbers] are the newest that exist, an answer of this run or what the database kept; [stale] says they are not an
 * answer to the latest question, so the row shows their age next to them. [gaps] are what the latest answer could not
 * read; a row whose numbers came from the database knows only that they were [partial]. [resolution] is the screen a
 * tap on the row's action opens, for failures only the user resolves; Home never opens it by itself.
 */
@Immutable
data class ClusterHealth(
    val state: HealthState,
    val word: HealthWord,
    val numbers: LastKnownSummary? = null,
    val latency: Duration? = null,
    val stale: Boolean = false,
    val checking: Boolean = false,
    val gaps: List<SummaryGap> = emptyList(),
    val partial: Boolean = false,
    val resolution: FailureResolution? = null,
) {
    val checkedAt: Instant? get() = numbers?.checkedAt

    companion object {
        fun of(status: ClusterStatus?): ClusterHealth {
            val known = status?.known
            val checking = status?.checking == true
            val failure = status?.failure
            if (failure != null) {
                return ClusterHealth(
                    state = if (failure.resolution == FailureResolution.SERVER_TRUST) HealthState.WARNING else HealthState.UNKNOWN,
                    word = wordOf(failure),
                    numbers = known,
                    stale = true,
                    checking = checking,
                    partial = known?.partial == true,
                    resolution = failure.resolution?.takeIf { it != FailureResolution.LOCAL_NETWORK },
                )
            }
            val summary = status?.summary
            if (summary != null) {
                val progressing = summary.attention.count { it.verdict.state == HealthState.PROGRESSING }
                val (state, word) = when {
                    summary.refusedEverything -> HealthState.UNKNOWN to HealthWord.NoAccess
                    summary.readNothing -> HealthState.UNKNOWN to HealthWord.ListsNotRead
                    summary.attention.isNotEmpty() -> summary.state to HealthWord.Problems(summary.failed, summary.warnings, progressing)
                    summary.partial -> HealthState.UNKNOWN to HealthWord.NothingFound
                    else -> HealthState.HEALTHY to HealthWord.Healthy
                }
                return ClusterHealth(
                    state = state,
                    word = word,
                    numbers = summary.lastKnown(),
                    latency = summary.latency,
                    checking = checking,
                    gaps = summary.gaps,
                    partial = summary.partial,
                )
            }
            if (known != null) {
                // Kept from an earlier run: the counts say what was wrong then, the age next to them says when.
                val (state, word) = when {
                    known.failed > 0 -> HealthState.FAILED to HealthWord.Problems(known.failed, known.warnings)
                    known.warnings > 0 -> HealthState.WARNING to HealthWord.Problems(known.failed, known.warnings)
                    known.partial -> HealthState.UNKNOWN to HealthWord.NothingFound
                    else -> HealthState.HEALTHY to HealthWord.Healthy
                }
                return ClusterHealth(state, word, known, stale = true, checking = checking, partial = known.partial)
            }
            return if (checking) {
                ClusterHealth(HealthState.PROGRESSING, HealthWord.Checking, checking = true)
            } else {
                ClusterHealth(HealthState.UNKNOWN, HealthWord.NotChecked)
            }
        }

        private fun wordOf(failure: KubeFailure): HealthWord = when (failure) {
            is KubeFailure.Unreachable -> HealthWord.Unreachable
            KubeFailure.Timeout -> HealthWord.TimedOut
            is KubeFailure.LoginRequired, is KubeFailure.ConsentRequired -> HealthWord.LoginNeeded
            KubeFailure.ClientKeyNeedsAuthentication -> HealthWord.ConfirmationNeeded
            KubeFailure.CredentialMissing -> HealthWord.CredentialMissing
            is KubeFailure.CaChanged -> HealthWord.CertificateChanged
            is KubeFailure.TlsUntrusted -> if (failure.notPinnedYet) HealthWord.NotTrustedYet else HealthWord.CertificateUntrusted
            is KubeFailure.LocalNetworkDenied -> HealthWord.LocalNetwork
            is KubeFailure.Forbidden -> HealthWord.NoAccess
            else -> HealthWord.Failed(failure)
        }
    }
}

/** How many feed rows Home shows before "Show all". */
internal const val FEED_COLLAPSED_ROWS: Int = 5
