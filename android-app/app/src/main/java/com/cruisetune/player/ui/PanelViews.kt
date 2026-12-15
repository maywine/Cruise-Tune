package com.cruisetune.player.ui

import android.app.Activity
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isNotEmpty
import androidx.core.widget.TextViewCompat
import com.cruisetune.player.ui.Design.dp

internal class PanelViews(private val activity: Activity, title: String, val widthDp: Int) {
    val heading = Design.label(activity, title, 26f, bold = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
    }
    val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val scroll = ScrollView(activity).apply { addView(content) }
    val navigation = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val categories = ScrollView(activity).apply {
        addView(navigation)
        visibility = View.GONE
    }
    private val body = LinearLayout(activity).apply {
        isBaselineAligned = false
        addView(categories, LinearLayout.LayoutParams(activity.dp(180), -1))
        addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))
    }
    val footer = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(14), activity.dp(6), activity.dp(14), activity.dp(12))
        visibility = View.GONE
    }
    val layout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(body, LinearLayout.LayoutParams(-1, -2, 1f))
        addView(footer, LinearLayout.LayoutParams(-1, -2))
    }

    fun style(dialog: AlertDialog) {
        val short = BottomClearance.viewport(activity) < activity.dp(370)
        val inset = activity.dp(if (short) 12 else 20)
        val vertical = activity.dp(if (short) 4 else 10)
        heading.setTextColor(Design.text)
        heading.setPadding(inset, vertical, inset, vertical)
        val maxTitle = if (short || activity.resources.configuration.screenWidthDp < 480) 18 else 24
        heading.textSize = maxTitle.toFloat()
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(heading,14,maxTitle,1,TypedValue.COMPLEX_UNIT_SP)
        content.setPadding(inset, vertical, inset, vertical)
        navigation.setPadding(inset, vertical, 0, vertical)
        for (which in listOf(AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) dialog.getButton(which)?.apply {
            minHeight = activity.dp(if (short) 48 else 76)
            textSize = if (short) 16f else 21f
            setTextColor(Design.accent)
        }
    }
}

internal fun TouchButton.fitPanelLabel(maxSp: Int = 19) {
    minWidth = context.dp(48)
    minHeight = context.dp(56)
    maxLines = 1
    setPadding(context.dp(6),context.dp(4),context.dp(6),context.dp(4))
    TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this,12,maxSp,1,TypedValue.COMPLEX_UNIT_SP)
}

internal fun LinearLayout.addCell(button: View, weight: Float = 1f) {
    isBaselineAligned = false
    addView(button, LinearLayout.LayoutParams(0,-2,weight).apply {
        if (this@addCell.isNotEmpty()) marginStart = context.dp(8)
    })
}
