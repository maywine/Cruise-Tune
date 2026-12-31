package com.cruisetune.player.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isNotEmpty
import androidx.media3.common.util.UnstableApi
import com.cruisetune.player.core.SourceKind
import com.cruisetune.player.playback.PlaybackService
import com.cruisetune.player.ui.Design.dp

@UnstableApi
internal fun MainActivity.showSources() {
    setDetailsExpanded(false)
    val (dialog, content) = panel("音乐来源", 860, source = true)
    val sources = library.sourcePresentations()
    val footer = panels.getValue(dialog).footer
    if (sources.isEmpty()) {
        paragraph(content, "还没有音乐目录。选择本地文件夹或连接夸克网盘。")
        action(content, "添加音乐目录", click = this::showAddSource)
        action(content, "账号管理", click = this::showAccountManagement)
    } else {
        val compact = resources.configuration.screenWidthDp < 540
        for (item in sources) {
            val source = item.source
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val select =
                TouchButton(this, item.name).apply {
                    text = item.label()
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    textSize = if (compact) 18f else 20f
                    maxLines = if (compact) 3 else 2
                    selectedState(source.id == selectedSource)
                    contentDescription = item.description
                    setOnClickListener {
                        selectSource(source.id)
                        closeSourcePanels()
                    }
                }
            row.addCell(select)
            val tools = LinearLayout(this)
            val manage =
                TouchButton(this, "管理").apply {
                    fitPanelLabel()
                    contentDescription = "管理：${item.name}"
                    setOnClickListener { showSourceManagement(item) }
                }
            val remove =
                TouchButton(this, "移除目录", destructive = true).apply {
                    fitPanelLabel(17)
                    contentDescription = "移除目录：${item.name}"
                    setOnClickListener { confirmSourceRemoval(item) }
                }
            tools.addCell(manage, .76f)
            tools.addCell(remove)
            if (!compact)
                row.addView(
                    tools,
                    LinearLayout.LayoutParams(
                            dp(if (resources.configuration.fontScale > 1.3f) 212 else 188),
                            -2,
                        )
                        .apply { marginStart = dp(8) },
                )
            content.addView(
                row,
                LinearLayout.LayoutParams(-1, -2).apply {
                    if (content.isNotEmpty()) topMargin = dp(12)
                },
            )
            if (compact)
                content.addView(
                    tools,
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) },
                )
        }
        footer.visibility = View.VISIBLE
        val buttons = LinearLayout(this)
        fun option(label: String, primary: Boolean = false, click: () -> Unit) {
            buttons.addCell(
                TouchButton(this, label, primary).apply {
                    fitPanelLabel()
                    setOnClickListener { click() }
                }
            )
        }
        option("全部音乐") {
            closeSourcePanels()
            showAllMusic()
        }
        option(if (compact) "添加目录" else "添加音乐目录", true, this::showAddSource)
        option("账号管理", click = this::showAccountManagement)
        footer.addView(buttons)
    }
    if (packageName.endsWith(".authcheck") && app.preferences.contains("quarkDirectAccount")) {
        section(content, "验证工具")
        action(content, "检查新授权") {
            closeSourcePanels()
            checkDirectAuthorization()
        }
        action(content, "检查后3首缓存") {
            closeSourcePanels()
            checkLookAheadCache()
        }
    }
    showPanel(dialog)
}

@UnstableApi
private fun MainActivity.showSourceManagement(item: SourcePresentation) {
    val (dialog, content) = panel("目录管理", closeLabel = "返回", source = true)
    section(content, item.name)
    paragraph(content, item.details)
    action(content, "刷新音乐目录") {
        closeSourcePanels()
        refreshSource(item.source)
    }
    action(content, "移除音乐目录", destructive = true) { confirmSourceRemoval(item) }
    showPanel(dialog)
}

@UnstableApi
private fun MainActivity.confirmSourceRemoval(item: SourcePresentation) {
    val source = item.source
    val impact = "移除此目录的本机曲库、队列条目和离线缓存。原始音乐文件和其他目录不受影响。"
    confirmLocalRemoval("移除 ${item.name}", "${item.details}\n$impact") {
        if (controller == null) {
            toast("播放器正在连接，请稍后重试")
            return@confirmLocalRemoval
        }
        closeSourcePanels()
        clearSelectedSource(source.id)
        command(PlaybackService.REMOVE_SOURCE, Bundle().apply { putString("sourceId", source.id) })
    }
}

@UnstableApi
internal fun MainActivity.cloudActionLabel() =
    if (app.preferences.contains("quarkAccount")) "夸克网盘目录" else "连接夸克网盘"

@UnstableApi
internal fun MainActivity.openCloudSource() {
    if (app.preferences.contains("quarkAccount")) showQuarkFolders() else launchWebLogin(null)
}

@UnstableApi
internal fun MainActivity.showAddSource() {
    val (dialog, content) = panel("添加音乐目录", closeLabel = "返回", source = true)
    action(content, cloudActionLabel()) { openCloudSource() }
    action(content, "本地音乐目录") { chooseLocalDirectory() }
    showPanel(dialog)
}

@UnstableApi
internal fun MainActivity.showAccountManagement() {
    val (dialog, content) = panel("账号管理", closeLabel = "返回", source = true)
    val webConnected = app.preferences.contains("quarkAccount")
    val tokenAccount = app.preferences.getString("quarkDirectAccount", null)
    val supported = app.openConnections.directConfigured
    paragraph(
        content,
        if (webConnected) "网页登录已连接，选择音乐目录时会复用已保存的登录状态。" else "默认使用网页扫码登录，连接后即可选择音乐目录。",
    )
    if (webConnected) action(content, "夸克网盘目录") { showQuarkFolders() }
    action(content, if (webConnected) "重新扫码登录" else "扫码登录夸克") {
        launchWebLogin(app.preferences.getString("quarkAccount", null))
    }
    section(content, "其他登录方式")
    if (tokenAccount != null && supported)
        action(content, "Token 授权目录") { showQuarkFolders(SourceKind.QUARK_OPEN) }
    action(content, if (tokenAccount != null) "重新 Token 授权" else "使用 Token 授权") {
            launchTokenLogin()
        }
        .isEnabled = supported
    if (!supported) paragraph(content, "本安装包未配置 Token 授权，请使用上方的网页扫码登录。")
    tokenAccount?.let { account ->
        action(content, "移除 Token 授权与目录", destructive = true) {
            confirmLocalRemoval("移除本机 Token 授权", "清除本机 Token 凭证、对应音乐目录、队列条目和离线缓存。网页登录和网盘文件不受影响。") {
                if (controller == null) {
                    toast("播放器正在连接，请稍后重试")
                    return@confirmLocalRemoval
                }
                closeSourcePanels()
                clearSelectedSource()
                command(
                    PlaybackService.DISCONNECT_TOKEN,
                    Bundle().apply { putString("accountId", account) },
                )
            }
        }
    }
    showPanel(dialog)
}
