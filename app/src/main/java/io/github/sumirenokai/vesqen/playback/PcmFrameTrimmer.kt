package io.github.sumirenokai.vesqen.playback

import java.nio.ByteBuffer

/** Removes codec priming and padding as whole frames, without touching their sample values. */
internal class PcmFrameTrimmer(delayFrames: Int, paddingFrames: Int, frameSize: Int) {
    private var delayedBytes = delayFrames.coerceAtLeast(0).toLong() * frameSize
    private val paddingBytes = paddingFrames.coerceAtLeast(0).toLong() * frameSize
    private var tail = ByteBuffer.allocate(0)
    private var output = ByteBuffer.allocateDirect(0)

    fun trim(input: ByteBuffer): ByteBuffer {
        val skip = minOf(delayedBytes, input.remaining().toLong()).toInt()
        input.position(input.position() + skip)
        delayedBytes -= skip
        if (paddingBytes == 0L) return input

        val ready = (tail.position().toLong() + input.remaining() - paddingBytes).coerceAtLeast(0).toInt()
        if (output.capacity() < ready) output = ByteBuffer.allocateDirect(ready)
        output.clear()
        tail.flip()
        copyPrefix(tail, output, minOf(ready, tail.remaining()))
        copyPrefix(input, output, ready - output.position())
        output.flip()

        val remaining = tail.remaining() + input.remaining()
        if (remaining > tail.capacity()) {
            tail = ByteBuffer.allocate(remaining).put(tail)
        } else {
            tail.compact()
        }
        tail.put(input)
        return output
    }

    fun flush() {
        tail.clear()
    }

    private fun copyPrefix(source: ByteBuffer, destination: ByteBuffer, bytes: Int) {
        val limit = source.limit()
        source.limit(source.position() + bytes)
        destination.put(source)
        source.limit(limit)
    }
}
