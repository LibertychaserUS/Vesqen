package io.github.sumirenokai.vesqen.ui.screens

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #416 L-5: at 320 dp the lyrics message cut Import lyrics in half. It now gives way in steps. At
 * density 1 a pixel is a dp: roomy spacing is 16 dp padding and 12 dp gaps, tight is 8 and 8.
 */
class LyricsMessageFormTest {
    private val density = Density(1f)

    // The 320 dp phone of the report at default text: a 22 dp title, a three-line folder hint and a 48 dp button.
    private fun noLyrics(available: Int) = lyricsMessageForm(
        availablePx = available, titlePx = 22, bodyPx = 0, hintPx = 69, buttonPx = 48, density = density,
    )

    @Test
    fun aTallStageShowsTheWholeMessage() {
        // 16 + 22 + 12 + 69 + 12 + 48 + 16
        assertEquals(LyricsMessageForm.FULL, noLyrics(195))
    }

    @Test
    fun theFolderHintGoesFirst() {
        // About what the reported 320 x 569 dp phone gave the stage.
        assertEquals(LyricsMessageForm.WITHOUT_HINT, noLyrics(161))
        // 16 + 22 + 12 + 48 + 16
        assertEquals(LyricsMessageForm.WITHOUT_HINT, noLyrics(114))
    }

    @Test
    fun thenTheSpacingTightens() {
        // 8 + 22 + 8 + 48 + 8
        assertEquals(LyricsMessageForm.TIGHT, noLyrics(113))
        assertEquals(LyricsMessageForm.TIGHT, noLyrics(94))
    }

    @Test
    fun aReasonStaysUntilOnlyTheTitleAndTheButtonFit() {
        fun unreadable(available: Int) = lyricsMessageForm(
            availablePx = available, titlePx = 22, bodyPx = 46, hintPx = 0, buttonPx = 48, density = density,
        )
        // 16 + 22 + 12 + 46 + 12 + 48 + 16
        assertEquals(LyricsMessageForm.FULL, unreadable(172))
        // 8 + 22 + 8 + 46 + 8 + 48 + 8
        assertEquals(LyricsMessageForm.TIGHT, unreadable(148))
        assertEquals(LyricsMessageForm.TITLE_AND_BUTTON, unreadable(147))
    }

    @Test
    fun withoutRoomEvenForTheTitleAndButtonTheLeastFormScrolls() {
        assertEquals(LyricsMessageForm.TITLE_AND_BUTTON, noLyrics(40))
    }

    @Test
    fun withoutAButtonNothingNeedsKeepingWholeSoTheMessageStaysComplete() {
        assertEquals(
            LyricsMessageForm.FULL,
            lyricsMessageForm(availablePx = 40, titlePx = 22, bodyPx = 46, hintPx = 69, buttonPx = 0, density = density),
        )
    }

    @Test
    fun spacingScalesWithDensity() {
        // At density 2 the 16 dp padding and 12 dp gap are 32 and 24 px: 2 x 32 + 24 + 44 + 96 = 228.
        val twice = Density(2f)
        fun form(available: Int) = lyricsMessageForm(
            availablePx = available, titlePx = 44, bodyPx = 0, hintPx = 0, buttonPx = 96, density = twice,
        )
        assertEquals(LyricsMessageForm.FULL, form(228))
        assertEquals(LyricsMessageForm.TIGHT, form(227))
    }
}
