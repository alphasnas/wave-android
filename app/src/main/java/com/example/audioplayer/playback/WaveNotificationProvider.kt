package com.example.audioplayer.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaStyleNotificationHelper.MediaStyle
import com.example.audioplayer.data.PrefKeys
import com.google.common.collect.ImmutableList

@androidx.annotation.OptIn(UnstableApi::class)
class WaveNotificationProvider(private val context: Context) : MediaNotification.Provider {
    @Volatile private var loadedArtwork: Bitmap? = null

    fun setLoadedArtwork(bitmap: Bitmap?) {
        loadedArtwork = bitmap
    }

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback
    ): MediaNotification {
        ensureChannel()
        val player = mediaSession.player
        val prefs = context.getSharedPreferences(PrefKeys.NAME, Context.MODE_PRIVATE)
        val showProgress = prefs.getBoolean(PrefKeys.NOTIFICATION_PROGRESS, true)
        val duration = player.duration.coerceAtLeast(0L)
        val position = player.currentPosition.coerceIn(0L, duration)
        val metadata = player.mediaMetadata
        val title = metadata.title?.toString()?.takeIf(String::isNotBlank) ?: "Wave"
        val artist = metadata.artist?.toString()?.takeIf(String::isNotBlank) ?: "재생 중"
        val progressText = if (showProgress && duration > 0L) "$artist · ${formatTime(duration)}" else artist
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(progressText)
            .setContentIntent(mediaSession.sessionActivity)
            .setDeleteIntent(actionFactory.createNotificationDismissalIntent(mediaSession))
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(player.playWhenReady)
        if (prefs.getBoolean(PrefKeys.NOTIFICATION_ARTWORK, true)) {
            loadedArtwork?.let { builder.setLargeIcon(it) }
        }

        val compactActions = mutableListOf<Int>()
        if (player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)) {
            builder.addAction(actionFactory.createMediaAction(mediaSession, IconCompat.createWithResource(context, android.R.drawable.ic_media_previous), "이전", Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
            compactActions += compactActions.size
        }
        if (player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) {
            val icon = if (player.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            val label = if (player.isPlaying) "일시정지" else "재생"
            builder.addAction(actionFactory.createMediaAction(mediaSession, IconCompat.createWithResource(context, icon), label, Player.COMMAND_PLAY_PAUSE))
            compactActions += compactActions.size
        }
        if (player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)) {
            builder.addAction(actionFactory.createMediaAction(mediaSession, IconCompat.createWithResource(context, android.R.drawable.ic_media_next), "다음", Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
            compactActions += compactActions.size
        }
        if (showProgress && duration > 0L) {
            builder.setProgress(duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), position.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), false)
        }
        builder.setStyle(MediaStyle(mediaSession).setShowActionsInCompactView(*compactActions.take(3).toIntArray()))
        return MediaNotification(NOTIFICATION_ID, builder.build())
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: android.os.Bundle): Boolean = false

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun formatTime(ms: Long): String {
        val seconds = ms / 1_000L
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    private companion object {
        const val CHANNEL_ID = "wave_playback"
        const val CHANNEL_NAME = "Wave 재생"
        const val NOTIFICATION_ID = 47
    }
}
