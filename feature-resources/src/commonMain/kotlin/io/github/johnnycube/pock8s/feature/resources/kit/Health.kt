// Stand-in until the design system lands in ui-kit: moves to ui-kit (status components for the six HealthState states).
package io.github.johnnycube.pock8s.feature.resources.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.kit_health_failed
import io.github.johnnycube.pock8s.feature.resources.generated.kit_health_healthy
import io.github.johnnycube.pock8s.feature.resources.generated.kit_health_progressing
import io.github.johnnycube.pock8s.feature.resources.generated.kit_health_suspended
import io.github.johnnycube.pock8s.feature.resources.generated.kit_health_unknown
import io.github.johnnycube.pock8s.feature.resources.generated.kit_health_warning
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The word shown when a verdict has no reason, from the spec's status table. */
internal fun HealthState.defaultWord(): StringResource = when (this) {
    HealthState.HEALTHY -> Res.string.kit_health_healthy
    HealthState.PROGRESSING -> Res.string.kit_health_progressing
    HealthState.WARNING -> Res.string.kit_health_warning
    HealthState.FAILED -> Res.string.kit_health_failed
    HealthState.SUSPENDED -> Res.string.kit_health_suspended
    HealthState.UNKNOWN -> Res.string.kit_health_unknown
}

/** Colour is a second cue only; the glyph shape and the word carry the meaning. */
@Composable
internal fun healthColor(state: HealthState): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return when (state) {
        HealthState.HEALTHY -> if (dark) Color(0xFF5BD38A) else Color(0xFF1B7F43)
        HealthState.PROGRESSING -> if (dark) Color(0xFF7FB4FF) else Color(0xFF1F5FC4)
        HealthState.WARNING -> if (dark) Color(0xFFF5C04A) else Color(0xFF9A6400)
        HealthState.FAILED -> if (dark) Color(0xFFFF7A70) else Color(0xFFC0261C)
        HealthState.SUSPENDED, HealthState.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

/**
 * One glyph per state with its own shape, so the set reads in greyscale: check in circle, half-filled circle,
 * triangle, cross in octagon, pause, question mark in diamond. Decorative for screen readers when a word is beside
 * it; pass [description] when the glyph stands alone.
 */
@Composable
internal fun HealthGlyph(state: HealthState, modifier: Modifier = Modifier, size: Dp = 20.dp, description: String? = null) {
    val color = healthColor(state)
    val onColor = MaterialTheme.colorScheme.surface
    val semantics = if (description != null) Modifier.semantics { contentDescription = description } else Modifier.clearAndSetSemantics { }
    Canvas(modifier.size(size).then(semantics)) { drawGlyph(state, color, onColor) }
}

/** Glyph and word together: the status language of lists, details and events. */
@Composable
internal fun HealthBadge(
    state: HealthState,
    reason: String?,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    glyphSize: Dp = 16.dp,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        HealthGlyph(state, size = glyphSize)
        UntrustedText(reason ?: stringResource(state.defaultWord()), style = style, color = healthColor(state))
    }
}

private fun DrawScope.drawGlyph(state: HealthState, color: Color, onColor: Color) {
    val w = size.width
    val stroke = w * 0.11f
    val center = Offset(w / 2, w / 2)
    when (state) {
        HealthState.HEALTHY -> {
            drawCircle(color, radius = w / 2)
            val check = Path().apply {
                moveTo(w * 0.27f, w * 0.52f)
                lineTo(w * 0.44f, w * 0.68f)
                lineTo(w * 0.74f, w * 0.35f)
            }
            drawPath(check, onColor, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        HealthState.PROGRESSING -> {
            drawCircle(color, radius = w / 2 - stroke / 2, style = Stroke(stroke))
            drawArc(color, 90f, 180f, useCenter = true, topLeft = Offset(stroke, stroke), size = Size(w - 2 * stroke, w - 2 * stroke))
        }
        HealthState.WARNING -> {
            val triangle = Path().apply {
                moveTo(w / 2, w * 0.05f)
                lineTo(w * 0.97f, w * 0.92f)
                lineTo(w * 0.03f, w * 0.92f)
                close()
            }
            drawPath(triangle, color)
            drawLine(onColor, Offset(w / 2, w * 0.38f), Offset(w / 2, w * 0.62f), stroke, StrokeCap.Round)
            drawCircle(onColor, radius = stroke * 0.6f, center = Offset(w / 2, w * 0.77f))
        }
        HealthState.FAILED -> {
            val octagon = Path().apply {
                for (i in 0 until 8) {
                    val angle = PI / 8 + i * PI / 4
                    val point = Offset(center.x + (w / 2) * cos(angle).toFloat(), center.y + (w / 2) * sin(angle).toFloat())
                    if (i == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
                }
                close()
            }
            drawPath(octagon, color)
            drawLine(onColor, Offset(w * 0.33f, w * 0.33f), Offset(w * 0.67f, w * 0.67f), stroke, StrokeCap.Round)
            drawLine(onColor, Offset(w * 0.67f, w * 0.33f), Offset(w * 0.33f, w * 0.67f), stroke, StrokeCap.Round)
        }
        HealthState.SUSPENDED -> {
            drawCircle(color, radius = w / 2 - stroke / 2, style = Stroke(stroke))
            drawLine(color, Offset(w * 0.4f, w * 0.32f), Offset(w * 0.4f, w * 0.68f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.6f, w * 0.32f), Offset(w * 0.6f, w * 0.68f), stroke, StrokeCap.Round)
        }
        HealthState.UNKNOWN -> {
            val diamond = Path().apply {
                moveTo(w / 2, stroke / 2)
                lineTo(w - stroke / 2, w / 2)
                lineTo(w / 2, w - stroke / 2)
                lineTo(stroke / 2, w / 2)
                close()
            }
            drawPath(diamond, color, style = Stroke(stroke))
            val hook = Path().apply {
                moveTo(w * 0.40f, w * 0.40f)
                cubicTo(w * 0.40f, w * 0.27f, w * 0.62f, w * 0.27f, w * 0.61f, w * 0.40f)
                cubicTo(w * 0.60f, w * 0.48f, w * 0.50f, w * 0.48f, w * 0.50f, w * 0.57f)
            }
            drawPath(hook, color, style = Stroke(stroke * 0.8f, cap = StrokeCap.Round))
            drawCircle(color, radius = stroke * 0.5f, center = Offset(w / 2, w * 0.70f))
        }
    }
}
