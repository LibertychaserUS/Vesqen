package io.github.sumirenokai.vesqen.usb.session

import io.github.sumirenokai.vesqen.usb.control.Uac1ControlClient
import io.github.sumirenokai.vesqen.usb.control.Uac2ControlClient
import io.github.sumirenokai.vesqen.usb.control.UacFeatureControls
import io.github.sumirenokai.vesqen.usb.control.UacRateRange
import io.github.sumirenokai.vesqen.usb.control.UacVolumeRange
import io.github.sumirenokai.vesqen.usb.descriptor.UacClockEntity
import io.github.sumirenokai.vesqen.usb.descriptor.UacControlAccess
import io.github.sumirenokai.vesqen.usb.descriptor.UacFeatureUnit
import io.github.sumirenokai.vesqen.usb.descriptor.UacFunction
import io.github.sumirenokai.vesqen.usb.descriptor.UacVersion
import io.github.sumirenokai.vesqen.usb.engine.UsbStream
import io.github.sumirenokai.vesqen.usb.engine.UsbStreamEngine
import io.github.sumirenokai.vesqen.usb.engine.UsbStreamStats
import io.github.sumirenokai.vesqen.usb.plan.StreamingPlan
import io.github.sumirenokai.vesqen.usb.session.DirectUsbFailure.Reason
import java.nio.ByteBuffer
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A missing or unknown stream topology cannot establish that the DAC has fixed output. */
sealed interface UsbPlaybackVolume {
    data class Master(val unit: UacFeatureUnit) : UsbPlaybackVolume
    data object Fixed : UsbPlaybackVolume
    data object Unsupported : UsbPlaybackVolume
}

fun UacFunction.playbackVolume(plan: StreamingPlan): UsbPlaybackVolume {
    val terminal = streamingInterfaces.firstOrNull { it.interfaceNumber == plan.interfaceNumber }
        ?.alternateSettings?.firstOrNull { it.alternateSetting == plan.alternateSetting && it.isPlayback }?.terminalLink
        ?: return UsbPlaybackVolume.Unsupported
    if (inputTerminals.none { it.id == terminal && it.isUsbStreaming }) return UsbPlaybackVolume.Unsupported
    val path = playbackEntitiesAfter(terminal)
    if (path.isEmpty()) return UsbPlaybackVolume.Unsupported
    val units = featureUnits.filter { it.id in path }
    // UAC1 advertises presence only. It must pass the normal read/write/read-back checks.
    fun controllable(access: UacControlAccess) =
        access == UacControlAccess.WRITABLE || access == UacControlAccess.PRESENT_ACCESS_UNKNOWN
    units.firstOrNull { controllable(it.masterVolume) }?.let { return UsbPlaybackVolume.Master(it) }
    // Per-channel controls are not implemented; never call such an output fixed.
    if (units.any { it.channelVolumes.any(::controllable) }) return UsbPlaybackVolume.Unsupported
    return UsbPlaybackVolume.Fixed
}

/** The native stream behind a session; the app uses [UsbStreamEngine], tests a fake. */
fun interface UsbStreamFactory {
    sealed interface Creation {
        data class Created(val stream: UsbStream) : Creation

        data class Unavailable(val reason: String) : Creation
    }

    fun create(fileDescriptor: Int, plan: StreamingPlan): Creation

    companion object {
        val NATIVE = UsbStreamFactory { fileDescriptor, plan ->
            when (val creation = UsbStreamEngine.create(fileDescriptor, plan)) {
                is UsbStreamEngine.Creation.Created -> Creation.Created(creation.engine)
                is UsbStreamEngine.Creation.LibraryUnavailable -> Creation.Unavailable("the native library did not load: ${creation.reason}")
                UsbStreamEngine.Creation.PlanRefused -> Creation.Unavailable("the native stream refused the plan")
            }
        }
    }
}

/**
 * M7-3: holds one USB audio device from takeover to release, across every output written to it
 * (architecture "接管与释放" and "输出退休与销毁"). All USB control work, the stream's creation and
 * destruction, and the checks below run in order on [control], one thread, and nothing past the
 * safety barrier happens while URBs may still be the kernel's. A session is used once: after it is
 * released, a new takeover needs a new session.
 */
class DirectUsbSession(
    private val device: UsbDeviceIdentity,
    private val link: UsbLink,
    private val function: UacFunction,
    private val markers: TakeoverMarkerStore,
    private val control: ScheduledExecutorService,
    private val streams: UsbStreamFactory = UsbStreamFactory.NATIVE,
    private val timing: Timing = Timing(),
    private val listener: Listener = object : Listener {},
    private val nanoTime: () -> Long = System::nanoTime,
) {
    data class Timing(
        /** How often a running stream is checked for errors and for retirements that never finish. */
        val monitorPeriodMs: Long = 250,
        /** An output's retirement must be acknowledged within this, or the session fails closed. */
        val retireTimeoutMs: Long = 1_000,
        val destroyTimeoutMs: Int = 1_000,
        /** How long to wait before trying again to reclaim URBs that are still the kernel's. */
        val destroyRetryMs: Long = 1_000,
    )

    interface Listener {
        fun onFailed(failure: DirectUsbFailure) = Unit

        /** The previous format no longer describes a confirmed stream. */
        fun onReconfiguring() = Unit

        fun onReconfigured(plan: StreamingPlan) = Unit

        /** Every interface is back, or the record says which step failed. [failure] is null after a plain release. */
        fun onReleased(cleanup: CleanupRecord, failure: DirectUsbFailure?) = Unit
    }

    sealed interface State {
        data object Idle : State

        data object TakingOver : State

        data class Streaming(val plan: StreamingPlan) : State

        data object Reconfiguring : State

        /** Giving the device back. While URBs are still the kernel's this lasts, and nothing else may take over. */
        data class Releasing(val failure: DirectUsbFailure?) : State

        data class Released(val cleanup: CleanupRecord, val failure: DirectUsbFailure?) : State
    }

    sealed interface Takeover {
        data class Ready(val volumeBefore: Int?, val volumeNow: Int?) : Takeover

        data class Failed(val failure: DirectUsbFailure) : Takeover
    }

    /** Only [control] changes state, under [epochLock]. Other threads can read a volatile snapshot;
     * output I/O checks the state and accesses its stream together under [epochLock]. */
    @Volatile
    var state: State = State.Idle
        private set

    @Volatile
    private var stream: UsbStream? = null

    private val uac1 = Uac1ControlClient(link.control)
    private val uac2 = Uac2ControlClient(link.control)
    private val controls: UacFeatureControls? = UacFeatureControls.of(function.version, link.control)

    /** UAC2: the rates the stream's clock offered when the session last set it, for planning later items. */
    @Volatile
    var clockRates: List<UacRateRange>? = null
        private set
    private val takeOverAsked = AtomicBoolean()
    private val claimed = mutableListOf<Int>()
    private var streamingInterface: Int? = null
    private var restoreVolume: (() -> Boolean)? = null
    private var restorePending = false

    /** The path's master volume, known once the takeover has read it. */
    private class VolumeControl(val unitId: Int, val controlInterface: Int, val range: UacVolumeRange)

    private var volumeControl: VolumeControl? = null
    private var fixedVolume = false

    /** The settings the device's hardware volume accepts, or null before the takeover is ready. */
    @Volatile
    var volumeRange: UacVolumeRange? = null
        private set
    private var monitor: ScheduledFuture<*>? = null
    private val cleanupSteps = mutableListOf<CleanupStep>()

    /** Only the session that wrote the marker clears it; one refused before claiming leaves another's alone. */
    private var markerWritten = false
    @Volatile private var detached = false
    @Volatile private var releaseRequested = false

    private val epochLock = Any()
    private var newestEpoch = UsbStreamEngine.FIRST_EPOCH
    private var newestEpochTaken = false
    private var retiredAtNanos: Long? = null
    @Volatile private var finalTotals = UsbStreamTotals.NONE
    private data class StreamProgress(val completed: UsbStreamTotals, val active: UsbStream?)
    // Publish both parts together so a reader counts each native stream exactly once.
    @Volatile private var progress = StreamProgress(UsbStreamTotals.NONE, null)
    // Read and published together under epochLock so a retired output sees only its own counters.
    private var finalStats: UsbStreamStats? = null
    private var finishedStream: UsbStream? = null
    private var pendingOutput: RequestedOutput? = null
    private val releaseCallbacks = mutableListOf<(CleanupRecord) -> Unit>()

    fun totals(): UsbStreamTotals {
        val snapshot = progress
        return snapshot.completed + (snapshot.active?.readStats()?.sessionTotals ?: UsbStreamTotals.NONE)
    }

    fun takeOver(plan: StreamingPlan, startVolume: Int, fixedVolumeConfirmed: Boolean = false, onDone: (Takeover) -> Unit) {
        check(takeOverAsked.compareAndSet(false, true)) { "A session takes over once" }
        control.execute { takeOverNow(plan, startVolume, fixedVolumeConfirmed, onDone) }
    }

    private fun takeOverNow(plan: StreamingPlan, startVolume: Int, fixedVolumeConfirmed: Boolean, onDone: (Takeover) -> Unit) {
        if (state != State.Idle) return onDone(failed(Reason.USB_ENGINE_UNAVAILABLE, "the session was released before its takeover"))
        synchronized(epochLock) { state = State.TakingOver }
        val attempt = try {
            claimAndStart(plan, startVolume, fixedVolumeConfirmed)
        } catch (_: SecurityException) {
            failed(Reason.USB_PERMISSION_REVOKED, "USB access was revoked")
        } catch (error: IllegalStateException) {
            failed(Reason.USB_TRANSFER_FAILED, "USB connection unavailable: ${error.javaClass.simpleName}")
        }
        val result = if (detached) failed(Reason.DEVICE_DISCONNECTED, "the device was detached") else attempt
        when (result) {
            is Takeover.Ready -> {
                synchronized(epochLock) { state = State.Streaming(plan) }
                monitor = control.scheduleWithFixedDelay(::check, timing.monitorPeriodMs, timing.monitorPeriodMs, TimeUnit.MILLISECONDS)
                onDone(result)
            }
            is Takeover.Failed -> {
                synchronized(epochLock) { state = State.Releasing(result.failure) }
                cleanUp()
                onDone(result)
            }
        }
    }

    /**
     * A new output for Media3. The first takes the stream's first epoch; any later one first ends the
     * output before it. Null unless the session is streaming. Never waits.
     */
    fun openOutput(): UsbOutputHandle? = synchronized(epochLock) {
        val current = stream ?: return@synchronized null
        if (releaseRequested || state !is State.Streaming) return@synchronized null
        if (newestEpochTaken) retireNewest(current)
        newestEpochTaken = true
        Output(newestEpoch, current)
    }

    /** A new wire configuration starts only after the sink drained and released the previous output. */
    fun openOutput(plan: StreamingPlan): UsbOutputHandle {
        val request = RequestedOutput(plan)
        control.execute {
            if (releaseRequested || request.released) return@execute
            when (val current = state) {
                is State.Streaming -> {
                    if (current.plan == plan) {
                        request.install(openOutput())
                    } else {
                        pendingOutput = request
                        synchronized(epochLock) { state = State.Reconfiguring }
                        listener.onReconfiguring()
                        reconfigure()
                    }
                }
                State.Reconfiguring -> {
                    pendingOutput = request
                    if (stream == null) reconfigure()
                }
                else -> request.refusal = DirectUsbFailure(Reason.USB_ENGINE_UNAVAILABLE, "the session is no longer streaming")
            }
        }
        return request
    }

    private fun reconfigure() {
        if (state != State.Reconfiguring || releaseRequested) return
        val current = stream
        if (current != null) {
            if (!current.destroy(timing.destroyTimeoutMs)) {
                control.schedule(::reconfigure, timing.destroyRetryMs, TimeUnit.MILLISECONDS)
                return
            }
            recordReclaimed(current)?.asFailure()?.let { return fail(it) }
        }
        if (releaseRequested) return
        connectionFailure()?.let { return fail(it) }
        val request = checkNotNull(pendingOutput)
        if (request.released) {
            pendingOutput = null
            return
        }
        val failure = try {
            when {
                detached -> DirectUsbFailure(Reason.DEVICE_DISCONNECTED, "the device was detached")
                streamingInterface?.let { !link.selectAlternate(it, 0) } == true ->
                    DirectUsbFailure(Reason.INTERFACE_CLAIM_FAILED, "the old alternate setting could not be reset")
                else -> startStream(request.plan)
            }
        } catch (_: SecurityException) {
            DirectUsbFailure(Reason.USB_PERMISSION_REVOKED, "USB access was revoked")
        } catch (_: IllegalStateException) {
            DirectUsbFailure(Reason.USB_TRANSFER_FAILED, "USB connection unavailable during reconfiguration")
        }
        if (failure != null) {
            fail(failure)
            return
        }
        if (releaseRequested) return
        synchronized(epochLock) {
            newestEpoch = UsbStreamEngine.FIRST_EPOCH
            newestEpochTaken = false
            retiredAtNanos = null
            state = State.Streaming(request.plan)
        }
        pendingOutput = null
        listener.onReconfigured(request.plan)
        request.install(openOutput())
    }

    private inner class RequestedOutput(val plan: StreamingPlan) : UsbOutputHandle {
        @Volatile var released = false
        @Volatile var refusal: DirectUsbFailure? = null
        @Volatile private var output: UsbOutputHandle? = null
        private var running = false
        private var ended = false
        @Synchronized fun install(ready: UsbOutputHandle?) {
            if (released) {
                ready?.release()
            } else {
                if (ended) ready?.markEndOfStream()
                ready?.setRunning(running)
                output = ready
            }
        }
        override val epoch: Long get() = output?.epoch ?: 0
        override val failure: DirectUsbFailure? get() = refusal ?: output?.failure ?: when (val current = state) {
            is State.Releasing -> current.failure
            is State.Released -> current.failure
            else -> null
        }
        override fun write(buffer: ByteBuffer, offset: Int, size: Int): Int =
            if (released || failure != null) -1 else output?.write(buffer, offset, size) ?: 0
        override fun readStats(): UsbStreamStats? = output?.readStats()
        @Synchronized override fun setRunning(running: Boolean) {
            this.running = running
            output?.setRunning(running)
        }
        @Synchronized override fun markEndOfStream() {
            ended = true
            output?.markEndOfStream()
        }
        @Synchronized override fun release() { released = true; output?.release() }
    }

    /**
     * Sets the hardware volume to the device's setting at or below [target] (1/256 dB) and answers what
     * the device reads back, or null when the session is not streaming. A device that no longer answers
     * the read plays at an unknown level, so the session then fails closed (D4).
     */
    fun setVolume(target: Int, onDone: (Int?) -> Unit) = control.execute {
        val volume = volumeControl
        if ((state !is State.Streaming && state != State.Reconfiguring) || volume == null) return@execute onDone(null)
        val readBack = try {
            val client = checkNotNull(controls)
            client.setVolume(volume.unitId, volume.controlInterface, volume.range.settingAtOrBelow(target))
            client.volume(volume.unitId, volume.controlInterface)
        } catch (_: SecurityException) {
            onDone(null)
            fail(DirectUsbFailure(Reason.USB_PERMISSION_REVOKED, "USB access was revoked"))
            return@execute
        } catch (_: IllegalStateException) {
            null
        }
        onDone(readBack)
        if (readBack == null) fail(DirectUsbFailure(Reason.VOLUME_CONTROL_FAILED, "the volume could not be read after a change"))
    }

    /** Gives the device back. The callback comes once every interface is released, which can wait for the kernel. */
    fun release(onReleased: ((CleanupRecord) -> Unit)? = null) {
        releaseRequested = true
        control.execute {
            val done = state as? State.Released
            if (done != null) {
                onReleased?.invoke(done.cleanup)
                return@execute
            }
            if (onReleased != null) releaseCallbacks.add(onReleased)
            if (state is State.Streaming || state == State.Reconfiguring || state == State.Idle) {
                synchronized(epochLock) { state = State.Releasing(null) }
                cleanUp()
            }
        }
    }

    /** The system said the device is gone. */
    fun onDeviceDetached() {
        detached = true
        control.execute { fail(DirectUsbFailure(Reason.DEVICE_DISCONNECTED, "the device was detached")) }
    }

    private fun claimAndStart(plan: StreamingPlan, startVolume: Int, fixedVolumeConfirmed: Boolean): Takeover {
        if (detached) return failed(Reason.DEVICE_DISCONNECTED, "the device was detached")
        if (!link.isConfigurationActive()) return failed(Reason.USB_TRANSFER_FAILED, "the inspected USB configuration is no longer active")
        val volume = function.playbackVolume(plan)
        if (volume == UsbPlaybackVolume.Unsupported || (volume == UsbPlaybackVolume.Fixed && !fixedVolumeConfirmed)) {
            return failed(Reason.VOLUME_CONTROL_FAILED, "no supported or confirmed volume path")
        }
        val taken = markers.acquire(device, function.controlInterface, link.configurationValue)
            ?: return failed(Reason.USB_TRANSFER_FAILED, "the takeover marker is unavailable or awaiting recovery")
        markerWritten = true
        restorePending = taken.volumeBefore != null
        val interfaces = (listOf(function.controlInterface) + function.streamingInterfaces.map { it.interfaceNumber }).distinct()
        for (number in interfaces) {
            if (!link.claim(number)) return failed(Reason.INTERFACE_CLAIM_FAILED, "interface $number")
            claimed += number
        }

        if (volume == UsbPlaybackVolume.Fixed) {
            if (taken.volumeBefore != null || taken.volumeUnitId != null) {
                return failed(Reason.VOLUME_CONTROL_FAILED, "a previous hardware volume still needs restoration")
            }
            fixedVolume = true
            val failure = startStream(plan)
            return if (failure == null) Takeover.Ready(null, null) else Takeover.Failed(failure)
        }
        val unit = (volume as UsbPlaybackVolume.Master).unit
        val client = controls ?: return failed(Reason.USB_ENGINE_UNAVAILABLE, "no control requests for ${function.version}")
        val controlInterface = function.controlInterface
        if (taken.volumeUnitId != null && taken.volumeUnitId != unit.id) {
            return failed(Reason.VOLUME_CONTROL_FAILED, "another volume control has pending recovery")
        }
        val range = client.volumeRange(unit.id, controlInterface)
        val volumeNow = client.volume(unit.id, controlInterface)
        if (range == null || volumeNow == null) return failed(Reason.VOLUME_CONTROL_FAILED, "the volume could not be read")
        // A record taken over from a process that died holds the volume from before that process's takeover;
        // the device still has the level that process set.
        val volumeBefore = taken.volumeBefore ?: volumeNow
        val mutedBefore = if (taken.volumeBefore != null) taken.mutedBefore else client.mute(unit.id, controlInterface)
        if (!markers.write(taken.copy(volumeBefore = volumeBefore, mutedBefore = mutedBefore, controlInterface = controlInterface, volumeUnitId = unit.id))) {
            return failed(Reason.USB_TRANSFER_FAILED, "the original hardware volume could not be saved")
        }
        restorePending = true
        restoreVolume = {
            client.restoreSettings(unit.id, controlInterface, volumeBefore, mutedBefore)
        }
        val target = range.settingAtOrBelow(startVolume)
        val set = client.setVolume(unit.id, controlInterface, target)
        val readBack = client.volume(unit.id, controlInterface)
        // The device may round to a setting of its own, so one step above is still the request.
        if (!set || readBack == null || readBack > target + range.resolution) {
            return failed(Reason.VOLUME_CONTROL_FAILED, "set $target, reads back $readBack")
        }
        if (mutedBefore == true && !client.setMute(unit.id, controlInterface, false)) {
            return failed(Reason.VOLUME_CONTROL_FAILED, "the device stayed muted")
        }
        volumeControl = VolumeControl(unit.id, controlInterface, range)
        volumeRange = range

        val startFailure = startStream(plan)
        return if (startFailure == null) Takeover.Ready(volumeBefore, readBack) else Takeover.Failed(startFailure)
    }

    private fun startStream(plan: StreamingPlan): DirectUsbFailure? {
        val terminal = terminalOf(plan)
        val sameControl = when (val volume = function.playbackVolume(plan)) {
            is UsbPlaybackVolume.Master -> volume.unit.id == volumeControl?.unitId
            UsbPlaybackVolume.Fixed -> fixedVolume
            UsbPlaybackVolume.Unsupported -> false
        }
        if (!sameControl) {
            return DirectUsbFailure(Reason.VOLUME_CONTROL_FAILED, "the new stream uses another volume control")
        }
        // UAC2 clocks belong to the AudioControl interface. As in Linux, the rate is set while the
        // streaming interface is still at alternate setting 0, then the setting is selected.
        if (function.version == UacVersion.UAC2) {
            prepareClock(plan, terminal)?.let { return it }
        }
        if (!link.selectAlternate(plan.interfaceNumber, plan.alternateSetting)) {
            return DirectUsbFailure(Reason.INTERFACE_CLAIM_FAILED, "alternate setting ${plan.alternateSetting} of interface ${plan.interfaceNumber}")
        }
        streamingInterface = plan.interfaceNumber
        // UAC1 addresses the rate to the endpoint, which only exists once its setting is active.
        if (plan.endpointSetsSampleRate) {
            if (!uac1.setSampleRate(plan.endpointAddress, plan.sampleRateHz)) {
                return DirectUsbFailure(Reason.SAMPLE_RATE_SET_FAILED, "${plan.sampleRateHz} Hz")
            }
            val rate = uac1.sampleRate(plan.endpointAddress)
            if (rate != plan.sampleRateHz) return DirectUsbFailure(Reason.SAMPLE_RATE_READBACK_MISMATCH, "set ${plan.sampleRateHz}, reads back $rate")
        }

        val created = when (val creation = streams.create(link.fileDescriptor, plan)) {
            is UsbStreamFactory.Creation.Created -> creation.stream
            is UsbStreamFactory.Creation.Unavailable -> return DirectUsbFailure(Reason.USB_ENGINE_UNAVAILABLE, creation.reason)
        }
        stream = created
        progress = StreamProgress(finalTotals, created)
        if (detached) return DirectUsbFailure(Reason.DEVICE_DISCONNECTED, "the device was detached")
        if (!created.start()) return DirectUsbFailure(Reason.USB_ENGINE_UNAVAILABLE, "the stream thread did not start")
        return null
    }

    private fun failed(reason: Reason, detail: String) = Takeover.Failed(DirectUsbFailure(reason, detail))

    private fun terminalOf(plan: StreamingPlan): Int? = function.streamingInterfaces
        .firstOrNull { it.interfaceNumber == plan.interfaceNumber }
        ?.alternateSettings?.firstOrNull { it.alternateSetting == plan.alternateSetting }?.terminalLink

    /**
     * UAC2 (#284): the clock the plan's terminal runs from must offer the rate, run at it and be valid.
     * A clock that cannot report its rate, a selector that cannot report its input and a multiplier
     * all fail closed; Linux would switch a selector or carry on with another rate (M7 plan, strict
     * decisions). Written to the specification, to be measured with the reference DAC.
     */
    private fun prepareClock(plan: StreamingPlan, terminal: Int?): DirectUsbFailure? {
        val iface = function.controlInterface
        val first = terminal?.let { id ->
            function.inputTerminals.firstOrNull { it.id == id }?.clockId ?: function.outputTerminals.firstOrNull { it.id == id }?.clockId
        } ?: return DirectUsbFailure(Reason.SAMPLE_RATE_SET_FAILED, "the stream's terminal names no clock")
        val source = when (val found = clockSource(first, iface, mutableSetOf())) {
            is ClockLookup.Found -> found.source
            is ClockLookup.Refused -> return DirectUsbFailure(Reason.SAMPLE_RATE_SET_FAILED, found.why)
        }
        if (source.frequency == UacControlAccess.ABSENT) {
            return DirectUsbFailure(Reason.SAMPLE_RATE_READBACK_MISMATCH, "clock ${source.id} does not report its rate")
        }
        val rates = uac2.clockRates(source.id, iface)
            ?: return DirectUsbFailure(Reason.SAMPLE_RATE_SET_FAILED, "clock ${source.id} did not list its rates")
        clockRates = rates
        if (rates.none { plan.sampleRateHz in it }) {
            return DirectUsbFailure(Reason.SAMPLE_RATE_UNSUPPORTED, "${plan.sampleRateHz} Hz is not among clock ${source.id}'s rates")
        }
        if (uac2.clockRate(source.id, iface) != plan.sampleRateHz) {
            if (source.frequency != UacControlAccess.WRITABLE) {
                return DirectUsbFailure(Reason.SAMPLE_RATE_SET_FAILED, "clock ${source.id} cannot be set to ${plan.sampleRateHz} Hz")
            }
            if (!uac2.setClockRate(source.id, iface, plan.sampleRateHz)) {
                return DirectUsbFailure(Reason.SAMPLE_RATE_SET_FAILED, "${plan.sampleRateHz} Hz")
            }
            val readBack = uac2.clockRate(source.id, iface)
            if (readBack != plan.sampleRateHz) {
                return DirectUsbFailure(Reason.SAMPLE_RATE_READBACK_MISMATCH, "set ${plan.sampleRateHz}, reads back $readBack")
            }
        }
        // As in Linux, a clock that cannot report its validity is taken as valid.
        if (source.validity != UacControlAccess.ABSENT && uac2.clockValid(source.id, iface) != true) {
            return DirectUsbFailure(Reason.SAMPLE_RATE_SET_FAILED, "clock ${source.id} is not valid at ${plan.sampleRateHz} Hz")
        }
        return null
    }

    private sealed interface ClockLookup {
        data class Found(val source: UacClockEntity.Source) : ClockLookup

        data class Refused(val why: String) : ClockLookup
    }

    /** Follows each selector's current input, as the device reports it, down to a source. */
    private fun clockSource(id: Int, iface: Int, seen: MutableSet<Int>): ClockLookup {
        if (!seen.add(id)) return ClockLookup.Refused("the clock entities form a loop at $id")
        return when (val entity = function.clockEntities.firstOrNull { it.id == id }) {
            is UacClockEntity.Source -> ClockLookup.Found(entity)
            is UacClockEntity.Selector -> {
                val pin = when {
                    entity.selection != UacControlAccess.ABSENT -> uac2.clockSelection(entity.id, iface)
                    entity.inputIds.size == 1 -> 1
                    else -> null
                } ?: return ClockLookup.Refused("clock selector ${entity.id} does not report its input")
                val input = entity.inputIds.getOrNull(pin - 1)
                    ?: return ClockLookup.Refused("clock selector ${entity.id} reports input $pin of ${entity.inputIds.size}")
                clockSource(input, iface, seen)
            }
            is UacClockEntity.Multiplier -> ClockLookup.Refused("clock multiplier ${entity.id} is not supported")
            null -> ClockLookup.Refused("no clock entity $id")
        }
    }

    private fun connectionFailure(): DirectUsbFailure? = try {
        when {
            detached || !link.connected -> DirectUsbFailure(Reason.DEVICE_DISCONNECTED, "the device was detached")
            !link.permissionGranted -> DirectUsbFailure(Reason.USB_PERMISSION_REVOKED, "USB access was revoked")
            else -> null
        }
    } catch (_: SecurityException) {
        DirectUsbFailure(Reason.USB_PERMISSION_REVOKED, "USB access was revoked")
    } catch (_: IllegalStateException) {
        DirectUsbFailure(Reason.USB_TRANSFER_FAILED, "USB connection unavailable")
    }

    /** On [control]: errors the stream reported, and retirements that never finish. */
    private fun check() {
        if (releaseRequested || (state !is State.Streaming && state != State.Reconfiguring)) return
        connectionFailure()?.let { return fail(it) }
        if (state == State.Reconfiguring) return
        val stats = stream?.readStats() ?: return
        stats.asFailure()?.let { return fail(it) }
        val waitingSince = synchronized(epochLock) { retiredAtNanos } ?: return
        if (stats.epoch == stats.requestedEpoch) {
            synchronized(epochLock) { if (newestEpoch == stats.epoch) retiredAtNanos = null }
        } else if (nanoTime() - waitingSince > TimeUnit.MILLISECONDS.toNanos(timing.retireTimeoutMs)) {
            fail(DirectUsbFailure(Reason.USB_TRANSFER_FAILED, "the last output's URBs were not back within ${timing.retireTimeoutMs} ms"))
        }
    }

    private fun fail(failure: DirectUsbFailure) {
        if (state !is State.Streaming && state != State.Reconfiguring) return
        synchronized(epochLock) { state = State.Releasing(failure) }
        listener.onFailed(failure)
        cleanUp()
    }

    /**
     * On [control], in the architecture's order. The native stream's destruction is the safety barrier:
     * until every URB is back, nothing is closed or released, and the attempt is repeated later.
     */
    private fun cleanUp() {
        monitor?.cancel(false)
        monitor = null
        val current = stream
        if (current != null) {
            if (!current.destroy(timing.destroyTimeoutMs)) {
                try {
                    control.schedule(::cleanUp, timing.destroyRetryMs, TimeUnit.MILLISECONDS)
                } catch (stopped: RejectedExecutionException) {
                    // The owner shut the control thread down. The session stays releasing and keeps the
                    // device, its marker included, so the next start recovers it (architecture, "一直无法确认").
                    listener.onFailed(DirectUsbFailure(Reason.USB_TRANSFER_FAILED, "URBs still in the kernel when control stopped: $stopped"))
                }
                return
            }
            recordReclaimed(current)
            cleanupSteps += CleanupStep("stream reclaimed", true)
        }
        var allReleased = true
        streamingInterface?.let { number ->
            allReleased = cleanupStep("alternate setting 0 on interface $number") { link.selectAlternate(number, 0) }
            streamingInterface = null
        }
        val volumeRestoreFailed = restoreVolume?.let { restore ->
            restorePending = !cleanupStep("volume restored", Reason.VOLUME_CONTROL_FAILED, restore)
            restoreVolume = null
            restorePending
        } ?: false
        claimed.asReversed().forEach { number ->
            val released = cleanupStep("interface $number released") { link.release(number) }
            allReleased = allReleased && released
        }
        claimed.clear()
        val closed = cleanupStep("connection closed") { link.close(); true }
        allReleased = allReleased && closed
        // Only a device with every interface back may lose its marker; otherwise the next start recovers it.
        if (markerWritten) {
            cleanupSteps += CleanupStep("takeover marker cleared", markers.finish(allReleased, settingsRestored = !restorePending))
        }
        val record = CleanupRecord(cleanupSteps.toList(), onlyVolumeRestoreFailed = allReleased && volumeRestoreFailed)
        val released = synchronized(epochLock) {
            State.Released(record, (state as? State.Releasing)?.failure).also { state = it }
        }
        listener.onReleased(record, released.failure)
        releaseCallbacks.forEach { it(record) }
        releaseCallbacks.clear()
    }

    private fun recordReclaimed(current: UsbStream): UsbStreamStats? {
        val stats = current.readStats()
        synchronized(epochLock) {
            finalStats = stats
            finishedStream = current
        }
        finalTotals += stats?.sessionTotals ?: UsbStreamTotals.NONE
        stream = null
        progress = StreamProgress(finalTotals, null)
        return stats
    }

    private fun cleanupStep(
        name: String,
        failureReason: Reason = Reason.USB_TRANSFER_FAILED,
        action: () -> Boolean,
    ): Boolean {
        val succeeded = try {
            action()
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        cleanupSteps += CleanupStep(name, succeeded, failureReason)
        return succeeded
    }

    private fun retireNewest(current: UsbStream) {
        newestEpoch = current.retireOutput()
        newestEpochTaken = false
        retiredAtNanos = nanoTime()
    }

    private fun retire(output: Output) {
        val current = stream ?: return
        if (current !== output.owner) return
        synchronized(epochLock) {
            if (stream === output.owner && state is State.Streaming && output.epoch == newestEpoch && newestEpochTaken) retireNewest(current)
        }
    }

    private inner class Output(override val epoch: Long, val owner: UsbStream) : UsbOutputHandle {
        @Volatile
        private var released = false

        // State changes acquire this lock before destruction. A playback call can only use a live stream.
        override fun write(buffer: ByteBuffer, offset: Int, size: Int): Int = synchronized(epochLock) {
            if (released) return@synchronized -1
            if (state !is State.Streaming || stream !== owner) return@synchronized if (failure == null) 0 else -1
            owner.write(epoch, buffer, offset, size)
        }

        override fun setRunning(running: Boolean) = synchronized(epochLock) {
            if (!released && stream === owner && state is State.Streaming) owner.setRunning(epoch, running)
        }

        override fun markEndOfStream() = synchronized(epochLock) {
            if (!released && stream === owner && state is State.Streaming) owner.markEndOfStream(epoch)
        }

        private var lastStats: UsbStreamStats? = null
        override fun readStats(): UsbStreamStats? = synchronized(epochLock) {
            val stats = if (stream === owner && state is State.Streaming) owner.readStats()
                else finalStats.takeIf { finishedStream === owner } ?: lastStats
            stats?.takeIf { it.epoch == epoch }?.also { lastStats = it }
        }

        override val failure: DirectUsbFailure?
            get() = when (val current = state) {
                is State.Releasing -> current.failure
                is State.Released -> current.failure
                else -> null
            }

        /** A second call finds the epoch already ended, so it does nothing. */
        override fun release() {
            released = true
            retire(this)
        }
    }
}
