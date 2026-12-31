package com.cruisetune.player.ui

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import com.cruisetune.player.R
import android.content.res.ColorStateList
import kotlin.math.min
import kotlin.math.roundToInt

object Design {
    var light = false; private set
    var highContrast = false; private set
    var reduceTransparency = false; private set

    private const val NIGHT_BACKGROUND = 0xFF0C111E.toInt()
    val background get() = if (light) 0xFFEBEFF6.toInt() else NIGHT_BACKGROUND
    val panel get() = if (light) Color.WHITE else 0xFF151E2F.toInt()
    val selectedSurface get() = if (light) 0xFFFFEDE2.toInt() else 0xFF33282B.toInt()
    val raised get() = if (light) 0xFFEAEEF6.toInt() else 0xFF222E45.toInt()
    val transport get() = if (light) Color.WHITE else 0xFF232E44.toInt()
    val divider get() = if (light) 0xFFDFE5EF.toInt() else 0xFF2A3549.toInt()
    val text get() = if (light) 0xFF13213A.toInt() else 0xFFF5F7FF.toInt()
    val secondary get() = when {
        highContrast -> text
        light -> 0xFF46546D.toInt()
        else -> 0xFFB5C1D5.toInt()
    }
    val muted get() = when {
        highContrast -> text
        light -> 0xFF52617A.toInt()
        else -> 0xFFA3B0C8.toInt()
    }
    // Text on a tinted surface needs a different orange from a solid control.
    val accent get() = if (light) 0xFFAE380F.toInt() else 0xFFFFAB79.toInt()
    val primary get() = if (light) 0xFFCF4214.toInt() else 0xFFFF9963.toInt()
    val onAccent get() = if (light) Color.WHITE else 0xFF241207.toInt()
    val danger get() = if (light) 0xFFB42318.toInt() else 0xFFFF8B80.toInt()

    val progressFill get() = when {
        !highContrast -> primary
        light -> 0xFF852603.toInt()
        else -> 0xFFFFBA8C.toInt()
    }
    val progressTrack get() = when {
        highContrast && light -> 0xFF8495AC.toInt()
        highContrast -> 0xFF5A6C88.toInt()
        light -> 0xFF74839D.toInt()
        else -> 0xFF65758F.toInt()
    }
    val progressTrackDisabled get() = if (light) 0xFFB9C4D7.toInt() else 0xFF414F66.toInt()

    fun configure(light: Boolean, contrast: Boolean, solid: Boolean) {
        this.light = light
        highContrast = contrast
        reduceTransparency = solid
    }
    fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    fun surface(color: Int, radius: Float = 24f, stroke: Int? = null, opaque: Boolean = false) = GradientDrawable().apply {
        setColor(if (opaque || reduceTransparency || highContrast) color else (color and 0x00ffffff) or (248 shl 24)); cornerRadius = radius
        if (stroke != null || highContrast) setStroke(1, stroke ?: secondary)
    }
    fun reducedMotion(context: Context): Boolean {
        return context.getSharedPreferences("preferences", Context.MODE_PRIVATE).getBoolean("reduceMotion", false) || Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    fun applySystemBars(window: Window) {
        window.statusBarColor = background
        window.navigationBarColor = if (Build.VERSION.SDK_INT >= 26) background else NIGHT_BACKGROUND
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light && Build.VERSION.SDK_INT >= 26
        }
    }
    fun styleDialog(dialog: AlertDialog, context: Context, destructive: Boolean = false, panelWidthDp: Int = 640) {
        dialog.window?.apply {
            setBackgroundDrawable(surface(panel, context.dp(28).toFloat()))
            setWindowAnimations(0)
            applySystemBars(this)
            setLayout(minOf(context.dp(panelWidthDp),context.resources.displayMetrics.widthPixels-context.dp(32)),android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.findViewById<TextView>(android.R.id.message)?.apply {
            textSize = 20f; setTextColor(Design.text); setLineSpacing(context.dp(5).toFloat(),1f)
        }
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.apply { textSize = 24f; setTextColor(Design.text) }
        for (which in listOf(AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL)) {
            dialog.getButton(which)?.apply {
                minHeight = context.dp(76); textSize = 21f
                setTextColor(if(destructive && which == AlertDialog.BUTTON_POSITIVE) danger else if(which == AlertDialog.BUTTON_NEGATIVE) Design.text else accent)
            }
        }
        BottomClearance.fitDialog(dialog, context, panelWidthDp)
    }
    fun label(context: Context, value: String, size: Float = 22f, color: Int = text, bold: Boolean = false) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = false
    }
}

/** High-frequency touch controls use immediate state feedback, without scale animations. */
class TouchButton(
    context: Context,
    label: String,
    private val emphasized: Boolean = false,
    private val destructive: Boolean = false,
    private val style: Style = Style.RAISED,
) : androidx.appcompat.widget.AppCompatTextView(context) {
    enum class Style { RAISED, TRANSPORT, PLAIN, STATUS, TAB }
    private var selection: Boolean? = null
    private var appearanceReady = false
    private val usePressedFill = emphasized && style == Style.TRANSPORT && Design.light
    init {
        text = label; textSize = 22f; includeFontPadding = false
        gravity = android.view.Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        isClickable = true; isFocusable = true; maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        val density = resources.displayMetrics.density
        minHeight = (76 * density).toInt(); minWidth = (76 * density).toInt()
        setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), (8 * density).toInt())
        appearanceReady = true; refreshAppearance()
    }
    private fun refreshAppearance() {
        if (!appearanceReady) return
        val selected = selection == true
        val fill = when {
            emphasized -> Design.primary
            style == Style.TAB -> Color.TRANSPARENT
            selected -> Design.selectedSurface
            style == Style.PLAIN || style == Style.STATUS -> Color.TRANSPARENT
            style == Style.TRANSPORT -> Design.transport
            else -> Design.raised
        }
        val density = resources.displayMetrics.density
        val outline = if (selected && style != Style.TAB) Design.accent else null
        val face = Design.surface(fill, 20 * density, outline, opaque = true)
        if (usePressedFill) {
            face.setColor(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_enabled, android.R.attr.state_pressed), intArrayOf()),
                intArrayOf(Design.accent, Design.primary)
            ))
        }
        background = if (hasFocus()) focusedBackground(face, density) else face
        if (style == Style.TAB) {
            foreground = if (selected) {
                LayerDrawable(arrayOf(Design.surface(Design.primary, 2 * density, opaque = true))).apply {
                    setLayerSize(0, (50 * density).toInt(), (4 * density).toInt())
                    setLayerGravity(0, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM)
                }
            } else null
        }
        updateFeedback()
    }
    private fun focusedBackground(face: GradientDrawable, density: Float): Drawable {
        val width = (2 * density).roundToInt()
        if (!emphasized) {
            face.setStroke(width, Design.text)
            return face
        }
        // Contrast the outer ring with the panel and the inner edge with the solid button.
        face.cornerRadius = 20 * density - width
        face.setStroke(width, Design.onAccent)
        return LayerDrawable(arrayOf(Design.surface(Design.text, 20 * density, opaque = true), face)).apply {
            setLayerInset(1, width, width, width, width)
        }
    }
    private fun updateFeedback() {
        val statusOnly = style == Style.STATUS && !isEnabled
        val ink = when {
            statusOnly -> Design.muted
            destructive -> Design.danger
            emphasized -> Design.onAccent
            style == Style.TAB -> if (selection == true) Design.text else Design.secondary
            selection == true -> Design.accent
            else -> Design.text
        }
        if (currentTextColor != ink) setTextColor(ink)
        alpha = when {
            statusOnly -> 1f
            !isEnabled -> .42f
            isPressed && !usePressedFill -> .78f
            else -> 1f
        }
    }
    fun selectedState(selected: Boolean) {
        if (selection == selected) return
        selection = selected; isSelected = selected
        ViewCompat.setStateDescription(this, if (selected) "已选中" else "未选中")
        refreshAppearance()
    }
    override fun drawableStateChanged() {
        super.drawableStateChanged()
        if (appearanceReady) updateFeedback()
    }
    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect); refreshAppearance()
    }
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
        info.isCheckable = selection != null
        info.isChecked = selection == true
    }
    override fun performClick(): Boolean = super.performClick()
}

class CalmSwitch(context: Context) : androidx.appcompat.widget.SwitchCompat(context) {
    init {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(Design.accent, Design.secondary))
        trackTintList = ColorStateList(states, intArrayOf(Design.raised, Design.raised))
    }
    override fun setChecked(checked: Boolean) {
        super.setChecked(checked)
        if (Design.reducedMotion(context)) jumpDrawablesToCurrentState()
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Design.reducedMotion(context)) jumpDrawablesToCurrentState()
    }
}

/** A centered control row whose children still receive the actual available width. */
class BoundedControlRow(context: Context, private val maximumDp: Int) : android.widget.LinearLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = min(MeasureSpec.getSize(widthMeasureSpec), (maximumDp * resources.displayMetrics.density).toInt())
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
    }
}

internal class CoverView(context: Context, private val bitmap: Bitmap) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clip = Path()
    private val rect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val radius = min(w, h) * .1f
        clip.reset()
        clip.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), radius, radius, Path.Direction.CW)
        val scale = maxOf(w.toFloat() / bitmap.width, h.toFloat() / bitmap.height)
        val bw = bitmap.width * scale
        val bh = bitmap.height * scale
        rect.set((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawBitmap(bitmap, null, rect, paint)
        canvas.restore()
    }
}

internal fun TextView.updateText(value: CharSequence) {
    if (!android.text.TextUtils.equals(text, value)) text = value
}
