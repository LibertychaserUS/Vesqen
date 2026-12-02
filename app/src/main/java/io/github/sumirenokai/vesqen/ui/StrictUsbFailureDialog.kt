package io.github.sumirenokai.vesqen.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.sumirenokai.vesqen.R
import io.github.sumirenokai.vesqen.playback.DIRECT_USB_INTRODUCTION
import io.github.sumirenokai.vesqen.playback.DSD_SOURCE_CODE
import io.github.sumirenokai.vesqen.playback.FIXED_VOLUME_CONFIRMATION
import io.github.sumirenokai.vesqen.playback.SYSTEM_USB_VOLUME_NOT_RESTORED
import io.github.sumirenokai.vesqen.playback.OfficialMixerApiSupport
import io.github.sumirenokai.vesqen.playback.UsbOutputFailure
import io.github.sumirenokai.vesqen.playback.UsbOutputFailureOrigin
import io.github.sumirenokai.vesqen.playback.UsbOutputMode
import io.github.sumirenokai.vesqen.playback.UsbOutputStatus
import io.github.sumirenokai.vesqen.ui.components.ScrollableDialogBody
import io.github.sumirenokai.vesqen.ui.screens.strictUsbFailureReason

@Composable
internal fun StrictUsbUnavailableDialog(
    support: OfficialMixerApiSupport?,
    onDismiss: () -> Unit,
) {
    support?.takeUnless(OfficialMixerApiSupport::mixerApiAvailable) ?: return
    AlertDialog(
        modifier = Modifier.testTag("vesqen.output.unavailable-dialog"),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.strict_usb_unavailable_title)) },
        text = {
            ScrollableDialogBody {
                Text(
                    stringResource(
                        R.string.strict_usb_unavailable_body,
                        support.androidRelease,
                        support.apiLevel,
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.output.unavailable-dismiss"),
            ) { Text(stringResource(R.string.player_output_done)) }
        },
    )
}

/**
 * #34: a failure interrupts with a dialog only when it blocked something the user asked for:
 * pressing play, the next track of a queue they started, or changing the output mode. Failures
 * from startup, queue restore, route or processing changes and service stop stay non-modal;
 * the Now status chip and output dialog, Chain and Settings show the reason.
 */
internal fun UsbOutputStatus.failureInterruptsUser(): Boolean = failure != null && userInitiatedAttempt()

private fun UsbOutputStatus.userInitiatedAttempt(): Boolean = when (failureOrigin) {
    UsbOutputFailureOrigin.USER_PLAYBACK,
    UsbOutputFailureOrigin.TRACK_TRANSITION,
    UsbOutputFailureOrigin.USER_MODE_CHANGE,
    -> true
    UsbOutputFailureOrigin.SERVICE_START,
    UsbOutputFailureOrigin.QUEUE_RESTORE,
    UsbOutputFailureOrigin.ROUTE_CHANGE,
    UsbOutputFailureOrigin.PROCESSING_CHANGE,
    UsbOutputFailureOrigin.SERVICE_STOP,
    null,
    -> false
}

private fun UsbOutputStatus.isFormatRefusal(): Boolean = decisionCode in setOf(
    "strict_usb.no_matching_mixer_attribute", "strict_usb.audio_track_format_mismatch",
    "direct_usb.no_matching_direct_format", "direct_usb.no_matching_format", "direct_usb.decoder_precision_lost",
    "direct_usb.source_bit_depth_unsupported", "direct_usb.rate_unsupported", "direct_usb.channels_unsupported",
)

/** #245: another DAC does not undo the setting, and the reason already says how to retry. */
internal fun UsbOutputFailure.dialogAddsGenericAdvice(): Boolean = this != UsbOutputFailure.MIXER_CLEAR_FAILED

/** These reasons already explain the action that allows playback to resume. */
internal fun UsbOutputStatus.dialogAddsGenericAdvice(): Boolean =
    !systemOutputBlocked && failure?.dialogAddsGenericAdvice() == true && decisionCode !in FAILURES_WITH_RECOVERY_INSTRUCTIONS

/**
 * #249: a DSD file stops either strict path whatever DAC is connected, until DoP exists, so its advice
 * names System output only and suggests no other DAC.
 */
internal val UsbOutputStatus.stoppedForDsd: Boolean
    get() = decisionCode == DSD_SOURCE_CODE || decisionCode == DIRECT_DSD_CODE

private const val DIRECT_DSD_CODE = "direct_usb.source_dsd"

private val FAILURES_WITH_RECOVERY_INSTRUCTIONS = setOf(
    "direct_usb.introduction_confirmation_failed",
    "direct_usb.fixed_volume_confirmation_failed",
    "direct_usb.recovery_reconnect",
)

/** The app shell owns feedback, including failures started from Library or the mini-player. */
@Composable
internal fun StrictUsbFailureDialog(
    status: UsbOutputStatus,
    canChangeOutputMode: Boolean,
    onSetUsbOutputMode: (UsbOutputMode) -> Unit,
    onOpenPremium: (() -> Unit)? = null,
    onSkipTrack: (() -> Unit)? = null,
    onResumeAfterOutputChange: () -> Unit = {},
    onAnswerUsbOutputConsent: (UsbOutputStatus, Boolean) -> Unit = { _, _ -> },
) {
    var dismissedFailure by rememberSaveable { mutableStateOf<String?>(null) }
    // A fresh failed attempt has a new coordinator generation. Telemetry refreshes do not.
    val failureKey = "${status.generation}:${status.observedAtEpochMs}:${status.decisionCode}"
    if (dismissedFailure == failureKey) return
    if (status.decisionCode == SYSTEM_USB_VOLUME_NOT_RESTORED) {
        val device = status.deviceName ?: stringResource(R.string.settings_usb_device_unknown)
        val dismiss = { dismissedFailure = failureKey }
        AlertDialog(
            modifier = Modifier.testTag("vesqen.output.system-volume-warning-dialog"),
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.usb_system_volume_not_restored_title)) },
            text = {
                ScrollableDialogBody { Text(stringResource(R.string.usb_system_volume_not_restored_body, device)) }
            },
            confirmButton = {
                TextButton(onClick = dismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.usb_system_volume_not_restored_ok))
                }
            },
        )
        return
    }
    if (status.decisionCode == FIXED_VOLUME_CONFIRMATION || status.decisionCode == DIRECT_USB_INTRODUCTION) {
        val introduction = status.decisionCode == DIRECT_USB_INTRODUCTION
        val tag = if (introduction) "vesqen.output.introduction" else "vesqen.output.fixed-volume"
        if (!status.userInitiatedAttempt()) return
        fun answer(accept: Boolean) {
            dismissedFailure = failureKey
            onAnswerUsbOutputConsent(status, accept)
        }
        AlertDialog(
            modifier = Modifier.testTag("$tag-dialog"),
            onDismissRequest = { answer(false) },
            title = { Text(stringResource(if (introduction) R.string.usb_direct_intro_title else R.string.usb_fixed_volume_title)) },
            text = {
                ScrollableDialogBody {
                    Text(stringResource(if (introduction) R.string.usb_direct_intro_body else R.string.usb_fixed_volume_body,
                        status.deviceName ?: stringResource(R.string.settings_usb_device_unknown)))
                }
            },
            confirmButton = {
                TextButton(onClick = { answer(true) }, enabled = canChangeOutputMode,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-confirm")) {
                    Text(stringResource(if (introduction) R.string.usb_direct_intro_accept else R.string.usb_fixed_volume_accept))
                }
            },
            dismissButton = { TextButton(onClick = { answer(false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) } },
        )
        return
    }
    if (status.decisionCode == io.github.sumirenokai.vesqen.playback.TRIAL_SYSTEM_OUTPUT) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val preferences = context.getSharedPreferences("strict_output_notices", android.content.Context.MODE_PRIVATE)
        if (!preferences.getBoolean("trial_system_output", false)) {
            val acknowledge = {
                preferences.edit().putBoolean("trial_system_output", true).apply()
                dismissedFailure = failureKey
            }
            AlertDialog(
                onDismissRequest = acknowledge,
                title = { Text(stringResource(R.string.settings_strict_usb_output)) },
                text = { Text(stringResource(R.string.usb_quality_trial)) },
                confirmButton = {
                    TextButton(onClick = { acknowledge(); onOpenPremium?.invoke() }) {
                        Text(stringResource(if (onOpenPremium == null) R.string.close else R.string.premium_open))
                    }
                },
                dismissButton = {
                    if (onOpenPremium != null) TextButton(onClick = acknowledge) { Text(stringResource(R.string.close)) }
                },
            )
        }
        return
    }
    val failure = status.failure?.takeIf { status.failureInterruptsUser() } ?: return
    val skip = onSkipTrack?.takeIf { status.isFormatRefusal() }
    // #119: an ended trial is not fixed by another DAC; offer Pro features instead of keeping strict.
    val openPremium = onOpenPremium?.takeIf { failure == UsbOutputFailure.TRIAL_ENDED }

    AlertDialog(
        modifier = Modifier.testTag("vesqen.output.failure-dialog"),
        onDismissRequest = { dismissedFailure = failureKey },
        title = { Text(stringResource(if (status.systemOutputBlocked) R.string.settings_system_output else R.string.chain_strict_failed_title)) },
        text = {
            val reason = when (status.decisionCode) {
                "strict_usb.pause_lossy_source" -> stringResource(R.string.usb_quality_lossy)
                "strict_usb.pause_dsd_conversion" -> stringResource(R.string.usb_quality_dsd)
                else -> strictUsbFailureReason(status)
            }
            ScrollableDialogBody {
                Text(
                    when {
                        openPremium != null -> stringResource(R.string.player_trial_ended_body, reason)
                        status.stoppedForDsd -> stringResource(R.string.player_strict_failure_dsd_body, reason)
                        status.dialogAddsGenericAdvice() -> stringResource(R.string.player_strict_failure_body, reason)
                        else -> reason
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSetUsbOutputMode(UsbOutputMode.SYSTEM)
                    if (status.isFormatRefusal()) onResumeAfterOutputChange()
                },
                enabled = canChangeOutputMode,
                modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.output.use-system"),
            ) { Text(stringResource(if (status.systemOutputBlocked) R.string.retry else R.string.player_use_system_output)) }
        },
        dismissButton = {
            if (openPremium != null) {
                TextButton(
                    onClick = {
                        dismissedFailure = failureKey
                        openPremium()
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.output.open-premium"),
                ) { Text(stringResource(R.string.premium_open)) }
            } else if (skip != null) {
                TextButton(onClick = { dismissedFailure = failureKey; skip() }) {
                    Text(stringResource(R.string.usb_skip_incompatible))
                }
            } else {
                TextButton(
                    onClick = { dismissedFailure = failureKey },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.output.keep-strict"),
                ) { Text(stringResource(if (status.systemOutputBlocked) R.string.close else R.string.player_keep_strict_output)) }
            }
        },
    )
}
