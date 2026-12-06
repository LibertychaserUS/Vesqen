package io.github.sumirenokai.vesqen.playback

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRouting
import android.media.AudioTrack
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.core.content.edit
import androidx.media3.common.Player
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import io.github.sumirenokai.vesqen.library.AudioTrack as LibraryTrack
import io.github.sumirenokai.vesqen.playback.DirectUsbReleaseResult.CLEANUP_FAILED
import io.github.sumirenokai.vesqen.playback.DirectUsbReleaseResult.RELEASED
import io.github.sumirenokai.vesqen.playback.DirectUsbReleaseResult.VOLUME_RESTORE_FAILED
import io.github.sumirenokai.vesqen.telemetry.TelemetryMediaItemExtras
import io.github.sumirenokai.vesqen.usb.plan.StreamingPlan
import io.github.sumirenokai.vesqen.usb.session.CleanupRecord
import io.github.sumirenokai.vesqen.usb.session.CleanupStep
import io.github.sumirenokai.vesqen.usb.session.TakeoverMarker
import io.github.sumirenokai.vesqen.usb.session.DirectUsbFailure
import io.github.sumirenokai.vesqen.usb.session.UsbDeviceIdentity
import io.github.sumirenokai.vesqen.usb.engine.UsbStream
import io.github.sumirenokai.vesqen.usb.engine.UsbStreamEngine
import io.github.sumirenokai.vesqen.usb.session.UsbStreamFactory
import io.github.sumirenokai.vesqen.usb.plan.UsbBusSpeed
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

/**
 * Drives the shipped state machine with a real ExoPlayer and a faked platform. Most tests call [UsbOutputCoordinator.getAudioOutput] and the output's play() where Media3's
 * audio sink would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [RoutableAudioTrackShadow::class, RoutingAudioManagerShadow::class])
@androidx.annotation.OptIn(UnstableApi::class)
class UsbOutputCoordinatorTest {
    private val context = RuntimeEnvironment.getApplication()
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val preferences = context.getSharedPreferences("usb_output_preferences", Context.MODE_PRIVATE)
    private val repository = UsbOutputStateRepository()
    private val published = mutableListOf<UsbOutputStatus>()
    private val reportedQualities = mutableListOf<StrictUsbQuality>()
    private val mixer = FakeMixerAdapter()
    // Stable in-memory sources keep asynchronous file-not-found errors out of lifecycle tests.
    private val realPlayer = ExoPlayer.Builder(context).setMediaSourceFactory(object : MediaSource.Factory {
        override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this
        override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this
        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun createMediaSource(item: MediaItem): MediaSource {
            val source = SilenceMediaSource(60_000_000).apply { updateMediaItem(item) }
            return object : WrappingMediaSource(source) {
                // Publish the concrete period immediately, before the playback thread prepares it.
                override fun getInitialTimeline() = SinglePeriodTimeline(60_000_000, true, false, false, null, item)
            }
        }
    }).build()
    private val playerCalls = mutableListOf<String>()
    /** Robolectric cannot play an item to its end, so a natural change sets the period Media3 would report. */
    private var playingPeriodIndex: Int? = null
    private var reportedPlaybackState: Int? = null
    private val player = recordingPlayer(
        realPlayer,
        playerCalls,
        periodIndex = { playingPeriodIndex },
        playbackState = { reportedPlaybackState },
    )
    private val dac = audioDevice(id = 11)
    private var strictAllowed = true
    private var ignoredDuckEvents = 0
    private lateinit var coordinator: UsbOutputCoordinator
    private var sleepTimer: PlaybackSleepTimer? = null

    private fun start(
        modifyAudioSettingsGranted: Boolean = true,
        usbHost: Boolean = true,
        direct: DirectUsbRoute? = null,
        rendererChecksDirectBoundaries: Boolean = false,
    ) {
        if (modifyAudioSettingsGranted) {
            shadowOf(context).grantPermissions(Manifest.permission.MODIFY_AUDIO_SETTINGS)
        }
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_USB_HOST, usbHost)
        repository.addListener { published += it }
        coordinator = UsbOutputCoordinator(
            context = context,
            stateRepository = repository,
            mixerAdapter = mixer,
            strictOutputAllowed = { strictAllowed },
            directRoute = direct,
            rendererChecksDirectBoundaries = rendererChecksDirectBoundaries,
            onNonStrictPlayback = { reportedQualities += it },
            onPlayerStopping = { sleepTimer?.onPlayerStopping(it) },
            onDuckIgnored = { ignoredDuckEvents++ },
        )
        coordinator.attachPlayer(player)
    }

    @After
    fun tearDown() {
        sleepTimer?.close()
        if (::coordinator.isInitialized) coordinator.close()
        realPlayer.release()
        RoutableAudioTrackShadow.accepted = true
        RoutableAudioTrackShadow.rejectCoordinatorListener = false
    }

    @Test
    fun `same format tracks have independently verified official outputs`() {
        val audio = Files.createTempDirectory("official-usb-wav")
        fun wav(id: String, sample: Int, frames: Int): MediaItem {
            val file = audio.resolve("$id.wav").toFile()
            file.writeBytes(PcmFiles.wavBytes(IntArray(frames * 2) { sample }, 48_000, 16, 2))
            return mediaItem(mediaId = id).buildUpon().setUri(Uri.fromFile(file)).build()
        }
        val first = wav("first", 0x1111, frames = 9_600)
        val second = wav("second", 0x2222, frames = 96_000)
        val verifiedTrack = AtomicReference<String>()
        data class Write(val sample: Int, val output: AudioTrack, val verifiedTrack: String?, val outputCount: Int)
        val outputs = CopyOnWriteArrayList<StrictGatedAudioOutput>()
        val writes = CopyOnWriteArrayList<Write>()
        val recorder = ShadowAudioTrack.OnAudioDataWrittenListener { output, bytes, _ ->
            val sample = bytes.firstOrNull()?.toInt()
            if (sample == 0x11 || sample == 0x22) writes += Write(sample, output, verifiedTrack.get(), outputs.size)
        }
        val main = shadowOf(Looper.getMainLooper())
        shadowOf(context).grantPermissions(Manifest.permission.MODIFY_AUDIO_SETTINGS)
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_USB_HOST, true)
        connectDacWithMixer()
        ShadowAudioTrack.setRoutedDevice(dac)
        coordinator = UsbOutputCoordinator(context, repository, mixerAdapter = mixer)
        val startedProbes = mutableSetOf<StrictGatedAudioOutput>()
        val provider = object : ForwardingAudioOutputProvider(coordinator) {
            override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput =
                super.getAudioOutput(config).also { if (it is StrictGatedAudioOutput) outputs += it }
        }
        val renderer = VesqenAudioRenderersFactory(
            context,
            provider,
            onPlatformSinkConfigured = coordinator::onPlatformSinkConfigured,
        )
        val playback = ExoPlayer.Builder(context, renderer).build()
        mixer.onPreferredReadback = {
            // Readback on the application thread comes from the routed-device check, before unmute.
            if (Looper.myLooper() == Looper.getMainLooper()) {
                verifiedTrack.set(playback.currentMediaItem?.mediaId)
            }
        }
        fun runUntil(drainMain: Boolean = true, done: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(if (drainMain) 5 else 1)
            val rendererAdvanceLimit = android.os.SystemClock.elapsedRealtime() + 350
            while (!done() && System.nanoTime() < deadline) {
                if (drainMain) {
                    main.idleFor(Duration.ofMillis(5))
                    if (status().decisionCode == "strict_usb.waiting_for_output_play") {
                        val probe = outputs.lastOrNull()
                        // Robolectric needs an explicit play probe to model this routed AudioTrack.
                        if (probe != null && startedProbes.add(probe)) {
                            Handler(playback.playbackLooper).post(probe::play)
                        }
                    }
                } else if (android.os.SystemClock.elapsedRealtime() < rendererAdvanceLimit) {
                    ShadowSystemClock.advanceBy(Duration.ofMillis(5))
                }
                Thread.sleep(3)
            }
        }
        ShadowAudioTrack.addAudioDataListener(recorder)
        try {
            coordinator.attachPlayer(playback)
            playback.setMediaItems(listOf(first, second))
            idle()
            coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
            idle()
            playback.prepare()
            playback.play()
            runUntil { writes.any { it.sample == 0x11 } }
            val firstWrite = checkNotNull(writes.firstOrNull { it.sample == 0x11 }) {
                "first track wrote no PCM (current status: ${status()})"
            }
            // The playback thread can configure another output before the app observes this write.
            runUntil(drainMain = false) { outputs.size > firstWrite.outputCount || writes.any { it.sample == 0x22 } }
            runUntil { writes.any { it.sample == 0x22 } }
            val secondWrite = writes.firstOrNull { it.sample == 0x22 }
            assertNotNull("second track wrote PCM (current status: ${status()})", secondWrite)
            assertNotSame("same-format PCM from both tracks shared an official AudioTrack", firstWrite.output, secondWrite?.output)
            assertTrue("each PCM write followed its track check", writes.all {
                it.verifiedTrack == if (it.sample == 0x11) "first" else "second"
            })
        } finally {
            ShadowAudioTrack.removeAudioDataListener(recorder)
            coordinator.close()
            playback.release()
            ShadowAudioTrack.setRoutedDevice(null)
            audio.toFile().deleteRecursively()
        }
    }

    @Test
    fun `startup recovers the device before restoring a system playback queue`() {
        direct.recoveryPending = true
        direct.deferRecovery = true
        start(direct = direct)
        loadTrack()
        player.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.recovering")
        assertFalse("prepare" in playerCalls)
        direct.recoveryPending = false
        checkNotNull(direct.pendingRecovery)(DirectUsbRecoveryResult())
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `a pause while startup recovery waits cancels automatic playback`() {
        direct.recoveryPending = true
        direct.deferRecovery = true
        start(direct = direct)
        loadTrack()
        player.play()
        player.pause()
        direct.recoveryPending = false
        checkNotNull(direct.pendingRecovery)(DirectUsbRecoveryResult())
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `a recovery result cannot rebuild a closed playback service`() {
        direct.recoveryPending = true
        direct.deferRecovery = true
        start(direct = direct)
        val done = checkNotNull(direct.pendingRecovery)
        coordinator.close()
        playerCalls.clear()
        done(DirectUsbRecoveryResult())
        idle()
        assertFalse("prepare" in playerCalls || "play" in playerCalls)
    }

    @Test
    fun `Play during startup recovery allows its outstanding permission request`() {
        direct.recoveryPending = true
        direct.deferRecovery = true
        start(direct = direct)
        loadTrack()
        player.play()
        idle()
        val startup = checkNotNull(direct.pendingRecovery)
        direct.deferPermission = true
        startup(DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.permission_required"))

        assertEquals(listOf("requestPermission"), direct.calls.filter { it == "requestPermission" })
        assertTrue(status().systemOutputBlocked)
        assertFalse(coordinator.getAudioOutput(outputConfig()).write(pcm(), 1, 0))
        checkNotNull(direct.pendingPermission)(true)
        direct.recoveryPending = false
        checkNotNull(direct.pendingRecovery)(DirectUsbRecoveryResult())
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `startup recovery reports missing permission without opening a dialog`() {
        direct.recoveryPending = true
        direct.recoveryResult = DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.permission_required")
        start(direct = direct)
        idle()
        assertStatus(UsbOutputPhase.FAILED, "direct_usb.permission_required")
        assertFalse("requestPermission" in direct.calls)
    }

    @Test
    fun `unplug during the recovery dialog completes the requested system handoff`() {
        direct.recoveryPending = true
        direct.recoveryResult = DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.permission_required")
        start(direct = direct)
        direct.beforePermissionResult = {
            direct.recoveryPending = false
            direct.recoveryResult = DirectUsbRecoveryResult()
        }
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertEquals(1, direct.calls.count { it == "requestPermission" })
    }

    @Test
    fun `an unplugged DAC can dismiss its permission dialog without stranding system mode`() {
        direct.recoveryPending = true
        direct.recoveryResult = DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.permission_required")
        start(direct = direct)
        direct.beforePermissionResult = {
            direct.permissionGranted = false
            direct.recoveryPending = false
            direct.recoveryResult = DirectUsbRecoveryResult()
        }
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `denying recovery cancels a Play even when a later mode selection can recover`() {
        direct.recoveryPending = true
        direct.recoveryResult = DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.permission_required")
        start(direct = direct)
        loadTrack()
        direct.permissionGranted = false
        player.play()
        idle()
        assertStatus(UsbOutputPhase.FAILED, "direct_usb.permission_denied")
        direct.recoveryResult = DirectUsbRecoveryResult()
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `a grant followed by another permission failure cannot ask twice`() {
        direct.recoveryPending = true
        direct.recoveryResult = DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.permission_required")
        start(direct = direct)
        direct.beforePermissionResult = {
            if (direct.calls.count { it == "requestPermission" } > 1) direct.permissionGranted = false
        }
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        assertStatus(UsbOutputPhase.FAILED, "direct_usb.permission_required")
        assertEquals(1, direct.calls.count { it == "requestPermission" })
    }

    @Test
    fun `startup recovery is completed before the official mixer can be requested`() {
        connectDacWithMixer()
        direct.recoveryPending = true
        direct.deferRecovery = true
        start(direct = direct)
        loadTrack()
        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
        player.play()
        idle()
        assertFalse(mixer.calls.any { it.startsWith("setPreferred") })
        direct.recoveryPending = false
        checkNotNull(direct.pendingRecovery)(DirectUsbRecoveryResult())
        idle()
        assertEquals(UsbOutputMode.STRICT_BIT_PERFECT, status().mode)
        assertTrue(status().phase != UsbOutputPhase.FAILED)
    }

    @Test
    fun `the noisy broadcast caused by claiming the DAC does not pause direct playback`() {
        reachDirectActive()
        context.sendBroadcast(Intent(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        idle()
        assertTrue(player.playWhenReady)
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
    }

    @Test
    fun `a current session permission failure stops playback and revokes ACTIVE`() {
        reachDirectActive()
        checkNotNull(direct.listener).onFailed(DirectUsbFailure(DirectUsbFailure.Reason.USB_PERMISSION_REVOKED, "revoked"))
        idle()
        assertStatus(UsbOutputPhase.FAILED, "direct_usb.usb_permission_revoked")
        assertFalse(player.playWhenReady)
        assertTrue("release" in direct.calls)
    }

    @Test
    fun `temporary focus loss gives back the DAC and waits through returning Android routes`() {
        reachDirectActive()
        direct.deferTakeover = true
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        assertEquals(1, direct.calls.count { it == "release" })
        val done = checkNotNull(direct.pendingRelease)
        shadowOf(audioManager).addOutputDevice(audioDevice(id = 12), true)
        idle()
        done(RELEASED)
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.interrupted")
        assertEquals(0, direct.calls.count { it == "takeOver" })

        direct.deferTakeover = false
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertEquals(1, direct.calls.count { it == "takeOver" })
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `focus returning before release cannot start another takeover early`() {
        reachDirectActive()
        direct.deferTakeover = true
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertEquals(0, direct.calls.count { it == "takeOver" })
        direct.deferTakeover = false
        checkNotNull(direct.pendingRelease)(RELEASED)
        idle()
        assertEquals(1, direct.calls.count { it == "takeOver" })
    }

    @Test
    fun `a call and focus loss must both finish before the DAC is reclaimed`() {
        reachDirectActive()
        coordinator.onCommunicationChanged(true)
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        coordinator.onCommunicationChanged(false)
        idle()
        assertEquals(0, direct.calls.count { it == "takeOver" })
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertEquals(1, direct.calls.count { it == "takeOver" })
    }

    @Test
    fun `pausing during a call cancels the automatic return and late routes cannot revive it`() {
        reachDirectActive()
        coordinator.onCommunicationChanged(true)
        player.pause()
        coordinator.onCommunicationChanged(false)
        shadowOf(audioManager).addOutputDevice(audioDevice(id = 12), true)
        idle()
        assertFalse(player.playWhenReady)
        assertEquals(0, direct.calls.count { it == "takeOver" })
    }

    @Test
    fun `switching to system during a call cancels the pending strict resume`() {
        reachDirectActive()
        coordinator.onCommunicationChanged(true)
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        coordinator.onCommunicationChanged(false)
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertFalse(player.playWhenReady)
        assertEquals(0, direct.calls.count { it == "takeOver" })
    }

    @Test
    fun `a mode change while the DAC is returning cannot play through the speaker during a call`() {
        reachDirectActive()
        direct.deferTakeover = true
        coordinator.onCommunicationChanged(true)
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        checkNotNull(direct.pendingRelease)(RELEASED)
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `stopping during a call cancels resume even if a route comes back`() {
        reachDirectActive()
        coordinator.onCommunicationChanged(true)
        player.stop()
        shadowOf(audioManager).addOutputDevice(audioDevice(id = 12), true)
        idle()
        coordinator.onCommunicationChanged(false)
        idle()
        assertFalse("takeOver" in direct.calls)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `a call after stop does not resume a retained USB session`() {
        reachDirectActive()
        player.stop()
        idle()
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertTrue(player.playWhenReady)
        assertFalse("release" in direct.calls)

        direct.deferTakeover = true
        coordinator.onCommunicationChanged(true)
        coordinator.onCommunicationChanged(false)
        idle()
        direct.deferTakeover = false
        checkNotNull(direct.pendingRelease)(RELEASED)
        idle()
        assertFalse("Unexpected takeover after stop: ${direct.calls}", "takeOver" in direct.calls)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `focus gain after a non USB error does not resume a retained session`() {
        reachDirectActive()
        reportedPlaybackState = Player.STATE_IDLE
        coordinator.onPlayerError(androidx.media3.common.PlaybackException(
            "source error", null, androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        idle()
        assertTrue(player.playWhenReady)
        assertFalse("release" in direct.calls)

        direct.deferTakeover = true
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        direct.deferTakeover = false
        checkNotNull(direct.pendingRelease)(RELEASED)
        idle()
        assertFalse("takeOver" in direct.calls)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `a synchronous release failure during a call remains visible`() {
        reachDirectActive()
        direct.recoveryPending = true
        coordinator.onCommunicationChanged(true)
        idle()
        assertStatus(UsbOutputPhase.FAILED, "direct_usb.usb_transfer_failed")
    }

    @Test
    fun `permanent focus loss cancels the outstanding Play in a delayed takeover`() {
        beginHostOnlyTakeover()
        val stale = checkNotNull(direct.pendingTakeover)
        direct.calls.clear()
        coordinator.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        direct.deferTakeover = false
        checkNotNull(direct.pendingRelease)(RELEASED)
        stale(null)
        idle()
        assertFalse("takeOver" in direct.calls)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `closing the service during a call cancels callbacks that would resume playback`() {
        reachDirectActive()
        coordinator.onCommunicationChanged(true)
        coordinator.close()
        playerCalls.clear()
        coordinator.onCommunicationChanged(false)
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertFalse("prepare" in playerCalls || "play" in playerCalls)
    }

    @Test
    fun `an existing communication mode blocks takeover until it returns to normal`() {
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        connect(dac)
        start(direct = direct)
        loadTrack()
        requestStrict()
        player.play()
        idle()
        assertFalse("takeOver" in direct.calls)
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.interrupted")
        audioManager.mode = AudioManager.MODE_NORMAL
        idle()
        assertTrue("takeOver" in direct.calls)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `permanent focus loss releases the DAC without automatic playback`() {
        reachDirectActive()
        player.pause()
        idle()
        coordinator.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        idle()
        assertTrue("release" in direct.calls)
        assertFalse(player.playWhenReady)
        assertFalse("takeOver" in direct.calls)
    }

    @Test
    fun `a real Media3 permanent loss returns the device and a route notification cannot resume it`() {
        player.setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true,
        )
        reachDirectActive()
        drainPlaybackCommands()
        val focus = checkNotNull(shadowOf(audioManager).lastAudioFocusRequest)
        focus.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        drainPlaybackCommands()
        shadowOf(audioManager).addOutputDevice(audioDevice(id = 12), true)
        drainPlaybackCommands()
        assertTrue("release" in direct.calls)
        assertFalse("takeOver" in direct.calls)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `clearing the queue during an interruption cancels resume for the next queue`() {
        reachDirectActive()
        coordinator.onCommunicationChanged(true)
        player.clearMediaItems()
        player.setMediaItem(mediaItem(mediaId = "replacement"))
        idle()
        coordinator.onCommunicationChanged(false)
        idle()
        assertFalse("takeOver" in direct.calls)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `a real Media3 transient focus callback keeps its focus request until gain`() {
        realPlayer.setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true,
        )
        reachDirectActive()
        drainPlaybackCommands()
        val focus = checkNotNull(shadowOf(audioManager).lastAudioFocusRequest)
        // Media3 reuses the platform request after the initial stop/prepare handoff. Reset only
        // the shadow's observation so an abandonment during this interruption can be detected.
        ReflectionHelpers.setField(shadowOf(audioManager), "lastAbandonedAudioFocusRequest", null)
        focus.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        drainPlaybackCommands()
        assertTrue("release" in direct.calls)
        assertFalse("stop" in playerCalls)
        assertNull(shadowOf(audioManager).lastAbandonedAudioFocusRequest)
        focus.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        drainPlaybackCommands()
        assertTrue("takeOver" in direct.calls)
    }

    private fun drainPlaybackCommands() {
        val done = java.util.concurrent.CountDownLatch(1)
        Handler(realPlayer.playbackLooper).post { done.countDown() }
        assertTrue(done.await(2, TimeUnit.SECONDS))
        idle()
    }

    // System output

    @Test
    fun `system mode returns the provider output and leaves the mixer alone`() {
        start()

        val output = coordinator.getAudioOutput(outputConfig())

        assertFalse(output is StrictGatedAudioOutput)
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertTrue(mixer.calls.isEmpty())
    }

    @Test
    fun `system mode ignores processing changes`() {
        start()

        player.volume = 0.5f
        player.playbackParameters = PlaybackParameters(2f)
        idle()

        assertEquals(UsbOutputPhase.SYSTEM, status().phase)
    }

    // Reaching ACTIVE

    @Test
    fun `strict output becomes active only after mixer readback route and output play agree`() {
        connectDacWithMixer()
        start()
        loadTrack()

        requestStrict()
        assertStatus(UsbOutputPhase.AVAILABLE, "strict_usb.bit_perfect_available")
        // Capability inspection while paused must not prepare a live output.
        assertTrue(playerCalls.isEmpty())
        assertEquals(listOf("profiles(11)"), mixer.calls)

        player.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.rebuilding_audio_track")
        assertEquals(
            listOf("play", "pause", "pause", "setPreferredAudioDevice(11)", "stop", "prepare"),
            playerCalls,
        )

        val output = strictOutput()
        idle()
        assertTrue(mixer.calls.containsAll(listOf("setPreferred(11)", "isPreferred(11)")))
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.mixer_applied_waiting_for_route")
        assertTrue(realPlayer.playWhenReady)
        assertFalse(output.write(pcm(), 1, 0))

        ShadowAudioTrack.setRoutedDevice(dac)
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.waiting_for_output_play")
        assertFalse(output.write(pcm(), 1, 0))

        output.play()
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "strict_usb.active")
        assertTrue(output.write(pcm(), 1, 0))
        assertEquals("PCM 16-bit", status().sinkFormat?.encoding)
        assertEquals(48_000, status().sourceFormat?.sampleRateHz)
        assertEquals(35, status().officialMixerApiSupport?.apiLevel)
        assertEquals(UsbOutputMode.STRICT_BIT_PERFECT.name, preferences.getString(MODE_KEY, null))
    }

    @Test
    fun `official strict output drops a Play that the rebuilt item cannot use`() {
        connectDacWithMixer()
        start()
        loadTrack()
        requestStrict()
        player.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.rebuilding_audio_track")
        // #344: an item no renderer can play never asks for the output that would resume this Play.
        assertTrue(coordinator.holdsPlaybackForOutput())

        coordinator.dropHeldPlayback()
        idle()

        assertFalse(coordinator.holdsPlaybackForOutput())
        assertStatus(UsbOutputPhase.AVAILABLE, "strict_usb.bit_perfect_available")
        assertFalse(realPlayer.playWhenReady)
    }

    @Test
    fun `a Play the official output has resumed is not held`() {
        connectDacWithMixer()
        start()
        loadTrack()
        requestStrict()
        player.play()
        idle()

        strictOutput()
        idle()

        assertTrue(realPlayer.playWhenReady)
        assertFalse(coordinator.holdsPlaybackForOutput())
        coordinator.dropHeldPlayback()
        idle()
        assertTrue("dropHeldPlayback must leave a resumed Play alone", realPlayer.playWhenReady)
    }

    @Test
    fun `a Play waiting for USB permission is not held as an official rebuild`() {
        connect(dac)
        start(direct = direct)
        loadTrack()
        direct.inspection = DirectUsbInspection.PermissionNeeded("JBL Flip 7")
        direct.deferPermission = true
        requestStrict()
        player.play()
        idle()

        assertTrue("requestPermission" in direct.calls)
        assertFalse(coordinator.holdsPlaybackForOutput())
    }

    @Test
    fun `the first device with a matching bit perfect mixer is selected`() {
        connect(audioDevice(id = 5))
        connectDacWithMixer()
        start()
        loadTrack()

        requestStrict()
        player.play()
        idle()

        assertEquals(listOf("profiles(5)", "profiles(11)"), mixer.calls.distinct())
        assertTrue("setPreferredAudioDevice(11)" in playerCalls)
    }

    @Test
    fun `entering strict mode resets processing to neutral`() {
        connectDacWithMixer()
        start()
        loadTrack()
        player.volume = 0.5f
        player.playbackParameters = PlaybackParameters(1.5f)
        player.skipSilenceEnabled = true

        requestStrict()

        assertEquals(1f, player.volume)
        assertEquals(PlaybackParameters.DEFAULT, player.playbackParameters)
        assertFalse(player.skipSilenceEnabled)
        assertStatus(UsbOutputPhase.AVAILABLE, "strict_usb.bit_perfect_available")
    }

    // Failing closed before an output exists

    @Test
    fun `a missing usb device fails closed and stops the player`() {
        start()
        loadTrack()

        requestStrict()

        assertFailed(
            UsbOutputFailure.NO_USB_AUDIO_DEVICE,
            "strict_usb.no_usb_audio_device",
            UsbOutputFailureOrigin.USER_MODE_CHANGE,
        )
        assertEquals(listOf("pause", "stop", "setPreferredAudioDevice(null)"), playerCalls)
    }

    @Test
    fun `a stored strict mode inspects capability at service start without preparing an output`() {
        preferences.edit { putString(MODE_KEY, UsbOutputMode.STRICT_BIT_PERFECT.name) }
        connectDacWithMixer()
        realPlayer.setMediaItem(mediaItem())

        start()
        idle()

        assertStatus(UsbOutputPhase.AVAILABLE, "strict_usb.bit_perfect_available")
        assertTrue(playerCalls.isEmpty())
        assertEquals(listOf("profiles(11)"), mixer.calls)
    }

    @Test
    fun `a service start failure keeps its origin so it is not presented as a user failure`() {
        preferences.edit { putString(MODE_KEY, UsbOutputMode.STRICT_BIT_PERFECT.name) }
        realPlayer.setMediaItem(mediaItem())

        start()
        idle()

        assertFailed(
            UsbOutputFailure.NO_USB_AUDIO_DEVICE,
            "strict_usb.no_usb_audio_device",
            UsbOutputFailureOrigin.SERVICE_START,
        )
    }

    @Test
    fun `a denied audio settings permission fails closed`() {
        connectDacWithMixer()
        start(modifyAudioSettingsGranted = false)
        loadTrack()

        requestStrict()

        assertFailed(UsbOutputFailure.MODIFY_AUDIO_SETTINGS_DENIED, "strict_usb.modify_audio_settings_denied")
        assertTrue(mixer.calls.isEmpty())
    }

    @Test
    fun `a phone without usb host fails closed`() {
        connectDacWithMixer()
        start(usbHost = false)
        loadTrack()

        requestStrict()

        assertFailed(UsbOutputFailure.USB_HOST_UNAVAILABLE, "strict_usb.usb_host_unavailable")
        assertTrue(mixer.calls.isEmpty())
    }

    @Test
    fun `an unknown source format fails closed`() {
        connectDacWithMixer()
        start()
        player.setMediaItem(MediaItem.fromUri("file:///nonexistent/unknown.flac"))
        idle()

        requestStrict()

        assertFailed(UsbOutputFailure.SOURCE_FORMAT_UNKNOWN, "strict_usb.source_format_unknown")
        assertTrue(mixer.calls.isEmpty())
    }

    @Test
    fun `an unsupported source depth fails closed`() {
        connectDacWithMixer()
        start()
        loadTrack(bitDepth = 20)

        requestStrict()

        assertFailed(UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED, "strict_usb.source_format_unsupported")
        assertTrue(mixer.calls.isEmpty())
    }

    @Test
    fun `an ended trial fails closed before the mixer is queried`() {
        connectDacWithMixer()
        strictAllowed = false
        preferences.edit().putBoolean(PAUSE_WHEN_NOT_STRICT, true).commit()
        start()
        loadTrack()

        requestStrict()

        assertFailed(UsbOutputFailure.TRIAL_ENDED, "strict_usb.trial_ended")
        assertTrue(mixer.calls.isEmpty())
    }

    @Test
    fun `a failed mixer query is reported separately from a missing mixer`() {
        connect(dac)
        mixer.profiles[dac.id] = Result.failure(IllegalStateException("private"))
        start()
        loadTrack()

        requestStrict()

        assertFailed(UsbOutputFailure.MIXER_QUERY_FAILED, "strict_usb.mixer_query_failed")
    }

    @Test
    fun `a phone offering no bit perfect mixer names the phone as the cause`() {
        connect(dac)
        mixer.profiles[dac.id] = Result.success(listOf(MIXER_48K_16.copy(bitPerfect = false)))
        start()
        loadTrack()

        requestStrict()

        assertFailed(UsbOutputFailure.NO_MATCHING_MIXER_ATTRIBUTE, NO_BIT_PERFECT_MIXER_CODE)
    }

    @Test
    fun `a bit perfect mixer in another format does not match`() {
        connectDacWithMixer()
        start()
        loadTrack(sampleRateHz = 96_000)

        requestStrict()

        assertFailed(UsbOutputFailure.NO_MATCHING_MIXER_ATTRIBUTE, "strict_usb.no_matching_mixer_attribute")
    }

    // Failing closed while creating the output

    @Test
    fun `an output in a format other than the mixer fails closed before the mixer is changed`() {
        prepareStrictPlan()

        val output = strictOutput(outputConfig(sampleRateHz = 44_100))

        assertFailed(UsbOutputFailure.AUDIO_TRACK_FORMAT_MISMATCH, "strict_usb.audio_track_format_mismatch")
        assertFalse(mixer.calls.any { it.startsWith("setPreferred") })
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `a mixer request android rejected fails closed without clearing another app's preference`() {
        prepareStrictPlan()
        mixer.setResult = Result.success(false)

        val output = strictOutput()

        assertFailed(UsbOutputFailure.MIXER_REQUEST_REJECTED, "strict_usb.mixer_request_rejected")
        assertFalse(mixer.calls.any { it.startsWith("clearPreferred") })
        assertEquals(0, status().mixerCleanup.pendingCount)
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `a mixer request that threw is cleared because it may have applied`() {
        prepareStrictPlan()
        mixer.setResult = Result.failure(IllegalStateException("private"))

        val output = strictOutput()

        assertFailed(UsbOutputFailure.MIXER_REQUEST_REJECTED, "strict_usb.mixer_request_failed")
        assertTrue("clearPreferred(11)" in mixer.calls)
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `a mixer readback mismatch fails closed and clears the request`() {
        prepareStrictPlan()
        mixer.readbackMatches = false

        val output = strictOutput()

        assertFailed(UsbOutputFailure.MIXER_READBACK_MISMATCH, "strict_usb.mixer_readback_mismatch")
        assertTrue("clearPreferred(11)" in mixer.calls)
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `a rejected preferred device fails closed`() {
        prepareStrictPlan()
        RoutableAudioTrackShadow.accepted = false

        val output = strictOutput()

        assertFailed(UsbOutputFailure.PREFERRED_DEVICE_REJECTED, "strict_usb.preferred_device_rejected")
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `a routing listener that cannot be registered fails closed`() {
        prepareStrictPlan()
        RoutableAudioTrackShadow.rejectCoordinatorListener = true

        val output = strictOutput()

        assertFailed(UsbOutputFailure.PLATFORM_ERROR, "strict_usb.routing_listener_registration_failed")
        assertEquals("clearPreferred(11)", mixer.calls.last())
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `an output that cannot be created fails closed and clears the mixer`() {
        prepareStrictPlan()

        assertThrows(Exception::class.java) {
            coordinator.getAudioOutput(outputConfig(bufferSizeBytes = 0))
        }

        assertFailed(UsbOutputFailure.PLATFORM_ERROR, "strict_usb.audio_output_creation_failed")
        assertEquals("clearPreferred(11)", mixer.calls.last())
    }

    @Test
    fun `a pending output that cannot be created fails closed`() {
        connectDacWithMixer()
        start()
        loadTrack()
        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)

        assertThrows(Exception::class.java) {
            coordinator.getAudioOutput(outputConfig(bufferSizeBytes = 0))
        }

        assertFailed(UsbOutputFailure.PLATFORM_ERROR, "strict_usb.pending_audio_output_creation_failed")
    }

    @Test
    fun `a failure keeps its reason when its muted output cannot be created`() {
        prepareStrictPlan()
        mixer.setResult = Result.success(false)

        assertThrows(Exception::class.java) {
            coordinator.getAudioOutput(outputConfig(bufferSizeBytes = 0))
        }

        assertFailed(UsbOutputFailure.MIXER_REQUEST_REJECTED, "strict_usb.mixer_request_rejected")
    }

    @Test
    fun `an output without a plan stays gated and leaves the mixer alone`() {
        connectDacWithMixer()
        start()
        loadTrack()
        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)

        val output = strictOutput()

        assertFalse(output.write(pcm(), 1, 0))
        assertTrue(mixer.calls.isEmpty())
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
    }

    // Route verification

    @Test
    fun `an output routed to another device fails closed`() {
        prepareStrictPlan()
        val output = strictOutput()
        idle()

        ShadowAudioTrack.setRoutedDevice(audioDevice(id = 99))
        idle()

        assertFailed(UsbOutputFailure.ROUTE_MISMATCH, "strict_usb.route_mismatch")
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `a route that never appears fails closed after the verification timeout`() {
        prepareStrictPlan()
        strictOutput()
        idle()

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_999))
        assertEquals(UsbOutputPhase.APPLYING, status().phase)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
        assertFailed(UsbOutputFailure.ROUTE_UNAVAILABLE, "strict_usb.route_unavailable")
    }

    @Test
    fun `losing the route while active fails closed as a route change`() {
        val output = reachActive()

        ShadowAudioTrack.setRoutedDevice(null)
        idle()

        assertFailedAfterActive(
            UsbOutputFailure.ROUTE_UNAVAILABLE,
            "strict_usb.route_unavailable",
            UsbOutputFailureOrigin.ROUTE_CHANGE,
        )
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `a route moving to another device while active fails closed as a route change`() {
        val output = reachActive()

        ShadowAudioTrack.setRoutedDevice(audioDevice(id = 99))
        idle()

        assertFailedAfterActive(
            UsbOutputFailure.ROUTE_MISMATCH,
            "strict_usb.route_mismatch",
            UsbOutputFailureOrigin.ROUTE_CHANGE,
        )
        assertFalse(output.write(pcm(), 1, 0))
    }

    // Pausing and reopening the gate

    @Test
    fun `pausing a lossy official track revokes active and closes the gate`() {
        val output = reachActive(mediaItem(mimeType = "audio/mpeg"))
        assertEquals(StrictUsbQuality.LOSSY_SOURCE, status().playbackQuality)
        player.pause()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.configured_not_playing")
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `focus loss and queue end close the official gate on a lossy track`() {
        val output = reachActive(mediaItem(mimeType = "audio/mpeg"))
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.configured_not_playing")
        assertFalse(output.write(pcm(), 1, 0))
        output.pause()
        output.play()
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "strict_usb.active")

        reportedPlaybackState = Player.STATE_ENDED
        coordinator.onPlaybackStateChanged(Player.STATE_ENDED)
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.configured_not_playing")
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `stopping strict official playback closes the gate even when play is still requested`() {
        val output = reachActive()

        player.stop()
        idle()

        assertTrue(player.playWhenReady)
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.configured_not_playing")
        assertFalse(output.write(pcm(), 1, 0))

        output.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.configured_not_playing")
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `a route callback that sees the end of playback before the state callback closes the gate`() {
        val output = reachActive()

        // Make the terminal state visible before delivering its listener callback.
        reportedPlaybackState = Player.STATE_ENDED
        ShadowAudioTrack.setRoutedDevice(null)
        ShadowAudioTrack.setRoutedDevice(dac)
        idle()

        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.configured_not_playing")
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `transient focus loss gates strict official playback until playback resumes`() {
        val output = reachActive()

        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        assertTrue(player.playWhenReady)
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.configured_not_playing")
        assertFalse(output.write(pcm(), 1, 0))

        // A renderer play request and route verification can arrive during suppression.
        output.pause()
        output.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.configured_not_playing")
        assertFalse(output.write(pcm(), 1, 0))

        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "strict_usb.active")
        assertTrue(output.write(pcm(), 1, 0))
    }

    @Test
    fun `strict official playback resumes when both renderer calls precede the focus callbacks`() {
        val output = reachActive()

        output.pause()
        output.play()
        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.configured_not_playing")
        assertFalse(output.write(pcm(), 1, 0))

        coordinator.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "strict_usb.active")
        assertTrue(output.write(pcm(), 1, 0))
    }

    @Test
    fun `pausing closes the gate and revokes active until the output plays again`() {
        val output = reachActive()

        player.pause()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.configured_not_playing")
        assertFalse(output.write(pcm(), 1, 0))

        player.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "strict_usb.waiting_for_output_play")
        assertFalse(output.write(pcm(), 1, 0))

        output.play()
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "strict_usb.active")
        assertTrue(output.write(pcm(), 1, 0))
    }

    @Test
    fun `a renderer pause reverifies the mixer before reopening the gate`() {
        val output = reachActive()
        output.pause()
        mixer.readbackMatches = false

        output.play()
        idle()

        assertFailedAfterActive(
            UsbOutputFailure.MIXER_READBACK_MISMATCH,
            "strict_usb.active_mixer_readback_mismatch",
            UsbOutputFailureOrigin.USER_PLAYBACK,
        )
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `an ended queue releases the DAC by the pause deadline`() {
        reachDirectActive()
        player.clearMediaItems()
        idle()
        assertEquals(Player.STATE_ENDED, player.playbackState)
        assertTrue(player.playWhenReady)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(29))
        assertFalse("release" in direct.calls)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals(1, direct.calls.count { it == "release" })
    }

    @Test
    fun `stop with play intent uses the thirty second DAC release deadline`() {
        reachDirectActive()
        player.stop()
        idle()
        assertTrue(player.playWhenReady)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(29))
        assertFalse("release" in direct.calls)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals(1, direct.calls.count { it == "release" })
        assertFalse("takeOver" in direct.calls)
    }

    @Test
    fun `non USB source error releases immediately with screen off`() {
        reachDirectActive()
        shadowOf(context.getSystemService(android.os.PowerManager::class.java)).setIsInteractive(false)
        coordinator.onPlayerError(androidx.media3.common.PlaybackException(
            "source error", null, androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        idle()
        assertEquals(1, direct.calls.count { it == "release" })
        assertFalse("takeOver" in direct.calls)
    }

    @Test
    @Config(sdk = [30])
    fun `paused DAC return cancels legacy communication polling`() {
        shadowOf(context).grantPermissions(context.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        reachDirectActive()
        val monitor = ReflectionHelpers.getField<UsbCommunicationMonitor>(coordinator, "communicationMonitor")
        val poll = ReflectionHelpers.getField<Runnable>(monitor, "poll")
        val handler = ReflectionHelpers.getField<Handler>(monitor, "handler")
        assertTrue(handler.hasCallbacks(poll))
        returnPausedDirectDevice()(RELEASED)
        idle()
        assertFalse(handler.hasCallbacks(poll))
    }

    @Test
    fun `preparing playback after stop cancels the pending DAC return`() {
        reachDirectActive()
        player.stop()
        idle()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(29))

        player.prepare()
        idle()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))

        assertTrue(player.playWhenReady)
        assertFalse("release" in direct.calls)
    }

    @Test
    fun `resuming after a source error cancels the pending DAC return`() {
        reachDirectActive()
        reportedPlaybackState = Player.STATE_IDLE
        coordinator.onPlayerError(androidx.media3.common.PlaybackException(
            "source error", null, androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(29))

        reportedPlaybackState = Player.STATE_BUFFERING
        coordinator.onPlaybackStateChanged(Player.STATE_BUFFERING)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))

        assertFalse("release" in direct.calls)
    }

    // Non-neutral processing

    @Test
    fun `a user gain change racing the direct sink is never recorded as ducking`() {
        reachDirectActive()
        checkNotNull(direct.listener).onOutputVolumeIgnored()
        player.volume = 0.5f
        idle()

        assertProcessingFailure("strict_usb.software_volume_changed")
        assertEquals(0, ignoredDuckEvents)
    }

    @Test
    fun `non unity renderer gain with unity player volume records a direct duck`() {
        reachDirectActive()
        checkNotNull(direct.listener).onOutputVolumeIgnored()
        idle()

        assertEquals(1, ignoredDuckEvents)
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
    }

    @Test
    fun `software volume while active fails closed`() {
        val output = reachActive()

        player.volume = 0.5f
        idle()

        assertProcessingFailure("strict_usb.software_volume_changed")
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `changed playback speed while active fails closed`() {
        val output = reachActive()

        player.playbackParameters = PlaybackParameters(1.5f)
        idle()

        assertProcessingFailure("strict_usb.playback_parameters_changed")
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `skip silence while active fails closed`() {
        val output = reachActive()

        player.skipSilenceEnabled = true
        idle()

        assertProcessingFailure("strict_usb.skip_silence_enabled")
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `official output ignores duck when the player volume is unity`() {
        val output = reachActive()

        output.setVolume(0.2f)
        idle()

        assertEquals(UsbOutputPhase.ACTIVE, status().phase)
        assertTrue(output.write(pcm(), 1, 0))
    }

    @Test
    fun `processing seen before its callback arrives blocks reactivation`() {
        val output = reachActive()
        player.removeListener(coordinator)
        player.volume = 0.5f

        output.pause()
        output.play()
        idle()

        assertProcessingFailure("strict_usb.processing_not_neutral")
        assertFalse(output.write(pcm(), 1, 0))
    }

    // Device changes

    @Test
    fun `unplugging the selected device fails closed as a route change`() {
        val output = reachActive()

        shadowOf(audioManager).removeOutputDevice(dac, true)
        idle()

        assertFailedAfterActive(
            UsbOutputFailure.DEVICE_DISCONNECTED,
            "strict_usb.device_disconnected",
            UsbOutputFailureOrigin.ROUTE_CHANGE,
        )
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `removing another device leaves active output running`() {
        val other = audioDevice(id = 20)
        connect(other)
        val output = reachActive()

        shadowOf(audioManager).removeOutputDevice(other, true)
        idle()

        assertStatus(UsbOutputPhase.ACTIVE, "strict_usb.active")
        assertTrue(output.write(pcm(), 1, 0))
    }

    @Test
    fun `plugging in a device retries a failed strict attempt`() {
        start()
        loadTrack()
        requestStrict()
        assertEquals(UsbOutputFailure.NO_USB_AUDIO_DEVICE, status().failure)

        mixer.profiles[dac.id] = Result.success(listOf(MIXER_48K_16))
        shadowOf(audioManager).addOutputDevice(dac, true)
        idle()

        assertStatus(UsbOutputPhase.AVAILABLE, "strict_usb.bit_perfect_available")
    }

    // Track changes and stale work

    @Test
    fun `a track change closes the previous output for good`() {
        val previous = reachActive()

        player.setMediaItem(mediaItem(mediaId = "next"))
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        assertFalse(previous.write(pcm(), 1, 0))

        previous.play()
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        assertFalse(previous.write(pcm(), 1, 0))

        val next = strictOutput()
        idle()
        next.play()
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "strict_usb.active")
        assertTrue(next.write(pcm(), 1, 0))
        assertFalse(previous.write(pcm(), 1, 0))
    }

    @Test
    fun `a failed track change while playing is a track transition failure`() {
        reachActive()

        player.setMediaItem(mediaItem(sampleRateHz = 96_000, mediaId = "next"))
        idle()

        assertFailedAfterActive(
            UsbOutputFailure.NO_MATCHING_MIXER_ATTRIBUTE,
            "strict_usb.no_matching_mixer_attribute",
            UsbOutputFailureOrigin.TRACK_TRANSITION,
        )
    }

    @Test
    fun `a failed queue change while paused is a queue restore failure`() {
        prepareStrictPlan(play = false)

        player.setMediaItem(mediaItem(sampleRateHz = 96_000, mediaId = "next"))
        idle()

        assertFailed(
            UsbOutputFailure.NO_MATCHING_MIXER_ATTRIBUTE,
            "strict_usb.no_matching_mixer_attribute",
            UsbOutputFailureOrigin.QUEUE_RESTORE,
        )
    }

    @Test
    fun `leaving strict mode while the mixer request is in flight clears it and stays system`() {
        prepareStrictPlan()
        mixer.beforeSetResult = { coordinator.requestMode(UsbOutputMode.SYSTEM) }

        val output = strictOutput()
        idle()

        assertEquals(UsbOutputPhase.SYSTEM, status().phase)
        assertEquals(UsbOutputMode.SYSTEM, status().mode)
        assertEquals("clearPreferred(11)", mixer.calls.last())
        assertEquals(0, status().mixerCleanup.pendingCount)
        assertFalse(output.write(pcm(), 1, 0))
    }

    @Test
    fun `a reconfiguration while the mixer request is in flight discards that request`() {
        prepareStrictPlan()
        mixer.beforeSetResult = { coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT) }

        val stale = strictOutput()

        assertEquals("clearPreferred(11)", mixer.calls.last())
        assertFalse(stale.write(pcm(), 1, 0))
        assertTrue(published.none { it.phase == UsbOutputPhase.FAILED })
    }

    @Test
    fun `a superseded output cannot fail the current attempt`() {
        connectDacWithMixer()
        start()
        loadTrack()
        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
        val superseded = strictOutput()

        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
        superseded.setVolume(0.2f)
        idle()

        assertStatus(UsbOutputPhase.AVAILABLE, "strict_usb.bit_perfect_available")
        assertTrue(published.none { it.phase == UsbOutputPhase.FAILED })
    }

    @Test
    fun `duck cannot open or fail a pending official output`() {
        connectDacWithMixer()
        start()
        loadTrack()
        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
        val pending = strictOutput()

        pending.setVolume(0.2f)
        idle()

        assertFalse(status().phase == UsbOutputPhase.FAILED)
        assertFalse(pending.write(pcm(), 1, 0))
    }

    @Test
    fun `a failure from the playback thread takes effect on the main thread`() {
        prepareStrictPlan()
        mixer.setResult = Result.success(false)

        val output = onPlaybackThread { strictOutput() }
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        assertTrue(playerCalls.isEmpty())

        idle()
        assertFailed(UsbOutputFailure.MIXER_REQUEST_REJECTED, "strict_usb.mixer_request_rejected")
        assertEquals(listOf("pause", "stop", "setPreferredAudioDevice(null)"), playerCalls)
        assertFalse(output.write(pcm(), 1, 0))
    }

    // Keeping the request to play

    @Test
    fun `a play command during startup configuration resumes after the rebuild`() {
        preferences.edit { putString(MODE_KEY, UsbOutputMode.STRICT_BIT_PERFECT.name) }
        connectDacWithMixer()
        realPlayer.setMediaItem(mediaItem())
        start()

        // #52: a media button restores the queue and plays before the posted configuration runs.
        player.play()
        idle()
        assertFalse(realPlayer.playWhenReady)
        assertTrue("stop" in playerCalls)

        strictOutput()
        idle()
        assertTrue(realPlayer.playWhenReady)
    }

    @Test
    fun `a user pause during reconfiguration cancels the pending resume`() {
        prepareStrictPlan(play = false)
        player.play()
        player.play()
        player.pause()
        playerCalls.clear()

        idle()

        assertStatus(UsbOutputPhase.AVAILABLE, "strict_usb.bit_perfect_available")
        assertFalse(realPlayer.playWhenReady)
        assertFalse("prepare" in playerCalls)
    }

    @Test
    fun `the internal pause during reconfiguration keeps the pending resume`() {
        prepareStrictPlan()
        assertFalse(realPlayer.playWhenReady)

        strictOutput()
        idle()

        assertTrue(realPlayer.playWhenReady)
    }

    @Test
    fun `a failed attempt does not resume playback later`() {
        prepareStrictPlan()
        mixer.setResult = Result.success(false)

        strictOutput()
        idle()

        assertEquals(UsbOutputFailure.MIXER_REQUEST_REJECTED, status().failure)
        assertFalse(realPlayer.playWhenReady)
    }

    // Returning to system output

    @Test
    fun `returning to system clears the mixer rebuilds and keeps playing`() {
        val output = reachActive()
        playerCalls.clear()

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        assertEquals(UsbOutputPhase.SYSTEM, status().phase)
        assertEquals(UsbOutputMode.SYSTEM, status().mode)
        assertEquals("clearPreferred(11)", mixer.calls.last())
        assertEquals(
            listOf("setPreferredAudioDevice(null)", "pause", "stop", "prepare", "play"),
            playerCalls,
        )
        assertTrue(realPlayer.playWhenReady)
        assertEquals(UsbOutputMode.SYSTEM.name, preferences.getString(MODE_KEY, null))
        assertFalse(output.write(pcm(), 1, 0))
        assertFalse(coordinator.getAudioOutput(outputConfig()) is StrictGatedAudioOutput)
    }

    @Test
    fun `selecting system again keeps ordinary playback when only a recovery record remains`() {
        start(direct = direct)
        loadTrack()
        player.play()
        direct.recoveryPending = true
        idle()
        assertEquals(UsbOutputMode.SYSTEM, status().mode)
        playerCalls.clear()

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertTrue(player.playWhenReady)
        assertFalse("stop" in playerCalls || "prepare" in playerCalls)
        assertTrue(direct.recoveryPending)
    }

    @Test
    fun `switching from strict still requires recovery after a failed session is gone`() {
        start(direct = direct)
        loadTrack()
        requestStrict()
        direct.recoveryPending = true
        playerCalls.clear()

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        assertStatus(UsbOutputPhase.FAILED, "direct_usb.usb_transfer_failed")
        assertEquals(UsbOutputMode.SYSTEM, status().mode)
        assertFalse("prepare" in playerCalls || "play" in playerCalls)
        assertTrue(direct.recoveryPending)
    }

    @Test
    fun `returning to system while paused stays paused`() {
        prepareStrictPlan(play = false)
        playerCalls.clear()

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        assertEquals(UsbOutputPhase.SYSTEM, status().phase)
        assertFalse("play" in playerCalls)
        assertFalse(realPlayer.playWhenReady)
    }

    @Test
    fun `a mixer that cannot be cleared keeps system selected and fails closed`() {
        reachActive()
        mixer.clearResult = Result.success(false)

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        assertFailedAfterActive(
            UsbOutputFailure.MIXER_CLEAR_FAILED,
            "strict_usb.mixer_clear_failed",
            UsbOutputFailureOrigin.USER_MODE_CHANGE,
        )
        assertEquals(UsbOutputMode.SYSTEM, status().mode)
        assertEquals(1, status().mixerCleanup.pendingCount)
        assertEquals(UsbOutputMode.SYSTEM.name, preferences.getString(MODE_KEY, null))
        assertFalse(realPlayer.playWhenReady)

        mixer.clearResult = Result.success(true)
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        assertEquals(UsbOutputPhase.SYSTEM, status().phase)
        assertEquals(0, status().mixerCleanup.pendingCount)
        assertEquals(UsbOutputMode.SYSTEM.name, preferences.getString(MODE_KEY, null))
    }

    @Test
    fun `a failed switch to system output is the user's whatever attempt came before it`() {
        // The last attempt is a queue restore, whose failures do not interrupt with a dialog.
        prepareStrictPlan(play = false)
        player.setMediaItem(mediaItem(mediaId = "next"))
        idle()
        strictOutput()
        idle()
        mixer.clearResult = Result.success(false)

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        assertFailedAfterActive(
            UsbOutputFailure.MIXER_CLEAR_FAILED,
            "strict_usb.mixer_clear_failed",
            UsbOutputFailureOrigin.USER_MODE_CHANGE,
        )
        val firstFailure = status()

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        // The dialog keys on the generation, so a failed retry shows it again.
        assertEquals(UsbOutputFailure.MIXER_CLEAR_FAILED, status().failure)
        assertEquals(UsbOutputFailureOrigin.USER_MODE_CHANGE, status().failureOrigin)
        assertTrue(status().generation > firstFailure.generation)
    }

    @Test
    fun `a mixer clear that threw reports its type and no message`() {
        reachActive()
        mixer.clearResult = Result.failure(SecurityException("device 11 private"))

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        assertEquals(UsbOutputFailure.MIXER_CLEAR_FAILED, status().failure)
        assertEquals(setOf("java.lang.SecurityException"), status().mixerCleanup.exceptionTypes)
        assertEquals(
            setOf(MixerCleanupExceptionReason.PERMISSION_DENIED),
            status().mixerCleanup.exceptionReasons,
        )
    }

    @Test
    fun `a mixer that cannot be cleared stops a track change`() {
        reachActive()
        mixer.clearResult = Result.success(false)

        player.setMediaItem(mediaItem(mediaId = "next"))
        idle()

        assertFailedAfterActive(
            UsbOutputFailure.MIXER_CLEAR_FAILED,
            "strict_usb.mixer_clear_failed",
            UsbOutputFailureOrigin.TRACK_TRANSITION,
        )
        assertFalse(realPlayer.playWhenReady)
    }

    // Closing

    @Test
    fun `closing strict output clears the mixer and reports a service stop`() {
        val output = reachActive()

        coordinator.close()

        assertFailedAfterActive(
            UsbOutputFailure.SERVICE_STOPPED,
            "strict_usb.service_stopped",
            UsbOutputFailureOrigin.SERVICE_STOP,
        )
        assertEquals("clearPreferred(11)", mixer.calls.last())
        assertFalse(output.write(pcm(), 1, 0))
        assertTrue("removeListener" in playerCalls)
        val callbacks = ReflectionHelpers.getField<Set<*>>(shadowOf(audioManager), "audioDeviceCallbacks")
        assertFalse(callbacks.contains(ReflectionHelpers.getField<Any>(coordinator, "deviceCallback")))
    }

    @Test
    fun `closing system output publishes nothing`() {
        start()
        val before = status()

        coordinator.close()

        assertSame(before, status())
    }

    @Test
    fun `nothing happens after close`() {
        val output = reachActive()
        coordinator.close()
        val closed = status()

        coordinator.close()
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        output.setVolume(0.2f)
        player.volume = 0.5f
        shadowOf(audioManager).removeOutputDevice(dac, true)
        idle()

        assertSame(closed, status())
    }

    // Hardware identity

    @Test
    fun `one usb audio device publishes its identity`() {
        attachUsbHardware("/dev/bus/usb/001/002", vendorId = 0x1234, productId = 0x5678)

        reachActive()

        assertEquals(UsbHardwareIdentity(0x1234, 0x5678, "1.10"), status().hardwareIdentity)
    }

    @Test
    fun `several usb audio devices publish no identity`() {
        attachUsbHardware("/dev/bus/usb/001/002", vendorId = 0x1234, productId = 0x5678)
        attachUsbHardware("/dev/bus/usb/001/003", vendorId = 0x4321, productId = 0x8765)

        reachActive()

        assertNull(status().hardwareIdentity)
    }

    // Vesqen's own USB output (M7-4)

    @Test
    fun `an expired trial blocks an explicit resume on a retained session`() {
        preferences.edit().putBoolean(PAUSE_WHEN_NOT_STRICT, true).commit()
        reachDirectActive()
        player.pause()
        idle()
        strictAllowed = false
        player.play()
        idle()
        assertStatus(UsbOutputPhase.FAILED, "strict_usb.trial_ended")
    }

    @Test
    fun `atomic queue replacement waits for its own output delivery`() {
        reachDirectActive()
        player.setMediaItem(mediaItem(mediaId = "replacement"))
        idle()
        assertFalse("Replacement was ACTIVE before its output opened: " + status(), status().phase == UsbOutputPhase.ACTIVE)
    }

    @Test
    fun `clearing the queue invalidates an inspection of the retained output`() {
        reachDirectActive()
        direct.deferInspection = true
        requestStrict()
        val inspection = direct.pendingInspections.single()
        assertTrue(inspection.isCurrent())

        player.clearMediaItems()
        idle()

        assertFalse(inspection.isCurrent())
        inspection.finish(DirectUsbInspection.NoDevice)
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.configured_not_playing")
        assertTrue(direct.streaming)
        assertFalse("takeOver" in direct.calls)
    }

    @Test
    fun `replacing the item supersedes inspection of the retained output`() {
        reachDirectActive()
        direct.deferInspection = true
        requestStrict()
        val old = direct.pendingInspections.single()
        assertTrue(old.isCurrent())

        player.setMediaItem(mediaItem(sampleRateHz = 44_100, mediaId = "replacement"))
        idle()

        assertFalse(old.isCurrent())
        val replacement = direct.pendingInspections.last()
        assertTrue(replacement.isCurrent())
        assertEquals(44_100, replacement.source.sampleRateHz)
        old.finish(DirectUsbInspection.NoDevice)
        assertFalse(status().phase == UsbOutputPhase.FAILED)
        replacement.finish(DirectUsbInspection.Ready("DAC"))
        idle()
        assertFalse(status().phase == UsbOutputPhase.FAILED)
        assertTrue(direct.streaming)
    }

    @Test
    fun `stopping a retained queue revokes ACTIVE`() {
        reachDirectActive()
        player.stop()
        idle()
        assertEquals(androidx.media3.common.Player.STATE_IDLE, player.playbackState)
        assertFalse("Stopped stream still ACTIVE: " + status(), status().phase == UsbOutputPhase.ACTIVE)
    }

    @Test
    fun `system playback cannot prepare before DAC release`() {
        reachDirectActive()
        direct.deferTakeover = true // the existing fake also defers release acknowledgements in this mode
        direct.recoveryPending = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        assertFalse("System playback restarted while device release is unconfirmed: " + playerCalls,
            playerCalls.contains("prepare") && player.playWhenReady)
    }

    @Test
    fun `a queued old source failure cannot stop a replacement track`() {
        reachDirectActive(listOf(mediaItem(mediaId = "old")))
        // An old provider reports a data-dependent error from the playback thread.
        val oldListener = checkNotNull(direct.listener)
        val oldPeriod = player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex)
        val playbackThread = Thread {
            oldListener.onFailed(DirectUsbFailure(DirectUsbFailure.Reason.PCM_NOT_EXACT, "old item"), periodUid = oldPeriod)
        }
        playbackThread.start()
        playbackThread.join()
        // A main-thread play-selection already in progress replaces the old timeline before draining callbacks.
        player.setMediaItem(mediaItem(mediaId = "fresh"))
        player.prepare()
        player.play()
        idle()
        assertEquals("fresh", player.currentMediaItem?.mediaId)
        assertFalse("Old PCM failure stopped fresh selection: " + status(), status().phase == UsbOutputPhase.FAILED)
    }

    @Test
    fun `opening an output without delivery cannot activate strict playback`() {
        connect(dac)
        start(direct = direct)
        loadTrack()
        requestStrict()
        player.play()
        idle()
        checkNotNull(direct.listener).onOutputOpened(player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex))
        idle()
        assertEquals(0L, direct.readings().deliveredFrames)
        assertFalse("Zero delivered media frames still activated strict output: " + status(), status().phase == UsbOutputPhase.ACTIVE)
    }

    @Test
    fun `system mode selected during takeover waits even before streaming starts`() {
        beginHostOnlyTakeover()
        playerCalls.clear()
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        assertFalse(playerCalls.contains("prepare"))
        checkNotNull(direct.pendingRelease)(RELEASED)
        idle()
        assertEquals(UsbOutputPhase.SYSTEM, status().phase)
    }

    @Test
    fun `system output waits for release then honors the latest pause intent`() {
        reachDirectActive()
        direct.deferTakeover = true
        direct.recoveryPending = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        assertEquals(UsbOutputMode.SYSTEM, status().mode)
        assertEquals(UsbOutputMode.SYSTEM.name, preferences.getString(MODE_KEY, null))
        assertFalse(coordinator.getAudioOutput(outputConfig()).write(pcm(), 1, 0))
        assertNull(status().declaration)
        assertFalse(playerCalls.contains("prepare"))
        coordinator.requestMode(UsbOutputMode.SYSTEM) // repeated selection must keep waiting
        player.play()
        player.pause()
        val done = checkNotNull(direct.pendingRelease)
        direct.recoveryPending = false
        done(RELEASED)
        idle()
        assertEquals(UsbOutputPhase.SYSTEM, status().phase)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `the Android route returning before USB cleanup acknowledges cannot strand system playback`() {
        reachDirectActive()
        direct.deferTakeover = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        val released = checkNotNull(direct.pendingRelease)
        shadowOf(audioManager).addOutputDevice(audioDevice(id = 12), true)
        idle()
        released(RELEASED)
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `selecting system during an official handoff shares the pending device release`() {
        beginHostOnlyTakeover()
        mixer.profiles[dac.id] = Result.success(listOf(MIXER_48K_16))
        shadowOf(audioManager).addOutputDevice(dac, true)
        idle()
        val released = checkNotNull(direct.pendingRelease)
        direct.recoveryPending = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.returning_to_system")
        assertEquals(1, direct.calls.count { it == "release" })
        direct.recoveryPending = false
        released(RELEASED)
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `a live USB transfer failure is not labelled as queue restoration`() {
        reachDirectActive()
        ReflectionHelpers.setField(coordinator, "configurationOrigin", UsbOutputFailureOrigin.QUEUE_RESTORE)
        checkNotNull(direct.listener).onFailed(DirectUsbFailure(DirectUsbFailure.Reason.USB_TRANSFER_FAILED, "transfer"))
        idle()
        assertEquals(UsbOutputPhase.FAILED, status().phase)
        assertEquals(UsbOutputFailureOrigin.ROUTE_CHANGE, status().failureOrigin)
    }

    @Test
    fun `a policy refusal of the next item names and selects that item`() {
        reachDirectActive(listOf(mediaItem(mediaId = "a"), mediaItem(mediaId = "b", sampleRateHz = 352_800)))
        val next = player.currentTimeline.getUidOfPeriod(1)
        checkNotNull(direct.listener).onFailed(DirectUsbFailure(DirectUsbFailure.Reason.SAMPLE_RATE_UNSUPPORTED, "352800 Hz"), null, periodUid = next)
        idle()
        assertEquals("b", player.currentMediaItem?.mediaId)
        assertStatus(UsbOutputPhase.FAILED, "direct_usb.rate_unsupported")
        assertEquals(1, published.count { it.phase == UsbOutputPhase.FAILED })
    }

    @Test
    fun `a first buffer error is applied after the route posts output creation`() {
        reachDirectActive()
        val period = player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex)
        val token = Any()
        val listener = checkNotNull(direct.listener)
        Handler(Looper.getMainLooper()).post { listener.onOutputOpened(period, token) }
        Thread {
            listener.onFailed(DirectUsbFailure(DirectUsbFailure.Reason.PCM_NOT_EXACT, "first buffer"), periodUid = period, output = token)
        }.also { it.start(); it.join() }
        idle()
        assertEquals("direct_usb.pcm_not_exact", status().decisionCode)
        assertEquals(UsbOutputPhase.FAILED, status().phase)
    }

    @Test
    fun `a system request can join cleanup already started after a failure`() {
        val releases = PendingUsbReleases()
        val results = mutableListOf<DirectUsbReleaseResult>()
        releases.begin() // The failed session was released before the user selected system.
        releases.await(results::add)
        assertTrue(releases.pending)
        assertTrue(results.isEmpty())
        releases.complete(RELEASED)
        assertFalse(releases.pending)
        assertEquals(listOf(RELEASED), results)
    }

    @Test
    fun `closing during a system handoff leaves no pending phase`() {
        reachDirectActive()
        direct.deferTakeover = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        checkNotNull(direct.pendingRelease)
        coordinator.close()
        idle()
        assertEquals(UsbOutputMode.SYSTEM, status().mode)
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
    }

    @Test
    fun `all outstanding sessions must finish before a waiting release is acknowledged`() {
        val releases = PendingUsbReleases()
        val results = mutableListOf<DirectUsbReleaseResult>()
        releases.begin()
        releases.begin()
        releases.await(results::add)
        releases.complete(CLEANUP_FAILED)
        assertTrue(results.isEmpty())
        releases.complete(VOLUME_RESTORE_FAILED)
        assertEquals(listOf(CLEANUP_FAILED), results)
        releases.begin()
        releases.await(results::add)
        releases.complete(RELEASED)
        assertEquals(listOf(CLEANUP_FAILED, RELEASED), results)
    }

    @Test
    fun `system output stays paused when only volume restoration fails`() {
        reachDirectActive()
        direct.deferTakeover = true
        direct.recoveryPending = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        checkNotNull(direct.pendingRelease)(VOLUME_RESTORE_FAILED)
        idle()

        assertStatus(UsbOutputPhase.SYSTEM, SYSTEM_USB_VOLUME_NOT_RESTORED)
        assertEquals(UsbOutputMode.SYSTEM, status().mode)
        assertEquals("JBL Flip 7", status().deviceName)
        assertNull(status().failure)
        assertTrue(direct.recoveryPending)
        assertTrue(playerCalls.contains("prepare"))
        assertFalse(player.playWhenReady)
        assertFalse(playerCalls.contains("play"))
        assertFalse("recover" in direct.calls)

        direct.deferRecovery = true
        requestStrict()
        assertNotNull(direct.pendingRecovery)
    }

    @Test
    fun `only volume restoration failing still blocks a return to strict output`() {
        reachDirectActive()
        direct.deferTakeover = true
        direct.recoveryPending = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        assertFalse(coordinator.getAudioOutput(outputConfig()).write(pcm(), 1, 0))
        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
        assertEquals(UsbOutputMode.STRICT_BIT_PERFECT.name, preferences.getString(MODE_KEY, null))
        assertFalse(coordinator.getAudioOutput(outputConfig()).write(pcm(), 1, 0))
        checkNotNull(direct.pendingRelease)(VOLUME_RESTORE_FAILED)
        idle()

        assertEquals(UsbOutputPhase.FAILED, status().phase)
        assertEquals(UsbOutputMode.STRICT_BIT_PERFECT, status().mode)
        assertFalse(player.playWhenReady)
        assertFalse(playerCalls.contains("prepare"))
    }

    @Test
    fun `failed release prevents system output`() {
        reachDirectActive()
        direct.deferTakeover = true
        direct.recoveryPending = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        direct.lastCleanup = CleanupRecord(listOf(
            CleanupStep("restore DAC settings", false, DirectUsbFailure.Reason.VOLUME_CONTROL_FAILED),
            CleanupStep("interface 2 released", false),
            CleanupStep("connection closed", true),
            CleanupStep("takeover marker cleared", false),
        ))
        checkNotNull(direct.pendingRelease)(CLEANUP_FAILED)
        idle()
        assertFailedAfterActive(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.volume_control_failed", UsbOutputFailureOrigin.USER_MODE_CHANGE)
        assertEquals(UsbOutputMode.SYSTEM, status().mode)
        assertFalse(player.playWhenReady)
        assertFalse(playerCalls.contains("prepare"))
    }

    @Test
    fun `system playback remains gated after failed release and retries on Play`() {
        reachDirectActive()
        direct.deferTakeover = true
        direct.recoveryPending = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        checkNotNull(direct.pendingRelease)(CLEANUP_FAILED)
        idle()
        assertTrue(status().systemOutputBlocked)
        assertFalse(coordinator.getAudioOutput(outputConfig()).write(pcm(), 1, 0))

        direct.deferRecovery = true
        player.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.recovering")
        assertTrue(status().systemOutputBlocked)
        val firstRetry = checkNotNull(direct.pendingRecovery)
        firstRetry(DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.usb_transfer_failed"))
        assertTrue(status().systemOutputBlocked)
        assertFalse(coordinator.getAudioOutput(outputConfig()).write(pcm(), 1, 0))
        player.play()
        idle()
        firstRetry(DirectUsbRecoveryResult()) // A stale completion must not open the newer operation's gate.
        assertTrue(status().systemOutputBlocked)
        assertFalse(coordinator.getAudioOutput(outputConfig()).write(pcm(), 1, 0))
        direct.recoveryPending = false
        checkNotNull(direct.pendingRecovery)(DirectUsbRecoveryResult())
        idle()
        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertTrue(player.playWhenReady)
        assertTrue(coordinator.getAudioOutput(outputConfig()).write(pcm(), 1, 0))
    }

    @Test
    fun `a system release callback cannot resume after service closure`() {
        reachDirectActive()
        direct.deferTakeover = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        val done = checkNotNull(direct.pendingRelease)
        coordinator.close()
        playerCalls.clear()
        done(RELEASED)
        idle()
        assertFalse(playerCalls.contains("prepare"))
        assertFalse(playerCalls.contains("play"))
    }

    @Test
    fun `seeking invalidates the previous output before its replacement opens`() {
        reachDirectActive()
        val uid = player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex)
        player.seekTo(500)
        checkNotNull(direct.listener).onOutputActive(uid, active = true)
        checkNotNull(direct.listener).onFailed(DirectUsbFailure(DirectUsbFailure.Reason.PCM_NOT_EXACT, "old output"), periodUid = uid, output = uid)
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        notifyDeliveredOutput()
        idle()
        assertEquals(UsbOutputPhase.ACTIVE, status().phase)
    }

    @Test
    fun `a retired output cannot activate or fail a successor in the same period`() {
        reachDirectActive()
        val uid = player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex)
        val obsolete = Any()
        val current = Any()
        checkNotNull(direct.listener).onOutputOpened(uid, obsolete)
        checkNotNull(direct.listener).onOutputOpened(uid, current)
        checkNotNull(direct.listener).onOutputActive(uid, obsolete, true)
        checkNotNull(direct.listener).onFailed(DirectUsbFailure(DirectUsbFailure.Reason.PCM_NOT_EXACT, "old output"), periodUid = uid, output = obsolete)
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        checkNotNull(direct.listener).onOutputActive(uid, current, true)
        idle()
        assertEquals(UsbOutputPhase.ACTIVE, status().phase)
        checkNotNull(direct.listener).onOutputActive(uid, obsolete, false)
        idle()
        assertEquals(UsbOutputPhase.ACTIVE, status().phase)
    }

    @Test
    fun `a user pause returns the DAC after thirty seconds and waits for a new Play`() {
        reachDirectActive()
        player.pause()
        idle()
        direct.calls.clear()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(29))
        assertFalse("release" in direct.calls)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertTrue("release" in direct.calls)
        assertFalse("takeOver" in direct.calls)
        assertFalse("inspect" in direct.calls)
        assertFalse(player.playWhenReady)
        player.play()
        idle()
        assertTrue("takeOver" in direct.calls)
    }

    @Test
    fun `an end of media item pause returns the DAC after thirty seconds`() {
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "next")))

        // Update the real player's state without handing the coordinator a USER_REQUEST pause.
        player.removeListener(coordinator)
        player.pause()
        idle()
        player.addListener(coordinator)
        coordinator.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM)

        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(29))
        assertFalse("release" in direct.calls)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertTrue("The end-of-item pause did not return the DAC", "release" in direct.calls)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `clearing a paused queue still returns the DAC without inspecting an empty source`() {
        reachDirectActive()
        shadowOf(audioManager).removeOutputDevice(dac, false)
        player.pause()
        idle()
        player.clearMediaItems()
        idle()
        direct.calls.clear()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(30))
        assertTrue("release" in direct.calls)
        assertFalse(direct.streaming)
        shadowOf(audioManager).addOutputDevice(dac, true)
        idle()
        assertFalse(player.playWhenReady)
        assertStatus(UsbOutputPhase.AVAILABLE, "direct_usb.available")
    }

    @Test
    fun `reselecting strict mode during a user pause still returns the DAC at the deadline`() {
        reachDirectActive()
        player.pause()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(20))
        requestStrict()
        direct.calls.clear()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10))
        assertTrue("release" in direct.calls)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `resuming before the pause deadline keeps the current session`() {
        reachDirectActive()
        player.pause()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(29))
        player.play()
        idle()
        direct.calls.clear()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        assertFalse("release" in direct.calls)
    }

    @Test
    fun `a Play arriving while pause cleanup waits resumes only after the DAC is back`() {
        reachDirectActive()
        direct.deferTakeover = true
        player.pause()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(30))
        val done = checkNotNull(direct.pendingRelease)
        direct.calls.clear()
        player.play()
        idle()
        assertFalse("takeOver" in direct.calls)
        direct.deferTakeover = false
        done(RELEASED)
        idle()
        assertEquals(1, direct.calls.count { it == "takeOver" })
    }

    @Test
    fun `a failed return keeps the USB entry disabled for the saved system mode`() {
        reachDirectActive()
        direct.recoveryPending = true
        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        assertStatus(UsbOutputPhase.FAILED, "direct_usb.usb_transfer_failed")
        val preferences = context.getSharedPreferences(UsbOutputCoordinator.PREFERENCES_NAME, Context.MODE_PRIVATE)
        assertEquals(UsbOutputMode.SYSTEM.name, preferences.getString(UsbOutputCoordinator.MODE_KEY, null))
        val component = android.content.ComponentName(context, UsbAttachActivity::class.java)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            context.packageManager.getComponentEnabledSetting(component),
        )
    }

    @Test
    fun `duplicate attachment signals cannot restart a pending USB takeover`() {
        beginHostOnlyTakeover()
        val takeover = checkNotNull(direct.pendingTakeover)
        direct.calls.clear()
        repeat(2) {
            context.sendBroadcast(Intent(UsbAttachActivity.ACTION_RECHECK).setPackage(context.packageName))
            idle()
        }
        assertFalse("inspect" in direct.calls || "takeOver" in direct.calls)
        direct.streaming = true
        takeover(null)
        idle()
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `an attachment during a permission prompt preserves its grant callback`() {
        start(direct = direct)
        loadTrack()
        direct.usbAudioDevicePresent = true
        direct.inspection = DirectUsbInspection.PermissionNeeded("DAC")
        direct.deferPermission = true
        requestStrict()
        val result = checkNotNull(direct.pendingPermission)
        shadowOf(audioManager).addOutputDevice(dac, true)
        context.sendBroadcast(Intent(UsbAttachActivity.ACTION_RECHECK).setPackage(context.packageName))
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.permission_requested")
        direct.inspection = DirectUsbInspection.Ready("DAC")
        result(true)
        idle()
        assertStatus(UsbOutputPhase.AVAILABLE, "direct_usb.available")
        assertEquals(1, direct.calls.count { it == "requestPermission" })
    }

    @Test
    fun `the attachment activity signal rechecks permission without reviving a paused queue`() {
        start(direct = direct)
        loadTrack()
        direct.usbAudioDevicePresent = true
        requestStrict()
        direct.calls.clear()
        context.sendBroadcast(Intent(UsbAttachActivity.ACTION_RECHECK).setPackage(context.packageName))
        idle()
        assertTrue("inspect" in direct.calls)
        assertFalse("takeOver" in direct.calls)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `an attachment signal cannot invent a missing device or bypass a call`() {
        reachDirectActive()
        coordinator.onCommunicationChanged(true)
        direct.calls.clear()
        direct.usbAudioDevicePresent = true
        context.sendBroadcast(Intent(UsbAttachActivity.ACTION_RECHECK).setPackage(context.packageName))
        idle()
        assertFalse("takeOver" in direct.calls)
        direct.usbAudioDevicePresent = false
        context.sendBroadcast(Intent(UsbAttachActivity.ACTION_RECHECK).setPackage(context.packageName))
        idle()
        assertFalse("inspect" in direct.calls)
    }

    @Test
    fun `a call during a gapless handoff rejects late delivery from both sources`() {
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "second")))
        val (first, second) = periodUids()
        val previous = checkNotNull(deliveredOutput)
        val next = Any()
        val listener = checkNotNull(direct.listener)
        listener.onOutputOpened(second, next, follows = previous)
        naturalChangeToNext()
        coordinator.onCommunicationChanged(true)
        listener.onOutputActive(second, next, true)
        listener.onOutputActive(first, previous, false)
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.interrupted")
        assertEquals(0, direct.calls.count { it == "takeOver" })
        coordinator.onCommunicationChanged(false)
        idle()
        assertEquals(1, direct.calls.count { it == "takeOver" })
    }

    // A1 (#314): a reused output still delivers the previous item's tail, about half a second of
    // ring, after the next item's output is registered. Media3 and the delivery position reach the
    // boundary within a few milliseconds of each other, in either order.

    @Test
    fun `the next item reaching the DAC before Media3 moves on keeps ACTIVE`() {
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "second")))
        val (first, second) = periodUids()
        val previous = checkNotNull(deliveredOutput)
        val next = Any()
        val from = published.size
        val listener = checkNotNull(direct.listener)
        listener.onOutputOpened(second, next, follows = previous)
        idle()
        listener.onOutputActive(second, next, true)
        listener.onOutputActive(first, previous, false)
        idle()
        naturalChangeToNext()
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
        assertOnlyActiveSince(from)
    }

    @Test
    fun `Media3 moving on before the next item reaches the DAC keeps ACTIVE`() {
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "second")))
        val (first, second) = periodUids()
        val previous = checkNotNull(deliveredOutput)
        val next = Any()
        val from = published.size
        val listener = checkNotNull(direct.listener)
        listener.onOutputOpened(second, next, follows = previous)
        idle()
        naturalChangeToNext()
        idle()
        listener.onOutputActive(second, next, true)
        listener.onOutputActive(first, previous, false)
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
        assertOnlyActiveSince(from)
    }

    @Test
    fun `items shorter than the ring hand over one by one without a gap`() {
        reachDirectActive(listOf("a", "b", "c", "d").map { mediaItem(mediaId = it) })
        val periods = (0 until 4).map { player.currentTimeline.getUidOfPeriod(it) }
        val tokens = listOf(checkNotNull(deliveredOutput), Any(), Any(), Any())
        val from = published.size
        val listener = checkNotNull(direct.listener)
        // The first item still plays while the next three are written into the reused output's ring.
        for (index in 1..3) listener.onOutputOpened(periods[index], tokens[index], follows = tokens[index - 1])
        idle()
        for (index in 1..3) {
            listener.onOutputActive(periods[index], tokens[index], true)
            listener.onOutputActive(periods[index - 1], tokens[index - 1], false)
            idle()
            naturalChangeToNext()
            idle()
        }
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
        assertOnlyActiveSince(from)
    }

    @Test
    fun `a next item that never reaches the DAC does not inherit ACTIVE`() {
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "second")))
        val (first, second) = periodUids()
        val previous = checkNotNull(deliveredOutput)
        val listener = checkNotNull(direct.listener)
        listener.onOutputOpened(second, Any(), follows = previous)
        idle()
        naturalChangeToNext()
        idle()
        listener.onOutputActive(first, previous, false) // the tail ran out, nothing of the second item followed
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.configured_not_playing")
    }

    @Test
    fun `repeating one item on a reused output keeps ACTIVE`() {
        reachDirectActive()
        val period = player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex)
        val previous = checkNotNull(deliveredOutput)
        val again = Any()
        val from = published.size
        val listener = checkNotNull(direct.listener)
        listener.onOutputOpened(period, again, follows = previous)
        idle()
        listener.onOutputActive(period, again, true)
        listener.onOutputActive(period, previous, false)
        idle()
        coordinator.onMediaItemTransition(player.currentMediaItem, androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
        assertOnlyActiveSince(from)
        listener.onOutputActive(period, again, false)
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
    }

    private fun periodUids(): Pair<Any, Any> =
        player.currentTimeline.getUidOfPeriod(0) to player.currentTimeline.getUidOfPeriod(1)

    /** What Media3 does at the end of an item; seekToNextMediaItem() would be a user discontinuity. */
    private fun naturalChangeToNext() {
        val next = player.currentPeriodIndex + 1
        playingPeriodIndex = next
        val item = player.currentTimeline.getWindow(next, androidx.media3.common.Timeline.Window()).mediaItem
        coordinator.onMediaItemTransition(item, androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
    }

    private fun assertOnlyActiveSince(index: Int) {
        val phases = published.drop(index).map { it.phase }
        assertTrue("Left ACTIVE while one item handed over to the next: $phases", phases.all { it == UsbOutputPhase.ACTIVE })
    }

    /** The token of the output [notifyDeliveredOutput] opened last. Tokens compare by identity. */
    private var deliveredOutput: Any? = null

    private fun notifyDeliveredOutput() {
        val uid = player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex)
        deliveredOutput = uid
        checkNotNull(direct.listener).onOutputOpened(uid)
        checkNotNull(direct.listener).onOutputActive(uid, active = true)
    }

    @Test
    fun `a retry after failure starts one takeover even when the old task is still queued`() {
        connect(dac)
        start(direct = direct)
        loadTrack()
        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        player.volume = 0.5f
        assertEquals(UsbOutputPhase.FAILED, status().phase)
        player.volume = 1f
        direct.deferTakeover = true
        player.play()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        direct.calls.clear()

        idle()

        assertEquals(direct.calls.toString(), 1, direct.calls.count { it == "takeOver" })
    }

    @Test
    fun `queued strict requests use the latest track and rebuild only once`() {
        connectDacWithMixer()
        start()
        loadTrack(sampleRateHz = 44_100)
        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
        player.setMediaItem(mediaItem(sampleRateHz = 48_000))
        player.play()
        playerCalls.clear()
        mixer.calls.clear()

        idle()

        assertEquals(1, playerCalls.count { it == "prepare" })
        assertEquals(1, mixer.calls.count { it == "profiles(${dac.id})" })
        strictOutput()
        idle()
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `returning direct USB to system output keeps the countdown across the rebuild`() {
        reachDirectActive()
        val timer = startCountdown()
        val countdown = timer.state
        val entry = player.currentMediaItem?.queueEntryId()
        direct.deferTakeover = true

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        val done = checkNotNull(direct.pendingRelease)
        assertEquals(androidx.media3.common.Player.STATE_IDLE, player.playbackState)
        assertEquals(entry, player.currentMediaItem?.queueEntryId())
        assertEquals(countdown, timer.state)

        done(RELEASED)
        idle()
        assertEquals(UsbOutputPhase.SYSTEM, status().phase)
        assertTrue("prepare" in playerCalls)
        assertEquals(countdown, timer.state)

        player.stop()
        idle()
        assertEquals(SleepTimerMode.OFF, timer.state.mode)
    }

    @Test
    fun `a queued reconfiguration does not inspect a DAC just returned while paused`() {
        reachDirectActive()
        player.pause()
        idle()

        // Queue reconfiguration behind the already due pause deadline.
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(30_001))
        direct.calls.clear()
        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
        idle()

        assertStatus(UsbOutputPhase.AVAILABLE, "direct_usb.available")
        assertFalse(player.playWhenReady)
        assertEquals(listOf("release"), direct.calls)
    }

    @Test
    fun `a Play that first recovers the DAC preserves the countdown`() {
        connectDacWithMixer()
        start(direct = direct)
        loadTrack()
        requestStrict()
        val timer = startCountdown()
        val countdown = timer.state
        direct.recoveryPending = true
        direct.deferRecovery = true

        player.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.recovering")
        assertEquals(countdown, timer.state)

        // A further Play while recovery is pending stops a re-prepared player again.
        player.pause()
        player.prepare()
        player.play()
        idle()
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertEquals(countdown, timer.state)

        direct.recoveryPending = false
        checkNotNull(direct.pendingRecovery)(DirectUsbRecoveryResult())
        idle()
        strictOutput()
        idle()
        assertTrue(player.playWhenReady)
        assertEquals(countdown, timer.state)
    }

    @Test
    fun `first use confirmation preserves the countdown across the waiting period`() {
        val device = UsbDeviceIdentity(1, 2, 3)
        assertCountdownSurvivesConsent(DirectUsbInspection.IntroductionNeeded("Test DAC", device), DIRECT_USB_INTRODUCTION)
    }

    @Test
    fun `fixed volume confirmation preserves the countdown across the waiting period`() {
        val device = UsbDeviceIdentity(1, 2, 3)
        assertCountdownSurvivesConsent(DirectUsbInspection.Ready("Test DAC", device), FIXED_VOLUME_CONFIRMATION)
    }

    private fun assertCountdownSurvivesConsent(inspection: DirectUsbInspection, code: String) {
        direct.inspection = inspection
        connect(dac)
        start(direct = direct)
        loadTrack()
        player.play()
        idle()
        val timer = startCountdown()
        val countdown = timer.state

        requestStrict()
        assertEquals(code, status().decisionCode)
        assertEquals(countdown, timer.state)
        assertTrue(answer(status(), true))
        idle()
        assertTrue(player.playWhenReady)
        assertEquals(countdown, timer.state)
    }

    @Test
    fun `a paused direct USB session can return the device without losing its countdown`() {
        reachDirectActive()
        val timer = startCountdown()
        val countdown = timer.state
        val returned = returnPausedDirectDevice()
        assertEquals(countdown, timer.state)

        returned(RELEASED)
        idle()

        assertEquals(UsbOutputPhase.AVAILABLE, status().phase)
        assertEquals(androidx.media3.common.Player.STATE_IDLE, player.playbackState)
        assertEquals(countdown, timer.state)

        player.clearMediaItems()
        idle()
        assertEquals(SleepTimerMode.OFF, timer.state.mode)
    }

    @Test
    fun `a countdown expiring during USB cleanup cancels the pending resume`() {
        reachDirectActive()
        var now = 0L
        lateinit var expire: () -> Unit
        val scheduler = SleepTimerScheduler { _, callback ->
            expire = callback
            {}
        }
        val timer = startCountdown(scheduler, clock = { now })
        direct.deferTakeover = true

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()
        val returned = checkNotNull(direct.pendingRelease)
        assertTrue(player.playWhenReady)

        now = checkNotNull(timer.state.deadlineElapsedRealtimeMs)
        expire()
        assertEquals(SleepTimerMode.OFF, timer.state.mode)
        assertFalse(player.playWhenReady)

        returned(RELEASED)
        idle()
        assertEquals(UsbOutputPhase.SYSTEM, status().phase)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `a failed USB return cancels the countdown even when the player is already paused and idle`() {
        reachDirectActive()
        val timer = startCountdown()
        val returned = returnPausedDirectDevice()
        assertEquals(SleepTimerMode.COUNTDOWN, timer.state.mode)

        returned(CLEANUP_FAILED)
        idle()

        assertEquals(UsbOutputPhase.FAILED, status().phase)
        assertEquals(SleepTimerMode.OFF, timer.state.mode)
    }

    @Test
    fun `a controller Stop after a paused USB return still cancels the countdown`() {
        reachDirectActive()
        val timer = startCountdown()
        returnPausedDirectDevice()(RELEASED)
        idle()
        assertEquals(SleepTimerMode.COUNTDOWN, timer.state.mode)
        val controllerPlayer = PlayOrderSessionPlayer(player, onStop = { timer.onPlayerStopping(forOutputReturn = false) })

        controllerPlayer.stop()
        idle()

        assertEquals(SleepTimerMode.OFF, timer.state.mode)
        assertFalse(timer.apply(SleepTimerRequest.Countdown(120_000, false)))
    }

    @Test
    fun `a paused USB return keeps an end-of-track request on the same queue entry`() {
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "second")))
        val timer = PlaybackSleepTimer(player, SleepTimerScheduler { _, _ -> {} }) {}
        sleepTimer = timer
        assertTrue(timer.apply(SleepTimerRequest.EndOfTrack(checkNotNull(player.currentMediaItem).queueEntryId())))
        val endOfTrack = timer.state

        returnPausedDirectDevice()(RELEASED)
        idle()
        assertEquals(endOfTrack, timer.state)
        assertTrue(player.pauseAtEndOfMediaItems)

        player.seekToNextMediaItem()
        idle()
        assertEquals(SleepTimerMode.OFF, timer.state.mode)
        assertFalse(player.pauseAtEndOfMediaItems)
    }

    private fun returnPausedDirectDevice(): (DirectUsbReleaseResult) -> Unit {
        direct.deferTakeover = true
        player.pause()
        idle()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(30))
        assertEquals(androidx.media3.common.Player.STATE_IDLE, player.playbackState)
        return checkNotNull(direct.pendingRelease)
    }

    private fun startCountdown(
        scheduler: SleepTimerScheduler = SleepTimerScheduler { _, _ -> {} },
        clock: () -> Long = android.os.SystemClock::elapsedRealtime,
    ): PlaybackSleepTimer = PlaybackSleepTimer(player, scheduler, clock) {}
        .also {
            sleepTimer = it
            assertTrue(it.apply(SleepTimerRequest.Countdown(120_000, false)))
        }

    private val direct = FakeDirectRoute()

    private fun reachDirectActive(
        items: List<MediaItem> = listOf(mediaItem()),
        rendererChecksDirectBoundaries: Boolean = false,
    ) {
        connect(dac)
        start(direct = direct, rendererChecksDirectBoundaries = rendererChecksDirectBoundaries)
        player.setMediaItems(items)
        player.prepare()
        idle()
        requestStrict()
        player.play()
        idle()
        notifyDeliveredOutput()
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
        playerCalls.clear()
        direct.calls.clear()
    }

    private fun requestIntroduction(): UsbOutputStatus {
        direct.inspection = DirectUsbInspection.IntroductionNeeded("Test DAC", UsbDeviceIdentity(1, 2, 3))
        connect(dac)
        start(direct = direct)
        loadTrack()
        requestStrict()
        assertStatus(UsbOutputPhase.SYSTEM, "direct_usb.introduction_pending_play")
        assertEquals(OutputDeclaration.SYSTEM_MIXED, status().declaration)
        player.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, DIRECT_USB_INTRODUCTION)
        assertEquals(OutputDeclaration.BIT_PERFECT_REQUESTED, status().declaration)
        assertFalse(player.playWhenReady)
        assertFalse("takeOver" in direct.calls || "requestPermission" in direct.calls)
        return status()
    }

    @Test
    fun `the exclusive output introduction precedes USB permission and can be cancelled`() {
        val first = requestIntroduction()
        assertTrue(answer(first, false))
        assertEquals(OutputDeclaration.SYSTEM_MIXED, status().declaration)
        player.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, DIRECT_USB_INTRODUCTION)
        assertFalse(answer(first, true))
        assertTrue(answer(status(), true))
        idle()
        assertTrue("introduced" in direct.calls)
        assertTrue("takeOver" in direct.calls)
    }

    @Test
    fun `an introduction for a disconnected DAC cannot start a replacement device`() {
        val first = requestIntroduction()
        direct.inspection = DirectUsbInspection.IntroductionNeeded("Other DAC", UsbDeviceIdentity(2, 2, 3))
        assertFalse(answer(first, true))
        idle()
        assertFalse("takeOver" in direct.calls || "introduced" in direct.calls)
    }

    @Test
    fun `clearing the queue invalidates a pending introduction`() {
        val first = requestIntroduction()
        player.clearMediaItems()
        idle()
        assertFalse(answer(first, true))
        assertFalse("takeOver" in direct.calls || "introduced" in direct.calls)
    }

    private fun requestFixedVolume(): UsbOutputStatus {
        direct.inspection = DirectUsbInspection.Ready("Fixed DAC", UsbDeviceIdentity(1, 2, 3))
        connect(dac)
        start(direct = direct)
        loadTrack()
        requestStrict()
        assertStatus(UsbOutputPhase.AVAILABLE, "direct_usb.available")
        player.play()
        idle()
        assertStatus(UsbOutputPhase.AVAILABLE, FIXED_VOLUME_CONFIRMATION)
        assertNull(status().failure)
        assertFalse(player.playWhenReady)
        assertFalse("takeOver" in direct.calls)
        return status()
    }

    private fun answer(prompt: UsbOutputStatus, accept: Boolean) =
        coordinator.answerUsbOutputConsent(prompt.generation, prompt.observedAtElapsedRealtimeMs, accept)

    @Test
    fun `cancelling consumes only that prompt and retry requires a fresh confirmation`() {
        val first = requestFixedVolume()
        assertTrue(answer(first, false))
        assertStatus(UsbOutputPhase.AVAILABLE, "direct_usb.available")
        assertFalse(answer(first, true))
        assertFalse("confirmed" in direct.calls)
        player.play()
        idle()
        val second = status()
        assertEquals(FIXED_VOLUME_CONFIRMATION, second.decisionCode)
        assertFalse(answer(first, true))
        assertTrue(answer(second, true))
        idle()
        assertEquals(1, direct.calls.count { it == "confirmed" })
        assertEquals(1, direct.calls.count { it == "takeOver" })
        assertTrue(player.playWhenReady)
        assertFalse(answer(second, true))
    }

    @Test
    fun `change of attached device invalidates a visible confirmation even for the same model`() {
        val first = requestFixedVolume()
        direct.inspection = DirectUsbInspection.Ready("Fixed DAC", UsbDeviceIdentity(9, 2, 3))
        assertFalse(answer(first, true))
        idle()
        assertFailed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.fixed_volume_confirmation_failed")
        assertFalse("takeOver" in direct.calls || "confirmed" in direct.calls)
    }

    @Test
    fun `clearing the queue with a confirmation open cannot authorize full-scale playback`() {
        val first = requestFixedVolume()
        player.clearMediaItems()
        idle()
        assertFalse(answer(first, true))
        assertFalse("takeOver" in direct.calls || "confirmed" in direct.calls)
    }

    @Test
    fun `without a bit-perfect mixer strict mode inspects the own path and takes over only to play`() {
        connect(dac)
        start(direct = direct)
        loadTrack()

        requestStrict()
        assertStatus(UsbOutputPhase.AVAILABLE, "direct_usb.available")
        assertEquals("JBL Flip 7", status().deviceName)
        assertEquals(listOf("inspect"), direct.calls)
        assertTrue(playerCalls.isEmpty())

        player.play()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.configured_not_playing")
        assertEquals(listOf("inspect", "inspect", "takeOver"), direct.calls)
        assertEquals(listOf("stop", "prepare", "play"), playerCalls.takeLast(3))
        assertTrue("The player plays on, now through the strict sink", player.playWhenReady)

        notifyDeliveredOutput()
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
    }

    @Test
    fun `a DAC that USB Host lists without an Android audio route goes to the own path`() {
        // #293: no AudioManager route used to mean no device, so the own path never looked.
        start(direct = direct)
        loadTrack()
        direct.usbAudioDevicePresent = true

        requestStrict()

        assertStatus(UsbOutputPhase.AVAILABLE, "direct_usb.available")
        assertEquals(listOf("inspect"), direct.calls)
    }

    @Test
    fun `with no USB audio device at all the reason stays that none is connected`() {
        start(direct = direct)
        loadTrack()

        requestStrict()

        assertFailed(UsbOutputFailure.NO_USB_AUDIO_DEVICE, "strict_usb.no_usb_audio_device")
        assertTrue(direct.calls.none { it == "inspect" })
    }

    @Test
    fun `a bit-perfect mixer keeps the official path`() {
        connectDacWithMixer()
        start(direct = direct)
        loadTrack()

        requestStrict()

        assertStatus(UsbOutputPhase.AVAILABLE, "strict_usb.bit_perfect_available")
        assertTrue(direct.calls.isEmpty())
    }

    @Test
    fun `on service start a missing USB permission is reported without a dialog`() {
        connect(dac)
        preferences.edit(commit = true) { putString(MODE_KEY, UsbOutputMode.STRICT_BIT_PERFECT.name) }
        player.setMediaItem(mediaItem())
        player.prepare()
        direct.inspection = DirectUsbInspection.PermissionNeeded("JBL Flip 7")

        start(direct = direct)
        idle()

        assertFailed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.permission_required")
        assertEquals(listOf("inspect", "release"), direct.calls)
        assertEquals("JBL Flip 7", status().deviceName)
    }

    @Test
    fun `the user's own action asks for USB permission, and a refusal fails closed`() {
        connect(dac)
        start(direct = direct)
        loadTrack()
        direct.inspection = DirectUsbInspection.PermissionNeeded("JBL Flip 7")
        direct.permissionGranted = false

        requestStrict()

        assertFailed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.permission_denied")
        assertEquals(listOf("inspect", "requestPermission", "release"), direct.calls)
    }

    @Test
    fun `a granted USB permission continues the attempt`() {
        connect(dac)
        start(direct = direct)
        loadTrack()
        direct.inspection = DirectUsbInspection.PermissionNeeded("JBL Flip 7")

        requestStrict()

        assertStatus(UsbOutputPhase.AVAILABLE, "direct_usb.available")
        assertEquals(listOf("inspect", "requestPermission", "inspect"), direct.calls)
    }

    @Test
    fun `a lossy track without catalog depth is preflighted on the own path`() {
        connect(dac)
        start(direct = direct)
        player.setMediaItem(mediaItem(bitDepth = 0, mimeType = "audio/mpeg", codec = "MP3"))
        player.prepare()
        idle()

        requestStrict()

        assertStatus(UsbOutputPhase.AVAILABLE, "direct_usb.available")
        assertTrue(direct.calls.contains("inspect"))
        assertNull(status().playbackQuality)
        assertTrue(reportedQualities.isEmpty())

        player.play()
        idle()
        notifyDeliveredOutput()
        idle()
        assertEquals(StrictUsbQuality.LOSSY_SOURCE, status().playbackQuality)
    }

    @Test
    fun `a device the own output cannot drive is named, not reported as a format problem`() {
        connect(dac)
        start(direct = direct)
        loadTrack()
        direct.inspection = DirectUsbInspection.Refused("speed_unsupported", deviceName = "Moondrop Echo-A")

        requestStrict()

        assertFailed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.speed_unsupported")
        assertEquals("Moondrop Echo-A", status().deviceName)
    }

    @Test
    fun `a format refusal keeps what the DAC offers for the reason`() {
        connect(dac)
        start(direct = direct)
        loadTrack(sampleRateHz = 44_100)
        val details = DirectUsbDetails(sourceBitDepth = 16, deviceSampleRatesHz = listOf(48_000..48_000))
        direct.inspection = DirectUsbInspection.Refused(
            "rate_unsupported",
            formatRefused = true,
            deviceName = "JBL Flip 7",
            details = details,
        )

        requestStrict()

        assertFailed(UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED, "direct_usb.rate_unsupported")
        assertEquals("JBL Flip 7", status().deviceName)
        assertEquals(details, status().directDetails)
    }

    @Test
    fun `a gate refusal names the item the gate checked`() {
        reachDirectActive()

        val details = DirectUsbDetails(sourceSampleRateHz = 44_100, sourceBitDepth = 16, deviceSampleRatesHz = listOf(48_000..48_000))
        checkNotNull(direct.listener).onFailed(
            DirectUsbFailure(DirectUsbFailure.Reason.NO_MATCHING_DIRECT_FORMAT, "the DAC's setting is 48000 Hz"),
            details,
        )
        idle()

        assertFailedAfterActive(UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED, "direct_usb.no_matching_direct_format", null)
        assertEquals(details, status().directDetails)
    }

    @Test
    fun `wire details follow the session through reconfiguration without switching the selected sink`() {
        reachDirectActive()
        direct.confirmedPlan = null
        checkNotNull(direct.listener).onWirePlanChanged()
        assertTrue(direct.streaming)
        assertNull(status().directDetails?.wireSampleRateHz)
        assertEquals(UsbOutputPhase.APPLYING, status().phase)

        direct.confirmedPlan = PLAN_48K_24.copy(sampleRateHz = 44_100)
        checkNotNull(direct.listener).onWirePlanChanged()
        assertEquals(44_100, status().directDetails?.wireSampleRateHz)
        assertEquals(UsbOutputPhase.ACTIVE, status().phase)
    }

    @Test
    fun `active evidence uses the same wire snapshot as the format it publishes`() {
        reachDirectActive()
        direct.afterReadingPlan = { direct.confirmedPlan = null }
        checkNotNull(direct.listener).onWirePlanChanged()
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
        assertEquals(48_000, status().directDetails?.wireSampleRateHz)
        checkNotNull(direct.listener).onWirePlanChanged()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.configured_not_playing")
    }

    @Test
    fun `the own output's status carries its wire format and that this build has it`() {
        reachDirectActive()

        assertEquals(48_000, status().directDetails?.wireSampleRateHz)
        assertEquals(24, status().directDetails?.wireBitDepth)
        assertTrue(status().directUsbAvailable)
    }

    @Test
    fun `without the own output the status says strict needs the official path`() {
        connectDacWithMixer()
        start()
        requestStrict()

        assertFalse(status().directUsbAvailable)
    }

    @Test
    fun `a failed takeover fails closed and gives the device back`() {
        connect(dac)
        start(direct = direct)
        loadTrack()
        direct.takeoverFailure = DirectUsbFailure(DirectUsbFailure.Reason.VOLUME_CONTROL_FAILED, "no readback")
        requestStrict()

        player.play()
        idle()

        assertFailed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.volume_control_failed")
        assertEquals("release", direct.calls.last())
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `a rate the clock refused at takeover keeps what the DAC offers`() {
        connect(dac)
        start(direct = direct)
        loadTrack()
        val failure = DirectUsbFailure(DirectUsbFailure.Reason.SAMPLE_RATE_UNSUPPORTED, "48000 Hz is not among clock 10's rates")
        val offered = DirectUsbDetails(sourceSampleRateHz = 48_000, deviceSampleRatesHz = listOf(44_100..44_100))
        direct.takeoverFailure = failure
        direct.takeoverDetails = failure to offered
        requestStrict()

        player.play()
        idle()

        assertFailed(UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED, "direct_usb.rate_unsupported")
        assertEquals(offered, status().directDetails)
    }

    @Test
    fun `the route coming back after a failure starts nothing until the device is plugged in again`() {
        connect(dac)
        start(direct = direct)
        loadTrack()
        direct.takeoverFailure = DirectUsbFailure(DirectUsbFailure.Reason.INTERFACE_CLAIM_FAILED, "busy")
        requestStrict()
        player.play()
        idle()
        direct.calls.clear()
        direct.takeoverFailure = null

        connect(audioDevice(id = 12))
        idle()
        assertTrue("Android shows the released device again", direct.calls.isEmpty())

        attach(usbDevice(UsbConstants.USB_CLASS_AUDIO))
        assertEquals(listOf("inspect"), direct.calls)
    }

    @Test
    fun `choosing strict mode again while the own output plays keeps playing on the same session`() {
        reachDirectActive()

        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
        idle()

        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
        assertEquals("The device is still held, so nothing is taken over again", listOf("inspect"), direct.calls)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `a USB device that is not audio changes nothing`() {
        reachDirectActive()
        val before = status()

        attach(usbDevice(UsbConstants.USB_CLASS_MASS_STORAGE))

        assertEquals(before, status())
        assertTrue(direct.calls.isEmpty())
        assertTrue(playerCalls.isEmpty())
    }

    @Test
    fun `another audio device attached while the own output plays changes nothing`() {
        reachDirectActive()
        val before = status()

        attach(usbDevice(UsbConstants.USB_CLASS_AUDIO))

        assertEquals(before, status())
        assertTrue(direct.calls.isEmpty())
        assertTrue(playerCalls.isEmpty())
    }

    @Test
    fun `a track transition on the own output publishes the next track's source`() {
        reachDirectActive(listOf(mediaItem(bitDepth = 16, mediaId = "first"), mediaItem(bitDepth = 24, mediaId = "second")))
        assertEquals("16-bit source", status().sourceFormat?.encoding)

        player.seekToNextMediaItem()
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        notifyDeliveredOutput()
        idle()

        assertEquals(UsbOutputPhase.ACTIVE, status().phase)
        assertEquals("24-bit source", status().sourceFormat?.encoding)
        assertTrue(direct.calls.isEmpty())
    }

    private fun attach(device: UsbDevice) {
        context.sendBroadcast(
            Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).setPackage(context.packageName).putExtra(UsbManager.EXTRA_DEVICE, device),
        )
        idle()
    }

    private fun usbDevice(deviceClass: Int): UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also { device ->
        ReflectionHelpers.setField(device, "mName", "/dev/bus/usb/001/00$deviceClass")
        ReflectionHelpers.setField(device, "mClass", deviceClass)
        ReflectionHelpers.setField(device, "mConfigurations", arrayOf<android.hardware.usb.UsbConfiguration>())
    }

    @Test
    fun `the playback thread's seek adjustment keeps the output opened after the seek`() {
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "second")))
        val reasons = java.util.Collections.synchronizedList(mutableListOf<Int>())
        realPlayer.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: androidx.media3.common.Player.PositionInfo,
                newPosition: androidx.media3.common.Player.PositionInfo,
                reason: Int,
            ) { reasons += reason }
        })
        player.seekToNextMediaItem()
        idle()
        // The output Media3 opens after the seek can report before the playback thread's own
        // report of that seek, a seek adjustment, reaches the main thread.
        notifyDeliveredOutput()
        idle()
        val deadline = System.nanoTime() + 5_000_000_000L
        while (androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT !in reasons && System.nanoTime() < deadline) {
            Thread.sleep(10)
            idle()
        }
        assertTrue("No seek adjustment arrived: $reasons", androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT in reasons)
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
    }

    @Test
    fun `a track transition keeps the own output`() {
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "second")))

        player.seekToNextMediaItem()
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        notifyDeliveredOutput()
        idle()

        assertFalse(playerCalls.contains("stop"))
        assertTrue(direct.calls.isEmpty())
        assertEquals(UsbOutputPhase.ACTIVE, status().phase)
    }

    @Test
    fun `lossy source awaiting direct USB introduction stays system mixed`() {
        direct.inspection = DirectUsbInspection.IntroductionNeeded("Test DAC", UsbDeviceIdentity(1, 2, 3))
        connect(dac)
        start(direct = direct)
        loadTrack(mediaItem(mimeType = "audio/mpeg"))
        requestStrict()

        assertStatus(UsbOutputPhase.SYSTEM, "direct_usb.introduction_pending_play")
        assertEquals(OutputDeclaration.SYSTEM_MIXED, status().declaration)
        assertNull(status().playbackQuality)
        assertTrue(reportedQualities.isEmpty())
    }

    @Test
    fun `a paused skip to a lossy item waits for Play before refusing`() {
        preferences.edit { putBoolean(PAUSE_WHEN_NOT_STRICT, true) }
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "lossy", mimeType = "audio/mpeg")),
            rendererChecksDirectBoundaries = true)
        player.pause()
        idle()
        player.seekToNextMediaItem()
        idle()

        assertFalse(player.playWhenReady)
        assertEquals("lossy", player.currentMediaItem?.mediaId)
        assertTrue(published.none { it.phase == UsbOutputPhase.FAILED })

        player.play()
        idle()
        assertStatus(UsbOutputPhase.FAILED, "strict_usb.pause_lossy_source")
        assertEquals(UsbOutputFailureOrigin.USER_PLAYBACK, status().failureOrigin)
    }

    @Test
    fun `disabling quality pause while the renderer waits releases the next buffer`() {
        preferences.edit { putBoolean(PAUSE_WHEN_NOT_STRICT, true) }
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "lossy", mimeType = "audio/mpeg")),
            rendererChecksDirectBoundaries = true)
        val audio = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AudioOutput::class.java)) { _, method, args ->
            when (method.name) {
                "write" -> { (args[0] as ByteBuffer).apply { position(limit()) }; true }
                else -> null
            }
        } as AudioOutput
        val sink = StrictPcmAudioSink(object : AudioOutputProvider by direct.provider {
            override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig) = outputConfig()
            override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput = audio
        }, beforePeriod = coordinator::directBoundaryAction)
        sink.configure(boundaryConfig(1))
        val upcoming = pcm()
        assertFalse(sink.handleBuffer(upcoming, 0, 1))

        preferences.edit { putBoolean(PAUSE_WHEN_NOT_STRICT, false) }
        idle()

        assertTrue(sink.handleBuffer(upcoming, 0, 1))
        assertFalse(upcoming.hasRemaining())
        assertEquals("first", player.currentMediaItem?.mediaId)
        assertTrue(published.none { it.phase == UsbOutputPhase.FAILED })
    }

    @Test
    fun `pausing during a renderer boundary still checks the upcoming track on Play`() {
        preferences.edit { putBoolean(PAUSE_WHEN_NOT_STRICT, true) }
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "lossy", mimeType = "audio/mpeg")),
            rendererChecksDirectBoundaries = true)
        val interruptions = PlaybackInterruptions()
        repository.addListener { interruptions.strictPaused(it, player.currentMediaItem) }
        val sink = StrictPcmAudioSink(object : AudioOutputProvider by direct.provider {
            override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig) = outputConfig()
            override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput =
                throw AssertionError("The pending pause decision let the next track open the DAC")
        }, beforePeriod = coordinator::directBoundaryAction)
        sink.play()
        sink.configure(boundaryConfig(1))
        val upcoming = pcm()
        assertFalse(sink.handleBuffer(upcoming, 0, 1))

        player.pause()
        sink.pause()
        idle()
        assertNull(interruptions.current.value)
        assertEquals("first", player.currentMediaItem?.mediaId)

        player.play()
        sink.play()
        idle()
        assertFalse(sink.handleBuffer(upcoming, 0, 1))
        idle()

        assertStatus(UsbOutputPhase.FAILED, "strict_usb.pause_lossy_source")
        assertEquals("lossy", interruptions.current.value?.trackTitle)
        assertTrue(upcoming.hasRemaining())
    }

    @Test
    fun `the renderer boundary pauses a lossy track once and explains the next track`() {
        preferences.edit { putBoolean(PAUSE_WHEN_NOT_STRICT, true) }
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "lossy", mimeType = "audio/mpeg")),
            rendererChecksDirectBoundaries = true)
        val interruptions = PlaybackInterruptions()
        repository.addListener { interruptions.strictPaused(it, player.currentMediaItem) }
        val boundary = boundaryConfig(1)
        coordinator.onMediaItemTransition(player.getMediaItemAt(1), Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        assertTrue(published.none { it.phase == UsbOutputPhase.FAILED })
        val action = checkNotNull(coordinator.directBoundaryAction(boundary))

        action { error("A quality pause must not release the upcoming buffer") }
        action { }
        idle()

        assertStatus(UsbOutputPhase.FAILED, "strict_usb.pause_lossy_source")
        assertEquals(UsbOutputFailureOrigin.TRACK_TRANSITION, status().failureOrigin)
        assertEquals(1, published.count { it.phase == UsbOutputPhase.FAILED })
        assertEquals("lossy", interruptions.current.value?.trackTitle)
    }

    @Test
    fun `repeated delivery for the same lossy period records one quality event`() {
        reachDirectActive(listOf(mediaItem(mimeType = "audio/mpeg")), rendererChecksDirectBoundaries = true)
        notifyDeliveredOutput()
        notifyDeliveredOutput()
        idle()

        assertEquals(StrictUsbQuality.LOSSY_SOURCE, status().playbackQuality)
        assertEquals(listOf(StrictUsbQuality.LOSSY_SOURCE), reportedQualities)
    }

    private fun boundaryConfig(index: Int): AudioSink.AudioSinkConfig {
        val timeline = player.currentTimeline
        return AudioSink.AudioSinkConfig.Builder(androidx.media3.common.Format.Builder()
            .setSampleMimeType("audio/raw").setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setSampleRate(48_000).setChannelCount(2).build())
            .setTimeline(timeline)
            .setMediaPeriodId(androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(timeline.getUidOfPeriod(index)))
            .build()
    }

    @Test
    fun `an ended trial lets the current song finish then switches the next to system output`() {
        // #291: the retained session skipped the only entitlement check (#119).
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "second")))
        strictAllowed = false
        idle()
        assertEquals("The current song plays on", UsbOutputPhase.ACTIVE, status().phase)

        player.seekToNextMediaItem()
        idle()

        assertEquals(UsbOutputMode.STRICT_BIT_PERFECT, status().mode)
        assertEquals("strict_usb.trial_system_output", status().decisionCode)
        assertTrue(player.playWhenReady)
        assertEquals(listOf("release"), direct.calls)
    }

    @Test
    fun `an entitled next track keeps the own output`() {
        reachDirectActive(listOf(mediaItem(mediaId = "first"), mediaItem(mediaId = "second")))

        player.seekToNextMediaItem()
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        notifyDeliveredOutput()
        idle()

        assertEquals(UsbOutputPhase.ACTIVE, status().phase)
        assertTrue(direct.calls.isEmpty())
    }

    @Test
    fun `an emptied queue no longer reports the own output as active`() {
        // #292: clearing the queue left ACTIVE while the device was still held.
        reachDirectActive()

        player.stop()
        player.clearMediaItems()
        idle()

        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.configured_not_playing")

        // A new queue is ACTIVE again only once its output opens and plays.
        player.setMediaItem(mediaItem(mediaId = "next"))
        player.prepare()
        player.play()
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        notifyDeliveredOutput()
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
    }

    @Test
    fun `pausing leaves ACTIVE and playing returns to it without a new takeover`() {
        reachDirectActive()

        player.pause()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.configured_not_playing")

        player.play()
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
        assertTrue(direct.calls.isEmpty())
    }

    @Test
    fun `returning to system output gives the device back and rebuilds the player`() {
        reachDirectActive()

        coordinator.requestMode(UsbOutputMode.SYSTEM)
        idle()

        assertStatus(UsbOutputPhase.SYSTEM, "system_audio_route")
        assertEquals(listOf("release"), direct.calls)
        assertTrue(playerCalls.containsAll(listOf("stop", "prepare")))
        assertFalse(direct.streaming)
    }

    @Test
    fun `a session failure fails closed with its reason`() {
        reachDirectActive()

        checkNotNull(direct.listener).onFailed(DirectUsbFailure(DirectUsbFailure.Reason.DEVICE_DISCONNECTED, "unplugged"))
        idle()

        assertFailedAfterActive(UsbOutputFailure.DEVICE_DISCONNECTED, "direct_usb.device_disconnected", UsbOutputFailureOrigin.ROUTE_CHANGE)
        assertEquals(listOf("release"), direct.calls)
    }

    @Test
    fun `an old output notification cannot reactivate an empty or replaced queue`() {
        reachDirectActive()
        val old = player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex)
        checkNotNull(direct.listener).onOutputOpened(old)
        player.stop()
        player.clearMediaItems()
        idle()
        assertStatus(UsbOutputPhase.APPLYING, "direct_usb.configured_not_playing")

        player.setMediaItem(mediaItem(mediaId = "replacement"))
        player.prepare()
        player.play()
        checkNotNull(direct.listener).onOutputOpened(old)
        idle()
        assertEquals(UsbOutputPhase.APPLYING, status().phase)
        notifyDeliveredOutput()
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "direct_usb.active")
    }

    @Test
    fun `device addition rechecks the route after accepting the introduction`() {
        assertDeviceAdditionRechecksRoute(requestIntroduction())
    }

    @Test
    fun `device addition rechecks the route after accepting fixed volume`() {
        assertDeviceAdditionRechecksRoute(requestFixedVolume())
    }

    private fun assertDeviceAdditionRechecksRoute(prompt: UsbOutputStatus) {
        direct.deferTakeover = true
        assertTrue(answer(prompt, true))
        idle()
        assertNotNull(direct.pendingTakeover)
        assertFalse(direct.streaming)

        mixer.profiles[dac.id] = Result.success(listOf(MIXER_48K_16))
        announceDacAdded()
        idle()

        assertNotNull("device addition should request release before switching to the official mixer", direct.pendingRelease)
        checkNotNull(direct.pendingRelease).invoke(RELEASED)
        idle()
        assertFalse(status().decisionCode.startsWith("direct_usb."))
    }

    @Test
    fun `device addition alone does not retry a failed and released takeover`() {
        failAndReleaseTakeover()
        val failure = status()
        announceDacAdded()
        idle()

        assertEquals(failure, status())
        assertTrue(direct.calls.isEmpty())
    }

    @Test
    fun `physical USB insertion rechecks the route after a failed and released takeover`() {
        failAndReleaseTakeover()
        attach(usbDevice(UsbConstants.USB_CLASS_AUDIO))
        idle()

        assertEquals(UsbOutputPhase.AVAILABLE, status().phase)
        assertFalse(status().decisionCode.startsWith("direct_usb."))
        assertFalse("takeOver" in direct.calls)
    }

    private fun announceDacAdded() {
        // The mixer is re-enumerated. Deliver only the addition, without a physical attach broadcast.
        shadowOf(audioManager).removeOutputDevice(dac, false)
        shadowOf(audioManager).addOutputDevice(dac, true)
    }

    private fun failAndReleaseTakeover() {
        connect(dac)
        start(direct = direct)
        loadTrack()
        direct.takeoverFailure = DirectUsbFailure(DirectUsbFailure.Reason.VOLUME_CONTROL_FAILED, "no readback")
        requestStrict()
        player.play()
        idle()
        assertFailed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.volume_control_failed")
        assertEquals("release", direct.calls.last())
        direct.takeoverFailure = null
        direct.calls.clear()
        mixer.profiles[dac.id] = Result.success(listOf(MIXER_48K_16))
    }

    @Test
    fun `official mixer arriving during takeover waits for confirmed release`() {
        beginHostOnlyTakeover()
        val obsolete = checkNotNull(direct.pendingTakeover)
        mixer.profiles[dac.id] = Result.success(listOf(MIXER_48K_16))
        shadowOf(audioManager).addOutputDevice(dac, true)
        idle()
        val release = checkNotNull(direct.pendingRelease)
        assertFalse(direct.streaming)
        assertFalse(playerCalls.contains("prepare"))
        obsolete(null)
        idle()
        assertFalse(playerCalls.contains("prepare"))
        release(RELEASED)
        idle()
        assertTrue(playerCalls.contains("prepare"))
        assertFalse(status().decisionCode.startsWith("direct_usb."))
    }

    @Test
    fun `official mixer visible before notification does not bypass a failed release`() {
        beginHostOnlyTakeover()
        connectDacWithMixer() // The mixer is visible, but Android has not delivered its callback.
        direct.streaming = true
        checkNotNull(direct.pendingTakeover).invoke(null)
        idle()
        direct.recoveryPending = true
        checkNotNull(direct.pendingRelease).invoke(CLEANUP_FAILED)
        idle()
        assertFailed(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.usb_transfer_failed")
        requestStrict()
        assertFailedAfterActive(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.usb_transfer_failed", UsbOutputFailureOrigin.USER_MODE_CHANGE)
        assertFalse(playerCalls.contains("prepare"))
    }

    private fun beginHostOnlyTakeover() {
        start(direct = direct)
        loadTrack()
        direct.usbAudioDevicePresent = true
        direct.deferTakeover = true
        requestStrict()
        player.play()
        idle()
        checkNotNull(direct.pendingTakeover)
        playerCalls.clear()
    }

    @Test
    @Config(shadows = [InspectionConnectionShadow::class])
    fun `revocation during descriptor inspection closes the connection and fails before takeover`() {
        withInspectionRoute { route, drainControl ->
            start(direct = route)
            loadTrack()
            requestStrict()
            repeat(3) { drainControl(); idle() } // Host presence, eligible device, then descriptors.
            assertStatus(UsbOutputPhase.FAILED, "direct_usb.usb_permission_revoked")
            assertEquals(1, InspectionConnectionShadow.closes)
            assertFalse(player.playWhenReady)
        }
    }

    @Test
    @Config(shadows = [InspectionConnectionShadow::class])
    fun `an unexpected probe failure still answers and lets release finish`() {
        attachUsbHardware("/dev/bus/usb/001/002", vendorId = 0x1234, productId = 0x5678, configurationIds = listOf(1))
        val memory = PreferencesDirectUsbVolumeMemory(context)
        assertTrue(memory.confirmIntroduction())
        val control = Executors.newSingleThreadScheduledExecutor()
        InspectionConnectionShadow.worker = control.submit<Thread> { Thread.currentThread() }.get(5, TimeUnit.SECONDS)
        InspectionConnectionShadow.closes = 0
        InspectionConnectionShadow.configurationReads = 0
        InspectionConnectionShadow.descriptors = inspectionDescriptors(false)
        var speedQueries = 0
        val route = AndroidDirectUsbRoute(context, PreferencesTakeoverMarkerStore(context), DirectUsbVolumeControl(), memory, control) {
            speedQueries++
            throw IllegalArgumentException("probe defect")
        }
        try {
            var decision: Result<DirectUsbInspection>? = null
            route.inspect(SourcePcmFormat(48_000, 16, 2), { true }) { decision = it }
            repeat(4) { control.submit {}.get(5, TimeUnit.SECONDS); idle() }
            assertEquals("bus speed must have been queried", 1, speedQueries)
            var released = false
            route.release { released = true }
            repeat(4) { control.submit {}.get(5, TimeUnit.SECONDS); idle() }
            assertTrue(decision?.exceptionOrNull() is IllegalArgumentException)
            assertTrue(released)
            assertEquals(1, InspectionConnectionShadow.closes)
        } finally {
            route.close(); control.shutdown(); control.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @Test
    @Config(shadows = [InspectionConnectionShadow::class])
    fun `multi configuration inspection queries the DAC on USB control and delivers Ready on main`() {
        withInspectionRoute(ready = true, multipleConfigurations = true) { route, drainControl ->
            var decision: DirectUsbInspection? = null
            route.inspect(SourcePcmFormat(48_000, 16, 2), { true }) {
                assertSame(Looper.getMainLooper(), Looper.myLooper())
                decision = it.getOrThrow()
            }
            drainControl()
            idle() // Accept the device and schedule its descriptor read.
            drainControl()
            assertNull(decision)
            idle()
            assertTrue(decision is DirectUsbInspection.Ready)
            assertEquals(1, InspectionConnectionShadow.configurationReads)
            assertEquals(0, InspectionConnectionShadow.closes)
            var released = false
            route.release { released = true }
            route.close()
            assertFalse(released)
            drainControl()
            idle()
            assertTrue(released)
            assertEquals(1, InspectionConnectionShadow.closes)
        }
    }

    @Test
    @Config(shadows = [InspectionConnectionShadow::class])
    fun `changing to system after the descriptor read discards the prepared connection`() {
        withInspectionRoute(ready = true) { route, drainControl ->
            start(direct = route)
            loadTrack()
            player.play()
            requestStrict()
            repeat(2) { drainControl(); idle() }
            drainControl() // Ready is queued on main; the new mode wins before it is delivered.
            coordinator.requestMode(UsbOutputMode.SYSTEM)
            idle()
            drainControl()
            assertEquals(UsbOutputMode.SYSTEM, status().mode)
            assertFalse(route.streaming)
            assertEquals(1, InspectionConnectionShadow.closes)
        }
    }

    @Test
    @Config(shadows = [InspectionConnectionShadow::class])
    fun `replacing the item while ready is queued only publishes the new formats decision`() {
        withInspectionRoute(ready = true) { route, drainControl ->
            start(direct = route)
            loadTrack()
            requestStrict()
            repeat(2) { drainControl(); idle() }
            drainControl()
            loadTrack(sampleRateHz = 44_100) // Only the original item fits this 48 kHz fixture.
            repeat(3) { drainControl(); idle() }
            assertStatus(UsbOutputPhase.FAILED, "direct_usb.rate_unsupported")
            assertTrue(published.none { it.decisionCode == "direct_usb.available" })
            assertEquals(2, InspectionConnectionShadow.closes)
        }
    }

    @Test
    @Config(shadows = [InspectionConnectionShadow::class])
    fun `an interruption during a pending inspection prevents takeover`() {
        withInspectionRoute(ready = true) { route, drainControl ->
            start(direct = route)
            loadTrack()
            player.play()
            requestStrict()
            repeat(2) { drainControl(); idle() }
            drainControl()
            coordinator.onCommunicationChanged(true)
            idle()
            drainControl()
            assertStatus(UsbOutputPhase.APPLYING, "direct_usb.interrupted")
            assertFalse(route.streaming)
            assertEquals(1, InspectionConnectionShadow.closes)
        }
    }

    @Test
    @Config(shadows = [InspectionConnectionShadow::class])
    fun `closing the route discards a queued ready result before acknowledging release`() {
        withInspectionRoute(ready = true) { route, drainControl ->
            route.inspect(SourcePcmFormat(48_000, 16, 2), { true }) { throw AssertionError("obsolete inspection delivered") }
            drainControl()
            idle()
            drainControl()
            var released = false
            route.release { released = true }
            route.close()
            idle()
            assertFalse(released)
            drainControl()
            idle()
            assertTrue(released)
            assertEquals(1, InspectionConnectionShadow.closes)
        }
    }

    @Test
    @Config(shadows = [InspectionConnectionShadow::class])
    fun `disconnect before applying a ready inspection closes the handle and enumerates again`() {
        withInspectionRoute(ready = true) { route, drainControl ->
            val decisions = mutableListOf<DirectUsbInspection>()
            val manager = context.getSystemService(UsbManager::class.java)
            val device = manager.deviceList.values.single()
            route.inspect(SourcePcmFormat(48_000, 16, 2), { true }) { decisions += it.getOrThrow() }
            drainControl()
            idle() // Schedule the descriptor read for the attached DAC.
            context.sendBroadcast(Intent(UsbManager.ACTION_USB_DEVICE_DETACHED).putExtra(UsbManager.EXTRA_DEVICE, device))
            drainControl() // Ready is queued behind the detach broadcast on main.
            shadowOf(manager).removeUsbDevice(device)
            idle()
            drainControl()
            idle()
            assertEquals(listOf(DirectUsbInspection.NoDevice), decisions)
            assertEquals(1, InspectionConnectionShadow.closes)
        }
    }

    @Test
    @Config(shadows = [InspectionConnectionShadow::class])
    fun `disconnect after publishing available revokes the paused host-only DAC`() {
        withInspectionRoute(ready = true) { route, drainControl ->
            start(direct = route)
            loadTrack()
            requestStrict()
            repeat(3) { drainControl(); idle() }
            assertStatus(UsbOutputPhase.AVAILABLE, "direct_usb.available")
            val manager = context.getSystemService(UsbManager::class.java)
            val device = manager.deviceList.values.single()
            shadowOf(manager).removeUsbDevice(device)
            context.sendBroadcast(Intent(UsbManager.ACTION_USB_DEVICE_DETACHED).putExtra(UsbManager.EXTRA_DEVICE, device))
            idle()
            drainControl()
            idle()
            assertEquals(UsbOutputPhase.FAILED, status().phase)
            assertEquals(UsbOutputFailure.DEVICE_DISCONNECTED, status().failure)
            assertEquals(UsbOutputFailureOrigin.ROUTE_CHANGE, status().failureOrigin)
            assertEquals(1, InspectionConnectionShadow.closes)
            assertFalse(player.playWhenReady)
        }
    }

    @Test
    @Config(shadows = [InspectionConnectionShadow::class])
    fun `the real session forwards the pending and completed wire plan to the route listener`() {
        attachUsbHardware("/dev/bus/usb/001/002", vendorId = 0x1234, productId = 0x5678,
            interfaces = listOf(1 to 0, 2 to 0, 2 to 1, 2 to 2))
        val memory = PreferencesDirectUsbVolumeMemory(context)
        val device = context.getSystemService(UsbManager::class.java).deviceList.values.single()
        assertTrue(memory.confirmIntroduction())
        assertTrue(memory.confirmFixedVolume(UsbDeviceIdentity(device.deviceId, device.vendorId, device.productId)))
        InspectionConnectionShadow.descriptors = inspectionDescriptors(false).apply {
            // Model fixed volume, and fixed 44.1 / 48 kHz in the two streaming alternate settings.
            this[104] = 0 // feature unit's master mute and volume bits
            this[141] = 0x44
            this[142] = 0xac.toByte()
            this[156] = 0 // first endpoint's sampling-frequency control bit
            this[199] = 0 // second endpoint's sampling-frequency control bit
        }
        val control = Executors.newSingleThreadScheduledExecutor()
        InspectionConnectionShadow.worker = control.submit<Thread> { Thread.currentThread() }.get(5, TimeUnit.SECONDS)
        val reclaiming = CountDownLatch(1)
        val reclaimed = CountDownLatch(1)
        val route = AndroidDirectUsbRoute(context, PreferencesTakeoverMarkerStore(context), DirectUsbVolumeControl(),
            memory, control, streams = UsbStreamFactory { _, plan ->
                UsbStreamFactory.Creation.Created(object : UsbStream {
                    override fun start() = true
                    override fun write(epoch: Long, buffer: ByteBuffer, offset: Int, size: Int) = size
                    override fun setRunning(epoch: Long, running: Boolean) = Unit
                    override fun markEndOfStream(epoch: Long) = Unit
                    override fun retireOutput() = UsbStreamEngine.FIRST_EPOCH + 1
                    override fun readStats() = null
                    override fun destroy(timeoutMs: Int): Boolean {
                        if (plan.sampleRateHz == 48_000) {
                            reclaiming.countDown()
                            check(reclaimed.await(5, TimeUnit.SECONDS))
                        }
                        return true
                    }
                })
            },
            busSpeed = { UsbStreamEngine.SpeedQuery.Answered(UsbBusSpeed.FULL) },
        )
        fun drain() {
            control.submit {}.get(5, TimeUnit.SECONDS)
            idle()
        }
        try {
            var inspection: DirectUsbInspection? = null
            route.inspect(SourcePcmFormat(48_000, 16, 2), { true }) { inspection = it.getOrThrow() }
            repeat(2) { drain() }
            assertTrue(inspection.toString(), inspection is DirectUsbInspection.Ready)
            var takeover: Result<Unit>? = null
            route.takeOver { failure ->
                takeover = if (failure == null) Result.success(Unit) else Result.failure(AssertionError(failure))
            }
            drain()
            checkNotNull(takeover).getOrThrow()
            assertEquals(48_000, route.currentWirePlan?.sampleRateHz)

            val notifications = mutableListOf<Int?>()
            route.listener = object : DirectUsbRoute.Listener {
                override fun onFailed(failure: DirectUsbFailure, details: DirectUsbDetails?, periodUid: Any?, output: Any?) {
                    throw AssertionError(failure)
                }
                override fun onWirePlanChanged() {
                    assertSame(Looper.getMainLooper().thread, Thread.currentThread())
                    notifications += route.currentWirePlan?.sampleRateHz
                }
            }
            val format = Format.Builder().setSampleRate(44_100).setChannelCount(2)
                .setPcmEncoding(C.ENCODING_PCM_16BIT).build()
            val provider = route.provider
            val output = provider.getAudioOutput(provider.getOutputConfig(AudioOutputProvider.FormatConfig.Builder(format).build()))
            assertTrue(reclaiming.await(5, TimeUnit.SECONDS))
            idle()
            assertEquals(listOf<Int?>(null), notifications)

            reclaimed.countDown()
            drain()
            assertEquals(listOf<Int?>(null, 44_100), notifications)
            output.release()
        } finally {
            reclaimed.countDown()
            route.close()
            control.shutdown()
            assertTrue(control.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    private fun withInspectionRoute(
        ready: Boolean = false,
        multipleConfigurations: Boolean = false,
        test: (AndroidDirectUsbRoute, () -> Unit) -> Unit,
    ) {
        val configurationIds = if (multipleConfigurations) listOf(2, 1) else listOf(1)
        attachUsbHardware("/dev/bus/usb/001/002", vendorId = 0x1234, productId = 0x5678, configurationIds = configurationIds)
        val memory = PreferencesDirectUsbVolumeMemory(context)
        assertTrue(memory.confirmIntroduction())
        val control = Executors.newSingleThreadScheduledExecutor()
        val worker = control.submit<Thread> { Thread.currentThread() }.get(5, TimeUnit.SECONDS)
        InspectionConnectionShadow.worker = worker
        InspectionConnectionShadow.closes = 0
        InspectionConnectionShadow.configurationReads = 0
        InspectionConnectionShadow.descriptors = if (ready) inspectionDescriptors(multipleConfigurations) else null
        val route = AndroidDirectUsbRoute(context, PreferencesTakeoverMarkerStore(context), DirectUsbVolumeControl(), memory, control) {
            assertSame(worker, Thread.currentThread())
            UsbStreamEngine.SpeedQuery.Answered(UsbBusSpeed.FULL)
        }
        // Drain exactly one round of queued I/O at a time, independently of Robolectric's main looper.
        var resumeWorker = CountDownLatch(1)
        val initialGate = resumeWorker
        control.execute { initialGate.await() }
        try {
            test(route) {
                val parked = CountDownLatch(1)
                val nextGate = CountDownLatch(1)
                control.execute { parked.countDown(); nextGate.await() }
                resumeWorker.countDown()
                resumeWorker = nextGate
                assertTrue(parked.await(5, TimeUnit.SECONDS))
            }
        } finally {
            route.close()
            resumeWorker.countDown()
            control.shutdown()
            assertTrue(control.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    private fun inspectionDescriptors(multipleConfigurations: Boolean): ByteArray {
        val jbl = File("../usb-engine/src/test/resources/descriptors/jbl-flip-7-0ecb-2107.hex")
            .readLines().joinToString("").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        if (!multipleConfigurations) return jbl
        val device = jbl.copyOfRange(0, 18)
        device[17] = 2 // bNumConfigurations
        // Configuration 2 comes first and has only a vendor interface. Only configuration 1 can give Ready.
        val vendorConfiguration = byteArrayOf(
            9, 2, 18, 0, 1, 2, 0, 0x80.toByte(), 50,
            9, 4, 0, 0, 0, 0xff.toByte(), 0, 0, 0,
        )
        return device + vendorConfiguration + jbl.copyOfRange(device.size, jbl.size)
    }

    @Test
    fun `an unavailable host list cannot crash a strict playback request`() {
        start(direct = direct)
        loadTrack()
        direct.deviceListError = IllegalStateException("USB service unavailable")
        requestStrict()
        assertStatus(UsbOutputPhase.FAILED, "direct_usb.usb_transfer_failed")
        assertFalse("takeOver" in direct.calls)
    }

    @Test
    fun `a persisted recovery marker blocks another device until its own device is unplugged`() {
        attachUsbHardware("/dev/bus/usb/001/002", vendorId = 0x1234, productId = 0x5678)
        val manager = context.getSystemService(UsbManager::class.java)
        val device = manager.deviceList.values.single()
        val original = TakeoverMarker(UsbDeviceIdentity(device.deviceId, device.vendorId, device.productId), -2560, false)
        val store = PreferencesTakeoverMarkerStore(context)
        assertNotNull(store.acquire(original.device))
        assertTrue(store.write(original))
        assertFalse(store.finish(allReleased = false))
        // The same process keeps blocking after its own failed release.
        assertNull(store.acquire(original.device))

        val reopened = PreferencesTakeoverMarkerStore(context)
        val other = UsbDeviceIdentity(device.deviceId + 1, 22, 33)
        assertNull(reopened.acquire(other))
        val prefs = context.getSharedPreferences("direct_usb_takeover", Context.MODE_PRIVATE)
        assertEquals(-2560, prefs.getInt("volume_before", 0))
        shadowOf(manager).removeUsbDevice(device)
        assertEquals(TakeoverMarker(other, null, null), reopened.acquire(other))
        assertTrue(reopened.finish(allReleased = true))
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `a marker a dead process left is taken over by the same connection with its saved volume`() {
        attachUsbHardware("/dev/bus/usb/001/002", vendorId = 0x1234, productId = 0x5678)
        val device = context.getSystemService(UsbManager::class.java).deviceList.values.single()
        val original = TakeoverMarker(UsbDeviceIdentity(device.deviceId, device.vendorId, device.productId), -2560, true)
        val store = PreferencesTakeoverMarkerStore(context)
        assertNotNull(store.acquire(original.device))
        assertTrue(store.write(original))
        // The process dies here: nothing finishes the slot, and the DAC stays attached.

        val restarted = PreferencesTakeoverMarkerStore(context)
        assertTrue(restarted.isOccupied())
        assertEquals(original, restarted.acquire(original.device))
        assertTrue(restarted.finish(allReleased = true))
        assertTrue(context.getSharedPreferences("direct_usb_takeover", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    fun `a marker is read back with its saved USB configuration`() {
        attachUsbHardware("/dev/bus/usb/001/002", vendorId = 0x1234, productId = 0x5678)
        val device = context.getSystemService(UsbManager::class.java).deviceList.values.single()
        val identity = UsbDeviceIdentity(device.deviceId, device.vendorId, device.productId)
        val original = TakeoverMarker(identity, -2560, true, controlInterface = 1, configurationValue = 7)
        assertTrue(PreferencesTakeoverMarkerStore(context).write(original))

        val restarted = PreferencesTakeoverMarkerStore(context)
        assertEquals(original, restarted.recoveryRecord())
        assertNull(restarted.acquire(identity, controlInterface = 1, configurationValue = 2))
        assertEquals(original, restarted.recoveryRecord())
        assertEquals(original, restarted.acquire(identity, controlInterface = 1, configurationValue = 7))
        assertTrue(restarted.finish(allReleased = true))
    }

    private class FakeDirectRoute : DirectUsbRoute {
        val calls = mutableListOf<String>()
        var inspection: DirectUsbInspection = DirectUsbInspection.Ready("JBL Flip 7")
        override fun confirmIntroduction(expected: UsbDeviceIdentity): Boolean {
            val current = inspection as? DirectUsbInspection.IntroductionNeeded ?: return false
            if (current.device != expected) return false
            calls += "introduced"
            inspection = DirectUsbInspection.Ready(current.deviceName)
            return true
        }
        override fun confirmFixedVolume(expected: UsbDeviceIdentity): Boolean {
            val current = inspection as? DirectUsbInspection.Ready ?: return false
            if (current.needsFixedVolumeConsent != expected) return false
            calls += "confirmed"
            inspection = current.copy(needsFixedVolumeConsent = null)
            return true
        }
        var permissionGranted = true
        var beforePermissionResult: (() -> Unit)? = null
        var takeoverFailure: DirectUsbFailure? = null
        override fun readings() = DirectUsbReadings(48000, 24, 3, 2, "uac1", "adaptive", -30.0, 0, 0, 0, 0)
        var deferTakeover = false
        var pendingTakeover: ((DirectUsbFailure?) -> Unit)? = null
        var pendingRelease: ((DirectUsbReleaseResult) -> Unit)? = null
        var usbAudioDevicePresent = false
        var deferPermission = false
        var pendingPermission: ((Boolean) -> Unit)? = null
        var deferRecovery = false
        var pendingRecovery: ((DirectUsbRecoveryResult) -> Unit)? = null
        var recoveryResult = DirectUsbRecoveryResult(UsbOutputFailure.PLATFORM_ERROR, "direct_usb.usb_transfer_failed")

        override fun recover(onDone: (DirectUsbRecoveryResult) -> Unit) {
            calls += "recover"
            if (deferRecovery) pendingRecovery = onDone else onDone(recoveryResult)
        }

        override val provider: AudioOutputProvider = object : AudioOutputProvider {
            override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig) = throw UnsupportedOperationException()

            override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig) = throw UnsupportedOperationException()

            override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput = throw UnsupportedOperationException()

            override fun addListener(listener: AudioOutputProvider.Listener) = Unit

            override fun removeListener(listener: AudioOutputProvider.Listener) = Unit

            override fun release() = Unit
        }

        private var prepared: DirectUsbInspection.Ready? = null
        override val hasSelectedDevice: Boolean get() = prepared != null || streaming
        var confirmedPlan: StreamingPlan? = PLAN_48K_24
        var afterReadingPlan: (() -> Unit)? = null
        override val currentWirePlan: StreamingPlan? get() = confirmedPlan.takeIf { streaming }.also { afterReadingPlan?.invoke() }
        override var streaming = false
        override var recoveryPending = false
        override var lastCleanup: CleanupRecord? = null
        override var listener: DirectUsbRoute.Listener? = null

        override fun onSinkConfigured(config: AudioSink.AudioSinkConfig) = Unit

        var deviceListError: IllegalStateException? = null
        var deferInspection = false
        val pendingInspections = mutableListOf<PendingInspection>()

        data class PendingInspection(
            val source: SourcePcmFormat,
            val isCurrent: () -> Boolean,
            val finish: (DirectUsbInspection) -> Unit,
        )

        override fun inspect(source: SourcePcmFormat, isCurrent: () -> Boolean, onDone: (Result<DirectUsbInspection>) -> Unit) {
            calls += "inspect"
            val finish: (DirectUsbInspection) -> Unit = { result ->
                if (isCurrent()) prepared = result as? DirectUsbInspection.Ready
                onDone(Result.success(result))
            }
            if (deferInspection) pendingInspections += PendingInspection(source, isCurrent, finish) else finish(inspection)
        }

        override fun hasUsbAudioDevice(onDone: (Result<Boolean>) -> Unit) {
            onDone(deviceListError?.let { Result.failure(it) } ?: Result.success(usbAudioDevicePresent))
        }

        override fun requestPermission(forRecovery: Boolean, onResult: (granted: Boolean) -> Unit) {
            calls += "requestPermission"
            if (deferPermission) {
                pendingPermission = onResult
                return
            }
            if (permissionGranted) inspection = DirectUsbInspection.Ready("JBL Flip 7")
            beforePermissionResult?.invoke()
            onResult(permissionGranted)
        }

        var takeoverDetails: Pair<DirectUsbFailure, DirectUsbDetails>? = null

        override fun detailsFor(failure: DirectUsbFailure): DirectUsbDetails? = takeoverDetails?.takeIf { it.first === failure }?.second

        override fun takeOver(onDone: (DirectUsbFailure?) -> Unit) {
            calls += "takeOver"
            if (deferTakeover) {
                pendingTakeover = onDone
                return
            }
            val failure = takeoverFailure
            streaming = failure == null
            onDone(failure)
        }

        override fun release(onReleased: ((DirectUsbReleaseResult) -> Unit)?) {
            calls += "release"
            prepared = null
            streaming = false
            if (deferTakeover) pendingRelease = onReleased else onReleased?.invoke(RELEASED)
        }

        override fun close() = Unit
    }

    private fun status(): UsbOutputStatus = repository.snapshot()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun connect(device: AudioDeviceInfo) = shadowOf(audioManager).addOutputDevice(device, false)

    private fun connectDacWithMixer() {
        connect(dac)
        mixer.profiles[dac.id] = Result.success(listOf(MIXER_48K_16))
    }

    private fun attachUsbHardware(
        name: String,
        vendorId: Int,
        productId: Int,
        configurationIds: List<Int> = listOf(1),
        interfaces: List<Pair<Int, Int>> = emptyList(),
    ) {
        val device = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", name)
        ReflectionHelpers.setField(device, "mVendorId", vendorId)
        ReflectionHelpers.setField(device, "mProductId", productId)
        ReflectionHelpers.setField(device, "mClass", UsbConstants.USB_CLASS_AUDIO)
        ReflectionHelpers.setField(device, "mVersion", "1.10")
        val configurations = configurationIds.map { id ->
            Shadow.newInstanceOf(UsbConfiguration::class.java).also { configuration ->
                ReflectionHelpers.setField(configuration, "mId", id)
                ReflectionHelpers.setField(configuration, "mInterfaces", interfaces.map { (number, alternate) ->
                    Shadow.newInstanceOf(UsbInterface::class.java).also {
                        ReflectionHelpers.setField(it, "mId", number)
                        ReflectionHelpers.setField(it, "mAlternateSetting", alternate)
                    }
                }.toTypedArray())
            }
        }
        ReflectionHelpers.setField(device, "mConfigurations", configurations.toTypedArray())
        shadowOf(context.getSystemService(UsbManager::class.java)).addOrUpdateUsbDevice(device, true)
    }

    private fun loadTrack(sampleRateHz: Int = 48_000, bitDepth: Int = 16) =
        loadTrack(mediaItem(sampleRateHz, bitDepth))

    private fun loadTrack(item: MediaItem) {
        player.setMediaItem(item)
        player.prepare()
        idle()
        playerCalls.clear()
    }

    private fun requestStrict() {
        coordinator.requestMode(UsbOutputMode.STRICT_BIT_PERFECT)
        idle()
    }

    /** Leaves the coordinator holding a plan, with the rebuild already done when [play] is true. */
    private fun prepareStrictPlan(play: Boolean = true, item: MediaItem = mediaItem()) {
        connectDacWithMixer()
        start()
        loadTrack(item)
        requestStrict()
        if (play) {
            player.play()
            idle()
            playerCalls.clear()
        }
    }

    private fun reachActive(item: MediaItem = mediaItem()): StrictGatedAudioOutput {
        prepareStrictPlan(item = item)
        val output = strictOutput()
        idle()
        ShadowAudioTrack.setRoutedDevice(dac)
        idle()
        output.play()
        idle()
        assertStatus(UsbOutputPhase.ACTIVE, "strict_usb.active")
        return output
    }

    private fun strictOutput(config: AudioOutputProvider.OutputConfig = outputConfig()) =
        coordinator.getAudioOutput(config) as StrictGatedAudioOutput

    /** Media3 creates its output on a thread with a Looper, and the provider requires one. */
    private fun <T> onPlaybackThread(action: () -> T): T {
        val thread = HandlerThread("playback").apply { start() }
        try {
            val result = FutureTask(action)
            Handler(thread.looper).post(result)
            return result.get(5, TimeUnit.SECONDS)
        } finally {
            thread.quitSafely()
        }
    }

    private fun assertStatus(phase: UsbOutputPhase, decisionCode: String) {
        assertEquals(status().toString(), phase, status().phase)
        assertEquals(decisionCode, status().decisionCode)
    }

    private fun assertFailed(
        failure: UsbOutputFailure,
        decisionCode: String,
        origin: UsbOutputFailureOrigin? = null,
    ) {
        assertFailedAfterActive(failure, decisionCode, origin)
        assertTrue("Reported ACTIVE on the way to a failure", published.none { it.phase == UsbOutputPhase.ACTIVE })
    }

    private fun assertFailedAfterActive(
        failure: UsbOutputFailure,
        decisionCode: String,
        origin: UsbOutputFailureOrigin?,
    ) {
        assertEquals(status().toString(), UsbOutputPhase.FAILED, status().phase)
        assertEquals(failure, status().failure)
        assertEquals(decisionCode, status().decisionCode)
        origin?.let { assertEquals(it, status().failureOrigin) }
    }

    private fun assertProcessingFailure(decisionCode: String) = assertFailedAfterActive(
        UsbOutputFailure.PROCESSING_NOT_NEUTRAL,
        decisionCode,
        UsbOutputFailureOrigin.PROCESSING_CHANGE,
    )

    private fun pcm(): ByteBuffer = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4))

    private fun outputConfig(
        sampleRateHz: Int = 48_000,
        bufferSizeBytes: Int = 19_200,
    ): AudioOutputProvider.OutputConfig = AudioOutputProvider.OutputConfig.Builder()
        .setSampleRate(sampleRateHz)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
        .setBufferSize(bufferSizeBytes)
        .build()

    private class FakeMixerAdapter : MixerBitPerfectAdapter {
        val profiles = mutableMapOf<Int, Result<List<MixerProfile>>>()
        val calls = mutableListOf<String>()
        var setResult = Result.success(true)
        var clearResult = Result.success(true)
        var readbackMatches = true
        var beforeSetResult: () -> Unit = {}
        var onPreferredReadback: () -> Unit = {}

        override fun profiles(device: AudioDeviceInfo): Result<List<MixerProfile>> {
            calls += "profiles(${device.id})"
            return profiles[device.id] ?: Result.success(emptyList())
        }

        override fun setPreferred(
            device: AudioDeviceInfo,
            format: PlatformPcmFormat,
            audioAttributes: AudioAttributes,
        ): Result<Boolean> {
            calls += "setPreferred(${device.id})"
            beforeSetResult()
            return setResult
        }

        override fun isPreferred(
            device: AudioDeviceInfo,
            format: PlatformPcmFormat,
            audioAttributes: AudioAttributes,
        ): Result<Boolean> {
            calls += "isPreferred(${device.id})"
            if (readbackMatches) onPreferredReadback()
            return Result.success(readbackMatches)
        }

        override fun clearPreferred(device: AudioDeviceInfo, audioAttributes: AudioAttributes): Result<Boolean> {
            calls += "clearPreferred(${device.id})"
            return clearResult
        }
    }

    private companion object {
        const val MODE_KEY = "mode"

        // AudioPort.ROLE_SINK is hidden; AudioDeviceInfoBuilder leaves the role unset.
        const val AUDIO_PORT_ROLE_SINK = 2

        val PLAN_48K_24 = StreamingPlan(
            interfaceNumber = 2, alternateSetting = 2, endpointAddress = 3, endpointSetsSampleRate = true, sampleRateHz = 48_000,
            channels = 2, subslotBytes = 3, bitResolution = 24, serviceIntervalUs = 1000, maxPacketBytes = 288,
            packetsPerUrb = 32, urbCount = 3, ringFrames = 24_000,
        )

        val MIXER_48K_16 = MixerProfile(
            PlatformPcmFormat(48_000, AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_STEREO, 2),
            bitPerfect = true,
        )

        val RECORDED_COMMANDS = setOf("pause", "play", "stop", "prepare", "removeListener")

        fun audioDevice(id: Int): AudioDeviceInfo {
            val device = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_USB_DEVICE).build()
            val port = ReflectionHelpers.getField<Any>(device, "mPort")
            ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", id)
            ReflectionHelpers.setField(port, "mRole", AUDIO_PORT_ROLE_SINK)
            return device
        }

        fun mediaItem(
            sampleRateHz: Int = 48_000,
            bitDepth: Int = 16,
            mediaId: String = "track",
            mimeType: String = "",
            codec: String = "",
        ): MediaItem {
            val track = LibraryTrack(
                id = 1,
                contentUri = "file:///nonexistent/$mediaId.flac",
                title = mediaId,
                artist = "Artist",
                album = "Album",
                durationMs = 1_000,
                sampleRateHz = sampleRateHz,
                bitDepth = bitDepth,
                channelCount = 2,
                mimeType = mimeType,
                codec = codec,
            )
            return MediaItem.Builder()
                .setMediaId(mediaId)
                .setUri(track.contentUri)
                .setMediaMetadata(
                    MediaMetadata.Builder().setTitle(mediaId).setExtras(TelemetryMediaItemExtras.from(track)).build(),
                )
                .build()
        }

        /** Keeps ExoPlayer's real state and callback order while recording the commands it receives. */
        fun recordingPlayer(
            delegate: ExoPlayer,
            calls: MutableList<String>,
            periodIndex: () -> Int?,
            playbackState: () -> Int?,
        ): ExoPlayer =
            Proxy.newProxyInstance(
                ExoPlayer::class.java.classLoader,
                arrayOf(ExoPlayer::class.java),
            ) { _, method, arguments ->
                if (method.name == "getCurrentPeriodIndex") periodIndex()?.let { return@newProxyInstance it }
                if (method.name == "getPlaybackState") playbackState()?.let { return@newProxyInstance it }
                when (method.name) {
                    in RECORDED_COMMANDS -> calls += method.name
                    "setPreferredAudioDevice" ->
                        calls += "setPreferredAudioDevice(${(arguments[0] as AudioDeviceInfo?)?.id})"
                }
                try {
                    method.invoke(delegate, *(arguments ?: emptyArray()))
                } catch (failure: InvocationTargetException) {
                    throw failure.targetException
                }
            } as ExoPlayer
    }
}

@Implements(UsbDeviceConnection::class)
class InspectionConnectionShadow {
    @Implementation
    fun controlTransfer(type: Int, request: Int, value: Int, index: Int, buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        assertSame(worker, Thread.currentThread())
        assertFalse(Thread.currentThread() === Looper.getMainLooper().thread)
        assertEquals(listOf(0x80, 0x08, 0, 0, 1, 500), listOf(type, request, value, index, length, timeoutMs))
        configurationReads++
        buffer[0] = 1
        return 1
    }

    @Implementation fun getRawDescriptors(): ByteArray {
        assertSame(worker, Thread.currentThread())
        return descriptors ?: throw SecurityException("USB permission revoked after open")
    }

    @Implementation fun getFileDescriptor(): Int = 17
    @Implementation fun claimInterface(intf: UsbInterface, force: Boolean) = true
    @Implementation fun setInterface(intf: UsbInterface) = true
    @Implementation fun releaseInterface(intf: UsbInterface) = true

    @Implementation fun close() {
        assertSame(worker, Thread.currentThread())
        closes++
    }

    companion object {
        lateinit var worker: Thread
        var descriptors: ByteArray? = null
        var configurationReads = 0
        var closes = 0
    }
}

/** Robolectric 4.17 invokes device callbacks on the test thread even when Media3 supplied its playback handler. */
@Implements(AudioManager::class)
class RoutingAudioManagerShadow : ShadowAudioManager() {
    private val registrations = mutableMapOf<AudioDeviceCallback, AudioDeviceCallback>()

    @Implementation
    @Synchronized
    override fun registerAudioDeviceCallback(callback: AudioDeviceCallback, handler: Handler?) {
        if (callback in registrations) return
        val target = handler ?: Handler(Looper.getMainLooper())
        val delivery = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(devices: Array<out AudioDeviceInfo>) {
                target.post { callback.onAudioDevicesAdded(devices) }
            }
            override fun onAudioDevicesRemoved(devices: Array<out AudioDeviceInfo>) {
                target.post { callback.onAudioDevicesRemoved(devices) }
            }
        }
        registrations[callback] = delivery
        super.registerAudioDeviceCallback(delivery, target)
    }

    @Implementation
    @Synchronized
    override fun unregisterAudioDeviceCallback(callback: AudioDeviceCallback) {
        registrations.remove(callback)?.let { super.unregisterAudioDeviceCallback(it) }
    }
}

/** Robolectric does not implement this native method, so every preferred device would be refused. */
@Implements(android.media.AudioTrack::class)
class RoutableAudioTrackShadow : ShadowAudioTrack() {
    @Implementation
    protected fun native_setOutputDevice(@Suppress("UNUSED_PARAMETER") deviceId: Int): Boolean = accepted

    @Implementation
    override fun addOnRoutingChangedListener(listener: AudioRouting.OnRoutingChangedListener, handler: Handler?) {
        // Media3 also registers listeners, sometimes on another track while this test is running.
        check(!rejectCoordinatorListener || !listener.javaClass.name.startsWith(UsbOutputCoordinator::class.java.name))
        super.addOnRoutingChangedListener(listener, handler)
    }

    companion object {
        @JvmStatic
        var accepted = true

        @JvmStatic
        var rejectCoordinatorListener = false
    }
}
