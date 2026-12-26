package com.shiftandchangemedia.soundmi

import android.Manifest
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.common.util.concurrent.ListenableFuture
import com.shiftandchangemedia.soundmi.data.AppPrefs
import com.shiftandchangemedia.soundmi.lyrics.LyricsDocument
import com.shiftandchangemedia.soundmi.lyrics.LyricsEngine
import com.shiftandchangemedia.soundmi.lyrics.OnlineLyricCandidate
import com.shiftandchangemedia.soundmi.model.AudioItem
import com.shiftandchangemedia.soundmi.model.NetworkServerType
import com.shiftandchangemedia.soundmi.model.SavedDriveLink
import com.shiftandchangemedia.soundmi.model.SavedNetworkServer
import com.shiftandchangemedia.soundmi.model.SourceType
import com.shiftandchangemedia.soundmi.player.PlaybackService
import com.shiftandchangemedia.soundmi.player.SmbAuth
import com.shiftandchangemedia.soundmi.player.TrackAuthRegistry
import com.shiftandchangemedia.soundmi.sources.AudioUtils
import com.shiftandchangemedia.soundmi.sources.BluetoothAudioManager
import com.shiftandchangemedia.soundmi.sources.CompanionCallbacks
import com.shiftandchangemedia.soundmi.sources.DevicePollResult
import com.shiftandchangemedia.soundmi.sources.DlnaServer
import com.shiftandchangemedia.soundmi.sources.GoogleDriveSource
import com.shiftandchangemedia.soundmi.sources.LanAudioSource
import com.shiftandchangemedia.soundmi.sources.LocalAudioSource
import com.shiftandchangemedia.soundmi.sources.WifiCompanionServer
import com.shiftandchangemedia.soundmi.ui.AudioListAdapter
import com.shiftandchangemedia.soundmi.ui.AudioVisualizerView
import com.shiftandchangemedia.soundmi.ui.LyricsView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.UUID

private enum class NavTab { LOCAL, DRIVE, LAN, BLUETOOTH, QUEUE }

private data class BrowseFrame(
    val title: String,
    val subtitle: String,
    val loader: suspend () -> List<AudioItem>
)

class MainActivity : AppCompatActivity(), CompanionCallbacks {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var prefs: AppPrefs
    private lateinit var localSource: LocalAudioSource
    private lateinit var driveSource: GoogleDriveSource
    private lateinit var lanSource: LanAudioSource
    private lateinit var btManager: BluetoothAudioManager
    private lateinit var lyricsEngine: LyricsEngine
    private lateinit var companionServer: WifiCompanionServer
    private lateinit var audioManager: AudioManager

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    // Mode containers
    private lateinit var splitContainer: View
    private lateinit var theaterContainer: View
    private var inTheaterMode = false

    // Left rail + library views
    private lateinit var navLocal: View
    private lateinit var navDrive: View
    private lateinit var navLan: View
    private lateinit var navBluetooth: View
    private lateinit var navQueue: View
    private lateinit var txtCompanionUrl: TextView

    private lateinit var btnBackDir: ImageButton
    private lateinit var txtBrowserTitle: TextView
    private lateinit var txtBrowserSubtitle: TextView
    private lateinit var edtSearchFilter: EditText
    private lateinit var btnActionPrimary: Button
    private lateinit var btnActionSecondary: Button
    private lateinit var btnPlayAll: Button
    private lateinit var progressLoading: ProgressBar
    private lateinit var recyclerTracks: RecyclerView
    private lateinit var emptyState: View
    private lateinit var txtEmptyTitle: TextView
    private lateinit var txtEmptyMessage: TextView

    // Split mode enlarged player views
    private lateinit var imgAlbumArt: ImageView
    private lateinit var visualizerView: AudioVisualizerView
    private lateinit var txtNowBadge: TextView
    private lateinit var btnFavorite: ImageButton
    private lateinit var txtNowTitle: TextView
    private lateinit var txtNowSubtitle: TextView
    private lateinit var btnSearchLyrics: Button
    private lateinit var btnAttachLyrics: Button
    private lateinit var btnTheaterMode: Button
    private lateinit var lyricsViewSplit: LyricsView
    private lateinit var txtLyricsOriginSplit: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var txtTimeCurrent: TextView
    private lateinit var txtTimeTotal: TextView
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnPrev: ImageButton
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnRepeat: ImageButton
    private lateinit var volumeSeekBar: SeekBar
    private lateinit var btnEqPreset: Button
    private lateinit var txtAudioOutput: TextView

    // Full-screen Theater mode views
    private lateinit var btnExitTheater: Button
    private lateinit var btnTheaterSearchLyrics: Button
    private lateinit var btnTheaterAttachLyrics: Button
    private lateinit var txtLyricsOriginTheater: TextView
    private lateinit var txtTheaterAudioOutput: TextView
    private lateinit var imgTheaterArt: ImageView
    private lateinit var visualizerTheater: AudioVisualizerView
    private lateinit var txtTheaterTitle: TextView
    private lateinit var txtTheaterSubtitle: TextView
    private lateinit var txtTheaterBadge: TextView
    private lateinit var btnTheaterFavorite: ImageButton
    private lateinit var lyricsViewTheater: LyricsView
    private lateinit var seekBarTheater: SeekBar
    private lateinit var txtTheaterCurrent: TextView
    private lateinit var txtTheaterTotal: TextView
    private lateinit var btnTheaterShuffle: ImageButton
    private lateinit var btnTheaterPrev: ImageButton
    private lateinit var btnTheaterPlayPause: ImageButton
    private lateinit var btnTheaterNext: ImageButton
    private lateinit var btnTheaterRepeat: ImageButton
    private lateinit var volumeSeekBarTheater: SeekBar
    private lateinit var btnTheaterEqPreset: Button

    private lateinit var adapter: AudioListAdapter

    // Navigation & playback state
    private var currentTab: NavTab = NavTab.LOCAL
    private var localFolderMode = false
    private var queueShowFavorites = false
    private val navStack = ArrayDeque<BrowseFrame>()
    private var discoveredDlna: List<DlnaServer> = emptyList()
    private var unfilteredItems: List<AudioItem> = emptyList()
    private var currentEmptyTitle = "No tracks yet"
    private var currentEmptyMsg = ""

    private val activeQueueItems = mutableListOf<AudioItem>()
    private var currentTrack: AudioItem? = null
    private var currentTrackLyricsUri: String? = null
    private var currentLyricsDoc: LyricsDocument? = null

    private var userSeeking = false
    private var loadJob: Job? = null
    private var lyricsJob: Job? = null
    private var devicePollJob: Job? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshCurrentTab()
        updateAudioOutputLabel()
    }

    private val safTreeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            prefs.lastLocalFolderUri = uri.toString()
            pushFrame(
                BrowseFrame("Selected Folder", uri.lastPathSegment ?: "SAF Folder") {
                    localSource.browseSafTree(uri.toString(), null)
                }
            )
        }
    }

    private val lrcFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val track = currentTrack
            if (track == null) {
                toast("Play a song first to attach lyrics")
                return@registerForActivityResult
            }
            scope.launch {
                val rawText = withContext(Dispatchers.IO) {
                    runCatching {
                        contentResolver.openInputStream(uri)?.use { ins ->
                            BufferedReader(InputStreamReader(ins, Charsets.UTF_8)).use { it.readText() }
                        }
                    }.getOrNull()
                }
                if (rawText.isNullOrBlank()) {
                    toast("Could not read lyrics file")
                } else {
                    val doc = lyricsEngine.attachLyricsToTrack(track, rawText)
                    applyLyricsDocument(doc)
                    toast("Attached lyrics to '${track.title}'")
                }
            }
        }
    }

    private val progressUpdater = object : Runnable {
        override fun run() {
            updateProgressUi()
            mainHandler.postDelayed(this, 160L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val app = application as SoundmiApp
        prefs = app.prefs
        localSource = LocalAudioSource(this)
        driveSource = GoogleDriveSource(prefs)
        lanSource = LanAudioSource(this)
        btManager = BluetoothAudioManager(this)
        lyricsEngine = LyricsEngine(this)
        companionServer = WifiCompanionServer(this, this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        bindViews()
        applyTvOverscanIfNeeded()
        setupListeners()
        requestRuntimePermissionsIfNeeded()

        val companionUrl = companionServer.start()
        txtCompanionUrl.text = if (companionUrl != null) "Wi-Fi ✓" else "Wi-Fi"

        btManager.startMonitoring {
            runOnUiThread {
                updateAudioOutputLabel()
                if (currentTab == NavTab.BLUETOOTH) loadBluetoothTab()
            }
        }
        updateAudioOutputLabel()
        updateEqButtonLabel()
        syncVolumeSliders()

        selectTab(NavTab.LOCAL)
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync().also { future ->
            future.addListener({
                runCatching {
                    val ctrl = future.get()
                    controller = ctrl
                    attachPlayerListener(ctrl)
                    syncNowPlayingUi()
                }
            }, ContextCompat.getMainExecutor(this))
        }
        mainHandler.post(progressUpdater)
    }

    override fun onStop() {
        mainHandler.removeCallbacks(progressUpdater)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        super.onStop()
    }

    override fun onDestroy() {
        devicePollJob?.cancel()
        lyricsJob?.cancel()
        btManager.stopMonitoring()
        companionServer.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun bindViews() {
        splitContainer = findViewById(R.id.splitContainer)
        theaterContainer = findViewById(R.id.theaterContainer)

        navLocal = findViewById(R.id.navLocal)
        navDrive = findViewById(R.id.navDrive)
        navLan = findViewById(R.id.navLan)
        navBluetooth = findViewById(R.id.navBluetooth)
        navQueue = findViewById(R.id.navQueue)
        txtCompanionUrl = findViewById(R.id.txtCompanionUrl)

        btnBackDir = findViewById(R.id.btnBackDir)
        txtBrowserTitle = findViewById(R.id.txtBrowserTitle)
        txtBrowserSubtitle = findViewById(R.id.txtBrowserSubtitle)
        edtSearchFilter = findViewById(R.id.edtSearchFilter)
        btnActionPrimary = findViewById(R.id.btnActionPrimary)
        btnActionSecondary = findViewById(R.id.btnActionSecondary)
        btnPlayAll = findViewById(R.id.btnPlayAll)
        progressLoading = findViewById(R.id.progressLoading)
        recyclerTracks = findViewById(R.id.recyclerTracks)
        emptyState = findViewById(R.id.emptyState)
        txtEmptyTitle = findViewById(R.id.txtEmptyTitle)
        txtEmptyMessage = findViewById(R.id.txtEmptyMessage)

        imgAlbumArt = findViewById(R.id.imgAlbumArt)
        visualizerView = findViewById(R.id.visualizerView)
        txtNowBadge = findViewById(R.id.txtNowBadge)
        btnFavorite = findViewById(R.id.btnFavorite)
        txtNowTitle = findViewById(R.id.txtNowTitle)
        txtNowSubtitle = findViewById(R.id.txtNowSubtitle)
        btnSearchLyrics = findViewById(R.id.btnSearchLyrics)
        btnAttachLyrics = findViewById(R.id.btnAttachLyrics)
        btnTheaterMode = findViewById(R.id.btnTheaterMode)
        lyricsViewSplit = findViewById(R.id.lyricsViewSplit)
        txtLyricsOriginSplit = findViewById(R.id.txtLyricsOriginSplit)
        seekBar = findViewById(R.id.seekBar)
        txtTimeCurrent = findViewById(R.id.txtTimeCurrent)
        txtTimeTotal = findViewById(R.id.txtTimeTotal)
        btnShuffle = findViewById(R.id.btnShuffle)
        btnPrev = findViewById(R.id.btnPrev)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnNext = findViewById(R.id.btnNext)
        btnRepeat = findViewById(R.id.btnRepeat)
        volumeSeekBar = findViewById(R.id.volumeSeekBar)
        btnEqPreset = findViewById(R.id.btnEqPreset)
        txtAudioOutput = findViewById(R.id.txtAudioOutput)

        btnExitTheater = findViewById(R.id.btnExitTheater)
        btnTheaterSearchLyrics = findViewById(R.id.btnTheaterSearchLyrics)
        btnTheaterAttachLyrics = findViewById(R.id.btnTheaterAttachLyrics)
        txtLyricsOriginTheater = findViewById(R.id.txtLyricsOriginTheater)
        txtTheaterAudioOutput = findViewById(R.id.txtTheaterAudioOutput)
        imgTheaterArt = findViewById(R.id.imgTheaterArt)
        visualizerTheater = findViewById(R.id.visualizerTheater)
        txtTheaterTitle = findViewById(R.id.txtTheaterTitle)
        txtTheaterSubtitle = findViewById(R.id.txtTheaterSubtitle)
        txtTheaterBadge = findViewById(R.id.txtTheaterBadge)
        btnTheaterFavorite = findViewById(R.id.btnTheaterFavorite)
        lyricsViewTheater = findViewById(R.id.lyricsViewTheater)
        seekBarTheater = findViewById(R.id.seekBarTheater)
        txtTheaterCurrent = findViewById(R.id.txtTheaterCurrent)
        txtTheaterTotal = findViewById(R.id.txtTheaterTotal)
        btnTheaterShuffle = findViewById(R.id.btnTheaterShuffle)
        btnTheaterPrev = findViewById(R.id.btnTheaterPrev)
        btnTheaterPlayPause = findViewById(R.id.btnTheaterPlayPause)
        btnTheaterNext = findViewById(R.id.btnTheaterNext)
        btnTheaterRepeat = findViewById(R.id.btnTheaterRepeat)
        volumeSeekBarTheater = findViewById(R.id.volumeSeekBarTheater)
        btnTheaterEqPreset = findViewById(R.id.btnTheaterEqPreset)

        lyricsViewSplit.setTheaterMode(false)
        lyricsViewTheater.setTheaterMode(true)

        adapter = AudioListAdapter(
            onClick = { item, pos -> onListItemClicked(item, pos) },
            onLongClick = { item, _ -> onListItemLongClicked(item) }
        )
        recyclerTracks.layoutManager = LinearLayoutManager(this)
        recyclerTracks.adapter = adapter
    }

    private fun setupListeners() {
        navLocal.setOnClickListener { selectTab(NavTab.LOCAL) }
        navDrive.setOnClickListener { selectTab(NavTab.DRIVE) }
        navLan.setOnClickListener { selectTab(NavTab.LAN) }
        navBluetooth.setOnClickListener { selectTab(NavTab.BLUETOOTH) }
        navQueue.setOnClickListener { selectTab(NavTab.QUEUE) }

        findViewById<View>(R.id.btnCompanionInfo).setOnClickListener { showCompanionInfoDialog() }
        findViewById<View>(R.id.btnOutputRoute).setOnClickListener {
            setTheaterMode(false)
            selectTab(NavTab.BLUETOOTH)
        }
        findViewById<View>(R.id.btnTheaterOutputRoute).setOnClickListener {
            setTheaterMode(false)
            selectTab(NavTab.BLUETOOTH)
        }

        btnBackDir.setOnClickListener { popNavStack() }

        edtSearchFilter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                applyFilterAndRender()
            }
        })

        btnActionPrimary.setOnClickListener {
            when (currentTab) {
                NavTab.LOCAL -> {
                    localFolderMode = !localFolderMode
                    navStack.clear()
                    loadLocalTab()
                }
                NavTab.DRIVE -> showAddDriveLinkDialog()
                NavTab.LAN -> showAddNetworkServerDialog()
                NavTab.BLUETOOTH -> btManager.openBluetoothSettings()
                NavTab.QUEUE -> {
                    queueShowFavorites = !queueShowFavorites
                    loadQueueTab()
                }
            }
        }

        btnActionSecondary.setOnClickListener {
            when (currentTab) {
                NavTab.LOCAL -> {
                    runCatching { safTreeLauncher.launch(null) }
                        .onFailure {
                            localFolderMode = true
                            loadLocalTab()
                        }
                }
                NavTab.DRIVE -> showDriveAuthDialog()
                NavTab.LAN -> scanDlnaAndReloadLan()
                NavTab.BLUETOOTH -> loadBluetoothTab()
                NavTab.QUEUE -> {
                    if (!queueShowFavorites) {
                        controller?.clearMediaItems()
                        activeQueueItems.clear()
                        loadQueueTab()
                    } else {
                        loadQueueTab()
                    }
                }
            }
        }

        btnPlayAll.setOnClickListener {
            val playable = adapter.currentItems().filter { !it.isFolder }
            if (playable.isEmpty()) {
                toast("No audio tracks in current view")
            } else {
                playTrackList(playable, 0)
            }
        }

        // Lyrics & Theater actions (both modes)
        val searchAction = View.OnClickListener { showSearchLyricsDialog() }
        val attachAction = View.OnClickListener { showAttachLyricsDialog() }
        btnSearchLyrics.setOnClickListener(searchAction)
        btnTheaterSearchLyrics.setOnClickListener(searchAction)
        btnAttachLyrics.setOnClickListener(attachAction)
        btnTheaterAttachLyrics.setOnClickListener(attachAction)

        btnTheaterMode.setOnClickListener { setTheaterMode(true) }
        btnExitTheater.setOnClickListener { setTheaterMode(false) }

        val seekLineHandler: (Long) -> Unit = { targetMs ->
            controller?.seekTo(targetMs)
            updateProgressUi()
        }
        lyricsViewSplit.onLineSeekRequested = seekLineHandler
        lyricsViewTheater.onLineSeekRequested = seekLineHandler

        // Playback controls (shared across Split & Theater)
        val playPauseAction = View.OnClickListener { togglePlayPause() }
        val prevAction = View.OnClickListener { controller?.seekToPrevious() }
        val nextAction = View.OnClickListener { controller?.seekToNext() }
        val shuffleAction = View.OnClickListener {
            val ctrl = controller ?: return@OnClickListener
            ctrl.shuffleModeEnabled = !ctrl.shuffleModeEnabled
            updateModeButtons()
        }
        val repeatAction = View.OnClickListener {
            val ctrl = controller ?: return@OnClickListener
            ctrl.repeatMode = when (ctrl.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            updateModeButtons()
        }
        val favAction = View.OnClickListener {
            val track = currentTrack ?: return@OnClickListener
            val added = prefs.toggleFavorite(track)
            updateFavoriteIcon()
            toast(if (added) "Added to Favorites" else "Removed from Favorites")
            if (currentTab == NavTab.QUEUE && queueShowFavorites) loadQueueTab()
        }
        val eqAction = View.OnClickListener {
            val eq = (application as SoundmiApp).equalizerManager
            val nextIdx = (prefs.eqPresetIndex + 1) % eq.presets.size
            prefs.eqPresetIndex = nextIdx
            eq.applyPreset(nextIdx)
            updateEqButtonLabel()
            toast("Equalizer: ${eq.presets[nextIdx].name}")
        }

        btnPlayPause.setOnClickListener(playPauseAction)
        btnTheaterPlayPause.setOnClickListener(playPauseAction)
        btnPrev.setOnClickListener(prevAction)
        btnTheaterPrev.setOnClickListener(prevAction)
        btnNext.setOnClickListener(nextAction)
        btnTheaterNext.setOnClickListener(nextAction)
        btnShuffle.setOnClickListener(shuffleAction)
        btnTheaterShuffle.setOnClickListener(shuffleAction)
        btnRepeat.setOnClickListener(repeatAction)
        btnTheaterRepeat.setOnClickListener(repeatAction)
        btnFavorite.setOnClickListener(favAction)
        btnTheaterFavorite.setOnClickListener(favAction)
        btnEqPreset.setOnClickListener(eqAction)
        btnTheaterEqPreset.setOnClickListener(eqAction)

        val seekListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = controller?.duration ?: 0L
                    if (dur > 0) {
                        val formatted = AudioUtils.formatDuration((dur * progress) / 1000L)
                        txtTimeCurrent.text = formatted
                        txtTheaterCurrent.text = formatted
                    }
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                userSeeking = false
                val dur = controller?.duration ?: 0L
                if (dur > 0 && sb != null) {
                    controller?.seekTo((dur * sb.progress) / 1000L)
                }
            }
        }
        seekBar.setOnSeekBarChangeListener(seekListener)
        seekBarTheater.setOnSeekBarChangeListener(seekListener)

        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        volumeSeekBar.max = maxVol
        volumeSeekBarTheater.max = maxVol
        val volListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                    if (sb != volumeSeekBar) volumeSeekBar.progress = progress
                    if (sb != volumeSeekBarTheater) volumeSeekBarTheater.progress = progress
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        }
        volumeSeekBar.setOnSeekBarChangeListener(volListener)
        volumeSeekBarTheater.setOnSeekBarChangeListener(volListener)
    }

    private fun setTheaterMode(enabled: Boolean) {
        inTheaterMode = enabled
        splitContainer.visibility = if (enabled) View.GONE else View.VISIBLE
        theaterContainer.visibility = if (enabled) View.VISIBLE else View.GONE
        if (enabled) {
            btnTheaterPlayPause.requestFocus()
        } else {
            btnTheaterMode.requestFocus()
        }
    }

    // --- Tab Selection & Navigation ---

    private fun selectTab(tab: NavTab) {
        currentTab = tab
        navStack.clear()
        btnBackDir.visibility = View.GONE
        edtSearchFilter.setText("")

        navLocal.isSelected = tab == NavTab.LOCAL
        navDrive.isSelected = tab == NavTab.DRIVE
        navLan.isSelected = tab == NavTab.LAN
        navBluetooth.isSelected = tab == NavTab.BLUETOOTH
        navQueue.isSelected = tab == NavTab.QUEUE

        refreshCurrentTab()
    }

    private fun refreshCurrentTab() {
        when (currentTab) {
            NavTab.LOCAL -> loadLocalTab()
            NavTab.DRIVE -> loadDriveTab()
            NavTab.LAN -> loadLanTab()
            NavTab.BLUETOOTH -> loadBluetoothTab()
            NavTab.QUEUE -> loadQueueTab()
        }
    }

    private fun pushFrame(frame: BrowseFrame) {
        navStack.addLast(frame)
        edtSearchFilter.setText("")
        loadTopFrame()
    }

    private fun popNavStack(): Boolean {
        if (navStack.isEmpty()) return false
        navStack.removeLast()
        edtSearchFilter.setText("")
        if (navStack.isEmpty()) {
            btnBackDir.visibility = View.GONE
            refreshCurrentTab()
        } else {
            loadTopFrame()
        }
        return true
    }

    private fun loadTopFrame() {
        val frame = navStack.lastOrNull() ?: return
        btnBackDir.visibility = View.VISIBLE
        txtBrowserTitle.text = frame.title
        txtBrowserSubtitle.text = frame.subtitle
        runAsyncListLoad(
            emptyTitle = "Folder is empty",
            emptyMsg = "No supported audio files found in this folder."
        ) {
            frame.loader()
        }
    }

    // --- Tab 1: Local Music ---

    private fun loadLocalTab() {
        btnBackDir.visibility = View.GONE
        btnPlayAll.visibility = View.VISIBLE
        btnActionPrimary.text = if (localFolderMode) "All Songs" else "Folders"
        btnActionSecondary.text = "Pick Folder"

        if (localFolderMode) {
            txtBrowserTitle.text = "Local & USB"
            txtBrowserSubtitle.text = "Internal storage, SD, or Fire TV USB OTG"
            runAsyncListLoad(
                emptyTitle = "No readable storage folders",
                emptyMsg = "Grant storage permission or use Pick Folder."
            ) {
                val roots = localSource.getStorageRoots().toMutableList()
                val safUri = prefs.lastLocalFolderUri
                if (safUri.isNotBlank()) {
                    roots.add(
                        0,
                        AudioItem(
                            id = "saf_saved",
                            title = "Saved Music Folder (SAF)",
                            subtitle = Uri.parse(safUri).lastPathSegment ?: safUri,
                            uri = safUri,
                            source = SourceType.LOCAL,
                            isFolder = true,
                            format = "SAF"
                        )
                    )
                }
                roots
            }
        } else {
            txtBrowserTitle.text = "Local Music"
            txtBrowserSubtitle.text = "Device audio library"
            runAsyncListLoad(
                emptyTitle = "No local music found",
                emptyMsg = "Add MP3/FLAC to Music/Download, plug in USB, or cast via Wi-Fi Remote (${companionServer.getAddressUrl() ?: "same Wi-Fi"})."
            ) {
                val items = localSource.scanMediaStore()
                if (items.isNotEmpty()) {
                    txtBrowserSubtitle.post { txtBrowserSubtitle.text = "${items.size} tracks" }
                }
                items
            }
        }
    }

    // --- Tab 2: Google Drive ---

    private fun loadDriveTab() {
        btnBackDir.visibility = View.GONE
        btnPlayAll.visibility = View.VISIBLE
        btnActionPrimary.text = "+ Link"
        btnActionSecondary.text = if (prefs.driveAccessToken.isNotBlank()) "Auth ✓" else "Sign In"
        txtBrowserTitle.text = "Google Drive"
        val signedIn = prefs.driveAccessToken.isNotBlank()
        txtBrowserSubtitle.text = when {
            signedIn -> "Connected via OAuth 2.0"
            prefs.driveApiKey.isNotBlank() -> "API Key active"
            else -> "Paste shared link/folder or Sign In"
        }

        val rows = mutableListOf<AudioItem>()
        if (signedIn) {
            rows.add(
                AudioItem(
                    id = "gdrive_my_root",
                    title = "My Google Drive (Folders)",
                    subtitle = "Browse private Drive folders",
                    uri = "gdrive://folder/root",
                    source = SourceType.GOOGLE_DRIVE,
                    isFolder = true,
                    format = "OAUTH",
                    extraId = "root"
                )
            )
            rows.add(
                AudioItem(
                    id = "gdrive_all_audio",
                    title = "All Audio in My Drive",
                    subtitle = "All MP3, FLAC, WAV, M4A, OGG",
                    uri = "gdrive://all_audio",
                    source = SourceType.GOOGLE_DRIVE,
                    isFolder = true,
                    format = "ALL"
                )
            )
        }

        for (link in prefs.getDriveLinks()) {
            if (link.isFolder) {
                rows.add(
                    AudioItem(
                        id = "saved_drive_${link.id}",
                        title = link.name,
                        subtitle = "Shared Folder · Long-press to remove",
                        uri = "gdrive://folder/${link.driveId}",
                        source = SourceType.GOOGLE_DRIVE,
                        isFolder = true,
                        format = "DIR",
                        extraId = link.driveId
                    )
                )
            } else {
                val token = prefs.driveAccessToken
                val url = if (token.isNotBlank() || prefs.driveApiKey.isNotBlank()) {
                    driveSource.apiMediaStreamUrl(link.driveId, if (token.isBlank()) prefs.driveApiKey else "")
                } else {
                    driveSource.directPublicStreamUrl(link.driveId)
                }
                rows.add(
                    AudioItem(
                        id = "saved_drive_${link.id}",
                        title = link.name,
                        subtitle = "Google Drive · Long-press to remove",
                        uri = url,
                        source = SourceType.GOOGLE_DRIVE,
                        isFolder = false,
                        format = "DRIVE",
                        httpHeaders = if (token.isNotBlank()) mapOf("Authorization" to "Bearer $token") else emptyMap(),
                        extraId = link.driveId
                    )
                )
            }
        }

        displayItems(
            rows,
            "Connect Google Drive",
            "Tap '+ Link' to add any shared Drive audio file/folder, paste via Wi-Fi Remote (${companionServer.getAddressUrl() ?: "LAN"}), or tap 'Sign In' for TV OAuth."
        )
    }

    // --- Tab 3: Local Network (LAN) ---

    private fun loadLanTab() {
        btnBackDir.visibility = View.GONE
        btnPlayAll.visibility = View.GONE
        btnActionPrimary.text = "+ Share"
        btnActionSecondary.text = "Scan LAN"
        txtBrowserTitle.text = "Local Network"
        txtBrowserSubtitle.text = "DLNA · SMB · WebDAV · Streams"

        val rows = buildLanRootItems()
        if (discoveredDlna.isEmpty()) {
            scanDlnaAndReloadLan()
        } else {
            displayItems(
                rows,
                "No LAN sources yet",
                "Tap 'Scan LAN' to discover DLNA servers or '+ Share' for SMB/WebDAV/HTTP."
            )
        }
    }

    private fun buildLanRootItems(): List<AudioItem> {
        val rows = mutableListOf<AudioItem>()
        for (srv in discoveredDlna) {
            rows.add(
                AudioItem(
                    id = srv.id,
                    title = srv.name,
                    subtitle = "DLNA / UPnP Media Server",
                    uri = srv.controlUrl,
                    source = SourceType.LAN_DLNA,
                    isFolder = true,
                    format = "DLNA",
                    extraId = "0"
                )
            )
        }
        for (saved in prefs.getNetworkServers()) {
            val srcType = when (saved.type) {
                NetworkServerType.SMB -> SourceType.LAN_SMB
                NetworkServerType.WEBDAV -> SourceType.LAN_WEBDAV
                NetworkServerType.STREAM -> SourceType.LAN_STREAM
            }
            val isFolder = saved.type != NetworkServerType.STREAM || AudioUtils.isPlaylistFile(saved.url)
            rows.add(
                AudioItem(
                    id = "saved_lan_${saved.id}",
                    title = saved.name,
                    subtitle = "${saved.url} · Long-press to delete",
                    uri = saved.url,
                    source = srcType,
                    isFolder = isFolder,
                    format = saved.type.name,
                    smbUsername = saved.username,
                    smbPassword = saved.password,
                    smbDomain = saved.domain,
                    extraId = saved.id
                )
            )
        }
        return rows
    }

    private fun scanDlnaAndReloadLan() {
        loadJob?.cancel()
        progressLoading.visibility = View.VISIBLE
        txtBrowserSubtitle.text = "Scanning Wi-Fi for DLNA servers..."
        loadJob = scope.launch {
            val found = lanSource.discoverDlnaServers()
            discoveredDlna = found
            progressLoading.visibility = View.INVISIBLE
            txtBrowserSubtitle.text = if (found.isNotEmpty()) {
                "${found.size} DLNA + ${prefs.getNetworkServers().size} saved"
            } else {
                "Use '+ Share' for SMB/WebDAV or cast via Wi-Fi"
            }
            val rows = buildLanRootItems()
            displayItems(
                rows,
                "No Local Network sources",
                "Tap '+ Share' for SMB/WebDAV/HTTP or open ${companionServer.getAddressUrl() ?: "Wi-Fi Remote"} from your phone."
            )
        }
    }

    // --- Tab 4: Bluetooth ---

    private fun loadBluetoothTab() {
        btnBackDir.visibility = View.GONE
        btnPlayAll.visibility = View.VISIBLE
        btnActionPrimary.text = "Pair / BT"
        btnActionSecondary.text = "Refresh"
        txtBrowserTitle.text = "Bluetooth Audio"
        val route = btManager.getActiveAudioOutputSummary()
        txtBrowserSubtitle.text = "Output: $route · AVRCP Ready"

        runAsyncListLoad(
            emptyTitle = "No Bluetooth devices",
            emptyMsg = "Tap 'Pair / BT' to connect speakers, soundbars, or headphones."
        ) {
            val rows = mutableListOf<AudioItem>()
            for (dev in btManager.getPairedAudioDevices()) {
                rows.add(
                    AudioItem(
                        id = "bt_dev_${dev.address}",
                        title = dev.name,
                        subtitle = "${dev.deviceTypeLabel} · Tap to manage",
                        uri = "bt://device/${dev.address}",
                        source = SourceType.BLUETOOTH,
                        isFolder = true,
                        format = if (dev.isConnected) "CONNECTED" else "PAIRED"
                    )
                )
            }
            rows.addAll(localSource.scanBluetoothReceivedFiles())
            rows
        }
    }

    // --- Tab 5: Queue & Favorites ---

    private fun loadQueueTab() {
        btnBackDir.visibility = View.GONE
        btnPlayAll.visibility = View.VISIBLE
        btnActionPrimary.text = if (queueShowFavorites) "Queue" else "Favorites"
        btnActionSecondary.text = if (queueShowFavorites) "Refresh" else "Clear"

        if (queueShowFavorites) {
            val favs = prefs.getFavorites()
            txtBrowserTitle.text = "Favorites"
            txtBrowserSubtitle.text = "${favs.size} saved track(s)"
            displayItems(favs, "No favorites yet", "Tap the heart button on the player to save any track.")
        } else {
            txtBrowserTitle.text = "Up Next Queue"
            txtBrowserSubtitle.text = "${activeQueueItems.size} track(s) queued"
            displayItems(activeQueueItems, "Queue is empty", "Play a track from Local, Drive, LAN, or Bluetooth.")
        }
    }

    // --- Item Click Handling ---

    private fun onListItemClicked(item: AudioItem, position: Int) {
        if (item.source == SourceType.BLUETOOTH && item.isFolder) {
            btManager.openBluetoothSettings()
            return
        }

        if (item.isFolder) {
            when (item.source) {
                SourceType.LOCAL -> {
                    if (item.uri.startsWith("content://")) {
                        pushFrame(BrowseFrame(item.title, "Selected Folder") {
                            localSource.browseSafTree(item.uri, item.extraId)
                        })
                    } else {
                        pushFrame(BrowseFrame(item.title, item.uri) {
                            localSource.browseDirectory(item.uri)
                        })
                    }
                }
                SourceType.GOOGLE_DRIVE -> {
                    if (item.uri == "gdrive://all_audio") {
                        pushFrame(BrowseFrame("All Drive Audio", "Google Drive") {
                            driveSource.listAllSignedInAudio().getOrElse { e ->
                                runOnUiThread { toast(e.message ?: "Drive error") }
                                emptyList()
                            }
                        })
                    } else {
                        val folderId = item.extraId ?: "root"
                        pushFrame(BrowseFrame(item.title, "Google Drive Folder") {
                            driveSource.browseFolder(folderId).getOrElse { e ->
                                runOnUiThread { toast(e.message ?: "Unable to open folder") }
                                emptyList()
                            }
                        })
                    }
                }
                SourceType.LAN_DLNA -> {
                    val objId = item.extraId ?: "0"
                    pushFrame(BrowseFrame(item.title, "DLNA Server") {
                        lanSource.browseDlna(item.uri, objId).getOrElse { e ->
                            runOnUiThread { toast("DLNA error: ${e.message}") }
                            emptyList()
                        }
                    })
                }
                SourceType.LAN_SMB -> {
                    pushFrame(BrowseFrame(item.title, item.uri) {
                        lanSource.browseSmb(
                            item.uri,
                            item.smbUsername.orEmpty(),
                            item.smbPassword.orEmpty(),
                            item.smbDomain.orEmpty()
                        ).getOrElse { e ->
                            runOnUiThread { toast("SMB error: ${e.message}") }
                            emptyList()
                        }
                    })
                }
                SourceType.LAN_WEBDAV, SourceType.LAN_STREAM -> {
                    val saved = prefs.getNetworkServers().firstOrNull { it.id == item.extraId }
                    pushFrame(BrowseFrame(item.title, item.uri) {
                        if (saved != null && saved.type == NetworkServerType.STREAM) {
                            lanSource.loadStreamOrPlaylist(saved).getOrElse { e ->
                                runOnUiThread { toast("Playlist error: ${e.message}") }
                                emptyList()
                            }
                        } else {
                            lanSource.browseWebDavOrHttp(
                                item.uri,
                                saved?.username ?: item.smbUsername.orEmpty(),
                                saved?.password ?: item.smbPassword.orEmpty()
                            ).getOrElse { e ->
                                runOnUiThread { toast("Network error: ${e.message}") }
                                emptyList()
                            }
                        }
                    })
                }
                else -> Unit
            }
            return
        }

        if (currentTab == NavTab.QUEUE && !queueShowFavorites && edtSearchFilter.text.isNullOrBlank()) {
            controller?.seekToDefaultPosition(position)
            controller?.play()
            return
        }

        val allPlayable = adapter.currentItems().filter { !it.isFolder }
        val startIndex = allPlayable.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        playTrackList(allPlayable, startIndex)
    }

    private fun onListItemLongClicked(item: AudioItem): Boolean {
        if (item.id.startsWith("saved_drive_")) {
            val savedId = item.id.removePrefix("saved_drive_")
            AlertDialog.Builder(this, R.style.SoundmiDialog)
                .setTitle("Remove Drive Link?")
                .setMessage(item.title)
                .setPositiveButton("Remove") { _, _ ->
                    prefs.removeDriveLink(savedId)
                    loadDriveTab()
                }
                .setNegativeButton("Cancel", null)
                .show()
            return true
        }
        if (item.id.startsWith("saved_lan_")) {
            val savedId = item.id.removePrefix("saved_lan_")
            AlertDialog.Builder(this, R.style.SoundmiDialog)
                .setTitle("Delete Network Share?")
                .setMessage("${item.title}\n${item.uri}")
                .setPositiveButton("Delete") { _, _ ->
                    prefs.removeNetworkServer(savedId)
                    loadLanTab()
                }
                .setNegativeButton("Cancel", null)
                .show()
            return true
        }
        if (!item.isFolder) {
            val added = prefs.toggleFavorite(item)
            toast(if (added) "Saved '${item.title}' to Favorites" else "Removed from Favorites")
            updateFavoriteIcon()
            return true
        }
        return false
    }

    // --- Playback & Lyrics Sync ---

    private fun playTrackList(tracks: List<AudioItem>, startIndex: Int) {
        val ctrl = controller
        if (ctrl == null) {
            toast("Audio engine starting...")
            return
        }

        val mediaItems = tracks.map { track ->
            if (track.httpHeaders.isNotEmpty()) {
                TrackAuthRegistry.registerHeaders(track.uri, track.httpHeaders)
            }
            if (track.uri.startsWith("smb://", ignoreCase = true)) {
                TrackAuthRegistry.registerSmbAuth(
                    track.uri,
                    SmbAuth(
                        username = track.smbUsername.orEmpty(),
                        password = track.smbPassword.orEmpty(),
                        domain = track.smbDomain.orEmpty()
                    )
                )
            }
            val meta = MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.subtitle)
                .apply {
                    if (!track.artworkUri.isNullOrBlank()) {
                        setArtworkUri(Uri.parse(track.artworkUri))
                    }
                }
                .build()

            MediaItem.Builder()
                .setMediaId(track.id)
                .setUri(track.uri)
                .setMediaMetadata(meta)
                .build()
        }

        activeQueueItems.clear()
        activeQueueItems.addAll(tracks)
        currentTrack = tracks.getOrNull(startIndex)

        ctrl.setMediaItems(mediaItems, startIndex, 0L)
        ctrl.prepare()
        ctrl.play()
        syncNowPlayingUi()
    }

    private fun togglePlayPause() {
        val ctrl = controller ?: return
        if (ctrl.isPlaying) {
            ctrl.pause()
        } else {
            if (ctrl.mediaItemCount == 0) {
                val playable = adapter.currentItems().filter { !it.isFolder }
                if (playable.isNotEmpty()) {
                    playTrackList(playable, 0)
                    return
                }
            }
            ctrl.play()
        }
    }

    private fun attachPlayerListener(ctrl: MediaController) {
        ctrl.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncNowPlayingUi()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val idx = ctrl.currentMediaItemIndex
                if (idx in activeQueueItems.indices) {
                    currentTrack = activeQueueItems[idx]
                }
                syncNowPlayingUi()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                syncNowPlayingUi()
            }

            override fun onPlayerError(error: PlaybackException) {
                toast("Playback error: ${error.localizedMessage ?: error.errorCodeName}")
                syncNowPlayingUi()
            }
        })
    }

    private fun syncNowPlayingUi() {
        val ctrl = controller
        val isPlaying = ctrl?.isPlaying == true
        val icon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        btnPlayPause.setImageResource(icon)
        btnTheaterPlayPause.setImageResource(icon)
        visualizerView.setPlaying(isPlaying)
        visualizerTheater.setPlaying(isPlaying)

        val idx = ctrl?.currentMediaItemIndex ?: -1
        if (idx in activeQueueItems.indices) {
            currentTrack = activeQueueItems[idx]
        }

        val track = currentTrack
        if (track != null) {
            val sub = track.subtitle.ifBlank { track.source.badge }
            val badge = listOf(track.format, track.source.badge)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" · ")

            txtNowTitle.text = track.title
            txtNowSubtitle.text = sub
            txtNowBadge.text = badge

            txtTheaterTitle.text = track.title
            txtTheaterSubtitle.text = sub
            txtTheaterBadge.text = badge

            adapter.setPlayingUri(track.uri)
            loadArtworkForTrack(track)

            if (currentTrackLyricsUri != track.uri) {
                currentTrackLyricsUri = track.uri
                loadLyricsForTrack(track)
            }
        } else {
            txtNowTitle.text = getString(R.string.now_playing_idle)
            txtNowSubtitle.text = getString(R.string.now_playing_idle_sub)
            txtNowBadge.text = "SOUNDMI"

            txtTheaterTitle.text = getString(R.string.now_playing_idle)
            txtTheaterSubtitle.text = getString(R.string.now_playing_idle_sub)
            txtTheaterBadge.text = "SOUNDMI"

            imgAlbumArt.setImageResource(R.drawable.ic_soundmi_mark)
            imgTheaterArt.setImageResource(R.drawable.ic_soundmi_mark)
            adapter.setPlayingUri(null)
            currentTrackLyricsUri = null
            currentLyricsDoc = null
            setLyricsStatus("Play a song to view live synced lyrics", "Lyrics Ready")
        }

        updateFavoriteIcon()
        updateModeButtons()
        updateProgressUi()
    }

    private fun loadLyricsForTrack(track: AudioItem) {
        lyricsJob?.cancel()
        currentLyricsDoc = null
        setLyricsStatus("Loading lyrics for \"${track.title}\"...", "Searching...")
        lyricsJob = scope.launch {
            val doc = lyricsEngine.loadLyricsForTrack(
                track,
                allowInternet = prefs.autoSearchLyricsOnline
            )
            if (currentTrack?.uri != track.uri) return@launch
            if (doc != null && doc.lines.isNotEmpty()) {
                applyLyricsDocument(doc)
            } else {
                setLyricsStatus(
                    "No lyrics found · Tap 'Search Lyrics' or 'Attach LRC'",
                    "No Lyrics"
                )
            }
        }
    }

    private fun applyLyricsDocument(doc: LyricsDocument) {
        currentLyricsDoc = doc
        val badgeText = when {
            doc.isSynced && doc.origin.label != "Synced" -> "${doc.origin.label} · Synced"
            doc.isSynced -> "Synced LRC"
            else -> doc.origin.label
        }
        txtLyricsOriginSplit.text = badgeText
        txtLyricsOriginTheater.text = badgeText
        lyricsViewSplit.setLyrics(doc)
        lyricsViewTheater.setLyrics(doc)
        val pos = controller?.currentPosition ?: 0L
        lyricsViewSplit.updatePlaybackPosition(pos)
        lyricsViewTheater.updatePlaybackPosition(pos)
    }

    private fun setLyricsStatus(message: String, badge: String) {
        txtLyricsOriginSplit.text = badge
        txtLyricsOriginTheater.text = badge
        lyricsViewSplit.setStatusMessage(message)
        lyricsViewTheater.setStatusMessage(message)
    }

    // --- Lyrics Search & Attach Dialogs ---

    private fun showSearchLyricsDialog() {
        val track = currentTrack
        val defaultQuery = if (track != null) lyricsEngine.buildSearchQueryForTrack(track) else ""

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 24, 44, 10)
        }
        val edtQuery = EditText(this).apply {
            hint = "Artist + Song Title (e.g. Daft Punk Instant Crush)"
            setText(defaultQuery)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        val info = TextView(this).apply {
            text = "Searches LRCLIB online for timestamped synced (.lrc) and plain lyrics. Selected lyrics are automatically attached & saved to this song."
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            textSize = 12f
            setPadding(0, 10, 0, 0)
        }
        container.addView(edtQuery)
        container.addView(info)

        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Search Internet Lyrics")
            .setView(container)
            .setPositiveButton("Search") { _, _ ->
                val q = edtQuery.text.toString().trim()
                if (q.isNotBlank()) runOnlineLyricsSearch(q)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runOnlineLyricsSearch(query: String) {
        progressLoading.visibility = View.VISIBLE
        toast("Searching lyrics for \"$query\"...")
        scope.launch {
            val res = lyricsEngine.searchOnline(query)
            progressLoading.visibility = View.INVISIBLE
            res.onFailure { e ->
                toast("Lyrics search failed: ${e.message}")
            }.onSuccess { candidates ->
                if (candidates.isEmpty()) {
                    toast("No lyrics found for \"$query\"")
                } else {
                    showLyricsCandidatesDialog(candidates)
                }
            }
        }
    }

    private fun showLyricsCandidatesDialog(candidates: List<OnlineLyricCandidate>) {
        val labels = candidates.take(15).map { c ->
            val tag = if (c.hasSynced) "[SYNCED]" else "[PLAIN]"
            val dur = if (c.durationSec > 0) " (${AudioUtils.formatDuration((c.durationSec * 1000).toLong())})" else ""
            "$tag ${c.trackName} — ${c.artistName}$dur"
        }.toTypedArray()

        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Pick Lyrics Match (Saves to Song)")
            .setItems(labels) { _, which ->
                val picked = candidates[which]
                val raw = picked.bestRaw
                val track = currentTrack
                if (track != null) {
                    scope.launch {
                        val saved = lyricsEngine.attachLyricsToTrack(track, raw)
                        applyLyricsDocument(saved)
                        toast("Attached & saved lyrics for '${track.title}'")
                    }
                } else {
                    val doc = lyricsEngine.parseLyricsText(raw, com.shiftandchangemedia.soundmi.lyrics.LyricsOrigin.ONLINE_SYNCED)
                    applyLyricsDocument(doc)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAttachLyricsDialog() {
        val track = currentTrack
        if (track == null) {
            toast("Play a song first to attach lyrics")
            return
        }
        val options = arrayOf(
            "Paste or Edit Lyrics (.lrc or Plain Text)",
            "Pick .lrc / .txt File from Device",
            "Upload .lrc from Phone (Wi-Fi Remote)",
            "Clear Attached Lyrics & Re-Search"
        )
        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Attach Lyrics to '${track.title}'")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showPasteEditLyricsDialog(track)
                    1 -> runCatching {
                        lrcFilePickerLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
                    }.onFailure { toast("File picker unavailable on this device — use Wi-Fi Remote or Paste.") }
                    2 -> showCompanionInfoDialog()
                    3 -> {
                        scope.launch {
                            lyricsEngine.removeAttachedLyrics(track)
                            toast("Cleared attached lyrics")
                            loadLyricsForTrack(track)
                        }
                    }
                }
            }
            .show()
    }

    private fun showPasteEditLyricsDialog(track: AudioItem) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 10)
        }
        val edt = EditText(this).apply {
            hint = "[00:12.34] Paste synced .lrc or plain lyrics here..."
            setText(currentLyricsDoc?.rawText.orEmpty())
            minLines = 6
            maxLines = 12
            isSingleLine = false
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
            textSize = 13f
        }
        container.addView(edt)

        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Edit / Attach Lyrics")
            .setView(container)
            .setPositiveButton("Save to Song") { _, _ ->
                val raw = edt.text.toString().trim()
                if (raw.isBlank()) {
                    toast("Lyrics cannot be empty")
                } else {
                    scope.launch {
                        val doc = lyricsEngine.attachLyricsToTrack(track, raw)
                        applyLyricsDocument(doc)
                        toast("Lyrics attached & saved!")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --- Artwork, Progress, Volume & Indicators ---

    private fun applyTvOverscanIfNeeded() {
        val uiMode = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK
        if (uiMode == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) {
            val horiz = (24 * resources.displayMetrics.density).toInt()
            val vert = (18 * resources.displayMetrics.density).toInt()
            splitContainer.setPadding(horiz, vert, horiz, vert)
            theaterContainer.setPadding(horiz, vert, horiz, vert)
        }
    }

    private fun showSettingsAboutDialog() {
        val onlineState = if (prefs.autoSearchLyricsOnline) "ON" else "OFF"
        val options = arrayOf(
            "Auto-Search Online Lyrics (LRCLIB): $onlineState",
            "Wi-Fi Remote & Cast Address",
            "Bluetooth Audio Settings",
            "About Soundmi & Privacy (Shift and Change Media)"
        )
        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Soundmi · Settings & Info")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val next = !prefs.autoSearchLyricsOnline
                        prefs.autoSearchLyricsOnline = next
                        toast("Auto-search online lyrics: ${if (next) "ON" else "OFF"}")
                        currentTrack?.let { loadLyricsForTrack(it) }
                    }
                    1 -> showCompanionInfoDialog()
                    2 -> btManager.openBluetoothSettings()
                    3 -> {
                        AlertDialog.Builder(this, R.style.SoundmiDialog)
                            .setTitle("Soundmi v1.0.0")
                            .setMessage(
                                "Published by Shift and Change Media\n" +
                                    "Package: com.shiftandchangemedia.soundmi\n\n" +
                                    "Privacy Summary:\n" +
                                    "• Soundmi does not collect, sell, or track personal analytics.\n" +
                                    "• Local music, favorites, and attached .lrc lyrics remain on your device.\n" +
                                    "• Network connections are made only to sources you choose (Google Drive, your LAN/NAS servers, and optional LRCLIB lyrics lookups)."
                            )
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun decodeSampledBitmap(bytes: ByteArray, maxSizePx: Int = 512): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxSizePx || bounds.outHeight / sample > maxSizePx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun loadArtworkForTrack(track: AudioItem) {
        imgAlbumArt.setImageResource(R.drawable.ic_soundmi_mark)
        imgTheaterArt.setImageResource(R.drawable.ic_soundmi_mark)
        val uriStr = track.uri
        val artUri = track.artworkUri
        scope.launch(Dispatchers.IO) {
            val bmp: Bitmap? = runCatching {
                when {
                    !artUri.isNullOrBlank() && artUri.startsWith("content://") -> {
                        contentResolver.openInputStream(Uri.parse(artUri))?.use { ins ->
                            decodeSampledBitmap(ins.readBytes())
                        }
                    }
                    uriStr.startsWith("file://") || uriStr.startsWith("content://") -> {
                        val mmr = MediaMetadataRetriever()
                        try {
                            mmr.setDataSource(this@MainActivity, Uri.parse(uriStr))
                            mmr.embeddedPicture?.let { decodeSampledBitmap(it) }
                        } finally {
                            runCatching { mmr.release() }
                        }
                    }
                    else -> null
                }
            }.getOrNull()

            if (bmp != null && currentTrack?.uri == uriStr) {
                withContext(Dispatchers.Main) {
                    imgAlbumArt.setImageBitmap(bmp)
                    imgTheaterArt.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun updateProgressUi() {
        val ctrl = controller ?: return
        val dur = ctrl.duration.coerceAtLeast(0L)
        val pos = ctrl.currentPosition.coerceAtLeast(0L)
        if (!userSeeking) {
            val curStr = AudioUtils.formatDuration(pos)
            val totStr = if (dur > 0) AudioUtils.formatDuration(dur) else "LIVE"
            val prog = if (dur > 0) ((pos * 1000L) / dur).toInt().coerceIn(0, 1000) else 0

            txtTimeCurrent.text = curStr
            txtTimeTotal.text = totStr
            seekBar.progress = prog

            txtTheaterCurrent.text = curStr
            txtTheaterTotal.text = totStr
            seekBarTheater.progress = prog
        }
        lyricsViewSplit.updatePlaybackPosition(pos)
        lyricsViewTheater.updatePlaybackPosition(pos)
    }

    private fun syncVolumeSliders() {
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        volumeSeekBar.progress = cur
        volumeSeekBarTheater.progress = cur
    }

    private fun updateFavoriteIcon() {
        val track = currentTrack
        val fav = track != null && prefs.isFavorite(track.uri)
        val res = if (fav) R.drawable.ic_heart else R.drawable.ic_heart_outline
        btnFavorite.setImageResource(res)
        btnTheaterFavorite.setImageResource(res)
    }

    private fun updateModeButtons() {
        val ctrl = controller
        val shuffleColor = ContextCompat.getColor(
            this,
            if (ctrl?.shuffleModeEnabled == true) R.color.accent_cyan else R.color.text_secondary
        )
        btnShuffle.setColorFilter(shuffleColor)
        btnTheaterShuffle.setColorFilter(shuffleColor)

        val repeatColor = ContextCompat.getColor(
            this,
            when (ctrl?.repeatMode) {
                Player.REPEAT_MODE_ONE -> R.color.accent_amber
                Player.REPEAT_MODE_ALL -> R.color.accent_cyan
                else -> R.color.text_secondary
            }
        )
        btnRepeat.setColorFilter(repeatColor)
        btnTheaterRepeat.setColorFilter(repeatColor)
    }

    private fun updateAudioOutputLabel() {
        val label = btManager.getActiveAudioOutputSummary()
        txtAudioOutput.text = label
        txtTheaterAudioOutput.text = label
    }

    private fun updateEqButtonLabel() {
        val eq = (application as SoundmiApp).equalizerManager
        val preset = eq.presets[prefs.eqPresetIndex.coerceIn(0, eq.presets.lastIndex)]
        val text = "EQ: ${preset.name}"
        btnEqPreset.text = text
        btnTheaterEqPreset.text = text
    }

    // --- Source Setup Dialogs (Drive, LAN, Wi-Fi Companion) ---

    private fun showAddDriveLinkDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 28, 48, 12)
        }
        val edtName = EditText(this).apply {
            hint = "Label (e.g. Roadtrip Mix)"
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        val edtUrl = EditText(this).apply {
            hint = "Google Drive file/folder link or ID"
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        val tip = TextView(this).apply {
            text = "Tip: Open ${companionServer.getAddressUrl() ?: "Wi-Fi Remote"} on your phone to paste links easily on Fire TV."
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            textSize = 12f
            setPadding(0, 12, 0, 0)
        }
        container.addView(edtName)
        container.addView(edtUrl)
        container.addView(tip)

        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Add Google Drive File or Folder")
            .setView(container)
            .setPositiveButton("Add") { _, _ ->
                val rawUrl = edtUrl.text.toString().trim()
                val parsed = driveSource.parseDriveLink(rawUrl)
                if (parsed == null) {
                    toast("Could not recognize Google Drive link or ID")
                } else {
                    val (driveId, isFolder) = parsed
                    val label = edtName.text.toString().trim().ifEmpty {
                        if (isFolder) "Drive Folder ($driveId)" else "Drive Audio ($driveId)"
                    }
                    prefs.addDriveLink(SavedDriveLink(UUID.randomUUID().toString(), label, driveId, isFolder))
                    loadDriveTab()
                    toast("Saved Google Drive link")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDriveAuthDialog() {
        val options = arrayOf(
            "TV Sign-In (OAuth 2.0 Device Code — No Play Services)",
            "Enter Google Drive API Key / Access Token",
            "Sign Out / Clear Drive Credentials"
        )
        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Google Drive Account & Auth")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showDriveDeviceFlowDialog()
                    1 -> showDriveManualTokenDialog()
                    2 -> {
                        prefs.clearDriveAuth()
                        prefs.driveApiKey = ""
                        loadDriveTab()
                        toast("Cleared Google Drive credentials")
                    }
                }
            }
            .show()
    }

    private fun showDriveDeviceFlowDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val info = TextView(this).apply {
            text = "Enter a Google Cloud OAuth 2.0 'TVs and Limited Input devices' Client ID (and Secret):"
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            textSize = 12f
        }
        val edtClientId = EditText(this).apply {
            hint = "OAuth Client ID (...apps.googleusercontent.com)"
            setText(prefs.driveClientId)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        val edtSecret = EditText(this).apply {
            hint = "OAuth Client Secret (optional)"
            setText(prefs.driveClientSecret)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        container.addView(info)
        container.addView(edtClientId)
        container.addView(edtSecret)

        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Google Drive TV Sign-In")
            .setView(container)
            .setPositiveButton("Get TV Code") { _, _ ->
                val cid = edtClientId.text.toString().trim()
                val secret = edtSecret.text.toString().trim()
                if (cid.isBlank()) {
                    toast("Client ID is required")
                    return@setPositiveButton
                }
                prefs.driveClientId = cid
                prefs.driveClientSecret = secret
                startDeviceCodeSignIn(cid, secret)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startDeviceCodeSignIn(clientId: String, clientSecret: String) {
        progressLoading.visibility = View.VISIBLE
        scope.launch {
            val res = driveSource.requestDeviceCode(clientId)
            progressLoading.visibility = View.INVISIBLE
            res.onFailure { e ->
                toast("OAuth error: ${e.message}")
            }.onSuccess { code ->
                val statusView = TextView(this@MainActivity).apply {
                    text = "1. On your phone or computer, visit:\n${code.verificationUrl}\n\n2. Enter code:\n${code.userCode}\n\nWaiting for approval..."
                    textSize = 16f
                    setPadding(48, 32, 48, 24)
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                }
                val dialog = AlertDialog.Builder(this@MainActivity, R.style.SoundmiDialog)
                    .setTitle("Authorize Google Drive")
                    .setView(statusView)
                    .setNegativeButton("Cancel") { _, _ -> devicePollJob?.cancel() }
                    .show()

                devicePollJob?.cancel()
                devicePollJob = scope.launch {
                    val intervalMs = (code.intervalSec.coerceAtLeast(5)) * 1000L
                    while (isActive) {
                        delay(intervalMs)
                        when (val poll = driveSource.pollDeviceToken(clientId, clientSecret, code.deviceCode)) {
                            is DevicePollResult.Pending -> Unit
                            is DevicePollResult.Success -> {
                                dialog.dismiss()
                                toast("Google Drive connected!")
                                loadDriveTab()
                                break
                            }
                            is DevicePollResult.Error -> {
                                statusView.text = "Authorization failed: ${poll.message}"
                                break
                            }
                        }
                    }
                }
            }
        }
    }

    private fun showDriveManualTokenDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val edtApiKey = EditText(this).apply {
            hint = "Google Drive API Key (for public shared folders)"
            setText(prefs.driveApiKey)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        val edtToken = EditText(this).apply {
            hint = "OAuth Access Token (optional, for private Drive)"
            setText(prefs.driveAccessToken)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        container.addView(edtApiKey)
        container.addView(edtToken)

        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Drive API Key / Token")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                prefs.driveApiKey = edtApiKey.text.toString().trim()
                val tok = edtToken.text.toString().trim()
                if (tok.isNotBlank()) {
                    prefs.driveAccessToken = tok
                    prefs.driveTokenExpiryMs = 0L
                }
                loadDriveTab()
                toast("Saved Google Drive credentials")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddNetworkServerDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("SMB / Windows / NAS", "WebDAV / HTTP Folder", "Direct Stream / M3U Radio")
            )
        }
        val edtName = EditText(this).apply {
            hint = "Name (e.g. Home NAS)"
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        val edtUrl = EditText(this).apply {
            hint = "smb://192.168.1.10/Music or http://192.168.1.10:8080/"
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        val edtUser = EditText(this).apply {
            hint = "Username (optional, empty for Guest)"
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        val edtPass = EditText(this).apply {
            hint = "Password (optional)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }
        container.addView(spinner)
        container.addView(edtName)
        container.addView(edtUrl)
        container.addView(edtUser)
        container.addView(edtPass)

        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Add Local Network Source")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val url = edtUrl.text.toString().trim()
                if (url.isBlank()) {
                    toast("Server URL is required")
                    return@setPositiveButton
                }
                val type = when (spinner.selectedItemPosition) {
                    0 -> NetworkServerType.SMB
                    1 -> NetworkServerType.WEBDAV
                    else -> NetworkServerType.STREAM
                }
                val normalizedUrl = if (type == NetworkServerType.SMB && !url.startsWith("smb://", true)) {
                    "smb://${url.trimStart('/')}"
                } else url
                val name = edtName.text.toString().trim().ifEmpty { normalizedUrl }
                prefs.addNetworkServer(
                    SavedNetworkServer(
                        id = UUID.randomUUID().toString(),
                        name = name,
                        type = type,
                        url = normalizedUrl,
                        username = edtUser.text.toString().trim(),
                        password = edtPass.text.toString()
                    )
                )
                loadLanTab()
                toast("Saved $name")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCompanionInfoDialog() {
        val url = companionServer.getAddressUrl() ?: "Connect this device to Wi-Fi first"
        AlertDialog.Builder(this, R.style.SoundmiDialog)
            .setTitle("Wi-Fi Remote, Cast & Lyrics Upload")
            .setMessage(
                "Open this address on your phone or computer (same Wi-Fi):\n\n$url\n\n" +
                    "From your browser you can:\n" +
                    "• Attach synced .lrc or text lyrics to the playing song\n" +
                    "• Send & play MP3/FLAC/M4A files straight to this TV or tablet\n" +
                    "• Paste Google Drive links & LAN SMB/WebDAV shares\n" +
                    "• Toggle Theater Mode & control playback"
            )
            .setPositiveButton("OK", null)
            .show()
    }

    // --- WifiCompanionServer Callbacks ---

    override fun getNowPlayingJson(): JSONObject {
        val track = currentTrack
        val isPlaying = runCatching { (application as SoundmiApp).activePlayer?.isPlaying == true }
            .getOrDefault(false)
        return JSONObject().apply {
            put("title", track?.title ?: "Ready")
            put("subtitle", track?.subtitle ?: "Soundmi")
            put("playing", isPlaying)
        }
    }

    override fun onRemoteCommand(cmd: String) {
        runOnUiThread {
            when (cmd) {
                "toggle" -> togglePlayPause()
                "next" -> controller?.seekToNext()
                "prev" -> controller?.seekToPrevious()
                "theater" -> setTheaterMode(!inTheaterMode)
                "vol_up" -> {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    syncVolumeSliders()
                }
                "vol_down" -> {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    syncVolumeSliders()
                }
            }
        }
    }

    override fun onRemoteAudioUploaded(item: AudioItem) {
        runOnUiThread {
            toast("Wi-Fi Cast received: ${item.title}")
            playTrackList(listOf(item), 0)
        }
    }

    override fun onRemoteDriveLinkAdded(url: String, name: String) {
        val parsed = driveSource.parseDriveLink(url) ?: return
        val (driveId, isFolder) = parsed
        val label = name.ifBlank { if (isFolder) "Drive Folder" else "Drive Audio" }
        prefs.addDriveLink(SavedDriveLink(UUID.randomUUID().toString(), label, driveId, isFolder))
        runOnUiThread {
            toast("Added Google Drive link: $label")
            if (currentTab == NavTab.DRIVE) loadDriveTab()
        }
    }

    override fun onRemoteLanServerAdded(server: SavedNetworkServer) {
        prefs.addNetworkServer(server)
        runOnUiThread {
            toast("Added LAN source: ${server.name}")
            if (currentTab == NavTab.LAN) loadLanTab()
        }
    }

    override fun onRemoteLyricsAttached(rawLyrics: String) {
        val track = currentTrack
        scope.launch {
            if (track != null) {
                val doc = lyricsEngine.attachLyricsToTrack(track, rawLyrics)
                applyLyricsDocument(doc)
                toast("Lyrics attached via Wi-Fi Remote!")
            } else {
                val doc = lyricsEngine.parseLyricsText(rawLyrics, com.shiftandchangemedia.soundmi.lyrics.LyricsOrigin.ATTACHED)
                applyLyricsDocument(doc)
            }
        }
    }

    // --- Hardware Remote / Keyboard / Back Handling ---

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    togglePlayPause(); return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    controller?.play(); return true
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    controller?.pause(); return true
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    controller?.seekToNext(); return true
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    controller?.seekToPrevious(); return true
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    controller?.let { it.seekTo((it.currentPosition + 15_000L).coerceAtMost(it.duration.coerceAtLeast(0L))) }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    controller?.let { it.seekTo((it.currentPosition - 15_000L).coerceAtLeast(0L)) }
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    mainHandler.postDelayed({ syncVolumeSliders() }, 120L)
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (inTheaterMode) {
            setTheaterMode(false)
            return
        }
        if (!popNavStack()) {
            super.onBackPressed()
        }
    }

    // --- Filtering & List Rendering ---

    private fun runAsyncListLoad(
        emptyTitle: String,
        emptyMsg: String,
        block: suspend () -> List<AudioItem>
    ) {
        loadJob?.cancel()
        progressLoading.visibility = View.VISIBLE
        loadJob = scope.launch {
            val items = runCatching { block() }.getOrElse { e ->
                toast(e.message ?: "Load failed")
                emptyList()
            }
            progressLoading.visibility = View.INVISIBLE
            displayItems(items, emptyTitle, emptyMsg)
        }
    }

    private fun displayItems(items: List<AudioItem>, emptyTitle: String, emptyMsg: String) {
        unfilteredItems = items
        currentEmptyTitle = emptyTitle
        currentEmptyMsg = emptyMsg
        applyFilterAndRender()
    }

    private fun applyFilterAndRender() {
        val q = edtSearchFilter.text?.toString()?.trim().orEmpty()
        val shown = if (q.isBlank()) {
            unfilteredItems
        } else {
            unfilteredItems.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.subtitle.contains(q, ignoreCase = true) ||
                    it.format.contains(q, ignoreCase = true)
            }
        }
        adapter.submitList(shown)
        if (shown.isEmpty()) {
            emptyState.visibility = View.VISIBLE
            txtEmptyTitle.text = if (q.isNotBlank()) "No matches for \"$q\"" else currentEmptyTitle
            txtEmptyMessage.text = if (q.isNotBlank()) "Clear the filter box to see all items." else currentEmptyMsg
        } else {
            emptyState.visibility = View.GONE
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val uri = intent.data ?: return
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Audio Track"
            val item = AudioItem(
                id = "intent_${uri.hashCode()}",
                title = AudioUtils.stripExtension(name),
                subtitle = "Opened Externally",
                uri = uri.toString(),
                source = if (uri.scheme == "http" || uri.scheme == "https") SourceType.LAN_STREAM else SourceType.LOCAL,
                format = AudioUtils.formatBadge(name)
            )
            mainHandler.postDelayed({ playTrackList(listOf(item), 0) }, 600L)
        }
    }

    private fun requestRuntimePermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.READ_MEDIA_AUDIO)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
