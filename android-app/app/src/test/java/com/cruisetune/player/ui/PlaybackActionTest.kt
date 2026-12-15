package com.cruisetune.player.ui

import com.cruisetune.player.core.UserError
import com.cruisetune.player.core.readableError
import com.cruisetune.player.core.userError
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PlaybackActionTest {
    @Test fun emptyLibraryOffersAnExplicitAddMusicAction() {
        val action = PlaybackAction.choose(false, false, false, true, false)
        assertEquals(PlaybackAction.ADD, action)
        assertEquals("添加音乐", action.label)
        assertEquals("添加音乐目录", action.description)
        assertEquals(PlaybackAction.PLAY, PlaybackAction.choose(false, false, false, false, false))
    }
    @Test fun fatalErrorOverridesStalePlayIntentWhileBufferingCanStillPause() {
        assertEquals(PlaybackAction.RECONNECT, PlaybackAction.choose(true, true, true, false, false))
        assertEquals(PlaybackAction.RETRY, PlaybackAction.choose(true, false, true, false, true))
        assertEquals(PlaybackAction.PAUSE, PlaybackAction.choose(false, false, true, false, false))
        assertEquals(PlaybackAction.RESUME, PlaybackAction.choose(false, false, false, false, true))
    }
    @Test fun endedPlaybackTakesPrecedenceOverStalePlayIntent() {
        for(ready in listOf(false,true)) {
            assertEquals(PlaybackAction.REPLAY,PlaybackAction.choose(false,false,ready,false,true,ended=true))
        }
        assertEquals(PlaybackAction.LIBRARY,PlaybackAction.choose(false,false,false,false,false,emptySelection=true))
        assertEquals(PlaybackAction.SCANNING,PlaybackAction.choose(false,false,false,true,false,scanning=true))
    }
    @Test fun playbackStatusSeparatesOrderFromLooping() {
        assertEquals("随机播放 · 不循环",PlaybackModes.description(true,androidx.media3.common.Player.REPEAT_MODE_OFF))
        assertEquals("随机播放 · 列表循环",PlaybackModes.description(true,androidx.media3.common.Player.REPEAT_MODE_ALL))
        assertEquals("顺序播放 · 单曲循环",PlaybackModes.description(false,androidx.media3.common.Player.REPEAT_MODE_ONE))
    }
    @Test fun onlyExistingOfflineDownloadsOfferRemoval() {
        val removable=com.cruisetune.player.core.OfflineState.entries.filter { it.canRemove }.map { it.name }.toSet()
        assertEquals(setOf("QUEUED","DOWNLOADING","SAVED","PAUSED","FAILED"),removable)
    }
    @Test fun nestedMediaFailureRetainsLoginActionAndSanitizedMessage() {
        val error = IOException("private transport details", IOException(UserError("夸克账号需重新连接", true)))
        assertEquals("夸克账号需重新连接", readableError(error))
        assertTrue(userError(error)!!.needsLogin)
    }
}
