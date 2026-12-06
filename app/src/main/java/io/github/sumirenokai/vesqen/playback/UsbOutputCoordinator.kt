package io.github.sumirenokai.vesqen.playback

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutput
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutput
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import io.github.sumirenokai.vesqen.library.DSD_CODEC_LABEL
import io.github.sumirenokai.vesqen.library.codecIsLossless
import io.github.sumirenokai.vesqen.telemetry.TelemetryMediaItemExtras
import io.github.sumirenokai.vesqen.telemetry.TelemetrySourceFacts
import io.github.sumirenokai.vesqen.usb.plan.StreamingPlan
import io.github.sumirenokai.vesqen.usb.session.DirectUsbFailure
import io.github.sumirenokai.vesqen.usb.session.UsbDeviceIdentity
import java.nio.ByteBuffer

/**
 * Service-owned strict USB state machine and AudioTrack creation seam.
 *
 * A mixer request is only ACTIVE after the exact AudioTrack format, mixer readback, processing
 * settings, and routed USB device all agree. Every failure path pauses and tears down the current
 * output so strict mode never continues through Android's normal mixed path.
 */
@UnstableApi
internal class UsbOutputCoordinator(
    context: Context,
    private val stateRepository: UsbOutputStateRepository,
    private val resolver: UsbOutputStrategyResolver = UsbOutputStrategyResolver(),
    private val mixerAdapter: MixerBitPerfectAdapter = MixerBitPerfectAdapterFactory.create(context),
    /** #119: false once the strict output trial ended without a purchase. */
    private val strictOutputAllowed: () -> Boolean = { true },
    /**
     * M7-4: Vesqen's own USB output, for phones whose Android offers no bit-perfect mixer for the
     * device. Null when the build leaves it off (`vesqen.directUsb`).
     */
    private val directRoute: DirectUsbRoute? = null,
    private val dsdConversion: () -> DsdConversion = { DsdConversion() },
    private val rendererChecksDirectBoundaries: Boolean = false,
    private val onNonStrictPlayback: (StrictUsbQuality) -> Unit = {},
    private val onDuckIgnored: () -> Unit = {},
    private val onPlayerStopping: (forOutputReturn: Boolean) -> Unit = {},
) : ForwardingAudioOutputProvider(
    AudioTrackAudioOutputProvider.Builder(context.applicationContext).build(),
), Player.Listener {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val usbManager = appContext.getSystemService(UsbManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val mixerMutationLock = Any()
    private val mixerPreferences = MixerPreferenceCleanupTracker<MixerPreference> { preference ->
        mixerAdapter.clearPreferred(preference.device, preference.audioAttributes)
    }
    private val officialMixerApiSupport = OfficialMixerApiSupport(
        androidRelease = Build.VERSION.RELEASE.orEmpty().ifBlank { Build.VERSION.SDK_INT.toString() },
        apiLevel = Build.VERSION.SDK_INT,
        mixerApiAvailable = MixerBitPerfectAdapterFactory.isPlatformApiAvailable(),
    )

    @Volatile private var playerVolume = 1f
    private var rebuildingDirectPlayer = false
    private var player: ExoPlayer? = null
    private var trialUsingSystemOutput = false
    private var reportedQuality: StrictUsbQuality? = null
    private var mode = preferences.getString(MODE_KEY, null)?.let { stored ->
        UsbOutputMode.entries.firstOrNull { it.name == stored }
    } ?: UsbOutputMode.SYSTEM
    @Volatile private var sourceFormat: SourcePcmFormat? = null
    @Volatile private var sourceFacts: TelemetrySourceFacts? = null
    private var selectedDevice: AudioDeviceInfo? = null
    private var selectedProfiles: List<MixerProfile>? = null
    private var selectedMixerFormat: PlatformPcmFormat? = null
    private var selectedAudioAttributes: AudioAttributes? = null
    private var configurationGeneration = 0L
    /** Main looper writes under [lock]. The renderer snapshots this origin under the same lock on failure. */
    private var configurationOrigin = UsbOutputFailureOrigin.SERVICE_START
    private var internalResumeInProgress = false
    private var selectedPlanGeneration = NO_GENERATION
    private var selectedOfficialPeriodUid: Any? = null
    private var selectedOfficialPeriod: MediaPeriodId? = null
    // Only the playback thread reads and writes the period being configured by the platform sink.
    private var platformSinkPeriod: MediaPeriodId? = null
    private var currentAudioTrack: AudioTrack? = null
    private var currentAudioTrackGeneration = NO_GENERATION
    private var currentAudioOutput: StrictGatedAudioOutput? = null
    private var currentRoutingListener: AudioRouting.OnRoutingChangedListener? = null
    /** Main looper, including the resumption posted by the renderer after creating an output. */
    private var resumeAfterConfiguration = false
    /** #344: the official path rebuilt the AudioTrack for a Play that only [getAudioOutput] resumes. */
    private var playAwaitsAudioOutput = false
    private var internalPauseInProgress = false
    // Identifies the queued callback. Coalesced requests advance configurationGeneration without replacing it.
    private var queuedReconfigureGeneration: Long? = null
    private var closed = false
    // Main-thread only. A controller answers the displayed attempt, never supplies a USB identity.
    private data class OutputConsent(val device: UsbDeviceIdentity, val period: Any, val generation: Long, val introduction: Boolean = false)
    private var pendingOutputConsent: OutputConsent? = null
    private var statusGeneration = stateRepository.snapshot().generation

    private val directSelected: Boolean get() = directRoute?.hasSelectedDevice == true
    private var directDeviceName: String? = null

    /** Main looper. The route posts opened/delivery callbacks here; opening a session alone is not ACTIVE. */
    private var directOutputOpened = false
    @Volatile private var directSourceGeneration = 0L

    /** Main thread: the sources the route reported since the current output instance opened. */
    private val directSources = mutableListOf<DirectSource>()
    private var inspectingGeneration = NO_GENERATION
    private var directAttemptGeneration = NO_GENERATION
    /** Main decides when Android may play; the renderer reads this together with the selected mode under lock. */
    private enum class Handoff { NONE, RETURNING, RECOVERING, BLOCKED }
    private var handoff = Handoff.NONE
    private val returning: Boolean get() = handoff == Handoff.RETURNING
    private val recovering: Boolean get() = handoff == Handoff.RECOVERING
    private var focusSuppressed = false
    private var communicationActive = false
    private var interrupted = false
    private var resumeAfterInterruption = false
    private val communicationMonitor = directRoute?.let {
        UsbCommunicationMonitor(audioManager, mainHandler, ::onCommunicationChanged)
    }
    private var resumeAfterRecovery = false
    private var returnedAfterPause = false
    private val pauseReleaseMonitor = directRoute?.let {
        UsbPauseReleaseMonitor(appContext, mainHandler) {
            if (!closed && directSelected && !interrupted && !returning) {
                returnDirect(it, resume = false, UsbOutputFailureOrigin.USER_PLAYBACK, pausedReturn = true)
            }
        }
    }

    /**
     * Set when the own path gave the device back after a failure. Android then shows the USB route
     * again, which must not start another takeover; a real plug-in (a USB attach) clears it.
     */
    private var awaitingReattach = false

    private val usbAttachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!acceptsAttach()) return
            if (intent.action == UsbAttachActivity.ACTION_RECHECK) {
                val generation = synchronized(lock) { configurationGeneration }
                directRoute?.hasUsbAudioDevice { result ->
                    if (isGenerationCurrent(generation) && acceptsAttach() && probeUsb(generation) { result.getOrThrow() } == true) {
                        onAudioDeviceAttached()
                    }
                }
            } else {
                val attached = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                if (attached?.isUsbAudioDevice() == true) onAudioDeviceAttached()
            }
        }

        private fun acceptsAttach() = currentMode() == UsbOutputMode.STRICT_BIT_PERFECT && !closed && !recovering &&
            !returning && directRoute?.streaming != true && !isGenerationCurrent(directAttemptGeneration)

        private fun onAudioDeviceAttached() {
            synchronized(lock) { awaitingReattach = false }
            if (queuedReconfigureGeneration == null) {
                scheduleReconfigure(resume = player?.playWhenReady == true, origin = UsbOutputFailureOrigin.ROUTE_CHANGE)
            }
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            if (currentMode() != UsbOutputMode.STRICT_BIT_PERFECT) return
            val usbDevices = addedDevices.filter(AudioDeviceInfo::isUsbAudioOutput)
            if (usbDevices.isEmpty() || synchronized(lock) { awaitingReattach } || returning || returnedAfterPause) return
            if (directSelected) {
                // Once playback owns the DAC, later route events do not interrupt it. Before
                // that point a newly visible official mixer still has priority (#298).
                val route = directRoute ?: return
                if (!route.streaming && officialMixerOffered(usbDevices)) {
                    returnDirectForOfficial(route)
                }
            } else {
                if (queuedReconfigureGeneration != null || (isGenerationCurrent(directAttemptGeneration) && !officialMixerOffered(usbDevices))) return
                scheduleReconfigure(resume = player?.playWhenReady == true, origin = UsbOutputFailureOrigin.ROUTE_CHANGE)
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val removedIds = removedDevices.mapTo(mutableSetOf(), AudioDeviceInfo::getId)
            val targetRemoved = synchronized(lock) { selectedDevice?.id in removedIds }
            if (targetRemoved) {
                failClosed(
                    failure = UsbOutputFailure.DEVICE_DISCONNECTED,
                    code = "strict_usb.device_disconnected",
                )
            }
        }
    }

    /**
     * #344: the official path paused a Play and rebuilt the AudioTrack, and resumes only when Media3
     * asks for the output. An item that no renderer can play never asks, so that Play waits for good.
     * Main thread.
     */
    internal fun holdsPlaybackForOutput(): Boolean =
        !closed && !interrupted && !recovering && !returning &&
            synchronized(lock) { playAwaitsAudioOutput && resumeAfterConfiguration && !directSelected }

    /** Drops that held Play: re-inspects the mixer as for a restored queue, which ends AVAILABLE. Main thread. */
    internal fun dropHeldPlayback() {
        if (!holdsPlaybackForOutput()) return
        synchronized(lock) {
            playAwaitsAudioOutput = false
            resumeAfterConfiguration = false
        }
        scheduleReconfigure(resume = false, origin = UsbOutputFailureOrigin.QUEUE_RESTORE)
    }

    fun attachPlayer(player: ExoPlayer) {
        check(this.player == null) { "USB output coordinator already has a player" }
        this.player = player
        playerVolume = player.volume
        UsbAttachActivity.syncEnabled(appContext)
        player.addListener(this)
        audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
        directRoute?.let { route ->
            route.listener = object : DirectUsbRoute.Listener {
                override fun onWirePlanChanged() {
                    if (!closed) publishDirectActiveIfPlaying()
                }

                override fun onReleased(cleanup: io.github.sumirenokai.vesqen.usb.session.CleanupRecord) {
                    if (!closed && !directSelected) player.setHandleAudioBecomingNoisy(true)
                }

                override fun onOutputVolumeIgnored() {
                    val generation = synchronized(lock) { configurationGeneration }
                    mainHandler.post {
                        if (isGenerationCurrent(generation) && directSelected && player.volume == 1f) onDuckIgnored()
                    }
                }

                override fun onOutputOpened(periodUid: Any, output: Any, follows: Any?) {
                    if (closed || !directSelected || player.currentTimeline.getIndexOfPeriod(periodUid) == C.INDEX_UNSET) return
                    val predecessor = directSources.lastOrNull { it.token === follows }.takeIf { directOutputOpened }
                    // A new output comes only after Media3 released the previous one. A reused output
                    // keeps every source it has not retired: with short items the ring can hold several.
                    if (predecessor == null) directSources.clear()
                    directSources += DirectSource(output, periodUid, predecessor?.token, predecessor?.period)
                    directOutputOpened = true
                    publishDirectActiveIfPlaying()
                }

                override fun onOutputActive(periodUid: Any, output: Any, active: Boolean) {
                    val source = directSources.lastOrNull { it.token === output }
                    if (closed || source == null || source.period != periodUid) return
                    // One source plays at a time. Delivery retires the sources before it, as in the output,
                    // which reports the successor first; the predecessor's own retirement then finds nothing.
                    if (active) {
                        directSources.subList(0, directSources.indexOf(source)).clear()
                        source.delivered = true
                    }
                    source.delivering = active
                    publishDirectActiveIfPlaying()
                }

                override fun onFailed(failure: DirectUsbFailure, details: DirectUsbDetails?, periodUid: Any?, output: Any?) {
                    val generation = synchronized(lock) { configurationGeneration }
                    val sourceGeneration = directSourceGeneration
                    mainHandler.post {
                        if (!isGenerationCurrent(generation)) return@post
                        if (periodUid != null && sourceGeneration != directSourceGeneration &&
                            player.currentTimeline.getIndexOfPeriod(periodUid) != player.currentPeriodIndex) return@post
                        if (periodUid != null && player.currentTimeline.getIndexOfPeriod(periodUid) == C.INDEX_UNSET) return@post
                        if (output != null && directSources.none { it.token === output }) return@post
                        val (reason, code) = failure.toStrictFailure()
                        val configuredOrigin = synchronized(lock) { configurationOrigin }
                        val isRuntimeFailure = output != null || (directOutputOpened && player.playWhenReady)
                        val refusedPeriod = periodUid?.takeIf { output == null && reason == UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED }
                        val origin = when {
                            refusedPeriod != null -> UsbOutputFailureOrigin.TRACK_TRANSITION
                            reason == UsbOutputFailure.DEVICE_DISCONNECTED || (isRuntimeFailure && configuredOrigin.isColdConfiguration()) ->
                                UsbOutputFailureOrigin.ROUTE_CHANGE
                            else -> configuredOrigin
                        }
                        if (refusedPeriod != null) selectDirectBoundaryItem(player, refusedPeriod)
                        failClosed(reason, code, expectedGeneration = generation, origin = origin,
                            directDetails = details, selectedDirectFailure = true)
                    }
                }
            }
            ContextCompat.registerReceiver(
                appContext,
                usbAttachReceiver,
                IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply { addAction(UsbAttachActivity.ACTION_RECHECK) },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        updateSource(player.currentMediaItem)
        if (recoverBeforePlayback(UsbOutputFailureOrigin.SERVICE_START)) return
        if (mode == UsbOutputMode.SYSTEM) {
            publishSystem()
        } else {
            scheduleReconfigure(resume = false, origin = UsbOutputFailureOrigin.SERVICE_START)
        }
    }

    private fun saveMode(selected: UsbOutputMode) {
        preferences.edit { putString(MODE_KEY, selected.name) }
        UsbAttachActivity.syncEnabled(appContext)
    }

    fun requestMode(requestedMode: UsbOutputMode) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { requestMode(requestedMode) }
            return
        }
        if (closed) return
        val previous = synchronized(lock) {
            val previous = effectiveModeLocked()
            trialUsingSystemOutput = false
            // Close the renderer gate before publishing SYSTEM, even for a synchronous mixer return.
            if (requestedMode == UsbOutputMode.SYSTEM && previous != requestedMode && handoff == Handoff.NONE) {
                handoff = Handoff.BLOCKED
            }
            mode = requestedMode
            configurationOrigin = UsbOutputFailureOrigin.USER_MODE_CHANGE
            previous
        }
        saveMode(requestedMode)
        if (requestedMode == UsbOutputMode.SYSTEM) {
            if (interrupted) cancelInterruptedPlayback()
            interrupted = false
            resumeAfterInterruption = false
            communicationMonitor?.setEnabled(false)
        }
        if (recovering) {
            if (previous != requestedMode) publish(phase = UsbOutputPhase.APPLYING, decisionCode = "direct_usb.recovering")
            return
        }
        if (returning) {
            if (previous != requestedMode) publishReturning()
            return
        }
        val retry = handoff == Handoff.BLOCKED
        if ((previous != UsbOutputMode.SYSTEM || requestedMode != UsbOutputMode.SYSTEM || retry) &&
            recoverBeforePlayback(UsbOutputFailureOrigin.USER_MODE_CHANGE)) return
        synchronized(lock) {
            configurationGeneration++
            queuedReconfigureGeneration = null
            if (requestedMode == UsbOutputMode.STRICT_BIT_PERFECT) handoff = Handoff.NONE
        }
        if (requestedMode == UsbOutputMode.SYSTEM) {
            restoreSystemOutput(rebuild = previous != UsbOutputMode.SYSTEM || retry)
        } else {
            scheduleReconfigure(resume = player?.playWhenReady == true, origin = UsbOutputFailureOrigin.USER_MODE_CHANGE)
        }
    }

    fun answerUsbOutputConsent(generation: Long, observedAt: Long, accept: Boolean): Boolean {
        val request = pendingOutputConsent ?: return false
        val status = currentStatus()
        val expectedCode = if (request.introduction) DIRECT_USB_INTRODUCTION else FIXED_VOLUME_CONFIRMATION
        if (request.generation != generation || status.generation != generation ||
            status.observedAtElapsedRealtimeMs != observedAt || status.decisionCode != expectedCode) return false
        pendingOutputConsent = null
        if (!accept) {
            publish(phase = if (request.introduction) UsbOutputPhase.SYSTEM else UsbOutputPhase.AVAILABLE,
                decisionCode = if (request.introduction) "direct_usb.introduction_pending_play" else "direct_usb.available",
                source = sourceFormat, deviceName = status.deviceName)
            return true
        }
        val active = player ?: return false
        val timeline = active.currentTimeline
        if (closed || queuedReconfigureGeneration != null || currentMode() != UsbOutputMode.STRICT_BIT_PERFECT ||
            interrupted || focusSuppressed || communicationActive || timeline.isEmpty ||
            timeline.getUidOfPeriod(active.currentPeriodIndex) != request.period) return false
        val confirmed = try {
            if (request.introduction) directRoute?.confirmIntroduction(request.device) == true
            else directRoute?.confirmFixedVolume(request.device) == true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        if (!confirmed) {
            failClosed(UsbOutputFailure.PLATFORM_ERROR, if (request.introduction) "direct_usb.introduction_confirmation_failed" else "direct_usb.fixed_volume_confirmation_failed",
                origin = UsbOutputFailureOrigin.USER_PLAYBACK, directDevice = status.deviceName)
            return false
        }
        synchronized(lock) { awaitingReattach = false }
        scheduleReconfigure(resume = true, origin = UsbOutputFailureOrigin.USER_PLAYBACK)
        return true
    }

    fun currentStatus(): UsbOutputStatus = stateRepository.snapshot()

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        directSourceGeneration++
        reportedQuality = null
        val timeline = player?.currentTimeline
        val currentPeriod = if (timeline == null || timeline.isEmpty) null else timeline.getUidOfPeriod(checkNotNull(player).currentPeriodIndex)
        val natural = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        // A natural change keeps the previous item's source while its tail still plays, and the next
        // ones whose frames have not arrived yet. Other changes keep only the current item's sources.
        directSources.removeAll { it.period != currentPeriod && (!natural || it.delivered && !it.delivering) }
        updateSource(mediaItem)
        if (mediaItem == null) {
            if (interrupted) cancelInterruptedPlayback()
            resumeAfterInterruption = false
            resumeAfterConfiguration = false
            resumeAfterRecovery = false
        }
        if (recovering || returning) return
        if (returnedAfterPause && player?.playWhenReady != true) {
            publishDirect(UsbOutputPhase.AVAILABLE, "direct_usb.available")
            return
        }
        // The own output checks every item where its PCM begins (#282) and keeps the DAC between
        // items, so a transition rebuilds nothing; the status only takes the new item's source.
        if (directRoute?.streaming == true) {
            val playbackRequested = player?.playWhenReady == true || synchronized(lock) { resumeAfterConfiguration }
            if (mediaItem == null) {
                // #292: an empty queue plays nothing, whatever the device is still held for. The next
                // queue is ACTIVE again only once its own output opens and plays.
                synchronized(lock) {
                    directOutputOpened = false
                    if (isGenerationCurrentLocked(inspectingGeneration)) configurationGeneration++
                }
                publishDirect(UsbOutputPhase.APPLYING, "direct_usb.configured_not_playing")
                return
            }
            if (isGenerationCurrent(inspectingGeneration)) {
                scheduleReconfigure(resume = playbackRequested, origin = if (playbackRequested) UsbOutputFailureOrigin.TRACK_TRANSITION
                    else UsbOutputFailureOrigin.QUEUE_RESTORE)
                return
            }
            // A paused selection is checked on Play. Natural transitions are checked by the sink.
            if (!playbackRequested || (rendererChecksDirectBoundaries && natural)) {
                publishDirectActiveIfPlaying()
                return
            }
            val origin = UsbOutputFailureOrigin.TRACK_TRANSITION
            if (!strictOutputAllowed()) {
                handleExpiredTrial(origin)
                return
            }
            if (!requestPauseForSourceQuality(origin)) publishDirectActiveIfPlaying()
            return
        }
        if (currentMode() == UsbOutputMode.STRICT_BIT_PERFECT) {
            val playbackRequested = player?.playWhenReady == true || synchronized(lock) { resumeAfterConfiguration }
            scheduleReconfigure(
                resume = playbackRequested,
                origin = if (playbackRequested) UsbOutputFailureOrigin.TRACK_TRANSITION
                    else UsbOutputFailureOrigin.QUEUE_RESTORE,
            )
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (playWhenReady) {
            pauseReleaseMonitor?.setPaused(false)
        } else if ((reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST ||
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) && !internalPauseInProgress &&
            !returning && !interrupted && directRoute?.streaming == true) {
            pauseReleaseMonitor?.setPaused(true)
        }
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS &&
            currentMode() == UsbOutputMode.STRICT_BIT_PERFECT && (directSelected || interrupted)) {
            resumeAfterConfiguration = false
            resumeAfterInterruption = false
            interruptDirectOutput(resume = false)
            return
        }
        if (interrupted) {
            resumeAfterInterruption = playWhenReady
            resumeAfterConfiguration = playWhenReady
            return
        }
        if (recovering) {
            resumeAfterRecovery = playWhenReady
            if (playWhenReady) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    synchronized(lock) { configurationOrigin = UsbOutputFailureOrigin.USER_PLAYBACK }
                }
                player?.let(::stopForOutputChange)
            }
            return
        }
        if (playWhenReady && !returning && (currentMode() == UsbOutputMode.STRICT_BIT_PERFECT || currentStatus().phase == UsbOutputPhase.FAILED) &&
            recoverBeforePlayback(UsbOutputFailureOrigin.USER_PLAYBACK)) return
        if (playWhenReady && currentMode() == UsbOutputMode.SYSTEM && handoff == Handoff.BLOCKED) {
            restoreSystemOutput(rebuild = true)
            return
        }
        if (returning) {
            resumeAfterConfiguration = playWhenReady
            return
        }
        if (!playWhenReady) {
            synchronized(lock) {
                if (internalPauseInProgress) {
                    internalPauseInProgress = false
                } else {
                    resumeAfterConfiguration = false
                }
            }
            if (currentMode() != UsbOutputMode.STRICT_BIT_PERFECT) return
            val status = stateRepository.snapshot()
            if (status.phase == UsbOutputPhase.ACTIVE && directSelected) {
                // The output stops its stream on pause, so nothing needs gating here.
                publishDirect(UsbOutputPhase.APPLYING, "direct_usb.configured_not_playing")
                return
            }
            suspendActiveOfficialOutput()
            return
        }
        synchronized(lock) {
            internalPauseInProgress = false
            if (!internalResumeInProgress && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                configurationOrigin = UsbOutputFailureOrigin.USER_PLAYBACK
            }
            internalResumeInProgress = false
        }
        if (currentMode() != UsbOutputMode.STRICT_BIT_PERFECT) return
        if (!strictOutputAllowed()) {
            handleExpiredTrial(UsbOutputFailureOrigin.USER_PLAYBACK)
            return
        }
        if (requestPauseForSourceQuality(UsbOutputFailureOrigin.USER_PLAYBACK)) return
        if (directRoute?.streaming == true &&
            stateRepository.snapshot().phase == UsbOutputPhase.APPLYING
        ) {
            publishDirectActiveIfPlaying()
            return
        }
        when (stateRepository.snapshot().phase) {
            UsbOutputPhase.SYSTEM,
            UsbOutputPhase.AVAILABLE,
            UsbOutputPhase.FAILED -> scheduleReconfigure(resume = true, origin = synchronized(lock) { configurationOrigin })
            UsbOutputPhase.APPLYING -> synchronized(lock) { currentAudioTrack }?.let { track ->
                evaluateRoute(track)
                scheduleRouteVerificationTimeout(track)
            }
            UsbOutputPhase.ACTIVE -> Unit
        }
    }

    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
        val wasFocusSuppressed = focusSuppressed
        focusSuppressed = playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
        reconcileInterruption()
        if (focusSuppressed) {
            suspendActiveOfficialOutput(keepRouteProbe = true)
        } else if (wasFocusSuppressed && stateRepository.snapshot().phase == UsbOutputPhase.APPLYING) {
            // A renderer play request can precede either of the application focus callbacks.
            synchronized(lock) { currentAudioTrack }?.let { track ->
                evaluateRoute(track)
                scheduleRouteVerificationTimeout(track)
            }
        }
    }

    private fun suspendActiveOfficialOutput(keepRouteProbe: Boolean = false): Boolean {
        if (!stateRepository.snapshot().isOfficialMixerActive) return false
        // Application and renderer callbacks can race. Close the gate before revoking ACTIVE.
        val activeOutput = synchronized(lock) { currentAudioOutput }
        if (activeOutput == null || runCatching { activeOutput.mute(keepRouteProbe) }.isFailure) {
            failClosed(UsbOutputFailure.PLATFORM_ERROR, "strict_usb.output_mute_failed")
            return true
        }
        publish(
            phase = UsbOutputPhase.APPLYING,
            device = synchronized(lock) { selectedDevice },
            source = sourceFormat,
            sink = synchronized(lock) { selectedMixerFormat },
            decisionCode = "strict_usb.configured_not_playing",
        )
        return true
    }

    /** Main-thread audio-mode adapter seam, also used to exercise overlapping call/focus events. */
    internal fun onCommunicationChanged(active: Boolean) {
        if (closed) return
        communicationActive = active
        reconcileInterruption()
    }

    private fun reconcileInterruption() {
        if (closed || currentMode() != UsbOutputMode.STRICT_BIT_PERFECT) return
        if (focusSuppressed || communicationActive) {
            if (directSelected || interrupted) interruptDirectOutput()
        } else if (interrupted) {
            val resume = resumeAfterInterruption
            if (returning) {
                resumeAfterConfiguration = resume
                return
            }
            interrupted = false
            resumeAfterInterruption = false
            if (resume) {
                scheduleReconfigure(resume = true, origin = UsbOutputFailureOrigin.ROUTE_CHANGE)
            } else {
                publishDirect(UsbOutputPhase.AVAILABLE, "direct_usb.available")
            }
        }
    }

    private fun cancelInterruptedPlayback() {
        resumeAfterInterruption = false
        resumeAfterConfiguration = false
        // stop() and an empty timeline can leave Media3's playWhenReady set.
        if (player?.playWhenReady == true) player?.pause()
    }

    private fun interruptDirectOutput(resume: Boolean = player?.playWhenReady == true || resumeAfterConfiguration) {
        val route = directRoute ?: return
        if (!interrupted) {
            interrupted = true
            val stoppedWithDac = route.streaming && !rebuildingDirectPlayer && player?.let {
                it.playbackState == Player.STATE_IDLE || it.playbackState == Player.STATE_ENDED || it.playerError != null
            } == true
            if (stoppedWithDac) {
                cancelInterruptedPlayback()
            } else {
                resumeAfterInterruption = resume
            }
        }
        if (returning || recovering) return
        if (directSelected) {
            returnDirect(route, resumeAfterInterruption, UsbOutputFailureOrigin.ROUTE_CHANGE, stopPlayer = false)
        } else {
            publishDirect(UsbOutputPhase.APPLYING, "direct_usb.interrupted")
        }
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        // Both arrive on this thread before the playback thread acts on them. A seek adjustment is the
        // playback thread's own later report of a seek already handled here, and the output Media3
        // opened after that seek may have registered first (#314).
        if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_REMOVE) {
            directRoute?.invalidateOutput()
            directSources.clear()
            publishDirectActiveIfPlaying()
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState != player?.playbackState) return
        if (playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED) {
            if (player?.playWhenReady == true) pauseReleaseMonitor?.setPaused(false)
            return
        }
        retainStoppedDeviceUntilPauseDeadline()
        if (interrupted) cancelInterruptedPlayback()
        suspendActiveOfficialOutput()
        if (directOutputOpened) {
            directRoute?.invalidateOutput()
            directSources.clear()
            publishDirectActiveIfPlaying()
        }
    }

    override fun onPlayerError(error: PlaybackException) = retainStoppedDeviceUntilPauseDeadline()

    private fun retainStoppedDeviceUntilPauseDeadline() {
        if (!closed && !returning && !recovering && !interrupted && !rebuildingDirectPlayer && directRoute?.streaming == true) {
            pauseReleaseMonitor?.setPaused(true)
        }
    }

    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        if (currentMode() == UsbOutputMode.STRICT_BIT_PERFECT && playbackParameters != PlaybackParameters.DEFAULT) {
            failClosed(UsbOutputFailure.PROCESSING_NOT_NEUTRAL, "strict_usb.playback_parameters_changed")
        }
    }

    override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) {
        if (currentMode() == UsbOutputMode.STRICT_BIT_PERFECT && skipSilenceEnabled) {
            failClosed(UsbOutputFailure.PROCESSING_NOT_NEUTRAL, "strict_usb.skip_silence_enabled")
        }
    }

    override fun onVolumeChanged(volume: Float) {
        playerVolume = volume
        if (currentMode() == UsbOutputMode.STRICT_BIT_PERFECT && volume != 1f) {
            failClosed(UsbOutputFailure.PROCESSING_NOT_NEUTRAL, "strict_usb.software_volume_changed")
        }
    }

    private fun scheduleReconfigure(resume: Boolean, origin: UsbOutputFailureOrigin) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { scheduleReconfigure(resume, origin) }
            return
        }
        pendingOutputConsent = null
        if (recovering) {
            resumeAfterRecovery = resumeAfterRecovery || resume
            return
        }
        // Only an explicit player command changes the saved intent during an interruption.
        if (interrupted && (focusSuppressed || communicationActive)) return
        if (returning) return
        val activePlayer = player
        val wasPlaying = activePlayer?.playWhenReady == true
        val scheduled = synchronized(lock) {
            if (closed || mode != UsbOutputMode.STRICT_BIT_PERFECT) return@synchronized null
            returnedAfterPause = false
            playAwaitsAudioOutput = false
            configurationGeneration += 1
            // Coalesced queue callbacks must not erase a Play command already received in this attempt.
            if (!(queuedReconfigureGeneration != null && configurationOrigin == UsbOutputFailureOrigin.USER_PLAYBACK &&
                    origin == UsbOutputFailureOrigin.QUEUE_RESTORE)) {
                configurationOrigin = origin
            }
            val previousDevice = selectedDevice
            val previousSink = selectedMixerFormat
            selectedDevice = null
            selectedProfiles = null
            selectedMixerFormat = null
            selectedAudioAttributes = null
            selectedPlanGeneration = NO_GENERATION
            resumeAfterConfiguration = resumeAfterConfiguration || resume || wasPlaying
            val shouldPost = queuedReconfigureGeneration == null
            if (shouldPost) queuedReconfigureGeneration = configurationGeneration
            ReconfigurationSchedule(
                device = previousDevice,
                sink = previousSink,
                generation = configurationGeneration,
                shouldPost = shouldPost,
                pausePlayer = wasPlaying,
            )
        } ?: return
        detachRoutingListener()
        if (!synchronized(mixerMutationLock) { mixerPreferences.clearAll() }) {
            failClosed(
                failure = UsbOutputFailure.MIXER_CLEAR_FAILED,
                code = "strict_usb.mixer_clear_failed",
                device = scheduled.device,
                sink = scheduled.sink,
                expectedGeneration = scheduled.generation,
                attemptMixerCleanup = false,
            )
            return
        }
        publish(
            phase = UsbOutputPhase.APPLYING,
            source = sourceFormat,
            decisionCode = "strict_usb.reconfiguration_requested",
        )
        if (scheduled.pausePlayer) {
            synchronized(lock) { internalPauseInProgress = true }
            activePlayer?.pause()
        }
        if (scheduled.shouldPost) {
            mainHandler.post {
                synchronized(lock) {
                    if (queuedReconfigureGeneration != scheduled.generation) return@post
                    queuedReconfigureGeneration = null
                }
                if (stateRepository.snapshot().phase != UsbOutputPhase.FAILED) {
                    reconfigureStrictOutput()
                }
            }
        }
    }

    private fun reconfigureStrictOutput() {
        if (closed || recovering || interrupted || returning || currentMode() != UsbOutputMode.STRICT_BIT_PERFECT) return
        val generation = synchronized(lock) { configurationGeneration }
        val activePlayer = player ?: return
        updateSource(activePlayer.currentMediaItem)
        // Checked whenever strict output is prepared, never mid-track: a song that is already
        // playing finishes, and the next attempt stops like any other strict failure (#119).
        val playbackRequested = activePlayer.playWhenReady || synchronized(lock) { resumeAfterConfiguration }
        val origin = synchronized(lock) { configurationOrigin }.let {
            if (playbackRequested && it.isColdConfiguration()) UsbOutputFailureOrigin.TRACK_TRANSITION else it
        }
        if (!strictOutputAllowed()) {
            handleExpiredTrial(origin)
            return
        }
        if (playbackRequested && requestPauseForSourceQuality(origin)) return
        enforceNeutralProcessing(activePlayer)
        val route = directRoute
        if (route == null) {
            reconfigureOfficialOutput(generation, activePlayer)
            return
        }
        fun selectPath(useDirect: Boolean) {
            if (useDirect) reconfigureDirectOutput(route, generation, activePlayer)
            else if (directSelected) returnDirectForOfficial(route)
            else reconfigureOfficialOutput(generation, activePlayer)
        }
        if (route.streaming || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            selectPath(true)
        } else {
            val routes = probeUsb(generation) { usbAudioOutputs() } ?: return
            if (routes.isNotEmpty()) {
                val offered = probeUsb(generation) { officialMixerOffered(routes) } ?: return
                selectPath(!offered)
            } else {
                // Android may not have published a route yet although USB Host already lists the DAC.
                route.hasUsbAudioDevice { result ->
                    if (!isGenerationCurrent(generation)) return@hasUsbAudioDevice
                    probeUsb(generation) { result.getOrThrow() }?.let(::selectPath)
                }
            }
        }
    }

    private fun reconfigureOfficialOutput(generation: Long, activePlayer: ExoPlayer) {
        // Also applies after a retry or service recreation: Android may list a mixer while an
        // earlier session still owns the interfaces or has an unresolved recovery record.
        if (directRoute?.recoveryPending == true) {
            failClosed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.usb_transfer_failed", expectedGeneration = generation)
            return
        }
        val source = sourceFormat
        val devices = usbAudioOutputs()
        val deviceModels = devices.map { UsbOutputDevice(it.id, it.displayName()) }
        val preflight = resolver.resolve(
            mode = UsbOutputMode.STRICT_BIT_PERFECT,
            apiLevel = Build.VERSION.SDK_INT,
            usbHostSupported = appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST),
            modifyAudioSettingsGranted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.MODIFY_AUDIO_SETTINGS,
            ) == PackageManager.PERMISSION_GRANTED,
            devices = deviceModels,
            source = source,
            mixerProfiles = null,
        )
        if (preflight is UsbOutputDecision.Rejected) {
            failClosed(preflight.failure, preflight.code, expectedGeneration = generation)
            return
        }
        val preflightCandidate = preflight as UsbOutputDecision.Candidate
        var anyMixerQuerySucceeded = false
        var anyBitPerfectMixer = false
        var selected: Triple<AudioDeviceInfo, List<MixerProfile>, UsbOutputDecision.Candidate>? = null
        devices.forEach { candidateDevice ->
            if (selected != null) return@forEach
            val profiles = mixerAdapter.profiles(candidateDevice).getOrNull() ?: return@forEach
            anyMixerQuerySucceeded = true
            anyBitPerfectMixer = anyBitPerfectMixer || profiles.any(MixerProfile::bitPerfect)
            val capability = resolver.resolve(
                mode = UsbOutputMode.STRICT_BIT_PERFECT,
                apiLevel = Build.VERSION.SDK_INT,
                usbHostSupported = true,
                modifyAudioSettingsGranted = true,
                devices = listOf(UsbOutputDevice(candidateDevice.id, candidateDevice.displayName())),
                source = preflightCandidate.source,
                mixerProfiles = profiles,
            )
            if (capability is UsbOutputDecision.Candidate) {
                selected = Triple(candidateDevice, profiles, capability)
            }
        }
        val selectedCandidate = selected
        if (!isGenerationCurrent(generation)) return
        if (selectedCandidate == null) {
            failClosed(
                failure = if (anyMixerQuerySucceeded) {
                    UsbOutputFailure.NO_MATCHING_MIXER_ATTRIBUTE
                } else {
                    UsbOutputFailure.MIXER_QUERY_FAILED
                },
                code = when {
                    !anyMixerQuerySucceeded -> "strict_usb.mixer_query_failed"
                    !anyBitPerfectMixer -> NO_BIT_PERFECT_MIXER_CODE
                    else -> "strict_usb.no_matching_mixer_attribute"
                },
                expectedGeneration = generation,
            )
            return
        }
        val (device, profiles, capabilityCandidate) = selectedCandidate
        val timeline = activePlayer.currentTimeline
        val periodUid = if (timeline.isEmpty) null else timeline.getUidOfPeriod(activePlayer.currentPeriodIndex)
        val planInstalled = synchronized(lock) {
            if (!isGenerationCurrentLocked(generation)) {
                false
            } else {
                selectedDevice = device
                selectedProfiles = profiles
                selectedMixerFormat = null
                selectedAudioAttributes = null
                selectedPlanGeneration = generation
                selectedOfficialPeriodUid = periodUid
                selectedOfficialPeriod = null
                true
            }
        }
        if (!planInstalled) return
        publish(
            phase = UsbOutputPhase.AVAILABLE,
            device = device,
            source = capabilityCandidate.source,
            decisionCode = capabilityCandidate.code,
        )
        // Capability inspection on startup/queue restoration must not prepare a live AudioTrack.
        if (!activePlayer.playWhenReady && !synchronized(lock) { resumeAfterConfiguration }) return
        publish(
            phase = UsbOutputPhase.APPLYING,
            device = device,
            source = capabilityCandidate.source,
            decisionCode = "strict_usb.rebuilding_audio_track",
        )
        val pauseNeeded = activePlayer.playWhenReady
        if (pauseNeeded) {
            // Play can arrive while this reconfiguration is pending, for example when a media
            // button restores the queue and plays it in one step (#52). The internal pause must
            // keep that request, as scheduleReconfigure() does for one made before it.
            synchronized(lock) {
                internalPauseInProgress = true
                resumeAfterConfiguration = true
            }
        }
        synchronized(lock) { playAwaitsAudioOutput = true }
        activePlayer.pause()
        if (!isGenerationCurrent(generation)) return
        activePlayer.setPreferredAudioDevice(device)
        if (activePlayer.mediaItemCount > 0) {
            activePlayer.stop()
            activePlayer.prepare()
        }
    }

    fun onPlatformSinkConfigured(config: AudioSink.AudioSinkConfig) {
        platformSinkPeriod = config.mediaPeriodId
    }

    override fun getAudioOutput(outputConfig: AudioOutputProvider.OutputConfig): AudioOutput {
        val request = outputConfig.toPlatformFormat()
        val audioAttributes = outputConfig.audioAttributes.getPlatformAudioAttributes()
        val outputMode = synchronized(lock) { effectiveModeLocked().takeIf { handoff == Handoff.NONE && !closed } }
        if (outputMode == null) return pendingStrictOutput(outputConfig)
        if (outputMode == UsbOutputMode.SYSTEM) {
            return super.getAudioOutput(outputConfig)
        }
        val strictPlan = synchronized(lock) {
            val device = selectedDevice
            val profiles = selectedProfiles
            val period = platformSinkPeriod
            if (
                mode == UsbOutputMode.STRICT_BIT_PERFECT &&
                device != null && profiles != null &&
                selectedPlanGeneration == configurationGeneration &&
                (period == null || (period.periodUid == selectedOfficialPeriodUid &&
                    (selectedOfficialPeriod == null || period == selectedOfficialPeriod)))
            ) {
                // The renderer may prepare the next song before the app sees a transition. Keep
                // that song muted until it has its own plan. The sequence also fences repeat one.
                selectedOfficialPeriod = period
                StrictOutputPlan(device, profiles, sourceFormat, configurationGeneration)
            } else {
                null
            }
        } ?: return pendingStrictOutput(outputConfig)
        val device = strictPlan.device
        val source = strictPlan.source
        if (!isPlanCurrent(strictPlan)) {
            return pendingStrictOutput(outputConfig)
        }
        val resolved = resolver.resolve(
            mode = UsbOutputMode.STRICT_BIT_PERFECT,
            apiLevel = Build.VERSION.SDK_INT,
            usbHostSupported = true,
            modifyAudioSettingsGranted = true,
            devices = listOf(UsbOutputDevice(device.id, device.displayName())),
            source = source,
            mixerProfiles = strictPlan.profiles,
            audioTrackFormat = request,
        )
        if (resolved is UsbOutputDecision.Rejected) {
            return mutedFailureOutput(
                outputConfig,
                resolved.failure,
                resolved.code,
                expectedGeneration = strictPlan.generation,
            )
        }
        val candidate = resolved as UsbOutputDecision.Candidate
        val mixerFormat = requireNotNull(candidate.mixerProfile).format
        if (!isPlanCurrent(strictPlan)) return pendingStrictOutput(outputConfig)
        val mixerPreference = MixerPreference(device, audioAttributes)
        val preferredSetResult = synchronized(mixerMutationLock) {
            if (!isPlanCurrent(strictPlan)) return@synchronized null
            mixerPreferences.request(mixerPreference) {
                mixerAdapter.setPreferred(device, mixerFormat, audioAttributes)
            }
        } ?: return pendingStrictOutput(outputConfig)
        val preferredSet = preferredSetResult.getOrElse {
            return mutedFailureOutput(
                outputConfig,
                UsbOutputFailure.MIXER_REQUEST_REJECTED,
                "strict_usb.mixer_request_failed",
                expectedGeneration = strictPlan.generation,
            )
        }
        if (!preferredSet) {
            return mutedFailureOutput(
                outputConfig,
                UsbOutputFailure.MIXER_REQUEST_REJECTED,
                "strict_usb.mixer_request_rejected",
                expectedGeneration = strictPlan.generation,
            )
        }
        if (!isPlanCurrent(strictPlan)) {
            clearMixerPreferenceOrFail(mixerPreference, device, request)
            return pendingStrictOutput(outputConfig)
        }
        val preferredMatches = mixerAdapter.isPreferred(device, mixerFormat, audioAttributes).getOrDefault(false)
        if (!isPlanCurrent(strictPlan)) {
            clearMixerPreferenceOrFail(mixerPreference, device, request)
            return pendingStrictOutput(outputConfig)
        }
        if (!preferredMatches) {
            return mutedFailureOutput(
                outputConfig,
                UsbOutputFailure.MIXER_READBACK_MISMATCH,
                "strict_usb.mixer_readback_mismatch",
                expectedGeneration = strictPlan.generation,
            )
        }
        val (_, gatedOutput, track) = try {
            val createdOutput = super.getAudioOutput(outputConfig)
            val createdTrack = (createdOutput as? AudioTrackAudioOutput)?.audioTrack
            Triple(
                createdOutput,
                StrictGatedAudioOutput(
                    delegateOutput = createdOutput,
                    ignoreDuck = { ignoreDuck(strictPlan.generation) },
                    onGatedPlay = {
                        createdTrack?.let(::requestRouteReverification)
                    },
                    onNonNeutralVolume = {
                        failClosed(
                            UsbOutputFailure.PROCESSING_NOT_NEUTRAL,
                            "strict_usb.output_volume_not_neutral",
                            device,
                            request,
                            strictPlan.generation,
                            audioAttributes,
                        )
                    },
                ),
                createdTrack,
            )
        } catch (failure: Exception) {
            failClosed(
                UsbOutputFailure.PLATFORM_ERROR,
                "strict_usb.audio_output_creation_failed",
                device,
                request,
                strictPlan.generation,
                audioAttributes,
            )
            throw failure
        }
        if (!isPlanCurrent(strictPlan)) {
            clearMixerPreferenceOrFail(mixerPreference, device, request)
            return gatedOutput
        }
        if (track == null) {
            failClosed(
                UsbOutputFailure.PLATFORM_ERROR,
                "strict_usb.audio_output_not_inspectable",
                device,
                request,
                strictPlan.generation,
                audioAttributes,
            )
            return gatedOutput
        }
        if (!runCatching { track.setPreferredDevice(device) }.getOrDefault(false)) {
            failClosed(
                UsbOutputFailure.PREFERRED_DEVICE_REJECTED,
                "strict_usb.preferred_device_rejected",
                device,
                request,
                strictPlan.generation,
                audioAttributes,
            )
            return gatedOutput
        }
        if (!attachRoutingListener(track, gatedOutput, mixerFormat, audioAttributes, strictPlan)) {
            clearMixerPreferenceOrFail(mixerPreference, device, request)
            return gatedOutput
        }
        mainHandler.post {
            if (!isPlanCurrent(strictPlan)) return@post
            publish(
                phase = UsbOutputPhase.APPLYING,
                device = device,
                source = source,
                sink = request,
                decisionCode = "strict_usb.mixer_applied_waiting_for_route",
            )
            evaluateRoute(track)
            val shouldResume = synchronized(lock) {
                if (!isPlanCurrentLocked(strictPlan)) return@synchronized false
                playAwaitsAudioOutput = false
                val resume = resumeAfterConfiguration
                resumeAfterConfiguration = false
                resume
            }
            if (shouldResume && currentMode() == UsbOutputMode.STRICT_BIT_PERFECT &&
                stateRepository.snapshot().phase != UsbOutputPhase.FAILED
            ) {
                synchronized(lock) { internalResumeInProgress = true }
                player?.play()
            }
            scheduleRouteVerificationTimeout(track)
        }
        return gatedOutput
    }

    /** A renderer-level pause closes the PCM gate even when playWhenReady stays true. */
    private fun requestRouteReverification(track: AudioTrack) {
        mainHandler.post {
            val routePlan = synchronized(lock) {
                if (
                    mode == UsbOutputMode.STRICT_BIT_PERFECT && currentAudioTrack === track &&
                    currentAudioTrackGeneration == configurationGeneration &&
                    selectedPlanGeneration == configurationGeneration
                ) {
                    StrictRoutePlan(
                        device = selectedDevice,
                        mixerFormat = selectedMixerFormat,
                        audioAttributes = selectedAudioAttributes,
                        generation = configurationGeneration,
                    )
                } else {
                    null
                }
            } ?: return@post
            if (stateRepository.snapshot().phase == UsbOutputPhase.ACTIVE) {
                publish(
                    phase = UsbOutputPhase.APPLYING,
                    device = routePlan.device,
                    source = sourceFormat,
                    sink = routePlan.mixerFormat,
                    decisionCode = "strict_usb.reverifying_after_output_resume",
                )
            }
            evaluateRoute(track)
            scheduleRouteVerificationTimeout(track)
        }
    }

    private fun ignoreDuck(generation: Long?): Boolean {
        if (playerVolume != 1f) return false
        if (generation != null && isGenerationCurrent(generation)) onDuckIgnored()
        return true
    }

    private fun pendingStrictOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
        val expectedGeneration = synchronized(lock) {
            configurationGeneration.takeIf { mode == UsbOutputMode.STRICT_BIT_PERFECT && !closed }
        }
        return try {
            StrictGatedAudioOutput(super.getAudioOutput(config), ignoreDuck = { ignoreDuck(expectedGeneration) }) {
                if (expectedGeneration != null) {
                    failClosed(
                        UsbOutputFailure.PROCESSING_NOT_NEUTRAL,
                        "strict_usb.output_volume_not_neutral",
                        sink = config.toPlatformFormat(),
                        expectedGeneration = expectedGeneration,
                        audioAttributes = config.audioAttributes.getPlatformAudioAttributes(),
                    )
                }
            }
        } catch (creationFailure: Exception) {
            if (expectedGeneration != null) {
                failClosed(
                    UsbOutputFailure.PLATFORM_ERROR,
                    "strict_usb.pending_audio_output_creation_failed",
                    sink = config.toPlatformFormat(),
                    expectedGeneration = expectedGeneration,
                    audioAttributes = config.audioAttributes.getPlatformAudioAttributes(),
                )
            }
            throw creationFailure
        }
    }

    private fun mutedFailureOutput(
        config: AudioOutputProvider.OutputConfig,
        failure: UsbOutputFailure,
        code: String,
        expectedGeneration: Long,
    ): AudioOutput {
        val gatedOutput = try {
            StrictGatedAudioOutput(super.getAudioOutput(config))
        } catch (creationFailure: Exception) {
            failClosed(
                failure,
                code,
                sink = config.toPlatformFormat(),
                expectedGeneration = expectedGeneration,
                audioAttributes = config.audioAttributes.getPlatformAudioAttributes(),
            )
            throw creationFailure
        }
        failClosed(
            failure,
            code,
            sink = config.toPlatformFormat(),
            expectedGeneration = expectedGeneration,
            audioAttributes = config.audioAttributes.getPlatformAudioAttributes(),
        )
        return gatedOutput
    }

    private fun attachRoutingListener(
        track: AudioTrack,
        output: StrictGatedAudioOutput,
        mixerFormat: PlatformPcmFormat,
        audioAttributes: AudioAttributes,
        plan: StrictOutputPlan,
    ): Boolean {
        val listener = AudioRouting.OnRoutingChangedListener { routing ->
            (routing as? AudioTrack)?.let(::evaluateRoute)
        }
        var accepted = false
        val previous = synchronized(lock) {
            if (!isPlanCurrentLocked(plan)) {
                null
            } else {
                accepted = true
                val old = RoutingAttachment(currentAudioTrack, currentAudioOutput, currentRoutingListener)
                selectedMixerFormat = mixerFormat
                selectedAudioAttributes = audioAttributes
                currentAudioTrack = track
                currentAudioTrackGeneration = plan.generation
                currentAudioOutput = output
                currentRoutingListener = listener
                old
            }
        }
        if (!accepted) return false
        releaseRoutingAttachment(previous)
        if (runCatching { track.addOnRoutingChangedListener(listener, mainHandler) }.isFailure) {
            synchronized(lock) {
                if (currentAudioTrack === track && currentRoutingListener === listener) {
                    currentAudioTrack = null
                    currentAudioTrackGeneration = NO_GENERATION
                    currentAudioOutput = null
                    currentRoutingListener = null
                }
            }
            runCatching(output::mute)
            failClosed(
                UsbOutputFailure.PLATFORM_ERROR,
                "strict_usb.routing_listener_registration_failed",
                plan.device,
                mixerFormat,
                plan.generation,
                audioAttributes,
            )
            return false
        }
        val stillCurrent = synchronized(lock) {
            isPlanCurrentLocked(plan) && currentAudioTrack === track &&
                currentAudioTrackGeneration == plan.generation
        }
        if (!stillCurrent) {
            runCatching { track.removeOnRoutingChangedListener(listener) }
            runCatching(output::mute)
        }
        return stillCurrent
    }

    private fun evaluateRoute(track: AudioTrack) {
        val routePlan = synchronized(lock) {
            if (
                mode == UsbOutputMode.STRICT_BIT_PERFECT && currentAudioTrack === track &&
                currentAudioTrackGeneration == configurationGeneration &&
                selectedPlanGeneration == configurationGeneration
            ) {
                StrictRoutePlan(
                    device = selectedDevice,
                    mixerFormat = selectedMixerFormat,
                    audioAttributes = selectedAudioAttributes,
                    generation = configurationGeneration,
                )
            } else {
                null
            }
        } ?: return
        val targetDevice = routePlan.device
        val targetFormat = routePlan.mixerFormat
        val routed = runCatching { track.routedDevice }.getOrNull()
        if (stateRepository.snapshot().phase == UsbOutputPhase.ACTIVE &&
            (routed == null || routed.id != targetDevice?.id)) {
            synchronized(lock) { configurationOrigin = UsbOutputFailureOrigin.ROUTE_CHANGE }
        }
        if (routed == null) {
            if (strictRouteUnavailableFailure(stateRepository.snapshot().phase) != null) {
                failClosed(
                    UsbOutputFailure.ROUTE_UNAVAILABLE,
                    "strict_usb.route_unavailable",
                    targetDevice,
                    targetFormat,
                    routePlan.generation,
                    routePlan.audioAttributes,
                )
            }
            return
        }
        if (targetDevice == null || routed.id != targetDevice.id) {
            failClosed(
                UsbOutputFailure.ROUTE_MISMATCH,
                "strict_usb.route_mismatch",
                targetDevice,
                targetFormat,
                routePlan.generation,
            )
            return
        }
        val activePlayer = player
        if (activePlayer == null || !activePlayer.hasNeutralProcessing()) {
            failClosed(
                UsbOutputFailure.PROCESSING_NOT_NEUTRAL,
                "strict_usb.processing_not_neutral",
                targetDevice,
                targetFormat,
                routePlan.generation,
            )
            return
        }
        if (!canPlayOfficialOutput(activePlayer)) {
            // The route callback can see the new player state before its listener is dispatched.
            if (suspendActiveOfficialOutput()) return
            publish(
                phase = UsbOutputPhase.APPLYING,
                device = targetDevice,
                source = sourceFormat,
                sink = targetFormat,
                decisionCode = "strict_usb.configured_not_playing",
            )
            return
        }
        val targetAudioAttributes = routePlan.audioAttributes
        if (
            targetFormat == null || targetAudioAttributes == null ||
            !mixerAdapter.isPreferred(targetDevice, targetFormat, targetAudioAttributes).getOrDefault(false)
        ) {
            failClosed(
                UsbOutputFailure.MIXER_READBACK_MISMATCH,
                "strict_usb.active_mixer_readback_mismatch",
                targetDevice,
                targetFormat,
                routePlan.generation,
                targetAudioAttributes,
            )
            return
        }
        val activeOutput = synchronized(lock) {
            currentAudioOutput.takeIf { currentAudioTrack === track }
        }
        if (activeOutput == null) {
            failClosed(
                UsbOutputFailure.PLATFORM_ERROR,
                "strict_usb.output_unmute_failed",
                targetDevice,
                targetFormat,
                routePlan.generation,
            )
            return
        }
        if (!activeOutput.isReadyForActivation()) {
            publish(
                phase = UsbOutputPhase.APPLYING,
                device = targetDevice,
                source = sourceFormat,
                sink = targetFormat,
                decisionCode = "strict_usb.waiting_for_output_play",
            )
            return
        }
        if (!activeOutput.activate()) {
            failClosed(
                UsbOutputFailure.PLATFORM_ERROR,
                "strict_usb.output_unmute_failed",
                targetDevice,
                targetFormat,
                routePlan.generation,
            )
            return
        }
        publish(
            phase = UsbOutputPhase.ACTIVE,
            device = targetDevice,
            source = sourceFormat,
            sink = targetFormat,
            decisionCode = OFFICIAL_USB_ACTIVE,
        )
    }

    private fun canPlayOfficialOutput(player: ExoPlayer): Boolean =
        player.playWhenReady && !focusSuppressed &&
            player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED

    private fun scheduleRouteVerificationTimeout(track: AudioTrack) {
        val expectedGeneration = synchronized(lock) {
            currentAudioTrackGeneration.takeIf { currentAudioTrack === track }
        } ?: return
        mainHandler.postDelayed(
            {
                val stillWaiting = synchronized(lock) {
                    currentAudioTrack === track &&
                        currentAudioTrackGeneration == expectedGeneration &&
                        isGenerationCurrentLocked(expectedGeneration)
                } && player?.let(::canPlayOfficialOutput) == true &&
                    stateRepository.snapshot().phase == UsbOutputPhase.APPLYING
                if (!stillWaiting) return@postDelayed
                if (runCatching { track.routedDevice }.getOrNull() == null) {
                    failClosed(
                        UsbOutputFailure.ROUTE_UNAVAILABLE,
                        "strict_usb.route_unavailable",
                        expectedGeneration = expectedGeneration,
                    )
                } else {
                    evaluateRoute(track)
                }
            },
            ROUTE_VERIFICATION_TIMEOUT_MS,
        )
    }

    private fun failClosed(
        failure: UsbOutputFailure,
        code: String,
        device: AudioDeviceInfo? = synchronized(lock) { selectedDevice },
        sink: PlatformPcmFormat? = synchronized(lock) { selectedMixerFormat },
        expectedGeneration: Long? = null,
        audioAttributes: AudioAttributes? = synchronized(lock) { selectedAudioAttributes },
        attemptMixerCleanup: Boolean = true,
        origin: UsbOutputFailureOrigin = when (failure) {
            UsbOutputFailure.DEVICE_DISCONNECTED -> UsbOutputFailureOrigin.ROUTE_CHANGE
            UsbOutputFailure.PROCESSING_NOT_NEUTRAL -> UsbOutputFailureOrigin.PROCESSING_CHANGE
            else -> synchronized(lock) { configurationOrigin }
        },
        directDevice: String? = null,
        directDetails: DirectUsbDetails? = null,
        handoffFailure: Boolean = false,
        selectedDirectFailure: Boolean = false,
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post {
                failClosed(
                    failure,
                    code,
                    device,
                    sink,
                    expectedGeneration,
                    audioAttributes,
                    attemptMixerCleanup,
                    origin,
                    directDevice,
                    directDetails,
                    handoffFailure,
                    selectedDirectFailure,
                )
            }
            return
        }
        val failedState = synchronized(lock) {
            if (
                (mode != UsbOutputMode.STRICT_BIT_PERFECT && !handoffFailure) || closed ||
                (expectedGeneration != null && configurationGeneration != expectedGeneration)
            ) {
                return@synchronized null
            }
            val state = FailedOutputState(
                device = device ?: selectedDevice,
                sink = sink ?: selectedMixerFormat,
                audioAttributes = audioAttributes ?: selectedAudioAttributes,
                directDeviceName = directDevice ?: directDeviceName.takeIf { directSelected || selectedDirectFailure },
            )
            configurationGeneration += 1
            selectedPlanGeneration = NO_GENERATION
            selectedDevice = null
            selectedProfiles = null
            selectedMixerFormat = null
            selectedAudioAttributes = null
            resumeAfterConfiguration = false
            playAwaitsAudioOutput = false
            queuedReconfigureGeneration = null
            if (directSelected || selectedDirectFailure) awaitingReattach = true
            directOutputOpened = false
            handoff = if (handoffFailure) Handoff.BLOCKED else Handoff.NONE
            state
        } ?: return
        val failedGeneration = synchronized(lock) { configurationGeneration }
        pauseReleaseMonitor?.close()
        interrupted = false
        resumeAfterInterruption = false
        communicationMonitor?.setEnabled(false)
        directRoute?.release()
        detachRoutingListener()
        if (attemptMixerCleanup) synchronized(mixerMutationLock) {
            mixerPreferences.clearAll()
        }
        publish(
            phase = UsbOutputPhase.FAILED,
            failure = failure,
            device = failedState.device,
            source = sourceFormat,
            sink = failedState.sink,
            decisionCode = code,
            failureOrigin = origin,
            deviceName = failedState.device?.displayName() ?: failedState.directDeviceName,
            directDetails = directDetails,
        )
        if (synchronized(lock) { !closed && configurationGeneration == failedGeneration }) {
            player?.run {
                onPlayerStopping(false)
                pause()
                stop()
                setPreferredAudioDevice(null)
            }
        }
    }

    private fun recoverBeforePlayback(origin: UsbOutputFailureOrigin): Boolean {
        val route = directRoute ?: return false
        if (recovering) return true
        if (directSelected || !route.recoveryPending) return false
        val generation = synchronized(lock) {
            handoff = Handoff.RECOVERING
            configurationOrigin = origin
            queuedReconfigureGeneration = null
            ++configurationGeneration
        }
        resumeAfterRecovery = resumeAfterRecovery || player?.playWhenReady == true || resumeAfterConfiguration
        player?.let(::stopForOutputChange)
        publish(phase = UsbOutputPhase.APPLYING, decisionCode = "direct_usb.recovering")
        attemptRecovery(route, generation, mayRequestPermission = true)
        return true
    }

    private fun stopForOutputChange(player: ExoPlayer) {
        onPlayerStopping(true)
        player.stop()
    }

    private fun attemptRecovery(route: DirectUsbRoute, generation: Long, mayRequestPermission: Boolean) {
        route.recover { result ->
            if (!isCurrentHandoff(generation, Handoff.RECOVERING)) return@recover
            if (mayRequestPermission && result.code == "direct_usb.permission_required" &&
                (configurationOrigin == UsbOutputFailureOrigin.USER_PLAYBACK ||
                    configurationOrigin == UsbOutputFailureOrigin.USER_MODE_CHANGE)) {
                route.requestPermission(forRecovery = true) { granted ->
                    if (!isCurrentHandoff(generation, Handoff.RECOVERING)) return@requestPermission
                    val stillPending = route.recoveryPending
                    if (!granted || !stillPending) {
                        resumeAfterRecovery = false
                        resumeAfterConfiguration = false
                        player?.pause()
                    }
                    if (granted || !stillPending) {
                        attemptRecovery(route, generation, mayRequestPermission = false)
                    } else {
                        synchronized(lock) { handoff = Handoff.BLOCKED }
                        publish(phase = UsbOutputPhase.FAILED, failure = UsbOutputFailure.PLATFORM_ERROR,
                            decisionCode = "direct_usb.permission_denied", failureOrigin = configurationOrigin)
                    }
                }
                return@recover
            }
            val resume = resumeAfterRecovery
            resumeAfterRecovery = false
            if (result.failure != null) {
                failClosed(result.failure, result.code, origin = configurationOrigin, handoffFailure = true)
            } else {
                if (currentMode() == UsbOutputMode.SYSTEM) {
                    completeSystemOutput(rebuild = true, resume = resume)
                } else {
                    synchronized(lock) { handoff = Handoff.NONE }
                    scheduleReconfigure(resume = resume, origin = configurationOrigin)
                }
            }
        }
    }

    private fun sourceQuality(facts: TelemetrySourceFacts? = sourceFacts): StrictUsbQuality? {
        if (facts == null) return null
        return when {
            facts.codecLabel == DSD_CODEC_LABEL -> StrictUsbQuality.DSD_CONVERTED
            codecIsLossless(facts.codecMime) == false -> StrictUsbQuality.LOSSY_SOURCE
            else -> null
        }
    }

    /** Evaluated on the renderer before the first PCM buffer of a newly configured period. */
    fun directBoundaryAction(config: AudioSink.AudioSinkConfig): DirectBoundaryAction? {
        val periodUid = config.mediaPeriodId?.periodUid ?: return null
        val periodIndex = config.timeline.getIndexOfPeriod(periodUid)
        if (periodIndex == C.INDEX_UNSET) return null
        val window = config.timeline.getPeriod(periodIndex, androidx.media3.common.Timeline.Period()).windowIndex
        val item = config.timeline.getWindow(window, androidx.media3.common.Timeline.Window()).mediaItem
        val expired = !strictOutputAllowed()
        val quality = sourceQuality(TelemetryMediaItemExtras.read(item.mediaMetadata.extras))
        if (!expired && (quality == null || !preferences.getBoolean(PAUSE_WHEN_NOT_STRICT, false))) return null
        val generation = synchronized(lock) { configurationGeneration }
        val sourceGeneration = directSourceGeneration
        return { resolve ->
            mainHandler.post {
                val activePlayer = player
                if (activePlayer == null || !isGenerationCurrent(generation) || directRoute?.streaming != true) {
                    resolve(DirectBoundaryDecision.ALLOW)
                    return@post
                }
                val timeline = activePlayer.currentTimeline
                val target = timeline.getIndexOfPeriod(periodUid)
                if (target == C.INDEX_UNSET ||
                    (sourceGeneration != directSourceGeneration && target != activePlayer.currentPeriodIndex)) {
                    resolve(DirectBoundaryDecision.ALLOW)
                    return@post
                }
                val currentlyExpired = !strictOutputAllowed()
                if (!currentlyExpired && (quality == null || !preferences.getBoolean(PAUSE_WHEN_NOT_STRICT, false))) {
                    resolve(DirectBoundaryDecision.ALLOW)
                    return@post
                }
                if (!activePlayer.playWhenReady) {
                    resolve(DirectBoundaryDecision.RECHECK_ON_PLAY)
                    return@post
                }
                // Media3 may still expose the drained predecessor. Attribute this decision to
                // the incoming item, and let a failure during the seek own the stop.
                selectDirectBoundaryItem(activePlayer, periodUid)
                if (!isGenerationCurrent(generation)) return@post
                if (currentlyExpired) handleExpiredTrial(UsbOutputFailureOrigin.TRACK_TRANSITION)
                else if (!requestPauseForSourceQuality(UsbOutputFailureOrigin.TRACK_TRANSITION)) resolve(DirectBoundaryDecision.ALLOW)
            }
        }
    }

    private fun selectDirectBoundaryItem(activePlayer: ExoPlayer, periodUid: Any) {
        val timeline = activePlayer.currentTimeline
        val target = timeline.getIndexOfPeriod(periodUid)
        if (target != C.INDEX_UNSET && target != activePlayer.currentPeriodIndex) {
            activePlayer.seekToDefaultPosition(timeline.getPeriod(target, androidx.media3.common.Timeline.Period()).windowIndex)
        }
    }

    private fun UsbOutputFailureOrigin.isColdConfiguration(): Boolean =
        this == UsbOutputFailureOrigin.SERVICE_START || this == UsbOutputFailureOrigin.QUEUE_RESTORE

    private fun requestPauseForSourceQuality(origin: UsbOutputFailureOrigin): Boolean {
        val quality = sourceQuality() ?: return false
        if (!preferences.getBoolean(PAUSE_WHEN_NOT_STRICT, false)) return false
        failClosed(UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED, quality.pauseCode, origin = origin)
        return true
    }

    private fun handleExpiredTrial(origin: UsbOutputFailureOrigin) {
        if (preferences.getBoolean(PAUSE_WHEN_NOT_STRICT, false)) {
            failClosed(UsbOutputFailure.TRIAL_ENDED, "strict_usb.trial_ended", origin = origin)
            return
        }
        synchronized(lock) {
            if (trialUsingSystemOutput) return
            trialUsingSystemOutput = true
            handoff = Handoff.BLOCKED
            ++configurationGeneration
            queuedReconfigureGeneration = null
        }
        communicationMonitor?.setEnabled(false)
        restoreSystemOutput(rebuild = true)
    }

    private fun restoreSystemOutput(rebuild: Boolean) {
        returnedAfterPause = false
        val activePlayer = player
        val resume = activePlayer?.playWhenReady == true || synchronized(lock) { resumeAfterConfiguration }
        val wasDirect = directSelected
        val oldState = synchronized(lock) { FailedOutputState(selectedDevice, selectedMixerFormat) }
        detachRoutingListener()
        val cleanupSucceeded = synchronized(mixerMutationLock) {
            if (!mixerPreferences.clearAll()) {
                false
            } else {
                synchronized(lock) {
                            directOutputOpened = false
                    selectedDevice = null
                    selectedProfiles = null
                    selectedMixerFormat = null
                    selectedAudioAttributes = null
                    selectedPlanGeneration = NO_GENERATION
                    resumeAfterConfiguration = false
                }
                true
            }
        }
        if (!cleanupSucceeded) {
            failClosed(
                failure = UsbOutputFailure.MIXER_CLEAR_FAILED,
                code = "strict_usb.mixer_clear_failed",
                device = oldState.device,
                sink = oldState.sink,
                attemptMixerCleanup = false,
                origin = configurationOrigin,
                handoffFailure = true,
            )
            return
        }
        val route = directRoute
        // A recovery marker gates a transition from strict. Selecting an already active system
        // route starts no new playback and must leave both the player and the marker intact.
        if (route != null && (wasDirect || (rebuild && route.recoveryPending))) {
            returnDirect(route, resume, UsbOutputFailureOrigin.USER_MODE_CHANGE)
        } else {
            route?.release()
            completeSystemOutput(rebuild, resume)
        }
    }

    private fun completeSystemOutput(rebuild: Boolean, resume: Boolean, volumeRestoreFailed: Boolean = false) {
        synchronized(lock) {
            handoff = Handoff.NONE
            resumeAfterConfiguration = false
        }
        val activePlayer = player
        activePlayer?.setPreferredAudioDevice(null)
        activePlayer?.setHandleAudioBecomingNoisy(true)
        val rebuildPlayer = activePlayer?.takeIf { rebuild && it.mediaItemCount > 0 }
        if (volumeRestoreFailed || rebuildPlayer != null) activePlayer?.pause()
        publishSystem(volumeRestoreFailed)
        if (rebuildPlayer != null) {
            rebuildPlayer.stop()
            rebuildPlayer.prepare()
            if (resume) rebuildPlayer.play()
        }
    }

    /** Permission or the connection can disappear between enumeration and opening the descriptor. */
    private inline fun <T : Any> probeUsb(generation: Long, probe: () -> T): T? = try {
        probe()
    } catch (_: SecurityException) {
        failClosed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.usb_permission_revoked", expectedGeneration = generation)
        null
    } catch (_: RuntimeException) {
        // Publishing FAILED also records a structured strict-output error in the device report.
        failClosed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.usb_transfer_failed", expectedGeneration = generation)
        null
    }

    private fun officialMixerOffered(devices: List<AudioDeviceInfo>): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            devices.any { mixerAdapter.profiles(it).getOrNull()?.any(MixerProfile::bitPerfect) == true }

    private fun returnDirectForOfficial(route: DirectUsbRoute) {
        val resume = synchronized(lock) { resumeAfterConfiguration } || player?.playWhenReady == true
        returnDirect(route, resume, UsbOutputFailureOrigin.ROUTE_CHANGE)
    }

    private fun returnDirect(
        route: DirectUsbRoute,
        resume: Boolean,
        origin: UsbOutputFailureOrigin,
        stopPlayer: Boolean = true,
        pausedReturn: Boolean = false,
    ) {
        if (returning) return
        pauseReleaseMonitor?.close()
        val generation = synchronized(lock) {
            handoff = Handoff.RETURNING
            directOutputOpened = false // The next output starts a new list of sources.
            resumeAfterConfiguration = resume
            configurationOrigin = origin
            queuedReconfigureGeneration = null
            ++configurationGeneration
        }
        // stop() abandons Media3's focus request, so an interruption keeps the renderer
        // suppressed or backpressured until the existing focus owner can report a gain.
        if (pausedReturn) {
            communicationMonitor?.setEnabled(false)
            player?.pause()
        }
        if (stopPlayer) {
            player?.let(::stopForOutputChange)
            publishReturning()
        } else {
            publishDirect(UsbOutputPhase.APPLYING, "direct_usb.interrupted")
        }
        route.release { result ->
            if (!isCurrentHandoff(generation, Handoff.RETURNING)) return@release
            val selected = currentMode()
            if (selected == UsbOutputMode.STRICT_BIT_PERFECT) synchronized(lock) { handoff = Handoff.NONE }
            if (selected == UsbOutputMode.SYSTEM && result == DirectUsbReleaseResult.VOLUME_RESTORE_FAILED) {
                completeSystemOutput(rebuild = true, resume = false, volumeRestoreFailed = true)
            } else if (result != DirectUsbReleaseResult.RELEASED || route.recoveryPending) {
                synchronized(lock) { awaitingReattach = true }
                val reason = route.lastCleanup?.firstFailure?.failureReason ?: DirectUsbFailure.Reason.USB_TRANSFER_FAILED
                failClosed(UsbOutputFailure.PLATFORM_ERROR, reason.decisionCode(), origin = configurationOrigin, handoffFailure = true)
            } else if (selected == UsbOutputMode.SYSTEM) {
                completeSystemOutput(rebuild = true, resume = resumeAfterConfiguration)
            } else if (interrupted) {
                reconcileInterruption()
            } else if (pausedReturn && !resumeAfterConfiguration && configurationOrigin == UsbOutputFailureOrigin.USER_PLAYBACK) {
                // Android announces the returned sound card asynchronously, even after cleanup has completed.
                returnedAfterPause = true
                publishDirect(UsbOutputPhase.AVAILABLE, "direct_usb.available")
            } else {
                scheduleReconfigure(resume = resumeAfterConfiguration, origin = configurationOrigin)
            }
        }
    }

    private fun publishReturning() {
        val code = if (currentMode() == UsbOutputMode.SYSTEM) "direct_usb.returning_to_system" else "strict_usb.reconfiguration_requested"
        publishDirect(UsbOutputPhase.APPLYING, code)
    }

    private fun reconfigureDirectOutput(route: DirectUsbRoute, generation: Long, activePlayer: ExoPlayer) {
        communicationMonitor?.setEnabled(true)
        if (focusSuppressed || communicationActive) {
            interruptDirectOutput()
            return
        }
        if (!appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) {
            failClosed(UsbOutputFailure.USB_HOST_UNAVAILABLE, "direct_usb.usb_host_unavailable", expectedGeneration = generation)
            return
        }
        // The file's own layer of D10 needs no DAC, so a lossy or 32-bit file is named before takeover.
        // A missing fact still goes the old way: the format gate checks it once Media3 configures.
        val facts = sourceFacts
        DirectUsbFormatGate.sourceRefusal(facts)?.let { refusal ->
            val (reason, code) = refusal.toStrictFailure()
            failClosed(reason, code, expectedGeneration = generation, directDetails = facts?.toDirectDetails())
            return
        }
        val source = sourceFormat
        if (source == null) {
            failClosed(UsbOutputFailure.SOURCE_FORMAT_UNKNOWN, "direct_usb.source_format_unknown", expectedGeneration = generation)
            return
        }
        // A retained stream normally crosses track boundaries without reconfiguration. If an
        // inspection is already pending, its plan belongs to the old item and must be superseded.
        inspectingGeneration = generation
        route.inspect(source, { isGenerationCurrent(generation) }) { result ->
            if (!isGenerationCurrent(generation)) return@inspect
            inspectingGeneration = NO_GENERATION
            if (focusSuppressed || communicationActive) {
                if (!route.streaming) route.release()
                interruptDirectOutput()
                return@inspect
            }
            val inspection = probeUsb(generation) { result.getOrThrow() } ?: return@inspect
            handleDirectInspection(route, generation, activePlayer, source, inspection)
        }
    }

    private fun handleDirectInspection(
        route: DirectUsbRoute, generation: Long, activePlayer: ExoPlayer,
        source: SourcePcmFormat, inspection: DirectUsbInspection,
    ) {
        when (inspection) {
            DirectUsbInspection.NoDevice ->
                failClosed(UsbOutputFailure.NO_USB_AUDIO_DEVICE, "direct_usb.no_usb_audio_device", expectedGeneration = generation)
            DirectUsbInspection.SeveralDevices ->
                failClosed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.device_ambiguous", expectedGeneration = generation)
            is DirectUsbInspection.IntroductionNeeded -> {
                if (activePlayer.playWhenReady || synchronized(lock) { resumeAfterConfiguration }) {
                    requestOutputConsent(route, activePlayer, source, inspection.deviceName, inspection.device, introduction = true)
                } else {
                    // Permission and descriptors have not been checked. The chosen mode alone
                    // cannot establish that a bit-perfect path is available.
                    publish(phase = UsbOutputPhase.SYSTEM, source = source, deviceName = inspection.deviceName,
                        decisionCode = "direct_usb.introduction_pending_play")
                }
            }
            is DirectUsbInspection.PermissionNeeded -> requestDirectPermission(route, generation, source, inspection.deviceName)
            is DirectUsbInspection.Refused -> failClosed(
                if (inspection.formatRefused) UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED else UsbOutputFailure.PLATFORM_ERROR,
                "direct_usb.${inspection.code}",
                expectedGeneration = generation,
                directDevice = inspection.deviceName,
                directDetails = inspection.details,
            )
            is DirectUsbInspection.Ready -> startDirectOutput(route, generation, activePlayer, inspection, source)
        }
    }

    /** USB permission is asked for only on the user's own action; otherwise the state says it is missing (#34). */
    private fun requestDirectPermission(route: DirectUsbRoute, generation: Long, source: SourcePcmFormat, deviceName: String) {
        val origin = synchronized(lock) { configurationOrigin }
        if (origin != UsbOutputFailureOrigin.USER_MODE_CHANGE && origin != UsbOutputFailureOrigin.USER_PLAYBACK) {
            failClosed(
                UsbOutputFailure.PLATFORM_ERROR,
                "direct_usb.permission_required",
                expectedGeneration = generation,
                directDevice = deviceName,
            )
            return
        }
        publish(
            phase = UsbOutputPhase.APPLYING,
            source = source,
            decisionCode = "direct_usb.permission_requested",
            deviceName = deviceName,
        )
        directAttemptGeneration = generation
        route.requestPermission { granted ->
            mainHandler.post {
                if (!isGenerationCurrent(generation)) return@post
                directAttemptGeneration = NO_GENERATION
                if (granted) {
                    scheduleReconfigure(resume = false, origin = origin)
                } else {
                    failClosed(
                        UsbOutputFailure.PLATFORM_ERROR,
                        "direct_usb.permission_denied",
                        expectedGeneration = generation,
                        directDevice = deviceName,
                    )
                }
            }
        }
    }

    private fun startDirectOutput(
        route: DirectUsbRoute,
        generation: Long,
        activePlayer: ExoPlayer,
        inspection: DirectUsbInspection.Ready,
        source: SourcePcmFormat,
    ) {
        val installed = synchronized(lock) {
            if (!isGenerationCurrentLocked(generation)) return@synchronized false
            directDeviceName = inspection.deviceName
            true
        }
        if (!installed) return
        if (route.streaming) {
            // Still holding the device with a plan for this source, so the strict sink is in place.
            // Not AVAILABLE: playing from AVAILABLE would start another attempt, and so on.
            publishDirect(UsbOutputPhase.APPLYING, "direct_usb.configured_not_playing", source)
            resumeAfterDirectRebuild(activePlayer, generation)
            return
        }
        publishDirect(UsbOutputPhase.AVAILABLE, "direct_usb.available", source)
        // As on the official path, inspection on startup or queue restoration takes nothing over.
        if (!activePlayer.playWhenReady && !synchronized(lock) { resumeAfterConfiguration }) return
        inspection.needsFixedVolumeConsent?.let { device ->
            requestOutputConsent(route, activePlayer, source, inspection.deviceName, device, introduction = false)
            return
        }
        publishDirect(UsbOutputPhase.APPLYING, "direct_usb.taking_over", source)
        synchronized(lock) { directOutputOpened = false }
        if (activePlayer.playWhenReady) {
            synchronized(lock) {
                internalPauseInProgress = true
                resumeAfterConfiguration = true
            }
        }
        activePlayer.pause()
        activePlayer.setHandleAudioBecomingNoisy(false)
        directAttemptGeneration = generation
        route.takeOver { failure ->
            if (!isGenerationCurrent(generation)) return@takeOver
            directAttemptGeneration = NO_GENERATION
            if (failure != null) {
                val (reason, code) = failure.toStrictFailure()
                failClosed(reason, code, expectedGeneration = generation, directDetails = route.detailsFor(failure), selectedDirectFailure = true)
                return@takeOver
            }
            // AudioManager may already list the mixer before its added callback is delivered.
            if (officialMixerOffered(usbAudioOutputs())) {
                returnDirectForOfficial(route)
                return@takeOver
            }
            activePlayer.setPreferredAudioDevice(null)
            // Media3 resets the sink on stop(), which is where the selecting sink turns to the
            // strict sink and the session's outputs. Its internal IDLE is not an external stop.
            if (activePlayer.mediaItemCount > 0) {
                rebuildingDirectPlayer = true
                try {
                    activePlayer.stop()
                    activePlayer.prepare()
                } finally {
                    rebuildingDirectPlayer = false
                }
            }
            resumeAfterDirectRebuild(activePlayer, generation)
        }
    }

    /** No interfaces or audio remain owned while either first-use decision is pending. */
    private fun requestOutputConsent(
        route: DirectUsbRoute,
        activePlayer: ExoPlayer,
        source: SourcePcmFormat,
        deviceName: String,
        device: UsbDeviceIdentity,
        introduction: Boolean,
    ) {
        val timeline = activePlayer.currentTimeline
        val period = if (timeline.isEmpty) null else timeline.getUidOfPeriod(activePlayer.currentPeriodIndex)
        val origin = synchronized(lock) {
            configurationGeneration++
            resumeAfterConfiguration = false
            directOutputOpened = false
            awaitingReattach = true
            configurationOrigin
        }
        route.release()
        activePlayer.pause()
        stopForOutputChange(activePlayer)
        communicationMonitor?.setEnabled(false)
        publish(phase = if (introduction) UsbOutputPhase.APPLYING else UsbOutputPhase.AVAILABLE, source = source,
            decisionCode = if (introduction) DIRECT_USB_INTRODUCTION else FIXED_VOLUME_CONFIRMATION,
            deviceName = deviceName, failureOrigin = origin)
        if (period != null) pendingOutputConsent = OutputConsent(device, period, currentStatus().generation, introduction)
    }

    private fun resumeAfterDirectRebuild(activePlayer: ExoPlayer, generation: Long) {
        val resume = synchronized(lock) {
            if (!isGenerationCurrentLocked(generation)) return@synchronized false
            val requested = resumeAfterConfiguration
            resumeAfterConfiguration = false
            if (requested) internalResumeInProgress = true
            requested
        }
        if (resume) activePlayer.play()
    }

    /** Playback-thread delivery evidence belongs to the current period and output, not the retained session. */
    private fun publishDirectActiveIfPlaying() {
        val route = directRoute ?: return
        if (!route.streaming || currentMode() != UsbOutputMode.STRICT_BIT_PERFECT) return
        if (stateRepository.snapshot().phase == UsbOutputPhase.FAILED) return
        val activePlayer = player ?: return
        val timeline = activePlayer.currentTimeline
        val period = if (timeline.isEmpty) null else timeline.getUidOfPeriod(activePlayer.currentPeriodIndex)
        val playing = directSources.lastOrNull { it.delivering }
        // At a natural change Media3 and the delivered position pass the boundary a few milliseconds
        // apart, in either order. Either way one item hands over to the next without a gap (A1, #314).
        val delivering = playing != null && (playing.period == period || playing.followsPeriod == period ||
            directSources.any { it.followsToken === playing.token && it.period == period })
        val confirmedPlan = route.currentWirePlan
        val active = confirmedPlan != null && !interrupted && directOutputOpened && delivering &&
            activePlayer.playWhenReady && activePlayer.playbackState != Player.STATE_IDLE && activePlayer.playbackState != Player.STATE_ENDED
        publishDirect(
            if (active) UsbOutputPhase.ACTIVE else UsbOutputPhase.APPLYING,
            if (active) "direct_usb.active" else "direct_usb.configured_not_playing",
            plan = confirmedPlan,
        )
    }

    private fun publishDirect(
        phase: UsbOutputPhase, code: String, source: SourcePcmFormat? = sourceFormat,
        plan: StreamingPlan? = directRoute?.currentWirePlan,
    ) {
        publish(
            phase = phase,
            source = source,
            decisionCode = code,
            deviceName = directDeviceName,
            directDetails = plan?.let { DirectUsbDetails(wireSampleRateHz = it.sampleRateHz, wireBitDepth = it.bitResolution) },
        )
    }

    private fun enforceNeutralProcessing(player: ExoPlayer) {
        if (player.volume != 1f) player.volume = 1f
        if (player.skipSilenceEnabled) player.skipSilenceEnabled = false
        if (player.playbackParameters != PlaybackParameters.DEFAULT) {
            player.playbackParameters = PlaybackParameters.DEFAULT
        }
    }

    private fun ExoPlayer.hasNeutralProcessing(): Boolean =
        volume == 1f && !skipSilenceEnabled && playbackParameters == PlaybackParameters.DEFAULT

    private fun usbAudioOutputs(): List<AudioDeviceInfo> = runCatching {
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter(AudioDeviceInfo::isUsbAudioOutput)
            .sortedWith(compareBy(AudioDeviceInfo::getType, AudioDeviceInfo::getId))
    }.getOrDefault(emptyList())

    private fun publishSystem(volumeRestoreFailed: Boolean = false) {
        publish(
            phase = UsbOutputPhase.SYSTEM,
            decisionCode = when {
                volumeRestoreFailed -> SYSTEM_USB_VOLUME_NOT_RESTORED
                synchronized(lock) { trialUsingSystemOutput } -> TRIAL_SYSTEM_OUTPUT
                else -> SYSTEM_AUDIO_ROUTE
            },
            deviceName = if (volumeRestoreFailed) synchronized(lock) { directDeviceName } else null,
        )
    }

    private fun publish(
        phase: UsbOutputPhase,
        failure: UsbOutputFailure? = null,
        device: AudioDeviceInfo? = null,
        source: SourcePcmFormat? = null,
        sink: PlatformPcmFormat? = null,
        decisionCode: String,
        failureOrigin: UsbOutputFailureOrigin? = null,
        deviceName: String? = device?.displayName(),
        directDetails: DirectUsbDetails? = null,
    ) {
        val cleanup = mixerPreferences.snapshot()
        val status = synchronized(lock) {
            statusGeneration += 1
            UsbOutputStatus(
                mode = mode,
                phase = phase,
                failure = failure,
                deviceName = deviceName,
                hardwareIdentity = deviceName?.let { uniqueUsbHardwareIdentity() },
                sourceFormat = source?.toSummary(),
                sinkFormat = sink?.toSummary(),
                decisionCode = decisionCode,
                observedAtEpochMs = System.currentTimeMillis(),
                observedAtElapsedRealtimeMs = SystemClock.elapsedRealtime(),
                generation = statusGeneration,
                officialMixerApiSupport = officialMixerApiSupport,
                mixerCleanup = cleanup,
                failureOrigin = failureOrigin,
                directDetails = directDetails,
                directUsbAvailable = directRoute != null,
                playbackQuality = when {
                    decisionCode == TRIAL_SYSTEM_OUTPUT -> StrictUsbQuality.TRIAL_SYSTEM
                    mode == UsbOutputMode.STRICT_BIT_PERFECT && phase == UsbOutputPhase.ACTIVE -> sourceQuality()
                    else -> null
                },
            )
        }
        stateRepository.publish(status)
        val quality = status.playbackQuality
        if (quality != null && quality != reportedQuality && phase in setOf(UsbOutputPhase.SYSTEM, UsbOutputPhase.ACTIVE)) {
            reportedQuality = quality
            onNonStrictPlayback(quality)
        }
    }

    private fun effectiveModeLocked(): UsbOutputMode =
        if (trialUsingSystemOutput) UsbOutputMode.SYSTEM else mode

    private fun currentMode(): UsbOutputMode = synchronized(lock) { effectiveModeLocked() }

    private fun isCurrentHandoff(generation: Long, expected: Handoff): Boolean = synchronized(lock) {
        !closed && handoff == expected && configurationGeneration == generation
    }

    private fun isGenerationCurrent(generation: Long): Boolean = synchronized(lock) {
        isGenerationCurrentLocked(generation)
    }

    private fun isGenerationCurrentLocked(generation: Long): Boolean =
        !closed && effectiveModeLocked() == UsbOutputMode.STRICT_BIT_PERFECT && configurationGeneration == generation

    private fun isPlanCurrent(plan: StrictOutputPlan): Boolean = synchronized(lock) {
        isPlanCurrentLocked(plan)
    }

    private fun isPlanCurrentLocked(plan: StrictOutputPlan): Boolean =
        isGenerationCurrentLocked(plan.generation) && selectedPlanGeneration == plan.generation &&
            selectedDevice?.id == plan.device.id

    private fun clearMixerPreferenceOrFail(
        preference: MixerPreference,
        device: AudioDeviceInfo,
        sink: PlatformPcmFormat,
    ) {
        if (synchronized(mixerMutationLock) { mixerPreferences.clear(preference) }) return
        failClosed(
            failure = UsbOutputFailure.MIXER_CLEAR_FAILED,
            code = "strict_usb.mixer_clear_failed",
            device = device,
            sink = sink,
            attemptMixerCleanup = false,
        )
    }

    fun close() {
        val closingState = synchronized(lock) {
            if (closed) return
            val state = ClosingOutputState(mode, selectedDevice, selectedMixerFormat, selectedAudioAttributes)
            closed = true
            configurationGeneration += 1
            queuedReconfigureGeneration = null
            selectedPlanGeneration = NO_GENERATION
            selectedDevice = null
            selectedProfiles = null
            selectedMixerFormat = null
            selectedAudioAttributes = null
            resumeAfterConfiguration = false
            state
        }
        communicationMonitor?.close()
        pauseReleaseMonitor?.close()
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
        if (directRoute != null) runCatching { appContext.unregisterReceiver(usbAttachReceiver) }
        directRoute?.release()
        player?.removeListener(this)
        detachRoutingListener()
        synchronized(mixerMutationLock) { mixerPreferences.clearAll() }
        if (closingState.mode == UsbOutputMode.STRICT_BIT_PERFECT) {
            publish(
                phase = UsbOutputPhase.FAILED,
                failure = UsbOutputFailure.SERVICE_STOPPED,
                device = closingState.device,
                source = sourceFormat,
                sink = closingState.sink,
                decisionCode = "strict_usb.service_stopped",
                failureOrigin = UsbOutputFailureOrigin.SERVICE_STOP,
            )
        } else if (stateRepository.snapshot().phase == UsbOutputPhase.APPLYING) {
            publishSystem()
        }
        player = null
    }

    private fun detachRoutingListener() {
        val attachment = synchronized(lock) {
            val current = RoutingAttachment(currentAudioTrack, currentAudioOutput, currentRoutingListener)
            currentAudioTrack = null
            currentAudioTrackGeneration = NO_GENERATION
            currentAudioOutput = null
            currentRoutingListener = null
            current
        }
        releaseRoutingAttachment(attachment)
    }

    private fun releaseRoutingAttachment(attachment: RoutingAttachment?) {
        attachment ?: return
        runCatching { attachment.output?.mute() }
        val track = attachment.track ?: return
        val listener = attachment.listener ?: return
        runCatching { track.removeOnRoutingChangedListener(listener) }
    }

    private fun updateSource(item: MediaItem?) {
        val facts = TelemetryMediaItemExtras.read(item?.mediaMetadata?.extras)
        sourceFacts = facts
        sourceFormat = facts.toSourcePcmFormat()
    }

    private fun TelemetrySourceFacts.toSourcePcmFormat(): SourcePcmFormat? {
        val rate = sampleRateHz ?: return null
        val channels = channelCount ?: return null
        if (codecLabel == DSD_CODEC_LABEL) {
            return SourcePcmFormat(dsdOutputRate(rate, dsdConversion().rateMode), 24, channels)
        }
        val knownBits = bitDepth ?: 0
        return SourcePcmFormat(rate, knownBits, channels)
    }

    private fun AudioOutputProvider.OutputConfig.toPlatformFormat() = PlatformPcmFormat(
        sampleRateHz = sampleRate,
        encoding = encoding,
        channelMask = channelMask,
        channelCount = Integer.bitCount(channelMask),
    )

    private fun SourcePcmFormat.toSummary() = AudioFormatSummary(
        sampleRateHz = sampleRateHz,
        channelCount = channelCount,
        encoding = if (bitDepth == 0) "PCM" else "$bitDepth-bit source",
    )

    private fun PlatformPcmFormat.toSummary() = AudioFormatSummary(
        sampleRateHz = sampleRateHz,
        channelCount = channelCount,
        encoding = platformEncodingName(encoding),
    )

    private fun AudioDeviceInfo.displayName(): String = productName?.toString()?.takeIf(String::isNotBlank)
        ?: "USB audio ${id}"

    /**
     * Android does not expose a reliable AudioDeviceInfo-to-UsbDevice mapping. An exact identity
     * is therefore published only when one physical USB Audio Class device is present; multiple
     * candidates remain intentionally unverifiable instead of being matched by display name.
     */
    private fun uniqueUsbHardwareIdentity(): UsbHardwareIdentity? = runCatching {
        usbManager.deviceList.values
            .filter(UsbDevice::isUsbAudioDevice)
            .singleOrNull()
            ?.let { device ->
                val descriptorVersion = device.version.takeIf(String::isNotBlank) ?: return@runCatching null
                UsbHardwareIdentity(
                    vendorId = device.vendorId,
                    productId = device.productId,
                    descriptorVersion = descriptorVersion,
                )
            }
    }.getOrNull()

    internal companion object {
        const val PREFERENCES_NAME = USB_OUTPUT_PREFERENCES_NAME
        const val MODE_KEY = "mode"
        const val NO_GENERATION = -1L
        const val ROUTE_VERIFICATION_TIMEOUT_MS = 3_000L
    }
}

private data class ReconfigurationSchedule(
    val device: AudioDeviceInfo?,
    val sink: PlatformPcmFormat?,
    val generation: Long,
    val shouldPost: Boolean,
    val pausePlayer: Boolean,
)

private data class MixerPreference(
    val device: AudioDeviceInfo,
    val audioAttributes: AudioAttributes,
)

private data class StrictOutputPlan(
    val device: AudioDeviceInfo,
    val profiles: List<MixerProfile>,
    val source: SourcePcmFormat?,
    val generation: Long,
)

private data class StrictRoutePlan(
    val device: AudioDeviceInfo?,
    val mixerFormat: PlatformPcmFormat?,
    val audioAttributes: AudioAttributes?,
    val generation: Long,
)

private data class RoutingAttachment(
    val track: AudioTrack?,
    val output: StrictGatedAudioOutput?,
    val listener: AudioRouting.OnRoutingChangedListener?,
)

/**
 * One playlist item's PCM on the own output, as the route reports it. A reused output names the
 * source it continues ([followsToken], kept by token so finished sources do not chain up).
 */
private class DirectSource(val token: Any, val period: Any, val followsToken: Any?, val followsPeriod: Any?) {
    var delivering = false
    var delivered = false
}

private data class FailedOutputState(
    val device: AudioDeviceInfo?,
    val sink: PlatformPcmFormat?,
    val audioAttributes: AudioAttributes? = null,
    val directDeviceName: String? = null,
)

private data class ClosingOutputState(
    val mode: UsbOutputMode,
    val device: AudioDeviceInfo?,
    val sink: PlatformPcmFormat?,
    val audioAttributes: AudioAttributes?,
)

/** Retains every applied preference until Android confirms that it was cleared. */
internal class MixerPreferenceCleanupTracker<T>(
    private val clearPreference: (T) -> Result<Boolean>,
) {
    private val tracked = linkedSetOf<T>()
    private val cleanupExceptionTypes = mutableMapOf<T, Set<String>>()

    @Synchronized
    fun track(preference: T) {
        tracked += preference
    }

    /**
     * Applies [preference] and tracks it unless Android explicitly rejected it. A rejected request
     * leaves nothing behind, and clearing it could hit a preference another app holds on the same
     * device, which Android refuses. A request that threw may have applied, so it stays tracked.
     */
    @Synchronized
    fun request(preference: T, apply: () -> Result<Boolean>): Result<Boolean> {
        val result = runCatching { apply().getOrThrow() }
        if (result.getOrNull() != false) tracked += preference
        return result
    }

    @Synchronized
    fun clear(preference: T): Boolean {
        if (preference !in tracked) return true
        val result = try {
            clearPreference(preference)
        } catch (failure: Exception) {
            Result.failure(failure)
        }
        // Keep only the type; exception messages and stack traces can contain device identifiers.
        val failure = result.exceptionOrNull()
        if (failure == null) cleanupExceptionTypes.remove(preference)
        else cleanupExceptionTypes[preference] = cleanupExceptionTypes(failure)
        if (result.getOrNull() == true) tracked -= preference
        return result.getOrNull() == true
    }

    @Synchronized
    fun clearAll(): Boolean {
        tracked.toList().forEach(::clear)
        return tracked.isEmpty()
    }

    @Synchronized
    internal fun pendingCount(): Int = tracked.size

    @Synchronized
    fun snapshot(): MixerCleanupStatus = MixerCleanupStatus(
        pendingCount = tracked.size,
        exceptionTypes = cleanupExceptionTypes.values.flatten().toSet(),
    )
}

/** AudioManager wraps RemoteException; retain causes without traversing unbounded/cyclic chains. */
internal fun cleanupExceptionTypes(failure: Throwable): Set<String> {
    val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
    val types = linkedSetOf<String>()
    var current: Throwable? = failure
    repeat(8) {
        val cause = current ?: return types
        if (!seen.add(cause)) return types
        types += cause.javaClass.name
        current = cause.cause
    }
    return types
}

/** Blocks PCM until strict-route verification and closes again on pause or non-neutral volume. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class StrictGatedAudioOutput(
    private val delegateOutput: AudioOutput,
    private val onGatedPlay: () -> Unit = {},
    private val ignoreDuck: () -> Boolean = { false },
    private val onNonNeutralVolume: (Float) -> Unit = {},
) : ForwardingAudioOutput(delegateOutput) {
    private val gateLock = Any()
    private var gated = true
    private var requestedVolume = 1f
    private var playRequested = false
    private var routeProbeStarted = false
    private var invalidated = false

    init {
        delegateOutput.setVolume(0f)
    }

    override fun setVolume(volume: Float) {
        if (volume != 1f && ignoreDuck()) return
        var nonNeutralVolume = false
        synchronized(gateLock) {
            requestedVolume = volume
            if (volume != 1f) {
                invalidated = true
                gated = true
                routeProbeStarted = false
                // Closing the write gate is synchronous. The coordinator then pauses/stops the
                // player so Media3 can touch its position tracker on the renderer thread.
                runCatching { delegateOutput.setVolume(0f) }
                nonNeutralVolume = true
            } else {
                delegateOutput.setVolume(if (gated) 0f else volume)
            }
        }
        if (nonNeutralVolume) onNonNeutralVolume(volume)
    }

    override fun play() {
        var requestRouteReverification = false
        synchronized(gateLock) {
            playRequested = true
            // A first empty play lets AudioTrack establish its routed device. PCM writes remain
            // blocked until activate(), so this does not depend on volume scaling for silence.
            if (!gated || !routeProbeStarted) {
                delegateOutput.play()
                requestRouteReverification = gated && !invalidated
                routeProbeStarted = true
            }
        }
        if (requestRouteReverification) onGatedPlay()
    }

    override fun pause() {
        synchronized(gateLock) {
            gated = true
            playRequested = false
            routeProbeStarted = false
            delegateOutput.pause()
        }
    }

    override fun write(buffer: ByteBuffer, accessUnitCount: Int, presentationTimeUs: Long): Boolean =
        synchronized(gateLock) {
            if (gated) false else delegateOutput.write(buffer, accessUnitCount, presentationTimeUs)
        }

    // Media3 drains the previous output before opening a new one for the pending configuration.
    override fun canReuseAudioOutput(
        currentConfig: AudioOutputProvider.OutputConfig,
        newFormat: AudioOutputProvider.FormatConfig,
        newConfig: AudioOutputProvider.OutputConfig,
    ): Boolean = false

    fun isReadyForActivation(): Boolean = synchronized(gateLock) {
        !gated || (!invalidated && playRequested && routeProbeStarted)
    }

    fun activate(): Boolean = synchronized(gateLock) {
        if (!isReadyForActivation() || invalidated || requestedVolume != 1f) {
            return@synchronized false
        }
        try {
            delegateOutput.setVolume(requestedVolume)
            if (playRequested) delegateOutput.play()
            gated = false
            true
        } catch (_: Exception) {
            gated = true
            runCatching { delegateOutput.setVolume(0f) }
            false
        }
    }

    fun mute(keepRouteProbe: Boolean = false) {
        synchronized(gateLock) {
            gated = true
            // Renderer pause already clears this marker. A later play may have restored it before
            // the application receives transient focus loss, and gain must be able to verify it.
            if (!keepRouteProbe) routeProbeStarted = false
            // Do not call AudioOutput.pause() from the application listener thread. Media3 owns
            // the delegate's playback-thread state; the coordinator pauses the player separately.
            delegateOutput.setVolume(0f)
        }
    }
}

private fun AudioDeviceInfo.isUsbAudioOutput(): Boolean = isSink && type in USB_AUDIO_TYPES

internal fun UsbDevice.isUsbAudioDevice(): Boolean =
    deviceClass == UsbConstants.USB_CLASS_AUDIO ||
        (0 until interfaceCount).any { index ->
            getInterface(index).interfaceClass == UsbConstants.USB_CLASS_AUDIO
        }

private val USB_AUDIO_TYPES = setOf(
    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_ACCESSORY,
    AudioDeviceInfo.TYPE_USB_HEADSET,
)

internal fun platformEncodingName(encoding: Int): String = when (encoding) {
    android.media.AudioFormat.ENCODING_PCM_8BIT -> "PCM 8-bit"
    android.media.AudioFormat.ENCODING_PCM_16BIT -> "PCM 16-bit"
    android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM 24-bit"
    android.media.AudioFormat.ENCODING_PCM_32BIT -> "PCM 32-bit"
    android.media.AudioFormat.ENCODING_PCM_FLOAT -> "PCM float"
    else -> "encoding $encoding"
}

/** Initial route discovery may be pending, but loss of an already-active route must fail closed. */
internal fun strictRouteUnavailableFailure(phase: UsbOutputPhase): UsbOutputFailure? =
    UsbOutputFailure.ROUTE_UNAVAILABLE.takeIf { phase == UsbOutputPhase.ACTIVE }
