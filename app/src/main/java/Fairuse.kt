package com.me.recap

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlaySettings

// ပြကွက်တစ်ခုချင်း (ဗီဒီယိုအပိုင်း / ပုံသေ / slow motion)
class FuPiece(
    val kind: Int,          // 0 = ရုပ်အရှင်၊ 1 = ပုံသေ zoom in၊ 2 = slow motion
    val srcStart: Double,   // မူရင်းဗီဒီယိုထဲက စချိန် (စက္ကန့်)
    val srcDur: Double,     // မူရင်းထဲက ယူမယ့် ကြာချိန် (kind 0,2)
    val outDur: Double,     // ထွက်လာမယ့် ဗီဒီယိုထဲ ကြာချိန်
    val frameAt: Double,    // ပုံသေ ယူမယ့်အချိန် (kind 1)
    val segEnd: Boolean     // ဒီပြကွက်က voice အပိုင်းရဲ့ နောက်ဆုံးလား
)

object FairusePlan {
    const val LIVE = 3.0
    const val FREEZE = 4.0
    const val SLOW = 3.0
    const val MIN_PIECE = 0.4

    /**
     * outStarts  = voice အပိုင်းတစ်ခုချင်းရဲ့ စချိန် (voice timeline)
     * srcStarts  = အဲဒီအပိုင်းနဲ့ ကိုက်တဲ့ မူရင်းဗီဒီယို စချိန်
     * totalOut   = voice စုစုပေါင်း ကြာချိန်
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
            while (rem > 0.02) {
                // ရုပ်အရှင်
                var d = minOf(LIVE, rem)
                if (rem - d < MIN_PIECE) d = rem
                d = minOf(d, videoDur)
                if (cursor + d > videoDur) cursor = maxOf(0.0, videoDur - d)
                val liveEnd = cursor + d
                pieces.add(FuPiece(0, cursor, d, d, 0.0, false))
                rem -= d
                val frame = maxOf(cursor, liveEnd - 0.05)
                // ပုံသေ zoom
                if (rem > 0.02) {
                    var f = minOf(FREEZE, rem)
                    if (rem - f < MIN_PIECE) f = rem
                    pieces.add(FuPiece(1, 0.0, 0.0, f, frame, false))
                    rem -= f
                }
                // slow motion (အဆုံးပိုင်းကို နှေးနှေး ပြန်ပြ)
                if (rem > 0.02) {
                    var s = minOf(SLOW, rem)
                    if (rem - s < MIN_PIECE) s = rem
                    val sd = minOf(s / 2.0, liveEnd - cursor)
                    val st = liveEnd - sd
                    pieces.add(FuPiece(2, st, sd, sd * 2.0, 0.0, false))
                    rem -= sd * 2.0
                }
                // ပုံသေ zoom အဆုံး
                if (rem > 0.02) {
                    var f = minOf(FREEZE, rem)
                    if (rem - f < MIN_PIECE) f = rem
                    pieces.add(FuPiece(1, 0.0, 0.0, f, frame, false))
                    rem -= f
                }
                cursor = liveEnd
            }
            if (pieces.size > first) {
                val l = pieces.removeAt(pieces.size - 1)
                pieces.add(FuPiece(l.kind, l.srcStart, l.srcDur, l.outDur, l.frameAt, true))
            }
        }
        return pieces
    }
}

// ပုံသေအပိုင်းမှာ ဖြည်းဖြည်း zoom in (ပုံတွင်းမှာပဲ၊ logo/စာတန်းကို မထိ)
class ZoomIn(private val durUs: Long, private val to: Float) : MatrixTransformation {
    override fun getMatrix(presentationTimeUs: Long): Matrix {
        val p = if (durUs <= 0) 1f else (presentationTimeUs.toFloat() / durUs.toFloat()).coerceIn(0f, 1f)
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
