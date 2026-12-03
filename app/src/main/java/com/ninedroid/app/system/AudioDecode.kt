package com.ninedroid.app.system

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/** Ubah file audio apa pun (MP3, M4A/AAC, OGG/Opus, WAV, voice note) menjadi WAV mono 16-bit di HP. */
object AudioDecode {
    data class Result(val wav: ByteArray, val seconds: Float)

    fun toWav(context: Context, uri: Uri, maxSeconds: Int = 120): Result {
        val ex = MediaExtractor()
        context.contentResolver.openFileDescriptor(uri, "r").use { fd ->
            requireNotNull(fd) { "File tidak bisa dibuka" }
            ex.setDataSource(fd.fileDescriptor)
        }
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            ?: error("File ini tidak berisi audio")
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0)
        codec.start()
        val out = java.io.ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var frames = 0L
        try {
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    codec.outputFormat.let { f -> sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                } else if (o >= 0) {
                    val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val shorts = buf.asShortBuffer()
                    // Gabung ke mono.
                    while (shorts.remaining() >= ch) {
                        var sum = 0
                        repeat(ch) { sum += shorts.get() }
                        val v = (sum / ch).toShort()
                        out.write(v.toInt() and 0xFF); out.write((v.toInt() shr 8) and 0xFF)
                        frames++
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || frames >= sr.toLong() * maxSeconds) break
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release(); ex.release()
        }
        val pcm = out.toByteArray()
        var shorts = ShortArray(pcm.size / 2) { i -> ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xFF)).toShort() }
        // Perkecil ke 22,05 kHz (cukup untuk kloning suara, unggahan lebih ringan).
        if (sr > 24_000) {
            val target = 22_050
            val ratio = sr.toDouble() / target
            val src = shorts
            shorts = ShortArray((src.size / ratio).toInt()) { i ->
                val x = i * ratio; val j = x.toInt(); val f = x - j
                val a = src[j].toInt(); val b = src[minOf(j + 1, src.size - 1)].toInt()
                (a + (b - a) * f).toInt().toShort()
            }
            sr = target
        }
        return Result(VoiceCall.wavBytes(listOf(shorts), sr), shorts.size / sr.toFloat())
    }
}
