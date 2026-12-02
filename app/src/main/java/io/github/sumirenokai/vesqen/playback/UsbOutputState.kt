package io.github.sumirenokai.vesqen.playback

import android.os.Bundle
import java.util.concurrent.CopyOnWriteArraySet

internal const val OFFICIAL_USB_ACTIVE = "strict_usb.active"

enum class UsbOutputMode {
    SYSTEM,
    STRICT_BIT_PERFECT,
}

enum class UsbOutputPhase {
    SYSTEM,
    AVAILABLE,
    APPLYING,
    ACTIVE,
    FAILED,
}

enum class UsbOutputFailure {
    UNSUPPORTED_ANDROID_VERSION,
    USB_HOST_UNAVAILABLE,
    MODIFY_AUDIO_SETTINGS_DENIED,
    NO_USB_AUDIO_DEVICE,
    SOURCE_FORMAT_UNKNOWN,
    SOURCE_FORMAT_UNSUPPORTED,
    MIXER_QUERY_FAILED,
    NO_MATCHING_MIXER_ATTRIBUTE,
    MIXER_REQUEST_REJECTED,
    MIXER_READBACK_MISMATCH,
    MIXER_CLEAR_FAILED,
    AUDIO_TRACK_FORMAT_MISMATCH,
    PREFERRED_DEVICE_REJECTED,
    ROUTE_UNAVAILABLE,
    ROUTE_MISMATCH,
    DEVICE_DISCONNECTED,
    PROCESSING_NOT_NEUTRAL,
    SERVICE_STOPPED,
    PLATFORM_ERROR,
    /** #119: strict output is a paid feature whose trial ended without a purchase. */
    TRIAL_ENDED,
}

/** Why this strict-output attempt exists; presentation decides how prominently to show a failure. */
enum class UsbOutputFailureOrigin {
    SERVICE_START,
    QUEUE_RESTORE,
    USER_PLAYBACK,
    USER_MODE_CHANGE,
    TRACK_TRANSITION,
    ROUTE_CHANGE,
    PROCESSING_CHANGE,
    SERVICE_STOP,
}

data class AudioFormatSummary(
    val sampleRateHz: Int,
    val channelCount: Int,
    val encoding: String,
) {
    init {
        require(sampleRateHz > 0) { "Sample rate must be positive" }
        require(channelCount > 0) { "Channel count must be positive" }
        require(encoding.isNotBlank()) { "Encoding cannot be blank" }
    }

    val displayName: String
        get() = "${sampleRateHz / 1_000f} kHz · $encoding · $channelCount ch"
}

/** Stable public USB identity. Serial numbers and usbfs paths are deliberately excluded. */
data class UsbHardwareIdentity(
    val vendorId: Int,
    val productId: Int,
    val descriptorVersion: String,
) {
    init {
        require(vendorId in 0..0xffff && productId in 0..0xffff) {
            "USB ids must be unsigned 16-bit values"
        }
        require(descriptorVersion.isNotBlank()) { "USB descriptor version cannot be blank" }
    }
}

/** Runtime support for Android's official API 34+ mixer path. */
data class OfficialMixerApiSupport(
    val androidRelease: String,
    val apiLevel: Int,
    val mixerApiAvailable: Boolean,
) {
    init {
        require(androidRelease.isNotBlank()) { "Android release cannot be blank" }
        require(apiLevel > 0) { "Android API level must be positive" }
    }
}

/** Diagnostic categories, never output declarations or proof of a service crash. */
enum class MixerCleanupExceptionReason {
    PERMISSION_DENIED,
    SERVICE_UNAVAILABLE,
    REMOTE_CALL_FAILED,
    INVALID_ARGUMENT,
    INVALID_STATE,
    UNSUPPORTED_OPERATION,
    OTHER_EXCEPTION;

    companion object {
        internal fun fromType(type: String): MixerCleanupExceptionReason = when (type) {
            "java.lang.SecurityException" -> PERMISSION_DENIED
            "android.os.DeadObjectException", "android.os.DeadSystemException",
            "android.os.DeadSystemRuntimeException" -> SERVICE_UNAVAILABLE
            "android.os.RemoteException" -> REMOTE_CALL_FAILED
            "java.lang.IllegalArgumentException" -> INVALID_ARGUMENT
            "java.lang.IllegalStateException" -> INVALID_STATE
            "java.lang.UnsupportedOperationException" -> UNSUPPORTED_OPERATION
            else -> OTHER_EXCEPTION
        }
    }
}

/**
 * 4d: what Vesqen's own USB output can say beyond its decision code, so a reason names the track and
 * the DAC: the source's codec and bit depth, the rates and depth the DAC's descriptors offer, and the
 * format on the wire once it plays. Shown on the device only; the device report keeps the decision code.
 */
data class DirectUsbDetails(
    val sourceCodec: String? = null,
    /** The item the reason is about, which during a gapless change is not yet the current item. */
    val sourceSampleRateHz: Int? = null,
    val sourceBitDepth: Int? = null,
    val sourceChannelCount: Int? = null,
    /** Each range is one discrete rate or one continuous span, as the descriptors list them. */
    val deviceSampleRatesHz: List<IntRange> = emptyList(),
    val deviceMaxBitsAtSourceRate: Int? = null,
    /** The channel count of every setting the own output can stream through, when they agree. */
    val deviceChannelCount: Int? = null,
    val wireSampleRateHz: Int? = null,
    val wireBitDepth: Int? = null,
) {
    init {
        require(sourceCodec == null || sourceCodec.isNotBlank()) { "Codec cannot be blank" }
        require(deviceSampleRatesHz.all { it.first in 1..it.last }) { "Rates must be positive ranges" }
    }
}

/**
 * What Vesqen's own USB output is doing while it holds the DAC, for Chain only (never exported): the
 * stream's format, the protocol and synchronisation the descriptors declare, the hardware volume read
 * back after takeover, and the engine's totals over the session.
 */
data class DirectUsbReadings(
    val sampleRateHz: Int,
    val bitDepth: Int,
    val subslotBytes: Int,
    val channelCount: Int,
    /** `uac1`, `uac2` or `other`. */
    val protocol: String,
    /** `adaptive`, `asynchronous`, `synchronous` or `none`. */
    val syncType: String,
    val hardwareVolumeDb: Double?,
    val deliveredFrames: Long,
    val underruns: Long,
    val lostFrames: Long,
    val failedPackets: Long,
)

/** Hands the playback service's route to telemetry, which lives as long as the process. */
class DirectUsbReadingsSource {
    @Volatile
    private var provider: (() -> DirectUsbReadings?)? = null

    fun attach(provider: () -> DirectUsbReadings?) {
        this.provider = provider
    }

    fun detach() {
        provider = null
    }

    fun read(): DirectUsbReadings? = provider?.invoke()
}

/** Cleanup evidence is independent of the failure that stopped strict playback. */
data class MixerCleanupStatus(
    val pendingCount: Int = 0,
    val exceptionTypes: Set<String> = emptySet(),
) {
    // Derived from the existing wire representation, so older session bundles remain readable.
    val exceptionReasons: Set<MixerCleanupExceptionReason>
        get() = exceptionTypes.mapTo(linkedSetOf(), MixerCleanupExceptionReason::fromType)

    init {
        require(pendingCount >= 0)
        require(exceptionTypes.all { it.matches(Regex("[A-Za-z_$][A-Za-z0-9_.$]*")) })
    }
}

enum class StrictUsbQuality(val pauseCode: String, val eventCode: String) {
    LOSSY_SOURCE("strict_usb.pause_lossy_source", "usb.lossy_source"),
    DSD_CONVERTED("strict_usb.pause_dsd_conversion", "usb.dsd_conversion"),
    TRIAL_SYSTEM("strict_usb.trial_ended", "usb.trial_system_output"),
}

data class UsbOutputStatus(
    val mode: UsbOutputMode = UsbOutputMode.SYSTEM,
    val phase: UsbOutputPhase = UsbOutputPhase.SYSTEM,
    val failure: UsbOutputFailure? = null,
    val deviceName: String? = null,
    val hardwareIdentity: UsbHardwareIdentity? = null,
    val sourceFormat: AudioFormatSummary? = null,
    val sinkFormat: AudioFormatSummary? = null,
    val decisionCode: String = SYSTEM_AUDIO_ROUTE,
    val observedAtEpochMs: Long = 0,
    val observedAtElapsedRealtimeMs: Long = 0,
    val generation: Long = 0,
    val officialMixerApiSupport: OfficialMixerApiSupport? = null,
    val mixerCleanup: MixerCleanupStatus = MixerCleanupStatus(),
    val failureOrigin: UsbOutputFailureOrigin? = null,
    val directDetails: DirectUsbDetails? = null,
    /** This build plays strict mode through Vesqen's own USB output where Android offers no official path. */
    val directUsbAvailable: Boolean = false,
    val playbackQuality: StrictUsbQuality? = null,
) {
    init {
        require(observedAtEpochMs >= 0) { "Output state timestamp cannot be negative" }
        require(observedAtElapsedRealtimeMs >= 0) { "Output state monotonic timestamp cannot be negative" }
        require(generation >= 0) { "Output state generation cannot be negative" }
        require(deviceName == null || deviceName.isNotBlank()) { "Device name cannot be blank" }
        require(decisionCode.matches(DECISION_CODE_PATTERN)) { "Output decision code must be stable" }
        require((phase == UsbOutputPhase.FAILED) == (failure != null)) {
            "Only failed output states may retain a failure reason"
        }
        require(mode != UsbOutputMode.SYSTEM || phase == UsbOutputPhase.SYSTEM || systemOutputBlocked) {
            "System mode cannot claim an available or active strict output"
        }
    }

    /** Strict output cannot start on this phone: no official API, and no own output in this build. */
    val strictUnavailablePlatform: OfficialMixerApiSupport?
        get() = officialMixerApiSupport?.takeUnless { it.mixerApiAvailable || directUsbAvailable }

    internal val isOfficialMixerActive: Boolean
        get() = playbackQuality == null && phase == UsbOutputPhase.ACTIVE && decisionCode == OFFICIAL_USB_ACTIVE

    /** The selected system route must wait for an earlier output to be returned safely. */
    val systemOutputBlocked: Boolean
        get() = mode == UsbOutputMode.SYSTEM && (phase == UsbOutputPhase.APPLYING || phase == UsbOutputPhase.FAILED)

    val declaration: OutputDeclaration?
        get() = if (systemOutputBlocked) null else if (playbackQuality != null) OutputDeclaration.TRACK_NOT_STRICT else when (phase) {
            UsbOutputPhase.SYSTEM -> OutputDeclaration.SYSTEM_MIXED
            UsbOutputPhase.AVAILABLE -> OutputDeclaration.BIT_PERFECT_AVAILABLE
            UsbOutputPhase.APPLYING -> OutputDeclaration.BIT_PERFECT_REQUESTED
            UsbOutputPhase.ACTIVE -> OutputDeclaration.BIT_PERFECT_ACTIVE
            UsbOutputPhase.FAILED -> OutputDeclaration.BIT_PERFECT_FAILED
        }

    companion object {
        private val DECISION_CODE_PATTERN = Regex("[a-z][a-z0-9_]*(\\.[a-z0-9_]+)*")
    }
}

/** Process-wide read model. PlaybackService is the only writer. */
class UsbOutputStateRepository {
    private val listeners = CopyOnWriteArraySet<(UsbOutputStatus) -> Unit>()
    @Volatile private var current = UsbOutputStatus()

    fun snapshot(): UsbOutputStatus = current

    fun publish(status: UsbOutputStatus) {
        synchronized(this) {
            if (status.generation <= current.generation) return
            current = status
            listeners.forEach { listener -> listener(status) }
        }
    }

    fun addListener(listener: (UsbOutputStatus) -> Unit) {
        synchronized(this) {
            listeners += listener
            listener(current)
        }
    }

    fun removeListener(listener: (UsbOutputStatus) -> Unit) {
        synchronized(this) { listeners -= listener }
    }
}

internal const val DIRECT_USB_INTRODUCTION = "direct_usb.introduction_required"
internal const val FIXED_VOLUME_CONFIRMATION = "direct_usb.fixed_volume_confirmation_required"
internal const val USB_OUTPUT_PREFERENCES_NAME = "usb_output_preferences"
internal const val PAUSE_WHEN_NOT_STRICT = "pause_when_not_strict"
internal const val TRIAL_SYSTEM_OUTPUT = "strict_usb.trial_system_output"
internal const val SYSTEM_AUDIO_ROUTE = "system_audio_route"
internal const val SYSTEM_USB_VOLUME_NOT_RESTORED = "direct_usb.system_volume_not_restored"

internal object UsbOutputSessionContract {
    const val OUTPUT_CONSENT_ACTION = "io.github.sumirenokai.vesqen.playback.USB_OUTPUT_CONSENT_DECISION"
    const val ACCEPT_OUTPUT_CONSENT = "accept_output_consent"
    const val SET_MODE_ACTION = "io.github.sumirenokai.vesqen.playback.SET_USB_OUTPUT_MODE"
    const val MODE_ARGUMENT = "usb_output_mode"

    private const val FAILURE_ORIGIN = "usb_output_failure_origin"
    private const val CLEANUP_PENDING = "usb_output_cleanup_pending"
    private const val CLEANUP_EXCEPTION_TYPES = "usb_output_cleanup_exception_types"
    private const val PHASE = "usb_output_phase"
    private const val FAILURE = "usb_output_failure"
    private const val DEVICE_NAME = "usb_output_device_name"
    private const val DEVICE_VENDOR_ID = "usb_output_device_vendor_id"
    private const val DEVICE_PRODUCT_ID = "usb_output_device_product_id"
    private const val DEVICE_DESCRIPTOR_VERSION = "usb_output_device_descriptor_version"
    private const val DECISION_CODE = "usb_output_decision_code"
    private const val OBSERVED_AT = "usb_output_observed_at"
    const val OBSERVED_AT_ELAPSED = "usb_output_observed_at_elapsed"
    const val GENERATION = "usb_output_generation"
    private const val SOURCE_RATE = "usb_output_source_rate"
    private const val SOURCE_CHANNELS = "usb_output_source_channels"
    private const val SOURCE_ENCODING = "usb_output_source_encoding"
    private const val SINK_RATE = "usb_output_sink_rate"
    private const val SINK_CHANNELS = "usb_output_sink_channels"
    private const val SINK_ENCODING = "usb_output_sink_encoding"
    private const val ANDROID_RELEASE = "usb_output_android_release"
    private const val ANDROID_API_LEVEL = "usb_output_android_api_level"
    private const val OFFICIAL_MIXER_API_AVAILABLE = "usb_output_official_mixer_api_available"
    private const val DIRECT_DETAILS = "usb_output_direct_details"
    private const val PLAYBACK_QUALITY = "usb_output_playback_quality"
    private const val DIRECT_AVAILABLE = "usb_output_direct_available"
    private const val DIRECT_SOURCE_CODEC = "codec"
    private const val DIRECT_SOURCE_RATE = "source_rate"
    private const val DIRECT_SOURCE_BITS = "source_bits"
    private const val DIRECT_SOURCE_CHANNELS = "source_channels"
    private const val DIRECT_DEVICE_CHANNELS = "device_channels"
    private const val DIRECT_DEVICE_RATES = "device_rates"
    private const val DIRECT_DEVICE_MAX_BITS = "device_max_bits"
    private const val DIRECT_WIRE_RATE = "wire_rate"
    private const val DIRECT_WIRE_BITS = "wire_bits"

    fun modeArguments(mode: UsbOutputMode): Bundle = Bundle().apply {
        putString(MODE_ARGUMENT, mode.name)
    }

    fun readMode(arguments: Bundle): UsbOutputMode? = arguments.getString(MODE_ARGUMENT)
        ?.let { stored -> UsbOutputMode.entries.firstOrNull { it.name == stored } }

    /** Replaces optional USB fields too, while preserving other session contracts' namespaces. */
    fun withStatus(extras: Bundle, status: UsbOutputStatus): Bundle = Bundle(extras).apply {
        keySet().filter { it.startsWith("usb_output_") }.forEach(::remove)
        putAll(toBundle(status))
    }

    fun toBundle(status: UsbOutputStatus): Bundle = Bundle().apply {
        putString(MODE_ARGUMENT, status.mode.name)
        putString(PHASE, status.phase.name)
        putInt(CLEANUP_PENDING, status.mixerCleanup.pendingCount)
        putStringArrayList(CLEANUP_EXCEPTION_TYPES, ArrayList(status.mixerCleanup.exceptionTypes.sorted()))
        status.failure?.let { putString(FAILURE, it.name) }
        status.failureOrigin?.let { putString(FAILURE_ORIGIN, it.name) }
        status.deviceName?.let { putString(DEVICE_NAME, it) }
        status.hardwareIdentity?.let { identity ->
            putInt(DEVICE_VENDOR_ID, identity.vendorId)
            putInt(DEVICE_PRODUCT_ID, identity.productId)
            putString(DEVICE_DESCRIPTOR_VERSION, identity.descriptorVersion)
        }
        putString(DECISION_CODE, status.decisionCode)
        putLong(OBSERVED_AT, status.observedAtEpochMs)
        putLong(OBSERVED_AT_ELAPSED, status.observedAtElapsedRealtimeMs)
        putLong(GENERATION, status.generation)
        status.officialMixerApiSupport?.let { support ->
            putString(ANDROID_RELEASE, support.androidRelease)
            putInt(ANDROID_API_LEVEL, support.apiLevel)
            putBoolean(OFFICIAL_MIXER_API_AVAILABLE, support.mixerApiAvailable)
        }
        status.sourceFormat?.writeTo(this, SOURCE_RATE, SOURCE_CHANNELS, SOURCE_ENCODING)
        status.sinkFormat?.writeTo(this, SINK_RATE, SINK_CHANNELS, SINK_ENCODING)
        status.directDetails?.let { putBundle(DIRECT_DETAILS, it.toBundle()) }
        putBoolean(DIRECT_AVAILABLE, status.directUsbAvailable)
        status.playbackQuality?.let { putString(PLAYBACK_QUALITY, it.name) }
    }

    private fun DirectUsbDetails.toBundle() = Bundle().apply {
        sourceCodec?.let { putString(DIRECT_SOURCE_CODEC, it) }
        sourceSampleRateHz?.let { putInt(DIRECT_SOURCE_RATE, it) }
        sourceBitDepth?.let { putInt(DIRECT_SOURCE_BITS, it) }
        sourceChannelCount?.let { putInt(DIRECT_SOURCE_CHANNELS, it) }
        deviceChannelCount?.let { putInt(DIRECT_DEVICE_CHANNELS, it) }
        // Flattened as first, last pairs.
        putIntArray(DIRECT_DEVICE_RATES, deviceSampleRatesHz.flatMap { listOf(it.first, it.last) }.toIntArray())
        deviceMaxBitsAtSourceRate?.let { putInt(DIRECT_DEVICE_MAX_BITS, it) }
        wireSampleRateHz?.let { putInt(DIRECT_WIRE_RATE, it) }
        wireBitDepth?.let { putInt(DIRECT_WIRE_BITS, it) }
    }

    private fun Bundle.readDirectDetails(): DirectUsbDetails? {
        val details = getBundle(DIRECT_DETAILS) ?: return null
        fun Bundle.positive(key: String) = getInt(key).takeIf { containsKey(key) && it > 0 }
        val rates = details.getIntArray(DIRECT_DEVICE_RATES)?.toList().orEmpty().chunked(2)
            .filter { it.size == 2 }
            .map { (first, last) -> first..last }
            .filter { it.first in 1..it.last }
        return DirectUsbDetails(
            sourceCodec = details.getString(DIRECT_SOURCE_CODEC)?.takeIf(String::isNotBlank),
            sourceSampleRateHz = details.positive(DIRECT_SOURCE_RATE),
            sourceBitDepth = details.positive(DIRECT_SOURCE_BITS),
            sourceChannelCount = details.positive(DIRECT_SOURCE_CHANNELS),
            deviceChannelCount = details.positive(DIRECT_DEVICE_CHANNELS),
            deviceSampleRatesHz = rates,
            deviceMaxBitsAtSourceRate = details.positive(DIRECT_DEVICE_MAX_BITS),
            wireSampleRateHz = details.positive(DIRECT_WIRE_RATE),
            wireBitDepth = details.positive(DIRECT_WIRE_BITS),
        )
    }

    fun fromBundle(bundle: Bundle?): UsbOutputStatus? {
        bundle ?: return null
        val mode = bundle.getString(MODE_ARGUMENT)?.let { stored ->
            UsbOutputMode.entries.firstOrNull { it.name == stored }
        } ?: return null
        val phase = bundle.getString(PHASE)?.let { stored ->
            UsbOutputPhase.entries.firstOrNull { it.name == stored }
        } ?: return null
        val failure = bundle.getString(FAILURE)?.let { stored ->
            UsbOutputFailure.entries.firstOrNull { it.name == stored }
        }
        return runCatching {
            UsbOutputStatus(
                mode = mode,
                phase = phase,
                failure = failure,
                failureOrigin = bundle.getString(FAILURE_ORIGIN)?.let { stored ->
                    UsbOutputFailureOrigin.entries.firstOrNull { it.name == stored }
                },
                deviceName = bundle.getString(DEVICE_NAME),
                hardwareIdentity = bundle.readHardwareIdentity(),
                sourceFormat = bundle.readFormat(SOURCE_RATE, SOURCE_CHANNELS, SOURCE_ENCODING),
                sinkFormat = bundle.readFormat(SINK_RATE, SINK_CHANNELS, SINK_ENCODING),
                decisionCode = bundle.getString(DECISION_CODE) ?: "session_state_missing_decision",
                observedAtEpochMs = bundle.getLong(OBSERVED_AT).coerceAtLeast(0),
                observedAtElapsedRealtimeMs = bundle.getLong(OBSERVED_AT_ELAPSED).coerceAtLeast(0),
                generation = bundle.getLong(GENERATION).coerceAtLeast(0),
                officialMixerApiSupport = bundle.readOfficialMixerApiSupport(),
                mixerCleanup = MixerCleanupStatus(
                    pendingCount = bundle.getInt(CLEANUP_PENDING).coerceAtLeast(0),
                    exceptionTypes = bundle.getStringArrayList(CLEANUP_EXCEPTION_TYPES)?.toSet().orEmpty(),
                ),
                directDetails = bundle.readDirectDetails(),
                directUsbAvailable = bundle.getBoolean(DIRECT_AVAILABLE),
                playbackQuality = StrictUsbQuality.entries.firstOrNull { it.name == bundle.getString(PLAYBACK_QUALITY) },
            )
        }.getOrNull()
    }

    private fun AudioFormatSummary.writeTo(
        bundle: Bundle,
        rateKey: String,
        channelKey: String,
        encodingKey: String,
    ) {
        bundle.putInt(rateKey, sampleRateHz)
        bundle.putInt(channelKey, channelCount)
        bundle.putString(encodingKey, encoding)
    }

    private fun Bundle.readFormat(rateKey: String, channelKey: String, encodingKey: String): AudioFormatSummary? {
        val rate = getInt(rateKey).takeIf { it > 0 } ?: return null
        val channels = getInt(channelKey).takeIf { it > 0 } ?: return null
        val encoding = getString(encodingKey)?.takeIf(String::isNotBlank) ?: return null
        return AudioFormatSummary(rate, channels, encoding)
    }

    private fun Bundle.readHardwareIdentity(): UsbHardwareIdentity? {
        val version = getString(DEVICE_DESCRIPTOR_VERSION)?.takeIf(String::isNotBlank) ?: return null
        if (!containsKey(DEVICE_VENDOR_ID) || !containsKey(DEVICE_PRODUCT_ID)) return null
        return UsbHardwareIdentity(
            vendorId = getInt(DEVICE_VENDOR_ID),
            productId = getInt(DEVICE_PRODUCT_ID),
            descriptorVersion = version,
        )
    }

    private fun Bundle.readOfficialMixerApiSupport(): OfficialMixerApiSupport? {
        val release = getString(ANDROID_RELEASE)?.takeIf(String::isNotBlank) ?: return null
        val apiLevel = getInt(ANDROID_API_LEVEL).takeIf { it > 0 } ?: return null
        if (!containsKey(OFFICIAL_MIXER_API_AVAILABLE)) return null
        return OfficialMixerApiSupport(
            androidRelease = release,
            apiLevel = apiLevel,
            mixerApiAvailable = getBoolean(OFFICIAL_MIXER_API_AVAILABLE),
        )
    }
}
