package com.cruisetune.player.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isNotEmpty
import androidx.core.widget.TextViewCompat
import android.util.TypedValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cruisetune.player.CruiseApplication
import com.cruisetune.player.R
import android.content.res.Configuration
import android.os.Parcelable
import com.cruisetune.player.core.*
import com.cruisetune.player.data.LibraryState
import com.cruisetune.player.data.JsonCodec
import com.cruisetune.player.playback.PlaybackService
import com.cruisetune.player.steering.*
import com.cruisetune.player.dashboard.*
import com.cruisetune.player.ui.Design.dp
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.coroutines.resume
import android.view.Choreographer
import java.util.ArrayDeque

@UnstableApi
class MainActivity : CruiseActivity() {
    private val app get() = application as CruiseApplication
    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var library = LibraryState()
    private var navigationRevision = 0L
    private var selectedSource: String? = null
    private var showingQueue = false
    private var preferQueueOnOpen = true
    private lateinit var adapter: TrackAdapter
    private lateinit var title: TextView
    private lateinit var format: TextView
    private lateinit var banner: TextView
    private lateinit var elapsed: TextView
    private lateinit var duration: TextView
    private var details: TrackDetailsView? = null
    private var detailsExpanded = false
    private var listPositionBeforeDetails: Parcelable? = null
    private val detailsBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { setDetailsExpanded(false) }
    }
    private var artworkBitmap: Bitmap? = null
    private var showingLyrics = false
    private val lyricTrack = MutableStateFlow<LyricsRequest?>(null)
    private var lyricsState = LyricsState()
    private val lyricsCache: LyricsCache by viewModels()
    private var activeLyricsKey: String? = null
    private var pendingOffline: String? = null
    private var switchingOrder = false
    private var switchingRepeat = false
    private var pendingRepeatMode: Int? = null
    private var repeatSwitchTimeout: Job? = null
    private lateinit var seek: SeekBar
    private lateinit var play: TouchButton
    private lateinit var previous: TouchButton
    private lateinit var next: TouchButton
    private lateinit var recycler: RecyclerView
    private var pendingListPosition: Parcelable? = null
    private var pendingListStart = false
    private val trackLists = TrackLists()
    private var submittedTracks: List<Track>? = null
    private var renderedQueue = false
    private var libraryListPosition: Parcelable? = null
    private var libraryListSource: String? = null
    private val queueFollower = QueueFollower()
    private lateinit var queueTab: TouchButton
    private lateinit var libraryTab: TouchButton
    private lateinit var listTitle: TextView
    private lateinit var empty: TouchButton
    private lateinit var welcome: WelcomeView
    private lateinit var playerBody: LinearLayout
    private lateinit var footer: FrameLayout
    private var progressDialog: AlertDialog? = null
    private var progressTrack: Track? = null
    private var seekTrack: Track? = null
    private var seekPreviewMs: Long? = null
    private var lastMessage: String? = null
    private var renderedTrack: String? = null
    private var renderedArtworkHash: Int? = null
    private var renderedArtworkBytes: ByteArray? = null
    private var trackPayload: String? = null
    private var trackModel: Track? = null
    private var artworkJob: Job? = null
    private val cacheTrack = MutableStateFlow<Track?>(null)
    private var cacheStatus = TrackCacheStatus(null, "")
    private val panels = java.util.WeakHashMap<AlertDialog, PanelViews>()
    private val sourcePanels = mutableListOf<AlertDialog>()
    private var settingsDialog: AlertDialog? = null
    private enum class SettingsPage(val title: String) {
        ROOT("设置"), PLAYBACK("播放设置"), STORAGE("缓存与离线"), CAR("车辆适配"), DISPLAY("显示与动效"), ABOUT("关于")
    }
    private var settingsPage = SettingsPage.ROOT
    private var settingsHomeScroll = 0
    private val splitSettings get() = resources.configuration.let { it.screenWidthDp >= 560 && it.screenWidthDp > it.screenHeightDp }
    private var settingsMonitor: Job? = null
    private var clearingStream = false
    private var updateOfflineControls: (() -> Unit)? = null
    private val removingDownloads = mutableSetOf<String>()
    private var refreshingAppearance = false

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val localDirectory = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        catch (_: SecurityException) { toast("目录权限未保留，请重新选择"); return@registerForActivityResult }
        closeSourcePanels()
        app.scope.launch {
            val name = withContext(Dispatchers.IO) { DocumentFile.fromTreeUri(this@MainActivity, uri)?.name } ?: "本地音乐"
            val source = MusicSource(stableHash("local", uri.toString()), SourceKind.LOCAL, name, uri.toString())
            selectedSource = source.id; showList(false)
            app.library.addAndScan(source)
        }
    }
    private val quarkLogin = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            closeSourcePanels()
            if (result.data?.getBooleanExtra(QuarkLoginActivity.RECONNECTED, false) == true) {
                toast("原音乐目录已重新连接")
                // Resume the existing queue only when reconnect was requested for this track.
                if (result.data?.getStringExtra(QuarkLoginActivity.RETRY_TRACK) == currentTrack()?.id && currentTrack() != null)
                    command(PlaybackService.RETRY)
            } else { toast("夸克已连接，请选择音乐目录"); showQuarkFolders() }
        }
    }
    private val directLogin = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) { closeSourcePanels();toast("夸克已授权，请选择音乐目录"); showQuarkFolders(SourceKind.QUARK_OPEN) }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Design.configure(app.preferences.getBoolean("dayMode", false), app.preferences.getBoolean("highContrast", false), app.preferences.getBoolean("reduceTransparency", false))
        Design.applySystemBars(window)
        selectedSource = savedInstanceState?.getString("source")
        showingQueue = savedInstanceState?.getBoolean("queue") ?: false
        preferQueueOnOpen = savedInstanceState?.getBoolean("preferQueueOnOpen", false) ?: true
        renderedQueue=showingQueue
        libraryListPosition=savedInstanceState?.getParcelable("libraryListPosition")
        libraryListSource=savedInstanceState?.getString("libraryListSource")
        showingLyrics = app.preferences.getBoolean("showLyrics", false)
        detailsExpanded = savedInstanceState?.getBoolean("detailsOpen") ?: false
        listPositionBeforeDetails = savedInstanceState?.getParcelable("detailsListPosition")
        onBackPressedDispatcher.addCallback(this, detailsBack)
        buildScreen()
        if (savedInstanceState?.getBoolean("settingsOpen") == true) window.decorView.post {
            settingsHomeScroll=savedInstanceState.getInt("settingsHomeScroll")
            val page=SettingsPage.entries.find { it.name==savedInstanceState.getString("settingsPage") }
            showSettings(savedInstanceState.getInt("settingsScroll"),page ?: SettingsPage.ROOT)
        }
        controllerFuture = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java)))
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    renderPlayer()
                    if (!detailsExpanded) renderListStatus()
                }
            }).buildAsync().also { future ->
            future.addListener({
                if (isDestroyed) return@addListener
                runCatching { future.get() }.onSuccess { c ->
                    controller = c
                    trackLists.invalidateQueue()
                    c.addListener(object : Player.Listener {
                        override fun onEvents(player: Player, events: Player.Events) {
                            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) trackLists.invalidateQueue()
                            if (events.contains(Player.EVENT_REPEAT_MODE_CHANGED)) settleRepeatSwitch(player)
                            renderPlayer()
                            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_REPEAT_MODE_CHANGED)) onQueueChanged(player.mediaItemCount)
                        }
                    })
                    // A cold process can restore an activity Bundle; the service owns the once-per-start decision.
                    command(PlaybackService.RESUME_ON_OPEN)
                    renderPlayer(); onQueueChanged(c.mediaItemCount)
                }.onFailure { toast("播放器暂时无法启动，请重新打开应用") }
            }, ContextCompat.getMainExecutor(this))
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    app.library.state.collect { state ->
                        val refreshRows = library.tracks !== state.tracks
                        library = state
                        if (refreshRows && showingQueue) trackLists.invalidateLibrary()
                        if (refreshRows || submittedTracks == null) renderList()
                        else if (!detailsExpanded) renderListStatus()
                        if (state.message != null && state.message != lastMessage) { lastMessage = state.message; toast(state.message) }
                        renderPlayer()
                    }
                }
                launch {
                    cacheStatusFlow(cacheTrack, { app.media.storageStatus(it) }).collect { status ->
                        cacheStatus = status
                        if(status.key == pendingOffline && !status.offline.canDownload)pendingOffline=null
                        if (currentTrack()?.cacheKey == status.key) renderPlayer()
                    }
                }
                launch {
                    lyricsStateFlow(lyricTrack, lyricsCache, lyricsCache.refreshes, app.lyrics::load).collect { state ->
                        lyricsState=state
                        renderDetails()
                    }
                }
                launch { app.playbackMetadata.collect { renderPlayer() } }
                launch {
                    val choreographer = Choreographer.getInstance()
                    while (isActive) {
                        renderProgress()
                        if (controller?.isPlaying == true) suspendCancellableCoroutine<Unit> { continuation ->
                            val frame = Choreographer.FrameCallback { if (continuation.isActive) continuation.resume(Unit) }
                            choreographer.postFrameCallback(frame)
                            continuation.invokeOnCancellation { choreographer.removeFrameCallback(frame) }
                        } else delay(250)
                    }
                }
            }
        }
    }
    private fun statusIcon()=ContextCompat.getDrawable(this,android.R.drawable.ic_dialog_info)?.mutate()?.apply {
        setTint(Design.accent)
        setBounds(0,0,dp(20),dp(20))
    }
    private fun buildScreen() {
        detailsBack.isEnabled=detailsExpanded
        val config = resources.configuration
        val spec = PlayerLayoutSpec.forWindow(config.screenWidthDp, BottomClearance.contentHeightDp(this), config.fontScale)
        val compact = spec.compact
        val pad = if (compact) 12 else 20
        val headerHeight = if (compact) 56 else 80
        val root = LinearLayout(this).apply {
            id = R.id.player_root; orientation = LinearLayout.VERTICAL; setBackgroundColor(Design.background)
            setPadding(dp(pad), dp(6), dp(pad), dp(8))
        }
        BottomClearance.applyTo(root)
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        banner = Design.label(this,"继续你的旅程",if(compact)16f else 18f,Design.accent).apply {
            id=R.id.player_status; maxLines=1; ellipsize=TextUtils.TruncateAt.END; gravity=Gravity.CENTER_VERTICAL
            minHeight=dp(if(compact)56 else 44); isFocusable=true
            setOnClickListener { showPlaybackStatus() }
            contentDescription="播放状态，点按查看详情"
            compoundDrawablePadding=dp(6)
            setCompoundDrawablesRelative(statusIcon(),null,null,null)
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (compact) brand.addView(banner,LinearLayout.LayoutParams(-1,dp(headerHeight)))
        else {
            brand.addView(Design.label(this,"Cruise Tune",28f,bold=true).apply { maxLines=1; ellipsize=TextUtils.TruncateAt.END })
            if(config.fontScale <= 1.3f) brand.addView(Design.label(this,"此刻，听你喜欢",17f,Design.secondary).apply { setPadding(0,dp(4),0,0) })
        }
        header.addView(brand,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(8) })
        fun headerButton(label:String, action:()->Unit) = TouchButton(this,label).apply {
            textSize=if(compact)18f else 22f; minHeight=dp(headerHeight); setPadding(dp(8),0,dp(8),0); maxLines=1; setOnClickListener { action() }
        }
        header.addView(headerButton("来源",::showSources),LinearLayout.LayoutParams(dp(84),dp(headerHeight)))
        header.addView(headerButton("设置",{ showSettings() }),LinearLayout.LayoutParams(dp(84),dp(headerHeight)).apply { marginStart=dp(8) })
        root.addView(header,LinearLayout.LayoutParams(-1,dp(headerHeight)))

        playerBody=LinearLayout(this).apply { orientation=if(spec.landscape)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val now=LinearLayout(this).apply { id=R.id.player_now;orientation=LinearLayout.VERTICAL;setPadding(dp(if(compact)12 else 20),dp(if(compact)8 else 20),dp(if(compact)12 else 20),dp(if(compact)8 else 16));background=Design.surface(Design.panel,dp(24).toFloat()) }
        if(!compact)now.addView(banner,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(12)})
        val info=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        val titles=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        title=Design.label(this,"让旅途有音乐",if(compact)22f else 28f,bold=true).apply{id=R.id.player_title;maxLines=if(compact && spec.landscape)1 else 2;ellipsize=TextUtils.TruncateAt.END;letterSpacing=-.015f}
        format=Design.label(this,"",if(compact)15f else 18f,Design.accent).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
        titles.addView(title)
        if(!compact || !spec.landscape || config.fontScale<=1.3f)titles.addView(format,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(if(compact)4 else 8)})
        info.addView(titles,LinearLayout.LayoutParams(0,-2,1f))
        if(!spec.inlineDetails || detailsExpanded)info.addView(TouchButton(this,if(detailsExpanded)"返回" else "详情").apply {
            id=R.id.player_details_navigation;textSize=18f;minHeight=dp(48);setPadding(dp(4),0,dp(4),0)
            contentDescription=if(detailsExpanded)"返回歌曲列表" else "歌曲详情、封面与歌词"
            setOnClickListener { setDetailsExpanded(!detailsExpanded) }
        },LinearLayout.LayoutParams(dp(80),dp(48)).apply { marginStart=dp(8) })
        now.addView(info)
        seek=SeekBar(this).apply{
            id=R.id.player_seek;max=10000;minimumHeight=dp(if(compact)48 else 64);contentDescription="播放进度"
            styleForPlayback()
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(seekBar:SeekBar){seekTrack=currentTrack();previewSeek(seekBar.progress)}
                override fun onStopTrackingTouch(seekBar:SeekBar){finishSeek(seekBar.progress)}
                override fun onProgressChanged(seekBar:SeekBar,progress:Int,fromUser:Boolean){if(fromUser)previewSeek(progress)}
            })
        }
        val timeline=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        timeline.addView(seek,LinearLayout.LayoutParams(-1,dp(if(compact)48 else 56)))
        val times=LinearLayout(this).apply{id=R.id.player_times}
        elapsed=Design.label(this,"0:00",if(compact)16f else 18f,Design.secondary)
        // Keep the time row height stable when the unknown-duration label is longer
        // than a formatted timestamp; this prevents it from squeezing lyric content.
        duration=Design.label(this,"时长未知",if(compact)16f else 18f,Design.secondary).apply{gravity=Gravity.END or Gravity.CENTER_VERTICAL;contentDescription="总时长未知"}
        times.addView(elapsed,LinearLayout.LayoutParams(0,-2,1f));times.addView(duration,LinearLayout.LayoutParams(0,-2,1f));timeline.addView(times)
        details = if(spec.inlineDetails && !detailsExpanded) TrackDetailsView(this,::toggleLyrics,::keepCurrentOffline,::togglePlaybackOrder,::toggleQueueLoop).also {
            now.addView(it,LinearLayout.LayoutParams(-1,if(spec.landscape)0 else dp(240),if(spec.landscape)1f else 0f).apply {
                topMargin=dp(8)
            })
        } else null
        if(spec.landscape && details!=null)details?.placeTimeline(timeline)
        else now.addView(timeline,now.indexOfChild(info)+1)
        val playbackColumn = if(spec.landscape) LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            addView(now,LinearLayout.LayoutParams(-1,0,1f))
            playerBody.addView(this,LinearLayout.LayoutParams(0,-1,1f).apply{marginEnd=dp(16)})
        } else null
        if(!spec.landscape)playerBody.addView(now,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})

        val lists=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val tabs=LinearLayout(this).apply{id=R.id.player_tabs}
        val tabHeight=if(compact)56 else 64
        queueTab=TouchButton(this,"队列").apply{minHeight=dp(tabHeight);textSize=20f;setPadding(dp(8),0,dp(8),0);maxLines=1;setOnClickListener{showList(true)}}
        libraryTab=TouchButton(this,"曲库").apply{minHeight=dp(tabHeight);textSize=20f;setPadding(dp(8),0,dp(8),0);maxLines=1;setOnClickListener{showList(false)}}
        tabs.addView(queueTab,LinearLayout.LayoutParams(0,dp(tabHeight),1f));tabs.addView(libraryTab,LinearLayout.LayoutParams(0,dp(tabHeight),1f).apply{marginStart=dp(8)});if(!detailsExpanded)lists.addView(tabs)
        tabs.addView(TouchButton(this,"排序").apply {
            id=R.id.player_sort;minHeight=dp(tabHeight);textSize=18f;setPadding(dp(4),0,dp(4),0);maxLines=1
            setOnClickListener { showTrackSort() }
        },LinearLayout.LayoutParams(dp(72),dp(tabHeight)).apply { marginStart=dp(8) })
        listTitle=Design.label(this,"还没有音乐",if(compact)16f else 19f,Design.secondary).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END;setPadding(dp(4),dp(if(compact)6 else 12),0,dp(if(compact)4 else 8))};if(!detailsExpanded)lists.addView(listTitle)
        val frame=FrameLayout(this)
        adapter=TrackAdapter(compact){track ->
            if(showingQueue){val c=controller?:return@TrackAdapter;val index=(0 until c.mediaItemCount).firstOrNull{c.getMediaItemAt(it).mediaId==track.id};if(index!=null){c.seekTo(index,0);c.prepare();c.play()}}
            else{showList(true);command(PlaybackService.PLAY_TRACK,Bundle().apply{putString("trackId",track.id);selectedSource?.let{putString("sourceId",it)}})}
            askNotificationPermission()
        }
        recycler=RecyclerView(this).apply{id=R.id.player_list;layoutManager=LinearLayoutManager(this@MainActivity);adapter=this@MainActivity.adapter;itemAnimator=null;clipToPadding=true}
        submittedTracks=null
        queueFollower.bind(recycler,adapter)
        frame.addView(recycler,FrameLayout.LayoutParams(-1,-1))
        empty=TouchButton(this,"添加音乐目录").apply {
            textSize=if(compact)18f else 22f
            setOnClickListener {
                when {
                    showingQueue && library.tracks.any { selectedSource==null || it.sourceId==selectedSource } -> showList(false)
                    library.tracks.isNotEmpty() -> showAllMusic()
                    library.scanning == null -> showAddSource()
                }
            }
        }
        frame.addView(empty,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER))
        if(detailsExpanded) {
            lists.background=Design.surface(Design.panel,dp(24).toFloat());lists.setPadding(dp(12),if(config.fontScale>1.3f)dp(6) else dp(12),dp(12),if(config.fontScale>1.3f)0 else dp(12))
            details=TrackDetailsView(this,::toggleLyrics,::keepCurrentOffline,::togglePlaybackOrder,::toggleQueueLoop).also { lists.addView(it,LinearLayout.LayoutParams(-1,0,1f)) }
        } else lists.addView(frame,LinearLayout.LayoutParams(-1,0,1f))
        playerBody.addView(lists,if(spec.landscape)LinearLayout.LayoutParams(0,-1,1.15f)else LinearLayout.LayoutParams(-1,0,1f))
        root.addView(playerBody,LinearLayout.LayoutParams(-1,0,1f).apply{topMargin=dp(if(config.fontScale>1.3f && detailsExpanded)7 else 8)})

        footer=FrameLayout(this).apply{id=R.id.player_footer;setPadding(0,dp(8),0,0)}
        val row=(if(spec.landscape)LinearLayout(this)else BoundedControlRow(this,480)).apply{orientation=LinearLayout.HORIZONTAL;isBaselineAligned=false;gravity=Gravity.CENTER_VERTICAL}
        fun addFooter(button:TouchButton) {
            button.minHeight=dp(76)
            button.setPadding(dp(4),0,dp(4),0)
            button.maxLines=1
            val maxSp=if(button==play)24 else if(compact)18 else 22
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(button,11,maxSp,1,TypedValue.COMPLEX_UNIT_SP)
            row.addView(button,LinearLayout.LayoutParams(0,dp(76),1f).apply {
                if(row.childCount>0)marginStart=dp(8)
            })
        }
        previous=TouchButton(this,"上一首").apply{id=R.id.player_previous;textSize=if(compact)18f else 22f;setOnClickListener{controller?.let{if(it.hasPreviousMediaItem())it.seekToPreviousMediaItem()else it.seekTo(0)}}}
        next=TouchButton(this,"下一首").apply{id=R.id.player_next;textSize=if(compact)18f else 22f;setOnClickListener{controller?.seekToNextMediaItem()}}
        play=TouchButton(this,"播放",true).apply {
            id=R.id.player_play
            setOnClickListener { performPlaybackAction() }
        }
        updatePlaybackAction(if(library.tracks.isEmpty())PlaybackAction.ADD else PlaybackAction.PLAY)
        addFooter(previous);addFooter(play);addFooter(next)
        footer.addView(row,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER))
        if(spec.landscape)playbackColumn!!.addView(footer,LinearLayout.LayoutParams(-1,-2))
        else root.addView(footer,LinearLayout.LayoutParams(-1,-2))
        welcome=WelcomeView(this).apply {
            configure(spec.landscape,cloudActionLabel(),::openCloudSource) { localDirectory.launch(null) }
        }
        root.addView(welcome,LinearLayout.LayoutParams(-1,0,1f).apply { topMargin=dp(8) })
        welcome.visibility=View.GONE
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
    }
    private fun showAllMusic() {
        selectedSource=null
        if(detailsExpanded)setDetailsExpanded(false)
        showList(false)
    }
    private fun playbackAction(): PlaybackAction {
        val c=controller
        val noQueue=(c?.mediaItemCount ?: 0)==0
        val filter=selectedSource
        return PlaybackAction.choose(c?.playerError!=null,c?.sessionExtras?.getBoolean("needsLogin")==true,
            !noQueue && c?.playWhenReady==true,noQueue && library.tracks.isEmpty(),!noQueue && (c?.currentPosition ?: 0)>0,
            ended=!noQueue && c?.playbackState==Player.STATE_ENDED,
            emptySelection=noQueue && filter!=null && library.tracks.isNotEmpty() && libraryTracks().isEmpty(),
            scanning=library.scanning!=null)
    }
    private fun performPlaybackAction() {
        val c=controller
        when(val action=playbackAction()) {
            PlaybackAction.RECONNECT -> reconnectCurrentSource()
            PlaybackAction.RETRY -> { showList(true);command(PlaybackService.RETRY);askNotificationPermission() }
            PlaybackAction.PAUSE -> c?.pause()
            PlaybackAction.ADD -> showAddSource()
            PlaybackAction.LIBRARY -> showAllMusic()
            PlaybackAction.SCANNING -> Unit
            PlaybackAction.PLAY, PlaybackAction.RESUME, PlaybackAction.REPLAY -> {
                if(c==null) { toast("播放器正在连接，请稍后重试");return }
                if(c.mediaItemCount>0) {
                    showList(true)
                    if(action==PlaybackAction.REPLAY)c.seekTo(0)
                    c.prepare()
                    c.play()
                } else {
                    val track=libraryTracks().firstOrNull() ?: return
                    showList(true)
                    command(PlaybackService.PLAY_TRACK,Bundle().apply {
                        putString("trackId",track.id)
                        selectedSource?.let { putString("sourceId",it) }
                    })
                }
                askNotificationPermission()
            }
        }
    }
    private fun updatePlaybackAction(action:PlaybackAction) {
        play.isEnabled=action!=PlaybackAction.SCANNING
        play.updateText(action.label)
        play.contentDescription=action.description
    }
    private fun showList(queue: Boolean) {
        // An explicit tab/source/play action wins over delayed queue restoration.
        navigationRevision++
        preferQueueOnOpen = false
        showingQueue = queue
        if (isDestroyed) return
        renderList()
        updatePlaybackAction(playbackAction())
        if (queue) queueFollower.revealCurrent()
    }
    private fun onQueueChanged(itemCount: Int) {
        // The session can connect before its saved queue has loaded. An initial empty
        // timeline is not a final decision; follow its first nonempty update only once.
        if (preferQueueOnOpen && itemCount > 0) {
            preferQueueOnOpen = false
            showingQueue = true
        }
        renderList()
    }
    private fun renderList() {
        if (!::adapter.isInitialized || detailsExpanded) return
        if(showingQueue!=renderedQueue) {
            recycler.stopScroll()
            if(showingQueue) {
                libraryListPosition=if(pendingListStart)null else pendingListPosition ?: recycler.layoutManager?.onSaveInstanceState()
                libraryListSource=selectedSource
                pendingListPosition=null;pendingListStart=false
            } else {
                pendingListPosition=libraryListPosition.takeIf { libraryListSource==selectedSource }
                pendingListStart=pendingListPosition==null
            }
            renderedQueue=showingQueue
        }
        queueTab.selectedState(showingQueue); libraryTab.selectedState(!showingQueue)
        val c = controller
        val tracks = when {
            !showingQueue -> libraryTracks()
            c == null -> emptyList()
            else -> trackLists.queue(c.mediaItemCount) { index ->
                c.getMediaItemAt(index).mediaMetadata.extras?.getString("track")
            }
        }
        queueFollower.update(showingQueue,c?.currentMediaItem?.mediaId,tracks)
        val listAdapter=adapter;val listView=recycler
        fun committed() {
            if(adapter!==listAdapter || recycler!==listView || listAdapter.currentList!=submittedTracks)return
            if(pendingListStart)(listView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0,0)
            else pendingListPosition?.let { listView.layoutManager?.onRestoreInstanceState(it) }
            pendingListPosition=null;pendingListStart=false
            queueFollower.onListCommitted()
        }
        // Compare with the last submission: an obsolete in-flight diff must not replace a newer view.
        if(submittedTracks!=tracks) { submittedTracks=tracks;listAdapter.submitList(tracks) { committed() } }
        else if(listAdapter.currentList==tracks)committed()
        adapter.updatePlayback(c?.currentMediaItem?.mediaId, playbackLabel(c))
        renderListStatus()
    }

    private fun renderListStatus() {
        val tracks = submittedTracks ?: return
        val c = controller
        adapter.updateMissing(c?.sessionExtras?.getStringArrayList("missingTrackIds")?.toSet() ?: emptySet())
        empty.visibility = if (tracks.isEmpty()) View.VISIBLE else View.GONE
        val scanning=library.scanning!=null
        empty.isEnabled=!scanning || library.tracks.isNotEmpty()
        empty.text=when {
            showingQueue && library.tracks.isNotEmpty() -> "队列为空 · 去曲库选歌"
            library.tracks.isNotEmpty() -> "目录为空 · 查看全部音乐"
            scanning -> "正在读取目录 · ${library.scannedCount} 首"
            else -> "添加音乐目录"
        }
        if(scanning) {
            listTitle.text="正在读取目录 · ${library.scannedCount} 首"
            listTitle.contentDescription=listTitle.text
        } else {
            val name = if(showingQueue) "队列" else library.sources.find { it.id == selectedSource }?.title ?: "曲库"
            val repeatMode = pendingRepeatMode ?: c?.repeatMode ?: Player.REPEAT_MODE_OFF
            listTitle.text = "$name · ${tracks.size} 首"
            listTitle.contentDescription = "${PlaybackModes.description(c?.sessionExtras?.getBoolean("shuffled")==true,repeatMode)}，$name，${tracks.size} 首"
        }
    }
    private fun trackSort() = TrackSort.fromPreference(app.preferences.getString(TrackSort.PREFERENCE, null))
    private fun libraryTracks() = trackLists.library(library.tracks, selectedSource, trackSort())
    private fun showTrackSort() {
        val (dialog, content) = panel(if (showingQueue) "队列排序" else "曲库排序")
        paragraph(content, if (showingQueue) "调整播放队列顺序，保留当前歌曲和播放进度。" else "选择歌曲排列方式，点播时按此顺序建立队列。")
        val selected = if (!showingQueue) trackSort() else {
            val extras = controller?.sessionExtras
            if (extras?.getBoolean("shuffled") == true) null
            else extras?.getString("queueSort")?.let(TrackSort::fromPreference)
        }
        if (showingQueue && controller?.sessionExtras?.getBoolean("shuffled") == true) paragraph(content,"当前为随机播放，选择排序后将按所选顺序播放。")
        val choices = RadioGroup(this)
        content.addView(choices)
        TrackSort.entries.forEach { order ->
            choices.addView(RadioButton(this).apply {
                id=View.generateViewId();text=order.label;textSize=21f;minHeight=dp(64);maxLines=2
                setTextColor(Design.text);isChecked=order == selected
                buttonTintList=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(Design.accent,Design.secondary))
                setOnClickListener {
                    if (showingQueue) command(PlaybackService.SORT_QUEUE, Bundle().apply { putString("sort", order.name) })
                    else {
                        app.preferences.edit().putString(TrackSort.PREFERENCE, order.name).apply()
                        renderList()
                    }
                    dialog.dismiss()
                }
            },RadioGroup.LayoutParams(-1,-2))
        }
        showPanel(dialog)
    }
    private fun renderPlayer() {
        if (!::title.isInitialized) return
        val c = controller ?: return
        val onboarding=c.mediaItemCount==0 && library.sources.isEmpty() && library.tracks.isEmpty() && library.scanning==null && !detailsExpanded
        if(onboarding)welcome.updateCloudLabel(cloudActionLabel())
        welcome.visibility=if(onboarding)View.VISIBLE else View.GONE
        playerBody.visibility=if(onboarding)View.GONE else View.VISIBLE
        footer.visibility=playerBody.visibility
        if(banner.isClickable==onboarding) {
            banner.isClickable=!onboarding
            banner.isFocusable=!onboarding
            val icon=if(onboarding)null else statusIcon()
            banner.setCompoundDrawablesRelative(icon,null,null,null)
        }
        val item = c.currentMediaItem
        val id = item?.mediaId
        val track = currentTrack()
        if(progressDialog!=null && progressTrack!=track)progressDialog?.dismiss()
        val metadata = currentMetadata()
        title.updateText(item?.mediaMetadata?.title ?: "让旅途有音乐")
        cacheTrack.value = track
        activeLyricsKey=track?.lyricsKey
        lyricTrack.value = if(showingLyrics && details != null && track != null) LyricsRequest(track,metadata?.lyrics) else null
        val status = if (track == null) "" else if (cacheStatus.key == track.cacheKey) cacheStatus.text else "正在检查缓存"
        format.updateText(if (track == null) "" else "${track.relativePath.substringAfterLast('.', "音频").uppercase()} · $status")
        if (renderedTrack != id) {
            seekPreviewMs=null
            artworkJob?.cancel()
            renderedTrack = id; artworkBitmap=null;renderedArtworkHash = null; renderedArtworkBytes = null
            details?.showArtwork(id,null)
        }
        val artwork = metadata?.mediaMetadata?.artworkData?.takeIf { it.size < 12 * 1024 * 1024 }
        if(artwork==null && renderedArtworkBytes!=null) {
            artworkJob?.cancel()
            artworkBitmap=null;renderedArtworkHash=null;renderedArtworkBytes=null
            details?.showArtwork(id,null)
        }
        artwork?.takeIf { it !== renderedArtworkBytes }?.let { bytes ->
            renderedArtworkBytes = bytes
            val hash = bytes.contentHashCode()
            if (renderedArtworkHash != hash) {
                renderedArtworkHash = hash; artworkJob?.cancel()
                artworkJob = lifecycleScope.launch {
                    val bitmap = withContext(Dispatchers.IO) {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(bounds.outWidth, bounds.outHeight) / 512).coerceAtLeast(1) }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    }
                    if (renderedTrack == id && renderedArtworkBytes === bytes) {
                        artworkBitmap=bitmap
                        details?.showArtwork(id,bitmap)
                    }
                }
            }
        }
        renderProgress()
        updatePlaybackAction(playbackAction())
        previous.isEnabled = c.mediaItemCount > 0
        next.isEnabled = c.hasNextMediaItem()
        banner.updateText(c.sessionExtras.getString("recoveryStatus") ?: c.sessionExtras.getString("error") ?: when {
            c.playerError != null -> readableError(c.playerError?.cause ?: c.playerError!!)
            c.playWhenReady && c.playbackState == Player.STATE_BUFFERING -> "正在缓冲"
            c.isPlaying -> "正在播放"
            item != null && c.playbackState == Player.STATE_ENDED -> "播放结束"
            onboarding -> "Cruise Tune"
            item != null -> "继续上次播放 · ${time(c.currentPosition)}"
            else -> "继续你的旅程"
        })
        banner.contentDescription = if(onboarding)banner.text else "播放状态：${banner.text}，点按查看完整详情"
        renderDetails()
        updateOfflineControls?.invoke()
        adapter.updatePlayback(id, playbackLabel(c))
    }
    private fun renderDetails() {
        val c=controller
        val metadata=app.playbackMetadata.value.forTrack(c?.currentMediaItem?.mediaId)?.mediaMetadata
        val track=currentTrack()
        val storage=if(track?.cacheKey == cacheStatus.key)cacheStatus.offline else OfflineState.UNAVAILABLE
        val offline=if(track != null && pendingOffline == track.cacheKey)OfflineState.DOWNLOADING else storage
        val state=if(track==null)LyricsState() else if(lyricsState.key == activeLyricsKey)lyricsState
            else lyricsCache.get(activeLyricsKey) ?: LyricsState(activeLyricsKey,message="正在读取歌词…")
        details?.let {
            it.showArtwork(track?.id,artworkBitmap)
            it.update(metadata?.artist?.toString(),metadata?.albumTitle?.toString(),showingLyrics,state,
                displayedPosition(),track != null,offline,cacheStatus.text)
            val available = (c?.mediaItemCount ?: 0)>0
            it.updateOrder(c?.sessionExtras?.getBoolean("shuffled")==true,available,switchingOrder)
            it.updateRepeat(pendingRepeatMode ?: c?.repeatMode ?: Player.REPEAT_MODE_OFF,available,switchingRepeat)
        }
    }
    private fun togglePlaybackOrder() {
        val c=controller ?: return
        if(switchingOrder || c.mediaItemCount==0)return
        switchingOrder=true;renderDetails()
        try {
            val result=c.sendCustomCommand(SessionCommand(PlaybackService.SHUFFLE,Bundle.EMPTY),Bundle.EMPTY)
            result.addListener({
                switchingOrder=false
                if(!isDestroyed) {
                    val succeeded=runCatching { result.get().resultCode==androidx.media3.session.SessionResult.RESULT_SUCCESS }.getOrDefault(false)
                    if(!succeeded)toast("播放顺序暂时无法切换，请重试")
                    renderPlayer();renderList()
                }
            },ContextCompat.getMainExecutor(this))
        } catch (_: Exception) {
            switchingOrder=false;renderDetails();toast("播放顺序暂时无法切换，请重试")
        }
    }
    private fun toggleQueueLoop() {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return
        val target = PlaybackModes.toggleQueueLoop(pendingRepeatMode ?: c.repeatMode)
        pendingRepeatMode = target
        switchingRepeat = true
        renderDetails()
        repeatSwitchTimeout?.cancel()
        repeatSwitchTimeout = lifecycleScope.launch {
            delay(1200)
            if (pendingRepeatMode == target) {
                if (c.repeatMode == target) {
                    settleRepeatSwitch(c)
                    renderPlayer(); renderList()
                }
                else failRepeatSwitch()
            }
        }
        try {
            c.repeatMode = target
        } catch (_: Exception) {
            failRepeatSwitch()
        }
    }
    private fun settleRepeatSwitch(player: Player) {
        val target = pendingRepeatMode ?: return
        if (player.repeatMode != target) return
        repeatSwitchTimeout?.cancel(); repeatSwitchTimeout = null
        pendingRepeatMode = null; switchingRepeat = false
    }
    private fun failRepeatSwitch() {
        repeatSwitchTimeout?.cancel(); repeatSwitchTimeout = null
        pendingRepeatMode = null; switchingRepeat = false
        toast("循环暂时无法切换，请重试")
        renderPlayer(); renderList()
    }
    private fun currentMetadata() = app.playbackMetadata.value.forTrack(controller?.currentMediaItem?.mediaId)
    private fun toggleLyrics() {
        showingLyrics=!showingLyrics
        app.preferences.edit().putBoolean("showLyrics",showingLyrics).apply()
        renderPlayer()
    }
    private fun showTrackDetails() = setDetailsExpanded(true)
    private fun setDetailsExpanded(expanded: Boolean) {
        if(detailsExpanded==expanded)return
        if(expanded)listPositionBeforeDetails=recycler.layoutManager?.onSaveInstanceState()
        else pendingListPosition=listPositionBeforeDetails
        navigationRevision++
        detailsExpanded=expanded;seekPreviewMs=null;seekTrack=null
        buildScreen();renderList();renderPlayer()
    }
    private fun displayedPosition(): Long = seekPreviewMs ?: controller?.currentPosition ?: 0
    private fun previewSeek(progress: Int) {
        if(seekTrack==null)seekTrack=currentTrack()
        if(seekTrack!=currentTrack())return
        seekPreviewMs=knownDuration()*progress/10000
        renderProgress()
    }
    private fun finishSeek(progress: Int) {
        val total=knownDuration()
        seekPreviewMs=null
        if(total>0 && seekTrack!=null && seekTrack==currentTrack())controller?.seekTo(total*progress/10000)
        seekTrack=null
        renderPlayer()
    }
    private fun renderProgress() {
        if (!::seek.isInitialized) return
        val c = controller ?: return
        val total = knownDuration()
        seek.isEnabled = total > 0
        // Keep the track legible while the duration is loading; the disabled tint and
        // accessibility description communicate that seeking is temporarily unavailable.
        seek.alpha = 1f
        seek.contentDescription = if(total > 0) "播放进度" else "播放进度，等待加载时长，已恢复至 ${time(c.currentPosition)}"
        if (seekPreviewMs == null) {
            seek.progress = if(total > 0) (c.currentPosition * 10000 / total).toInt().coerceIn(0,10000) else 0
        }
        elapsed.updateText(time(displayedPosition()))
        val durationLabel = if (total > 0) time(total) else "时长未知"
        duration.updateText(durationLabel)
        duration.contentDescription = if (total > 0) "总时长 $durationLabel" else "总时长未知"
        renderLyricsAt(displayedPosition())
    }
    private fun renderLyricsAt(position:Long) {
        if(showingLyrics && lyricsState.key == activeLyricsKey) {
            details?.updateLyrics(lyricsState,position)
        }
    }
    private fun showPlaybackStatus() {
        val (dialog, content) = panel("播放状态")
        paragraph(content, banner.text.toString())
        controller?.let { c ->
            paragraph(content,PlaybackModes.description(c.sessionExtras.getBoolean("shuffled"),pendingRepeatMode ?: c.repeatMode))
            currentTrack()?.let { track ->
                section(content,track.title)
                action(content,"调整播放进度") {
                    dialog.dismiss()
                    if(currentTrack()==track)showProgressDialog(track) else toast("歌曲已切换，请重新打开播放状态")
                }.isEnabled=knownDuration()>0
                action(content,"重试当前歌曲") {
                    dialog.dismiss()
                    if(currentTrack()==track)command(PlaybackService.RETRY) else toast("歌曲已切换，请重新打开播放状态")
                }
            }
        }
        showPanel(dialog)
    }
    private fun showProgressDialog(track: Track) {
        val total=knownDuration()
        if(total<=0)return
        val (dialog,content)=panel("播放进度")
        progressDialog=dialog
        progressTrack=track
        dialog.setOnDismissListener {
            if(progressDialog===dialog) { progressDialog=null;progressTrack=null }
        }
        paragraph(content,track.title)
        val position=controller?.currentPosition ?: 0
        val label=Design.label(this,time(position),24f)
        content.addView(label)
        val slider=SeekBar(this).apply {
            styleForPlayback()
            contentDescription="调整播放进度"
            max=10000
            progress=(position*max/total).toInt().coerceIn(0,max)
            setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    if(progressDialog===dialog && track==currentTrack())controller?.seekTo(knownDuration()*seekBar.progress/max)
                }
                override fun onProgressChanged(seekBar: SeekBar,value: Int,fromUser: Boolean) {
                    label.text=time(total*value/max)
                }
            })
        }
        content.addView(slider,LinearLayout.LayoutParams(-1,dp(76)))
        showPanel(dialog)
    }
    private fun showRepeatModePicker() {
        val c = controller ?: return
        PlaybackModes.show(this,c.repeatMode) { mode -> c.repeatMode=mode; renderPlayer(); renderList() }
    }
    private fun knownDuration(): Long = controller?.duration?.takeIf { it > 0 && it != C.TIME_UNSET }
        ?: currentTrack()?.durationMs?.takeIf { it > 0 } ?: 0
    private fun playbackLabel(c: Player?): String = when {
        c?.playerError != null -> "播放失败"
        c?.playbackState == Player.STATE_ENDED -> "播放结束"
        c?.isPlaying == true -> "正在播放"
        c?.playWhenReady == true && c.playbackState == Player.STATE_BUFFERING -> "正在缓冲"
        else -> "已暂停"
    }
    private fun command(action: String, args: Bundle = Bundle.EMPTY) { controller?.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args) }
    private fun currentTrack(): Track? {
        val value = controller?.currentMediaItem?.mediaMetadata?.extras?.getString("track")
        if (value != trackPayload) { trackPayload = value; trackModel = value?.let { runCatching { JsonCodec.decode(it) }.getOrNull() } }
        return trackModel
    }
    private fun TextView.updateText(value: CharSequence) { if (!TextUtils.equals(text, value)) text = value }
    private fun keepCurrentOffline() {
        val track = currentTrack() ?: return
        if(pendingOffline==track.cacheKey)return
        try {
            app.media.keepOffline(track);pendingOffline=track.cacheKey;renderDetails();askNotificationPermission();toast("已加入离线下载")
            lifecycleScope.launch {
                delay(5000)
                if(pendingOffline==track.cacheKey) { pendingOffline=null;renderDetails();updateOfflineControls?.invoke() }
            }
        } catch (e: Exception) { pendingOffline=null;renderDetails();toast(readableError(e)) }
    }
    private fun showSources() {
        if(detailsExpanded)setDetailsExpanded(false)
        val (dialog,content)=panel("音乐来源",860,source=true)
        val sources=library.sourcePresentations()
        val footer=panels.getValue(dialog).footer
        if(sources.isEmpty()) {
            paragraph(content,"还没有音乐目录。选择本地文件夹或连接夸克网盘。")
            action(content,"添加音乐目录",click=::showAddSource)
            action(content,"账号管理",click=::showAccountManagement)
        } else {
            val compact=resources.configuration.screenWidthDp<540
            for(item in sources) {
                val source=item.source
                val row=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
                val select=TouchButton(this,item.name).apply {
                    text=item.label()
                    gravity=Gravity.START or Gravity.CENTER_VERTICAL
                    textSize=if(compact)18f else 20f
                    maxLines=if(compact)3 else 2
                    selectedState(source.id==selectedSource)
                    contentDescription=item.description
                    setOnClickListener {
                        selectedSource=source.id
                        showList(false)
                        closeSourcePanels()
                    }
                }
                row.addCell(select)
                val tools=LinearLayout(this)
                val manage=TouchButton(this,"管理").apply {
                    fitPanelLabel()
                    contentDescription="管理：${item.name}"
                    setOnClickListener { showSourceManagement(item) }
                }
                val remove=TouchButton(this,"移除目录",destructive=true).apply {
                    fitPanelLabel(17)
                    contentDescription="移除目录：${item.name}"
                    setOnClickListener { confirmSourceRemoval(item) }
                }
                tools.addCell(manage,.76f)
                tools.addCell(remove)
                if(!compact)row.addView(tools,LinearLayout.LayoutParams(dp(if(resources.configuration.fontScale>1.3f)212 else 188),-2).apply { marginStart=dp(8) })
                content.addView(row,LinearLayout.LayoutParams(-1,-2).apply { if(content.isNotEmpty())topMargin=dp(12) })
                if(compact)content.addView(tools,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(8) })
            }
            footer.visibility=View.VISIBLE
            val buttons=LinearLayout(this)
            fun option(label:String,primary:Boolean=false,click:()->Unit) {
                buttons.addCell(TouchButton(this,label,primary).apply {
                    fitPanelLabel()
                    setOnClickListener { click() }
                })
            }
            option("全部音乐") { closeSourcePanels();showAllMusic() }
            option(if(compact)"添加目录" else "添加音乐目录",true,::showAddSource)
            option("账号管理",click=::showAccountManagement)
            footer.addView(buttons)
        }
        if(packageName.endsWith(".authcheck") && app.preferences.contains("quarkDirectAccount")) {
            section(content,"验证工具")
            action(content,"检查新授权") { closeSourcePanels();checkDirectAuthorization() }
            action(content,"检查后3首缓存") { closeSourcePanels();checkLookAheadCache() }
        }
        showPanel(dialog)
    }
    private fun showSourceManagement(item:SourcePresentation) {
        val (dialog,content)=panel("目录管理",closeLabel="返回",source=true)
        section(content,item.name)
        paragraph(content,item.details)
        action(content,"刷新音乐目录") {
            closeSourcePanels()
            app.scope.launch { app.library.scan(item.source);lyricsCache.invalidate() }
        }
        action(content,"移除音乐目录",destructive=true) { confirmSourceRemoval(item) }
        showPanel(dialog)
    }
    private fun confirmSourceRemoval(item:SourcePresentation) {
        val source=item.source
        val impact="移除此目录的本机曲库、队列条目和离线缓存。原始音乐文件和其他目录不受影响。"
        confirmLocalRemoval("移除 ${item.name}","${item.details}\n$impact") {
            if(controller==null) { toast("播放器正在连接，请稍后重试");return@confirmLocalRemoval }
            closeSourcePanels()
            if(selectedSource==source.id)selectedSource=null
            command(PlaybackService.REMOVE_SOURCE,Bundle().apply { putString("sourceId",source.id) })
        }
    }
    private fun cloudActionLabel() = if(app.preferences.contains("quarkAccount")) "夸克网盘目录" else "连接夸克网盘"
    private fun openCloudSource() {
        if(app.preferences.contains("quarkAccount"))showQuarkFolders() else launchWebLogin(null)
    }
    private fun showAddSource() {
        val (dialog, content)=panel("添加音乐目录",closeLabel="返回",source=true)
        action(content,cloudActionLabel()) { openCloudSource() }
        action(content,"本地音乐目录") { localDirectory.launch(null) }
        showPanel(dialog)
    }
    private fun showAccountManagement() {
        val (dialog,content)=panel("账号管理",closeLabel="返回",source=true)
        paragraph(content,if(app.preferences.contains("quarkAccount")) "网页登录已连接，选择音乐目录时会复用已保存的登录状态。" else "默认使用网页扫码登录，连接后即可选择音乐目录。")
        if(app.preferences.contains("quarkAccount"))action(content,"夸克网盘目录") { showQuarkFolders() }
        action(content,if(app.preferences.contains("quarkAccount")) "重新扫码登录" else "扫码登录夸克") { launchWebLogin(app.preferences.getString("quarkAccount", null)) }
        section(content,"其他登录方式")
        if(app.preferences.contains("quarkDirectAccount") && app.openConnections.directConfigured)action(content,"Token 授权目录") { showQuarkFolders(SourceKind.QUARK_OPEN) }
        val supported=app.openConnections.directConfigured
        action(content,if(app.preferences.contains("quarkDirectAccount")) "重新 Token 授权" else "使用 Token 授权") {
            launchTokenLogin()
        }.isEnabled=supported
        if(!supported)paragraph(content,"本安装包未配置 Token 授权，请使用上方的网页扫码登录。")
        app.preferences.getString("quarkDirectAccount",null)?.let { account ->
            action(content,"移除 Token 授权与目录",destructive=true) {
                confirmLocalRemoval("移除本机 Token 授权", "清除本机 Token 凭证、对应音乐目录、队列条目和离线缓存。网页登录和网盘文件不受影响。") {
                    if(controller==null) { toast("播放器正在连接，请稍后重试");return@confirmLocalRemoval }
                    closeSourcePanels()
                    selectedSource = null
                    command(PlaybackService.DISCONNECT_TOKEN, Bundle().apply { putString("accountId", account) })
                }
            }
        }
        showPanel(dialog)
    }
    private fun confirmLocalRemoval(title: String, message: String, action: () -> Unit) =
        confirmAction(title,message,"移除",action)
    private fun confirmAction(title: String, message: String, confirm: String, action: () -> Unit) {
        val dialog = AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton("取消",null).setPositiveButton(confirm) { _, _ -> action() }.create()
        dialog.window?.setWindowAnimations(0); dialog.show(); Design.styleDialog(dialog,this,destructive=true)
    }
    private fun launchTokenLogin() {
        if(!app.openConnections.directConfigured) {
            toast("本安装包未配置 Token 授权，请使用网页扫码登录")
            return
        }
        directLogin.launch(Intent(this,QuarkDirectLoginActivity::class.java))
    }
    private fun launchWebLogin(account: String?, retryTrack: String? = null) {
        quarkLogin.launch(Intent(this, QuarkLoginActivity::class.java).apply {
            account?.let { putExtra(QuarkLoginActivity.RECONNECT_ACCOUNT, it) }
            retryTrack?.let { putExtra(QuarkLoginActivity.RETRY_TRACK, it) }
        })
    }
    private fun reconnectCurrentSource() {
        val track = currentTrack() ?: return
        val source = library.sources.firstOrNull { it.id == track.sourceId } ?: run { showSources(); return }
        when (source.kind) {
            SourceKind.QUARK -> launchWebLogin(source.accountId, track.id)
            SourceKind.QUARK_OPEN -> launchTokenLogin()
            SourceKind.LOCAL -> showSources()
        }
    }
    private fun showQuarkFolders(kind: SourceKind = SourceKind.QUARK) {
        val account = app.preferences.getString(if (kind == SourceKind.QUARK_OPEN) "quarkDirectAccount" else "quarkAccount", null) ?: return
        val (dialog, content) = panel("选择夸克目录",820,closeLabel="",source=true)
        val path = Design.label(this, "全部文件", 21f, Design.accent)
        content.addView(path)
        val note = Design.label(this, "正在读取目录…", 19f, Design.secondary)
        content.addView(note, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val folders = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(folders)
        val recursive = CalmSwitch(this).apply {
            text="包含子目录"
            textSize=17f
            setTextColor(Design.text)
            isChecked=true
            minHeight=dp(56)
        }
        var current = RemoteEntry("0", "夸克音乐", true, 0, "")
        val stack = ArrayDeque<RemoteEntry>()
        var visibleFiles: List<RemoteEntry>? = null
        var browseOnce = false
        val independentRoots = mutableSetOf<String>()
        fun sourceFor(entry: RemoteEntry): MusicSource {
            val identity = if (kind == SourceKind.QUARK_OPEN) com.cruisetune.player.data.open.openFileIdentity(entry.id) else entry.id
            return MusicSource(stableHash(if(kind == SourceKind.QUARK_OPEN) "quark-open" else "quark", account, identity), kind, entry.name, entry.id, account, recursive.isChecked)
        }
        fun pathFor(entry: RemoteEntry) = org.json.JSONArray((stack.toList() + entry).filter { it.id != "0" }.map { it.name }).toString()
        var job: Job? = null
        val choose = TouchButton(this, "使用当前目录", true).apply { fitPanelLabel();isEnabled=false }
        val cancel = TouchButton(this, "取消").apply { fitPanelLabel();setOnClickListener { dialog.dismiss() } }
        val views=panels.getValue(dialog)
        val footer=views.footer
        footer.visibility=View.VISIBLE
        val buttons=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
        if(resources.configuration.screenWidthDp>=540)buttons.addCell(recursive,1.35f) else footer.addView(recursive)
        buttons.addCell(cancel,.65f)
        buttons.addCell(choose,1.2f)
        footer.addView(buttons)
        lateinit var load: (RemoteEntry) -> Unit
        load = { entry ->
            current = entry; choose.isEnabled = false; path.text = (stack.map { it.name } + entry.name).joinToString(" / ")
            views.heading.updateText(if(stack.isEmpty())"选择夸克目录" else "当前目录 · ${entry.name}")
            views.scroll.scrollTo(0,0)
            visibleFiles = null
            val explicitlyBrowse = browseOnce; browseOnce = false
            note.text = "正在读取目录…"; folders.removeAllViews(); job?.cancel()
            job = lifecycleScope.launch {
                try {
                    if (stack.isNotEmpty()) action(folders, "‹ 返回上级") { load(stack.removeLast()) }
                    if (!explicitlyBrowse && entry.id !in independentRoots) {
                        val access = sourceFor(entry); val identityPath = pathFor(entry)
                        val (existing, candidates) = withContext(Dispatchers.IO) {
                            app.database.existingSource(access) to app.database.matchingSourcePaths(access, identityPath)
                        }
                        if (existing != null) {
                            note.text = "已添加该目录。更改子目录选项后将重新扫描。"
                            recursive.isChecked = existing.recursive
                            choose.isEnabled = true
                            action(folders,"继续浏览子目录") { browseOnce = true; load(entry) }
                            return@launch
                        }
                        if (candidates.isNotEmpty()) {
                            note.text = "该目录可能已添加。同一账号的同一目录可直接复用曲库。"
                            val labels=library.sourcePresentations().associate { it.source.id to it.description }
                            candidates.forEach { candidate ->
                                val label=labels[candidate.id] ?: candidate.title
                                action(folders,"复用已有目录 · $label") {
                                    registerQuarkDirectory(access, identityPath, confirmedExistingId = candidate.id)
                                }
                            }
                            action(folders,"不同账号或目录，继续浏览") { independentRoots += entry.id; browseOnce = true; load(entry) }
                            return@launch
                        }
                    }
                    val files = app.library.provider(kind, account).listChildren(entry.id)
                    if (!isActive) return@launch
                    visibleFiles = files
                    note.text = "${files.count { AudioFiles.mime(it.name) != null && !it.isDirectory }} 首音频 · ${files.count { it.isDirectory }} 个子目录"
                    files.filter { it.isDirectory }.sortedWith { a, b -> NaturalOrder.compare(a.name, b.name) }.forEach { folder ->
                        action(folders, "${folder.name}  ›") { stack.addLast(current); load(folder) }
                    }
                    choose.isEnabled = true
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    note.text = readableError(e)
                    if (e is UserError && e.needsLogin) {
                        action(folders, "重新登录夸克") {
                            dialog.dismiss()
                            if (kind == SourceKind.QUARK_OPEN) launchTokenLogin()
                            else launchWebLogin(account)
                        }
                    } else {
                        action(folders, "重新读取") { load(current) }
                    }
                }
            }
        }
        choose.setOnClickListener {
            val source = sourceFor(current)
            val directoryPath = pathFor(current)
            if(job?.isActive==true)return@setOnClickListener
            job=registerQuarkDirectory(source,directoryPath,independent=current.id in independentRoots,initialChildren=visibleFiles)
        }
        dialog.onBackPressedDispatcher.addCallback(dialog,object:OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if(stack.isEmpty())dialog.dismiss() else load(stack.removeLast())
            }
        })
        dialog.setOnDismissListener { job?.cancel() }
        showPanel(dialog); load(current)
    }
    private fun registerQuarkDirectory(source: MusicSource, path: String, confirmedExistingId: String? = null,
        independent: Boolean = false, initialChildren: List<RemoteEntry>? = null): Job {
        val picker=sourcePanels.last()
        fun submit(existing: String? = null, asIndependent: Boolean = independent) {
            closeSourcePanels()
            val revision=++navigationRevision
            app.scope.launch {
                try {
                    val registered = app.library.addAndScan(source, path, existing, asIndependent, initialChildren)
                    if (!isDestroyed && revision==navigationRevision) { selectedSource = registered.id; showList(false) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { if (!isDestroyed) toast(readableError(e)) }
            }
        }
        return lifecycleScope.launch {
            if (confirmedExistingId != null || independent) { submit(confirmedExistingId); return@launch }
            val (existing, candidates) = withContext(Dispatchers.IO) {
                app.database.existingSource(source) to app.database.matchingSourcePaths(source, path)
            }
            if(!picker.isShowing)return@launch
            if (existing != null) { submit(); return@launch }
            if (candidates.isEmpty()) { submit(); return@launch }
            val (dialog, content) = panel("此目录可能已添加",closeLabel="返回",source=true)
            paragraph(content, "若是同一夸克账号下的同一目录，请使用已有来源，曲库只保留一份，不会再次扫描。不同账号或不同目录请选择独立添加。")
            val labels=library.sourcePresentations().associate { it.source.id to it.description }
            candidates.forEach { candidate ->
                val label=labels[candidate.id] ?: candidate.title
                action(content, "使用已有：$label") { dialog.dismiss(); submit(candidate.id) }
            }
            action(content, "不同账号或目录，独立添加") { dialog.dismiss(); submit(asIndependent = true) }
            showPanel(dialog)
        }
    }
    private fun checkLookAheadCache() {
        val (dialog, content) = panel("后 3 首缓存验证")
        val result = Design.label(this, "正在读取缓存状态…", 20f)
        content.addView(result); showPanel(dialog)
        val work = lifecycleScope.launch {
            while (isActive) {
                val c = controller ?: break
                val saved = withContext(Dispatchers.IO) { app.database.restore() }
                val future = com.cruisetune.player.playback.LookAheadPlan.select(saved.entries.trackView { it }, c.currentMediaItemIndex, c.repeatMode,
                    nextIndex = { c.currentTimeline.getNextWindowIndex(it, c.repeatMode, c.shuffleModeEnabled) })
                result.text = future.mapIndexed { index, track ->
                    val bytes = app.media.stream.getCachedBytes(track.cacheKey, 0, -1)
                    "${index+1}. ${track.title}\n${app.media.status(track)} · ${bytes / 1024} KiB / ${app.media.contentLength(track).coerceAtLeast(0) / 1024} KiB"
                }.joinToString("\n\n") + "\n\n" + c.sessionExtras.getString("prefetchStatus", "缓存正常") + "\n\n" + c.sessionExtras.getString("prefetchGate", "未收到调度状态")
                delay(1000)
            }
        }
        dialog.setOnDismissListener { work.cancel() }
    }
    private fun checkDirectAuthorization() {
        val (dialog, content) = panel("独立授权验证")
        val result = Design.label(this, "正在检查保存的账号、刷新令牌和网络读取…", 21f)
        content.addView(result); showPanel(dialog)
        lifecycleScope.launch {
            val lines = mutableListOf<String>()
            try {
                val report = withContext(Dispatchers.IO) {
                    check(packageName.endsWith(".authcheck"))
                    check(!app.preferences.contains("quarkAccount")) { "验证版已有网页登录，无法排除旧授权" }
                    lines += "旧网页登录：无"
                    val account = app.preferences.getString("quarkDirectAccount", null) ?: error("请先扫码授权")
                    val before = app.openConnections.sessions.fresh(account)
                    check(before.profileId == com.cruisetune.player.data.open.DirectQuarkAuth.PROFILE)
                    lines += "新授权：已从加密存储读取"
                    val after = app.openConnections.sessions.refreshAfterFailure(account, before.generation)
                    check(after.accountId == before.accountId && after.generation > before.generation)
                    lines += "令牌刷新：成功"
                    val provider = app.openConnections.provider(account)
                    provider.listChildren("0")
                    lines += "授权目录网络读取：成功"
                    val source = app.database.sources().firstOrNull { it.kind == SourceKind.QUARK_OPEN && it.accountId == account }
                        ?: error("请先选择新授权的音乐目录")
                    val track = app.database.tracks(source.id).firstOrNull() ?: error("音乐目录为空")
                    val request = provider.resolve(track.fileId)
                    app.streamHttp.newCall(okhttp3.Request.Builder().url(request.url).header("Range", "bytes=0-65535").apply {
                        request.headers.forEach { (k, v) -> header(k, v) }
                    }.build()).execute().use { response ->
                        check(response.code == 206) { "媒体分段读取返回 HTTP ${response.code}" }
                        val input = response.body?.byteStream() ?: error("媒体未返回数据")
                        var count = 0; val buffer = ByteArray(4096)
                        input.use { while (count < 65536) { val n = it.read(buffer, 0, minOf(buffer.size, 65536-count)); if (n < 0) break; count += n } }
                        check(count == 65536) { "媒体数据未读完整" }
                    }
                    lines += "媒体网络读取：成功（64 KiB）"
                    lines.joinToString("\n\n")
                }
                result.text = report
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { result.text = (lines + readableError(e)).joinToString("\n\n") }
        }
    }
    private fun showSettings(scrollY: Int = 0) = showSettings(scrollY,SettingsPage.ROOT)
    private fun showSettings(scrollY: Int, page: SettingsPage) {
        settingsDialog?.takeIf { it.isShowing }?.let { return }
        val (dialog,content)=panel("设置",if(splitSettings)920 else 640)
        settingsDialog=dialog
        settingsPage=if(splitSettings && page==SettingsPage.ROOT)SettingsPage.PLAYBACK else page
        if(!BottomClearance.available(this,BottomClearance.selected(this))) {
            dialog.setButton(AlertDialog.BUTTON_NEUTRAL,"恢复自动") { _,_ ->
                BottomClearance.select(this,0)
                refreshAppearance(false)
            }
        }
        populateSettings(dialog,content)
        dialog.setOnDismissListener {
            if(settingsDialog===dialog) {
                settingsDialog=null
                updateOfflineControls=null
                settingsMonitor?.cancel()
            }
        }
        showPanel(dialog)
        val back=object: OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if(splitSettings || settingsPage==SettingsPage.ROOT)dialog.dismiss()
                else changeSettingsPage(dialog,SettingsPage.ROOT)
            }
        }
        dialog.onBackPressedDispatcher.addCallback(dialog,back)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).apply {
            text=if(splitSettings || settingsPage==SettingsPage.ROOT)"完成" else "返回"
            setOnClickListener { back.handleOnBackPressed() }
        }
        panels[dialog]?.scroll?.apply { id=R.id.settings_scroll;post { scrollTo(0,scrollY) } }
    }
    private fun changeSettingsPage(dialog: AlertDialog,page: SettingsPage) {
        val views=panels[dialog] ?: return
        if(settingsPage==page)return
        if(settingsPage==SettingsPage.ROOT)settingsHomeScroll=views.scroll.scrollY
        settingsPage=page
        views.content.removeAllViews()
        populateSettings(dialog,views.content)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).text=if(splitSettings || page==SettingsPage.ROOT)"完成" else "返回"
        views.scroll.post { views.scroll.scrollTo(0,if(page==SettingsPage.ROOT)settingsHomeScroll else 0) }
        ViewCompat.setAccessibilityPaneTitle(views.content,page.title)
    }
    private fun populateSettings(dialog: AlertDialog, content: LinearLayout) {
        settingsMonitor?.cancel()
        updateOfflineControls=null
        val views=panels.getValue(dialog)
        views.heading.text=if(splitSettings)"设置" else settingsPage.title
        views.categories.visibility=if(splitSettings)View.VISIBLE else View.GONE
        if(splitSettings || settingsPage==SettingsPage.ROOT) {
            val menu=if(splitSettings)views.navigation else content
            menu.removeAllViews()
            SettingsPage.entries.filter { it!=SettingsPage.ROOT }.forEach { page ->
                val button=TouchButton(this,page.title).apply {
                    fitPanelLabel()
                    if(splitSettings)selectedState(page==settingsPage)
                    setOnClickListener { if(page!=settingsPage)changeSettingsPage(dialog,page) }
                }
                menu.addView(button,LinearLayout.LayoutParams(-1,-2).apply {
                    if(menu.isNotEmpty())topMargin=dp(8)
                })
            }
        }
        when(settingsPage) {
            SettingsPage.ROOT -> Unit
            SettingsPage.PLAYBACK -> {
                toggle(content,"启动时自动播放","resumeOnOpen",false)
                paragraph(content,"启动应用后，从上次歌曲和进度继续播放。")
                paragraph(content,"熄屏时自动暂停并保存进度，亮屏后点击继续播放。")
                if(currentTrack()!=null)action(content,"查看封面与歌词") { dialog.dismiss();showTrackDetails() }
            }
            SettingsPage.CAR -> {
                action(content,"方向盘按键") { showSteeringSettings() }
                val steering=paragraph(content,app.steeringStatus.value.connection)
                action(content,"仪表媒体显示") { showDashboardSettings() }
                val dashboard=paragraph(content,app.dashboardStatus.value.detail)
                settingsMonitor=lifecycleScope.launch {
                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                        launch { app.steeringStatus.collect { steering.updateText(it.connection) } }
                        launch { app.dashboardStatus.collect { dashboard.updateText(it.detail) } }
                    }
                }
                action(content,"底部留白 · ${BottomClearance.label(this)}") { showBottomClearance() }
            }
            SettingsPage.STORAGE -> populateStorageSettings(content)
            SettingsPage.DISPLAY -> {
                toggle(content,"日间模式","dayMode",false)
                toggle(content,"提高对比度","highContrast",false)
                toggle(content,"减少动态效果","reduceMotion",false)
                toggle(content,"减少透明效果","reduceTransparency",false)
            }
            SettingsPage.ABOUT -> {
                paragraph(content,"Cruise Tune ${packageManager.getPackageInfo(packageName,0).versionName}")
                action(content,"设备信息") { showDeviceInfo() }
                action(content,"开源许可") {
                    val (licenses,body)=panel("开源许可")
                    paragraph(body,assets.open("third_party_notices.txt").bufferedReader().use { it.readText() })
                    showPanel(licenses)
                }
            }
        }
    }
    private fun populateStorageSettings(content: LinearLayout) {
        toggle(content,"自动缓存后 3 首","prefetchNextTracks",true)
        val usage=Design.label(this,"正在读取空间占用…",18f,Design.secondary)
        content.addView(usage)
        var streamBytes=0L
        lateinit var clear:TouchButton
        clear=action(content,"清理流式缓存") {
            if(streamBytes>0 && !clearingStream)confirmCacheClear(clear,streamBytes)
        }
        clear.isEnabled=false
        val status=Design.label(this,"",17f,Design.secondary).apply { setPadding(0,dp(8),0,0) }
        content.addView(status)
        val song=Design.label(this,"",19f,Design.accent,true).apply { setPadding(0,dp(16),0,0) }
        content.addView(song)
        val keep=action(content,"保留当前歌曲离线") { keepCurrentOffline();updateOfflineControls?.invoke() }
        val remove=action(content,"移除当前歌曲的离线下载",destructive=true) {
            currentTrack()?.let { confirmOfflineRemoval(it) }
        }
        updateOfflineControls={
            val track=currentTrack()
            val state=cacheStatus.takeIf { track!=null && it.key==track.cacheKey }
            val busy=track!=null && (track.cacheKey==pendingOffline || track.cacheKey in removingDownloads)
            song.visibility=if(track==null)View.GONE else View.VISIBLE
            if(track!=null)song.updateText("${track.title} · ${state?.text ?: "正在检查缓存"}")
            keep.visibility=if(state?.offline?.canDownload==true)View.VISIBLE else View.GONE
            remove.visibility=if(state?.offline?.canRemove==true)View.VISIBLE else View.GONE
            keep.isEnabled=!busy && state?.offline?.canDownload==true
            remove.isEnabled=!busy && state?.offline?.canRemove==true
            status.updateText(controller?.sessionExtras?.getString("prefetchStatus").orEmpty())
            status.visibility=if(status.text.isEmpty())View.GONE else View.VISIBLE
        }
        updateOfflineControls?.invoke()
        paragraph(content,"自动缓存使用所有网络，断网后会重试。清理流式缓存会保留离线音乐和播放进度。")
        settingsMonitor=lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while(isActive) {
                    try {
                        val (stream,limit,offline)=withContext(Dispatchers.IO) {
                            val cache=app.media
                            Triple(cache.stream.cacheSpace,cache.streamLimitBytes,cache.offline.cacheSpace)
                        }
                        streamBytes=stream
                        usage.updateText("流式缓存  ${fileSize(stream)} / ${fileSize(limit)}\n离线下载  ${fileSize(offline)}")
                        clear.isEnabled=stream>0 && !clearingStream
                        clear.updateText(if(clearingStream)"正在清理…" else "清理流式缓存")
                    } catch(e: CancellationException) { throw e }
                    catch(_: Exception) { usage.text="暂时无法读取缓存占用";clear.isEnabled=false }
                    delay(1000)
                }
            }
        }
    }
    private fun fileSize(bytes: Long) = android.text.format.Formatter.formatFileSize(this,bytes)
    private fun confirmCacheClear(button:TouchButton,bytes:Long) {
        confirmAction("清理流式缓存","预计释放 ${fileSize(bytes)}。已保留的离线音乐和播放进度不受影响。","清理") {
            if(clearingStream)return@confirmAction
            clearingStream=true
            button.isEnabled=false
            button.text="正在清理…"
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { app.media.clearStreaming() }
                    toast("已清理流式缓存")
                } catch(e: CancellationException) { throw e }
                catch(e: Exception) { toast(readableError(e)) }
                finally { clearingStream=false }
            }
        }
    }
    private fun confirmOfflineRemoval(track: Track) {
        val key=track.cacheKey
        if(cacheStatus.key!=key || !cacheStatus.offline.canRemove || key in removingDownloads)return
        confirmLocalRemoval("移除离线下载","移除《${track.title}》的离线下载？原文件和播放进度将保留。") {
            if(currentTrack()!=track) { toast("歌曲已切换，未移除离线下载");return@confirmLocalRemoval }
            if(!removingDownloads.add(key))return@confirmLocalRemoval
            updateOfflineControls?.invoke()
            lifecycleScope.launch {
                try {
                    val exists=withContext(Dispatchers.IO) { app.offlineIndex.getDownload(key)!=null }
                    if(!exists || currentTrack()!=track) { toast("歌曲或下载状态已变化，未执行移除");return@launch }
                    app.media.removeOffline(track)
                    val done=withTimeoutOrNull(10000) {
                        while(withContext(Dispatchers.IO) { app.offlineIndex.getDownload(key)!=null })delay(250)
                        true
                    }
                    toast(if(done==true)"已移除《${track.title}》的离线下载" else "移除尚未完成，请稍后检查")
                } catch(e: CancellationException) { throw e }
                catch(e: Exception) { toast(readableError(e)) }
                finally { removingDownloads.remove(key);updateOfflineControls?.invoke() }
            }
        }
    }
    private fun showBottomClearance() {
        val (dialog, content) = panel("底部留白")
        val limited=BottomClearance.presets.any { !BottomClearance.available(this,it.first) }
        val choices = mutableListOf<Pair<Int, TouchButton>>()
        val columns = ((minOf(640, resources.configuration.screenWidthDp - 32) - 48 + 8) / 104).coerceIn(1, 5)
        BottomClearance.presets.chunked(columns).forEach { rowChoices ->
            val row = LinearLayout(this)
            rowChoices.forEach { (height, label) ->
                val button = TouchButton(this, label).apply {
                    fitPanelLabel()
                    if(BottomClearance.viewport(this@MainActivity)>=dp(370))minHeight=dp(76)
                    selectedState(height == BottomClearance.selected(this@MainActivity))
                    isEnabled=BottomClearance.available(this@MainActivity,height)
                    contentDescription=if(height==0)"自动，按系统留白" else "$label，${height} dp"
                    setOnClickListener {
                        BottomClearance.select(this@MainActivity, height)
                        refreshAppearance(false)
                        choices.forEach { (value, view) -> view.selectedState(value == height) }
                        stylePanel(dialog)
                        panels[dialog]?.scroll?.scrollTo(0,0)
                    }
                }
                choices += height to button
                row.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { if(row.childCount>0)marginStart=dp(8) })
            }
            repeat(columns-rowChoices.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart=dp(8) }) }
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin=dp(12) })
        }
        paragraph(content,if(limited)"当前窗口高度不足，部分档位不可用。选「自动」可恢复系统留白。" else "选择后立即保存。选「自动」按系统留白，其他档位为原车底栏预留空间。")
        showPanel(dialog)
    }
    private fun showSteeringSettings() {
        val settings = SteeringSettings(app.preferences)
        val (dialog, content) = panel("方向盘按键",840)
        val enabled=toggle(content,"启用 OneOS 车机适配",SteeringSettings.ENABLED,false)
        val connection=Design.label(this,"",18f,Design.secondary)
        content.addView(connection)
        val wide=resources.configuration.screenWidthDp>=560
        fun row()=LinearLayout(this).also {
            content.addView(it,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(8) })
        }
        fun cellTitle(value:String)=Design.label(this,value,17f,Design.secondary).apply {
            gravity=Gravity.CENTER
            maxLines=1
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this,12,18,1,TypedValue.COMPLEX_UNIT_SP)
        }
        val header=row()
        if(wide)header.addCell(cellTitle("按键"),.78f)
        SteeringGesture.entries.forEach { header.addCell(cellTitle(it.label)) }
        val mappings=mutableListOf<() -> Unit>()
        for(key in SteeringKey.entries) {
            if(!wide)section(content,key.label)
            val cells=row().apply { gravity=Gravity.CENTER_VERTICAL }
            if(wide)cells.addCell(cellTitle(key.label),.78f)
            for(gesture in SteeringGesture.entries) {
                val button=TouchButton(this,"").apply {
                    fitPanelLabel()
                    if(!wide) { minHeight=dp(76);maxLines=2 }
                }
                fun update() {
                    val action=settings.action(key,gesture)
                    button.text=when {
                        action!=SteeringAction.TOGGLE -> action.label
                        wide -> "播放/暂停"
                        else -> "播放\n暂停"
                    }
                    button.contentDescription="${key.label}，${gesture.label}，${action.label}"
                }
                mappings+=::update
                update()
                button.setOnClickListener {
                    val (choose,choices)=panel("${key.label} · ${gesture.label}",closeLabel="取消")
                    for(option in SteeringAction.entries) {
                        action(choices,option.label) {
                            settings.setAction(key,gesture,option)
                            update()
                            choose.dismiss()
                        }.selectedState(settings.action(key,gesture)==option)
                    }
                    showPanel(choose)
                }
                cells.addCell(button)
            }
        }
        val diagnostics=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;visibility=View.GONE }
        lateinit var diagnosticToggle: TouchButton
        diagnosticToggle=action(content,"诊断与连接") {
            val expanded=diagnostics.visibility!=View.VISIBLE
            diagnostics.visibility=if(expanded)View.VISIBLE else View.GONE
            diagnosticToggle.text=if(expanded)"收起诊断与连接" else "诊断与连接"
            ViewCompat.setStateDescription(diagnosticToggle,if(expanded)"已展开" else "已收起")
            if(expanded)panels[dialog]?.scroll?.post { panels[dialog]?.scroll?.scrollTo(0,diagnosticToggle.top) }
        }
        content.addView(diagnostics)
        val detect=toggle(diagnostics,"诊断模式（不执行映射）",SteeringSettings.DETECT_ONLY,false)
        val status=Design.label(this,"",18f,Design.secondary)
        diagnostics.addView(status)
        val reconnect=action(diagnostics,"重新连接车机按键") {
            if(settings.enabled)app.preferences.edit().putLong(SteeringSettings.RECONNECT,android.os.SystemClock.elapsedRealtime()).apply()
        }
        action(diagnostics,"复制诊断信息") {
            val version=packageManager.getPackageInfo(packageName,0).versionName.orEmpty()
            val report="车机适配：${settings.enabled}；诊断模式：${settings.detectOnly}\n"+
                app.steeringStatus.value.diagnosticReport(version,Build.VERSION.SDK_INT)
            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Cruise Tune 按键诊断",report))
            toast("诊断已复制，可粘贴发送")
        }
        paragraph(diagnostics,"诊断模式仅记录按键，不执行映射。仅在原车媒体菜单中执行映射，单击等待 350 毫秒识别双击。")
        action(content,"恢复默认按键动作",destructive=true) {
            confirmAction("恢复默认按键动作","将重置三个按键的单击、双击和长按动作。","恢复默认") {
                settings.resetMappings()
                mappings.forEach { it() }
                toast("已恢复默认按键动作")
            }
        }
        paragraph(content,"请停车后配置。标准媒体键通常无需适配。")
        fun refreshStatus() {
            reconnect.isEnabled=enabled.isChecked
            detect.isEnabled=enabled.isChecked
            connection.text=if(enabled.isChecked && detect.isChecked)"诊断模式 · 不执行映射" else app.steeringStatus.value.connection
        }
        enabled.setOnClickListener { refreshStatus() }
        detect.setOnClickListener { refreshStatus() }
        val observe=lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.steeringStatus.collect { value ->
                    refreshStatus()
                    status.text=listOf(value.detail,value.menu,value.lastEvent,"系统媒体键：${value.standardEvents} 次",value.lastAction)
                        .filter { it.isNotBlank() }.joinToString("\n")
                }
            }
        }
        dialog.setOnDismissListener { observe.cancel() }
        showPanel(dialog)
    }
    private fun showDashboardSettings() {
        val settings = DashboardSettings(app.preferences)
        val (dialog, content) = panel("仪表媒体显示")
        val enabled = CalmSwitch(this).apply {
            text = "同步到原车仪表"; textSize = 21f; setTextColor(Design.text); minHeight = dp(84)
            contentDescription = "同步到原车仪表"
            isChecked = settings.enabled
            setOnCheckedChangeListener { _, checked -> settings.setEnabled(checked) }
        }
        content.addView(enabled, LinearLayout.LayoutParams(-1, -2))
        val status = Design.label(this, "", 20f, Design.secondary).apply {
            setLineSpacing(dp(5).toFloat(), 1f)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        content.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(8) })
        val recheck = action(content, "重新检查并发送") { command(PlaybackService.DASHBOARD_RECHECK) }
        fun diagnosticReport(): String {
            val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
            return app.dashboardStatus.value.diagnosticReport(version, Build.VERSION.SDK_INT)
        }
        val diagnostic = Design.label(this, "", 20f, Design.text).apply {
            setLineSpacing(dp(5).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            paragraph(this, "可直接拍照发送。重新展开可更新诊断信息。")
            addView(diagnostic, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(8) })
        }
        lateinit var viewDiagnostic: TouchButton
        viewDiagnostic = action(content, "查看诊断信息") {
            val expanded = details.visibility != View.VISIBLE
            // Keep the displayed report stable while it is being photographed or selected.
            if (expanded) diagnostic.text = diagnosticReport()
            details.visibility = if (expanded) View.VISIBLE else View.GONE
            viewDiagnostic.text = if (expanded) "收起诊断信息" else "查看诊断信息"
            ViewCompat.setStateDescription(viewDiagnostic, if (expanded) "已展开" else "已收起")
        }
        ViewCompat.setStateDescription(viewDiagnostic, "已收起")
        content.addView(details, LinearLayout.LayoutParams(-1, -2))
        action(content, "复制诊断信息") {
            val report = if (details.visibility == View.VISIBLE) diagnostic.text.toString() else diagnosticReport()
            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                android.content.ClipData.newPlainText("Cruise Tune 仪表媒体诊断", report)
            )
            toast("诊断已复制，可粘贴发送")
        }
        paragraph(content, "开启后向原车发送歌曲信息。发送次数仅代表本机已发送，请在仪表媒体菜单确认显示。关闭后停止同步。")
        val observe = lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.dashboardStatus.collect { value ->
                    status.updateText(if(value.enabled)"${value.detail}\n本机已发送 ${value.sentCount} 次，需在仪表确认" else value.detail)
                    recheck.isEnabled = value.enabled && value.kind != DashboardStatusKind.CHECKING
                    enabled.contentDescription = "同步到原车仪表，${if (enabled.isChecked) "已开启" else "已关闭"}"
                }
            }
        }
        dialog.setOnDismissListener { observe.cancel() }
        showPanel(dialog)
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::adapter.isInitialized && !refreshingAppearance) refreshAppearance(false)
    }
    private fun refreshAppearance(syncNightMode: Boolean = true) {
        if(refreshingAppearance)return
        refreshingAppearance=true
        try {
            val currentSettings=settingsDialog?.takeIf { it.isShowing }
            val settingsPosition=currentSettings?.let { panels[it]?.scroll?.scrollY } ?: 0
            pendingListPosition=if(::recycler.isInitialized)recycler.layoutManager?.onSaveInstanceState()else null
            Design.configure(app.preferences.getBoolean("dayMode",false),app.preferences.getBoolean("highContrast",false),app.preferences.getBoolean("reduceTransparency",false))
            if(syncNightMode)androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(if(Design.light)androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES)
            Design.applySystemBars(window)
            artworkJob?.cancel();artworkBitmap=null;renderedTrack=null;renderedArtworkHash=null;renderedArtworkBytes=null
            buildScreen();renderList();renderPlayer()
            currentSettings?.let { dialog -> panels[dialog]?.let { views ->
                views.heading.setTextColor(Design.text)
                views.content.removeAllViews();populateSettings(dialog,views.content)
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.visibility=if(BottomClearance.available(this,BottomClearance.selected(this)))View.GONE else View.VISIBLE
                stylePanel(dialog)
                views.scroll.post { views.scroll.scrollTo(0,settingsPosition) }
            } }
        } finally {refreshingAppearance=false}
    }
    private fun showDeviceInfo() {
        val (dialog, content) = panel("设备信息")
        val decor = window.decorView
        val origin = IntArray(2).also { decor.getLocationOnScreen(it) }
        paragraph(content, "Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}\n设备：${Build.MANUFACTURER} ${Build.MODEL}\n支持架构：${Build.SUPPORTED_ABIS.joinToString()}\n64 位架构：${Build.SUPPORTED_64_BIT_ABIS.joinToString().ifBlank { "未提供" }}\n可用窗口：${resources.configuration.screenWidthDp} × ${resources.configuration.screenHeightDp} dp\n字体缩放：${resources.configuration.fontScale}\nCruise Tune ${packageManager.getPackageInfo(packageName, 0).versionName}")
        paragraph(content, "应用窗口范围：(${origin[0]}, ${origin[1]}) 到 (${origin[0] + decor.width}, ${origin[1] + decor.height}) px\n底部避让：${BottomClearance.label(this)} · ${BottomClearance.selected(this)} dp")
        showPanel(dialog)
    }
    private fun panel(title: String, width: Int = 640, closeLabel: String = "完成", source: Boolean = false): Pair<AlertDialog, LinearLayout> {
        val views = PanelViews(this, title, width)
        val dialog = object : AlertDialog(this) {
            override fun dismiss() {
                super.dismiss()
                panels.remove(this)
                sourcePanels.remove(this)
            }
        }.apply {
            if(source && closeLabel.isNotBlank()) {
                val bar=LinearLayout(this@MainActivity).apply { gravity=Gravity.CENTER_VERTICAL }
                bar.addCell(views.heading)
                bar.addView(TouchButton(this@MainActivity,closeLabel).apply {
                    fitPanelLabel(17)
                    setOnClickListener { dismiss() }
                },LinearLayout.LayoutParams(dp(88),-2).apply { setMargins(0,dp(6),dp(12),dp(6)) })
                setCustomTitle(bar)
            } else setCustomTitle(views.heading)
            setView(views.layout)
            if(!source && closeLabel.isNotBlank())setButton(AlertDialog.BUTTON_NEGATIVE,closeLabel) { _, _ -> dismiss() }
        }
        panels[dialog] = views
        if(source)sourcePanels.add(dialog)
        return dialog to views.content
    }
    private fun closeSourcePanels() {
        sourcePanels.toList().asReversed().forEach { it.dismiss() }
    }
    private fun stylePanel(dialog: AlertDialog) {
        val views=panels[dialog] ?: return
        Design.styleDialog(dialog,this,panelWidthDp=views.widthDp)
        views.style(dialog)
    }
    private fun showPanel(dialog: AlertDialog) {
        dialog.window?.setWindowAnimations(0)
        dialog.show()
        stylePanel(dialog)
    }
    private fun section(parent: LinearLayout, text: String) {
        parent.addView(Design.label(this,text,20f,Design.accent,true),LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(20);bottomMargin=dp(4) })
    }
    private fun paragraph(parent: LinearLayout, text: String): TextView {
        val label=Design.label(this,text,20f,Design.secondary).apply { setLineSpacing(dp(5).toFloat(),1f) }
        parent.addView(label,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12);bottomMargin=dp(8) })
        return label
    }
    private fun action(parent: LinearLayout, text: String, destructive: Boolean = false, click: () -> Unit): TouchButton {
        val button = TouchButton(this,text,destructive=destructive).apply {
            maxLines=2
            setOnClickListener { click() }
        }
        parent.addView(button,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12) })
        return button
    }
    private fun toggle(parent: LinearLayout, text: String, key: String, default: Boolean): CalmSwitch {
        val control=CalmSwitch(this).apply {
            this.text = text; textSize = 20f; setTextColor(Design.text); minHeight = dp(if(BottomClearance.viewport(this@MainActivity)<dp(370))60 else 84)
            isChecked = app.preferences.getBoolean(key, default)
            setOnCheckedChangeListener { _, checked ->
                app.preferences.edit().putBoolean(key, checked).apply()
                if (key in listOf("dayMode","highContrast","reduceTransparency")) refreshAppearance()
                else if(key=="reduceMotion") {
                    panels.keys.toList().filter { it.isShowing }.forEach(::stylePanel)
                }
            }
        }
        parent.addView(control,LinearLayout.LayoutParams(-1,-2))
        return control
    }
    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !app.preferences.getBoolean("notificationAsked", false)) {
            app.preferences.edit().putBoolean("notificationAsked", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    private fun time(milliseconds: Long): String {
        val seconds = milliseconds.coerceAtLeast(0) / 1000
        return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)
    }
    // Older ROMs' system Toast layouts can fail in the Activity's AppCompat inflater.
    private fun toast(text: String) { Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show() }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("source",selectedSource);outState.putBoolean("queue",showingQueue)
        outState.putBoolean("preferQueueOnOpen", preferQueueOnOpen)
        outState.putParcelable("libraryListPosition",if(!showingQueue && !detailsExpanded && ::recycler.isInitialized) {
            if(pendingListStart)null else pendingListPosition ?: recycler.layoutManager?.onSaveInstanceState()
        } else libraryListPosition)
        outState.putString("libraryListSource",if(!showingQueue)selectedSource else libraryListSource)
        outState.putBoolean("detailsOpen",detailsExpanded)
        outState.putParcelable("detailsListPosition",listPositionBeforeDetails)
        settingsDialog?.takeIf { it.isShowing }?.let {
            outState.putBoolean("settingsOpen",true)
            outState.putString("settingsPage",settingsPage.name)
            outState.putInt("settingsHomeScroll",settingsHomeScroll)
            outState.putInt("settingsScroll",panels[it]?.scroll?.scrollY ?: 0)
        }
        super.onSaveInstanceState(outState)
    }
    override fun onDestroy() { queueFollower.detach();panels.keys.toList().forEach { it.dismiss() }; controllerFuture?.let(MediaController::releaseFuture); artworkJob?.cancel(); super.onDestroy() }
}
