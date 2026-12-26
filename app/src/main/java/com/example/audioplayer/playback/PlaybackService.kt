package com.example.audioplayer.playback

import android.content.Intent
import android.content.SharedPreferences
import android.app.PendingIntent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.Build
import android.os.PowerManager
import androidx.media3.session.SessionError
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.example.audioplayer.data.PrefKeys
import com.example.audioplayer.data.ResumePositions
import com.example.audioplayer.data.ThumbnailLoader
import com.example.audioplayer.MainActivity
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 백그라운드 재생을 담당하는 서비스. ExoPlayer와 MediaSession(알림, 잠금화면, 블루투스 버튼)을 소유합니다.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var notificationProvider: WaveNotificationProvider
    private lateinit var player: ExoPlayer
    private lateinit var prefs: SharedPreferences
    private lateinit var resumePositions: ResumePositions
    private var measuredDurationId: String? = null
    private var measuredDurationMs = 0L
    private val artworkScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var artworkJob: Job? = null
    private var artworkVersion = 0L
    private var artworkRequest: ArtworkRequest? = null
    private val notificationHandler = Handler(Looper.getMainLooper())
    private val powerManager by lazy { getSystemService(PowerManager::class.java) }
    private val resumeTicker = object : Runnable {
        override fun run() {
            if (player.isPlaying) {
                saveCurrentPosition()
                // Android 13+ derives live progress from the media session clock.
                if (Build.VERSION.SDK_INT < 33 && powerManager.isInteractive &&
                    prefs.getBoolean(PrefKeys.NOTIFICATION_PROGRESS, true)) triggerNotificationUpdate()
                notificationHandler.postDelayed(this, 10_000L)
            }
        }
    }
    private fun triggerNotificationUpdate() {
        session?.let { onUpdateNotification(it, false) }
    }

    private val notificationPlayerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            notificationHandler.removeCallbacks(resumeTicker)
            if (isPlaying) notificationHandler.postDelayed(resumeTicker, 10_000L) else saveCurrentPosition()
            triggerNotificationUpdate()
        }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            val oldItem = oldPosition.mediaItem
            val newItem = newPosition.mediaItem
            if (oldItem != null) {
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    resumePositions.clear(oldItem.mediaId)
                } else if (oldItem.mediaId != newItem?.mediaId) {
                    val oldDuration = if (measuredDurationId == oldItem.mediaId) measuredDurationMs else reportedDuration(oldItem)
                    resumePositions.record(oldItem.mediaId, oldPosition.positionMs, oldDuration)
                } else if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    if (newPosition.positionMs < ResumePositions.MIN_POSITION_MS) resumePositions.clear(oldItem.mediaId)
                    else saveCurrentPosition()
                }
            }
            triggerNotificationUpdate()
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) rememberDuration()
            if (playbackState == Player.STATE_ENDED) player.currentMediaItem?.mediaId?.let(resumePositions::clear)
        }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            rememberDuration()
            if (mediaItem == null) {
                artworkJob?.cancel()
                artworkRequest = null
                notificationProvider.setLoadedArtwork(null)
                triggerNotificationUpdate()
            } else requestNotificationArtwork(mediaItem)
        }
    }

    // SharedPreferences는 리스너를 약한 참조로 들고 있으므로 필드로 유지해야 합니다.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PrefKeys.AUTO_NEXT || key == PrefKeys.REPEAT_ONE || key == PrefKeys.REPEAT_ALL) applyEndBehavior()
        if (key == PrefKeys.NOTIFICATION_PROGRESS) {
            triggerNotificationUpdate()
        }
        if (key == PrefKeys.NOTIFICATION_ARTWORK) {
            player.currentMediaItem?.let { requestNotificationArtwork(it) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences(PrefKeys.NAME, MODE_PRIVATE)
        resumePositions = ResumePositions(this)
        notificationProvider = WaveNotificationProvider(this)
        setMediaNotificationProvider(notificationProvider)
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true // 오디오 포커스 처리
            )
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setHandleAudioBecomingNoisy(true) // 이어폰을 뽑으면 일시정지
            .build()
        player.addListener(notificationPlayerListener)
        applyEndBehavior()
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        session = MediaSession.Builder(this, player)
            .setSessionActivity(createSessionActivityPendingIntent())
            .setBitmapLoader(
                CacheBitmapLoader(
                    DataSourceBitmapLoader(
                        DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get(),
                        DefaultDataSource.Factory(this),
                        null,
                        ThumbnailLoader.NOTIFICATION_MAX_DIMENSION
                    )
                )
            )
            .setCallback(Callback())
            .build()
    }

    private fun reportedDuration(item: MediaItem): Long = item.mediaMetadata.extras?.getLong(KEY_TRACK_DURATION_MS) ?: 0L

    private fun rememberDuration() {
        val item = player.currentMediaItem
        measuredDurationId = item?.mediaId
        measuredDurationMs = player.duration.takeIf { it > 0L } ?: item?.let(::reportedDuration) ?: 0L
    }

    private fun saveCurrentPosition() {
        val item = player.currentMediaItem ?: return
        if (player.playbackState == Player.STATE_ENDED) {
            resumePositions.clear(item.mediaId)
        } else {
            rememberDuration()
            resumePositions.record(item.mediaId, player.currentPosition, measuredDurationMs)
        }
    }

    private fun createSessionActivityPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = "${packageName}.OPEN_PLAYER"
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** 자동 다음이 꺼져 있으면 곡이 끝날 때마다 멈춥니다. (한 곡 반복/전체 반복이 켜져 있으면 계속 재생) */
    private fun applyEndBehavior() {
        val autoNext = prefs.getBoolean(PrefKeys.AUTO_NEXT, true)
        val repeatOne = prefs.getBoolean(PrefKeys.REPEAT_ONE, false)
        val repeatAll = prefs.getBoolean(PrefKeys.REPEAT_ALL, false)
        player.pauseAtEndOfMediaItems = !(autoNext || repeatOne || repeatAll)
    }

    private data class ArtworkRequest(val itemId: String, val enabled: Boolean, val image: Uri?, val manual: Boolean)

    private fun requestNotificationArtwork(
        item: MediaItem,
        automaticUri: String? = item.mediaMetadata.extras?.getString(KEY_AUTOMATIC_ARTWORK_URI),
        refresh: Boolean = false
    ) {
        if (player.currentMediaItem?.mediaId != item.mediaId) return
        val enabled = prefs.getBoolean(PrefKeys.NOTIFICATION_ARTWORK, true)
        val manualUri = if (enabled) runCatching {
            JSONObject(prefs.getString(PrefKeys.THUMBNAIL_OVERRIDES, "{}") ?: "{}")
                .optString(item.mediaId).takeIf(String::isNotBlank)
        }.getOrNull() else null
        val uri = if (enabled) (manualUri ?: automaticUri)?.let(Uri::parse) else null
        val request = ArtworkRequest(item.mediaId, enabled, uri, manualUri != null)
        if (artworkRequest != request) artworkVersion = 0
        else if (refresh) artworkVersion++
        val publishedUri = if (artworkVersion > 0 && uri != null) uri.buildUpon().fragment("wave-cover-$artworkVersion").build() else uri
        val changed = refresh || artworkRequest != request
        if (changed) {
            artworkRequest = request
            artworkJob?.cancel()
            notificationProvider.setLoadedArtwork(null)
        }
        val extras = item.mediaMetadata.extras
        if (item.mediaMetadata.artworkUri != publishedUri || extras?.getString(KEY_AUTOMATIC_ARTWORK_URI) != automaticUri) {
            val updatedExtras = Bundle(extras ?: Bundle.EMPTY).apply { putString(KEY_AUTOMATIC_ARTWORK_URI, automaticUri) }
            val metadata = item.mediaMetadata.buildUpon().setArtworkUri(publishedUri).setExtras(updatedExtras).build()
            player.replaceMediaItem(player.currentMediaItemIndex, item.buildUpon().setMediaMetadata(metadata).build())
        }
        if (!changed) return
        triggerNotificationUpdate()
        if (!enabled) return
        val mediaUri = item.localConfiguration?.uri ?: return
        val isVideo = item.mediaMetadata.extras?.getBoolean("wave_is_video", false) == true
        artworkJob = artworkScope.launch {
            val artwork = ThumbnailLoader.load(
                this@PlaybackService,
                mediaUri,
                isVideo,
                uri,
                ThumbnailLoader.NOTIFICATION_MAX_DIMENSION,
                request.manual
            )
            if (artworkRequest == request && player.currentMediaItem?.mediaId == item.mediaId) {
                notificationProvider.setLoadedArtwork(artwork)
                triggerNotificationUpdate()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveCurrentPosition()
        // 재생 중이 아니면 앱을 닫을 때 서비스도 종료, 재생 중이면 계속 재생
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        saveCurrentPosition()
        notificationHandler.removeCallbacks(resumeTicker)
        artworkJob?.cancel()
        artworkScope.cancel()
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        player.removeListener(notificationPlayerListener)
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private inner class Callback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            if (controller.uid != applicationInfo.uid) {
                if (!controller.isTrusted) return MediaSession.ConnectionResult.reject()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                        .remove(Player.COMMAND_SET_MEDIA_ITEM)
                        .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                        .build())
                    .build()
            }
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(CMD_AUDIO_SESSION_ID, Bundle.EMPTY))
                .add(SessionCommand(CMD_UPDATE_NOTIFICATION_ARTWORK, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            if (controller.uid != applicationInfo.uid) return Futures.immediateFuture(
                SessionResult(SessionError.ERROR_PERMISSION_DENIED)
            )
            if (customCommand.customAction == CMD_AUDIO_SESSION_ID) {
                val extras = Bundle().apply { putInt(KEY_AUDIO_SESSION_ID, player.audioSessionId) }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, extras))
            }
            if (customCommand.customAction == CMD_UPDATE_NOTIFICATION_ARTWORK) {
                val item = player.currentMediaItem
                if (item != null && item.mediaId == args.getString(KEY_ARTWORK_TRACK_ID)) {
                    requestNotificationArtwork(item, args.getString(KEY_AUTOMATIC_ARTWORK_URI), args.getBoolean("refresh_artwork"))
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
    }

    companion object {
        /** 이퀄라이저 앱에 넘길 오디오 세션 ID를 요청하는 커스텀 명령 */
        const val CMD_AUDIO_SESSION_ID = "com.example.audioplayer.AUDIO_SESSION_ID"
        const val CMD_UPDATE_NOTIFICATION_ARTWORK = "com.example.audioplayer.UPDATE_NOTIFICATION_ARTWORK"
        const val KEY_AUDIO_SESSION_ID = "audio_session_id"
        const val KEY_AUTOMATIC_ARTWORK_URI = "wave_automatic_artwork_uri"
        const val KEY_ARTWORK_TRACK_ID = "wave_artwork_track_id"
        const val KEY_TRACK_DURATION_MS = "wave_track_duration_ms"
    }
}
