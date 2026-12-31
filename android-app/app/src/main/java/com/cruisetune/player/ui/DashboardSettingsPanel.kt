package com.cruisetune.player.ui

import android.os.Build
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import com.cruisetune.player.dashboard.*
import com.cruisetune.player.playback.PlaybackService
import com.cruisetune.player.ui.Design.dp
import kotlinx.coroutines.launch

@UnstableApi
internal fun MainActivity.showDashboardSettings() {
    val settings = DashboardSettings(app.preferences)
    val (dialog, content) = panel("仪表媒体显示")
    val enabled =
        CalmSwitch(this).apply {
            text = "同步到原车仪表"
            textSize = 21f
            setTextColor(Design.text)
            minHeight = dp(84)
            contentDescription = "同步到原车仪表"
            isChecked = settings.enabled
            setOnCheckedChangeListener { _, checked -> settings.setEnabled(checked) }
        }
    content.addView(enabled, LinearLayout.LayoutParams(-1, -2))
    val status =
        Design.label(this, "", 20f, Design.secondary).apply {
            setLineSpacing(dp(5).toFloat(), 1f)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
    content.addView(
        status,
        LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(12)
            bottomMargin = dp(8)
        },
    )
    val recheck = action(content, "重新检查并发送") { command(PlaybackService.DASHBOARD_RECHECK) }
    fun diagnosticReport(): String {
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        return app.dashboardStatus.value.diagnosticReport(version, Build.VERSION.SDK_INT)
    }
    val diagnostic =
        Design.label(this, "", 20f, Design.text).apply {
            setLineSpacing(dp(5).toFloat(), 1f)
            setTextIsSelectable(true)
        }
    val details =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            paragraph(this, "可直接拍照发送。重新展开可更新诊断信息。")
            addView(
                diagnostic,
                LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(12)
                    bottomMargin = dp(8)
                },
            )
        }
    lateinit var viewDiagnostic: TouchButton
    viewDiagnostic =
        action(content, "查看诊断信息") {
            val expanded = details.visibility != View.VISIBLE
            // Keep the displayed report stable while it is being photographed or selected.
            if (expanded) diagnostic.text = diagnosticReport()
            details.visibility = if (expanded) View.VISIBLE else View.GONE
            viewDiagnostic.text = if (expanded) "收起诊断信息" else "查看诊断信息"
            ViewCompat.setStateDescription(viewDiagnostic, if (expanded) "已展开" else "已收起")
        }
    ViewCompat.setStateDescription(viewDiagnostic, "已收起")
    content.addView(details, LinearLayout.LayoutParams(-1, -2))
    action(content, "复制诊断信息") {
        val report =
            if (details.visibility == View.VISIBLE) diagnostic.text.toString()
            else diagnosticReport()
        getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Cruise Tune 仪表媒体诊断", report))
        toast("诊断已复制，可粘贴发送")
    }
    paragraph(content, "开启后向原车发送歌曲信息。发送次数仅代表本机已发送，请在仪表媒体菜单确认显示。关闭后停止同步。")
    val observe =
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.dashboardStatus.collect { value ->
                    status.updateText(
                        if (value.enabled) "${value.detail}\n本机已发送 ${value.sentCount} 次，需在仪表确认"
                        else value.detail
                    )
                    recheck.isEnabled = value.enabled && value.kind != DashboardStatusKind.CHECKING
                    enabled.contentDescription =
                        "同步到原车仪表，${if (enabled.isChecked) "已开启" else "已关闭"}"
                }
            }
        }
    dialog.setOnDismissListener { observe.cancel() }
    showPanel(dialog)
}
