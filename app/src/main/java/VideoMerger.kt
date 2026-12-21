package com.me.recap

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.roundToLong

// ဗီဒီယိုပုံကို ပြန်မ encode ဘဲ ကူးထည့်ပြီး၊ အသံ (WAV) ကို AAC ပြောင်းကာ ထည့်ပေးသည်။
// မူရင်းဗီဒီယိုရဲ့ အသံကို မထည့်ပါ။
//
// အရေးကြီးချက်: အသံဖိုင်ရဲ့ sample rate ကို WAV header ကနေ ဖတ်ရမယ်။
// F5 နဲ့ Nara က 24 kHz ထုတ်ပြီး အဟောင်း TTS က 44.1 kHz ထုတ်တယ်။
// 24 kHz အသံကို 44.1 kHz လို သတ်မှတ်ပြီး encode လုပ်မိရင် အသံက
// 1.84 ဆ မြန်ပြီး pitch မြင့်ကာ ကလေးသံ ဖြစ်သွားတယ်၊ စာတန်းနဲ့လည်း လွဲတယ်။
// ဒါကြောင့် ဘယ် rate နဲ့ လာလာ 44.1 kHz ကို resample လုပ်ပြီးမှ encode လုပ်တယ်။
object VideoMerger {
    private const val RATE = 44100

    private class Frame(val data: ByteArray, val info: MediaCodec.BufferInfo)

    private class WavInfo(
        val audioFormat: Int,
        val channels: Int,
        val sampleRate: Int,
        val bitsPerSample: Int,
        val dataStart: Long,
        val dataBytes: Long
    ) {
        val bytesPerSample: Int get() = (bitsPerSample + 7) / 8
        val frameBytes: Int get() = channels * bytesPerSample
        val frames: Long get() = if (frameBytes > 0) dataBytes / frameBytes else 0L
    }

    /** အသံဖိုင်ရဲ့ တကယ့်ကြာချိန် (စက္ကန့်) — header က rate အတိုင်း တွက်သည်။ */
    fun durationSec(wav: File): Double {
        RandomAccessFile(wav, "r").use { f ->
            val info = readWavInfo(f)
            return if (info.sampleRate > 0) info.frames.toDouble() / info.sampleRate else 0.0
        }
    }

    fun merge(context: Context, video: Uri, wav: File, out: File, speed: Double, orientation: Int? = null, onProgress: ((Int) -> Unit)? = null) {
        val frames = ArrayList<Frame>()
        val audioFormat = encode(wav, frames) { pct -> onProgress?.invoke(pct / 2) }

        val extractor = MediaExtractor()
        extractor.setDataSource(context, video, null)
        var track = -1
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("video/")) {
                track = i
                break
            }
        }
        require(track >= 0) { "ဗီဒီယို track မတွေ့ပါ" }
        extractor.selectTrack(track)
        val videoFormat = extractor.getTrackFormat(track)

        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(context, video)
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val videoDurUs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.times(1000) ?: 0L
        retriever.release()

        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            muxer.setOrientationHint(orientation ?: rotation)
            val videoTrack = muxer.addTrack(videoFormat)
            val audioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val declared = if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                0
            }
            val buf = ByteBuffer.allocate(maxOf(declared, 4 * 1024 * 1024))
            val info = MediaCodec.BufferInfo()
            while (true) {
                buf.clear()
                val n = extractor.readSampleData(buf, 0)
                if (n < 0) break
                info.set(0, n, (extractor.sampleTime / speed).toLong(), extractor.sampleFlags)
                muxer.writeSampleData(videoTrack, buf, info)
                if (videoDurUs > 0) {
                    val pct = 50 + (extractor.sampleTime.coerceAtLeast(0) * 45 / videoDurUs).toInt().coerceIn(0, 45)
                    onProgress?.invoke(pct)
                }
                extractor.advance()
            }
            for (f in frames) {
                muxer.writeSampleData(audioTrack, ByteBuffer.wrap(f.data), f.info)
            }
            muxer.stop()
        } finally {
            extractor.release()
            muxer.release()
        }
    }

    // WAV header (RIFF chunk တွေ) ကို ဖတ်ပြီး fmt နဲ့ data chunk နေရာကို ရှာသည်။
    // header 44 byte အသေလို့ မယူဆပါ။
    private fun readWavInfo(f: RandomAccessFile): WavInfo {
        val riff = ByteArray(12)
        f.seek(0)
        f.readFully(riff)
        require(String(riff, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(riff, 8, 4, Charsets.US_ASCII) == "WAVE") { "WAV ဖိုင် မဟုတ်ပါ" }

        var audioFormat = 1
        var channels = 1
        var sampleRate = RATE
        var bitsPerSample = 16
        var dataStart = -1L
        var dataBytes = 0L

        var pos = 12L
        val head = ByteArray(8)
        while (pos + 8 <= f.length()) {
            f.seek(pos)
            f.readFully(head)
            val id = String(head, 0, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(head, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    val fmt = ByteArray(minOf(size, 40L).toInt())
                    f.seek(body)
                    f.readFully(fmt)
                    val b = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                    audioFormat = b.getShort(0).toInt() and 0xFFFF
                    channels = b.getShort(2).toInt() and 0xFFFF
                    sampleRate = b.getInt(4)
                    bitsPerSample = b.getShort(14).toInt() and 0xFFFF
                    // WAVE_FORMAT_EXTENSIBLE (0xFFFE) ဆိုရင် တကယ့် format က SubFormat မှာ ရှိတယ်
                    if (audioFormat == 0xFFFE && fmt.size >= 26) {
                        audioFormat = b.getShort(24).toInt() and 0xFFFF
                    }
                }
                "data" -> {
                    dataStart = body
                    dataBytes = minOf(size, f.length() - body)
                }
            }
            if (dataStart >= 0 && sampleRate > 0 && id == "data") break
            pos = body + size + (size % 2)
        }
        require(dataStart >= 0) { "WAV data chunk မတွေ့ပါ" }
        require(channels in 1..8 && sampleRate > 0) { "WAV header မှားနေပါတယ်" }
        require(audioFormat == 1 || audioFormat == 3) { "PCM WAV မဟုတ်ပါ (format $audioFormat)" }
        return WavInfo(audioFormat, channels, sampleRate, bitsPerSample, dataStart, dataBytes)
    }

    // မူရင်း WAV ကို mono float sample တွေအဖြစ် အစဉ်လိုက် ဖတ်ပေးသည်။
    // index က အမြဲ ရှေ့ကိုပဲ တိုးတာမို့ buffer တစ်ကွက်နဲ့ လုံလောက်တယ်။
    private class MonoReader(private val f: RandomAccessFile, private val info: WavInfo) {
        private val buffer = FloatArray(16384)
        private var bufferStart = -1L
        private var bufferCount = 0

        fun sample(index: Long): Float {
            if (info.frames == 0L) return 0f
            val i = index.coerceIn(0L, info.frames - 1)
            if (i < bufferStart || i >= bufferStart + bufferCount) load(i)
            return buffer[(i - bufferStart).toInt()]
        }

        private fun load(start: Long) {
            val count = minOf(buffer.size.toLong(), info.frames - start).toInt()
            val bytes = ByteArray(count * info.frameBytes)
            f.seek(info.dataStart + start * info.frameBytes)
            f.readFully(bytes)
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (frame in 0 until count) {
                var sum = 0f
                for (ch in 0 until info.channels) {
                    val off = frame * info.frameBytes + ch * info.bytesPerSample
                    sum += when {
                        info.audioFormat == 3 && info.bitsPerSample == 32 -> b.getFloat(off)
                        info.bitsPerSample == 8 -> ((bytes[off].toInt() and 0xFF) - 128) / 128f
                        info.bitsPerSample == 16 -> b.getShort(off) / 32768f
                        info.bitsPerSample == 24 -> {
                            val v = (bytes[off].toInt() and 0xFF) or
                                ((bytes[off + 1].toInt() and 0xFF) shl 8) or
                                (bytes[off + 2].toInt() shl 16)
                            v / 8388608f
                        }
                        info.bitsPerSample == 32 -> b.getInt(off) / 2147483648f
                        else -> throw IllegalStateException("WAV bits ${info.bitsPerSample} မထောက်ပံ့ပါ")
                    }
                }
                buffer[frame] = sum / info.channels
            }
            bufferStart = start
            bufferCount = count
        }
    }

    private fun encode(wav: File, frames: MutableList<Frame>, onProgress: ((Int) -> Unit)? = null): MediaFormat {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 128000)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        var outFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        RandomAccessFile(wav, "r").use { f ->
            val wavInfo = readWavInfo(f)
            val reader = MonoReader(f, wavInfo)
            // မူရင်း rate ကနေ 44.1 kHz ကို ပြောင်းရင် စုစုပေါင်း sample အရေအတွက်
            val totalOut = (wavInfo.frames.toDouble() * RATE / wavInfo.sampleRate).roundToLong()
            var nextOut = 0L
            var inputDone = false
            var lastPct = -1
            var outputDone = false
            while (!outputDone) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10000)
                    if (i >= 0) {
                        val input = codec.getInputBuffer(i)!!
                        input.clear()
                        val time = nextOut * 1_000_000L / RATE
                        if (nextOut >= totalOut) {
                            codec.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val count = minOf(
                                4096L,
                                (input.remaining() / 2).toLong(),
                                totalOut - nextOut
                            ).toInt()
                            val pcm = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
                            for (k in 0 until count) {
                                val pos = (nextOut + k).toDouble() * wavInfo.sampleRate / RATE
                                val base = floor(pos).toLong()
                                val frac = (pos - base).toFloat()
                                // Catmull-Rom cubic: linear ထက် အသံ ပိုချောပြီး
                                // rate တူရင် (frac = 0) မူရင်း sample အတိအကျ ပြန်ရတယ်
                                val p0 = reader.sample(base - 1)
                                val p1 = reader.sample(base)
                                val p2 = reader.sample(base + 1)
                                val p3 = reader.sample(base + 2)
                                val v = 0.5f * ((2f * p1) +
                                    (-p0 + p2) * frac +
                                    (2f * p0 - 5f * p1 + 4f * p2 - p3) * frac * frac +
                                    (-p0 + 3f * p1 - 3f * p2 + p3) * frac * frac * frac)
                                pcm.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
                            }
                            input.put(pcm.array())
                            codec.queueInputBuffer(i, 0, count * 2, time, 0)
                            nextOut += count
                            if (totalOut > 0) {
                                val pct = (nextOut * 100 / totalOut).toInt().coerceIn(0, 100)
                                if (pct != lastPct) { lastPct = pct; onProgress?.invoke(pct) }
                            }
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    outFormat = codec.outputFormat
                } else if (o >= 0) {
                    val output = codec.getOutputBuffer(o)!!
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (info.size > 0 && !isConfig) {
                        val bytes = ByteArray(info.size)
                        output.position(info.offset)
                        output.limit(info.offset + info.size)
                        output.get(bytes)
                        val copy = MediaCodec.BufferInfo()
                        copy.set(0, info.size, info.presentationTimeUs, info.flags)
                        frames.add(Frame(bytes, copy))
                    }
                    codec.releaseOutputBuffer(o, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                }
            }
        }
        codec.stop()
        codec.release()
        return outFormat ?: throw IllegalStateException("AAC format မရပါ")
    }
}
