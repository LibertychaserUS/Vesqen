package io.github.sumirenokai.vesqen.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import io.github.sumirenokai.vesqen.ui.theme.LocalVesqenColors
import io.github.sumirenokai.vesqen.ui.theme.VesqenSpacing

/**
 * The body of an AlertDialog that scrolls when it does not fit (#416 L-4). While text lies past an
 * edge, that edge shows a 1 dp hairline and a short fade, so a body cut at the end of a paragraph no
 * longer looks complete. Nothing animates: the fade shortens with the distance left to scroll and is
 * gone at the end, so it never covers the last line and reduced motion needs no other path.
 */
@Composable
internal fun ScrollableDialogBody(
    modifier: Modifier = Modifier,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    Column(
        modifier = modifier
            .scrollEdgeHints(scroll)
            .verticalScroll(scroll),
        verticalArrangement = verticalArrangement,
        content = content,
    )
}

/** The fade at an edge: the full length while at least that much lies past it, then what is left. */
internal fun scrollEdgeFadeLength(hiddenPx: Int, fadeLengthPx: Float): Float =
    hiddenPx.coerceAtLeast(0).toFloat().coerceAtMost(fadeLengthPx)

private val EdgeFadeLength = VesqenSpacing.md

/** Drawn outside the scroll so the hints stay on the viewport's edges, not on the content. */
@Composable
private fun Modifier.scrollEdgeHints(scroll: ScrollState): Modifier {
    val hairline = LocalVesqenColors.current.hairline
    return this
        // An offscreen layer keeps DstIn to this body instead of punching through the dialog.
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fadeLength = EdgeFadeLength.toPx()
            val line = 1.dp.toPx()
            val top = scrollEdgeFadeLength(scroll.value, fadeLength)
            val bottom = scrollEdgeFadeLength(scroll.maxValue - scroll.value, fadeLength)
            if (top > 0f) {
                drawRect(
                    brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = top),
                    size = Size(size.width, top),
                    blendMode = BlendMode.DstIn,
                )
                drawRect(hairline, size = Size(size.width, line))
            }
            if (bottom > 0f) {
                drawRect(
                    brush = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - bottom, endY = size.height),
                    topLeft = Offset(0f, size.height - bottom),
                    size = Size(size.width, bottom),
                    blendMode = BlendMode.DstIn,
                )
                drawRect(hairline, topLeft = Offset(0f, size.height - line), size = Size(size.width, line))
            }
        }
}
