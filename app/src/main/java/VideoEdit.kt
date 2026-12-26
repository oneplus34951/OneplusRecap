package com.me.recap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

// All positions are fractions of the (final) frame, origin top-left.
class EditState {
    var zoom = 1f
    var panX = 0.5f
    var panY = 0.5f
    var flip = false
    var filter = 0
    var blurOn = false
    var blurCx = 0.5f
    var blurCy = 0.88f
    var blurW = 0.8f
    var blurH = 0.12f
    var blurAlpha = 1f
    var blurRadius = 0.055f
    var logo: Bitmap? = null
    var logoCx = 0.88f
    var logoCy = 0.1f
    var logoSize = 0.15f
    var logoAlpha = 1f
    var target = 0
    var ratio = 0
    var fitMode = 0
    var borderStyle = 0
    var borderSize = 1
    var wmText = ""
    var wmColor = Color.WHITE
    var wmSize = 0.04f
    var wmAlpha = 0.8f
    var wmX = 0.8f
    var wmY = 0.06f
    var wmMode = 0
    var wmLaneX = 2 // vertical run: 0 left, 1 centre, 2 right
    var wmLaneY = 0 // horizontal run: 0 top, 1 middle, 2 bottom
    var wmPeriod = 14f
    var wmBold = false
    var wmOutline = true
    var wmOutlineColor = Color.BLACK
    var wmBg = 0
    var wmBgAlpha = 0.6f
    // border animation: 0 static, 1 blink, 2 pulse, 3 squishing, 4 rainbow running
    var borderFx = 0
    // video effect: 0 none, 1 glow, 2 HDR, 3 light, 4 grain, 5 line, 6 noise, 7 VHS, 8 REC
    var fxEffect = 0
    // scrolling text (marquee)
    var mqText = ""
    var mqPos = 2 // 0 top, 1 middle, 2 bottom
    var mqFont = ""
    var mqTypeface: android.graphics.Typeface? = null
    var mqColor = Color.WHITE
    var mqOutlineColor = Color.BLACK
    var mqBgColor = Color.BLACK
    var mqBgAlpha = 0.5f
    var mqSpeed = 0.25f // frame widths per second
    var mqDuration = 0f // seconds to show; 0 = whole video
    var mqStart = 0f // start second in the video
    // story title overlay
    var titleText = ""
    var titleSize = 0.06f // fraction of frame width
    var titlePos = 1 // 0 top-left, 1 top-center, 2 top-right, 3 bottom-left, 4 bottom-center, 5 bottom-right
    var titleFont = ""
    var titleTypeface: android.graphics.Typeface? = null
    var titleColor = Color.WHITE
    var titleBgColor = Color.BLACK
    var titleBgAlpha = 0.5f
    // extra timed captions (စာတန်း ၁/၂/၃)
    var capTexts = arrayOf("", "", "")
    var capStarts = FloatArray(3) // start second in the video
    var capDurations = FloatArray(3) // seconds to show; 0 = always (from start)
    // source rotation metadata (0/90/180/270, clockwise to display);
    // baked into pixels on export so players that ignore rotation
    // metadata still show the video upright
    var srcRotation = 0

    fun outAspect(srcAr: Float): Float = if (ratio == 0) srcAr else RATIOS[ratio]

    // size of the video rectangle inside the output frame (fractions of output width/height)
    fun rectFrac(srcAr: Float): FloatArray {
        val o = outAspect(srcAr)
        return if (fitMode == 2) floatArrayOf(maxOf(1f, srcAr / o), maxOf(1f, o / srcAr))
        else floatArrayOf(minOf(1f, srcAr / o), minOf(1f, o / srcAr))
    }

    fun coverFrac(srcAr: Float): FloatArray {
        val o = outAspect(srcAr)
        return floatArrayOf(maxOf(1f, srcAr / o), maxOf(1f, o / srcAr))
    }

    fun outSize(inW: Int, inH: Int): IntArray {
        if (ratio == 0) return intArrayOf(inW, inH)
        val r = RATIOS[ratio]
        val longSide = minOf(1920, maxOf(inW, inH))
        val w: Int
        val h: Int
        if (r >= 1f) {
            w = longSide
            h = (longSide / r).toInt()
        } else {
            h = longSide
            w = (longSide * r).toInt()
        }
        return intArrayOf(maxOf(2, w / 2 * 2), maxOf(2, h / 2 * 2))
    }

    fun clampPan() {
        val half = 0.5f / zoom
        panX = panX.coerceIn(half, 1f - half)
        panY = panY.coerceIn(half, 1f - half)
    }

    fun needsVideoEffect() = ratio != 0 || zoom > 1.001f || flip || filter != 0 ||
        (blurOn && blurAlpha > 0f) || fxEffect in 1..7

    fun copy(): EditState {
        val e = EditState()
        e.zoom = zoom; e.panX = panX; e.panY = panY; e.flip = flip; e.filter = filter
        e.blurOn = blurOn; e.blurCx = blurCx; e.blurCy = blurCy; e.blurW = blurW; e.blurH = blurH
        e.blurAlpha = blurAlpha; e.blurRadius = blurRadius
        e.logo = logo; e.logoCx = logoCx; e.logoCy = logoCy; e.logoSize = logoSize; e.logoAlpha = logoAlpha
        e.target = target
        e.ratio = ratio; e.fitMode = fitMode; e.borderStyle = borderStyle; e.borderSize = borderSize
        e.wmText = wmText; e.wmColor = wmColor; e.wmSize = wmSize; e.wmAlpha = wmAlpha
        e.wmX = wmX; e.wmY = wmY; e.wmMode = wmMode; e.wmPeriod = wmPeriod
        e.wmLaneX = wmLaneX; e.wmLaneY = wmLaneY
        e.wmBold = wmBold; e.wmOutline = wmOutline; e.wmOutlineColor = wmOutlineColor
        e.wmBg = wmBg; e.wmBgAlpha = wmBgAlpha
        e.borderFx = borderFx; e.fxEffect = fxEffect
        e.mqText = mqText; e.mqPos = mqPos; e.mqFont = mqFont; e.mqTypeface = mqTypeface
        e.mqColor = mqColor; e.mqOutlineColor = mqOutlineColor
        e.mqBgColor = mqBgColor; e.mqBgAlpha = mqBgAlpha; e.mqSpeed = mqSpeed; e.mqDuration = mqDuration; e.mqStart = mqStart
        e.titleText = titleText; e.titleSize = titleSize; e.titlePos = titlePos
        e.titleFont = titleFont; e.titleTypeface = titleTypeface
        e.titleColor = titleColor; e.titleBgColor = titleBgColor; e.titleBgAlpha = titleBgAlpha
        e.capTexts = capTexts.copyOf(); e.capStarts = capStarts.copyOf(); e.capDurations = capDurations.copyOf()
        e.srcRotation = srcRotation
        return e
    }

    companion object {
        var en = false
        val RATIOS = floatArrayOf(0f, 16f / 9f, 9f / 16f, 1f, 4f / 3f, 4f / 5f, 2.35f, 3f / 4f)
        val RATIO_NAMES: List<String>
            get() = listOf(if (en) "Original" else "မူရင်း", "16:9", "9:16", "1:1", "4:3", "4:5", "2.35:1", "3:4")
        val FIT_NAMES: List<String>
            get() = if (en) listOf(
                "Fit inside frame (black background)",
                "Fit inside frame (blurred background)",
                "Fill the frame (crop the edges)"
            ) else listOf(
                "ဘောင်ထဲ ထည့်မယ် (နောက်ခံ အနက်)",
                "ဘောင်ထဲ ထည့်မယ် (နောက်ခံ Blur)",
                "ဘောင်ပြည့် ဖြည့်မယ် (အစွန်း ဖြတ်မယ်)"
            )
        val BORDER_NAMES: List<String>
            get() = if (en) listOf(
                "None", "White", "Red", "Blue", "Yellow", "Purple", "Green", "Gray", "Emerald", "Pink",
                "Rainbow", "Neon Pink", "Neon Cyan", "Neon Green", "Neon Purple", "Neon Yellow"
            ) else listOf(
                "မရှိ", "White (ဖြူ)", "Red (အနီ)", "Blue (အပြာ)", "Yellow (အဝါ)", "Purple (ခရမ်း)",
                "Green (အစိမ်း)", "Gray (ခဲရောင်)", "Emerald (မြ)", "Pink (ပန်းရောင်)", "Rainbow (သက်တန့်)",
                "Neon Pink", "Neon Cyan", "Neon Green", "Neon Purple", "Neon Yellow"
            )
        val BORDER_FX_NAMES: List<String>
            get() = if (en) listOf(
                "Static (normal)", "Overall blink", "Overall pulse",
                "Overall squishing", "Rainbow running (animated)"
            ) else listOf(
                "အသေ (ပုံမှန်)", "Overall blink (မှိတ်တုတ်)", "Overall pulse (ခုန်)",
                "Overall squishing (ကျုံ့/ချဲ့)", "Rainbow ပြေး (animated)"
            )
        val FX_NAMES: List<String>
            get() = listOf(
                if (en) "None" else "မရှိ", "Glow", "HDR", "Light", "Grain",
                "Line", "Noise", "VHS", "REC"
            )
        val MQ_POS_NAMES: List<String>
            get() = if (en) listOf("Top", "Middle", "Bottom")
            else listOf("အပေါ်", "အလယ်", "အောက်")
        val WM_MODE_NAMES: List<String>
            get() = if (en) listOf(
                "Static (move by hand)", "Orbit around the four corners",
                "Vertical up/down (auto)", "Horizontal left/right (auto)"
            ) else listOf(
                "နေရာတည်ငြိမ် (လက်နဲ့ ရွှေ့မယ်)", "ထောင့်လေးထောင့် လှည့်ပတ်မယ်",
                "အပေါ်/အောက် အလိုအလျောက်", "ဘယ်/ညာ အလိုအလျောက်"
            )
    }
}

object WmAnim {
    private fun tri(x: Double): Float {
        val f = (x % 1.0).toFloat()
        return if (f < 0.5f) f * 2f else (1f - f) * 2f
    }

    // returns the watermark centre (x, y) as fractions of the frame
    fun pos(e: EditState, t: Double, hw: Float, hh: Float): FloatArray {
        val minX = (hw + 0.01f).coerceAtMost(0.5f)
        val maxX = 1f - minX
        val minY = (hh + 0.01f).coerceAtMost(0.5f)
        val maxY = 1f - minY
        val period = e.wmPeriod.toDouble().coerceAtLeast(2.0)
        return when (e.wmMode) {
            1 -> {
                val w = maxX - minX
                val h = maxY - minY
                var d = ((t / period) % 1.0).toFloat() * 2f * (w + h)
                if (d < w) {
                    floatArrayOf(minX + d, minY)
                } else {
                    d -= w
                    if (d < h) {
                        floatArrayOf(maxX, minY + d)
                    } else {
                        d -= h
                        if (d < w) floatArrayOf(maxX - d, maxY) else floatArrayOf(minX, maxY - (d - w))
                    }
                }
            }
            2 -> floatArrayOf(
                when (e.wmLaneX) { 0 -> minX; 1 -> 0.5f; else -> maxX },
                minY + tri(t / period) * (maxY - minY)
            )
            3 -> floatArrayOf(
                minX + tri(t / period) * (maxX - minX),
                when (e.wmLaneY) { 0 -> minY; 1 -> 0.5f; else -> maxY }
            )
            else -> floatArrayOf(e.wmX, e.wmY)
        }
    }
}

object Filters {
    val names: List<String>
        get() = listOf(if (EditState.en) "None" else "မရှိ", "Vivid", "Cold", "Warm", "Mono", "Low Saturation")
    private val LUM = floatArrayOf(0.2126f, 0.7152f, 0.0722f)

    private fun sat(s: Float): Array<FloatArray> =
        Array(3) { r -> FloatArray(3) { c -> (if (r == c) s else 0f) + (1f - s) * LUM[c] } }

    private fun scaleRows(m: Array<FloatArray>, k: FloatArray): Array<FloatArray> =
        Array(3) { r -> FloatArray(3) { c -> m[r][c] * k[r] } }

    private fun rows(i: Int): Array<FloatArray> = when (i) {
        1 -> scaleRows(sat(1.45f), floatArrayOf(1.12f, 1.12f, 1.12f))
        2 -> scaleRows(sat(1.05f), floatArrayOf(0.92f, 1.0f, 1.12f))
        3 -> scaleRows(sat(1.05f), floatArrayOf(1.12f, 1.03f, 0.88f))
        4 -> sat(0f)
        5 -> sat(0.55f)
        else -> sat(1f)
    }

    private fun offset(i: Int): Float = if (i == 1) 0.5f * (1f - 1.12f) else 0f

    // column-major mat4 for GLSL (offset in the last column)
    fun glMatrix(i: Int): FloatArray {
        val m = rows(i)
        val o = offset(i)
        val out = FloatArray(16)
        for (c in 0..2) for (r in 0..2) out[c * 4 + r] = m[r][c]
        out[12] = o
        out[13] = o
        out[14] = o
        out[15] = 1f
        return out
    }

    fun colorMatrix(i: Int): ColorMatrix {
        val m = rows(i)
        val o = offset(i) * 255f
        return ColorMatrix(
            floatArrayOf(
                m[0][0], m[0][1], m[0][2], 0f, o,
                m[1][0], m[1][1], m[1][2], 0f, o,
                m[2][0], m[2][1], m[2][2], 0f, o,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }
}

class EditEffect(private val e: EditState) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        EditShaderProgram(useHdr, e)
}

class EditShaderProgram(useHdr: Boolean, private val e: EditState) : BaseGlShaderProgram(useHdr, 1) {

    private val program: GlProgram = try {
        GlProgram(VERTEX, FRAGMENT)
    } catch (ex: GlUtil.GlException) {
        throw VideoFrameProcessingException(ex)
    }
    private var w = 1
    private var h = 1
    private var srcAr = 1f

    init {
        program.setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        // Media3 already delivers frames upright in display orientation;
        // portrait encoding is enabled on the Transformer so the output
        // is coded upright with no rotation metadata.
        val s = e.outSize(inputWidth, inputHeight)
        w = s[0]
        h = s[1]
        srcAr = inputWidth.toFloat() / inputHeight
        return Size(w, h)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            // rect in GL texture coords (y up): x0, y0, x1, y1
            val x0 = e.blurCx - e.blurW / 2
            val x1 = e.blurCx + e.blurW / 2
            val yTop = e.blurCy - e.blurH / 2
            val yBot = e.blurCy + e.blurH / 2
            program.setFloatsUniform("uRect", floatArrayOf(x0, 1f - yBot, x1, 1f - yTop))
            program.setFloatUniform("uBlurOn", if (e.blurOn) 1f else 0f)
            program.setFloatUniform("uAlpha", e.blurAlpha)
            // Strong blur: tap spacing radius/3.5 with a 9x9 gaussian
            // (sigma ~0.6 * radius of frame width) so even large original
            // subtitles are unreadable at high strength.
            program.setFloatsUniform(
                "uStep",
                floatArrayOf(e.blurRadius / 3.5f, e.blurRadius * w / (3.5f * h))
            )
            program.setFloatsUniform("uZoom", floatArrayOf(e.zoom, e.panX, 1f - e.panY))
            program.setFloatUniform("uFlip", if (e.flip) 1f else 0f)
            program.setFloatsUniform("uFit", e.rectFrac(srcAr))
            program.setFloatsUniform("uFill", e.coverFrac(srcAr))
            program.setFloatUniform("uBg", if (e.fitMode == 1) 1f else 0f)
            program.setFloatsUniform("uCm", Filters.glMatrix(e.filter))
            program.setFloatUniform("uFx", e.fxEffect.toFloat())
            program.setFloatUniform("uTime", presentationTimeUs / 1_000_000f)
            program.setFloatsUniform("uRes", floatArrayOf(w.toFloat(), h.toFloat()))
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        } catch (ex: GlUtil.GlException) {
            throw VideoFrameProcessingException(ex)
        }
    }

    override fun release() {
        super.release()
        try {
            program.delete()
        } catch (ex: GlUtil.GlException) {
            throw VideoFrameProcessingException(ex)
        }
    }

    companion object {
        private const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexCoord;
void main() {
  gl_Position = aFramePosition;
  vTexCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""
        private const val FRAGMENT = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTexSampler;
varying vec2 vTexCoord;
uniform vec4 uRect;
uniform float uBlurOn;
uniform float uAlpha;
uniform vec2 uStep;
uniform vec3 uZoom;
uniform float uFlip;
uniform mat4 uCm;
uniform vec2 uFit;
uniform vec2 uFill;
uniform float uBg;
uniform float uFx;
uniform float uTime;
uniform vec2 uRes;

float hash12(vec2 p) {
  vec3 p3 = fract(vec3(p.xyx) * 0.1031);
  p3 += dot(p3, p3.yzx + 33.33);
  return fract((p3.x + p3.y) * p3.z);
}

vec3 sampleSrc(vec2 q) {
  vec2 p = clamp(q, 0.0, 1.0);
  if (uFlip > 0.5) { p.x = 1.0 - p.x; }
  return texture2D(uTexSampler, p).rgb;
}

vec3 bgAt(vec2 uv) {
  vec2 q = (uv - 0.5) / uFill + 0.5;
  vec3 sum = vec3(0.0);
  for (int i = -3; i <= 3; i++) {
    for (int j = -3; j <= 3; j++) {
      sum += sampleSrc(q + vec2(float(i), float(j)) * 0.03);
    }
  }
  return sum / 49.0 * 0.6;
}

vec3 fetch(vec2 uv) {
  vec2 q = (uv - 0.5) / uFit + 0.5;
  if (q.x < 0.0 || q.x > 1.0 || q.y < 0.0 || q.y > 1.0) {
    if (uBg > 0.5) { return bgAt(uv); }
    return vec3(0.0);
  }
  vec2 p = (q - 0.5) / uZoom.x + vec2(uZoom.y, uZoom.z);
  return sampleSrc(p);
}

vec3 applyFx(vec3 col, vec2 uv) {
  if (uFx < 0.5) { return col; }
  vec2 px = 1.0 / uRes;
  if (uFx < 1.5) {
    // Glow: soft bloom from a small blur, screen-blended
    vec3 blur = vec3(0.0);
    for (int i = -2; i <= 2; i++) {
      for (int j = -2; j <= 2; j++) {
        blur += fetch(uv + vec2(float(i), float(j)) * px * 3.0);
      }
    }
    blur /= 25.0;
    vec3 glow = 1.0 - (1.0 - col) * (1.0 - blur * 0.85);
    return mix(col, glow, 0.65);
  }
  if (uFx < 2.5) {
    // HDR: unsharp local contrast + saturation/contrast lift
    vec3 blur = (fetch(uv + vec2(px.x * 2.0, 0.0)) + fetch(uv - vec2(px.x * 2.0, 0.0))
      + fetch(uv + vec2(0.0, px.y * 2.0)) + fetch(uv - vec2(0.0, px.y * 2.0))) * 0.25;
    vec3 c = col + (col - blur) * 0.9;
    float lum = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = mix(vec3(lum), c, 1.35);
    c = (c - 0.5) * 1.18 + 0.5;
    return c;
  }
  if (uFx < 3.5) {
    // Light: warm light leak from the top corner, gently breathing
    float d = distance(uv, vec2(0.92, 1.05));
    float leak = smoothstep(1.15, 0.0, d);
    leak *= 0.85 + 0.15 * sin(uTime * 0.7);
    vec3 warm = vec3(1.0, 0.62, 0.28) * leak * 0.55;
    return 1.0 - (1.0 - col) * (1.0 - warm);
  }
  if (uFx < 4.5) {
    // Grain: fine monochrome film grain
    float g = hash12(uv * uRes + fract(uTime) * 371.0) - 0.5;
    return col + g * 0.16;
  }
  if (uFx < 5.5) {
    // Line: fine horizontal scan lines with a slow rolling band
    float lines = 0.82 + 0.18 * sin(uv.y * uRes.y * 3.14159);
    float band = smoothstep(0.10, 0.0, abs(fract(uv.y - uTime * 0.05) - 0.5) - 0.40);
    return col * lines + band * 0.05;
  }
  if (uFx < 6.5) {
    // Noise: coarse colour noise
    vec2 cell = floor(uv * uRes / 3.0);
    float t = floor(uTime * 24.0);
    vec3 n = vec3(
      hash12(cell + t * 17.0),
      hash12(cell + t * 29.0 + 100.0),
      hash12(cell + t * 43.0 + 200.0)) - 0.5;
    return col + n * 0.28;
  }
  // VHS: chroma shift, scanlines, tracking band, faded colours
  float shift = 0.004 + 0.002 * sin(uTime * 2.0);
  vec3 c;
  c.r = fetch(uv + vec2(shift, 0.0)).r;
  c.g = col.g;
  c.b = fetch(uv - vec2(shift, 0.0)).b;
  float lum = dot(c, vec3(0.2126, 0.7152, 0.0722));
  c = mix(vec3(lum), c, 0.72) * 1.04;
  c *= 0.90 + 0.10 * sin(uv.y * uRes.y * 3.14159);
  float track = smoothstep(0.05, 0.0, abs(fract(uv.y + uTime * 0.11) - 0.5) - 0.45);
  c += track * (hash12(uv * uRes + uTime * 91.0) - 0.3) * 0.35;
  return c;
}


void main() {
  vec3 base = fetch(vTexCoord);
  float inside = step(uRect.x, vTexCoord.x) * step(vTexCoord.x, uRect.z)
               * step(uRect.y, vTexCoord.y) * step(vTexCoord.y, uRect.w);
  float m = inside * uBlurOn * uAlpha;
  vec3 col = base;
  if (m > 0.0) {
    vec3 sum = vec3(0.0);
    float wsum = 0.0;
    for (int i = -4; i <= 4; i++) {
      for (int j = -4; j <= 4; j++) {
        float fi = float(i);
        float fj = float(j);
        float wt = exp(-(fi * fi + fj * fj) / 8.82);
        sum += wt * fetch(vTexCoord + vec2(fi, fj) * uStep);
        wsum += wt;
      }
    }
    col = mix(base, sum / wsum, m);
  }
  col = clamp((uCm * vec4(col, 1.0)).rgb, 0.0, 1.0);
  col = clamp(applyFx(col, vTexCoord), 0.0, 1.0);
  gl_FragColor = vec4(col, 1.0);
}
"""
    }
}
