package com.pocketflow.dictation

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

private const val SAMPLE_RATE = 16_000
private const val MAX_SECONDS = 5 * 60

internal object SavedAudio {
    fun read(context: Context, uri: Uri, checkpoint: () -> Unit): FloatArray {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("Choose a file with an audio track.")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            if (format.containsKey(MediaFormat.KEY_DURATION) &&
                format.getLong(MediaFormat.KEY_DURATION) > MAX_SECONDS * 1_000_000L
            ) {
                throw IOException("Choose an audio clip up to 5 minutes long.")
            }
            val pcm = MonoPcm()
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                pcm.configure(format)
                val buffer = ByteBuffer.allocateDirect(256 * 1024)
                while (true) {
                    checkpoint()
                    buffer.clear()
                    val count = extractor.readSampleData(buffer, 0)
                    if (count < 0) break
                    buffer.position(0).limit(count)
                    pcm.write(buffer)
                    extractor.advance()
                }
            } else {
                decode(extractor, format, mime, pcm, checkpoint)
            }
            return pcm.result()
        } catch (error: IllegalArgumentException) {
            throw IOException("Android could not read this audio format.", error)
        } catch (error: IllegalStateException) {
            throw IOException("Android could not decode this audio file.", error)
        } finally {
            extractor.release()
        }
    }

    private fun decode(
        extractor: MediaExtractor,
        format: MediaFormat,
        mime: String,
        pcm: MonoPcm,
        checkpoint: () -> Unit,
    ) {
        val codec = MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var configured = false
            var lastProgress = SystemClock.elapsedRealtime()
            while (true) {
                checkpoint()
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val buffer = requireNotNull(codec.getInputBuffer(index))
                        buffer.clear()
                        val count = extractor.readSampleData(buffer, 0)
                        inputEnded = count < 0
                        codec.queueInputBuffer(
                            index, 0, count.coerceAtLeast(0),
                            if (inputEnded) 0 else extractor.sampleTime,
                            if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
                        )
                        if (!inputEnded) extractor.advance()
                        lastProgress = SystemClock.elapsedRealtime()
                    }
                }

                when (val output = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        pcm.configure(codec.outputFormat)
                        configured = true
                    }
                    in 0..Int.MAX_VALUE -> {
                        try {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                if (!configured) {
                                    pcm.configure(codec.getOutputFormat(output))
                                    configured = true
                                }
                                val buffer = requireNotNull(codec.getOutputBuffer(output))
                                buffer.position(info.offset).limit(info.offset + info.size)
                                pcm.write(buffer)
                            }
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        } finally {
                            codec.releaseOutputBuffer(output, false)
                        }
                        lastProgress = SystemClock.elapsedRealtime()
                    }
                }
                if (SystemClock.elapsedRealtime() - lastProgress > 10_000) {
                    throw IOException("Audio decoding timed out.")
                }
            }
        } finally {
            codec.release()
        }
    }
}

private class MonoPcm {
    private var output = FloatArray(SAMPLE_RATE)
    private var size = 0
    private var inputFrames = 0L
    private var rate = 0
    private var channels = 0
    private var encoding = 0
    private var byteWidth = 0
    private var previous = 0f
    private var nextPosition = 0L

    fun configure(format: MediaFormat) {
        val newRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val newChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val newEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else AudioFormat.ENCODING_PCM_16BIT
        if (newRate !in 8_000..192_000 || newChannels !in 1..8) {
            throw IOException("Unsupported audio sample rate or channel count.")
        }
        if (inputFrames > 0 && (newRate != rate || newChannels != channels || newEncoding != encoding)) {
            throw IOException("The audio format changed during the clip.")
        }
        byteWidth = when (newEncoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> throw IOException("Unsupported audio sample format.")
        }
        rate = newRate
        channels = newChannels
        encoding = newEncoding
    }

    fun write(buffer: ByteBuffer) {
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        val frameWidth = channels * byteWidth
        if (buffer.remaining() % frameWidth != 0) throw IOException("Audio data ended mid-frame.")
        while (buffer.hasRemaining()) {
            if (inputFrames >= rate.toLong() * MAX_SECONDS) {
                throw IOException("Choose an audio clip up to 5 minutes long.")
            }
            var sum = 0f
            repeat(channels) {
                sum += when (encoding) {
                    AudioFormat.ENCODING_PCM_8BIT -> ((buffer.get().toInt() and 0xff) - 128) / 128f
                    AudioFormat.ENCODING_PCM_16BIT -> buffer.short / 32768f
                    else -> buffer.float.let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f }
                }
            }
            val mono = sum / channels
            val position = inputFrames * SAMPLE_RATE
            while (nextPosition <= position) {
                if (size == output.size) output = output.copyOf(min(size * 2, SAMPLE_RATE * MAX_SECONDS))
                val after = (position - nextPosition).toFloat() / SAMPLE_RATE
                output[size++] = mono + (previous - mono) * after
                nextPosition += rate
            }
            previous = mono
            inputFrames++
        }
    }

    fun result(): FloatArray {
        if (size == 0) throw IOException("This file contains no audio samples.")
        return output.copyOf(size)
    }
}
