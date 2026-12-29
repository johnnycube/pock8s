package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.testing.assertRoomForTheTaskbar
import kotlin.test.Test

class HelmListEndTest {
    @Test
    fun theLastReleaseScrollsClearOfAFloatingTaskbar() = assertRoomForTheTaskbar(hasTestTag(HELM_LIST_TAG), inside = 12.dp) {
        HelmListScreen(HelmScreens.list(), onIntent = {})
    }

    @Test
    fun theEndOfAReleaseScrollsClearOfAFloatingTaskbar() = assertRoomForTheTaskbar(hasScrollToIndexAction(), margin = 12.dp) {
        HelmReleaseScreen(HelmScreens.state(HelmTab.MANIFEST), onIntent = {})
    }
}
