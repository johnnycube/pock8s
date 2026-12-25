package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class PaneSplitTest {
    private val share = 0.5f

    @Test
    fun noNeedIsTheShare() = assertEquals(500.dp, PaneSplit.listWidth(1001.dp, share, null))

    @Test
    fun aNeedWithinTheShareChangesNothing() {
        assertEquals(500.dp, PaneSplit.listWidth(1001.dp, share, 300.dp))
        assertEquals(500.dp, PaneSplit.listWidth(1001.dp, share, 499.5.dp))
    }

    @Test
    fun aNeedBeyondTheShareGetsExactlyItsWidth() = assertEquals(601.dp, PaneSplit.listWidth(1001.dp, share, 600.3.dp))

    @Test
    fun aNeedThatLeavesTheDetailLessThanItsLeastKeepsTheShare() =
        assertEquals(500.dp, PaneSplit.listWidth(1001.dp, share, 640.5.dp))

    /** Pods with usage: 775.4 dp. */
    @Test
    fun theBoundaryIsInclusive() {
        assertEquals(776.dp, PaneSplit.listWidth(1137.dp, share, 775.4.dp))
        assertEquals(567.5.dp, PaneSplit.listWidth(1136.dp, share, 775.4.dp))
    }

    @Test
    fun wholePixelsNeverTakeFromTheNeed() {
        for (density in listOf(1f, 1.5f, 2.625f, 2.75f, 3.5f)) {
            val pixels = PaneSplit.listPixels(Density(density), (1300 * density).toInt(), share, 775.98.dp)
            assertEquals(true, pixels >= 775.98f * density && pixels <= 777f * density, "$density: $pixels")
        }
    }
}
