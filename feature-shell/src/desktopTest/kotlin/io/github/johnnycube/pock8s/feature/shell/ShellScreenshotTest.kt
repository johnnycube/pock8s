package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.shell.lock.LockFailure
import io.github.johnnycube.pock8s.feature.shell.lock.LockScreen
import io.github.johnnycube.pock8s.feature.shell.lock.LockScreenState
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.feature.shell.picker.PickerValue
import io.github.johnnycube.pock8s.feature.shell.picker.SectionKind
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import kotlin.test.Test

/** Every shell screen in the matrix: compact, medium and expanded, dark and light. */
class ShellScreenshotTest {
    private fun shell(name: String, state: ShellState) = ScreenshotMatrix.capture("shell-$name") { ShellScreen(state, onIntent = {}) }

    @Test fun home() = shell("home", ShellSamples.home)

    @Test fun `home without clusters`() = shell("home-empty", ShellSamples.emptyHome)

    @Test fun list() = shell("list", ShellSamples.listShown)

    @Test fun `list and detail`() = shell("list-detail", ShellSamples.detailShown)

    @Test fun `write window and notice`() = shell("write-window", ShellSamples.writeWindow)

    @Test fun `namespace picker`() = shell("picker-namespace", ShellSamples.namespacePicker)

    /** Spec, "Loading and waiting": the bar at the top of the sheet, placeholder rows where the names will be. */
    @Test fun `namespace picker while the namespaces load`() = shell("picker-namespace-loading", ShellSamples.namespacePickerLoading)

    @Test fun `kind picker`() = shell("picker-kind", ShellSamples.kindPicker)

    /**
     * Backlog M4-3, the three test roles: cluster-admin has no counter row; the viewer and the narrow role have theirs
     * as the last row, tapped here so the kinds behind it show dimmed with a lock.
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

    @Test fun `cluster picker`() = shell("picker-cluster", ShellSamples.clusterPicker)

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

    /** The lock screen follows the theme setting like every screen; true black is the one theme the matrix skips. */
    @Test fun `lock in true black`() = ScreenshotMatrix.capture(
        "lock-true-black",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED),
        themes = listOf(ScreenshotTheme.TRUE_BLACK),
    ) { LockScreen(LockScreenState(), onIntent = {}) }

    @Test fun `lock after a failure`() = ScreenshotMatrix.capture("lock-failed") {
        LockScreen(LockScreenState(failure = LockFailure.KEY_INVALIDATED), onIntent = {})
    }

    @Test fun `lock in a debug build with software keys`() = ScreenshotMatrix.capture("lock-software-keys") {
        LockScreen(LockScreenState(failure = LockFailure.CANCELLED, softwareKeys = true, obscured = true), onIntent = {})
    }

    /** H5: the way out is a strong unlock of the phone; the reset comes only once that did not help. */
    @Test fun `lock after a silent Keystore`() = ScreenshotMatrix.capture("lock-keystore") {
        LockScreen(LockScreenState(failure = LockFailure.KEYSTORE_SILENT), onIntent = {})
    }

    @Test fun `lock after a Keystore that stays silent`() = ScreenshotMatrix.capture("lock-keystore-again") {
        LockScreen(LockScreenState(failure = LockFailure.KEYSTORE_STILL_SILENT), onIntent = {})
    }
}
