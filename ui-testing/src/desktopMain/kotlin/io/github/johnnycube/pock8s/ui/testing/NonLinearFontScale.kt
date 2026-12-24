package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Android's font size of 200 % as Android 14 and newer apply it: large text grows less than small text (non-linear font
 * scaling, `FontScaleConverterFactory`'s table for 2.0). `Density(density, 2f)`, which the other large-font tests use,
 * doubles every size, so a width in sp grows exactly as the text in it; on a phone a gutter of 44 sp became about 50 dp
 * while 13 sp text in it became 25 dp, and four digits no longer fit (seen on an emulator). Below 8 sp the scale is 2,
 * above 100 sp 1, as on Android.
 */
class NonLinearFontScale(override val density: Float) : Density {
    override val fontScale: Float = 2f

    override fun TextUnit.toDp(): Dp {
        check(type == TextUnitType.Sp) { "Only sp scales with the font" }
        return convert(value, FROM_SP, TO_DP).dp
    }

    override fun Dp.toSp(): TextUnit = convert(value, TO_DP, FROM_SP).sp

    private fun convert(value: Float, from: FloatArray, to: FloatArray): Float {
        val sign = if (value < 0) -1f else 1f
        val size = kotlin.math.abs(value)
        val result = when {
            size <= from.first() -> size * to.first() / from.first()
            size >= from.last() -> size - from.last() + to.last()
            else -> {
                val upper = from.indexOfFirst { it >= size }
                val lower = upper - 1
                val share = (size - from[lower]) / (from[upper] - from[lower])
                to[lower] + share * (to[upper] - to[lower])
            }
        }
        return sign * result
    }

    private companion object {
        val FROM_SP = floatArrayOf(8f, 10f, 12f, 14f, 18f, 20f, 24f, 30f, 100f)
        val TO_DP = floatArrayOf(16f, 20f, 24f, 26f, 30f, 34f, 36f, 38f, 100f)
    }
}
