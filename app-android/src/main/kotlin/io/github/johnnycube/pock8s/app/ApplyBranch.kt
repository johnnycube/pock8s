package io.github.johnnycube.pock8s.app

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyIntent
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyRoute
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyViewModel

/**
 * `Route.Apply` as the app shows it, one composable for the app and its route test (M4-8 A4b review L5). Back goes to the
 * ViewModel while a manifest is open: from a review, a check, the window's question or a conflict it returns to the
 * text, and from the text it asks before the manifest is dropped. An open palette, picker or request of another app ([overlay]) closes first.
 */
@Composable
internal fun ApplyBranch(apply: ApplyViewModel, overlay: Boolean) {
    val applyState by apply.state.collectAsStateWithLifecycle()
    BackHandler(enabled = applyState.inObjects && !overlay) { apply.onIntent(ApplyIntent.Leave) }
    ApplyRoute(apply)
}
