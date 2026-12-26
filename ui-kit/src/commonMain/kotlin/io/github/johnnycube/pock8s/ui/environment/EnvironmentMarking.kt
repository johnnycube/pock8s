package io.github.johnnycube.pock8s.ui.environment

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.environment_development
import io.github.johnnycube.pock8s.ui.resources.environment_lab
import io.github.johnnycube.pock8s.ui.resources.environment_production
import io.github.johnnycube.pock8s.ui.resources.environment_staging
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * How an environment is marked without relying on colour. Production is hazard-hatched, staging dashed, development
 * solid, lab dotted: the band reads in greyscale and for colour-blind users, and production can never be mistaken for
 * the red of a failed status, because a status glyph is never striped.
 */
enum class EnvironmentPattern { HATCHED, DASHED, SOLID, DOTTED }

fun Environment.pattern(): EnvironmentPattern = when (this) {
    Environment.PRODUCTION -> EnvironmentPattern.HATCHED
    Environment.STAGING -> EnvironmentPattern.DASHED
    Environment.DEVELOPMENT -> EnvironmentPattern.SOLID
    Environment.LAB -> EnvironmentPattern.DOTTED
}

@Composable
fun environmentName(environment: Environment): String = stringResource(
    when (environment) {
        Environment.PRODUCTION -> Res.string.environment_production
        Environment.STAGING -> Res.string.environment_staging
        Environment.DEVELOPMENT -> Res.string.environment_development
        Environment.LAB -> Res.string.environment_lab
    },
)

/**
 * The environment edge of the dock, the rail and the breadcrumb: the one place the app uses colour boldly, so the
 * cluster you act on is never in doubt. Decorative for accessibility; the chip next to it names the environment.
 */
@Composable
fun EnvironmentBand(environment: Environment, modifier: Modifier = Modifier) {
    val colour = Pock8sTheme.colors.environment(environment)
    val ground = Pock8sTheme.colors.hatchGround(environment)
    Canvas(modifier) { drawPattern(environment.pattern(), colour, ground) }
}

/**
 * A small square in the environment's pattern, used next to the cluster code and in legends. A screen reader says the
 * environment's name for it; [named] is false only where the name stands beside it or the control's own description has it.
 */
@Composable
fun EnvironmentSwatch(environment: Environment, modifier: Modifier = Modifier, size: Dp = 12.dp, named: Boolean = true) {
    val colour = Pock8sTheme.colors.environment(environment)
    val ground = Pock8sTheme.colors.hatchGround(environment)
    val name = if (named) environmentName(environment) else null
    Canvas(modifier.size(size).then(if (name == null) Modifier else Modifier.semantics { contentDescription = name })) {
        when (environment.pattern()) {
            // A swatch is too small for dashes or dots to read; use the shape of the mark instead.
            EnvironmentPattern.HATCHED -> drawPattern(EnvironmentPattern.HATCHED, colour, ground, stripe = this.size.minDimension / 3f)
            EnvironmentPattern.DASHED -> {
                drawRect(colour, size = Size(this.size.width, this.size.height * 0.4f), topLeft = Offset(0f, this.size.height * 0.3f))
            }
            EnvironmentPattern.SOLID -> drawRect(colour)
            EnvironmentPattern.DOTTED -> drawCircle(colour, radius = this.size.minDimension * 0.4f)
        }
    }
}

/**
 * Swatch plus the environment's name: what an import review or a settings row shows. [ownStop] is false in a row that is one
 * control, whose words it is a part of.
 */
@Composable
fun EnvironmentTag(environment: Environment, modifier: Modifier = Modifier, ownStop: Boolean = true) {
    Row(
        if (ownStop) modifier.semantics(mergeDescendants = true) {} else modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EnvironmentSwatch(environment, named = false)
        Text(environmentName(environment), style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.text)
    }
}

private fun DrawScope.drawPattern(pattern: EnvironmentPattern, colour: Color, ground: Color, stripe: Float = 6.dp.toPx()) {
    val thickness = size.minDimension
    val length = size.maxDimension
    val horizontal = size.width >= size.height
    when (pattern) {
        EnvironmentPattern.SOLID -> drawRect(colour)
        EnvironmentPattern.HATCHED -> {
            drawRect(ground)
            clipRect {
                var start = -thickness
                while (start < length + thickness) {
                    val path = Path().apply {
                        if (horizontal) {
                            moveTo(start, size.height)
                            lineTo(start + stripe, size.height)
                            lineTo(start + stripe + thickness, 0f)
                            lineTo(start + thickness, 0f)
                        } else {
                            moveTo(0f, start)
                            lineTo(0f, start + stripe)
                            lineTo(size.width, start + stripe + thickness)
                            lineTo(size.width, start + thickness)
                        }
                        close()
                    }
                    drawPath(path, colour)
                    start += stripe * 2
                }
            }
        }
        EnvironmentPattern.DASHED -> {
            val dash = 12.dp.toPx()
            val gap = 5.dp.toPx()
            var start = 0f
            while (start < length) {
                val end = minOf(start + dash, length)
                if (horizontal) {
                    drawRect(colour, Offset(start, 0f), Size(end - start, size.height))
                } else {
                    drawRect(colour, Offset(0f, start), Size(size.width, end - start))
                }
                start += dash + gap
            }
        }
        EnvironmentPattern.DOTTED -> {
            val radius = thickness / 2f
            val step = thickness * 2.5f
            var position = radius
            while (position < length) {
                drawCircle(colour, radius, if (horizontal) Offset(position, size.height / 2) else Offset(size.width / 2, position))
                position += step
            }
        }
    }
}
