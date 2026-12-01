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

    // A lazy list such as Jump to letter: 27 rows of 48 px in a 400 px window.

    @Test
    fun aLazyListAtItsFirstItemHidesOnlyThatItemsScrolledPart() {
        assertEquals(0, lazyListHiddenBefore(firstVisibleIndex = 0, firstVisibleOffset = 0))
        assertEquals(12, lazyListHiddenBefore(firstVisibleIndex = 0, firstVisibleOffset = 12))
    }

    @Test
    fun aLazyListPastItsFirstItemFadesItsStartFully() {
        val hidden = lazyListHiddenBefore(firstVisibleIndex = 3, firstVisibleOffset = 0)
        assertEquals(fade, scrollEdgeFadeLength(hidden, fade))
    }

    @Test
    fun aLazyListBeforeItsLastItemFadesItsEndFully() {
        // The window shows rows 0 to 8; row 8 ends at 432, past the window's 400.
        val hidden = lazyListHiddenAfter(lastVisibleIndex = 8, lastVisibleEnd = 432, itemCount = 27, viewportEnd = 400)
        assertEquals(fade, scrollEdgeFadeLength(hidden, fade))
    }

    @Test
    fun aLazyListShowingItsLastItemHidesWhatIsLeftOfIt() {
        assertEquals(12, lazyListHiddenAfter(lastVisibleIndex = 26, lastVisibleEnd = 412, itemCount = 27, viewportEnd = 400))
        // Scrolled to the end, the last row ends on the window's edge and the end has no fade.
        val atEnd = lazyListHiddenAfter(lastVisibleIndex = 26, lastVisibleEnd = 400, itemCount = 27, viewportEnd = 400)
        assertEquals(0f, scrollEdgeFadeLength(atEnd, fade))
    }

    @Test
    fun aLazyListThatFitsHasNoEndFade() {
        val hidden = lazyListHiddenAfter(lastVisibleIndex = 2, lastVisibleEnd = 144, itemCount = 3, viewportEnd = 400)
        assertEquals(0f, scrollEdgeFadeLength(hidden, fade))
    }
}
