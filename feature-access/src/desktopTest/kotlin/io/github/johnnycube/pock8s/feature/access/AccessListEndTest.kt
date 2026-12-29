package io.github.johnnycube.pock8s.feature.access

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.testing.assertRoomForTheTaskbar
import kotlin.test.Test

class AccessListEndTest {
    @Test
    fun theLastLineScrollsClearOfAFloatingTaskbar() = assertRoomForTheTaskbar(hasTestTag(ACCESS_LIST_TAG), inside = 12.dp) {
        AccessScreen(AccessFixtures.longNames(), onIntent = {})
    }
}
