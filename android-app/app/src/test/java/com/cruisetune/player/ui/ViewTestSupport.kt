package com.cruisetune.player.ui

import android.view.View
import android.view.ViewGroup

internal fun views(root: View): List<View> = buildList {
    fun visit(view: View) {
        add(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) visit(view.getChildAt(index))
        }
    }
    visit(root)
}

internal fun measureExactly(view: View, width: Int, height: Int) {
    view.measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
    )
    view.layout(0, 0, width, height)
}
