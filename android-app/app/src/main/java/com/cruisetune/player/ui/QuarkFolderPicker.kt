package com.cruisetune.player.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.cruisetune.player.core.*
import com.cruisetune.player.ui.Design.dp
import java.util.ArrayDeque
import kotlinx.coroutines.*

@UnstableApi
internal fun MainActivity.showQuarkFolders(kind: SourceKind = SourceKind.QUARK) {
    val account =
        app.preferences.getString(
            if (kind == SourceKind.QUARK_OPEN) "quarkDirectAccount" else "quarkAccount",
            null,
        ) ?: return
    QuarkFolderPicker(this, kind, account).show()
}

@UnstableApi
private class QuarkFolderPicker(
    private val activity: MainActivity,
    private val kind: SourceKind,
    private val account: String,
) {
    private val dialog = activity.panel("选择夸克目录", 820, closeLabel = "", source = true).first
    private val views = activity.panels.getValue(dialog)
    private val path = Design.label(activity, "全部文件", 21f, Design.accent)
    private val note = Design.label(activity, "正在读取目录…", 19f, Design.secondary)
    private val folders = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val recursive =
        CalmSwitch(activity).apply {
            text = "包含子目录"
            textSize = 17f
            setTextColor(Design.text)
            isChecked = true
            minHeight = context.dp(56)
        }
    private val choose =
        TouchButton(activity, "使用当前目录", true).apply {
            fitPanelLabel()
            isEnabled = false
            setOnClickListener { chooseCurrent() }
        }

    private var current = RemoteEntry("0", "夸克音乐", true, 0, "")
    private val stack = ArrayDeque<RemoteEntry>()
    private var visibleFiles: List<RemoteEntry>? = null
    private val independentRoots = mutableSetOf<String>()
    private var job: Job? = null

    fun show() {
        views.content.addView(path)
        views.content.addView(
            note,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(12) },
        )
        views.content.addView(folders)
        addFooter()
        dialog.onBackPressedDispatcher.addCallback(
            dialog,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (stack.isEmpty()) dialog.dismiss() else load(stack.removeLast())
                }
            },
        )
        dialog.setOnDismissListener { job?.cancel() }
        activity.showPanel(dialog)
        load(current)
    }

    private fun addFooter() {
        val cancel =
            TouchButton(activity, "取消").apply {
                fitPanelLabel()
                setOnClickListener { dialog.dismiss() }
            }
        val footer = views.footer
        footer.visibility = View.VISIBLE
        val buttons = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        if (activity.resources.configuration.screenWidthDp >= 540) buttons.addCell(recursive, 1.35f)
        else footer.addView(recursive)
        buttons.addCell(cancel, .65f)
        buttons.addCell(choose, 1.2f)
        footer.addView(buttons)
    }

    private fun sourceFor(entry: RemoteEntry): MusicSource {
        val identity =
            if (kind == SourceKind.QUARK_OPEN)
                com.cruisetune.player.data.open.openFileIdentity(entry.id)
            else entry.id
        return MusicSource(
            stableHash(
                if (kind == SourceKind.QUARK_OPEN) "quark-open" else "quark",
                account,
                identity,
            ),
            kind,
            entry.name,
            entry.id,
            account,
            recursive.isChecked,
        )
    }

    private fun pathFor(entry: RemoteEntry) =
        org.json
            .JSONArray((stack.toList() + entry).filter { it.id != "0" }.map { it.name })
            .toString()

    private fun chooseCurrent() {
        if (job?.isActive == true) return
        job =
            activity.registerQuarkDirectory(
                dialog,
                sourceFor(current),
                pathFor(current),
                independent = current.id in independentRoots,
                initialChildren = visibleFiles,
            )
    }

    private fun load(entry: RemoteEntry, browse: Boolean = false) {
        current = entry
        choose.isEnabled = false
        path.text = (stack.map { it.name } + entry.name).joinToString(" / ")
        views.heading.updateText(if (stack.isEmpty()) "选择夸克目录" else "当前目录 · ${entry.name}")
        views.scroll.scrollTo(0, 0)
        visibleFiles = null
        note.text = "正在读取目录…"
        folders.removeAllViews()
        job?.cancel()
        if (stack.isNotEmpty()) activity.action(folders, "‹ 返回上级") { load(stack.removeLast()) }
        job =
            activity.lifecycleScope.launch {
                try {
                    if (!browse && entry.id !in independentRoots && offerExisting(entry))
                        return@launch
                    val files = activity.app.library.provider(kind, account).listChildren(entry.id)
                    ensureActive()
                    showChildren(files)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    showFailure(e)
                }
            }
    }

    private suspend fun offerExisting(entry: RemoteEntry): Boolean {
        val access = sourceFor(entry)
        val path = pathFor(entry)
        val (existing, candidates) = activity.directoryMatches(access, path)
        if (existing != null) {
            note.text = "已添加该目录。更改子目录选项后将重新扫描。"
            recursive.isChecked = existing.recursive
            choose.isEnabled = true
            activity.action(folders, "继续浏览子目录") { load(entry, browse = true) }
            return true
        }
        if (candidates.isEmpty()) return false
        note.text = "该目录可能已添加。同一账号的同一目录可直接复用曲库。"
        activity.candidateLabels(candidates).forEach { (candidate, label) ->
            activity.action(folders, "复用已有目录 · $label") {
                activity.registerQuarkDirectory(
                    dialog,
                    access,
                    path,
                    confirmedExistingId = candidate.id,
                )
            }
        }
        activity.action(folders, "不同账号或目录，继续浏览") {
            independentRoots += entry.id
            load(entry, browse = true)
        }
        return true
    }

    private fun showChildren(files: List<RemoteEntry>) {
        visibleFiles = files
        val children = files.filter { it.isDirectory }
        val audioCount = files.count { !it.isDirectory && AudioFiles.mime(it.name) != null }
        note.text = "$audioCount 首音频 · ${children.size} 个子目录"
        children
            .sortedWith { a, b -> NaturalOrder.compare(a.name, b.name) }
            .forEach { folder ->
                activity.action(folders, "${folder.name}  ›") {
                    stack.addLast(current)
                    load(folder)
                }
            }
        choose.isEnabled = true
    }

    private fun showFailure(error: Exception) {
        note.text = readableError(error)
        if (error is UserError && error.needsLogin) {
            activity.action(folders, "重新登录夸克") {
                dialog.dismiss()
                if (kind == SourceKind.QUARK_OPEN) activity.launchTokenLogin()
                else activity.launchWebLogin(account)
            }
        } else {
            activity.action(folders, "重新读取") { load(current) }
        }
    }
}

@UnstableApi
private fun MainActivity.registerQuarkDirectory(
    picker: AlertDialog,
    source: MusicSource,
    path: String,
    confirmedExistingId: String? = null,
    independent: Boolean = false,
    initialChildren: List<RemoteEntry>? = null,
): Job {
    fun submit(existing: String? = null, asIndependent: Boolean = independent) {
        closeSourcePanels()
        scanRegisteredSource {
            app.library.addAndScan(source, path, existing, asIndependent, initialChildren)
        }
    }
    return lifecycleScope.launch {
        if (confirmedExistingId != null || independent) {
            submit(confirmedExistingId)
            return@launch
        }
        val (existing, candidates) = directoryMatches(source, path)
        if (!picker.isShowing) return@launch
        if (existing != null || candidates.isEmpty()) {
            submit()
            return@launch
        }
        val (dialog, content) = panel("此目录可能已添加", closeLabel = "返回", source = true)
        paragraph(content, "若是同一夸克账号下的同一目录，请使用已有来源，曲库只保留一份，不会再次扫描。不同账号或不同目录请选择独立添加。")
        candidateLabels(candidates).forEach { (candidate, label) ->
            action(content, "使用已有：$label") {
                dialog.dismiss()
                submit(candidate.id)
            }
        }
        action(content, "不同账号或目录，独立添加") {
            dialog.dismiss()
            submit(asIndependent = true)
        }
        showPanel(dialog)
    }
}

@UnstableApi
private suspend fun MainActivity.directoryMatches(source: MusicSource, path: String) =
    withContext(Dispatchers.IO) {
        // Recheck on submission: sources can change while the user browses.
        val existing = app.database.existingSource(source)
        val candidates =
            if (existing == null) app.database.matchingSourcePaths(source, path) else emptyList()
        existing to candidates
    }

@UnstableApi
private fun MainActivity.candidateLabels(
    candidates: List<MusicSource>
): List<Pair<MusicSource, String>> {
    val labels = library.sourcePresentations().associate { it.source.id to it.description }
    return candidates.map { it to (labels[it.id] ?: it.title) }
}
