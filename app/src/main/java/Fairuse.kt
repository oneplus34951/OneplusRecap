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
    val inv: Boolean,       // Flip setting ကို ပြောင်းပြန်လုပ်မလား (scene 3)
    val zoomTo: Float,      // ပုံသေ zoom in အဆုံးအချိုး (1.0 = မချဲ့)
    val segEnd: Boolean,    // ဒီပြကွက်ပြီးရင် fade out လုပ်မလား
    val speed: Float = 1f   // ပြသမြန်နှုန်း (narration မြန်နှုန်းနဲ့ ညှိဖို့)
)

object FairusePlan {
    const val LIVE = 3.5          // ရုပ်အရှင် ၃-၄ စက္ကန့်
    const val FREEZE_1 = 2.5      // scene 1: နောက်ဆုံးပုံ zoom in
    const val SLOW_OUT = 3.0      // scene 2: slow motion (ထွက်ချိန်)၊ မူရင်းက ထက်ဝက်
    const val FREEZE_2 = 2.5      // scene 2: နောက်ဆုံးပုံ (မချဲ့)
    const val FREEZE_3 = 2.5      // scene 3: Flip ပြီး နောက်ဆုံးပုံ zoom in
    const val ZOOM = 1.35f
    const val MIN_PIECE = 0.4

    /**
     * Scene 1: ရုပ်အရှင် → နောက်ဆုံးပုံ ဖြည်းဖြည်း zoom in → fade
     * Scene 2: နောက်ပြကွက် slow motion → နောက်ဆုံးပုံ → fade
     * Scene 3: နောက်ပြကွက် (Flip) → နောက်ဆုံးပုံ ဖြည်းဖြည်း zoom in → fade
     *
     * Narration နဲ့ scene ကိုက်အောင်: ပြကွက်အသစ်တိုင်းရဲ့ မူရင်းစချိန်ကို
     * "အရင်ပြကွက် ဆုံးတဲ့နေရာ" က မယူဘဲ narration အဲဒီအချိန်မှာ ရောက်နေတဲ့
     * မူရင်းအချိန် (anchor) က ယူတယ်။ ပုံသေ/slow motion ကြောင့် source က
     * နောက်ကျသွားတာကို ပြကွက်အသစ်စတိုင်း ပြန်ညှိပေးလို့ "သစ်ခုတ်နေတယ်"
     * လို့ ဖတ်နေချိန်မှာ သစ်ခုတ်တဲ့ scene ကိုပဲ ပြတယ်။
     * ရုပ်အရှင် ပြကွက်ကိုလည်း narration မြန်နှုန်း (rate) အတိုင်း ပြတယ်၊
     * မဟုတ်ရင် narration က မြန်ပြီး scene က နောက်ကျသွားတယ်။
     * outStarts/outEnds = voice timeline ပေါ်က segment slot အချိန်
     * (အသံဆုံးချိန် မဟုတ်၊ နောက် segment စချိန်အထိ)၊
     * srcStarts/srcEnds = မူရင်းဗီဒီယိုထဲက အဲဒီ segment ရဲ့ အချိန်။
     */
    fun build(
        outStarts: List<Double>, outEnds: List<Double>,
        srcStarts: List<Double>, srcEnds: List<Double>,
        totalOut: Double, videoDur: Double,
        freezeSec: Double = 2.5, zoomOn: Boolean = true, slowOn: Boolean = true
    ): List<FuPiece> {
        val freeze = freezeSec.coerceIn(0.5, 5.0)
        val zoom = if (zoomOn) ZOOM else 1f
        val pieces = ArrayList<FuPiece>()
        val n = outStarts.size
        for (i in 0 until n) {
            val a = if (i == 0) 0.0 else outStarts[i]
            val b = if (i == n - 1) totalOut else outStarts[i + 1]
            var rem = b - a
            if (rem < 0.05) continue
            val outDurSeg = maxOf(outEnds[i] - outStarts[i], 0.01)
            val srcDurSeg = srcEnds[i] - srcStarts[i]
            val rate = (if (srcDurSeg > 0.01) srcDurSeg / outDurSeg else 1.0).coerceIn(0.5, 3.0)
            // narration လက်ရှိရောက်နေတဲ့ မူရင်းအချိန်
            fun anchor(): Double {
                val curOut = b - rem
                val elapsed = maxOf(curOut - outStarts[i], 0.0)
                return (srcStarts[i] + elapsed * rate)
                    .coerceIn(0.0, maxOf(0.0, videoDur - 0.5))
            }
            val first = pieces.size
            fun take(want: Double): Double {
                var d = minOf(want, rem)
                if (rem - d < MIN_PIECE) d = rem
                return d
            }
            fun place(start: Double, d: Double): Double =
                if (start + d > videoDur) maxOf(0.0, videoDur - d) else start
            fun endScene() {
                if (pieces.size > first) {
                    val l = pieces.removeAt(pieces.size - 1)
                    pieces.add(FuPiece(l.kind, l.srcStart, l.srcDur, l.outDur, l.frameAt, l.inv, l.zoomTo, true, l.speed))
                }
            }
            while (rem > 0.02) {
                // ---- Scene 1 ----
                val d = take(LIVE)
                val aDur = minOf(d * rate, videoDur)
                val aS = place(anchor(), aDur)
                val aE = aS + aDur
                pieces.add(FuPiece(0, aS, aDur, d, 0.0, false, 1f, false, rate.toFloat()))
                rem -= d
                if (rem > 0.02) {
                    val f = take(freeze)
                    pieces.add(FuPiece(1, 0.0, 0.0, f, maxOf(aS, aE - 0.05), false, zoom, false))
                    rem -= f
                }
                endScene()
                if (rem <= 0.02) break
                // ---- Scene 2 (slow motion) ----
                val s = take(SLOW_OUT)
                val sd = minOf(if (slowOn) s * rate / 2.0 else s * rate, videoDur)
                val bS = place(anchor(), sd)
                val bE = bS + sd
                pieces.add(FuPiece(if (slowOn) 2 else 0, bS, sd, s, 0.0, false, 1f, false, rate.toFloat()))
                rem -= s
                if (rem > 0.02) {
                    val f = take(freeze)
                    pieces.add(FuPiece(1, 0.0, 0.0, f, maxOf(bS, bE - 0.05), false, 1f, false))
                    rem -= f
                }
                endScene()
                if (rem <= 0.02) break
                // ---- Scene 3 (Flip) ----
                val c = take(LIVE)
                val cDur = minOf(c * rate, videoDur)
                val cS = place(anchor(), cDur)
                val cE = cS + cDur
                pieces.add(FuPiece(0, cS, cDur, c, 0.0, true, 1f, false, rate.toFloat()))
                rem -= c
                if (rem > 0.02) {
                    val f = take(freeze)
                    pieces.add(FuPiece(1, 0.0, 0.0, f, maxOf(cS, cE - 0.05), true, ZOOM, false))
                    rem -= f
                }
                endScene()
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
    private val inUs: Long,
    w: Int,
    h: Int
) : BitmapOverlay() {
    // ဗီဒီယိုအရွယ်အစားအပြည့် အနက်ရောင် (သေးသေးလေးဆိုရင် မမြင်ရလို့)
    private val bmp: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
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
