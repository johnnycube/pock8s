package io.github.johnnycube.pock8s.feature.access

import androidx.compose.ui.test.hasTestTag
import io.github.johnnycube.pock8s.ui.testing.assertRoomForTheTaskbar
import kotlin.test.Test

class AccessListEndTest {
    @Test
    fun theLastLineScrollsClearOfAFloatingTaskbar() = assertRoomForTheTaskbar(hasTestTag(ACCESS_LIST_TAG)) {
        AccessScreen(AccessFixtures.longNames(), onIntent = {})
    }
}
