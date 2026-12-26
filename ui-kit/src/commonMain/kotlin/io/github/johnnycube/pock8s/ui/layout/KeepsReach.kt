package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex

/**
 * For buttons that stand beside a list: a row that is scrolled half out of the list, or is lower than 48 dp, reaches past its own
 * edge for Android's accessibility, up to 24 dp. It took that from the button before it, whose frame for a screen reader and a
 * switch was then half as high. In front of the list the button keeps the whole of it. Nothing is drawn differently, as the two
 * do not overlap.
 */
fun Modifier.keepsReach(): Modifier = zIndex(1f)
