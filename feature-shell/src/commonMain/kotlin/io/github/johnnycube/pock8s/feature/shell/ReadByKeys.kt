package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget

/**
 * For a text that is only read, inside what [scroll] scrolls: why pock8s cannot run here. Without a control in it a keyboard has
 * nothing to come to, and Page up and Page down could not scroll it. It is a stop only while the text does not fit. A screen
 * reader goes through the text itself and knows nothing of the stop.
 */
@Composable
internal fun Modifier.readByKeys(scroll: ScrollState): Modifier {
    val fits by remember(scroll) { derivedStateOf { !scroll.canScrollForward && !scroll.canScrollBackward } }
    return if (fits) this else focusTarget()
}
