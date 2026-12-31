package com.cruisetune.player.ui

import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.cruisetune.player.core.SourceKind
import com.cruisetune.player.core.readableError
import com.cruisetune.player.core.trackView
import kotlinx.coroutines.*

@UnstableApi
internal fun MainActivity.checkLookAheadCache() {
    val (dialog, content) = panel("后 3 首缓存验证")
    val result = Design.label(this, "正在读取缓存状态…", 20f)
    content.addView(result)
    showPanel(dialog)
    val work =
        lifecycleScope.launch {
            while (isActive) {
                val c = controller ?: break
                val saved = withContext(Dispatchers.IO) { app.database.restore() }
                val future =
                    com.cruisetune.player.playback.LookAheadPlan.select(
                        saved.entries.trackView { it },
                        c.currentMediaItemIndex,
                        c.repeatMode,
                        nextIndex = {
                            c.currentTimeline.getNextWindowIndex(
                                it,
                                c.repeatMode,
                                c.shuffleModeEnabled,
                            )
                        },
                    )
                result.text =
                    future
                        .mapIndexed { index, track ->
                            val bytes = app.media.stream.getCachedBytes(track.cacheKey, 0, -1)
                            "${index+1}. ${track.title}\n${app.media.status(track)} · ${bytes / 1024} KiB / ${app.media.contentLength(track).coerceAtLeast(0) / 1024} KiB"
                        }
                        .joinToString("\n\n") +
                        "\n\n" +
                        c.sessionExtras.getString("prefetchStatus", "缓存正常") +
                        "\n\n" +
                        c.sessionExtras.getString("prefetchGate", "未收到调度状态")
                delay(1000)
            }
        }
    dialog.setOnDismissListener { work.cancel() }
}

@UnstableApi
internal fun MainActivity.checkDirectAuthorization() {
    val (dialog, content) = panel("独立授权验证")
    val result = Design.label(this, "正在检查保存的账号、刷新令牌和网络读取…", 21f)
    content.addView(result)
    showPanel(dialog)
    lifecycleScope.launch {
        val lines = mutableListOf<String>()
        try {
            val report =
                withContext(Dispatchers.IO) {
                    check(packageName.endsWith(".authcheck"))
                    check(!app.preferences.contains("quarkAccount")) { "验证版已有网页登录，无法排除旧授权" }
                    lines += "旧网页登录：无"
                    val account =
                        app.preferences.getString("quarkDirectAccount", null) ?: error("请先扫码授权")
                    val before = app.openConnections.sessions.fresh(account)
                    check(
                        before.profileId == com.cruisetune.player.data.open.DirectQuarkAuth.PROFILE
                    )
                    lines += "新授权：已从加密存储读取"
                    val after =
                        app.openConnections.sessions.refreshAfterFailure(account, before.generation)
                    check(
                        after.accountId == before.accountId && after.generation > before.generation
                    )
                    lines += "令牌刷新：成功"
                    val provider = app.openConnections.provider(account)
                    provider.listChildren("0")
                    lines += "授权目录网络读取：成功"
                    val source =
                        app.database.sources().firstOrNull {
                            it.kind == SourceKind.QUARK_OPEN && it.accountId == account
                        } ?: error("请先选择新授权的音乐目录")
                    val track = app.database.tracks(source.id).firstOrNull() ?: error("音乐目录为空")
                    val request = provider.resolve(track.fileId)
                    app.streamHttp
                        .newCall(
                            okhttp3.Request.Builder()
                                .url(request.url)
                                .header("Range", "bytes=0-65535")
                                .apply { request.headers.forEach { (k, v) -> header(k, v) } }
                                .build()
                        )
                        .execute()
                        .use { response ->
                            check(response.code == 206) { "媒体分段读取返回 HTTP ${response.code}" }
                            val input = response.body?.byteStream() ?: error("媒体未返回数据")
                            var count = 0
                            val buffer = ByteArray(4096)
                            input.use {
                                while (count < 65536) {
                                    val n = it.read(buffer, 0, minOf(buffer.size, 65536 - count))
                                    if (n < 0) break
                                    count += n
                                }
                            }
                            check(count == 65536) { "媒体数据未读完整" }
                        }
                    lines += "媒体网络读取：成功（64 KiB）"
                    lines.joinToString("\n\n")
                }
            result.text = report
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            result.text = (lines + readableError(e)).joinToString("\n\n")
        }
    }
}
