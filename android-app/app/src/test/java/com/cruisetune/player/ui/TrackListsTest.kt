package com.cruisetune.player.ui

import com.cruisetune.player.core.Track
import com.cruisetune.player.core.TrackSort
import com.cruisetune.player.data.JsonCodec
import org.junit.Assert.*
import org.junit.Test

class TrackListsTest {
    private val lists = TrackLists()
    private val first = Track("1", "a", "file1", "Track 2")
    private val second = Track("2", "b", "file2", "Track 10")

    @Test fun queueDecodingFollowsTimelineChangesIncludingSameLengthReorders() {
        val tracks = listOf(second, first)
        val before = lists.queue(2) { JsonCodec.encode(tracks[it]) }
        assertEquals(tracks, before)
        assertSame(before, lists.queue(2) { error("Playback updates must reuse the decoded queue") })
        lists.invalidateQueue()
        assertEquals(tracks.reversed(), lists.queue(2) { JsonCodec.encode(tracks[1 - it]) })
        lists.invalidateQueue()
        assertTrue(lists.queue(2) { if (it == 0) null else "malformed" }.isEmpty())
    }

    @Test fun sortingIsReusedOnlyForTheSameSnapshotFilterAndOrder() {
        val tracks = listOf(second, first)
        val before = lists.library(tracks, null, TrackSort.PATH_ASC)
        assertEquals(listOf(first, second), before)
        assertSame(before, lists.library(tracks, null, TrackSort.PATH_ASC))
        assertEquals(tracks, lists.library(tracks, null, TrackSort.TITLE_DESC))
        assertEquals(listOf(second), lists.library(tracks, "b", TrackSort.TITLE_DESC))
        val updated = second.copy(version = "new")
        assertEquals(listOf(updated), lists.library(listOf(updated), "b", TrackSort.TITLE_DESC))
    }
}
