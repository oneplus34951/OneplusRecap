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

// ဗီဒီယိုပုံကို ပြန်မ encode ဘဲ ကူးထည့်ပြီး၊ မြန်မာအသံ (WAV) ကို AAC ပြောင်းကာ ထည့်ပေးသည်။
// မူရင်းဗီဒီယိုရဲ့ အသံကို မထည့်ပါ။
object VideoMerger {
    private const val RATE = 44100

    private class Frame(val data: ByteArray, val info: MediaCodec.BufferInfo)

    fun merge(context: Context, video: Uri, wav: File, out: File, speed: Double, orientation: Int? = null) {
        val frames = ArrayList<Frame>()
        val audioFormat = encode(wav, frames)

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

    private fun encode(wav: File, frames: MutableList<Frame>): MediaFormat {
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
            f.seek(44)
            val pcm = ByteArray(8192)
            var sent = 0L
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10000)
                    if (i >= 0) {
                        val input = codec.getInputBuffer(i)!!
                        input.clear()
                        val n = f.read(pcm, 0, minOf(pcm.size, input.remaining()))
                        val time = sent * 1_000_000L / (RATE * 2)
                        if (n <= 0) {
                            codec.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            input.put(pcm, 0, n)
                            codec.queueInputBuffer(i, 0, n, time, 0)
                            sent += n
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
