package com.cruisetune.player.ui

import android.graphics.Matrix
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.PaintDrawable
import android.graphics.drawable.ShapeDrawable

internal fun playbackSurface(radius: Float, lyrics: Boolean): Drawable {
    if (Design.highContrast || Design.reduceTransparency) return Design.surface(Design.panel, radius)

    // Relative radii keep the color behind the title stable as the available panel changes.
    fun glow(x: Float, y: Float, rx: Float, ry: Float, colors: IntArray, stops: FloatArray? = null) =
        PaintDrawable().apply {
            setCornerRadius(radius)
            shaderFactory = object : ShapeDrawable.ShaderFactory() {
                override fun resize(width: Int, height: Int): Shader {
                    val matrix = Matrix().apply {
                        setScale(rx * width.coerceAtLeast(1), ry * height.coerceAtLeast(1))
                        postTranslate(x * width, y * height)
                    }
                    return RadialGradient(0f, 0f, 1f, colors, stops, Shader.TileMode.CLAMP).apply {
                        setLocalMatrix(matrix)
                    }
                }
            }
        }

    val base = when {
        Design.light -> glow(.10f, .08f, .96f, 1.11f,
            intArrayOf(0xFFD8E4FF.toInt(), 0xFFEFF4FE.toInt(), Design.panel), floatArrayOf(0f, .56f, 1f))
        lyrics -> glow(.05f, 0f, 1f, .82f,
            intArrayOf(0xFF2D4371.toInt(), 0xFF1B2B4A.toInt(), Design.panel), floatArrayOf(0f, .55f, 1f))
        else -> glow(.20f, .06f, .78f, .86f,
            intArrayOf(0xFF2D416E.toInt(), 0xFF1A2945.toInt(), Design.panel), floatArrayOf(0f, .55f, 1f))
    }
    if (!lyrics) return base
    val warmth = if (Design.light) 0x4DFFB991 else 0x21F38164
    val overlay = glow(.9f, 0f, .6f, .64f, intArrayOf(warmth, warmth and 0x00FFFFFF))
    return LayerDrawable(arrayOf(base, overlay))
}
