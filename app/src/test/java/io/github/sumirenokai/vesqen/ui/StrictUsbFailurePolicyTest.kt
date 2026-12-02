package io.github.sumirenokai.vesqen.ui

import io.github.sumirenokai.vesqen.playback.UsbOutputFailure
import io.github.sumirenokai.vesqen.playback.failureInterruptsUser
import io.github.sumirenokai.vesqen.playback.UsbOutputFailureOrigin
import io.github.sumirenokai.vesqen.playback.UsbOutputMode
import io.github.sumirenokai.vesqen.playback.UsbOutputPhase
import io.github.sumirenokai.vesqen.playback.UsbOutputStatus
import io.github.sumirenokai.vesqen.ui.screens.strictUsbSwitchEnabled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrictUsbFailurePolicyTest {
    @Test fun `only failures that block a user action interrupt with a dialog`() {
        val interrupting = setOf(
            UsbOutputFailureOrigin.USER_PLAYBACK,
            UsbOutputFailureOrigin.TRACK_TRANSITION,
            UsbOutputFailureOrigin.USER_MODE_CHANGE,
        )
        (UsbOutputFailureOrigin.entries + null).forEach { origin ->
            val status = UsbOutputStatus(
                mode = UsbOutputMode.STRICT_BIT_PERFECT,
                phase = UsbOutputPhase.FAILED,
                failure = UsbOutputFailure.NO_USB_AUDIO_DEVICE,
                failureOrigin = origin,
            )
            assertEquals(origin.toString(), origin in interrupting, status.failureInterruptsUser())
        }
        assertFalse(UsbOutputStatus(failureOrigin = UsbOutputFailureOrigin.USER_PLAYBACK).failureInterruptsUser())
    }

    @Test fun `unplugging stays nonmodal but losing permission during playback needs an explanation`() {
        val unplugged = UsbOutputStatus(mode = UsbOutputMode.STRICT_BIT_PERFECT, phase = UsbOutputPhase.FAILED,
            failure = UsbOutputFailure.DEVICE_DISCONNECTED, failureOrigin = UsbOutputFailureOrigin.USER_PLAYBACK)
        val revoked = unplugged.copy(failure = UsbOutputFailure.PLATFORM_ERROR, decisionCode = "direct_usb.usb_permission_revoked",
            failureOrigin = UsbOutputFailureOrigin.ROUTE_CHANGE)
        assertFalse(unplugged.failureInterruptsUser())
        assertTrue(revoked.failureInterruptsUser())
    }

    @Test fun `quality and trial pauses after a route change interrupt the user`() {
        fun failed(failure: UsbOutputFailure, code: String) = UsbOutputStatus(mode = UsbOutputMode.STRICT_BIT_PERFECT,
            phase = UsbOutputPhase.FAILED, failure = failure, decisionCode = code, failureOrigin = UsbOutputFailureOrigin.ROUTE_CHANGE)
        val lossy = failed(UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED, "strict_usb.pause_lossy_source")
        val dsd = failed(UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED, "strict_usb.pause_dsd_conversion")
        val trial = failed(UsbOutputFailure.TRIAL_ENDED, "strict_usb.trial_ended")
        for (status in listOf(lossy, dsd, trial)) {
            assertTrue(status.decisionCode, status.failureInterruptsUser())
            assertFalse(status.decisionCode, status.copy(failureOrigin = UsbOutputFailureOrigin.QUEUE_RESTORE).failureInterruptsUser())
        }
    }

    @Test fun `only a failed undo of the mixer setting leaves out the generic advice`() {
        UsbOutputFailure.entries.forEach { failure ->
            assertEquals(failure.name, failure != UsbOutputFailure.MIXER_CLEAR_FAILED, failure.dialogAddsGenericAdvice())
        }
    }

    @Test fun `a lapsed confirmation does not suggest another DAC`() {
        fun failed(failure: UsbOutputFailure, code: String) = UsbOutputStatus(
            mode = UsbOutputMode.STRICT_BIT_PERFECT,
            phase = UsbOutputPhase.FAILED,
            failure = failure,
            decisionCode = code,
        )
        listOf("direct_usb.introduction_confirmation_failed", "direct_usb.fixed_volume_confirmation_failed").forEach { code ->
            assertFalse(code, failed(UsbOutputFailure.PLATFORM_ERROR, code).dialogAddsGenericAdvice())
        }
        assertTrue(failed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.usb_transfer_failed").dialogAddsGenericAdvice())
        assertFalse(failed(UsbOutputFailure.MIXER_CLEAR_FAILED, "mixer_clear_failed").dialogAddsGenericAdvice())
    }

    @Test fun `a DSD stop on either strict path suggests no other DAC`() {
        fun failed(code: String) = UsbOutputStatus(
            mode = UsbOutputMode.STRICT_BIT_PERFECT,
            phase = UsbOutputPhase.FAILED,
            failure = UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED,
            decisionCode = code,
        )
        assertTrue(failed("strict_usb.source_dsd").stoppedForDsd)
        assertTrue(failed("direct_usb.source_dsd").stoppedForDsd)
        assertFalse(failed("direct_usb.source_not_lossless").stoppedForDsd)
        assertFalse(failed("strict_usb.source_format_unsupported").stoppedForDsd)
    }

    @Test fun `a saved strict mode turns off even where it can never turn on`() {
        assertTrue(strictUsbSwitchEnabled(canSetMode = true, platformUnavailable = true, strictOn = true))
        assertFalse(strictUsbSwitchEnabled(canSetMode = true, platformUnavailable = true, strictOn = false))
        assertTrue(strictUsbSwitchEnabled(canSetMode = true, platformUnavailable = false, strictOn = false))
        assertFalse(strictUsbSwitchEnabled(canSetMode = false, platformUnavailable = false, strictOn = true))
    }

    @Test fun `failure to release a DAC does not advise switching to the already selected system output`() {
        val status = UsbOutputStatus(
            mode = UsbOutputMode.SYSTEM,
            phase = UsbOutputPhase.FAILED,
            failure = UsbOutputFailure.PLATFORM_ERROR,
            decisionCode = "direct_usb.usb_transfer_failed",
        )
        assertFalse(status.dialogAddsGenericAdvice())
    }
}
