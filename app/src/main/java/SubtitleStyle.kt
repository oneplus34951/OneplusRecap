package com.me.recap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import androidx.media3.effect.BitmapOverlay

class SubStyle {
    var textColor = Color.WHITE
    var bgColor = Color.BLACK
    var bgAlpha = 178
    var sizeFrac = 0.052f
    var cx = 0.5f
    var cy = 0.85f
    var typeface: Typeface? = null

    fun copy(): SubStyle {
        val s = SubStyle()
        s.textColor = textColor
        s.bgColor = bgColor
        s.bgAlpha = bgAlpha
        s.sizeFrac = sizeFrac
        s.cx = cx
        s.cy = cy
        s.typeface = typeface
        return s
    }
}

object SubRender {
    fun drawOn(c: Canvas, w: Int, h: Int, text: String, st: SubStyle) {
        if (text.isBlank()) return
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
        if (st.bgAlpha > 0) {
            val bg = Paint(Paint.ANTI_ALIAS_FLAG)
            bg.color = st.bgColor
            bg.alpha = st.bgAlpha
            c.drawRoundRect(RectF(left, top, left + rw, top + rh), pad * 0.6f, pad * 0.6f, bg)
        }
        c.save()
        c.translate(left + rw / 2 - wrapW / 2f, top + pad)
        layout.draw(c)
        c.restore()
    }

    fun render(w: Int, h: Int, text: String, st: SubStyle): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawOn(Canvas(b), w, h, text, st)
        return b
    }
}

// spans: source-video timeline (seconds). Bitmap is full frame size, so position is baked in.
class SubOverlay(
    private val spans: List<Seg>,
    private val w: Int,
    private val h: Int,
    private val style: SubStyle
) : BitmapOverlay() {
    private val blank: Bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
    private var curIdx = -2
    private var cur: Bitmap = blank

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val t = presentationTimeUs / 1_000_000.0
        var idx = -1
        for (i in spans.indices) {
            if (t >= spans[i].start && t < spans[i].end) {
                idx = i
                break
            }
        }
        if (idx != curIdx) {
            curIdx = idx
            cur = if (idx < 0) blank else SubRender.render(w, h, spans[idx].text, style)
        }
        return cur
    }
}

class SubPreview(ctx: Context, private val style: SubStyle) : View(ctx) {
    var frame: Bitmap? = null
        set(v) {
            field = v
            requestLayout()
            invalidate()
        }
    var sample = "စာတန်း နမူနာ"
    var onDrop: (() -> Unit)? = null
    private var dx = 0f
    private var dy = 0f
    private val bgPaint = Paint().apply { color = Color.DKGRAY }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val maxW = MeasureSpec.getSize(wSpec).toFloat()
        val f = frame
        val ar = if (f != null && f.width > 0) f.height.toFloat() / f.width else 0.5625f
        val maxH = resources.displayMetrics.heightPixels * 0.55f
        var w = maxW
        var h = w * ar
        if (h > maxH) {
            h = maxH
            w = h / ar
        }
        setMeasuredDimension(w.toInt(), h.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val f = frame
        if (f != null) {
            canvas.drawBitmap(f, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), null)
        } else {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        }
        SubRender.drawOn(canvas, width, height, sample, style)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dx = style.cx - e.x / width
                dy = style.cy - e.y / height
            }
            MotionEvent.ACTION_MOVE -> {
                style.cx = (e.x / width + dx).coerceIn(0f, 1f)
                style.cy = (e.y / height + dy).coerceIn(0f, 1f)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                onDrop?.invoke()
            }
        }
        return true
    }
}
