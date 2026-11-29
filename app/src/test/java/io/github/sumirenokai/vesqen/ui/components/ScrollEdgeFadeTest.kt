package io.github.sumirenokai.vesqen.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/** #416 L-4, L-7: a scrolling area marks an edge only while content lies past it. */
class ScrollEdgeFadeTest {
    private val fade = 40f

    @Test
    fun anEdgeWithNothingPastItHasNoFade() {
        // At the top before scrolling, and at the bottom once scrolled to the end.
        assertEquals(0f, scrollEdgeFadeLength(hiddenPx = 0, fadeLengthPx = fade))
    }

    @Test
    fun anEdgeWithMoreTextPastItFadesItsFullLength() {
        assertEquals(fade, scrollEdgeFadeLength(hiddenPx = 400, fadeLengthPx = fade))
    }

    @Test
    fun theFadeShortensNearTheEndSoTheLastLineIsNeverCovered() {
        assertEquals(12f, scrollEdgeFadeLength(hiddenPx = 12, fadeLengthPx = fade))
    }

    @Test
    fun aNegativeDistanceDuringOverscrollCountsAsNothingPastTheEdge() {
        assertEquals(0f, scrollEdgeFadeLength(hiddenPx = -8, fadeLengthPx = fade))
    }
}
