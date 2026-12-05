package io.github.sumirenokai.vesqen.playback

import android.media.AudioTrack
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import java.nio.ByteBuffer
import kotlin.math.abs

/** A strict-policy refusal can be reported after the sink drains its predecessor. */
internal class StrictUsbFormatRefusal(val report: () -> Unit) : Exception()

internal enum class DirectBoundaryDecision { ALLOW, RECHECK_ON_PLAY }

/** Resolves a pending policy decision without letting a paused period bypass its next check. */
internal typealias DirectBoundaryAction = (resolve: (DirectBoundaryDecision) -> Unit) -> Unit

/**
 * M7 D9. Vesqen's own USB output plays through it; the official path stays on Media3's
 * `DefaultAudioSink` until a phone with that channel can verify the change (#286).
 * PCM goes straight to the output with no processing, so there is nothing to undo.
 * Only the whole frames identified as encoder delay and padding are trimmed. Speed and
 * skip-silence remain neutral. The output handles focus ducking (D11).
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class StrictPcmAudioSink(
    private val provider: AudioOutputProvider,
    private val beforePeriod: (AudioSink.AudioSinkConfig) -> DirectBoundaryAction? = { null },
    /**
     * Called first in every [configure], on the playback thread. Media3 names the playlist item it
     * configures for there (timeline and period), which the provider's format gate needs (#282).
     */
    private val onConfigure: (AudioSink.AudioSinkConfig) -> Unit = {},
) : AudioSink {
    private var listener: AudioSink.Listener? = null
    private var audioAttributes = AudioAttributes.DEFAULT
    private var audioSessionId = C.AUDIO_SESSION_ID_UNSET
    private var volume = 1f
    private var playing = false
    private var configuration: Configuration? = null
    private var pendingConfiguration: Configuration? = null
    private var output: AudioOutput? = null
    private var periodCheck: AudioSink.AudioSinkConfig? = null
    private var blockedPeriod = false
    private var deferredAction: DirectBoundaryAction? = null
    private var pendingBoundary: PendingBoundary? = null
    private var lastPeriod: Any? = null
    private var refusedConfiguration: AudioSink.ConfigurationException? = null
    private var trimmedInput: ByteBuffer? = null
    private var trimmer: PcmFrameTrimmer? = null
    private var startMediaTimeUs = 0L
    private var startNeedsInit = true
    private var startNeedsSync = false
    private var writtenBytes = 0L
    private var submittedBytes = 0L
    private var trimmedFramesFromPreviousItems = 0L
    private var inputBuffer: ByteBuffer? = null
    private var handledEndOfStream = false

    private class PendingBoundary(val config: AudioSink.AudioSinkConfig) {
        // The main thread resolves the decision after the playback thread has drained.
        @Volatile var decision: DirectBoundaryDecision? = null
    }

    private class Configuration(val formatConfig: AudioOutputProvider.FormatConfig, val outputConfig: AudioOutputProvider.OutputConfig) {
        val frameSize = Util.getPcmFrameSize(formatConfig.format.pcmEncoding, formatConfig.format.channelCount)
        val sampleRate = formatConfig.format.sampleRate

        fun durationUs(frames: Long) = Util.sampleCountToDurationUs(frames, sampleRate)

        fun newTrimmer(): PcmFrameTrimmer? = formatConfig.format.let {
            if (it.encoderDelay > 0 || it.encoderPadding > 0) PcmFrameTrimmer(it.encoderDelay, it.encoderPadding, frameSize)
            else null
        }
    }

    override fun setListener(listener: AudioSink.Listener) {
        this.listener = listener
    }

    override fun supportsFormat(format: Format) = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int = when {
        format.sampleMimeType != MimeTypes.AUDIO_RAW -> AudioSink.SINK_FORMAT_UNSUPPORTED
        format.pcmEncoding in setOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT) ->
            AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        else -> AudioSink.SINK_FORMAT_UNSUPPORTED
    }

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        onConfigure(audioSinkConfig)
        val period = audioSinkConfig.mediaPeriodId
        periodCheck = audioSinkConfig.takeIf { period != null && period != lastPeriod }
        deferredAction = null
        val format = audioSinkConfig.format
        val formatConfig = AudioOutputProvider.FormatConfig.Builder(format)
            .setAudioAttributes(audioAttributes)
            .setAudioSessionId(audioSessionId)
            .setEnableHighResolutionPcmOutput(true)
            .build()
        refusedConfiguration = null
        val outputConfig = try {
            provider.getOutputConfig(formatConfig)
        } catch (exception: AudioOutputProvider.ConfigurationException) {
            val refused = AudioSink.ConfigurationException(exception, format)
            if (output != null || exception.cause is StrictUsbFormatRefusal) {
                // Media3 may configure the next period while the previous one's USB buffers are
                // still queued. The first write to the new period waits for those buffers.
                pendingConfiguration = null
                refusedConfiguration = refused
                return
            }
            throw refused
        }
        val next = Configuration(formatConfig, outputConfig)
        if (output == null) {
            configuration = next
            trimmer = next.newTrimmer()
        } else {
            pendingConfiguration = next
        }
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        check(inputBuffer == null || inputBuffer === buffer)
        if (blockedPeriod) return false
        pendingBoundary?.let { boundary ->
            val decision = boundary.decision ?: return false
            if (periodCheck === boundary.config) {
                if (decision == DirectBoundaryDecision.RECHECK_ON_PLAY) {
                    if (!playing) return false
                } else {
                    lastPeriod = boundary.config.mediaPeriodId
                    periodCheck = null
                }
            }
            pendingBoundary = null
        }
        periodCheck?.let { next ->
            if (deferredAction == null) deferredAction = beforePeriod(next)
            val action = deferredAction
            if (action != null) {
                if (drainPreviousOutput()) return false
                deferredAction = null
                val boundary = PendingBoundary(next)
                pendingBoundary = boundary
                action { boundary.decision = it }
                return false
            }
            lastPeriod = next.mediaPeriodId
            periodCheck = null
        }
        refusedConfiguration?.let { refused ->
            if (drainPreviousOutput()) return false
            refusedConfiguration = null
            val policy = refused.cause?.cause as? StrictUsbFormatRefusal
            if (policy != null) {
                // The coordinator owns pause and diagnostics. Never turn this decision into a
                // Media3 error that the unrelated decoder-recovery path would see.
                blockedPeriod = true
                policy.report()
                return false
            }
            throw AudioSink.WriteException(ERROR_FORMAT_REFUSED, refused.format, false).apply { initCause(refused) }
        }
        pendingConfiguration?.let { pending ->
            val current = output
            val canReuse = current != null && !handledEndOfStream && current.canReuseAudioOutput(
                checkNotNull(configuration).outputConfig, pending.formatConfig, pending.outputConfig,
            )
            if (current != null && !canReuse) {
                if (drainPreviousOutput()) return false
                flush()
                trimmer = pending.newTrimmer()
            } else {
                trimmer?.let {
                    trimmedFramesFromPreviousItems += it.trimmedDelayFrames + it.pendingPaddingFrames
                }
                configuration = pending
                pendingConfiguration = null
                trimmer = pending.newTrimmer()
            }
        }
        val active = checkNotNull(configuration) { "handleBuffer before configure" }
        val currentOutput = output ?: openOutput(active)
        if (startNeedsInit) {
            startMediaTimeUs = maxOf(0, presentationTimeUs)
            startNeedsInit = false
            startNeedsSync = false
        }
        if (inputBuffer == null) {
            if (!buffer.hasRemaining()) return true
            // The current tail is still eligible to play. Count its padding once a new item owns
            // the output, along with the encoder delay discarded from buffers already submitted.
            val delayFrames = trimmer?.trimmedDelayFrames ?: 0L
            val submittedFrames = submittedBytes / active.frameSize
            val expectedUs = startMediaTimeUs + active.durationUs(submittedFrames - trimmedFramesFromPreviousItems - delayFrames)
            if (startNeedsSync || abs(expectedUs - presentationTimeUs) > MAX_TIMESTAMP_DRIFT_US) {
                startMediaTimeUs += presentationTimeUs - expectedUs
                startNeedsSync = false
                listener?.onPositionDiscontinuity()
            }
            submittedBytes += buffer.remaining()
            val pcm = trimmer?.trim(buffer) ?: buffer
            inputBuffer = buffer
            trimmedInput = pcm
        }
        val pcm = checkNotNull(trimmedInput)
        val before = pcm.remaining()
        val fullyHandled = try {
            currentOutput.write(pcm, encodedAccessUnitCount, presentationTimeUs)
        } catch (exception: AudioOutput.WriteException) {
            throw AudioSink.WriteException(exception.errorCode, active.formatConfig.format, exception.isRecoverable)
        }
        writtenBytes += before - pcm.remaining()
        if (fullyHandled) {
            inputBuffer = null
            trimmedInput = null
        }
        return fullyHandled
    }

    private fun drainPreviousOutput(): Boolean {
        if (!handledEndOfStream) {
            output?.stop()
            handledEndOfStream = true
        }
        return hasPendingData()
    }

    private fun openOutput(active: Configuration): AudioOutput {
        val opened = try {
            provider.getAudioOutput(active.outputConfig)
        } catch (exception: AudioOutputProvider.InitializationException) {
            throw AudioSink.InitializationException(
                "No output for the strict sink",
                AudioTrack.STATE_UNINITIALIZED,
                active.formatConfig.format,
                false,
                exception,
            )
        }
        opened.setVolume(volume)
        if (playing) opened.play()
        output = opened
        return opened
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val current = output ?: return AudioSink.CURRENT_POSITION_NOT_SET
        val active = checkNotNull(configuration)
        if (startNeedsInit) return AudioSink.CURRENT_POSITION_NOT_SET
        return startMediaTimeUs + minOf(current.positionUs, active.durationUs(writtenBytes / active.frameSize))
    }

    override fun playToEndOfStream() {
        if (!handledEndOfStream && output != null) {
            checkNotNull(output).stop()
            handledEndOfStream = true
        }
    }

    override fun isEnded() = output == null || (handledEndOfStream && !hasPendingData())

    override fun hasPendingData(): Boolean {
        val current = output ?: return false
        if (current is DirectUsbAudioOutput) return current.hasPendingMedia()
        val active = checkNotNull(configuration)
        return writtenBytes / active.frameSize > Util.durationUsToSampleCount(current.positionUs, active.sampleRate)
    }

    override fun play() {
        playing = true
        output?.play()
    }

    override fun pause() {
        playing = false
        output?.pause()
    }

    override fun handleDiscontinuity() {
        startNeedsSync = true
    }

    override fun flush() {
        output?.release()
        output = null
        pendingConfiguration?.let {
            configuration = it
            trimmer = it.newTrimmer()
        }
        pendingConfiguration = null
        deferredAction = null
        pendingBoundary = null
        blockedPeriod = false
        trimmer?.flush()
        inputBuffer = null
        trimmedInput = null
        writtenBytes = 0
        submittedBytes = 0
        trimmedFramesFromPreviousItems = 0
        startNeedsInit = true
        startNeedsSync = false
        handledEndOfStream = false
    }

    override fun reset() {
        flush()
        lastPeriod = null
        periodCheck = null
        refusedConfiguration = null
        playing = false
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) = Unit

    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT

    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) = Unit

    override fun getSkipSilenceEnabled() = false

    override fun setAudioAttributes(audioAttributes: AudioAttributes) {
        this.audioAttributes = audioAttributes
    }

    override fun getAudioAttributes(): AudioAttributes = audioAttributes

    override fun setAudioSessionId(audioSessionId: Int) {
        this.audioSessionId = audioSessionId
    }

    override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) = Unit

    override fun getAudioTrackBufferSizeUs(): Long {
        val current = output ?: return C.TIME_UNSET
        return checkNotNull(configuration).durationUs(current.bufferSizeInFrames)
    }

    override fun enableTunnelingV21() = throw UnsupportedOperationException("Strict output has no tunneling")

    override fun disableTunneling() = Unit

    /** Only the focus duck factor can differ from 1, since strict mode pins the user volume. */
    override fun setVolume(volume: Float) {
        this.volume = volume
        output?.setVolume(volume)
    }

    private companion object {
        const val ERROR_FORMAT_REFUSED = 101
        const val MAX_TIMESTAMP_DRIFT_US = 200_000L
    }
}
