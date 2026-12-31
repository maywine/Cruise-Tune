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
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isNotEmpty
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
import com.cruisetune.player.CruiseApplication
import com.cruisetune.player.R
import android.content.res.Configuration
import android.os.Parcelable
import com.cruisetune.player.core.*
import com.cruisetune.player.data.LibraryState
import com.cruisetune.player.data.JsonCodec
import com.cruisetune.player.playback.PlaybackService
import com.cruisetune.player.ui.Design.dp
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.coroutines.resume
import android.view.Choreographer

@UnstableApi
class MainActivity : CruiseActivity() {
    internal val app get() = application as CruiseApplication
    internal var controller: MediaController? = null
        private set
    private var controllerFuture: ListenableFuture<MediaController>? = null
    internal var library = LibraryState()
        private set
    private var navigationRevision = 0L
    internal var selectedSource: String? = null
        private set
    private var showingQueue = false
    private var preferQueueOnOpen = true
    private lateinit var screen: PlayerScreen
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
    internal var pendingOffline: String? = null
        private set
    private var switchingOrder = false
    private var switchingRepeat = false
    private var pendingRepeatMode: Int? = null
    private var repeatSwitchTimeout: Job? = null
    private var pendingListPosition: Parcelable? = null
    private var pendingListStart = false
    private val trackLists = TrackLists()
    private var submittedTracks: List<Track>? = null
    private var renderedQueue = false
    private var libraryListPosition: Parcelable? = null
    private var libraryListSource: String? = null
    private val queueFollower = QueueFollower()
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
    internal var cacheStatus = TrackCacheStatus(null, "")
        private set
    internal val panels = java.util.WeakHashMap<AlertDialog, PanelViews>()
    private val sourcePanels = mutableListOf<AlertDialog>()
    internal val settingsPanel = SettingsPanel(this, ::showTrackDetails)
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
        settingsPanel.restore(savedInstanceState)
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
    override fun onResume() {
        super.onResume()
        screen.details?.setRecordPlaying(controller?.isPlaying == true)
    }

    private fun buildScreen() {
        detailsBack.isEnabled = detailsExpanded
        screen = PlayerScreen(this, detailsExpanded, ::selectTrack) {
            TrackDetailsView(this, ::toggleLyrics, ::keepCurrentOffline, ::togglePlaybackOrder, ::toggleQueueLoop)
        }
        screen.stylePlaybackPanel(showingLyrics)
        screen.banner.setOnClickListener { showPlaybackStatus() }
        screen.sources.setOnClickListener { showSources() }
        screen.settings.setOnClickListener { settingsPanel.show() }
        screen.navigation?.setOnClickListener { setDetailsExpanded(!detailsExpanded) }
        screen.queueTab.setOnClickListener { showList(true) }
        screen.libraryTab.setOnClickListener { showList(false) }
        screen.sort.setOnClickListener { showTrackSort() }
        screen.previous.setOnClickListener {
            controller?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0) }
        }
        screen.next.setOnClickListener { controller?.seekToNextMediaItem() }
        screen.play.setOnClickListener { performPlaybackAction() }
        screen.seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                seekTrack = currentTrack()
                previewSeek(seekBar.progress)
            }
            override fun onStopTrackingTouch(seekBar: SeekBar) = finishSeek(seekBar.progress)
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) previewSeek(progress)
            }
        })
        screen.empty.setOnClickListener {
            when {
                showingQueue && library.tracks.any { selectedSource == null || it.sourceId == selectedSource } -> showList(false)
                library.tracks.isNotEmpty() -> showAllMusic()
                library.scanning == null -> showAddSource()
            }
        }
        screen.welcome.configure(screen.landscape, cloudActionLabel(), this::openCloudSource) { chooseLocalDirectory() }
        updatePlaybackAction(if (library.tracks.isEmpty()) PlaybackAction.ADD else PlaybackAction.PLAY)
        submittedTracks = null
        queueFollower.bind(screen.recycler, screen.adapter)
        setContentView(screen.root)
        ViewCompat.requestApplyInsets(screen.root)
    }

    private fun selectTrack(track: Track) {
        if (showingQueue) {
            val player = controller ?: return
            val index = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == track.id }
            if (index != null) {
                player.seekTo(index, 0)
                player.prepare()
                player.play()
            }
        } else {
            playLibraryTrack(track)
        }
        askNotificationPermission()
    }

    private fun playLibraryTrack(track: Track) {
        showList(true)
        command(PlaybackService.PLAY_TRACK, Bundle().apply {
            putString("trackId", track.id)
            selectedSource?.let { putString("sourceId", it) }
        })
    }

    internal fun showAllMusic() {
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
                    playLibraryTrack(track)
                }
                askNotificationPermission()
            }
        }
    }
    private fun updatePlaybackAction(action:PlaybackAction) {
        screen.play.isEnabled=action!=PlaybackAction.SCANNING
        screen.play.updateText(action.label)
        screen.play.contentDescription=action.description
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
        if (!::screen.isInitialized || detailsExpanded) return
        if(showingQueue!=renderedQueue) {
            screen.recycler.stopScroll()
            if(showingQueue) {
                libraryListPosition=if(pendingListStart)null else pendingListPosition ?: screen.recycler.layoutManager?.onSaveInstanceState()
                libraryListSource=selectedSource
                pendingListPosition=null;pendingListStart=false
            } else {
                pendingListPosition=libraryListPosition.takeIf { libraryListSource==selectedSource }
                pendingListStart=pendingListPosition==null
            }
            renderedQueue=showingQueue
        }
        screen.queueTab.selectedState(showingQueue); screen.libraryTab.selectedState(!showingQueue)
        val c = controller
        val tracks = when {
            !showingQueue -> libraryTracks()
            c == null -> emptyList()
            else -> trackLists.queue(c.mediaItemCount) { index ->
                c.getMediaItemAt(index).mediaMetadata.extras?.getString("track")
            }
        }
        queueFollower.update(showingQueue,c?.currentMediaItem?.mediaId,tracks)
        val listAdapter=screen.adapter;val listView=screen.recycler
        fun committed() {
            if(screen.adapter!==listAdapter || screen.recycler!==listView || listAdapter.currentList!=submittedTracks)return
            if(pendingListStart)(listView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0,0)
            else pendingListPosition?.let { listView.layoutManager?.onRestoreInstanceState(it) }
            pendingListPosition=null;pendingListStart=false
            queueFollower.onListCommitted()
        }
        // Compare with the last submission: an obsolete in-flight diff must not replace a newer view.
        if(submittedTracks!=tracks) { submittedTracks=tracks;listAdapter.submitList(tracks) { committed() } }
        else if(listAdapter.currentList==tracks)committed()
        screen.adapter.updatePlayback(c?.currentMediaItem?.mediaId, trackPlayback(c))
        renderListStatus()
    }

    private fun renderListStatus() {
        val tracks = submittedTracks ?: return
        val c = controller
        screen.adapter.updateMissing(c?.sessionExtras?.getStringArrayList("missingTrackIds")?.toSet() ?: emptySet())
        screen.empty.visibility = if (tracks.isEmpty()) View.VISIBLE else View.GONE
        val scanning=library.scanning!=null
        screen.empty.isEnabled=!scanning || library.tracks.isNotEmpty()
        screen.empty.text=when {
            showingQueue && library.tracks.isNotEmpty() -> "队列为空 · 去曲库选歌"
            library.tracks.isNotEmpty() -> "目录为空 · 查看全部音乐"
            scanning -> "正在读取目录 · ${library.scannedCount} 首"
            else -> "添加音乐目录"
        }
        if(scanning) {
            screen.listTitle.text="正在读取目录 · ${library.scannedCount} 首"
            screen.listTitle.contentDescription=screen.listTitle.text
        } else {
            val name = if(showingQueue) "队列" else library.sources.find { it.id == selectedSource }?.title ?: "曲库"
            val repeatMode = pendingRepeatMode ?: c?.repeatMode ?: Player.REPEAT_MODE_OFF
            screen.listTitle.text = "$name · ${tracks.size} 首"
            screen.listTitle.contentDescription = "${PlaybackModes.description(c?.sessionExtras?.getBoolean("shuffled")==true,repeatMode)}，$name，${tracks.size} 首"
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
        if (!::screen.isInitialized) return
        val c = controller ?: return
        val onboarding=c.mediaItemCount==0 && library.sources.isEmpty() && library.tracks.isEmpty() && library.scanning==null && !detailsExpanded
        if(onboarding)screen.welcome.updateCloudLabel(cloudActionLabel())
        screen.welcome.visibility=if(onboarding)View.VISIBLE else View.GONE
        screen.playerBody.visibility=if(onboarding)View.GONE else View.VISIBLE
        screen.footer.visibility=screen.playerBody.visibility
        val item = c.currentMediaItem
        val id = item?.mediaId
        val track = currentTrack()
        if(progressDialog!=null && progressTrack!=track)progressDialog?.dismiss()
        val metadata = currentMetadata()
        screen.title.updateText(item?.mediaMetadata?.title ?: "让旅途有音乐")
        cacheTrack.value = track
        activeLyricsKey=track?.lyricsKey
        lyricTrack.value = if(showingLyrics && screen.details != null && track != null) LyricsRequest(track,metadata?.lyrics) else null
        val status = if (track == null) "" else if (cacheStatus.key == track.cacheKey) cacheStatus.text else "正在检查缓存"
        screen.format.updateText(if (track == null) "" else "${track.relativePath.substringAfterLast('.', "音频").uppercase()} · $status")
        if (renderedTrack != id) {
            seekPreviewMs=null
            artworkJob?.cancel()
            renderedTrack = id; artworkBitmap=null;renderedArtworkHash = null; renderedArtworkBytes = null
            screen.details?.showArtwork(id,null)
        }
        val artwork = metadata?.mediaMetadata?.artworkData?.takeIf { it.size < 12 * 1024 * 1024 }
        if(artwork==null && renderedArtworkBytes!=null) {
            artworkJob?.cancel()
            artworkBitmap=null;renderedArtworkHash=null;renderedArtworkBytes=null
            screen.details?.showArtwork(id,null)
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
                        screen.details?.showArtwork(id,bitmap)
                    }
                }
            }
        }
        renderProgress()
        updatePlaybackAction(playbackAction())
        screen.previous.isEnabled = c.mediaItemCount > 0
        screen.next.isEnabled = c.hasNextMediaItem()
        val extras = c.sessionExtras
        val notice = extras.getString("recoveryStatus") ?: extras.getString("error")
        val error = c.playerError
        val message = notice ?: when {
            error != null -> readableError(error.cause ?: error)
            c.playWhenReady && c.playbackState == Player.STATE_BUFFERING -> "正在缓冲"
            c.isPlaying -> "正在播放"
            item != null && c.playbackState == Player.STATE_ENDED -> "播放结束"
            onboarding -> "Cruise Tune"
            item != null -> "继续上次播放 · ${time(c.currentPosition)}"
            else -> "继续你的旅程"
        }
        val failed = if (notice != null) extras.getBoolean(PlaybackService.STATUS_FAILED) else error != null
        screen.updateStatus(message, onboarding, failed)
        renderDetails()
        settingsPanel.updateStorage()
        screen.adapter.updatePlayback(id, trackPlayback(c))
    }
    private fun renderDetails() {
        val c=controller
        val metadata=app.playbackMetadata.value.forTrack(c?.currentMediaItem?.mediaId)?.mediaMetadata
        val track=currentTrack()
        val storage=if(track?.cacheKey == cacheStatus.key)cacheStatus.offline else OfflineState.UNAVAILABLE
        val offline=if(track != null && pendingOffline == track.cacheKey)OfflineState.DOWNLOADING else storage
        val state=if(track==null)LyricsState() else if(lyricsState.key == activeLyricsKey)lyricsState
            else lyricsCache.get(activeLyricsKey) ?: LyricsState(activeLyricsKey,message="正在读取歌词…")
        screen.details?.let {
            it.showArtwork(track?.id,artworkBitmap)
            it.update(metadata?.artist?.toString(),metadata?.albumTitle?.toString(),showingLyrics,state,
                displayedPosition(),track != null,offline,cacheStatus.text)
            val available = (c?.mediaItemCount ?: 0)>0
            it.setRecordPlaying(c?.isPlaying == true)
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
        screen.stylePlaybackPanel(showingLyrics)
        app.preferences.edit().putBoolean("showLyrics",showingLyrics).apply()
        renderPlayer()
    }
    private fun showTrackDetails() = setDetailsExpanded(true)
    internal fun setDetailsExpanded(expanded: Boolean) {
        if(detailsExpanded==expanded)return
        if(expanded)listPositionBeforeDetails=screen.recycler.layoutManager?.onSaveInstanceState()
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
        if (!::screen.isInitialized) return
        val c = controller ?: return
        val total = knownDuration()
        screen.seek.isEnabled = total > 0
        // Keep the track legible while the duration is loading; the disabled tint and
        // accessibility description communicate that seeking is temporarily unavailable.
        screen.seek.alpha = 1f
        screen.seek.contentDescription = if(total > 0) "播放进度" else "播放进度，等待加载时长，已恢复至 ${time(c.currentPosition)}"
        if (seekPreviewMs == null) {
            screen.seek.progress = if(total > 0) (c.currentPosition * 10000 / total).toInt().coerceIn(0,10000) else 0
        }
        screen.elapsed.updateText(time(displayedPosition()))
        val durationLabel = if (total > 0) time(total) else "时长未知"
        screen.duration.updateText(durationLabel)
        screen.duration.contentDescription = if (total > 0) "总时长 $durationLabel" else "总时长未知"
        renderLyricsAt(displayedPosition())
    }
    private fun renderLyricsAt(position:Long) {
        if(showingLyrics && lyricsState.key == activeLyricsKey) {
            screen.details?.updateLyrics(lyricsState,position)
        }
    }
    private fun showPlaybackStatus() {
        val (dialog, content) = panel("播放状态")
        paragraph(content, screen.banner.text.toString())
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
    private fun trackPlayback(c: Player?) = when {
        c?.playerError != null -> TrackPlayback.FAILED
        c?.playbackState == Player.STATE_ENDED -> TrackPlayback.ENDED
        c?.isPlaying == true -> TrackPlayback.PLAYING
        c?.playWhenReady == true && c.playbackState == Player.STATE_BUFFERING -> TrackPlayback.BUFFERING
        else -> TrackPlayback.PAUSED
    }
    internal fun command(action: String, args: Bundle = Bundle.EMPTY) { controller?.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args) }
    internal fun currentTrack(): Track? {
        val value = controller?.currentMediaItem?.mediaMetadata?.extras?.getString("track")
        if (value != trackPayload) { trackPayload = value; trackModel = value?.let { runCatching { JsonCodec.decode(it) }.getOrNull() } }
        return trackModel
    }
    internal fun keepCurrentOffline() {
        val track = currentTrack() ?: return
        if(pendingOffline==track.cacheKey)return
        try {
            app.media.keepOffline(track);pendingOffline=track.cacheKey;renderDetails();askNotificationPermission();toast("已加入离线下载")
            lifecycleScope.launch {
                delay(5000)
                if(pendingOffline==track.cacheKey) { pendingOffline=null;renderDetails();settingsPanel.updateStorage() }
            }
        } catch (e: Exception) { pendingOffline=null;renderDetails();toast(readableError(e)) }
    }
    internal fun chooseLocalDirectory() = localDirectory.launch(null)

    internal fun selectSource(id: String) {
        selectedSource = id
        showList(false)
    }

    internal fun clearSelectedSource(id: String? = null) {
        if (id == null || selectedSource == id) selectedSource = null
    }

    internal fun refreshSource(source: MusicSource) {
        app.scope.launch {
            app.library.scan(source)
            lyricsCache.invalidate()
        }
    }

    internal fun confirmLocalRemoval(title: String, message: String, action: () -> Unit) =
        confirmAction(title,message,"移除",action)
    internal fun confirmAction(title: String, message: String, confirm: String, action: () -> Unit) {
        val dialog = AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton("取消",null).setPositiveButton(confirm) { _, _ -> action() }.create()
        dialog.window?.setWindowAnimations(0); dialog.show(); Design.styleDialog(dialog,this,destructive=true)
    }
    internal fun launchTokenLogin() {
        if(!app.openConnections.directConfigured) {
            toast("本安装包未配置 Token 授权，请使用网页扫码登录")
            return
        }
        directLogin.launch(Intent(this,QuarkDirectLoginActivity::class.java))
    }
    internal fun launchWebLogin(account: String?, retryTrack: String? = null) {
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
    internal fun scanRegisteredSource(register: suspend () -> MusicSource) {
        val revision = ++navigationRevision
        app.scope.launch {
            try {
                val registered = register()
                if (!isDestroyed && revision == navigationRevision) selectSource(registered.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isDestroyed) toast(readableError(e))
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::screen.isInitialized && !refreshingAppearance) refreshAppearance(false)
    }
    internal fun refreshAppearance(syncNightMode: Boolean = true) {
        if(refreshingAppearance)return
        refreshingAppearance=true
        try {
            val settingsPosition = settingsPanel.scrollPosition()
            pendingListPosition=if(::screen.isInitialized)screen.recycler.layoutManager?.onSaveInstanceState()else null
            Design.configure(app.preferences.getBoolean("dayMode",false),app.preferences.getBoolean("highContrast",false),app.preferences.getBoolean("reduceTransparency",false))
            if(syncNightMode)androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(if(Design.light)androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES)
            Design.applySystemBars(window)
            artworkJob?.cancel();artworkBitmap=null;renderedTrack=null;renderedArtworkHash=null;renderedArtworkBytes=null
            buildScreen();renderList();renderPlayer()
            settingsPanel.redraw(settingsPosition)
        } finally {refreshingAppearance=false}
    }
    internal fun panel(title: String, width: Int = 640, closeLabel: String = "完成", source: Boolean = false): Pair<AlertDialog, LinearLayout> {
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
    internal fun closeSourcePanels() {
        sourcePanels.toList().asReversed().forEach { it.dismiss() }
    }
    internal fun stylePanel(dialog: AlertDialog) {
        val views=panels[dialog] ?: return
        Design.styleDialog(dialog,this,panelWidthDp=views.widthDp)
        views.style(dialog)
    }
    internal fun showPanel(dialog: AlertDialog) {
        dialog.window?.setWindowAnimations(0)
        dialog.show()
        stylePanel(dialog)
    }
    internal fun section(parent: LinearLayout, text: String) {
        parent.addView(Design.label(this,text,20f,Design.accent,true),LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(20);bottomMargin=dp(4) })
    }
    internal fun paragraph(parent: LinearLayout, text: String): TextView {
        val label=Design.label(this,text,20f,Design.secondary).apply { setLineSpacing(dp(5).toFloat(),1f) }
        parent.addView(label,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12);bottomMargin=dp(8) })
        return label
    }
    internal fun action(parent: LinearLayout, text: String, destructive: Boolean = false, click: () -> Unit): TouchButton {
        val button = TouchButton(this,text,destructive=destructive).apply {
            maxLines=2
            setOnClickListener { click() }
        }
        parent.addView(button,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12) })
        return button
    }
    internal fun toggle(parent: LinearLayout, text: String, key: String, default: Boolean): CalmSwitch {
        val control=CalmSwitch(this).apply {
            this.text = text; textSize = 20f; setTextColor(Design.text); minHeight = dp(if(BottomClearance.viewport(this@MainActivity)<dp(370))60 else 84)
            isChecked = app.preferences.getBoolean(key, default)
            setOnCheckedChangeListener { _, checked ->
                app.preferences.edit().putBoolean(key, checked).apply()
                if (key in listOf("dayMode","highContrast","reduceTransparency")) refreshAppearance()
                else if(key=="reduceMotion") {
                    screen.details?.setRecordPlaying(controller?.isPlaying == true)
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
    internal fun toast(text: String) { Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show() }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("source",selectedSource);outState.putBoolean("queue",showingQueue)
        outState.putBoolean("preferQueueOnOpen", preferQueueOnOpen)
        outState.putParcelable("libraryListPosition",if(!showingQueue && !detailsExpanded && ::screen.isInitialized) {
            if(pendingListStart)null else pendingListPosition ?: screen.recycler.layoutManager?.onSaveInstanceState()
        } else libraryListPosition)
        outState.putString("libraryListSource",if(!showingQueue)selectedSource else libraryListSource)
        outState.putBoolean("detailsOpen",detailsExpanded)
        outState.putParcelable("detailsListPosition",listPositionBeforeDetails)
        settingsPanel.save(outState)
        super.onSaveInstanceState(outState)
    }
    override fun onDestroy() { queueFollower.detach();panels.keys.toList().forEach { it.dismiss() }; controllerFuture?.let(MediaController::releaseFuture); artworkJob?.cancel(); super.onDestroy() }
}
