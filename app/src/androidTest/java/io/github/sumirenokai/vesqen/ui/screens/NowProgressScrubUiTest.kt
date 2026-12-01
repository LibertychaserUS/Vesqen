package io.github.sumirenokai.vesqen.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.sumirenokai.vesqen.playback.PlaybackSnapshot
import io.github.sumirenokai.vesqen.ui.theme.VesqenMotionPolicy
import io.github.sumirenokai.vesqen.ui.theme.VesqenTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** #216: a drag on the progress bar seeks only the queue entry it started on. */
class NowProgressScrubUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** The position of each seek, with the queue entry it was meant for. */
    private val seeks = mutableListOf<Pair<Long, String?>>()
    private var snapshot by mutableStateOf(entry("a", trackId = 1))

    /** Both songs last as long, so the slider's range does not change and end the drag by itself. */
    private fun entry(id: String, trackId: Long) = PlaybackSnapshot(
        isControllerReady = true,
        isPlaying = true,
        trackId = trackId,
        queueEntryId = id,
        title = "Song $trackId",
        artist = "Artist",
        album = "Album",
        durationMs = 200_000,
        positionMs = 10_000,
        queueSize = 2,
    )

    private fun setNow(playbackPosition: State<Long>? = null) = compose.setContent {
        VesqenTheme(darkTheme = false) {
            Box(Modifier.size(360.dp, 720.dp)) {
                NowScreen(
                    snapshot = snapshot,
                    playbackPosition = playbackPosition,
                    currentTrack = null,
                    artworkTrack = null,
                    onBackToLibrary = {},
                    onOpenChain = {},
                    onCyclePlaybackOrder = {},
                    onPrevious = {},
                    onPlayPause = {},
                    onNext = {},
                    onSeek = { position, entry -> seeks += position to entry },
                    onPlayQueueIndex = {},
                    onRemoveQueueItem = {},
                    onMoveQueueItem = { _, _ -> },
                    onClearQueue = {},
                    onToggleOrientation = {},
                    showOrientationToggle = false,
                    isLandscape = false,
                    motionPolicy = VesqenMotionPolicy(reduceMotion = true),
                )
            }
        }
    }

    private fun dragToTheMiddleThen(duringDrag: () -> Unit) {
        val progress = compose.onNodeWithTag("vesqen.now.progress")
        progress.performTouchInput {
            down(centerLeft)
            moveTo(center)
        }
        duringDrag()
        compose.waitForIdle()
        progress.performTouchInput { up() }
        compose.waitForIdle()
    }

    @Test
    fun aDragSeeksItsOwnSong() {
        setNow()
        dragToTheMiddleThen {}
        val (position, entry) = seeks.single()
        assertTrue("Seek $position is near the middle", position in 80_000L..120_000L)
        // The controller drops it if another entry plays by the time it arrives.
        assertEquals("a", entry)
    }

    @Test
    fun aTapSeeksOnce() {
        setNow()
        compose.onNodeWithTag("vesqen.now.progress").performTouchInput { click(center) }
        compose.waitForIdle()
        assertEquals(listOf("a"), seeks.map { it.second })
    }

    @Test
    fun progressReportsDoNotOverwriteAnActiveDrag() {
        val position = mutableLongStateOf(10_000L)
        setNow(position)
        dragToTheMiddleThen { compose.runOnIdle { position.longValue = 11_000 } }

        val (target, entry) = seeks.single()
        assertTrue("Seek $target is near the middle", target in 80_000L..120_000L)
        assertEquals("a", entry)
    }

    @OptIn(InternalComposeTracingApi::class)
    @Test
    fun progressReportsRecomposeTheSliderWithoutRecomposingNowControls() {
        val position = mutableLongStateOf(10_000L)
        val staticControls = listOf("NowScreen", "NowTopBar", "NowTransport", "NowLinerNotes")
        val counts = mutableMapOf<String, Int>()
        val tracer = object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                val name = info.substringBefore(" (").substringAfterLast('.')
                if (name == "PlaybackProgress" || name in staticControls) {
                    counts[name] = counts.getOrDefault(name, 0) + 1
                }
            }
            override fun traceEventEnd() = Unit
        }
        compose.runOnUiThread { Composer.setTracer(tracer) }
        try {
            setNow(position)
            compose.runOnIdle {
                for (name in staticControls + "PlaybackProgress") {
                    assertTrue("Missing initial composition trace for $name", counts.getOrDefault(name, 0) > 0)
                }
                counts.clear()
            }
            val slider = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            for (tick in listOf(10_500L, 11_000L, 11_500L)) {
                compose.runOnIdle { position.longValue = tick }
                val shown = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
                assertEquals(tick.toFloat(), shown, 0f)
            }
            compose.runOnIdle {
                assertTrue("Slider did not recompose: $counts", counts.getOrDefault("PlaybackProgress", 0) >= 3)
                for (name in staticControls) assertEquals("Unexpected trace events: $counts", 0, counts.getOrDefault(name, 0))
            }
        } finally {
            compose.runOnUiThread { Composer.setTracer(null) }
        }
    }

    @Test
    fun aDragDoesNotSeekTheSongPlayingAfterItsOwnEnded() {
        setNow()
        dragToTheMiddleThen { snapshot = entry("b", trackId = 2).copy(positionMs = 0) }
        assertEquals(emptyList<Pair<Long, String?>>(), seeks)
    }

    @Test
    fun aDragDoesNotSeekTheSameSongQueuedAgain() {
        setNow()
        // A headphone Next to the same track's next entry in the queue.
        dragToTheMiddleThen { snapshot = entry("a2", trackId = 1).copy(positionMs = 0) }
        assertEquals(emptyList<Pair<Long, String?>>(), seeks)
    }
}
