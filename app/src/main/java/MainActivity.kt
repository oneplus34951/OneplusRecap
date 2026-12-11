package com.me.recap

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.graphics.BitmapFactory
import android.widget.AdapterView
import android.widget.CheckBox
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
import android.provider.MediaStore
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
import java.text.SimpleDateFormat
import java.util.Date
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
    private val logoCode = 1007
    private val srtImportCode = 1008
    private val edit = EditState()
    private val syncers = ArrayList<() -> Unit>()
    private lateinit var targetRow: View
    private val targetBtns = ArrayList<Button>()
    private val style = SubStyle()
    private lateinit var preview: SubPreview
    private lateinit var fontSpinner: Spinner
    private var fontNames: List<String> = emptyList()
    private var vidW = 0
    private var vidH = 0
    private var transformer: Transformer? = null

    // ---- preview playback (frames grabbed one by one) ----
    private val frameWorker = Executors.newSingleThreadExecutor()
    private val frameLock = Any()
    private var retriever: MediaMetadataRetriever? = null
    private var frameBusy = false
    private var pendingMs = -1L
    private var durMs = 0L
    private var curMs = 0L
    private var playing = false
    private var playStartMs = 0L
    private var playStartWall = 0L
    private var srcSpans: List<Seg>? = null
    private var sampleText = "စာတန်း နမူနာ"
    private lateinit var seekBar: SeekBar
    private lateinit var playBtn: Button
    private lateinit var timeText: TextView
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
            text = "SRT သိမ်းမယ်"
            setOnClickListener { saveSrt() }
        }
        val clearJsonBtn = Button(this).apply {
            text = "JSON ဖျက်မယ်"
            setOnClickListener { clearJson() }
        }
        val srtAddBtn = Button(this).apply {
            text = "SRT ထည့်မယ်"
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(i, srtImportCode)
            }
        }
        val srtDelBtn = Button(this).apply {
            text = "SRT ဖျက်မယ်"
            setOnClickListener { deleteSrt() }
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
            text = "ဗီဒီယိုနဲ့ ပေါင်းမယ် (စာတန်း၊ blur၊ logo၊ border) အကုန်ပါ"
            setOnClickListener { burnVideo() }
        }
        status = TextView(this).apply {
            text = "Model စစ်နေသည်..."
            textSize = 15f
        }

        layout.addView(videoInfo)
        layout.addView(pickBtn)
        layout.addView(Button(this).apply {
            text = "ဗီဒီယို ဖယ်မယ်"
            setOnClickListener { clearVideo() }
        })
        layout.addView(input)
        layout.addView(rowOf(parseBtn, clearJsonBtn))
        layout.addView(modelBtn)
        layout.addView(speedLabel)
        layout.addView(speedBar)
        layout.addView(voiceLabel)
        layout.addView(voiceBar)
        layout.addView(speakBtn)
        layout.addView(listenBtn)
        layout.addView(saveBtn)
        layout.addView(rowOf(srtAddBtn, srtBtn, srtDelBtn))
        layout.addView(mergeBtn)
        loadStyle()
        createPreview()
        buildSubtitleUi(layout)

        status.maxLines = 4
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(preview)
        root.addView(targetRow)
        root.addView(buildPlayRow())
        root.addView(status)
        val scroll = ScrollView(this)
        scroll.addView(layout)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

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
                srcSpans = null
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
        style.outlineColor = p.getInt("sub_ocolor", Color.BLACK)
        style.outlineFrac = p.getFloat("sub_ofrac", 0f)
        style.typeface = loadFont(p.getString("sub_font", "") ?: "")
        edit.ratio = p.getInt("e_ratio", 0)
        edit.fitMode = p.getInt("e_fit", 0)
        edit.borderStyle = p.getInt("e_border", 0)
        edit.borderSize = p.getInt("e_bsize", 1)
        edit.flip = p.getBoolean("e_flip", false)
        edit.filter = p.getInt("e_filter", 0)
        edit.blurOn = p.getBoolean("e_blur_on", false)
        edit.blurCx = p.getFloat("e_bcx", 0.5f)
        edit.blurCy = p.getFloat("e_bcy", 0.88f)
        edit.blurW = p.getFloat("e_bw", 0.8f)
        edit.blurH = p.getFloat("e_bh", 0.12f)
        edit.blurAlpha = p.getFloat("e_balpha", 1f)
        edit.blurRadius = p.getFloat("e_brad", 0.03f)
        edit.logoCx = p.getFloat("e_lcx", 0.88f)
        edit.logoCy = p.getFloat("e_lcy", 0.1f)
        edit.logoSize = p.getFloat("e_lsize", 0.15f)
        edit.logoAlpha = p.getFloat("e_lalpha", 1f)
        val lf = File(filesDir, "logo.png")
        if (lf.exists()) edit.logo = BitmapFactory.decodeFile(lf.absolutePath)
    }

    private fun saveStyle() {
        prefs.edit()
            .putInt("sub_text", style.textColor)
            .putInt("sub_bg", style.bgColor)
            .putInt("sub_alpha", style.bgAlpha)
            .putFloat("sub_size", style.sizeFrac)
            .putFloat("sub_cx", style.cx)
            .putFloat("sub_cy", style.cy)
            .putInt("sub_ocolor", style.outlineColor)
            .putFloat("sub_ofrac", style.outlineFrac)
            .putInt("e_ratio", edit.ratio)
            .putInt("e_fit", edit.fitMode)
            .putInt("e_border", edit.borderStyle)
            .putInt("e_bsize", edit.borderSize)
            .putBoolean("e_flip", edit.flip)
            .putInt("e_filter", edit.filter)
            .putBoolean("e_blur_on", edit.blurOn)
            .putFloat("e_bcx", edit.blurCx)
            .putFloat("e_bcy", edit.blurCy)
            .putFloat("e_bw", edit.blurW)
            .putFloat("e_bh", edit.blurH)
            .putFloat("e_balpha", edit.blurAlpha)
            .putFloat("e_brad", edit.blurRadius)
            .putFloat("e_lcx", edit.logoCx)
            .putFloat("e_lcy", edit.logoCy)
            .putFloat("e_lsize", edit.logoSize)
            .putFloat("e_lalpha", edit.logoAlpha)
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

    private fun createPreview() {
        preview = SubPreview(this, style, edit).apply {
            onDrop = {
                saveStyle()
                syncers.forEach { it() }
            }
            onTargetChanged = { paintTargets() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }
        val names = listOf("စာတန်း", "Blur", "Logo", "ဗီဒီယို Zoom")
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        names.forEachIndexed { i, n ->
            val b = Button(this).apply {
                text = n
                textSize = 12f
                minWidth = 0
                minimumWidth = 0
                setOnClickListener {
                    edit.target = i
                    paintTargets()
                    preview.invalidate()
                }
            }
            targetBtns.add(b)
            row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        targetRow = row
        paintTargets()
    }

    private fun paintTargets() {
        targetBtns.forEachIndexed { i, b ->
            b.setBackgroundColor(if (i == edit.target) Color.parseColor("#FF9800") else Color.LTGRAY)
        }
    }

    private fun addSeek(
        layout: LinearLayout,
        title: String,
        max: Int,
        read: () -> Int,
        fmt: (Int) -> String,
        onSet: (Int) -> Unit
    ) {
        val lab = label("")
        val bar = SeekBar(this)
        bar.max = max
        bar.progress = read().coerceIn(0, max)
        lab.text = title + " " + fmt(bar.progress)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: SeekBar?, p: Int, fromUser: Boolean) {
                lab.text = title + " " + fmt(p)
                if (fromUser) {
                    onSet(p)
                    preview.invalidateBase()
                }
            }

            override fun onStartTrackingTouch(b: SeekBar?) {}

            override fun onStopTrackingTouch(b: SeekBar?) {
                saveStyle()
            }
        })
        syncers.add { bar.progress = read().coerceIn(0, max) }
        layout.addView(lab)
        layout.addView(bar)
    }

    private fun section(layout: LinearLayout, title: String) {
        layout.addView(label("━━ $title ━━").apply { textSize = 18f })
    }

    private fun buildSubtitleUi(layout: LinearLayout) {
        layout.addView(TextView(this).apply {
            text = "☝ အပေါ်က ပုံထဲမှာ အပေါ်က ခလုတ် (စာတန်း / Blur / Logo / Zoom) တစ်ခုရွေးပြီး လက်ညှိုးနဲ့ ဆွဲရွှေ့ပါ။ လက်နှစ်ချောင်းနဲ့ ချဲ့/ချုံ့ပါ။"
            setPadding(0, 24, 0, 0)
        })

        // ---------- subtitle ----------
        section(layout, "စာတန်း")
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

        val colors10 = listOf(
            Color.WHITE, Color.BLACK, Color.YELLOW, Color.RED, Color.BLUE,
            Color.rgb(255, 105, 180), Color.rgb(128, 0, 128), Color.GREEN,
            Color.rgb(255, 152, 0), Color.CYAN
        )
        layout.addView(label("စာလုံးအရောင်"))
        layout.addView(swatchRow(colors10, { style.textColor }) { style.textColor = it })

        layout.addView(label("စာလုံးအနား (Outline) အရောင်"))
        layout.addView(swatchRow(colors10, { style.outlineColor }) { style.outlineColor = it })
        addSeek(layout, "Outline အထူ (0 = မရှိ)", 100, { (style.outlineFrac * 400).toInt() }, { "$it" }) {
            style.outlineFrac = it / 400f
        }

        val bgColors = listOf(
            Color.WHITE, Color.BLACK, Color.RED, Color.BLUE, Color.YELLOW,
            Color.rgb(255, 105, 180), Color.rgb(128, 0, 128)
        )
        layout.addView(label("စာတန်းနောက်ခံအရောင်"))
        layout.addView(swatchRow(bgColors, { style.bgColor }) { style.bgColor = it })
        addSeek(layout, "နောက်ခံ Opacity", 100, { style.bgAlpha * 100 / 255 }, { "$it%" }) {
            style.bgAlpha = it * 255 / 100
        }
        addSeek(layout, "စာလုံးအရွယ်", 100, { ((style.sizeFrac - 0.02f) / 0.0008f).toInt() }, { "$it" }) {
            style.sizeFrac = 0.02f + it * 0.0008f
        }

        // ---------- blur ----------
        section(layout, "Blur (မူရင်းစာတန်း အုပ်ဖို့)")
        layout.addView(CheckBox(this).apply {
            text = "Blur ဖွင့်မယ်"
            isChecked = edit.blurOn
            setOnCheckedChangeListener { _, on ->
                edit.blurOn = on
                if (on) {
                    edit.target = 1
                    paintTargets()
                }
                preview.invalidateBase()
                saveStyle()
            }
        })
        addSeek(layout, "Blur ပြင်းအား", 100, { ((edit.blurRadius - 0.005f) / 0.0005f).toInt() }, { "$it" }) {
            edit.blurRadius = 0.005f + it * 0.0005f
        }
        addSeek(layout, "Blur Opacity", 100, { (edit.blurAlpha * 100).toInt() }, { "$it%" }) {
            edit.blurAlpha = it / 100f
        }
        addSeek(layout, "Blur အကျယ်", 100, { ((edit.blurW - 0.05f) / 0.0095f).toInt() }, { "$it" }) {
            edit.blurW = 0.05f + it * 0.0095f
        }
        addSeek(layout, "Blur အမြင့်", 100, { ((edit.blurH - 0.03f) / 0.0097f).toInt() }, { "$it" }) {
            edit.blurH = 0.03f + it * 0.0097f
        }

        // ---------- ratio + border ----------
        section(layout, "ဗီဒီယို Ratio")
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item, EditState.RATIO_NAMES
            )
            setSelection(edit.ratio)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (pos != edit.ratio) {
                        edit.ratio = pos
                        preview.requestLayout()
                        preview.invalidateBase()
                        saveStyle()
                    }
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        layout.addView(label("ဗီဒီယိုကို ဘောင်ထဲ ထည့်ပုံ"))
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item, EditState.FIT_NAMES
            )
            setSelection(edit.fitMode)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (pos != edit.fitMode) {
                        edit.fitMode = pos
                        preview.invalidateBase()
                        saveStyle()
                    }
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })

        section(layout, "ဗီဒီယို Border")
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item, EditState.BORDER_NAMES
            )
            setSelection(edit.borderStyle)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.borderStyle = pos
                    preview.invalidate()
                    saveStyle()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        val sizeBtns = ArrayList<Button>()
        val sizeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun paintSizes() {
            sizeBtns.forEachIndexed { i, b ->
                b.setBackgroundColor(if (i == edit.borderSize) Color.parseColor("#FF9800") else Color.LTGRAY)
            }
        }
        listOf("အသေး", "အလတ်", "အကြီး").forEachIndexed { i, n ->
            val b = Button(this).apply {
                text = n
                setOnClickListener {
                    edit.borderSize = i
                    paintSizes()
                    preview.invalidate()
                    saveStyle()
                }
            }
            sizeBtns.add(b)
            sizeRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        paintSizes()
        layout.addView(label("Border အရွယ်"))
        layout.addView(sizeRow)

        // ---------- video ----------
        section(layout, "ဗီဒီယို (Zoom / Mirror / Filter)")
        addSeek(layout, "Zoom", 300, { ((edit.zoom - 1f) * 100).toInt() }, { "${1 + it / 100.0}x" }) {
            edit.zoom = 1f + it / 100f
            edit.clampPan()
        }
        layout.addView(Button(this).apply {
            text = "Zoom ပြန်ထားမယ်"
            setOnClickListener {
                edit.zoom = 1f
                edit.panX = 0.5f
                edit.panY = 0.5f
                syncers.forEach { s -> s() }
                preview.invalidateBase()
            }
        })
        layout.addView(CheckBox(this).apply {
            text = "ဘယ်ညာ ပြောင်းမယ် (Mirror / Flip)"
            isChecked = edit.flip
            setOnCheckedChangeListener { _, on ->
                edit.flip = on
                preview.invalidateBase()
                saveStyle()
            }
        })
        layout.addView(label("Filter"))
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item, Filters.names
            )
            setSelection(edit.filter)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.filter = pos
                    preview.invalidate()
                    saveStyle()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })

        // ---------- logo ----------
        section(layout, "Channel Logo")
        val logoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        logoRow.addView(Button(this).apply {
            text = "Logo ရွေးမယ်"
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                }
                startActivityForResult(i, logoCode)
            }
        })
        logoRow.addView(Button(this).apply {
            text = "Logo ဖျက်မယ်"
            setOnClickListener {
                edit.logo = null
                File(filesDir, "logo.png").delete()
                preview.invalidate()
            }
        })
        layout.addView(logoRow)
        addSeek(layout, "Logo အရွယ်", 100, { ((edit.logoSize - 0.04f) / 0.0056f).toInt() }, { "$it" }) {
            edit.logoSize = 0.04f + it * 0.0056f
        }
        addSeek(layout, "Logo Opacity", 100, { (edit.logoAlpha * 100).toInt() }, { "$it%" }) {
            edit.logoAlpha = it / 100f
        }
    }

    private fun buildPlayRow(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        playBtn = Button(this).apply {
            text = "▶"
            minWidth = 0
            minimumWidth = 0
            setOnClickListener { if (playing) stopPlay() else startPlay() }
        }
        seekBar = SeekBar(this).apply {
            max = 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        stopPlay()
                        requestFrame(p * 100L)
                    }
                }

                override fun onStartTrackingTouch(b: SeekBar?) {}

                override fun onStopTrackingTouch(b: SeekBar?) {}
            })
        }
        timeText = TextView(this).apply { text = "0:00" }
        row.addView(playBtn)
        row.addView(seekBar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(timeText)
        return row
    }

    private fun fmtMs(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    private fun loadSrcSpans(): List<Seg> {
        srcSpans?.let { return it }
        val f = File(filesDir, "recap_spans.json")
        val used = prefs.getFloat("speed", 1f).toDouble()
        val list = try {
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                List(arr.length()) {
                    val o = arr.getJSONObject(it)
                    Seg(o.getDouble("s") * used, o.getDouble("e") * used, o.getString("t"))
                }
            } else emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        srcSpans = list
        return list
    }

    private fun openRetriever(uri: Uri) {
        try {
            synchronized(frameLock) { pendingMs = -1L }
            retriever?.release()
            retriever = null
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
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            vidW = w
            vidH = h
            retriever = r
            runOnUiThread {
                durMs = dur
                seekBar.max = maxOf(1, (dur / 100).toInt())
                seekBar.progress = 0
                edit.zoom = 1f
                edit.panX = 0.5f
                edit.panY = 0.5f
                srcSpans = null
                requestFrame(minOf(1000L, dur / 2))
            }
        } catch (e: Throwable) {
            runOnUiThread { status.text = "ဗီဒီယိုပုံ မဖတ်နိုင်ပါ: ${e.message}" }
        }
    }

    private fun requestFrame(ms: Long) {
        synchronized(frameLock) {
            if (frameBusy) {
                pendingMs = ms
                return
            }
            frameBusy = true
        }
        frameWorker.execute { grabLoop(ms) }
    }

    private fun grabLoop(first: Long) {
        var next = first
        while (true) {
            val bmp = grabFrame(next)
            val at = next
            runOnUiThread { onFrame(bmp, at) }
            synchronized(frameLock) {
                if (pendingMs >= 0) {
                    next = pendingMs
                    pendingMs = -1L
                } else {
                    frameBusy = false
                    return
                }
            }
        }
    }

    private fun grabFrame(ms: Long): Bitmap? {
        val r = retriever ?: return null
        return try {
            val us = ms * 1000
            val tw = 640
            val ar = if (vidW > 0) vidH.toFloat() / vidW else 0.5625f
            val th = (tw * ar).toInt().coerceAtLeast(2)
            if (Build.VERSION.SDK_INT >= 27) {
                r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, tw, th)
            } else {
                val f = r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)
                if (f != null && f.width > tw) Bitmap.createScaledBitmap(f, tw, f.height * tw / f.width, true) else f
            }
        } catch (e: Throwable) {
            null
        }
    }

    private fun onFrame(bmp: Bitmap?, at: Long) {
        if (videoUri == null) return
        curMs = at
        if (bmp != null) preview.frame = bmp
        val t = at / 1000.0
        val hit = loadSrcSpans().firstOrNull { t >= it.start && t < it.end }
        preview.sample = hit?.text ?: if (playing) "" else sampleText
        preview.invalidate()
        timeText.text = fmtMs(at) + "/" + fmtMs(durMs)
        if (playing) {
            seekBar.progress = (at / 100).toInt()
            val next = playStartMs + (SystemClock.elapsedRealtime() - playStartWall)
            if (next >= durMs) stopPlay() else requestFrame(next)
        }
    }

    private fun startPlay() {
        if (retriever == null || durMs <= 0) {
            status.text = "ဗီဒီယို အရင်ရွေးပါ"
            return
        }
        playing = true
        playBtn.text = "⏸"
        playStartMs = if (curMs >= durMs - 500) 0L else curMs
        playStartWall = SystemClock.elapsedRealtime()
        requestFrame(playStartMs)
    }

    private fun stopPlay() {
        if (!playing) return
        playing = false
        playBtn.text = "▶"
        preview.sample = loadSrcSpans().firstOrNull { curMs / 1000.0 >= it.start && curMs / 1000.0 < it.end }?.text ?: sampleText
        preview.invalidate()
    }

    private fun burnVideo() {
        val uri = videoUri
        if (uri == null) {
            status.text = "ဗီဒီယို အရင်ရွေးပါ"
            return
        }
        if (busy || !audioFile().exists()) {
            status.text = "ကိုယ့်အသံနဲ့ ဖတ်တာ အရင်လုပ်ပါ"
            return
        }
        if (vidW <= 0 || vidH <= 0) {
            status.text = "ဗီဒီယိုအချက်အလက် မဖတ်ရသေးပါ။ ခဏစောင့်ပြီး ပြန်နှိပ်ပါ"
            return
        }
        stopPlayer()
        stopPlay()
        val used = prefs.getFloat("speed", 1f).toDouble()
        val src = loadSrcSpans()
        val ed = edit.copy()
        val outSz = ed.outSize(vidW, vidH)
        val overlay = SubOverlay(src, outSz[0], outSz[1], style.copy(), ed)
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
                        buildList<androidx.media3.common.Effect> {
                            if (ed.needsVideoEffect()) add(EditEffect(ed))
                            add(OverlayEffect(ImmutableList.of<TextureOverlay>(overlay)))
                        }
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
                            finishExport(out, "ပြင်ဆင်ပြီး ဗီဒီယို ပြီးပါပြီ ✅")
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
            finishExport(out, "အသံပဲ ပေါင်းပြီးပါပြီ ✅ (ပြင်ဆင်မှု မပါ)")
        }
    }

    private fun rowOf(vararg bs: Button): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bs.forEach {
            it.textSize = 13f
            row.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    private fun clearJson() {
        if (busy) {
            status.text = "အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ"
            return
        }
        input.setText("")
        sampleText = "စာတန်း နမူနာ"
        preview.sample = sampleText
        preview.invalidate()
        status.text = "JSON ဖျက်ပြီးပါပြီ ✅"
    }

    private fun deleteSrt() {
        if (busy) {
            status.text = "အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ"
            return
        }
        File(filesDir, "recap.srt").delete()
        File(filesDir, "recap_spans.json").delete()
        srcSpans = null
        preview.sample = sampleText
        preview.invalidate()
        status.text = "SRT / စာတန်း ဖျက်ပြီးပါပြီ ✅ (အသံဖိုင်ကို မဖျက်ပါဘူး)"
    }

    private fun parseSrt(raw: String): JSONArray {
        val arr = JSONArray()
        val tre = Regex("(\\d+):(\\d+):(\\d+)[,.](\\d+)\\s*-->\\s*(\\d+):(\\d+):(\\d+)[,.](\\d+)")
        val blocks = raw.replace("\uFEFF", "").replace("\r", "").trim().split(Regex("\n\\s*\n"))
        for (b in blocks) {
            val lines = b.split("\n")
            val idx = lines.indexOfFirst { tre.containsMatchIn(it) }
            if (idx < 0) continue
            val g = tre.find(lines[idx])!!.groupValues
            fun sec(h: String, m: String, s: String, ms: String) =
                h.toInt() * 3600.0 + m.toInt() * 60 + s.toInt() + ("0.$ms").toDouble()
            val text = lines.drop(idx + 1).joinToString(" ") { it.trim() }.trim()
            if (text.isEmpty()) continue
            arr.put(
                JSONObject()
                    .put("start", sec(g[1], g[2], g[3], g[4]))
                    .put("end", sec(g[5], g[6], g[7], g[8]))
                    .put("text", text)
            )
        }
        return arr
    }

    private fun saveToGallery(src: File): String {
        val name = "recap_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Recap")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Gallery ထဲ မဖန်တီးနိုင်ပါ")
        contentResolver.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
        val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        contentResolver.update(uri, done, null, null)
        src.delete()
        return "Gallery ထဲ သိမ်းပြီးပါပြီ ✅\nMovies/Recap/$name"
    }

    // Runs on the worker thread. Android 10+: save to Gallery automatically; older: ask for a place.
    private fun finishExport(out: File, label: String): String {
        val mb = out.length() / 1024 / 1024
        if (Build.VERSION.SDK_INT >= 29) {
            return try {
                "$label $mb MB\n" + saveToGallery(out)
            } catch (e: Throwable) {
                runOnUiThread { askSaveVideo() }
                "$label $mb MB\nGallery ထဲ မသိမ်းနိုင်လို့ နေရာ ရွေးပါ (${e.message})"
            }
        }
        runOnUiThread { askSaveVideo() }
        return "$label $mb MB\nသိမ်းမယ့်နေရာ ရွေးပါ"
    }

    private fun clearVideo() {
        if (busy) {
            status.text = "အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ"
            return
        }
        stopPlay()
        videoUri = null
        vidW = 0
        vidH = 0
        durMs = 0
        curMs = 0
        synchronized(frameLock) { pendingMs = -1L }
        frameWorker.execute {
            retriever?.release()
            retriever = null
        }
        preview.frame = null
        preview.invalidate()
        seekBar.max = 1
        seekBar.progress = 0
        timeText.text = "0:00"
        videoInfo.text = "ဗီဒီယို မရွေးရသေးပါ"
        File(filesDir, "recap.mp4").delete()
        File(cacheDir, "burn.mp4").delete()
        status.text = "ဗီဒီယို ဖယ်ပြီးပါပြီ ✅ (ဖုန်းထဲက မူရင်းဖိုင်ကို မဖျက်ပါဘူး)"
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
            if (arr.length() > 0) {
                sampleText = arr.getJSONObject(0).getString("text")
                preview.sample = sampleText
            }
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
        if (requestCode == srtImportCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val raw = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                val arr = parseSrt(raw)
                if (arr.length() == 0) {
                    status.text = "SRT ထဲမှာ စာတန်း မတွေ့ပါ ❌ (.srt ဖိုင်ကို ရွေးပါ)"
                } else {
                    input.setText(arr.toString(2))
                    sampleText = arr.getJSONObject(0).getString("text")
                    preview.sample = sampleText
                    preview.invalidate()
                    status.text = "SRT ထည့်ပြီးပါပြီ ✅ အပိုင်း ${arr.length()} ခု\nကိုယ့်အသံနဲ့ ဖတ်မယ် ကို နှိပ်ပါ"
                }
            } catch (e: Throwable) {
                status.text = "SRT မဖတ်နိုင်ပါ ❌ ${e.message}"
            }
        }
        if (requestCode == logoCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
                var sample = 1
                while (opts.outWidth / sample > 600) sample *= 2
                val bmp = contentResolver.openInputStream(uri)!!.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                }!!
                File(filesDir, "logo.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                edit.logo = bmp
                edit.target = 2
                paintTargets()
                preview.invalidate()
                status.text = "Logo ထည့်ပြီးပါပြီ ✅ ဆွဲရွှေ့ပါ"
            } catch (e: Throwable) {
                status.text = "Logo မဖတ်နိုင်ပါ ❌ ${e.message}"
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
            stopPlay()
            val firstText = segments()?.firstOrNull()?.text
            if (firstText != null) sampleText = firstText
            frameWorker.execute { openRetriever(uri) }
        }
    }

    override fun onDestroy() {
        player?.release()
        worker.execute { engine?.close() }
        frameWorker.execute { retriever?.release() }
        frameWorker.shutdown()
        worker.shutdown()
        super.onDestroy()
    }
}
