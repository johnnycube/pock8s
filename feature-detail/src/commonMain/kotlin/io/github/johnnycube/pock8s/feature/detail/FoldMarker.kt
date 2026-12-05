package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons

/**
 * The fold state of a line in a top-aligned row of [style] text: a chevron pointing right when [collapsed], down when
 * open, and empty space of the same width when [collapsed] is null (the line does not fold), so the text after it stays
 * aligned. A vector, not a triangle character: the bundled fonts have none, and a system font's triangle differs per
 * platform (BundledGlyphsTest in ui-kit).
 *
 * The chevron is one font size square and grows with the font scale. It is moved down to the middle of the first line
 * by an offset, which does not count in layout, so the row keeps the height of its text.
 */
@Composable
internal fun FoldMarker(collapsed: Boolean?, style: TextStyle, tint: Color, modifier: Modifier = Modifier) {
    val (size, shift) = with(LocalDensity.current) {
        val font = style.fontSize.toDp()
        font to if (style.lineHeight.isSpecified) (style.lineHeight.toDp() - font) / 2 else 0.dp
    }
    Box(modifier.size(size)) {
        if (collapsed != null) {
            Icon(
                if (collapsed) Pock8sIcons.ChevronRight else Pock8sIcons.ChevronDown,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.offset(y = shift).size(size),
            )
        }
    }
}
