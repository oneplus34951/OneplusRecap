package com.me.recap

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Downloads and installs the voice-clone model pack (tts_model_pack.zip)
 * from the project's GitHub Release.
 *
 * The pack contains only model files (text_part / decoder_step / vocoder /
 * ref_encoder ONNX, symbols.txt, manifest.json). The user's cloned voice
 * profile lives outside the model directory and is never touched here.
 */
object ModelPack {

    const val PACK_URL =
        "https://github.com/oneplus34951/OneplusRecap/releases/download/model-pack-v1/tts_model_pack.zip"

    private val REQUIRED = listOf(
        "text_part.onnx", "decoder_step.onnx", "vocoder.onnx",
        "ref_encoder.onnx", "symbols.txt", "manifest.json"
    )

    // Sanity limits so a wrong/corrupt download cannot fill the phone.
    private const val MAX_ZIP_BYTES = 600L * 1024 * 1024
    private const val MAX_UNZIPPED_BYTES = 900L * 1024 * 1024

    /**
     * Download the pack, verify it against manifest.json (sha256 + size per
     * file), then install it into [modelDir].
     *
     * [progress] is called on the calling (worker) thread with
     * (downloadedBytes, totalBytes); totalBytes is -1 when unknown.
     * Throws IllegalStateException with a readable message on any failure;
     * the previously installed model is left untouched in that case.
     */
    fun downloadAndInstall(
        filesDir: File,
        modelDir: File,
        progress: (Long, Long) -> Unit
    ) {
        val tmpZip = File(filesDir, "tts_model_pack.zip.part")
        val staging = File(filesDir, "model_staging")
        try {
            download(PACK_URL, tmpZip, progress)
            staging.deleteRecursively()
            staging.mkdirs()
            unzip(tmpZip, staging)
            verify(staging)
            modelDir.mkdirs()
            for (name in REQUIRED) {
                File(staging, name).copyTo(File(modelDir, name), overwrite = true)
            }
        } finally {
            tmpZip.delete()
            staging.deleteRecursively()
        }
    }

    private fun download(urlText: String, out: File, progress: (Long, Long) -> Unit) {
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
                        ?: throw IllegalStateException("download redirect မရှိပါ / redirect without location")
                    if (++redirects > 5) {
                        throw IllegalStateException("download redirect များလွန်းပါတယ် / too many redirects")
                    }
                    url = URL(url, location)
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IllegalStateException(
                        "Model pack download မရပါ (HTTP $code) — GitHub Release မှာ " +
                            "model-pack-v1 ရှိမရှိ စစ်ပါ / model pack download failed (HTTP $code)"
                    )
                }
                val total = conn.contentLengthLong
                if (total > MAX_ZIP_BYTES) {
                    throw IllegalStateException("Model pack အရမ်းကြီးနေပါတယ် / model pack too large")
                }
                var downloaded = 0L
                conn.inputStream.buffered().use { input ->
                    out.outputStream().buffered().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            downloaded += n
                            if (downloaded > MAX_ZIP_BYTES) {
                                throw IllegalStateException("Model pack အရမ်းကြီးနေပါတယ် / model pack too large")
                            }
                            output.write(buf, 0, n)
                            progress(downloaded, total)
                        }
                    }
                }
                if (total > 0 && downloaded != total) {
                    throw IllegalStateException(
                        "Download မပြည့်ပါ ($downloaded / $total bytes) / incomplete download"
                    )
                }
                return
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun unzip(zip: File, staging: File) {
        val stagingPath = staging.canonicalPath
        var totalOut = 0L
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val entry = z.nextEntry ?: break
                if (entry.isDirectory) continue
                // Only flat, known file names; anything else is ignored.
                val name = File(entry.name).name
                if (name !in REQUIRED) continue
                val target = File(staging, name)
                check(target.canonicalPath.startsWith(stagingPath + File.separator)) {
                    "zip လမ်းကြောင်း မမှန်ပါ / unsafe zip entry"
                }
                target.outputStream().buffered().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = z.read(buf)
                        if (n < 0) break
                        totalOut += n
                        check(totalOut <= MAX_UNZIPPED_BYTES) {
                            "Model pack အရမ်းကြီးနေပါတယ် / model pack too large"
                        }
                        output.write(buf, 0, n)
                    }
                }
            }
        }
    }

    private fun verify(staging: File) {
        for (name in REQUIRED) {
            check(File(staging, name).length() > 0) {
                "Model pack ထဲမှာ $name မပါပါ / $name missing from model pack"
            }
        }
        val manifest = JSONObject(File(staging, "manifest.json").readText())
        val files = manifest.optJSONObject("files")
            ?: throw IllegalStateException("manifest.json မမှန်ပါ / bad manifest.json")
        for (name in REQUIRED) {
            if (name == "manifest.json") continue
            val info = files.optJSONObject(name)
                ?: throw IllegalStateException("manifest ထဲမှာ $name မပါပါ / $name missing from manifest")
            val f = File(staging, name)
            val expectedSize = info.optLong("size", -1)
            check(expectedSize < 0 || expectedSize == f.length()) {
                "$name အရွယ်အစား မမှန်ပါ / $name size mismatch"
            }
            val expectedHash = info.optString("sha256")
            check(expectedHash.isNotEmpty() && expectedHash.equals(sha256(f), ignoreCase = true)) {
                "$name စစ်ဆေးမှု မအောင်မြင်ပါ (sha256) / $name checksum mismatch"
            }
        }
    }

    private fun sha256(f: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
