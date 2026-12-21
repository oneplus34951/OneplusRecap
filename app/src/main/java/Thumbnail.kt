package com.me.recap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/** Thumbnail preview: ရွေးထားတဲ့ပုံ + ခေါင်းစဉ် + logo (လက်နဲ့ ဆွဲရွှေ့နိုင်) */
class ThumbnailView(context: Context) : View(context) {
    var frame: Bitmap? = null
    var logo: Bitmap? = null
    var showLogo = true
    var logoCx = 0.88f
    var logoCy = 0.12f
    var logoSize = 0.16f   // အကျယ်ရဲ့ အချိုး
    var title = ""
    var titleTypeface: Typeface? = null
    var ratioIdx = 0       // 0=16:9, 1=9:16, 2=1:1
    var onLogoMoved: (() -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var dragging = false

    fun ratioWH(): Pair<Float, Float> = when (ratioIdx) {
        1 -> Pair(9f, 16f)
        2 -> Pair(1f, 1f)
        else -> Pair(16f, 9f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val (rw, rh) = ratioWH()
        val h = (w * rh / rw).toInt().coerceAtMost((w * 1.4f).toInt())
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawThumb(canvas, width, height, frame, logo, showLogo, logoCx, logoCy, logoSize, title, titleTypeface)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!showLogo || logo == null) return super.onTouchEvent(event)
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                val lx = logoCx * width
                val ly = logoCy * height
                val r = logoSize * width * 0.9f
                dragging = Math.abs(event.x - lx) < r && Math.abs(event.y - ly) < r
                if (dragging) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    logoCx = (event.x / width).coerceIn(0.03f, 0.97f)
                    logoCy = (event.y / height).coerceIn(0.03f, 0.97f)
                    invalidate()
                    onLogoMoved?.invoke()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return dragging || super.onTouchEvent(event)
    }
}

fun drawThumb(
    canvas: Canvas, w: Int, h: Int,
    frame: Bitmap?, logo: Bitmap?, showLogo: Boolean,
    logoCx: Float, logoCy: Float, logoSize: Float, title: String,
    titleTypeface: Typeface? = null
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = 0xFF222222.toInt()
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    if (frame != null) {
        // center crop
        val scale = maxOf(w.toFloat() / frame.width, h.toFloat() / frame.height)
        val dw = frame.width * scale
        val dh = frame.height * scale
        val dst = RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2)
        canvas.drawBitmap(frame, null, dst, paint)
    }
    if (title.isNotBlank()) {
        // အောက်ခြေ အမှောင်အရိပ်
        val grad = LinearGradient(
            0f, h * 0.55f, 0f, h.toFloat(),
            intArrayOf(Color.TRANSPARENT, 0xCC000000.toInt()), null, Shader.TileMode.CLAMP
        )
        paint.shader = grad
        canvas.drawRect(0f, h * 0.55f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        // ခေါင်းစဉ် စာသား (အဖြူ၊ အနက်အနားသတ်)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG)
        tp.typeface = titleTypeface ?: Typeface.DEFAULT_BOLD
        tp.textAlign = Paint.Align.CENTER
        var size = w * 0.075f
        tp.textSize = size
        val lines = wrapText(title, tp, w * 0.92f)
        if (lines.size > 3) {
            size = w * 0.06f
            tp.textSize = size
        }
        val useLines = wrapText(title, tp, w * 0.92f).take(3)
        var y = h - size * 0.55f - (useLines.size - 1) * size * 1.18f
        for (line in useLines) {
            tp.style = Paint.Style.STROKE
            tp.strokeWidth = size * 0.16f
            tp.color = Color.BLACK
            canvas.drawText(line, w / 2f, y, tp)
            tp.style = Paint.Style.FILL
            tp.color = Color.WHITE
            canvas.drawText(line, w / 2f, y, tp)
            y += size * 1.18f
        }
    }
    if (showLogo && logo != null) {
        val lw = logoSize * w
        val lh = lw * logo.height / logo.width
        val dst = RectF(logoCx * w - lw / 2, logoCy * h - lh / 2, logoCx * w + lw / 2, logoCy * h + lh / 2)
        canvas.drawBitmap(logo, null, dst, paint)
    }
}

private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
    val words = text.split(" ")
    val lines = ArrayList<String>()
    var cur = ""
    for (word in words) {
        val next = if (cur.isEmpty()) word else "$cur $word"
        if (paint.measureText(next) > maxWidth && cur.isNotEmpty()) {
            lines.add(cur)
            cur = word
        } else {
            cur = next
        }
    }
    if (cur.isNotEmpty()) lines.add(cur)
    return if (lines.isEmpty()) listOf(text) else lines
}

object ThumbUtil {
    fun outSize(ratioIdx: Int): Pair<Int, Int> = when (ratioIdx) {
        1 -> Pair(720, 1280)
        2 -> Pair(1080, 1080)
        else -> Pair(1280, 720)
    }

    fun compose(
        ratioIdx: Int, frame: Bitmap?, logo: Bitmap?, showLogo: Boolean,
        logoCx: Float, logoCy: Float, logoSize: Float, title: String,
        titleTypeface: Typeface? = null
    ): Bitmap {
        val (w, h) = outSize(ratioIdx)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawThumb(Canvas(bmp), w, h, frame, logo, showLogo, logoCx, logoCy, logoSize, title, titleTypeface)
        return bmp
    }

    // ခေါင်းစဉ်ကို ရွေးထားတဲ့ font နဲ့ transparent ပုံအဖြစ် ထုတ်ပေးသည်။
    // Gemini/ChatGPT က font file ကို တိုက်ရိုက်မသုံးနိုင်လို့ ဒီပုံကို
    // မပြောင်းမလဲ တင်သုံးခိုင်းဖို့ ဖြစ်သည်။
    fun renderTitle(ratioIdx: Int, title: String, titleTypeface: Typeface? = null): Bitmap {
        val (w, h) = outSize(ratioIdx)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG)
        tp.typeface = titleTypeface ?: Typeface.DEFAULT_BOLD
        tp.textAlign = Paint.Align.CENTER
        var size = w * 0.075f
        tp.textSize = size
        if (wrapText(title, tp, w * 0.92f).size > 3) {
            size = w * 0.06f
            tp.textSize = size
        }
        val lines = wrapText(title, tp, w * 0.92f).take(3)
        var y = h - size * 0.55f - (lines.size - 1) * size * 1.18f
        for (line in lines) {
            tp.style = Paint.Style.STROKE
            tp.strokeWidth = size * 0.16f
            tp.color = Color.BLACK
            canvas.drawText(line, w / 2f, y, tp)
            tp.style = Paint.Style.FILL
            tp.color = Color.WHITE
            canvas.drawText(line, w / 2f, y, tp)
            y += size * 1.18f
        }
        return bmp
    }

    // narration စာသားတွေထဲက စိတ်ဝင်စားစရာ အပိုင်းတွေကို ခေါင်းစဉ် suggestion လုပ်ပေး
    fun suggestTitles(texts: List<String>): List<String> {
        if (texts.isEmpty()) return emptyList()
        val hot = listOf(
            "ဒေါသ", "သေ", "လျှို့ဝှက်", "အံ့သြ", "အံ့ဩ", "နဂါး", "မှော်", "ရတနာ",
            "ပုလဲ", "ရွှေ", "ငွေ", "ချမ်းသာ", "ဆင်းရဲ", "လက်စား", "သစ္စာ", "မေတ္တာ",
            "ငို", "ကြောက်", "အန္တရာယ်", "ကယ်တင်", "ပျောက်ဆုံး", "ပြန်တွေ့", "အမှန်တရား"
        )
        fun score(t: String): Int {
            var s = hot.count { t.contains(it) } * 3
            if (t.length in 25..70) s += 2
            return s
        }
        fun shorten(t: String): String {
            var x = t.trim().replace(Regex("\\s+"), " ")
            // ပထမ ဝါကျကိုပဲ ယူ
            val cut = x.indexOf("။")
            if (cut > 12) x = x.substring(0, cut)
            if (x.length > 60) {
                // စာလုံးအလယ်မှာ မဖြတ်ဘဲ အနီးဆုံး အပိုင်းအခြား (၊ သို့မဟုတ် space) မှာ ဖြတ်မယ်
                val head = x.substring(0, 60)
                val boundary = maxOf(head.lastIndexOf("၊"), head.lastIndexOf(" "))
                x = if (boundary >= 25) head.substring(0, boundary).trim() else head.trim()
            }
            // မပြည့်စုံတဲ့ အဆက်စကားလုံးတွေနဲ့ ဆုံးနေရင် ဖြုတ်မယ်
            val dangling = listOf("ပေမဲ့", "အခါ", "အချိန်မှာ", "ကြောင့်", "ပြီးမှ", "တဲ့အခါ", "လိုက်တဲ့အခါ", "မှာ", "ကို", "က", "နဲ့", "ပြီး")
            var changed = true
            while (changed) {
                changed = false
                for (d in dangling) {
                    if (x.endsWith(d) && x.length > d.length + 8) {
                        x = x.dropLast(d.length).trim().trimEnd('၊', ' ')
                        changed = true
                    }
                }
            }
            return x
        }
        val ranked = texts.map { shorten(it) }.filter { it.length >= 8 }
            .distinct().sortedByDescending { score(it) }
        val hooks = listOf("", "!", "… နောက်ဆုံးမှာ ဘာဖြစ်သွားလဲ?", " (ဇာတ်လမ်းအစုံအလင်)", "!")
        val out = ArrayList<String>()
        for ((i, base) in ranked.take(5).withIndex()) {
            val h = hooks.getOrElse(i) { "" }
            out.add(if (h.isEmpty() || base.endsWith("!") || base.endsWith("…")) base else base + h)
        }
        return out.distinct()
    }
}
