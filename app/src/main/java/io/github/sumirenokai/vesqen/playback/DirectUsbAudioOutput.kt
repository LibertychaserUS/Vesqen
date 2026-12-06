package io.github.sumirenokai.vesqen.playback

import android.media.AudioDeviceInfo
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import io.github.sumirenokai.vesqen.telemetry.TelemetrySourceFacts
import io.github.sumirenokai.vesqen.usb.engine.UsbMediaClock
import io.github.sumirenokai.vesqen.usb.engine.UsbStreamStats
import io.github.sumirenokai.vesqen.usb.pcm.ExactPcmConverter
import io.github.sumirenokai.vesqen.usb.pcm.UsbPcmEncoding
import io.github.sumirenokai.vesqen.usb.plan.StreamingPlan
import io.github.sumirenokai.vesqen.usb.session.DirectUsbFailure
import io.github.sumirenokai.vesqen.usb.session.UsbOutputHandle
import io.github.sumirenokai.vesqen.usb.session.asFailure
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

/**
 * M7-3: the output Media3 writes to on Vesqen's own USB path. It writes under its own epoch of the
 * session's stream, so after [release] (a seek or a format change) nothing it still holds reaches the
 * DAC, and the next output's audio waits until this one's URBs are back. When the session gives the
 * device back on purpose, writes simply stop being taken until the player is rebuilt; only a failure
 * fails them. Every call runs on the playback thread and none waits for USB. No release build uses it
 * before M7-4.
 */
@UnstableApi
class DirectUsbAudioOutput(
    private val plan: StreamingPlan,
    private val encoding: UsbPcmEncoding,
    /** The source file's bit depth, as [DirectUsbFormatGate] accepted it: the lattice every sample must lie on. */
    sourceBits: Int,
    /** Null when the session could not give an output; the first write then fails. */
    private val handle: UsbOutputHandle?,
    private val onFailure: (DirectUsbFailure) -> Unit = {},
    private val onVolumeIgnored: (Float) -> Unit = {},
    private val nanoTime: () -> Long = System::nanoTime,
    /**
     * The source depth the gate accepted for the format Media3 configured last, or 0 when the last
     * configuration was refused. Read when the sink keeps this output for that format (#282).
     */
    private val configuredSourceBits: () -> Int = { sourceBits },
    /** Called for each source this output plays, with the source a reused output continues from. */
    private val listenerFactory: ((continuing: PlaybackListener?) -> PlaybackListener)? = null,
    private val configuredWirePlan: () -> StreamingPlan? = { plan },
) : AudioOutput {
    interface PlaybackListener {
        fun onActiveChanged(active: Boolean)
        fun onFailed(failure: DirectUsbFailure)
        fun onOutputInterrupted(durationMs: Long) = Unit
    }

    /**
     * One playlist item's PCM on this output. A reused output holds the previous item's tail, up to
     * the whole ring, when the next one begins, so delivery decides which source is playing. Lost
     * frames cannot count as delivery evidence.
     */
    private class Source(val listener: PlaybackListener?, val startFrames: Long) {
        private var reported = false

        fun report(active: Boolean) {
            if (reported == active) return
            reported = active
            listener?.onActiveChanged(active)
        }
    }

    private val sources = ArrayDeque<Source>().apply { add(Source(listenerFactory?.invoke(null), 0)) }
    private var latticeBits = sourceBits
    private var converter = ExactPcmConverter(encoding, plan.channels, sourceBits, plan.bitResolution, plan.subslotBytes)
    private val clock = UsbMediaClock(plan.sampleRateHz)
    private val deliveryTime = UsbDeliveryTime(plan.sampleRateHz)
    private val scratch = ByteBuffer.allocateDirect(SCRATCH_FRAMES * plan.frameBytes).also { it.limit(0) }
    private val prefillFrames = plan.sampleRateHz / PREFILL_DIVISOR
    private val listeners = CopyOnWriteArrayList<AudioOutput.Listener>()

    private var released = false
    private var wantRunning = false
    private var running = false
    private var endRequested = false
    private var endMarked = false
    private var acceptedFrames = 0L
    private var failureReported = false

    override fun play() {
        wantRunning = true
        handle?.let(::settle)
    }

    override fun pause() {
        wantRunning = false
        finishInterruption()
        reportDelivery(null)
        handle?.let(::settle)
    }

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        if (released) throw AudioOutput.WriteException(ERROR_RELEASED, false)
        val target = handle ?: throw AudioOutput.WriteException(ERROR_NO_STREAM, false)
        checkFailure(target)
        settle(target)
        while (true) {
            if (scratch.hasRemaining()) {
                val accepted = target.write(scratch, scratch.position(), scratch.remaining())
                if (accepted < 0) {
                    checkFailure(target)
                    throw AudioOutput.WriteException(ERROR_STREAM_ENDED, false)
                }
                scratch.position(scratch.position() + accepted)
                acceptedFrames += accepted / plan.frameBytes
                settle(target)
                if (scratch.hasRemaining()) return false
            }
            if (!buffer.hasRemaining()) return true
            scratch.clear()
            val exact = converter.convert(buffer, scratch)
            scratch.flip()
            if (!exact) {
                report(DirectUsbFailure(DirectUsbFailure.Reason.PCM_NOT_EXACT, "a sample is not on the source's lattice"))
                throw AudioOutput.WriteException(ERROR_INEXACT_PCM, false)
            }
            // A leftover smaller than a frame could never leave the buffer.
            if (!scratch.hasRemaining()) throw AudioOutput.WriteException(ERROR_INEXACT_PCM, false)
        }
    }

    /** Media3 1.11 does not call this: a seek releases the output. */
    override fun flush() = Unit

    override fun stop() {
        finishInterruption()
        endRequested = true
        handle?.let(::settle)
    }

    override fun release() {
        if (released) return
        released = true
        finishInterruption()
        reportDelivery(null)
        handle?.release()
        listeners.forEach(AudioOutput.Listener::onReleased)
    }

    /** Direct volume stays at the DAC. The coordinator classifies ignored renderer gain (D11). */
    override fun setVolume(volume: Float) {
        if (volume != 1f) onVolumeIgnored(volume)
    }

    override fun getPositionUs(): Long {
        val stats = playbackStats() ?: return 0
        val frames = clock.positionFrames(stats.mediaFramesProcessed, stats.mediaFramesSubmitted, running, nanoTime())
        return Util.sampleCountToDurationUs(frames, plan.sampleRateHz)
    }

    /** Submitted URBs may still be in flight after the interpolated playback clock reaches the tail. */
    internal fun hasPendingMedia(): Boolean {
        val processed = playbackStats()?.mediaFramesProcessed ?: 0L
        return !released && !failureReported && (scratch.hasRemaining() || acceptedFrames > processed)
    }

    private fun playbackStats(): UsbStreamStats? {
        val target = handle ?: return null
        settle(target)
        target.failure?.let(::report)
        // Null until the stream reached this output's epoch: none of its audio has gone out yet.
        val stats = target.readStats() ?: return null
        stats.asFailure()?.let(::report)
        if (!released && running && !endRequested && !failureReported) {
            reportInterruption(deliveryTime.sample(android.os.SystemClock.elapsedRealtime(), stats.mediaFramesDelivered))
        }
        reportDelivery(stats.lastDeliveredMediaFrame.takeIf { !released && running && !failureReported }, stats.mediaFramesProcessed)
        return stats
    }

    /**
     * A sink asks this after the last buffer of one format and before the first of the next, so the
     * next track's lattice applies from its first frame and the previous one's tail kept its own.
     * Two tracks that decode to the same PCM keep the output and its USB session; only the check
     * changes, never the wire format (#282).
     */
    override fun canReuseAudioOutput(
        currentConfig: AudioOutputProvider.OutputConfig,
        newFormat: AudioOutputProvider.FormatConfig,
        newConfig: AudioOutputProvider.OutputConfig,
    ): Boolean {
        if (newConfig != currentConfig || configuredWirePlan() != plan) return false
        val bits = configuredSourceBits()
        if (bits <= 0) return false
        sources.addLast(Source(listenerFactory?.invoke(sources.last().listener), acceptedFrames))
        if (bits != latticeBits) {
            converter = ExactPcmConverter(encoding, plan.channels, bits, plan.bitResolution, plan.subslotBytes)
            latticeBits = bits
        }
        return true
    }

    /** Stalls are the stream's to report: Media3 would rebuild a stalled output by itself. */
    override fun isStalled() = false

    override fun isOffloadedPlayback() = false

    override fun getAudioSessionId() = C.AUDIO_SESSION_ID_UNSET

    override fun getSampleRate() = plan.sampleRateHz

    override fun getBufferSizeInFrames() = plan.ringFrames.toLong()

    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT

    override fun addListener(listener: AudioOutput.Listener) {
        listeners.add(listener)
    }

    override fun removeListener(listener: AudioOutput.Listener) {
        listeners.remove(listener)
    }

    override fun setPlaybackParameters(playbackParams: PlaybackParameters) = Unit

    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) = Unit

    override fun setOffloadEndOfStream() = Unit

    override fun attachAuxEffect(effectId: Int) = Unit

    override fun setAuxEffectSendLevel(level: Float) = Unit

    override fun setPreferredDevice(preferredDevice: AudioDeviceInfo?) = Unit

    private fun checkFailure(target: UsbOutputHandle) {
        val failure = target.failure ?: target.readStats()?.asFailure() ?: return
        report(failure)
        throw AudioOutput.WriteException(ERROR_STREAM_FAILED, false)
    }

    /** Running waits for a little audio in the ring, so the start is not counted as an underrun. */
    private fun settle(target: UsbOutputHandle) {
        if (endRequested && !endMarked) {
            target.markEndOfStream()
            endMarked = true
        }
        val ready = endMarked || acceptedFrames >= prefillFrames
        if (wantRunning != running && ready) {
            target.setRunning(wantRunning)
            running = wantRunning
            deliveryTime.reset()
            if (running && !endRequested) target.readStats()?.let {
                deliveryTime.sample(android.os.SystemClock.elapsedRealtime(), it.mediaFramesDelivered)
            }
        }
    }

    /**
     * [lastDelivered] is null while nothing goes out. The newest source with a delivered frame is the
     * one playing and the sources before it have finished. The successor is reported first, so a
     * listener never sees a gap between two items (A1, #314). A source also finishes once [processed]
     * passes into the next one while none of the next one's frames arrived: they were lost, and the
     * next item must not borrow its predecessor's delivery.
     */
    private fun reportDelivery(lastDelivered: Long?, processed: Long = 0) {
        val playing = if (lastDelivered == null) -1 else sources.indexOfLast { lastDelivered > it.startFrames }
        val finished = playing >= 0 && playing + 1 < sources.size && processed > sources[playing + 1].startFrames
        if (playing < 0 || finished) {
            sources.forEach { it.report(false) }
            return
        }
        sources[playing].report(true)
        repeat(playing) { sources.removeFirst().report(false) }
    }

    private fun finishInterruption() {
        if (!deliveryTime.isTracking) return
        val frames = handle?.readStats()?.mediaFramesDelivered
        reportInterruption(deliveryTime.finish(android.os.SystemClock.elapsedRealtime(), frames))
    }

    private fun reportInterruption(durationMs: Long?) {
        if (durationMs != null) sources.first().listener?.onOutputInterrupted(durationMs)
    }

    /** A failure belongs to the source being written, the newest one. */
    private fun report(failure: DirectUsbFailure) {
        if (failureReported) return
        failureReported = true
        finishInterruption()
        reportDelivery(null)
        val listener = sources.last().listener
        if (listener != null) listener.onFailed(failure) else onFailure(failure)
    }

    companion object {
        const val ERROR_RELEASED = 1
        const val ERROR_NO_STREAM = 2
        const val ERROR_STREAM_FAILED = 3
        const val ERROR_STREAM_ENDED = 4
        const val ERROR_INEXACT_PCM = 5

        private const val SCRATCH_FRAMES = 2048
        private const val PREFILL_DIVISOR = 10
    }
}

/** Compares elapsed time (including suspend) with delivered media time within one running epoch. */
private class UsbDeliveryTime(private val rate: Int) {
    private var lastMs = -1L
    private var lastFrames = 0L
    // Keep fractional frames within an interval with no delivery.
    private var deficit = 0L
    val isTracking: Boolean get() = lastMs >= 0

    fun reset() {
        lastMs = -1L
        deficit = 0
    }

    fun sample(nowMs: Long, frames: Long): Long? {
        val duration = if (!isTracking) {
            null
        } else if (frames > lastFrames) {
            // New delivery can end an observed gap, even if the first report includes a burst.
            interruptionDuration(nowMs, frames).also { deficit = 0 }
        } else {
            deficit = missingTime(nowMs, frames)
            null
        }
        lastMs = nowMs
        lastFrames = frames
        return duration
    }

    fun finish(nowMs: Long, frames: Long?): Long? {
        if (!isTracking) return null
        return interruptionDuration(nowMs, frames ?: lastFrames).also { reset() }
    }

    private fun missingTime(nowMs: Long, frames: Long): Long =
        (deficit + (nowMs - lastMs) * rate - (frames - lastFrames) * 1_000).coerceAtLeast(0)

    private fun interruptionDuration(nowMs: Long, frames: Long): Long? =
        (maxOf(deficit, missingTime(nowMs, frames)) / rate).takeIf { it >= 500 }
}

/**
 * Answers from the plan, because the system has no card to ask once the device is claimed, and only
 * for formats [DirectUsbFormatGate] accepts.
 */
@UnstableApi
internal class DirectUsbAudioOutputProvider(
    private val plan: StreamingPlan,
    /** The session's [io.github.sumirenokai.vesqen.usb.session.DirectUsbSession.openOutput]. */
    private val openOutput: () -> UsbOutputHandle?,
    /** The library's facts about the file being configured, from its MediaItem. */
    private val source: () -> TelemetrySourceFacts?,
    private val onFailure: (DirectUsbFailure) -> Unit = {},
    private val onVolumeIgnored: (Float) -> Unit = {},
    private val listenerFactory: ((DirectUsbAudioOutput.PlaybackListener?) -> DirectUsbAudioOutput.PlaybackListener)? = null,
    private val planForSource: ((SourcePcmFormat) -> StreamingPlan?)? = null,
    private val openPlannedOutput: ((StreamingPlan) -> UsbOutputHandle?)? = null,
    private val onFormatRefused: ((DirectUsbFailure) -> StrictUsbFormatRefusal)? = null,
) : AudioOutputProvider {
    /** The renderer's next accepted format; the session confirms the hardware format separately. */
    private data class AcceptedFormat(val plan: StreamingPlan, val sourceBits: Int)
    private var acceptedFormat: AcceptedFormat? = null

    private fun selectPlan(format: androidx.media3.common.Format): StreamingPlan {
        val bits = DirectUsbFormatGate.precision(source(), format) ?: return plan
        return planForSource?.invoke(SourcePcmFormat(format.sampleRate, bits, format.channelCount)) ?: plan
    }

    private fun encodingOf(pcmEncoding: Int): UsbPcmEncoding? = when (pcmEncoding) {
        C.ENCODING_PCM_16BIT -> UsbPcmEncoding.INT16
        C.ENCODING_PCM_24BIT -> UsbPcmEncoding.INT24
        C.ENCODING_PCM_32BIT -> UsbPcmEncoding.INT32
        C.ENCODING_PCM_FLOAT -> UsbPcmEncoding.FLOAT
        else -> null
    }

    private fun decide(formatConfig: AudioOutputProvider.FormatConfig, wire: StreamingPlan): DirectUsbFormatGate.Decision {
        val format = formatConfig.format
        if (encodingOf(format.pcmEncoding) == null) {
            return DirectUsbFormatGate.Decision.Rejected(
                DirectUsbFailure(DirectUsbFailure.Reason.DECODER_PRECISION_LOST, "decoded to PCM encoding ${format.pcmEncoding}"),
            )
        }
        return DirectUsbFormatGate.check(source(), format, wire)
    }

    override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.FormatSupport =
        AudioOutputProvider.FormatSupport.Builder()
            .setFormatSupportLevel(
                if (decide(formatConfig, selectPlan(formatConfig.format)) is DirectUsbFormatGate.Decision.Accepted) {
                    AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY
                } else {
                    AudioOutputProvider.FORMAT_UNSUPPORTED
                },
            )
            .build()

    override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
        val format = formatConfig.format
        acceptedFormat = null
        val wire = selectPlan(format)
        when (val decision = decide(formatConfig, wire)) {
            is DirectUsbFormatGate.Decision.Rejected -> {
                val failure = decision.failure
                val exception = AudioOutputProvider.ConfigurationException("${failure.reason}: ${failure.detail}")
                val refusal = onFormatRefused?.invoke(failure)
                if (refusal == null) onFailure(failure) else exception.initCause(refusal)
                throw exception
            }
            is DirectUsbFormatGate.Decision.Accepted -> acceptedFormat = AcceptedFormat(wire, decision.sourceBits)
        }
        return AudioOutputProvider.OutputConfig.Builder()
            .setEncoding(format.pcmEncoding)
            .setSampleRate(format.sampleRate)
            .setChannelMask(Util.getAudioTrackChannelConfig(format.channelCount))
            .setBufferSize(wire.ringFrames * Util.getPcmFrameSize(format.pcmEncoding, format.channelCount))
            .setAudioAttributes(formatConfig.audioAttributes)
            .build()
    }

    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
        val accepted = checkNotNull(acceptedFormat) { "No format was accepted before the output" }
        val wire = accepted.plan
        return DirectUsbAudioOutput(
            wire,
            checkNotNull(encodingOf(config.encoding)),
            accepted.sourceBits,
            if (openPlannedOutput == null) openOutput() else openPlannedOutput.invoke(wire),
            onFailure,
            onVolumeIgnored,
            configuredSourceBits = { acceptedFormat?.sourceBits ?: 0 },
            listenerFactory = listenerFactory,
            configuredWirePlan = { acceptedFormat?.plan },
        )
    }

    override fun addListener(listener: AudioOutputProvider.Listener) = Unit

    override fun removeListener(listener: AudioOutputProvider.Listener) = Unit

    override fun release() = Unit
}
