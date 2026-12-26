package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.assertTouchTargets
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith

/** What the check of every screenshot finds and what it leaves alone. */
@OptIn(ExperimentalTestApi::class)
class TouchTargetsTest {
    private fun check(content: @Composable () -> Unit) =
        ScreenshotMatrix.renderSideways(ScreenshotTheme.DARK, content) { assertTouchTargets() }

    private fun fault(content: @Composable () -> Unit): String = assertFailsWith<AssertionError> { check(content) }.message.orEmpty()

    @Composable
    private fun Control(tag: String, modifier: Modifier) = Text(tag, modifier.testTag(tag).clickable {})

    @Test
    fun aSmallControlReachesOutUnlessAnotherStandsBesideIt() {
        check { Box(Modifier.padding(20.dp)) { Control("alone", Modifier.size(30.dp)) } }
        val twoRows = fault {
            Column {
                Control("upper", Modifier.fillMaxWidth().height(30.dp))
                Control("lower", Modifier.fillMaxWidth().height(30.dp))
            }
        }
        assertContains(twoRows, "upper")
    }

    /** The rows of a list reach out of it, so a button above a scrolled list has half its height, unless it keeps its reach. */
    @Test
    fun aButtonAboveAScrolledListKeepsItsReach() {
        @Composable
        fun Screen(bar: Modifier) = Column {
            Box(bar) { Control("button", Modifier.fillMaxWidth().height(48.dp)) }
            LazyColumn(Modifier.height(200.dp), rememberLazyListState(initialFirstVisibleItemScrollOffset = 40)) {
                items(20) { Control("row $it", Modifier.fillMaxWidth().height(56.dp)) }
            }
        }
        assertContains(fault { Screen(Modifier) }, "button")
        check { Screen(Modifier.keepsReach()) }
    }

    @Test
    fun rowsAtTheirCompactSizeAreTheUsersChoice() = check {
        Column { repeat(3) { Control("row $it", Modifier.fillMaxWidth().height(24.dp).compactByChoice()) } }
    }
}
