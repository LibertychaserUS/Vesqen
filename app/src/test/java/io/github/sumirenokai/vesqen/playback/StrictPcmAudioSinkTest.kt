package io.github.sumirenokai.vesqen.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The player only understands the sink's own exceptions: anything else would crash its thread. */
@RunWith(RobolectricTestRunner::class)
class StrictPcmAudioSinkTest {
    private val format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_RAW)
        .setPcmEncoding(C.ENCODING_PCM_16BIT)
        .setSampleRate(48_000)
        .setChannelCount(2)
        .build()

    private fun config(sink: AudioSink.AudioSinkConfig.Builder.() -> Unit = {}) =
        AudioSink.AudioSinkConfig.Builder(format).apply(sink).build()

    private val outputConfig = AudioOutputProvider.OutputConfig.Builder()
        .setEncoding(C.ENCODING_PCM_16BIT)
        .setSampleRate(48_000)
        .setChannelMask(Util.getAudioTrackChannelConfig(2))
        .setBufferSize(96_000)
        .build()

    private fun provider(
        onConfigure: () -> AudioOutputProvider.OutputConfig = { outputConfig },
        onOutput: () -> AudioOutput,
    ) = Proxy.newProxyInstance(
        AudioOutputProvider::class.java.classLoader,
        arrayOf(AudioOutputProvider::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getOutputConfig" -> onConfigure()
            "getAudioOutput" -> onOutput()
            else -> null
        }
    } as AudioOutputProvider

    private fun output(positionUs: () -> Long = { 0L }, onWrite: () -> Boolean) = Proxy.newProxyInstance(
        AudioOutput::class.java.classLoader,
        arrayOf(AudioOutput::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "write" -> onWrite()
            "getPositionUs" -> positionUs()
            "getBufferSizeInFrames" -> 0L
            "isStalled", "isOffloadedPlayback" -> false
            "canReuseAudioOutput" -> true
            else -> null
        }
    } as AudioOutput

    private fun pcm() = ByteBuffer.allocate(4)

    @Test
    fun `trimmed gapless frames do not shift the next item's position`() {
        val consuming = Proxy.newProxyInstance(AudioOutput::class.java.classLoader, arrayOf(AudioOutput::class.java)) { _, m, a ->
            when (m.name) {
                "write" -> { (a!![0] as ByteBuffer).let { it.position(it.limit()) }; true }
                "getPositionUs" -> 10_000_000L
                "getBufferSizeInFrames" -> 0L
                "isStalled", "isOffloadedPlayback" -> false
                "canReuseAudioOutput" -> true
                else -> null
            }
        } as AudioOutput
        val sink = StrictPcmAudioSink(provider(onOutput = { consuming }))
        fun block() = ByteBuffer.allocateDirect(4_800 * 4)
        sink.configure(AudioSink.AudioSinkConfig.Builder(format.buildUpon().setEncoderDelay(2_400).setEncoderPadding(2_400).build()).build())
        assertTrue(sink.handleBuffer(block(), 0, 1))
        assertTrue(sink.handleBuffer(block(), 100_000, 1))
        assertTrue(sink.handleBuffer(block(), 200_000, 1))
        sink.configure(AudioSink.AudioSinkConfig.Builder(format).build())
        sink.handleDiscontinuity()
        assertTrue(sink.handleBuffer(block(), 200_000, 1))
        assertEquals(300_000L, sink.getCurrentPositionUs(false))
    }

    @Test
    fun `a format the provider refuses is a configuration error`() {
        val cause = AudioOutputProvider.ConfigurationException("no")
        val sink = StrictPcmAudioSink(provider(onConfigure = { throw cause }, onOutput = { error("unused") }))
        val thrown = assertThrows(AudioSink.ConfigurationException::class.java) { sink.configure(config()) }
        assertSame(cause, thrown.cause)
        assertEquals(format, thrown.format)
    }

    @Test
    fun `a refused next configuration waits for the previous track tail`() {
        var positionUs = 0L
        var refuse = false
        val previous = pcm()
        val sink = StrictPcmAudioSink(provider(
            onConfigure = { if (refuse) throw AudioOutputProvider.ConfigurationException("incompatible next output") else outputConfig },
            onOutput = { output(positionUs = { positionUs }) { previous.position(previous.limit()); true } },
        ))
        sink.configure(config())
        sink.handleBuffer(previous, 0, 1)
        refuse = true
        sink.configure(config())
        val upcoming = pcm()
        assertFalse(sink.handleBuffer(upcoming, 21, 1))
        assertEquals(0, upcoming.position())
        positionUs = 21L
        val thrown = assertThrows(AudioSink.WriteException::class.java) { sink.handleBuffer(upcoming, 21, 1) }
        assertEquals(format, thrown.format)
    }

    @Test
    fun `replacing a period during drain discards its obsolete pause action`() {
        var opened = 0
        var appliedObsoleteAction = false
        var positionUs = 0L
        var input = pcm()
        fun forPeriod(uid: String) = config {
            setMediaPeriodId(androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(uid))
        }
        val sink = StrictPcmAudioSink(
            provider(onOutput = {
                opened++
                output(positionUs = { positionUs }) { input.position(input.limit()); true }
            }),
            beforePeriod = { next ->
                if (next.mediaPeriodId?.periodUid == "obsolete") {
                    { _ -> appliedObsoleteAction = true }
                } else null
            },
        )
        sink.configure(forPeriod("playing"))
        assertTrue(sink.handleBuffer(input, 0, 1))
        sink.configure(forPeriod("obsolete"))
        assertFalse(sink.handleBuffer(pcm(), 21, 1))

        sink.configure(forPeriod("replacement"))
        positionUs = 21
        input = pcm()
        assertTrue(sink.handleBuffer(input, 21, 1))
        assertFalse(appliedObsoleteAction)
        assertEquals(2, opened)
    }

    @Test
    fun `an output that cannot be built is an initialization error`() {
        val cause = AudioOutputProvider.InitializationException()
        val sink = StrictPcmAudioSink(provider(onOutput = { throw cause }))
        sink.configure(config())
        val thrown = assertThrows(AudioSink.InitializationException::class.java) { sink.handleBuffer(pcm(), 0, 1) }
        assertSame(cause, thrown.cause)
        assertFalse(thrown.isRecoverable)
    }

    @Test
    fun `a failed write is a write error with its code`() {
        val sink = StrictPcmAudioSink(provider(onOutput = { output { throw AudioOutput.WriteException(5, false) } }))
        sink.configure(config())
        val thrown = assertThrows(AudioSink.WriteException::class.java) { sink.handleBuffer(pcm(), 0, 1) }
        assertEquals(5, thrown.errorCode)
        assertFalse(thrown.isRecoverable)
        assertEquals(format, thrown.format)
    }
}
