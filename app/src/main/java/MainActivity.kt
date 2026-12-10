package com.me.recap

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.HorizontalScrollView
import android.widget.Spinner
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import org.json.JSONObject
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
    private val fontCode = 1006
    private val style = SubStyle()
    private lateinit var preview: SubPreview
    private lateinit var fontSpinner: Spinner
    private var fontNames: List<String> = emptyList()
    private var vidW = 0
    private var vidH = 0
    private var transformer: Transformer? = null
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
        loadStyle()
        buildSubtitleUi(layout)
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
                val js = JSONArray()
                spans.forEach { js.put(JSONObject().put("s", it.start).put("e", it.end).put("t", it.text)) }
                File(filesDir, "recap_spans.json").writeText(js.toString())
                getSharedPreferences("recap", 0).edit().putFloat("speed", now.toFloat()).apply()
            } else {
                File(filesDir, "recap.srt").delete()
                File(filesDir, "recap_spans.json").delete()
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

    // ---------- subtitle burn-in ----------

    private val prefs get() = getSharedPreferences("recap", 0)

    private fun fontsDir() = File(filesDir, "fonts").also { it.mkdirs() }

    private fun loadStyle() {
        val p = prefs
        style.textColor = p.getInt("sub_text", Color.WHITE)
        style.bgColor = p.getInt("sub_bg", Color.BLACK)
        style.bgAlpha = p.getInt("sub_alpha", 178)
        style.sizeFrac = p.getFloat("sub_size", 0.052f)
        style.cx = p.getFloat("sub_cx", 0.5f)
        style.cy = p.getFloat("sub_cy", 0.85f)
        style.typeface = loadFont(p.getString("sub_font", "") ?: "")
    }

    private fun saveStyle() {
        prefs.edit()
            .putInt("sub_text", style.textColor)
            .putInt("sub_bg", style.bgColor)
            .putInt("sub_alpha", style.bgAlpha)
            .putFloat("sub_size", style.sizeFrac)
            .putFloat("sub_cx", style.cx)
            .putFloat("sub_cy", style.cy)
            .apply()
    }

    private fun loadFont(name: String): Typeface? {
        if (name.isEmpty()) return null
        return try {
            val f = File(fontsDir(), name)
            if (f.exists()) Typeface.createFromFile(f) else null
        } catch (e: Throwable) {
            null
        }
    }

    private fun refreshFonts(select: String) {
        fontNames = (fontsDir().listFiles()?.map { it.name } ?: emptyList()).sorted()
        val items = listOf("ဖုန်းရဲ့ ပုံမှန်ဖောင့်") + fontNames
        fontSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        val idx = fontNames.indexOf(select)
        fontSpinner.setSelection(if (idx >= 0) idx + 1 else 0)
    }

    private fun addFont(uri: Uri) {
        if (fontNames.size >= 10) {
            status.text = "ဖောင့် ၁၀ ခု ပြည့်နေပါပြီ။ တစ်ခု အရင်ဖျက်ပါ"
            return
        }
        var name = "font.ttf"
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (n >= 0) name = c.getString(n)
            }
        }
        name = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (!name.endsWith(".ttf", true) && !name.endsWith(".otf", true)) name += ".ttf"
        try {
            val dest = File(fontsDir(), name)
            contentResolver.openInputStream(uri)!!.use { i -> dest.outputStream().use { i.copyTo(it) } }
            Typeface.createFromFile(dest)
            prefs.edit().putString("sub_font", name).apply()
            style.typeface = loadFont(name)
            refreshFonts(name)
            preview.invalidate()
            status.text = "ဖောင့် ထည့်ပြီးပါပြီ ✅ $name"
        } catch (e: Throwable) {
            File(fontsDir(), name).delete()
            status.text = "ဒီဖိုင်ကို ဖောင့်အဖြစ် မဖတ်နိုင်ပါ ❌ (.ttf / .otf ကိုပဲ ရွေးပါ)"
        }
    }

    private fun swatchRow(colors: List<Int>, current: () -> Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val views = ArrayList<View>()
        fun paint() {
            views.forEachIndexed { i, v ->
                val sel = colors[i] == current()
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colors[i])
                    setStroke(if (sel) 8 else 2, if (sel) Color.parseColor("#FF9800") else Color.GRAY)
                }
            }
        }
        colors.forEach { col ->
            val v = View(this)
            val lp = LinearLayout.LayoutParams(96, 96).apply { setMargins(8, 8, 8, 8) }
            v.layoutParams = lp
            v.setOnClickListener {
                onPick(col)
                paint()
                preview.invalidate()
                saveStyle()
            }
            views.add(v)
            row.addView(v)
        }
        paint()
        return HorizontalScrollView(this).apply { addView(row) }
    }

    private fun label(s: String) = TextView(this).apply {
        text = s
        textSize = 16f
        setPadding(0, 24, 0, 0)
    }

    private fun buildSubtitleUi(layout: LinearLayout) {
        layout.addView(label("──── စာတန်း (ဗီဒီယိုပုံထဲ ထည့်မယ်) ────"))
        preview = SubPreview(this, style).apply {
            onDrop = { saveStyle() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = 16
            }
        }
        layout.addView(preview)
        layout.addView(TextView(this).apply {
            text = "☝ စာတန်းကို လက်နဲ့ ဆွဲရွှေ့ပါ"
            gravity = Gravity.CENTER
        })

        layout.addView(label("ဖောင့်"))
        fontSpinner = Spinner(this)
        layout.addView(fontSpinner)
        val fontRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fontRow.addView(Button(this).apply {
            text = "ဖောင့်ထည့်မယ်"
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(i, fontCode)
            }
        })
        fontRow.addView(Button(this).apply {
            text = "ဖောင့်ဖျက်မယ်"
            setOnClickListener {
                val pos = fontSpinner.selectedItemPosition
                if (pos > 0) {
                    File(fontsDir(), fontNames[pos - 1]).delete()
                    prefs.edit().putString("sub_font", "").apply()
                    style.typeface = null
                    refreshFonts("")
                    preview.invalidate()
                }
            }
        })
        layout.addView(fontRow)
        refreshFonts(prefs.getString("sub_font", "") ?: "")
        fontSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val name = if (pos > 0) fontNames[pos - 1] else ""
                style.typeface = loadFont(name)
                prefs.edit().putString("sub_font", name).apply()
                preview.invalidate()
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val textColors = listOf(
            Color.WHITE, Color.BLACK, Color.YELLOW, Color.RED, Color.BLUE,
            Color.rgb(255, 105, 180), Color.rgb(128, 0, 128), Color.GREEN,
            Color.rgb(255, 152, 0), Color.CYAN
        )
        layout.addView(label("စာလုံးအရောင်"))
        layout.addView(swatchRow(textColors, { style.textColor }) { style.textColor = it })

        val bgColors = listOf(
            Color.WHITE, Color.BLACK, Color.RED, Color.BLUE, Color.YELLOW,
            Color.rgb(255, 105, 180), Color.rgb(128, 0, 128)
        )
        layout.addView(label("နောက်ခံအရောင်"))
        layout.addView(swatchRow(bgColors, { style.bgColor }) { style.bgColor = it })

        val alphaLabel = label("နောက်ခံ အလင်းပိတ်မှု ${style.bgAlpha * 100 / 255}%")
        layout.addView(alphaLabel)
        layout.addView(SeekBar(this).apply {
            max = 100
            progress = style.bgAlpha * 100 / 255
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
                    style.bgAlpha = p * 255 / 100
                    alphaLabel.text = "နောက်ခံ အလင်းပိတ်မှု $p%"
                    preview.invalidate()
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}

                override fun onStopTrackingTouch(bar: SeekBar?) {
                    saveStyle()
                }
            })
        })

        val sizeLabel = label("စာလုံးအရွယ် ${Math.round(style.sizeFrac * 1000)}")
        layout.addView(sizeLabel)
        layout.addView(SeekBar(this).apply {
            max = 100
            progress = ((style.sizeFrac - 0.02f) / 0.0008f).toInt().coerceIn(0, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
                    style.sizeFrac = 0.02f + p * 0.0008f
                    sizeLabel.text = "စာလုံးအရွယ် ${Math.round(style.sizeFrac * 1000)}"
                    preview.invalidate()
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}

                override fun onStopTrackingTouch(bar: SeekBar?) {
                    saveStyle()
                }
            })
        })

        layout.addView(Button(this).apply {
            text = "စာတန်းပါ ဗီဒီယို ထုတ်မယ်"
            setOnClickListener { burnVideo() }
        })
    }

    private fun loadVideoFrame(uri: Uri, first: String?) {
        try {
            val r = MediaMetadataRetriever()
            r.setDataSource(this, uri)
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) {
                val x = w
                w = h
                h = x
            }
            var f = r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(0)
            r.release()
            if (f != null && f.width > 720) {
                f = Bitmap.createScaledBitmap(f, 720, f.height * 720 / f.width, true)
            }
            runOnUiThread {
                vidW = w
                vidH = h
                preview.frame = f
                if (first != null) preview.sample = first
            }
        } catch (e: Throwable) {
            runOnUiThread { status.text = "ဗီဒီယိုပုံ မဖတ်နိုင်ပါ: ${e.message}" }
        }
    }

    private fun burnVideo() {
        val uri = videoUri
        if (uri == null) {
            status.text = "ဗီဒီယို အရင်ရွေးပါ"
            return
        }
        val spansFile = File(filesDir, "recap_spans.json")
        if (busy || !audioFile().exists() || !spansFile.exists()) {
            status.text = "JSON ထည့်ပြီး ကိုယ့်အသံနဲ့ ဖတ်တာ အရင်လုပ်ပါ"
            return
        }
        if (vidW <= 0 || vidH <= 0) {
            status.text = "ဗီဒီယိုအချက်အလက် မဖတ်ရသေးပါ။ ခဏစောင့်ပြီး ပြန်နှိပ်ပါ"
            return
        }
        stopPlayer()
        val used = prefs.getFloat("speed", 1f).toDouble()
        val arr = JSONArray(spansFile.readText())
        val src = List(arr.length()) {
            val o = arr.getJSONObject(it)
            Seg(o.getDouble("s") * used, o.getDouble("e") * used, o.getString("t"))
        }
        val overlay = SubOverlay(src, vidW, vidH, style.copy())
        val tmp = File(cacheDir, "burn.mp4")
        tmp.delete()
        busy = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status.text = "စာတန်း ထည့်နေသည်... 0%\n(ဖုန်း screen ကို ဖွင့်ထားပါ)"
        try {
            val item = EditedMediaItem.Builder(MediaItem.fromUri(uri))
                .setRemoveAudio(true)
                .setEffects(
                    Effects(
                        emptyList<AudioProcessor>(),
                        listOf<androidx.media3.common.Effect>(OverlayEffect(ImmutableList.of<TextureOverlay>(overlay)))
                    )
                )
                .build()
            val t = Transformer.Builder(this)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        transformer = null
                        busy = false
                        runJob("ဗီဒီယိုနဲ့ အသံ ပေါင်းနေသည်...") {
                            val out = File(filesDir, "recap.mp4")
                            out.delete()
                            VideoMerger.merge(this@MainActivity, Uri.fromFile(tmp), audioFile(), out, used)
                            tmp.delete()
                            runOnUiThread { askSaveVideo() }
                            "စာတန်းပါ ဗီဒီယို ပြီးပါပြီ ✅ ${out.length() / 1024 / 1024} MB\nသိမ်းမယ့်နေရာ ရွေးပါ"
                        }
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        transformer = null
                        busy = false
                        status.text = "မအောင်မြင်ပါ ❌\n${exportException.message}\n${exportException.cause?.message ?: ""}"
                    }
                })
                .build()
            transformer = t
            t.start(item, tmp.absolutePath)
            val holder = ProgressHolder()
            val handler = Handler(Looper.getMainLooper())
            val poll = object : Runnable {
                override fun run() {
                    if (transformer !== t) return
                    if (t.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) {
                        status.text = "စာတန်း ထည့်နေသည်... ${holder.progress}%\n(ဖုန်း screen ကို ဖွင့်ထားပါ)"
                    }
                    handler.postDelayed(this, 500)
                }
            }
            handler.postDelayed(poll, 500)
        } catch (e: Throwable) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            transformer = null
            busy = false
            status.text = "မအောင်မြင်ပါ ❌\n${e.javaClass.simpleName}: ${e.message}"
        }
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
            if (arr.length() > 0) preview.sample = arr.getJSONObject(0).getString("text")
            preview.invalidate()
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
        if (requestCode == fontCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            addFont(uri)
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
            vidW = 0
            vidH = 0
            val firstText = segments()?.firstOrNull()?.text
            worker.execute { loadVideoFrame(uri, firstText) }
        }
    }

    override fun onDestroy() {
        player?.release()
        worker.execute { engine?.close() }
        worker.shutdown()
        super.onDestroy()
    }
}
