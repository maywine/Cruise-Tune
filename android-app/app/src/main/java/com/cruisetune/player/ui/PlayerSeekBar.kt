package com.cruisetune.player.ui

import android.content.res.ColorStateList
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.widget.SeekBar
import com.cruisetune.player.ui.Design.dp

internal fun SeekBar.styleForPlayback() {
    fun tint(enabled: Int) = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(Design.progressTrackDisabled, enabled)
    )
    val thickness = context.dp(6)
    fun rail(color: Int) = GradientDrawable().apply {
        cornerRadius = thickness / 2f
        setColor(tint(color))
    }
    val progress = ClipDrawable(rail(Design.accent), Gravity.START, ClipDrawable.HORIZONTAL)
    progressDrawable = LayerDrawable(arrayOf(rail(Design.progressTrack), progress)).apply {
        setId(0, android.R.id.background)
        setId(1, android.R.id.progress)
        for (i in 0..1) {
            setLayerHeight(i, thickness)
            setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
        }
    }
    thumb = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setSize(context.dp(18), context.dp(18))
        setColor(tint(Design.accent))
    }
    splitTrack = false
    setPadding(context.dp(10), 0, context.dp(10), 0)
}
