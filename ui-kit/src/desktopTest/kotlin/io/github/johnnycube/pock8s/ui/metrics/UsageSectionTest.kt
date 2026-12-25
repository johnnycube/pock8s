package io.github.johnnycube.pock8s.ui.metrics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsUnavailable
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageCapacity
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsagePoint
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val CORE = 1_000_000_000L
private const val MI = 1024L * 1024
private val now = Instant.parse("2026-12-23T10:10:00Z")
private val key = UsageKey(GroupKind.POD, "shop", "api-7d4b9")

private val history = listOf(120, 140, 135, 180, 240, 210, 190, 260, 250, 230, 245, 251).mapIndexed { index, milli ->
    UsagePoint(now - 20.seconds * (11 - index), Usage(milli * 1_000_000L, (300 + index * 6) * MI))
}

private val ready = UsageState.Ready(mapOf(key to history.last().usage), now, history)
private val podCapacity = UsageCapacity(cpuRequest = CORE / 4, cpuLimit = CORE / 2, memoryRequest = 256 * MI)
private val nodeCapacity = UsageCapacity(cpuAllocatable = 4 * CORE, memoryAllocatable = 7940 * MI)
private val denied = KubeFailure.Forbidden(
    AccessQuery("get", "metrics.k8s.io", "pods", name = "api-7d4b9"),
    "shop",
    AccessSubject("ada@example.com", listOf("platform", "system:authenticated")),
)

/** Every state of the usage section, as the detail shows it. */
@OptIn(ExperimentalTestApi::class)
class UsageSectionTest {
    @Composable
    private fun Gallery() {
        Column(Modifier.padding(16.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UsageSection(ready, podCapacity, now, onCopy = {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            UsageSection(ready.copy(history = history.take(1)), nodeCapacity, now, onCopy = {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            UsageSection(ready.copy(pods = 3, stale = KubeFailure.Timeout, readAt = now - 45.seconds), UsageCapacity.Unknown, now, {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            UsageSection(UsageState.Ready(emptyMap(), now), UsageCapacity.Unknown, now, {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            UsageSection(UsageState.Loading, UsageCapacity.Unknown, now, {})
        }
    }

    @Composable
    private fun Problems() {
        Column(Modifier.padding(16.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UsageSection(
                UsageState.Unavailable(
                    MetricsUnavailable.NOT_AVAILABLE,
                    "MissingEndpoints: endpoints for service/metrics-server have no addresses",
                ),
                UsageCapacity.Unknown,
                now,
                {},
            )
            HorizontalDivider(color = Pock8sTheme.colors.line)
            UsageSection(UsageState.Unavailable(MetricsUnavailable.NOT_SERVED), UsageCapacity.Unknown, now, {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            UsageSection(UsageState.Forbidden(denied), UsageCapacity.Unknown, now, {})
            HorizontalDivider(color = Pock8sTheme.colors.line)
            UsageSection(UsageState.Failed(KubeFailure.Unreachable()), UsageCapacity.Unknown, now, {})
        }
    }

    @Test
    fun values() = ScreenshotMatrix.capture("usage-values", height = 720) { Gallery() }

    @Test
    fun problems() = ScreenshotMatrix.capture("usage-problems", height = 760) { Problems() }

    @Test
    fun valuesLargeFont() = ScreenshotMatrix.captureLargeFont("usage-values", height = 1900) { Gallery() }

    @Test
    fun problemsLargeFont() = ScreenshotMatrix.captureLargeFont("usage-problems", height = 2200) { Problems() }

    @Test
    fun theSparklineSaysInWordsWhatItDraws() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            UsageSection(ready, podCapacity, now, onCopy = {})
        }) {
            val descriptions = onAllNodesWithTag(SPARKLINE_TAG).fetchSemanticsNodes()
                .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() }
            assertEquals(
                listOf(
                    "CPU, last 12 reads: lowest 120 millicores, highest 260 millicores, now 251 millicores",
                    "Memory, last 12 reads: lowest 300 mebibytes, highest 366 mebibytes, now 366 mebibytes",
                ),
                descriptions,
            )
            onNodeWithText("CPU 251m").assertContentDescriptionEquals("CPU 251 millicores")
            onNodeWithText("100% of the request 250m").assertContentDescriptionEquals("100% of the request 250 millicores")
            onNodeWithText("50% of the limit 500m").assertExists()
        }
    }

    @Test
    fun oneIsNotSeveral() = ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
        Column {
            UsageSection(ready.copy(pods = 1), podCapacity, now, onCopy = {})
            UsageSection(ready.copy(pods = 2), podCapacity, now, onCopy = {})
        }
    }) {
        onNodeWithText("Sum of 1 pod").assertExists()
        onNodeWithText("Sum of 2 pods").assertExists()
    }

    @Test
    fun anUnavailableApiOffersTheCheckToCopy() {
        var copied: String? = null
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            UsageSection(UsageState.Unavailable(MetricsUnavailable.STALE), UsageCapacity.Unknown, now, onCopy = { copied = it })
        }) {
            onNodeWithText("Metrics unavailable").assertExists()
            onNodeWithText("Copy command").performClick()
            assertEquals("kubectl get apiservice v1beta1.metrics.k8s.io", copied)
        }
    }

    @Test
    fun aReadTheServerDoesNotOfferSaysSoAndNothingOfTheConnection() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            UsageSection(UsageState.Unavailable(MetricsUnavailable.NOT_ALLOWED), UsageCapacity.Unknown, now, {})
        }) {
            onNodeWithText("Metrics unavailable").assertExists()
            onNodeWithText("The server does not allow reading usage from metrics.k8s.io.").assertExists()
        }
    }

    @Test
    fun aValueThatCouldNotBeReadIsNeitherZeroNorNoValueYet() {
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            Column {
                UsageSection(UsageState.Ready(emptyMap(), now, skipped = 1), UsageCapacity.Unknown, now, {})
                UsageSection(UsageState.Ready(emptyMap(), now, skipped = 2), UsageCapacity.Unknown, now, {})
            }
        }) {
            onNodeWithText(
                "metrics-server reported 1 value pock8s could not read, so it is not shown, and no sum is shown that would leave it out.",
            ).assertExists()
            onNodeWithText("metrics-server reported 2 values", substring = true).assertExists()
            onNodeWithText("No usage reported yet", substring = true).assertDoesNotExist()
            onNodeWithText("CPU 0m", substring = true).assertDoesNotExist()
        }
    }

    @Test
    fun anUnreadableAnswerKeepsTheValuesAndSaysWhyTheyAreOld() {
        val stale = ready.copy(stale = UsageState.Ready.UNREADABLE, readAt = now - 20.seconds)
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            UsageSection(stale, UsageCapacity.Unknown, now, {})
        }) {
            onNodeWithText("The last read failed: The answer of metrics-server could not be read.", substring = true).assertExists()
            onNodeWithText("Unexpected", substring = true).assertDoesNotExist()
            onNodeWithText("Metrics unavailable", substring = true).assertDoesNotExist()
        }
    }

    @Test
    fun aHostileHugeValueAgainstATinyRequestRendersWithoutCrashing() {
        // A request of "64" bytes and "50n" CPU against values only a broken or hostile metrics-server reports.
        val huge = UsageState.Ready(
            mapOf(key to Usage(Long.MAX_VALUE, 100L shl 50)),
            now,
            listOf(UsagePoint(now, Usage(Long.MAX_VALUE, 1))),
        )
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            UsageSection(huge, UsageCapacity(cpuRequest = 50, memoryRequest = 64), now, onCopy = {})
        }) {
            onNodeWithText("CPU ${Long.MAX_VALUE / 1_000_000 + 1}m").assertExists()
            onNodeWithText("${(Long.MAX_VALUE / 1_000_000 + 1) * 100}% of the request 1m").assertExists()
        }
    }

    /** A value and its share are of one number, one read is not "1 reads", no colon before nothing. */
    @Test
    fun theWordsFitTheNumbers() {
        val small = Usage(1_100_000, 20L shl 20)
        val state = UsageState.Ready(mapOf(key to small), now, listOf(UsagePoint(now, small)), stale = KubeFailure.Server(503, " "))
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT), content = {
            UsageSection(state, UsageCapacity(cpuRequest = 10_000_000), now, onCopy = {})
        }) {
            onNodeWithText("CPU 2m").assertExists()
            onNodeWithText("20% of the request 10m").assertExists()
            val spoken = onAllNodesWithTag(SPARKLINE_TAG).fetchSemanticsNodes()
                .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() }
            assertEquals("CPU, one read: 2 millicores", spoken.first())
            onNodeWithText("Read 0s ago. The last read failed: The server answered 503.")
                .assertContentDescriptionEquals("Read 0 seconds ago. The last read failed: The server answered 503.")
        }
    }
}
