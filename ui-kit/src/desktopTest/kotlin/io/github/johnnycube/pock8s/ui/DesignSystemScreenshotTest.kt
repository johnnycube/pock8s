package io.github.johnnycube.pock8s.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.ButtonProgress
import io.github.johnnycube.pock8s.ui.activity.Skeleton
import io.github.johnnycube.pock8s.ui.activity.SkeletonBlock
import io.github.johnnycube.pock8s.ui.activity.SkeletonLine
import io.github.johnnycube.pock8s.ui.activity.StaleContent
import io.github.johnnycube.pock8s.ui.activity.keptWhileBusy
import io.github.johnnycube.pock8s.ui.activity.outlineKeptWhileBusy
import io.github.johnnycube.pock8s.ui.chips.ScopePill
import io.github.johnnycube.pock8s.ui.chips.TokenKey
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.ContextBarActions
import io.github.johnnycube.pock8s.ui.context.ContextBarState
import io.github.johnnycube.pock8s.ui.context.ContextBreadcrumb
import io.github.johnnycube.pock8s.ui.context.ContextDock
import io.github.johnnycube.pock8s.ui.context.ContextRail
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import io.github.johnnycube.pock8s.ui.context.Crumb
import io.github.johnnycube.pock8s.ui.context.KindBadge
import io.github.johnnycube.pock8s.ui.context.RailState
import io.github.johnnycube.pock8s.ui.empty.EmptyPane
import io.github.johnnycube.pock8s.ui.environment.EnvironmentBand
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class DesignSystemScreenshotTest {
    private val prod = ClusterBadge(ClusterId("prod"), "PRD", "prod-eu-west", Environment.PRODUCTION, readOnly = true)
    private val staging = ClusterBadge(
        ClusterId("stg"),
        "STG",
        "staging",
        Environment.STAGING,
        readOnly = false,
        writeWindowLeft = 461.seconds,
    )
    private val dev = ClusterBadge(ClusterId("dev"), "DEV", "dev-k3s", Environment.DEVELOPMENT, readOnly = false)
    private val lab = ClusterBadge(ClusterId("lab"), "LAB", "homelab", Environment.LAB, readOnly = false, insecure = true)
    private val pods = KindBadge(GroupKind.POD, "po", "pods")
    private val deployments = KindBadge(GroupKind.DEPLOYMENT, "deploy", "deployments")
    private val nodes = KindBadge(GroupKind.NODE, "no", "nodes")
    private val helmReleases = KindBadge(GroupKind("helm.toolkit.fluxcd.io", "HelmRelease"), "hr", "helmreleases")
    private val all = setOf(ContextSlot.CLUSTER, ContextSlot.NAMESPACE, ContextSlot.KIND)

    private val bars = listOf(
        ContextBarState(prod, NamespaceScope.Named("payments"), pods, hasPrevious = all),
        ContextBarState(staging, NamespaceScope.All, deployments, activityCount = 2),
        ContextBarState(dev, NamespaceScope.ClusterWide, nodes),
        ContextBarState(lab, NamespaceScope.Named("observability-and-a-rather-long-namespace"), helmReleases),
        ContextBarState(),
    )

    @Test
    fun statusVocabulary() = ScreenshotMatrix.capture("status-vocabulary", height = 360) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HealthState.entries.forEach { state ->
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    StatusBadge(state, Modifier.width(140.dp))
                    StatusBadge(state, reason = reasons.getValue(state))
                }
            }
        }
    }

    @Test
    fun environments() = ScreenshotMatrix.capture("environments", height = 260) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Environment.entries.forEach { environment ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.width(120.dp)) { EnvironmentTag(environment) }
                    EnvironmentBand(environment, Modifier.fillMaxWidth().height(6.dp).padding(top = 0.dp))
                }
            }
        }
    }

    /** The chrome each size class uses: the dock on compact and medium, breadcrumb and rail on expanded. */
    @Test
    fun contextChrome() = ScreenshotMatrix.capture("context-chrome", height = 520) { variant ->
        if (variant.layoutClass == LayoutClass.EXPANDED) {
            ExpandedChrome()
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                bars.forEach { ContextDock(it, ContextBarActions()) }
            }
        }
    }

    /** At 200 % the rail's tiles and the breadcrumb grow with their text; the rail keeps its width. */
    @Test
    fun contextChromeLargeFont() = ScreenshotMatrix.captureWindow("context-chrome", "large-font-expanded", 1280, 800, fontScale = 2f) {
        ExpandedChrome()
    }

    @Composable
    private fun ExpandedChrome() = Row(Modifier.fillMaxSize()) {
        ContextRail(
            bars[0],
            RailState(listOf(prod, staging, dev, lab), listOf(pods, deployments, helmReleases)),
            ContextBarActions(),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            bars.forEach { bar ->
                ContextBreadcrumb(bar.copy(crumbs = if (bar.cluster == prod) crumbs else emptyList()), ContextBarActions())
            }
        }
    }

    /** At 200 % on a narrow phone the dock still names the kind and the namespace, on a line of their own. */
    @Test
    fun contextDockLargeFont() = ScreenshotMatrix.captureLargeFont("context-dock", height = 1000) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            bars.forEach { ContextDock(it, ContextBarActions()) }
        }
    }

    private val demo = ClusterBadge(ClusterId.DEMO, "DEMO", "demo", Environment.PRODUCTION, readOnly = true, demo = true)
    private val demoBars = listOf(demo, demo.copy(readOnly = false, writeWindowLeft = 4.minutes))
        .map { ContextBarState(it, NamespaceScope.Named("shop"), deployments, hasPrevious = all) }

    @Composable
    private fun DemoChrome() = Row(Modifier.fillMaxSize()) {
        ContextRail(demoBars[0], RailState(listOf(demo, prod, lab), listOf(pods, deployments)), ContextBarActions())
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            demoBars.forEach { ContextBreadcrumb(it, ContextBarActions()) }
        }
    }

    /** The demo cluster in the dock, the breadcrumb and the rail: the word beside its code, also with a write window open. */
    @Test
    fun contextChromeDemo() = ScreenshotMatrix.capture("context-chrome-demo", height = 420) { variant ->
        if (variant.layoutClass == LayoutClass.EXPANDED) {
            DemoChrome()
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { demoBars.forEach { ContextDock(it, ContextBarActions()) } }
        }
    }

    @Test
    fun contextChromeDemoLargeFont() {
        ScreenshotMatrix.captureWindow("context-chrome-demo", "large-font-expanded", 1280, 640, fontScale = 2f) { DemoChrome() }
        ScreenshotMatrix.captureLargeFont("context-chrome-demo", height = 640) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { demoBars.forEach { ContextDock(it, ContextBarActions()) } }
        }
    }

    /**
     * No right-to-left sample: the bundled fonts have no Hebrew or Arabic, so a system font would draw it and the golden
     * would differ per OS. `UntrustedTextRenderTest` covers the isolation instead.
     */
    @Test
    fun untrustedText() = ScreenshotMatrix.capture("untrusted-text", height = 300, sizes = listOf(ScreenshotSize.COMPACT)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            UntrustedText("api-7d9f8-x2k4q", style = Pock8sTheme.type.mono)
            UntrustedText("invoice‮txt.exe", style = Pock8sTheme.type.mono)
            UntrustedText("kube​system", style = Pock8sTheme.type.mono)
            UntrustedText("first\nsecond", style = Pock8sTheme.type.mono)
            UntrustedText("x".repeat(80), style = Pock8sTheme.type.mono, maxLength = 24)
        }
    }

    @Test
    fun typeAndControls() = ScreenshotMatrix.capture("type-and-controls", height = 420, sizes = listOf(ScreenshotSize.COMPACT)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Clusters", style = MaterialTheme.typography.displaySmall)
            Text("Needs attention", style = MaterialTheme.typography.titleLarge)
            Text("Pods in payments", style = MaterialTheme.typography.titleMedium)
            Text("The list follows the namespace you pick in the dock.", style = MaterialTheme.typography.bodyMedium)
            Text("api-7d9f8-x2k4q  0O 1lI rnm", style = Pock8sTheme.type.mono)
            Text("CrashLoopBackOff · 37 restarts · 4m", style = Pock8sTheme.type.monoSmall, color = Pock8sTheme.colors.textMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScopePill("PRD", "Remove cluster scope", {})
                ScopePill("payments", "Remove namespace scope", {})
            }
            Row {
                listOf("@ctx", "ns", "-A", "/", "-l").forEach { TokenKey(it, it, {}) }
            }
        }
    }

    /** The shared activity indicators (spec, "Loading and waiting"), frozen on a fixed frame by the matrix. */
    @Test
    fun activity() = ScreenshotMatrix.capture("activity", height = 460, sizes = listOf(ScreenshotSize.COMPACT)) { ActivitySample() }

    @Test
    fun activityTrueBlack() = ScreenshotMatrix.capture(
        "activity-true-black",
        height = 460,
        sizes = listOf(ScreenshotSize.COMPACT),
        themes = listOf(ScreenshotTheme.TRUE_BLACK),
    ) { ActivitySample() }

    /** The empty state: icon, title, sentence and one action, in every theme, the shape poctos has too. */
    @Test
    fun emptyState() = ScreenshotMatrix.capture(
        "empty-state",
        height = 420,
        sizes = listOf(ScreenshotSize.COMPACT),
        themes = ScreenshotTheme.entries,
    ) {
        EmptyPane(Pock8sIcons.Search, "No line matches", "No line in the buffer matches the filter. Clear it to see every line.") {
            OutlinedButton(onClick = {}) { Text("Clear the filter") }
        }
    }

    @Composable
    private fun ActivitySample() {
        Column {
            Text("pods  shop", Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
            ActivityBar(active = true, description = "Loading pods in shop")
            HorizontalDivider()
            Skeleton("Loading pods in shop") {
                Column {
                    repeat(2) { index ->
                        Row(
                            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SkeletonBlock(CircleShape, Modifier.size(16.dp))
                            Column(Modifier.padding(start = 8.dp)) {
                                SkeletonLine(Pock8sTheme.type.mono, Modifier.width(if (index == 0) 200.dp else 150.dp))
                                SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.width(if (index == 0) 120.dp else 140.dp))
                            }
                        }
                    }
                }
            }
            StaleContent(stale = true, description = "Loading pods in kube-system") {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusBadge(HealthState.HEALTHY, reason = "Running")
                    Text("api-7d9f8-x2k4q", Modifier.padding(start = 12.dp), style = Pock8sTheme.type.mono)
                }
            }
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val colors = Pock8sTheme.colors
                val accent = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
                Button(onClick = {}, enabled = false, colors = accent.keptWhileBusy(true)) {
                    ButtonProgress(busy = true) { Text("Allow this server") }
                }
                OutlinedButton(
                    onClick = {},
                    enabled = false,
                    colors = ButtonDefaults.outlinedButtonColors().keptWhileBusy(true),
                    border = outlineKeptWhileBusy(enabled = true, busy = true),
                ) { ButtonProgress(busy = true) { Text("Retry") } }
                OutlinedButton(onClick = {}) { Text("Retry") }
            }
        }
    }

    @Test
    fun overlays() = ScreenshotMatrix.capture("overlay") { variant ->
        Box(Modifier.fillMaxSize()) {
            Text("Content behind the overlay", Modifier.padding(24.dp), style = MaterialTheme.typography.titleLarge)
            Overlay("Namespace", OverlayPlacement.forPicker(variant.layoutClass), onDismiss = {}) {
                listOf("default", "kube-system", "payments").forEach {
                    Text(it, style = Pock8sTheme.type.mono, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
                }
            }
        }
    }

    @Test
    fun trueBlack() = ScreenshotMatrix.capture(
        "true-black",
        sizes = listOf(ScreenshotSize.COMPACT),
        themes = listOf(ScreenshotTheme.TRUE_BLACK),
        height = 300,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HealthState.entries.forEach { StatusBadge(it) }
            }
            ContextDock(bars[0], ContextBarActions())
        }
    }

    private val crumbs = listOf(Crumb("deploy/api"), Crumb("pod/api-7d9f8-x2k4q"))

    private val reasons = mapOf(
        HealthState.HEALTHY to "Running",
        HealthState.PROGRESSING to "ContainerCreating",
        HealthState.WARNING to "Unschedulable",
        HealthState.FAILED to "CrashLoopBackOff",
        HealthState.SUSPENDED to "SchedulingDisabled",
        HealthState.UNKNOWN to "Unreachable",
    )
}
