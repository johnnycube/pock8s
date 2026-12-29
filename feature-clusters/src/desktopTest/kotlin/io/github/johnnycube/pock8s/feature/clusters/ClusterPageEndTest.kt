package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.material3.Text
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterPage
import io.github.johnnycube.pock8s.ui.testing.assertRoomForTheTaskbar
import kotlin.test.Test

class ClusterPageEndTest {
    @Test
    fun theEndOfAClustersPageScrollsClearOfAFloatingTaskbar() = assertRoomForTheTaskbar(hasScrollAction(), margin = 32.dp) {
        ClusterPage("Add cluster", onBack = {}) { repeat(40) { Text("Line $it") } }
    }
}
