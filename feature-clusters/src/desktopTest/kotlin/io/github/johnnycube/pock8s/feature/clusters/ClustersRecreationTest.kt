package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterIntent
import io.github.johnnycube.pock8s.feature.clusters.add.AddTags
import io.github.johnnycube.pock8s.feature.clusters.add.ManualField
import io.github.johnnycube.pock8s.feature.clusters.add.SourceKind
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterTags
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Rotation, resizing and split screen recreate the composition (CONTRIBUTING.md, "Testing rules"). The half-filled form and
 * the review's choices live in the ViewModel and its saved state, so a recreated screen shows them unchanged.
 */
@OptIn(ExperimentalTestApi::class)
class ClustersRecreationTest {
    private val variant = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)

    @Test
    fun `a half-filled manual form survives recreation`() {
        val harness = ClustersHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.add(scope)
        try {
            runDesktopComposeUiTest(width = 400, height = 2400, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                val recreation = RecreationTester(this)
                recreation.setContent { Themed(variant) { LiveAdd(viewModel) } }
                onNodeWithTag(AddTags.source(SourceKind.MANUAL)).performClick()
                onNodeWithTag(AddTags.manual(ManualField.NAME)).performTextInput("edge")
                onNodeWithTag(AddTags.manual(ManualField.SERVER)).performTextInput("https://edge.example.com")
                onNodeWithTag(ClusterTags.environment(Environment.STAGING)).performScrollTo().performClick()
                recreation.recreate()
                onNodeWithTag(AddTags.manual(ManualField.NAME)).assertTextContains("edge")
                onNodeWithTag(AddTags.manual(ManualField.SERVER)).assertTextContains("https://edge.example.com")
                onNodeWithTag(ClusterTags.environment(Environment.STAGING)).assertIsSelected()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the review's choices survive recreation and a new ViewModel on the same saved state`() {
        val harness = ClustersHarness()
        harness.file(*ClustersHarness.fiveContexts.toTypedArray())
        val saved = SavedStateHandle()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.add(scope, saved)
        try {
            runDesktopComposeUiTest(width = 1280, height = 4000, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                val recreation = RecreationTester(this)
                val expanded = ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK)
                recreation.setContent { Themed(expanded) { LiveAdd(viewModel) } }
                viewModel.onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Picked(ClustersHarness.FILE_TEXT)))
                onNodeWithTag(AddTags.select("dev")).performScrollTo().performClick()
                viewModel.onIntent(AddClusterIntent.SetEnvironment("homelab", Environment.DEVELOPMENT))
                onNodeWithTag(AddTags.optIn("homelab")).performScrollTo().performClick()
                recreation.recreate()
                onNodeWithTag(AddTags.select("dev")).performScrollTo().assertIsOff()
                onNodeWithTag(AddTags.optIn("homelab")).performScrollTo().assertIsOn()
            }
        } finally {
            scope.cancel()
        }
        // The saved choices outlive the process; the review itself held secrets and is loaded again.
        val restored = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val second = harness.add(restored, SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }))
            restored.launch { second.state.collect {} }
            second.onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Picked(ClustersHarness.FILE_TEXT)))
            val rows = second.state.value.review?.rows.orEmpty().associateBy { it.contextName }
            assertEquals(false, rows["dev"]?.choice?.selected)
            assertEquals(true, rows["homelab"]?.willImport)
        } finally {
            restored.cancel()
        }
    }
}
