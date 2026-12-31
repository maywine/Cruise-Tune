package com.cruisetune.player

import android.os.SystemClock
import android.widget.TextView
import android.view.ViewGroup
import com.cruisetune.player.ui.MainActivity
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.fail

internal fun awaitUntil(
    message: String,
    timeoutMs: Long = 15_000,
    diagnostic: () -> String = { "" },
    condition: () -> Boolean,
) {
    val deadline = SystemClock.elapsedRealtime() + timeoutMs
    while (SystemClock.elapsedRealtime() < deadline) {
        if (condition()) return
        SystemClock.sleep(50)
    }
    fail(message + diagnostic())
}

internal fun awaitOnMain(
    message: String,
    timeoutMs: Long = 15_000,
    diagnostic: () -> String = { "" },
    condition: () -> Boolean,
) {
    val instrument = InstrumentationRegistry.getInstrumentation()
    awaitUntil(message, timeoutMs, diagnostic) {
        var done = false
        instrument.runOnMainSync { done = condition() }
        done
    }
}

internal fun MainActivity.selectPlayerTab(label: String) {
    val tabs = findViewById<ViewGroup>(R.id.player_tabs)
    (0 until tabs.childCount).map { tabs.getChildAt(it) }.filterIsInstance<TextView>()
        .single { it.text.toString() == label }.performClick()
}
