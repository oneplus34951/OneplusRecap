package com.me.recap

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.util.zip.ZipInputStream

/**
 * F5-Myanmar-TTS zero-shot voice clone engine (ONNX, fp32 io).
 * Pack: F5_Preprocess.onnx, F5_Transformer.onnx (int8), F5_Decode.onnx,
 * vocab.txt — downloaded from the f5-pack-v1 GitHub Release.
 */
object F5Engine {

    const val PACK_URL =
        "https://github.com/oneplus34951/OneplusRecap/releases/download/f5-pack-v3/f5_model_pack.zip"

    private val REQUIRED = listOf(
        "F5_Preprocess.onnx", "F5_Transformer.onnx", "F5_Decode.onnx", "vocab.txt"
    )
    private const val MAX_ZIP_BYTES = 1200L * 1024 * 1024
    private const val STEPS = 6
    private const val HOP = 256
    const val RATE = 24000

    @Volatile
    var cancelled = false

    class Cancelled : Exception("cancelled")

    fun isInstalled(dir: File) = REQUIRED.all { File(dir, it).length() > 0 }

    fun downloadAndInstall(filesDir: File, dir: File, progress: (Long, Long) -> Unit) {
        val tmpZip = File(filesDir, "f5_model_pack.zip.part")
        val staging = File(filesDir, "f5_staging")
        try {
            download(tmpZip, progress)
            staging.deleteRecursively()
            staging.mkdirs()
            unzip(tmpZip, staging)
            for (name in REQUIRED) {
                require(File(staging, name).length() > 0) { "F5 pack မှာ $name မပါပါ" }
            }
            dir.mkdirs()
            for (name in REQUIRED) {
                File(staging, name).copyTo(File(dir, name), overwrite = true)
            }
        } finally {
            tmpZip.delete()
            staging.deleteRecursively()
        }
    }

    private fun download(out: File, progress: (Long, Long) -> Unit) {
        var url = URL(PACK_URL)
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
                    throw IllegalStateException(
                        "F5 pack download မရပါ (HTTP $code) — GitHub Actions မှာ " +
                            "Export F5 pack workflow run ပြီးပြီလား စစ်ပါ"
                    )
                }
                val total = conn.contentLengthLong
                var downloaded = 0L
                conn.inputStream.buffered().use { input ->
                    out.outputStream().buffered().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            downloaded += n
                            if (downloaded > MAX_ZIP_BYTES) {
                                throw IllegalStateException("F5 pack အရမ်းကြီးနေပါတယ်")
                            }
                            output.write(buf, 0, n)
                            progress(downloaded, total)
                        }
                    }
                }
                if (total > 0 && downloaded != total) {
                    throw IllegalStateException("Download မပြည့်ပါ ($downloaded / $total bytes)")
                }
                return
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun unzip(zip: File, staging: File) {
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                val name = File(entry.name).name
                if (!entry.isDirectory && name in REQUIRED) {
                    File(staging, name).outputStream().buffered().use { zin.copyTo(it) }
                }
                zin.closeEntry()
                entry = zin.nextEntry
            }
        }
    }

    /**
     * Synthesize [genText] in the voice of [refSamples] (24 kHz mono float,
     * transcript [refText]). Writes 24 kHz wav to [out].
     * Returns elapsed seconds. [progress] gets (step, STEPS).
     */
    fun synthesize(
        dir: File,
        refSamples: FloatArray,
        refText: String,
        genText: String,
        out: File,
        progress: (Int, Int) -> Unit
    ): Double {
        val started = System.nanoTime()
        Session(dir).use { session ->
            writeWav(out, session.generate(refSamples, refText, genText, progress = progress))
        }
        return (System.nanoTime() - started) / 1e9
    }

    /** Read a 24 kHz mono 16-bit wav (the saved F5 reference). */
    fun readRefWav(file: File): FloatArray {
        val bytes = file.readBytes()
        val n = (bytes.size - 44) / 2
        val ref = FloatArray(n)
        for (i in 0 until n) {
            val lo = bytes[44 + i * 2].toInt() and 0xFF
            val hi = bytes[44 + i * 2 + 1].toInt()
            ref[i] = ((hi shl 8) or lo) / 32768f
        }
        return ref
    }

    /**
     * Generate narration for [segs] on their timeline (24 kHz wav).
     * Finished segments are cached in [cacheDir] keyed by text + reference
     * identity, so an interrupted run resumes where it stopped.
     * [progress] gets (segmentIndex, segmentCount).
     */
    fun synthesizeTimeline(
        dir: File,
        cacheDir: File,
        refSamples: FloatArray,
        refText: String,
        refKey: String,
        segs: List<Seg>,
        out: File,
        progress: (Int, Int) -> Unit
    ): List<Seg> {
        require(segs.isNotEmpty()) { "အပိုင်း မရှိပါ" }
        cacheDir.mkdirs()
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
                // ဆက်တိုက် segment တွေကို အပိုင်းကြီးပေါင်းထုတ်သည် (reference ထပ်တွက်တာ လျော့ပြီး မြန်သည်)
                val chunks = ArrayList<List<Seg>>()
                var cur = ArrayList<Seg>()
                var curSlot = 0.0
                for (seg in segs) {
                    val slot = maxOf(seg.end - seg.start, 0.0)
                    if (cur.isNotEmpty() && (curSlot + slot > 12.0 || cur.size >= 3 || seg.start - cur.last().end > 1.5)) {
                        chunks.add(cur); cur = ArrayList(); curSlot = 0.0
                    }
                    cur.add(seg); curSlot += slot
                }
                if (cur.isNotEmpty()) chunks.add(cur)
                var doneSegs = 0
                for (chunk in chunks) {
                    if (cancelled) throw Cancelled()
                    doneSegs += chunk.size
                    progress(doneSegs, segs.size)
                    val slot = chunk.sumOf { maxOf(it.end - it.start, 0.0) }
                    val chunkText = chunk.joinToString(" ") { it.text.trim() }
                    val key = java.security.MessageDigest.getInstance("SHA-256")
                        .digest("$refKey\nchunk6\n$slot\n$chunkText".toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
                    val cacheFile = File(cacheDir, "$key.wav")
                    val samples = if (cacheFile.length() > 44) {
                        readRefWav(cacheFile)
                    } else {
                        val generated = session.generate(
                            refSamples, refText, chunkText,
                            targetSeconds = if (slot > 0) slot * 0.95 else null
                        ) { _, _ -> }
                        writeWav(cacheFile, generated)
                        generated
                    }
                    // Split the chunk audio back into its segments (by text
                    // length, snapped to the quietest nearby point) and
                    // place each at its EXACT segment start, fitted inside
                    // its slot so no segment pushes the next one late.
                    val totalChars = chunk.sumOf { maxOf(it.text.trim().length, 1) }.toDouble()
                    var cut = 0
                    var accChars = 0.0
                    for ((ci, seg) in chunk.withIndex()) {
                        accChars += maxOf(seg.text.trim().length, 1)
                        val pieceEnd = if (ci == chunk.size - 1) samples.size else {
                            val ideal = (samples.size * accChars / totalChars).toInt()
                                .coerceIn(cut, samples.size)
                            // snap to quietest 20ms window within +/-0.4s
                            var best = ideal
                            var bestEnergy = Double.MAX_VALUE
                            val win = RATE / 50
                            var probe = maxOf(cut, ideal - RATE * 2 / 5)
                            val probeEnd = minOf(samples.size - win, ideal + RATE * 2 / 5)
                            while (probe <= probeEnd) {
                                var e = 0.0
                                var k = probe
                                while (k < probe + win) { e += kotlin.math.abs(samples[k]); k += 24 }
                                if (e < bestEnergy) { bestEnergy = e; best = probe + win / 2 }
                                probe += RATE / 100
                            }
                            best.coerceIn(cut, samples.size)
                        }
                        val piece = samples.copyOfRange(cut, pieceEnd)
                        cut = pieceEnd
                        val segIdx = doneSegs - chunk.size + ci
                        val limitSec = if (segIdx + 1 < segs.size) segs[segIdx + 1].start - seg.start
                            else seg.end - seg.start
                        val fitted = TimelineFit.fit(piece, (limitSec * RATE).toInt(), RATE)
                        val begin = (seg.start * RATE).toLong()
                        f.seek(44 + written * 2)
                        if (begin > written) silence(begin - written) else f.seek(44 + begin * 2)
                        written = begin
                        pcm(fitted)
                        spans.add(Seg(begin.toDouble() / RATE, written.toDouble() / RATE, seg.text))
                    }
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

    /** One loaded F5 model, reused across segments. */
    class Session(dir: File) : AutoCloseable {
        private val vocab = HashMap<String, Int>()
        private val env = OrtEnvironment.getEnvironment()
        private val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        private val pre = env.createSession(File(dir, "F5_Preprocess.onnx").absolutePath, opts)
        private val tra = env.createSession(File(dir, "F5_Transformer.onnx").absolutePath, opts)
        private val dec = env.createSession(File(dir, "F5_Decode.onnx").absolutePath, opts)

        init {
            File(dir, "vocab.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEachIndexed { i, line -> vocab[line] = i }
            }
        }

        fun generate(
            refSamples: FloatArray,
            refText: String,
            genText: String,
            targetSeconds: Double? = null,
            progress: (Int, Int) -> Unit
        ): FloatArray {
            val ref = if (refText.endsWith(" ")) refText else "$refText "
            val ids = (ref + genText).map { vocab[it.toString()] ?: 0 }.toIntArray()
            val refFrames = refSamples.size / HOP
            val refBytes = ref.toByteArray(Charsets.UTF_8).size.coerceAtLeast(1)
            val genBytes = genText.toByteArray(Charsets.UTF_8).size
            // With a timeline slot, fit the speech into the slot; otherwise
            // estimate from the reference speaking rate.
            val natural = refFrames + (refFrames.toDouble() / refBytes * genBytes).toInt()
            val duration = if (targetSeconds != null) {
                // Fit into the slot, but never stretch short text to fill it:
                // stretched speech sounds slow and child-like.
                minOf(natural, refFrames + (targetSeconds * RATE / HOP).toInt())
            } else {
                natural
            }
            val preOut = pre.run(
                mapOf(
                    "audio" to OnnxTensor.createTensor(
                        env, FloatBuffer.wrap(refSamples),
                        longArrayOf(1, 1, refSamples.size.toLong())
                    ),
                    "text_ids" to OnnxTensor.createTensor(
                        env, IntBuffer.wrap(ids), longArrayOf(1, ids.size.toLong())
                    ),
                    "max_duration" to OnnxTensor.createTensor(
                        env, LongBuffer.wrap(longArrayOf(duration.toLong())), longArrayOf(1)
                    )
                )
            )
            val parts = HashMap<String, OnnxTensor>()
            pre.outputNames.forEachIndexed { i, name -> parts[name] = preOut[i] as OnnxTensor }
            var noise = parts.getValue("noise")
            for (step in 0 until STEPS) {
                if (cancelled) throw Cancelled()
                progress(step + 1, STEPS)
                val traOut = tra.run(
                    mapOf(
                        "noise" to noise,
                        "rope_cos" to parts.getValue("rope_cos"),
                        "rope_sin" to parts.getValue("rope_sin"),
                        "cat_mel_text" to parts.getValue("cat_mel_text"),
                        "cat_mel_text_drop" to parts.getValue("cat_mel_text_drop"),
                        "time_step" to OnnxTensor.createTensor(
                            env, IntBuffer.wrap(intArrayOf(step)), longArrayOf(1)
                        )
                    )
                )
                noise = traOut[0] as OnnxTensor
            }
            val decOut = dec.run(
                mapOf(
                    "denoised" to noise,
                    "ref_signal_len" to parts.getValue("ref_signal_len"),
                    "rms_scale" to parts.getValue("rms_scale"),
                    "ref_mel_tail" to parts.getValue("ref_mel_tail")
                )
            )
            val buf = (decOut[0] as OnnxTensor).floatBuffer
            val samples = FloatArray(buf.remaining())
            buf.get(samples)
            return samples
        }

        override fun close() {
            pre.close(); tra.close(); dec.close(); opts.close()
        }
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
}
