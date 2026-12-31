package com.cruisetune.player.ui

import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import com.cruisetune.player.steering.*
import com.cruisetune.player.ui.Design.dp
import kotlinx.coroutines.launch

@UnstableApi
internal fun MainActivity.showSteeringSettings() {
    val settings = SteeringSettings(app.preferences)
    val (dialog, content) = panel("方向盘按键", 840)
    val enabled = toggle(content, "启用 OneOS 车机适配", SteeringSettings.ENABLED, false)
    val connection = Design.label(this, "", 18f, Design.secondary)
    content.addView(connection)
    val mappings = addSteeringMappings(content, settings)
    val diagnostics =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
    lateinit var diagnosticToggle: TouchButton
    diagnosticToggle =
        action(content, "诊断与连接") {
            val expanded = diagnostics.visibility != View.VISIBLE
            diagnostics.visibility = if (expanded) View.VISIBLE else View.GONE
            diagnosticToggle.text = if (expanded) "收起诊断与连接" else "诊断与连接"
            ViewCompat.setStateDescription(diagnosticToggle, if (expanded) "已展开" else "已收起")
            if (expanded)
                panels[dialog]?.scroll?.post {
                    panels[dialog]?.scroll?.scrollTo(0, diagnosticToggle.top)
                }
        }
    content.addView(diagnostics)
    val detect = toggle(diagnostics, "诊断模式（不执行映射）", SteeringSettings.DETECT_ONLY, false)
    val status = Design.label(this, "", 18f, Design.secondary)
    diagnostics.addView(status)
    val reconnect =
        action(diagnostics, "重新连接车机按键") {
            if (settings.enabled)
                app.preferences
                    .edit()
                    .putLong(SteeringSettings.RECONNECT, android.os.SystemClock.elapsedRealtime())
                    .apply()
        }
    action(diagnostics, "复制诊断信息") {
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        val report =
            "车机适配：${settings.enabled}；诊断模式：${settings.detectOnly}\n" +
                app.steeringStatus.value.diagnosticReport(version, Build.VERSION.SDK_INT)
        getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Cruise Tune 按键诊断", report))
        toast("诊断已复制，可粘贴发送")
    }
    paragraph(diagnostics, "诊断模式仅记录按键，不执行映射。仅在原车媒体菜单中执行映射，单击等待 350 毫秒识别双击。")
    action(content, "恢复默认按键动作", destructive = true) {
        confirmAction("恢复默认按键动作", "将重置三个按键的单击、双击和长按动作。", "恢复默认") {
            settings.resetMappings()
            mappings.forEach { it() }
            toast("已恢复默认按键动作")
        }
    }
    paragraph(content, "请停车后配置。标准媒体键通常无需适配。")
    fun refreshStatus() {
        reconnect.isEnabled = enabled.isChecked
        detect.isEnabled = enabled.isChecked
        connection.text =
            if (enabled.isChecked && detect.isChecked) "诊断模式 · 不执行映射"
            else app.steeringStatus.value.connection
    }
    enabled.setOnClickListener { refreshStatus() }
    detect.setOnClickListener { refreshStatus() }
    val observe =
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.steeringStatus.collect { value ->
                    refreshStatus()
                    status.text =
                        listOf(
                                value.detail,
                                value.menu,
                                value.lastEvent,
                                "系统媒体键：${value.standardEvents} 次",
                                value.lastAction,
                            )
                            .filter { it.isNotBlank() }
                            .joinToString("\n")
                }
            }
        }
    dialog.setOnDismissListener { observe.cancel() }
    showPanel(dialog)
}

@UnstableApi
private fun MainActivity.addSteeringMappings(
    content: LinearLayout,
    settings: SteeringSettings,
): List<() -> Unit> {
    val wide = resources.configuration.screenWidthDp >= 560
    fun row() =
        LinearLayout(this).also {
            content.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
    fun cellTitle(value: String) =
        Design.label(this, value, 17f, Design.secondary).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this,
                12,
                18,
                1,
                TypedValue.COMPLEX_UNIT_SP,
            )
        }
    val header = row()
    if (wide) header.addCell(cellTitle("按键"), .78f)
    SteeringGesture.entries.forEach { header.addCell(cellTitle(it.label)) }
    val mappings = mutableListOf<() -> Unit>()
    for (key in SteeringKey.entries) {
        if (!wide) section(content, key.label)
        val cells = row().apply { gravity = Gravity.CENTER_VERTICAL }
        if (wide) cells.addCell(cellTitle(key.label), .78f)
        for (gesture in SteeringGesture.entries) {
            val button =
                TouchButton(this, "").apply {
                    fitPanelLabel()
                    if (!wide) {
                        minHeight = dp(76)
                        maxLines = 2
                    }
                }
            fun update() {
                val action = settings.action(key, gesture)
                button.text =
                    when {
                        action != SteeringAction.TOGGLE -> action.label
                        wide -> "播放/暂停"
                        else -> "播放\n暂停"
                    }
                button.contentDescription = "${key.label}，${gesture.label}，${action.label}"
            }
            mappings += ::update
            update()
            button.setOnClickListener {
                val (choose, choices) = panel("${key.label} · ${gesture.label}", closeLabel = "取消")
                for (option in SteeringAction.entries) {
                    action(choices, option.label) {
                            settings.setAction(key, gesture, option)
                            update()
                            choose.dismiss()
                        }
                        .selectedState(settings.action(key, gesture) == option)
                }
                showPanel(choose)
            }
            cells.addCell(button)
        }
    }
    return mappings
}
