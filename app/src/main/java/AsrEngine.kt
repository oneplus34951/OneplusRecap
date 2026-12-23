package com.me.recap

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Whisper (sherpa-onnx) ASR: ဗီဒီယိုအသံကနေ အချိန်ပါတဲ့ စာသားကြောင်းတွေ ထုတ်ပေးတယ်။
// Segment အချိန်တွေက Gemini ခန့်မှန်းတာ မဟုတ်ဘဲ တကယ့်အသံအချိန်တွေ ဖြစ်အောင်
// အသံကို တိတ်ဆိတ်တဲ့နေရာတွေမှာ ဖြတ်ပြီး အပိုင်းလိုက် transcribe လုပ်တယ်။
object AsrEngine {
    data class Line(val start: Double, val end: Double, val text: String)

    // whisper base (multilingual) int8: encoder ~29 MB + decoder ~131 MB + tokens ~0.8 MB
    private val files = listOf(
        "base-encoder.int8.onnx" to 29120534L,
        "base-decoder.int8.onnx" to 130672026L,
        "base-tokens.txt" to 816730L
    )
    private const val BASE_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/"

    fun isInstalled(dir: File): Boolean =
        files.all { (name, size) -> File(dir, name).let { it.exists() && it.length() >= size * 9 / 10 } }

    fun download(dir: File, onProgress: (downloaded: Long, total: Long) -> Unit) {
        dir.mkdirs()
        val total = files.sumOf { it.second }
        var done = 0L
        for ((name, size) in files) {
            val out = File(dir, name)
            if (out.exists() && out.length() >= size * 9 / 10) {
                done += size
                onProgress(done, total)
                continue
            }
            val tmp = File(dir, "$name.part")
            // လိုင်းပြတ်ရင် .part ကနေ Range နဲ့ ဆက်ဆွဲမယ်၊ အကြိမ်ကြိမ် ပြန်ကြိုးစားမယ်
            var lastErr: Exception? = null
            var attempts = 0
            while (tmp.length() < size && attempts < 12) {
                attempts++
                try {
                    val offset = if (tmp.exists()) tmp.length() else 0L
                    val conn = URL(BASE_URL + name).openConnection() as HttpURLConnection
                    conn.connectTimeout = 30000
                    conn.readTimeout = 60000
                    conn.instanceFollowRedirects = true
                    if (offset > 0) conn.setRequestProperty("Range", "bytes=$offset-")
                    val code = conn.responseCode
                    val append = offset > 0 && code == 206
                    if (code != 200 && code != 206) throw IllegalStateException("HTTP $code")
                    conn.inputStream.use { input ->
                        java.io.FileOutputStream(tmp, append).use { output ->
                            val buf = ByteArray(256 * 1024)
                            var fileDone = if (append) offset else 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                fileDone += n
                                onProgress(done + fileDone, total)
                            }
                        }
                    }
                } catch (e: Exception) {
                    lastErr = e
                    Thread.sleep(2000)
                }
            }
            if (tmp.length() < size * 9 / 10) {
                throw IllegalStateException("Download incomplete: $name (${lastErr?.message ?: "unknown"})")
            }
            if (out.exists()) out.delete()
            tmp.renameTo(out)
            done += size
            onProgress(done, total)
        }
    }

    // samples44k: 44.1 kHz mono float (VoiceClone.decodeAudioFile ရဲ့ output)
    // lang: whisper language code ("zh", "en", ...)၊ "" ဆို အလိုအလျောက် သိမယ်
    fun transcribe(
        dir: File,
        samples44k: FloatArray,
        lang: String,
        onProgress: (doneChunks: Int, totalChunks: Int) -> Unit
    ): List<Line> {
        val samples = resample(samples44k, 44100, 16000)
        val chunks = splitAtSilences(samples, 16000)
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = File(dir, "base-encoder.int8.onnx").absolutePath,
                    decoder = File(dir, "base-decoder.int8.onnx").absolutePath,
                    language = lang,
                    task = "transcribe"
                ),
                tokens = File(dir, "base-tokens.txt").absolutePath,
                numThreads = 4,
                provider = "cpu"
            )
        )
        val recognizer = OfflineRecognizer(null, config)
        try {
            val lines = mutableListOf<Line>()
            chunks.forEachIndexed { i, range ->
                val chunk = samples.copyOfRange(range.first, range.last + 1)
                val stream = recognizer.createStream()
                try {
                    stream.acceptWaveform(chunk, 16000)
                    recognizer.decode(stream)
                    val text = recognizer.getResult(stream).text.trim()
                    if (text.isNotEmpty()) {
                        val (onset, offset) = speechBounds(chunk, 16000)
                        lines.add(
                            Line(
                                (range.first + onset) / 16000.0,
                                (range.first + offset) / 16000.0,
                                text
                            )
                        )
                    }
                } finally {
                    stream.release()
                }
                onProgress(i + 1, chunks.size)
            }
            return lines
        } finally {
            recognizer.release()
        }
    }

    private fun resample(input: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (fromRate == toRate || input.isEmpty()) return input
        val outLen = (input.size.toLong() * toRate / fromRate).toInt()
        val out = FloatArray(outLen)
        val ratio = fromRate.toDouble() / toRate
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt()
            val frac = (pos - idx).toFloat()
            val a = input[min(idx, input.size - 1)]
            val b = input[min(idx + 1, input.size - 1)]
            out[i] = a + (b - a) * frac
        }
        return out
    }

    // ၄–၈ စက္ကန့် အပိုင်းတွေအဖြစ် ဖြတ်မယ်၊ ဖြတ်တဲ့နေရာကို အတိတ်ဆိတ်ဆုံး နေရာမှာ ရွေးမယ်
    private fun splitAtSilences(samples: FloatArray, rate: Int): List<IntRange> {
        val minLen = 4 * rate
        val maxLen = 8 * rate
        val frame = rate / 10 // 0.1s
        val ranges = mutableListOf<IntRange>()
        var start = 0
        while (start < samples.size) {
            val remaining = samples.size - start
            if (remaining <= maxLen) {
                ranges.add(start until samples.size)
                break
            }
            // minLen..maxLen ကြားမှာ energy အနည်းဆုံး 0.3s နေရာကို ရှာမယ်
            var bestPos = start + maxLen
            var bestEnergy = Double.MAX_VALUE
            var pos = start + minLen
            while (pos <= start + maxLen) {
                var sum = 0.0
                val end = min(pos + 3 * frame, samples.size)
                var i = pos
                while (i < end) {
                    sum += abs(samples[i].toDouble())
                    i += 16 // နမူနာယူပြီး မြန်အောင်
                }
                if (sum < bestEnergy) {
                    bestEnergy = sum
                    bestPos = pos
                }
                pos += frame
            }
            ranges.add(start until bestPos)
            start = bestPos
        }
        return ranges.filter { it.last - it.first > rate / 2 }
    }

    // chunk ထဲမှာ စကား တကယ် စပြော/ဆုံးတဲ့ နေရာကို energy နဲ့ ရှာမယ်
    private fun speechBounds(chunk: FloatArray, rate: Int): Pair<Int, Int> {
        val frame = rate / 20 // 0.05s
        if (chunk.size < frame * 2) return 0 to chunk.size
        val frames = chunk.size / frame
        val energy = DoubleArray(frames)
        var peak = 0.0
        for (f in 0 until frames) {
            var sum = 0.0
            var i = f * frame
            val end = i + frame
            while (i < end) { sum += abs(chunk[i].toDouble()); i += 4 }
            energy[f] = sum
            if (sum > peak) peak = sum
        }
        val threshold = max(peak * 0.08, 1e-6)
        var first = 0
        while (first < frames && energy[first] < threshold) first++
        var last = frames - 1
        while (last > first && energy[last] < threshold) last--
        if (first >= frames) return 0 to chunk.size
        val onset = max(0, first * frame - frame / 2)
        val offset = min(chunk.size, (last + 1) * frame + frame / 2)
        return onset to offset
    }

    // အသံ level စစ်ဖို့ (status မှာ ပြဖို့)
    fun rms(samples: FloatArray): Double {
        if (samples.isEmpty()) return 0.0
        var sum = 0.0
        var i = 0
        while (i < samples.size) {
            sum += samples[i].toDouble() * samples[i]
            i += 16
        }
        val n = max(1, samples.size / 16)
        return sqrt(sum / n)
    }

    fun fmtTime(sec: Double): String {
        val total = sec.roundToInt()
        return "%d:%02d".format(total / 60, total % 60)
    }
}
