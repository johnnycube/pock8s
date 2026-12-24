package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterIntent
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterViewModel
import io.github.johnnycube.pock8s.feature.clusters.add.AddTags
import io.github.johnnycube.pock8s.feature.clusters.add.ManualAuth
import io.github.johnnycube.pock8s.feature.clusters.add.ManualField
import io.github.johnnycube.pock8s.feature.clusters.add.SecretField
import io.github.johnnycube.pock8s.feature.clusters.add.SourceKind
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The add-cluster form takes a cluster's name, its server, a namespace and a user: hosts and names a keyboard that learns
 * would keep and offer in other apps. Every plain field of the form sits inside the keyboard privacy; the token and the
 * key are password fields, which keyboards learn nothing from anyway.
 */
class AddClusterPrivacyTest {
    @Test
    fun theManualFormsFieldsSitInsideTheKeyboardPrivacy() {
        val harness = ClustersHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.add(scope)
        val privacy = MarkingKeyboardPrivacy()
        try {
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), height = 2600, content = {
                privacy.Provide { LiveAdd(viewModel) }
            }) {
                onNodeWithTag(AddTags.source(SourceKind.MANUAL)).performClick()
                waitForIdle()
                val shown = ManualField.entries.filter { field ->
                    onAllNodes(hasTestTag(AddTags.manual(field))).fetchSemanticsNodes().isNotEmpty()
                }
                assertTrue(shown.containsAll(listOf(ManualField.NAME, ManualField.SERVER, ManualField.NAMESPACE)), "$shown")
                shown.forEach { field ->
                    onNode(hasTestTag(AddTags.manual(field)) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG)))
                        .assertExists("$field")
                }
            }
        } finally {
            scope.cancel()
        }
    }

    /**
     * Review M4: a field for a secret is not offered to the autofill service, which would ask to save the cluster's token.
     * The token, the key, the client secret and the pasted kubeconfig all stay masked.
     */
    @Test
    fun noSecretFieldIsOfferedToAutofill() {
        val secrets = listOf(
            ManualAuth.TOKEN to SecretField.TOKEN,
            ManualAuth.CLIENT_CERTIFICATE to SecretField.PRIVATE_KEY,
            ManualAuth.OIDC to SecretField.CLIENT_SECRET,
        )
        for ((auth, field) in secrets) {
            assertNotFillable(AddTags.secret(field)) {
                onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
                onIntent(AddClusterIntent.ManualAuthChoice(auth))
            }
        }
        assertNotFillable(AddTags.PASTE_FIELD) { onIntent(AddClusterIntent.Choose(SourceKind.PASTE)) }
    }

    private fun assertNotFillable(tag: String, open: AddClusterViewModel.() -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = ClustersHarness().add(scope)
        try {
            viewModel.open()
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), height = 2600, content = {
                LiveAdd(viewModel)
            }) {
                val config = onNodeWithTag(tag).fetchSemanticsNode().config
                assertTrue(SemanticsProperties.Password in config, "$tag is masked")
                assertEquals(ContentDataType.None, config.getOrNull(SemanticsProperties.ContentDataType), tag)
            }
        } finally {
            scope.cancel()
        }
    }
}
