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

class Seg(val start: Double, val end: Double, val text: String)

class TtsEngine(dir: File) {

    companion object {
        private val FILES = listOf(
            "text_part.onnx", "decoder_step.onnx", "vocoder.onnx", "ref_c.bin", "symbols.txt"
        )
        private const val MELS = 128
        private const val STEPS = 24
        private const val HOP = 512
        private const val RATE = 44100
        private const val MAX_CHARS = 120

        fun isInstalled(dir: File) = FILES.all { File(dir, it).length() > 0 }

        fun install(zip: InputStream, dir: File) {
            dir.deleteRecursively()
            dir.mkdirs()
            ZipInputStream(zip.buffered()).use { z ->
                while (true) {
                    val entry = z.nextEntry ?: break
                    val name = File(entry.name).name
                    if (name in FILES) File(dir, name).outputStream().use { z.copyTo(it) }
                }
            }
            check(isInstalled(dir)) { "zip ထဲမှာ ဖိုင်မစုံပါ" }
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
    private val textPart = open(File(dir, "text_part.onnx"))
    private val decoder = open(File(dir, "decoder_step.onnx"))
    private val vocoder = open(File(dir, "vocoder.onnx"))
    private val voice: FloatArray
    private val ids: Map<Char, Long>

    init {
        val bytes = ByteBuffer.wrap(File(dir, "ref_c.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        voice = FloatArray(bytes.remaining() / 4).also { bytes.asFloatBuffer().get(it) }
        ids = File(dir, "symbols.txt").readText().split("\n")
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
            val v = run(
                decoder, mapOf(
                    "t" to tensor(floatArrayOf(step.toFloat() / STEPS)),
                    "x" to tensor(z, 1, MELS.toLong(), len),
                    "mask" to tensor(mask, 1, 1, len),
                    "mu" to tensor(muY, 1, MELS.toLong(), len),
                    "c" to voiceTensor()
                )
            )[0]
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
                // အချိန်ကွက်ထက် ရှည်ရင် အများဆုံး ၂ ဆ မြန်အောင်၊ တိုရင် မူလအတိုင်း
                val scale = minOf(1.0 / voice, slot.toDouble() / natural).coerceIn(0.4, 1.0)
                val audio = plans.map { render(it, scale) }
                val begin = maxOf((s.start * RATE).toLong(), written)
                silence(begin - written)
                written = begin
                audio.forEach { pcm(it) }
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
        textPart.close()
        decoder.close()
        vocoder.close()
    }
}
