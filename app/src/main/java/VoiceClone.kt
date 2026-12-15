package com.me.recap

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * In-app voice cloning for the Myanmar TTS engine.
 *
 * Pipeline: record or pick reference audio -> decode to 44.1 kHz mono ->
 * high-pass + silence trimming + loudness normalization -> split the speech
 * into ~8-10 s chunks -> log-mel spectrogram (matching the Python
 * myanmartts LogMelSpectrogram exactly, see [MelExtractor]) ->
 * ref_encoder.onnx per chunk -> duration-weighted average of the 256-dim
 * voice vectors -> saved as the voice profile (ref_c.bin).
 *
 * Averaging over several clean chunks (instead of the old Colab flow, which
 * used only the first 10 s including leading/trailing silence) is what makes
 * the cloned voice noticeably closer to the reference speaker. The profile
 * never leaves the device.
 */
object VoiceClone {

    const val SAMPLE_RATE = 44100
    private const val MIN_SPEECH_SEC = 3.0
    private const val TARGET_CHUNK_SEC = 9.0

    class CloneStats(
        val speechSeconds: Double,
        val totalSeconds: Double,
        val chunks: Int
    )

    /**
     * Clone a voice from 44.1 kHz mono float samples in [-1, 1].
     * [progress] reports (chunkIndex, chunkCount) on the calling thread.
     */
    fun cloneFromSamples(
        samples: FloatArray,
        modelDir: File,
        voiceFile: File,
        progress: (Int, Int) -> Unit
    ): CloneStats {
        val refEncoderFile = File(modelDir, "ref_encoder.onnx")
        check(refEncoderFile.length() > 0) {
            "Voice clone engine မရှိသေးပါ — အရင် download လုပ်ပါ / " +
                "voice clone engine missing, download the model pack first"
        }
        val totalSeconds = samples.size.toDouble() / SAMPLE_RATE
        val speech = preprocess(samples)
        val speechSeconds = speech.size.toDouble() / SAMPLE_RATE
        require(speechSeconds >= MIN_SPEECH_SEC) {
            "အသံ တိုလွန်းပါတယ် (စကားသံ ${"%.1f".format(speechSeconds)} စက္ကန့်ပဲ ရပါတယ်) — " +
                "အနည်းဆုံး ၁၀ စက္ကန့်၊ အကောင်းဆုံး ၃၀–၄၅ စက္ကန့် သွင်းပေးပါ / " +
                "recording too short, please record at least 10 s (30-45 s is best)"
        }

        // Balanced chunks of roughly TARGET_CHUNK_SEC so no chunk is a tiny
        // leftover: 40 s -> 5 x 8 s, 10 s -> 2 x 5 s, 8 s -> 1 x 8 s.
        val chunkCount = max(1, ceil(speechSeconds / TARGET_CHUNK_SEC).toInt())
        val chunkSize = speech.size / chunkCount

        val env = OrtEnvironment.getEnvironment()
        val session = env.createSession(
            refEncoderFile.absolutePath, OrtSession.SessionOptions()
        )
        try {
            val sum = DoubleArray(TtsEngine.VOICE_DIM)
            var weightTotal = 0.0
            for (i in 0 until chunkCount) {
                progress(i + 1, chunkCount)
                val start = i * chunkSize
                val end = if (i == chunkCount - 1) speech.size else start + chunkSize
                val chunk = speech.copyOfRange(start, end)
                val mel = MelExtractor.logMel(chunk)
                val frames = mel.size / MelExtractor.N_MELS
                val input = OnnxTensor.createTensor(
                    env, FloatBuffer.wrap(mel),
                    longArrayOf(1, MelExtractor.N_MELS.toLong(), frames.toLong())
                )
                val c = try {
                    session.run(mapOf("mel" to input)).use { result ->
                        val buf = (result.get(0) as OnnxTensor).floatBuffer
                        FloatArray(buf.remaining()).also { buf.get(it) }
                    }
                } finally {
                    input.close()
                }
                check(c.size == TtsEngine.VOICE_DIM && c.all { it.isFinite() }) {
                    "Voice encoder output မမှန်ပါ / bad voice encoder output"
                }
                // Duration-weighted average: longer chunks count more.
                val weight = chunk.size.toDouble()
                for (j in sum.indices) sum[j] += c[j] * weight
                weightTotal += weight
            }
            val voice = FloatArray(TtsEngine.VOICE_DIM) { (sum[it] / weightTotal).toFloat() }
            saveVoiceProfile(voice, voiceFile)
            return CloneStats(speechSeconds, totalSeconds, chunkCount)
        } finally {
            session.close()
        }
    }

    private fun saveVoiceProfile(voice: FloatArray, voiceFile: File) {
        voiceFile.parentFile?.mkdirs()
        val tmp = File(voiceFile.parentFile, voiceFile.name + ".tmp")
        val buf = ByteBuffer.allocate(voice.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        voice.forEach { buf.putFloat(it) }
        tmp.writeBytes(buf.array())
        if (!tmp.renameTo(voiceFile)) {
            tmp.copyTo(voiceFile, overwrite = true)
            tmp.delete()
        }
    }

    // ------------------------------------------------------------------
    // Preprocessing: high-pass, silence trimming, loudness normalization
    // ------------------------------------------------------------------

    private fun preprocess(input: FloatArray): FloatArray {
        if (input.isEmpty()) return input
        val filtered = highPass(input.copyOf(), cutoffHz = 70.0)
        val speech = trimSilence(filtered)
        if (speech.isEmpty()) return speech
        normalize(speech)
        return speech
    }

    /** RBJ biquad high-pass, Q = 1/sqrt(2). Removes rumble/handling noise. */
    private fun highPass(x: FloatArray, cutoffHz: Double): FloatArray {
        val w = 2.0 * PI * cutoffHz / SAMPLE_RATE
        val alpha = sin(w) / (2.0 * 0.70710678)
        val cosW = cos(w)
        val a0 = 1.0 + alpha
        val b0 = ((1.0 + cosW) / 2.0) / a0
        val b1 = (-(1.0 + cosW)) / a0
        val b2 = b0
        val a1 = (-2.0 * cosW) / a0
        val a2 = (1.0 - alpha) / a0
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val x0 = x[i].toDouble()
            val y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x0; y2 = y1; y1 = y0
            x[i] = y0.toFloat()
        }
        return x
    }

    /**
     * Energy VAD: keep speech segments, drop leading/trailing/internal
     * silence. The reference encoder averages over ALL frames it is given,
     * so silence left in would dilute the voice vector.
     */
    private fun trimSilence(x: FloatArray): FloatArray {
        val frame = SAMPLE_RATE / 50 // 20 ms
        val frameCount = x.size / frame
        if (frameCount == 0) return x
        val rmsDb = DoubleArray(frameCount)
        var maxDb = -120.0
        for (f in 0 until frameCount) {
            var sum = 0.0
            val base = f * frame
            for (i in 0 until frame) {
                val s = x[base + i].toDouble()
                sum += s * s
            }
            val rms = sqrt(sum / frame)
            val db = if (rms > 0) 20.0 * kotlin.math.log10(rms) else -120.0
            rmsDb[f] = db
            if (db > maxDb) maxDb = db
        }
        // Noise floor from the quietest decile of frames; threshold sits
        // above it but never more than 20 dB below the loudest frame, so
        // soft speech in a continuous recording is not chopped off.
        val sorted = rmsDb.sortedArray()
        val noiseDb = sorted[(frameCount / 10).coerceIn(0, frameCount - 1)]
        val threshold = (noiseDb + 15.0).coerceIn(maxDb - 45.0, maxDb - 20.0)

        // Speech runs, merging gaps shorter than 0.35 s (pauses in a sentence).
        val mergeGap = 18 // frames
        val runs = ArrayList<IntArray>()
        var runStart = -1
        var lastSpeech = -1
        for (f in 0 until frameCount) {
            if (rmsDb[f] > threshold) {
                if (runStart < 0) runStart = f
                lastSpeech = f
            } else if (runStart >= 0 && f - lastSpeech > mergeGap) {
                runs.add(intArrayOf(runStart, lastSpeech))
                runStart = -1
            }
        }
        if (runStart >= 0) runs.add(intArrayOf(runStart, lastSpeech))

        // Drop clicks/short noises (< 0.25 s), pad kept runs by 0.12 s.
        val pad = (0.12 * SAMPLE_RATE).toInt()
        val gapSilence = (0.08 * SAMPLE_RATE).toInt()
        val out = ArrayList<FloatArray>()
        var outSize = 0
        for (run in runs) {
            if (run[1] - run[0] + 1 < 13) continue
            val start = max(0, run[0] * frame - pad)
            val end = min(x.size, (run[1] + 1) * frame + pad)
            if (out.isNotEmpty()) {
                out.add(FloatArray(gapSilence))
                outSize += gapSilence
            }
            val segment = x.copyOfRange(start, end)
            out.add(segment)
            outSize += segment.size
        }
        val result = FloatArray(outSize)
        var pos = 0
        for (part in out) {
            part.copyInto(result, pos)
            pos += part.size
        }
        return result
    }

    /**
     * Normalize towards the level the old Colab flow produced
     * (ffmpeg loudnorm I=-20, TP=-2): RMS about -20 dBFS, peak capped
     * at about -2 dBFS. Gain is capped so a very quiet recording does
     * not just amplify room noise.
     */
    private fun normalize(x: FloatArray) {
        var sum = 0.0
        var peak = 0.0
        for (s in x) {
            val d = s.toDouble()
            sum += d * d
            if (abs(d) > peak) peak = abs(d)
        }
        if (peak == 0.0) return
        val rms = sqrt(sum / x.size)
        val targetRms = 0.1 // -20 dBFS
        val peakCap = 0.794 // -2 dBFS
        var gain = min(targetRms / rms, peakCap / peak)
        gain = gain.coerceIn(0.05, 20.0)
        for (i in x.indices) x[i] = (x[i] * gain).toFloat()
    }

    // ------------------------------------------------------------------
    // Decode a picked audio file to 44.1 kHz mono float samples
    // ------------------------------------------------------------------

    fun decodeAudioFile(context: Context, uri: Uri): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    track = i
                    format = f
                    break
                }
            }
            val inputFormat = format
                ?: throw IllegalStateException("အသံဖိုင် မဟုတ်ပါ / not an audio file")
            extractor.selectTrack(track)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalStateException("အသံဖိုင် မဟုတ်ပါ / not an audio file")
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            val chunks = ArrayList<FloatArray>()
            var totalMono = 0L
            val maxMono = 300L * 48000 // cap at ~5 minutes of reference audio
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val inBuf = codec.getInputBuffer(inIndex)
                        val size = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (size < 0) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (Build.VERSION.SDK_INT >= 29 &&
                            f.containsKey(MediaFormat.KEY_PCM_ENCODING)
                        ) {
                            pcmEncoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outIndex >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIndex)
                        if (outBuf != null && info.size > 0 && totalMono < maxMono) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val mono = toMono(outBuf, channels, pcmEncoding)
                            chunks.add(mono)
                            totalMono += mono.size
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            check(totalMono > 0) { "အသံဖိုင်ကို မဖတ်နိုင်ပါ / could not decode audio file" }
            val mono = FloatArray(totalMono.toInt())
            var pos = 0
            for (chunk in chunks) {
                chunk.copyInto(mono, pos)
                pos += chunk.size
            }
            return resample(mono, sampleRate, SAMPLE_RATE)
        } finally {
            try { codec?.stop() } catch (e: Throwable) { }
            codec?.release()
            extractor.release()
        }
    }

    /** Interleaved PCM -> mono by averaging channels (not left-only). */
    private fun toMono(buf: ByteBuffer, channels: Int, pcmEncoding: Int): FloatArray {
        val ch = max(1, channels)
        buf.order(ByteOrder.nativeOrder())
        return when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val floats = buf.asFloatBuffer()
                val frames = floats.remaining() / ch
                FloatArray(frames) { f ->
                    var sum = 0f
                    for (c in 0 until ch) sum += floats.get(f * ch + c)
                    sum / ch
                }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                val base = buf.position()
                val frames = buf.remaining() / ch
                FloatArray(frames) { f ->
                    var sum = 0f
                    for (c in 0 until ch) {
                        sum += ((buf.get(base + f * ch + c).toInt() and 0xFF) - 128) / 128f
                    }
                    sum / ch
                }
            }
            else -> { // 16-bit, the common case
                val shorts = buf.asShortBuffer()
                val frames = shorts.remaining() / ch
                FloatArray(frames) { f ->
                    var sum = 0f
                    for (c in 0 until ch) sum += shorts.get(f * ch + c) / 32768f
                    sum / ch
                }
            }
        }
    }

    /** Windowed-sinc resampler (anti-aliased when downsampling). */
    private fun resample(input: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (fromRate == toRate || input.isEmpty()) return input
        val ratio = fromRate.toDouble() / toRate
        val outLen = (input.size / ratio).roundToInt()
        val cutoff = min(1.0, toRate.toDouble() / fromRate) * 0.95
        val radius = 16.0
        val halfWidth = radius / cutoff
        val out = FloatArray(outLen)
        for (i in 0 until outLen) {
            val center = i * ratio
            val start = max(0, ceil(center - halfWidth).toInt())
            val end = min(input.size - 1, (center + halfWidth).toInt())
            var sum = 0.0
            var norm = 0.0
            for (j in start..end) {
                val d = (j - center) * cutoff
                val sinc = if (abs(d) < 1e-9) 1.0 else sin(PI * d) / (PI * d)
                val window = 0.5 + 0.5 * cos(PI * d / radius) // Hann over the kernel
                val w = sinc * window
                sum += input[j] * w
                norm += w
            }
            out[i] = if (norm != 0.0) (sum / norm).toFloat() else 0f
        }
        return out
    }
}

/**
 * Log-mel spectrogram matching myanmartts' LogMelSpectrogram exactly:
 *
 *   MelConfig: sr=44100, n_fft=2048, win=2048, hop=512, f_min=0,
 *              f_max=None (=sr/2), pad=(2048-512)/2=768 reflect,
 *              n_mels=128, center=False, mel_scale='slaney'
 *   LinearSpectrogram: reflect-pad 768 both sides, torch.stft with a
 *              periodic Hann window (torch.hann_window default
 *              periodic=True: w[n]=0.5-0.5*cos(2*pi*n/N)), normalized=False,
 *              onesided; magnitude = sqrt(re^2 + im^2 + 1e-6)
 *   torchaudio MelScale(n_mels=128, sr, f_min, f_max, n_stft=1025,
 *              norm='slaney', mel_scale='slaney')
 *   compress: log(clamp(x, min=1e-5))   (natural log)
 *
 * Slaney mel scale (torchaudio.functional.melscale_fbanks / librosa):
 *   f_sp = 200/3; below 1000 Hz mel = f / f_sp (linear);
 *   above: mel = 15 + ln(f/1000) / (ln(6.4)/27), where 15 = 1000/f_sp.
 * Filterbank: n_mels+2 points evenly spaced in mel between f_min and f_max,
 * converted back to Hz; each filter is a triangle over FFT bin frequencies
 *   w = max(0, min((freq-f[i])/(f[i+1]-f[i]), (f[i+2]-freq)/(f[i+2]-f[i+1])))
 * with Slaney area normalization w *= 2 / (f[i+2] - f[i]).
 */
object MelExtractor {

    const val N_MELS = 128
    private const val SAMPLE_RATE = 44100
    private const val N_FFT = 2048
    private const val HOP = 512
    private const val PAD = 768
    private const val N_BINS = N_FFT / 2 + 1

    private val window = FloatArray(N_FFT) { n ->
        (0.5 - 0.5 * cos(2.0 * PI * n / N_FFT)).toFloat()
    }

    // Sparse Slaney filterbank: for each mel band, weights over a bin range.
    private val filterStart: IntArray
    private val filterWeights: Array<FloatArray>

    init {
        val fMin = 0.0
        val fMax = SAMPLE_RATE / 2.0
        val melMin = hzToMelSlaney(fMin)
        val melMax = hzToMelSlaney(fMax)
        val fPts = DoubleArray(N_MELS + 2) { i ->
            melToHzSlaney(melMin + (melMax - melMin) * i / (N_MELS + 1))
        }
        filterStart = IntArray(N_MELS)
        filterWeights = Array(N_MELS) { m ->
            val left = fPts[m]
            val center = fPts[m + 1]
            val right = fPts[m + 2]
            val enorm = 2.0 / (right - left)
            val weights = FloatArray(N_BINS)
            var first = N_BINS
            var last = -1
            for (bin in 0 until N_BINS) {
                val freq = bin.toDouble() * SAMPLE_RATE / N_FFT
                val down = (freq - left) / (center - left)
                val up = (right - freq) / (right - center)
                val w = max(0.0, min(down, up)) * enorm
                if (w > 0.0) {
                    weights[bin] = w.toFloat()
                    if (bin < first) first = bin
                    last = bin
                }
            }
            filterStart[m] = if (last >= 0) first else 0
            if (last >= 0) weights.copyOfRange(first, last + 1) else FloatArray(0)
        }
    }

    private fun hzToMelSlaney(f: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp // 15
        val logStep = ln(6.4) / 27.0
        return if (f < minLogHz) f / fSp else minLogMel + ln(f / minLogHz) / logStep
    }

    private fun melToHzSlaney(mel: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        return if (mel < minLogMel) mel * fSp
        else minLogHz * kotlin.math.exp(logStep * (mel - minLogMel))
    }

    /**
     * Returns log-mel in row-major [N_MELS][frames] layout, ready for the
     * ref_encoder input tensor [1, 128, T].
     */
    fun logMel(samples: FloatArray): FloatArray {
        require(samples.size >= HOP) { "အသံ တိုလွန်းပါတယ် / audio too short" }
        val paddedLen = samples.size + 2 * PAD
        val frames = (paddedLen - N_FFT) / HOP + 1
        val out = FloatArray(N_MELS * frames)
        val re = FloatArray(N_FFT)
        val im = FloatArray(N_FFT)
        val magnitude = FloatArray(N_BINS)
        for (frame in 0 until frames) {
            val base = frame * HOP - PAD
            for (n in 0 until N_FFT) {
                re[n] = samples[reflectIndex(base + n, samples.size)] * window[n]
                im[n] = 0f
            }
            fft(re, im)
            for (bin in 0 until N_BINS) {
                val r = re[bin].toDouble()
                val i = im[bin].toDouble()
                magnitude[bin] = sqrt(r * r + i * i + 1e-6).toFloat()
            }
            for (m in 0 until N_MELS) {
                val weights = filterWeights[m]
                val startBin = filterStart[m]
                var sum = 0.0
                for (k in weights.indices) {
                    sum += magnitude[startBin + k].toDouble() * weights[k]
                }
                out[m * frames + frame] = ln(max(sum, 1e-5)).toFloat()
            }
        }
        return out
    }

    /** PyTorch F.pad(mode='reflect') index mapping (edge not repeated). */
    private fun reflectIndex(index: Int, length: Int): Int {
        if (length == 1) return 0
        val period = 2 * (length - 1)
        var i = index % period
        if (i < 0) i += period
        return if (i < length) i else period - i
    }

    /** Iterative radix-2 FFT, in place. Length must be a power of two. */
    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                var tmp = re[i]; re[i] = re[j]; re[j] = tmp
                tmp = im[i]; im[i] = im[j]; im[j] = tmp
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wRe = cos(angle)
            val wIm = sin(angle)
            var i = 0
            while (i < n) {
                var curRe = 1.0
                var curIm = 0.0
                val half = len / 2
                for (k in 0 until half) {
                    val uRe = re[i + k].toDouble()
                    val uIm = im[i + k].toDouble()
                    val vRe0 = re[i + k + half].toDouble()
                    val vIm0 = im[i + k + half].toDouble()
                    val vRe = vRe0 * curRe - vIm0 * curIm
                    val vIm = vRe0 * curIm + vIm0 * curRe
                    re[i + k] = (uRe + vRe).toFloat()
                    im[i + k] = (uIm + vIm).toFloat()
                    re[i + k + half] = (uRe - vRe).toFloat()
                    im[i + k + half] = (uIm - vIm).toFloat()
                    val nextRe = curRe * wRe - curIm * wIm
                    curIm = curRe * wIm + curIm * wRe
                    curRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/**
 * Microphone recorder: 44.1 kHz mono PCM16 via AudioRecord.
 * [onLevel] is called from the recorder thread with (elapsedSeconds,
 * levelDb); the caller should hop to the UI thread.
 */
class VoiceRecorder(private val onLevel: (Double, Double) -> Unit) {

    @Volatile private var recording = false
    private var recorder: AudioRecord? = null
    private var thread: Thread? = null
    private val chunks = ArrayList<FloatArray>()
    private var totalSamples = 0

    val isRecording: Boolean get() = recording

    fun start() {
        check(!recording) { "အသံသွင်းနေပြီးသားပါ / already recording" }
        val minBuffer = AudioRecord.getMinBufferSize(
            VoiceClone.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "မိုက်ခရိုဖုန်း မရပါ / microphone unavailable" }
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            VoiceClone.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(minBuffer * 2, VoiceClone.SAMPLE_RATE) // ~0.5 s of PCM16
        )
        check(rec.state == AudioRecord.STATE_INITIALIZED) {
            rec.release()
            "မိုက်ခရိုဖုန်း စတင်မရပါ — permission စစ်ပါ / microphone failed to start"
        }
        recorder = rec
        chunks.clear()
        totalSamples = 0
        recording = true
        rec.startRecording()
        thread = Thread {
            val buffer = ShortArray(4096)
            val maxSamples = VoiceClone.SAMPLE_RATE * 120 // 2 minute cap
            while (recording && totalSamples < maxSamples) {
                val read = rec.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    if (!recording) break
                    continue
                }
                val chunk = FloatArray(read)
                var sum = 0.0
                for (i in 0 until read) {
                    val s = buffer[i] / 32768f
                    chunk[i] = s
                    sum += s.toDouble() * s
                }
                synchronized(chunks) { chunks.add(chunk) }
                totalSamples += read
                val rms = sqrt(sum / read)
                val levelDb = if (rms > 0) 20.0 * kotlin.math.log10(rms) else -90.0
                onLevel(totalSamples.toDouble() / VoiceClone.SAMPLE_RATE, levelDb)
            }
            recording = false
        }.apply { isDaemon = true; start() }
    }

    /** Stop recording and return the captured 44.1 kHz mono samples. */
    fun stop(): FloatArray {
        if (!recording && recorder == null) return FloatArray(0)
        recording = false
        try { recorder?.stop() } catch (e: Throwable) { }
        thread?.join(2000)
        recorder?.release()
        recorder = null
        thread = null
        val result = FloatArray(totalSamples)
        var pos = 0
        synchronized(chunks) {
            for (chunk in chunks) {
                chunk.copyInto(result, pos)
                pos += chunk.size
            }
            chunks.clear()
        }
        totalSamples = 0
        return result
    }
}
