package com.cruisetune.player.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.widget.AppCompatImageView
import com.cruisetune.player.ui.Design.dp

internal class QrLoginLayout(context: Context) : LinearLayout(context) {
    val frame = FrameLayout(context)
    val qr = object : AppCompatImageView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val side = minOf(context.dp(320), MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
            setMeasuredDimension(side, side)
        }
    }.apply {
        setBackgroundColor(Color.WHITE)
        scaleType = ImageView.ScaleType.FIT_CENTER
        val border = context.dp(6)
        setPadding(border, border, border, border)
    }
    val status = Design.label(context, "正在获取二维码…", 18f, Design.accent).apply {
        gravity = Gravity.CENTER
    }
    private val instructions = Design.label(context, "", 19f, Design.secondary).apply { gravity = Gravity.CENTER }
    private val options = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        addView(Design.label(context, "连接夸克网盘", 24f, bold = true).apply { gravity = Gravity.CENTER })
        addView(instructions, LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
        addView(status, LayoutParams(-1, -2).apply { topMargin = context.dp(10); bottomMargin = context.dp(8) })
    }
    init {
        val landscape = resources.configuration.screenWidthDp > BottomClearance.contentHeightDp(context)
        orientation = if (landscape) HORIZONTAL else VERTICAL
        isBaselineAligned = false
        frame.addView(qr, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        val controls = ScrollView(context).apply { isFillViewport = true; addView(options) }
        val gap = context.dp(16)
        addView(frame, if (landscape) LayoutParams(0, -1, .44f).apply { marginEnd = gap }
            else LayoutParams(-1, 0, .46f).apply { bottomMargin = gap })
        addView(controls, if (landscape) LayoutParams(0, -1, .56f) else LayoutParams(-1, 0, .54f))
    }

    fun configure(description: String, hint: String, actions: List<Pair<String, () -> Unit>>): List<TouchButton> {
        qr.contentDescription = description
        instructions.text = hint
        val buttons = actions.map { (label, click) ->
            TouchButton(context, label).apply {
                fitPanelLabel()
                setOnClickListener { click() }
            }
        }
        val columns = if (resources.configuration.screenWidthDp >= 600) 3 else 2
        buttons.chunked(columns).forEach { group ->
            val row = LinearLayout(context)
            group.forEach { row.addCell(it, (it.text.length + 1).toFloat()) }
            options.addView(row, LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
        }
        return buttons
    }
}
