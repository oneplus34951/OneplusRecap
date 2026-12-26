package com.me.recap

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// ဖုန်းထဲက Text-to-Speech engine (Google TTS) နဲ့ English narration ထုတ်ခြင်း။
// ကိုယ့်အသံ model မလိုပါဘူး။ အသံထုတ်ပုံစံ (timeline) က မြန်မာ engine နဲ့ အတူတူပါပဲ။
class EnglishTts(context: Context, private val locale: Locale, voiceName: String? = null) {
    private val rate = 44100
    private var tts: TextToSpeech? = null

    // 0 = အဆင်သင့်၊ 1 = TTS engine မရှိ/စတင်မရ၊ 2 = ဒီ English voice data မရှိသေး
    var state = 0
        private set

    @Volatile
    private var waiting: CountDownLatch? = null

    @Volatile
    private var failed = false

    init {
        val ready = CountDownLatch(1)
        var ok = false
        tts = TextToSpeech(context.applicationContext) { st ->
            ok = st == TextToSpeech.SUCCESS
            ready.countDown()
        }
        ready.await(15, TimeUnit.SECONDS)
        val engine = tts
        if (!ok || engine == null) {
            state = 1
        } else {
            var r = engine.setLanguage(locale)
            // ဒီ locale (hi-IN) မရရင် ဘာသာစကားတစ်ခုတည်း (hi) နဲ့ ထပ်စမ်း
            if (bad(r)) r = engine.setLanguage(Locale(locale.language))
            // ဒါလည်း မရရင် ဖုန်းထဲမှာ ရှိတဲ့ အသံစာရင်းထဲက အဲဒီဘာသာ အသံတစ်ခုကို တိုက်ရိုက်ရွေး
            if (bad(r)) {
                val v = try {
                    engine.voices?.filter { it.locale.language == locale.language }
                        ?.sortedBy { it.isNetworkConnectionRequired }?.firstOrNull()
                } catch (e: Throwable) {
                    null
                }
                if (v != null && engine.setVoice(v) == TextToSpeech.SUCCESS) r = TextToSpeech.LANG_AVAILABLE
            }
            if (bad(r)) state = 2
            if (state == 0 && voiceName != null) {
                try {
                    engine.voices?.firstOrNull { it.name == voiceName }?.let { engine.setVoice(it) }
                } catch (e: Throwable) {
                }
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    waiting?.countDown()
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    failed = true
                    waiting?.countDown()
                }
            })
        }
    }

    private fun bad(r: Int) = r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED

    // Error စာထဲ ထည့်ဖို့ (ဘယ် engine၊ ဘယ်ဘာသာ)
    fun detail(): String = "engine=" + (try { tts?.defaultEngine } catch (e: Throwable) { null }) + ", lang=" + locale.toLanguageTag()

    // ဒီ English locale အတွက် ဖုန်းထဲမှာ ရှိတဲ့ အသံစာရင်း (အင်တာနက်မလိုတာတွေ)
    fun voiceNames(): List<String> = try {
        val local = tts?.voices?.filter {
            it.locale.language == locale.language &&
                (locale.country.isEmpty() || it.locale.country == locale.country)
        } ?: emptyList()
        val offline = local.filter { !it.isNetworkConnectionRequired }
        (if (offline.isNotEmpty()) offline else local).map { it.name }.sorted()
    } catch (e: Throwable) {
        emptyList()
    }

    // အသံတစ်ခုကို စမ်းနားထောင်ခြင်း
    fun preview(name: String, sample: String) {
        val engine = tts ?: return
        try {
            engine.voices?.firstOrNull { it.name == name }?.let { engine.setVoice(it) }
            engine.setSpeechRate(1.0f)
            engine.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "preview")
        } catch (e: Throwable) {
        }
    }

    // စာတစ်ကြောင်းကို အသံထုတ်ပြီး mono float (44100 Hz) ပြန်ပေးသည်
    private fun speak(text: String, speechRate: Float, pitch: Float = 1.0f): FloatArray {
        val engine = tts ?: throw IllegalStateException("TTS မစတင်ရသေးပါ")
        val file = File.createTempFile("entts", ".wav")
        try {
            val latch = CountDownLatch(1)
            waiting = latch
            failed = false
            engine.setSpeechRate(speechRate.coerceIn(0.3f, 3.0f))
            try { engine.setPitch(pitch.coerceIn(0.5f, 2.0f)) } catch (e: Throwable) {}
            val r = engine.synthesizeToFile(text, Bundle(), file, "u" + System.nanoTime())
            if (r != TextToSpeech.SUCCESS) throw IllegalStateException("synthesizeToFile failed [" + detail() + "]")
            if (!latch.await(90, TimeUnit.SECONDS)) throw IllegalStateException("TTS timeout [" + detail() + "]")
            if (failed) throw IllegalStateException("TTS error [" + detail() + "]")
            return readWav(file)
        } finally {
            file.delete()
        }
    }

    private fun readWav(f: File): FloatArray {
        val b = f.readBytes()
        if (b.size < 44) return FloatArray(0)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var channels = 1
        var srcRate = 22050
        var bits = 16
        var dataStart = -1
        var dataLen = 0
        while (pos + 8 <= b.size) {
            val id = String(b, pos, 4, Charsets.US_ASCII)
            val size = bb.getInt(pos + 4)
            if (id == "fmt ") {
                channels = bb.getShort(pos + 10).toInt().coerceAtLeast(1)
                srcRate = bb.getInt(pos + 12)
                bits = bb.getShort(pos + 22).toInt()
            } else if (id == "data") {
                dataStart = pos + 8
                dataLen = if (size < 0 || dataStart + size > b.size) b.size - dataStart else size
                break
            }
            if (size < 0) break
            pos += 8 + size + (size and 1)
        }
        if (dataStart < 0 || bits != 16) return FloatArray(0)
        val frames = dataLen / (2 * channels)
        val mono = FloatArray(frames)
        for (i in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) sum += bb.getShort(dataStart + (i * channels + c) * 2) / 32768f
            mono[i] = sum / channels
        }
        if (srcRate == rate || frames == 0) return mono
        val outLen = (frames.toLong() * rate / srcRate).toInt()
        val out = FloatArray(outLen)
        val step = srcRate.toDouble() / rate
        for (i in 0 until outLen) {
            val p = i * step
            val k = p.toInt().coerceAtMost(frames - 1)
            val k2 = (k + 1).coerceAtMost(frames - 1)
            val fr = (p - k).toFloat()
            out[i] = mono[k] * (1 - fr) + mono[k2] * fr
        }
        return out
    }

    private fun header(size: Int): ByteArray {
        val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
        head.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2)
        head.putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        return head.array()
    }

    private fun toPcm(a: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(a.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in a) buf.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        return buf.array()
    }

    // စာအပြည့်ကို ဆက်တိုက်ထုတ်ခြင်း (JSON မပါလျှင်)
    fun synthesize(text: String, out: File, speechRate: Float, progress: (Int, Int) -> Unit) {
        val parts = text.split(Regex("\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        val chunks = ArrayList<FloatArray>()
        for ((i, p) in parts.withIndex()) {
            progress(i + 1, parts.size)
            chunks.add(speak(p, speechRate))
        }
        val total = chunks.sumOf { it.size }
        RandomAccessFile(out, "rw").use { f ->
            f.setLength(0)
            f.write(header(total * 2))
            chunks.forEach { f.write(toPcm(it)) }
        }
    }

    // JSON ရဲ့ start/end အချိန်အတိုင်း အသံကို နေရာချထုတ်ခြင်း
    fun synthesizeTimeline(segs: List<Seg>, out: File, speechRate: Float, progress: (Int, Int) -> Unit): List<Seg> {
        require(segs.isNotEmpty()) { "No segments" }
        val spans = ArrayList<Seg>()
        RandomAccessFile(out, "rw").use { f ->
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

            for ((i, s) in segs.withIndex()) {
                progress(i + 1, segs.size)
                if (s.text.isBlank()) continue
                val basePitch = when (s.type) {
                    "man" -> 0.88f; "woman" -> 1.12f; "old_man" -> 0.72f
                    "old_woman" -> 0.92f; "boy" -> 1.45f; "girl" -> 1.65f
                    else -> 1.0f
                }
                val pitch = basePitch * (1.0f + ((s.speaker % 3) - 1) * 0.05f)
                val typeRate = speechRate * when (s.type) {
                    "old_man", "old_woman" -> 0.88f; "boy", "girl" -> 1.08f; else -> 1.0f
                }
                var audio = speak(s.text, typeRate, pitch)
                val slot = s.end - s.start
                val natural = audio.size.toDouble() / rate
                // အချိန်ကွက်ထက် ရှည်ရင် engine ကိုယ်တိုင် မြန်အောင် ပြန်ထုတ် (အသံမြင့်မပြောင်း)
                if (slot > 0.3 && natural > slot) {
                    val faster = (typeRate * natural / slot).toFloat().coerceAtMost(typeRate * 2.2f)
                    audio = speak(s.text, faster, pitch)
                } else if (slot > 0.3 && natural < slot * 0.8) {
                    // အသံတိုနေရင် ကွက်ရဲ့ ~92% ပြည့်အောင် ဖြည်းဖြည်း ပြန်ဖတ်
                    val slower = (typeRate * natural / (slot * 0.92)).toFloat()
                        .coerceAtLeast(typeRate / 1.35f)
                    audio = speak(s.text, slower, pitch)
                }
                val limitSec = if (i + 1 < segs.size) segs[i + 1].start - s.start
                    else s.end - s.start
                val fitted = TimelineFit.fit(audio, (limitSec * rate).toInt(), rate)
                val begin = (s.start * rate).toLong()
                f.seek(44 + written * 2)
                if (begin > written) silence(begin - written) else f.seek(44 + begin * 2)
                written = begin
                f.write(toPcm(fitted))
                written += fitted.size
                spans.add(Seg(begin.toDouble() / rate, written.toDouble() / rate, s.text))
            }
            val endSample = (segs.last().end * rate).toLong()
            if (endSample > written) {
                silence(endSample - written)
                written = endSample
            }
            f.seek(0)
            f.write(header((written * 2).toInt()))
        }
        return spans
    }

    companion object {
        // Android က ကျား/မ ကို တိုက်ရိုက် မပြောပါ။ နာမည်ထဲ ပါမှ ပြပါမယ်။
        fun label(name: String): String {
            val n = name.lowercase()
            val code = Regex("-x-([a-z0-9]+)").find(n)?.groupValues?.get(1) ?: n.substringAfterLast('-')
            val g = when {
                n.contains("female") -> "Female"
                n.contains("male") -> "Male"
                else -> ""
            }
            return (if (g.isEmpty()) "Voice " else "$g voice ") + code
        }
    }

    fun close() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Throwable) {
        }
        tts = null
    }
}
