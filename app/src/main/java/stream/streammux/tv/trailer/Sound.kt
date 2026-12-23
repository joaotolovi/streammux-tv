package stream.streammux.tv.trailer

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.ffmpeg.SoundDecoder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Decodes a whole sound that is in memory, only to learn where it swells. */
@OptIn(UnstableApi::class)
internal object Sound {
    private const val WAIT_US = 10_000L

    suspend fun swells(data: ByteArray): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(InMemory(data))
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val inside = try { inside(extractor, format) } catch (e: DecoderException) { null }
            if (inside != null) return inside
            extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var loudness: Loudness? = null
            var fed = false
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!fed) {
                    val at = decoder.dequeueInputBuffer(0)
                    if (at >= 0) {
                        val size = extractor.readSampleData(decoder.getInputBuffer(at)!!, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(at, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            fed = true
                        } else {
                            decoder.queueInputBuffer(at, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val out = decoder.dequeueOutputBuffer(info, WAIT_US)
                if (out < 0) continue
                if (info.size > 0) {
                    val made = decoder.outputFormat
                    val channels = made.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val heard = loudness ?: Loudness(made.getInteger(MediaFormat.KEY_SAMPLE_RATE), channels, info.presentationTimeUs).also { loudness = it }
                    val samples = decoder.getOutputBuffer(out)!!.apply { position(info.offset); limit(info.offset + info.size) }
                        .order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                    heard.add(samples.remaining() / channels) { samples.get(it) }
                }
                decoder.releaseOutputBuffer(out, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            return loudness?.swells()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private suspend fun inside(extractor: MediaExtractor, format: MediaFormat): FloatArray? {
        val setup = generateSequence(0) { it + 1 }.map { "csd-$it" }.takeWhile(format::containsKey)
            .map { name -> format.getByteBuffer(name)!!.duplicate().let { ByteArray(it.remaining()).also(it::get) } }.toList()
        val decoder = SoundDecoder.of(
            format.getString(MediaFormat.KEY_MIME)!!, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), format.getInteger(MediaFormat.KEY_SAMPLE_RATE), setup
        ) ?: return null
        val context = currentCoroutineContext()
        var loudness: Loudness? = null
        try {
            decoder.decode(
                read = { buffer ->
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) null else extractor.sampleTime.also {
                        buffer.position(0).limit(size)
                        extractor.advance()
                    }
                },
                goOn = { context.ensureActive() },
                heard = { samples, time ->
                    val channels = decoder.channels
                    val heard = loudness ?: Loudness(decoder.rate, channels, time).also { loudness = it }
                    heard.add(samples.remaining() / channels) { samples.get(it) }
                }
            )
        } finally {
            decoder.release()
        }
        return loudness?.swells()
    }

    private class InMemory(private val data: ByteArray) : MediaDataSource() {
        override fun getSize() = data.size.toLong()
        override fun close() = Unit
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= data.size) return -1
            val count = minOf(size.toLong(), data.size - position).toInt()
            System.arraycopy(data, position.toInt(), buffer, offset, count)
            return count
        }
    }
}
