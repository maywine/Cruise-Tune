package com.cruisetune.player.ui

import android.view.View
import android.widget.LinearLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import com.cruisetune.player.core.*
import com.cruisetune.player.ui.Design.dp
import kotlinx.coroutines.*

@UnstableApi
internal class StorageSettingsPanel(private val activity: MainActivity) {
    private var monitor: Job? = null
    private var clearingStream = false
    private var updateOfflineControls: (() -> Unit)? = null
    private val removingDownloads = mutableSetOf<String>()

    fun refresh() {
        updateOfflineControls?.invoke()
    }

    fun unbind() {
        monitor?.cancel()
        monitor = null
        updateOfflineControls = null
    }

    fun bind(content: LinearLayout): Unit =
        with(activity) {
            toggle(content, "自动缓存后 3 首", "prefetchNextTracks", true)
            val usage = Design.label(this, "正在读取空间占用…", 18f, Design.secondary)
            content.addView(usage)
            var streamBytes = 0L
            lateinit var clear: TouchButton
            clear =
                action(content, "清理流式缓存") {
                    if (streamBytes > 0 && !clearingStream) confirmCacheClear(clear, streamBytes)
                }
            clear.isEnabled = false
            val status =
                Design.label(this, "", 17f, Design.secondary).apply { setPadding(0, dp(8), 0, 0) }
            content.addView(status)
            val song =
                Design.label(this, "", 19f, Design.accent, true).apply {
                    setPadding(0, dp(16), 0, 0)
                }
            content.addView(song)
            val keep =
                action(content, "保留当前歌曲离线") {
                    keepCurrentOffline()
                    refresh()
                }
            val remove =
                action(content, "移除当前歌曲的离线下载", destructive = true) {
                    currentTrack()?.let { confirmOfflineRemoval(it) }
                }
            updateOfflineControls = {
                val track = currentTrack()
                val state = cacheStatus.takeIf { track != null && it.key == track.cacheKey }
                val busy =
                    track != null &&
                        (track.cacheKey == pendingOffline || track.cacheKey in removingDownloads)
                song.visibility = if (track == null) View.GONE else View.VISIBLE
                if (track != null) song.updateText("${track.title} · ${state?.text ?: "正在检查缓存"}")
                keep.visibility =
                    if (state?.offline?.canDownload == true) View.VISIBLE else View.GONE
                remove.visibility =
                    if (state?.offline?.canRemove == true) View.VISIBLE else View.GONE
                keep.isEnabled = !busy && state?.offline?.canDownload == true
                remove.isEnabled = !busy && state?.offline?.canRemove == true
                status.updateText(controller?.sessionExtras?.getString("prefetchStatus").orEmpty())
                status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
            }
            refresh()
            paragraph(content, "自动缓存使用所有网络，断网后会重试。清理流式缓存会保留离线音乐和播放进度。")
            monitor =
                lifecycleScope.launch {
                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                        while (isActive) {
                            try {
                                val (stream, limit, offline) =
                                    withContext(Dispatchers.IO) {
                                        val cache = app.media
                                        Triple(
                                            cache.stream.cacheSpace,
                                            cache.streamLimitBytes,
                                            cache.offline.cacheSpace,
                                        )
                                    }
                                streamBytes = stream
                                usage.updateText(
                                    "流式缓存  ${fileSize(stream)} / ${fileSize(limit)}\n离线下载  ${fileSize(offline)}"
                                )
                                clear.isEnabled = stream > 0 && !clearingStream
                                clear.updateText(if (clearingStream) "正在清理…" else "清理流式缓存")
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                usage.text = "暂时无法读取缓存占用"
                                clear.isEnabled = false
                            }
                            delay(1000)
                        }
                    }
                }
        }

    private fun fileSize(bytes: Long) =
        android.text.format.Formatter.formatFileSize(activity, bytes)

    private fun confirmCacheClear(button: TouchButton, bytes: Long): Unit =
        with(activity) {
            confirmAction("清理流式缓存", "预计释放 ${fileSize(bytes)}。已保留的离线音乐和播放进度不受影响。", "清理") {
                if (clearingStream) return@confirmAction
                clearingStream = true
                button.isEnabled = false
                button.text = "正在清理…"
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { app.media.clearStreaming() }
                        toast("已清理流式缓存")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast(readableError(e))
                    } finally {
                        clearingStream = false
                    }
                }
            }
        }

    private fun confirmOfflineRemoval(track: Track): Unit =
        with(activity) {
            val key = track.cacheKey
            if (
                cacheStatus.key != key || !cacheStatus.offline.canRemove || key in removingDownloads
            )
                return
            confirmLocalRemoval("移除离线下载", "移除《${track.title}》的离线下载？原文件和播放进度将保留。") {
                if (currentTrack() != track) {
                    toast("歌曲已切换，未移除离线下载")
                    return@confirmLocalRemoval
                }
                if (!removingDownloads.add(key)) return@confirmLocalRemoval
                refresh()
                lifecycleScope.launch {
                    try {
                        val exists =
                            withContext(Dispatchers.IO) {
                                app.offlineIndex.getDownload(key) != null
                            }
                        if (!exists || currentTrack() != track) {
                            toast("歌曲或下载状态已变化，未执行移除")
                            return@launch
                        }
                        app.media.removeOffline(track)
                        val done =
                            withTimeoutOrNull(10000) {
                                while (
                                    withContext(Dispatchers.IO) {
                                        app.offlineIndex.getDownload(key) != null
                                    }
                                ) delay(250)
                                true
                            }
                        toast(if (done == true) "已移除《${track.title}》的离线下载" else "移除尚未完成，请稍后检查")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast(readableError(e))
                    } finally {
                        removingDownloads.remove(key)
                        refresh()
                    }
                }
            }
        }
}
