package com.tvs2.nav.features

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.view.KeyEvent
import androidx.compose.runtime.Immutable
import com.tvs2.nav.ble.BleConnectionState
import com.tvs2.nav.ble.ClusterMusicCommand
import com.tvs2.nav.ble.RaiderBleManager
import com.tvs2.nav.ble.RaiderHandshakeProtocol
import com.tvs2.nav.mapsbridge.MapsNotificationListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Immutable
data class NowPlayingUiState(
    val trackTitle: String = "",
    val artistName: String = "",
    val albumName: String = "",
    val isPlaying: Boolean = false,
    val volumePercent: Int = 50,
    val activePlayerApp: String = "",
)

/**
 * Syncs media playback status, track/artist/album metadata (`0x5B 0x60`, `0x5B 0x65`, `0x5B 0x62`),
 * and executes Raider handlebar music commands (`5A 6B`: Play/Pause/Toggle/Next/Prev/Vol+/Vol-).
 */
class MediaSessionBridge(
    private val context: Context,
    private val bleManager: RaiderBleManager,
    private val settingsRepo: TvsSettingsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mediaSessionManager =
        context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val listenerComponent = ComponentName(context, MapsNotificationListenerService::class.java)

    private val _nowPlaying = MutableStateFlow(NowPlayingUiState())
    val nowPlaying: StateFlow<NowPlayingUiState> = _nowPlaying.asStateFlow()

    private var activeController: MediaController? = null
    private var lastSyncedSignature = ""
    private var attached = false

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            refreshFromController(activeController)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            refreshFromController(activeController)
        }
    }

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            selectPrimaryController(controllers.orEmpty())
        }

    init {
        scope.launch {
            bleManager.musicCommands.collect { cmd ->
                if (!settingsRepo.settings.value.mediaBridgeEnabled) return@collect
                executeClusterMusicCommand(cmd)
            }
        }
        scope.launch {
            bleManager.connectionState.collect { state ->
                if (state == BleConnectionState.READY && settingsRepo.settings.value.mediaBridgeEnabled) {
                    lastSyncedSignature = ""
                    syncRegistration()
                    pushNowPlayingToCluster(_nowPlaying.value)
                }
            }
        }
    }

    fun syncRegistration() {
        val enabled = settingsRepo.settings.value.mediaBridgeEnabled
        val notifAccess = MapsNotificationListenerService.isEnabled(context)
        val mgr = mediaSessionManager
        if (!enabled || !notifAccess || mgr == null) {
            detach()
            return
        }
        if (attached) {
            runCatching { selectPrimaryController(mgr.getActiveSessions(listenerComponent)) }
            return
        }
        runCatching {
            mgr.addOnActiveSessionsChangedListener(sessionsChangedListener, listenerComponent)
            selectPrimaryController(mgr.getActiveSessions(listenerComponent))
            attached = true
        }
    }

    private fun selectPrimaryController(controllers: List<MediaController>) {
        val chosen = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull()

        if (activeController?.sessionToken != chosen?.sessionToken) {
            activeController?.unregisterCallback(controllerCallback)
            activeController = chosen
            chosen?.registerCallback(controllerCallback)
        }
        refreshFromController(chosen)
    }

    private fun refreshFromController(controller: MediaController?) {
        val meta = controller?.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().trim()
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty().trim()
        val isPlaying = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        val volPct = readMediaVolumePercent()

        val next = NowPlayingUiState(
            trackTitle = title,
            artistName = artist.trim(),
            albumName = album,
            isPlaying = isPlaying,
            volumePercent = volPct,
            activePlayerApp = controller?.packageName.orEmpty(),
        )
        _nowPlaying.value = next
        if (settingsRepo.settings.value.mediaBridgeEnabled) {
            pushNowPlayingToCluster(next)
        }
    }

    private fun pushNowPlayingToCluster(state: NowPlayingUiState) {
        if (bleManager.connectionState.value != BleConnectionState.READY) return
        val sig = "${state.isPlaying}|${state.volumePercent}|${state.trackTitle}|${state.artistName}|${state.albumName}"
        if (sig == lastSyncedSignature) return
        lastSyncedSignature = sig

        scope.launch {
            val statePkt = RaiderHandshakeProtocol.buildMusicStatePacket(state.isPlaying, state.volumePercent)
            bleManager.sendFeaturePacket(statePkt, "TX 5B60 MusicState(play=${state.isPlaying})")
            if (state.trackTitle.isNotEmpty()) {
                delay(60L)
                bleManager.sendFeaturePacket(
                    RaiderHandshakeProtocol.buildMusicTrackOrArtistPacket(state.trackTitle),
                    "TX 5B65 Title",
                )
            }
            if (state.artistName.isNotEmpty()) {
                delay(60L)
                bleManager.sendFeaturePacket(
                    RaiderHandshakeProtocol.buildMusicTrackOrArtistPacket(state.artistName),
                    "TX 5B65 Artist",
                )
            }
            if (state.albumName.isNotEmpty()) {
                delay(60L)
                bleManager.sendFeaturePacket(
                    RaiderHandshakeProtocol.buildMusicAlbumPacket(state.albumName),
                    "TX 5B62 Album",
                )
            }
        }
    }

    private fun executeClusterMusicCommand(cmd: ClusterMusicCommand) {
        val controls = activeController?.transportControls
        when (cmd) {
            ClusterMusicCommand.PLAY -> {
                controls?.play() ?: dispatchKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            }
            ClusterMusicCommand.PAUSE -> {
                controls?.pause() ?: dispatchKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            }
            ClusterMusicCommand.TOGGLE -> {
                if (_nowPlaying.value.isPlaying) {
                    controls?.pause() ?: dispatchKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                } else {
                    controls?.play() ?: dispatchKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                }
            }
            ClusterMusicCommand.NEXT -> {
                controls?.skipToNext() ?: dispatchKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            }
            ClusterMusicCommand.PREVIOUS -> {
                controls?.skipToPrevious() ?: dispatchKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            }
            ClusterMusicCommand.VOLUME_UP -> {
                audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            }
            ClusterMusicCommand.VOLUME_DOWN -> {
                audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            }
        }
        val current = _nowPlaying.value.copy(volumePercent = readMediaVolumePercent())
        _nowPlaying.value = current
    }

    private fun dispatchKey(keyCode: Int) {
        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun readMediaVolumePercent(): Int = runCatching {
        val am = audioManager ?: return@runCatching 50
        val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        ((vol * 100f) / max).toInt().coerceIn(0, 100)
    }.getOrDefault(50)

    private fun detach() {
        if (!attached) return
        attached = false
        activeController?.unregisterCallback(controllerCallback)
        activeController = null
        runCatching { mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener) }
    }
}
