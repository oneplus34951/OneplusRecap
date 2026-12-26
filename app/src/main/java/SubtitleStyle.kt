package com.me.recap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.ColorMatrix
import android.graphics.SweepGradient
import android.graphics.Matrix
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.os.SystemClock
import android.view.View
import androidx.media3.effect.BitmapOverlay

class SubStyle {
    var textColor = Color.WHITE
    var bgColor = Color.BLACK
    var bgAlpha = 178
    var sizeFrac = 0.052f
    var cx = 0.5f
    var cy = 0.85f
    var outlineColor = Color.BLACK
    var outlineFrac = 0f
    var typeface: Typeface? = null

    fun copy(): SubStyle {
        val s = SubStyle()
        s.textColor = textColor
        s.bgColor = bgColor
        s.bgAlpha = bgAlpha
        s.sizeFrac = sizeFrac
        s.cx = cx
        s.cy = cy
        s.outlineColor = outlineColor
        s.outlineFrac = outlineFrac
        s.typeface = typeface
        return s
    }
}

object SubRender {
    private class Info(
        val layout: StaticLayout,
        val tp: TextPaint,
        val wrapW: Int,
        val pad: Float,
        val rw: Float,
        val rh: Float,
        val left: Float,
        val top: Float
    )

    private fun measure(w: Int, h: Int, text: String, st: SubStyle): Info {
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.color = st.textColor
        tp.textSize = st.sizeFrac * w
        tp.typeface = st.typeface ?: Typeface.DEFAULT
        val wrapW = (w * 0.9f).toInt().coerceAtLeast(10)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, wrapW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        var blockW = 0f
        for (i in 0 until layout.lineCount) blockW = maxOf(blockW, layout.getLineWidth(i))
        val pad = tp.textSize * 0.35f
        val rw = blockW + 2 * pad
        val rh = layout.height + 2 * pad
        val left = (st.cx * w - rw / 2).coerceIn(0f, maxOf(0f, w - rw))
        val top = (st.cy * h - rh / 2).coerceIn(0f, maxOf(0f, h - rh))
        return Info(layout, tp, wrapW, pad, rw, rh, left, top)
    }

    fun bounds(w: Int, h: Int, text: String, st: SubStyle): RectF? {
        if (text.isBlank()) return null
        val i = measure(w, h, text, st)
        return RectF(i.left, i.top, i.left + i.rw, i.top + i.rh)
    }

    fun drawOn(c: Canvas, w: Int, h: Int, text: String, st: SubStyle) {
        if (text.isBlank()) return
        val i = measure(w, h, text, st)
        if (st.bgAlpha > 0) {
            val bg = Paint(Paint.ANTI_ALIAS_FLAG)
            bg.color = st.bgColor
            bg.alpha = st.bgAlpha
            c.drawRoundRect(
                RectF(i.left, i.top, i.left + i.rw, i.top + i.rh), i.pad * 0.6f, i.pad * 0.6f, bg
            )
        }
        c.save()
        c.translate(i.left + i.rw / 2 - i.wrapW / 2f, i.top + i.pad)
        if (st.outlineFrac > 0f) {
            val op = TextPaint(i.tp)
            op.style = Paint.Style.STROKE
            op.strokeWidth = i.tp.textSize * st.outlineFrac
            op.strokeJoin = Paint.Join.ROUND
            op.color = st.outlineColor
            StaticLayout.Builder.obtain(text, 0, text.length, op, i.wrapW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .build()
                .draw(c)
        }
        i.layout.draw(c)
        c.restore()
    }

    fun logoBounds(w: Int, h: Int, e: EditState): RectF? {
        val lg = e.logo ?: return null
        if (lg.width <= 0) return null
        val lw = e.logoSize * w
        val lh = lw * lg.height / lg.width
        val left = (e.logoCx * w - lw / 2).coerceIn(0f, maxOf(0f, w - lw))
        val top = (e.logoCy * h - lh / 2).coerceIn(0f, maxOf(0f, h - lh))
        return RectF(left, top, left + lw, top + lh)
    }

    fun drawLogo(c: Canvas, w: Int, h: Int, e: EditState) {
        val lg = e.logo ?: return
        val r = logoBounds(w, h, e) ?: return
        val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        p.alpha = (e.logoAlpha * 255).toInt().coerceIn(0, 255)
        c.drawBitmap(lg, null, r, p)
    }

    private val BORDER_COLORS = intArrayOf(
        0, Color.WHITE, Color.RED, Color.BLUE, Color.YELLOW, Color.rgb(128, 0, 128),
        Color.GREEN, Color.GRAY, Color.rgb(80, 200, 120), Color.rgb(255, 105, 180)
    )
    private val NEON_COLORS = intArrayOf(
        Color.rgb(255, 20, 147), Color.rgb(0, 255, 255), Color.rgb(57, 255, 20),
        Color.rgb(191, 64, 255), Color.rgb(255, 255, 51)
    )

    fun drawBorder(c: Canvas, w: Int, h: Int, e: EditState, t: Double = 0.0) {
        val style = e.borderStyle
        if (style <= 0) return
        var t2 = minOf(w, h) * floatArrayOf(0.008f, 0.018f, 0.035f)[e.borderSize.coerceIn(0, 2)]
        var alpha = 255
        var inset = 0f
        when (e.borderFx) {
            1 -> { // overall blink
                if ((t % 1.0) > 0.62) return
            }
            2 -> { // overall pulse
                val k = (0.5 + 0.5 * kotlin.math.sin(t * 2 * Math.PI * 1.2)).toFloat()
                t2 *= 0.65f + 0.7f * k
                alpha = (140 + 115 * k).toInt()
            }
            3 -> { // overall squishing: frame breathes in/out
                val k = (0.5 + 0.5 * kotlin.math.sin(t * 2 * Math.PI * 0.9)).toFloat()
                inset = minOf(w, h) * 0.02f * k
                t2 *= 1f + 0.5f * k
            }
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.STROKE
        p.alpha = alpha
        val rect = RectF(inset + t2 / 2, inset + t2 / 2, w - inset - t2 / 2, h - inset - t2 / 2)
        when {
            style in 1..9 -> {
                p.strokeWidth = t2
                p.color = BORDER_COLORS[style]
                p.alpha = alpha
                c.drawRect(rect, p)
            }
            style == 10 -> {
                p.strokeWidth = t2
                val grad = SweepGradient(
                    w / 2f, h / 2f,
                    intArrayOf(
                        Color.RED, Color.rgb(255, 152, 0), Color.YELLOW, Color.GREEN,
                        Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED
                    ),
                    null
                )
                if (e.borderFx == 4) { // rainbow running around the perimeter
                    val m = Matrix()
                    m.setRotate(((t * 120.0) % 360.0).toFloat(), w / 2f, h / 2f)
                    grad.setLocalMatrix(m)
                }
                p.shader = grad
                p.alpha = alpha
                c.drawRect(rect, p)
            }
            else -> {
                val col = NEON_COLORS[(style - 11).coerceIn(0, 4)]
                val ni = inset + t2 * 1.3f
                val r = RectF(ni, ni, w - ni, h - ni)
                p.color = col
                p.alpha = alpha
                p.strokeWidth = t2 * 1.6f
                p.maskFilter = BlurMaskFilter(t2 * 1.2f, BlurMaskFilter.Blur.NORMAL)
                c.drawRect(r, p)
                val core = Paint(Paint.ANTI_ALIAS_FLAG)
                core.style = Paint.Style.STROKE
                core.strokeWidth = t2 * 0.5f
                core.alpha = alpha
                core.color = Color.rgb(
                    (Color.red(col) + 255) / 2, (Color.green(col) + 255) / 2, (Color.blue(col) + 255) / 2
                )
                c.drawRect(r, core)
            }
        }
    }

    /** Scrolling text running right-to-left. */
    fun drawMarquee(c: Canvas, w: Int, h: Int, e: EditState, t: Double, preview: Boolean = false) {
        val text = e.mqText.trim()
        if (text.isEmpty()) return
        if (!preview && t < e.mqStart) return
        if (!preview && e.mqDuration > 0f && t > e.mqStart + e.mqDuration) return
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.textSize = w * 0.05f
        tp.typeface = e.mqTypeface ?: Typeface.DEFAULT
        tp.color = e.mqColor
        val textW = tp.measureText(text)
        val stripH = tp.textSize * 1.55f
        val cy = when (e.mqPos) {
            0 -> stripH / 2 + h * 0.01f
            1 -> h / 2f
            else -> h - stripH / 2 - h * 0.01f
        }
        if (e.mqBgAlpha > 0.01f) {
            val bp = Paint()
            bp.color = e.mqBgColor
            bp.alpha = (e.mqBgAlpha * 255).toInt().coerceIn(0, 255)
            c.drawRect(RectF(0f, cy - stripH / 2, w.toFloat(), cy + stripH / 2), bp)
        }
        val cycle = w + textW
        val lt = if (preview) t else t - e.mqStart
        val travelled = if (!preview && e.mqDuration > 0f) {
            // enter from the right at mqStart, fully exit left by mqStart+duration
            (lt / e.mqDuration).coerceIn(0.0, 1.0) * cycle
        } else {
            (lt * e.mqSpeed.toDouble() * w) % cycle
        }
        val x = (w - travelled).toFloat()
        val baseline = cy - (tp.descent() + tp.ascent()) / 2
        val op = TextPaint(tp)
        op.style = Paint.Style.STROKE
        op.strokeWidth = tp.textSize * 0.14f
        op.strokeJoin = Paint.Join.ROUND
        op.color = e.mqOutlineColor
        c.drawText(text, x, baseline, op)
        c.drawText(text, x, baseline, tp)
    }

    /** Camcorder REC overlay: corners, blinking red dot + REC. */
    fun drawRec(c: Canvas, w: Int, h: Int, t: Double) {
        val m = minOf(w, h) * 0.045f
        val len = minOf(w, h) * 0.09f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.STROKE
        p.strokeWidth = maxOf(2f, minOf(w, h) * 0.006f)
        p.color = Color.WHITE
        p.alpha = 220
        val corners = arrayOf(
            floatArrayOf(m, m, 1f, 1f), floatArrayOf(w - m, m, -1f, 1f),
            floatArrayOf(m, h - m, 1f, -1f), floatArrayOf(w - m, h - m, -1f, -1f)
        )
        for (cn in corners) {
            c.drawLine(cn[0], cn[1], cn[0] + cn[2] * len, cn[1], p)
            c.drawLine(cn[0], cn[1], cn[0], cn[1] + cn[3] * len, p)
        }
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.textSize = minOf(w, h) * 0.045f
        tp.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        tp.color = Color.WHITE
        val dotR = tp.textSize * 0.32f
        val baseY = m + tp.textSize
        if ((t % 1.2) < 0.8) {
            val dp2 = Paint(Paint.ANTI_ALIAS_FLAG)
            dp2.color = Color.RED
            c.drawCircle(m + dotR + 2f, baseY - tp.textSize * 0.35f, dotR, dp2)
        }
        c.drawText("REC", m + dotR * 2 + tp.textSize * 0.35f, baseY, tp)
    }

    private fun wmMeasure(w: Int, h: Int, e: EditState, t: Double, animate: Boolean, tf: Typeface?): Info? {
        val text = e.wmText
        if (text.isBlank()) return null
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.textSize = e.wmSize * w
        val baseTf = tf ?: Typeface.DEFAULT
        tp.typeface = if (e.wmBold) Typeface.create(baseTf, Typeface.BOLD) else baseTf
        tp.color = e.wmColor
        val wrapW = (w * 0.9f).toInt().coerceAtLeast(10)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, wrapW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        var bw = 0f
        for (i in 0 until layout.lineCount) bw = maxOf(bw, layout.getLineWidth(i))
        val pad = tp.textSize * 0.15f
        val rw = bw + 2 * pad
        val rh = layout.height + 2 * pad
        val pos = if (animate) WmAnim.pos(e, t, rw / w / 2, rh / h / 2) else floatArrayOf(e.wmX, e.wmY)
        val left = (pos[0] * w - rw / 2).coerceIn(0f, maxOf(0f, w - rw))
        val top = (pos[1] * h - rh / 2).coerceIn(0f, maxOf(0f, h - rh))
        return Info(layout, tp, wrapW, pad, rw, rh, left, top)
    }

    fun wmBounds(w: Int, h: Int, e: EditState, tf: Typeface?): RectF? {
        val i = wmMeasure(w, h, e, 0.0, false, tf) ?: return null
        return RectF(i.left, i.top, i.left + i.rw, i.top + i.rh)
    }

    fun drawWatermark(c: Canvas, w: Int, h: Int, e: EditState, t: Double, animate: Boolean, tf: Typeface?) {
        val i = wmMeasure(w, h, e, t, animate, tf) ?: return
        val alpha = (e.wmAlpha * 255).toInt().coerceIn(0, 255)
        if (e.wmBg != 0) {
            val bp = Paint(Paint.ANTI_ALIAS_FLAG)
            bp.color = e.wmBg
            bp.alpha = (e.wmBgAlpha * e.wmAlpha * 255).toInt().coerceIn(0, 255)
            c.drawRoundRect(RectF(i.left, i.top, i.left + i.rw, i.top + i.rh), i.pad, i.pad, bp)
        }
        c.save()
        c.translate(i.left + i.rw / 2 - i.wrapW / 2f, i.top + i.pad)
        if (e.wmOutline) {
            val op = TextPaint(i.tp)
            op.style = Paint.Style.STROKE
            op.strokeWidth = i.tp.textSize * 0.12f
            op.strokeJoin = Paint.Join.ROUND
            op.color = e.wmOutlineColor
            op.alpha = alpha
            StaticLayout.Builder.obtain(e.wmText, 0, e.wmText.length, op, i.wrapW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .build()
                .draw(c)
        }
        i.tp.alpha = alpha
        i.layout.draw(c)
        c.restore()
    }

    /** Story title at one of 6 positions (corners / top-center / bottom-center). */
    fun drawTitle(c: Canvas, w: Int, h: Int, e: EditState) {
        val text = e.titleText.trim()
        if (text.isEmpty() || w <= 0 || h <= 0) return
        val pos = e.titlePos.coerceIn(0, 5)
        val align = when (pos % 3) {
            0 -> Layout.Alignment.ALIGN_NORMAL
            1 -> Layout.Alignment.ALIGN_CENTER
            else -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val wrapW = (w * if (pos % 3 == 1) 0.92f else 0.64f).toInt().coerceAtLeast(10)
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.color = e.titleColor
        tp.typeface = Typeface.create(e.titleTypeface ?: Typeface.DEFAULT, Typeface.BOLD)
        tp.textSize = (e.titleSize * w).coerceAtLeast(6f)
        // shrink until the widest line fits the wrap width (long unbroken words)
        var layout: StaticLayout
        var blockW: Float
        var tries = 0
        while (true) {
            layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, wrapW)
                .setAlignment(align)
                .build()
            blockW = 0f
            for (i in 0 until layout.lineCount) blockW = maxOf(blockW, layout.getLineWidth(i))
            if (blockW <= wrapW + 1f || tp.textSize <= 6f || tries >= 8) break
            tp.textSize *= 0.85f
            tries++
        }
        val pad = tp.textSize * 0.32f
        val rw = minOf(w.toFloat(), blockW + 2 * pad)
        val rh = layout.height + 2 * pad
        val margin = minOf(w, h) * 0.025f
        val left = when (pos % 3) {
            0 -> margin
            1 -> (w - rw) / 2f
            else -> w - margin - rw
        }.coerceIn(0f, maxOf(0f, w - rw))
        val top = if (pos < 3) margin else h - margin - rh
        val topC = top.coerceIn(0f, maxOf(0f, h - rh))
        if (e.titleBgAlpha > 0.01f) {
            val bp = Paint(Paint.ANTI_ALIAS_FLAG)
            bp.color = e.titleBgColor
            bp.alpha = (e.titleBgAlpha * 255).toInt().coerceIn(0, 255)
            c.drawRoundRect(RectF(left, topC, left + rw, topC + rh), pad * 0.6f, pad * 0.6f, bp)
        }
        val tx = when (pos % 3) {
            0 -> left + pad
            1 -> left + rw / 2f - wrapW / 2f
            else -> left + rw - pad - wrapW
        }
        c.save()
        c.translate(tx, topC + pad)
        val op = TextPaint(tp)
        op.style = Paint.Style.STROKE
        op.strokeWidth = tp.textSize * 0.12f
        op.strokeJoin = Paint.Join.ROUND
        op.color = if (e.titleColor == Color.BLACK) Color.WHITE else Color.BLACK
        StaticLayout.Builder.obtain(text, 0, text.length, op, wrapW)
            .setAlignment(align)
            .build()
            .draw(c)
        layout.draw(c)
        c.restore()
    }

    /** Extra timed captions စာတန်း ၁/၂/၃, stacked above the narration subtitle. */
    fun drawCaptions(c: Canvas, w: Int, h: Int, st: SubStyle, e: EditState, t: Double, preview: Boolean = false) {
        var slot = 0
        for (i in 0 until 3) {
            val text = e.capTexts.getOrElse(i) { "" }.trim()
            if (text.isEmpty()) continue
            if (!preview) {
                val start = e.capStarts.getOrElse(i) { 0f }.toDouble()
                val dur = e.capDurations.getOrElse(i) { 0f }.toDouble()
                if (t < start) continue
                if (dur > 0.0 && t >= start + dur) continue
            }
            val cs = st.copy()
            cs.cy = (0.74f - slot * 0.10f).coerceAtLeast(0.12f)
            drawOn(c, w, h, text, cs)
            slot++
        }
    }

    fun drawAll(c: Canvas, w: Int, h: Int, text: String?, st: SubStyle, e: EditState, t: Double, animate: Boolean) {
        drawBorder(c, w, h, e, t)
        drawLogo(c, w, h, e)
        drawWatermark(c, w, h, e, t, animate, st.typeface)
        if (text != null) drawOn(c, w, h, text, st)
        drawCaptions(c, w, h, st, e, t)
        drawTitle(c, w, h, e)
        drawMarquee(c, w, h, e, t)
        if (e.fxEffect == 8) drawRec(c, w, h, t)
    }

    fun render(w: Int, h: Int, text: String?, st: SubStyle, e: EditState): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawAll(Canvas(b), w, h, text, st, e, 0.0, false)
        return b
    }
}

// spans: source-video timeline (seconds). Bitmap is full frame size, so positions are baked in.
class SubOverlay(
    private val spans: List<Seg>,
    private val w: Int,
    private val h: Int,
    private val style: SubStyle,
    private val edit: EditState,
    private val timeScale: Double
) : BitmapOverlay() {
    private val animated = (edit.wmText.isNotBlank() && edit.wmMode != 0) ||
        (edit.borderStyle != 0 && edit.borderFx != 0) ||
        edit.mqText.isNotBlank() || edit.fxEffect == 8 ||
        edit.capTexts.any { it.isNotBlank() }
    private val gap: Bitmap =
        if (edit.logo != null || edit.borderStyle != 0 || edit.wmText.isNotBlank() ||
            edit.mqText.isNotBlank() || edit.fxEffect == 8 ||
            edit.titleText.isNotBlank() || edit.capTexts.any { it.isNotBlank() }) {
            SubRender.render(w, h, null, style, edit)
        } else {
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        }
    private var curIdx = -2
    private var cur: Bitmap = gap
    private val ping = arrayOfNulls<Bitmap>(2)
    private var pingIdx = 0
    private var lastT = -1L

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val t = presentationTimeUs / 1_000_000.0
        var idx = -1
        for (i in spans.indices) {
            if (t >= spans[i].start && t < spans[i].end) {
                idx = i
                break
            }
        }
        if (!animated) {
            if (idx != curIdx) {
                curIdx = idx
                cur = if (idx < 0) gap else SubRender.render(w, h, spans[idx].text, style, edit)
            }
            return cur
        }
        if (presentationTimeUs == lastT) return cur
        lastT = presentationTimeUs
        val bmp = ping[pingIdx] ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { ping[pingIdx] = it }
        pingIdx = 1 - pingIdx
        bmp.eraseColor(Color.TRANSPARENT)
        SubRender.drawAll(Canvas(bmp), w, h, if (idx < 0) null else spans[idx].text, style, edit, t * timeScale, true)
        cur = bmp
        return bmp
    }
}

class SubPreview(ctx: Context, private val style: SubStyle, private val edit: EditState) : View(ctx) {
    var frame: Bitmap? = null
        set(v) {
            val old = field
            field = v
            dirty = true
            if (old == null || v == null || old.width * v.height != v.width * old.height) requestLayout()
            invalidate()
        }
    var sample = "စာတန်း နမူနာ"
    // Preview height cap as a fraction of screen height; shrunk on setting
    // pages so the whole setting page fits below without scrolling.
    var maxHFrac = 0.28f
        set(v) {
            if (field != v) {
                field = v
                requestLayout()
                invalidate()
            }
        }
    var onDrop: (() -> Unit)? = null
    var onTargetChanged: (() -> Unit)? = null

    private var dirty = true
    private var base: Bitmap? = null
    private var blurred: Bitmap? = null
    private var dragging = false
    private val t0 = SystemClock.uptimeMillis()
    private var lastX = 0f
    private var lastY = 0f
    private val bgPaint = Paint().apply { color = Color.DKGRAY }
    private val scaleDet = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            applyScale(d.scaleFactor)
            return true
        }
    })

    fun invalidateBase() {
        dirty = true
        invalidate()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val maxW = MeasureSpec.getSize(wSpec).toFloat()
        val f = frame
        val srcAr = if (f != null && f.height > 0) f.width.toFloat() / f.height else 16f / 9f
        val ar = 1f / edit.outAspect(srcAr)
        val maxH = resources.displayMetrics.heightPixels * maxHFrac
        var w = maxW
        var h = w * ar
        if (h > maxH) {
            h = maxH
            w = h / ar
        }
        setMeasuredDimension(w.toInt(), h.toInt())
    }

    private var borderBmp: Bitmap? = null
    private var borderKey = ""

    private fun ensureBase() {
        val f = frame ?: return
        val b0 = base
        if (!dirty && b0 != null && b0.width == width && b0.height == height) return
        if (width <= 0 || height <= 0) return
        val vw = width.toFloat()
        val vh = height.toFloat()
        val srcAr = f.width.toFloat() / f.height
        val rf = edit.rectFrac(srcAr)
        val rw = rf[0] * vw
        val rh = rf[1] * vh
        val rx = (vw - rw) / 2
        val ry = (vh - rh) / 2
        val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.BLACK)
        if (edit.fitMode == 1 && (rw < vw - 1 || rh < vh - 1)) {
            val cf = edit.coverFrac(srcAr)
            val cw = cf[0] * vw
            val ch = cf[1] * vh
            val sw = maxOf(1, (vw / 24).toInt())
            val sh = maxOf(1, (vh / 24).toInt())
            val tiny = Bitmap.createScaledBitmap(f, sw, sh, true)
            val bp = Paint(Paint.FILTER_BITMAP_FLAG)
            bp.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(0.6f, 0.6f, 0.6f, 1f) })
            c.save()
            c.translate((vw - cw) / 2, (vh - ch) / 2)
            if (edit.flip) {
                c.translate(cw, 0f)
                c.scale(-1f, 1f)
            }
            c.drawBitmap(tiny, null, RectF(0f, 0f, cw, ch), bp)
            c.restore()
        }
        c.save()
        c.clipRect(rx, ry, rx + rw, ry + rh)
        c.translate(rx + rw / 2, ry + rh / 2)
        c.scale(edit.zoom, edit.zoom)
        c.translate(-edit.panX * rw, -edit.panY * rh)
        if (edit.flip) {
            c.translate(rw, 0f)
            c.scale(-1f, 1f)
        }
        c.drawBitmap(f, null, RectF(0f, 0f, rw, rh), Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()
        base = b
        // Strong preview blur matching the export shader: shrink by a
        // large factor in halving steps (one big jump aliases and leaves
        // readable text ghosts), then scale back up.
        val k = maxOf(3, (edit.blurRadius * width * 1.4f).toInt())
        val tw = maxOf(1, width / k)
        val th = maxOf(1, height / k)
        var small = b
        var sw = width
        var sh = height
        while (sw > tw * 2 && sh > th * 2) {
            sw = maxOf(tw, sw / 2)
            sh = maxOf(th, sh / 2)
            small = Bitmap.createScaledBitmap(small, sw, sh, true)
        }
        if (sw != tw || sh != th) small = Bitmap.createScaledBitmap(small, tw, th, true)
        blurred = Bitmap.createScaledBitmap(small, width, height, true)
        dirty = false
    }

    private fun drawBorderCached(canvas: Canvas) {
        if (edit.borderStyle == 0 || width <= 0) return
        if (edit.borderFx != 0) {
            SubRender.drawBorder(
                canvas, width, height, edit,
                (SystemClock.uptimeMillis() - t0) / 1000.0
            )
            return
        }
        val key = "$width,$height,${edit.borderStyle},${edit.borderSize}"
        if (key != borderKey || borderBmp == null) {
            val bb = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            SubRender.drawBorder(Canvas(bb), width, height, edit)
            borderBmp = bb
            borderKey = key
        }
        canvas.drawBitmap(borderBmp!!, 0f, 0f, null)
    }

    override fun onDraw(canvas: Canvas) {
        val vw = width.toFloat()
        val vh = height.toFloat()
        ensureBase()
        val b = base
        if (frame == null || b == null) {
            canvas.drawRect(0f, 0f, vw, vh, bgPaint)
        } else {
            val fp = Paint(Paint.FILTER_BITMAP_FLAG)
            // preview approximation for the shader effects (export uses the real shader)
            val fxIdx = when (edit.fxEffect) {
                1, 2 -> 1 // glow/HDR ~ vivid
                3 -> 3 // light ~ warm
                else -> edit.filter
            }
            fp.colorFilter = ColorMatrixColorFilter(Filters.colorMatrix(fxIdx))
            canvas.drawBitmap(b, 0f, 0f, fp)
            val bl = blurred
            if (edit.blurOn && bl != null) {
                canvas.save()
                canvas.clipRect(blurRect())
                fp.alpha = (edit.blurAlpha * 255).toInt().coerceIn(0, 255)
                canvas.drawBitmap(bl, 0f, 0f, fp)
                canvas.restore()
            }
        }
        if (edit.blurOn && edit.target == 1) {
            val r = blurRect()
            val p = Paint()
            p.style = Paint.Style.STROKE
            p.strokeWidth = 3f
            p.color = Color.WHITE
            canvas.drawRect(r, p)
            p.strokeWidth = 1f
            p.color = Color.BLACK
            canvas.drawRect(r, p)
        }
        drawBorderCached(canvas)
        SubRender.drawLogo(canvas, width, height, edit)
        val tSec = (SystemClock.uptimeMillis() - t0) / 1000.0
        val animated = edit.wmText.isNotBlank() && edit.wmMode != 0 && !dragging
        SubRender.drawWatermark(canvas, width, height, edit, tSec, animated, style.typeface)
        SubRender.drawOn(canvas, width, height, sample, style)
        SubRender.drawCaptions(canvas, width, height, style, edit, tSec, preview = true)
        SubRender.drawTitle(canvas, width, height, edit)
        SubRender.drawMarquee(canvas, width, height, edit, tSec, preview = true)
        if (edit.fxEffect == 8) SubRender.drawRec(canvas, width, height, tSec)
        if (animated || (edit.borderStyle != 0 && edit.borderFx != 0) ||
            edit.mqText.isNotBlank() || edit.fxEffect == 8
        ) postInvalidateOnAnimation()
    }

    private fun blurRect(): RectF {
        val vw = width.toFloat()
        val vh = height.toFloat()
        return RectF(
            (edit.blurCx - edit.blurW / 2) * vw,
            (edit.blurCy - edit.blurH / 2) * vh,
            (edit.blurCx + edit.blurW / 2) * vw,
            (edit.blurCy + edit.blurH / 2) * vh
        )
    }

    private fun hit(r: RectF?, x: Float, y: Float): Boolean {
        if (r == null) return false
        val m = 12f
        return x >= r.left - m && x <= r.right + m && y >= r.top - m && y <= r.bottom + m
    }

    // Touching an item selects it, so it can be moved without pressing the target buttons first.
    private fun pickTarget(x: Float, y: Float) {
        if (edit.target == 3 || width <= 0) return
        val logo = SubRender.logoBounds(width, height, edit)
        val sub = SubRender.bounds(width, height, sample, style)
        val blur = if (edit.blurOn) blurRect() else null
        val wm = SubRender.wmBounds(width, height, edit, style.typeface)
        val hits = booleanArrayOf(hit(sub, x, y), hit(blur, x, y), hit(logo, x, y), false, hit(wm, x, y))
        if (hits[edit.target]) return
        val order = intArrayOf(4, 2, 0, 1)
        for (i in order) {
            if (hits[i]) {
                edit.target = i
                onTargetChanged?.invoke()
                invalidate()
                return
            }
        }
    }

    private fun applyScale(f: Float) {
        when (edit.target) {
            0 -> style.sizeFrac = (style.sizeFrac * f).coerceIn(0.02f, 0.1f)
            1 -> {
                edit.blurW = (edit.blurW * f).coerceIn(0.05f, 1f)
                edit.blurH = (edit.blurH * f).coerceIn(0.03f, 1f)
            }
            2 -> edit.logoSize = (edit.logoSize * f).coerceIn(0.04f, 0.6f)
            4 -> edit.wmSize = (edit.wmSize * f).coerceIn(0.015f, 0.12f)
            else -> {
                edit.zoom = (edit.zoom * f).coerceIn(1f, 4f)
                edit.clampPan()
                dirty = true
            }
        }
        invalidate()
    }

    private fun drag(dx: Float, dy: Float) {
        when (edit.target) {
            0 -> {
                style.cx = (style.cx + dx).coerceIn(0f, 1f)
                style.cy = (style.cy + dy).coerceIn(0f, 1f)
            }
            1 -> {
                edit.blurCx = (edit.blurCx + dx).coerceIn(0f, 1f)
                edit.blurCy = (edit.blurCy + dy).coerceIn(0f, 1f)
            }
            2 -> {
                edit.logoCx = (edit.logoCx + dx).coerceIn(0f, 1f)
                edit.logoCy = (edit.logoCy + dy).coerceIn(0f, 1f)
            }
            4 -> {
                edit.wmX = (edit.wmX + dx).coerceIn(0f, 1f)
                edit.wmY = (edit.wmY + dy).coerceIn(0f, 1f)
            }
            else -> {
                edit.panX -= dx / edit.zoom
                edit.panY -= dy / edit.zoom
                edit.clampPan()
                dirty = true
            }
        }
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDet.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastX = e.x
                lastY = e.y
                pickTarget(e.x, e.y)
                dragging = edit.target == 4
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount == 1 && !scaleDet.isInProgress) {
                    drag((e.x - lastX) / width, (e.y - lastY) / height)
                    lastX = e.x
                    lastY = e.y
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val i = if (e.actionIndex == 0) 1 else 0
                lastX = e.getX(i)
                lastY = e.getY(i)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                dragging = false
                invalidate()
                onDrop?.invoke()
            }
        }
        return true
    }
}
