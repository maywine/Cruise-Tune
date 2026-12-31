package com.cruisetune.player.ui

import android.content.Context
import android.graphics.Bitmap
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.animation.PathInterpolatorCompat
import androidx.core.widget.TextViewCompat
import androidx.media3.common.Player
import com.cruisetune.player.R
import com.cruisetune.player.core.OfflineState
import com.cruisetune.player.ui.Design.dp
import kotlin.math.min

/** Only the current fallback record can turn. Earlier layers stay frozen during a crossfade. */
internal class ArtworkSwitcher(context: Context) : FrameLayout(context) {
    private var trackId: String? = null
    private var bitmap: Bitmap? = null
    private var initialized = false
    private val easing = PathInterpolatorCompat.create(.23f, 1f, .32f, 1f)

    private var turntable: TurntableView? = null

    fun setRecordPlaying(playing: Boolean) {
        turntable?.setPlaying(playing && trackId != null)
    }

    fun show(track: String?, value: Bitmap?) {
        if (initialized && trackId == track && bitmap === value) return
        val animate = initialized && isAttachedToWindow && isShown && !Design.reducedMotion(context)
        initialized = true; trackId = track; bitmap = value
        // Freezing existing layer alphas preserves the visible blend during rapid skipping.
        for (i in 0 until childCount) getChildAt(i).animate().cancel()
        turntable?.setPlaying(false)
        val incoming = if (value != null) CoverView(context, value)
            else TurntableView(context, track?.hashCode() ?: 0)
        turntable = incoming as? TurntableView
        incoming.contentDescription = "当前歌曲封面"
        incoming.alpha = if (animate) 0f else 1f
        addView(incoming, LayoutParams(-1, -1))
        fun retireOldLayers() {
            while (childCount > 1 && getChildAt(0) !== incoming) removeViewAt(0)
        }
        if (animate) incoming.animate().alpha(1f).setDuration(150).setInterpolator(easing).withEndAction(::retireOldLayers).start()
        else retireOldLayers()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val side = min(context.dp(320), min(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec)))
        super.onMeasure(MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY))
    }

    override fun onDetachedFromWindow() {
        for (i in 0 until childCount) getChildAt(i).animate().cancel()
        while (childCount > 1) removeViewAt(0)
        if (childCount == 1) getChildAt(0).alpha = 1f
        super.onDetachedFromWindow()
    }
}

internal class TrackDetailsView(context: Context, toggleLyrics: () -> Unit, keepOffline: () -> Unit,
    toggleOrder: () -> Unit = {}, toggleRepeat: () -> Unit = {}) : LinearLayout(context) {
    private val actionHorizontalPadding = context.dp(2)
    private val largeActions = resources.configuration.fontScale > 1.3f && resources.configuration.screenWidthDp < 350
    // Wide car panels have enough room for an even rhythm. Narrow panels retain the
    // content-aware weighting so the four-character offline label remains intact.
    private var balancedActions = resources.configuration.screenWidthDp >= 500
    private val descriptiveActionLabels get() = balancedActions || largeActions
    private var orderSwitchPending=false
    private var currentRepeat=Player.REPEAT_MODE_OFF
    private var repeatSwitchPending=false
    private val artwork = ArtworkSwitcher(context).apply { id = R.id.player_artwork }
    private val lyrics = object:LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
            val lines=if(MeasureSpec.getSize(heightMeasureSpec) >= 2*(current.lineHeight+next.lineHeight)+context.dp(10))2 else 1
            if(current.maxLines!=lines)current.maxLines=lines
            if(next.maxLines!=lines)next.maxLines=lines
            super.onMeasure(widthMeasureSpec,heightMeasureSpec)
        }
    }.apply { orientation = VERTICAL; gravity = Gravity.CENTER;visibility=GONE }
    private val current = Design.label(context, "", 24f, bold = true).apply {
        id=R.id.player_lyric_current;gravity=Gravity.CENTER;maxLines=2;ellipsize=TextUtils.TruncateAt.END
    }
    private val next = Design.label(context, "", 20f, Design.secondary).apply {
        id=R.id.player_lyric_next;gravity=Gravity.CENTER;maxLines=2;ellipsize=TextUtils.TruncateAt.END
    }
    private val plainText = Design.label(context, "", 20f).apply {
        id=R.id.player_lyric_plain;setLineSpacing(context.dp(4).toFloat(),1f)
    }
    private val plainScroll = ScrollView(context).apply {
        id=R.id.player_lyric_scroll;isFillViewport=true
        addView(plainText,LayoutParams(-1,-2))
    }
    private val plainLyrics = LinearLayout(context).apply {
        orientation=VERTICAL;visibility=GONE
        addView(Design.label(context,"未同步歌词 · 可手动滚动",16f,Design.secondary),LayoutParams(-1,-2).apply { bottomMargin=context.dp(6) })
        addView(plainScroll,LayoutParams(-1,0,1f))
    }
    private var plainKey: String? = null
    private val sharedMetadataRow = resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
    private val metadata = LinearLayout(context).apply { orientation=if(sharedMetadataRow)HORIZONTAL else VERTICAL;gravity=Gravity.CENTER }
    private val separator = Design.label(context, "  ·  ", 18f, Design.secondary)
    private val actionRow = LinearLayout(context)
    private val artistLabel = Design.label(context, "", 20f, Design.secondary).apply {
        id=R.id.player_artist;gravity=Gravity.CENTER;minLines=1;maxLines=1;ellipsize=TextUtils.TruncateAt.END;visibility=INVISIBLE
    }
    private val albumLabel = Design.label(context, "", 18f, Design.secondary).apply {
        id=R.id.player_album;gravity=Gravity.CENTER;minLines=1;maxLines=1;ellipsize=TextUtils.TruncateAt.END;visibility=INVISIBLE
    }
    private fun actionButton(
        viewId: Int,
        label: String,
        action: () -> Unit,
        style: TouchButton.Style = TouchButton.Style.PLAIN,
    ) = TouchButton(context, label, style = style).apply {
        id = viewId
        minHeight = context.dp(48)
        setPadding(actionHorizontalPadding, context.dp(4), actionHorizontalPadding, context.dp(4))
        fitActionText()
        isEnabled = false
        setOnClickListener { action() }
    }

    private val mode = actionButton(R.id.player_lyrics_toggle, "歌词", toggleLyrics)
    private val offline = actionButton(R.id.player_offline, "保留离线", keepOffline, TouchButton.Style.STATUS)
    private val order = actionButton(R.id.player_order_toggle, "顺序", toggleOrder)
    private val repeat = actionButton(R.id.player_repeat_toggle, "循环", toggleRepeat)

    init {
        orientation=VERTICAL;id=R.id.player_details
        artwork.show(null,null)
        val content=FrameLayout(context)
        content.addView(artwork,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
        lyrics.addView(current,LayoutParams(-1,-2))
        lyrics.addView(next,LayoutParams(-1,-2).apply { topMargin=context.dp(10) })
        content.addView(lyrics,FrameLayout.LayoutParams(-1,-1))
        content.addView(plainLyrics,FrameLayout.LayoutParams(-1,-1))
        addView(content,LayoutParams(-1,0,1f))
        if(sharedMetadataRow) {
            artistLabel.textSize=18f
            artistLabel.gravity=Gravity.END or Gravity.CENTER_VERTICAL
            albumLabel.gravity=Gravity.START or Gravity.CENTER_VERTICAL
            metadata.addView(artistLabel,LayoutParams(0,-2,1f))
            metadata.addView(separator)
            metadata.addView(albumLabel,LayoutParams(0,-2,1f))
        } else {
            metadata.addView(artistLabel,LayoutParams(-1,-2))
            metadata.addView(albumLabel,LayoutParams(-1,-2).apply { topMargin=context.dp(4) })
        }
        addView(metadata,LayoutParams(-1,-2).apply { topMargin=context.dp(8);bottomMargin=context.dp(4) })
        val actions=actionRow.apply {
            orientation=if (largeActions) VERTICAL else HORIZONTAL
            isBaselineAligned=false
        }
        if (largeActions) {
            for (pair in listOf(mode to order, repeat to offline)) {
                val row = LinearLayout(context)
                row.addCell(pair.first)
                row.addCell(pair.second)
                actions.addView(row, LayoutParams(-1, -2))
            }
        } else {
            actions.addCell(mode)
            actions.addCell(order)
            actions.addCell(repeat)
            actions.addCell(offline)
            applyActionWidths()
        }
        addView(actions,LayoutParams(-1,-2))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val minimumLabel=TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,16f,resources.displayMetrics)*4
        val wide=MeasureSpec.getSize(widthMeasureSpec)>=context.dp(40)+4*(minimumLabel+2*actionHorizontalPadding)
        if(!largeActions && wide!=balancedActions) {
            balancedActions=wide
            applyActionWidths()
            updateModeLabels()
        }
        super.onMeasure(widthMeasureSpec,heightMeasureSpec)
    }

    private fun applyActionWidths() {
        fun size(button: TouchButton, narrowWeight: Float, wideGap: Int) {
            val params = button.layoutParams as LayoutParams
            params.weight = if (balancedActions) 1f else narrowWeight
            params.marginStart = context.dp(if (balancedActions) wideGap else 8)
            params.resolveLayoutDirection(layoutDirection)
        }
        // Separate the playback-mode pair from the utility controls on wide panels.
        size(order, 1f, 16)
        size(repeat, 1.5f, 8)
        size(offline, 2f, 16)
    }

    fun placeTimeline(timeline: View) {
        addView(timeline,indexOfChild(actionRow),LayoutParams(-1,-2).apply { bottomMargin=context.dp(6) })
    }

    fun showArtwork(track: String?, bitmap: Bitmap?) = artwork.show(track, bitmap)
    fun setRecordPlaying(playing: Boolean) = artwork.setRecordPlaying(playing)

    private fun updateModeLabels() {
        order.updateText(when {
            orderSwitchPending -> "切换"
            order.isSelected -> if (descriptiveActionLabels) "随机播放" else "随机"
            else -> if (descriptiveActionLabels) "顺序播放" else "顺序"
        })
        repeat.updateText(when {
            repeatSwitchPending -> "切换中"
            currentRepeat==Player.REPEAT_MODE_ONE -> if(descriptiveActionLabels)"单曲循环" else "单曲"
            currentRepeat==Player.REPEAT_MODE_ALL -> if(descriptiveActionLabels)"列表循环" else "循环"
            else -> if(descriptiveActionLabels)"循环：关" else "不循环"
        })
    }

    fun updateOrder(shuffled: Boolean, available: Boolean, switching: Boolean = false) {
        orderSwitchPending=switching
        order.selectedState(shuffled)
        updateModeLabels()
        order.isEnabled=available && !switching
        order.contentDescription=when {
            switching -> "正在切换播放顺序"
            !available -> "播放顺序，队列为空或播放器未连接"
            shuffled -> "当前随机播放，点击切换为顺序播放"
            else -> "当前顺序播放，点击切换为随机播放"
        }
        ViewCompat.setStateDescription(order,if(switching)"切换中" else if(shuffled)"随机播放" else "顺序播放")
    }

    fun updateRepeat(repeatMode: Int, available: Boolean, switching: Boolean = false) {
        currentRepeat=repeatMode
        repeatSwitchPending=switching
        val enabled = PlaybackModes.queueLoopEnabled(repeatMode)
        repeat.selectedState(enabled)
        updateModeLabels()
        repeat.isEnabled=available
        repeat.contentDescription=when {
            switching -> if (enabled) "正在开启列表循环，点击可取消切换" else "正在关闭列表循环，点击可取消切换"
            repeatMode==Player.REPEAT_MODE_ONE -> "当前单曲循环，点击开启列表循环"
            enabled -> "当前列表循环，点击关闭列表循环"
            else -> "当前不循环，点击开启列表循环"
        }
        ViewCompat.setStateDescription(repeat,if(switching)"切换中" else if(repeatMode==Player.REPEAT_MODE_OFF)"不循环" else PlaybackModes.label(repeatMode))
    }

    fun update(artist: String?, album: String?, showingLyrics: Boolean, state: LyricsState,
        positionMs: Long, hasTrack: Boolean, offlineState: OfflineState, storageDescription: String) {
        artistLabel.updateText(artist.orEmpty());albumLabel.updateText(album.orEmpty())
        // Reserve both text rows while the audio tags load so artwork and lyrics stay anchored.
        artistLabel.visibility=if(artist.isNullOrBlank())INVISIBLE else VISIBLE
        albumLabel.visibility=if(album.isNullOrBlank())INVISIBLE else VISIBLE
        if(sharedMetadataRow) {
            val paired=!artist.isNullOrBlank() && !album.isNullOrBlank()
            separator.visibility=if(paired)VISIBLE else GONE
            artistLabel.gravity=if(paired)Gravity.END or Gravity.CENTER_VERTICAL else Gravity.CENTER
            albumLabel.gravity=if(paired)Gravity.START or Gravity.CENTER_VERTICAL else Gravity.CENTER
            if(artist.isNullOrBlank() && !album.isNullOrBlank())artistLabel.visibility=GONE
            if(album.isNullOrBlank() && !artist.isNullOrBlank())albumLabel.visibility=GONE
        }
        artwork.visibility=if(showingLyrics)GONE else VISIBLE
        val untimed = !state.lyrics?.plainText.isNullOrBlank()
        lyrics.visibility=if(showingLyrics && !untimed)VISIBLE else GONE
        plainLyrics.visibility=if(showingLyrics && untimed)VISIBLE else GONE
        mode.updateText(if(showingLyrics) "封面" else "歌词")
        mode.contentDescription=if(showingLyrics) "切换到歌曲封面" else "切换到歌词"
        mode.isEnabled=hasTrack
        offline.updateText(offlineState.label)
        offline.contentDescription="${offlineState.label}，$storageDescription"
        offline.isEnabled=hasTrack && offlineState.canDownload
        updateLyrics(state,positionMs)
    }

    fun updateLyrics(state: LyricsState, positionMs: Long) {
        if(plainLyrics.visibility==VISIBLE) {
            val value=state.lyrics?.plainText.orEmpty()
            if(plainKey!=state.key || !TextUtils.equals(plainText.text,value)) {
                plainKey=state.key;plainText.text=value;plainScroll.scrollTo(0,0)
            }
            return
        }
        if(lyrics.visibility!=VISIBLE)return
        val frame=state.lyrics?.at(positionMs)
        current.updateText(frame?.current ?: state.message)
        next.updateText(frame?.next.orEmpty())
    }

    private fun TextView.fitActionText() {
        maxLines = 1
        textSize=16f
        val minimumSp=if(resources.configuration.fontScale>1.3f)13 else 14
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this,minimumSp,18,1,TypedValue.COMPLEX_UNIT_SP)
    }
}
