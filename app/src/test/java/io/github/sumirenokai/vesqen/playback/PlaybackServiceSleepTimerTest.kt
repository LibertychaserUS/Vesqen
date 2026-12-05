package io.github.sumirenokai.vesqen.playback

import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import io.github.sumirenokai.vesqen.VesqenApplication
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = VesqenApplication::class)
@LooperMode(LooperMode.Mode.PAUSED)
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackServiceSleepTimerTest {
    private val lifecycle = Robolectric.buildService(PlaybackService::class.java).create()
    private val service = lifecycle.get()
    private val output = (service.application as VesqenApplication).usbOutputStateRepository
    private val controller = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
        service.packageName, Process.myPid(), Process.myUid(), MediaLibraryInfo.VERSION_INT,
        MediaLibraryInfo.INTERFACE_VERSION, true, Bundle.EMPTY, true,
    )
    private val session = checkNotNull(service.onGetSession(controller))
    private val main = shadowOf(Looper.getMainLooper())

    @After
    fun close() {
        lifecycle.destroy()
    }

    @Test
    fun `first-use USB explanation keeps the countdown through resume`() {
        verifyConsent(DIRECT_USB_INTRODUCTION, UsbOutputPhase.APPLYING)
    }

    @Test
    fun `fixed-volume confirmation keeps the countdown through resume`() {
        verifyConsent(FIXED_VOLUME_CONFIRMATION, UsbOutputPhase.AVAILABLE)
    }

    @Test
    fun `terminal strict output failure cancels the countdown`() {
        startCountdown()
        session.player.pause()
        main.idle()
        publish(UsbOutputPhase.FAILED, "direct_usb.disconnected", UsbOutputFailure.DEVICE_DISCONNECTED)

        assertEquals(SleepTimerMode.OFF, timerState().mode)
    }

    private fun verifyConsent(decision: String, phase: UsbOutputPhase) {
        val original = startCountdown()
        val obligation = ReflectionHelpers.getField<MediaButtonStartObligation>(service, "mediaButtonStart")
        session.player.pause()
        main.idle()
        obligation.open(enteredForeground = true)

        publish(phase, decision)
        assertEquals(MediaButtonStartObligation.Ending.NONE, obligation.endWithoutPlayback(mediaInForeground = false))
        assertEquals("Countdown while waiting for consent", original, timerState())

        // Deliver the post-consent status and resume at the same player boundary as the USB coordinator.
        main.idleFor(Duration.ofSeconds(10))
        publish(UsbOutputPhase.APPLYING, "direct_usb.configuring")
        session.player.play()
        main.idle()
        assertTrue(session.player.playWhenReady)
        assertEquals("Countdown after resuming", original, timerState())

        val deadline = checkNotNull(original.deadlineElapsedRealtimeMs)
        main.idleFor(Duration.ofMillis(deadline - SystemClock.elapsedRealtime() - 1))
        assertTrue(session.player.playWhenReady)
        main.idleFor(Duration.ofMillis(1))
        assertFalse(session.player.playWhenReady)
        assertEquals(SleepTimerMode.OFF, timerState().mode)
    }

    private fun startCountdown(): SleepTimerState {
        val wrapped = (session.player as? DeviceVolumeSessionPlayer)?.wrappedPlayer ?: session.player
        val player = (wrapped as PlayOrderSessionPlayer).exoPlayer
        player.setMediaSource(SilenceMediaSource(120_000_000L))
        player.prepare()
        player.play()
        main.idle()
        val callback = ReflectionHelpers.getField<MediaSession.Callback>(service, "sessionCallback")
        val result = callback.onCustomCommand(
            session, controller, SessionCommand(SleepTimerSessionContract.SET_ACTION, Bundle.EMPTY),
            SleepTimerSessionContract.arguments(SleepTimerRequest.Countdown(60_000L, false)),
        ).get()
        assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
        return timerState().also { assertEquals(SleepTimerMode.COUNTDOWN, it.mode) }
    }

    private fun timerState() = checkNotNull(SleepTimerSessionContract.fromExtras(session.sessionExtras))

    private fun publish(phase: UsbOutputPhase, decision: String, failure: UsbOutputFailure? = null) {
        output.publish(UsbOutputStatus(
            mode = UsbOutputMode.STRICT_BIT_PERFECT,
            phase = phase,
            decisionCode = decision,
            failure = failure,
            failureOrigin = UsbOutputFailureOrigin.USER_PLAYBACK,
            generation = output.snapshot().generation + 1,
        ))
        main.idle()
    }
}
