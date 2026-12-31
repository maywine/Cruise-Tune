package com.cruisetune.player.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.widget.SeekBar
import androidx.core.graphics.ColorUtils
import com.cruisetune.player.R
import com.cruisetune.player.core.OfflineState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DesignColorsTest {
    @After fun restoreDefaults() = Design.configure(light = false, contrast = false, solid = false)

    private fun playerScreen(context: Context) =
        PlayerScreen(context, false, {}) { TrackDetailsView(context, {}, {}) }

    private fun Drawable.render(width: Int = 320, height: Int = 120): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            setBounds(0, 0, width, height)
            draw(Canvas(it))
        }

    @Test fun offlineStatusStaysLegibleUntilTheActionIsAvailableAgain() {
        val app = RuntimeEnvironment.getApplication()
        for (light in listOf(true, false)) {
            Design.configure(light, contrast = false, solid = false)
            val details = TrackDetailsView(app, {}, {})
            val button = details.findViewById<TouchButton>(R.id.player_offline)
            for (state in listOf(OfflineState.AVAILABLE, OfflineState.DOWNLOADING, OfflineState.SAVED, OfflineState.FAILED)) {
                details.update(null, null, false, LyricsState(), 0, true, state, state.label)
                assertEquals(state.canDownload, button.isEnabled)
                assertEquals(if (state.canDownload) Design.text else Design.muted, button.currentTextColor)
                assertEquals(1f, button.alpha)
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1280dp-h720dp-land-xhdpi")
    @Test fun pressedPlaybackAndFocusHaveIndependentFeedback() {
        val app = RuntimeEnvironment.getApplication()
        for (light in listOf(true, false)) {
            Design.configure(light, contrast = false, solid = false)
            val screen = playerScreen(app)
            val play = screen.play
            play.isFocusableInTouchMode = true
            screen.next.isFocusableInTouchMode = true
            measureExactly(screen.root, 2560, 1440)
            assertTrue(play.requestFocus())
            val focused = play.background.render()
            // At xhdpi each 2dp ring spans four pixels.
            assertEquals(Design.text, focused.getPixel(3, 60))
            assertEquals(Design.onAccent, focused.getPixel(4, 60))
            assertEquals(Design.primary, focused.getPixel(8, 60))
            play.isPressed = true
            if (light) {
                assertEquals(1f, play.alpha)
                assertEquals(Color.WHITE, play.currentTextColor)
                assertEquals(0xFFAE380F.toInt(), play.background.render().getPixel(160, 60))
            } else assertTrue(play.alpha < 1f)
            play.isPressed = false
            assertEquals(1f, play.alpha)
            assertEquals(Design.primary, play.background.render().getPixel(160, 60))
            assertTrue(screen.next.requestFocus())
            assertFalse(play.hasFocus())
            assertEquals(Design.primary, play.background.render().getPixel(3, 60))
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1280dp-h720dp-land-xhdpi")
    @Test fun focusOnSelectedModeRestoresItsSelectionBorderOnBlur() {
        val app = RuntimeEnvironment.getApplication()
        for (contrast in listOf(false, true)) {
            Design.configure(light = false, contrast = contrast, solid = false)
            val screen = playerScreen(app)
            val details = checkNotNull(screen.details)
            details.updateOrder(shuffled = true, available = true)
            val mode = details.findViewById<TouchButton>(R.id.player_order_toggle)
            mode.isFocusableInTouchMode = true
            screen.play.isFocusableInTouchMode = true
            measureExactly(screen.root, 2560, 1440)
            val selected = mode.background.render()
            assertEquals(Design.accent, selected.getPixel(0, 60))
            assertTrue(mode.requestFocus())
            val focused = mode.background.render()
            assertEquals(Design.text, focused.getPixel(3, 60))
            assertEquals(Design.selectedSurface, focused.getPixel(4, 60))
            assertTrue(mode.isSelected)
            assertTrue(screen.play.requestFocus())
            assertFalse(mode.hasFocus())
            assertTrue(selected.sameAs(mode.background.render()))
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun failureIconAndTextFollowTheDisplayedMessage() {
        val app = RuntimeEnvironment.getApplication()
        for (light in listOf(true, false)) {
            Design.configure(light, contrast = false, solid = false)
            val screen = playerScreen(app)
            val banner = screen.banner
            val normal = banner.compoundDrawablesRelative[0]!!.render(24, 24)
            screen.updateStatus("播放失败", onboarding = false, failed = true)
            assertEquals(Design.text, banner.currentTextColor)
            assertEquals(Design.danger, banner.compoundDrawablesRelative[0]!!.render(24, 24).getPixel(12, 8))
            assertTrue(banner.isClickable)
            screen.updateStatus("正在缓冲", onboarding = false, failed = false)
            assertEquals(Design.accent, banner.currentTextColor)
            assertTrue(normal.sameAs(banner.compoundDrawablesRelative[0]!!.render(24, 24)))
            screen.updateStatus("Cruise Tune", onboarding = true, failed = false)
            assertNull(banner.compoundDrawablesRelative[0])
            assertFalse(banner.isClickable)
            assertFalse(banner.isFocusable)
        }
    }

    @Test fun solidControlsAndHighlightedTextUseDifferentOranges() {
        val app = RuntimeEnvironment.getApplication()
        for (light in listOf(true, false)) {
            Design.configure(light, contrast = false, solid = false)
            val config = Configuration().apply {
                uiMode = if (light) Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES
            }
            val context = app.createConfigurationContext(config)
            val primary = if (light) 0xFFCF4214.toInt() else 0xFFFF9963.toInt()
            val emphasis = if (light) 0xFFAE380F.toInt() else 0xFFFFAB79.toInt()
            val play = TouchButton(context, "播放", emphasized = true)
            val selected = TouchButton(context, "循环").apply { selectedState(true) }
            val seek = SeekBar(context).apply { styleForPlayback() }
            assertEquals(if (light) 0xFFEBEFF6.toInt() else 0xFF0C111E.toInt(), Design.background)
            assertEquals(if (light) 0xFFFFFFFF.toInt() else 0xFF151E2F.toInt(), Design.panel)
            assertEquals(if (light) 0xFFFFEDE2.toInt() else 0xFF33282B.toInt(), Design.selectedSurface)
            assertEquals(primary, context.getColor(R.color.player_accent))
            assertEquals(primary, (play.background as GradientDrawable).color!!.defaultColor)
            assertEquals(primary, (seek.thumb as GradientDrawable).color!!.defaultColor)
            assertEquals(emphasis, selected.currentTextColor)
            assertEquals(Design.selectedSurface, (selected.background as GradientDrawable).color!!.defaultColor)
            if (!light) assertEquals(Design.background, context.getColor(R.color.launch_background))
        }
    }

    @Test fun textAndProgressRemainDistinctOnCompositedSurfaces() {
        fun surface(fill: Int, behind: Int) =
            ColorUtils.compositeColors(Design.surface(fill).color!!.defaultColor, behind)
        fun checkPair(ink: Int, surface: Int, minimum: Double) {
            val ratio = ColorUtils.calculateContrast(ink, surface)
            assertTrue("Contrast ${ink.toUInt().toString(16)} on ${surface.toUInt().toString(16)} = $ratio", ratio >= minimum)
        }
        val options = listOf(false, true)
        for (light in options) for (contrast in options) for (solid in options) {
            Design.configure(light, contrast, solid)
            val panel = surface(Design.panel, Design.background)
            val raised = surface(Design.raised, panel)
            val selected = surface(Design.selectedSurface, panel)
            for (background in listOf(Design.background, panel, raised, selected)) {
                for (ink in listOf(Design.text, Design.secondary, Design.accent, Design.danger)) {
                    checkPair(ink, background, 4.5)
                }
            }
            if (contrast) assertEquals(Design.text, Design.secondary)
            checkPair(Design.onAccent, Design.primary, 4.5)
            checkPair(Design.muted, Design.panel, 4.5)
            checkPair(Design.text, Design.transport, 4.5)
            checkPair(Design.progressTrack, panel, 3.0)
            checkPair(Design.progressFill, panel, 3.0)
            if (contrast) checkPair(Design.progressFill, Design.progressTrack, 3.0)
        }
    }
}
