package com.cruisetune.player.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.cruisetune.player.ui.Design.dp

internal class WelcomeView(context: Context) : LinearLayout(context) {
    private lateinit var cloudButton: TouchButton
    fun updateCloudLabel(label: String) {
        if (cloudButton.text != label) cloudButton.text = label
    }
    private val gap = context.dp(16)
    private val compact = resources.configuration.screenWidthDp < 720 || resources.configuration.fontScale > 1.3f
    fun configure(landscape: Boolean, cloudLabel: String, openCloud: () -> Unit, openLocal: () -> Unit) {
        orientation = if (landscape) HORIZONTAL else VERTICAL
        val cover = FrameLayout(context).apply {
            background = Design.surface(Design.panel, context.dp(24).toFloat())
            setPadding(gap, gap, gap, gap)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(ArtworkSwitcher(context).apply { show("Cruise Tune", null) },
                FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        }
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(gap, gap, gap, gap)
            addView(Design.label(context, "添加你的音乐", if (compact) 23f else 30f, bold = true).apply { gravity = Gravity.CENTER })
            if (!compact) {
                addView(Design.label(context, "选择网盘或本地目录，建立曲库", 18f, Design.secondary).apply {
                    gravity = Gravity.CENTER
                }, LayoutParams(-1, -2).apply {
                    topMargin = context.dp(8)
                    bottomMargin = gap
                })
            }
            fun source(label: String, primary: Boolean, launch: () -> Unit) {
                addView(TouchButton(context, label, primary).apply {
                    if (primary) cloudButton = this
                    textSize = if (compact) 18f else 22f
                    minHeight = context.dp(if (compact) 60 else 76)
                    setOnClickListener { launch() }
                }, LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
            }
            source(cloudLabel, true, openCloud)
            source("本地音乐目录", false, openLocal)
        }
        val options = ScrollView(context).apply {
            isFillViewport = true
            addView(content)
        }
        addView(cover, if (landscape) LayoutParams(0, -1, 1f).apply { marginEnd = gap }
            else LayoutParams(-1, 0, .8f))
        addView(options, if (landscape) LayoutParams(0, -1, 1.15f) else LayoutParams(-1, 0, 1.2f))
    }
}
