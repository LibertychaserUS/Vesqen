package io.github.sumirenokai.vesqen.playback

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.sumirenokai.vesqen.MainActivity
import io.github.sumirenokai.vesqen.R

/**
 * #344: tells a listener who is not looking at the app why playback stopped (owner, 2026-11-24).
 * Opening it shows the app's own explanation, which replaces it. Quiet: no sound or vibration.
 */
internal class PlaybackProblemNotification(private val context: Context) {
    private var observedInterruption = false

    fun onForeground(interruptions: PlaybackInterruptions) {
        if (interruptions.current.value == null) {
            val pending = context.getSystemService(NotificationManager::class.java)?.activeNotifications
                ?.firstOrNull { it.id == NOTIFICATION_ID && it.tag == null }
                ?.notification?.extras?.getBundle(NOTICE)?.toInterruption()
            if (pending != null) interruptions.restore(pending)
        }
        // A legacy or unreadable notice remains available if there is no dialog to replace it.
        if (interruptions.current.value != null) cancel()
    }

    fun update(interruption: PlaybackInterruption?, activityVisible: Boolean) {
        when {
            interruption == null && observedInterruption -> cancel()
            interruption != null && !activityVisible -> show(interruption)
        }
        observedInterruption = interruption != null
    }

    // A recreated service may already have an empty in-memory state while a notice still exists.
    fun onPlaybackResumed() = cancel()

    private fun show(interruption: PlaybackInterruption) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(R.string.playback_problem_channel))
                .setSound(null, null)
                .setVibrationEnabled(false)
                .build(),
        )
        val title = interruption.trackTitle.ifBlank { context.getString(R.string.unknown_title) }
        val text = context.getString(
            interruption.kind?.notificationText() ?: R.string.usb_pause_notification,
        )
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_vesqen)
                .setContentTitle(context.getString(R.string.playback_problem_notification_title, title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openApp)
                .addExtras(Bundle().apply { putBundle(NOTICE, interruption.toNotificationState()) })
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setSilent(true)
                .build(),
        )
    }

    private fun cancel() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    // Only dialog data follows the title already displayed by the notification. USB identity,
    // paths, and transport or failure details stay out of notification extras.
    private fun PlaybackInterruption.toNotificationState() = Bundle().apply {
        putString("trackTitle", trackTitle)
        putString("queueEntryId", queueEntryId)
        putString("kind", kind?.name)
        strictOutput?.let { status ->
            putString("mode", status.mode.name)
            putString("failure", status.failure?.name)
            putString("origin", status.failureOrigin?.name)
            putString("decision", status.decisionCode)
            putLong("observedAt", status.observedAtEpochMs)
            putLong("generation", status.generation)
        }
    }

    private fun Bundle.toInterruption(): PlaybackInterruption? {
        val title = getString("trackTitle") ?: return null
        val entry = getString("queueEntryId") ?: return null
        val kind = PlaybackProblem.entries.firstOrNull { it.name == getString("kind") }
        if (kind != null) return PlaybackInterruption(0, kind, entry, title)

        val decision = getString("decision") ?: return null
        val failure = UsbOutputFailure.entries.firstOrNull { it.name == getString("failure") } ?: return null
        val mode = UsbOutputMode.entries.firstOrNull { it.name == getString("mode") } ?: return null
        val status = try {
            UsbOutputStatus(
                mode = mode,
                phase = UsbOutputPhase.FAILED,
                failure = failure,
                decisionCode = decision,
                observedAtEpochMs = getLong("observedAt"),
                generation = getLong("generation"),
                failureOrigin = UsbOutputFailureOrigin.entries.firstOrNull { it.name == getString("origin") },
            ).takeIf(UsbOutputStatus::failureInterruptsUser) ?: return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        return PlaybackInterruption(0, null, entry, title, status)
    }

    private companion object {
        const val CHANNEL_ID = "playback_problems"
        const val NOTICE = "io.github.sumirenokai.vesqen.PAUSE_NOTICE"

        /** Media3 uses 1001 and 20938; the service's rejected start uses 20939. */
        const val NOTIFICATION_ID = 20940
    }
}

internal fun PlaybackProblem.notificationText(): Int = when (this) {
    PlaybackProblem.UNPLAYABLE_TRACK -> R.string.playback_problem_notification_unplayable
    else -> message()
}

/** The explanation each problem shows in the app's dialog. */
internal fun PlaybackProblem.message(): Int = when (this) {
    PlaybackProblem.SOURCE_UNAVAILABLE -> R.string.playback_problem_source
    PlaybackProblem.UNSUPPORTED_FORMAT -> R.string.playback_problem_format
    PlaybackProblem.DECODER_FAILURE, PlaybackProblem.UNPLAYABLE_TRACK -> R.string.playback_problem_decoder
    PlaybackProblem.UNKNOWN -> R.string.playback_problem_unknown
}
