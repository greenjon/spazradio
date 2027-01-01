package llm.slop.spazradio

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import llm.slop.spazradio.data.ArchiveShow
import lsd.liquid.visuals.ContentUpdater
import lsd.liquid.visuals.ContentUpdates
import lsd.liquid.visuals.ReducedMotion
import lsd.liquid.visuals.VisualQuality
import lsd.liquid.visuals.VisualsSettings

class RadioViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val prefs = context.getSharedPreferences(LiveStream.PREFS, Context.MODE_PRIVATE)
    private val liveStreamId = LiveStream.MEDIA_ID

    // --- Playback State ---
    private val _playbackUiState = MutableStateFlow<PlaybackUiState>(PlaybackUiState.Idle)
    val playbackUiState: StateFlow<PlaybackUiState> = _playbackUiState.asStateFlow()

    // Internal persistent state for the live radio info (polled from service)
    private val _liveTitle = MutableStateFlow("")
    private val _liveListeners = MutableStateFlow("")
    
    // Internal state for the current archive track
    private val _archiveTitle = MutableStateFlow("")

    // The jukebox show's file on spaz.org, "" while a show is live
    private var _liveDownload = ""

    /** The jukebox show on the stream, when it can be downloaded: Radio tab, stream loaded, not a live show. */
    private val _jukeboxFile = MutableStateFlow<JukeboxFile?>(null)
    val jukeboxFile: StateFlow<JukeboxFile?> = _jukeboxFile.asStateFlow()

    // Expose live listener count for the RADIO tab in the header
    val trackListeners: StateFlow<String> = _liveListeners.asStateFlow()

    private val _headerTitle = MutableStateFlow("SPAZ.Radio")
    val headerTitle: StateFlow<String> = _headerTitle.asStateFlow()

    private val _headerSubtitle = MutableStateFlow("")
    val headerSubtitle: StateFlow<String> = _headerSubtitle.asStateFlow()

    private val _trackSubtitle = MutableStateFlow("")
    val trackSubtitle: StateFlow<String> = _trackSubtitle.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _isArchivePlaying = MutableStateFlow(false)
    val isArchivePlaying: StateFlow<Boolean> = _isArchivePlaying.asStateFlow()

    private val _playbackPosition = MutableStateFlow(0L)
    val playbackPosition: StateFlow<Long> = _playbackPosition.asStateFlow()

    private val _playbackDuration = MutableStateFlow(0L)
    val playbackDuration: StateFlow<Long> = _playbackDuration.asStateFlow()

    // --- UI / Navigation State ---
    private val _appMode = MutableStateFlow(AppMode.RADIO)
    val appMode: StateFlow<AppMode> = _appMode.asStateFlow()

    private val _activeUtility = MutableStateFlow(ActiveUtility.INFO)
    val activeUtility: StateFlow<ActiveUtility> = _activeUtility.asStateFlow()

    private val _lissajousMode = MutableStateFlow(prefs.getBoolean("visuals_enabled", true))
    val lissajousMode: StateFlow<Boolean> = _lissajousMode.asStateFlow()

    /** Fade the controls out over the visuals after a few seconds; the first tap brings them back. */
    private val _autoHideControls = MutableStateFlow(prefs.getBoolean("visuals_auto_hide", true))
    val autoHideControls: StateFlow<Boolean> = _autoHideControls.asStateFlow()

    /** The web visuals couldn't start on this device (no WebView or WebGL2); the oscilloscope is shown instead. */
    val webVisualsFailed = MutableStateFlow(false)

    private val _visuals = MutableStateFlow(
        VisualsSettings(
            quality = enumPref("visuals_quality", VisualQuality.AUTO),
            reactivity = migratedReactivity(),
            reducedMotion = enumPref("visuals_reduced_motion", ReducedMotion.AUTO),
            live = migratedLive(),
            syncMs = prefs.getInt("visuals_sync_ms", VisualsSettings.DEFAULT_SYNC_MS),
            contentUpdates = prefs.getBoolean("visuals_content_updates", true),
        )
    )
    val visuals: StateFlow<VisualsSettings> = _visuals.asStateFlow()

    enum class ContentStatus { IDLE, CHECKING, UPDATED, UP_TO_DATE, NEEDS_NEWER_APP, FAILED }

    /** Version (epoch seconds) of the downloaded scenes in use, or null when only the bundled ones are. */
    private val _contentVersion = MutableStateFlow<Long?>(ContentUpdates.store(context).version())
    val contentVersion: StateFlow<Long?> = _contentVersion.asStateFlow()
    private val _contentStatus = MutableStateFlow(ContentStatus.IDLE)
    val contentStatus: StateFlow<ContentStatus> = _contentStatus.asStateFlow()

    /** "Check now" in Settings. New scenes are picked up the next time the picture starts. */
    fun checkContentNow() {
        if (_contentStatus.value == ContentStatus.CHECKING) return
        _contentStatus.value = ContentStatus.CHECKING
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val result = ContentUpdates.runCheck(context)
            _contentVersion.value = ContentUpdates.store(context).version()
            _contentStatus.value = when (result) {
                is ContentUpdater.Result.Updated -> ContentStatus.UPDATED
                is ContentUpdater.Result.UpToDate -> ContentStatus.UP_TO_DATE
                is ContentUpdater.Result.Rejected -> if (result.reason == "needs a newer app") ContentStatus.NEEDS_NEWER_APP else ContentStatus.FAILED
                null -> ContentStatus.FAILED
            }
        }
    }

    private fun <E : Enum<E>> enumPref(key: String, default: E): E =
        default.javaClass.enumConstants
            ?.firstOrNull { it.name == prefs.getString(key, null) } ?: default

    private val _autoPlayEnabled = MutableStateFlow(prefs.getBoolean(AUTOPLAY_PREF, false))
    val autoPlayEnabled: StateFlow<Boolean> = _autoPlayEnabled.asStateFlow()

    /** Offers auto-start, once, the first time someone plays the radio without having chosen either way. */
    private val _askAutoPlay = MutableStateFlow(false)
    val askAutoPlay: StateFlow<Boolean> = _askAutoPlay.asStateFlow()

    private val _audioQuality = MutableStateFlow(LiveStream.savedQuality(prefs))
    val audioQuality: StateFlow<AudioQuality> = _audioQuality.asStateFlow()

    private val _appTheme = MutableStateFlow(
        enumPref("app_theme", AppTheme.NEON)
    )
    val appTheme: StateFlow<AppTheme> = _appTheme.asStateFlow()

    private var mediaController: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null

    init {
        ContentUpdates.schedule(context, _visuals.value.contentUpdates)
        val token = SessionToken(context, ComponentName(context, RadioService::class.java))
        controllerFuture = MediaController.Builder(context, token).buildAsync()
        controllerFuture?.addListener({
            try {
                val controller = controllerFuture?.get() ?: return@addListener
                mediaController = controller
                setupController(controller)
                
                // An archive already loaded in the service (the app was reopened while it plays) is left alone.
                val current = controller.currentMediaItem
                if (current != null && current.mediaId != liveStreamId) {
                    _appMode.value = AppMode.ARCHIVES
                    updateState(controller)
                } else if (_appMode.value == AppMode.RADIO) {
                    if (_autoPlayEnabled.value) {
                        showLiveStream()
                    } else {
                        // Load the live stream but don't start it. If it is already loaded, leave it alone:
                        // it may be playing in the background while the app is reopened.
                        if (current == null) {
                            controller.setMediaItem(LiveStream.mediaItem(context))
                        }
                        updateState(controller)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }, MoreExecutors.directExecutor())
        
        startPositionPolling()
        observeMetadata()
    }

    private fun observeMetadata() {
        viewModelScope.launch {
            RadioService.metaDataFlow.collect { metadata ->
                _liveTitle.value = metadata.title
                _liveDownload = metadata.download
                _liveListeners.value = if (metadata.listeners > 0) {
                    context.getString(R.string.listening_template, metadata.listeners)
                } else {
                    ""
                }
                updateDisplayStrings()
            }
        }
    }

    private fun setupController(controller: MediaController) {
        updateState(controller)
        controller.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                updateState(controller)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateState(controller)
            }

            override fun onPlayerError(error: PlaybackException) {
                _playbackUiState.value = PlaybackUiState.Reconnecting
                updateDisplayStrings()
            }

            override fun onMediaMetadataChanged(metadata: MediaMetadata) {
                if (_isArchivePlaying.value) {
                    updateState(controller)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                updateState(controller)
            }
        })
    }

    private fun updateState(controller: MediaController) {
        val state = controller.playbackState
        val isPlaying = controller.isPlaying
        _isPlaying.value = isPlaying
        
        val metadata = controller.mediaMetadata
        val mediaId = controller.currentMediaItem?.mediaId
        val isLive = mediaId == liveStreamId

        if (!isLive && mediaId != null) {
            _archiveTitle.value = metadata.title?.toString() ?: ""
        }

        _isArchivePlaying.value = mediaId?.startsWith("archive_") == true || (mediaId != liveStreamId && mediaId != null)
        
        if (_isArchivePlaying.value) {
            _playbackDuration.value = if (controller.duration > 0) controller.duration else 0L
        } else {
            _playbackDuration.value = 0L
            _playbackPosition.value = 0L
        }

        _playbackUiState.value = when (state) {
            Player.STATE_IDLE -> {
                if (_appMode.value == AppMode.ARCHIVES && !_isArchivePlaying.value) {
                    PlaybackUiState.Idle
                } else if (controller.playWhenReady) {
                    PlaybackUiState.Connecting
                } else {
                    // IDLE and NOT trying to play means we are paused or waiting for manual start
                    PlaybackUiState.Paused 
                }
            }
            Player.STATE_BUFFERING -> PlaybackUiState.Buffering
            Player.STATE_READY -> {
                if (isPlaying) PlaybackUiState.Playing
                else PlaybackUiState.Paused
            }
            Player.STATE_ENDED -> PlaybackUiState.Reconnecting
            else -> PlaybackUiState.Connecting
        }
        updateDisplayStrings()
    }

    private fun updateDisplayStrings() {
        val controller = mediaController ?: return
        val currentMediaId = controller.currentMediaItem?.mediaId
        val isLive = currentMediaId == liveStreamId
        val currentAppMode = _appMode.value

        _headerTitle.value = "SPAZ.Radio"

        _jukeboxFile.value = if (currentAppMode == AppMode.RADIO && isLive && _liveDownload.isNotEmpty()) {
            JukeboxFile(title = _liveTitle.value, url = _liveDownload)
        } else {
            null
        }
        
        // Header subtitle always shows listener count in Radio mode, even if Archives screen is active
        _headerSubtitle.value = when {
            currentAppMode == AppMode.ARCHIVES -> context.getString(R.string.label_archives)
            else -> _liveListeners.value
        }

        _trackSubtitle.value = when (currentAppMode) {
            AppMode.RADIO -> {
                when (_playbackUiState.value) {
                    PlaybackUiState.Connecting -> context.getString(R.string.status_connecting)
                    PlaybackUiState.Buffering -> context.getString(R.string.status_buffering)
                    PlaybackUiState.Reconnecting -> context.getString(R.string.status_reconnecting)
                    else -> _liveTitle.value.ifEmpty { "Radio Spaz" }
                }
            }
            AppMode.ARCHIVES -> {
                if (_isArchivePlaying.value && !isLive) {
                    if (_playbackUiState.value == PlaybackUiState.Buffering) {
                        context.getString(R.string.status_buffering)
                    } else if (_playbackUiState.value == PlaybackUiState.Reconnecting) {
                        // Archives are not retried: say the show failed instead of showing its title.
                        context.getString(R.string.status_archive_error)
                    } else {
                        _archiveTitle.value
                    }
                } else {
                    ""
                }
            }
        }
    }

    private fun startPositionPolling() {
        viewModelScope.launch {
            while (isActive) {
                mediaController?.let { controller ->
                    if (_isArchivePlaying.value && controller.isPlaying) {
                        _playbackPosition.value = controller.currentPosition
                        if (_playbackDuration.value <= 0 && controller.duration > 0) {
                            _playbackDuration.value = controller.duration
                        }
                    }
                }
                delay(1000)
            }
        }
    }

    // --- Playback Actions ---

    fun playArchive(show: ArchiveShow) {
        val controller = mediaController ?: return
        val mediaItem = MediaItem.Builder()
            .setUri(show.url)
            .setMediaId("archive_${show.originalDate}")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(show.title)
                    .setArtist(show.date)
                    .build()
            )
            .build()
        
        controller.setMediaItem(mediaItem)
        controller.prepare()
        controller.play()
    }

    fun showLiveStream() {
        val controller = mediaController ?: return
        val isAlreadyLive = controller.currentMediaItem?.mediaId == liveStreamId
        
        if (!isAlreadyLive) {
            controller.setMediaItem(LiveStream.mediaItem(context))
            controller.prepare()
            controller.play()
        } else if (!controller.isPlaying) {
            if (controller.playbackState == Player.STATE_IDLE) {
                controller.prepare()
            }
            controller.play()
        }
    }

    fun stopPlayback() {
        // stop() alone leaves playWhenReady on, and a stopped player would then show as "Connecting".
        mediaController?.pause()
        mediaController?.stop()
    }

    fun seekTo(position: Long) {
        mediaController?.seekTo(position)
        _playbackPosition.value = position
    }

    // --- Navigation & Utility Actions ---

    fun setAppMode(mode: AppMode) {
        if (_appMode.value == mode) {
            _activeUtility.value = ActiveUtility.INFO
            return
        }
        
        _appMode.value = mode
        _activeUtility.value = ActiveUtility.INFO
        
        val controller = mediaController ?: return

        if (mode == AppMode.RADIO) {
            val isAlreadyLive = controller.currentMediaItem?.mediaId == liveStreamId
            if (!isAlreadyLive) {
                // If we're not already on Radio stream, stop any playing archive
                stopPlayback()
                controller.setMediaItem(LiveStream.mediaItem(context))
            }

            if (_autoPlayEnabled.value) {
                showLiveStream()
            } else {
                updateState(controller)
            }
        } else if (mode == AppMode.ARCHIVES) {
            // Only stop if the radio stream is playing
            if (controller.currentMediaItem?.mediaId == liveStreamId) {
                stopPlayback()
            }
        }
        
        updateDisplayStrings()
    }

    fun setActiveUtility(utility: ActiveUtility) {
        if (_activeUtility.value == utility) {
            _activeUtility.value = ActiveUtility.NONE
        } else {
            _activeUtility.value = utility
        }
    }

    fun togglePlayPause() {
        val controller = mediaController ?: return
        if (controller.isPlaying) {
            controller.pause()
        } else {
            if (controller.currentMediaItem?.mediaId == liveStreamId) {
                showLiveStream()
                if (!prefs.contains(AUTOPLAY_PREF)) _askAutoPlay.value = true
            } else {
                controller.play()
            }
        }
    }

    fun closeInfoBox() {
        _activeUtility.value = ActiveUtility.NONE
    }

    // --- Prefs ---

    fun setLissajousMode(enabled: Boolean) {
        _lissajousMode.value = enabled
        prefs.edit().putBoolean("visuals_enabled", enabled).apply()
    }

    fun setAutoHideControls(enabled: Boolean) {
        _autoHideControls.value = enabled
        prefs.edit().putBoolean("visuals_auto_hide", enabled).apply()
    }

    /**
     * The saved reactivity. Before 1.6.4-beta4 it was on the old web TV scale (0.25..4, default 2, no auto
     * gain); auto gain made 1 the equivalent of the old 2, so a saved value is halved once.
     */
    private fun migratedReactivity(): Float {
        val saved = prefs.getFloat("visuals_reactivity", VisualsSettings.DEFAULT_REACTIVITY)
        if (prefs.getBoolean("visuals_reactivity_agc", false)) return saved
        val v = if (prefs.contains("visuals_reactivity")) saved / 2f else saved
        val clamped = v.coerceIn(VisualsSettings.MIN_REACTIVITY, VisualsSettings.MAX_REACTIVITY)
        prefs.edit().putFloat("visuals_reactivity", clamped).putBoolean("visuals_reactivity_agc", true).apply()
        return clamped
    }

    /**
     * Following live broadcasts is on by default. It used to default to off, and any settings change saved that
     * off, so a saved off can't be told from a choice: everyone is turned on once, and an off after that sticks.
     */
    private fun migratedLive(): Boolean {
        if (prefs.getBoolean("visuals_live_default_on", false)) return prefs.getBoolean("visuals_live", true)
        prefs.edit().putBoolean("visuals_live", true).putBoolean("visuals_live_default_on", true).apply()
        return true
    }

    fun updateVisuals(change: (VisualsSettings) -> VisualsSettings) {
        val old = _visuals.value
        val v = change(old)
        _visuals.value = v
        if (v.contentUpdates != old.contentUpdates) ContentUpdates.schedule(context, v.contentUpdates)
        prefs.edit()
            .putString("visuals_quality", v.quality.name)
            .putFloat("visuals_reactivity", v.reactivity)
            .putString("visuals_reduced_motion", v.reducedMotion.name)
            .putBoolean("visuals_live", v.live)
            .putInt("visuals_sync_ms", v.syncMs)
            .putBoolean("visuals_content_updates", v.contentUpdates)
            .apply()
    }

    /** RadioService watches this pref and moves a playing stream to the new mount. */
    fun setAudioQuality(quality: AudioQuality) {
        _audioQuality.value = quality
        prefs.edit().putString(LiveStream.QUALITY_PREF, quality.name).apply()
    }

    private val _eqMode = MutableStateFlow(EqPrefs.mode(prefs))
    val eqMode: StateFlow<EqMode> = _eqMode.asStateFlow()

    private val _eqBands = MutableStateFlow(EqPrefs.bands(prefs))
    val eqBands: StateFlow<EqBands> = _eqBands.asStateFlow()

    /** RadioService watches these prefs and applies them to the playing stream. */
    fun setEqMode(mode: EqMode) {
        _eqMode.value = mode
        prefs.edit().putString(EqPrefs.MODE, mode.name).apply()
    }

    fun setEqBands(bands: EqBands) {
        if (bands == _eqBands.value) return
        _eqBands.value = bands
        prefs.edit()
            .putInt(EqPrefs.BASS, bands.bassDb)
            .putInt(EqPrefs.MID, bands.midDb)
            .putInt(EqPrefs.TREBLE, bands.trebleDb)
            .apply()
    }

    /** Ask before downloading a show over mobile data (or another metered network). */
    private val _askMeteredDownload = MutableStateFlow(prefs.getBoolean("download_ask_metered", true))
    val askMeteredDownload: StateFlow<Boolean> = _askMeteredDownload.asStateFlow()

    fun setAskMeteredDownload(ask: Boolean) {
        _askMeteredDownload.value = ask
        prefs.edit().putBoolean("download_ask_metered", ask).apply()
    }

    fun setAutoPlayEnabled(enabled: Boolean) {
        _autoPlayEnabled.value = enabled
        _askAutoPlay.value = false
        prefs.edit().putBoolean(AUTOPLAY_PREF, enabled).apply()
    }

    fun setAppTheme(theme: AppTheme) {
        _appTheme.value = theme
        prefs.edit().putString("app_theme", theme.name).apply()
    }

    override fun onCleared() {
        super.onCleared()
        controllerFuture?.let {
            MediaController.releaseFuture(it)
        }
    }

    private companion object {
        const val AUTOPLAY_PREF = "autoplay_enabled"
    }
}
