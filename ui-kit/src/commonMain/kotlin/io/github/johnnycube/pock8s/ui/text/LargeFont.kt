package io.github.johnnycube.pock8s.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/**
 * From this font scale on, a phone's line holds so few characters that a name cut to one line loses what tells it apart
 * from its neighbours, and a status shares its line with nothing. The same value as poctos's.
 */
const val LARGE_FONT_SCALE: Float = 1.3f

/**
 * Lines a name may take at a large font size: wrapped whole, an ellipsis only after that. Enough for a generated pod
 * name of 63 characters on a 320 dp phone at twice the font size, since its last characters tell it from its siblings.
 */
const val NAME_LINES: Int = 8

/** True from [LARGE_FONT_SCALE] on. */
@Composable
@ReadOnlyComposable
fun largeFont(): Boolean = LocalDensity.current.fontScale >= LARGE_FONT_SCALE

/**
 * An icon beside text, grown with the text: [this] dp at the normal font size, and through the same sp curve as the text
 * (non-linear on Android 14 and later) at a larger one, so a glyph stays the size of the word it stands beside.
 */
@Composable
@ReadOnlyComposable
fun Dp.scaledLikeText(): Dp = with(LocalDensity.current) { value.sp.toDp() }
