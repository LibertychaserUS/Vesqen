package io.github.sumirenokai.vesqen.ui.screens

import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #416 L-7: the Library's tab row in pixels at density 1. Its content is 24 + six tabs 20 apart + 24
 * wide: Songs 24..74, Albums 94..150, Artists 170..226, Folders 246..306, Genres 326..380 and
 * Playlists 400..464, so 488 in all; a 360 px window scrolls up to 128.
 */
class LibraryTabScrollTargetTest {
    private val margin = 24
    private val viewport = 360
    private val max = 128

    private fun target(start: Int, end: Int, current: Int) =
        libraryTabScrollTarget(start, end, margin, current, viewport, max)

    @Test
    fun theLastTabScrollsToTheEndWithItsMargin() {
        assertEquals(max, target(400, 464, current = 0))
    }

    @Test
    fun theFirstTabScrollsBackToTheStartWithItsMargin() {
        // Bringing only the tab into view stopped at 24, with "Songs" on the window's edge.
        assertEquals(0, target(24, 74, current = max))
        assertEquals(0, target(24, 74, current = 24))
    }

    @Test
    fun aTabAlreadyInViewWithItsMarginKeepsTheRowStill() {
        assertEquals(40, target(170, 226, current = 40))
    }

    @Test
    fun aTabCutAtTheEndMovesJustEnoughToShowItsMargin() {
        // Genres ends at 380; with its margin that is 404, 44 past the window at 0.
        assertEquals(44, target(326, 380, current = 0))
    }

    @Test
    fun aTabCutAtTheStartMovesJustEnoughToShowItsMargin() {
        assertEquals(70, target(94, 150, current = 100))
    }

    @Test
    fun aTabWiderThanTheWindowShowsItsStart() {
        assertEquals(76, libraryTabScrollTarget(100, 700, margin, current = 0, viewport = 300, max = 500))
    }

    @Test
    fun aRowThatFitsNeverScrolls() {
        assertEquals(0, libraryTabScrollTarget(400, 464, margin, current = 0, viewport = 600, max = 0))
    }

    // The row inside its margin is 440 px wide. Placement reports each tab's left edge, so in a
    // right-to-left layout Songs, the first tab, sits at 390 and Playlists, the last, at 0.
    private val rowWidth = 440

    @Test
    fun aTabStartsAtItsPlacementInALeftToRightLayout() {
        assertEquals(24, libraryTabStart(x = 0, width = 50, rowWidth, margin, LayoutDirection.Ltr))
        assertEquals(400, libraryTabStart(x = 376, width = 64, rowWidth, margin, LayoutDirection.Ltr))
    }

    @Test
    fun aTabStartsFromTheRightEdgeInARightToLeftLayout() {
        // The scroll counts from the start edge; taking the left edge as the start put Songs at 414.
        assertEquals(24, libraryTabStart(x = 390, width = 50, rowWidth, margin, LayoutDirection.Rtl))
        assertEquals(400, libraryTabStart(x = 0, width = 64, rowWidth, margin, LayoutDirection.Rtl))
    }

    @Test
    fun theChosenTabScrollsTheSameWayInARightToLeftLayout() {
        fun rtlTarget(x: Int, width: Int, current: Int): Int {
            val start = libraryTabStart(x, width, rowWidth, margin, LayoutDirection.Rtl)
            return target(start, start + width, current)
        }
        // Songs, selected when the Library opens, keeps the row at its start instead of sending it
        // to the end; Playlists then takes the row to the end, and Songs brings it back.
        assertEquals(0, rtlTarget(x = 390, width = 50, current = 0))
        assertEquals(max, rtlTarget(x = 0, width = 64, current = 0))
        assertEquals(0, rtlTarget(x = 390, width = 50, current = max))
    }
}
