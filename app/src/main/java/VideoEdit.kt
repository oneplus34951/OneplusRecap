package com.me.recap

import android.content.Context
import android.graphics.Bitmap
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
    var blurRadius = 0.03f
    var logo: Bitmap? = null
    var logoCx = 0.88f
    var logoCy = 0.1f
    var logoSize = 0.15f
    var logoAlpha = 1f
    var target = 0

    fun clampPan() {
        val half = 0.5f / zoom
        panX = panX.coerceIn(half, 1f - half)
        panY = panY.coerceIn(half, 1f - half)
    }

    fun needsVideoEffect() = zoom > 1.001f || flip || filter != 0 || (blurOn && blurAlpha > 0f)

    fun copy(): EditState {
        val e = EditState()
        e.zoom = zoom; e.panX = panX; e.panY = panY; e.flip = flip; e.filter = filter
        e.blurOn = blurOn; e.blurCx = blurCx; e.blurCy = blurCy; e.blurW = blurW; e.blurH = blurH
        e.blurAlpha = blurAlpha; e.blurRadius = blurRadius
        e.logo = logo; e.logoCx = logoCx; e.logoCy = logoCy; e.logoSize = logoSize; e.logoAlpha = logoAlpha
        e.target = target
        return e
    }
}

object Filters {
    val names = listOf("မရှိ", "Vivid", "Cold", "Warm", "Mono", "Low Saturation")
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

    init {
        program.setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        w = inputWidth
        h = inputHeight
        return Size(inputWidth, inputHeight)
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
            program.setFloatsUniform(
                "uStep",
                floatArrayOf(e.blurRadius / 5f, e.blurRadius * w / (5f * h))
            )
            program.setFloatsUniform("uZoom", floatArrayOf(e.zoom, e.panX, 1f - e.panY))
            program.setFloatUniform("uFlip", if (e.flip) 1f else 0f)
            program.setFloatsUniform("uCm", Filters.glMatrix(e.filter))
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

vec3 fetch(vec2 uv) {
  vec2 p = (uv - 0.5) / uZoom.x + vec2(uZoom.y, uZoom.z);
  if (uFlip > 0.5) { p.x = 1.0 - p.x; }
  return texture2D(uTexSampler, clamp(p, 0.0, 1.0)).rgb;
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
    for (int i = -5; i <= 5; i++) {
      for (int j = -5; j <= 5; j++) {
        float fi = float(i);
        float fj = float(j);
        float wt = exp(-(fi * fi + fj * fj) / 12.5);
        sum += wt * fetch(vTexCoord + vec2(fi, fj) * uStep);
        wsum += wt;
      }
    }
    col = mix(base, sum / wsum, m);
  }
  col = clamp((uCm * vec4(col, 1.0)).rgb, 0.0, 1.0);
  gl_FragColor = vec4(col, 1.0);
}
"""
    }
}
