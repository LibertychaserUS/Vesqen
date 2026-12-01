package io.github.sumirenokai.vesqen.ui

import android.content.Context
import android.os.Build
import androidx.core.content.edit

/**
 * #416 P-4: whether Vesqen has asked Android for the notification permission (Android 13 and later).
 * Android shows its dialog the first time and again after one refusal, when it also reports that a
 * reason should be given; after a second refusal it answers at once without a dialog, and only the
 * app's notification settings can turn notifications on. Only this local flag is kept.
 */
class NotificationPermissionRequests(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    val asked: Boolean
        get() = preferences.getBoolean(KEY_ASKED, false)

    fun markAsked() {
        preferences.edit { putBoolean(KEY_ASKED, true) }
    }

    private companion object {
        const val PREFERENCES_NAME = "notification_permission"
        const val KEY_ASKED = "asked"
    }
}

/** Where the Settings button of "Playback notifications are off" leads. */
internal enum class NotificationAccessRoute { REQUEST_PERMISSION, OPEN_NOTIFICATION_SETTINGS }

/**
 * Android's own dialog while it will still show one: on Android 13 and later, before Vesqen has
 * asked, or after a single refusal ([showRationale]). Otherwise, and before Android 13, where there is
 * no runtime permission, the app's notification settings.
 */
internal fun notificationAccessRoute(sdkInt: Int, askedBefore: Boolean, showRationale: Boolean): NotificationAccessRoute =
    if (sdkInt >= Build.VERSION_CODES.TIRAMISU && (!askedBefore || showRationale)) {
        NotificationAccessRoute.REQUEST_PERMISSION
    } else {
        NotificationAccessRoute.OPEN_NOTIFICATION_SETTINGS
    }

/**
 * A refusal with no reason to give, before or after the request, means Android answered without
 * showing its dialog: it was refused for good before this flag existed. The banner then goes on to
 * the settings, so its button never does nothing. A first refusal in the dialog reports a reason.
 */
internal fun notificationRequestWasNotShown(granted: Boolean, rationaleBefore: Boolean, rationaleAfter: Boolean): Boolean =
    !granted && !rationaleBefore && !rationaleAfter

/**
 * Someone who adds a music folder instead of allowing music access never saw the request that
 * follows that permission. After a folder is added, Android 13 and later ask once.
 */
internal fun askForNotificationsAfterFolder(sdkInt: Int, granted: Boolean, askedBefore: Boolean): Boolean =
    sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && !askedBefore
