package com.cruisetune.player.playback

import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.cruisetune.player.core.QueueEntry

@UnstableApi
internal object PlaybackOperations {
    fun retry(player: Player) {
        if (player.mediaItemCount == 0) return
        val index = player.currentMediaItemIndex
        val position = if (player.playbackState == Player.STATE_ENDED) 0 else player.currentPosition.coerceAtLeast(0)
        // prepare() is a no-op in READY/BUFFERING. Stop the old load before preparing it again.
        player.stop()
        player.seekTo(index, position)
        player.prepare()
        player.play()
    }

    fun reorder(player: Player, ordered: List<QueueEntry>) {
        // Moving existing items preserves the active decoder, buffer and position.
        if (ordered.isEmpty()) return
        val positions = QueuePositions(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
        ordered.forEachIndexed { target, entry ->
            val from = target + positions.take(entry.track.id)
            if (from != target) player.moveMediaItem(from, target)
        }
    }
}

/**
 * Every move extends the finished prefix by one. The remaining suffix stays in its
 * original relative order, even when a media ID occurs more than once.
 */
internal class QueuePositions(size: Int, idAt: (Int) -> String) {
    private val first = HashMap<String, Int>(size)
    private val nextSame = IntArray(size)

    // Fenwick tree of remaining items. Initially every original position contributes one.
    private val counts = IntArray(size + 1) { it and -it }

    init {
        for (index in size - 1 downTo 0) {
            nextSame[index] = first.put(idAt(index), index) ?: -1
        }
    }

    /** Returns the zero-based rank in the unplaced suffix, then consumes that occurrence. */
    fun take(id: String): Int {
        val original = first.remove(id) ?: throw NoSuchElementException("Queue item is missing")
        val next = nextSame[original]
        if (next >= 0) first[id] = next

        var before = 0
        var index = original
        while (index > 0) {
            before += counts[index]
            index -= index and -index
        }
        index = original + 1
        while (index < counts.size) {
            counts[index]--
            index += index and -index
        }
        return before
    }
}
