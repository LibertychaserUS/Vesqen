package io.github.sumirenokai.vesqen.playback

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ContextWrapper
import android.content.res.Resources
import io.github.sumirenokai.vesqen.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackProblemNotificationTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)
    // Host unit tests do not package the app's resource table; text itself is covered by UI tests.
    private val notificationContext = object : ContextWrapper(app) {
        @Suppress("DEPRECATION")
        private val strings = object : Resources(app.assets, app.resources.displayMetrics, app.resources.configuration) {
            override fun getText(id: Int): CharSequence =
                if (id == R.string.playback_problem_notification_title) "%s" else "Playback test text"
        }

        override fun getResources() = strings
    }

    @Before
    fun allowNotifications() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun `foreground interruption reaches the dialog state without a notification`() {
        val interruptions = PlaybackInterruptions()
        val notification = PlaybackProblemNotification(notificationContext)
        interruptions.interrupted(PlaybackProblem.DECODER_FAILURE, "entry", "Track")
        notification.update(interruptions.current.value, activityVisible = true)

        assertEquals(PlaybackProblem.DECODER_FAILURE, interruptions.current.value?.kind)
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test
    fun `background notice recovers the dialog after process recreation exactly once`() {
        postTrackNotification()
        val recreated = PlaybackInterruptions()
        val notification = PlaybackProblemNotification(notificationContext)
        notification.update(recreated.current.value, activityVisible = false)
        assertEquals("startup keeps the posted notice", 1, manager.activeNotifications.size)

        notification.onForeground(recreated)

        val notice = requireNotNull(recreated.current.value)
        assertEquals(PlaybackProblem.DECODER_FAILURE, notice.kind)
        assertEquals("entry", notice.queueEntryId)
        assertEquals("Track", notice.trackTitle)
        assertEquals(0, manager.activeNotifications.size)
        notification.onForeground(recreated)
        assertEquals(notice, recreated.current.value)
        recreated.acknowledge(notice.id)
        notification.onForeground(recreated)
        assertNull(recreated.current.value)
    }

    @Test
    fun `background playback after process recreation retires the earlier pause`() {
        postTrackNotification()
        val recreated = PlaybackInterruptions()
        val notification = PlaybackProblemNotification(notificationContext)
        notification.update(recreated.current.value, activityVisible = false)
        assertEquals(1, manager.activeNotifications.size)

        notification.onPlaybackResumed()
        assertEquals(0, manager.activeNotifications.size)
        notification.onForeground(recreated)

        assertNull(recreated.current.value)
    }

    @Test
    fun `a strict notification restores the failure needed by the dialog`() {
        val old = PlaybackInterruptions()
        old.strictPaused(
            UsbOutputStatus(
                mode = UsbOutputMode.STRICT_BIT_PERFECT,
                phase = UsbOutputPhase.FAILED,
                failure = UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED,
                decisionCode = "direct_usb.no_matching_direct_format",
                failureOrigin = UsbOutputFailureOrigin.TRACK_TRANSITION,
                deviceName = "Private DAC",
            ),
            null,
        )
        PlaybackProblemNotification(notificationContext).update(old.current.value, activityVisible = false)
        assertEquals(1, manager.activeNotifications.size)

        val recreated = PlaybackInterruptions()
        PlaybackProblemNotification(app).onForeground(recreated)

        val status = recreated.current.value?.strictOutput
        assertEquals("direct_usb.no_matching_direct_format", status?.decisionCode)
        assertEquals(UsbOutputFailureOrigin.TRACK_TRANSITION, status?.failureOrigin)
        assertNull(status?.deviceName)
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test
    fun `legacy notice remains visible when no dialog can be restored`() {
        postTrackNotification()
        val shown = manager.activeNotifications.single()
        manager.notify(
            shown.id,
            Notification.Builder(app, shown.notification.channelId)
                .setSmallIcon(shown.notification.smallIcon)
                .setContentTitle("Legacy")
                .build(),
        )

        val recreated = PlaybackInterruptions()
        PlaybackProblemNotification(app).onForeground(recreated)

        assertNull(recreated.current.value)
        assertEquals(1, manager.activeNotifications.size)
    }

    private fun postTrackNotification() {
        val old = PlaybackInterruptions()
        old.interrupted(PlaybackProblem.DECODER_FAILURE, "entry", "Track")
        PlaybackProblemNotification(notificationContext).update(old.current.value, activityVisible = false)
        val notification = manager.activeNotifications.single().notification
        assertNotNull(notification.contentIntent)
    }
}
