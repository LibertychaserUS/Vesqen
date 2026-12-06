package io.github.sumirenokai.vesqen.playback

import android.app.PendingIntent
import android.net.Uri
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import io.github.sumirenokai.vesqen.telemetry.TelemetryMediaItemExtras
import io.github.sumirenokai.vesqen.telemetry.TelemetrySourceFacts
import io.github.sumirenokai.vesqen.usb.control.UacRateRange
import io.github.sumirenokai.vesqen.usb.descriptor.SampleRates
import io.github.sumirenokai.vesqen.usb.descriptor.UacDescriptorParser
import io.github.sumirenokai.vesqen.usb.descriptor.UacFunction
import io.github.sumirenokai.vesqen.usb.descriptor.UacParseResult
import io.github.sumirenokai.vesqen.usb.descriptor.UacSyncType
import io.github.sumirenokai.vesqen.usb.descriptor.UacVersion
import io.github.sumirenokai.vesqen.usb.descriptor.UsbAudioTopology
import io.github.sumirenokai.vesqen.usb.engine.StreamPreflight
import io.github.sumirenokai.vesqen.usb.engine.UsbStreamEngine
import io.github.sumirenokai.vesqen.usb.plan.StreamingPlan
import io.github.sumirenokai.vesqen.usb.plan.StreamingPlanner
import io.github.sumirenokai.vesqen.usb.plan.StreamingPlanResult
import io.github.sumirenokai.vesqen.usb.plan.UsbBusSpeed
import io.github.sumirenokai.vesqen.usb.plan.StreamingRefusal
import io.github.sumirenokai.vesqen.usb.session.AndroidUsbLink
import io.github.sumirenokai.vesqen.usb.session.DirectUsbFailure
import io.github.sumirenokai.vesqen.usb.session.DirectUsbSession
import io.github.sumirenokai.vesqen.usb.session.TakeoverMarker
import io.github.sumirenokai.vesqen.usb.session.TakeoverMarkerStore
import io.github.sumirenokai.vesqen.usb.session.CleanupRecord
import io.github.sumirenokai.vesqen.usb.session.UsbTakeoverRecovery
import io.github.sumirenokai.vesqen.usb.session.UsbPlaybackVolume
import io.github.sumirenokai.vesqen.usb.session.UsbStreamFactory
import io.github.sumirenokai.vesqen.usb.session.activeUsbConfiguration
import io.github.sumirenokai.vesqen.usb.session.legacyRecoveryFallback
import io.github.sumirenokai.vesqen.usb.session.playbackVolume
import io.github.sumirenokai.vesqen.usb.session.UsbDeviceIdentity
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

/** What strict mode found when it looked at Vesqen's own USB path for a source (M7-4). */
internal sealed interface DirectUsbInspection {
    /** One USB audio device with permission, and a plan that carries the source. */
    data class Ready(
        val deviceName: String,
        val needsFixedVolumeConsent: UsbDeviceIdentity? = null,
    ) : DirectUsbInspection

    data class IntroductionNeeded(val deviceName: String, val device: UsbDeviceIdentity) : DirectUsbInspection

    data object NoDevice : DirectUsbInspection

    data object SeveralDevices : DirectUsbInspection

    /** The name needs no permission, so the reason can still say which device it is about. */
    data class PermissionNeeded(val deviceName: String) : DirectUsbInspection

    /**
     * [code] is the stable decision suffix, [formatRefused] true when only this source's format is the
     * problem. [details] holds what the DAC offers when it is.
     */
    data class Refused(
        val code: String,
        val formatRefused: Boolean = false,
        val deviceName: String? = null,
        val details: DirectUsbDetails? = null,
    ) : DirectUsbInspection
}

/**
 * 4d: why no depth could be planned for [source], from each depth's refusal. A limit of the device
 * itself (protocol version, bus speed) comes before the format, so such a device is not reported as
 * lacking the track's sample rate.
 */
internal fun directRefusal(
    topology: UsbAudioTopology,
    refusals: Collection<StreamingRefusal>,
    source: SourcePcmFormat,
): DirectUsbInspection.Refused {
    val function = topology.functions.firstOrNull { candidate ->
        candidate.streamingInterfaces.any { streaming -> streaming.alternateSettings.any { it.isPlayback } }
    } ?: return DirectUsbInspection.Refused("no_playback_function")
    return when {
        StreamingRefusal.VERSION_NOT_IMPLEMENTED in refusals -> DirectUsbInspection.Refused("uac_version_unsupported")
        StreamingRefusal.SPEED_UNSUPPORTED in refusals -> DirectUsbInspection.Refused("speed_unsupported")
        StreamingRefusal.PACKET_TOO_SMALL in refusals -> DirectUsbInspection.Refused("format_exceeds_bus", formatRefused = true)
        else -> {
            val details = source.toDirectDetails().withOffer(function)
            when {
                details.deviceSampleRatesHz.isEmpty() -> DirectUsbInspection.Refused("no_matching_format", formatRefused = true)
                details.deviceMaxBitsAtSourceRate == null ->
                    DirectUsbInspection.Refused("rate_unsupported", formatRefused = true, details = details)
                else -> DirectUsbInspection.Refused("depth_unsupported", formatRefused = true, details = details)
            }
        }
    }
}

/**
 * Whether this plan carries [source] unchanged: its rate, at least its depth (#65), and its channel
 * count, since strict output does not mix (#295).
 */
internal fun StreamingPlan.carries(source: SourcePcmFormat): Boolean =
    sampleRateHz == source.sampleRateHz && bitResolution >= source.bitDepth && channels == source.channelCount

/** What the source is, from the library's facts. */
internal fun TelemetrySourceFacts.toDirectDetails() = DirectUsbDetails(
    sourceCodec = codecLabel?.takeIf(String::isNotBlank),
    sourceSampleRateHz = sampleRateHz?.takeIf { it > 0 },
    sourceBitDepth = bitDepth?.takeIf { it > 0 },
    sourceChannelCount = channelCount?.takeIf { it > 0 },
)

/** What the source is, as the service planned for it. */
internal fun SourcePcmFormat.toDirectDetails() = DirectUsbDetails(
    sourceSampleRateHz = sampleRateHz,
    sourceBitDepth = bitDepth,
    sourceChannelCount = channelCount,
)

/**
 * Adds what [function]'s settings offer to these details: every rate, and the deepest depth at the
 * source's rate. Settings the own output cannot stream through at all are left out, and so are rates
 * a device cannot mean, such as 0 Hz or a range that ends below its start (#290). A UAC2 device's
 * rates come from its clock once the session has asked it ([clockRates], #284).
 */
internal fun DirectUsbDetails.withOffer(function: UacFunction, clockRates: List<UacRateRange>? = null): DirectUsbDetails {
    val formats = function.streamingInterfaces.flatMap { it.alternateSettings }
        .filter { it.isPlayback && it.streamingBlockers.isEmpty() }
        .mapNotNull { it.format }
    val rate = sourceSampleRateHz
    fun SampleRates.offered(): List<IntRange> =
        if (this == SampleRates.RuntimeUnknown) clockRates.orEmpty().map(UacRateRange::offered) else ranges()
    fun SampleRates.offers(rateHz: Int): Boolean =
        if (this == SampleRates.RuntimeUnknown) clockRates.orEmpty().any { rateHz in it } else rateHz in this
    return copy(
        deviceSampleRatesHz = formats.flatMap { it.sampleRates.offered() }
            .filter { it.first in 1..it.last }
            .distinct()
            .sortedBy { it.first },
        deviceMaxBitsAtSourceRate = rate?.let { formats.filter { format -> format.sampleRates.offers(rate) }.maxOfOrNull { it.bitResolution } },
        deviceChannelCount = formats.map { it.channels }.distinct().singleOrNull(),
    )
}

/** A subrange with a resolution of 0 offers its minimum alone. */
private fun UacRateRange.offered(): IntRange = if (resolution == 0) minimum..minimum else minimum..maximum

internal fun UacFunction.protocolToken(): String = when (version) {
    UacVersion.UAC1 -> "uac1"
    UacVersion.UAC2 -> "uac2"
    UacVersion.OTHER -> "other"
}

/** How the plan's data endpoint keeps time with the device, as its descriptor declares. */
internal fun UacFunction.syncToken(plan: StreamingPlan): String {
    val endpoint = streamingInterfaces.firstOrNull { it.interfaceNumber == plan.interfaceNumber }
        ?.alternateSettings?.firstOrNull { it.alternateSetting == plan.alternateSetting }?.dataEndpoint
    return when (endpoint?.syncType) {
        UacSyncType.ADAPTIVE -> "adaptive"
        UacSyncType.ASYNCHRONOUS -> "asynchronous"
        UacSyncType.SYNCHRONOUS -> "synchronous"
        UacSyncType.NONE, null -> "none"
    }
}

private operator fun SampleRates.contains(rateHz: Int): Boolean = when (this) {
    is SampleRates.Discrete -> rateHz in ratesHz
    is SampleRates.Continuous -> rateHz in minHz..maxHz
    SampleRates.RuntimeUnknown -> false
}

private fun SampleRates.ranges(): List<IntRange> = when (this) {
    is SampleRates.Discrete -> ratesHz.map { it..it }
    is SampleRates.Continuous -> listOf(minHz..maxHz)
    SampleRates.RuntimeUnknown -> emptyList()
}

/**
 * Vesqen's own USB output as the coordinator drives it: one device, its permission, its plan and the
 * [DirectUsbSession] between takeover and release. Calls come on the main thread unless noted.
 */
internal data class DirectUsbRecoveryResult(
    val failure: UsbOutputFailure? = null,
    val code: String = "direct_usb.recovered",
    val cleanup: CleanupRecord? = null,
)

@UnstableApi
internal interface DirectUsbRoute {
    interface Listener {
        fun onReleased(cleanup: CleanupRecord) = Unit
        fun onWirePlanChanged() = Unit

        /**
         * The route has posted a new output to the main thread. Register it before the next failure
         * callback. [follows] names the source a reused output continues from; its tail still plays
         * until this one's first frame is delivered. Null for a new output, which comes only after
         * Media3 released the previous one.
         */
        fun onOutputOpened(periodUid: Any, output: Any = periodUid, follows: Any? = null) = Unit

        /** The renderer supplied non-unity gain to the direct output. Any thread. */
        fun onOutputVolumeIgnored() = Unit

        /** Main thread: media delivery, pause and retirement, bound to the output that observed them. */
        fun onOutputActive(periodUid: Any, output: Any = periodUid, active: Boolean) = Unit

        /**
         * The session failed, or the format gate refused what Media3 configured; [details] then name
         * the item the gate checked and what the DAC offers. Any thread.
         */
        fun onFailed(failure: DirectUsbFailure, details: DirectUsbDetails? = null, periodUid: Any? = null, output: Any? = null) = Unit
    }

    /** What the strict sink plays through: the current session's outputs. */
    val provider: AudioOutputProvider

    /** From a finished takeover until release. The selecting sink reads it on the playback thread. */
    val streaming: Boolean

    /** Main thread: an inspected connection or a session is currently selected for the own route. */
    val hasSelectedDevice: Boolean

    /** Hardware-confirmed format. Null while waiting for a stream, reconfiguring or releasing. */
    val currentWirePlan: StreamingPlan?

    /** A current or unresolved takeover must give the device back before Android can play. */
    val recoveryPending: Boolean

    /** Completes on main after the previous service's cleanup and persisted recovery. No permission dialog. */
    fun recover(onDone: (DirectUsbRecoveryResult) -> Unit) = onDone(DirectUsbRecoveryResult())

    val lastCleanup: CleanupRecord? get() = null

    var listener: Listener?

    /** Playback thread: Media3 is configuring the sink for the item that [config] names (#282). */
    fun onSinkConfigured(config: AudioSink.AudioSinkConfig)

    /** User discontinuities invalidate even output-created notifications still queued on the main thread. */
    fun invalidateOutput() = Unit

    /** Probe on usb-control. Only a current request may install a connection or notify [onDone] on main. */
    fun inspect(source: SourcePcmFormat, isCurrent: () -> Boolean, onDone: (Result<DirectUsbInspection>) -> Unit)

    fun confirmIntroduction(expected: UsbDeviceIdentity): Boolean = false

    fun confirmFixedVolume(expected: UsbDeviceIdentity): Boolean = false

    /** USB Host lists an audio-class device, whether or not Android has an audio route for it (#293). */
    fun hasUsbAudioDevice(onDone: (Result<Boolean>) -> Unit)

    /** While streaming, what Chain shows about the own output. Any thread. */
    fun readings(): DirectUsbReadings? = null

    /** Shows the system's permission dialog for the device; only for a user's own action. */
    fun requestPermission(forRecovery: Boolean = false, onResult: (granted: Boolean) -> Unit)

    /** Takes over the device [inspect] planned for. [onDone] runs on the main thread, with null on success. */
    fun takeOver(onDone: (DirectUsbFailure?) -> Unit)

    /** What the device offers, for a takeover failure that depends on the source's format; null otherwise. */
    fun detailsFor(failure: DirectUsbFailure): DirectUsbDetails? = null

    /** Gives the device back. Safe to call at any time and more than once. */
    fun release(onReleased: ((DirectUsbReleaseResult) -> Unit)? = null)

    fun close()
}

/** The identity the route gives one source of an output, so a reused output can say what it continues. */
@UnstableApi
private class OutputSource(
    val token: Any,
    private val onActive: (Boolean) -> Unit,
    private val onFailure: (DirectUsbFailure) -> Unit,
    private val onInterrupted: (Long) -> Unit,
) : DirectUsbAudioOutput.PlaybackListener {
    override fun onActiveChanged(active: Boolean) = onActive(active)
    override fun onOutputInterrupted(durationMs: Long) = onInterrupted(durationMs)

    override fun onFailed(failure: DirectUsbFailure) = onFailure(failure)
}

internal enum class DirectUsbReleaseResult {
    RELEASED,
    VOLUME_RESTORE_FAILED,
    CLEANUP_FAILED,
}

/** Main-thread release barrier. The route drops a session before its control thread finishes cleanup. */
internal class PendingUsbReleases {
    private var outstanding = 0
    private var result = DirectUsbReleaseResult.RELEASED
    private val waiting = mutableListOf<(DirectUsbReleaseResult) -> Unit>()
    val pending: Boolean get() = outstanding > 0

    fun begin() { outstanding++ }

    fun await(callback: (DirectUsbReleaseResult) -> Unit) {
        if (pending) waiting += callback else callback(DirectUsbReleaseResult.RELEASED)
    }

    fun complete(finished: DirectUsbReleaseResult) {
        if (finished == DirectUsbReleaseResult.CLEANUP_FAILED || result == DirectUsbReleaseResult.RELEASED) {
            result = finished
        }
        if (--outstanding > 0) return
        val completed = result
        result = DirectUsbReleaseResult.RELEASED
        val callbacks = waiting.toList()
        waiting.clear()
        callbacks.forEach { it(completed) }
    }
}

/**
 * The production route. It looks at `UsbManager` itself on every inspection rather than trusting
 * what an event said, keeps one connection from inspection to release, and starts at the D4
 * volume ([DirectUsbVolumeMemory]). The listener's changes go through [volumes].
 */
@UnstableApi
internal class AndroidDirectUsbRoute(
    context: Context,
    private val markers: TakeoverMarkerStore,
    private val volumes: DirectUsbVolumeControl,
    private val volumeMemory: DirectUsbVolumeMemory,
    private val control: ScheduledExecutorService = sharedControl,
    private val onOutputInterrupted: (Long) -> Unit = {},
    private val streams: UsbStreamFactory = UsbStreamFactory.NATIVE,
    private val busSpeed: (Int) -> UsbStreamEngine.SpeedQuery = { UsbStreamEngine.busSpeed(it) },
) : DirectUsbRoute {
    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(UsbManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    private class Prepared(
        val device: UsbDevice, val connection: UsbDeviceConnection, val configuration: UsbConfiguration, val function: UacFunction,
        /** Descriptor proposal for the initial takeover. Only the session confirms an active wire format. */
        val initialPlan: StreamingPlan,
        val speed: UsbBusSpeed, val source: SourcePcmFormat,
    )

    /** The takeover failure whose details [detailsFor] gives, kept past the release that follows it. */
    private var failureDetails: Pair<DirectUsbFailure, DirectUsbDetails>? = null

    private val releases = PendingUsbReleases()
    // Unclaimed handles also finish before release acknowledges, but never require takeover recovery.
    private val inspectionHandles = PendingUsbReleases()
    private var recovering = false
    private val recoveryCallbacks = mutableListOf<(DirectUsbRecoveryResult) -> Unit>()
    @Volatile override var lastCleanup: CleanupRecord? = null
        private set
    // Main thread owns the installed handle and both generations. A new connection belongs to the worker until accepted.
    private var prepared: Prepared? = null
    private var onPreparedDetach: (() -> Unit)? = null
    private var inspectionGeneration = 0L
    private var topologyGeneration = 0L
    @Volatile
    private var session: DirectUsbSession? = null

    /** What [readings] reports, set once a takeover is ready and cleared on release. */
    private class StreamingOutput(
        val session: DirectUsbSession,
        val device: UsbDeviceIdentity,
        val provider: DirectUsbAudioOutputProvider,
        val function: UacFunction,
        @Volatile var volume: Int?,
    )

    /** Main thread: one volume request goes to the device at a time, and only the newest waits. */
    private var volumeInFlight = false
    // At once on the main thread, so a request counts as waiting before the read-back of the one before
    // it settles the control's level (key presses and read-backs both arrive there).
    private val volumeSetter: (Int) -> Unit = { target ->
        if (Looper.myLooper() == main.looper) setVolume(target) else main.post { setVolume(target) }
    }
    private var volumeWaiting: Int? = null

    @Volatile
    private var streamingOutput: StreamingOutput? = null
    private data class PermissionRequest(val uri: Uri, val device: UsbDeviceIdentity, val reply: (Boolean) -> Unit)
    private var permissionRequest: PermissionRequest? = null

    @Volatile
    private var configuringSource: TelemetrySourceFacts? = null

    // Only the Media3 renderer reads and writes the configured period UID and its generation.
    private var configuringPeriodUid: Any? = null
    private var configuringGeneration = 0L
    /** Main looper invalidates the output; the renderer reads the generation when configuring and reporting it. */
    @Volatile private var outputGeneration = 0L

    override fun invalidateOutput() { outputGeneration++ }

    override val streaming: Boolean get() = streamingOutput != null
    override val hasSelectedDevice: Boolean get() = prepared != null || session != null
    override val currentWirePlan: StreamingPlan? get() = streamingOutput?.session?.wirePlan

    private val DirectUsbSession.wirePlan: StreamingPlan?
        get() = (state as? DirectUsbSession.State.Streaming)?.plan

    @Volatile
    override var listener: DirectUsbRoute.Listener? = null

    private val permissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val request = permissionRequest ?: return
            if (intent.data != request.uri) return
            permissionRequest = null
            val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            val granted = device?.identity() == request.device &&
                intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            request.reply(granted)
        }
    }

    private val topologyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java) ?: return
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                val identity = device.identity()
                control.execute { markers.onDeviceDetached(identity) }
            }
            if (device.deviceId != prepared?.device?.deviceId && !device.isUsbAudioDevice()) return
            topologyGeneration++
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED && device.deviceId == prepared?.device?.deviceId) {
                volumeMemory.forgetConnection()
                val current = session
                if (current != null) {
                    prepared = null // The session owns cleanup. A reconnect cannot reuse its old handle.
                    current.onDeviceDetached()
                } else {
                    val notify = onPreparedDetach
                    releaseOutput()
                    notify?.invoke()
                }
            }
        }
    }

    init {
        ContextCompat.registerReceiver(appContext, permissionReceiver,
            IntentFilter(ACTION_PERMISSION).apply { addDataScheme(PERMISSION_SCHEME) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(
            appContext,
            topologyReceiver,
            IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED).apply { addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        volumes.attach(volumeSetter)
    }

    override val provider: AudioOutputProvider = object : AudioOutputProvider {
        private fun current() = streamingOutput?.provider

        override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.FormatSupport =
            current()?.getFormatSupport(formatConfig)
                ?: AudioOutputProvider.FormatSupport.Builder().setFormatSupportLevel(AudioOutputProvider.FORMAT_UNSUPPORTED).build()

        override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig =
            current()?.getOutputConfig(formatConfig) ?: throw AudioOutputProvider.ConfigurationException("No own USB session")

        override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput =
            current()?.getAudioOutput(config) ?: throw AudioOutputProvider.InitializationException()

        override fun addListener(listener: AudioOutputProvider.Listener) = Unit

        override fun removeListener(listener: AudioOutputProvider.Listener) = Unit

        override fun release() = Unit
    }

    override fun onSinkConfigured(config: AudioSink.AudioSinkConfig) {
        configuringGeneration = outputGeneration
        configuringPeriodUid = config.mediaPeriodId?.periodUid
        configuringSource = config.mediaPeriodId?.takeIf { !config.timeline.isEmpty }?.let { period ->
            val index = config.timeline.getIndexOfPeriod(period.periodUid).takeIf { it != C.INDEX_UNSET }
                ?: return@let null
            val window = config.timeline.getWindow(config.timeline.getPeriod(index, Timeline.Period()).windowIndex, Timeline.Window())
            TelemetryMediaItemExtras.read(window.mediaItem.mediaMetadata.extras)
        }
    }

    override val recoveryPending: Boolean get() = recovering || releases.pending || markers.isOccupied()

    override fun recover(onDone: (DirectUsbRecoveryResult) -> Unit) {
        recoveryCallbacks += onDone
        if (recovering) return
        recovering = true
        markers.whenIdle {
            control.execute {
                val result = try {
                    recoverSavedDevice()
                } catch (_: SecurityException) {
                    DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.permission_required")
                } catch (_: IllegalStateException) {
                    DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.usb_transfer_failed")
                }
                main.post {
                    lastCleanup = result.cleanup
                    recovering = false
                    val callbacks = recoveryCallbacks.toList()
                    recoveryCallbacks.clear()
                    callbacks.forEach { it(result) }
                }
            }
        }
    }

    private fun recoverSavedDevice(): DirectUsbRecoveryResult {
        val marker = markers.recoveryRecord() ?: return DirectUsbRecoveryResult()
        val device = usbManager.deviceList.values.firstOrNull {
            it.deviceId == marker.device.deviceId && it.vendorId == marker.device.vendorId && it.productId == marker.device.productId
        } ?: return DirectUsbRecoveryResult()
        if (!usbManager.hasPermission(device)) {
            return DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.permission_required")
        }
        val connection = usbManager.openDevice(device)
            ?: return DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.open_failed")
        var recoveryOwnsConnection = false
        try {
            val unidentified = if (marker.configurationValue == null) {
                DirectUsbFailure.Reason.RECOVERY_RECONNECT.decisionCode()
            } else {
                "direct_usb.descriptors_refused"
            }
            val parsed = connection.rawDescriptors?.let(UacDescriptorParser::parse)
            val topology = (parsed as? UacParseResult.Parsed)?.topology
                ?: return DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, unidentified)
            val fallback = device.legacyRecoveryFallback(topology, marker)
            val configuration = device.activeUsbConfiguration(connection, fallback)
            val active = configuration?.let { topology.forConfiguration(it.id) }
            if (configuration == null || active == null ||
                (marker.configurationValue != null && marker.configurationValue != configuration.id)
            ) {
                return DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, DirectUsbFailure.Reason.RECOVERY_RECONNECT.decisionCode())
            }
            val link = AndroidUsbLink(device, connection, configuration, legacyRecoveryFallback = fallback)
            recoveryOwnsConnection = true
            val result = UsbTakeoverRecovery(marker.device, link, active.functions, markers, legacyFunctions = topology.functions)
                .recover().toRecoveryResult()
            // The exclusively numbered function can still be inactive. A refused claim keeps its
            // exact cleanup evidence and lets the listener know how to retire the old connection.
            return if (marker.configurationValue == null && result.code == DirectUsbFailure.Reason.USB_TRANSFER_FAILED.decisionCode()) {
                result.copy(code = DirectUsbFailure.Reason.RECOVERY_RECONNECT.decisionCode())
            } else result
        } finally {
            if (!recoveryOwnsConnection) connection.close()
        }
    }

    private fun <T> probeOnControl(probe: () -> T, onMain: (Result<T>) -> Unit) {
        control.execute {
            val result = try {
                Result.success(probe())
            } catch (failure: RuntimeException) {
                Result.failure(failure)
            } catch (fatal: Error) {
                // Settle the owner's pending handle before this worker reports the fatal error.
                main.post { onMain(Result.failure(IllegalStateException("USB device probe failed", fatal))) }
                throw fatal
            }
            main.post { onMain(result) }
        }
    }

    override fun hasUsbAudioDevice(onDone: (Result<Boolean>) -> Unit) =
        probeOnControl({ usbManager.deviceList.values.any(UsbDevice::isUsbAudioDevice) }, onDone)

    override fun inspect(source: SourcePcmFormat, isCurrent: () -> Boolean, onDone: (Result<DirectUsbInspection>) -> Unit) {
        val generation = ++inspectionGeneration
        val topology = topologyGeneration

        // Android can deliver an attach/detach after enumeration, even while the worker is reading
        // descriptors. Enumerate again for a live request; obsolete requests only return their handle.
        fun accept(candidate: Prepared? = null): Boolean {
            val current = generation == inspectionGeneration && isCurrent()
            if (current && topology == topologyGeneration) return true
            candidate?.let(::closeUnclaimed)
            if (current) inspect(source, isCurrent, onDone)
            return false
        }

        probeOnControl({
            val devices = usbManager.deviceList.values.filter(UsbDevice::isUsbAudioDevice)
            val device = devices.singleOrNull()
            val decision = when {
                devices.isEmpty() -> DirectUsbInspection.NoDevice
                device == null -> DirectUsbInspection.SeveralDevices
                !volumeMemory.introductionConfirmed() -> DirectUsbInspection.IntroductionNeeded(device.displayName(), device.identity())
                !usbManager.hasPermission(device) -> DirectUsbInspection.PermissionNeeded(device.displayName())
                else -> null
            }
            device to decision
        }) { found ->
            if (!accept()) return@probeOnControl
            val (device, decision) = found.getOrElse { return@probeOnControl onDone(Result.failure(it)) }
            if (decision != null) return@probeOnControl onDone(Result.success(decision))
            checkNotNull(device)
            val held = prepared
            if (held != null && streaming && held.device.identity() == device.identity()) {
                val current = checkNotNull(streamingOutput).session
                val plan = when (val state = current.state) {
                    is DirectUsbSession.State.Streaming -> state.plan.takeIf { it.carries(source) }
                    DirectUsbSession.State.Reconfiguring -> held.planForSource(source, current)
                    else -> null
                }
                if (plan != null) {
                    return@probeOnControl onDone(Result.success(DirectUsbInspection.Ready(device.displayName())))
                }
            }
            releaseOutput()
            var candidate: Prepared? = null
            inspectionHandles.begin()
            probeOnControl({
                val name = device.displayName()
                val connection = usbManager.openDevice(device)
                if (connection == null) DirectUsbInspection.Refused("open_failed", deviceName = name) else try {
                    inspectConnection(source, device, name, connection) { candidate = it }
                } finally {
                    if (candidate == null) connection.close()
                }
            }) { result ->
                try {
                    if (accept(candidate)) {
                        prepared = candidate
                        if (candidate != null) onPreparedDetach = {
                            if (generation == inspectionGeneration && isCurrent()) {
                                listener?.onFailed(DirectUsbFailure(DirectUsbFailure.Reason.DEVICE_DISCONNECTED, "the device was detached"))
                            }
                        }
                        onDone(result)
                    }
                } finally {
                    inspectionHandles.complete(DirectUsbReleaseResult.RELEASED)
                }
            }
        }
    }

    private fun inspectConnection(
        source: SourcePcmFormat, device: UsbDevice, name: String, connection: UsbDeviceConnection,
        onPrepared: (Prepared) -> Unit,
    ): DirectUsbInspection {
        val parsed = connection.rawDescriptors?.let(UacDescriptorParser::parse) as? UacParseResult.Parsed
            ?: return DirectUsbInspection.Refused("descriptors_refused", deviceName = name)
        val configuration = device.activeUsbConfiguration(connection)
            ?: return DirectUsbInspection.Refused("descriptors_refused", deviceName = name)
        val active = parsed.topology.forConfiguration(configuration.id)
            ?: return DirectUsbInspection.Refused("descriptors_refused", deviceName = name)
        val speed = busSpeed(connection.fileDescriptor)
        val refusals = mutableListOf<StreamingRefusal>()
        // The deepest depth the device offers at this rate: tracks of other depths then share the
        // DAC's setting, 16-bit samples gaining zeros below them (#65).
        for (bits in WIRE_DEPTHS.filter { it >= source.bitDepth }) {
            when (val preflight = StreamPreflight.run(active, speed, source.sampleRateHz, bits)) {
                is StreamPreflight.Ready -> {
                    // The settings the own output streams through are stereo, so a known mono or
                    // multichannel source is refused here, before anything is claimed (#295).
                    if (!preflight.plan.carries(source)) {
                        return DirectUsbInspection.Refused(
                            "channels_unsupported",
                            formatRefused = true,
                            deviceName = name,
                            details = source.toDirectDetails().withOffer(preflight.function),
                        )
                    }
                    val identity = device.identity()
                    val needsConsent = when (preflight.function.playbackVolume(preflight.plan)) {
                        UsbPlaybackVolume.Unsupported -> return DirectUsbInspection.Refused("volume_control_failed", deviceName = name)
                        UsbPlaybackVolume.Fixed -> identity.takeUnless(volumeMemory::fixedVolumeConfirmed)
                        is UsbPlaybackVolume.Master -> null
                    }
                    onPrepared(Prepared(device, connection, configuration, preflight.function, preflight.plan, preflight.speed, source))
                    return DirectUsbInspection.Ready(name, needsConsent)
                }
                StreamPreflight.NoPlaybackFunction ->
                    return DirectUsbInspection.Refused("no_playback_function", deviceName = name)
                is StreamPreflight.LibraryUnavailable ->
                    return DirectUsbInspection.Refused("engine_unavailable", deviceName = name)
                is StreamPreflight.Refused -> refusals += preflight.reason
            }
        }
        return directRefusal(active, refusals, source).copy(deviceName = name)
    }

    override fun requestPermission(forRecovery: Boolean, onResult: (granted: Boolean) -> Unit) {
        permissionRequest = null
        val requested = try {
            requestDevicePermission(forRecovery, onResult)
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        if (!requested) {
            permissionRequest = null
            onResult(false)
        }
    }

    private fun requestDevicePermission(forRecovery: Boolean, onResult: (Boolean) -> Unit): Boolean {
        val candidates = usbManager.deviceList.values.filter(UsbDevice::isUsbAudioDevice)
        val device = if (forRecovery) {
            val saved = markers.recoveryRecord()?.device ?: return false
            candidates.firstOrNull { it.deviceId == saved.deviceId && it.vendorId == saved.vendorId && it.productId == saved.productId }
        } else {
            candidates.singleOrNull()
        } ?: return false
        // Intent data participates in PendingIntent identity, including after service recreation.
        val uri = Uri.fromParts(PERMISSION_SCHEME, java.util.UUID.randomUUID().toString(), null)
        permissionRequest = PermissionRequest(uri, device.identity(), onResult)
        usbManager.requestPermission(
            device,
            // Mutable: the system adds the device and the answer to this intent.
            PendingIntent.getBroadcast(
                appContext,
                0,
                Intent(ACTION_PERMISSION, uri).setPackage(appContext.packageName),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT,
            ),
        )
        return true
    }

    override fun detailsFor(failure: DirectUsbFailure): DirectUsbDetails? = failureDetails?.takeIf { it.first === failure }?.second

    private fun UsbDevice.identity() = UsbDeviceIdentity(deviceId, vendorId, productId)

    override fun confirmIntroduction(expected: UsbDeviceIdentity): Boolean {
        val device = usbManager.deviceList.values.filter(UsbDevice::isUsbAudioDevice).singleOrNull() ?: return false
        return device.identity() == expected && volumeMemory.confirmIntroduction()
    }

    override fun confirmFixedVolume(expected: UsbDeviceIdentity): Boolean {
        val device = usbManager.deviceList.values.filter(UsbDevice::isUsbAudioDevice).singleOrNull() ?: return false
        return device.identity() == expected && usbManager.hasPermission(device) && volumeMemory.confirmFixedVolume(expected)
    }

    override fun takeOver(onDone: (DirectUsbFailure?) -> Unit) {
        val target = prepared ?: return onDone(DirectUsbFailure(DirectUsbFailure.Reason.USB_TRANSFER_FAILED, "nothing was inspected"))
        val identity = target.device.identity()
        lateinit var next: DirectUsbSession
        next = DirectUsbSession(
            device = identity,
            link = AndroidUsbLink(
                target.device, target.connection, target.configuration,
                permission = { usbManager.hasPermission(target.device) },
                connectionPresent = { usbManager.deviceList.values.any { it.deviceId == target.device.deviceId } },
            ),
            function = target.function,
            markers = markers,
            control = control,
            streams = streams,
            listener = object : DirectUsbSession.Listener {
                // A session given back on purpose may still report; only the current one counts.
                override fun onFailed(failure: DirectUsbFailure) {
                    main.post { if (session === next) listener?.onFailed(failure) }
                }
                override fun onReconfiguring() = notifyWirePlanChanged()

                override fun onReconfigured(plan: StreamingPlan) = notifyWirePlanChanged()

                private fun notifyWirePlanChanged() {
                    main.post { if (session === next) listener?.onWirePlanChanged() }
                }
            },
        )
        session = next
        onPreparedDetach = null // From now on the session reports detach and owns the connection.
        next.takeOver(target.initialPlan, volumeMemory.startVolume(identity), volumeMemory.fixedVolumeConfirmed(identity)) { result ->
            main.post {
                if (session !== next) return@post
                when (result) {
                    is DirectUsbSession.Takeover.Ready -> {
                        val outputs = DirectUsbAudioOutputProvider(
                            target.initialPlan,
                            openOutput = next::openOutput,
                            onVolumeIgnored = { if (session === next) listener?.onOutputVolumeIgnored() },
                            openPlannedOutput = next::openOutput,
                            planForSource = { source -> target.planForSource(source, next) },
                            source = { configuringSource },
                            onFormatRefused = { failure ->
                                val details = configuringSource?.toDirectDetails()?.withOffer(target.function, next.clockRates)
                                val period = configuringPeriodUid
                                val generation = configuringGeneration
                                StrictUsbFormatRefusal {
                                    if (session === next && generation == outputGeneration) listener?.onFailed(failure, details, period)
                                }
                            },
                            listenerFactory = { continuing ->
                                val uid = configuringPeriodUid
                                val generation = outputGeneration
                                val token = Any()
                                val follows = (continuing as? OutputSource)?.token
                                val details = configuringSource?.toDirectDetails()?.withOffer(target.function, next.clockRates)
                                if (uid != null) main.post {
                                    if (session === next && outputGeneration == generation) listener?.onOutputOpened(uid, token, follows)
                                }
                                OutputSource(
                                    token,
                                    // A completed gap is a historical event, including when this
                                    // renderer closes after the route has already been retired.
                                    onInterrupted = onOutputInterrupted,
                                    onActive = { active ->
                                        if (uid != null) main.post {
                                            if (session === next && outputGeneration == generation) listener?.onOutputActive(uid, token, active)
                                        }
                                    },
                                    onFailure = { failure ->
                                        if (session === next && outputGeneration == generation) listener?.onFailed(failure, details, uid, token)
                                    },
                                )
                            },
                        )
                        streamingOutput = StreamingOutput(next, identity, outputs, target.function, result.volumeNow)
                        val level = result.volumeNow
                        if (level == null) {
                            volumes.publish(null, fixed = true)
                        } else {
                            val range = checkNotNull(next.volumeRange)
                            volumes.publish(DirectUsbVolume(level, range.minimum, range.maximum, range.resolution))
                        }
                        onDone(null)
                    }
                    is DirectUsbSession.Takeover.Failed -> {
                        // A UAC2 clock lists its rates only once claimed: say which ones it offered (#284).
                        failureDetails = result.failure.takeIf { it.reason == DirectUsbFailure.Reason.SAMPLE_RATE_UNSUPPORTED }
                            ?.let { it to target.source.toDirectDetails().withOffer(target.function, next.clockRates) }
                        release()
                        onDone(result.failure)
                    }
                }
            }
        }
    }

    private fun Prepared.planForSource(source: SourcePcmFormat, owner: DirectUsbSession): StreamingPlan? {
        owner.wirePlan?.takeIf { it.carries(source) }?.let { return it }
        return WIRE_DEPTHS.asSequence().filter { it >= source.bitDepth }.mapNotNull { bits ->
            (StreamingPlanner.plan(function, speed, source.sampleRateHz, bits, owner.clockRates) as? StreamingPlanResult.Planned)?.plan
        }.firstOrNull { it.carries(source) }
    }

    override fun readings(): DirectUsbReadings? {
        val facts = streamingOutput ?: return null
        val plan = facts.session.wirePlan ?: return null
        val totals = facts.session.totals()
        return DirectUsbReadings(
            sampleRateHz = plan.sampleRateHz,
            bitDepth = plan.bitResolution,
            subslotBytes = plan.subslotBytes,
            channelCount = plan.channels,
            protocol = facts.function.protocolToken(),
            syncType = facts.function.syncToken(plan),
            // UAC volume is in 1/256 dB.
            hardwareVolumeDb = facts.volume?.div(256.0),
            deliveredFrames = totals.deliveredFrames,
            underruns = totals.underruns,
            lostFrames = totals.lostFrames,
            failedPackets = totals.failedPackets,
        )
    }

    /** Main thread. The device's read-back, not the request, is what gets published and remembered. */
    private fun setVolume(target: Int) {
        val facts = streamingOutput ?: return
        if (facts.volume == null) return
        if (volumeInFlight) {
            volumeWaiting = target
            return
        }
        volumeInFlight = true
        facts.session.setVolume(target) { readBack ->
            main.post {
                volumeInFlight = false
                val waiting = volumeWaiting
                volumeWaiting = null
                if (streamingOutput === facts && readBack != null) {
                    facts.volume = readBack
                    volumes.state.value?.let { volumes.publish(it.copy(current = readBack), settled = waiting == null) }
                    volumeMemory.remember(facts.device, readBack)
                }
                if (waiting != null) setVolume(waiting)
            }
        }
    }

    override fun release(onReleased: ((DirectUsbReleaseResult) -> Unit)?) {
        permissionRequest = null
        inspectionGeneration++
        releaseOutput()
        if (onReleased != null) releases.await { sessionResult ->
            inspectionHandles.await { handles ->
                onReleased(if (handles == DirectUsbReleaseResult.CLEANUP_FAILED) handles else sessionResult)
            }
        }
    }

    private fun closeUnclaimed(held: Prepared) {
        inspectionHandles.begin()
        probeOnControl(held.connection::close) { result ->
            inspectionHandles.complete(if (result.isSuccess) DirectUsbReleaseResult.RELEASED else DirectUsbReleaseResult.CLEANUP_FAILED)
        }
    }

    private fun releaseOutput() {
        streamingOutput = null
        volumeWaiting = null
        volumes.publish(null)
        val current = session
        session = null
        val held = prepared
        prepared = null
        onPreparedDetach = null
        if (current != null) {
            releases.begin()
            current.release { cleanup ->
                main.post {
                    lastCleanup = cleanup
                    releases.complete(when {
                        cleanup.firstFailure == null -> DirectUsbReleaseResult.RELEASED
                        cleanup.onlyVolumeRestoreFailed -> DirectUsbReleaseResult.VOLUME_RESTORE_FAILED
                        else -> DirectUsbReleaseResult.CLEANUP_FAILED
                    })
                    listener?.onReleased(cleanup)
                }
            }
        } else if (held != null) {
            closeUnclaimed(held)
        }
    }

    override fun close() {
        release()
        volumes.detach(volumeSetter)
        runCatching { appContext.unregisterReceiver(permissionReceiver) }
        runCatching { appContext.unregisterReceiver(topologyReceiver) }
    }

    private fun UsbDevice.displayName(): String = productName?.takeIf(String::isNotBlank) ?: "USB audio $deviceId"

    private companion object {
        // Cleanup retries must survive PlaybackService destruction. The executor starts on first use.
        val sharedControl = Executors.newSingleThreadScheduledExecutor { Thread(it, "usb-control") }
        const val ACTION_PERMISSION = "io.github.sumirenokai.vesqen.playback.USB_PERMISSION"
        const val PERMISSION_SCHEME = "vesqen-usb-permission"

        val WIRE_DEPTHS = listOf(32, 24, 16)
    }
}

/** Survives the process, so a later start can give back a device a crash left claimed (M7-4). */
internal class PreferencesTakeoverMarkerStore(context: Context) : TakeoverMarkerStore() {
    private val usbManager = context.getSystemService(UsbManager::class.java)
    private val preferences = context.getSharedPreferences("direct_usb_takeover", Context.MODE_PRIVATE)

    override fun hasPendingRecovery(): Boolean {
        if (!preferences.contains(DEVICE_ID)) return false
        // A physically removed connection cannot be restored. A still-live owner is protected by acquire().
        val id = preferences.getInt(DEVICE_ID, -1)
        // A failed enumeration cannot establish a detach. Keep the record for a recovery attempt.
        return try {
            usbManager.deviceList.values.any { it.deviceId == id &&
                it.vendorId == preferences.getInt(VENDOR_ID, -1) && it.productId == preferences.getInt(PRODUCT_ID, -1) }
        } catch (_: SecurityException) {
            true
        } catch (_: IllegalStateException) {
            true
        }
    }

    override fun read(): TakeoverMarker? {
        if (!preferences.contains(DEVICE_ID)) return null
        return TakeoverMarker(
            UsbDeviceIdentity(preferences.getInt(DEVICE_ID, -1), preferences.getInt(VENDOR_ID, -1), preferences.getInt(PRODUCT_ID, -1)),
            volumeBefore = if (preferences.contains(VOLUME_BEFORE)) preferences.getInt(VOLUME_BEFORE, 0) else null,
            mutedBefore = if (preferences.contains(MUTED_BEFORE)) preferences.getBoolean(MUTED_BEFORE, false) else null,
            controlInterface = if (preferences.contains(CONTROL_INTERFACE)) preferences.getInt(CONTROL_INTERFACE, -1) else null,
            volumeUnitId = if (preferences.contains(VOLUME_UNIT_ID)) preferences.getInt(VOLUME_UNIT_ID, -1) else null,
            configurationValue = if (preferences.contains(CONFIGURATION_VALUE)) preferences.getInt(CONFIGURATION_VALUE, -1) else null,
        )
    }

    override fun write(marker: TakeoverMarker) = preferences.edit().apply {
        putInt(DEVICE_ID, marker.device.deviceId)
        putInt(VENDOR_ID, marker.device.vendorId)
        putInt(PRODUCT_ID, marker.device.productId)
        marker.volumeBefore?.let { putInt(VOLUME_BEFORE, it) } ?: remove(VOLUME_BEFORE)
        marker.mutedBefore?.let { putBoolean(MUTED_BEFORE, it) } ?: remove(MUTED_BEFORE)
        marker.controlInterface?.let { putInt(CONTROL_INTERFACE, it) } ?: remove(CONTROL_INTERFACE)
        marker.volumeUnitId?.let { putInt(VOLUME_UNIT_ID, it) } ?: remove(VOLUME_UNIT_ID)
        marker.configurationValue?.let { putInt(CONFIGURATION_VALUE, it) } ?: remove(CONFIGURATION_VALUE)
    }.commit()

    override fun clear() = preferences.edit().clear().commit()

    override fun clearDetachedMarker() = preferences.edit().clear().apply()

    private companion object {
        const val DEVICE_ID = "device_id"
        const val VENDOR_ID = "vendor_id"
        const val PRODUCT_ID = "product_id"
        const val VOLUME_BEFORE = "volume_before"
        const val MUTED_BEFORE = "muted_before"
        const val CONTROL_INTERFACE = "control_interface"
        const val VOLUME_UNIT_ID = "volume_unit_id"
        const val CONFIGURATION_VALUE = "configuration_value"
    }
}

/**
 * The own path's failures in the existing strict vocabulary, which device reports also use. The
 * decision code keeps the exact reason; dedicated failure kinds and their texts come with M7-4's
 * user-facing step, together with the report vocabulary.
 */
internal fun DirectUsbFailure.toStrictFailure(): Pair<UsbOutputFailure, String> = when (reason) {
    DirectUsbFailure.Reason.SOURCE_FORMAT_UNKNOWN -> UsbOutputFailure.SOURCE_FORMAT_UNKNOWN
    DirectUsbFailure.Reason.SOURCE_DSD,
    DirectUsbFailure.Reason.SOURCE_NOT_LOSSLESS,
    DirectUsbFailure.Reason.SOURCE_BIT_DEPTH_UNSUPPORTED,
    DirectUsbFailure.Reason.SOURCE_FORMAT_UNSUPPORTED,
    DirectUsbFailure.Reason.DECODER_PRECISION_LOST,
    DirectUsbFailure.Reason.NO_MATCHING_DIRECT_FORMAT,
    DirectUsbFailure.Reason.SAMPLE_RATE_UNSUPPORTED -> UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED
    DirectUsbFailure.Reason.DEVICE_DISCONNECTED -> UsbOutputFailure.DEVICE_DISCONNECTED
    DirectUsbFailure.Reason.INTERFACE_CLAIM_FAILED,
    DirectUsbFailure.Reason.VOLUME_CONTROL_FAILED,
    DirectUsbFailure.Reason.SAMPLE_RATE_SET_FAILED,
    DirectUsbFailure.Reason.SAMPLE_RATE_READBACK_MISMATCH,
    DirectUsbFailure.Reason.USB_ENGINE_UNAVAILABLE,
    DirectUsbFailure.Reason.USB_TRANSFER_FAILED,
    DirectUsbFailure.Reason.RECOVERY_RECONNECT,
    DirectUsbFailure.Reason.FEEDBACK_TIMEOUT,
    DirectUsbFailure.Reason.FEEDBACK_OUT_OF_RANGE,
    DirectUsbFailure.Reason.USB_PERMISSION_REVOKED,
    DirectUsbFailure.Reason.PCM_NOT_EXACT -> UsbOutputFailure.PLATFORM_ERROR
} to reason.decisionCode()

internal fun CleanupRecord.toRecoveryResult(): DirectUsbRecoveryResult {
    val failure = firstFailure ?: return DirectUsbRecoveryResult(cleanup = this)
    return DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, failure.failureReason.decisionCode(), this)
}

internal fun DirectUsbFailure.Reason.decisionCode(): String = when (this) {
    // The code a refusal before the takeover uses, so the user reads the same explanation (#284).
    DirectUsbFailure.Reason.SAMPLE_RATE_UNSUPPORTED -> "direct_usb.rate_unsupported"
    else -> "direct_usb.${name.lowercase()}"
}
