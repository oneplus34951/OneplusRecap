package com.me.recap

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import java.util.zip.ZipInputStream
import kotlin.math.ceil
import kotlin.math.exp

class Seg(val start: Double, val end: Double, val text: String, val speaker: Int = 0, val type: String = "")

/**
 * Per-segment timeline fitting: narration must start exactly at its
 * segment start and must never push the next segment late (scene sync
 * beats completeness). Leading/trailing silence is trimmed, speech that
 * overflows its slot is sped up (OLA time-stretch, pitch kept) by at
 * most 1.25x, and anything still too long is trimmed with a short fade.
 */
object TimelineFit {
    fun fit(samples: FloatArray, limitSamples: Int, rate: Int): FloatArray {
        if (samples.isEmpty() || limitSamples <= 0) return FloatArray(0)
        var a = 0
        var b = samples.size
        val thresh = 0.01f
        while (a < b && kotlin.math.abs(samples[a]) < thresh) a++
        while (b > a && kotlin.math.abs(samples[b - 1]) < thresh) b--
        // keep a tiny breath of silence at both ends
        a = maxOf(0, a - rate / 100)
        b = minOf(samples.size, b + rate / 50)
        var out = samples.copyOfRange(a, b)
        if (out.size <= limitSamples) return out
        val factor = minOf(out.size.toDouble() / limitSamples, 1.25)
        if (factor > 1.01) out = stretch(out, factor)
        if (out.size > limitSamples) {
            out = out.copyOf(limitSamples)
            val fade = minOf(limitSamples, rate / 33)
            for (i in 0 until fade) {
                val k = limitSamples - fade + i
                out[k] = out[k] * (1f - i.toFloat() / fade)
            }
        }
        return out
    }

    // Overlap-add time stretch: factor > 1 makes speech faster, pitch kept.
    private fun stretch(x: FloatArray, factor: Double): FloatArray {
        val win = 1024
        val hopOut = 256
        val hopIn = hopOut * factor
        val outLen = (x.size / factor).toInt()
        if (outLen <= win) return x
        val out = FloatArray(outLen + win)
        val norm = FloatArray(outLen + win)
        var inPos = 0.0
        var outPos = 0
        while (outPos + win < out.size && inPos + win < x.size) {
            val ip = inPos.toInt()
            for (i in 0 until win) {
                val w = (0.5 - 0.5 * kotlin.math.cos(2.0 * Math.PI * i / (win - 1))).toFloat()
                out[outPos + i] += x[ip + i] * w
                norm[outPos + i] += w
            }
            inPos += hopIn
            outPos += hopOut
        }
        val res = FloatArray(minOf(outLen, outPos + win))
        for (i in res.indices) res[i] = if (norm[i] > 0.001f) out[i] / norm[i] else 0f
        return res
    }
}

/**
 * Myanmar TTS engine.
 *
 * The downloadable model pack ([modelDir]) and the user's cloned voice
 * profile ([voiceFile], a 256-dim float32 vector) are stored separately, so
 * downloading/reinstalling a model pack never deletes the cloned voice.
 */
class TtsEngine(private val modelDir: File, private val voiceFile: File) {

    companion object {
        /** Files that make up the downloadable model pack (no voice profile). */
        val MODEL_FILES = listOf(
            "text_part.onnx", "decoder_step.onnx", "vocoder.onnx",
            "ref_encoder.onnx", "symbols.txt", "manifest.json"
        )

        /** Files needed just to synthesize with an existing voice profile. */
        private val SYNTH_FILES = listOf(
            "text_part.onnx", "decoder_step.onnx", "vocoder.onnx", "symbols.txt"
        )

        const val VOICE_DIM = 256
        private const val MELS = 128
        private const val STEPS = 24
        private const val HOP = 512
        private const val RATE = 44100
        private const val MAX_CHARS = 120

        /** True when the synthesis model files are present. */
        fun isModelInstalled(modelDir: File) =
            SYNTH_FILES.all { File(modelDir, it).length() > 0 }

        /** True when the in-app voice-clone encoder is also present. */
        fun isCloneEngineInstalled(modelDir: File) =
            isModelInstalled(modelDir) && File(modelDir, "ref_encoder.onnx").length() > 0

        /** True when a cloned voice profile exists. */
        fun isVoiceInstalled(voiceFile: File) =
            voiceFile.length() == (VOICE_DIM * 4).toLong()

        /** Backwards-compatible alias for the old single-directory check. */
        fun isInstalled(modelDir: File) = isModelInstalled(modelDir)

        /**
         * Older installs kept ref_c.bin inside the model directory. Move it to
         * the standalone voice profile location the first time we see it.
         */
        fun migrateLegacyVoice(modelDir: File, voiceFile: File) {
            val legacy = File(modelDir, "ref_c.bin")
            if (!isVoiceInstalled(voiceFile) && legacy.length() == (VOICE_DIM * 4).toLong()) {
                voiceFile.parentFile?.mkdirs()
                legacy.copyTo(voiceFile, overwrite = true)
            }
        }

        /**
         * Install a manually picked zip. Accepts both the new model pack
         * (tts_model_pack.zip, no voice inside) and the legacy Colab zip
         * (tts_onnx.zip, whose ref_c.bin becomes the voice profile).
         * An existing voice profile is kept when the zip has no ref_c.bin.
         */
        fun install(zip: InputStream, modelDir: File, voiceFile: File) {
            val parent = modelDir.parentFile ?: File(".")
            val staging = File(parent, "model_staging")
            staging.deleteRecursively()
            staging.mkdirs()
            try {
                val allowed = (MODEL_FILES + "ref_c.bin").toSet()
                ZipInputStream(zip.buffered()).use { z ->
                    while (true) {
                        val entry = z.nextEntry ?: break
                        // Only flat, known file names are accepted (zip-slip safe).
                        val name = File(entry.name).name
                        if (!entry.isDirectory && name in allowed) {
                            File(staging, name).outputStream().use { z.copyTo(it) }
                        }
                    }
                }
                check(SYNTH_FILES.all { File(staging, it).length() > 0 }) {
                    "zip ထဲမှာ model ဖိုင်မစုံပါ / model files missing in zip"
                }
                val stagedVoice = File(staging, "ref_c.bin")
                if (stagedVoice.exists()) {
                    check(stagedVoice.length() == (VOICE_DIM * 4).toLong()) {
                        "ref_c.bin အရွယ်အစား မမှန်ပါ / bad ref_c.bin size"
                    }
                }
                modelDir.mkdirs()
                for (name in MODEL_FILES) {
                    val src = File(staging, name)
                    if (src.exists()) src.copyTo(File(modelDir, name), overwrite = true)
                }
                if (stagedVoice.exists()) {
                    voiceFile.parentFile?.mkdirs()
                    stagedVoice.copyTo(voiceFile, overwrite = true)
                }
                // The voice profile no longer lives inside the model directory.
                File(modelDir, "ref_c.bin").delete()
            } finally {
                staging.deleteRecursively()
            }
        }

        // စာကြောင်းရှည်ရင် အပိုင်းငယ်ခွဲ
        private fun split(text: String): List<String> {
            val out = mutableListOf<String>()
            for (sentence in text.split(Regex("(?<=[။.!?\\n])"))) {
                var rest = sentence.trim()
                while (rest.length > MAX_CHARS) {
                    var cut = rest.lastIndexOfAny(charArrayOf('၊', ' '), MAX_CHARS)
                    if (cut < MAX_CHARS / 3) {
                        cut = MAX_CHARS
                        while (cut > 1 && rest[cut] in 'ါ'..'ှ') cut--
                        cut--
                    }
                    out.add(rest.substring(0, cut + 1).trim())
                    rest = rest.substring(cut + 1).trim()
                }
                if (rest.isNotEmpty()) out.add(rest)
            }
            return out
        }
    }

    private val env = OrtEnvironment.getEnvironment()
    private val textPart = open(File(modelDir, "text_part.onnx"))
    private val decoder = open(File(modelDir, "decoder_step.onnx"))
    private val vocoder = open(File(modelDir, "vocoder.onnx"))
    private val voice: FloatArray
    private val ids: Map<Char, Long>
    private var closed = false

    /** Guidance strength: higher = closer to cloned voice, may distort. */
    var cfg: Float = 3.0f

    init {
        val bytes = ByteBuffer.wrap(voiceFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        voice = FloatArray(bytes.remaining() / 4).also { bytes.asFloatBuffer().get(it) }
        require(voice.size == VOICE_DIM) { "အသံ profile မမှန်ပါ / bad voice profile" }
        ids = File(modelDir, "symbols.txt").readText().split("\n")
            .filter { it.isNotEmpty() }
            .mapIndexed { i, s -> s[0] to i.toLong() }.toMap()
    }

    private fun open(f: File): OrtSession = env.createSession(f.absolutePath, OrtSession.SessionOptions())

    private fun tensor(data: FloatArray, vararg shape: Long) =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape)

    private fun tensor(data: LongArray, vararg shape: Long) =
        OnnxTensor.createTensor(env, LongBuffer.wrap(data), shape)

    private fun run(session: OrtSession, inputs: Map<String, OnnxTensor>): List<FloatArray> {
        try {
            session.run(inputs).use { result ->
                return (0 until result.size()).map { i ->
                    val buf = (result.get(i) as OnnxTensor).floatBuffer
                    FloatArray(buf.remaining()).also { buf.get(it) }
                }
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    private fun tokens(text: String): LongArray {
        val clean = text.replace(Regex("[ \\t\\n\\r]+"), " ").trim()
        val seq = clean.mapNotNull { ids[it] }.filter { it != 0L }
        if (seq.isEmpty()) return LongArray(0)
        val x = LongArray(seq.size * 2 + 1)
        seq.forEachIndexed { i, id -> x[i * 2 + 1] = id }
        return x
    }

    private fun voiceTensor() = tensor(voice, 1, voice.size.toLong())

    private class Plan(val n: Int, val mu: FloatArray, val logw: FloatArray)

    private fun plan(x: LongArray): Plan {
        val n = x.size
        val (mu, logw) = run(
            textPart, mapOf(
                "x" to tensor(x, 1, n.toLong()),
                "x_lengths" to tensor(longArrayOf(n.toLong()), 1),
                "c" to voiceTensor()
            )
        )
        return Plan(n, mu, logw)
    }

    private fun frames(p: Plan, scale: Double): Int {
        var s = 0
        for (i in 0 until p.n) s += ceil(exp(p.logw[i].toDouble()) * scale).toInt()
        return maxOf(s, 1)
    }

    private fun render(p: Plan, scale: Double): FloatArray {
        val n = p.n
        val dur = IntArray(n) { ceil(exp(p.logw[it].toDouble()) * scale).toInt() }
        val total = maxOf(dur.sum(), 1)
        val muY = FloatArray(MELS * total)
        var t = 0
        for (i in 0 until n) {
            repeat(dur[i]) {
                for (m in 0 until MELS) muY[m * total + t] = p.mu[m * n + i]
                t++
            }
        }
        val random = Random()
        val z = FloatArray(MELS * total) { random.nextGaussian().toFloat() }
        val mask = FloatArray(total) { 1f }
        val len = total.toLong()
        for (step in 0 until STEPS) {
            val inputs = mutableMapOf(
                "t" to tensor(floatArrayOf(step.toFloat() / STEPS)),
                "x" to tensor(z, 1, MELS.toLong(), len),
                "mask" to tensor(mask, 1, 1, len),
                "mu" to tensor(muY, 1, MELS.toLong(), len),
                "c" to voiceTensor()
            )
            // Newer model packs take cfg as an input; older packs baked in 3.0
            if (decoder.inputNames.contains("cfg")) {
                inputs["cfg"] = tensor(floatArrayOf(cfg))
            }
            val v = run(decoder, inputs)[0]
            for (i in z.indices) z[i] += v[i] / STEPS
        }
        return run(vocoder, mapOf("mel" to tensor(z, 1, MELS.toLong(), len)))[0]
    }

    fun synthesize(text: String, out: File, voice: Double, progress: (Int, Int) -> Unit) {
        val parts = split(text).map { tokens(it) }.filter { it.isNotEmpty() }
        require(parts.isNotEmpty()) { "ဖတ်စရာ မြန်မာစာ မရှိပါ" }
        val audio = parts.mapIndexed { i, x ->
            progress(i + 1, parts.size)
            render(plan(x), (1.0 / voice).coerceIn(0.4, 1.0))
        }
        writeWav(out, audio)
    }

    // JSON ရဲ့ start/end အချိန်အတိုင်း အသံကို နေရာချထုတ်ခြင်း
    fun synthesizeTimeline(segs: List<Seg>, out: File, voice: Double, progress: (Int, Int) -> Unit): List<Seg> {
        require(segs.isNotEmpty()) { "အပိုင်း မရှိပါ" }
        val spans = ArrayList<Seg>()
        java.io.RandomAccessFile(out, "rw").use { f ->
            f.setLength(0)
            f.write(ByteArray(44))
            var written = 0L

            fun silence(samples: Long) {
                var left = samples * 2
                val zeros = ByteArray(65536)
                while (left > 0) {
                    val k = minOf(left, zeros.size.toLong()).toInt()
                    f.write(zeros, 0, k)
                    left -= k
                }
            }

            fun pcm(a: FloatArray) {
                val buf = ByteBuffer.allocate(a.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (s in a) buf.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
                f.write(buf.array())
                written += a.size
            }

            for ((i, s) in segs.withIndex()) {
                progress(i + 1, segs.size)
                val parts = split(s.text).map { tokens(it) }.filter { it.isNotEmpty() }
                if (parts.isEmpty()) continue
                val plans = parts.map { plan(it) }
                val slot = ((s.end - s.start) * RATE / HOP).toInt()
                val natural = plans.sumOf { frames(it, 1.0) }
                // အသံမြန်နှုန်း bar ကို အခြေခံထားတယ်။ အချိန်ကွက်ထက် ရှည်ရင်
                // ကွက်ထဲဝင်အောင် မြန်ပေးပြီး၊ တိုနေရင် ကွက်ရဲ့ ~92% ပြည့်အောင်
                // ဆွဲဆန့်ပေးပေမယ့် ရွေးထားတဲ့မြန်နှုန်းထက် 1.35 ဆထက် ပိုမနှေးဘူး။
                // (အရင်က auto-fit က bar ကို ကျော်သွားလို့ 2.0x ထားလည်း မမြန်ခဲ့ဘူး)
                val base = 1.0 / voice
                val fit = slot.toDouble() * 0.92 / natural
                val scale = if (fit >= base) {
                    minOf(fit, base * 1.35).coerceAtMost(1.45)
                } else {
                    (slot.toDouble() / natural).coerceIn(0.4, 1.45)
                }
                val partsAudio = plans.map { render(it, scale) }
                val joined = FloatArray(partsAudio.sumOf { it.size })
                var jp = 0
                for (part in partsAudio) {
                    part.copyInto(joined, jp); jp += part.size
                }
                val limitSec = if (i + 1 < segs.size) segs[i + 1].start - s.start
                    else s.end - s.start
                val fitted = TimelineFit.fit(joined.copyOf(jp), (limitSec * RATE).toInt(), RATE)
                val begin = (s.start * RATE).toLong()
                f.seek(44 + written * 2)
                if (begin > written) silence(begin - written) else f.seek(44 + begin * 2)
                written = begin
                pcm(fitted)
                spans.add(Seg(begin.toDouble() / RATE, written.toDouble() / RATE, s.text))
            }
            val endSample = (segs.last().end * RATE).toLong()
            if (endSample > written) {
                silence(endSample - written)
                written = endSample
            }
            f.seek(0)
            f.write(wavHeader((written * 2).toInt()))
        }
        return spans
    }

    private fun wavHeader(size: Int): ByteArray {
        val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
        head.putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2)
        head.putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        return head.array()
    }

    private fun writeWav(out: File, audio: List<FloatArray>) {
        val size = audio.sumOf { it.size } * 2
        out.outputStream().buffered().use { stream ->
            stream.write(wavHeader(size))
            for (part in audio) {
                val pcm = ByteBuffer.allocate(part.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (s in part) pcm.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
                stream.write(pcm.array())
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        textPart.close()
        decoder.close()
        vocoder.close()
    }
}
