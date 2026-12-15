package com.cruisetune.player.ui

import android.provider.DocumentsContract
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import androidx.core.net.toUri
import com.cruisetune.player.core.MusicSource
import com.cruisetune.player.core.SourceKind
import com.cruisetune.player.data.LibraryState
import org.json.JSONArray

internal data class SourcePresentation(
    val source: MusicSource,
    val name: String,
    val method: String,
    val path: String,
    val count: Int
) {
    val details get() = listOf(method, "$count 首", path).filter { it.isNotBlank() }.joinToString(" · ")
    val description get() = "$name，$details"

    fun label(): CharSequence = SpannableStringBuilder(name).apply {
        append('\n')
        val start = length
        append(details)
        setSpan(RelativeSizeSpan(.8f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(Design.secondary), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

internal fun LibraryState.sourcePresentations(): List<SourcePresentation> {
    val counts = tracks.groupingBy { it.sourceId }.eachCount()
    val duplicates = sources.groupingBy { it.title }.eachCount()
    val seen = mutableMapOf<String, Int>()
    return sources.map { source ->
        val method = when (source.kind) {
            SourceKind.LOCAL -> "本地目录"
            SourceKind.QUARK -> "夸克 · 网页"
            SourceKind.QUARK_OPEN -> "夸克 · Token"
        }
        val path = if (source.kind == SourceKind.LOCAL) {
            runCatching {
                val uri = source.rootId.toUri()
                if (uri.authority == "com.android.externalstorage.documents")
                    DocumentsContract.getTreeDocumentId(uri).substringAfter(':', "").trim('/') else ""
            }.getOrDefault("")
        } else {
            sourcePaths[source.id]?.let { raw ->
                runCatching {
                    val parts = JSONArray(raw)
                    (0 until parts.length()).joinToString(" / ") { parts.getString(it) }.ifEmpty { "网盘根目录" }
                }.getOrDefault("")
            }.orEmpty()
        }
        val index = (seen[source.title] ?: 0) + 1
        seen[source.title] = index
        val name = if (duplicates.getValue(source.title) > 1) "目录 $index · ${source.title}" else source.title
        SourcePresentation(source, name, method, path, counts[source.id] ?: 0)
    }
}
