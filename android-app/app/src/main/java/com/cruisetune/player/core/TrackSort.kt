package com.cruisetune.player.core

enum class TrackSort(val label: String) {
    PATH_ASC("目录 / 文件名升序"),
    PATH_DESC("目录 / 文件名降序"),
    TITLE_ASC("歌曲名称升序"),
    TITLE_DESC("歌曲名称降序");

    fun sorted(tracks: List<Track>): List<Track> {
        val byTitle = this == TITLE_ASC || this == TITLE_DESC
        val comparator = Comparator<Track> { a, b ->
            val titleOrder = if (byTitle) NaturalOrder.compare(a.title, b.title) else 0
            if (titleOrder != 0) return@Comparator titleOrder
            val pathOrder = NaturalOrder.compare(a.relativePath, b.relativePath)
            if (pathOrder != 0) pathOrder else a.id.compareTo(b.id)
        }
        val descending = this == PATH_DESC || this == TITLE_DESC
        return tracks.sortedWith(if (descending) Comparator { a, b -> comparator.compare(b, a) } else comparator)
    }

    fun queue(snapshot: PlaybackSnapshot, revision: Long): PlaybackSnapshot {
        val currentId = snapshot.entries.getOrNull(snapshot.index)?.track?.id
        val ordered = sorted(snapshot.entries.map { it.track }).mapIndexed { index, track -> QueueEntry(track, index) }
        return snapshot.copy(revision = revision, entries = ordered,
            index = ordered.indexOfFirst { it.track.id == currentId }.coerceAtLeast(0), shuffled = false)
    }

    companion object {
        const val PREFERENCE = "trackSort"
        const val QUEUE_PREFERENCE = "queueSort"
        fun fromPreference(value: String?): TrackSort = entries.firstOrNull { it.name == value } ?: PATH_ASC
    }
}
