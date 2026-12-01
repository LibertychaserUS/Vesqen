package io.github.sumirenokai.vesqen.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #416 P-4: the banner's Settings button opened the app's details page even while Android would
 * still show its own dialog, and someone who only added a music folder was never asked.
 */
class NotificationPermissionRequestsTest {
    private val android13 = 33
    private val android12 = 32

    @Test
    fun theBannerAsksAndroidBeforeVesqenHasAsked() {
        assertEquals(
            NotificationAccessRoute.REQUEST_PERMISSION,
            notificationAccessRoute(android13, askedBefore = false, showRationale = false),
        )
    }

    @Test
    fun theBannerAsksAgainAfterOneRefusal() {
        assertEquals(
            NotificationAccessRoute.REQUEST_PERMISSION,
            notificationAccessRoute(android13, askedBefore = true, showRationale = true),
        )
    }

    @Test
    fun theBannerOpensNotificationSettingsOnceAndroidNoLongerAsks() {
        assertEquals(
            NotificationAccessRoute.OPEN_NOTIFICATION_SETTINGS,
            notificationAccessRoute(android13, askedBefore = true, showRationale = false),
        )
    }

    @Test
    fun beforeAndroid13TheBannerOpensNotificationSettings() {
        assertEquals(
            NotificationAccessRoute.OPEN_NOTIFICATION_SETTINGS,
            notificationAccessRoute(android12, askedBefore = false, showRationale = false),
        )
    }

    @Test
    fun aRefusalWithoutAnyReasonMeansAndroidShowedNoDialog() {
        assertTrue(notificationRequestWasNotShown(granted = false, rationaleBefore = false, rationaleAfter = false))
        // A first refusal in the dialog makes Android report a reason.
        assertFalse(notificationRequestWasNotShown(granted = false, rationaleBefore = false, rationaleAfter = true))
        // A second refusal in the dialog: the reason was there before it.
        assertFalse(notificationRequestWasNotShown(granted = false, rationaleBefore = true, rationaleAfter = false))
        assertFalse(notificationRequestWasNotShown(granted = true, rationaleBefore = false, rationaleAfter = false))
    }

    @Test
    fun addingAFolderAsksOnceOnAndroid13AndLater() {
        assertTrue(askForNotificationsAfterFolder(android13, granted = false, askedBefore = false))
        assertFalse(askForNotificationsAfterFolder(android13, granted = false, askedBefore = true))
        assertFalse(askForNotificationsAfterFolder(android13, granted = true, askedBefore = false))
        assertFalse(askForNotificationsAfterFolder(android12, granted = false, askedBefore = false))
    }
}
