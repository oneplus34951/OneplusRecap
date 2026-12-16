package com.me.recap

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlaySettings

// ပြကွက်တစ်ခုချင်း (ရုပ်အရှင် / ပုံသေ ဖြည်းဖြည်း zoom / slow motion)
class FuPiece(
    val kind: Int,          // 0 = ရုပ်အရှင်၊ 1 = ပုံသေ (zoom in)၊ 2 = slow motion
    val srcStart: Double,   // မူရင်းဗီဒီယိုထဲက စချိန် (စက္ကန့်)
    val srcDur: Double,     // မူရင်းထဲက ယူမယ့် ကြာချိန် (kind 0,2)
    val outDur: Double,     // ထွက်လာမယ့် ဗီဒီယိုထဲ ကြာချိန်
    val frameAt: Double,    // ပုံသေ ယူမယ့်အချိန် (kind 1)
    val flip: Boolean,      // ပုံသေကို ဘယ်ညာ ပြောင်းပြန် (Flip) လုပ်မလား
    val zoomTo: Float,      // ပုံသေ zoom in အဆုံးအချိုး (1.0 = မချဲ့)
    val segEnd: Boolean     // ဒီပြကွက်ပြီးရင် fade out လုပ်မလား
)

object FairusePlan {
    const val LIVE = 3.0
    const val FREEZE_A = 4.0     // ရုပ်အရှင်ပြီး ပုံသေ zoom in
    const val FREEZE_FLIP = 4.0  // Flip လုပ်ပြီး zoom in
    const val SLOW = 4.0         // နောက်ပြကွက် slow motion (ထွက်ချိန်)
    const val FREEZE_END = 3.0   // နောက်ဆုံး ပုံသေ
    const val ZOOM = 1.35f
    const val MIN_PIECE = 0.4

    /**
     * တစ်ပတ် = ရုပ်အရှင်A(3s) → A ရဲ့ နောက်ဆုံးပုံ ဖြည်းဖြည်းzoom(4s) → A ပြန်ပြ(3s)
     *         → A ရဲ့ နောက်ဆုံးပုံ Flip+ဖြည်းဖြည်းzoom(4s) → နောက်ပြကွက်B slow motion(4s)
     *         → B ရဲ့ နောက်ဆုံးပုံ(3s) → fade out
     */
    fun build(outStarts: List<Double>, srcStarts: List<Double>, totalOut: Double, videoDur: Double): List<FuPiece> {
        val pieces = ArrayList<FuPiece>()
        val n = outStarts.size
        for (i in 0 until n) {
            val a = if (i == 0) 0.0 else outStarts[i]
            val b = if (i == n - 1) totalOut else outStarts[i + 1]
            var rem = b - a
            if (rem < 0.05) continue
            var cursor = srcStarts[i].coerceIn(0.0, maxOf(0.0, videoDur - 0.5))
            val first = pieces.size
            fun take(want: Double): Double {
                var d = minOf(want, rem)
                if (rem - d < MIN_PIECE) d = rem
                return d
            }
            while (rem > 0.02) {
                // A: ရုပ်အရှင်
                var d = take(LIVE)
                d = minOf(d, videoDur)
                if (cursor + d > videoDur) cursor = maxOf(0.0, videoDur - d)
                val aStart = cursor
                val aEnd = cursor + d
                val aFrame = maxOf(aStart, aEnd - 0.05)
                pieces.add(FuPiece(0, aStart, d, d, 0.0, false, 1f, false))
                rem -= d
                // A နောက်ဆုံးပုံ ဖြည်းဖြည်း zoom in
                if (rem > 0.02) {
                    val f = take(FREEZE_A)
                    pieces.add(FuPiece(1, 0.0, 0.0, f, aFrame, false, ZOOM, false))
                    rem -= f
                }
                // A ပြန်ပြ
                if (rem > 0.02) {
                    val r = take(LIVE)
                    val rd = minOf(r, aEnd - aStart)
                    pieces.add(FuPiece(0, aEnd - rd, rd, r, 0.0, false, 1f, false))
                    rem -= r
                }
                // A နောက်ဆုံးပုံ Flip + ဖြည်းဖြည်း zoom in
                if (rem > 0.02) {
                    val f = take(FREEZE_FLIP)
                    pieces.add(FuPiece(1, 0.0, 0.0, f, aFrame, true, ZOOM, false))
                    rem -= f
                }
                // နောက်ပြကွက် B slow motion (ထွက်ချိန် SLOW၊ မူရင်းက ထက်ဝက်)
                var bEnd = aEnd
                if (rem > 0.02) {
                    val s = take(SLOW)
                    var sd = s / 2.0
                    var bStart = aEnd
                    if (bStart + sd > videoDur) bStart = maxOf(0.0, videoDur - sd)
                    sd = minOf(sd, videoDur - bStart)
                    pieces.add(FuPiece(2, bStart, sd, sd * 2.0, 0.0, false, 1f, false))
                    rem -= sd * 2.0
                    bEnd = bStart + sd
                    // B နောက်ဆုံးပုံ (အနည်းငယ်ပဲ zoom) ပြီးရင် fade out
                    if (rem > 0.02) {
                        val e = take(FREEZE_END)
                        pieces.add(FuPiece(1, 0.0, 0.0, e, maxOf(bStart, bEnd - 0.05), false, 1.05f, true))
                        rem -= e
                    }
                }
                cursor = bEnd
            }
            if (pieces.size > first) {
                val l = pieces.removeAt(pieces.size - 1)
                pieces.add(FuPiece(l.kind, l.srcStart, l.srcDur, l.outDur, l.frameAt, l.flip, l.zoomTo, true))
            }
        }
        return pieces
    }
}

// ပုံသေအပိုင်းမှာ ဖြည်းဖြည်း zoom in (ပုံတွင်းမှာပဲ၊ logo/စာတန်းကို မထိ)
class ZoomIn(private val durUs: Long, private val to: Float) : MatrixTransformation {
    private var base = -1L
    override fun getMatrix(presentationTimeUs: Long): Matrix {
        if (base < 0) base = presentationTimeUs
        val el = presentationTimeUs - base
        val p = if (durUs <= 0) 1f else (el.toFloat() / durUs.toFloat()).coerceIn(0f, 1f)
        val s = 1f + (to - 1f) * p
        val m = Matrix()
        m.postScale(s, s)
        return m
    }
}

// voice အပိုင်းတစ်ခုချင်းရဲ့ အဆုံးမှာ အနက်ရောင်သို့ ညက်ညက်ပျောက်သွားစေသည်။
// ဒီ overlay ကို composition အဆင့်မှာ သုံးလို့ logo၊ စာတန်းတွေ မဖျော့ပါ။
class FadeOverlay(
    private val ends: List<Long>,   // fade-out ပြီးဆုံးမယ့်အချိန်များ (us)
    private val outUs: Long,
    private val inUs: Long
) : BitmapOverlay() {
    private val bmp: Bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
    override fun getBitmap(presentationTimeUs: Long): Bitmap = bmp
    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        var a = 0f
        for (e in ends) {
            if (presentationTimeUs in (e - outUs)..e) {
                a = maxOf(a, (presentationTimeUs - (e - outUs)).toFloat() / outUs.toFloat())
            } else if (inUs > 0 && presentationTimeUs in e..(e + inUs)) {
                a = maxOf(a, 1f - (presentationTimeUs - e).toFloat() / inUs.toFloat())
            }
        }
        return OverlaySettings.Builder().setAlphaScale(a.coerceIn(0f, 1f)).build()
    }
}
