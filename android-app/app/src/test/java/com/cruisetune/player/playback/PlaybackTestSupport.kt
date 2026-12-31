package com.cruisetune.player.playback

import android.os.Looper
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import org.junit.Assert.fail
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

internal fun silentWav(seconds: Int): ByteArray =
    ByteBuffer.allocate(44 + 8000 * 2 * seconds).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(capacity() - 8); put("WAVEfmt ".toByteArray())
        putInt(16); putShort(1); putShort(1); putInt(8000); putInt(16000); putShort(2); putShort(16)
        put("data".toByteArray()); putInt(capacity() - 44)
    }.array()

internal fun awaitPlayback(
    message: String,
    diagnostic: () -> String = { "" },
    timeoutSeconds: Long = 8,
    stepMillis: Long = 10,
    sleepMillis: Long = 5,
    condition: () -> Boolean,
) {
    val deadline = System.nanoTime() + timeoutSeconds * 1_000_000_000L
    while (System.nanoTime() < deadline) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(stepMillis))
        if (condition()) return
        Thread.sleep(sleepMillis)
    }
    fail("$message ${diagnostic()}")
}

@UnstableApi
internal fun PlaybackService.testPlayer(): ExoPlayer = ReflectionHelpers.getField(this, "player")

@UnstableApi
internal fun PlaybackService.awaitPlayerCommands() {
    // A late seek/play acknowledgement would overwrite the injected playback state.
    val player = testPlayer()
    awaitPlayback("Player commands must settle", timeoutSeconds = 15) {
        ReflectionHelpers.getField<Int>(player, "pendingOperationAcks") == 0
    }
}

@UnstableApi
internal fun PlaybackService.injectSourceError(cause: IOException) {
    awaitPlayerCommands()
    val player = testPlayer()
    val error = ExoPlaybackException.createForSource(cause, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
    val info = ReflectionHelpers.getField<Any>(player, "playbackInfo")
    val copy = info.javaClass.getDeclaredMethod("copyWithPlaybackError", ExoPlaybackException::class.java)
    copy.isAccessible = true
    ReflectionHelpers.setField(player, "playbackInfo", copy.invoke(info, error))
    PlaybackService::class.java.getDeclaredMethod("handlePlaybackFailure", PlaybackException::class.java)
        .apply { isAccessible = true }.invoke(this, error)
}
