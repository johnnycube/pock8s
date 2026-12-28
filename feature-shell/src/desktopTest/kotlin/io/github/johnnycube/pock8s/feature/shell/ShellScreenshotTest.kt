package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.shell.lock.LockFailure
import io.github.johnnycube.pock8s.feature.shell.lock.LockScreen
import io.github.johnnycube.pock8s.feature.shell.lock.LockScreenState
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.feature.shell.picker.PickerValue
import io.github.johnnycube.pock8s.feature.shell.picker.SectionKind
import io.github.johnnycube.pock8s.ui.layout.LocalScreenEdges
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix.SIDEWAYS_HEIGHT
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix.SIDEWAYS_WIDTH
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test

/** Every shell screen in the matrix: compact, medium and expanded, dark and light. */
class ShellScreenshotTest {
    private fun shell(name: String, state: ShellState) = ScreenshotMatrix.capture("shell-$name") { ShellScreen(state, onIntent = {}) }

    /** A picture of the guide: behind the picker stands a list, as in the app. */
    private fun overList(name: String, state: ShellState) = ScreenshotMatrix.capture(
        "shell-$name",
        interact = { assertListBehind() },
    ) { OverSampleList(state) }

    @Test fun home() = shell("home", ShellSamples.home)

    @Test fun `home without clusters`() = shell("home-empty", ShellSamples.emptyHome)

    @Test fun list() = shell("list", ShellSamples.listShown)

    /** The demo cluster: the band above its screens, the word in the chip, the breadcrumb and the rail. */
    @Test
    fun `list of the demo cluster`() = ScreenshotMatrix.capture("shell-demo") {
        ShellScreen(ShellSamples.demoShown, onIntent = {}, routeContent = { ListRows() })
    }

    /** Something runs, on the narrowest phone and with a write window open: the dock keeps its line, and the band still says Demo. */
    @Test
    fun `the dock of the demo cluster on a phone while something runs`() {
        for ((width, state) in listOf(360 to ShellSamples.demoShown, 384 to ShellSamples.demoWindow)) {
            ScreenshotMatrix.captureWindow("shell-demo", "running-$width", width, 640) {
                ShellScreen(state.copy(bar = state.bar.copy(activityCount = 1)), onIntent = {}, routeContent = { ListRows() })
            }
        }
    }

    @Test
    fun `list of the demo cluster at twice the font`() = ScreenshotMatrix.captureLargeFont("shell-demo", height = 900) {
        ShellScreen(ShellSamples.demoWindow, onIntent = {}, routeContent = { ListRows() })
    }

    @Test
    fun `list of the demo cluster at twice the font on a tablet`() =
        ScreenshotMatrix.captureWindow("shell-demo", "large-font-expanded", 1280, 800, fontScale = 2f) {
            ShellScreen(ShellSamples.demoWindow, onIntent = {}, routeContent = { ListRows() })
        }

    /** The keyboard, drawn as a plain box, covers the dock and its chip; the band above the list still says Demo. */
    @Test
    fun `list of the demo cluster above the keyboard`() =
        ScreenshotMatrix.capture("shell-demo-keyboard", sizes = listOf(ScreenshotSize.COMPACT)) {
            ShellScreen(
                ShellSamples.demoShown,
                onIntent = {},
                keyboard = WindowInsets(bottom = 320.dp),
                routeContent = { ListRows() },
            )
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.fillMaxWidth().height(320.dp).background(Color.Gray))
            }
        }

    /** A low window keeps its height for the list; the word in the dock stays. */
    @Test
    fun `list of the demo cluster on a phone held sideways`() = ScreenshotMatrix.captureSideways("shell-demo") {
        ShellScreen(ShellSamples.demoShown, onIntent = {}, routeContent = { ListRows() })
    }

    @Test fun `cluster picker with the demo cluster`() = shell("picker-cluster-demo", ShellSamples.demoPicker)

    @Test
    fun `cluster picker with the demo cluster at twice the font`() =
        ScreenshotMatrix.captureLargeFont("shell-picker-cluster-demo", height = 1100) {
            ShellScreen(ShellSamples.demoPicker, onIntent = {})
        }

    @Test fun `list and detail`() = shell("list-detail", ShellSamples.detailShown)

    @Test fun `write window and notice`() = shell("write-window", ShellSamples.writeWindow)

    /** What screens that are not on the display have open: a countdown, a write on its way, a failure. */
    @Test
    fun `writes of other screens`() = ScreenshotMatrix.capture("shell-left-writes") {
        ShellScreen(ShellSamples.listShown, onIntent = {}, writes = ShellSamples.leftWrites)
    }

    /** The keyboard, drawn as a plain box, covers the dock; the bar stands on it. */
    @Test
    fun `writes of other screens above the keyboard`() = ScreenshotMatrix.capture("shell-left-writes-keyboard") {
        ShellScreen(
            ShellSamples.listShown,
            onIntent = {},
            writes = ShellSamples.leftWrites,
            keyboard = WindowInsets(bottom = 320.dp),
        )
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().height(320.dp).background(Color.Gray))
        }
    }

    /** At twice the font the countdown and its Cancel are whole; the rest scrolls. */
    @Test
    fun `writes of other screens at twice the font`() = ScreenshotMatrix.captureLargeFont("shell-left-writes", height = 900) {
        ShellScreen(ShellSamples.listShown, onIntent = {}, writes = ShellSamples.leftWrites.reversed())
    }

    @Test fun `namespace picker`() = overList("picker-namespace", ShellSamples.namespacePicker)

    /** Spec, "Loading and waiting": the bar at the top of the sheet, placeholder rows where the names will be. */
    @Test fun `namespace picker while the namespaces load`() = shell("picker-namespace-loading", ShellSamples.namespacePickerLoading)

    @Test fun `kind picker`() = shell("picker-kind", ShellSamples.kindPicker)

    /**
     * The three test roles: cluster-admin has no counter row; the viewer and the narrow role have theirs as the last
     * row, tapped here so the kinds behind it show dimmed with a lock.
     */
    @Test fun `kind picker of cluster-admin`() = ScreenshotMatrix.capture("shell-picker-kind-cluster-admin", interact = { toTheEnd() }) {
        ShellScreen(ShellSamples.kindPickerOf(AccessRoles.clusterAdmin), onIntent = {})
    }

    @Test fun `kind picker of the namespace viewer`() = ScreenshotMatrix.capture(
        "shell-picker-kind-namespace-viewer",
        interact = { revealRestricted() },
    ) { ShellScreen(ShellSamples.kindPickerOf(AccessRoles.namespaceViewer), onIntent = {}) }

    @Test fun `kind picker of the narrow role`() = ScreenshotMatrix.capture(
        "shell-picker-kind-narrow-role",
        interact = { revealRestricted() },
    ) { ShellScreen(ShellSamples.kindPickerOf(AccessRoles.narrow), onIntent = {}) }

    /** The counter row before the tap, as the picker opens on a tablet. */
    @Test fun `kind picker with the counter row closed`() = ScreenshotMatrix.capture(
        "shell-picker-kind-counter",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED),
        interact = { onNodeWithTag(PickerTags.LIST).performScrollToNode(hasTestTag(PickerTags.RESTRICTED)) },
    ) { ShellScreen(ShellSamples.kindPickerOf(AccessRoles.namespaceViewer), onIntent = {}) }

    private fun DesktopComposeUiTest.toTheEnd() {
        onNodeWithTag(PickerTags.LIST).performScrollToNode(hasTestTag(PickerTags.MY_ACCESS))
    }

    private fun DesktopComposeUiTest.revealRestricted() {
        onNodeWithTag(PickerTags.LIST).performScrollToNode(hasTestTag(PickerTags.RESTRICTED))
        onNodeWithTag(PickerTags.RESTRICTED).performClick()
        // To the far end and back to the counter: the counter row at the edge of the list, the revealed kinds after it.
        for (type in listOf(Fixtures.widgets, Fixtures.nodes)) {
            val row = PickerTags.row(SectionKind.ALL, PickerValue.Kind(type.groupKind))
            onNodeWithTag(PickerTags.LIST).performScrollToNode(hasTestTag(row))
        }
        onNodeWithTag(PickerTags.LIST).performScrollToNode(hasTestTag(PickerTags.RESTRICTED))
    }

    @Test fun `cluster picker`() = overList("picker-cluster", ShellSamples.clusterPicker)

    @Test
    fun `namespace picker with a typed name`() = ScreenshotMatrix.capture(
        "shell-picker-namespace-typed",
        interact = { onNodeWithTag(PickerTags.SEARCH).performTextInput("billing") },
    ) { ShellScreen(ShellSamples.fallbackNamespaces, onIntent = {}) }

    @Test fun `true black`() = ScreenshotMatrix.capture(
        "shell-true-black",
        sizes = listOf(ScreenshotSize.COMPACT),
        themes = listOf(ScreenshotTheme.TRUE_BLACK),
    ) {
        ShellScreen(ShellSamples.kindPicker, onIntent = {})
    }

    @Test fun lock() = ScreenshotMatrix.capture("lock") { LockScreen(LockScreenState(), onIntent = {}) }

    @Test fun `lock in large text`() = ScreenshotMatrix.captureLargeFont("lock", height = 860) {
        LockScreen(LockScreenState(), onIntent = {})
    }

    @Test fun `lock after a failure in large text`() = ScreenshotMatrix.captureLargeFont("lock-failed", height = 1300) {
        LockScreen(LockScreenState(failure = LockFailure.KEY_INVALIDATED), onIntent = {})
    }

    /** The lock screen follows the theme setting like every screen; true black is the one theme the matrix skips. */
    @Test fun `lock in true black`() = ScreenshotMatrix.capture(
        "lock-true-black",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED),
        themes = listOf(ScreenshotTheme.TRUE_BLACK),
    ) { LockScreen(LockScreenState(), onIntent = {}) }

    @Test fun `lock after a failure`() = ScreenshotMatrix.capture("lock-failed") {
        LockScreen(LockScreenState(failure = LockFailure.KEY_INVALIDATED), onIntent = {})
    }

    @Test fun `lock in a debug build with software keys`() = ScreenshotMatrix.capture("lock-debug-build") {
        LockScreen(LockScreenState(failure = LockFailure.CANCELLED, softwareKeys = true, obscured = true), onIntent = {})
    }

    /** What a release build says there. Nothing more can be done after it, so it has to be readable for everybody. */
    @Test fun `lock on a device with software keys only`() {
        ScreenshotMatrix.capture("lock-software-keys") {
            LockScreen(LockScreenState(failure = LockFailure.SOFTWARE_KEYS), onIntent = {})
        }
        ScreenshotMatrix.captureLargeFont("lock-software-keys", height = 1300) {
            LockScreen(LockScreenState(failure = LockFailure.SOFTWARE_KEYS), onIntent = {})
        }
        ScreenshotMatrix.captureSideways("lock-software-keys") {
            LockScreen(LockScreenState(failure = LockFailure.SOFTWARE_KEYS), onIntent = {})
        }
    }

    /** The way out is a strong unlock of the phone; the reset comes only once that did not help. */
    @Test fun `lock after a silent Keystore`() = ScreenshotMatrix.capture("lock-keystore") {
        LockScreen(LockScreenState(failure = LockFailure.KEYSTORE_SILENT), onIntent = {})
    }

    @Test fun `lock after a Keystore that stays silent`() = ScreenshotMatrix.capture("lock-keystore-again") {
        LockScreen(LockScreenState(failure = LockFailure.KEYSTORE_STILL_SILENT), onIntent = {})
    }

    /** The dock stays under a phone held sideways; the rail and the breadcrumb are a tablet's. */
    @Test
    fun `list on a phone held sideways`() = ScreenshotMatrix.captureSideways("shell-list") {
        ShellScreen(ShellSamples.listShown, onIntent = {}, routeContent = { ListRows() })
    }

    @Test
    fun `cluster picker on a phone held sideways`() = ScreenshotMatrix.captureSideways("shell-picker-cluster") {
        ShellScreen(ShellSamples.clusterPicker, onIntent = {}, routeContent = { ListRows() })
    }

    /** The camera's cutout on the left, drawn as a grey box: nothing of the app stands under it. */
    private fun withCutout(content: @Composable () -> Unit): @Composable () -> Unit = {
        CompositionLocalProvider(LocalScreenEdges provides ShellSamples.SIDEWAYS_EDGES, content = content)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.width(44.dp).height(80.dp).background(Color.Gray))
        }
    }

    @Test
    fun `list beside the camera`() = ScreenshotMatrix.captureWindow(
        "shell-list",
        "sideways-cutout",
        SIDEWAYS_WIDTH,
        SIDEWAYS_HEIGHT,
        content = withCutout { ShellScreen(ShellSamples.listShown, onIntent = {}, routeContent = { ListRows() }) },
    )

    @Test
    fun `kind picker beside the camera`() = ScreenshotMatrix.captureWindow(
        "shell-picker-kind",
        "sideways-cutout",
        SIDEWAYS_WIDTH,
        SIDEWAYS_HEIGHT,
        content = withCutout { ShellScreen(ShellSamples.kindPicker, onIntent = {}, routeContent = { ListRows() }) },
    )

    /** The keyboard, drawn as a plain box, leaves the height of two rows: one is the field, the other a result. */
    @Test
    fun `kind picker above the keyboard of a phone held sideways`() = ScreenshotMatrix.captureWindow(
        "shell-picker-kind",
        "sideways-keyboard",
        SIDEWAYS_WIDTH,
        SIDEWAYS_HEIGHT,
        interact = { onNodeWithTag(PickerTags.SEARCH).performTextInput("deploy") },
    ) {
        CompositionLocalProvider(LocalScreenEdges provides WindowInsets(left = 52.dp, top = 52.dp, bottom = 24.dp)) {
            ShellScreen(ShellSamples.kindPicker, onIntent = {}, keyboard = WindowInsets(bottom = 251.dp))
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().height(251.dp).background(Color.Gray))
        }
    }

    /** At twice the font a name wraps instead of losing its middle, and a code stays one word. */
    @Test
    fun `cluster picker in large text`() = ScreenshotMatrix.captureLargeFont("shell-picker-cluster", height = 1100) {
        OverSampleList(ShellSamples.clusterPicker)
    }

    @Test
    fun `namespace picker in large text`() = ScreenshotMatrix.captureLargeFont("shell-picker-namespace", height = 1300) {
        OverSampleList(ShellSamples.longNamespaces)
    }

    /** On a tablet at twice the font: under the breadcrumb, whose lines stay in view. */
    @Test
    fun `namespace picker under a breadcrumb of three lines`() = ScreenshotMatrix.captureWindow(
        "shell-picker-namespace",
        "large-font-expanded",
        1280,
        800,
        fontScale = 2f,
        interact = { assertListBehind() },
    ) { OverSampleList(ShellSamples.namespacePickerOverCrumbs) }

    /**
     * Two-line rows as the resource list draws them on a phone, to see how many the chrome leaves room for. The list itself
     * is another feature, which this module must not know; its own sideways picture is `list-pods`.
     */
    @Composable
    private fun ListRows() = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        val names = listOf("cart", "checkout-api", "checkout-worker", "ledger", "mailer", "payments-api", "payments-worker")
        names.forEachIndexed { index, name ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusGlyph(if (index == 3) HealthState.FAILED else HealthState.HEALTHY)
                Column {
                    Text(name, style = Pock8sTheme.type.mono)
                    Text("2/2 · ${index + 3}d", style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
                }
            }
            HorizontalDivider(color = Pock8sTheme.colors.line)
        }
    }
}
