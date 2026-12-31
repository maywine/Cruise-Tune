package com.cruisetune.player.ui

import com.cruisetune.player.core.Track
import com.cruisetune.player.core.TrackSort
import com.cruisetune.player.data.JsonCodec

/** LibraryState replaces the track list on reload and shares it across scan progress updates. */
internal class TrackLists {
    private var input: List<Track>? = null
    private var source: String? = null
    private var order: TrackSort? = null
    private var sorted = emptyList<Track>()
    private var queue: List<Track>? = null

    fun library(tracks: List<Track>, sourceId: String?, sort: TrackSort): List<Track> {
        if (input !== tracks || source != sourceId || order != sort) {
            val selected = if (sourceId == null) tracks else tracks.filter { it.sourceId == sourceId }
            sorted = sort.sorted(selected)
            input = tracks
            source = sourceId
            order = sort
        }
        return sorted
    }

    fun invalidateLibrary() {
        input = null
        sorted = emptyList()
    }

    fun invalidateQueue() {
        queue = null
    }

    fun queue(count: Int, payloadAt: (Int) -> String?): List<Track> {
        queue?.let { return it }
        return (0 until count).mapNotNull { index ->
            payloadAt(index)?.let { runCatching { JsonCodec.decode(it) }.getOrNull() }
        }.also { queue = it }
    }
}
