package com.me.recap

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.OpenableColumns
import android.media.MediaPlayer
import android.net.Uri
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONArray
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var videoInfo: TextView
    private lateinit var status: TextView
    private lateinit var input: EditText
    private var engine: TtsEngine? = null
    private var player: MediaPlayer? = null
    private val worker = Executors.newSingleThreadExecutor()
    private var busy = false
    private val pickCode = 1001
    private val modelCode = 1002
    private val saveCode = 1003
    private val saveVideoCode = 1004
    private val saveSrtCode = 1005
    private var videoUri: Uri? = null
    private var speed = 1.0
    private var voiceSpeed = 1.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }

        videoInfo = TextView(this).apply {
            text = "ဗီဒီယို မရွေးရသေးပါ"
            textSize = 16f
        }
        val pickBtn = Button(this).apply {
            text = "ဗီဒီယိုရွေးမယ်"
            setOnClickListener { pickVideo() }
        }
        input = EditText(this).apply {
            hint = "Gemini ပေးတဲ့ JSON ကို ဒီမှာ paste လုပ်ပါ"
            minLines = 6
            gravity = Gravity.TOP
        }
        val parseBtn = Button(this).apply {
            text = "JSON စစ်မယ်"
            setOnClickListener { parseJson() }
        }
        val modelBtn = Button(this).apply {
            text = "Model zip ရွေးမယ်"
            setOnClickListener { pickModel() }
        }
        val speedLabel = TextView(this).apply {
            text = "မြန်နှုန်း 1.0x"
            textSize = 16f
        }
        val speedBar = SeekBar(this).apply {
            max = 20
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
                    speed = 1.0 + p * 0.1
                    speedLabel.text = "မြန်နှုန်း ${Math.round(speed * 10) / 10.0}x"
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}

                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        val voiceLabel = TextView(this).apply {
            text = "အသံမြန်နှုန်း 1.0x"
            textSize = 16f
        }
        val voiceBar = SeekBar(this).apply {
            max = 10
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
                    voiceSpeed = 1.0 + p * 0.1
                    voiceLabel.text = "အသံမြန်နှုန်း ${Math.round(voiceSpeed * 10) / 10.0}x"
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}

                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        val speakBtn = Button(this).apply {
            text = "ကိုယ့်အသံနဲ့ ဖတ်မယ်"
            setOnClickListener { speak() }
        }
        val srtBtn = Button(this).apply {
            text = "စာတန်း (SRT) သိမ်းမယ်"
            setOnClickListener { saveSrt() }
        }
        val listenBtn = Button(this).apply {
            text = "နားထောင်မယ် / ရပ်မယ်"
            setOnClickListener { togglePlay() }
        }
        val saveBtn = Button(this).apply {
            text = "အသံဖိုင် သိမ်းမယ်"
            setOnClickListener { saveAudio() }
        }
        val mergeBtn = Button(this).apply {
            text = "ဗီဒီယိုနဲ့ ပေါင်းမယ်"
            setOnClickListener { mergeVideo() }
        }
        status = TextView(this).apply {
            text = "Model စစ်နေသည်..."
            textSize = 15f
        }

        layout.addView(videoInfo)
        layout.addView(pickBtn)
        layout.addView(input)
        layout.addView(parseBtn)
        layout.addView(modelBtn)
        layout.addView(speedLabel)
        layout.addView(speedBar)
        layout.addView(voiceLabel)
        layout.addView(voiceBar)
        layout.addView(speakBtn)
        layout.addView(listenBtn)
        layout.addView(saveBtn)
        layout.addView(srtBtn)
        layout.addView(mergeBtn)
        layout.addView(status)

        val scroll = ScrollView(this)
        scroll.addView(layout)
        setContentView(scroll)

        if (TtsEngine.isInstalled(modelDir())) {
            status.text = "Model ရှိပြီးသားပါ ✅"
        } else {
            status.text = "tts_onnx.zip ကို အရင်ရွေးပါ"
        }
    }

    private fun modelDir() = File(filesDir, "model")

    private fun audioFile() = File(filesDir, "voice.wav")

    private fun runJob(startText: String, job: () -> String) {
        if (busy) return
        busy = true
        status.text = startText
        worker.execute {
            val result = try {
                job()
            } catch (e: Throwable) {
                "မအောင်မြင်ပါ ❌\n${e.javaClass.simpleName}: ${e.message}"
            }
            runOnUiThread {
                busy = false
                status.text = result
            }
        }
    }

    private fun pickModel() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, modelCode)
    }

    private fun speak() {
        if (!TtsEngine.isInstalled(modelDir())) {
            status.text = "tts_onnx.zip ကို အရင်ရွေးပါ"
            return
        }
        stopPlayer()
        val text = textToRead()
        val now = speed
        val voice = voiceSpeed
        val segs = segments()?.map { Seg(it.start / now, it.end / now, it.text) }
        runJob("အသံထုတ်နေသည်...") {
            val e = engine ?: TtsEngine(modelDir()).also { engine = it }
            val began = System.currentTimeMillis()
            val progress = { i: Int, n: Int ->
                runOnUiThread { status.text = "အသံထုတ်နေသည်... $i/$n" }
            }
            if (segs != null) {
                val spans = e.synthesizeTimeline(segs, audioFile(), voice, progress)
                File(filesDir, "recap.srt").writeText(toSrt(spans))
                getSharedPreferences("recap", 0).edit().putFloat("speed", now.toFloat()).apply()
            } else {
                File(filesDir, "recap.srt").delete()
                e.synthesize(text, audioFile(), voice, progress)
                getSharedPreferences("recap", 0).edit().putFloat("speed", 1f).apply()
            }
            "ပြီးပါပြီ ✅ (${(System.currentTimeMillis() - began) / 1000} စက္ကန့်)"
        }
    }

    private fun segments(): List<Seg>? = try {
        val arr = JSONArray(cleanInput())
        List(arr.length()) {
            val o = arr.getJSONObject(it)
            Seg(o.getDouble("start"), o.getDouble("end"), o.getString("text"))
        }.takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        null
    }

    private fun textToRead(): String {
        val raw = cleanInput()
        if (raw.isEmpty()) return "မင်္ဂလာပါ။ ဒါက စမ်းသပ်ချက်ပါ။"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).joinToString("\n") { arr.getJSONObject(it).getString("text") }
        } catch (e: Exception) {
            raw
        }
    }

    private fun cleanInput() = input.text.toString().trim()
        .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

    private fun stopPlayer() {
        player?.release()
        player = null
    }

    private fun togglePlay() {
        if (player?.isPlaying == true) {
            stopPlayer()
            status.text = "ရပ်လိုက်ပါပြီ"
            return
        }
        if (busy || !audioFile().exists()) {
            status.text = "အသံ အရင်ထုတ်ပါ"
            return
        }
        play()
    }

    private fun play() {
        stopPlayer()
        player = MediaPlayer().apply {
            setDataSource(audioFile().absolutePath)
            prepare()
            setOnCompletionListener { stopPlayer() }
            start()
        }
    }

    private fun saveAudio() {
        if (busy || !audioFile().exists()) {
            status.text = "အသံ အရင်ထုတ်ပါ"
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/wav"
            putExtra(Intent.EXTRA_TITLE, "recap_voice.wav")
        }
        startActivityForResult(intent, saveCode)
    }

    private fun srtTime(sec: Double): String {
        val ms = Math.round(sec * 1000)
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000)
    }

    private fun toSrt(spans: List<Seg>): String {
        val sb = StringBuilder()
        spans.forEachIndexed { i, s ->
            sb.append(i + 1).append('\n')
            sb.append(srtTime(s.start)).append(" --> ").append(srtTime(s.end)).append('\n')
            sb.append(s.text.trim()).append("\n\n")
        }
        return sb.toString()
    }

    private fun saveSrt() {
        if (busy || !File(filesDir, "recap.srt").exists()) {
            status.text = "JSON နဲ့ အသံ အရင်ထုတ်ပါ"
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/x-subrip"
            putExtra(Intent.EXTRA_TITLE, "recap.srt")
        }
        startActivityForResult(intent, saveSrtCode)
    }

    private fun mergeVideo() {
        val uri = videoUri
        if (uri == null) {
            status.text = "ဗီဒီယို အရင်ရွေးပါ"
            return
        }
        if (busy || !audioFile().exists()) {
            status.text = "အသံ အရင်ထုတ်ပါ"
            return
        }
        stopPlayer()
        runJob("ဗီဒီယိုနဲ့ ပေါင်းနေသည်...") {
            val out = File(filesDir, "recap.mp4")
            out.delete()
            val used = getSharedPreferences("recap", 0).getFloat("speed", 1f).toDouble()
            VideoMerger.merge(this, uri, audioFile(), out, used)
            runOnUiThread { askSaveVideo() }
            "ပေါင်းပြီးပါပြီ ✅ ${out.length() / 1024 / 1024} MB\nသိမ်းမယ့်နေရာ ရွေးပါ"
        }
    }

    private fun askSaveVideo() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/mp4"
            putExtra(Intent.EXTRA_TITLE, "recap.mp4")
        }
        startActivityForResult(intent, saveVideoCode)
    }

    private fun parseJson() {
        val raw = cleanInput()
        try {
            val arr = JSONArray(raw)
            val sb = StringBuilder("အပိုင်း ${arr.length()} ခု\n")
            for (i in 0 until minOf(arr.length(), 3)) {
                val o = arr.getJSONObject(i)
                sb.append("${o.getDouble("start")}-${o.getDouble("end")}: ${o.getString("text")}\n")
            }
            status.text = sb.toString()
        } catch (e: Exception) {
            status.text = "JSON မမှန်ပါ: ${e.message}"
        }
    }

    private fun pickVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
        }
        startActivityForResult(intent, pickCode)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == modelCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runJob("Model ထည့်နေသည်...") {
                engine?.close()
                engine = null
                contentResolver.openInputStream(uri)!!.use { TtsEngine.install(it, modelDir()) }
                "Model ထည့်ပြီးပါပြီ ✅"
            }
        }
        if (requestCode == saveSrtCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runJob("စာတန်း သိမ်းနေသည်...") {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    File(filesDir, "recap.srt").inputStream().use { it.copyTo(out) }
                }
                "စာတန်း သိမ်းပြီးပါပြီ ✅"
            }
        }
        if (requestCode == saveVideoCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runJob("ဗီဒီယို သိမ်းနေသည်...") {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    File(filesDir, "recap.mp4").inputStream().use { it.copyTo(out) }
                }
                "ဗီဒီယို သိမ်းပြီးပါပြီ ✅"
            }
        }
        if (requestCode == saveCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runJob("သိမ်းနေသည်...") {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    audioFile().inputStream().use { it.copyTo(out) }
                }
                "သိမ်းပြီးပါပြီ ✅"
            }
        }
        if (requestCode == pickCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            videoUri = uri
            var name = "unknown"
            var size = 0L
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (n >= 0) name = c.getString(n)
                    if (s >= 0) size = c.getLong(s)
                }
            }
            videoInfo.text = "$name\n${size / 1024 / 1024} MB"
        }
    }

    override fun onDestroy() {
        player?.release()
        worker.execute { engine?.close() }
        worker.shutdown()
        super.onDestroy()
    }
}
