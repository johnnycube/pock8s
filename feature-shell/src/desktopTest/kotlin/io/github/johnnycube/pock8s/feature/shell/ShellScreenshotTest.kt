package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import io.github.johnnycube.pock8s.feature.shell.lock.LockFailure
import io.github.johnnycube.pock8s.feature.shell.lock.LockScreen
import io.github.johnnycube.pock8s.feature.shell.lock.LockScreenState
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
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

    @Test fun `lock after a failure`() = ScreenshotMatrix.capture("lock-failed") {
        LockScreen(LockScreenState(failure = LockFailure.KEY_INVALIDATED), onIntent = {})
    }

    @Test fun `lock in a debug build with software keys`() = ScreenshotMatrix.capture("lock-software-keys") {
        LockScreen(LockScreenState(failure = LockFailure.CANCELLED, softwareKeys = true, obscured = true), onIntent = {})
    }
}
