package io.github.johnnycube.pock8s.ui.activity

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.text.TextStyle
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

/** Test tag of every [Skeleton] container. */
const val SKELETON_TAG: String = "skeleton"

/** Test tag of every [StaleContent] while it is stale. */
const val STALE_CONTENT_TAG: String = "stale-content"

/**
 * Placeholders for content that has not arrived, drawn in the geometry of the real rows, so nothing moves when the
 * data replaces them. A feature builds its skeleton rows from [SkeletonLine] and [SkeletonBlock] with the same heights,
 * paddings and text styles as its real rows, and shows them only while [rememberActivityShown] is true, together with
 * the [ActivityBar]: a fast answer goes from blank straight to content.
 *
 * Skeletons are static: the bar above them already moves, and a second motion would compete with it. The container is
 * one stop for screen readers, an indeterminate progress node with [description] ("Loading pods in shop"), announced
 * politely once when it appears; the shapes themselves are decoration. When it carries the description, pass null to the
 * pane's bar, also once the answer is there: the bar outlives the placeholders by the rest of its minimum time.
 */
@Composable
fun Skeleton(description: String?, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .testTag(SKELETON_TAG)
            .clearAndSetSemantics {
                if (description != null) {
                    contentDescription = description
                    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                    liveRegion = LiveRegionMode.Polite
                }
            },
        content = content,
    )
}

/** Fill of every placeholder: the hairline colour, so skeletons sit in the chrome's own grey and never pass for data. */
val skeletonColor: Color
    @Composable get() = Pock8sTheme.colors.line.copy(alpha = SKELETON_ALPHA)

/**
 * One line of text in [style] that has not arrived. It is measured as a line of that text is, so the row keeps its
 * height to the pixel when the text comes, with a rounded bar of about the text's x-height inside. Set the width with
 * [modifier]; vary it between rows so a column of placeholders does not read as a table of equal values.
 */
@Composable
fun SkeletonLine(style: TextStyle, modifier: Modifier = Modifier) {
    val barHeight = with(LocalDensity.current) { style.fontSize.toPx() * BAR_TO_FONT }
    val color = skeletonColor
    BasicText(
        text = " ",
        modifier = modifier.clearAndSetSemantics {}.drawBehind {
            val top = (size.height - barHeight) / 2
            drawRoundRect(color, Offset(0f, top), Size(size.width, barHeight), CornerRadius(barHeight / 2))
        },
        style = style.copy(color = Color.Transparent),
        maxLines = 1,
    )
}

/** A placeholder of a fixed shape: a status glyph, a chip, an avatar. Size it with [modifier]. */
@Composable
fun SkeletonBlock(shape: Shape, modifier: Modifier = Modifier) {
    Box(modifier.background(skeletonColor, shape))
}

/**
 * Content of a previous scope, kept on screen while the new scope loads: after a namespace switch the old rows stay in
 * place instead of the page going blank, and the new rows replace them where they stand. While [stale] the content is
 * dimmed, takes no taps, cannot be focused, and screen readers hear only [description] ("Loading pods in kube-system"),
 * politely and once, so rows of the old namespace never pass for the new one's.
 *
 * Dimmed, its words are below 4.5:1. This is the one deliberate exception to the contrast the app keeps: nobody needs to read
 * or use what is about to be replaced, and in full ink it would pass for the current data. So it never stands alone:
 * an [ActivityBar] runs over it for as long as it is [stale] (see `atOnce` of [rememberActivityShown]), with a null
 * description, since this one speaks. Content that stays, because nothing replaces it, is `EarlierContent` instead.
 */
@Composable
fun StaleContent(stale: Boolean, description: String, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val timing = LocalActivityTiming.current
    val alpha by animateFloatAsState(
        targetValue = if (stale) STALE_ALPHA else 1f,
        animationSpec = tween(timing.fade.inWholeMilliseconds.toInt()),
        label = "stale-content",
    )
    Box(
        modifier
            .graphicsLayer { this.alpha = alpha }
            .then(
                if (stale) {
                    Modifier
                        .testTag(STALE_CONTENT_TAG)
                        .clearAndSetSemantics {
                            contentDescription = description
                            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                            liveRegion = LiveRegionMode.Polite
                        }
                        .focusProperties { onEnter = { cancelFocusChange() } }
                        .focusGroup()
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.TopStart,
    ) {
        content()
        if (stale) {
            // On top of the content and hit first: every touch, click and scroll ends here.
            Box(
                Modifier.matchParentSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                },
            )
        }
    }
}

/** Dimmed like disabled content: enough to keep the place, too faint to pass for the current data. */
private const val STALE_ALPHA = 0.38f
private const val SKELETON_ALPHA = 0.7f

/** About the x-height of the bundled sans and mono faces. */
private const val BAR_TO_FONT = 0.6f
