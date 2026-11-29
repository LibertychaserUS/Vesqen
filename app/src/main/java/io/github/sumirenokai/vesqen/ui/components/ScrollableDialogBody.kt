package io.github.sumirenokai.vesqen.ui.components

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.sumirenokai.vesqen.ui.theme.VesqenSpacing

/**
 * The body of an AlertDialog that scrolls when it does not fit (#416 L-4). While text lies past an
 * edge, that edge shows a 1 dp hairline and a short fade, so a body cut at the end of a paragraph no
 * longer looks complete; see [scrollEdgeFade].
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
            .scrollEdgeFade(scroll, Orientation.Vertical, length = VesqenSpacing.md, hairline = true)
            .verticalScroll(scroll),
        verticalArrangement = verticalArrangement,
        content = content,
    )
}
