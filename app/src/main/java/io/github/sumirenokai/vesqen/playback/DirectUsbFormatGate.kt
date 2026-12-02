package io.github.sumirenokai.vesqen.playback

import io.github.sumirenokai.vesqen.library.DSD_CODEC_LABEL
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import io.github.sumirenokai.vesqen.telemetry.TelemetrySourceFacts
import io.github.sumirenokai.vesqen.usb.plan.StreamingPlan
import io.github.sumirenokai.vesqen.usb.session.DirectUsbFailure
import io.github.sumirenokai.vesqen.usb.session.DirectUsbFailure.Reason

/**
 * D10 for Vesqen's own USB output, checked when Media3 configures an output and before anything is
 * written (architecture "格式与承诺"). It compares the file's metadata, what the decoder hands over,
 * and the DAC's setting. Accepted, the source's bit depth is the lattice every decoded sample must
 * then lie on, which [io.github.sumirenokai.vesqen.usb.pcm.ExactPcmConverter] checks sample by sample.
 */
@UnstableApi
internal object DirectUsbFormatGate {
    sealed interface Decision {
        data class Accepted(val sourceBits: Int) : Decision

        data class Rejected(val failure: DirectUsbFailure) : Decision
    }

    fun check(source: TelemetrySourceFacts?, decoded: Format, plan: StreamingPlan): Decision {
        sourceRefusal(source)?.let { return Decision.Rejected(it) }
        val dsd = source?.codecLabel == DSD_CODEC_LABEL
        val bits = precision(source, decoded)
            ?: return rejected(Reason.DECODER_PRECISION_LOST, "no exact integer precision for PCM encoding ${decoded.pcmEncoding}")
        val rate = source?.sampleRateHz?.takeUnless { dsd } ?: decoded.sampleRate
        val channels = source?.channelCount ?: decoded.channelCount
        if (decoded.sampleRate != rate || decoded.channelCount != channels) {
            return rejected(
                Reason.NO_MATCHING_DIRECT_FORMAT,
                "decoded at ${decoded.sampleRate} Hz with ${decoded.channelCount} channels from a $rate Hz, $channels channel source",
            )
        }
        val decodedBits = when (decoded.pcmEncoding) {
            C.ENCODING_PCM_16BIT -> 16
            C.ENCODING_PCM_24BIT -> 24
            C.ENCODING_PCM_32BIT -> 32
            // Float can carry 24 bits exactly; whether it does is checked sample by sample.
            C.ENCODING_PCM_FLOAT -> null
            else -> 0
        }
        if (decodedBits != null && decodedBits < bits) {
            return rejected(Reason.DECODER_PRECISION_LOST, "a $bits-bit source decoded to ${decodedBits.takeIf { it > 0 } ?: "unsupported"} bits")
        }
        if (plan.sampleRateHz != rate || plan.channels != channels || plan.bitResolution < bits) {
            return rejected(
                Reason.NO_MATCHING_DIRECT_FORMAT,
                "the DAC's setting is ${plan.sampleRateHz} Hz, ${plan.channels} channels, ${plan.bitResolution} bits for a $rate Hz, $channels channel, $bits-bit source",
            )
        }
        return Decision.Accepted(bits)
    }

    /** Known source depths outside the direct engine's current contract are rejected before takeover. */
    fun sourceRefusal(source: TelemetrySourceFacts?): DirectUsbFailure? {
        if (source?.codecLabel == DSD_CODEC_LABEL) return null
        val bits = source?.bitDepth ?: return null
        return if (bits == 16 || bits == 24) null
        else DirectUsbFailure(Reason.SOURCE_BIT_DEPTH_UNSUPPORTED, "a $bits-bit source")
    }

    fun precision(source: TelemetrySourceFacts?, decoded: Format): Int? = when {
        source?.codecLabel == DSD_CODEC_LABEL -> 24
        source?.bitDepth != null -> source.bitDepth
        decoded.pcmEncoding == C.ENCODING_PCM_16BIT -> 16
        decoded.pcmEncoding == C.ENCODING_PCM_24BIT -> 24
        decoded.pcmEncoding == C.ENCODING_PCM_32BIT -> 32
        else -> null
    }

    private fun rejected(reason: Reason, detail: String) = Decision.Rejected(DirectUsbFailure(reason, detail))
}
