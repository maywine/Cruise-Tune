package com.cruisetune.player.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cruisetune.player.R
import com.cruisetune.player.core.Track
import com.cruisetune.player.ui.Design.dp

internal class PlayerScreen(
    private val context: Context,
    private val detailsExpanded: Boolean,
    onSelect: (Track) -> Unit,
    makeDetails: () -> TrackDetailsView,
) {
    private val config = context.resources.configuration
    private val spec =
        PlayerLayoutSpec.forWindow(
            config.screenWidthDp,
            BottomClearance.contentHeightDp(context),
            config.fontScale,
        )
    private val compact = spec.compact

    private fun dp(value: Int) = context.dp(value)

    val root = LinearLayout(context)
    val adapter = TrackAdapter(compact, onSelect)
    val landscape
        get() = spec.landscape

    val welcome = WelcomeView(context)
    val playerBody = LinearLayout(context)
    val footer = FrameLayout(context)
    var navigation: TouchButton? = null
        private set

    private val headerHeight = if (compact) 56 else 80
    private val tabHeight = if (compact) 56 else 64
    val sources = headerButton("来源")
    val settings = headerButton("设置")
    val queueTab = tab("队列")
    val libraryTab = tab("曲库")
    val sort =
        tab("排序").apply {
            id = R.id.player_sort
            textSize = 18f
            setPadding(dp(4), 0, dp(4), 0)
        }
    val details = if (detailsExpanded || spec.inlineDetails) makeDetails() else null
    private enum class BannerStyle { NORMAL, FAILED, WELCOME }
    private var bannerStyle = BannerStyle.NORMAL
    val banner =
        Design.label(context, "继续你的旅程", if (compact) 16f else 18f, Design.accent).apply {
            id = R.id.player_status
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(if (compact) 56 else 44)
            isClickable = true
            isFocusable = true
            contentDescription = "播放状态，点按查看详情"
            compoundDrawablePadding = dp(6)
            setCompoundDrawablesRelative(statusIcon(bannerStyle), null, null, null)
        }
    val title =
        Design.label(context, "让旅途有音乐", if (compact) 22f else 28f, bold = true).apply {
            id = R.id.player_title
            maxLines = if (compact && spec.landscape) 1 else 2
            ellipsize = TextUtils.TruncateAt.END
            letterSpacing = -.015f
        }
    val format =
        Design.label(context, "", if (compact) 15f else 18f, Design.secondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
    val seek =
        SeekBar(context).apply {
            id = R.id.player_seek
            max = 10000
            minimumHeight = dp(if (compact) 48 else 64)
            contentDescription = "播放进度"
            styleForPlayback()
        }
    val elapsed = Design.label(context, "0:00", if (compact) 16f else 18f)
    // Keep the time row height stable when the unknown-duration label is longer
    // than a formatted timestamp; this prevents it from squeezing lyric content.
    val duration =
        Design.label(context, "时长未知", if (compact) 16f else 18f, Design.secondary).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            contentDescription = "总时长未知"
        }
    val listTitle =
        Design.label(context, "还没有音乐", if (compact) 16f else 19f, Design.secondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(if (compact) 6 else 12), 0, dp(if (compact) 4 else 8))
        }
    val recycler =
        RecyclerView(context).apply {
            id = R.id.player_list
            layoutManager = LinearLayoutManager(context)
            adapter = this@PlayerScreen.adapter
            itemAnimator = null
            clipToPadding = true
        }
    val empty = TouchButton(context, "添加音乐目录").apply { textSize = if (compact) 18f else 22f }
    val previous =
        TouchButton(context, "上一首", style = TouchButton.Style.TRANSPORT).apply {
            id = R.id.player_previous
            textSize = if (compact) 18f else 22f
        }
    val next =
        TouchButton(context, "下一首", style = TouchButton.Style.TRANSPORT).apply {
            id = R.id.player_next
            textSize = if (compact) 18f else 22f
        }
    val play = TouchButton(context, "播放", emphasized = true, style = TouchButton.Style.TRANSPORT).apply {
        id = R.id.player_play
    }

    private fun headerButton(label: String) =
        TouchButton(context, label, style = TouchButton.Style.PLAIN).apply {
            textSize = if (compact) 18f else 22f
            minHeight = dp(headerHeight)
            setPadding(dp(8), 0, dp(8), 0)
            maxLines = 1
        }

    private fun tab(label: String) =
        TouchButton(context, label, style = TouchButton.Style.TAB).apply {
            minHeight = dp(tabHeight)
            textSize = 20f
            setPadding(dp(8), 0, dp(8), 0)
            maxLines = 1
        }

    private val now = nowPlaying()

    fun stylePlaybackPanel(lyrics: Boolean) {
        now.background = playbackSurface(dp(24).toFloat(), lyrics && details != null)
    }

    init {
        val pad = dp(if (compact) 12 else 20)
        root.id = R.id.player_root
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Design.background)
        root.setPadding(pad, dp(6), pad, dp(8))
        BottomClearance.applyTo(root)
        addHeader()
        playerBody.orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val playbackColumn =
            if (spec.landscape)
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(now, LinearLayout.LayoutParams(-1, 0, 1f))
                    playerBody.addView(
                        this,
                        LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(16) },
                    )
                }
            else null
        if (!spec.landscape)
            playerBody.addView(
                now,
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) },
            )

        addLists()
        buildFooter()
        (playbackColumn ?: root).addView(footer, LinearLayout.LayoutParams(-1, -2))
        root.addView(welcome, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
        welcome.visibility = View.GONE
    }

    fun updateStatus(message: String, onboarding: Boolean, failed: Boolean) {
        banner.updateText(message)
        banner.contentDescription = if (onboarding) message else "播放状态：$message，点按查看完整详情"
        val style = when {
            onboarding -> BannerStyle.WELCOME
            failed -> BannerStyle.FAILED
            else -> BannerStyle.NORMAL
        }
        if (style == bannerStyle) return
        bannerStyle = style
        banner.isClickable = !onboarding
        banner.isFocusable = !onboarding
        banner.setTextColor(if (style == BannerStyle.NORMAL) Design.accent else Design.text)
        banner.setCompoundDrawablesRelative(statusIcon(style), null, null, null)
    }

    private fun statusIcon(style: BannerStyle) =
        when (style) {
            BannerStyle.WELCOME -> null
            BannerStyle.FAILED -> ContextCompat.getDrawable(context, R.drawable.ic_track_failed)
            BannerStyle.NORMAL -> ContextCompat.getDrawable(context, android.R.drawable.ic_dialog_info)
        }?.mutate()?.apply {
            setTint(if (style == BannerStyle.FAILED) Design.danger else Design.accent)
            setBounds(0, 0, dp(20), dp(20))
        }

    private fun addHeader() {
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val brand = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (compact) brand.addView(banner, LinearLayout.LayoutParams(-1, dp(headerHeight)))
        else {
            brand.addView(
                Design.label(context, "Cruise Tune", 28f, bold = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
            )
            if (config.fontScale <= 1.3f)
                brand.addView(
                    Design.label(context, "此刻，听你喜欢", 17f, Design.secondary).apply {
                        setPadding(0, dp(4), 0, 0)
                    }
                )
        }
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        header.addView(sources, LinearLayout.LayoutParams(dp(84), dp(headerHeight)))
        header.addView(
            settings,
            LinearLayout.LayoutParams(dp(84), dp(headerHeight)).apply { marginStart = dp(8) },
        )
        root.addView(header, LinearLayout.LayoutParams(-1, dp(headerHeight)))
    }

    private fun nowPlaying(): LinearLayout {
        val now =
            LinearLayout(context).apply {
                id = R.id.player_now
                orientation = LinearLayout.VERTICAL
                setPadding(
                    dp(if (compact) 12 else 20),
                    dp(if (compact) 8 else 20),
                    dp(if (compact) 12 else 20),
                    dp(if (compact) 8 else 16),
                )
            }
        if (!compact)
            now.addView(banner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        val info = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val titles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(title)
        if (!compact || !spec.landscape || config.fontScale <= 1.3f)
            titles.addView(
                format,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (compact) 4 else 8) },
            )
        info.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        if (!spec.inlineDetails || detailsExpanded)
            info.addView(
                TouchButton(context, if (detailsExpanded) "返回" else "详情").apply {
                    id = R.id.player_details_navigation
                    textSize = 18f
                    minHeight = dp(48)
                    setPadding(dp(4), 0, dp(4), 0)
                    contentDescription = if (detailsExpanded) "返回歌曲列表" else "歌曲详情、封面与歌词"
                    navigation = this
                },
                LinearLayout.LayoutParams(dp(80), dp(48)).apply { marginStart = dp(8) },
            )
        now.addView(info)
        val timeline = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        timeline.addView(seek, LinearLayout.LayoutParams(-1, dp(if (compact) 48 else 56)))
        val times = LinearLayout(context).apply { id = R.id.player_times }
        times.addView(elapsed, LinearLayout.LayoutParams(0, -2, 1f))
        times.addView(duration, LinearLayout.LayoutParams(0, -2, 1f))
        timeline.addView(times)
        if (!detailsExpanded) {
            details?.let {
                now.addView(
                    it,
                    LinearLayout.LayoutParams(
                            -1,
                            if (spec.landscape) 0 else dp(240),
                            if (spec.landscape) 1f else 0f,
                        )
                        .apply { topMargin = dp(8) },
                )
            }
        }
        if (spec.landscape && !detailsExpanded && details != null) details.placeTimeline(timeline)
        else now.addView(timeline, now.indexOfChild(info) + 1)
        return now
    }

    private fun addLists() {
        val lists = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = Design.surface(Design.panel, dp(24).toFloat(), opaque = true)
            clipToOutline = true
        }
        val tabs = LinearLayout(context).apply {
            id = R.id.player_tabs
            background = LayerDrawable(arrayOf(GradientDrawable().apply { setColor(Design.divider) })).apply {
                setLayerHeight(0, 1)
                setLayerGravity(0, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
            }
        }
        tabs.addView(queueTab, LinearLayout.LayoutParams(0, dp(tabHeight), 1f))
        tabs.addView(
            libraryTab,
            LinearLayout.LayoutParams(0, dp(tabHeight), 1f).apply { marginStart = dp(8) },
        )
        if (!detailsExpanded) lists.addView(tabs)
        tabs.addView(
            sort,
            LinearLayout.LayoutParams(dp(72), dp(tabHeight)).apply { marginStart = dp(8) },
        )
        if (!detailsExpanded) lists.addView(listTitle)
        val frame = FrameLayout(context)
        frame.addView(recycler, FrameLayout.LayoutParams(-1, -1))
        frame.addView(empty, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        if (detailsExpanded) {
            lists.setPadding(
                dp(12),
                if (config.fontScale > 1.3f) dp(6) else dp(12),
                dp(12),
                if (config.fontScale > 1.3f) 0 else dp(12),
            )
            lists.addView(checkNotNull(details), LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            recycler.addItemDecoration(TrackDividers())
            lists.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        playerBody.addView(
            lists,
            if (spec.landscape) LinearLayout.LayoutParams(0, -1, 1.15f)
            else LinearLayout.LayoutParams(-1, 0, 1f),
        )
        root.addView(
            playerBody,
            LinearLayout.LayoutParams(-1, 0, 1f).apply {
                topMargin = dp(if (config.fontScale > 1.3f && detailsExpanded) 7 else 8)
            },
        )
    }

    private inner class TrackDividers : RecyclerView.ItemDecoration() {
        private val paint = Paint().apply { color = Design.divider }

        override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            for (index in 1 until parent.childCount) {
                val row = parent.getChildAt(index)
                if (row.isSelected || parent.getChildAt(index - 1).isSelected) continue
                val y = row.top - dp(4).toFloat()
                canvas.drawLine(dp(if (compact) 42 else 56).toFloat(), y, parent.width - dp(12).toFloat(), y, paint)
            }
        }
    }

    private fun buildFooter() {
        footer.apply {
            id = R.id.player_footer
            setPadding(0, dp(8), 0, 0)
        }
        val row =
            (if (spec.landscape) LinearLayout(context) else BoundedControlRow(context, 480)).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
                gravity = Gravity.CENTER_VERTICAL
            }
        fun addFooter(button: TouchButton) {
            button.minHeight = dp(76)
            button.setPadding(dp(4), 0, dp(4), 0)
            button.maxLines = 1
            val maxSp = if (button == play) 24 else if (compact) 18 else 22
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                button,
                11,
                maxSp,
                1,
                TypedValue.COMPLEX_UNIT_SP,
            )
            row.addView(
                button,
                LinearLayout.LayoutParams(0, dp(76), 1f).apply {
                    if (row.childCount > 0) marginStart = dp(8)
                },
            )
        }
        addFooter(previous)
        addFooter(play)
        addFooter(next)
        footer.addView(row, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
    }
}
