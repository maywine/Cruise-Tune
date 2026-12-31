package com.cruisetune.player.playback

import androidx.media3.common.util.UnstableApi
import com.cruisetune.player.core.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield

/** Owned by the playback thread. User commands cancel both the pending action and the active bypass. */
@UnstableApi
internal class PlaybackRecoveryTasks(
    private val media: MediaCache,
    private val scope: CoroutineScope,
    private val commandLock: Mutex,
) {
    class Attempt(
        val track: Track,
        val bypass: MediaCache.Bypass,
        val position: Long,
    ) {
        var rebuilding = false
        var networkFailures = 0
    }

    var attempt: Attempt? = null
        private set
    var action: Job? = null
        private set
    var repairJob: Job? = null
        private set

    fun begin(track: Track, position: Long) {
        check(attempt == null)
        attempt = Attempt(track, media.beginBypass(track), position)
    }

    fun schedule(retryDelay: Long?, onFailure: () -> Unit, run: () -> Unit) {
        action?.cancel()
        val task = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                // Exit the player listener before the next command. A pause, seek or
                // screen-off between dispatch and acquiring the lock invalidates this job.
                if (retryDelay == null) yield() else delay(retryDelay)
                commandLock.withLock {
                    if (action === self) run()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (action === self) onFailure()
            } finally {
                if (action === self) action = null
            }
        }
        action = task
        task.start()
    }

    fun repair(block: suspend () -> Unit) {
        val job = scope.launch(start = CoroutineStart.LAZY) { block() }
        repairJob = job
        job.start()
    }

    fun complete(current: Attempt) {
        if (attempt !== current) return
        media.endBypass(current.bypass)
        attempt = null
        repairJob = null
    }

    fun endAttempt() {
        repairJob?.cancel()
        repairJob = null
        attempt?.let(::complete)
    }

    fun cancel() {
        action?.cancel()
        action = null
        endAttempt()
    }
}
