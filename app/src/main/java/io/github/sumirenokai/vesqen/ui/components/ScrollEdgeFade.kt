package io.github.sumirenokai.vesqen.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.sumirenokai.vesqen.ui.theme.LocalVesqenColors

/**
 * Fades the content at each edge of a scrolling area while more of it lies past that edge (#416 L-4,
 * L-7), with a 1 dp hairline on that edge when [hairline] is set. Place it before the scroll
 * modifier, so the hints stay on the viewport's edges rather than move with the content.
 *
 * Nothing animates: a fade shortens with the distance left to scroll and is gone at the end, so it
 * never covers the last line or tab, and reduced motion needs no other path.
 */
@Composable
internal fun Modifier.scrollEdgeFade(
    scroll: ScrollState,
    orientation: Orientation,
    length: Dp,
    hairline: Boolean = false,
): Modifier {
    val hairlineColor = LocalVesqenColors.current.hairline.takeIf { hairline }
    return this
        // An offscreen layer keeps DstIn to this content instead of punching through what is behind it.
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fadeLength = length.toPx()
            val before = scrollEdgeFadeLength(scroll.value, fadeLength)
            val after = scrollEdgeFadeLength(scroll.maxValue - scroll.value, fadeLength)
            val vertical = orientation == Orientation.Vertical
            // A horizontal scroll starts at the right in a right-to-left layout.
            val flipped = !vertical && layoutDirection == LayoutDirection.Rtl
            edgeHint(if (flipped) after else before, atEnd = false, vertical, hairlineColor)
            edgeHint(if (flipped) before else after, atEnd = true, vertical, hairlineColor)
        }
}

/** The fade at an edge: the full length while at least that much lies past it, then what is left. */
internal fun scrollEdgeFadeLength(hiddenPx: Int, fadeLengthPx: Float): Float =
    hiddenPx.coerceAtLeast(0).toFloat().coerceAtMost(fadeLengthPx)

/** One edge: [depth] px of fade from the top or left edge, or to the bottom or right one [atEnd]. */
private fun DrawScope.edgeHint(depth: Float, atEnd: Boolean, vertical: Boolean, hairline: Color?) {
    if (depth <= 0f) return
    val extent = if (vertical) size.height else size.width
    val start = if (atEnd) extent - depth else 0f
    val colors = if (atEnd) listOf(Color.Black, Color.Transparent) else listOf(Color.Transparent, Color.Black)
    drawRect(
        brush = if (vertical) Brush.verticalGradient(colors, start, start + depth) else Brush.horizontalGradient(colors, start, start + depth),
        topLeft = if (vertical) Offset(0f, start) else Offset(start, 0f),
        size = if (vertical) Size(size.width, depth) else Size(depth, size.height),
        blendMode = BlendMode.DstIn,
    )
    if (hairline != null) {
        val line = 1.dp.toPx()
        val at = if (atEnd) extent - line else 0f
        drawRect(
            color = hairline,
            topLeft = if (vertical) Offset(0f, at) else Offset(at, 0f),
            size = if (vertical) Size(size.width, line) else Size(line, size.height),
        )
    }
}
