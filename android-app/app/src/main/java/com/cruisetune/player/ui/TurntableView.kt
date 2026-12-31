package com.cruisetune.player.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.Choreographer
import android.view.View
import android.widget.FrameLayout

/** Fixed studio light, platter and pickup. Only the groove texture changes its transform. */
internal class TurntableView(context: Context, seed: Int) : FrameLayout(context), Choreographer.FrameCallback {
    private val record = Record(context)
    private val frames = Choreographer.getInstance()
    private var previousFrame = 0L
    private var phaseNanos = 0L
    private var turning = false
    private var playing = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val deck = LinearGradient(0f, 0f, SIZE, SIZE, intArrayOf(
        Color.HSVToColor(floatArrayOf(212f + (seed and 7), .44f, .52f)),
        0xFF283953.toInt(), 0xFF141E2E.toInt()
    ), null, Shader.TileMode.CLAMP)

    init {
        addView(record, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setPlaying(value: Boolean) {
        playing = value
        syncRotation()
    }

    private fun syncRotation() {
        val run = playing && isShown && windowVisibility == VISIBLE && !Design.reducedMotion(context)
        if (run == turning) return
        if (run) {
            turning = true
            frames.postFrameCallback(this)
        } else stopRotation()
    }

    private fun stopRotation() {
        turning = false
        previousFrame = 0L
        frames.removeFrameCallback(this)
    }

    // Use display timestamps: system animation speed and scrubbing must not change platter speed.
    override fun doFrame(frameTimeNanos: Long) {
        if (!turning) return
        if (previousFrame != 0L) {
            phaseNanos = (phaseNanos + (frameTimeNanos - previousFrame)) % REVOLUTION_NS
            record.rotation = 360f * phaseNanos / REVOLUTION_NS
        }
        previousFrame = frameTimeNanos
        frames.postFrameCallback(this)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncRotation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncRotation()
    }

    override fun onDetachedFromWindow() {
        stopRotation()
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val scale = width / SIZE
        canvas.save()
        canvas.scale(scale, scale)
        drawDeck(canvas)
        canvas.restore()

        super.dispatchDraw(canvas)

        canvas.save()
        canvas.scale(scale, scale)
        drawPickup(canvas)
        canvas.restore()
    }

    private fun drawDeck(c: Canvas) = with(paint) {
        color = Color.WHITE
        shader = deck
        c.drawRoundRect(0f, 0f, SIZE, SIZE, 26f, 26f, this)
        shader = null
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = 0x30C9E1FF
        c.drawRoundRect(1f, 1f, SIZE-1, SIZE-1, 25f, 25f, this)
        style = Paint.Style.FILL
        c.translate(CX, CY)
        color = Color.WHITE
        shader = shadow
        c.drawCircle(0f, 4f, 116f, this)
        shader = steel
        c.drawCircle(0f, 0f, 109f, this)
        shader = null
        color = 0xFF080B10.toInt()
        c.drawCircle(0f, 0f, 106.5f, this)
        color = Color.WHITE
        shader = vinyl
        c.drawCircle(0f, 0f, 104f, this)
        shader = null

        // Keep the concentric grooves fixed to avoid moiré as the label turns at small sizes.
        style = Paint.Style.STROKE
        strokeWidth = .85f
        for (i in 0..30) {
            color = if (i % 7 == 0) 0x34B0C5DC else 0x14B7C9DD
            c.drawCircle(0f, 0f, 43f + i * 1.95f, this)
        }
        color = 0x605B6779
        c.drawCircle(0f, 0f, 103.5f, this)
        style = Paint.Style.FILL
        color = 0xFF090C12.toInt()
        c.drawCircle(0f, 0f, 40f, this)
    }

    private fun drawPickup(c: Canvas) = with(paint) {
        c.save()
        c.translate(CX, CY)
        color = Color.WHITE
        shader = label
        c.drawCircle(0f, 0f, 37f, this)
        shader = null
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0x70FFE0B0
        c.drawCircle(0f, 0f, 36f, this)
        color = 0x408B4121
        c.drawCircle(0f, 0f, 28f, this)
        style = Paint.Style.FILL
        color = 0x70000000
        c.drawCircle(1f, 1f, 6f, this)
        color = Color.WHITE
        shader = steel
        c.drawCircle(0f, 0f, 4.8f, this)
        shader = null
        c.restore()

        c.save()
        c.translate(28f, 36f)
        color = 0x65000000
        c.drawCircle(1f, 3f, 17f, this)
        color = Color.WHITE
        shader = steel
        c.drawCircle(0f, 0f, 16f, this)
        shader = null
        color = 0xFF0B111C.toInt()
        c.drawCircle(0f, 0f, 13.5f, this)
        color = Color.WHITE
        shader = steel
        c.drawCircle(0f, 0f, 9.5f, this)
        shader = null
        style = Paint.Style.STROKE
        for (i in armWidths.indices) {
            color = armColors[i]
            strokeWidth = armWidths[i]
            c.save()
            c.translate(armOffsets[i], if (i == 0) 3f else 0f)
            c.drawPath(arm, this)
            c.restore()
        }
        style = Paint.Style.FILL
        c.translate(32f, 132f)
        c.rotate(-36f)
        color = 0x70000000
        c.drawRoundRect(-7f, -9f, 7f, 19f, 3f, 3f, this)
        color = Color.WHITE
        shader = cartridge
        c.drawRoundRect(-6f, -12f, 6f, 13f, 2.5f, 2.5f, this)
        shader = null
        color = 0xFF172130.toInt()
        c.drawRect(-4f, -5f, 4f, 10f, this)
        color = 0xFFFFA367.toInt()
        c.drawRect(-4f, 8f, 4f, 13f, this)
        c.restore()
    }

    /** Faint changes in the vinyl finish move under the fixed reflections. */
    private class Record(context: Context) : View(context) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            pivotX = w * CX / SIZE
            pivotY = h * CY / SIZE
        }

        override fun onDraw(canvas: Canvas) = with(ink) {
            canvas.scale(width / SIZE, width / SIZE)
            canvas.translate(CX, CY)
            style = Paint.Style.FILL
            color = Color.WHITE
            shader = sheen
            canvas.drawCircle(0f, 0f, 102f, this)
            shader = null
            style = Paint.Style.STROKE
            strokeWidth = 1.1f
            color = 0x32BACAE0
            for (i in 0..14) {
                val r = 43f + i * 3.9f
                canvas.drawArc(-r, -r, r, r, i * 137f, 18f + i, false, this)
            }
        }
    }

    private companion object {
        // Every layer shares this local coordinate system, including the off-centre spindle.
        const val REVOLUTION_NS = 8_000_000_000L
        const val SIZE = 256f
        const val CX = 139f
        const val CY = 128f
        val shadow = RadialGradient(0f, 0f, 116f, intArrayOf(0xBB000000.toInt(), 0x88000000.toInt(), 0),
            floatArrayOf(0f, .9f, 1f), Shader.TileMode.CLAMP)
        val steel = SweepGradient(0f, 0f, intArrayOf(
            0xFF505E71.toInt(), 0xFFAAB4C4.toInt(), 0xFF475568.toInt(), 0xFFDFE8F5.toInt(),
            0xFF6C788B.toInt(), 0xFFFFFFFF.toInt(), 0xFF505E71.toInt()), null)
        val vinyl = SweepGradient(0f, 0f, intArrayOf(
            0xFF0B0E16.toInt(), 0xFF1B2230.toInt(), 0xFF0B0E15.toInt(), 0xFF303947.toInt(),
            0xFF151A26.toInt(), 0xFF080B12.toInt(), 0xFF161B28.toInt(), 0xFF0B0F19.toInt(),
            0xFF424C5C.toInt(), 0xFF202734.toInt(), 0xFF0B0E16.toInt()
        ), floatArrayOf(0f, .105f, .25f, .394f, .447f, .51f, .617f, .765f, .873f, .902f, 1f))
        val cartridge = LinearGradient(-6f, 0f, 6f, 0f, 0xFFE2E8F1.toInt(), 0xFF697589.toInt(), Shader.TileMode.CLAMP)
        val arm = Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, 83f)
            quadTo(0f, 89f, 4f, 94f)
            lineTo(32f, 132f)
        }
        val armWidths = floatArrayOf(9f, 7f, 5f, 2.5f)
        val armColors = intArrayOf(0x50000000, 0xFF2C3646.toInt(), 0xFF9EAEC4.toInt(), 0xFFF2F5FA.toInt())
        val armOffsets = floatArrayOf(2f, 0f, -.5f, -1.5f)

        val label = LinearGradient(-20f, -30f, 20f, 30f, 0xFFFFB276.toInt(), 0xFFF17B43.toInt(), Shader.TileMode.CLAMP)
        val sheen = SweepGradient(0f, 0f, intArrayOf(
            0x00CADCF5, 0x00CADCF5, 0x1BCADCF5, 0x00CADCF5,
            0x00CADCF5, 0x2CCADCF5, 0x00CADCF5, 0x00CADCF5
        ), floatArrayOf(0f, .08f, .16f, .26f, .56f, .69f, .76f, 1f))
    }
}
