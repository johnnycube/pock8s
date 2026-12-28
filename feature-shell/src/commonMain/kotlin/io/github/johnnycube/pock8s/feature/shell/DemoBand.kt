package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.shell_demo_band
import io.github.johnnycube.pock8s.navigation.ClusterRoute
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.keys.readBeforePanes
import io.github.johnnycube.pock8s.ui.layout.lowWindow
import io.github.johnnycube.pock8s.ui.overlay.outOfReachUnderSheets
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * Whether the [DemoBand] stands above [route]: on every screen of the demo cluster, also while the keyboard is open, which on a
 * phone covers the dock and the word in its chip. A window as low as a phone held sideways ([lowWindow]) gives the line to the
 * screen: there the word stands in the dock alone, and while the keyboard is open neither is in view.
 */
@Composable
internal fun showsDemoBand(route: Route): Boolean = (route as? ClusterRoute)?.cluster?.isDemo == true && !lowWindow()

/**
 * Says above a screen of the demo cluster that everything on it is made up. A screen reader reads it before the screen and hears
 * nothing of it otherwise: it is no message that comes and goes. [inside] keeps its text clear of the window's edges.
 */
@Composable
internal fun DemoBand(inside: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    Column(
        Modifier.outOfReachUnderSheets().readBeforePanes().fillMaxWidth().background(colors.raised).testTag(ShellTags.DEMO_BAND),
    ) {
        Text(
            stringResource(Res.string.shell_demo_band),
            inside.padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            color = colors.text,
        )
        HorizontalDivider(color = colors.line)
    }
}
