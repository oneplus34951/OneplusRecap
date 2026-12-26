package com.me.recap

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Nara Mini v1 (YeeNyunn/nara-mini-v1, Apache 2.0) Burmese TTS.
 * Kokoro-based, 4 preset voices, each a separate ONNX network
 * (encoder.onnx + decoder.onnx + voice.json, ~190 MB per voice),
 * downloaded on demand from the pinned Hugging Face revision.
 * Output: 24 kHz mono. One decoder frame = 600 samples (40 frames/s).
 *
 * The Burmese text frontend below is a Kotlin port of the upstream
 * frontend/ Python package (g2p_my, char_map, nara_names, my_numbers,
 * nara_frontend), including its mined_rules / lexicon_exceptions tables.
 * English words cannot use espeak-ng on Android, so Latin runs are
 * spelled out letter by letter instead (Burmese names in Latin script
 * are still handled by the upstream name map).
 */
object NaraEngine {

    const val RATE = 24000
    private const val FRAME_SAMPLES = 600
    private const val REVISION = "3bb67349a64aa700c48964687f02c69635d4eeb9"
    private val FILES = listOf("encoder.onnx", "decoder.onnx", "voice.json")
    private val EXPECTED = mapOf(
        "encoder.onnx" to 78268090L,
        "decoder.onnx" to 111686677L
    )
    private const val TOTAL_BYTES = 78268090L + 111686677L + 60000L

    class Voice(val id: String, val nameMy: String, val nameEn: String)

    val VOICES = listOf(
        Voice("shoon", "Shoon", "Shoon"),
        Voice("thazin", "Thazin", "Thazin"),
        Voice("ko-banyar", "Ko Banyar", "Ko Banyar"),
        Voice("htet-myat", "Htet Myat", "Htet Myat")
    )

    @Volatile
    var cancelled = false

    class Cancelled : Exception("cancelled")

    fun voiceDir(filesDir: File, voiceId: String) = File(File(filesDir, "nara"), voiceId)

    fun isInstalled(dir: File) = FILES.all { File(dir, it).length() > 0 }

    /** Download one voice (~190 MB) into [dir]; progress is (downloaded, total). */
    fun downloadVoice(filesDir: File, voiceId: String, dir: File, progress: (Long, Long) -> Unit) {
        val staging = File(filesDir, "nara_staging_$voiceId")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            var done = 0L
            for (name in FILES) {
                val url = "https://huggingface.co/YeeNyunn/nara-mini-v1/resolve/" +
                    "$REVISION/onnx/$voiceId/$name"
                val out = File(staging, name)
                downloadFile(url, out) { n -> progress(done + n, TOTAL_BYTES) }
                val expected = EXPECTED[name]
                if (expected != null && out.length() != expected) {
                    throw IllegalStateException(
                        "Nara $name download မပြည့်ပါ (${out.length()} / $expected bytes)"
                    )
                }
                if (out.length() == 0L) throw IllegalStateException("Nara $name download မရပါ")
                done += out.length()
                progress(done, TOTAL_BYTES)
            }
            dir.mkdirs()
            for (name in FILES) {
                File(staging, name).copyTo(File(dir, name), overwrite = true)
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun downloadFile(urlText: String, out: File, progress: (Long) -> Unit) {
        var url = URL(urlText)
        var redirects = 0
        while (true) {
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "CineCut-Android")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("download redirect မရှိပါ")
                    if (++redirects > 5) throw IllegalStateException("download redirect များလွန်းပါတယ်")
                    url = URL(url, location)
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IllegalStateException("Nara download မရပါ (HTTP $code)")
                }
                var downloaded = 0L
                conn.inputStream.buffered().use { input ->
                    out.outputStream().buffered().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (cancelled) throw Cancelled()
                            val n = input.read(buf)
                            if (n < 0) break
                            downloaded += n
                            output.write(buf, 0, n)
                            progress(downloaded)
                        }
                    }
                }
                return
            } finally {
                conn.disconnect()
            }
        }
    }

    /** Synthesize [text] to a 24 kHz wav. Returns elapsed seconds. */
    fun synthesize(dir: File, text: String, out: File, speed: Double = 1.0): Double {
        val started = System.nanoTime()
        Session(dir).use { session ->
            writeWav(out, session.generate(text, null, speed))
        }
        return (System.nanoTime() - started) / 1e9
    }

    /**
     * Generate narration for [segs] on their timeline (24 kHz wav),
     * mirroring F5Engine.synthesizeTimeline: speech is fitted into its
     * slot by scaling predicted durations, but short text keeps its
     * natural pace (silence fills the rest of the slot).
     * [progress] gets (segmentIndex, segmentCount).
     */
    fun synthesizeTimeline(
        dir: File,
        segs: List<Seg>,
        out: File,
        voiceSpeed: Double,
        progress: (Int, Int) -> Unit
    ): List<Seg> {
        require(segs.isNotEmpty()) { "အပိုင်း မရှိပါ" }
        val spans = ArrayList<Seg>()
        Session(dir).use { session ->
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
                    val buf = java.nio.ByteBuffer.allocate(a.size * 2)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    for (v in a) buf.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
                    f.write(buf.array())
                    written += a.size
                }
                for ((i, seg) in segs.withIndex()) {
                    if (cancelled) throw Cancelled()
                    progress(i + 1, segs.size)
                    val slot = seg.end - seg.start
                    val samples = session.generate(
                        seg.text,
                        if (slot > 0) slot * 0.95 else null,
                        voiceSpeed
                    )
                    // Exact segment start; overflow is fitted inside this
                    // segment's slot, never pushing the next segment late.
                    val limitSec = if (i + 1 < segs.size) segs[i + 1].start - seg.start
                        else seg.end - seg.start
                    val fitted = TimelineFit.fit(samples, (limitSec * RATE).toInt(), RATE)
                    val begin = (seg.start * RATE).toLong()
                    f.seek(44 + written * 2)
                    if (begin > written) silence(begin - written) else f.seek(44 + begin * 2)
                    written = begin
                    pcm(fitted)
                    spans.add(Seg(begin.toDouble() / RATE, written.toDouble() / RATE, seg.text))
                }
                val endSample = (segs.last().end * RATE).toLong()
                if (endSample > written) {
                    silence(endSample - written)
                    written = endSample
                }
                f.seek(0)
                f.write(wavHeader((written * 2).toInt()))
            }
        }
        return spans
    }

    private fun wavHeader(size: Int): ByteArray {
        val head = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
        head.putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2)
        head.putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        return head.array()
    }

    private fun writeWav(out: File, samples: FloatArray) {
        val dataSize = samples.size * 2
        out.outputStream().buffered().use { o ->
            fun str(s: String) = o.write(s.toByteArray(Charsets.US_ASCII))
            fun int32(v: Int) {
                o.write(v and 0xFF); o.write((v shr 8) and 0xFF)
                o.write((v shr 16) and 0xFF); o.write((v shr 24) and 0xFF)
            }
            fun int16(v: Int) {
                o.write(v and 0xFF); o.write((v shr 8) and 0xFF)
            }
            str("RIFF"); int32(36 + dataSize); str("WAVE")
            str("fmt "); int32(16); int16(1); int16(1)
            int32(RATE); int32(RATE * 2); int16(2); int16(16)
            str("data"); int32(dataSize)
            for (s in samples) {
                int16((s.coerceIn(-1f, 1f) * 32767).toInt())
            }
        }
    }

    /** One loaded Nara voice, reused across segments. */
    class Session(dir: File) : AutoCloseable {
        private val vocab = HashMap<String, Int>()
        private val centers: IntArray
        private val styles: Array<FloatArray>
        private val env = OrtEnvironment.getEnvironment()
        private val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        private val encoder = env.createSession(File(dir, "encoder.onnx").absolutePath, opts)
        private val decoder = env.createSession(File(dir, "decoder.onnx").absolutePath, opts)

        init {
            val meta = JSONObject(File(dir, "voice.json").readText(Charsets.UTF_8))
            val vocabJson = meta.getJSONObject("vocab")
            for (key in vocabJson.keys()) vocab[key] = vocabJson.getInt(key)
            val centersJson = meta.getJSONArray("centers")
            centers = IntArray(centersJson.length()) { centersJson.getInt(it) }
            val stylesJson = meta.getJSONArray("styles")
            styles = Array(stylesJson.length()) { i ->
                val row = stylesJson.getJSONArray(i)
                FloatArray(row.length()) { row.getDouble(it).toFloat() }
            }
        }

        private class Piece(
            val durations: LongArray,
            val prosody: FloatArray,
            val text: FloatArray,
            val style: FloatArray
        )

        /**
         * Generate speech for [text]. [speed] scales durations (1.0 =
         * natural). If [maxSeconds] is set and the natural speech would
         * be longer, durations are scaled down to fit; shorter speech
         * is never stretched.
         */
        fun generate(text: String, maxSeconds: Double?, speed: Double): FloatArray {
            val pieces = ArrayList<Piece>()
            for (pieceText in Frontend.splitSpeech(Frontend.verbalize(text))) {
                if (cancelled) throw Cancelled()
                val chars = Frontend.phonemize(Frontend.toTokens(Frontend.prepareNames(pieceText)))
                val tokens = chars.mapNotNull { vocab[it.toString()] }
                if (tokens.isEmpty()) continue
                require(tokens.size <= 508) { "စာအပိုင်း ရှည်လွန်းပါတယ်" }
                var styleIdx = 0
                var best = Int.MAX_VALUE
                for (i in centers.indices) {
                    val d = abs(centers[i] - tokens.size)
                    if (d < best) { best = d; styleIdx = i }
                }
                val style = styles[styleIdx]
                val ids = LongArray(tokens.size + 2)
                for (i in tokens.indices) ids[i + 1] = tokens[i].toLong()
                val tokensTensor = OnnxTensor.createTensor(
                    env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong())
                )
                val styleTensor = OnnxTensor.createTensor(
                    env, FloatBuffer.wrap(style), longArrayOf(1, style.size.toLong())
                )
                try {
                    encoder.run(mapOf("tokens" to tokensTensor, "style" to styleTensor)).use { out ->
                        val byName = HashMap<String, OnnxTensor>()
                        encoder.outputNames.forEachIndexed { i, name ->
                            byName[name] = out[i] as OnnxTensor
                        }
                        val durBuf = byName.getValue("durations").longBuffer
                        val durations = LongArray(durBuf.remaining())
                        durBuf.get(durations)
                        val prosBuf = byName.getValue("prosody").floatBuffer
                        val prosody = FloatArray(prosBuf.remaining())
                        prosBuf.get(prosody)
                        val textBuf = byName.getValue("text").floatBuffer
                        val encoded = FloatArray(textBuf.remaining())
                        textBuf.get(encoded)
                        pieces.add(Piece(durations, prosody, encoded, style))
                    }
                } finally {
                    tokensTensor.close()
                    styleTensor.close()
                }
            }
            require(pieces.isNotEmpty()) { "ဖတ်စရာ မြန်မာစာ မရှိပါ" }

            val naturalFrames = pieces.sumOf { it.durations.sum() }
            var scale = 1.0 / speed.coerceIn(0.5, 2.0)
            if (maxSeconds != null) {
                val maxFrames = maxSeconds * RATE / FRAME_SAMPLES
                if (naturalFrames * scale > maxFrames) {
                    scale = maxFrames / naturalFrames
                }
            }
            // Never squash below ~55% of natural length; intelligibility
            // collapses and the timeline simply overflows a little.
            scale = scale.coerceAtLeast(0.55)

            val out = ArrayList<FloatArray>()
            for (piece in pieces) {
                if (cancelled) throw Cancelled()
                val durations = IntArray(piece.durations.size) {
                    max(1, (piece.durations[it] * scale).roundToInt())
                }
                val frames = durations.sum()
                val prosody = expand(piece.prosody, 640, durations, frames)
                val encoded = expand(piece.text, 512, durations, frames)
                val prosTensor = OnnxTensor.createTensor(
                    env, FloatBuffer.wrap(prosody), longArrayOf(1, 640, frames.toLong())
                )
                val textTensor = OnnxTensor.createTensor(
                    env, FloatBuffer.wrap(encoded), longArrayOf(1, 512, frames.toLong())
                )
                val styleTensor = OnnxTensor.createTensor(
                    env, FloatBuffer.wrap(piece.style),
                    longArrayOf(1, piece.style.size.toLong())
                )
                try {
                    decoder.run(
                        mapOf(
                            "prosody" to prosTensor,
                            "text" to textTensor,
                            "style" to styleTensor
                        )
                    ).use { result ->
                        val buf = (result[0] as OnnxTensor).floatBuffer
                        val samples = FloatArray(buf.remaining())
                        buf.get(samples)
                        if (out.isNotEmpty()) out.add(FloatArray(4800))
                        out.add(samples)
                    }
                } finally {
                    prosTensor.close()
                    textTensor.close()
                    styleTensor.close()
                }
            }
            val total = out.sumOf { it.size }
            val joined = FloatArray(total)
            var pos = 0
            for (part in out) {
                part.copyInto(joined, pos)
                pos += part.size
            }
            return joined
        }

        /** np.repeat along the time axis of a [1, channels, T] tensor. */
        private fun expand(
            src: FloatArray, channels: Int, durations: IntArray, frames: Int
        ): FloatArray {
            val t = durations.size
            val dst = FloatArray(channels * frames)
            for (c in 0 until channels) {
                var pos = c * frames
                val base = c * t
                for (i in 0 until t) {
                    val v = src[base + i]
                    repeat(durations[i]) { dst[pos++] = v }
                }
            }
            return dst
        }

        override fun close() {
            encoder.close(); decoder.close(); opts.close()
        }
    }

    // ------------------------------------------------------------------
    // Burmese text frontend (port of upstream frontend/ Python package)
    // ------------------------------------------------------------------
    internal object Frontend {

        private const val CONS_LO = '\u1000'
        private const val CONS_HI = '\u1021'
        private const val ASAT = '်'
        private const val AW = "\ue001"

        private fun isCons(c: Char) = c in CONS_LO..CONS_HI
        private fun isIndep(c: Char) = c in 'ဣ'..'ဧ' || c == 'ဩ' || c == 'ဪ'

        // ----- normalize (g2p_my.normalize) -----
        private val INDEP_TO_A = listOf("ဣ" to "အိ", "ဤ" to "အီ", "ဥ" to "အု", "ဦ" to "အူ", "ဧ" to "အေ", "ဩ" to "အော", "ဪ" to "အော်")

        fun normalize(textIn: String): String {
            var text = textIn.replace("\u200b", "").replace("\ufeff", "")
            text = text.replace("့်", "့်")
            text = text.replace("သြော်", "ဪ")
            text = text.replace("သြ", "ဩ")
            for ((a, b) in INDEP_TO_A) text = text.replace(a, b)
            text = text.replace("င်္", "င်")
            text = STACK_REGEX.replace(text) { it.groupValues[1] + "်" }
            text = text.replace("ဿ", "သ်သ")
            text = text.replace("၎င်း", "လည်းကောင်း")
            text = text.replace("၌", "နှိုက်").replace("၍", "ရွေ့").replace("၏", "အိ")
            return text
        }

        private val STACK_REGEX = Regex("([\\u1000-\\u1021])\\u1039")

        // ----- syllable splitting (g2p_my.split_syllables) -----
        private const val MEDIAL_CHARS = "ါာိီုူေဲံ့း်ျြွှ"

        fun splitSyllables(text: String): List<String> {
            val out = ArrayList<String>()
            var cur = ""
            var i = 0
            val n = text.length
            while (i < n) {
                val ch = text[i]
                if (isCons(ch) || isIndep(ch)) {
                    val isFinal = i + 1 < n && text[i + 1] == ASAT
                    if (cur.isNotEmpty() && !isFinal) {
                        out.add(cur)
                        cur = ch.toString()
                    } else {
                        cur += ch
                    }
                    i++
                } else if (ch in MEDIAL_CHARS || ch == '\ue001') {
                    cur += ch
                    i++
                } else {
                    if (cur.isNotEmpty()) {
                        out.add(cur)
                        cur = ""
                    }
                    if (ch in 'A'..'Z' || ch in 'a'..'z') {
                        var j = i + 1
                        while (j < n && (text[j] in 'A'..'Z' || text[j] in 'a'..'z' || text[j] == '\'')) j++
                        out.add(text.substring(i, j))
                        i = j
                        continue
                    }
                    out.add(ch.toString())
                    i++
                }
            }
            if (cur.isNotEmpty()) out.add(cur)
            return out
        }

        // ----- syllable parsing (g2p_my.parse_syllable) -----
        private val ONSET = mapOf("က" to "k", "ခ" to "kʰ", "ဂ" to "g", "ဃ" to "g", "င" to "ŋ", "စ" to "s", "ဆ" to "sʰ", "ဇ" to "z", "ဈ" to "z", "ည" to "ɲ", "ဉ" to "ɲ", "ဋ" to "t", "ဌ" to "tʰ", "ဍ" to "d", "ဎ" to "d", "ဏ" to "n", "တ" to "t", "ထ" to "tʰ", "ဒ" to "d", "ဓ" to "d", "န" to "n", "ပ" to "p", "ဖ" to "pʰ", "ဗ" to "b", "ဘ" to "b", "မ" to "m", "ယ" to "j", "ရ" to "j", "လ" to "l", "ဝ" to "w", "သ" to "θ", "ဟ" to "h", "ဠ" to "l", "အ" to "ʔ")
        private val VELAR_PAL = mapOf("k" to "tɕ", "kʰ" to "tɕʰ", "g" to "dʑ")
        private val ASPIRATE = mapOf("m" to "m̥", "n" to "n̥", "ɲ" to "ɲ̥", "ŋ" to "ŋ̊", "l" to "l̥", "j" to "ʃ", "w" to "w̥")
        private val INDEP_SYL = mapOf("ဣ" to listOf("ʔ", "i", "ˀ"), "ဤ" to listOf("ʔ", "i", "˧"), "ဥ" to listOf("ʔ", "u", "ˀ"), "ဦ" to listOf("ʔ", "u", "˧"), "ဧ" to listOf("ʔ", "e", "˧"), "ဩ" to listOf("ʔ", "ɔ", "˥"), "ဪ" to listOf("ʔ", "ɔ", "˧"))
        private val VOWELS = mapOf("" to ("a" to "ˀ"), "ာ" to ("a" to "˧"), "ိ" to ("i" to "ˀ"), "ီ" to ("i" to "˧"), "ု" to ("u" to "ˀ"), "ူ" to ("u" to "˧"), "ေ" to ("e" to "˧"), "ဲ" to ("ɛ" to "˥"), "ော" to ("ɔ" to "˥"), "ို" to ("o" to "˧"))
        private val RHYME_CLOSED = mapOf("|F_K" to "ɛʔ", "|F_S" to "ɪʔ", "|F_T" to "aʔ", "ိ|F_T" to "eɪʔ", "ု|F_T" to "oʊʔ", "ွ|F_T" to "ʊʔ", "ို|F_K" to "aɪʔ", "ော|F_K" to "aʊʔ", "ွ|F_S" to "ɪʔ", "ိ|F_S" to "ɪʔ", "ု|F_S" to "ʊʔ", "|F_NG" to "ɪɴ", "|F_NY" to "ɪɴ", "|F_N" to "aɴ", "ာ|F_T" to "aʔ", "ာ|F_N" to "aɴ", "ေ|F_T" to "ɪʔ", "ု|F_K" to "oʊʔ", "ာ|F_NY" to "ɪɴ", "ိ|F_K" to "eɪʔ", "ိ|F_NG" to "eɪɴ", "ို|F_N" to "aɪɴ", "ိ|F_N" to "eɪɴ", "ု|F_N" to "oʊɴ", "ွ|F_N" to "ʊɴ", "ို|F_NG" to "aɪɴ", "ော|F_NG" to "aʊɴ")

        private fun finalClass(c: Char): String? = when (c) {
            in "ကဂ" -> "F_K"
            in "စဇ" -> "F_S"
            in "တဒပဗဋဍသ" -> "F_T"
            in "နမဏ" -> "F_N"
            'င' -> "F_NG"
            'ဉ' -> "F_NY"
            else -> null
        }

        private val SYL_REGEX = Regex(
            "^([\\u1000-\\u1021])([ျြွှ]*)([ါာိီုူေဲ]*)(?:([\\u1000-\\u1021])်)?(ံ?)(့?)(း?)(့?)$"
        )

        /** Returns the hyphenated phoneme parse, or null on failure. */
        fun parseSyllable(s: String): String? {
            INDEP_SYL[s]?.let { return it.joinToString("-") }
            val m = SYL_REGEX.matchEntire(s) ?: return null
            val base = m.groupValues[1][0]
            val meds = m.groupValues[2]
            var vows = m.groupValues[3]
            val fin = m.groupValues[4].firstOrNull()
            val anusvara = m.groupValues[5]
            val dot = m.groupValues[6].ifEmpty { m.groupValues[8] }
            val visarga = m.groupValues[7]

            var onset = ONSET[base.toString()] ?: return null
            var medial = ""
            if ('ှ' in meds) onset = ASPIRATE[onset] ?: onset
            if ('ျ' in meds || 'ြ' in meds) {
                when {
                    onset in VELAR_PAL -> onset = VELAR_PAL.getValue(onset)
                    onset == "ŋ" -> onset = "ɲ"
                    onset == "ʃ" || onset == "j" -> Unit
                    else -> medial = "j"
                }
            }
            var hasW = 'ွ' in meds
            vows = vows.replace('ါ', 'ာ')
            var vkey = vows.toList().sortedBy { "ေိီုူာဲ".indexOf(it) }.joinToString("")
            if (vkey == "ော" || vkey == "ို") vkey = vkey // upstream identity map

            val rhyme: String
            var tone: String?
            if (fin != null || anusvara.isNotEmpty()) {
                val fc = if (anusvara.isNotEmpty()) "F_N" else fin?.let { finalClass(it) }
                when {
                    fin != null && fin == 'ယ' -> {
                        if (vkey == "ို") { rhyme = "o"; tone = "˧" }
                        else { rhyme = "ɛ"; tone = "˧" }
                    }
                    fin != null && (fin == 'လ' || fin == 'ဟ') -> {
                        val v = VOWELS[vkey] ?: return null
                        rhyme = v.first
                        tone = "˧"
                    }
                    fin != null && fin == 'ည' -> {
                        rhyme = if (vkey == "ေ") "ɛ" else "e"
                        tone = "˧"
                    }
                    fc != null -> {
                        var wkey = vkey
                        if (hasW && vkey.isEmpty() && RHYME_CLOSED.containsKey("ွ|$fc")) {
                            wkey = "ွ"
                        }
                        if (wkey == "ွ") hasW = false
                        var r = RHYME_CLOSED["$wkey|$fc"] ?: return null
                        if (base == 'ဝ' && vkey.isEmpty()) {
                            r = when (r) { "aʔ" -> "ʊʔ"; "aɴ" -> "ʊɴ"; else -> r }
                        }
                        rhyme = r
                        tone = if (rhyme.endsWith("ʔ")) null else "˧"
                    }
                    else -> return null
                }
            } else {
                val v = VOWELS[vkey] ?: return null
                rhyme = v.first
                tone = v.second
            }
            if (tone != null) {
                if (visarga.isNotEmpty()) tone = "˥"
                else if (dot.isNotEmpty()) tone = "ˀ"
            }
            val parts = ArrayList<String>()
            parts.add(onset)
            if (hasW) medial = if (medial.isNotEmpty()) medial + "w" else "w"
            if (medial.isNotEmpty()) parts.add(medial)
            parts.add(rhyme)
            if (tone != null) parts.add(tone)
            return parts.joinToString("-")
        }

        // ----- lexicon + mined rules (embedded upstream TSV tables) -----
        private val lexicon: Map<String, String> by lazy {
            val map = LinkedHashMap<String, String>()
            for (line in LEXICON_TSV.lineSequence()) {
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split("\t")
                if (parts.size < 2) continue
                val key = normalize(parts[0]).replace("ော်", AW).replace("ေါ်", AW)
                map[key] = parts[1]
            }
            map
        }
        private val lexiconKeys: List<String> by lazy {
            lexicon.keys.sortedByDescending { it.length }
        }
        private val minedVoicing: Set<Pair<String, String>> by lazy { loadMined("voicing") }
        private val minedSchwa: Set<Pair<String, String>> by lazy { loadMined("schwa") }

        private fun loadMined(kind: String): Set<Pair<String, String>> {
            val set = HashSet<Pair<String, String>>()
            for (line in MINED_TSV.lineSequence()) {
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split("\t")
                if (parts.size < 3) continue
                if (parts[0] == kind) set.add(parts[1] to parts[2])
            }
            return set
        }

        private val VOICE_MAP = mapOf("k" to "g", "kʰ" to "g", "s" to "z", "sʰ" to "z", "t" to "d", "tʰ" to "d", "p" to "b", "pʰ" to "b", "tɕ" to "dʑ", "tɕʰ" to "dʑ", "θ" to "ð")
        private val CLASSIFIERS = setOf("ကောင်", "ကြိမ်", "ခန်း", "ခါ", "ခု", "ခေါက်", "ချက်", "ချောင်", "ချောင်း", "ခွန်း", "စီး", "စု", "စောင်", "ဆူ", "တန်း", "ထည်", "နာရီ", "နေ့", "နှစ်", "ပင်", "ပတ်", "ပါး", "ပုဒ်", "ဖက်", "မိနစ်", "မျိုး", "ယောက်", "ရက်", "ရွက်", "လ", "လက်", "လုံး", "လှမ်း", "ဝိုင်း", "သျှူး", "အုပ်", "ဦး")
        private val PUNCT = mapOf("၊" to ",", "။" to ".", "," to ",", "." to ".", "?" to "?", "!" to "!", " " to " ")

        private fun titReduces(chunk: List<String>, i: Int): Boolean {
            val nxt = chunk[i + 1]
            if (nxt in CLASSIFIERS) return true
            if (i > 0) {
                val big = chunk[i - 1] to chunk[i]
                if (i + 2 < chunk.size && (chunk[i + 1] to chunk[i + 2]) == big) return false
                if (i >= 3 && (chunk[i - 3] to chunk[i - 2]) == big) return false
                if (chunk[i - 1] == nxt) return false
            }
            return true
        }

        private fun applyMined(
            chunk: List<String>, parses: List<String?>
        ): List<String?> {
            val out = parses.toMutableList()
            for (i in chunk.indices) {
                val syl = chunk[i]
                val p = out[i] ?: continue
                val parts = p.split("-").toMutableList()
                if (syl == "တစ်" && i + 1 < chunk.size && titReduces(chunk, i)) {
                    out[i] = "t-ə"
                    continue
                }
                if (i > 0 && (chunk[i - 1] to syl) in minedVoicing && parts[0] in VOICE_MAP) {
                    parts[0] = VOICE_MAP.getValue(parts[0])
                    out[i] = parts.joinToString("-")
                }
                if (i + 1 < chunk.size && (chunk[i + 1] to syl) in minedSchwa) {
                    // upstream uses the original (unvoiced) onset here
                    out[i] = p.split("-")[0] + "-ə"
                }
            }
            return out
        }

        // ----- g2p (g2p_my.g2p) -----
        fun g2p(textIn: String): String {
            var text = normalize(textIn)
            text = text.replace("ော်", AW).replace("ေါ်", AW)
            val out = ArrayList<String>()
            val midSyl = "ါာိီုူေဲံ့း်ျြွှ".toSet()
            // chunks: (isPhoneme, value)
            val chunks = ArrayList<Pair<Boolean, String>>()
            var i = 0
            val n = text.length
            while (i < n) {
                var hit: String? = null
                for (k in lexiconKeys) {
                    if (text.startsWith(k, i)) {
                        val j = i + k.length
                        if (j < n && text[j] in midSyl) continue
                        hit = k
                        break
                    }
                }
                if (hit != null) {
                    chunks.add(true to lexicon.getValue(hit))
                    i += hit.length
                } else {
                    chunks.add(false to text[i].toString())
                    i++
                }
            }

            fun flush(buf: String) {
                val syls = splitSyllables(buf)
                val runsyl = ArrayList<String>()
                fun closeRun() {
                    if (runsyl.isEmpty()) return
                    val parses = runsyl.map { s ->
                        when {
                            s == AW -> "ʔ-ɔ-˧"
                            AW in s -> parseSyllable(s.replace(AW, "ော"))
                                ?.replace(Regex("ɔ-˥$"), "ɔ-˧")
                            else -> parseSyllable(s)
                        }
                    }
                    for (p in applyMined(runsyl, parses)) {
                        if (p != null) out.add(p)
                    }
                    runsyl.clear()
                }
                for (syl in syls) {
                    val first = syl.firstOrNull()
                    if ((first != null && (isCons(first) || isIndep(first))) || AW in syl) {
                        runsyl.add(syl)
                    } else {
                        closeRun()
                        val punct = PUNCT[syl]
                        when {
                            punct != null -> out.add(punct)
                            syl.isNotBlank() -> out.add(syl)
                            else -> out.add(" ")
                        }
                    }
                }
                closeRun()
            }

            var buf = ""
            for ((isPhon, value) in chunks) {
                if (!isPhon) {
                    buf += value
                } else {
                    if (buf.isNotEmpty()) { flush(buf); buf = "" }
                    out.add(value)
                }
            }
            if (buf.isNotEmpty()) flush(buf)

            fun isEn(tok: String) = "-" !in tok && EN_REGEX.containsMatchIn(tok)
            val merged = ArrayList<String>()
            for (idx in out.indices) {
                val tok = out[idx]
                when {
                    tok == " " -> {
                        val nxt = out.subList(idx + 1, out.size).firstOrNull { it != " " }
                        if (merged.isNotEmpty() && merged.last() !in listOf(",", ".", "?", "!") &&
                            !isEn(merged.last()) && (nxt == null || !isEn(nxt))
                        ) {
                            merged.add(",")
                        }
                    }
                    tok in listOf(".", "?", "!", ",") -> {
                        when {
                            merged.isNotEmpty() && merged.last() == "," ->
                                merged[merged.size - 1] = tok
                            merged.isNotEmpty() && merged.last() in listOf(".", "?", "!") -> {
                                if (tok != merged.last()) merged.add(tok)
                            }
                            else -> merged.add(tok)
                        }
                    }
                    else -> merged.add(tok)
                }
            }
            while (merged.isNotEmpty() && merged.last() == ",") merged.removeAt(merged.size - 1)
            while (merged.isNotEmpty() && merged.first() in listOf(",", ".", "?", "!")) {
                merged.removeAt(0)
            }
            return merged.joinToString(" ")
        }

        private val EN_REGEX = Regex("[A-Za-zæðθŋʒɐ-ʯᵻˈˌː]")

        // ----- char_map (char_map.syl_to_chars) -----
        private val CHAR = mapOf("k" to "k", "g" to "ɡ", "ŋ" to "ŋ", "s" to "s", "z" to "z", "ɲ" to "ɲ", "t" to "t", "d" to "d", "n" to "n", "p" to "p", "b" to "b", "m" to "m", "j" to "j", "r" to "r", "l" to "l", "w" to "w", "θ" to "θ", "ð" to "ð", "h" to "h", "ʔ" to "ʔ", "ʃ" to "ʃ", "f" to "f", "kʰ" to "kʰ", "sʰ" to "sʰ", "tʰ" to "tʰ", "pʰ" to "pʰ", "tɕ" to "ʧ", "tɕʰ" to "ʧʰ", "dʑ" to "ʤ", "m̥" to "ʰm", "n̥" to "ʰn", "ɲ̥" to "ʰɲ", "ŋ̊" to "ʰŋ", "l̥" to "ʰl", "w̥" to "w", "a" to "a", "i" to "i", "u" to "u", "e" to "e", "ɛ" to "ɛ", "ɔ" to "ɔ", "o" to "o", "ə" to "ə", "ɴ" to "ɴ", "ʔfin" to "ʔ", "eɪ" to "A", "oʊ" to "O", "aɪ" to "I", "aʊ" to "W", "˧" to "→", "˥" to "↗", "ˀ" to "↓")
        private val RHYME_SPLIT = mapOf("ɪɴ" to listOf("i", "ɴ"), "aɴ" to listOf("a", "ɴ"), "eɪɴ" to listOf("A", "ɴ"), "oʊɴ" to listOf("O", "ɴ"), "ʊɴ" to listOf("u", "ɴ"), "aɪɴ" to listOf("I", "ɴ"), "aʊɴ" to listOf("W", "ɴ"), "ɪʔ" to listOf("i", "ʔ"), "ʊʔ" to listOf("u", "ʔ"), "aʔ" to listOf("a", "ʔ"), "ɛʔ" to listOf("ɛ", "ʔ"), "eɪʔ" to listOf("A", "ʔ"), "oʊʔ" to listOf("O", "ʔ"), "aɪʔ" to listOf("I", "ʔ"), "aʊʔ" to listOf("W", "ʔ"), "a" to listOf("a"), "i" to listOf("i"), "u" to listOf("u"), "e" to listOf("e"), "ɛ" to listOf("ɛ"), "ɔ" to listOf("ɔ"), "o" to listOf("o"), "ə" to listOf("ə"))

        private fun sylToChars(syl: String): String? {
            val parts = syl.split("-")
            val tone = if (parts.last() in listOf("˧", "˥", "ˀ")) parts.last() else null
            val core = if (tone != null) parts.dropLast(1) else parts
            if (core.size < 2) return null
            val onset = core.first()
            val meds = core.subList(1, core.size - 1)
            val rhyme = core.last()
            val sb = StringBuilder()
            sb.append(CHAR[onset] ?: return null)
            for (m in meds) sb.append(CHAR[m] ?: return null)
            val rhymeParts = RHYME_SPLIT[rhyme] ?: return null
            for (c in rhymeParts) sb.append(CHAR[c] ?: c)
            if (tone != null) sb.append(CHAR[tone] ?: return null)
            return sb.toString()
        }

        // ----- phonemize (nara_frontend.phonemize) -----
        fun phonemize(text: String): String {
            val phon = g2p(text)
            val out = ArrayList<String>()
            for (tok in phon.split(" ")) {
                if (tok.isEmpty()) continue
                when {
                    tok in listOf(",", ".", "?", "!") -> out.add(tok)
                    "-" in tok -> sylToChars(tok)?.let { out.add(it) }
                    tok in RHYME_SPLIT -> out.add(tok)
                    EN_REGEX.containsMatchIn(tok) -> out.add(tok)
                    tok.first().isLetter() -> sylToChars(tok)?.let { out.add(it) }
                }
            }
            return out.joinToString(" ")
        }

        // ----- names (nara_names.replace_names) -----
        private val NAME_MAP = mapOf("ma" to "ma→", "daw" to "dɔ→", "ko" to "ko→", "u" to "ʔu↗", "tin" to "tiɴ→", "shwe" to "ʃwe→", "aung" to "ʔaʊɴ→", "kyaw" to "ʧɔ→", "zaw" to "zɔ→", "hla" to "ʰla→", "htet" to "tʰɛʔ", "naing" to "naɪɴ→", "thu" to "θu→", "moe" to "mo↗", "myat" to "mjaʔ", "min" to "miɴ→", "nyunt" to "ɲʊɴ↓", "khin" to "kʰiɴ→", "mya" to "mja↗", "hnin" to "ʰniɴ→", "su" to "su→", "phyo" to "pʰjo↗", "htun" to "tʰʊɴ→", "tun" to "tʊɴ→", "oo" to "ʔu↗", "zin" to "ziɴ→", "thet" to "θɛʔ", "nay" to "ne→", "lin" to "liɴ→", "kaung" to "kaʊɴ→", "shein" to "ʃeɪɴ→", "hein" to "heɪɴ→", "myo" to "mjo↗", "thant" to "θaɴ↓", "san" to "saɴ↗", "win" to "wɪɴ→", "may" to "me→", "soe" to "so↗", "ye" to "jɛ↗", "wai" to "we→", "thida" to "θi→ də ɡa→")
        private val AMBIG = setOf("ma", "may", "san", "so", "soe", "tin", "u", "win", "ye")
        private val NAMEWORD_REGEX = Regex("\\b[A-Z][a-z]+\\b|\\bU\\b")

        fun prepareNames(text: String): String {
            val words = NAMEWORD_REGEX.findAll(text).toList()
            val keep = HashSet<Int>()
            for (i in words.indices) {
                val w = words[i].value.lowercase()
                if (w !in NAME_MAP) continue
                if (w in AMBIG) {
                    val prevOk = i > 0 && words[i - 1].value.lowercase() in NAME_MAP &&
                        text.substring(words[i - 1].range.last + 1, words[i].range.first).isBlank()
                    val nxtOk = i + 1 < words.size &&
                        words[i + 1].value.lowercase() in NAME_MAP &&
                        text.substring(words[i].range.last + 1, words[i + 1].range.first).isBlank()
                    if (!prevOk && !nxtOk) continue
                }
                keep.add(i)
            }
            val sb = StringBuilder()
            var last = 0
            for (i in words.indices) {
                if (i in keep) {
                    sb.append(text.substring(last, words[i].range.first))
                    sb.append(NAME_MAP.getValue(words[i].value.lowercase()))
                    last = words[i].range.last + 1
                }
            }
            sb.append(text.substring(last))
            return sb.toString()
        }

        // ----- English fallback: spell Latin runs letter by letter -----
        private val LETTER_NAMES = mapOf(
            'a' to "eɪ", 'b' to "bi", 'c' to "si", 'd' to "di", 'e' to "i",
            'f' to "ɛf", 'g' to "ʤi", 'h' to "eɪʧ", 'i' to "aɪ", 'j' to "ʤeɪ",
            'k' to "keɪ", 'l' to "ɛl", 'm' to "ɛm", 'n' to "ɛn", 'o' to "oʊ",
            'p' to "pi", 'q' to "kju", 'r' to "ɑr", 's' to "ɛs", 't' to "ti",
            'u' to "ju", 'v' to "vi", 'w' to "dʌbəlju", 'x' to "ɛks",
            'y' to "waɪ", 'z' to "zi"
        )
        private val LATIN_RUN_REGEX = Regex("[A-Za-z][A-Za-z'\\-. ]*[A-Za-z]|[A-Za-z]")

        fun toTokens(text: String): String {
            if (!text.any { it in 'A'..'Z' || it in 'a'..'z' }) return text
            val sb = StringBuilder()
            var last = 0
            for (m in LATIN_RUN_REGEX.findAll(text)) {
                // Do not mangle phoneme strings inserted by prepareNames
                // (they end in tone arrows / glottal marks).
                val after = text.getOrNull(m.range.last + 1)
                val before = text.getOrNull(m.range.first - 1)
                if (after != null && after in "→↗↓ʔɴʰ") continue
                if (before != null && (before == '-' || before in "əɐ-ʯ")) continue
                sb.append(text.substring(last, m.range.first))
                val spelled = m.value.lowercase()
                    .filter { it in 'a'..'z' }
                    .mapNotNull { LETTER_NAMES[it] }
                    .joinToString(" ")
                sb.append(spelled)
                last = m.range.last + 1
            }
            sb.append(text.substring(last))
            return sb.toString().replace(Regex("  +"), " ").trim()
        }

        // ----- numbers (my_numbers.verbalize) -----
        private val DIGITS = listOf("သုည", "တစ်", "နှစ်", "သုံး", "လေး", "ငါး", "ခြောက်", "ခုနစ်", "ရှစ်", "ကိုး")
        private val PLACES = mapOf(1 to "ဆယ်", 2 to "ရာ", 3 to "ထောင်", 4 to "သောင်း")
        private val CREAKY = mapOf("ဆယ်" to "ဆယ့်", "ရာ" to "ရာ့", "ထောင်" to "ထောင့်")
        private val WA_RUN_REGEX = Regex("(?:[၀-၉]|ဝ(?![ါ-ှ]))+")
        private val NUM_REGEX = Regex(
            "(?<int>[0-9၀-၉]{1,3}(?:,[0-9၀-၉]{3})+|[0-9၀-၉]+)" +
                "(?:\\.(?<frac>[0-9၀-၉]+))?(?<k>[kK](?![A-Za-z]))?" +
                "(?<pct>\\s?%)?(?<cur>\\s?(?:Ks|KS|ks|MMK|mmk|Kyats?|kyats?)\\b)?"
        )

        private fun myToAscii(s: String): String {
            val sb = StringBuilder()
            for (c in s) sb.append(if (c in '၀'..'၉') '0' + (c - '၀') else c)
            return sb.toString()
        }

        private fun belowLakh(n: Int): String {
            val s = n.toString()
            val parts = ArrayList<Pair<Int, Int>>()
            for (i in s.indices) {
                val d = s[i] - '0'
                val place = s.length - 1 - i
                if (d != 0) parts.add(d to place)
            }
            val words = ArrayList<String>()
            for (j in parts.indices) {
                val (d, place) = parts[j]
                if (place == 0) {
                    words.add(DIGITS[d])
                    continue
                }
                var unit = PLACES.getValue(place)
                if (j < parts.size - 1) unit = CREAKY[unit] ?: unit
                val lead = if (d == 1 && place == 1 && j == 0) "" else DIGITS[d]
                words.add(lead + unit)
            }
            return words.joinToString("")
        }

        private fun numberWords(n: Long): String {
            if (n == 0L) return DIGITS[0]
            if (n < 100000) return belowLakh(n.toInt())
            val lakhs = n / 100000
            val rest = (n % 100000).toInt()
            return numberWords(lakhs) + "သိန်း" + if (rest != 0) belowLakh(rest) else ""
        }

        private fun digitByDigit(s: String) =
            s.map { DIGITS[it - '0'] }.joinToString(" ")

        fun verbalize(textIn: String): String {
            if (!textIn.any { it in '0'..'9' || it in '၀'..'၉' }) return textIn
            var text = WA_RUN_REGEX.replace(textIn) { m ->
                if (m.value.any { it in '၀'..'၉' }) m.value.replace('ဝ', '၀') else m.value
            }
            text = NUM_REGEX.replace(text) { m ->
                val raw = myToAscii(m.groups["int"]!!.value).replace(",", "")
                val frac = m.groups["frac"]?.value
                val out: String
                if ((raw.length > 1 && raw[0] == '0' && frac == null) || raw.length > 10) {
                    out = digitByDigit(raw)
                } else {
                    var n = raw.toLong()
                    if (m.groups["k"] != null) n *= 1000
                    var o = numberWords(n)
                    if (frac != null) o += " ဒသမ " + digitByDigit(myToAscii(frac))
                    out = o
                }
                var result = out
                if (m.groups["pct"] != null) result += " ရာခိုင်နှုန်း"
                if (m.groups["cur"] != null) result += " ကျပ်"
                " $result "
            }
            text = text.replace(Regex("[ \\t]{2,}"), " ")
            return text.replace(Regex(" (?=[!?.,။၊])"), "").trim()
        }

        // ----- piece splitting (synthesize.split_speech) -----
        fun splitSpeech(text: String, limit: Int = 200): List<String> {
            val units = ArrayList<String>()
            for (sentence in text.split(Regex("(?<=[။!?…\\n])\\s*"))) {
                for (clauseIn in sentence.split(Regex("(?<=၊)\\s*"))) {
                    var clause = clauseIn
                    while (clause.length > limit) {
                        var cut = clause.lastIndexOf(' ', limit - 1)
                        if (cut <= 0) cut = limit
                        units.add(clause.substring(0, cut))
                        clause = clause.substring(cut).trim()
                    }
                    if (clause.isNotBlank()) units.add(clause.trim())
                }
            }
            val pieces = ArrayList<String>()
            var current = ""
            for (unit in units) {
                if (current.isNotEmpty() && current.length + 1 + unit.length > limit) {
                    pieces.add(current)
                    current = unit
                } else {
                    current = if (current.isEmpty()) unit else "$current $unit"
                }
            }
            if (current.isNotEmpty()) pieces.add(current)
            return pieces
        }

        private val LEXICON_TSV = """ကျွန်ုပ်	tɕ-ə n-oʊʔ
ယောက်ျား	j-aʊʔ tɕ-a-˥
ပညာ	p-j-ɪɴ-˧ ɲ-a-˧
တရုတ်	t-ə j-oʊʔ
မလေးရှား	m-ə l-e-˥ ʃ-a-˥
သင်္ဘော	θ-ɪɴ-˥ b-ɔ-˥
အင်္ကျီ	ʔ-eɪɴ-˥ dʑ-i-˧
ရေခဲ	j-e-˧ g-ɛ-˥
အရည်	ʔ-a-ˀ j-e-˧
ပြဿနာ	p-j-aʔ θ-ə n-a-˧
မတင်စန်း	m-ɛʔ t-ɪɴ-˧ s-aɴ-˥
မတင်ညွန့်	m-ɛʔ t-ɪɴ-˧ ɲ-ʊɴ-ˀ
မေးလ်	m-e-˥
ဆော့ဖ်	s-ɔ-ˀ
ဝဲလ်	w-ɛ-˥
ပို့စ်	p-oʊ-ˀ
ဝက်ဘ်	w-ɛʔ
မင်္ဂလာ	m-ɪɴ-˧ g-ə l-a-˧
မလေး	m-a-˧ l-e-˥
မကြီး	m-a-˧ dʑ-i-˥
မမကြီး	m-a-ˀ m-a-ˀ dʑ-i-˥
မမ	m-a-ˀ m-a-ˀ
တံတား	t-ə d-a-˥
ချောကလက်	tɕʰ-ɔ-˧ k-ə l-ɛʔ
ကလေး	k-ə l-e-˥
မည်း	m-ɛ-˥
သည်း	θ-ɛ-˥
လည်း	l-ɛ-˥
ဆည်းလည်း	sʰ-ɛ-˥ l-ɛ-˥
ရည်	j-e-˧
ဒုက္ခ	d-oʊʔ kʰ-a-˧
နာမည်	n-a-˧ m-e-˧
လည်	l-e-˧
ရည်းစား	j-i-˥ z-a-˥
မြွေ	m-w-e-˧
ဘုရား	pʰ-ə j-a-˥
အစ်ကို	ʔ-ə k-o-˧
လည်းကောင်း	l-ə g-aʊɴ-˥
ပရိသတ်	p-ə j-eɪʔ θ-aʔ
စကား	s-ə g-a-˥
စည်း	s-i-˥
စည်	s-i-˧
ပြည်	p-j-i-˧
ကြည့်	tɕ-i-ˀ
ကြည်	tɕ-i-˧
မြည်	m-j-i-˧
တည်	t-i-˧
ပြည့်	p-j-i-ˀ
ချည်	tɕʰ-i-˧
ခြည်	tɕʰ-i-˧
အမည်	ʔ-ə m-j-i-˧
စည်းကမ်း	s-i-˥ g-aɴ-˥
တံခါး	t-ə g-a-˥
တံဆိပ်	t-ə z-eɪʔ
တံထွေး	t-ə tʰ-w-e-˥
ခုနစ်	kʰ-ə n-ɪʔ
သူခိုး	θ-ə kʰ-o-˥
သူငယ်ချင်း	θ-ə ŋ-ɛ-˧ dʑ-ɪɴ-˥
သူနာပြု	θ-ə n-a-˧ p-j-u-ˀ
တကူးတက	t-ə g-u-˥ d-ə g-a-ˀ
သူဌေး	θ-ə tʰ-e-˥
သူတောင်းစား	θ-ə d-aʊɴ-˥ z-a-˥
သူပုန်	θ-ə b-oʊɴ-˧
သူရဲ	θ-ə j-ɛ-˥
သူလျှို	θ-ə ʃ-o-ˀ
သူစိမ်း	θ-ə z-eɪɴ-˥
ခဲလုံး	g-ɛ-˥ l-oʊɴ-˥
သတ္တဝါ	θ-aʔ d-ə w-a-˧
ငါးခြောက်	ŋ-ə tɕʰ-aʊʔ
ငါးရံ့	ŋ-ə j-aɴ-ˀ
ငါးရှဉ့်	ŋ-ə ʃ-ɪɴ-ˀ
ငါးပိ	ŋ-ə p-i-˧
ကျွန်မ	tɕ-ə m-a-ˀ
ကျွန်တော်	tɕ-ə n-ɔ-˧
ကျွန်တော့်	tɕ-ə n-ɔ-ˀ
ပလက်ဖောင်း	p-l-ɛʔ f-aʊɴ-˥
ပလတ်ဖောင်း	p-l-ɛʔ f-aʊɴ-˥
တိရစ္ဆာန်	t-ə r-eɪʔ sʰ-aɴ-˧
တိရိစ္ဆာန်	t-ə r-eɪʔ sʰ-aɴ-˧
မုဆိုး	m-oʊʔ sʰ-o-˥
ဂျပု	tɕ-ə p-u-ˀ
တန်ခိုး	t-ə kʰ-o-˥
သည်းခံ	θ-i-˥ kʰ-aɴ-˧
စင်္ကာပူ	s-ɪɴ-˧ k-ə p-u-˧
ပါရစေ	p-ə j-a-ˀ z-e-˧"""
        private val MINED_TSV = """schwa	မီး	သ
voicing	အ	တွက်
voicing	ပြီး	တော့
schwa	သိ	မ
schwa	ကား	စ
schwa	ရှိ	မ
voicing	ဆို	ပြီး
voicing	လိုက်	တာ
voicing	တွေ	ကို
voicing	များ	ကို
voicing	အ	ကြောင်း
voicing	နေ	ကြ
voicing	တာ	ပေါ့
voicing	နေ	တာ
voicing	လာ	ခဲ့
voicing	လိုက်	တယ်
voicing	တွေ	က
voicing	ပါ	သည်
schwa	ဘော	သ
schwa	လို	သ
voicing	ဟုတ်	ပါ
voicing	အ	တိုင်း
voicing	လိုက်	ပါ
schwa	ကောင်း	မ
schwa	ကယ်	တ
voicing	နေ	တဲ့
voicing	တာ	ပါ
voicing	တဲ့	သူ
voicing	မှာ	ပေါ့
voicing	တာ	ကို
voicing	ကြီး	က
voicing	တာ	ပဲ
voicing	သွား	ပြီး
voicing	နေ	ပြီး
schwa	နာ	သ
voicing	လည်း	ကောင်း
voicing	တာ	က
voicing	သူ	က
voicing	မှာ	ပဲ
voicing	ခံ	စား
voicing	ကြိုး	စား
voicing	ယောက်	က
voicing	ဒါ	ကြောင့်
schwa	တိ	သ
schwa	ဖြင့်	သ
voicing	လာ	ပြီး
voicing	ပုံ	စံ
voicing	အ	တွင်း
voicing	စဉ်း	စား
voicing	ထဲ	က
voicing	ခဲ့	ကြ
voicing	ဟုတ်	တယ်
voicing	လိုက်	တော့
voicing	များ	သည်
schwa	နက်	မ
voicing	နေ	ပါ
voicing	ရ	ပါ
voicing	တို့	က
voicing	ရှိ	ပါ
schwa	လား	မ
schwa	မား	သ
voicing	လေး	ကို
voicing	ငယ်	ချင်း
voicing	လိုက်	ပြီး
voicing	ကြီး	ကို
voicing	လူ	ကြီး
voicing	ဖြစ်	တယ်
voicing	လေး	တစ်
voicing	ဘာ	သာ
voicing	ဆင်	ပြေ
voicing	များ	က
voicing	နေ	တယ်
voicing	မိ	သား
voicing	ရ	သည်
voicing	လူ	တစ်
voicing	ဒါ	ပေ
voicing	ကြ	သည်
voicing	နေ	ခဲ့
schwa	လုပ်	မ
voicing	လေး	က
voicing	ကြ	ပါ
voicing	သား	စု
voicing	တို့	ကို
voicing	လုပ်	ပေး
voicing	သွား	ခဲ့
schwa	နေ	မ
voicing	စေ	ချင်
voicing	ခဲ့	ပါ
voicing	က	စား
schwa	ခံ	မ
voicing	ပို	ပြီး
voicing	သွား	ကြ
schwa	ခြား	တ
voicing	ဗိုက်	က
voicing	ပါ	စေ
voicing	လာ	ကြ
voicing	တူ	တူ
voicing	လို	ချင်
voicing	နေ	သည်
voicing	သူ	ကြီး
schwa	တွေ့	မ
voicing	လိုက်	တဲ့
voicing	ဖြစ်	တာ
voicing	မ	ကြာ
voicing	နေ	သ
voicing	ယုံ	ကြည်
voicing	သေး	တယ်
voicing	ရှိ	တဲ့
voicing	ယောက်	ကို
schwa	လို	မ
schwa	နဲ	ခ
voicing	မ	ကြီး
voicing	ခဲ့	သည်
voicing	ဘက်	ကို
voicing	ကြီး	တစ်
schwa	လာ	မ
voicing	ထား	ပြီး
voicing	နောက်	တစ်
voicing	လို	ပဲ
voicing	သော	ကြောင့်
voicing	ရှိ	တယ်
voicing	ဖြစ်	တဲ့
voicing	ရာ	က
schwa	တင်း	သ
voicing	ပြော	ပြီး
schwa	ကြာ	မ
voicing	ရ	သ
voicing	ပေး	ပါ
voicing	ပေး	ခဲ့
voicing	အ	ကျိုး
voicing	လုပ်	တာ
voicing	မှာ	ပါ
voicing	သွား	ပါ
schwa	ရ	မ
voicing	နေ	ပြီ
schwa	မြင်	မ
voicing	ပါ	ပြီ
voicing	သွား	ပြီ
voicing	ကဲ့	သို့
voicing	ပြီး	သား
voicing	ရ	သေး
voicing	ကို	သာ
voicing	နေ	သော
voicing	ဒီ	တစ်
voicing	တံ	ခါး
voicing	ရှိ	ခဲ့
voicing	ကြည့်	ပြီး
voicing	ပါး	စပ်
schwa	မျှ	သ
voicing	တာ	ကြောင့်
voicing	ပြော	ပါ
voicing	ထား	ခဲ့
voicing	ခါ	ကျ
schwa	ချို့	တ
voicing	စီ	စဉ်
voicing	ရှိ	တာ
voicing	ပြည်	သူ
voicing	ပါ	ပဲ
voicing	ထူး	ဆန်း
voicing	မျိုး	သ
voicing	လာ	သည်
voicing	လို့	ပါ
voicing	ရာ	ကို
voicing	ရေး	ကြီး
schwa	လဲ	မ
voicing	လေး	တွေ
voicing	ဓိ	က
voicing	အူး	က
voicing	ရှိ	သေး
voicing	ခဲ့	ပြီး
schwa	နာ	တ
voicing	ပြော	ချင်
voicing	ပြော	ခဲ့
voicing	လိုက်	ကြ
voicing	ထပ်	ပြီး
voicing	လုံး	ကို
voicing	ဝင်	စား
voicing	သ	တင်း
schwa	သွား	မ
voicing	ဓာ	ကိုယ်
voicing	မ	ကို
voicing	ရှိ	သော
voicing	နောက်	ပိုင်း
voicing	နောက်	ပြီး
voicing	ဒေ	သ
voicing	ရ	ပြီး
voicing	ကို	ပဲ
voicing	ဒီ	တော့
voicing	အ	ကြီး
voicing	တို့	သည်
voicing	များ	ကြီး
voicing	လုပ်	ပြီး
voicing	တည်း	က
voicing	တတ်	တယ်
voicing	ထဲ	ကို
voicing	ရှိ	သည်
voicing	မ	တန်
voicing	မှု	ကို
voicing	သည်	ကို
voicing	အု	ပ
schwa	လုံး	နှ
voicing	သူ	တစ်
voicing	ရန်	ကုန်
voicing	လုပ်	ပါ
voicing	ကေ	သီ
voicing	ပေး	ပြီး
voicing	ရုတ်	တ
voicing	ရှိ	သ
voicing	မောင်	ကြီး
voicing	ဆို	တဲ့
voicing	သိ	ချင်
voicing	များ	တွင်
voicing	မင်း	ကြီး
voicing	ယူ	ပြီး
voicing	လုပ်	ကြ
voicing	ပါ	က
schwa	နား	သ
voicing	ဒေါ	သ
voicing	ရာ	ကြီး
voicing	သက်	ပြီး
schwa	နေ့	မ
voicing	များ	စွာ
voicing	တွေ့	ခဲ့
voicing	နောက်	က
voicing	မျိုး	သား
voicing	ဒါ	က
voicing	စား	ချင်
schwa	လား	သ
voicing	ပြော	စ
schwa	ပြေ	မ
schwa	ထင်	မ
voicing	ထား	သော
voicing	ကျ	သွား
voicing	သွား	သည်
voicing	တွေ	ပါ
voicing	ကျုပ်	တို့
voicing	ကောင်း	ဆုံး
schwa	ဆို	မ
voicing	မ	ကျ
voicing	သိ	ပါ
voicing	အန်	တီ
voicing	ကု	သိုလ်
schwa	တူ	မ
voicing	ရ	သော
schwa	ရဲ	သ
voicing	မြွေ	ကြီး
schwa	စား	မ
voicing	ထား	သည်
voicing	တတ်	တဲ့
voicing	အား	ပေး
voicing	လုပ်	တွေ
voicing	ရှိ	တော့
voicing	ရှိ	ကြ
voicing	ပို့	ပေး
voicing	ရှိ	ပြီး
voicing	လူ	ထု
voicing	မ	ကြည့်
voicing	ဓာတ်	ပုံ
voicing	လေ	သည်
voicing	ပေး	ချင်
schwa	လောက်	သ
voicing	ရာ	သီ
voicing	လုပ်	တဲ့
voicing	ဒါ	ကို
voicing	ကား	ကို
voicing	စည်း	ကမ်း
voicing	ကြောင်း	ကို
voicing	ကြ	ပြီး
voicing	စ	ပြီး
voicing	စား	ကြ
voicing	စား	ပြီး
voicing	သုံး	ပြု
voicing	တော့	ပါ
voicing	ဖြစ်	သည်
voicing	တယ်	ပေါ့
schwa	လဲ	သ
voicing	ဖြစ်	တော့
voicing	မ	ကြား
voicing	တိ	ပေး
voicing	ဝန်း	ကျင်
voicing	ဒု	တိ
schwa	ထား	မ
voicing	ပြော	သည်
voicing	သတ်	တ
voicing	ပြသ်	သ
voicing	ပြော	ကြ
voicing	လာ	သ
voicing	မို	က
voicing	လာ	ပါ
voicing	သစ်	ပင်
voicing	လူ	တွေ
voicing	ရ	စေ
schwa	နောက်	အ
voicing	ထား	ကြ
voicing	ရောက်	တဲ့
voicing	ဘော	ကျ
voicing	များ	စု
voicing	တစ်	စုံ
voicing	ရီး	သွား
voicing	ပြော	သ
voicing	ပတ်	သက်
voicing	ကြီး	တွေ
voicing	ရာ	တွင်
voicing	သု	တ
voicing	မှာ	က
schwa	ပြု	မ
voicing	စား	စ
voicing	နေ့	က
voicing	နောက်	ကျ
voicing	နေ	ကျ
voicing	မာ	ပြည်
voicing	သေး	သည်
schwa	တည်း	က
voicing	ခဲ့	သော
voicing	ဟုတ်	ပြီ
voicing	စိတ်	တွေ
voicing	ပါ	သ
voicing	ဝ	တ
voicing	ကို	ပါ
voicing	တွက်	ကို
voicing	နောက်	ကို
schwa	မဲ	အ
voicing	လောက်	ပဲ
schwa	ကြည့်	မ
voicing	နိုင်	သည်
voicing	ပြည့်	စုံ
voicing	ပေး	ဖို့
voicing	တ	ပည့်
voicing	ရွာ	သား
voicing	အေည့်	သည်
voicing	တုန်း	က
voicing	ဟို	တယ်
voicing	ရည်း	စား
voicing	သား	သ
voicing	နေ	ချင်
voicing	သေတ်	တာ
voicing	အူး	ကို
schwa	ကျ	မ
voicing	လူ	သား
voicing	ပန်း	ကန်
voicing	စ	က
voicing	နဲ့	တစ်
schwa	ပည့်	တ
voicing	တွတ်	ပီ
schwa	တတ်	မ
voicing	ဆံ	ပင်
schwa	ကြား	မ
schwa	သေ	မ
voicing	နေ	တော့
schwa	ကြိုက်	မ
schwa	ကျေ	မ
voicing	ထို့	ကြောင့်
voicing	ခု	က
voicing	က	သိုလ်
voicing	လိုက်	ပို့
voicing	လေး	စား
voicing	ပြော	စမ်း
voicing	လို	ပါ
voicing	သဲ	သဲ
voicing	လာ	သော
voicing	စာ	ချုပ်
voicing	ပြီး	သွား
voicing	လို့	ပဲ
voicing	အင်	ကျီ
voicing	မဲ	သား
voicing	နဲ့	ပဲ
voicing	စုံ	စမ်း
voicing	ခဲ့	ဖူး
voicing	တွေ	ပဲ
voicing	ရှိ	သည့်
voicing	ကို	ကြီး
voicing	တတ်	ပါ
schwa	တန်	မ
voicing	ဆီ	က
voicing	ပြီး	ပြီ
voicing	စ	သ
voicing	လောက်	တောင်
voicing	သူ	ပြော
voicing	ဗိုလ်	ကေ
voicing	ပါ	သေး
voicing	ဆို	သည်
voicing	ရေ	ခဲ
voicing	ပြန်	ပြီး
voicing	ဒီ	တိုင်း
schwa	ခင်	သ
voicing	မိုက်	ကယ်
voicing	ည	က
voicing	ထား	ပါ
schwa	ရား	တ
voicing	နေ	သေး
voicing	လုပ်	တယ်
voicing	မင်း	က
voicing	စိတ်	က
schwa	ဖြည်း	တ
voicing	ရ	ခြင်း
voicing	အား	ကိုး
voicing	ကို	က
voicing	ဆို	ပါ
voicing	ကာ	ကွယ်
voicing	ထည့်	ပေး
voicing	အန်	ကယ်
voicing	ဝါ	သ
voicing	သူ	သည်
voicing	နေ	စ
voicing	သာ	သ
voicing	ထား	သ
voicing	စေ	တ
voicing	ကြာ	ခင်
voicing	နိုင်	ခဲ့
voicing	ကြည့်	စမ်း
voicing	သင်	ပေး
voicing	ရ	ခဲ့
voicing	ထူး	ခြား
voicing	ဖြစ်	သွား
voicing	သွား	သ
voicing	ပေး	ကြ
voicing	သက်	ကို
voicing	ဘူး	ပေါ့
schwa	ထွက်	မ
schwa	လေ	တ
voicing	စုံ	တစ်
voicing	နေ	တတ်
voicing	သေ	သေ
voicing	ပြန်	ပြော
voicing	လ	ကား
voicing	လုံး	က
voicing	မေး	ခွန်း
voicing	မ	ပြီး
voicing	စည်း	တွေ
voicing	တွေ့	ချင်
voicing	မီး	တစ်
voicing	စ	ကို
voicing	ကြီး	သည်
voicing	သာ	သာ
voicing	ဘာ	ကြောင့်
schwa	မ	ကျ
voicing	နဲ့	တူ
voicing	ခြင်း	သည်
voicing	တတ်	တာ
voicing	အ	သင်း
voicing	ဆီ	ကို
voicing	ဖြစ်	ကြောင်း
voicing	ရာ	တွတ်
voicing	တတ်	ကြ
voicing	တော့	သည်
schwa	ဘာ	သ
voicing	သား	က
voicing	မီး	ဖို
voicing	ရွာ	က
voicing	မိ	ခင်
voicing	ဝ	ကို
voicing	လက်	တွေ
voicing	စား	ခဲ့
voicing	ခဲ့	ခြင်း
voicing	တဲ့	စ
voicing	စေ	ခဲ့
voicing	ဝင်	ပြီး
voicing	လာ	ပြီ
voicing	ကြီး	ပဲ
voicing	ထဲ	သို့
voicing	အ	တွေး
voicing	လို့	သာ
voicing	ပုံ	ကို
voicing	မှတ်	တမ်း
voicing	မိ	သည်
voicing	သိ	သာ
voicing	ဖြစ်	ကြ
voicing	က	သာ
voicing	ပြ	ပြီး
voicing	ကြည့်	ပါ
voicing	လောက်	တော့
voicing	ဟို	တစ်
schwa	ယုံ	မ
voicing	နေ	သူ
voicing	စာ	ကို
voicing	မင်း	သ
voicing	ရ	တ
voicing	ဆို	ပေ
schwa	နာ	မ
schwa	လေး	တ
voicing	လိုက်	သည်
voicing	အေး	ပါ
voicing	ဘို	ကေ
voicing	စော	တင်
voicing	ငါ	က
voicing	လုပ်	တော့
voicing	သိ	ကြ
voicing	ကျန်	ခဲ့
voicing	သွား	ချင်
voicing	သည်	က
voicing	ချို့	က
voicing	နိုင်	ပါ
voicing	မ	သန်
voicing	ကြ	သ
voicing	ထူး	သ
voicing	စား	ကြည့်
voicing	အ	ပိုင်း
schwa	ကြောက်	မ
voicing	က	ကျ
voicing	ကေ	က
schwa	ကယ့်	တ
voicing	တ	ကာ
voicing	ထုံး	စံ
voicing	နေ	ဆဲ
voicing	လူ	က
voicing	ပြော	တတ်
voicing	ပေး	တာ
voicing	ခဲ့	တဲ့
voicing	ခဲ့	သ
voicing	က	ပဲ
voicing	ရီး	စဉ်
voicing	သိပ်	ပံ
voicing	ပြော	သွား
voicing	နေ	ခြင်း
voicing	မင်း	သား
voicing	ထွက်	ပြီး
voicing	ဆို	သ
voicing	နေ့	စဉ်
voicing	ခြင်း	ကို
voicing	အိမ်	ကို
voicing	ကောင်း	တို့
voicing	ရ	ပြီ
voicing	မှ	ပဲ
voicing	တစ်	ပါး
voicing	ပြန်	ပေး
voicing	ယူ	သွား
voicing	အ	သေ
schwa	လုံး	စ
voicing	တွေ	ထဲ
voicing	ရာ	တို့
voicing	ပြင်	သစ်
voicing	ကြီး	ပါ
voicing	မှာ	ပင်
voicing	လေး	ပါ
voicing	သံ	ကို
voicing	ကြို	တင်
voicing	ညို	က
voicing	သက်	ကြီး
voicing	ထွက်	သွား
voicing	အိမ်	သာ
voicing	သက်	သက်
voicing	ငွေ	ကြေး
voicing	ချစ်	တာ
voicing	ဓိပ်	ပာယ်
voicing	သိပ်	ပြီး
voicing	ကြ	သေး
voicing	လွယ်	ကူ
voicing	ဆိုင်	ကယ်
voicing	ကြီး	တို့
voicing	မိ	ပါ
voicing	ခံ	ခဲ့
voicing	ကြ	သော
voicing	ရှိ	သူ
voicing	ပါး	ပါး
voicing	ပါ	သွား
voicing	လာ	သေး
voicing	အ	ကြာ
voicing	နေ့	တစ်
voicing	ဝယ်	ပေး
voicing	ရ	သူ
voicing	အပ်	တဲ့
voicing	ဆို	သော
voicing	လေ	တော့
voicing	လာ	ပေး
voicing	ကေ	သီ့
voicing	လုပ်	သ
voicing	ခေါင်း	ဆောင်
voicing	ရေး	ကို
voicing	မှန်	တ
voicing	ကိုယ်	ကို
voicing	ထို	စဉ်
voicing	သာ	စ
voicing	ကား	က
voicing	ရော	ပ
voicing	ထုတ်	ပေး
voicing	လှ	ပ
voicing	ကျောင်း	သား
voicing	တို့	သ
voicing	ကိုယ်	က
voicing	ရ	သာ
schwa	ပျက်	မ
schwa	လည်	မ
voicing	လော	ဆယ်
voicing	ကြည့်	ကာ
voicing	ပွဲ	ကို
voicing	ကြည့်	ကြ
voicing	တ	က
voicing	ဖန်	တီး
schwa	လို့	မ
voicing	နေ	စမ်း
voicing	ပြု	စု
voicing	သံ	ကြား
voicing	ဒီ	စ
voicing	ငံ	ခြား
voicing	လုံ	ခြုံ
voicing	မိ	ဖု
voicing	ရ	သည့်
voicing	မောင်	က
voicing	ယာ	က
voicing	ဘာ	ပဲ
voicing	သေး	ပါ
voicing	အူး	တွတ်
voicing	နိုင်	သည့်
voicing	မျိုး	ကို
voicing	လေး	တို့
voicing	သံ	က
voicing	မိ	တယ်
voicing	ဆု	တောင်း
voicing	ထား	ပေး
voicing	ယူ	ခဲ့
voicing	ရ	သွား
voicing	ရွယ်	ချက်
voicing	ခု	ပဲ
voicing	ပြီ	ပေါ့
schwa	နိုး	စ
voicing	လဲ	သွား
voicing	သီ	က
voicing	ခံ	ပြီး
voicing	နု	ပ
schwa	နီး	ဇ
voicing	နိုင်	ကြ
voicing	မှာ	တော့
voicing	ခြေ	ခံ
voicing	သွား	သော
voicing	တာ	တစ်
voicing	ဝင်	ခဲ့
schwa	ယူ	မ
voicing	လှည့်	ကြည့်
voicing	လေး	ပဲ
voicing	ကြိုက်	တာ
voicing	ရ	ဖို့
voicing	ပါ	ပါ
voicing	နေ	ပြန်
voicing	ပဲ	ပြော
voicing	ကောင်	က
voicing	လုံး	သား
voicing	ပြု	ပြီး
voicing	နေ	စဉ်
voicing	မှု	က
voicing	ချုပ်	ကြီး
voicing	ဝန်	ကြီး
voicing	ထည့်	ပြီး
voicing	ကြီး	ဆုံး
voicing	ထို	သူ
voicing	ပြ	ချင်
voicing	လွန်	ခဲ့
schwa	နစ်	စ
voicing	ဒီ	ကို
voicing	တ	ကား
voicing	ထား	သည့်
voicing	မိ	သွား
voicing	လ	စာ
voicing	ကြ	ပြီ
voicing	အ	ကျ
voicing	စား	ဖို့
voicing	န	က
voicing	တွက်	တော့
voicing	သေး	တာ
voicing	နေ	သည့်
voicing	ထဲ	တွင်
voicing	ကြည့်	တော့
voicing	သူ	ကို
schwa	နု	အ
voicing	မျိုး	စုံ
schwa	စဉ်း	မ
voicing	မိ	တာ
voicing	ပေး	သည်
voicing	ကြို	ဆို
voicing	ထို	သို့
voicing	စစ်	ပွဲ
schwa	နိုင်	အ
voicing	သွား	ဖို့
schwa	လှ	မ
voicing	သေး	သေး
voicing	ဘ	သာ
voicing	ထား	ခြင်း
voicing	ကျင်း	ပ
voicing	မီး	ကို
voicing	အေး	ချမ်း
voicing	နိုင်	သော
voicing	ကောင်း	သည်
schwa	မေ့	မ
voicing	ရှာ	ပြီး
voicing	များ	ပါ
voicing	တော့	သ
voicing	ရွာ	ကို
voicing	မြေ	ပုံ
voicing	စော	ကြီး
voicing	ကြီး	ထဲ
voicing	တင်း	ပေါက်
voicing	သာ	ပူ
voicing	နည်း	ပါး
voicing	တွက်	ကြောင့်
voicing	အိမ်	က
schwa	သင်	မ
voicing	သ	ပိတ်
voicing	လေ	သ
schwa	တက်	မ
voicing	သွား	စေ
voicing	ဖ	ခင်
voicing	ကျ	ပြီး
voicing	ပြေး	သွား
schwa	ကာ	တ
voicing	နိုင်	သ
voicing	နိုင်	သေး
voicing	ဖီ	ဆန်
voicing	ရင်	က
voicing	နှာ	ကို
voicing	သင်	သည်
voicing	နေ	တုန်း
voicing	လောက်	က
voicing	အ	ကျယ်
schwa	ပြ	မ
voicing	ရာ	သို့
voicing	မှု	ကြောင့်
voicing	ဝ	က
voicing	တ	ကြီး
voicing	တစ်	စု
voicing	မိ	က
voicing	ရား	ကို
voicing	သွား	ခြင်း
voicing	ဖို့	က
voicing	နဲ့	က
voicing	မည်	သို့
voicing	ရေး	ပါ
voicing	လမ်း	တစ်
voicing	အောက်	က
voicing	စား	ပါ
voicing	တစ်	စ
voicing	ခြား	သော
voicing	ရောက်	သွား
voicing	ကို	ပင်
voicing	လူ	ကို
voicing	ဟာ	က
voicing	မှာ	ကျ
voicing	ည	စာ
voicing	ကြိုက်	တဲ့
voicing	သံ	သ
voicing	ဖြစ်	ဖြစ်
voicing	ပြုတ်	ကျ
voicing	အူး	ကြီး
voicing	မွေး	စား
voicing	ဖို့	ပဲ
voicing	ကြံ	စည်
voicing	ထိုး	ပြီး
voicing	နေ	ပေ
schwa	လိုက်	မ
voicing	စု	က
voicing	နေ	က
voicing	မြေ	ကြီး
voicing	အောက်	ကို
voicing	မြန်	ဆုံး
voicing	ရန်	သူ
schwa	ဏီ	ပ
voicing	အား	စု
voicing	တန်	ဖိုး
voicing	လာ	ခြင်း
voicing	တိ	တိ
voicing	သိ	သိ
voicing	ပြင်	ပ
voicing	အု	တု
voicing	နံ	ပါတ်
voicing	အ	ပါ
voicing	တစ်	စီး
voicing	ခေါင်း	ကို
voicing	ခွင့်	ပေး
voicing	အူး	သည်
voicing	ဖက်	ကို
voicing	သား	ကောင်
voicing	ရ	ပေ
voicing	များ	ဆုံး
voicing	မတ်	တပ်
voicing	လေ့	ကျင့်
voicing	လောက်	ကို
voicing	သက်	သေ
voicing	ချ	ပေး
voicing	တူ	ပါ
voicing	နည်း	ဆုံး
voicing	ပြော	ကြား
voicing	စီး	ပွား
schwa	ပြတ်	မ
voicing	လောက်	ပါ
voicing	တွေ့	ကြ
voicing	ယောက်	ပဲ
voicing	ကောင်း	ကင်
voicing	သောက်	ပြီး
voicing	ပြင်	ကို
voicing	သိ	ပြီး
voicing	နေ့	ကျ
voicing	သာ	ကို
voicing	ချင်	သ
voicing	ဒီ	ပ
voicing	မန်	တ
voicing	သက်	တဲ့
schwa	ထူး	မ
voicing	ရှင်း	ပေး
voicing	စား	ပွဲ
voicing	တွေ့	ပြီး
voicing	ကြီး	တဲ့
voicing	ကုန်	သည်
voicing	စိုက်	ပျိုး
voicing	ဆံ	ပေး
voicing	တတ်	သည်
voicing	အား	က
schwa	ကျန်	မ
voicing	သား	ကြီး
voicing	ဆေး	ခန်း
voicing	အ	ပိုင်
voicing	လွင်	က
schwa	စိုက်	မ
voicing	ရွာ	သူ
voicing	လူ	စု
voicing	ပဲ	ပေါ့
voicing	က	တည်း
voicing	နား	ကို
voicing	တ	ကျ
voicing	မြင်	ဖူး
voicing	လာ	စေ
voicing	ထု	ကို
voicing	များ	သော
voicing	ဟုတ်	တဲ့
voicing	အန်	တ
voicing	အ	ကြုံ
voicing	ယောက်	ပါ
voicing	လေ	သံ
voicing	လေး	ဆီ
voicing	ငယ်	က
voicing	ဟုတ်	ပါ့
voicing	အူး	စီး
voicing	သေး	စိတ်
voicing	အုပ်	က
voicing	လှ	ပါ
voicing	လှ	သည်
schwa	ရောက်	မ
voicing	တစ်	ကြိမ်
voicing	ရူး	ကြီး
voicing	စ	တု
voicing	ပြီး	ခဲ့
voicing	ရှေ့	က
voicing	လည်	ပတ်
voicing	တဲ့	သ
voicing	ကျွမ်း	ကျင်
voicing	ကိုယ်	စား
voicing	နေ	ဖို့
voicing	အပ်	ပါ
schwa	နဲ	က
voicing	ဆို	ခဲ့
voicing	ကြား	ဖူး
voicing	ကွဲ	ပြား
voicing	ပြော	ပေး
schwa	ပိတ်	သ
voicing	မီး	ခိုး
voicing	ပြ	ပါ
voicing	ရက်	တွေ
voicing	နာ	ကျင်
voicing	မီး	တို့
voicing	ကြည့်	ချင်
voicing	မြို့	က
voicing	ဒီ	သ
voicing	လာ	က
voicing	နား	က
voicing	ဖြစ်	သူ
voicing	ရောက်	တာ
voicing	ဘယ်	က
voicing	ဆို	ကြ
schwa	သုံး	မ
voicing	ပြေ	သွား
voicing	သို့	သော
voicing	လေ	တယ်
voicing	ပြီး	တာ
voicing	ကျိုး	ကို
schwa	လွယ်	မ
voicing	တက်	ပု
voicing	ပု	က
voicing	ကန့်	ကွက်
voicing	လိုက်	ပေါ့
voicing	အ	ပြား
schwa	ကိုင်	မ
schwa	နာ	ဒ
voicing	ကောင်	ကို
voicing	တည့်	တည့်
schwa	နည်း	မ
voicing	ကား	ကြောင့်
voicing	နေ	ပုံ
voicing	လ	ကာ
voicing	လာ	သူ
voicing	သာ	သူ
voicing	စဉ်	က
voicing	လုပ်	ပြ
voicing	အ	ကြား
voicing	ထူး	ထူး
voicing	ဖမ်း	ဆီး
voicing	တွေ	ကြား
voicing	လဲ	ကျ
voicing	ရှိ	စေ
voicing	အ	သု
voicing	ပါ	သော
voicing	တန်	ကြာ
voicing	ယူ	ကာ
voicing	ရှည်	က
voicing	သိ	သေး
voicing	ခင်	က
voicing	ပြန်	သည်
voicing	ခါး	ကို
voicing	လို	သည်
voicing	တိုင်း	ကို
voicing	ကြား	ခဲ့
voicing	မည်	သည့်
voicing	နိုင်	ဖို့
voicing	ကို	တွတ်
voicing	ကြည့်	ကြည့်
voicing	ကယ်	ကို
voicing	တာ	ကိုး
schwa	ထိ	မ
voicing	ခြား	သူ
voicing	ငှက်	ပျော
schwa	ဒေ	ပ
voicing	နောက်	တော့
voicing	တက်	ပြီး
voicing	ရက်	ကျ
voicing	နာ	ကို
voicing	ဘာ	ကို
voicing	မိ	ကြ
voicing	ရပ်	ပြီး
voicing	ပင်	ကြီး
voicing	မှန်	သ
voicing	ညီ	သော
voicing	စု	ကို
voicing	လေး	သည်
voicing	လာ	ချင်
schwa	ကြီး	တ
voicing	သစ်	တွေ
voicing	နက်	ကျ
voicing	ညာ	တတ်
voicing	သော	သူ
voicing	စီး	စီး
voicing	ဖူး	တဲ့
voicing	နာ	စ
voicing	သိ	ခဲ့
schwa	မှန်	မ
voicing	သွား	စ
voicing	အန်	တီ့
voicing	ရေ	ကန်
voicing	မိ	ပြီး
voicing	ငေး	ကြည့်
voicing	တွင်း	သို့
voicing	လမ်း	ကို
voicing	ကျ	ကျ
voicing	တ	ကွ
voicing	ဏ	ကြာ
voicing	တော	သား
voicing	မည်	ကြီး
voicing	သက်	တမ်း
voicing	ဟူ	သော
voicing	လှ	သော
voicing	လွှတ်	ပေး
voicing	တောင်	ကြီး
voicing	ပြီး	က
voicing	မျှ	ကို
voicing	ကြီး	ကျောင်း
voicing	နိုင်	ပြီး
voicing	လိပ်	တွေ
voicing	ရက်	ပိုင်း
voicing	ခြင်း	ကြောင့်
voicing	က	ကြီး
voicing	ရင်	ဆုံး
voicing	ခြေ	သံ
voicing	လာ	သည့်
voicing	နိုင်	စွမ်း
voicing	တည်း	သော
voicing	တာ	တော့
voicing	ဆောင်	ပေး
voicing	ရ	က
voicing	လိုက်	ကြည့်
voicing	မိ	သေး
voicing	ရည်	ကို
voicing	ရင်း	က
voicing	ပြ	သည်
voicing	ရာ	ပါ
voicing	လှေ	ကား
voicing	ဖြစ်	တတ်
voicing	ထုတ်	ပြီး
voicing	ကိုး	ကွယ်
voicing	ချေ	ပြီ
schwa	ချစ်	မ
voicing	အူး	ဆုံး
voicing	သိ	သ
voicing	ရ	ပြန်
voicing	ဆက်	တာ
voicing	မောင်	သည်
voicing	ဟာ	ကို
voicing	မှတ်	ပြု
voicing	ဆို	ကာ
voicing	ပေး	စ
voicing	တစ်	ပုဒ်
voicing	လူ	ဆိုး
voicing	ည	ကျ
voicing	ပန်း	ချီ
voicing	ဖြည်း	ချင်း
voicing	ဘုန်း	ကြီး
voicing	ကိုယ်	ပိုင်
voicing	ကြည့်	သည်
voicing	တို့	ပါ
voicing	စော	က
voicing	သူ	ပဲ
voicing	ရှင်	က
voicing	သင်	ကြား
voicing	ရီး	သည်
voicing	ပြီး	သေး
voicing	နေ	တစ်
voicing	အေည့်	ခန်း
voicing	လို့	ပေါ့
voicing	ရပ်	တည်
voicing	မီး	က
schwa	တိုင်	မ
voicing	မျိုး	က
voicing	သက်	သာ
voicing	ရား	စာ
voicing	မိ	ကို
voicing	ဝါ	ကြီး
voicing	နှစ်	ပေါင်း
voicing	ရည်	ဆိုင်
voicing	ဘာ	ကြီး
voicing	တစ်	ပုံ
voicing	ချုပ်	ကို
voicing	ရပ်	တွေ
voicing	ချစ်	သူ
voicing	အိမ်	ကြီး
schwa	တဲ့	သ
voicing	နီး	စပ်
voicing	များ	ကြား
voicing	ကြာ	ကြာ
voicing	ခဲ့	ပြီ
schwa	ဆိုး	မ
voicing	တွေ	ပေါ့
voicing	လှည့်	ပတ်
voicing	နဲ့	ပေါ့
voicing	လွင်	ကို
voicing	ကြီး	ကျယ်
voicing	ရှိ	ကြောင်း
voicing	ထား	ကို
voicing	မှာ	ကို
schwa	ဟု	ဗ
voicing	အီ	တ
voicing	မ	သဲ
voicing	မ	သီး
voicing	ပေး	ခြင်း
voicing	လူ	ကောင်း
schwa	နား	မ
voicing	တို့	ကြောင့်
voicing	ဆီ	သို့
voicing	တွေ	ကျ
voicing	မှ	သာ
voicing	မယ်	ပေါ့
voicing	ဒါ	ပဲ
voicing	ရောက်	တယ်
voicing	တစ်	သက်
voicing	လာ	ပြန်
voicing	လေး	ထဲ
voicing	လွဲ	ပြီး
schwa	လိပ်	ဂ
voicing	အုပ်	ကြီး
voicing	လာ	ကာ
voicing	ကို	ပို
schwa	မန်	တ
voicing	မိတ်	တာ
voicing	ပိုင်း	ကို
voicing	ထိုင်	ပြီး
voicing	တို့	ပြည်
voicing	တိုက်	ပွဲ
schwa	ကျ	တ
voicing	တူ	တယ်
voicing	ချိန်	ပေး
voicing	လမ်း	ကြောင်း
voicing	လောက်	ကြာ
voicing	နှင်း	ဆီ
voicing	တံ	ဆိပ်
voicing	ပေ	သည်
voicing	အ	တာ
voicing	တင်	ပြီး
voicing	လိုက်	တိုင်း
voicing	နဲ့	ကို
voicing	စင်	စစ်
voicing	တယ်	တဲ့
voicing	ဆွဲ	ပြီး
voicing	တံ	တား
voicing	လေ	ကျ
voicing	ပါး	ကို
voicing	အိပ်	တော့
voicing	ညို	ကြီး
voicing	မှု	တွေ
voicing	ပင်	ကို
voicing	နေ	ကုန်
voicing	ရုပ်	ကို
voicing	တိုက်	ပြီး
voicing	နေ	ပူ
voicing	လည်	သွား
voicing	ပိုင်	ခွင့်
voicing	ကြိုက်	တယ်
voicing	တင်	တင်
voicing	လေး	ပြော
voicing	ချိန်	က
voicing	မိုး	က
voicing	မည်	ကို
voicing	တာ	ကြီး
voicing	ခက်	တယ်
voicing	အပ်	တာ
voicing	ကျ	သော
voicing	လုံး	ကြီး
voicing	ရမ်း	ကို
voicing	စား	သ
voicing	ကိုယ်	စီ
voicing	တိတ်	တိတ်
voicing	မင်း	ဆိုင်
voicing	ကြီး	တာ
voicing	စ	သည်
voicing	မိ	သ
voicing	ရှာ	ပေး
voicing	လာ	တတ်
voicing	ကြ	စမ်း
voicing	တာ	တောင်
voicing	ချုပ်	က
voicing	မေ့	သွား
voicing	ကြောက်	ပါ
voicing	မျိုး	ပေါ့
voicing	အား	ကြီး
voicing	လယ်	သ
voicing	နား	စ
voicing	လူ	တိုင်း
voicing	သွား	သေး
voicing	တာ	ကျ
voicing	ငံ	သား
voicing	ရ	စ
voicing	ဘော	တ
voicing	ကူ	ပေး
voicing	ကို	ကျ
voicing	ပူ	ပါ
voicing	သာ	ပါ
voicing	ကြည့်	တာ
voicing	ပင်	ပန်း
voicing	လောက်	ကြီး
voicing	နေ	သာ
voicing	ခဲ့	သည့်
voicing	လို	ပေါ့
voicing	မြင်	ကွင်း
voicing	နှစ်	က
voicing	လည်	ပင်း
voicing	မှာ	သာ
voicing	ရယ်	သံ
voicing	ထိ	ကို
voicing	ကုန်	ကြ
voicing	ပံ	ပ
voicing	မှု	သည်
voicing	ကြ	သည့်
voicing	ကဲ့	ပါ
voicing	ထက်	တောင်
voicing	ပြီး	တဲ့
voicing	သား	ပဲ
voicing	ရဲ	ကြီး
voicing	ရည်	စူး
voicing	ငယ်	ကို
voicing	ရေး	က
voicing	ပြန်	ကြ
voicing	တိ	ကျ
voicing	ကြိမ်	ကြိမ်
voicing	စူး	စမ်း
voicing	မိ	တဲ့
voicing	ဖြစ်	သော
schwa	တိုက်	မ
voicing	ဖွဲ့	စည်း
voicing	က	ပါ
voicing	များ	ကြောင့်
voicing	ရား	တ
voicing	ဝယ်	ပြီး
voicing	အူး	ခေါင်း
voicing	များ	သာ
voicing	ဇာတ်	ကား
voicing	လို	စ
voicing	အ	တိုး
voicing	မျိုး	ဆက်
voicing	တည်း	ပဲ
voicing	ရှိ	ပေ
voicing	ဗျား	က
schwa	လွတ်	မ
voicing	ရှာ	ကြ
voicing	ထိုး	ပေး
voicing	လိုက်	သော
voicing	လို	သော
voicing	သူ	ပါ
voicing	ရေ	စက်
schwa	ကဲ့	သ
voicing	သွား	ပေး
voicing	စု	ပြီး
voicing	ချို့	သော
voicing	ပ	တေ့
voicing	ချင်	သည်
voicing	ဒီ	ကျွန်း
voicing	ကြံ	ပေး
voicing	ကြာ	ပြီ
voicing	စား	တတ်
voicing	ခဲ့	ပေ
voicing	သီး	သန့်
voicing	ထား	သေး
voicing	ပျက်	တွေ
voicing	ဒီ	ကြား
voicing	မင်း	ဆီ
voicing	ကား	သ
voicing	ရုတ်	ပြည်
voicing	တ	ကူ
voicing	စာ	က
voicing	ရွက်	တွေ
schwa	တွေး	မ
schwa	ထ	မ
voicing	ပျော	သီး
voicing	ဆုံး	သော
voicing	ပုံ	တစ်
voicing	ထောင်	စု
voicing	ဌေး	ကြီး
voicing	ငါး	ပါး"""
    }
}
