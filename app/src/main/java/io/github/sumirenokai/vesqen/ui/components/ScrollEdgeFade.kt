package io.github.sumirenokai.vesqen.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.sumirenokai.vesqen.ui.theme.LocalVesqenColors

/**
 * Fades the content at each edge of a scrolling area while more of it lies past that edge (#416 L-4,
 * L-7), with a 1 dp hairline on that edge when [hairline] is set. Place it before the scroll
 * modifier, so the hints stay on the viewport's edges rather than move with the content. The
 * hairline stops [hairlineInset] short of each end of its edge.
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
    hairlineInset: Dp = 0.dp,
): Modifier = edgeFade(
    orientation = orientation,
    length = length,
    hairline = hairline,
    hairlineInset = hairlineInset,
    hiddenBefore = { scroll.value },
    hiddenAfter = { scroll.maxValue - scroll.value },
)

/**
 * The same hints on a lazy list that is not reversed (#416 L-4, the Jump to letter list). A lazy
 * list knows how far it reaches past an edge only while its first or last item shows; further in,
 * at least a whole item lies past the edge, which counts as a full fade.
 */
@Composable
internal fun Modifier.scrollEdgeFade(
    list: LazyListState,
    orientation: Orientation,
    length: Dp,
    hairline: Boolean = false,
): Modifier = edgeFade(
    orientation = orientation,
    length = length,
    hairline = hairline,
    hairlineInset = 0.dp,
    hiddenBefore = { lazyListHiddenBefore(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) },
    hiddenAfter = {
        val info = list.layoutInfo
        info.visibleItemsInfo.lastOrNull()?.let { last ->
            lazyListHiddenAfter(last.index, last.offset + last.size, info.totalItemsCount, info.viewportEndOffset)
        } ?: 0
    },
)

/** [hiddenBefore] and [hiddenAfter] are read while drawing, so scrolling redraws without recomposing. */
@Composable
private fun Modifier.edgeFade(
    orientation: Orientation,
    length: Dp,
    hairline: Boolean,
    hairlineInset: Dp,
    hiddenBefore: () -> Int,
    hiddenAfter: () -> Int,
): Modifier {
    val hairlineColor = LocalVesqenColors.current.hairline.takeIf { hairline }
    return this
        // Tests read whether each hint shows; a hint is drawn exactly while something lies past its edge.
        .semantics { this[ScrollEdgeHintsKey] = ScrollEdgeHints({ hiddenBefore() > 0 }, { hiddenAfter() > 0 }) }
        // An offscreen layer keeps DstIn to this content instead of punching through what is behind it.
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fadeLength = length.toPx()
            val before = scrollEdgeFadeLength(hiddenBefore(), fadeLength)
            val after = scrollEdgeFadeLength(hiddenAfter(), fadeLength)
            val vertical = orientation == Orientation.Vertical
            // A horizontal scroll starts at the right in a right-to-left layout.
            val flipped = !vertical && layoutDirection == LayoutDirection.Rtl
            val inset = hairlineInset.toPx()
            edgeHint(if (flipped) after else before, atEnd = false, vertical, hairlineColor, inset)
            edgeHint(if (flipped) before else after, atEnd = true, vertical, hairlineColor, inset)
        }
}

/**
 * The hints [scrollEdgeFade] draws, for tests: whether the edge where the scroll starts, and the one
 * where it ends, shows a hint now. Each is read when asked, as ScrollAxisRange is, so it follows the
 * scroll. Accessibility services do not read it; the scroll's own semantics already tell them there
 * is more.
 */
internal class ScrollEdgeHints(val atStart: () -> Boolean, val atEnd: () -> Boolean)

internal val ScrollEdgeHintsKey = SemanticsPropertyKey<ScrollEdgeHints>("ScrollEdgeHints")

/** The fade at an edge: the full length while at least that much lies past it, then what is left. */
internal fun scrollEdgeFadeLength(hiddenPx: Int, fadeLengthPx: Float): Float =
    hiddenPx.coerceAtLeast(0).toFloat().coerceAtMost(fadeLengthPx)

/** Pixels of a lazy list past its start edge: the first item's scrolled part, or more than any fade. */
internal fun lazyListHiddenBefore(firstVisibleIndex: Int, firstVisibleOffset: Int): Int =
    if (firstVisibleIndex > 0) Int.MAX_VALUE else firstVisibleOffset

/** Pixels past its end edge: what is left of the last item, or more than any fade before it shows. */
internal fun lazyListHiddenAfter(lastVisibleIndex: Int, lastVisibleEnd: Int, itemCount: Int, viewportEnd: Int): Int =
    if (lastVisibleIndex < itemCount - 1) Int.MAX_VALUE else lastVisibleEnd - viewportEnd

/**
 * One edge: [depth] px of fade from the top or left edge, or to the bottom or right one [atEnd]. The
 * fade spans the whole edge; the hairline stops [hairlineInset] px short of each end.
 */
private fun DrawScope.edgeHint(depth: Float, atEnd: Boolean, vertical: Boolean, hairline: Color?, hairlineInset: Float) {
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
            topLeft = if (vertical) Offset(hairlineInset, at) else Offset(at, hairlineInset),
            size = if (vertical) Size(size.width - hairlineInset * 2, line) else Size(line, size.height - hairlineInset * 2),
        )
    }
}
