package io.github.sumirenokai.vesqen.ui.screens

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.sumirenokai.vesqen.R
import io.github.sumirenokai.vesqen.playback.UsbOutputStatus
import io.github.sumirenokai.vesqen.ui.components.ScrollEdgeHints
import io.github.sumirenokai.vesqen.ui.components.ScrollEdgeHintsKey
import io.github.sumirenokai.vesqen.ui.theme.VesqenTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * #416 L-4: a dialog body that scrolls marks the edge more text lies past. A long explanation at 200%
 * text, cut at the end of a paragraph, looked complete.
 */
class DialogScrollEdgeUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var previousScale = 1f

    // A dialog is its own window and takes Android's text size, not a test's LocalDensity, so the
    // device's text size is set for the test and restored after it, as DirectUsbPresentationUiTest does.
    @Before fun useLargeText() {
        previousScale = compose.activity.resources.configuration.fontScale
        setFontScale(2f)
        compose.waitUntil(10_000) { compose.activity.resources.configuration.fontScale == 2f }
    }

    @After fun restoreText() {
        setFontScale(previousScale)
        compose.waitUntil(10_000) { compose.activity.resources.configuration.fontScale == previousScale }
    }

    private fun setFontScale(scale: Float) {
        val command = instrumentation.uiAutomation.executeShellCommand("settings put system font_scale $scale")
        ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
    }

    @Test
    fun theDirectUsbExplanationMarksItsEndUntilItIsScrolledThere() {
        // The page is 320 dp wide; the dialog window takes its width from the device.
        compose.setContent {
            VesqenTheme(darkTheme = false) {
                Box(Modifier.width(320.dp)) {
                    AudioOutputScreen(outputStatus = UsbOutputStatus(directUsbAvailable = true), onSetUsbOutputMode = {}, onBack = {})
                }
            }
        }
        compose.onNodeWithTag("vesqen.settings.direct-usb-info").performScrollTo().performClick()
        val explanation = compose.activity.getString(R.string.usb_direct_intro_body)
        val body = compose.onNode(SemanticsMatcher.keyIsDefined(ScrollEdgeHintsKey) and hasAnyDescendant(hasText(explanation)))

        val range = body.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("At 200% text the explanation is taller than the dialog", range.maxValue() > 0f)
        assertEquals(0f, range.value())
        assertFalse("Nothing lies above the first line", body.hints().atStart())
        assertTrue("The bottom edge is marked while more text follows", body.hints().atEnd())

        body.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, range.maxValue() - range.value()) }
        compose.waitForIdle()
        assertEquals("Scrolled to the last line", range.maxValue(), range.value(), .5f)
        assertFalse("The mark goes once the last line shows", body.hints().atEnd())
        assertTrue("The top edge is marked instead", body.hints().atStart())
    }

    private fun SemanticsNodeInteraction.hints(): ScrollEdgeHints = fetchSemanticsNode().config[ScrollEdgeHintsKey]
}
