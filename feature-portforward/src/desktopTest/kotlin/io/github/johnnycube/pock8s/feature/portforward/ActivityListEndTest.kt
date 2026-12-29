package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.ui.testing.assertRoomForTheTaskbar
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes

class ActivityListEndTest {
    @Test
    fun theLastForwardScrollsClearOfAFloatingTaskbar() {
        val rows = (1..12).map { number ->
            ForwardRow(
                id = "pf-$number",
                clusterCode = "LAB",
                environment = Environment.LAB,
                namespace = "shop",
                pod = "api-$number",
                via = null,
                podPort = 8080,
                requestedLocalPort = 0,
                url = null,
                state = PortForwardState.Connecting,
                elapsed = 4.minutes,
                remaining = 26.minutes,
            )
        }
        assertRoomForTheTaskbar(hasScrollToIndexAction(), margin = 12.dp) { ActivityScreen(ActivityScreenState(rows), onIntent = {}) }
    }
}
