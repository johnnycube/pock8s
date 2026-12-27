package io.github.johnnycube.pock8s.app

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.feature.detail.edit.EditIntent
import io.github.johnnycube.pock8s.feature.detail.edit.EditRoute
import io.github.johnnycube.pock8s.feature.detail.edit.EditViewModel

/**
 * `Route.Edit` as the app shows it, one composable for the app and its route test. A changed draft is asked about before
 * Back drops it. An open palette, picker or request of another app ([overlay]) closes first.
 */
@Composable
internal fun EditBranch(edit: EditViewModel, overlay: Boolean) {
    val editState by edit.state.collectAsStateWithLifecycle()
    BackHandler(enabled = editState.dirty && !overlay) { edit.onIntent(EditIntent.Leave) }
    EditRoute(edit)
}
