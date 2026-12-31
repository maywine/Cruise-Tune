package com.cruisetune.player.ui

import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.isNotEmpty
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import com.cruisetune.player.R
import com.cruisetune.player.ui.Design.dp
import kotlinx.coroutines.*

@UnstableApi
internal class SettingsPanel(
    private val activity: MainActivity,
    private val openDetails: () -> Unit,
) {
    private val storage = StorageSettingsPanel(activity)
    private var settingsDialog: AlertDialog? = null

    private enum class SettingsPage(val title: String) {
        ROOT("设置"),
        PLAYBACK("播放设置"),
        STORAGE("缓存与离线"),
        CAR("车辆适配"),
        DISPLAY("显示与动效"),
        ABOUT("关于"),
    }

    private var settingsPage = SettingsPage.ROOT
    private var settingsHomeScroll = 0
    private val splitSettings
        get() =
            activity.resources.configuration.let {
                it.screenWidthDp >= 560 && it.screenWidthDp > it.screenHeightDp
            }

    private var settingsMonitor: Job? = null
    private val atRoot
        get() = splitSettings || settingsPage == SettingsPage.ROOT

    private fun backLabel() = if (atRoot) "完成" else "返回"

    fun show(scrollY: Int = 0) = showSettings(scrollY, SettingsPage.ROOT)

    fun updateStorage() = storage.refresh()

    fun save(outState: Bundle): Unit =
        with(activity) {
            settingsDialog
                ?.takeIf { it.isShowing }
                ?.let {
                    outState.putBoolean("settingsOpen", true)
                    outState.putString("settingsPage", settingsPage.name)
                    outState.putInt("settingsHomeScroll", settingsHomeScroll)
                    outState.putInt("settingsScroll", panels[it]?.scroll?.scrollY ?: 0)
                }
        }

    fun restore(savedInstanceState: Bundle?): Unit =
        with(activity) {
            if (savedInstanceState?.getBoolean("settingsOpen") == true)
                window.decorView.post {
                    settingsHomeScroll = savedInstanceState.getInt("settingsHomeScroll")
                    val page =
                        SettingsPage.entries.find {
                            it.name == savedInstanceState.getString("settingsPage")
                        }
                    showSettings(
                        savedInstanceState.getInt("settingsScroll"),
                        page ?: SettingsPage.ROOT,
                    )
                }
        }

    fun scrollPosition(): Int =
        with(activity) {
            val dialog = settingsDialog?.takeIf { it.isShowing } ?: return 0
            return panels[dialog]?.scroll?.scrollY ?: 0
        }

    fun redraw(position: Int): Unit =
        with(activity) {
            val dialog = settingsDialog?.takeIf { it.isShowing } ?: return
            val views = panels[dialog] ?: return
            views.content.removeAllViews()
            populateSettings(dialog, views.content)
            val supported = BottomClearance.available(this, BottomClearance.selected(this))
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.visibility =
                if (supported) View.GONE else View.VISIBLE
            stylePanel(dialog)
            views.scroll.post { views.scroll.scrollTo(0, position) }
        }

    private fun showSettings(scrollY: Int, page: SettingsPage): Unit =
        with(activity) {
            settingsDialog
                ?.takeIf { it.isShowing }
                ?.let {
                    return
                }
            val (dialog, content) = panel("设置", if (splitSettings) 920 else 640)
            settingsDialog = dialog
            settingsPage =
                if (splitSettings && page == SettingsPage.ROOT) SettingsPage.PLAYBACK else page
            if (!BottomClearance.available(this, BottomClearance.selected(this))) {
                dialog.setButton(AlertDialog.BUTTON_NEUTRAL, "恢复自动") { _, _ ->
                    BottomClearance.select(this, 0)
                    refreshAppearance(false)
                }
            }
            populateSettings(dialog, content)
            dialog.setOnDismissListener {
                if (settingsDialog === dialog) {
                    settingsDialog = null
                    storage.unbind()
                    settingsMonitor?.cancel()
                }
            }
            showPanel(dialog)
            val back =
                object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        if (atRoot) dialog.dismiss()
                        else changeSettingsPage(dialog, SettingsPage.ROOT)
                    }
                }
            dialog.onBackPressedDispatcher.addCallback(dialog, back)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).apply {
                text = backLabel()
                setOnClickListener { back.handleOnBackPressed() }
            }
            panels[dialog]?.scroll?.apply {
                id = R.id.settings_scroll
                post { scrollTo(0, scrollY) }
            }
        }

    private fun changeSettingsPage(dialog: AlertDialog, page: SettingsPage): Unit =
        with(activity) {
            val views = panels[dialog] ?: return
            if (settingsPage == page) return
            if (settingsPage == SettingsPage.ROOT) settingsHomeScroll = views.scroll.scrollY
            settingsPage = page
            views.content.removeAllViews()
            populateSettings(dialog, views.content)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).text = backLabel()
            views.scroll.post {
                views.scroll.scrollTo(0, if (page == SettingsPage.ROOT) settingsHomeScroll else 0)
            }
            ViewCompat.setAccessibilityPaneTitle(views.content, page.title)
        }

    private fun populateSettings(dialog: AlertDialog, content: LinearLayout): Unit =
        with(activity) {
            settingsMonitor?.cancel()
            storage.unbind()
            val views = panels.getValue(dialog)
            views.heading.text = if (splitSettings) "设置" else settingsPage.title
            views.categories.visibility = if (splitSettings) View.VISIBLE else View.GONE
            if (splitSettings || settingsPage == SettingsPage.ROOT) {
                val menu = if (splitSettings) views.navigation else content
                menu.removeAllViews()
                SettingsPage.entries
                    .filter { it != SettingsPage.ROOT }
                    .forEach { page ->
                        val button =
                            TouchButton(this, page.title).apply {
                                fitPanelLabel()
                                if (splitSettings) selectedState(page == settingsPage)
                                setOnClickListener {
                                    if (page != settingsPage) changeSettingsPage(dialog, page)
                                }
                            }
                        menu.addView(
                            button,
                            LinearLayout.LayoutParams(-1, -2).apply {
                                if (menu.isNotEmpty()) topMargin = dp(8)
                            },
                        )
                    }
            }
            when (settingsPage) {
                SettingsPage.ROOT -> Unit
                SettingsPage.PLAYBACK -> {
                    toggle(content, "启动时自动播放", "resumeOnOpen", false)
                    paragraph(content, "启动应用后，从上次歌曲和进度继续播放。")
                    paragraph(content, "熄屏时自动暂停并保存进度，亮屏后点击继续播放。")
                    if (currentTrack() != null)
                        action(content, "查看封面与歌词") {
                            dialog.dismiss()
                            openDetails()
                        }
                }
                SettingsPage.CAR -> {
                    action(content, "方向盘按键") { showSteeringSettings() }
                    val steering = paragraph(content, app.steeringStatus.value.connection)
                    action(content, "仪表媒体显示") { showDashboardSettings() }
                    val dashboard = paragraph(content, app.dashboardStatus.value.detail)
                    settingsMonitor =
                        lifecycleScope.launch {
                            repeatOnLifecycle(Lifecycle.State.STARTED) {
                                launch {
                                    app.steeringStatus.collect {
                                        steering.updateText(it.connection)
                                    }
                                }
                                launch {
                                    app.dashboardStatus.collect { dashboard.updateText(it.detail) }
                                }
                            }
                        }
                    action(content, "底部留白 · ${BottomClearance.label(this)}") {
                        showBottomClearance()
                    }
                }
                SettingsPage.STORAGE -> storage.bind(content)
                SettingsPage.DISPLAY -> {
                    toggle(content, "日间模式", "dayMode", false)
                    toggle(content, "提高对比度", "highContrast", false)
                    toggle(content, "减少动态效果", "reduceMotion", false)
                    toggle(content, "减少透明效果", "reduceTransparency", false)
                }
                SettingsPage.ABOUT -> {
                    paragraph(
                        content,
                        "Cruise Tune ${packageManager.getPackageInfo(packageName,0).versionName}",
                    )
                    action(content, "设备信息") { showDeviceInfo() }
                    action(content, "开源许可") {
                        val (licenses, body) = panel("开源许可")
                        paragraph(
                            body,
                            assets.open("third_party_notices.txt").bufferedReader().use {
                                it.readText()
                            },
                        )
                        showPanel(licenses)
                    }
                }
            }
        }

    fun showBottomClearance(): Unit =
        with(activity) {
            val (dialog, content) = panel("底部留白")
            val limited = BottomClearance.presets.any { !BottomClearance.available(this, it.first) }
            val choices = mutableListOf<Pair<Int, TouchButton>>()
            val columns =
                ((minOf(640, resources.configuration.screenWidthDp - 32) - 48 + 8) / 104).coerceIn(
                    1,
                    5,
                )
            BottomClearance.presets.chunked(columns).forEach { rowChoices ->
                val row = LinearLayout(this)
                rowChoices.forEach { (height, label) ->
                    val button =
                        TouchButton(this, label).apply {
                            fitPanelLabel()
                            if (BottomClearance.viewport(activity) >= dp(370)) minHeight = dp(76)
                            selectedState(height == BottomClearance.selected(activity))
                            isEnabled = BottomClearance.available(activity, height)
                            contentDescription =
                                if (height == 0) "自动，按系统留白" else "$label，${height} dp"
                            setOnClickListener {
                                BottomClearance.select(activity, height)
                                refreshAppearance(false)
                                choices.forEach { (value, view) ->
                                    view.selectedState(value == height)
                                }
                                stylePanel(dialog)
                                panels[dialog]?.scroll?.scrollTo(0, 0)
                            }
                        }
                    choices += height to button
                    row.addView(
                        button,
                        LinearLayout.LayoutParams(0, -2, 1f).apply {
                            if (row.childCount > 0) marginStart = dp(8)
                        },
                    )
                }
                repeat(columns - rowChoices.size) {
                    row.addView(
                        View(this),
                        LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(8) },
                    )
                }
                content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            }
            paragraph(
                content,
                if (limited) "当前窗口高度不足，部分档位不可用。选「自动」可恢复系统留白。"
                else "选择后立即保存。选「自动」按系统留白，其他档位为原车底栏预留空间。",
            )
            showPanel(dialog)
        }

    private fun showDeviceInfo(): Unit =
        with(activity) {
            val (dialog, content) = panel("设备信息")
            val decor = window.decorView
            val origin = IntArray(2).also { decor.getLocationOnScreen(it) }
            paragraph(
                content,
                "Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}\n设备：${Build.MANUFACTURER} ${Build.MODEL}\n支持架构：${Build.SUPPORTED_ABIS.joinToString()}\n64 位架构：${Build.SUPPORTED_64_BIT_ABIS.joinToString().ifBlank { "未提供" }}\n可用窗口：${resources.configuration.screenWidthDp} × ${resources.configuration.screenHeightDp} dp\n字体缩放：${resources.configuration.fontScale}\nCruise Tune ${packageManager.getPackageInfo(packageName, 0).versionName}",
            )
            paragraph(
                content,
                "应用窗口范围：(${origin[0]}, ${origin[1]}) 到 (${origin[0] + decor.width}, ${origin[1] + decor.height}) px\n底部避让：${BottomClearance.label(this)} · ${BottomClearance.selected(this)} dp",
            )
            showPanel(dialog)
        }
}
