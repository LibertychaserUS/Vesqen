package io.github.sumirenokai.vesqen.playback

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.Process
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.SettableFuture
import io.github.sumirenokai.vesqen.VesqenApplication
import io.github.sumirenokai.vesqen.library.AudioTrack
import java.io.File
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = VesqenApplication::class)
@LooperMode(LooperMode.Mode.PAUSED)
@androidx.annotation.OptIn(UnstableApi::class)
class CurrentTrackSourceHandoffTest {
    @get:Rule val temporary = TemporaryFolder()

    private val main = shadowOf(Looper.getMainLooper())
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var controller: PlaybackController
    private lateinit var player: ExoPlayer
    private lateinit var originalFile: File
    private lateinit var original: AudioTrack
    private lateinit var moved: AudioTrack

    @Before
    fun connect() {
        val app = RuntimeEnvironment.getApplication()
        val component = ComponentName(app, PlaybackService::class.java)
        val packageManager = shadowOf(app.packageManager)
        val playback = packageManager.addServiceIfNotPresent(component)
        packageManager.addResolveInfoForIntent(
            Intent(MediaSessionService.SERVICE_INTERFACE).setPackage(app.packageName),
            ResolveInfo().apply { serviceInfo = playback },
        )
        service = Robolectric.buildService(PlaybackService::class.java).create()
        val instance = service.get()
        // Queue startup separately tests the platform notification handshake.
        ReflectionHelpers.getField<SettableFuture<Unit>>(instance, "platformCommandsReady").set(Unit)
        val binding = Intent(MediaSessionService.SERVICE_INTERFACE).setComponent(component)
        shadowOf(app).setComponentNameAndServiceForBindService(component, instance.onBind(binding))
        val appController = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            app.packageName, Process.myPid(), Process.myUid(), MediaLibraryInfo.VERSION_INT,
            MediaLibraryInfo.INTERFACE_VERSION, true, Bundle.EMPTY, true,
        )
        val session = checkNotNull(instance.onGetSession(appController))
        val ordered = (session.player as? DeviceVolumeSessionPlayer)?.wrappedPlayer ?: session.player
        player = (ordered as PlayOrderSessionPlayer).exoPlayer

        val wav = PcmFiles.wavBytes(IntArray(8_000 * 120), 8_000, 16, 1)
        originalFile = temporary.newFile("before.wav").apply { writeBytes(wav) }
        val newFile = temporary.newFile("after.wav").apply { writeBytes(wav) }
        original = AudioTrack(1, Uri.fromFile(originalFile).toString(), "Track", "", "", 120_000)
        moved = original.copy(contentUri = Uri.fromFile(newFile).toString())
        player.shuffleModeEnabled = true
        player.setMediaItemsInPlayOrder(
            listOf(original.toPlaybackMediaItem("first"), original.toPlaybackMediaItem("current"),
                original.toPlaybackMediaItem("last")),
            intArrayOf(2, 1, 0), 1, 5_000,
        )
        var connected = false
        controller = PlaybackController(app, onSnapshotChanged = { connected = it.isControllerReady })
        await("controller connection") { connected }
    }

    @After
    fun close() {
        if (::controller.isInitialized) controller.release()
        if (::service.isInitialized) service.destroy()
    }

    @Test
    fun `a stopped current entry switches source without changing order or position`() {
        assertEquals(Player.STATE_IDLE, player.playbackState)
        handOff()
        assertEquals(moved.contentUri, currentUri())
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertQueue()
        assertEquals(5_000L, player.currentPosition)
    }

    @Test
    fun `stop and play reopen the transferred entry at its current position`() {
        startPlayback()
        handOff()
        player.pause()
        player.stop()
        main.idle()
        val position = player.currentPosition
        assertTrue(originalFile.delete())
        controller.togglePlayback()
        await("playback of the handed over file") { player.isPlaying }
        assertEquals(moved.contentUri, currentUri())
        assertQueue()
        assertTrue(player.currentPosition >= position)
    }

    @Test
    fun `handoff leaves the playing period and play intent intact`() {
        startPlayback()
        val before = player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex)
        val position = player.currentPosition
        handOff()
        assertTrue(player.isPlaying)
        assertEquals(before, player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex))
        assertTrue(player.currentPosition >= position)
        assertQueue()
    }

    @Test
    fun `a seek while paused can reopen the transferred source`() {
        startPlayback()
        handOff()
        player.pause()
        assertTrue(originalFile.delete())
        controller.seekTo(90_000, "current")
        await("paused seek in the handed over file") {
            player.playbackState == Player.STATE_READY && player.currentPosition >= 90_000
        }
        assertEquals(moved.contentUri, currentUri())
        assertFalse(player.playWhenReady)
        assertQueue()
    }

    private fun startPlayback() {
        player.prepare()
        player.play()
        await("initial playback") { player.isPlaying }
    }

    private fun handOff() {
        controller.syncLibrary(listOf(moved))
        main.idle()
        assertEquals(moved.contentUri, player.getMediaItemAt(0).localConfiguration?.uri.toString())
    }

    private fun currentUri() = player.currentMediaItem?.localConfiguration?.uri.toString()

    private fun assertQueue() {
        assertEquals("current", player.currentMediaItem?.queueEntryId())
        assertEquals(listOf(2, 1, 0), player.playOrder())
    }

    private fun await(description: String, ready: () -> Boolean) {
        repeat(300) {
            main.idleFor(Duration.ofMillis(2))
            player.playerError?.let { throw AssertionError(description, it) }
            if (ready()) return
            Thread.sleep(5)
        }
        throw AssertionError("Timed out waiting for $description")
    }
}
