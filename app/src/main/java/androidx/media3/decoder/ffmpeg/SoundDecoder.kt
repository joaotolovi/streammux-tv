package androidx.media3.decoder.ffmpeg

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer

/**
 * Decodes a sound inside the app, as fast as it goes. The system's decoders run in a process of their own, and
 * the way there and back for each fiftieth of a second takes six times as long. In this package because the
 * decoder is closed to others.
 */
@OptIn(UnstableApi::class)
internal class SoundDecoder private constructor(format: Format) {
    private val decoder = FfmpegAudioDecoder(format, BUFFERS, BUFFERS, INPUT_SIZE, C.ENCODING_PCM_16BIT, "", 0)
    val channels get() = decoder.channelCount
    val rate get() = decoder.sampleRate

    /** [read] fills a buffer and gives its time, or null at the end. [heard] gets the samples and the time of each piece. */
    fun decode(read: (ByteBuffer) -> Long?, goOn: () -> Unit, heard: (ShortBuffer, Long) -> Unit) {
        val sample = ByteBuffer.allocateDirect(SAMPLE_SIZE)
        var fed = false
        while (true) {
            goOn()
            var idle = true
            while (!fed) {
                val input = decoder.dequeueInputBuffer() ?: break
                idle = false
                sample.clear()
                val time = read(sample)
                if (time == null) {
                    input.setFlags(C.BUFFER_FLAG_END_OF_STREAM)
                    fed = true
                } else {
                    input.ensureSpaceForWrite(sample.remaining())
                    input.data!!.put(sample)
                    input.timeUs = time
                    input.flip()
                }
                decoder.queueInputBuffer(input)
            }
            while (true) {
                val output = decoder.dequeueOutputBuffer() ?: break
                idle = false
                val last = output.isEndOfStream
                if (!last) output.data?.let { heard(it.order(ByteOrder.nativeOrder()).asShortBuffer(), output.timeUs) }
                output.release()
                if (last) return
            }
            if (idle) Thread.sleep(1)
        }
    }

    fun release() = decoder.release()

    companion object {
        private const val BUFFERS = 16
        private const val INPUT_SIZE = 5760
        private const val SAMPLE_SIZE = 1 shl 16

        /** Null where it does not know the format. */
        fun of(mime: String, channels: Int, rate: Int, setup: List<ByteArray>): SoundDecoder? =
            if (!FfmpegLibrary.isAvailable() || !FfmpegLibrary.supportsFormat(mime)) null
            else SoundDecoder(
                Format.Builder().setSampleMimeType(mime).setChannelCount(channels).setSampleRate(rate).setInitializationData(setup).build()
            )
    }
}
