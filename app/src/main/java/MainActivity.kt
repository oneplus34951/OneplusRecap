package com.me.recap

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.ContentValues
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.nio.ByteBuffer
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.graphics.BitmapFactory
import android.widget.AdapterView
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.widget.ArrayAdapter
import android.widget.HorizontalScrollView
import android.widget.Spinner
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import org.json.JSONObject
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.media.MediaPlayer
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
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
    @Volatile private var voiceGenRunning = false
    @Volatile private var voiceCancelRequested = false
    private var stopVoiceBtn: Button? = null
    private class VoiceCancelled : Exception("voice cancelled")
    private val pickCode = 1001
    private val modelCode = 1002
    private val saveCode = 1003
    private val saveVideoCode = 1004
    private val saveSrtCode = 1005
    private val fontCode = 1006
    private val logoCode = 1007
    private val themeCode = 1009
    private val voiceCode = 1010
    private val recordPermCode = 1011
    private val f5VoiceCode = 1012
    private var recorder: VoiceRecorder? = null
    private var f5RecordMode = false
    private var naraVoice = "" // "" = F5 clone, else a Nara voice id
    private var f5RecordBtn: Button? = null
    private var recordBtn: Button? = null
    private lateinit var bgImage: ImageView
    private lateinit var dimView: View
    private var themeBitmap: Bitmap? = null
    private var themeDim = 0.55f
    private var glassIdx = 0
    private val glassTints = intArrayOf(
        0xFF3F51B5.toInt(), 0xFFE53935.toInt(), 0xFF00897B.toInt(), 0xFFFFB300.toInt(),
        0, 0xFF8E24AA.toInt(), 0
    )
    private val ORANGE = 0xFFFF9800.toInt()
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
    private var vidRot = 0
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
    private var playTexture: TextureView? = null
    private var playPlayer: MediaPlayer? = null
    private var playSurface: Surface? = null
    private var narrationPlayer: MediaPlayer? = null
    private val playHandler = Handler(Looper.getMainLooper())
    private var playGen = 0
    private var srcSpans: List<Seg>? = null
    private var sampleText = "@@S@@"
    private var isEn = false
    private var promptLang = 0
    private var narr = 0
    private var dubMode = false
    // Chunked text-prompt mode (BurmaCatAi style): Whisper lines in small parts
    private var chunkIndex = 0
    private var chunkSegs = org.json.JSONArray()
    private var chunkCopyBtn: Button? = null
    private var chunkPasteBtn: Button? = null
    // Video-split send (>~4:50, Gemini 5-min limit): part by part Video+Whisper
    private var splitIndex = 0
    private var splitSegs = org.json.JSONArray()
    private var splitSendBtn: Button? = null
    private var splitPasteBtn: Button? = null
    private var promptLangSpinner: Spinner? = null
    private val enLocales = listOf(
        java.util.Locale.US,
        java.util.Locale.SIMPLIFIED_CHINESE, java.util.Locale.KOREA, java.util.Locale.JAPAN, java.util.Locale("hi", "IN"), java.util.Locale("th", "TH"),
        java.util.Locale("ta", "IN"), java.util.Locale("bn", "IN"), java.util.Locale("vi", "VN")
    )
    private val langNames = listOf("English", "Chinese", "Korean", "Japanese", "Hindi", "Thai", "Tamil", "Bengali", "Vietnamese")
    private val langSamples = listOf(
        "Hello. This is how this voice sounds.",
        "你好，这是这个声音的效果。", "안녕하세요. 이 목소리는 이렇게 들립니다.",
        "こんにちは。これはこの声の聞こえ方です。", "नमस्ते। यह आवाज़ ऐसी सुनाई देती है।",
        "สวัสดี นี่คือเสียงของเสียงนี้",
        "வணக்கம். இந்தக் குரல் இப்படித்தான் ஒலிக்கும்.",
        "নমস্কার। এই কণ্ঠস্বরটি এরকম শোনায়।",
        "Xin chào. Đây là giọng nói này."
    )
    private val langRates = listOf(
        "about 2 to 3 English words per second",
        "about 4 to 5 Chinese characters per second", "about 4 to 5 Korean syllables per second",
        "about 6 to 7 Japanese characters per second", "about 2 to 3 Hindi words per second",
        "about 5 to 6 Thai syllables per second",
        "about 2 words per second (Tamil words are long)",
        "about 2 to 3 Bengali words per second",
        "about 3 to 4 Vietnamese syllable-words per second"
    )
    private fun langIdx() = (narr - 1).coerceIn(0, enLocales.size - 1)
    private val sectionViews = arrayOfNulls<View>(16)
    // ---- page navigation: one page per setting, preview always on top ----
    private val PAGE_MAIN = -1
    private val PAGE_THUMB = 100
    private var currentPage = PAGE_MAIN
    private var prevPage = PAGE_MAIN
    private val pageScrolls = LinkedHashMap<Int, ScrollView>()
    private val pageBtns = ArrayList<Triple<Button, Int, Int>>() // button, page, base tint
    // Marquee (စာတန်းပြေး) page sub-panels: 0 = marquee, 1 = captions စာတန်း ၁/၂/၃ (swipe)
    private var capHeader: View? = null
    private var subPanel = 0
    private var subPanelA: View? = null
    private var subPanelB: View? = null
    private val subTabBtns = ArrayList<Button>()
    private fun t(my: String, en: String): String = if (isEn) en else my
    private lateinit var seekBar: SeekBar
    private lateinit var playBtn: Button
    private lateinit var timeText: TextView
    private var videoUri: Uri? = null
    private var speed = 1.0
    private var voiceSpeed = 1.0
    private var cfgVal = 3.0f

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(android.R.style.Theme_DeviceDefault_NoActionBar)
        super.onCreate(savedInstanceState)
        themeDim = 0.60f // fixed
        narr = prefs.getInt("narr", 0).coerceIn(0, 11)
        promptLang = prefs.getInt("prompt_lang", 0).coerceIn(0, 12)
        dubMode = prefs.getBoolean("dub_mode", false)
        fuFadeOn = prefs.getBoolean("fu_fade", true)
        fuFreeze = prefs.getFloat("fu_freeze", 2.5f)
        fuZoomOn = prefs.getBoolean("fu_zoom", true)
        fuSlowOn = prefs.getBoolean("fu_slow", true)
        fuFlipUpright = prefs.getBoolean("fu_flip_upright", true)
        cfgVal = prefs.getFloat("cfg", 3.0f).coerceIn(3.0f, 7.0f)
        naraVoice = prefs.getString("nara_voice", "") ?: ""
        themeBitmap = loadThemeBitmap()
        isEn = prefs.getString("lang", "my") == "en"
        EditState.en = isEn
        loadStyle()
        TtsEngine.migrateLegacyVoice(modelDir(), voiceFile())
        buildUi(true)
        showSplash()
    }

    // App ဝင်ဝင်ချင်း CineCut logo intro (၅ စက္ကန့်၊ ထောက်ရင် ကျော်နိုင်)
    private fun showSplash() {
        val decor = window.decorView as FrameLayout
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            isClickable = true
        }
        themeBitmap?.let { bmp ->
            overlay.addView(ImageView(this).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                alpha = 0.35f
            }, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val logoView = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            alpha = 0f
            scaleX = 0.7f
            scaleY = 0.7f
        }
        center.addView(logoView, LinearLayout.LayoutParams(dp(220), dp(220)))
        val welcome = TextView(this).apply {
            text = "Welcome to CineCut"
            textSize = 26f
            setSingleLine(true)
            setTextColor(0xFFFFC107.toInt())
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            alpha = 0f
            setPadding(0, dp(18), 0, 0)
            setShadowLayer(12f, 0f, 0f, 0xFFFF8F00.toInt())
        }
        center.addView(welcome, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        val byLine = TextView(this).apply {
            text = "By SOE MIN OO"
            textSize = 16f
            setSingleLine(true)
            setTextColor(0xFFFFC107.toInt())
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            alpha = 0f
            letterSpacing = 0.18f
            setPadding(0, dp(8), 0, 0)
            setShadowLayer(10f, 0f, 0f, 0xFFFF8F00.toInt())
        }
        center.addView(byLine, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        overlay.addView(center, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
        decor.addView(overlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        logoView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(1200).start()
        welcome.animate().alpha(1f).setStartDelay(900).setDuration(1500).start()
        byLine.animate().alpha(1f).setStartDelay(1600).setDuration(1500).start()
        var done = false
        fun finish() {
            if (done) return
            done = true
            overlay.animate().alpha(0f).setDuration(600).withEndAction {
                decor.removeView(overlay)
            }.start()
        }
        overlay.setOnClickListener { finish() }
        overlay.postDelayed({ finish() }, 5000)
    }

    private fun buildGeminiPrompt(lang: Int, audioOnly: Boolean = false): String {
        val intro = if (audioOnly) {
            "You are a video recap narrator. Listen carefully to the attached audio. It is the soundtrack of a video."
        } else {
            "You are a video recap narrator. Watch this video and listen carefully to its audio."
        }
        val names = listOf("", "Chinese", "English", "Thai", "Korean", "Hindi", "Tamil", "Bengali", "Japanese", "Cantonese", "Telugu", "Indonesian", "Filipino")
        val langLine = if (lang == 0) {
            "The spoken language may be Chinese, Cantonese, English, Thai, Korean, Hindi, Tamil, Telugu, Bengali, Japanese, Indonesian or Filipino (it may change during the video). Detect it automatically."
        } else {
            "The spoken language is mainly " + names[lang] + " (other languages may appear briefly)."
        }
        val outLang = if (narr == 0) "Burmese" else langNames[langIdx()]
        val styleLine = if (narr != 0) {
            "Write a $outLang recap narration of the whole video, in natural spoken $outLang that sounds good when read aloud by a text-to-speech voice. Sound like a warm human storyteller telling the story to a friend, not like a list of events: link events with connective clauses so the segments read as one continuous story, and vary the sentence endings instead of repeating the same ending in every segment, using natural connecting words (for example the equivalent of 'at first...', 'then...', 'but...', 'in the end...') so each segment flows smoothly into the next. Do not translate word for word. Keep names of people and places consistent. Keep it short and clear."
        } else {
            "Write a Burmese video-recap narration of the whole video, in natural spoken Burmese that sounds good when read aloud, like a recap channel retelling the story. " +
                "The segments together must read as ONE continuous flowing story, not as separate standalone sentences read one by one. Link events with connective clauses such as \"…မြင်လိုက်တဲ့အခါ…\", \"…ကြားလိုက်ရတဲ့အချိန်မှာ…\", \"…ပြီးတဲ့နောက်မှာတော့…\", \"ဒါကြောင့်မို့လို့…\", \"ဒါပေမဲ့…\" and \"အဲဒီနောက်မှာတော့…\", for example \"သူခိုးက ခေါင်မိုးပေါ် ရောက်နေတာကို နဂါးလေး မြင်လိုက်တဲ့အခါ တက်ရောက်ဖမ်းဆီးလိုက်တယ်\". " +
                "ENDING RULE (very important): NEVER end two segments in a row with the same ending, and never let the whole narration end in only \"လိုက်တယ်\", \"ပါတယ်\" and \"တော့တယ်\" — that sounds like reading sentences aloud. " +
                "Rotate natural spoken endings and shapes: \"…လေ\", \"…ပေါ့\", \"…ရော\", \"…တော့\", \"…မှာပေါ့\", \"…ပြီလေ\", a short question (\"ဘာဖြစ်သွားမယ်ထင်လဲ?\"), an exclamation, or quoted speech (\"\u201cမလုပ်ပါနဲ့\u201d လို့ အော်တားနေတာပေါ့\"). " +
                "Mix sentence lengths: a short punchy segment, then a longer flowing one. Before answering, read your segment endings in order; if any ending repeats back-to-back, rewrite that segment. " +
                "Do not use the same connector in every segment, and do not add connectors just to fill time. Do not translate word for word. Keep names of people and places consistent. Describe the visible actions, emotions, places and objects in detail; never write generic filler like \"ဇာတ်လမ်းက စတင်လိုက်တယ်\" or \"နောက်ခံတေးဂီတသံနဲ့အတူ\" without saying who does what and why. Good style: \"တံငါသည်လေးက ရှင်းစမ်းမှာ ငါးတစ်ကောင် ဖမ်းမိလို့ ချက်စားဖို့ ပြင်လိုက်ပါတယ်\" — a long complete sentence with cause, action and result."
        }
        // အသံထုတ်ချိန်မှာ segment အချိန်ကို speed နဲ့ စားထားလို့ (ဥပမာ speed 1.5 ဆို
        // 6 စက္ကန့် segment က အသံ 4 စက္ကန့်ပဲ ရတယ်) prompt စာပမာဏကို speed အလိုက်
        // လျှော့မှ အသံက သဘာဝအမြန်နှုန်းနဲ့ ဖတ်နိုင်ပြီး scene နောက်မကျဘူး။
        val speedText = String.format(java.util.Locale.US, "%.1f", speed)
        val lenLine = if (narr != 0) {
            "The final narration plays at " + speedText + "x speed, so the reading time for a segment is its length divided by " +
                speedText + " (a 6-second segment gives about " +
                String.format(java.util.Locale.US, "%.1f", 6.0 / speed) +
                " seconds of speech). Write only enough text to be read naturally in that shorter time (" +
                langRates[langIdx()] + " of actual speech), never enough to fill the full segment length. " +
                "Short sentences are better than long ones. Leaving a short pause is better than squeezing in more words."
        } else {
            "The final narration plays at " + speedText + "x speed, so the reading time for a segment is its length divided by " +
                speedText + " (a 6-second segment gives about " +
                String.format(java.util.Locale.US, "%.1f", 6.0 / speed) +
                " seconds of speech). Write at most about " +
                String.format(java.util.Locale.US, "%.0f", 10.0 / speed) +
                " Burmese characters per second of segment time (for example, a 6-second segment: at most about " +
                Math.round(60.0 / speed) + " characters including spaces). " +
                "Use about 65 to 80 percent of that allowance with real story detail (visible action, emotion, reason), never generic filler. " +
                "SHORTER IS FINE and the story may compress or skip minor beats: narration that matches the picture matters more than covering every detail. Never exceed the allowance; text that is too long makes the voice run into the next scene."
        }
        val durSec = durMs / 1000.0
        val durLine = if (durMs > 0) {
            "- CRITICAL: this video is exactly " + String.format(java.util.Locale.US, "%.1f", durSec) +
                " seconds long. No segment may start or end after " +
                String.format(java.util.Locale.US, "%.1f", durSec) +
                " seconds, and the last segment must end at or before " +
                String.format(java.util.Locale.US, "%.1f", maxOf(0.0, durSec - 3.0)) +
                " seconds. Do not invent scenes after the video ends. Before answering, check that the final \"end\" value is not larger than that limit; if it is, your timestamps have drifted late, so re-time every segment against the real scene changes instead of spreading them evenly.\n"
        } else ""
        val sample = if (narr != 0) langSamples[langIdx()] else "မြန်မာစာသား"
        return """$intro

$langLine Use the speech as the main source. Use on-screen text only when nothing is spoken.

$styleLine

Rules:
- MOST IMPORTANT: timing accuracy comes first, writing style second. If a nicer sentence would describe something before it is visible, choose the accurate timing instead. Never summarise the story ahead of the picture.
- Split the narration into segments that follow the scenes of the video. Each segment covers only ONE main action or emotion. Start a new segment every time the action, emotion, person or location on screen changes, so the narration always matches what is visible.
- Each segment is 2 to 5 seconds long. Never combine two different actions or events in one segment; split them into separate segments instead. If one action lasts longer than 5 seconds, split it into consecutive segments that describe its visible progress step by step.
- Do NOT divide the video into equal or near-equal lengths (for example 5, 5, 6, 7, 7 seconds). Segment lengths must follow the real scene changes, so they will naturally be uneven. Before answering, check every segment: at its "start" second, is everything the text mentions already visible on screen? If not, move that segment later or rewrite it to match what is visible then.
- "start" is the exact moment in the video when the action or emotion described in the text first becomes visible, and "end" is when it ends or the next action begins. For example, if the text says she gets angry, "start" must be the moment her anger becomes visible, not earlier or later.
- The text of a segment must describe only what is happening on screen during that segment (the visible action and emotion), not events before or after it. Do not mention an outcome, reaction or result before it is visible on screen. If several things happen in one segment, mention them in the same order they appear on screen, and make sure even the last words of the segment still match the scene at its "end" time. The narration must never run ahead of the picture.
- "start" and "end" are numbers in seconds (for example 12.5). Segments must follow in order with no overlaps and no gaps: the "end" of one segment is the "start" of the next, covering the story from 0.0 to the last story scene.
$durLine- The last segment must finish before any black end screen, credits, logo card or fade-to-black at the end of the video. Never place narration on the end screen: the final line must be spoken over the last story scene and must end before the picture goes black, even if that means ending the narration a few seconds before the video file ends.
- $lenLine
- The "text" of every segment must be in $outLang only.
- Output only a JSON array. No explanations, no markdown, no code fences.

Format:
[
{"start": 0.0, "end": 5.0, "text": "$sample"},
{"start": 5.0, "end": 10.5, "text": "$sample"}
]"""
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun mix(c: Int, other: Int, f: Float): Int {
        val r = (Color.red(c) * (1 - f) + Color.red(other) * f).toInt()
        val g = (Color.green(c) * (1 - f) + Color.green(other) * f).toInt()
        val b = (Color.blue(c) * (1 - f) + Color.blue(other) * f).toInt()
        return Color.rgb(r, g, b)
    }

    private fun glassDrawable(tint: Int, square: Boolean = false): Drawable {
        val r = dp(if (square) 8 else 22).toFloat()
        val base = GradientDrawable().apply {
            cornerRadius = r
            if (tint == 0) {
                setColor(0x33FFFFFF)
            } else {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(110).toFloat()
                setGradientCenter(0.3f, 0.25f)
                colors = intArrayOf(mix(tint, Color.WHITE, 0.35f), tint, mix(tint, Color.BLACK, 0.3f))
            }
            setStroke(dp(1), 0x99FFFFFF.toInt())
        }
        val shine = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x88FFFFFF.toInt(), 0x00FFFFFF, 0x00FFFFFF)
        ).apply { cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        val layers = LayerDrawable(arrayOf<Drawable>(base, shine))
        layers.setLayerInset(1, dp(7), dp(3), dp(7), dp(14))
        return RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), layers, null)
    }

    private fun glassBtn(b: Button, tint: Int, pad: Boolean = true) {
        b.background = glassDrawable(tint, b.tag != "preview")
        b.setTextColor(Color.WHITE)
        b.isAllCaps = false
        b.stateListAnimator = null
        b.setTypeface(null, Typeface.BOLD)
        if (pad) b.setPadding(dp(12), dp(10), dp(12), dp(10))
        if (b.tag != "preview") b.tag = "g"
    }

    private fun applyGlass(v: View) {
        if (v is Button) {
            v.setTypeface(null, Typeface.BOLD)
            if (v.tag == "preview") {
                // Preview အောက် ခလုတ်တွေက ကြီးထားတဲ့အတိုင်း ထားမယ်
            } else {
                if (v.tag != "g") glassBtn(v, glassTints[glassIdx++ % glassTints.size])
                if (v.textSize / resources.displayMetrics.scaledDensity > 13f) v.textSize = 13f
                v.minHeight = dp(46)
                v.minimumHeight = dp(46)
            }
        } else if (v is EditText) {
            v.background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0x40FFFFFF)
                setStroke(dp(1), 0x66FFFFFF)
            }
            v.setTextColor(Color.WHITE)
            v.setHintTextColor(0xAAFFFFFF.toInt())
            v.setPadding(dp(10), dp(8), dp(10), dp(8))
        } else if (v is SeekBar) {
            // ဘားတန်းတွေ ထင်ရှားအောင် အရောင်သတ်မှတ်
            v.progressTintList = ColorStateList.valueOf(ORANGE)
            v.progressBackgroundTintList = ColorStateList.valueOf(0xCCFFFFFF.toInt())
            v.secondaryProgressTintList = ColorStateList.valueOf(0xCCFFFFFF.toInt())
            v.thumbTintList = ColorStateList.valueOf(Color.WHITE)
            v.minimumHeight = dp(36)
        } else if (v is TextView) {
            // စာတန်းတွေ အားလုံး အဖြူရောင် + အရိပ်နဲ့ နောက်ခံပုံပေါ်မှာ ထင်ရှားအောင်
            // (tag "keep" = ကိုယ်ပိုင်အရောင် ထားမယ်၊ ဥပမာ Nara credit စာသား)
            if (v.tag != "keep") v.setTextColor(Color.WHITE)
            v.setTypeface(null, Typeface.BOLD)
            v.setShadowLayer(6f, 0f, 2f, 0xFF000000.toInt())
        } else if (v is ViewGroup) {
            if (v is Spinner) {
                v.background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(0x66000000)
                    setStroke(dp(1), 0x99FFFFFF.toInt())
                }
                v.post {
                    (v.selectedView as? TextView)?.apply {
                        setTextColor(Color.WHITE)
                        setTypeface(null, Typeface.BOLD)
                        setShadowLayer(6f, 0f, 2f, 0xFF000000.toInt())
                    }
                }
            }
            for (i in 0 until v.childCount) applyGlass(v.getChildAt(i))
        }
    }


    private fun loadThemeBitmap(): Bitmap? = try {
        val f = File(filesDir, "theme_bg.jpg")
        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
    } catch (e: Throwable) {
        null
    }

    private fun applyTheme() {
        val bmp = themeBitmap
        if (bmp != null) {
            bgImage.setImageBitmap(bmp)
        } else {
            bgImage.setImageDrawable(
                GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xFF0F1B2D.toInt(), 0xFF2A1740.toInt())
                )
            )
        }
        applyDim()
    }

    private fun applyDim() {
        dimView.setBackgroundColor(Color.argb((themeDim * 255).toInt(), 0, 0, 0))
    }

    private fun pickThemeImage() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(i, themeCode)
    }

    private fun setLang(en: Boolean) {
        isEn = en
        EditState.en = en
        prefs.edit().putString("lang", if (en) "en" else "my").apply()
        buildUi(false)
    }

    private fun buildUi(first: Boolean) {
        if (playing) finishPlay(curMs, request = false)
        val prevInput = if (::input.isInitialized) input.text.toString() else (prefs.getString("input", "") ?: "")
        val prevVideoInfo = if (::videoInfo.isInitialized) videoInfo.text.toString() else null
        val prevStatus = if (::status.isInitialized) status.text.toString() else null
        val prevFrame = if (::preview.isInitialized) preview.frame else null
        targetBtns.clear()
        syncers.clear()
        glassIdx = 0
        if (sampleText == "@@S@@" || sampleText == t("စာတန်း နမူနာ", "Sample subtitle") || sampleText == "Sample subtitle") {
            sampleText = t(t("စာတန်း နမူနာ", "Sample subtitle"), "Sample subtitle")
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }

        videoInfo = TextView(this).apply {
            text = t("ဗီဒီယို မရွေးရသေးပါ", "No video selected")
            textSize = 16f
        }
        val pickBtn = Button(this).apply {
            text = t("ဗီဒီယိုရွေးမယ်", "Choose video")
            setOnClickListener { pickVideo() }
        }
        input = EditText(this).apply {
            hint = t("Gemini ပေးတဲ့ JSON ကို ဒီမှာ paste လုပ်ပါ", "Paste the Gemini JSON here")
            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.postDelayed({
                        v.requestRectangleOnScreen(
                            android.graphics.Rect(0, 0, v.width, v.height + dp(340)), false
                        )
                    }, 450)
                }
            }
            minLines = 4
            gravity = Gravity.TOP
        }
        val modelBtn = Button(this).apply {
            text = t("Model zip ရွေးမယ်", "Choose model zip")
            setOnClickListener { pickModel() }
        }
        val downloadBtn = Button(this).apply {
            text = t("Voice clone engine download လုပ်မယ်", "Download voice clone engine")
            setOnClickListener { downloadModelPack() }
        }
        val cloneScript = TextView(this).apply {
            text = t(
                "ကိုယ့်အသံ clone လုပ်ရန် — တိတ်ဆိတ်တဲ့နေရာမှာ ဖုန်းကို ပါးစပ်နဲ့ တစ်ပေလောက်အကွာထားပြီး အောက်ကစာကို recap ဖတ်တဲ့အသံမျိုးနဲ့ ၈–၁၀ စက္ကန့်လောက် ဖတ်သွင်းပါ:\n" +
                    "မင်္ဂလာပါ။ ဒီနေ့တော့ စိတ်ဝင်စားဖို့ကောင်းတဲ့ ဇာတ်လမ်းလေးတစ်ခုကို အကျဉ်းချုပ် ပြောပြပေးသွားမှာပါ။ " +
                    "ဇာတ်လမ်းရဲ့ အစပိုင်းမှာတော့ အဓိကဇာတ်ကောင်ဟာ သာမန်ဘဝလေးကို ဖြတ်သန်းနေခဲ့ပါတယ်။ " +
                    "ဒါပေမဲ့ တစ်နေ့မှာတော့ မမျှော်လင့်ထားတဲ့ အဖြစ်အပျက်တစ်ခု ဖြစ်လာခဲ့ပြီး သူ့ဘဝ တစ်ခုလုံး ပြောင်းလဲသွားခဲ့ပါတယ်။ " +
                    "အခက်အခဲတွေ အများကြီးနဲ့ ရင်ဆိုင်ရပေမဲ့ သူဟာ လက်မလျှော့ဘဲ ကြိုးစားခဲ့ပါတယ်။ " +
                    "နောက်ဆုံးမှာတော့ ဘာတွေ ဆက်ဖြစ်လာမလဲဆိုတာ အတူတူ ကြည့်လိုက်ကြရအောင်။",
                "To clone your voice: in a quiet place, hold the phone about a foot from your mouth " +
                    "and read the Burmese script in the app (switch to Myanmar) in your recap voice for 8-10 seconds. " +
                    "Or pick a clean recording of your voice with the button below."
            )
            textSize = 14f
        }
        val recBtn = Button(this).apply {
            text = if (recorder != null) t("ရပ်မယ်", "Stop")
            else t("အသံသွင်းမယ် (ကိုယ့်အသံ)", "Record my voice")
            setOnClickListener { toggleRecord() }
        }
        recordBtn = recBtn
        val pickVoiceBtn = Button(this).apply {
            text = t("အသံဖိုင် ရွေးမယ်", "Pick voice audio file")
            setOnClickListener { pickVoiceFile() }
        }
        val previewVoiceBtn = Button(this).apply {
            text = t("ကိုယ့်အသံ စမ်းနားထောင်မယ်", "Preview my cloned voice")
            setOnClickListener { previewVoice() }
        }
        val f5Label = label(t("F5 အသံ Clone (ပိုတူတဲ့ model အကြီး — speed test)",
            "F5 voice clone (bigger, closer model — speed test)"))
        val f5DownloadBtn = Button(this).apply {
            text = t("F5 engine download လုပ်မယ် (~425 MB)", "Download F5 engine (~425 MB)")
            setOnClickListener { downloadF5Pack() }
        }
        val f5Script = TextView(this).apply {
            text = t("ကိုယ်ပိုင်အသံ ၁၀-၁၅ စက္ကန့် Voice clone အတွက် Voice clone အသံသွင်းမယ်ကိုနှိပ်ပါ",
                "For your own voice (10-15 seconds) for Voice clone, tap Voice clone record.")
            textSize = 14f
        }
        val f5RecBtn = Button(this).apply {
            text = t("Voice clone အတွက်အသံသွင်းမယ်", "Voice clone record")
            setOnClickListener { toggleF5Record() }
        }
        f5RecordBtn = f5RecBtn
        val f5PreviewBtn = Button(this).apply {
            text = t("ကိုယ့်အသံဖိုင်တင်မယ်", "Upload my voice file")
            setOnClickListener { pickF5VoiceFile() }
        }
        val speedLabel = TextView(this).apply {
            text = t(t("မြန်နှုန်း ${Math.round(speed * 10) / 10.0}x", "Speed ${Math.round(speed * 10) / 10.0}x"), "Speed ${Math.round(speed * 10) / 10.0}x")
            textSize = 16f
        }
        val speedBar = SeekBar(this).apply {
            max = 20
            progress = Math.round((speed - 1.0) / 0.1).toInt().coerceIn(0, 20)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
                    speed = 1.0 + p * 0.1
                    speedLabel.text = t("မြန်နှုန်း ${Math.round(speed * 10) / 10.0}x", "Speed ${Math.round(speed * 10) / 10.0}x")
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}

                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        val cfgLabel = TextView(this).apply {
            text = t("အသံတူညီမှု (CFG) $cfgVal — မြှင့်လေ ကိုယ့်အသံနဲ့ တူလေ၊ အရမ်းမြှင့်ရင် အသံပျက်နိုင်",
                "Voice similarity (CFG) $cfgVal — higher is closer to your voice, too high may distort")
            textSize = 14f
        }
        val cfgBar = SeekBar(this).apply {
            max = 8
            progress = Math.round((cfgVal - 3.0f) / 0.5f).coerceIn(0, 8)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
                    cfgVal = 3.0f + p * 0.5f
                    prefs.edit().putFloat("cfg", cfgVal).apply()
                    cfgLabel.text = t("အသံတူညီမှု (CFG) $cfgVal — မြှင့်လေ ကိုယ့်အသံနဲ့ တူလေ၊ အရမ်းမြှင့်ရင် အသံပျက်နိုင်",
                        "Voice similarity (CFG) $cfgVal — higher is closer to your voice, too high may distort")
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        val speakBtn = Button(this).apply {
            text = t("ကိုယ့်အသံနဲ့ ဖတ်မယ်", "Read in my voice")
            setOnClickListener { speak() }
        }
        val stopBtn = Button(this).apply {
            text = t("အသံထုတ်တာရပ်မယ်", "Stop voice generation")
            visibility = if (voiceGenRunning) View.VISIBLE else View.GONE
            setOnClickListener { confirmStopVoice() }
        }
        stopVoiceBtn = stopBtn
        // ---------- Nara Mini v1 voices ----------
        val naraLabel = label(t("━━ Nara အသံများ ━━", "━━ Nara voices ━━"))
        val naraCredit = TextView(this).apply {
            text = "Nara mini version 1 ကိုအခမဲ့ပေးသုံးတဲ့ Yee Nyuun ကို Credit ပေးပါတယ်"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFC107.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            tag = "keep"
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0x66000000)
                setStroke(dp(2), 0xFFFFC107.toInt())
            }
        }
        val naraEngineLabel = label(t("Narration အသံ ရွေးမယ်", "Choose narration voice"))
        val naraNames = listOf(t("F5 ကိုယ့်အသံ Clone", "F5 my voice clone")) +
            NaraEngine.VOICES.map { "Nara — " + it.nameMy }
        val naraSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item, naraNames
            )
            setSelection(
                (NaraEngine.VOICES.indexOfFirst { it.id == naraVoice } + 1).coerceIn(0, naraNames.size - 1)
            )
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    naraVoice = if (pos == 0) "" else NaraEngine.VOICES[pos - 1].id
                    prefs.edit().putString("nara_voice", naraVoice).apply()
                    speakBtn.text = speakLabel()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        val naraVoiceBtns = NaraEngine.VOICES.map { voice ->
            Button(this).apply {
                text = naraVoiceBtnText(voice)
                setOnClickListener {
                    if (NaraEngine.isInstalled(naraDir(voice.id))) naraPreview(voice)
                    else downloadNaraVoice(voice, this)
                }
            }
        }
        val clearJsonBtn = Button(this).apply {
            text = t("JSON ဖျက်မယ်", "Clear JSON")
            setOnClickListener { clearJson() }
        }
        // ယာယီ: ရုပ်ပြ/အသံကိစ္စ မပြီးမချင်း JSON ကို Cuty ဆီ ပို့ဖို့ လွယ်အောင်
        val copyJsonBtn = Button(this).apply {
            text = "JSON copy"
            setOnClickListener {
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("json", input.text.toString()))
                status.text = t("JSON copy ပြီးပါပြီ ✅ Cuty ဆီ paste လုပ်လို့ ရပါပြီ", "JSON copied ✅ You can paste it to Cuty")
            }
        }
        val mergeBtn = Button(this).apply {
            text = t("ဗီဒီယိုပေါင်းမယ်", "Merge video")
            glassBtn(this, 0xFFE53935.toInt())
            setOnClickListener { burnVideo() }
        }
        status = TextView(this).apply {
            text = t("Model စစ်နေသည်...", "Checking model...")
            textSize = 15f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

        layout.addView(videoInfo)
        layout.addView(pickBtn)
        layout.addView(Button(this).apply {
            text = t("ဗီဒီယို ဖယ်မယ်", "Remove video")
            setOnClickListener { clearVideo() }
        })
        layout.addView(label(t("အသံ + စာတန်း ဘာသာစကား (ထွက်ရှိမယ့်)", "Narration + subtitle language (output)")))
        val narrNames = listOf(
            t("မြန်မာ (ကိုယ့်အသံ)", "Myanmar (my own voice)"),
            t("English US (ဖုန်း TTS)", "English US (phone TTS)"),
            t("Chinese 中文 (ဖုန်း TTS)", "Chinese 中文 (phone TTS)"),
            t("Korean 한국어 (ဖုန်း TTS)", "Korean 한국어 (phone TTS)"),
            t("Japanese 日本語 (ဖုန်း TTS)", "Japanese 日本語 (phone TTS)"),
            t("Hindi / India हिन्दी (ဖုန်း TTS)", "Hindi / India हिन्दी (phone TTS)"),
            t("Thai ไทย (ဖုန်း TTS)", "Thai ไทย (phone TTS)"),
            t("Tamil தமிழ் (ဖုန်း TTS)", "Tamil தமிழ் (phone TTS)"),
            t("Bengali বাংলা (ဖုန်း TTS)", "Bengali বাংলা (phone TTS)"),
            t("Vietnamese Tiếng Việt (ဖုန်း TTS)", "Vietnamese Tiếng Việt (phone TTS)")
        )
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, narrNames)
            setSelection(narr.coerceIn(0, narrNames.size - 1))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    narr = pos
                    prefs.edit().putInt("narr", pos).apply()
                    speakBtn.text = speakLabel()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        speakBtn.text = speakLabel()
        layout.addView(Button(this).apply {
            text = t("အသံ ရွေးမယ် (Male / Female)", "Choose voice (Male / Female)")
            setOnClickListener { pickEnglishVoice() }
        })
        layout.addView(Button(this).apply {
            text = t("ဖုန်း TTS Settings (အသံ download)", "Phone TTS settings (download voices)")
            setOnClickListener { openTtsData() }
        })
        layout.addView(label(t("Gemini Prompt (ဗီဒီယိုဘာသာစကား)", "Gemini prompt (video language)")))
        val promptLangs = listOf(
            t("အလိုအလျောက် သိမယ် (အကုန်)", "Auto detect (all)"),
            "Chinese (中文)", "English", "Thai (ไทย)", "Korean (한국어)",
            "Hindi (हिन्दी)", "Tamil (தமிழ்)", "Bengali (বাংলা)", "Japanese (日本語)",
            "Cantonese (粵語)", "Telugu (తెలుగు)", "Indonesian", "Filipino"
        )
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, promptLangs)
            setSelection(promptLang.coerceIn(0, promptLangs.size - 1))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    promptLang = pos
                    prefs.edit().putInt("prompt_lang", pos).apply()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }.also { promptLangSpinner = it })
        layout.addView(Button(this).apply {
            text = t("အသံစာသား အချိန်ထုတ်မယ် (Whisper)", "Extract speech lines with times (Whisper)")
            setOnClickListener { runAsr() }
        })
        layout.addView(Button(this).apply {
            text = t("Video + Whisper အချိန် Gemini ဆီ ပို့မယ် (အကောင်းဆုံး)", "Send video + Whisper times to Gemini (best)")
            setOnClickListener { sendVideoAndAsrToGemini() }
        })
        layout.addView(Button(this).apply {
            text = t("Video အပိုင်း Gemini ဆီ ပို့မယ် (ဗီဒီယိုရှည်အတွက်)", "Send video part to Gemini (for long videos)")
            setOnClickListener { sendSplitPart() }
        }.also { splitSendBtn = it })
        layout.addView(Button(this).apply {
            text = t("Video အပိုင်း အဖြေ Paste လုပ်မယ်", "Paste video part answer")
            setOnClickListener { pasteSplitAnswer() }
        }.also { splitPasteBtn = it })
        // စာသား Prompt အပိုင်းခွဲ ခလုတ်တွေ ဖျက်ထားသည် (အရေးအသား တိုလို့၊ ခလုတ်ရှုပ်လို့)
        layout.addView(Button(this).apply {
            text = t("Clipboard ကနေ JSON ထည့်မယ်", "Paste JSON from clipboard")
            setOnClickListener { pasteJsonFromClipboard() }
        })
        layout.addView(input)
        layout.addView(rowOf(clearJsonBtn, copyJsonBtn))
        sectionViews[10] = f5Label
        layout.addView(f5Label)
        layout.addView(f5DownloadBtn)
        layout.addView(f5Script)
        layout.addView(rowOf(f5RecBtn, f5PreviewBtn))
        sectionViews[11] = naraLabel
        layout.addView(naraLabel)
        layout.addView(naraCredit)
        sectionViews[9] = naraEngineLabel
        layout.addView(naraEngineLabel)
        layout.addView(naraSpinner)
        val naraDownloadHeader = label(t("━━ Nara အသံ download / စမ်းနားထောင် ━━", "━━ Nara voice download / preview ━━"))
        layout.addView(naraDownloadHeader)
        layout.addView(rowOf(naraVoiceBtns[0], naraVoiceBtns[1]))
        layout.addView(rowOf(naraVoiceBtns[2], naraVoiceBtns[3]))
        val generateHeader = label(t("━━ အသံထုတ် / ဗီဒီယိုပေါင်း ━━", "━━ Generate voice / merge video ━━"))
        layout.addView(generateHeader)
        layout.addView(speedLabel)
        layout.addView(seekRow(speedBar))
        layout.addView(speakBtn)
        layout.addView(stopBtn)
        layout.addView(mergeBtn)
        layout.addView(Button(this).apply {
            text = t("ဗီဒီယိုသိမ်းမယ်", "Save video")
            setOnClickListener { saveVideoFile(File(filesDir, "recap.mp4"), "recap_") }
        })
        sectionViews[12] = label("━━ Fairuse ━━")
        layout.addView(sectionViews[12])
        layout.addView(label(t("ပုံရပ်ချိန် (စက္ကန့်)", "Freeze time (seconds)")))
        val fuFreezeOpts = listOf(1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 3.5f, 4.0f, 4.5f, 5.0f)
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                fuFreezeOpts.map { String.format(java.util.Locale.US, "%.1f", it) + t(" စက္ကန့်", " s") })
            setSelection(fuFreezeOpts.indexOfFirst { it == fuFreeze }.coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    fuFreeze = fuFreezeOpts[pos]
                    prefs.edit().putFloat("fu_freeze", fuFreeze).apply()
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        layout.addView(CheckBox(this).apply {
            text = t("Fade out သုံးမယ် (ပြကွက်အဆုံးမှာ)", "Use fade out (at the end of each scene)")
            isChecked = fuFadeOn
            setOnCheckedChangeListener { _, c -> fuFadeOn = c; prefs.edit().putBoolean("fu_fade", c).apply() }
        })
        layout.addView(CheckBox(this).apply {
            text = t("Zoom in သုံးမယ် (ပုံရပ်ချိန်မှာ ဖြည်းဖြည်းချဲ့)", "Use zoom in (slow zoom on freeze)")
            isChecked = fuZoomOn
            setOnCheckedChangeListener { _, c -> fuZoomOn = c; prefs.edit().putBoolean("fu_zoom", c).apply() }
        })
        layout.addView(CheckBox(this).apply {
            text = t("Slow motion သုံးမယ်", "Use slow motion")
            isChecked = fuSlowOn
            setOnCheckedChangeListener { _, c -> fuSlowOn = c; prefs.edit().putBoolean("fu_slow", c).apply() }
        })
        layout.addView(CheckBox(this).apply {
            text = t("Flip — Fairuse မှာ အတည့်ပဲပြမယ်", "Flip - always upright in Fairuse")
            isChecked = fuFlipUpright
            setOnCheckedChangeListener { _, c -> fuFlipUpright = c; prefs.edit().putBoolean("fu_flip_upright", c).apply() }
        })
        layout.addView(Button(this).apply {
            text = t("Fairuse နဲ့ ထုတ်မယ်", "Export with Fairuse")
            glassBtn(this, 0xFF8E24AA.toInt())
            setOnClickListener { fairuseExport() }
        })
        layout.addView(Button(this).apply {
            text = t("Save (Fairuse ဗီဒီယို → Gallery)", "Save (Fairuse video → Gallery)")
            setOnClickListener { saveVideoFile(File(filesDir, "fairuse.mp4"), "fairuse_", stayOnPage = true) }
        })
        layout.addView(label(t("━━ Thumbnail ━━", "━━ Thumbnail ━━")))
        layout.addView(Button(this).apply {
            text = t("Thumbnail ထုတ်မယ် ➜", "Make thumbnail ➜")
            glassBtn(this, 0xFF00897B.toInt())
            setOnClickListener { openThumbPage(true) }
        })
        refreshChunkBtns()
        refreshSplitBtns()
        createPreview()
        buildSubtitleUi(layout)
        frameSections(layout)

        status.maxLines = 4
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 4, 12, 0)
        }
        topRow.addView(
            TextView(this).apply {
                text = "CineCut"
                textSize = 14f
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        listOf("မြန်မာ" to false, "English" to true).forEach { (name, en) ->
            topRow.addView(Button(this).apply {
                text = name
                textSize = 11f
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                glassBtn(this, if (isEn == en) ORANGE else 0, false)
                setPadding(24, 4, 24, 4)
                setOnClickListener { if (isEn != en) setLang(en) }
            })
        }
        root.addView(topRow)
        // Preview still image and playback TextureView share ONE FrameLayout
        // at the top, the TextureView overlaying the preview exactly. (As
        // separate LinearLayout children, bringToFront() moved playback to
        // the end of the root, so it appeared at the bottom of the screen.)
        // TextureView, NOT VideoView/SurfaceView: a SurfaceView's video
        // surface ignores view transforms, so scaleX=-1 never mirrored the
        // picture (flip ON still played upright). TextureView content is a
        // normal texture, so the mirror in applyPlayTransform() works.
        val previewBox = FrameLayout(this)
        preview.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        previewBox.addView(preview)
        val vv = TextureView(this).apply {
            visibility = View.GONE
        }
        playTexture = vv
        previewBox.addView(
            vv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        )
        root.addView(
            previewBox,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        root.addView(targetRow)
        playRowView = buildPlayRow()
        root.addView(playRowView)
        root.addView(status)
        // control တစ်ခုနဲ့တစ်ခု မကပ်အောင် အကွာအဝေး ထည့်ပေး
        for (i in 0 until layout.childCount) {
            val child = layout.getChildAt(i)
            val lp = child.layoutParams as? LinearLayout.LayoutParams ?: continue
            if (lp.topMargin < dp(5)) lp.topMargin = dp(5)
            if (lp.bottomMargin < dp(5)) lp.bottomMargin = dp(5)
            child.layoutParams = lp
        }
        // Framed boxes -> one page per setting. Main page keeps the workflow:
        // video choose, language, Gemini/JSON, generate/merge/save, thumbnail entry.
        pageScrolls.clear()
        val pageLayouts = HashMap<Int, LinearLayout>()
        fun pageLayoutFor(page: Int): LinearLayout {
            pageLayouts[page]?.let { return it }
            val pl = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                if (page == PAGE_MAIN) setPadding(32, 24, 32, 32)
                else setPadding(16, 8, 16, 12)
            }
            val sv = if (page == 14) SwipeScrollView(this).apply {
                onSwipe = { dir -> showSubPanel(subPanel + dir) }
            } else ScrollView(this)
            sv.addView(pl)
            pageLayouts[page] = pl
            pageScrolls[page] = sv
            return pl
        }
        val boxes = ArrayList<View>()
        for (i in 0 until layout.childCount) boxes.add(layout.getChildAt(i))
        layout.removeAllViews()
        for (box in boxes) {
            val header = findHeaderView(box)
            val headerText = (header as? TextView)?.text?.toString() ?: ""
            var page = PAGE_MAIN
            for (i in sectionViews.indices) {
                if (header != null && header === sectionViews[i]) { page = i; break }
            }
            if (page == 5) page = 0 // subtitle + font share one box/page
            if (header === capHeader) page = 14 // captions live in marquee page (swipe)
            if (header === naraDownloadHeader) page = 11
            if (header === generateHeader) page = PAGE_MAIN
            if (headerText.startsWith("━━ Thumbnail")) page = PAGE_MAIN
            pageLayoutFor(page).addView(box)
        }
        pageLayouts[14]?.let { setupSubPanels(it) }
        for ((_, sv) in pageScrolls) {
            root.addView(sv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        // Thumbnail ကို သီးခြားစာမျက်နှာအဖြစ် ခွဲထား
        val thumbLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 12)
        }
        buildThumbnailUi(thumbLayout)
        for (i in 0 until thumbLayout.childCount) {
            val child = thumbLayout.getChildAt(i)
            val lp = child.layoutParams as? LinearLayout.LayoutParams ?: continue
            if (lp.topMargin < dp(5)) lp.topMargin = dp(5)
            if (lp.bottomMargin < dp(5)) lp.bottomMargin = dp(5)
            child.layoutParams = lp
        }
        thumbScroll = ScrollView(this)
        thumbScroll.addView(thumbLayout)
        root.addView(thumbScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        applyThumbPage()
        val frame = FrameLayout(this)
        bgImage = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        dimView = View(this)
        val fill = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        frame.addView(bgImage, fill)
        frame.addView(dimView, FrameLayout.LayoutParams(fill))
        frame.addView(root, FrameLayout.LayoutParams(fill))
        setContentView(frame)
        applyTheme()
        status.setBackgroundColor(0x66000000)
        applyGlass(root)
        // Setting pages: compact controls so the whole page fits below the
        // (shrunk) preview without scrolling. Main page keeps normal sizes.
        for ((page, sv) in pageScrolls) {
            if (page != PAGE_MAIN) compactPage(sv)
        }
        compactPage(thumbScroll)
        applyPageVisibility()
        showSubPanel(subPanel) // repaint tabs after applyGlass/compact

        input.setText(prevInput)
        if (prevVideoInfo != null && videoUri != null) videoInfo.text = prevVideoInfo
        prevFrame?.let { preview.frame = it }
        seekBar.max = maxOf(1, (durMs / 100).toInt())
        seekBar.progress = (curMs / 100).toInt().coerceIn(0, seekBar.max)
        timeText.text = fmtMs(curMs) + "/" + fmtMs(durMs)
        playBtn.text = if (playing) "⏸" else "▶"
        if (!first && prevStatus != null) {
            status.text = prevStatus
        } else if (TtsEngine.isModelInstalled(modelDir()) && TtsEngine.isVoiceInstalled(voiceFile())) {
            status.text = t("Model နဲ့ ကိုယ့်အသံ အဆင်သင့်ပါ ✅", "Model and your voice are ready ✅")
        } else if (TtsEngine.isModelInstalled(modelDir())) {
            status.text = t(
                "Model အဆင်သင့်ပါ — ကိုယ့်အသံကို အသံသွင်းပြီး clone လုပ်ပါ",
                "Model ready — record your voice to clone it"
            )
        } else {
            status.text = t(
                "Voice clone engine ကို အရင် download လုပ်ပါ",
                "Download the voice clone engine first"
            )
        }
    }

    private fun modelDir() = File(filesDir, "model")

    private fun voiceFile() = File(File(filesDir, "voice"), "ref_c.bin")

    private fun audioFile() = File(filesDir, "voice.wav")

    // ဗီဒီယိုထဲက အသံ track ကို ပြန်ရေးမလုပ်ဘဲ m4a အဖြစ် ထုတ်ပြီး MediaStore (Music/CineCut) ထဲ ထည့်သည်
    private fun extractAudioToMediaStore(video: Uri): Uri {
        val tmp = File(cacheDir, "gem_audio.m4a")
        tmp.delete()
        val ex = MediaExtractor()
        try {
            ex.setDataSource(this, video, null)
            var idx = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    idx = i
                    fmt = f
                    break
                }
            }
            if (idx < 0 || fmt == null) {
                throw IllegalStateException(t("ဒီဗီဒီယိုမှာ အသံ မပါပါ", "This video has no audio track"))
            }
            val mime = fmt.getString(MediaFormat.KEY_MIME)
            if (mime != "audio/mp4a-latm") {
                throw IllegalStateException(t("အသံပုံစံ ($mime) ကို မထုတ်နိုင်ပါ (AAC မဟုတ်)", "Unsupported audio format ($mime), not AAC"))
            }
            ex.selectTrack(idx)
            val mux = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val ti = mux.addTrack(fmt)
            mux.start()
            val buf = ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            while (true) {
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, n, ex.sampleTime, flags)
                mux.writeSampleData(ti, buf, info)
                ex.advance()
            }
            mux.stop()
            mux.release()
        } finally {
            ex.release()
        }
        // အရင်ထုတ်ထားတဲ့ အသံဖိုင်အဟောင်းတွေ ရှင်း
        try {
            contentResolver.delete(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Audio.Media.DISPLAY_NAME + " LIKE ?",
                arrayOf("CineCut_audio_%")
            )
        } catch (e: Throwable) {
        }
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "CineCut_audio_" + System.currentTimeMillis() + ".m4a")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/CineCut")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val out = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore insert failed")
        contentResolver.openOutputStream(out)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
        val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
        contentResolver.update(out, done, null, null)
        tmp.delete()
        return out
    }

    private fun clipboardSet(text: String) {
        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("prompt", text))
    }

    private fun shareToGemini() {
        val video = videoUri
        if (video == null) {
            status.text = t("ဗီဒီယို အရင်ရွေးပါ", "Choose a video first")
            return
        }
        if (android.os.Build.VERSION.SDK_INT < 29) {
            status.text = t("ဒီလုပ်ဆောင်ချက်က Android 10 နဲ့အထက် လိုပါတယ်", "This feature needs Android 10 or newer")
            return
        }
        val promptText = buildGeminiPrompt(promptLang, true)
        clipboardSet(promptText)
        runJob(t("အသံ ထုတ်နေသည်...", "Extracting audio...")) {
            val audio = extractAudioToMediaStore(video)
            runOnUiThread {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "audio/mp4"
                    putExtra(Intent.EXTRA_STREAM, audio)
                    putExtra(Intent.EXTRA_TEXT, promptText)
                    clipData = android.content.ClipData.newRawUri("", audio)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val gem = Intent(send).setPackage("com.google.android.apps.bard")
                try {
                    startActivity(gem)
                } catch (e: Exception) {
                    try {
                        startActivity(Intent.createChooser(send, "Gemini"))
                    } catch (e2: Exception) {
                        status.text = t("Share မဖွင့်နိုင်ပါ ❌ ${e2.message}", "Can't open share ❌ ${e2.message}")
                    }
                }
            }
            t(
                "အသံ ထုတ်ပြီး Gemini ကို ဖွင့်ပါပြီ ✅\nPrompt ကိုလည်း clipboard ထဲ ကူးထားပါတယ်။ Gemini မှာ prompt မပါရင် paste လုပ်ပြီး ပို့ပါ။ အဖြေ JSON ကို copy လုပ်ပြီး ပြန်လာပါ",
                "Audio ready, Gemini opened ✅\nThe prompt is also on the clipboard. If the prompt is missing in Gemini, paste it and send. Copy the JSON answer, then come back"
            )
        }
    }

    // Resolution လျှော့ထားတဲ့ ဗီဒီယိုကို Gallery (Movies/CineCut) ထဲ သိမ်းပြီး Uri ပြန်ပေးသည်။
    // အရင် Gemini အတွက် ထုတ်ထားတဲ့ ဖိုင်အဟောင်းတွေကို ရှင်းပစ်သည် (နေရာမစားအောင်)။
    private fun saveGeminiVideoToGallery(src: File): Uri {
        try {
            contentResolver.delete(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Video.Media.DISPLAY_NAME + " LIKE ?",
                arrayOf("CineCut_gemini_%")
            )
        } catch (e: Throwable) {
        }
        val name = "CineCut_gemini_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/CineCut")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException(t("Gallery ထဲ မဖန်တီးနိုင်ပါ", "Couldn't create the Gallery entry"))
        contentResolver.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
        val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        contentResolver.update(uri, done, null, null)
        return uri
    }

    // မူရင်းဗီဒီယိုက 100 MB ကျော်လို့ Gemini ကို တိုက်ရိုက်ပို့မရတဲ့အခါ:
    // ကြာချိန်အလိုက် bitrate/resolution ချိန်ပြီး (အသံ 96 kbps မချုံ့) ဖိုင်ကို
    // ~85 MB အောက်မှာ ထားသည်။ 90 MB ကျော်နေသေးရင် ထပ်ချုံ့ပြီး ပြန် encode သည်။ ပြီးရင် Gallery ထဲ Auto Save လုပ်ပြီး
    // အဲဒီ Gallery ဖိုင်ကိုပဲ Prompt နဲ့အတူ Gemini app ဆီ တိုက်ရိုက်ပို့သည်။
    // တိုက်ရိုက်ပို့မရရင်လည်း Gallery (Movies/CineCut) ကနေ ရွေးပို့နိုင်သည်။
    private fun shareVideoToGemini(promptOverride: String? = null, clipStartMs: Long = 0L, clipEndMs: Long = 0L, guideAfterSend: String? = null) {
        val video = videoUri
        if (video == null) {
            status.text = t("ဗီဒီယို အရင်ရွေးပါ", "Choose a video first")
            return
        }
        if (busy) {
            status.text = t("အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ", "Busy, please wait")
            return
        }
        if (Build.VERSION.SDK_INT < 29) {
            status.text = t("ဒီလုပ်ဆောင်ချက်က Android 10 နဲ့အထက် လိုပါတယ်", "This feature needs Android 10 or newer")
            return
        }
        if (vidW <= 0 || vidH <= 0) {
            status.text = t("ဗီဒီယိုအချက်အလက် မဖတ်ရသေးပါ။ ခဏစောင့်ပြီး ပြန်နှိပ်ပါ", "Video info isn't loaded yet. Wait a moment and tap again")
            return
        }
        stopPlayer()
        stopPlay()
        // ဗီဒီယိုကိုယ်တိုင် ပို့တာမို့ audio-only prompt မဟုတ်ဘဲ ပုံမှန် video prompt ကို သုံးသည်
        val promptText = promptOverride ?: buildGeminiPrompt(promptLang, false)
        clipboardSet(promptText)
        // ကြာချိန်: durMs မရသေးရင် metadata ကနေ တိုက်ရိုက်ဖတ်သည်။
        // လုံးဝမရရင် ရှည်တယ်လို့ ယူဆပြီး သေးသေးချုံ့သည် (Gemini လက်ခံဖို့ အဓိက)။
        var durSec = durMs / 1000.0
        if (durSec <= 0) {
            try {
                val r = MediaMetadataRetriever()
                r.setDataSource(this, video)
                durSec = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
                r.release()
            } catch (e: Throwable) {
            }
        }
        if (durSec <= 0) durSec = 600.0
        if (clipEndMs > clipStartMs) durSec = (clipEndMs - clipStartMs) / 1000.0
        // ပစ်မှတ် ~85 MB (Gemini ကန့်သတ်ချက် 100 MB အောက် လုံခြုံသောအကွာ)။
        // အသံကို 96 kbps AAC အတိုင်း မချုံ့ဘဲ ထားသည် (စကားသံ ပီသဖို့၊ Whisper က
        // အချိန်/စာသားကို မူရင်းအရည်အသွေးနဲ့ ထုတ်ထားပြီးသား၊ Gemini က မြင်ကွင်းကြည့်ဖို့ အဓိက)။
        // ရုပ်ပိုင်းကိုပဲ ကြာချိန်အလိုက် ချုံ့သည်။ ဥပမာ ၁၀ မိနစ်: ရုပ် ~1.0 Mbps + အသံ 96 kbps။
        val videoBitrate = ((85_000_000.0 * 8 / durSec) - 96_000).toInt().coerceIn(300_000, 2_500_000)
        // bitrate အလိုက် resolution အဆင့် (တိုတဲ့ဘက်၊ မူရင်းထက် မကြီးစေရ)
        val shortSide = when {
            videoBitrate >= 1_800_000 -> 480
            videoBitrate >= 900_000 -> 360
            videoBitrate >= 550_000 -> 320
            else -> 270
        }
        geminiEncodeAttempt(video, promptText, promptOverride, durSec, videoBitrate, shortSide, 0, clipStartMs, clipEndMs, guideAfterSend)
    }

    // Gemini အတွက် တစ်ကြိမ် encode လုပ်သည်။ ထွက်လာတဲ့ဖိုင် 90 MB ကျော်နေသေးရင်
    // bitrate/resolution ထပ်လျှော့ပြီး အလိုအလျောက် ပြန် encode သည် (အများဆုံး ၃ ကြိမ်)။
    private fun geminiEncodeAttempt(
        video: Uri,
        promptText: String,
        promptOverride: String?,
        durSec: Double,
        videoBitrate: Int,
        shortSide: Int,
        attempt: Int,
        clipStartMs: Long = 0L,
        clipEndMs: Long = 0L,
        guideAfterSend: String? = null
    ) {
        val scale = minOf(1.0, shortSide.toDouble() / minOf(vidW, vidH))
        val outW = maxOf(2, (vidW * scale).toInt() / 2 * 2)
        val outH = maxOf(2, (vidH * scale).toInt() / 2 * 2)
        val estMb = (videoBitrate + 96_000) * durSec / 8 / 1024 / 1024
        // CBR မဖြစ်မနေ: VBR ဆိုရင် encoder က ပစ်မှတ် bitrate ကို အများကြီး ကျော်သွားပြီး
        // ၁၀ မိနစ်စာမှာ 100 MB ကျော်သွားခဲ့သည်။
        val encoderFactory = DefaultEncoderFactory.Builder(this)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(videoBitrate)
                    .setBitrateMode(android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                    .build()
            )
            .setRequestedAudioEncoderSettings(
                AudioEncoderSettings.Builder().setBitrate(96_000).build()
            )
            .setEnableFallback(true)
            .build()
        val mediaItem = if (clipEndMs > clipStartMs) {
            val clip = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(clipStartMs)
                .setEndPositionMs(clipEndMs)
                .build()
            MediaItem.Builder().setUri(video).setClippingConfiguration(clip).build()
        } else MediaItem.fromUri(video)
        val item = EditedMediaItem.Builder(mediaItem)
            .setEffects(
                Effects(
                    emptyList<AudioProcessor>(),
                    listOf<androidx.media3.common.Effect>(
                        Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT)
                    )
                )
            )
            .build()
        val tmp = File(cacheDir, "gemini_video.mp4")
        tmp.delete()
        busy = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status.text = t(
            "Gemini အတွက် ဗီဒီယို လျှော့နေသည် (${outW}x${outH}, ~${String.format(Locale.US, "%.0f", estMb)} MB ခန့်)... 0%\n(ဖုန်း screen ကို ဖွင့်ထားပါ)",
            "Reducing video for Gemini (${outW}x${outH}, ~${String.format(Locale.US, "%.0f", estMb)} MB)... 0%\n(Keep the phone screen on)"
        )
        try {
            runTransformer(
                t("Gemini အတွက် ဗီဒီယို လျှော့နေသည် (${outW}x${outH})...", "Reducing video for Gemini (${outW}x${outH})..."),
                { it.start(item, tmp.absolutePath) },
                encoderFactory
            ) {
                    val outBytes = tmp.length()
                    if (outBytes > 90_000_000 && attempt < 2) {
                        val ratio = 75_000_000.0 / outBytes
                        val nextBitrate = maxOf(250_000, (videoBitrate * ratio).toInt())
                        val nextShort = when {
                            shortSide > 360 -> 360
                            shortSide > 270 -> 270
                            else -> 216
                        }
                        status.text = t(
                            "ဖိုင်က ${String.format(Locale.US, "%.1f", outBytes / 1024.0 / 1024.0)} MB ရှိနေသေးလို့ ထပ်ချုံ့ပြီး ပြန်လုပ်နေသည်...",
                            "File is still ${String.format(Locale.US, "%.1f", outBytes / 1024.0 / 1024.0)} MB, compressing more and retrying..."
                        )
                        geminiEncodeAttempt(video, promptText, promptOverride, durSec, nextBitrate, nextShort, attempt + 1, clipStartMs, clipEndMs, guideAfterSend)
                        return@runTransformer
                    }
                    status.text = t("Gallery ထဲ သိမ်းနေသည်...", "Saving to Gallery...")
                    worker.execute {
                        try {
                            val mb = tmp.length() / 1024.0 / 1024.0
                            val saved = saveGeminiVideoToGallery(tmp)
                            tmp.delete()
                            runOnUiThread {
                                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                busy = false
                                // Prompt ကို Gemini မဖွင့်ခင် ချက်ချင်း Clipboard ထဲ ထပ်ကူးသည်
                                // (encode ကြာချိန်အတွင်း clipboard ပြောင်းသွားနိုင်လို့)။
                                // EXTRA_TEXT ပါ တွဲပို့သည်; Gemini က မပြရင် long-press Paste လုပ်ရုံပဲ။
                                clipboardSet(promptText)
                                android.widget.Toast.makeText(
                                    this@MainActivity,
                                    t("Prompt ကို Clipboard ထဲ ကူးထားပါပြီ ✅ Gemini မှာ စာရိုက်တဲ့နေရာ long-press နှိပ်ပြီး Paste လုပ်ပါ",
                                      "Prompt copied to clipboard ✅ In Gemini, long-press the message box and Paste"),
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "video/mp4"
                                    putExtra(Intent.EXTRA_STREAM, saved)
                                    putExtra(Intent.EXTRA_TEXT, promptText)
                                    clipData = android.content.ClipData.newRawUri("", saved)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                val gem = Intent(send).setPackage("com.google.android.apps.bard")
                                try {
                                    startActivity(gem)
                                    if (guideAfterSend != null) guidePopup(guideAfterSend)
                                    else if (promptOverride != null) guidePopup(t(
                                        "Gemini က JSON အဖြေကို copy လုပ်ပြီး CineCut app ထဲ ပြန်လာပါ။ ပြီးရင် \"Clipboard ကနေ JSON ထည့်မယ်\" ခလုတ်ကို နှိပ်ပါ",
                                        "Copy the JSON answer from Gemini, come back to CineCut, then tap Paste JSON from clipboard"
                                    ))
                                    status.text = t(
                                        "ဗီဒီယို လျှော့ပြီး Gemini ကို ဖွင့်ပါပြီ ✅ (${String.format(Locale.US, "%.1f", mb)} MB, ${outW}x${outH})\nGallery Movies/CineCut ထဲလည်း သိမ်းထားပါတယ်။ Prompt မပေါ်ရင် စာရိုက်တဲ့နေရာ long-press နှိပ်ပြီး Paste လုပ်ပါ။ အဖြေ JSON ကို copy လုပ်ပြီး ပြန်လာပါ",
                                        "Reduced video ready, Gemini opened ✅ (${String.format(Locale.US, "%.1f", mb)} MB, ${outW}x${outH})\nAlso saved in Gallery Movies/CineCut. If the prompt is missing, paste it from clipboard and send. Copy the JSON answer, then come back"
                                    )
                                } catch (e: Exception) {
                                    try {
                                        startActivity(Intent.createChooser(send, "Gemini"))
                                        status.text = t(
                                            "ဗီဒီယို လျှော့ပြီးပါပြီ ✅ (${String.format(Locale.US, "%.1f", mb)} MB) Gallery Movies/CineCut ထဲ သိမ်းထားပါတယ်။ Gemini ကို ရွေးပြီး ပို့ပါ၊ Prompt မပါရင် clipboard ကနေ paste လုပ်ပါ",
                                            "Reduced video ready ✅ (${String.format(Locale.US, "%.1f", mb)} MB), saved in Gallery Movies/CineCut. Choose Gemini to send it, and paste the prompt from clipboard if it is missing"
                                        )
                                    } catch (e2: Exception) {
                                        status.text = t(
                                            "ဗီဒီယို လျှော့ပြီး Gallery Movies/CineCut ထဲ သိမ်းပြီးပါပြီ ✅ (${String.format(Locale.US, "%.1f", mb)} MB)\nGemini app မှာ Gallery ကနေ အဲဒီဖိုင်ကို ရွေးပြီး Prompt ကို clipboard ကနေ paste လုပ်ပို့ပါ",
                                            "Reduced video saved to Gallery Movies/CineCut ✅ (${String.format(Locale.US, "%.1f", mb)} MB)\nIn the Gemini app, pick that file from the Gallery and paste the prompt from clipboard"
                                        )
                                    }
                                }
                            }
                        } catch (e: Throwable) {
                            runOnUiThread {
                                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                busy = false
                                status.text = t("မအောင်မြင်ပါ ❌\n${e.javaClass.simpleName}: ${e.message}", "Failed ❌\n${e.javaClass.simpleName}: ${e.message}")
                            }
                        }
                    }
            }
        } catch (e: Throwable) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            transformer = null
            busy = false
            status.text = t("မအောင်မြင်ပါ ❌\n${e.javaClass.simpleName}: ${e.message}", "Failed ❌\n${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun pasteJsonFromClipboard() {
        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = cm.primaryClip
        val txt = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this).toString() else ""
        val a = txt.indexOf('[')
        val b = txt.lastIndexOf(']')
        if (a < 0 || b <= a) {
            status.text = t(
                "Clipboard ထဲမှာ JSON ( [ ... ] ) မတွေ့ပါ။ Gemini ရဲ့ အဖြေကို copy လုပ်ပါ",
                "No JSON ( [ ... ] ) on the clipboard. Copy Gemini's answer first"
            )
            return
        }
        input.setText(txt.substring(a, b + 1))
        parseJson()
        guidePopup(t(
            if (dubMode) "JSON ထည့်ပြီးပါပြီ ✅ အသံထုတ်တဲ့ ခလုတ်ကို နှိပ်ပါ — ဇာတ်ကောင်တိုင်း ကိုယ့်အသံနဲ့ Dub ထုတ်ပေးပါမယ်" else "JSON ထည့်ပြီးပါပြီ ✅ အသံထုတ်တဲ့ ခလုတ် (ကိုယ့်အသံ / Nara) ကို နှိပ်ပြီး အသံထုတ်ပါ",
            "JSON added. Generate the voice (my voice / Nara)"
        ))
    }

    // ---------- ASR (Whisper) အသံစာသား အချိန်ထုတ်မယ် ----------
    private fun runAsr() {
        val video = videoUri
        if (video == null) {
            status.text = t("ဗီဒီယို အရင် ရွေးပါနော်", "Please choose a video first")
            return
        }
        val dir = File(filesDir, "whisper")
        val langCodes = listOf("", "zh", "en", "th", "ko", "hi", "ta", "bn", "ja", "yue", "te", "id", "tl")
        val lang = langCodes.getOrElse(promptLang) { "" }
        runJob(t("Whisper စစ်နေသည်...", "Checking Whisper...")) {
            if (!AsrEngine.isInstalled(dir)) {
                var lastPercent = -1
                AsrEngine.download(dir) { downloaded, total ->
                    val percent = if (total > 0) (downloaded * 100 / total).toInt() else -1
                    if (percent != lastPercent) {
                        lastPercent = percent
                        val mb = downloaded / 1024 / 1024
                        runOnUiThread {
                            status.text = t(
                                "Whisper model download လုပ်နေသည်... $percent% ($mb MB / ~161 MB)",
                                "Downloading Whisper model... $percent% ($mb MB / ~161 MB)"
                            )
                        }
                    }
                }
            }
            runOnUiThread {
                status.text = t("ဗီဒီယိုအသံ ထုတ်နေသည်...", "Extracting video audio...")
            }
            val samples = VoiceClone.decodeAudioFile(this, video)
            if (samples.isEmpty()) {
                return@runJob t("ဗီဒီယိုထဲမှာ အသံ မတွေ့ပါ ❌", "No audio found in the video ❌")
            }
            val lines = AsrEngine.transcribe(dir, samples, lang) { done, total ->
                runOnUiThread {
                    status.text = t(
                        "အသံစာသား ထုတ်နေသည်... အပိုင်း $done/$total",
                        "Transcribing... part $done/$total"
                    )
                }
            }
            if (lines.isEmpty()) {
                return@runJob t(
                    "စာသား မရပါ ❌ အသံ level ${"%.3f".format(AsrEngine.rms(samples))}",
                    "No speech recognised ❌ audio level ${"%.3f".format(AsrEngine.rms(samples))}"
                )
            }
            val arr = org.json.JSONArray()
            for (line in lines) {
                arr.put(
                    org.json.JSONObject()
                        .put("start", Math.round(line.start * 10) / 10.0)
                        .put("end", Math.round(line.end * 10) / 10.0)
                        .put("text", line.text)
                )
            }
            File(filesDir, "asr_lines.json").writeText(arr.toString(2))
            runOnUiThread { resetChunks() }
            val full = lines.joinToString("\n") {
                "[${AsrEngine.fmtTime(it.start)}-${AsrEngine.fmtTime(it.end)}] ${it.text}"
            }
            runOnUiThread {
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("asr", full))
            }
            val preview = lines.take(6).joinToString("\n") {
                "[${AsrEngine.fmtTime(it.start)}-${AsrEngine.fmtTime(it.end)}] ${it.text}"
            }
            t(
                "အသံစာသား ရပါပြီ ✅ စာကြောင်း ${lines.size} ကြောင်း\n$preview\n(နောက်တစ်ဆင့် Video + Whisper အချိန် Gemini ဆီ ပို့မယ် ခလုတ် နှိပ်ပါနော်)",
                "Speech lines ready ✅ ${lines.size} lines\n$preview\n(Next: tap Send Whisper lines to Gemini)"
            )
        }
    }


    // ---------- Whisper စာသားတွေကို Gemini ဆီ ပို့ပြီး recap ဘာသာပြန်ခိုင်းမယ် ----------
    // Video (resolution လျှော့ပြီး) + Whisper အချိန်စာရင်း ပေါင်းပို့သည်:
    // Gemini က video ကိုကြည့်ပြီး အဓိပ္ပာယ်ရှိရှိ ရေးနိုင်ပြီး အချိန်ကတော့ Whisper အတိုင်း ကိုက်နေမယ်။
    private fun sendVideoAndAsrToGemini() {
        val prompt = buildAsrPrompt(withVideo = true) ?: return
        shareVideoToGemini(prompt)
    }

    private fun buildAsrPrompt(withVideo: Boolean, chunkFrom: Int = -1, chunkTo: Int = -1, partFromSec: Double = -1.0, partToSec: Double = -1.0, partIndex: Int = 0, partTotal: Int = 0): String? {
        val f = File(filesDir, "asr_lines.json")
        if (!f.exists()) {
            status.text = t(
                "Whisper စာသား မရှိသေးပါ ❌ အရင် အသံစာသား အချိန်ထုတ်မယ် (Whisper) ခလုတ် နှိပ်ပါနော်",
                "No Whisper lines yet ❌ Tap Extract speech lines (Whisper) first"
            )
            return null
        }
        val arr = try {
            org.json.JSONArray(f.readText())
        } catch (e: Exception) {
            status.text = t("Whisper စာသား ဖတ်မရပါ ❌ Whisper ပြန်နှိပ်ပါနော်", "Cannot read Whisper lines ❌ Run Whisper again")
            return null
        }
        if (arr.length() == 0) {
            status.text = t("Whisper စာသား မရှိပါ ❌", "No Whisper lines ❌")
            return null
        }
        val partMode = partFromSec >= 0 && partToSec > partFromSec
        var from = if (chunkFrom >= 0) chunkFrom.coerceIn(0, arr.length()) else 0
        var to = if (chunkTo > from) chunkTo.coerceAtMost(arr.length()) else arr.length()
        if (partMode) {
            from = arr.length(); to = 0
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.getDouble("end") > partFromSec && o.getDouble("start") < partToSec) {
                    if (i < from) from = i
                    to = i + 1
                }
            }
            // No dialogue in this part is fine: Gemini narrates the visuals
            // (Recap) or returns [] (Dub). Do not refuse to send.
            if (to <= from) { from = 0; to = 0 }
        }
        val lineCount = to - from
        val noLines = partMode && lineCount == 0
        val partDur = if (partMode) partToSec - partFromSec else 0.0
        val lastEnd = when {
            noLines -> partDur
            partMode -> minOf(partToSec, arr.getJSONObject(to - 1).getDouble("end")) - partFromSec
            else -> arr.getJSONObject(to - 1).getDouble("end")
        }
        val origNames = listOf("", "Chinese", "English", "Thai", "Korean", "Hindi", "Tamil", "Bengali", "Japanese", "Cantonese", "Telugu", "Indonesian", "Filipino")
        val origLangLine = if (promptLang in 1 until origNames.size)
            "The original spoken language of the video is mainly " + origNames[promptLang] + " (other languages may appear briefly).\n\n"
        else ""
        val chunkNote = when {
            partMode ->
                "This attached video is part $partIndex of $partTotal of one longer video (the full video was split because of the 5-minute limit). " +
                "All times below are RELATIVE to the start of THIS part video: 0.0 is the first frame of this part, and this part is " +
                String.format(java.util.Locale.US, "%.1f", partToSec - partFromSec) + " seconds long. " +
                "Write ONLY for this part; keep the story flowing naturally from the previous part, with consistent names. " +
                "No segment may start or end after " + String.format(java.util.Locale.US, "%.1f", partToSec - partFromSec) + " seconds.\n\n"
            chunkFrom >= 0 ->
                "This is part ${from / 5 + 1} of ${(arr.length() + 4) / 5} of one longer video. " +
                "Write ONLY for the speech lines below (times are the real times in the full video); " +
                "keep the story flowing naturally from the previous part, with consistent names.\n\n"
            else -> ""
        }
        val linesText = StringBuilder()
        for (i in from until to) {
            val o = arr.getJSONObject(i)
            val ls = if (partMode) maxOf(0.0, o.getDouble("start") - partFromSec) else o.getDouble("start")
            val le = if (partMode) minOf(partToSec - partFromSec, o.getDouble("end") - partFromSec) else o.getDouble("end")
            linesText.append("[")
                .append(String.format(java.util.Locale.US, "%.1f", ls))
                .append("-")
                .append(String.format(java.util.Locale.US, "%.1f", le))
                .append("] ")
                .append(o.getString("text"))
                .append("\n")
        }
        val outLang = if (narr == 0) "Burmese" else langNames[langIdx()]
        val speedText = String.format(java.util.Locale.US, "%.1f", speed)

        if (dubMode) {
            val sampleDub = if (narr != 0) langSamples[langIdx()] else "မြန်မာစာသား"
            val lenDub = if (narr == 0) {
                "Write at most about " + String.format(java.util.Locale.US, "%.0f", 10.0 / speed) +
                " Burmese characters per second of segment time, including spaces. Fill about 80 percent of that allowance, never exceed it."
            } else {
                "The reading time of a segment is its length divided by $speedText. Write only enough $outLang dialogue to be spoken naturally in that time (" +
                langRates[langIdx()] + " of actual speech)."
            }
            val spokenDub = if (narr == 0) {
                "Write SPOKEN Burmese the way people really talk, never bookish or translated-sounding text: တယ် not သည်, မယ် not မည်, ရဲ့ not ၏, မှာ not တွင်, နဲ့ not နှင့်, ဒါပေမဲ့ not သို့သော်. Never use ငါ, ကျွန်ုပ်, သင် or သူမ. Drop ကျွန်တော်/ကျွန်မ and ခင်ဗျာ/ရှင် unless the line truly needs them. Vary everyday endings (…ပါတယ်, …တယ်, …ခဲ့တယ်, …ပါမယ်, …ပါပြီ, …ပေါ့) and never end two segments in a row with the same verb and ending. No sound words or fillers (အား, အို, ဟာ, ဟင်, အင်း, Oh, Ah, 啊, 哎): a cry is said in real words (ကယ်ကြပါဦး, နာတယ်). Write personal names by their sound in Myanmar letters, never translate a name's meaning; titles and meaningful names become natural Burmese a viewer understands (for example 三太子 as နဂါးမင်းသားလေး). Myanmar letters only, no Latin or Chinese characters in the text. "
            } else {
                "Write natural spoken $outLang dialogue in each character's own tone, never word-for-word translation. No sound-word fillers. "
            }
            if (noLines) {
                return "You are a dubbing script writer. Watch the attached video carefully. " +
                    "This part has NO spoken dialogue at all (no speech lines were transcribed). " +
                    "There is nothing to dub in this part. Output only an empty JSON array: []\n" +
                    "No explanations, no markdown, no code fences."
            }
            return "You are a dubbing script writer. " + (if (withVideo) "Watch the attached video carefully. " else "") + "Below are speech lines transcribed from this video by Whisper, each with its REAL start and end time in seconds." + (if (withVideo) " The lines may contain transcription errors; trust the video when they disagree." else " Some words may be transcribed wrong; use the story context to understand them.") + "\n\n" + origLangLine + chunkNote +
                "Write a $outLang DUB script: every segment is spoken AS the character on screen, in the first person, in their own tone and emotion. This is NOT recap narration: never describe characters from outside (never write things like 'he tells her' or 'in this scene she'), never summarise. Translate what each character actually says, the way a native speaker would say it. $spokenDub\n\n" +
                "Rules:\n" +
                "- MOST IMPORTANT: keep the timing of every line EXACTLY as given. Never move dialogue earlier or later, never change the order.\n" +
                "- There are $lineCount speech lines and the last one ends at " +
                String.format(java.util.Locale.US, "%.1f", lastEnd) +
                " seconds. Cover ALL of them from first to last; never stop early. Check your last segment end equals that final end time.\n" +
                "- SENTENCE BY SENTENCE, like real dubbing: translate EVERY sentence the characters speak, in order, one segment per sentence. NEVER merge sentences, NEVER summarise, NEVER drop a sentence. If the original says three sentences, the dub must say three sentences. If one speech line contains several sentences, split that line's time window into consecutive segments, one per sentence, dividing the time in proportion to each sentence's length. If two different characters speak inside one line, split per character as well.\n" +
                "- COUNT CHECK before answering: count the sentences in the speech lines and count your segments. Your segment count must be at least the number of speech lines ($lineCount) and close to the number of original sentences. If it is much smaller, you have summarised: rewrite sentence by sentence.\n" +
                "- MULTI VOICE: every segment must say who speaks. Give each distinct character a stable speaker number (1, 2, 3 and so on) used consistently through the whole video, and a type chosen from exactly: man, woman, old_man, old_woman, boy, girl. Judge the type from the dialogue and names. The same person always keeps the same speaker number and type, also across parts of this video (reuse the numbers from earlier parts for the same characters).\n" +
                "- If there is a silent gap between lines, leave the gap empty.\n" +
                "- $lenDub\n" +
                "- The text of every segment must be in $outLang only.\n" +
                "- Output only a JSON array. No explanations, no markdown, no code fences.\n\n" +
                "Format:\n[{\"start\": 0.0, \"end\": 9.0, \"speaker\": 1, \"type\": \"woman\", \"text\": \"$sampleDub\"}]\n\n" +
                "Speech lines:\n" + linesText.toString()
        }

        val style = if (narr == 0) {
            "Write natural spoken Burmese like a popular recap channel narrator retelling the story to viewers who cannot see the original dialogue. The segments together must read as ONE continuous flowing story, not separate sentences read one by one. Link events with connective clauses such as \"…မြင်လိုက်တဲ့အခါ…\", \"…ကြားလိုက်ရတဲ့အချိန်မှာ…\", \"…ပြီးတဲ့နောက်မှာတော့…\", \"ဒါပေမဲ့…\" and \"အဲဒီနောက်မှာတော့…\". ENDING RULE (very important): NEVER end two segments in a row with the same ending, and never let the whole narration end in only \"လိုက်တယ်\", \"ပါတယ်\" and \"တော့တယ်\" — that sounds like reading sentences aloud. Rotate natural spoken endings and shapes: \"…လေ\", \"…ပေါ့\", \"…ရော\", \"…တော့\", \"…မှာပေါ့\", \"…ပြီလေ\", a short question (\"ဘာဖြစ်သွားမယ်ထင်လဲ?\"), an exclamation, or quoted speech (\"\u201cမလုပ်ပါနဲ့\u201d လို့ အော်တားနေတာပေါ့\"). Mix sentence lengths: a short punchy segment, then a longer flowing one. Before answering, read your segment endings in order; if any ending repeats back-to-back, rewrite that segment. Do not repeat the subject (\"သူက\", \"သူမက\") at the start of every segment; once a character is introduced, continue with the action, and vary how each segment begins. Add the emotion and small story details that the lines imply (surprise, gratitude, fear, joy) so it sounds like storytelling, not a summary list.\n" +
            "Good example style: \"တံငါသည်လေးက ရှင်းစမ်းမှာ ငါးတစ်ကောင် ဖမ်းမိလို့ ချက်စားဖို့ ပြင်လိုက်ပါတယ်\" and \"ငါးဖမ်းသမားလေးက နဂါးမင်းသားလေးကို လွှတ်ပေးလိုက်တဲ့အခါ မင်းသားလေးက ကျေးဇူးတင်လွန်းလို့ ဆုသုံးခု တောင်းခွင့်ပေးခဲ့တယ်\" and \"ဒါပေမဲ့ နောက်ဆုံးဆုကိုတော့ သူက ထူးထူးဆန်းဆန်း တောင်းလိုက်တော့တယ်\". Notice how each good segment is a LONG complete sentence with a cause, an action and a result, flowing into the next segment like a story being told.\n" +
            "Describe what is VISIBLE in the video: the actions, facial expressions, emotions, places and objects, not only the spoken words. When nobody speaks, narrate the visible action in detail instead of writing generic filler. NEVER write generic filler like \"ဇာတ်လမ်းက စတင်လိုက်တယ်\", \"နောက်ခံတေးဂီတသံနဲ့အတူ\", \"အခြေအနေတွေ ရှုပ်ထွေးလာတယ်\" or \"အားလုံး ဝိုင်းအုံနေတယ်\" without saying WHO does WHAT and WHY. Every segment must name the person or thing acting and the concrete action.\n" +
            "Write SPOKEN Burmese only, never bookish or translated-sounding text: တယ် not သည်, မယ် not မည်, ရဲ့ not ၏, မှာ not တွင်, နဲ့ not နှင့်, ဒါပေမဲ့ not သို့သော်, ပြီးတော့ not ထို့နောက်. Never use သူမ, ၎င်း, ကျွန်ုပ် or သင်; call people by name or a simple role word. Third person storyteller voice: never speak as a character and never translate dialogue line by line. No sound words or fillers (အား, အို, ဟာ, ဟင်, အင်း, Oh, Ah, 啊, 哎); when someone laughs, gasps or screams, say so in words. Never close with …တာ ဖြစ်ပါတယ် or …ကြောင့် ဖြစ်ပါတယ်; end on the verb. Write personal names by their sound in Myanmar letters, never translate a name's meaning; titles and meaningful names become natural Burmese a viewer understands. Myanmar letters only in the text, no Latin or Chinese characters. " +
            "Bad example style (never write like this): \"သူက ဆုတောင်းလိုက်တယ်\", \"ဇာတ်လမ်းက စတင်လိုက်တယ်\", \"ရုတ်တရက် တစ်ယောက်ယောက်ကို ခေါ်လိုက်သလို ဖြစ်သွားတယ်\" — too short, vague, generic, repeated subject.\n"
        } else {
            "Write natural spoken $outLang like a recap channel retelling the story, as one continuous flowing story with connective clauses and varied sentence endings, not separate sentences read one by one. "
        }
        val lenRule = if (narr == 0) {
            "The narration plays at ${speedText}x speed, so write at most about " +
                String.format(java.util.Locale.US, "%.0f", 10.0 / speed) +
                " Burmese characters per second of segment time, including spaces. This is a HARD cap: use about 65 to 80 percent of it and never exceed it. SHORTER IS FINE and the story may compress or skip minor beats — narration matching the picture matters more than covering every detail. Text that is too long makes the voice run into the next scene, which is the worst mistake. Still never write a short generic sentence for a segment of 4 seconds or more; describe the visible action, emotion and reason concretely within the cap."
        } else {
            "The narration plays at ${speedText}x speed, so the reading time of a segment is its length divided by $speedText. Write only enough $outLang text to be read naturally in that shorter time (" +
                langRates[langIdx()] + " of actual speech). Shorter is better; a short pause is fine."
        }
        val sample = if (narr != 0) langSamples[langIdx()] else "မြန်မာစာသား"
        val intro = if (withVideo) {
            "You are a video recap narrator. Watch the attached video carefully. Below are speech lines transcribed from this same video by Whisper, each with its REAL start and end time in seconds. Use what you SEE in the video (actions, emotions, places, objects) together with the speech lines to understand the story deeply and write meaningful, natural narration. The speech lines may contain transcription errors; trust the video when they disagree.\n\n"
        } else {
            "You are a video recap narrator. Below are speech lines transcribed from a video by Whisper, each with its REAL start and end time in seconds.\n\n"
        }
        if (noLines) {
            val partDurText = String.format(java.util.Locale.US, "%.1f", partDur)
            return "You are a video recap narrator. Watch the attached video carefully. " +
                "This part has NO spoken dialogue (no speech lines were transcribed), so narrate ONLY what you SEE: " +
                "the actions, facial expressions, emotions, places and objects, in the order they happen.\n\n" +
                origLangLine + chunkNote +
                "Write a $outLang recap narration for this whole part. $style" +
                "Rules:\n" +
                "- ONE SEGMENT = ONE SCENE or visual beat: start a new segment every time the action, person, place or emotion on screen changes. Cover the WHOLE part from 0.0 to $partDurText seconds with segments of about 3 to 7 seconds, no overlaps and NO silent gap longer than 3 seconds anywhere — the viewer must never watch silent pictures. Narrate ONLY what is visible inside each segment; never describe the next scene before it appears.\n" +
                "- Times are RELATIVE to the start of this part video (0.0 is its first frame). No segment may end after $partDurText seconds; the last segment must end at $partDurText.\n" +
                "- Every segment must be a complete flowing clause naming WHO does WHAT and WHY, continuing the story from the previous part with consistent names. Never generic filler.\n" +
                "- $lenRule\n" +
                "- The text of every segment must be in $outLang only.\n" +
                "- Output only a JSON array. No explanations, no markdown, no code fences.\n\n" +
                "Format:\n[{\"start\": 0.0, \"end\": 6.0, \"text\": \"$sample\"}]"
        }
        val coverFrom = when {
            partMode -> 0.0
            chunkFrom >= 0 && lineCount > 0 -> arr.getJSONObject(from).getDouble("start")
            else -> 0.0
        }
        val coverTo = when {
            partMode -> partDur
            chunkFrom >= 0 -> lastEnd
            durMs > 0 -> durMs / 1000.0
            else -> lastEnd
        }
        val coverFromText = String.format(java.util.Locale.US, "%.1f", coverFrom)
        val coverToText = String.format(java.util.Locale.US, "%.1f", coverTo)
        val prompt = intro + origLangLine + chunkNote +
            "Rewrite them as a $outLang recap narration. $style" +
            "Do not translate word for word; retell what is happening. Keep names of people and places consistent, and write personal names by their sound (transliteration), never translate the meaning of a name or title word by word (for example a name like 王妈 must stay a name, not become an aunt or a mother; titles such as 三太子 should become a natural Burmese form a listener understands, such as နဂါးမင်းသားလေး, not a hard transliteration). Translate food and object names correctly and naturally (for example 豆腐 is tofu). Some transcribed words may be wrong; use the story context to fix obvious errors, but do not invent events that are not in the lines.\n\n" +
            "Rules:\n" +
            "- MOST IMPORTANT, ABOVE EVERYTHING: the narration must MATCH THE PICTURE. One segment = one scene or visual beat. A segment's start is the moment that scene/action first becomes visible and its end is when that scene ends or the next begins. Narrate ONLY what is visible inside that segment; never mention an action, person, reaction or result before it appears on screen, and never keep describing a scene after it has left the screen. If a nicer sentence would run ahead of the picture, choose the accurate timing.\n" +
            "- The speech lines are timing ANCHORS, not segment boundaries: dialogue content must be narrated at or after the time it is spoken, never before. You may merge nearby lines into one scene segment, split a long scene into consecutive segments, compress the story and skip minor dialogue beats — a shorter story that matches the picture is better than a complete story that drifts.\n" +
            "- COVER THE WHOLE VIDEO from $coverFromText to $coverToText seconds with segments of about 3 to 7 seconds following the real scene changes (uneven lengths, never equal blocks). NO silent gap longer than 3 seconds anywhere: where nobody speaks, narrate the visible action, emotion and place in detail. The viewer must never watch minutes of silent pictures. There are $lineCount speech lines as anchors; the last ends at " +
            String.format(java.util.Locale.US, "%.1f", lastEnd) +
            " seconds, but narration continues over the visuals after it until $coverToText. Never stop early. Before answering, check: first segment starts near $coverFromText, last segment ends near $coverToText, no gap over 3 seconds, no overlaps.\n" +
            "- Every segment must be a complete clause that makes sense on its own when read aloud. Never end a segment with a dangling connector such as \"…အခါ\", \"…ပေမဲ့\" or \"…မှာ\" waiting for the next segment to finish the sentence; put connectors inside the segment instead.\n" +
            "- $lenRule\n" +
            "- The text of every segment must be in $outLang only.\n" +
            "- Output only a JSON array. No explanations, no markdown, no code fences.\n\n" +
            "Format:\n[{\"start\": 0.0, \"end\": 9.0, \"text\": \"$sample\"}]\n\n" +
            "Speech lines:\n" + linesText.toString()
        return prompt
    }


    // ---------- Chunked text prompt (BurmaCatAi style, ~5 lines per part) ----------
    private fun asrLineCount(): Int = try {
        org.json.JSONArray(File(filesDir, "asr_lines.json").readText()).length()
    } catch (e: Exception) { 0 }

    private fun chunkTotal(): Int = (asrLineCount() + 4) / 5

    private fun refreshChunkBtns() {
        val total = chunkTotal()
        chunkCopyBtn?.text = if (total > 0)
            t("Prompt အပိုင်း ${minOf(chunkIndex + 1, total)}/$total ကူးမယ် (စာသားပဲ၊ ဗီဒီယိုရှည်လည်းရ)",
              "Copy prompt part ${minOf(chunkIndex + 1, total)}/$total (text only, long video OK)")
        else t("Prompt အပိုင်း ကူးမယ် (စာသားပဲ၊ ဗီဒီယိုရှည်လည်းရ)", "Copy prompt part (text only, long video OK)")
        chunkPasteBtn?.text = if (total > 0)
            t("အပိုင်း ${minOf(chunkIndex + 1, total)}/$total အဖြေ Paste လုပ်မယ်", "Paste part ${minOf(chunkIndex + 1, total)}/$total answer")
        else t("အပိုင်း အဖြေ Paste လုပ်မယ်", "Paste part answer")
    }

    private fun resetChunks() {
        chunkIndex = 0
        chunkSegs = org.json.JSONArray()
        splitIndex = 0
        splitSegs = org.json.JSONArray()
        refreshChunkBtns()
        refreshSplitBtns()
    }

    private fun copyChunkPrompt() {
        val total = chunkTotal()
        if (total == 0) {
            status.text = t("Whisper စာသား မရှိသေးပါ ❌ အရင် Whisper ခလုတ် နှိပ်ပါနော်",
                "No Whisper lines yet ❌ Tap the Whisper button first")
            return
        }
        if (chunkIndex >= total) resetChunks()
        val from = chunkIndex * 5
        val prompt = buildAsrPrompt(withVideo = false, chunkFrom = from, chunkTo = from + 5) ?: return
        clipboardSet(prompt)
        refreshChunkBtns()
        status.text = t(
            "Prompt အပိုင်း ${chunkIndex + 1}/$total ကူးပြီးပါပြီ ✅ Gemini/ChatGPT မှာ Paste လုပ်ပြီး ပို့ပါ။ အဖြေ JSON ကို copy လုပ်ပြီး ပြန်လာကာ \"အပိုင်း အဖြေ Paste လုပ်မယ်\" နှိပ်ပါ",
            "Prompt part ${chunkIndex + 1}/$total copied ✅ Paste it in Gemini/ChatGPT and send. Copy the JSON answer, come back and tap Paste part answer"
        )
    }

    private fun pasteChunkAnswer() {
        val total = chunkTotal()
        if (total == 0) {
            status.text = t("Whisper စာသား မရှိသေးပါ ❌ အရင် Whisper ခလုတ် နှိပ်ပါနော်",
                "No Whisper lines yet ❌ Tap the Whisper button first")
            return
        }
        if (chunkIndex >= total) {
            status.text = t("အပိုင်းအားလုံး ပြီးပါပြီ ✅ အသံထုတ်တဲ့ ခလုတ်ကို နှိပ်ပါ",
                "All parts done ✅ Tap the generate voice button")
            return
        }
        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = cm.primaryClip
        val txt = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this).toString() else ""
        val a = txt.indexOf('[')
        val b = txt.lastIndexOf(']')
        if (a < 0 || b <= a) {
            status.text = t("Clipboard ထဲမှာ JSON မတွေ့ပါ ❌ အဖြေကို အရင် copy လုပ်ပါနော်",
                "No JSON on the clipboard ❌ Copy the answer first")
            return
        }
        val part = try { org.json.JSONArray(txt.substring(a, b + 1)) } catch (e: Exception) { null }
        // Dub part with no dialogue legitimately returns [] - accept and advance.
        if (part == null || (part.length() == 0 && !dubMode)) {
            status.text = t("JSON မမှန်ပါ ❌ အဖြေကို သေချာ copy လုပ်ပြီး ပြန်စမ်းပါနော်",
                "Invalid JSON ❌ Copy the answer carefully and try again")
            return
        }
        for (i in 0 until part.length()) {
            val o = part.optJSONObject(i)
            if (o == null || !o.has("start") || !o.has("end") || !o.has("text")) {
                status.text = t("JSON ပုံစံ မမှန်ပါ ❌ start/end/text ပါရပါမယ်",
                    "JSON format is wrong ❌ Each segment needs start/end/text")
                return
            }
            chunkSegs.put(o)
        }
        chunkIndex++
        input.setText(chunkSegs.toString(2))
        parseJson()
        refreshChunkBtns()
        if (chunkIndex >= total) {
            guidePopup(t(
                "အပိုင်း $total ခုလုံး ပြီးပါပြီ ✅ JSON ပေါင်းပြီးပါပြီ — အသံထုတ်တဲ့ ခလုတ်ကို နှိပ်ပါ",
                "All $total parts done ✅ JSON merged - tap the generate voice button"
            ))
        } else {
            status.text = t(
                "အပိုင်း $chunkIndex/$total ရပါပြီ ✅ နောက်တစ်ဆင့် \"Prompt အပိုင်း ${chunkIndex + 1}/$total ကူးမယ်\" နှိပ်ပါ",
                "Part $chunkIndex/$total received ✅ Next: tap Copy prompt part ${chunkIndex + 1}/$total"
            )
        }
    }


    // ---------- Video-split send (long video -> parts < 5 min, Video+Whisper) ----------
    private fun splitBounds(): List<Pair<Double, Double>> {
        val dur = durMs / 1000.0
        if (dur <= 300.0) return emptyList()
        // အပိုင်းအနည်းဆုံး: တစ်ပိုင်း အများဆုံး ၅ မိနစ် (Gemini ကန့်သတ်ချက်)။
        // ၁၀ မိနစ် = ၂ ပိုင်းပဲ (အများသုံးမယ့် App မို့ Gemini သွားရတာ နည်းရမယ်)။
        val n = Math.ceil(dur / 300.0).toInt()
        val lineEnds = ArrayList<Double>()
        try {
            val arr = org.json.JSONArray(File(filesDir, "asr_lines.json").readText())
            for (i in 0 until arr.length()) lineEnds.add(arr.getJSONObject(i).getDouble("end"))
        } catch (e: Exception) {
        }
        val bounds = ArrayList<Pair<Double, Double>>()
        var prev = 0.0
        for (i in 1 until n) {
            var target = dur * i / n
            // cut near a Whisper line end when one is close, so no line is split
            val near = lineEnds.minByOrNull { Math.abs(it - target) }
            if (near != null && Math.abs(near - target) <= 25.0 && near > prev + 30.0 && near < dur - 30.0 &&
                near - prev <= 300.0 && dur - near <= 300.0 * (n - i)) target = near
            bounds.add(prev to target)
            prev = target
        }
        bounds.add(prev to dur)
        return bounds
    }

    private fun refreshSplitBtns() {
        val total = splitBounds().size
        splitSendBtn?.text = if (total > 0)
            t("Video အပိုင်း ${minOf(splitIndex + 1, total)}/$total Gemini ဆီ ပို့မယ်",
              "Send video part ${minOf(splitIndex + 1, total)}/$total to Gemini")
        else t("Video အပိုင်း Gemini ဆီ ပို့မယ် (ဗီဒီယိုရှည်အတွက်)", "Send video part to Gemini (for long videos)")
        splitPasteBtn?.text = if (total > 0)
            t("Video အပိုင်း ${minOf(splitIndex + 1, total)}/$total အဖြေ Paste လုပ်မယ်",
              "Paste video part ${minOf(splitIndex + 1, total)}/$total answer")
        else t("Video အပိုင်း အဖြေ Paste လုပ်မယ်", "Paste video part answer")
    }

    private fun sendSplitPart() {
        val bounds = splitBounds()
        if (bounds.isEmpty()) {
            status.text = t(
                "ဗီဒီယိုက ၅ မိနစ်အောက်မို့ အပိုင်းခွဲစရာ မလိုပါ — \"Video + Whisper အချိန် Gemini ဆီ ပို့မယ်\" ခလုတ်ကို သုံးပါနော်",
                "Video is under 5 minutes, no split needed - use the Send video + Whisper button"
            )
            return
        }
        if (splitIndex >= bounds.size) {
            splitIndex = 0
            splitSegs = org.json.JSONArray()
        }
        val (fromSec, toSec) = bounds[splitIndex]
        val prompt = buildAsrPrompt(
            withVideo = true, partFromSec = fromSec, partToSec = toSec,
            partIndex = splitIndex + 1, partTotal = bounds.size
        ) ?: return
        refreshSplitBtns()
        shareVideoToGemini(
            prompt,
            clipStartMs = Math.round(fromSec * 1000),
            clipEndMs = Math.round(toSec * 1000),
            guideAfterSend = t(
                "Gemini က JSON အဖြေကို copy လုပ်ပြီး CineCut app ထဲ ပြန်လာပါ။ ပြီးရင် \"Video အပိုင်း ${splitIndex + 1}/${bounds.size} အဖြေ Paste လုပ်မယ်\" ခလုတ်ကို နှိပ်ပါ",
                "Copy the JSON answer from Gemini, come back to CineCut, then tap Paste video part ${splitIndex + 1}/${bounds.size} answer"
            )
        )
    }

    private fun pasteSplitAnswer() {
        val bounds = splitBounds()
        if (bounds.isEmpty()) {
            status.text = t("အပိုင်းခွဲထားတာ မရှိပါ ❌", "No split parts ❌")
            return
        }
        if (splitIndex >= bounds.size) {
            status.text = t("အပိုင်းအားလုံး ပြီးပါပြီ ✅ အသံထုတ်တဲ့ ခလုတ်ကို နှိပ်ပါ",
                "All parts done ✅ Tap the generate voice button")
            return
        }
        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = cm.primaryClip
        val txt = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this).toString() else ""
        val a = txt.indexOf('[')
        val b = txt.lastIndexOf(']')
        if (a < 0 || b <= a) {
            status.text = t("Clipboard ထဲမှာ JSON မတွေ့ပါ ❌ အဖြေကို အရင် copy လုပ်ပါနော်",
                "No JSON on the clipboard ❌ Copy the answer first")
            return
        }
        val part = try { org.json.JSONArray(txt.substring(a, b + 1)) } catch (e: Exception) { null }
        // Dub part with no dialogue legitimately returns [] - accept and advance.
        if (part == null || (part.length() == 0 && !dubMode)) {
            status.text = t("JSON မမှန်ပါ ❌ အဖြေကို သေချာ copy လုပ်ပြီး ပြန်စမ်းပါနော်",
                "Invalid JSON ❌ Copy the answer carefully and try again")
            return
        }
        // validate everything first; only then append (offset to full-video times)
        val offset = bounds[splitIndex].first
        val checked = ArrayList<org.json.JSONObject>()
        for (i in 0 until part.length()) {
            val o = part.optJSONObject(i)
            if (o == null || !o.has("start") || !o.has("end") || !o.has("text") ||
                o.optDouble("end", -1.0) <= o.optDouble("start", -1.0)
            ) {
                status.text = t("JSON ပုံစံ မမှန်ပါ ❌ start/end/text ပါရပါမယ်၊ အပိုင်း မကျော်သေးပါ",
                    "JSON format is wrong ❌ Each segment needs start/end/text; part not advanced")
                return
            }
            val no = org.json.JSONObject(o.toString())
            no.put("start", Math.round((o.getDouble("start") + offset) * 10) / 10.0)
            no.put("end", Math.round((o.getDouble("end") + offset) * 10) / 10.0)
            checked.add(no)
        }
        for (o in checked) splitSegs.put(o)
        splitIndex++
        input.setText(splitSegs.toString(2))
        parseJson()
        refreshSplitBtns()
        if (splitIndex >= bounds.size) {
            guidePopup(t(
                "Video အပိုင်း ${bounds.size} ခုလုံး ပြီးပါပြီ ✅ JSON ပေါင်းပြီးပါပြီ — အသံထုတ်တဲ့ ခလုတ်ကို နှိပ်ပါ",
                "All ${bounds.size} video parts done ✅ JSON merged - tap the generate voice button"
            ))
        } else {
            status.text = t(
                "Video အပိုင်း $splitIndex/${bounds.size} ရပါပြီ ✅ နောက်တစ်ဆင့် \"Video အပိုင်း ${splitIndex + 1}/${bounds.size} Gemini ဆီ ပို့မယ်\" နှိပ်ပါ",
                "Video part $splitIndex/${bounds.size} received ✅ Next: tap Send video part ${splitIndex + 1}/${bounds.size} to Gemini"
            )
        }
    }

    private fun sendAsrToGemini() {
        val prompt = buildAsrPrompt(withVideo = false) ?: return
        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("asr-prompt", prompt))
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, prompt)
        }
        val gem = Intent(send).setPackage("com.google.android.apps.bard")
        try {
            startActivity(gem)
            status.text = t(
                "Gemini ဆီ ပို့ပြီးပါပြီ ✅ စာသား မပေါ်ရင် paste လုပ်ပါ (copy ယူထားပါတယ်)။ JSON ရရင် ပြန်လာပြီး Clipboard ကနေ JSON ထည့်မယ် နှိပ်ပါနော်",
                "Sent to Gemini ✅ If the text does not appear, paste it (it is copied). When you get the JSON, come back and tap Paste JSON from clipboard"
            )
        } catch (e: Exception) {
            try {
                startActivity(Intent.createChooser(send, "Gemini"))
            } catch (e2: Exception) {
                status.text = t(
                    "Gemini app မတွေ့ပါ ❌ Prompt ကို copy ယူထားပါတယ် — Gemini မှာ paste လုပ်ပါနော်",
                    "Gemini app not found ❌ The prompt is copied — paste it in Gemini"
                )
            }
        }
    }

    // အဆင့်တိုင်းအတွက် pop-up လမ်းညွှန် (တစ်ဆင့်ပြီးမှ တစ်ဆင့်)
    private fun guidePopup(message: String) {
        runOnUiThread {
            showPage(PAGE_MAIN)
            try {
                android.app.AlertDialog.Builder(this)
                    .setTitle(t("နောက်အဆင့် 👉", "Next step"))
                    .setMessage(message)
                    .setPositiveButton(t("နားလည်ပါပြီ", "Got it"), null)
                    .show()
            } catch (e: Throwable) {
            }
        }
    }

    private fun checkVoiceCancel() {
        if (voiceCancelRequested) throw VoiceCancelled()
    }

    private fun confirmStopVoice() {
        if (!voiceGenRunning) return
        AlertDialog.Builder(this)
            .setMessage(t("အသံထုတ်တာ ရပ်မလား?", "Stop voice generation?"))
            .setPositiveButton(t("ရပ်မယ်", "Stop")) { _, _ ->
                voiceCancelRequested = true
                F5Engine.cancelled = true
                NaraEngine.cancelled = true
                status.text = t("ရပ်နေသည်... လက်ရှိအပိုင်း ပြီးရင် ရပ်ပါမယ်",
                    "Stopping... will stop after the current part")
            }
            .setNegativeButton(t("ဆက်ထုတ်မယ်", "Keep generating"), null)
            .show()
    }

    // Voice generation wrapper: shows the stop button while running and
    // pops up guidance after a user-requested stop.
    private fun runVoiceJob(startText: String, job: () -> String) {
        if (busy) return
        voiceCancelRequested = false
        F5Engine.cancelled = false
        NaraEngine.cancelled = false
        voiceGenRunning = true
        stopVoiceBtn?.visibility = View.VISIBLE
        runJob(startText) {
            try {
                val result = job()
                if (voiceCancelRequested) {
                    try { audioFile().delete() } catch (e: Throwable) { }
                    runOnUiThread {
                        guidePopup(t("အသံထုတ်တာ ရပ်လိုက်ပါပြီ၊ အသံပြောင်းပြီး ပြန်ထုတ်ပါ",
                            "Voice generation stopped. Change the voice and generate again"))
                    }
                }
                result
            } catch (e: Exception) {
                if (e !is VoiceCancelled && e !is F5Engine.Cancelled && e !is NaraEngine.Cancelled) throw e
                try { audioFile().delete() } catch (e2: Throwable) { }
                runOnUiThread {
                    guidePopup(t("အသံထုတ်တာ ရပ်လိုက်ပါပြီ၊ အသံပြောင်းပြီး ပြန်ထုတ်ပါ",
                        "Voice generation stopped. Change the voice and generate again"))
                }
                t("အသံထုတ်တာ ရပ်လိုက်ပါပြီ", "Voice generation stopped")
            } finally {
                voiceGenRunning = false
                runOnUiThread { stopVoiceBtn?.visibility = View.GONE }
            }
        }
    }

    private fun runJob(startText: String, onDoneUi: ((String) -> Unit)? = null, job: () -> String) {
        if (busy) return
        busy = true
        status.text = startText
        worker.execute {
            val result = try {
                job()
            } catch (e: Throwable) {
                t("မအောင်မြင်ပါ ❌\n${e.javaClass.simpleName}: ${e.message}", "Failed ❌\n${e.javaClass.simpleName}: ${e.message}")
            }
            runOnUiThread {
                busy = false
                status.text = result
                if (onDoneUi != null) {
                    onDoneUi(result)
                } else when {
                    result.contains("အသံစာသား ရပါပြီ") || result.contains("Speech lines ready") ->
                        guidePopup(if (splitBounds().isNotEmpty()) t(
                            "ဗီဒီယိုရှည်မို့ \"Video အပိုင်း 1/${splitBounds().size} Gemini ဆီ ပို့မယ်\" ခလုတ်ကို နှိပ်ပါ (အပိုင်းလိုက် ပို့ရပါမယ်)",
                            "Long video: tap Send video part 1/${splitBounds().size} to Gemini (send part by part)"
                        ) else t(
                            "\"Video + Whisper အချိန် Gemini ဆီ ပို့မယ် (အကောင်းဆုံး)\" ခလုတ်ကို နှိပ်ပါ",
                            "Tap Send video + Whisper times to Gemini (best)"
                        ))
                    result.contains("အသံ ပြီးပါပြီ") || result.contains("voice done") ->
                        guidePopup(t(
                            "အသံပြီးပါပြီ ✅ \"ဗီဒီယိုပေါင်းမယ်\" ခလုတ်ကို နှိပ်ပါ",
                            "Voice done. Tap Merge video"
                        ))
                    result.contains("Gallery ထဲ သိမ်းပြီးပါပြီ") || result.contains("Saved to Gallery") ->
                        guidePopup(t(
                            "ပြီးပါပြီ 🎉 ဗီဒီယိုကို Gallery (Movies/Recap) ထဲမှာ ကြည့်လို့ ရပါပြီ",
                            "Done. Your video is in the Gallery (Movies/Recap)"
                        ))
                }
            }
        }
    }


    // ---------- voice clone (download engine, record, clone, preview) ----------

    private fun downloadModelPack() {
        if (busy) return
        if (recorder?.isRecording == true) {
            status.text = t("အသံသွင်းနေတုန်းပါ — အရင် ရပ်ပါ", "Recording — stop it first")
            return
        }
        runJob(t("Voice clone engine download လုပ်နေသည်...", "Downloading voice clone engine...")) {
            engine?.close()
            engine = null
            var lastPercent = -1
            ModelPack.downloadAndInstall(filesDir, modelDir()) { downloaded, total ->
                val percent = if (total > 0) (downloaded * 100 / total).toInt() else -1
                if (percent != lastPercent) {
                    lastPercent = percent
                    val mb = downloaded / 1024 / 1024
                    runOnUiThread {
                        status.text = if (percent >= 0) {
                            t(
                                "Voice clone engine download လုပ်နေသည်... $percent% ($mb MB)",
                                "Downloading voice clone engine... $percent% ($mb MB)"
                            )
                        } else {
                            t(
                                "Voice clone engine download လုပ်နေသည်... $mb MB",
                                "Downloading voice clone engine... $mb MB"
                            )
                        }
                    }
                }
            }
            if (TtsEngine.isVoiceInstalled(voiceFile())) {
                t(
                    "Engine download ပြီးပါပြီ ✅ ကိုယ့်အသံ profile လည်း ရှိပြီးသားပါ",
                    "Engine downloaded ✅ Your voice profile is still there"
                )
            } else {
                t(
                    "Engine download ပြီးပါပြီ ✅ အခု ကိုယ့်အသံကို အသံသွင်းပြီး clone လုပ်ပါ",
                    "Engine downloaded ✅ Now record your voice to clone it"
                )
            }
        }
    }

    private fun toggleRecord() {
        val rec = recorder
        if (rec != null) {
            val samples = rec.stop()
            recorder = null
            recordBtn?.text = t("အသံသွင်းမယ် (ကိုယ့်အသံ)", "Record my voice")
            if (samples.isEmpty()) {
                status.text = t("အသံ မရပါ — ပြန်သွင်းပါ", "No audio captured — try again")
                return
            }
            if (f5RecordMode) {
                f5RecordMode = false
                f5RecordBtn?.text = t("Voice clone အတွက်အသံသွင်းမယ်", "Voice clone record")
                saveF5Ref(samples)
            } else {
                cloneAndPreview { samples }
            }
            return
        }
        if (busy) {
            status.text = t("အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ", "Busy, please wait")
            return
        }
        if (!TtsEngine.isCloneEngineInstalled(modelDir())) {
            status.text = t(
                "Voice clone engine ကို အရင် download လုပ်ပါ",
                "Download the voice clone engine first"
            )
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), recordPermCode)
            return
        }
        startRecording()
    }

    private fun startRecording() {
        stopPlayer()
        val rec = VoiceRecorder { elapsed, levelDb ->
            runOnUiThread {
                val sec = elapsed.toInt()
                recordBtn?.text = t("ရပ်မယ် ($sec စက္ကန့်)", "Stop ($sec s)")
                status.text = if (f5RecordMode) {
                    t(
                        "F5 အတွက် အသံသွင်းနေသည်... $sec စက္ကန့် (အသံအဆင့် ${levelDb.toInt()} dB)\n" +
                            "စာဖတ်ပြီးရင် ရပ်ပါ",
                        "Recording for F5... $sec s (level ${levelDb.toInt()} dB)\nStop when done reading"
                    )
                } else {
                    t(
                        "အသံသွင်းနေသည်... $sec စက္ကန့် (အသံအဆင့် ${levelDb.toInt()} dB)\n" +
                            "၈–၁၀ စက္ကန့်လောက် ဖတ်ပြီးမှ ရပ်ပါ",
                        "Recording... $sec s (level ${levelDb.toInt()} dB)\nRead for 8-10 s, then stop"
                    )
                }
            }
        }
        try {
            rec.start()
            recorder = rec
            recordBtn?.text = t("ရပ်မယ် (0 စက္ကန့်)", "Stop (0 s)")
            status.text = t(
                "အသံသွင်းနေသည်... စာကို recap အသံမျိုးနဲ့ ဖတ်ပါ",
                "Recording... read the script in your recap voice"
            )
        } catch (e: Throwable) {
            recorder = null
            status.text = t(
                "အသံသွင်း မရပါ ❌ ${e.message}",
                "Cannot record ❌ ${e.message}"
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == recordPermCode) {
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            ) {
                startRecording()
            } else {
                status.text = t(
                    "မိုက်ခရိုဖုန်း permission လိုပါတယ် — Settings မှာ ခွင့်ပြုပေးပါ",
                    "Microphone permission is needed — allow it in Settings"
                )
            }
        }
    }

    private fun pickVoiceFile() {
        if (!TtsEngine.isCloneEngineInstalled(modelDir())) {
            status.text = t(
                "Voice clone engine ကို အရင် download လုပ်ပါ",
                "Download the voice clone engine first"
            )
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        startActivityForResult(intent, voiceCode)
    }

    /** Clone from reference samples, then synthesize + play a preview. */
    private fun cloneAndPreview(getSamples: () -> FloatArray) {
        stopPlayer()
        runJob(t("ကိုယ့်အသံ clone လုပ်နေသည်...", "Cloning your voice...")) {
            engine?.close()
            engine = null
            val samples = getSamples()
            val stats = VoiceClone.cloneFromSamples(samples, modelDir(), voiceFile()) { i, n ->
                runOnUiThread {
                    status.text = t(
                        "ကိုယ့်အသံ clone လုပ်နေသည်... အပိုင်း $i/$n",
                        "Cloning your voice... part $i/$n"
                    )
                }
            }
            val preview = synthesizePreview()
            runOnUiThread { playFile(preview) }
            t(
                "ကိုယ့်အသံ clone ပြီးပါပြီ ✅ (စကားသံ ${"%.0f".format(stats.speechSeconds)} စက္ကန့်၊ " +
                    "အပိုင်း ${stats.chunks} ခု) — စမ်းအသံကို နားထောင်ပါ။ " +
                    "မတူသေးရင် ပိုရှည်ရှည် ပြန်သွင်းပါ",
                "Voice cloned ✅ (${"%.0f".format(stats.speechSeconds)} s of speech, " +
                    "${stats.chunks} parts) — listen to the preview. " +
                    "Record a longer sample if it does not sound like you yet"
            )
        }
    }

    private fun f5Dir() = File(filesDir, "f5model")
    private fun f5RefFile() = File(File(filesDir, "voice"), "f5_ref.wav")

    private fun downloadF5Pack() {
        if (busy) return
        runJob(t("F5 engine download လုပ်နေသည်...", "Downloading F5 engine...")) {
            var lastPercent = -1
            F5Engine.downloadAndInstall(filesDir, f5Dir()) { downloaded, total ->
                val percent = if (total > 0) (downloaded * 100 / total).toInt() else -1
                if (percent != lastPercent) {
                    lastPercent = percent
                    val mb = downloaded / 1024 / 1024
                    runOnUiThread {
                        status.text = t(
                            "F5 engine download လုပ်နေသည်... $percent% ($mb MB)",
                            "Downloading F5 engine... $percent% ($mb MB)"
                        )
                    }
                }
            }
            t("F5 engine download ပြီးပါပြီ ✅ F5 အတွက် အသံသွင်းပြီး စမ်းအသံ ထုတ်ကြည့်ပါ",
                "F5 engine downloaded ✅ Record for F5, then generate the preview")
        }
    }

    private fun toggleF5Record() {
        if (recorder != null) {
            toggleRecord()
            return
        }
        if (busy) {
            status.text = t("အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ", "Busy, please wait")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), recordPermCode)
            return
        }
        f5RecordMode = true
        startRecording()
        f5RecordBtn?.text = t("ရပ်မယ်", "Stop")
        status.text = t(
            "F5 အတွက် အသံသွင်းနေသည်... စာကို ဖတ်ပြီးရင် ရပ်ပါ:\n" +
                "မင်္ဂလာပါ။ ကျွန်တော်က စိုးမင်းဦး ဖြစ်ပါတယ်။ ဒီနေ့ ဇာတ်လမ်းအကျဉ်းလေးကို စတင်လိုက်ကြရအောင်။",
            "Recording for F5... read the script, then stop"
        )
    }

    /** Save recorded 44.1 kHz samples as 24 kHz mono wav for F5. */
    private fun saveF5Ref(samples: FloatArray) {
        val ratio = 44100.0 / F5Engine.RATE
        val outLen = (samples.size / ratio).toInt()
        val out = FloatArray(outLen)
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt().coerceAtMost(samples.size - 2)
            val frac = (pos - idx).toFloat()
            out[i] = samples[idx] * (1 - frac) + samples[idx + 1] * frac
        }
        val file = f5RefFile()
        file.parentFile?.mkdirs()
        val dataSize = out.size * 2
        file.outputStream().buffered().use { o ->
            fun str(x: String) = o.write(x.toByteArray(Charsets.US_ASCII))
            fun int32(v: Int) {
                o.write(v and 0xFF); o.write((v shr 8) and 0xFF)
                o.write((v shr 16) and 0xFF); o.write((v shr 24) and 0xFF)
            }
            fun int16(v: Int) { o.write(v and 0xFF); o.write((v shr 8) and 0xFF) }
            str("RIFF"); int32(36 + dataSize); str("WAVE")
            str("fmt "); int32(16); int16(1); int16(1)
            int32(F5Engine.RATE); int32(F5Engine.RATE * 2); int16(2); int16(16)
            str("data"); int32(dataSize)
            for (v in out) int16((v.coerceIn(-1f, 1f) * 32767).toInt())
        }
        status.text = t(
            "F5 အသံ သိမ်းပြီးပါပြီ ✅ (${"%.1f".format(out.size.toDouble() / F5Engine.RATE)} စက္ကန့်) — " +
                "F5 စမ်းအသံ ထုတ်ကြည့်ပါ",
            "F5 voice saved ✅ — now generate the F5 preview"
        )
    }

    /** Upload an own voice file as the F5 reference (script text is assumed). */
    private fun pickF5VoiceFile() {
        if (busy) {
            status.text = t("အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ", "Busy, please wait")
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        startActivityForResult(intent, f5VoiceCode)
    }

    private fun f5Preview() {
        if (!F5Engine.isInstalled(f5Dir())) {
            status.text = t("F5 engine ကို အရင် download လုပ်ပါ", "Download the F5 engine first")
            return
        }
        if (!f5RefFile().exists()) {
            status.text = t("F5 အတွက် အသံ အရင်သွင်းပါ", "Record your voice for F5 first")
            return
        }
        stopPlayer()
        runJob(t("F5 စမ်းအသံ ထုတ်နေသည်...", "Generating F5 preview...")) {
            val bytes = f5RefFile().readBytes()
            val n = (bytes.size - 44) / 2
            val ref = FloatArray(n)
            for (i in 0 until n) {
                val lo = bytes[44 + i * 2].toInt() and 0xFF
                val hi = bytes[44 + i * 2 + 1].toInt()
                ref[i] = ((hi shl 8) or lo) / 32768f
            }
            val out = File(filesDir, "f5_preview.wav")
            val seconds = F5Engine.synthesize(
                f5Dir(), ref,
                "မင်္ဂလာပါ။ ကျွန်တော်က စိုးမင်းဦး ဖြစ်ပါတယ်။ ဒီနေ့ ဇာတ်လမ်းအကျဉ်းလေးကို စတင်လိုက်ကြရအောင်။",
                "ဒီနေ့တော့ ရွာလေးတစ်ရွာမှာ နေထိုင်တဲ့ လူငယ်လေးတစ်ယောက်ရဲ့ အကြောင်းကို " +
                    "ပြောပြသွားမှာ ဖြစ်ပါတယ်။ သူ့ဘဝမှာ မမျှော်လင့်ထားတဲ့ အဖြစ်အပျက်တွေ ဖြစ်လာခဲ့ပါတယ်။",
                out
            ) { step, total ->
                runOnUiThread {
                    status.text = t(
                        "F5 စမ်းအသံ ထုတ်နေသည်... အဆင့် $step/$total",
                        "Generating F5 preview... step $step/$total"
                    )
                }
            }
            runOnUiThread { playFile(out) }
            t("F5 စမ်းအသံ ပြီးပါပြီ ✅ ကြာချိန် ${"%.0f".format(seconds)} စက္ကန့် — နားထောင်ကြည့်ပါ",
                "F5 preview done ✅ took ${"%.0f".format(seconds)} s — listen to it")
        }
    }

    private fun previewVoice() {
        if (!TtsEngine.isModelInstalled(modelDir())) {
            status.text = t(
                "Voice clone engine ကို အရင် download လုပ်ပါ",
                "Download the voice clone engine first"
            )
            return
        }
        if (!TtsEngine.isVoiceInstalled(voiceFile())) {
            status.text = t(
                "ကိုယ့်အသံ profile မရှိသေးပါ — အသံသွင်းပြီး clone အရင်လုပ်ပါ",
                "No voice profile yet — record and clone your voice first"
            )
            return
        }
        stopPlayer()
        runJob(t("စမ်းအသံ ထုတ်နေသည်...", "Generating preview...")) {
            val preview = synthesizePreview()
            runOnUiThread { playFile(preview) }
            t("စမ်းအသံ ဖွင့်နေပါတယ် ▶", "Playing preview ▶")
        }
    }

    /** Must be called on the worker thread. Returns the preview wav file. */
    private fun synthesizePreview(): File {
        val preview = File(filesDir, "voice_preview.wav")
        val e = TtsEngine(modelDir(), voiceFile())
        e.cfg = cfgVal
        try {
            e.synthesize(
                "မင်္ဂလာပါ။ ဒါက ကိုယ့်အသံနဲ့ ဖတ်ထားတဲ့ စမ်းသပ်အသံပါ။ " +
                    "ဒီနေ့ ဇာတ်လမ်းအကျဉ်းလေးကို စတင်လိုက်ကြရအောင်။",
                preview, 1.0
            ) { _, _ -> }
        } finally {
            e.close()
        }
        return preview
    }

    private fun playFile(file: File) {
        stopPlayer()
        try {
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                setOnCompletionListener { stopPlayer() }
                start()
            }
        } catch (e: Throwable) {
            status.text = t("အသံ မဖွင့်နိုင်ပါ ❌ ${e.message}", "Cannot play audio ❌ ${e.message}")
        }
    }

    private fun pickModel() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, modelCode)
    }

    // အသံ download စာမျက်နှာကို တိုက်ရိုက် ဖွင့်ပေးခြင်း (မရရင် TTS Settings၊ ဒါလည်းမရရင် Settings)
    private fun openTtsData() {
        val tries = listOf(
            Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA),
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(android.provider.Settings.ACTION_SETTINGS)
        )
        for (i in tries) {
            try {
                startActivity(i)
                return
            } catch (e: Exception) {
            }
        }
    }

    private fun pickEnglishVoice() {
        if (narr == 0) {
            status.text = t("အပေါ်က dropdown မှာ မြန်မာမဟုတ်တဲ့ ဘာသာတစ်ခု အရင်ရွေးပါ", "Choose a non-Myanmar language in the dropdown above first")
            return
        }
        if (busy) return
        val loc = enLocales[langIdx()]
        val key = "en_voice_$narr"
        status.text = t("အသံစာရင်း ရှာနေသည်...", "Looking for voices...")
        worker.execute {
            val e = EnglishTts(this, loc, null)
            val names = e.voiceNames()
            val state = e.state
            runOnUiThread {
                if (state != 0 || names.isEmpty()) {
                    e.close()
                    status.text = t(
                        "${loc.displayName} အသံ မတွေ့ပါ။ 'ဖုန်း TTS Settings' ခလုတ်ကနေ voice data download လုပ်ပါ",
                        "No ${loc.displayName} voices found. Use the 'Phone TTS settings' button to download voice data"
                    )
                } else {
                    val labels = names.mapIndexed { i, n -> "${i + 1}. " + EnglishTts.label(n) }.toTypedArray()
                    var chosen = names.indexOf(prefs.getString(key, null)).coerceAtLeast(0)
                    AlertDialog.Builder(this)
                        .setTitle(t("အသံကို နှိပ်ရင် နားထောင်လို့ရပါတယ်", "Tap a voice to hear it"))
                        .setSingleChoiceItems(labels, chosen) { _, which ->
                            chosen = which
                            e.preview(names[which], langSamples[langIdx()])
                        }
                        .setPositiveButton("OK") { _, _ ->
                            prefs.edit().putString(key, names[chosen]).apply()
                            status.text = t("အသံ ရွေးပြီးပါပြီ ✅ " + labels[chosen], "Voice selected ✅ " + labels[chosen])
                        }
                        .setNegativeButton(t("မလုပ်တော့ဘူး", "Cancel"), null)
                        .setOnDismissListener { e.close() }
                        .show()
                    status.text = t("အသံ ${names.size} ခု တွေ့ပါတယ်", "Found ${names.size} voices")
                }
            }
        }
    }

// voice span တွေနဲ့အတူ မူရင်းဗီဒီယိုထဲက segment အချိန် (os/oe) ကိုပါ သိမ်းတယ်။
    // Fairuse က narration နဲ့ scene ကိုက်အောင် အဲဒီအချိန်ကို သုံးတယ်။
    // segs က speed နဲ့ စားထားပြီးသားမို့ မူရင်းအချိန်ရဖို့ speed နဲ့ ပြန်မြှောက်တယ်။
    private fun writeSpans(spans: List<Seg>, segs: List<Seg>, speed: Double) {
        val js = JSONArray()
        var j = 0
        for (sp in spans) {
            while (j < segs.size && segs[j].text != sp.text) j++
            val o = JSONObject().put("s", sp.start).put("e", sp.end).put("t", sp.text)
            if (j < segs.size) {
                o.put("os", segs[j].start * speed).put("oe", segs[j].end * speed)
                j++
            }
            js.put(o)
        }
        File(filesDir, "recap_spans.json").writeText(js.toString())
        prefs.edit().putString("voice_owner", videoUri?.toString() ?: "").apply()
    }

    private fun speakLabel() = if (narr == 0 && naraVoice.isNotEmpty()) {
        val name = NaraEngine.VOICES.firstOrNull { it.id == naraVoice }?.nameMy ?: naraVoice
        t("Nara $name နဲ့ ဖတ်မယ်", "Read with Nara $name")
    } else if (narr == 0) t("ကိုယ့်အသံနဲ့ ဖတ်မယ်", "Read in my voice")
    else t(langNames[langIdx()] + " နဲ့ ဖတ်မယ်", "Read in " + langNames[langIdx()])

    private fun speakEnglish() {
        prefs.edit().putString("input", cleanInput()).apply()
        stopPlayer()
        val now = speed
        val rate = voiceSpeed.toFloat()
        val segs = segments()?.map { Seg(it.start / now, it.end / now, it.text, it.speaker, it.type) }
        val raw = cleanInput()
        val text = if (raw.isEmpty()) langSamples[langIdx()] else textToRead()
        val loc = enLocales[langIdx()]
        val voiceName = prefs.getString("en_voice_$narr", null)
        runVoiceJob(t("အသံထုတ်နေသည်...", "Generating voice...")) {
            val began = System.currentTimeMillis()
            val e = EnglishTts(this, loc, voiceName)
            try {
                if (e.state == 1) {
                    throw IllegalStateException(
                        t(
                            "ဖုန်းမှာ Text-to-speech engine စတင်မရပါ။ Settings → Text-to-speech ထဲမှာ Google TTS ကို ရွေးပါ",
                            "The phone's text-to-speech engine could not start. Choose Google TTS in Settings → Text-to-speech"
                        )
                    )
                }
                if (e.state == 2) {
                    runOnUiThread { openTtsData() }
                    throw IllegalStateException(
                        t(
                            "${loc.displayName} အသံ ဖုန်းထဲ မရှိသေးပါ။ အောက်က 'ဖုန်း TTS Settings' ခလုတ်ကနေ Google TTS ⚙ → Install voice data → ${loc.displayName} ကို download လုပ်ပါ [${e.detail()}]",
                            "${loc.displayName} voice is not installed. Use the 'Phone TTS settings' button: Google TTS ⚙ → Install voice data → download ${loc.displayName} [${e.detail()}]"
                        )
                    )
                }
                val progress = { i: Int, n: Int ->
                    checkVoiceCancel()
                    runOnUiThread { status.text = t("အသံထုတ်နေသည်... $i/$n", "Generating voice... $i/$n") }
                }
                if (segs != null) {
                    val spans = e.synthesizeTimeline(segs, audioFile(), rate, progress)
                    File(filesDir, "recap.srt").writeText(toSrt(spans))
                    writeSpans(spans, segs, now)
                    srcSpans = null
                    getSharedPreferences("recap", 0).edit().putFloat("speed", now.toFloat()).apply()
                } else {
                    File(filesDir, "recap.srt").delete()
                    File(filesDir, "recap_spans.json").delete()
                    e.synthesize(text, audioFile(), rate, progress)
                    getSharedPreferences("recap", 0).edit().putFloat("speed", 1f).apply()
                }
            } finally {
                e.close()
            }
            t("ပြီးပါပြီ ✅ (${(System.currentTimeMillis() - began) / 1000} စက္ကန့်)", "Done ✅ (${(System.currentTimeMillis() - began) / 1000} s)")
        }
    }

    private fun naraDir(voiceId: String) = NaraEngine.voiceDir(filesDir, voiceId)

    private fun naraVoiceBtnText(voice: NaraEngine.Voice): String =
        if (NaraEngine.isInstalled(naraDir(voice.id))) {
            t("${voice.nameMy} စမ်းနားထောင်မယ် ▶", "Preview ${voice.nameEn} ▶")
        } else {
            t("${voice.nameMy} download (~190 MB)", "Download ${voice.nameEn} (~190 MB)")
        }

    private fun downloadNaraVoice(voice: NaraEngine.Voice, btn: Button) {
        NaraEngine.cancelled = false
        runJob(t(
            "Nara ${voice.nameMy} download လုပ်နေသည်...",
            "Downloading Nara ${voice.nameEn}..."
        )) {
            try {
                NaraEngine.downloadVoice(filesDir, voice.id, naraDir(voice.id)) { downloaded, total ->
                    val percent = if (total > 0) downloaded * 100 / total else 0
                    val mb = downloaded / (1024 * 1024)
                    runOnUiThread {
                        status.text = t(
                            "Nara ${voice.nameMy} download လုပ်နေသည်... $percent% ($mb MB)",
                            "Downloading Nara ${voice.nameEn}... $percent% ($mb MB)"
                        )
                    }
                }
                runOnUiThread { btn.text = naraVoiceBtnText(voice) }
                t(
                    "Nara ${voice.nameMy} download ပြီးပါပြီ ✅ အပေါ်မှာ Nara ${voice.nameMy} ကို ရွေးပြီး ဖတ်လို့ရပါပြီ",
                    "Nara ${voice.nameEn} downloaded ✅ Select it above to narrate with it"
                )
            } catch (e: NaraEngine.Cancelled) {
                t("Download ရပ်လိုက်ပါပြီ", "Download stopped")
            }
        }
    }

    private fun naraPreview(voice: NaraEngine.Voice) {
        stopPlayer()
        runJob(t(
            "Nara ${voice.nameMy} စမ်းအသံ ထုတ်နေသည်...",
            "Generating Nara ${voice.nameEn} preview..."
        )) {
            val out = File(filesDir, "nara_preview.wav")
            val seconds = NaraEngine.synthesize(
                naraDir(voice.id),
                "မင်္ဂလာပါ။ ဒီနေ့တော့ ရွာလေးတစ်ရွာမှာ နေထိုင်တဲ့ လူငယ်လေးတစ်ယောက်ရဲ့ " +
                    "အကြောင်းကို ပြောပြသွားမှာ ဖြစ်ပါတယ်။",
                out
            )
            runOnUiThread { playFile(out) }
            t(
                "Nara ${voice.nameMy} စမ်းအသံ ပြီးပါပြီ ✅ ကြာချိန် ${"%.1f".format(seconds)} စက္ကန့် — နားထောင်ကြည့်ပါ",
                "Nara ${voice.nameEn} preview done ✅ took ${"%.1f".format(seconds)} s — listen to it"
            )
        }
    }

    /** Narration in a Nara preset voice, segment by segment. */
    private fun speakNara(voice: NaraEngine.Voice) {
        prefs.edit().putString("input", cleanInput()).apply()
        stopPlayer()
        val text = textToRead()
        val now = speed
        val voiceRate = voiceSpeed
        val segs = segments()?.map { Seg(it.start / now, it.end / now, it.text, it.speaker, it.type) }
            ?: listOf(Seg(0.0, 0.0, text))
        NaraEngine.cancelled = false
        runVoiceJob(t(
            "Nara ${voice.nameMy} အသံ ထုတ်နေသည်...",
            "Generating Nara ${voice.nameEn} voice..."
        )) {
            val began = System.currentTimeMillis()
            try {
                val spans = NaraEngine.synthesizeTimeline(
                    naraDir(voice.id), segs, audioFile(), voiceRate
                ) { i, n ->
                    checkVoiceCancel()
                    runOnUiThread {
                        status.text = t(
                            "Nara ${voice.nameMy} အသံ ထုတ်နေသည်... အပိုင်း $i/$n",
                            "Generating Nara ${voice.nameEn} voice... part $i/$n"
                        )
                    }
                }
                if (segments() != null) {
                    File(filesDir, "recap.srt").writeText(toSrt(spans))
                    writeSpans(spans, segs, now)
                    srcSpans = null
                    getSharedPreferences("recap", 0).edit().putFloat("speed", now.toFloat()).apply()
                } else {
                    File(filesDir, "recap.srt").delete()
                    File(filesDir, "recap_spans.json").delete()
                    getSharedPreferences("recap", 0).edit().putFloat("speed", 1f).apply()
                }
                t(
                    "Nara ${voice.nameMy} အသံ ပြီးပါပြီ ✅ (${(System.currentTimeMillis() - began) / 1000} စက္ကန့်)",
                    "Nara ${voice.nameEn} voice done ✅ (${(System.currentTimeMillis() - began) / 1000} s)"
                )
            } catch (e: NaraEngine.Cancelled) {
                t("ရပ်လိုက်ပါပြီ", "Stopped")
            }
        }
    }

    /** Narration in the F5 cloned voice, segment by segment with resume cache. */
    private fun speakF5() {
        prefs.edit().putString("input", cleanInput()).apply()
        stopPlayer()
        val text = textToRead()
        val now = speed
        val segs = segments()?.map { Seg(it.start / now, it.end / now, it.text, it.speaker, it.type) }
            ?: listOf(Seg(0.0, 0.0, text))
        F5Engine.cancelled = false
        runVoiceJob(t("F5 အသံ ထုတ်နေသည်...", "Generating F5 voice...")) {
            val began = System.currentTimeMillis()
            try {
                val ref = F5Engine.readRefWav(f5RefFile())
                val spans = F5Engine.synthesizeTimeline(
                    f5Dir(), File(filesDir, "f5cache"), ref,
                    "မင်္ဂလာပါ။ ကျွန်တော်က စိုးမင်းဦး ဖြစ်ပါတယ်။ ဒီနေ့ ဇာတ်လမ်းအကျဉ်းလေးကို စတင်လိုက်ကြရအောင်။",
                    "ref-${f5RefFile().lastModified()}-${f5RefFile().length()}",
                    segs, audioFile()
                ) { i, n ->
                    checkVoiceCancel()
                    runOnUiThread {
                        status.text = t(
                            "F5 အသံ ထုတ်နေသည်... အပိုင်း $i/$n (ဖုန်းပူရင် ရပ်ပြီး နောက်မှ ဆက်လုပ်လို့ရပါတယ်)",
                            "Generating F5 voice... part $i/$n (you can stop and resume later)"
                        )
                    }
                }
                if (segments() != null) {
                    File(filesDir, "recap.srt").writeText(toSrt(spans))
                    writeSpans(spans, segs, now)
                    srcSpans = null
                    getSharedPreferences("recap", 0).edit().putFloat("speed", now.toFloat()).apply()
                }
                t("F5 အသံ ပြီးပါပြီ ✅ (${(System.currentTimeMillis() - began) / 60000} မိနစ်)",
                    "F5 voice done ✅ (${(System.currentTimeMillis() - began) / 60000} min)")
            } catch (e: F5Engine.Cancelled) {
                t("ရပ်လိုက်ပါပြီ — ပြီးပြီးသား အပိုင်းတွေ သိမ်းထားလို့ ပြန်နှိပ်ရင် ဆက်လုပ်ပါမယ်",
                    "Stopped — finished parts are kept, tap again to resume")
            }
        }
    }

    // JSON အဆုံးချိန်က ဗီဒီယိုကြာချိန်ထက် ကျော်နေရင် သတိပေးစာ ပြန်ပေးမယ် (မကျော်ရင် "")
    private fun jsonOverWarning(): String {
        if (durMs <= 0) return ""
        return try {
            val arr = JSONArray(cleanInput())
            var maxEnd = 0.0
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i).optDouble("end", 0.0)
                if (e > maxEnd) maxEnd = e
            }
            val durSec = durMs / 1000.0
            if (maxEnd > durSec + 0.5) {
                t(
                    "⚠️ JSON အဆုံးချိန် ${String.format(java.util.Locale.US, "%.1f", maxEnd)} စက္ကန့်က ဗီဒီယိုကြာချိန် ${String.format(java.util.Locale.US, "%.1f", durSec)} စက္ကန့်ထက် ကျော်နေပါတယ်။ ဒီအတိုင်း အသံထုတ်ရင် နောက်ဆုံးအသံတွေ အမည်းရောင် screen ပေါ် ရောက်သွားပါမယ်။ Prompt အသစ်နဲ့ Gemini JSON အသစ် ပြန်ယူပါနော်",
                    "⚠️ JSON ends at ${String.format(java.util.Locale.US, "%.1f", maxEnd)}s, beyond the video length ${String.format(java.util.Locale.US, "%.1f", durSec)}s. Generating now would put the last lines over the black end screen. Please get a fresh JSON from Gemini with the new prompt"
                )
            } else ""
        } catch (e: Exception) {
            ""
        }
    }


    // ---------- Dub: ဇာတ်ကောင်တိုင်း ကိုယ့်အသံနဲ့ (Multi voice) ----------
    private fun readWavMono44(f: File): FloatArray {
        val b = f.readBytes()
        if (b.size < 44) return FloatArray(0)
        val bb = ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var pos = 12; var channels = 1; var srcRate = 24000; var bits = 16
        var dataStart = -1; var dataLen = 0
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
        if (srcRate == 44100 || frames == 0) return mono
        val outLen = (frames.toLong() * 44100 / srcRate).toInt()
        val out = FloatArray(outLen)
        val step = srcRate.toDouble() / 44100
        for (i in 0 until outLen) {
            val pp = i * step
            val k = pp.toInt().coerceAtMost(frames - 1)
            val k2 = (k + 1).coerceAtMost(frames - 1)
            val fr = (pp - k).toFloat()
            out[i] = mono[k] * (1 - fr) + mono[k2] * fr
        }
        return out
    }

    // pitch ပြောင်းပြီး ကြာချိန် မူလအတိုင်း ပြန်ထားခြင်း (resample + overlap-add stretch)
    private fun pitchShift(a: FloatArray, factor: Double): FloatArray {
        if (a.isEmpty() || factor in 0.97..1.03) return a
        val rsLen = (a.size / factor).toInt().coerceAtLeast(1)
        val rs = FloatArray(rsLen)
        for (i in 0 until rsLen) {
            val pp = i * factor
            val k = pp.toInt().coerceAtMost(a.size - 1)
            val k2 = (k + 1).coerceAtMost(a.size - 1)
            val fr = (pp - k).toFloat()
            rs[i] = a[k] * (1 - fr) + a[k2] * fr
        }
        val win = 1024; val hopOut = 256
        val hopIn = hopOut * rs.size.toDouble() / a.size
        val out = FloatArray(a.size + win)
        val norm = FloatArray(a.size + win)
        var inPos = 0.0; var outPos = 0
        while (outPos < a.size) {
            var start = inPos.toInt()
            if (start >= rs.size) break
            // WSOLA: align the next grain with the output tail to avoid phasiness/noise
            if (outPos >= hopOut) {
                var best = start; var bestScore = Double.NEGATIVE_INFINITY
                val lo = maxOf(0, start - 256); val hi = minOf(rs.size - hopOut, start + 256)
                var cand = lo
                while (cand <= hi) {
                    var score = 0.0
                    var j = 0
                    while (j < hopOut) {
                        score += out[outPos - hopOut + j].toDouble() * rs[cand + j]
                        j += 4
                    }
                    if (score > bestScore) { bestScore = score; best = cand }
                    cand += 4
                }
                start = best
            }
            for (j in 0 until win) {
                val idx = start + j
                if (idx >= rs.size) break
                val w = (0.5 - 0.5 * Math.cos(2 * Math.PI * j / (win - 1))).toFloat()
                out[outPos + j] += rs[idx] * w
                norm[outPos + j] += w
            }
            inPos += hopIn; outPos += hopOut
        }
        return FloatArray(a.size) { i ->
            if (norm[i] > 0.01f) (out[i] / norm[i]).coerceIn(-1f, 1f) else 0f
        }
    }

    private fun speakDub() {
        prefs.edit().putString("input", cleanInput()).apply()
        stopPlayer()
        val now = speed
        val rawSegs = segments()
        if (rawSegs == null) {
            status.text = t("Dub အတွက် JSON အရင် ထည့်ပါ", "Add the dub JSON first")
            return
        }
        if (narr != 0) { speakEnglish(); return }
        val segs = rawSegs.map { Seg(it.start / now, it.end / now, it.text, it.speaker, it.type) }
        val female = listOf("shoon", "thazin")
        val male = listOf("ko-banyar", "htet-myat")
        fun pickVoice(seg: Seg): String? {
            val pool = if (seg.type in listOf("woman", "old_woman", "girl")) female else male
            val first = pool[Math.abs(seg.speaker) % pool.size]
            val ordered = listOf(first) + pool + female + male
            return ordered.firstOrNull { NaraEngine.isInstalled(naraDir(it)) }
        }
        if (segs.any { pickVoice(it) == null }) {
            status.text = t(
                "Dub အသံတွေအတွက် Nara အသံတွေ အရင် download လုပ်ပါ (အနည်းဆုံး ကျား ၁ + မ ၁)",
                "Download Nara voices first for dubbing (at least one male + one female)"
            )
            return
        }
        NaraEngine.cancelled = false
        runVoiceJob(t("Dub အသံ ထုတ်နေသည်...", "Generating dub voices...")) {
            val began = System.currentTimeMillis()
            val rate = 44100
            val spans = ArrayList<Seg>()
            val out = audioFile()
            java.io.RandomAccessFile(out, "rw").use { f ->
                f.setLength(0)
                f.write(ByteArray(44))
                var written = 0L
                fun silence(samples: Long) {
                    var left = samples * 2
                    val zeros = ByteArray(65536)
                    while (left > 0) {
                        val k = minOf(left, zeros.size.toLong()).toInt()
                        f.write(zeros, 0, k); left -= k
                    }
                }
                for ((i, seg) in segs.withIndex()) {
                    checkVoiceCancel()
                    runOnUiThread {
                        status.text = t(
                            "Dub အသံ ထုတ်နေသည်... အပိုင်း ${i + 1}/${segs.size}",
                            "Generating dub voices... part ${i + 1}/${segs.size}"
                        )
                    }
                    if (seg.text.isBlank()) continue
                    val voiceId = pickVoice(seg)!!
                    val tmp = File(cacheDir, "dub_seg.wav")
                    val typeSpeed = when (seg.type) {
                        "old_man", "old_woman" -> 0.9
                        "boy", "girl" -> 1.05
                        else -> 1.0
                    }
                    NaraEngine.synthesize(naraDir(voiceId), seg.text, tmp, voiceSpeed * typeSpeed)
                    var audio = readWavMono44(tmp)
                    val basePitch = when (seg.type) {
                        "man" -> 0.97; "woman" -> 1.03; "old_man" -> 0.85
                        "old_woman" -> 0.92; "boy" -> 1.25; "girl" -> 1.35
                        else -> 1.0
                    }
                    val pitch = basePitch * (1.0 + ((Math.abs(seg.speaker) % 3) - 1) * 0.02)
                    audio = pitchShift(audio, pitch)
                    val limitSec = if (i + 1 < segs.size) segs[i + 1].start - seg.start
                        else seg.end - seg.start
                    audio = TimelineFit.fit(audio, (limitSec * rate).toInt(), rate)
                    val begin = (seg.start * rate).toLong()
                    f.seek(44 + written * 2)
                    if (begin > written) silence(begin - written) else f.seek(44 + begin * 2)
                    written = begin
                    val buf = ByteBuffer.allocate(audio.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    for (v in audio) buf.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
                    f.write(buf.array())
                    written += audio.size
                    spans.add(Seg(begin.toDouble() / rate, written.toDouble() / rate, seg.text))
                }
                val endSample = (segs.last().end * rate).toLong()
                if (endSample > written) { silence(endSample - written); written = endSample }
                val head = ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                head.put("RIFF".toByteArray()).putInt(36 + (written * 2).toInt())
                    .put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                    .putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
                    .put("data".toByteArray()).putInt((written * 2).toInt())
                f.seek(0); f.write(head.array())
            }
            File(filesDir, "recap.srt").writeText(toSrt(spans))
            writeSpans(spans, segs, now)
            srcSpans = null
            getSharedPreferences("recap", 0).edit().putFloat("speed", now.toFloat()).apply()
            t(
                "Dub အသံ ပြီးပါပြီ ✅ (${(System.currentTimeMillis() - began) / 1000} စက္ကန့်)",
                "Dub voice done ✅ (${(System.currentTimeMillis() - began) / 1000} s)"
            )
        }
    }

    private fun speak() {
        val over = jsonOverWarning()
        if (over.isNotEmpty()) {
            status.text = over
            return
        }
        if (dubMode || (segments()?.any { it.type.isNotEmpty() } == true)) {
            speakDub()
            return
        }
        if (narr != 0) {
            speakEnglish()
            return
        }
        if (naraVoice.isNotEmpty()) {
            val voice = NaraEngine.VOICES.firstOrNull { it.id == naraVoice }
            if (voice != null) {
                if (NaraEngine.isInstalled(naraDir(voice.id))) {
                    speakNara(voice)
                } else {
                    status.text = t(
                        "Nara ${voice.nameMy} အသံကို အရင် download လုပ်ပါ (~190 MB)",
                        "Download the Nara ${voice.nameEn} voice first (~190 MB)"
                    )
                }
                return
            }
        }
        if (F5Engine.isInstalled(f5Dir()) && f5RefFile().exists()) {
            speakF5()
            return
        }
        if (!TtsEngine.isModelInstalled(modelDir())) {
            status.text = t(
                "Voice clone engine ကို အရင် download လုပ်ပါ",
                "Download the voice clone engine first"
            )
            return
        }
        if (!TtsEngine.isVoiceInstalled(voiceFile())) {
            status.text = t(
                "ကိုယ့်အသံ profile မရှိသေးပါ — အသံသွင်းပြီး clone အရင်လုပ်ပါ",
                "No voice profile yet — record and clone your voice first"
            )
            return
        }
        prefs.edit().putString("input", cleanInput()).apply()
        stopPlayer()
        val text = textToRead()
        val now = speed
        val voice = voiceSpeed
        val segs = segments()?.map { Seg(it.start / now, it.end / now, it.text, it.speaker, it.type) }
        runVoiceJob(t("အသံထုတ်နေသည်...", "Generating voice...")) {
            val e = engine ?: TtsEngine(modelDir(), voiceFile()).also { engine = it }
            e.cfg = cfgVal
            val began = System.currentTimeMillis()
            val progress = { i: Int, n: Int ->
                checkVoiceCancel()
                runOnUiThread { status.text = t("အသံထုတ်နေသည်... $i/$n", "Generating voice... $i/$n") }
            }
            if (segs != null) {
                val spans = e.synthesizeTimeline(segs, audioFile(), voice, progress)
                File(filesDir, "recap.srt").writeText(toSrt(spans))
                writeSpans(spans, segs, now)
                srcSpans = null
                getSharedPreferences("recap", 0).edit().putFloat("speed", now.toFloat()).apply()
            } else {
                File(filesDir, "recap.srt").delete()
                File(filesDir, "recap_spans.json").delete()
                e.synthesize(text, audioFile(), voice, progress)
                getSharedPreferences("recap", 0).edit().putFloat("speed", 1f).apply()
            }
            t("ပြီးပါပြီ ✅ (${(System.currentTimeMillis() - began) / 1000} စက္ကန့်)", "Done ✅ (${(System.currentTimeMillis() - began) / 1000} s)")
        }
    }

    private fun segments(): List<Seg>? = try {
        val arr = JSONArray(cleanInput())
        List(arr.length()) {
            val o = arr.getJSONObject(it)
            Seg(o.getDouble("start"), o.getDouble("end"), o.getString("text"), o.optInt("speaker", 0), o.optString("type", ""))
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
            status.text = t("ရပ်လိုက်ပါပြီ", "Stopped")
            return
        }
        if (busy || !audioFile().exists()) {
            status.text = t("အသံ အရင်ထုတ်ပါ", "Generate the voice first")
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
            status.text = t("အသံ အရင်ထုတ်ပါ", "Generate the voice first")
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
            status.text = t("JSON နဲ့ အသံ အရင်ထုတ်ပါ", "Add JSON and generate the voice first")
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
        edit.wmText = p.getString("e_wm_text", "") ?: ""
        edit.wmColor = p.getInt("e_wm_color", Color.WHITE)
        edit.wmSize = p.getFloat("e_wm_size", 0.04f)
        edit.wmAlpha = p.getFloat("e_wm_alpha", 0.8f)
        edit.wmX = p.getFloat("e_wm_x", 0.8f)
        edit.wmY = p.getFloat("e_wm_y", 0.06f)
        edit.wmMode = p.getInt("e_wm_mode", 0)
        edit.wmLaneX = p.getInt("e_wm_lane_x", 2)
        edit.wmLaneY = p.getInt("e_wm_lane_y", 0)
        edit.wmPeriod = p.getFloat("e_wm_period", 14f)
        edit.wmBold = p.getBoolean("e_wm_bold", false)
        edit.wmOutline = p.getBoolean("e_wm_outline", true)
        edit.wmOutlineColor = p.getInt("e_wm_ocolor", Color.BLACK)
        edit.wmBg = p.getInt("e_wm_bg", 0)
        edit.wmBgAlpha = p.getFloat("e_wm_bga", 0.6f)
        edit.flip = p.getBoolean("e_flip", false)
        edit.filter = p.getInt("e_filter", 0)
        edit.blurOn = p.getBoolean("e_blur_on", false)
        edit.blurCx = p.getFloat("e_bcx", 0.5f)
        edit.blurCy = p.getFloat("e_bcy", 0.88f)
        edit.blurW = p.getFloat("e_bw", 0.8f)
        edit.blurH = p.getFloat("e_bh", 0.12f)
        edit.blurAlpha = p.getFloat("e_balpha", 1f)
        edit.blurRadius = if (!p.contains("e_brad")) 0.055f else {
            val saved = p.getFloat("e_brad", 0.03f)
            if (p.getBoolean("e_brad_v2", false)) saved else {
                // Blur strength range doubled: keep the same slider
                // position so the blur is immediately stronger.
                val pos = ((saved - 0.005f) / 0.0005f).coerceIn(0f, 100f)
                0.005f + pos * 0.001f
            }
        }
        edit.logoCx = p.getFloat("e_lcx", 0.88f)
        edit.logoCy = p.getFloat("e_lcy", 0.1f)
        edit.logoSize = p.getFloat("e_lsize", 0.15f)
        edit.logoAlpha = p.getFloat("e_lalpha", 1f)
        edit.borderFx = p.getInt("e_border_fx", 0)
        edit.fxEffect = p.getInt("e_fx", 0)
        edit.mqText = p.getString("e_mq_text", "") ?: ""
        edit.mqPos = p.getInt("e_mq_pos", 2)
        edit.mqFont = p.getString("e_mq_font", "") ?: ""
        edit.mqTypeface = loadFont(edit.mqFont)
        edit.mqColor = p.getInt("e_mq_color", Color.WHITE)
        edit.mqOutlineColor = p.getInt("e_mq_ocolor", Color.BLACK)
        edit.mqBgColor = p.getInt("e_mq_bg", Color.BLACK)
        edit.mqBgAlpha = p.getFloat("e_mq_bga", 0.5f)
        edit.mqSpeed = p.getFloat("e_mq_speed", 0.25f)
        edit.mqDuration = p.getFloat("e_mq_duration", 0f)
        edit.mqStart = p.getFloat("e_mq_start", 0f)
        edit.titleText = p.getString("e_title_text", "") ?: ""
        edit.titleSize = p.getFloat("e_title_size", 0.06f)
        edit.titlePos = p.getInt("e_title_pos", 1).coerceIn(0, 5)
        edit.titleFont = p.getString("e_title_font", "") ?: ""
        edit.titleTypeface = loadFont(edit.titleFont)
        edit.titleColor = p.getInt("e_title_color", Color.WHITE)
        edit.titleBgColor = p.getInt("e_title_bg", Color.BLACK)
        edit.titleBgAlpha = p.getFloat("e_title_bga", 0.5f)
        for (i in 0 until 3) {
            edit.capTexts[i] = p.getString("e_cap_text_$i", "") ?: ""
            edit.capStarts[i] = p.getFloat("e_cap_start_$i", 0f)
            edit.capDurations[i] = p.getFloat("e_cap_dur_$i", 0f)
        }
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
            .putString("e_wm_text", edit.wmText)
            .putInt("e_wm_color", edit.wmColor)
            .putFloat("e_wm_size", edit.wmSize)
            .putFloat("e_wm_alpha", edit.wmAlpha)
            .putFloat("e_wm_x", edit.wmX)
            .putFloat("e_wm_y", edit.wmY)
            .putInt("e_wm_mode", edit.wmMode)
            .putInt("e_wm_lane_x", edit.wmLaneX)
            .putInt("e_wm_lane_y", edit.wmLaneY)
            .putFloat("e_wm_period", edit.wmPeriod)
            .putBoolean("e_wm_bold", edit.wmBold)
            .putBoolean("e_wm_outline", edit.wmOutline)
            .putInt("e_wm_ocolor", edit.wmOutlineColor)
            .putInt("e_wm_bg", edit.wmBg)
            .putFloat("e_wm_bga", edit.wmBgAlpha)
            .putBoolean("e_flip", edit.flip)
            .putInt("e_filter", edit.filter)
            .putBoolean("e_blur_on", edit.blurOn)
            .putFloat("e_bcx", edit.blurCx)
            .putFloat("e_bcy", edit.blurCy)
            .putFloat("e_bw", edit.blurW)
            .putFloat("e_bh", edit.blurH)
            .putFloat("e_balpha", edit.blurAlpha)
            .putFloat("e_brad", edit.blurRadius)
            .putBoolean("e_brad_v2", true)
            .putFloat("e_lcx", edit.logoCx)
            .putFloat("e_lcy", edit.logoCy)
            .putFloat("e_lsize", edit.logoSize)
            .putFloat("e_lalpha", edit.logoAlpha)
            .putInt("e_border_fx", edit.borderFx)
            .putInt("e_fx", edit.fxEffect)
            .putString("e_mq_text", edit.mqText)
            .putInt("e_mq_pos", edit.mqPos)
            .putString("e_mq_font", edit.mqFont)
            .putInt("e_mq_color", edit.mqColor)
            .putInt("e_mq_ocolor", edit.mqOutlineColor)
            .putInt("e_mq_bg", edit.mqBgColor)
            .putFloat("e_mq_bga", edit.mqBgAlpha)
            .putFloat("e_mq_speed", edit.mqSpeed)
            .putFloat("e_mq_duration", edit.mqDuration)
            .putFloat("e_mq_start", edit.mqStart)
            .putString("e_title_text", edit.titleText)
            .putFloat("e_title_size", edit.titleSize)
            .putInt("e_title_pos", edit.titlePos)
            .putString("e_title_font", edit.titleFont)
            .putInt("e_title_color", edit.titleColor)
            .putInt("e_title_bg", edit.titleBgColor)
            .putFloat("e_title_bga", edit.titleBgAlpha)
            .apply()
        val capEd = prefs.edit()
        for (i in 0 until 3) {
            capEd.putString("e_cap_text_$i", edit.capTexts.getOrElse(i) { "" })
            capEd.putFloat("e_cap_start_$i", edit.capStarts.getOrElse(i) { 0f })
            capEd.putFloat("e_cap_dur_$i", edit.capDurations.getOrElse(i) { 0f })
        }
        capEd.apply()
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
        val items = listOf(t("ဖုန်းရဲ့ ပုံမှန်ဖောင့်", "Phone default font")) + fontNames
        fontSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        val idx = fontNames.indexOf(select)
        fontSpinner.setSelection(if (idx >= 0) idx + 1 else 0)
    }

    private fun addFont(uri: Uri) {
        // No font-count limit: add as many fonts as storage allows.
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
            status.text = t("ဖောင့် ထည့်ပြီးပါပြီ ✅ $name", "Font added ✅ $name")
        } catch (e: Throwable) {
            File(fontsDir(), name).delete()
            status.text = t("ဒီဖိုင်ကို ဖောင့်အဖြစ် မဖတ်နိုင်ပါ ❌ (.ttf / .otf ကိုပဲ ရွေးပါ)", "Can't read this file as a font ❌ (choose .ttf / .otf)")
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
        pageBtns.clear()
        fun smallBtn(n: String, tint: Int, page: Int? = null, action: () -> Unit) = Button(this).apply {
            text = n
            textSize = 11.5f
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(44)
            minimumHeight = dp(44)
            tag = "preview"
            setPadding(dp(2), dp(6), dp(2), dp(6))
            if (tint != -1) glassBtn(this, tint, false)
            // target-row buttons (tint -1) are painted by paintTargets instead
            if (page != null && tint != -1) pageBtns.add(Triple(this, page, tint))
            setOnClickListener { action() }
        }
        fun btnRow(btns: List<Button>) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            btns.forEach {
                addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        val names = listOf(t("စာတန်း", "Subtitle"), "Blur", "Logo", t("ဗီဒီယို Zoom", "Video Zoom"), "Watermark")
        val row = btnRow(names.mapIndexed { i, n ->
            smallBtn(n, -1) {
                edit.target = i
                paintTargets()
                preview.invalidate()
                showPage(i)
            }.also { targetBtns.add(it) }
        })
        val jumpRow = btnRow(
            listOf(smallBtn(t("ပင်မ", "Main"), 0xFF37474F.toInt(), PAGE_MAIN) { showPage(PAGE_MAIN) }) +
            listOf(
                t("ဖောင့်", "Font") to 5,
                "Ratio" to 6,
                "Border" to 7,
                "Flip" to 8
            ).map { (n, idx) -> smallBtn(n, 0xFF039BE5.toInt(), idx) { showPage(idx) } }
        )
        val voiceRow = btnRow(
            listOf(
                smallBtn(t("အသံများ", "Voices"), 0xFF00897B.toInt(), 9) { showPage(9) },
                smallBtn("Voice clone engine download", 0xFF00897B.toInt(), 10) { showPage(10) },
                smallBtn("Nara voices", 0xFF00897B.toInt(), 11) { showPage(11) }
            )
        )
        val moreRow = btnRow(
            listOf(
                smallBtn("Fairuse", 0xFF8E24AA.toInt(), 12) { showPage(12) },
                smallBtn("Thumbnail", 0xFF00897B.toInt(), PAGE_THUMB) { openThumbPage(true) },
                smallBtn("Filters", 0xFF039BE5.toInt(), 13) { showPage(13) },
                smallBtn(t("စာတန်းပြေး", "Scrolling text"), 0xFF6A1B9A.toInt(), 14) { showPage(14) },
                smallBtn("Title", 0xFFEF6C00.toInt(), 15) { showPage(15) }
            )
        )
        targetRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row)
            addView(jumpRow)
            addView(voiceRow)
            addView(moreRow)
        }
        paintTargets()
    }

    private fun containsView(root: View, target: View?): Boolean {
        if (target == null) return false
        if (root === target) return true
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                if (containsView(root.getChildAt(i), target)) return true
            }
        }
        return false
    }

    // Find a known section header anywhere inside a framed box.
    private fun findHeaderView(box: View): View? {
        for (sv in sectionViews) if (containsView(box, sv)) return sv
        if (containsView(box, capHeader)) return capHeader
        // Other ━━ headers (Nara download, generate, Thumbnail) are local
        // views; they are the box's first child, handled by fallback below.
        return (box as? LinearLayout)?.let {
            if (it.childCount > 0) it.getChildAt(0) else null
        }
    }

    // Marquee (စာတန်းပြေး) page holds two swipeable panels: marquee and
    // captions စာတန်း ၁/၂/၃. Tabs on top are tappable too.
    private fun setupSubPanels(pageLayout: LinearLayout) {
        subPanelA = null
        subPanelB = null
        subTabBtns.clear()
        for (i in 0 until pageLayout.childCount) {
            val box = pageLayout.getChildAt(i)
            // Header may not be child 0 (wrapper/framing changes), so search
            // the whole box subtree by identity.
            when {
                containsView(box, capHeader) -> subPanelB = box
                containsView(box, sectionViews[14]) -> subPanelA = box
            }
        }
        if (subPanelA == null || subPanelB == null) return
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            t("◀ စာတန်းပြေး", "◀ Scrolling text") to 0,
            t("စာတန်း ၁/၂/၃ ▶", "Captions 1/2/3 ▶") to 1
        ).forEach { (name, idx) ->
            val b = Button(this).apply {
                text = name
                textSize = 14f
                minWidth = 0
                minimumWidth = 0
                minHeight = dp(44)
                minimumHeight = dp(44)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                glassBtn(this, 0xFF37474F.toInt(), false)
                setOnClickListener { showSubPanel(idx) }
            }
            tabs.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            subTabBtns.add(b)
        }
        val hint = label(t("◀ ဘေးကို slide ဆွဲပါ ▶", "◀ Slide sideways ▶")).apply {
            gravity = Gravity.CENTER
            textSize = 13f
        }
        pageLayout.addView(
            hint, 0,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        pageLayout.addView(
            tabs, 0,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        showSubPanel(subPanel)
    }

    private fun showSubPanel(i: Int) {
        subPanel = i.coerceIn(0, 1)
        subPanelA?.visibility = if (subPanel == 0) View.VISIBLE else View.GONE
        subPanelB?.visibility = if (subPanel == 1) View.VISIBLE else View.GONE
        subTabBtns.forEachIndexed { idx, b ->
            glassBtn(b, if (idx == subPanel) ORANGE else 0xFF37474F.toInt(), false)
        }
    }

    // ScrollView for the marquee page: clear horizontal swipe switches
    // panel. Touches starting on a SeekBar / swatch row / spinner / input /
    // button are never intercepted, so those controls keep working.
    private inner class SwipeScrollView(ctx: Context) : ScrollView(ctx) {
        var onSwipe: ((Int) -> Unit)? = null
        private var downX = 0f
        private var downY = 0f
        private var swiping = false
        private var allowSwipe = true

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    swiping = false
                    allowSwipe = !startsOnTextOrSwatches(ev.rawX, ev.rawY)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (allowSwipe && Math.abs(dx) > dp(16) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        swiping = true
                        return true
                    }
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (swiping) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_UP -> {
                        val dx = ev.x - downX
                        if (dx < -dp(40)) onSwipe?.invoke(1) // swipe left -> captions
                        else if (dx > dp(40)) onSwipe?.invoke(-1) // swipe right -> subtitle
                        swiping = false
                    }
                    MotionEvent.ACTION_CANCEL -> swiping = false
                }
                return true
            }
            return super.onTouchEvent(ev)
        }

        private fun startsOnTextOrSwatches(rawX: Float, rawY: Float): Boolean {
            fun hit(v: View): Boolean {
                if (v.visibility != View.VISIBLE) return false
                val loc = IntArray(2)
                v.getLocationOnScreen(loc)
                if (rawX < loc[0] || rawX > loc[0] + v.width ||
                    rawY < loc[1] || rawY > loc[1] + v.height
                ) return false
                // Protected: SeekBar dragging, Spinner, text inputs and
                // horizontal swatch rows keep their touches. Everywhere
                // else (labels, headers, buttons, checkboxes, box
                // background) a clear horizontal slide switches panel;
                // intercepting cancels a button/checkbox touch cleanly.
                if (v is SeekBar || v is Spinner ||
                    v is HorizontalScrollView || v is EditText
                ) return true
                if (v is ViewGroup) {
                    for (i in 0 until v.childCount) if (hit(v.getChildAt(i))) return true
                }
                return false
            }
            return hit(this)
        }
    }

    // Show one setting page; preview + play bar + status stay visible above it.
    private fun showPage(page: Int) {
        val p = when (page) { 5 -> 0; 16 -> 14; else -> page } // font shares subtitle page; old captions page -> marquee page
        if (p == PAGE_THUMB) {
            openThumbPage(true)
            return
        }
        thumbPageOpen = false
        currentPage = if (pageScrolls.containsKey(p)) p else PAGE_MAIN
        applyPageVisibility()
    }

    private fun applyPageVisibility() {
        if (currentPage == 16) currentPage = 14 // captions merged into marquee page
        for ((page, sv) in pageScrolls) {
            sv.visibility = if (!thumbPageOpen && page == currentPage) View.VISIBLE else View.GONE
        }
        if (::thumbScroll.isInitialized) {
            thumbScroll.visibility = if (thumbPageOpen) View.VISIBLE else View.GONE
        }
        // Preview stays on top on every page. On setting pages it shrinks and
        // the play bar + status hide, so the setting page below shows fully
        // without scrolling. Main page: normal preview, play + status shown.
        val onMain = !thumbPageOpen && currentPage == PAGE_MAIN
        if (!onMain && playing) stopPlay()
        if (::preview.isInitialized) preview.maxHFrac = if (onMain) 0.28f else 0.21f
        if (::targetRow.isInitialized) {
            targetRow.visibility = View.VISIBLE
            compactTargetRow(onMain)
        }
        if (::playRowView.isInitialized) {
            playRowView.visibility = if (onMain) View.VISIBLE else View.GONE
        }
        if (::status.isInitialized) {
            status.visibility = if (onMain) View.VISIBLE else View.GONE
        }
        paintTargets()
        paintPageBtns()
    }

    // Page buttons: full height on Main, shorter on setting pages.
    private fun compactTargetRow(onMain: Boolean) {
        fun walk(v: View) {
            if (v is Button) {
                val h = dp(if (onMain) 44 else 26)
                v.minHeight = h
                v.minimumHeight = h
                v.setPadding(dp(2), dp(if (onMain) 6 else 2), dp(2), dp(if (onMain) 6 else 2))
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        if (::targetRow.isInitialized) walk(targetRow)
    }

    // Shrink margins/padding/heights inside a setting page so it fits one
    // screen below the preview. Idempotent caps only (safe to re-run).
    private fun compactPage(v: View) {
        val lp = v.layoutParams as? LinearLayout.LayoutParams
        if (lp != null) {
            if (lp.topMargin > dp(2)) lp.topMargin = dp(2)
            if (lp.bottomMargin > dp(2)) lp.bottomMargin = dp(2)
            v.layoutParams = lp
        }
        when (v) {
            is Button -> {
                if (v.minHeight > dp(36)) v.minHeight = dp(36)
                if (v.minimumHeight > dp(36)) v.minimumHeight = dp(36)
                v.setPadding(
                    v.paddingLeft, minOf(v.paddingTop, dp(4)),
                    v.paddingRight, minOf(v.paddingBottom, dp(4))
                )
                val sp = v.textSize / resources.displayMetrics.scaledDensity
                if (sp > 12.5f) v.textSize = 12.5f
            }
            is SeekBar -> {
                if (v.minimumHeight > dp(24)) v.minimumHeight = dp(24)
            }
            is Spinner -> {
                if (v.minimumHeight > dp(36)) v.minimumHeight = dp(36)
                v.setPadding(v.paddingLeft, dp(2), v.paddingRight, dp(2))
            }
            is EditText -> {
                v.setPadding(dp(8), dp(4), dp(8), dp(4))
                val sp = v.textSize / resources.displayMetrics.scaledDensity
                if (sp > 14f) v.textSize = 14f
            }
            is TextView -> {
                if (v.tag != "keep") {
                    val sp = v.textSize / resources.displayMetrics.scaledDensity
                    if (sp > 13.5f) v.textSize = 13.5f
                }
                v.setPadding(
                    v.paddingLeft, minOf(v.paddingTop, dp(4)),
                    v.paddingRight, minOf(v.paddingBottom, dp(2))
                )
            }
            is ViewGroup -> {
                // framed box padding
                if (v is LinearLayout && v.background != null) {
                    v.setPadding(
                        minOf(v.paddingLeft, dp(8)), minOf(v.paddingTop, dp(4)),
                        minOf(v.paddingRight, dp(8)), minOf(v.paddingBottom, dp(6))
                    )
                }
                for (i in 0 until v.childCount) compactPage(v.getChildAt(i))
            }
            else -> {
                // colour swatches are plain 96px views
                val p = v.layoutParams
                if (p != null && p.width == 96 && p.height == 96) {
                    p.width = 64
                    p.height = 64
                    (p as? LinearLayout.LayoutParams)?.setMargins(6, 4, 6, 4)
                    v.layoutParams = p
                }
            }
        }
    }

    private fun paintPageBtns() {
        for ((btn, page, baseTint) in pageBtns) {
            val p = if (page == 5) 0 else page
            glassBtn(btn, if (p == currentPage) ORANGE else baseTint, false)
        }
    }

    // Setting တစ်ခုချင်းစီကို ရွှေဝါရောင်ဘောင်နဲ့ သီးသန့်ကွက်အဖြစ် ခတ်ပေးသည်။
    // Section ခေါင်းစဉ်ကနေ နောက် section ခေါင်းစဉ်မတိုင်ခင်အထိ ကလေးတွေကို
    // ဘောင်ပါတဲ့ container တစ်ခုထဲ စုထည့်သည်။
    private fun frameSections(layout: LinearLayout) {
        val headers = HashSet<View>()
        sectionViews.forEach { if (it != null) headers.add(it) }
        val children = ArrayList<View>()
        for (i in 0 until layout.childCount) {
            val child = layout.getChildAt(i)
            children.add(child)
            if (child is TextView && child.text?.toString()?.startsWith("━━") == true) {
                headers.add(child)
            }
            // အပေါ်ပိုင်း setting ၄ နေရာ: ဗီဒီယိုရွေး / ဘာသာစကား / Gemini Prompt / JSON
            val txt = (child as? TextView)?.text?.toString() ?: ""
            if (child === videoInfo || child === input ||
                txt.startsWith("အသံ + စာတန်း") || txt.startsWith("Narration + subtitle") ||
                txt.startsWith("Gemini Prompt (")
            ) {
                headers.add(child)
            }
        }
        layout.removeAllViews()
        var box: LinearLayout? = null
        for (child in children) {
            if (headers.contains(child)) {
                child.setPadding(child.paddingLeft, dp(6), child.paddingRight, dp(6))
                box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(6), dp(10), dp(10))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(0x22000000)
                        setStroke(dp(2), 0xFFFFC107.toInt())
                    }
                }
                layout.addView(
                    box,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(8)
                        bottomMargin = dp(8)
                    }
                )
            }
            val lp = (child.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            if (box != null) {
                if (lp.topMargin < dp(4)) lp.topMargin = dp(4)
                if (lp.bottomMargin < dp(4)) lp.bottomMargin = dp(4)
                box.addView(child, lp)
            } else {
                layout.addView(child, lp)
            }
        }
    }

    private fun paintTargets() {
        targetBtns.forEachIndexed { i, b ->
            glassBtn(
                b,
                when {
                    i == edit.target -> ORANGE
                    i == currentPage -> 0xFF00897B.toInt()
                    else -> 0
                },
                false
            )
        }
    }

    /** Wrap a SeekBar with (−) (+) step buttons. */
    private fun seekRow(bar: SeekBar, onStep: ((Int) -> Unit)? = null): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun stepBtn(txt: String, delta: Int) = Button(this).apply {
            text = txt
            textSize = 15f
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(14), dp(2), dp(14), dp(2))
            setOnClickListener {
                val step = maxOf(1, bar.max / 20)
                val v = (bar.progress + delta * step).coerceIn(0, bar.max)
                bar.progress = v
                onStep?.invoke(v)
            }
        }
        row.addView(stepBtn("−", -1))
        row.addView(bar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(stepBtn("+", 1))
        return row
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
        fun applyValue(p: Int) {
            lab.text = title + " " + fmt(p)
            onSet(p)
            preview.invalidateBase()
            preview.invalidate()
            saveStyle()
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: SeekBar?, p: Int, fromUser: Boolean) {
                lab.text = title + " " + fmt(p)
                if (fromUser) {
                    onSet(p)
                    preview.invalidateBase()
                    preview.invalidate()
                }
            }

            override fun onStartTrackingTouch(b: SeekBar?) {}

            override fun onStopTrackingTouch(b: SeekBar?) {
                saveStyle()
            }
        })
        syncers.add {
            bar.progress = read().coerceIn(0, max)
            lab.text = title + " " + fmt(bar.progress)
        }
        layout.addView(lab)
        layout.addView(seekRow(bar) { applyValue(it) })
    }

    private fun section(layout: LinearLayout, title: String): View {
        val v = label("━━ $title ━━").apply {
            textSize = 19f
            setPadding(0, dp(28), 0, dp(10))
        }
        layout.addView(v)
        return v
    }

    private fun buildSubtitleUi(layout: LinearLayout) {

        // ---------- font (စာတန်းက ဖောင့် section ထဲမှာ၊ ဘောင်တစ်ခုတည်း) ----------
        val fontHeader = section(layout, t("ဖောင့်", "Font"))
        sectionViews[5] = fontHeader
        sectionViews[0] = fontHeader
        layout.addView(label(t("စာတန်း", "Subtitle")))
        fontSpinner = Spinner(this)
        layout.addView(fontSpinner)
        val fontRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fontRow.addView(Button(this).apply {
            text = t("ဖောင့်ထည့်မယ်", "Add font")
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(i, fontCode)
            }
        })
        fontRow.addView(Button(this).apply {
            text = t("ဖောင့်ဖျက်မယ်", "Delete font")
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
        layout.addView(label(t("စာလုံးအရောင်", "Text color")))
        layout.addView(swatchRow(colors10, { style.textColor }) { style.textColor = it })

        layout.addView(label(t("စာလုံးအနား (Outline) အရောင်", "Outline color")))
        layout.addView(swatchRow(colors10, { style.outlineColor }) { style.outlineColor = it })
        addSeek(layout, t("Outline အထူ (0 = မရှိ)", "Outline thickness (0 = none)"), 100, { (style.outlineFrac * 400).toInt() }, { "$it" }) {
            style.outlineFrac = it / 400f
        }

        val bgColors = listOf(
            Color.WHITE, Color.BLACK, Color.RED, Color.BLUE, Color.YELLOW,
            Color.rgb(255, 105, 180), Color.rgb(128, 0, 128)
        )
        layout.addView(label(t("စာတန်းနောက်ခံအရောင်", "Subtitle background color")))
        layout.addView(swatchRow(bgColors, { style.bgColor }) { style.bgColor = it })
        addSeek(layout, t("နောက်ခံ Opacity", "Background opacity"), 100, { style.bgAlpha * 100 / 255 }, { "$it%" }) {
            style.bgAlpha = it * 255 / 100
        }
        addSeek(layout, t("စာလုံးအရွယ်", "Text size"), 100, { ((style.sizeFrac - 0.02f) / 0.0008f).toInt() }, { "$it" }) {
            style.sizeFrac = 0.02f + it * 0.0008f
        }

        // ---------- extra timed captions စာတန်း ၁/၂/၃ (marquee page, swipe panel) ----------
        capHeader = section(layout, t("စာတန်း ၁ / ၂ / ၃", "Captions 1 / 2 / 3"))
        val capNums = listOf("၁", "၂", "၃")
        for (i in 0 until 3) {
            layout.addView(EditText(this).apply {
                hint = t("စာတန်း ${capNums[i]} စာသား ရိုက်ပါ", "Type caption ${i + 1} text")
                setText(edit.capTexts.getOrElse(i) { "" })
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                    override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        edit.capTexts[i] = s?.toString() ?: ""
                        preview.invalidate()
                        saveStyle()
                    }
                })
            })
            addSeek(layout, t("စာတန်း ${capNums[i]} စပြမည့်အချိန်", "Caption ${i + 1} start time"), 12,
                { (edit.capStarts.getOrElse(i) { 0f } / 5f).toInt() },
                { "${it * 5} " + t("စက္ကန့်မှ", "sec") }) {
                edit.capStarts[i] = it * 5f
            }
            addSeek(layout, t("စာတန်း ${capNums[i]} ပြမည့်ကြာချိန်", "Caption ${i + 1} duration"), 12,
                { (edit.capDurations.getOrElse(i) { 0f } / 5f).toInt() },
                { if (it == 0) t("အမြဲ", "Always") else "${it * 5} " + t("စက္ကန့်", "sec") }) {
                edit.capDurations[i] = it * 5f
            }
        }

        // ---------- blur ----------
        sectionViews[1] = section(layout, t("Blur (မူရင်းစာတန်း အုပ်ဖို့)", "Blur (cover the original subtitles)"))
        layout.addView(CheckBox(this).apply {
            text = t("Blur ဖွင့်မယ်", "Enable blur")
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
        addSeek(layout, t("Blur ပြင်းအား", "Blur strength"), 100, { ((edit.blurRadius - 0.005f) / 0.001f).toInt() }, { "$it" }) {
            edit.blurRadius = 0.005f + it * 0.001f
        }
        addSeek(layout, "Blur Opacity", 100, { (edit.blurAlpha * 100).toInt() }, { "$it%" }) {
            edit.blurAlpha = it / 100f
        }
        addSeek(layout, t("Blur အကျယ်", "Blur width"), 100, { ((edit.blurW - 0.05f) / 0.0095f).toInt() }, { "$it" }) {
            edit.blurW = 0.05f + it * 0.0095f
        }
        addSeek(layout, t("Blur အမြင့်", "Blur height"), 100, { ((edit.blurH - 0.03f) / 0.0097f).toInt() }, { "$it" }) {
            edit.blurH = 0.03f + it * 0.0097f
        }

        // ---------- ratio + border ----------
        sectionViews[6] = section(layout, t("ဗီဒီယို Ratio", "Video ratio"))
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
        layout.addView(label(t("ဗီဒီယိုကို ဘောင်ထဲ ထည့်ပုံ", "How the video fits the frame")))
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

        sectionViews[7] = section(layout, t("ဗီဒီယို Border", "Video border"))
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
                glassBtn(b, if (i == edit.borderSize) ORANGE else 0, false)
            }
        }
        listOf(t("အသေး", "Small"), t("အလတ်", "Medium"), t("အကြီး", "Large")).forEachIndexed { i, n ->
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
        layout.addView(label(t("Border အရွယ်", "Border size")))
        layout.addView(sizeRow)
        layout.addView(label(t("Border Effect (အရောင်တစ်ခုတည်း / Rainbow)", "Border effect (single colour / Rainbow)")))
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item, EditState.BORDER_FX_NAMES
            )
            setSelection(edit.borderFx)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.borderFx = pos
                    preview.invalidate()
                    saveStyle()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })

        // ---------- video ----------
        sectionViews[3] = section(layout, t("ဗီဒီယို (Zoom / Mirror / Filter)", "Video (Zoom / Mirror / Filter)"))
        addSeek(layout, "Zoom", 300, { ((edit.zoom - 1f) * 100).toInt() }, { "${1 + it / 100.0}x" }) {
            edit.zoom = 1f + it / 100f
            edit.clampPan()
        }
        layout.addView(Button(this).apply {
            text = t("Zoom ပြန်ထားမယ်", "Reset zoom")
            setOnClickListener {
                edit.zoom = 1f
                edit.panX = 0.5f
                edit.panY = 0.5f
                syncers.forEach { s -> s() }
                preview.invalidateBase()
            }
        })
        val flipBox = CheckBox(this)
        sectionViews[8] = flipBox
        layout.addView(flipBox.apply {
            text = t("ဘယ်ညာ ပြောင်းမယ် (Mirror / Flip)", "Mirror / Flip")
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

        val fxLabel = label("Effects (Glow / HDR / Light / Grain / Line / Noise / VHS / REC)")
        sectionViews[13] = fxLabel
        layout.addView(fxLabel)
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item, EditState.FX_NAMES
            )
            setSelection(edit.fxEffect)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.fxEffect = pos
                    preview.invalidate()
                    saveStyle()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })

        // ---------- logo ----------
        sectionViews[2] = section(layout, "Channel Logo")
        val logoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        logoRow.addView(Button(this).apply {
            text = t("Logo ရွေးမယ်", "Choose logo")
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                }
                startActivityForResult(i, logoCode)
            }
        })
        logoRow.addView(Button(this).apply {
            text = t("Logo ဖျက်မယ်", "Delete logo")
            setOnClickListener {
                edit.logo = null
                File(filesDir, "logo.png").delete()
                preview.invalidate()
            }
        })
        layout.addView(logoRow)
        addSeek(layout, t("Logo အရွယ်", "Logo size"), 100, { ((edit.logoSize - 0.04f) / 0.0056f).toInt() }, { "$it" }) {
            edit.logoSize = 0.04f + it * 0.0056f
        }
        addSeek(layout, "Logo Opacity", 100, { (edit.logoAlpha * 100).toInt() }, { "$it%" }) {
            edit.logoAlpha = it / 100f
        }

        // ---------- watermark ----------
        sectionViews[4] = section(layout, "Watermark")
        val wmBox = EditText(this)
        layout.addView(wmBox.apply {
            hint = t("Watermark စာသား ရိုက်ပါ", "Type the watermark text")
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(edit.wmText)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}

                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}

                override fun afterTextChanged(s: Editable?) {
                    edit.wmText = s?.toString() ?: ""
                    if (edit.target != 4) {
                        edit.target = 4
                        paintTargets()
                    }
                    preview.invalidateBase()
                    saveStyle()
                }
            })
        })
        layout.addView(Button(this).apply {
            text = t("Watermark စာ ဖျက်မယ်", "Clear watermark text")
            setOnClickListener {
                wmBox.setText("")
                edit.wmText = ""
                preview.invalidateBase()
                saveStyle()
            }
        })
        layout.addView(label(t("Watermark အရောင်", "Watermark color")))
        layout.addView(swatchRow(colors10, { edit.wmColor }) { edit.wmColor = it })
        layout.addView(label(t("Watermark ပုံစံ (Animation)", "Watermark style (animation)")))
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item, EditState.WM_MODE_NAMES
            )
            setSelection(edit.wmMode)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.wmMode = pos
                    preview.invalidate()
                    saveStyle()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        layout.addView(label(t("အပေါ်/အောက် ပြေးရင် နေရာ", "Lane for vertical run")))
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf(t("ဘယ်", "Left"), t("အလယ်", "Centre"), t("ညာ", "Right")))
            setSelection(edit.wmLaneX)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.wmLaneX = pos; preview.invalidate(); saveStyle()
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        layout.addView(label(t("ဘယ်/ညာ ပြေးရင် နေရာ", "Lane for horizontal run")))
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf(t("အပေါ်", "Top"), t("အလယ်", "Middle"), t("အောက်", "Bottom")))
            setSelection(edit.wmLaneY)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.wmLaneY = pos; preview.invalidate(); saveStyle()
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        layout.addView(CheckBox(this).apply {
            text = t("စာလုံးမည်း (Bold)", "Bold text")
            isChecked = edit.wmBold
            setOnCheckedChangeListener { _, on ->
                edit.wmBold = on
                preview.invalidateBase()
                saveStyle()
            }
        })
        layout.addView(CheckBox(this).apply {
            text = t("စာလုံးအနား (Outline)", "Text outline")
            isChecked = edit.wmOutline
            setOnCheckedChangeListener { _, on ->
                edit.wmOutline = on
                preview.invalidateBase()
                saveStyle()
            }
        })
        layout.addView(label(t("Watermark Outline အရောင်", "Watermark outline color")))
        layout.addView(swatchRow(colors10, { edit.wmOutlineColor }) { edit.wmOutlineColor = it })
        layout.addView(label(t("Watermark နောက်ခံအရောင်", "Watermark background")))
        val bgNames = listOf(t("မထား", "None"), t("အဖြူ", "White"), t("အနက်", "Black"), t("အနီ", "Red"),
            t("အပြာ", "Blue"), t("အဝါ", "Yellow"), t("ပန်း", "Pink"), t("ခရမ်း", "Purple"))
        val bgCols = listOf(0, Color.WHITE, Color.BLACK, Color.RED, Color.BLUE, Color.YELLOW,
            Color.parseColor("#FF69B4"), Color.parseColor("#9C27B0"))
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, bgNames)
            setSelection(bgCols.indexOf(edit.wmBg).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.wmBg = bgCols[pos]
                    preview.invalidateBase()
                    saveStyle()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        addSeek(layout, t("နောက်ခံ Opacity", "Background opacity"), 100, { (edit.wmBgAlpha * 100).toInt() }, { "$it%" }) {
            edit.wmBgAlpha = it / 100f
        }
        addSeek(layout, t("Watermark အရွယ်", "Watermark size"), 100, { ((edit.wmSize - 0.015f) / 0.00105f).toInt() }, { "$it" }) {
            edit.wmSize = 0.015f + it * 0.00105f
        }
        addSeek(layout, "Watermark Opacity", 100, { (edit.wmAlpha * 100).toInt() }, { "$it%" }) {
            edit.wmAlpha = it / 100f
        }
        addSeek(layout, t("Animation မြန်နှုန်း", "Animation speed"), 100, { ((30f - edit.wmPeriod) / 0.26f).toInt() }, { "$it" }) {
            edit.wmPeriod = 30f - it * 0.26f
        }

        // ---------- scrolling text (marquee) ----------
        sectionViews[14] = section(layout, t("စာတန်းပြေး", "Scrolling text"))
        layout.addView(EditText(this).apply {
            hint = t("ပြေးမယ့် စာသား ရိုက်ပါ", "Type the scrolling text")
            setText(edit.mqText)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    edit.mqText = s?.toString() ?: ""
                    preview.invalidate()
                    saveStyle()
                }
            })
        })
        layout.addView(label(t("စာတန်းပြေး နေရာ", "Scrolling text position")))
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item, EditState.MQ_POS_NAMES
            )
            setSelection(edit.mqPos)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.mqPos = pos
                    preview.invalidate()
                    saveStyle()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        layout.addView(label(t("စာတန်းပြေး ဖောင့်", "Scrolling text font")))
        layout.addView(Spinner(this).apply {
            val items = listOf(t("ဖုန်းရဲ့ ပုံမှန်ဖောင့်", "Phone default font")) + fontNames
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
            val idx = fontNames.indexOf(edit.mqFont)
            setSelection(if (idx >= 0) idx + 1 else 0)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.mqFont = if (pos > 0) fontNames[pos - 1] else ""
                    edit.mqTypeface = loadFont(edit.mqFont)
                    preview.invalidate()
                    saveStyle()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        layout.addView(label(t("စာတန်းပြေး စာလုံးအရောင်", "Scrolling text colour")))
        layout.addView(swatchRow(colors10, { edit.mqColor }) { edit.mqColor = it })
        layout.addView(label(t("စာတန်းပြေး Outline အရောင်", "Scrolling text outline colour")))
        layout.addView(swatchRow(colors10, { edit.mqOutlineColor }) { edit.mqOutlineColor = it })
        layout.addView(label(t("စာတန်းပြေး နောက်ခံအရောင်", "Scrolling text background colour")))
        layout.addView(swatchRow(bgColors, { edit.mqBgColor }) { edit.mqBgColor = it })
        addSeek(layout, t("စာတန်းပြေး နောက်ခံ Opacity", "Scrolling text background opacity"), 100,
            { (edit.mqBgAlpha * 100).toInt() }, { "$it%" }) {
            edit.mqBgAlpha = it / 100f
        }
        addSeek(layout, t("စာတန်းပြေး မြန်နှုန်း", "Scrolling text speed"), 100,
            { ((edit.mqSpeed - 0.05f) / 0.0075f).toInt() }, { "$it" }) {
            edit.mqSpeed = 0.05f + it * 0.0075f
        }
        addSeek(layout, t("စာတန်းပြေး စပြမည့်အချိန်", "Scrolling text start time"), 12,
            { (edit.mqStart / 5f).toInt() },
            { "${it * 5} " + t("စက္ကန့်မှ", "sec") }) {
            edit.mqStart = it * 5f
        }
        addSeek(layout, t("စာတန်းပြေး ပြမည့်ကြာချိန်", "Scrolling text duration"), 12,
            { (edit.mqDuration / 5f).toInt() },
            { if (it == 0) t("အမြဲ", "Always") else "${it * 5} " + t("စက္ကန့်", "sec") }) {
            edit.mqDuration = it * 5f
        }

        // ---------- story title ----------
        sectionViews[15] = section(layout, t("ဇာတ်လမ်းခေါင်းစဉ် (Title)", "Story title"))
        layout.addView(EditText(this).apply {
            hint = t("ဇာတ်လမ်းခေါင်းစဉ် ရိုက်ပါ", "Type the story title")
            setText(edit.titleText)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    edit.titleText = s?.toString() ?: ""
                    preview.invalidate()
                    saveStyle()
                }
            })
        })
        // အနည်းဆုံး အရွယ်ကို အရင်ထက် တစ်ဝက် (0.03 -> 0.015) လျှော့ထားသည်။
        // titleSize က frame အကျယ်ရဲ့ အချိုးအစား တန်ဖိုးကိုယ်တိုင် သိမ်းတာမို့
        // သိမ်းထားပြီးသား အရွယ်က မပြောင်းဘဲ seek နေရာပဲ ရွေ့သွားမည်။
        addSeek(layout, t("Title စာလုံးအရွယ်", "Title text size"), 100,
            { ((edit.titleSize - 0.015f) / 0.0009f).toInt() }, { "$it" }) {
            edit.titleSize = 0.015f + it * 0.0009f
        }
        layout.addView(label(t("Title နေရာ", "Title position")))
        layout.addView(Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf(
                    t("ဘယ်အပေါ်ထောင့်", "Top-left"),
                    t("အပေါ်အလယ်", "Top-center"),
                    t("ညာအပေါ်ထောင့်", "Top-right"),
                    t("ဘယ်အောက်ထောင့်", "Bottom-left"),
                    t("အလယ်အောက်", "Bottom-center"),
                    t("ညာအောက်ထောင့်", "Bottom-right")
                )
            )
            setSelection(edit.titlePos.coerceIn(0, 5))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.titlePos = pos
                    preview.invalidate()
                    saveStyle()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        layout.addView(label(t("Title ဖောင့်", "Title font")))
        layout.addView(Spinner(this).apply {
            val items = listOf(t("ဖုန်းရဲ့ ပုံမှန်ဖောင့်", "Phone default font")) + fontNames
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
            val idx = fontNames.indexOf(edit.titleFont)
            setSelection(if (idx >= 0) idx + 1 else 0)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    edit.titleFont = if (pos > 0) fontNames[pos - 1] else ""
                    edit.titleTypeface = loadFont(edit.titleFont)
                    preview.invalidate()
                    saveStyle()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        layout.addView(label(t("Title စာလုံးအရောင်", "Title text colour")))
        layout.addView(swatchRow(colors10, { edit.titleColor }) { edit.titleColor = it })
        layout.addView(label(t("Title နောက်ခံအရောင်", "Title background colour")))
        layout.addView(swatchRow(bgColors, { edit.titleBgColor }) { edit.titleBgColor = it })
        addSeek(layout, t("Title နောက်ခံ Opacity", "Title background opacity"), 100,
            { (edit.titleBgAlpha * 100).toInt() }, { "$it%" }) {
            edit.titleBgAlpha = it / 100f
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
            vidRot = rot
            retriever = r
            runOnUiThread {
                durMs = dur
                refreshSplitBtns()
                seekBar.max = maxOf(1, (dur / 100).toInt())
                seekBar.progress = 0
                edit.zoom = 1f
                edit.panX = 0.5f
                edit.panY = 0.5f
                srcSpans = null
                requestFrame(minOf(1000L, dur / 2))
            }
        } catch (e: Throwable) {
            runOnUiThread { status.text = t("ဗီဒီယိုပုံ မဖတ်နိုင်ပါ: ${e.message}", "Can't read the video frame: ${e.message}") }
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
        if (videoUri == null || playing) return
        curMs = at
        if (bmp != null) preview.frame = bmp
        val sec = at / 1000.0
        val hit = loadSrcSpans().firstOrNull { sec >= it.start && sec < it.end }
        preview.sample = hit?.text ?: sampleText
        preview.invalidate()
        timeText.text = fmtMs(at) + "/" + fmtMs(durMs)
    }

    // Normal-speed preview playback with sound, to check audio/video sync.
    // If narration (voice.wav) exists it plays instead of the original audio.
    // Mirror/zoom/ratio for playback, matching SubPreview's drawing: the
    // video sits in edit.rectFrac() of the preview box, zoomed about the
    // centre with pan, and mirrored horizontally when edit.flip is on.
    // Default TextureView content fills the whole view, so this affine
    // matrix (view coordinates) maps it onto that rectangle; a negative
    // x scale is the mirror. This is what VideoView could not do.
    private fun applyPlayTransform(vw: Int, vh: Int) {
        val tv = playTexture ?: return
        if (vw <= 0 || vh <= 0) return
        val srcAr = if (vidW > 0 && vidH > 0) vidW.toFloat() / vidH else 16f / 9f
        val rf = edit.rectFrac(srcAr)
        val rw = rf[0] * vw
        val rh = rf[1] * vh
        val a = edit.zoom * rf[0] * if (edit.flip) -1f else 1f
        val b = edit.zoom * rf[1]
        val tx = vw / 2f + edit.zoom * rw * ((if (edit.flip) 1f else 0f) - edit.panX)
        val ty = vh / 2f - edit.zoom * edit.panY * rh
        tv.setTransform(Matrix().apply {
            setValues(floatArrayOf(a, 0f, tx, 0f, b, ty, 0f, 0f, 1f))
        })
    }

    private fun startPlay() {
        val uri = videoUri
        val vv = playTexture
        if (uri == null || durMs <= 0 || vv == null) {
            status.text = t("ဗီဒီယို အရင်ရွေးပါ", "Choose a video first")
            return
        }
        stopPlayer()
        val startMs = if (curMs >= durMs - 500) 0L else curMs
        curMs = startMs
        playing = true
        playBtn.text = "⏸"
        val gen = ++playGen
        // narration player (optional), prepared + seeked before video starts
        narrationPlayer = null
        val af = audioFile()
        val voiceIsCurrent = prefs.getString("voice_owner", "") == uri.toString()
        if (voiceIsCurrent && af.exists() && af.length() > 0) {
            try {
                val np = MediaPlayer()
                np.setDataSource(af.absolutePath)
                np.prepare()
                if (startMs < np.duration) {
                    np.seekTo(startMs.toInt())
                    narrationPlayer = np
                } else {
                    np.release()
                }
            } catch (e: Throwable) {
                narrationPlayer = null
            }
        }
        // Match the still preview's exact size inside the shared FrameLayout.
        if (preview.width > 0 && preview.height > 0) {
            vv.layoutParams = FrameLayout.LayoutParams(
                preview.width, preview.height
            ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }
        // Mirror lives in the content transform, not the view transform,
        // so reset the view scale to avoid any double flip.
        vv.scaleX = 1f
        vv.scaleY = 1f
        applyPlayTransform(
            if (preview.width > 0) preview.width else vv.width,
            if (preview.height > 0) preview.height else vv.height
        )
        vv.visibility = View.VISIBLE
        // Safe here: bringToFront only reorders within the preview
        // FrameLayout, keeping playback on top of the still preview.
        vv.bringToFront()
        vv.requestLayout()
        // The surface may not exist yet (view was GONE): start the player
        // when it arrives, or right away if it is already there.
        vv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                applyPlayTransform(w, h)
                beginPlay(gen, uri, startMs, st)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                applyPlayTransform(w, h)
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                // finishPlay() hides the view, which destroys the surface;
                // only treat it as an interruption if we still think we
                // are playing this generation.
                if (gen == playGen && playing) finishPlay(curMs)
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        val st = vv.surfaceTexture
        if (vv.isAvailable && st != null) beginPlay(gen, uri, startMs, st)
    }

    private fun beginPlay(gen: Int, uri: Uri, startMs: Long, st: SurfaceTexture) {
        if (gen != playGen || !playing) return
        // Drop any previous player/surface before binding the new one.
        try { playPlayer?.release() } catch (e: Throwable) { }
        playPlayer = null
        try { playSurface?.release() } catch (e: Throwable) { }
        playSurface = null
        val mp = MediaPlayer()
        playPlayer = mp
        val surface = Surface(st)
        playSurface = surface
        mp.setOnInfoListener { _, what, _ ->
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START &&
                gen == playGen && playing
            ) {
                // First real frame is on screen: only now hide the still
                // preview. INVISIBLE (not GONE) keeps the FrameLayout sized
                // to the preview so playback does not collapse/shift.
                preview.visibility = View.INVISIBLE
            }
            false
        }
        mp.setOnPreparedListener {
            if (gen != playGen || !playing) return@setOnPreparedListener
            // Keep the still preview visible until the first frame renders
            // (MEDIA_INFO_VIDEO_RENDERING_START); hiding it here left a
            // black box while the surface was still blank.
            if (narrationPlayer != null) mp.setVolume(0f, 0f) else mp.setVolume(1f, 1f)
            try { mp.start() } catch (e: Throwable) { }
            if (startMs > 0) try { mp.seekTo(startMs.toInt()) } catch (e: Throwable) { }
            try { narrationPlayer?.start() } catch (e: Throwable) { }
            val tick = object : Runnable {
                override fun run() {
                    if (gen != playGen || !playing) return
                    val pos = try { mp.currentPosition.toLong() } catch (e: Throwable) { curMs }
                    curMs = pos
                    seekBar.progress = (pos / 100).toInt().coerceIn(0, seekBar.max)
                    timeText.text = fmtMs(pos) + "/" + fmtMs(durMs)
                    val np = narrationPlayer
                    if (np != null) {
                        try {
                            if (pos < np.duration - 500 &&
                                kotlin.math.abs(np.currentPosition - pos) > 800
                            ) {
                                np.seekTo(pos.toInt())
                            }
                        } catch (e: Throwable) { }
                    }
                    playHandler.postDelayed(this, 200)
                }
            }
            playHandler.post(tick)
        }
        mp.setOnCompletionListener {
            if (gen == playGen && playing) finishPlay(durMs)
        }
        mp.setOnErrorListener { _, _, _ ->
            if (gen == playGen && playing) {
                status.text = t("ဗီဒီယို ဖွင့်မရပါ ❌", "Can't play the video ❌")
                finishPlay(curMs)
            }
            true
        }
        try {
            mp.setSurface(surface)
            mp.setDataSource(this, uri)
            mp.prepareAsync()
        } catch (e: Throwable) {
            status.text = t("ဗီဒီယို ဖွင့်မရပါ ❌ ${e.message}", "Can't play the video ❌ ${e.message}")
            finishPlay(startMs)
        }
    }

    private fun finishPlay(pos: Long, request: Boolean = true) {
        playGen++
        playHandler.removeCallbacksAndMessages(null)
        playing = false
        try { narrationPlayer?.stop() } catch (e: Throwable) { }
        try { narrationPlayer?.release() } catch (e: Throwable) { }
        narrationPlayer = null
        try { playPlayer?.setSurface(null) } catch (e: Throwable) { }
        try { playPlayer?.stop() } catch (e: Throwable) { }
        try { playPlayer?.release() } catch (e: Throwable) { }
        playPlayer = null
        try { playSurface?.release() } catch (e: Throwable) { }
        playSurface = null
        // playing is already false and playGen already bumped above, so the
        // surface-destroyed callback from hiding the view is a no-op.
        playTexture?.visibility = View.GONE
        if (::preview.isInitialized) preview.visibility = View.VISIBLE
        if (::playBtn.isInitialized) playBtn.text = "▶"
        curMs = pos.coerceIn(0L, maxOf(0L, durMs))
        if (::seekBar.isInitialized) {
            seekBar.progress = (curMs / 100).toInt().coerceIn(0, seekBar.max)
        }
        if (::timeText.isInitialized) timeText.text = fmtMs(curMs) + "/" + fmtMs(durMs)
        if (::preview.isInitialized) {
            preview.sample = loadSrcSpans()
                .firstOrNull { curMs / 1000.0 >= it.start && curMs / 1000.0 < it.end }?.text
                ?: sampleText
            preview.invalidate()
        }
        if (request && videoUri != null) {
            requestFrame(minOf(curMs, maxOf(0L, durMs - 100)))
        }
    }

    private fun stopPlay() {
        if (!playing) return
        val pos = try {
            playPlayer?.currentPosition?.toLong() ?: curMs
        } catch (e: Throwable) {
            curMs
        }
        finishPlay(pos)
    }

    private fun burnVideo() {
        val uri = videoUri
        if (uri == null) {
            status.text = t("ဗီဒီယို အရင်ရွေးပါ", "Choose a video first")
            return
        }
        if (busy || !audioFile().exists()) {
            status.text = t("ကိုယ့်အသံနဲ့ ဖတ်တာ အရင်လုပ်ပါ", "Generate the voice first")
            return
        }
        if (vidW <= 0 || vidH <= 0) {
            status.text = t("ဗီဒီယိုအချက်အလက် မဖတ်ရသေးပါ။ ခဏစောင့်ပြီး ပြန်နှိပ်ပါ", "Video info isn't loaded yet. Wait a moment and tap again")
            return
        }
        stopPlayer()
        stopPlay()
        val used = prefs.getFloat("speed", 1f).toDouble()
        val src = loadSrcSpans()
        val ed = edit.copy().also { it.srcRotation = vidRot }
        val outSz = ed.outSize(vidW, vidH)
        val overlay = SubOverlay(src, outSz[0], outSz[1], style.copy(), ed, 1.0 / used)
        val tmp = File(cacheDir, "burn.mp4")
        tmp.delete()
        busy = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status.text = t("စာတန်း ထည့်နေသည်... 0%\n(ဖုန်း screen ကို ဖွင့်ထားပါ)", "Rendering... 0%\n(Keep the phone screen on)")
        try {
            val item = EditedMediaItem.Builder(MediaItem.fromUri(uri))
                .setRemoveAudio(true)
                .setEffects(
                    Effects(
                        emptyList<AudioProcessor>(),
                        buildList<androidx.media3.common.Effect> {
                            if (ed.needsVideoEffect()) add(EditEffect(ed))
                            add(OverlayEffect(ImmutableList.of<TextureOverlay>(overlay)))
                            add(Presentation.createForWidthAndHeight(
                                outSz[0], outSz[1], Presentation.LAYOUT_SCALE_TO_FIT))
                        }
                    )
                )
                .build()
            val tf = Transformer.Builder(this)
                .setPortraitEncodingEnabled(true)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        transformer = null
                        busy = false
                        runJob(t("ဗီဒီယိုနဲ့ အသံ ပေါင်းနေသည်...", "Merging video and audio...")) {
                            val out = File(filesDir, "recap.mp4")
                            out.delete()
                            VideoMerger.merge(this@MainActivity, Uri.fromFile(tmp), audioFile(), out, used, orientation = 0) { pct -> runOnUiThread { status.text = t("အသံနှင့် ဗီဒီယို ပေါင်းနေသည်... $pct%", "Merging audio and video... $pct%") } }
                            tmp.delete()
                            finishExport(out, t("ပြင်ဆင်ပြီး ဗီဒီယို ပြီးပါပြီ ✅", "Video with edits is done ✅"))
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
                        status.text = t("မအောင်မြင်ပါ ❌\n${exportException.message}\n${exportException.cause?.message ?: ""}", "Failed ❌\n${exportException.message}\n${exportException.cause?.message ?: ""}")
                    }
                })
                .build()
            transformer = tf
            tf.start(item, tmp.absolutePath)
            val holder = ProgressHolder()
            val handler = Handler(Looper.getMainLooper())
            val poll = object : Runnable {
                override fun run() {
                    if (transformer !== tf) return
                    if (tf.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) {
                        status.text = t("စာတန်း ထည့်နေသည်... ${holder.progress}%\n(ဖုန်း screen ကို ဖွင့်ထားပါ)", "Rendering... ${holder.progress}%\n(Keep the phone screen on)")
                    }
                    handler.postDelayed(this, 500)
                }
            }
            handler.postDelayed(poll, 500)
        } catch (e: Throwable) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            transformer = null
            busy = false
            status.text = t("မအောင်မြင်ပါ ❌\n${e.javaClass.simpleName}: ${e.message}", "Failed ❌\n${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun mergeVideo() {
        val uri = videoUri
        if (uri == null) {
            status.text = t("ဗီဒီယို အရင်ရွေးပါ", "Choose a video first")
            return
        }
        if (busy || !audioFile().exists()) {
            status.text = t("အသံ အရင်ထုတ်ပါ", "Generate the voice first")
            return
        }
        stopPlayer()
        runJob(t("ဗီဒီယိုနဲ့ ပေါင်းနေသည်...", "Merging with video...")) {
            val out = File(filesDir, "recap.mp4")
            out.delete()
            val used = getSharedPreferences("recap", 0).getFloat("speed", 1f).toDouble()
            VideoMerger.merge(this, uri, audioFile(), out, used) { pct -> runOnUiThread { status.text = t("အသံနှင့် ဗီဒီယို ပေါင်းနေသည်... $pct%", "Merging audio and video... $pct%") } }
            finishExport(out, t("အသံပဲ ပေါင်းပြီးပါပြီ ✅ (ပြင်ဆင်မှု မပါ)", "Audio-only merge done ✅ (no edits)"))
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
            status.text = t("အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ", "Busy, please wait")
            return
        }
        input.setText("")
        prefs.edit().remove("input").apply()
        sampleText = t("စာတန်း နမူနာ", "Sample subtitle")
        preview.sample = sampleText
        preview.invalidate()
        status.text = t("JSON ဖျက်ပြီးပါပြီ ✅", "JSON cleared ✅")
    }

    private fun deleteSrt() {
        if (busy) {
            status.text = t("အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ", "Busy, please wait")
            return
        }
        File(filesDir, "recap.srt").delete()
        File(filesDir, "recap_spans.json").delete()
        srcSpans = null
        preview.sample = sampleText
        preview.invalidate()
        status.text = t("SRT / စာတန်း ဖျက်ပြီးပါပြီ ✅ (အသံဖိုင်ကို မဖျက်ပါဘူး)", "SRT / subtitles deleted ✅ (the audio file is kept)")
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

    private fun saveToGallery(src: File, prefix: String = "recap_"): String {
        val name = prefix + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Recap")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException(t("Gallery ထဲ မဖန်တီးနိုင်ပါ", "Couldn't create the Gallery entry"))
        contentResolver.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
        val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        contentResolver.update(uri, done, null, null)
        return t("Gallery ထဲ သိမ်းပြီးပါပြီ ✅\nMovies/Recap/$name", "Saved to Gallery ✅\nMovies/Recap/$name")
    }

    // worker thread ပေါ်မှာ run သည်။ Gallery ထဲ အလိုအလျောက် မသိမ်းတော့ဘဲ app ထဲမှာပဲ သိမ်းထားသည်
    private fun finishExport(out: File, label: String): String {
        guidePopup(t(
            "ဗီဒီယို ပေါင်းပြီးပါပြီ ✅ \"Save\" ခလုတ်ကို နှိပ်ပြီး Gallery ထဲ သိမ်းပါ",
            "Merge done. Tap Save to put it in the Gallery"
        ))
        val mb = out.length() / 1024 / 1024
        return t(
            "$label $mb MB\nApp ထဲမှာ သိမ်းထားပါတယ်။ Gallery ထဲ ထည့်ချင်ရင် Save ခလုတ်ကို နှိပ်ပါ",
            "$label $mb MB\nKept inside the app. Tap Save to put it in the Gallery"
        )
    }

    private var pendingSave: File? = null

    private fun saveVideoFile(f: File, prefix: String, stayOnPage: Boolean = false) {
        if (busy) {
            status.text = t("အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ", "Busy, please wait")
            return
        }
        if (!f.exists()) {
            status.text = t("ဒီဗီဒီယို မထုတ်ရသေးပါ", "This video hasn't been exported yet")
            return
        }
        if (Build.VERSION.SDK_INT >= 29) {
            runJob(t("Gallery ထဲ သိမ်းနေသည်...", "Saving to Gallery..."),
                if (stayOnPage) ({ result: String ->
                    // Stay on the current page (e.g. Fairuse) instead of
                    // the guide popup that jumps back to the Main page.
                    if (result.contains("Gallery ထဲ သိမ်းပြီးပါပြီ") || result.contains("Saved to Gallery")) {
                        try {
                            AlertDialog.Builder(this)
                                .setTitle(t("သိမ်းပြီးပါပြီ ✅", "Saved"))
                                .setMessage(result)
                                .setPositiveButton(t("နားလည်ပါပြီ", "Got it"), null)
                                .show()
                        } catch (e: Throwable) {
                        }
                    }
                }) else null) {
                try {
                    saveToGallery(f, prefix)
                } catch (e: Throwable) {
                    runOnUiThread {
                        pendingSave = f
                        askSaveVideo()
                    }
                    t("Gallery ထဲ မသိမ်းနိုင်လို့ နေရာ ရွေးပါ (${e.message})", "Couldn't save to Gallery, choose a place (${e.message})")
                }
            }
        } else {
            pendingSave = f
            askSaveVideo()
        }
    }

    private fun loadOutSpans(): List<Seg> {
        val f = File(filesDir, "recap_spans.json")
        return try {
            if (!f.exists()) emptyList() else {
                val arr = JSONArray(f.readText())
                List(arr.length()) {
                    val o = arr.getJSONObject(it)
                    Seg(o.getDouble("s"), o.getDouble("e"), o.getString("t"))
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

// segment တစ်ခုချင်းရဲ့ မူရင်းဗီဒီယိုအချိန် (start, end) စာရင်းများ။
    // အသံထုတ်တုန်းက သိမ်းထားတဲ့ os/oe ကို အရင်သုံးတယ်၊ မရှိရင် လက်ရှိ
    // JSON input ထဲက segment တွေနဲ့ တိုက်စစ်ပြီး သုံးတယ်၊ အဲဒါမှ မရရင်
    // voice အချိန်ကို speed နဲ့ မြှောက်ပြီး ခန့်မှန်းတယ်။
    private fun loadSrcTimes(outSpans: List<Seg>, used: Double): Pair<List<Double>, List<Double>> {
        try {
            val f = File(filesDir, "recap_spans.json")
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                if (arr.length() == outSpans.size) {
                    val starts = ArrayList<Double>()
                    val ends = ArrayList<Double>()
                    var ok = true
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        if (!o.has("os") || !o.has("oe")) { ok = false; break }
                        starts.add(o.getDouble("os"))
                        ends.add(o.getDouble("oe"))
                    }
                    if (ok) return Pair(starts, ends)
                }
            }
        } catch (e: Exception) { }
        val segs = segments()
        if (segs != null && segs.size == outSpans.size &&
            segs.indices.all { segs[it].text == outSpans[it].text }) {
            return Pair(segs.map { it.start }, segs.map { it.end })
        }
        return Pair(
            outSpans.map { it.start * used },
            outSpans.map { it.end * used }
        )
    }

    // ---- Thumbnail ----
    private var thumbRatio = 0
    private var thumbFrames: List<Bitmap> = emptyList()
    private val thumbSelected = LinkedHashSet<Int>()
    private var thumbTitles: List<String> = emptyList()
    private var thumbTitle = ""
    private var thumbFont = ""
    private var thumbShowLogo = true
    private var thumbLogoCx = 0.88f
    private var thumbLogoCy = 0.12f
    private var thumbLogoSize = 0.16f
    private lateinit var thumbView: ThumbnailView
    private lateinit var thumbFrameRow: LinearLayout
    private lateinit var thumbTitleBox: LinearLayout
    private lateinit var thumbTitleInput: EditText
    private var thumbPageOpen = false
    private lateinit var thumbScroll: ScrollView
    private lateinit var playRowView: View

    // ================= Thumbnail =================
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            thumbPageOpen -> openThumbPage(false)
            currentPage != PAGE_MAIN -> showPage(PAGE_MAIN)
            else -> super.onBackPressed()
        }
    }

    private fun openThumbPage(open: Boolean) {
        if (open) {
            if (playing) stopPlay()
            if (currentPage != PAGE_THUMB) prevPage = currentPage
            thumbPageOpen = true
            currentPage = PAGE_THUMB
        } else {
            thumbPageOpen = false
            currentPage = if (prevPage == PAGE_THUMB) PAGE_MAIN else prevPage
        }
        applyPageVisibility()
    }

    private fun applyThumbPage() = applyPageVisibility()

    private fun buildThumbnailUi(layout: LinearLayout) {
        layout.addView(Button(this).apply {
            text = t("← ပြန်သွားမယ်", "← Back")
            glassBtn(this, 0xFF37474F.toInt())
            setOnClickListener { openThumbPage(false) }
        })
        layout.addView(label(t("━━ Thumbnail ━━", "━━ Thumbnail ━━")))
        val ratioRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("16:9", "9:16", "1:1").forEachIndexed { i, name ->
            ratioRow.addView(Button(this).apply {
                text = name
                glassBtn(this, if (thumbRatio == i) ORANGE else 0xFF37474F.toInt())
                setOnClickListener {
                    thumbRatio = i
                    buildUi(false)
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        layout.addView(ratioRow)
        thumbView = ThumbnailView(this).apply {
            ratioIdx = thumbRatio
            logo = edit.logo
            showLogo = thumbShowLogo
            logoCx = thumbLogoCx
            logoCy = thumbLogoCy
            logoSize = thumbLogoSize
            title = thumbTitle
            titleTypeface = loadFont(thumbFont)
            frame = thumbSelected.firstOrNull()?.let { thumbFrames.getOrNull(it) }
                ?: thumbFrames.firstOrNull()
            onLogoMoved = {
                thumbLogoCx = logoCx
                thumbLogoCy = logoCy
            }
        }
        val thumbW = (resources.displayMetrics.widthPixels * 0.74f).toInt()
        layout.addView(thumbView, LinearLayout.LayoutParams(
            thumbW, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER_HORIZONTAL })
        layout.addView(Button(this).apply {
            text = t("ဇာတ်ကွက် ပုံများ ထုတ်မယ် (၈ ပုံ)", "Extract scene frames (8)")
            glassBtn(this, 0xFF00897B.toInt())
            setOnClickListener { extractThumbFrames() }
        })
        thumbFrameRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        layout.addView(HorizontalScrollView(this).apply { addView(thumbFrameRow) })
        refreshThumbFrameRow()
        layout.addView(Button(this).apply {
            text = t("ခေါင်းစဉ် suggestion ထုတ်မယ်", "Suggest titles")
            glassBtn(this, 0xFF00897B.toInt())
            setOnClickListener { suggestThumbTitles() }
        })
        thumbTitleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layout.addView(thumbTitleBox)
        refreshThumbTitles()
        thumbTitleInput = EditText(this).apply {
            hint = t("Thumbnail ခေါင်းစဉ် (ကိုယ်တိုင်လည်း ရေးနိုင်)", "Thumbnail title (or type your own)")
            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.postDelayed({
                        v.requestRectangleOnScreen(
                            android.graphics.Rect(0, 0, v.width, v.height + dp(340)), false
                        )
                    }, 350)
                }
            }
            setText(thumbTitle)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(e: Editable?) {
                    thumbTitle = e?.toString() ?: ""
                    if (::thumbView.isInitialized) {
                        thumbView.title = thumbTitle
                        thumbView.invalidate()
                    }
                }
                override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            })
        }
        layout.addView(thumbTitleInput)
        layout.addView(label(t("Thumbnail ဖောင့်", "Thumbnail font")))
        fontNames = (fontsDir().listFiles()?.map { it.name } ?: emptyList()).sorted()
        if (thumbFont.isEmpty()) thumbFont = prefs.getString("thumb_font", "") ?: ""
        val thumbFontSpinner = Spinner(this)
        thumbFontSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            listOf(t("မူရင်းဖောင့်", "Default font")) + fontNames
        )
        val thumbFontIdx = fontNames.indexOf(thumbFont)
        thumbFontSpinner.setSelection(if (thumbFontIdx >= 0) thumbFontIdx + 1 else 0)
        thumbFontSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                thumbFont = if (pos > 0) fontNames[pos - 1] else ""
                prefs.edit().putString("thumb_font", thumbFont).apply()
                thumbView.titleTypeface = loadFont(thumbFont)
                thumbView.invalidate()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        layout.addView(thumbFontSpinner)
        layout.addView(CheckBox(this).apply {
            text = t("Logo ထည့်မယ် (ပုံပေါ်မှာ လက်နဲ့ ဆွဲရွှေ့နိုင်)", "Add logo (drag it on the picture)")
            isChecked = thumbShowLogo
            setOnCheckedChangeListener { _, c ->
                thumbShowLogo = c
                thumbView.showLogo = c
                thumbView.logo = edit.logo
                thumbView.invalidate()
                if (c && edit.logo == null) {
                    status.text = t("Logo မရှိသေးပါ — အောက်က Logo section မှာ အရင်ရွေးပါ", "No logo yet — choose one in the Logo section below")
                }
            }
        })
        val logoSizeLabel = TextView(this).apply {
            text = t("Thumbnail logo အရွယ်", "Thumbnail logo size")
            textSize = 14f
        }
        layout.addView(logoSizeLabel)
        layout.addView(seekRow(SeekBar(this).apply {
            max = 100
            progress = ((thumbLogoSize - 0.05f) / 0.005f).toInt().coerceIn(0, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
                    thumbLogoSize = 0.05f + p * 0.005f
                    thumbView.logoSize = thumbLogoSize
                    thumbView.logo = edit.logo
                    thumbView.invalidate()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }))
        val sendRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sendRow.addView(Button(this).apply {
            text = "Gemini နဲ့ ထုတ်မယ်"
            glassBtn(this, 0xFF1565C0.toInt())
            setOnClickListener { sendThumbToAi("com.google.android.apps.bard", "Gemini") }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        sendRow.addView(Button(this).apply {
            text = "ChatGPT နဲ့ ထုတ်မယ်"
            glassBtn(this, 0xFF2E7D32.toInt())
            setOnClickListener { sendThumbToAi("com.openai.chatgpt", "ChatGPT") }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        layout.addView(sendRow)
        layout.addView(Button(this).apply {
            text = t("ဒီ preview ပုံကို Gallery သိမ်းမယ်", "Save this preview image to Gallery")
            setOnClickListener { saveThumbDraft() }
        })
    }

    private fun refreshThumbFrameRow() {
        if (!::thumbFrameRow.isInitialized) return
        thumbFrameRow.removeAllViews()
        thumbFrames.forEachIndexed { i, bmp ->
            val iv = ImageView(this).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setPadding(6, 6, 6, 6)
                setBackgroundColor(if (thumbSelected.contains(i)) ORANGE else 0x00000000)
                setOnClickListener {
                    if (thumbSelected.contains(i)) thumbSelected.remove(i) else thumbSelected.add(i)
                    thumbView.frame = thumbSelected.firstOrNull()?.let { thumbFrames.getOrNull(it) } ?: bmp
                    thumbView.invalidate()
                    refreshThumbFrameRow()
                }
            }
            thumbFrameRow.addView(iv, LinearLayout.LayoutParams(dp(150), dp(95)))
        }
    }

    private fun refreshThumbTitles() {
        if (!::thumbTitleBox.isInitialized) return
        thumbTitleBox.removeAllViews()
        thumbTitles.forEach { title ->
            thumbTitleBox.addView(Button(this).apply {
                text = title
                glassBtn(this, if (thumbTitle == title) ORANGE else 0xFF37474F.toInt())
                setOnClickListener {
                    thumbTitle = title
                    if (::thumbTitleInput.isInitialized) thumbTitleInput.setText(title)
                    thumbView.title = title
                    thumbView.invalidate()
                    refreshThumbTitles()
                }
            })
        }
    }

    private fun extractThumbFrames() {
        val uri = videoUri
        if (uri == null || durMs <= 0) {
            status.text = t("ဗီဒီယို အရင်ရွေးပါ", "Choose a video first")
            return
        }
        status.text = t("ဇာတ်ကွက် ပုံများ ထုတ်နေသည်...", "Extracting scene frames...")
        worker.execute {
            try {
                val r = MediaMetadataRetriever()
                r.setDataSource(this, uri)
                val frames = ArrayList<Bitmap>()
                try {
                    for (i in 0 until 10) {
                        val atMs = durMs * (i + 1) / 11
                        val bmp = r.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (bmp != null) {
                            val w = 640
                            val h = (bmp.height * w / bmp.width).coerceAtLeast(1)
                            frames.add(Bitmap.createScaledBitmap(bmp, w, h, true))
                        }
                    }
                } finally {
                    r.release()
                }
                runOnUiThread {
                    thumbFrames = frames
                    thumbSelected.clear()
                    if (frames.isNotEmpty()) thumbSelected.add(0)
                    thumbView.frame = frames.firstOrNull()
                    thumbView.invalidate()
                    refreshThumbFrameRow()
                    status.text = t(
                        "ပုံ ${frames.size} ပုံ ရပြီ ✅ ကြိုက်တဲ့ပုံတွေ နှိပ်ရွေးပါ (အများကြီး ရွေးလို့ရ)",
                        "${frames.size} frames ready ✅ Tap the ones you like (multi-select)"
                    )
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    status.text = t("ပုံထုတ် မရပါ ❌ ${e.message}", "Frame extraction failed ❌ ${e.message}")
                }
            }
        }
    }

    private fun suggestThumbTitles() {
        val texts = segments()?.map { it.text }
            ?: cleanInput().lines().filter { it.isNotBlank() }
        thumbTitles = ThumbUtil.suggestTitles(texts)
        if (thumbTitles.isEmpty()) {
            status.text = t(
                "ခေါင်းစဉ် ထုတ်ဖို့ JSON / စာသား အရင်ထည့်ပါ",
                "Add the JSON / narration text first"
            )
            return
        }
        refreshThumbTitles()
        status.text = t("ခေါင်းစဉ် ${thumbTitles.size} ခု ရပြီ ✅ ကြိုက်ရာရွေးပါ", "${thumbTitles.size} titles ready ✅ Pick one")
    }

    private fun saveBitmapToGallery(bmp: Bitmap, name: String, png: Boolean): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, if (png) "image/png" else "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CineCut")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        contentResolver.openOutputStream(uri)?.use { out ->
            bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, out)
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            contentResolver.update(uri, done, null, null)
        }
        return uri
    }

    private fun saveThumbDraft() {
        val bmp = ThumbUtil.compose(
            thumbRatio, thumbView.frame, edit.logo, thumbShowLogo,
            thumbLogoCx, thumbLogoCy, thumbLogoSize, thumbTitle, loadFont(thumbFont)
        )
        worker.execute {
            val uri = saveBitmapToGallery(bmp, "thumbnail_${System.currentTimeMillis()}.jpg", false)
            runOnUiThread {
                status.text = if (uri != null) {
                    t("Thumbnail ပုံ Gallery မှာ သိမ်းပြီးပါပြီ ✅", "Thumbnail saved to Gallery ✅")
                } else {
                    t("သိမ်း မရပါ ❌", "Save failed ❌")
                }
            }
        }
    }

    private fun sendThumbToAi(pkg: String, appName: String) {
        val picked = thumbSelected.mapNotNull { thumbFrames.getOrNull(it) }
        if (picked.isEmpty()) {
            status.text = t(
                "ဇာတ်ကွက် ပုံအရင်ထုတ်ပြီး ကြိုက်တဲ့ပုံ ရွေးပါ",
                "Extract scene frames and pick at least one"
            )
            return
        }
        if (thumbTitle.isBlank()) {
            status.text = t("ခေါင်းစဉ် အရင်ရွေးပါ / ရေးပါ", "Pick or type a title first")
            return
        }
        val ratioName = listOf("16:9", "9:16", "1:1")[thumbRatio]
        val (ow, oh) = ThumbUtil.outSize(thumbRatio)
        val logoPos = when {
            thumbLogoCx > 0.66f && thumbLogoCy < 0.33f -> "top-right corner"
            thumbLogoCx < 0.33f && thumbLogoCy < 0.33f -> "top-left corner"
            thumbLogoCx > 0.66f && thumbLogoCy > 0.66f -> "bottom-right corner"
            thumbLogoCx < 0.33f && thumbLogoCy > 0.66f -> "bottom-left corner"
            else -> "near the center"
        }
        val hasLogo = thumbShowLogo && edit.logo != null
        val prompt = buildString {
            append("IMPORTANT: The final thumbnail MUST contain ALL of these: ")
            append("(1) every attached scene image, (2) my title text image, ")
            if (hasLogo) append("(3) my channel logo. ")
            append("A thumbnail missing any of them is WRONG.\n\n")
            append("Attached images, in order:\n")
            append("- Images 1 to ${picked.size}: scene images from my video. ALL of them must appear in the thumbnail.\n")
            append("- Image ${picked.size + 1}: my title text, already rendered in my own selected font ")
            append("(${thumbFont.ifBlank { "my selected bold font" }}) as white letters with black outline ")
            append("on a transparent background, sized and positioned for a ${ow}x${oh} canvas.\n")
            if (hasLogo) append("- Image ${picked.size + 2}: my channel logo.\n")
            append("\nCreate an eye-catching YouTube thumbnail, aspect ratio $ratioName (${ow}x${oh}), ")
            append("in the style of popular Chinese drama recap thumbnails. ")
            if (picked.size > 1) {
                append("Arrange ALL ${picked.size} scene images in one attractive collage layout: ")
                append("the most dramatic scene large as the main background, the other scenes as ")
                append("smaller framed panels beside or below it, like a story montage. Do not drop any scene. ")
            }
            append("Keep the same characters, faces, clothes and settings as in the attached images. ")
            append("Make it dramatic and emotional, bright vivid colors, strong contrast, close-up composition.\n")
            append("Place the title image (image ${picked.size + 1}) on top of the thumbnail EXACTLY as it is, ")
            append("unchanged, at the bottom. Do NOT redraw, retype, restyle or replace the title text ")
            append("with your own font. The title reads:\n\"$thumbTitle\"\n")
            if (hasLogo) {
                append("Place the logo (image ${picked.size + 2}) small in the $logoPos, unchanged, ")
                append("on top of everything.\n")
            }
            append("Do not add any other text.\n")
            append("FINAL CHECK before you generate: all ${picked.size} scenes included? Title text included ")
            append("unchanged? ")
            if (hasLogo) append("Logo included? ")
            append("If anything is missing, fix it first.")
        }
        clipboardSet(prompt)
        status.text = t("ပုံတွေ ပြင်ဆင်နေသည်...", "Preparing images...")
        worker.execute {
            try {
                val uris = ArrayList<Uri>()
                picked.forEachIndexed { i, bmp ->
                    saveBitmapToGallery(bmp, "thumb_scene_${System.currentTimeMillis()}_$i.jpg", false)
                        ?.let { uris.add(it) }
                }
                saveBitmapToGallery(
                    ThumbUtil.renderTitle(thumbRatio, thumbTitle, loadFont(thumbFont)),
                    "thumb_title_${System.currentTimeMillis()}.png", true
                )?.let { uris.add(it) }
                if (thumbShowLogo && edit.logo != null) {
                    saveBitmapToGallery(edit.logo!!, "thumb_logo_${System.currentTimeMillis()}.png", true)
                        ?.let { uris.add(it) }
                }
                runOnUiThread {
                    val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "image/*"
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                        putExtra(Intent.EXTRA_TEXT, prompt)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        startActivity(Intent(send).setPackage(pkg))
                    } catch (e: Exception) {
                        try {
                            startActivity(Intent.createChooser(send, appName))
                        } catch (e2: Exception) {
                            status.text = t("Share မဖွင့်နိုင်ပါ ❌ ${e2.message}", "Can't open share ❌ ${e2.message}")
                            return@runOnUiThread
                        }
                    }
                    status.text = t(
                        "$appName ဖွင့်ပြီးပါပြီ ✅ Prompt မပါလာရင် clipboard ကနေ paste လုပ်ပြီး မြှား (➤) နှိပ်ပို့ပါ",
                        "$appName opened ✅ If the prompt is missing, paste it from clipboard and tap send (➤)"
                    )
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    status.text = t("ပို့မရပါ ❌ ${e.message}", "Send failed ❌ ${e.message}")
                }
            }
        }
    }

    private var fuFadeOn = true
    private var fuFreeze = 2.5f
    private var fuZoomOn = true
    private var fuSlowOn = true
    private var fuFlipUpright = true

    // Fairuse export progress popup: shown over the Fairuse page for the
    // whole export (the status line only exists on the Main page).
    private var fuExporting = false
    private var fuProgressDlg: AlertDialog? = null
    private var fuProgressText: TextView? = null
    private var fuProgressBar: ProgressBar? = null

    private fun showFuProgress(stage: String, pct: Int?) {
        runOnUiThread {
            try {
                if (fuProgressDlg == null) {
                    val tv = TextView(this).apply { textSize = 16f }
                    val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                    }
                    val box = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(24), dp(16), dp(24), dp(8))
                        addView(tv)
                        addView(bar, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                    }
                    fuProgressText = tv
                    fuProgressBar = bar
                    fuProgressDlg = AlertDialog.Builder(this)
                        .setTitle(t("Fairuse နဲ့ ထုတ်နေသည်", "Exporting with Fairuse"))
                        .setView(box)
                        .setCancelable(false)
                        .create()
                    fuProgressDlg?.setCanceledOnTouchOutside(false)
                }
                fuProgressText?.text = if (pct != null) "$stage $pct%" else stage
                fuProgressBar?.isIndeterminate = pct == null
                if (pct != null) fuProgressBar?.progress = pct.coerceIn(0, 100)
                if (fuProgressDlg?.isShowing != true) fuProgressDlg?.show()
            } catch (e: Throwable) {
            }
        }
    }

    private fun hideFuProgress() {
        runOnUiThread {
            try { fuProgressDlg?.dismiss() } catch (e: Throwable) { }
            fuProgressDlg = null
            fuProgressText = null
            fuProgressBar = null
        }
    }

    // Message popup that stays on the current page (no jump to Main).
    private fun fuAlert(title: String, message: String) {
        runOnUiThread {
            try {
                AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton(t("နားလည်ပါပြီ", "Got it"), null)
                    .show()
            } catch (e: Throwable) {
            }
        }
    }

    private fun askSaveFairuse(out: File) {
        hideFuProgress()
        val mb = out.length() / 1024 / 1024
        runOnUiThread {
            try {
                AlertDialog.Builder(this)
                    .setTitle(t("Fairuse ဗီဒီယို ပြီးပါပြီ ✅", "Fairuse video is done"))
                    .setMessage(t("ဗီဒီယိုသိမ်းမလား? ($mb MB)\nGallery (Movies/Recap) ထဲ သိမ်းပေးပါမယ်",
                        "Save the video? ($mb MB)\nIt will be saved to the Gallery (Movies/Recap)"))
                    .setPositiveButton(t("ဗီဒီယိုသိမ်းမယ်", "Save video")) { _, _ ->
                        saveVideoFile(out, "fairuse_", stayOnPage = true)
                    }
                    .setNegativeButton(t("မသိမ်းသေးဘူး", "Not yet"), null)
                    .show()
            } catch (e: Throwable) {
            }
        }
    }

    // Fairuse: Scene1 ရုပ်အရှင်→ပုံသေ zoom၊ Scene2 slow motion→ပုံသေ၊ Scene3 Flip ရုပ်အရှင်→ပုံသေ zoom (scene တိုင်း fade)
    // အဆင့် ၁: ပြကွက်တွေကို ဆက်ပေါင်း၊ အဆင့် ၂: logo/စာတန်း/fade ကို zoom မလိုက်အောင် နောက်မှ အပေါ်ကတင်
    private fun fairuseExport() {
        val uri = videoUri
        if (uri == null) {
            status.text = t("ဗီဒီယို အရင်ရွေးပါ", "Choose a video first")
            fuAlert(t("Fairuse", "Fairuse"), t("ဗီဒီယို အရင်ရွေးပါ", "Choose a video first"))
            return
        }
        if (busy) return
        if (!audioFile().exists()) {
            status.text = t("ကိုယ့်အသံနဲ့ ဖတ်တာ အရင်လုပ်ပါ", "Generate the voice first")
            fuAlert(t("Fairuse", "Fairuse"), t("ကိုယ့်အသံနဲ့ ဖတ်တာ အရင်လုပ်ပါ", "Generate the voice first"))
            return
        }
        var outSpans = loadOutSpans()
        // segment အချိန် မရှိရင်လည်း (JSON မပါဘဲ အသံထုတ်ထားတာ) အသံတစ်ပိုင်းလုံးကို
        // ဗီဒီယိုတစ်ပိုင်းလုံးနဲ့ ညှိပြီး Fairuse ထုတ်လို့ရအောင် fallback လုပ်တယ်
        val spanFallback = outSpans.isEmpty()
        if (spanFallback) {
            // header က sample rate အတိုင်း တွက်ရမယ် (F5/Nara 24 kHz၊ အဟောင်း TTS 44.1 kHz)
            val wavDur = maxOf(VideoMerger.durationSec(audioFile()), 0.1)
            outSpans = listOf(Seg(0.0, wavDur, ""))
        }
        if (vidW <= 0 || vidH <= 0 || durMs <= 0) {
            status.text = t("ဗီဒီယိုအချက်အလက် မဖတ်ရသေးပါ။ ခဏစောင့်ပြီး ပြန်နှိပ်ပါ", "Video info isn't loaded yet. Wait a moment and tap again")
            fuAlert(t("Fairuse", "Fairuse"), t("ဗီဒီယိုအချက်အလက် မဖတ်ရသေးပါ။ ခဏစောင့်ပြီး ပြန်နှိပ်ပါ", "Video info isn't loaded yet. Wait a moment and tap again"))
            return
        }
        stopPlayer()
        stopPlay()
        val used = prefs.getFloat("speed", 1f).toDouble()
        val ed = edit.copy().also { it.srcRotation = vidRot }
        val outSz = ed.outSize(vidW, vidH)
        val tmp1 = File(cacheDir, "fairuse_pass1.mp4")
        val tmp2 = File(cacheDir, "fairuse_pass2.mp4")
        tmp1.delete()
        tmp2.delete()
        File(filesDir, "fairuse.mp4").delete()
        val fade = fuFadeOn
        busy = true
        fuExporting = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status.text = t("Fairuse ပြကွက်တွေ ပြင်ဆင်နေသည်...", "Preparing Fairuse scenes...")
        showFuProgress(t("Fairuse ပြကွက်တွေ ပြင်ဆင်နေသည်...\n(ဖုန်း screen ကို ဖွင့်ထားပါ)",
            "Preparing Fairuse scenes...\n(Keep the phone screen on)"), null)
        worker.execute {
            val frames = HashMap<Int, File>()
            try {
                val wavSec = maxOf(VideoMerger.durationSec(audioFile()), outSpans.last().end)
                val (srcStarts, srcEnds) = if (spanFallback) {
                    Pair(listOf(0.0), listOf(durMs / 1000.0))
                } else {
                    loadSrcTimes(outSpans, used)
                }
                // segment slot ဆုံးချိန် = နောက် segment စချိန် (အသံဆုံးချိန် မဟုတ်)။
                // အသံဆုံးချိန်နဲ့ တွက်ရင် narration မြန်နှုန်းကို ပိုတွက်မိပြီး scene လွဲတယ်။
                val slotEnds = outSpans.indices.map { i ->
                    if (i < outSpans.size - 1) outSpans[i + 1].start
                    else minOf(
                        wavSec,
                        maxOf(
                            outSpans[i].end,
                            outSpans[i].start + (srcEnds[i] - srcStarts[i]) / used
                        )
                    )
                }
                val pieces = FairusePlan.build(
                    outSpans.map { it.start },
                    slotEnds,
                    srcStarts,
                    srcEnds,
                    wavSec,
                    durMs / 1000.0,
                    fuFreeze.toDouble(), fuZoomOn, fuSlowOn
                )
                if (pieces.isEmpty()) throw IllegalStateException(t("ပြကွက် မရှိပါ", "No scenes"))
                val r = MediaMetadataRetriever()
                r.setDataSource(this, uri)
                try {
                    val stillTotal = pieces.count { it.kind == 1 }
                    var stillDone = 0
                    for (p in pieces) {
                        if (p.kind != 1) continue
                        val key = fuKey(p)
                        if (frames.containsKey(key)) continue
                        stillDone++
                        showFuProgress(t("ပုံသေ frame ယူနေသည် ($stillDone/$stillTotal)...",
                            "Grabbing still frames ($stillDone/$stillTotal)..."), null)
                        val bmp = r.getFrameAtTime(Math.round(p.frameAt * 1000) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                            ?: throw IllegalStateException(t("ပုံသေ frame မယူနိုင်ပါ", "Couldn't grab a still frame"))
                        val f = File(cacheDir, "fu_$key.jpg")
                        java.io.FileOutputStream(f).use { o -> bmp.compress(Bitmap.CompressFormat.JPEG, 92, o) }
                        bmp.recycle()
                        frames[key] = f
                    }
                } finally {
                    r.release()
                }
                runOnUiThread {
                    val slowIdx = pieces.indices.filter { pieces[it].kind == 2 }
                    prepSlowAll(uri, pieces, slowIdx) { slowFile, slowOffsets ->
                        startFairusePass1(uri, pieces, frames, slowFile, slowOffsets, ed, outSz, outSpans, tmp1, tmp2, fade)
                    }
                }
            } catch (e: Throwable) {
                runOnUiThread { fairuseFail(e) }
            }
        }
    }

    private fun fuKey(p: FuPiece): Int = Math.round(p.frameAt * 1000).toInt()

    private fun fairuseFail(e: Throwable) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        transformer = null
        busy = false
        fuExporting = false
        hideFuProgress()
        status.text = t("မအောင်မြင်ပါ ❌\n${e.javaClass.simpleName}: ${e.message}", "Failed ❌\n${e.javaClass.simpleName}: ${e.message}")
        fuAlert(t("မအောင်မြင်ပါ ❌", "Failed"),
            "${e.javaClass.simpleName}: ${e.message}")
    }

    // Transformer တစ်ခါ run ပြီး ပြီးရင် onDone ကို ခေါ်၊ progress ကို label နဲ့ပြ
    private fun runTransformer(
        label: String,
        startIt: (Transformer) -> Unit,
        encoderFactory: Codec.EncoderFactory? = null,
        onProgress: ((Int) -> Unit)? = null,
        onDone: () -> Unit
    ) {
        val builder = Transformer.Builder(this)
            .setPortraitEncodingEnabled(true)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
        if (encoderFactory != null) {
            builder.setAudioMimeType(MimeTypes.AUDIO_AAC)
            builder.setEncoderFactory(encoderFactory)
        }
        val tf = builder
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null
                    onDone()
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    transformer = null
                    busy = false
                    status.text = t("မအောင်မြင်ပါ ❌\n${exportException.message}\n${exportException.cause?.message ?: ""}", "Failed ❌\n${exportException.message}\n${exportException.cause?.message ?: ""}")
                    if (fuExporting) {
                        fuExporting = false
                        hideFuProgress()
                        fuAlert(t("မအောင်မြင်ပါ ❌", "Failed"),
                            "${exportException.message}\n${exportException.cause?.message ?: ""}")
                    }
                }
            })
            .build()
        transformer = tf
        startIt(tf)
        val holder = ProgressHolder()
        val handler = Handler(Looper.getMainLooper())
        val poll = object : Runnable {
            override fun run() {
                if (transformer !== tf) return
                if (tf.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) {
                    status.text = label + " ${holder.progress}%\n" + t("(ဖုန်း screen ကို ဖွင့်ထားပါ)", "(Keep the phone screen on)")
                    onProgress?.invoke(holder.progress)
                }
                handler.postDelayed(this, 500)
            }
        }
        handler.postDelayed(poll, 500)
    }

    // slow motion ပြကွက်အားလုံးကို Transformer တစ်ခါတည်းနဲ့ ဆက်ပေါင်းထုတ်ပြီး
    // timestamp ကို ၂ ဆဆွဲဆန့်တယ် (တစ်ခုချင်း ထုတ်ရင် အရမ်းကြာလို့)။
    // ပြီးရင် pass 1 က အဲဒီ file ထဲကနေ offset အလိုက် ဖြတ်ယူတယ်။
    private fun prepSlowAll(
        uri: Uri,
        pieces: List<FuPiece>,
        idx: List<Int>,
        then: (File?, Map<Int, Double>) -> Unit
    ) {
        if (idx.isEmpty()) {
            then(null, emptyMap())
            return
        }
        try {
            val items = idx.map { i ->
                val p = pieces[i]
                val clip = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(Math.round(p.srcStart * 1000))
                    .setEndPositionMs(Math.round((p.srcStart + p.srcDur) * 1000))
                    .build()
                EditedMediaItem.Builder(MediaItem.Builder().setUri(uri).setClippingConfiguration(clip).build())
                    .setRemoveAudio(true)
                    .build()
            }
            val offsets = HashMap<Int, Double>()
            var acc = 0.0
            for (i in idx) {
                offsets[i] = acc * 2.0
                acc += pieces[i].srcDur
            }
            val raw = File(cacheDir, "fu_slow_raw.mp4")
            raw.delete()
            val comp = Composition.Builder(listOf(EditedMediaItemSequence(items))).build()
            showFuProgress(t("Slow motion ပြင်ဆင်နေသည် (${idx.size} ပြကွက်)...",
                "Preparing slow motion (${idx.size} scenes)..."), 5)
            runTransformer(
                t("Slow motion ပြင်ဆင်နေသည် (${idx.size} ပြကွက်)...", "Preparing slow motion (${idx.size} scenes)..."),
                { it.start(comp, raw.absolutePath) },
                onProgress = { pct ->
                    showFuProgress(t("Slow motion ပြင်ဆင်နေသည် (${idx.size} ပြကွက်)...",
                        "Preparing slow motion (${idx.size} scenes)..."), 5 + pct * 20 / 100)
                }
            ) {
                showFuProgress(t("Slow motion ဆန့်နေသည်...", "Stretching slow motion..."), 25)
                worker.execute {
                    try {
                        val slow = File(cacheDir, "fu_slow_all.mp4")
                        slow.delete()
                        stretchVideo(raw, slow, 2.0)
                        raw.delete()
                        runOnUiThread { then(slow, offsets) }
                    } catch (e: Throwable) {
                        runOnUiThread { fairuseFail(e) }
                    }
                }
            }
        } catch (e: Throwable) {
            fairuseFail(e)
        }
    }

    private fun stretchVideo(src: File, dst: File, factor: Double) {
        val ex = MediaExtractor()
        ex.setDataSource(src.absolutePath)
        var track = -1
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                track = i
                break
            }
        }
        require(track >= 0) { "video track not found" }
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val rot = MediaMetadataRetriever().let { r ->
            try {
                r.setDataSource(src.absolutePath)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            } finally {
                r.release()
            }
        }
        val mux = MediaMuxer(dst.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            mux.setOrientationHint(rot)
            val ti = mux.addTrack(fmt)
            mux.start()
            val declared = if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            val buf = ByteBuffer.allocate(maxOf(declared, 4 * 1024 * 1024))
            val info = MediaCodec.BufferInfo()
            while (true) {
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                info.set(0, n, (ex.sampleTime * factor).toLong(), ex.sampleFlags)
                mux.writeSampleData(ti, buf, info)
                ex.advance()
            }
            mux.stop()
        } finally {
            ex.release()
            mux.release()
        }
    }

    private fun startFairusePass1(
        uri: Uri,
        pieces: List<FuPiece>,
        frames: Map<Int, File>,
        slowFile: File?,
        slowOffsets: Map<Int, Double>,
        ed: EditState,
        outSz: IntArray,
        outSpans: List<Seg>,
        tmp1: File,
        tmp2: File,
        fade: Boolean
    ) {
        try {
            val items = ArrayList<EditedMediaItem>()
            val ends = ArrayList<Long>()
            var acc = 0L
            val edBase = if (fuFlipUpright) ed.copy().also { it.flip = false } else ed
            val edInv = if (fuFlipUpright) edBase else ed.copy().also { it.flip = !it.flip }
            for ((pi, p) in pieces.withIndex()) {
                val ms = Math.round(p.outDur * 1000)
                val e = when {
                    p.kind == 1 -> (if (p.inv) edInv else edBase).copy().also { it.srcRotation = 0 }
                    p.inv -> edInv
                    else -> edBase
                }
                val vfx = ArrayList<androidx.media3.common.Effect>()
                if (e.needsVideoEffect()) vfx.add(EditEffect(e))
                // narration မြန်နှုန်းအတိုင်း scene ကိုပါ ပြမှ အချိန်ကိုက်�တယ်
                if (p.kind != 1 && Math.abs(p.speed - 1f) > 0.01f) vfx.add(SpeedChangeEffect(p.speed))
                if (p.kind == 1) {
                    vfx.add(ZoomIn(ms * 1000L, p.zoomTo))
                    items.add(
                        EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(frames[fuKey(p)]!!)))
                            .setDurationUs(ms * 1000L)
                            .setFrameRate(30)
                            .setRemoveAudio(true)
                            .setEffects(Effects(emptyList<AudioProcessor>(), vfx))
                            .build()
                    )
                } else if (p.kind == 2) {
                    val off = slowOffsets[pi] ?: 0.0
                    val clip = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(Math.round(off * 1000))
                        .setEndPositionMs(Math.round((off + p.srcDur * 2.0) * 1000))
                        .build()
                    items.add(
                        EditedMediaItem.Builder(
                            MediaItem.Builder().setUri(Uri.fromFile(slowFile!!)).setClippingConfiguration(clip).build()
                        )
                            .setRemoveAudio(true)
                            .setEffects(Effects(emptyList<AudioProcessor>(), vfx))
                            .build()
                    )
                } else {
                    val clip = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(Math.round(p.srcStart * 1000))
                        .setEndPositionMs(Math.round((p.srcStart + p.srcDur) * 1000))
                        .build()
                    items.add(
                        EditedMediaItem.Builder(MediaItem.Builder().setUri(uri).setClippingConfiguration(clip).build())
                            .setRemoveAudio(true)
                            .setEffects(Effects(emptyList<AudioProcessor>(), vfx))
                            .build()
                    )
                }
                acc += ms * 1000L
                if (p.segEnd) ends.add(acc)
            }
            val comp = Composition.Builder(listOf(EditedMediaItemSequence(items)))
                .setEffects(
                    Effects(
                        emptyList<AudioProcessor>(),
                        listOf<androidx.media3.common.Effect>(
                            Presentation.createForWidthAndHeight(outSz[0], outSz[1], Presentation.LAYOUT_SCALE_TO_FIT)
                        )
                    )
                )
                .build()
            showFuProgress(t("Fairuse ပြကွက် ပေါင်းနေသည် (၁/၂)...", "Fairuse scenes (1/2)..."), 25)
            runTransformer(
                t("Fairuse ပြကွက် ပေါင်းနေသည် (၁/၂)...", "Fairuse scenes (1/2)..."),
                { it.start(comp, tmp1.absolutePath) },
                onProgress = { pct ->
                    showFuProgress(t("Fairuse ပြကွက် ပေါင်းနေသည် (၁/၂)...",
                        "Fairuse scenes (1/2)..."), 25 + pct * 35 / 100)
                }
            ) {
                frames.values.forEach { it.delete() }
                slowFile?.delete()
                startFairusePass2(tmp1, tmp2, outSz, outSpans, ed, ends, fade)
            }
        } catch (e: Throwable) {
            fairuseFail(e)
        }
    }

    // အဆင့် ၂: ပြီးသား ဗီဒီယိုပေါ်မှာ logo/စာတန်း/border/watermark နဲ့ fade ကို တင် (zoom မလိုက်)
    private fun startFairusePass2(
        tmp1: File,
        tmp2: File,
        outSz: IntArray,
        outSpans: List<Seg>,
        ed: EditState,
        ends: List<Long>,
        fade: Boolean
    ) {
        try {
            val overlay = SubOverlay(outSpans, outSz[0], outSz[1], style.copy(), ed, 1.0)
            val overlays = ArrayList<TextureOverlay>()
            if (fade) overlays.add(FadeOverlay(ends, 400_000L, 250_000L, outSz[0], outSz[1]))
            overlays.add(overlay)
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(tmp1)))
                .setRemoveAudio(true)
                .setEffects(
                    Effects(
                        emptyList<AudioProcessor>(),
                        listOf<androidx.media3.common.Effect>(OverlayEffect(ImmutableList.copyOf(overlays)))
                    )
                )
                .build()
            showFuProgress(t("Logo၊ စာတန်း ထည့်နေသည် (၂/၂)...", "Adding logo and subtitles (2/2)..."), 60)
            runTransformer(
                t("Logo၊ စာတန်း ထည့်နေသည် (၂/၂)...", "Adding logo and subtitles (2/2)..."),
                { it.start(item, tmp2.absolutePath) },
                onProgress = { pct ->
                    showFuProgress(t("Logo၊ စာတန်း ထည့်နေသည် (၂/၂)...",
                        "Adding logo and subtitles (2/2)..."), 60 + pct * 25 / 100)
                }
            ) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                busy = false
                showFuProgress(t("ဗီဒီယိုနဲ့ အသံ ပေါင်းနေသည်...", "Merging video and audio..."), 85)
                runJob(t("ဗီဒီယိုနဲ့ အသံ ပေါင်းနေသည်...", "Merging video and audio..."),
                    { result: String ->
                        fuExporting = false
                        val out = File(filesDir, "fairuse.mp4")
                        if (out.exists() && out.length() > 0 &&
                            !result.contains("မအောင်မြင်ပါ") && !result.contains("Failed")) {
                            askSaveFairuse(out)
                        } else {
                            hideFuProgress()
                            fuAlert(t("မအောင်မြင်ပါ ❌", "Failed"), result)
                        }
                    }) {
                    val out = File(filesDir, "fairuse.mp4")
                    out.delete()
                    VideoMerger.merge(this@MainActivity, Uri.fromFile(tmp2), audioFile(), out, 1.0, orientation = 0) { pct ->
                        runOnUiThread { status.text = t("အသံနှင့် ဗီဒီယို ပေါင်းနေသည်... $pct%", "Merging audio and video... $pct%") }
                        showFuProgress(t("ဗီဒီယိုနဲ့ အသံ ပေါင်းနေသည်...", "Merging video and audio..."),
                            85 + pct * 15 / 100)
                    }
                    tmp1.delete()
                    tmp2.delete()
                    val mb = out.length() / 1024 / 1024
                    t("Fairuse ဗီဒီယို ပြီးပါပြီ ✅ $mb MB\nApp ထဲမှာ သိမ်းထားပါတယ်။ Gallery ထဲ ထည့်ချင်ရင် Save ခလုတ်ကို နှိပ်ပါ",
                        "Fairuse video is done $mb MB\nKept inside the app. Tap Save to put it in the Gallery")
                }
            }
        } catch (e: Throwable) {
            fairuseFail(e)
        }
    }

    private fun clearVideo() {
        if (busy) {
            status.text = t("အလုပ်လုပ်နေတုန်းမို့ ခဏစောင့်ပါ", "Busy, please wait")
            return
        }
        stopPlay()
        resetChunks()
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
        videoInfo.text = t("ဗီဒီယို မရွေးရသေးပါ", "No video selected")
        File(filesDir, "recap.mp4").delete()
        File(cacheDir, "burn.mp4").delete()
        File(filesDir, "fairuse.mp4").delete()
        File(cacheDir, "fairuse_pass1.mp4").delete()
        File(cacheDir, "fairuse_pass2.mp4").delete()
        status.text = t("ဗီဒီယို ဖယ်ပြီးပါပြီ ✅ (ဖုန်းထဲက မူရင်းဖိုင်ကို မဖျက်ပါဘူး)", "Video removed ✅ (the original file on your phone is not deleted)")
    }

    private fun askSaveVideo() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/mp4"
            putExtra(Intent.EXTRA_TITLE, pendingSave?.name ?: "recap.mp4")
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
            val sb = StringBuilder(t("အပိုင်း ${arr.length()} ခု\n", "${arr.length()} segments\n"))
            for (i in 0 until minOf(arr.length(), 3)) {
                val o = arr.getJSONObject(i)
                sb.append("${o.getDouble("start")}-${o.getDouble("end")}: ${o.getString("text")}\n")
            }
            val over = jsonOverWarning()
            if (over.isNotEmpty()) sb.append(over).append("\n")
            // Scene-sync validation: overlaps, long silent gaps, text too
            // long for its slot (voice would run into the next scene).
            try {
                var overlaps = 0
                var bigGaps = 0
                var maxGap = 0.0
                var tooLong = 0
                var prevEnd = -1.0
                val charCap = 11.0 / speed
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val st = o.optDouble("start", 0.0)
                    val en = o.optDouble("end", 0.0)
                    if (prevEnd >= 0) {
                        if (st < prevEnd - 0.05) overlaps++
                        val gap = st - prevEnd
                        if (gap > 3.0) bigGaps++
                        if (gap > maxGap) maxGap = gap
                    }
                    val dur = en - st
                    if (narr == 0 && dur > 0.3 &&
                        o.optString("text").length > dur * charCap) tooLong++
                    if (en > prevEnd) prevEnd = en
                }
                val firstStart = if (arr.length() > 0) arr.getJSONObject(0).optDouble("start", 0.0) else 0.0
                if (firstStart > 3.0) {
                    sb.append(t(
                        "⚠️ အစပိုင်း ${"%.0f".format(firstStart)} စက္ကန့် အသံမပါပါ\n",
                        "⚠️ First ${"%.0f".format(firstStart)}s have no narration\n"
                    ))
                }
                if (overlaps > 0) sb.append(t(
                    "⚠️ အချိန်ထပ်နေတဲ့ အပိုင်း $overlaps ခု ရှိပါတယ် (ရုပ်နဲ့ အသံ လွဲနိုင်ပါတယ်)\n",
                    "⚠️ $overlaps segments overlap in time (voice may drift from picture)\n"
                ))
                if (bigGaps > 0) sb.append(t(
                    "⚠️ အသံမပါတဲ့ ကြားလပ် ၃ စက္ကန့်ကျော် $bigGaps နေရာ (အရှည်ဆုံး ${"%.0f".format(maxGap)} စက္ကန့်) — အရုပ်ချည်း ပြနေပါမယ်\n",
                    "⚠️ $bigGaps silent gaps over 3s (longest ${"%.0f".format(maxGap)}s) - silent pictures there\n"
                ))
                if (tooLong > 0) sb.append(t(
                    "⚠️ စာရှည်လွန်းတဲ့ အပိုင်း $tooLong ခု — အသံက နောက်မြင်ကွင်းထဲ ရောက်နိုင်ပါတယ်၊ JSON အသစ် တောင်းကြည့်ပါ\n",
                    "⚠️ $tooLong segments have text too long for their time - voice may run into the next scene\n"
                ))
                if (overlaps == 0 && bigGaps == 0 && tooLong == 0 && firstStart <= 3.0) {
                    sb.append(t("✅ အချိန်ကိုက်မှု ကောင်းပါတယ်\n", "✅ Timing looks good\n"))
                }
            } catch (e: Exception) {
            }
            if (dubMode) {
                try {
                    val asr = org.json.JSONArray(File(filesDir, "asr_lines.json").readText())
                    if (arr.length() < asr.length()) {
                        sb.append(t(
                            "⚠️ Dub segment ${arr.length()} ခုပဲ ရှိပြီး မူရင်း စကား line ${asr.length()} ခု ရှိပါတယ် — Gemini က စာကြောင်းတွေ ပေါင်း/အကျဉ်းချုပ်ထားနိုင်ပါတယ်။ JSON အသစ် ပြန်တောင်းကြည့်ပါနော်\n",
                            "⚠️ Only ${arr.length()} dub segments for ${asr.length()} original speech lines - Gemini may have merged or summarised sentences. Consider asking for a fresh JSON\n"
                        ))
                    }
                } catch (e: Exception) {
                }
            }
            status.text = sb.toString()
        } catch (e: Exception) {
            status.text = t("JSON မမှန်ပါ: ${e.message}", "Invalid JSON: ${e.message}")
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
            runJob(t("Model ထည့်နေသည်...", "Installing model...")) {
                engine?.close()
                engine = null
                contentResolver.openInputStream(uri)!!.use { TtsEngine.install(it, modelDir(), voiceFile()) }
                t("Model ထည့်ပြီးပါပြီ ✅", "Model installed ✅")
            }
        }
        if (requestCode == voiceCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            cloneAndPreview { VoiceClone.decodeAudioFile(this, uri) }
        }
        if (requestCode == f5VoiceCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runJob(t("ကိုယ့်အသံဖိုင် တင်နေသည်...", "Uploading your voice file...")) {
                // decodeAudioFile returns 44.1 kHz mono; saveF5Ref resamples to 24 kHz
                val samples = VoiceClone.decodeAudioFile(this, uri)
                runOnUiThread { saveF5Ref(samples) }
                t(
                    "ကိုယ့်အသံဖိုင် သိမ်းပြီးပါပြီ ✅ F5 စာသားအတိုင်း ဖတ်ထားတဲ့ဖိုင် ဖြစ်ရပါမယ်",
                    "Voice file saved ✅ It should be a reading of the F5 script"
                )
            }
        }
        if (requestCode == srtImportCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val raw = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                val arr = parseSrt(raw)
                if (arr.length() == 0) {
                    status.text = t("SRT ထဲမှာ စာတန်း မတွေ့ပါ ❌ (.srt ဖိုင်ကို ရွေးပါ)", "No subtitles found in the SRT ❌ (choose a .srt file)")
                } else {
                    input.setText(arr.toString(2))
                    sampleText = arr.getJSONObject(0).getString("text")
                    preview.sample = sampleText
                    preview.invalidate()
                    status.text = t("SRT ထည့်ပြီးပါပြီ ✅ အပိုင်း ${arr.length()} ခု\nကိုယ့်အသံနဲ့ ဖတ်မယ် ကို နှိပ်ပါ", "SRT added ✅ ${arr.length()} segments\nTap Read in my voice")
                }
            } catch (e: Throwable) {
                status.text = t("SRT မဖတ်နိုင်ပါ ❌ ${e.message}", "Can't read the SRT ❌ ${e.message}")
            }
        }
        if (requestCode == themeCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
                var sample = 1
                while (maxOf(opts.outWidth, opts.outHeight) / sample > 1600) sample *= 2
                val bmp = contentResolver.openInputStream(uri)!!.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                }!!
                File(filesDir, "theme_bg.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                themeBitmap = bmp
                applyTheme()
                status.text = t("Theme ပုံ ထည့်ပြီးပါပြီ ✅", "Theme image set ✅")
            } catch (e: Throwable) {
                status.text = t("Theme ပုံ မဖတ်နိုင်ပါ ❌ ${e.message}", "Can't read the theme image ❌ ${e.message}")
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
                status.text = t("Logo ထည့်ပြီးပါပြီ ✅ ဆွဲရွှေ့ပါ", "Logo added ✅ drag it into place")
            } catch (e: Throwable) {
                status.text = t("Logo မဖတ်နိုင်ပါ ❌ ${e.message}", "Can't read the logo ❌ ${e.message}")
            }
        }
        if (requestCode == fontCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            addFont(uri)
        }
        if (requestCode == saveSrtCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runJob(t("စာတန်း သိမ်းနေသည်...", "Saving SRT...")) {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    File(filesDir, "recap.srt").inputStream().use { it.copyTo(out) }
                }
                t("စာတန်း သိမ်းပြီးပါပြီ ✅", "SRT saved ✅")
            }
        }
        if (requestCode == saveVideoCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runJob(t("ဗီဒီယို သိမ်းနေသည်...", "Saving video...")) {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    (pendingSave ?: File(filesDir, "recap.mp4")).inputStream().use { it.copyTo(out) }
                }
                t("ဗီဒီယို သိမ်းပြီးပါပြီ ✅", "Video saved ✅")
            }
        }
        if (requestCode == saveCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runJob(t("သိမ်းနေသည်...", "Saving...")) {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    audioFile().inputStream().use { it.copyTo(out) }
                }
                t("သိမ်းပြီးပါပြီ ✅", "Saved ✅")
            }
        }
        if (requestCode == pickCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            stopPlay()
            if (prefs.getString("video_owner", "") != uri.toString()) {
                // ဗီဒီယိုအသစ်ဆိုရင် အရင်ဗီဒီယိုရဲ့ အသံ/စာတန်း အဟောင်းတွေ ရှင်းပစ်
                audioFile().delete()
                File(filesDir, "asr_lines.json").delete()
                File(filesDir, "recap_spans.json").delete()
                prefs.edit().remove("voice_owner").apply()
                resetChunks()
            }
            prefs.edit().putString("video_owner", uri.toString()).apply()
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
            showOriginalLangPopup()
        }
    }


    // ဗီဒီယိုရွေးပြီးရင် ပထမဆုံး မူရင်းဘာသာစကား ရွေးခိုင်းသည် (Gemini Prompt အတွက်)၊
    // ပြီးမှ Recap/Dub ရွေးတဲ့ popup အရင်အတိုင်း ပြသည်။
    private fun showOriginalLangPopup() {
        val labels = arrayOf(
            t("အလိုအလျောက် သိမယ် (အကုန်)", "Auto detect (all)"),
            "တရုတ် (Chinese)", "ကိုရီးယား (Korean)", "အင်္ဂလိပ် (English)",
            "ဂျပန် (Japanese)", "ကန်တုံ (Cantonese)", "ထိုင်း (Thai)",
            "ဟင်ဒီ (Hindi)", "တမီးလ် (Tamil)", "တီလူဂူ (Telugu)",
            "အင်ဒိုနီးရှား (Indonesian)", "ဖိလစ်ပိုင် (Filipino)", "ဘင်္ဂါလီ (Bengali)"
        )
        val values = intArrayOf(0, 1, 4, 2, 8, 9, 3, 5, 6, 10, 11, 12, 7)
        try {
            android.app.AlertDialog.Builder(this)
                .setTitle(t("Gemini Prompt (ဗီဒီယို ဘာစကားလဲ ရွေးပေးပါ)", "Gemini Prompt (choose the video language)"))
                .setItems(labels) { _, which ->
                    promptLang = values[which]
                    prefs.edit().putInt("prompt_lang", promptLang).apply()
                    promptLangSpinner?.setSelection(promptLang)
                    showRecapDubPopup()
                }
                .setNegativeButton(t("ကျော်မယ်", "Skip")) { _, _ -> showRecapDubPopup() }
                .show()
        } catch (e: Throwable) {
            showRecapDubPopup()
        }
    }

    private fun showRecapDubPopup() {
        try {
            android.app.AlertDialog.Builder(this)
                .setTitle(t("ဗီဒီယို ရွေးပြီးပါပြီ ✅", "Video chosen"))
                .setMessage(t("ဒီဗီဒီယိုကို ဘယ်လိုလုပ်မလဲ?", "What do you want to make?"))
                .setPositiveButton("Recap လုပ်မယ်") { _, _ ->
                    dubMode = false
                    prefs.edit().putBoolean("dub_mode", false).apply()
                    guidePopup(t(
                        "\"အသံစာသား အချိန်ထုတ်မယ် (Whisper)\" ခလုတ်ကို နှိပ်ပါ",
                        "Tap Extract speech lines (Whisper)"
                    ))
                }
                .setNegativeButton("Dub လုပ်မယ်") { _, _ ->
                    dubMode = true
                    prefs.edit().putBoolean("dub_mode", true).apply()
                    guidePopup(t(
                        "Dub mode ရွေးပြီးပါပြီ ✅\n\"အသံစာသား အချိန်ထုတ်မယ် (Whisper)\" ခလုတ်ကို နှိပ်ပါ",
                        "Dub mode chosen. Tap Extract speech lines (Whisper)"
                    ))
                }
                .show()
        } catch (e: Throwable) {
        }
    }

    override fun onDestroy() {
        try { fuProgressDlg?.dismiss() } catch (e: Throwable) { }
        fuProgressDlg = null
        playGen++
        playHandler.removeCallbacksAndMessages(null)
        try { narrationPlayer?.release() } catch (e: Throwable) { }
        narrationPlayer = null
        try { playPlayer?.release() } catch (e: Throwable) { }
        playPlayer = null
        try { playSurface?.release() } catch (e: Throwable) { }
        playSurface = null
        try { recorder?.stop() } catch (e: Throwable) { }
        recorder = null
        player?.release()
        worker.execute { engine?.close() }
        frameWorker.execute { retriever?.release() }
        frameWorker.shutdown()
        worker.shutdown()
        super.onDestroy()
    }
}
