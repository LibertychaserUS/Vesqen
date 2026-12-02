package io.github.sumirenokai.vesqen.usb.session

import io.github.sumirenokai.vesqen.usb.engine.UsbStreamStats

/** Why the own output stopped. The reasons follow the architecture's failure table (usb_failure_*). */
data class DirectUsbFailure(val reason: Reason, val detail: String) {
    enum class Reason {
        INTERFACE_CLAIM_FAILED,
        VOLUME_CONTROL_FAILED,
        SAMPLE_RATE_SET_FAILED,
        SAMPLE_RATE_READBACK_MISMATCH,
        /** UAC2: the rate is not among those the device's clock offered once claimed (#284). */
        SAMPLE_RATE_UNSUPPORTED,
        USB_ENGINE_UNAVAILABLE,
        USB_TRANSFER_FAILED,
        /** The old takeover record cannot safely identify which interfaces to recover on this connection. */
        RECOVERY_RECONNECT,
        /** An asynchronous DAC's feedback endpoint sent no usable value for too long (#284). */
        FEEDBACK_TIMEOUT,
        /** As above, and what it did send lay outside the range Linux accepts. */
        FEEDBACK_OUT_OF_RANGE,
        DEVICE_DISCONNECTED,
        USB_PERMISSION_REVOKED,
        // The format layers (D10), checked before an output is opened, and the samples while it runs.
        SOURCE_FORMAT_UNKNOWN,
        /** A DSD file (#249): strict output never converts it, and DoP does not exist yet. */
        SOURCE_DSD,
        SOURCE_NOT_LOSSLESS,
        SOURCE_BIT_DEPTH_UNSUPPORTED,
        /** A lossless source that still needs samples trimmed (encoder delay or padding). */
        SOURCE_FORMAT_UNSUPPORTED,
        DECODER_PRECISION_LOST,
        NO_MATCHING_DIRECT_FORMAT,
        PCM_NOT_EXACT,
    }
}

/**
 * [name] describes the step in diagnostics. [failureReason] classifies it if it fails.
 * The remaining steps still run, except past the safety barrier.
 */
data class CleanupStep(
    val name: String,
    val succeeded: Boolean,
    val failureReason: DirectUsbFailure.Reason = DirectUsbFailure.Reason.USB_TRANSFER_FAILED,
)

data class CleanupRecord(
    val steps: List<CleanupStep>,
    /** All interfaces and the connection are back. The marker was kept to retry volume restoration. */
    val onlyVolumeRestoreFailed: Boolean = false,
) {
    val firstFailure: CleanupStep? get() = steps.firstOrNull { !it.succeeded }
}

/** The connected device, as the takeover marker keeps it. */
data class UsbDeviceIdentity(val deviceId: Int, val vendorId: Int, val productId: Int)

/**
 * Written before the first interface is claimed and cleared only once every interface is released, so a
 * process that dies in between leaves enough to give the device back and restore its volume (M7-4).
 */
data class TakeoverMarker(
    val device: UsbDeviceIdentity,
    val volumeBefore: Int?,
    val mutedBefore: Boolean?,
    val controlInterface: Int? = null,
    val volumeUnitId: Int? = null,
    val configurationValue: Int? = null,
)

abstract class TakeoverMarkerStore {
    private var held = false

    /** Set by the first takeover in this process; a record found before that was left by a process that died. */
    private var wroteHere = false
    private val idleCallbacks = mutableListOf<() -> Unit>()

    /** Waits for the old service's native safety barrier and cleanup, without polling. */
    @Synchronized
    fun whenIdle(callback: () -> Unit) {
        if (held) idleCallbacks += callback else callback()
    }

    @Synchronized
    fun recoveryRecord(): TakeoverMarker? {
        if (hasPendingRecovery()) return read()
        if (!held && read() != null) clearDetachedMarker()
        return null
    }

    /** Recovery can retry a closed connection's cleanup, but cannot touch a live session. */
    @Synchronized
    fun acquireRecovery(device: UsbDeviceIdentity): TakeoverMarker? {
        if (held) return null
        val marker = recoveryRecord()?.takeIf { it.device == device } ?: return null
        held = true
        wroteHere = true
        return marker
    }

    @Synchronized
    fun isOccupied(): Boolean = held || recoveryRecord() != null

    /** Retire this disconnected device's saved settings even when playback is never requested again. */
    @Synchronized
    fun onDeviceDetached(device: UsbDeviceIdentity) {
        if (!held && read()?.device == device && !hasPendingRecovery()) clear()
    }

    /**
     * One store owns the marker for the application's lifetime, across service instances. Returns the
     * record now stored for [device], or null while the slot is occupied.
     *
     * A record that a process which died left for this same connection is taken over with the volume it
     * saved, so the release still restores the volume from before that process took the device. A record
     * kept after an incomplete interface release, or one for another connected device, keeps blocking.
     */
    @Synchronized
    fun acquire(device: UsbDeviceIdentity, controlInterface: Int? = null, configurationValue: Int? = null): TakeoverMarker? {
        if (held) return null
        val left = if (hasPendingRecovery()) read() else null
        if (left != null && (wroteHere || left.device != device)) return null
        if (left?.controlInterface != null && controlInterface != null && left.controlInterface != controlInterface) return null
        if (left?.configurationValue != null && left.configurationValue != configurationValue) return null
        val marker = left?.copy(controlInterface = left.controlInterface ?: controlInterface, configurationValue = configurationValue)
            ?: TakeoverMarker(device, null, null, controlInterface, configurationValue = configurationValue)
        if (!write(marker)) return null
        held = true
        wroteHere = true
        return marker
    }

    abstract fun write(marker: TakeoverMarker): Boolean
    protected abstract fun read(): TakeoverMarker?
    protected abstract fun hasPendingRecovery(): Boolean
    protected abstract fun clear(): Boolean

    /** A stale marker has no connection to restore. Main-thread recovery queries may discard it. */
    protected open fun clearDetachedMarker() {
        clear()
    }

    /** Only the session that acquired the slot can finish it. A failed release keeps its record. */
    @Synchronized
    fun finish(allReleased: Boolean, settingsRestored: Boolean = true): Boolean {
        check(held)
        val cleared = allReleased && settingsRestored && clear()
        // Interfaces are back: the same connection may retry its saved settings on the next takeover.
        wroteHere = !allReleased
        held = false
        val callbacks = idleCallbacks.toList()
        idleCallbacks.clear()
        callbacks.forEach { it() }
        return cleared
    }
}

/** Totals over every output of a session, for diagnostics. */
data class UsbStreamTotals(val lostFrames: Long, val underruns: Long, val failedPackets: Long, val deliveredFrames: Long) {
    operator fun plus(other: UsbStreamTotals) = UsbStreamTotals(
        lostFrames + other.lostFrames,
        underruns + other.underruns,
        failedPackets + other.failedPackets,
        deliveredFrames + other.deliveredFrames,
    )

    companion object {
        val NONE = UsbStreamTotals(0, 0, 0, 0)
    }
}

/** What a stream's own failure means for the own output, or null while it has none. */
fun UsbStreamStats.asFailure(): DirectUsbFailure? = when (failure) {
    UsbStreamStats.Failure.NONE -> null
    UsbStreamStats.Failure.DEVICE_GONE ->
        DirectUsbFailure(DirectUsbFailure.Reason.DEVICE_DISCONNECTED, "the stream lost the device")
    UsbStreamStats.Failure.FEEDBACK_TIMEOUT ->
        DirectUsbFailure(DirectUsbFailure.Reason.FEEDBACK_TIMEOUT, "no usable feedback value in time")
    UsbStreamStats.Failure.FEEDBACK_OUT_OF_RANGE ->
        DirectUsbFailure(DirectUsbFailure.Reason.FEEDBACK_OUT_OF_RANGE, "feedback values outside the accepted range")
    else -> DirectUsbFailure(DirectUsbFailure.Reason.USB_TRANSFER_FAILED, "$failure, errno $failureErrno")
}
