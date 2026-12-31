package com.cruisetune.player.playback

import android.os.Looper
import android.os.PowerManager
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import com.cruisetune.player.CruiseApplication
import com.cruisetune.player.core.*
import java.io.EOFException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33], application = CruiseApplication::class)
@androidx.media3.common.util.UnstableApi
class PlaybackRecoveryServiceTest {
    private val app get() = RuntimeEnvironment.getApplication() as CruiseApplication
    @Before fun grantSamePackageReceiverPermission() {
        shadowOf(app).grantPermissions(app.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
    }
    private fun await(message: String, diagnostic: () -> String = { "" }, condition: () -> Boolean) =
        awaitPlayback(message, diagnostic, timeoutSeconds = 10, sleepMillis = 10, condition = condition)
    private fun seed(): List<Track> {
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        val source = MusicSource("recovery-test", SourceKind.LOCAL, "Synthetic broken files", "test")
        val file = java.io.File(app.cacheDir, "recovery-broken.audio").apply { writeBytes(ByteArray(64) { 7 }) }
        val tracks = (0..2).map { Track("broken-$it", source.id, "file-$it", "Broken $it", size = file.length(),
            localUri = file.toURI().toString(), mimeType = "audio/flac") }
        app.database.saveSource(source); app.database.replaceScan(source.id, tracks)
        app.database.saveQueue(PlaybackSnapshot(1, tracks.mapIndexed { i, track -> QueueEntry(track, i) }))
        return tracks
    }
    @Test fun brokenLocalFilesAreSkippedWithoutReorderingAndRepeatAllEventuallyStops() {
        exerciseBrokenQueue(Player.REPEAT_MODE_ALL)
    }
    @Test fun aBrokenSingleRepeatItemAdvancesWithoutChangingTheUsersRepeatMode() {
        exerciseBrokenQueue(Player.REPEAT_MODE_ONE)
    }
    private fun exerciseBrokenQueue(repeatMode: Int) {
        val tracks = seed()
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val player = service.get().testPlayer()
        try {
            await("Queue must restore") { player.mediaItemCount == tracks.size }
            player.setAudioAttributes(player.audioAttributes, false)
            player.repeatMode = repeatMode
            val selected = mutableListOf(tracks[0].id)
            player.addListener(object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { mediaItem?.mediaId?.let(selected::add) }
            })
            player.prepare(); player.play()
            await("All broken songs must stop after one queue traversal", diagnostic = {
                "index=${player.currentMediaItemIndex}, state=${player.playbackState}, intent=${player.playWhenReady}, error=${player.playerError?.cause}, selected=$selected"
            }) {
                player.currentMediaItemIndex == 2 && !player.playWhenReady && player.playerError != null
            }
            assertEquals(tracks.map { it.id }, selected)
            assertEquals(tracks.map { it.id }, (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
            assertEquals(repeatMode, player.repeatMode)
            assertEquals(3, app.database.tracks(null).size)
            val session = ReflectionHelpers.getField<MediaLibrarySession>(service.get(), "session")
            assertNotNull(session.sessionExtras.getString("recoveryStatus"))
            assertTrue(session.sessionExtras.getBoolean(PlaybackService.STATUS_FAILED))
        } finally { service.destroy() }
    }
    @Test fun pauseBeforeTheQueuedFailureHandlerPreventsAutomaticSkippingOrResume() {
        seed()
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val player = service.get().testPlayer()
        try {
            await("Queue must restore") { player.mediaItemCount == 3 }
            player.play()
            service.get().injectSourceError(EOFException())
            player.pause()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, player.currentMediaItemIndex)
            assertFalse(player.playWhenReady)
            assertEquals(Player.STATE_IDLE, player.playbackState)
        } finally { service.destroy() }
    }
    @Test fun confirmedMissingCloudFileSkipsWithoutRemovingItFromTheQueue() {
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        ShadowStatFs.registerStats(app.filesDir.absolutePath, 2000000, 1500000, 1500000)
        app.preferences.edit().putBoolean("prefetchNextTracks", false).commit()
        val audio = silentWav(8)
        val source = MusicSource("missing-cloud-test", SourceKind.QUARK, "Synthetic", "root")
        val tracks = (0..1).map { Track("cloud-$it", source.id, "fid-$it", "Cloud $it", size = audio.size.toLong(), mimeType = "audio/wav") }
        app.database.saveSource(source); app.database.replaceScan(source.id, tracks)
        app.database.saveQueue(PlaybackSnapshot(1, tracks.mapIndexed { index, track -> QueueEntry(track, index) }))
        val cached = CacheDataSource.Factory().setCache(app.media.stream)
            .setUpstreamDataSourceFactory { ByteArrayDataSource(audio) }.createDataSource()
        CacheWriter(cached, DataSpec.Builder().setUri("cruisetune://track/${tracks[1].id}")
            .setKey(tracks[1].cacheKey).build(), null, null).cache()
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val player = service.get().testPlayer()
        try {
            await("Queue must restore") { player.mediaItemCount == tracks.size }
            player.setAudioAttributes(player.audioAttributes, false)
            player.repeatMode = Player.REPEAT_MODE_ALL
            player.play()
            service.get().injectSourceError(ConfirmedRemoteFileMissing())
            val session = ReflectionHelpers.getField<MediaLibrarySession>(service.get(), "session")
            assertTrue(session.sessionExtras.getBoolean(PlaybackService.STATUS_FAILED))
            await("Confirmed missing file should advance to the cached next song") { player.currentMediaItemIndex == 1 && player.isPlaying }
            assertEquals(tracks.map { it.id }, (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
            assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
            assertFalse(session.sessionExtras.getBoolean(PlaybackService.STATUS_FAILED))
            assertEquals(listOf(tracks[0].id), session.sessionExtras.getStringArrayList("missingTrackIds"))
        } finally { service.destroy() }
    }
    @Test fun pausingBeforeTheConfirmedMissingHandlerDoesNotSkip() {
        seed()
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val player = service.get().testPlayer()
        try {
            await("Queue must restore") { player.mediaItemCount == 3 }
            player.play()
            service.get().injectSourceError(ConfirmedRemoteFileMissing())
            player.pause()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, player.currentMediaItemIndex)
            assertFalse(player.playWhenReady)
            val session = ReflectionHelpers.getField<MediaLibrarySession>(service.get(), "session")
            assertNull(session.sessionExtras.getStringArrayList("missingTrackIds"))
        } finally { service.destroy() }
    }
}
