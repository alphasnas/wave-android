package com.example.audioplayer.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import org.json.JSONObject
import org.json.JSONArray
import com.example.audioplayer.data.AudioTrack
import com.example.audioplayer.data.FolderSource
import com.example.audioplayer.data.FolderTags
import com.example.audioplayer.data.LibraryCache
import com.example.audioplayer.data.LibraryScanner
import com.example.audioplayer.data.LibrarySnapshot
import com.example.audioplayer.data.PrefKeys
import com.example.audioplayer.data.ResumePositions
import com.example.audioplayer.data.SubtitleTimeline
import com.example.audioplayer.data.WaveBackup
import com.example.audioplayer.data.WaveBackupStore
import com.example.audioplayer.data.WaveRestoreResult
import com.example.audioplayer.data.parseVtt
import com.example.audioplayer.playback.PlaybackService
import java.nio.charset.Charset
import com.example.audioplayer.data.ThumbnailLoader
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class LibraryUiState(
    val sources: List<FolderSource> = emptyList(),
    val tracks: List<AudioTrack> = emptyList(),
    val folderUris: Map<String, Uri> = emptyMap(),
    val isScanning: Boolean = false,
    val scanError: String? = null,
    val favoriteTrackUris: Set<String> = emptySet(),
    val recentTrackUris: List<String> = emptyList(),
    val folderTags: FolderTags = FolderTags()
)

data class PlaybackUiState(
    val currentTrack: AudioTrack? = null,
    val isPlaying: Boolean = false,
    val showPlayButton: Boolean = true,
    val durationMs: Long = 0L,
    val autoNext: Boolean = true,
    val repeatOne: Boolean = false,
    val repeatAll: Boolean = false,
    val shuffle: Boolean = false,
    val subtitles: SubtitleTimeline = SubtitleTimeline.EMPTY,
    val subtitleSearchComplete: Boolean = false,
    val message: String? = null
)

private const val PLAYBACK_ERROR_MESSAGE = "재생이 중단되었습니다. 재생 버튼을 눌러 다시 시도하세요."

/**
 * 라이브러리(폴더 스캔/캐시)와 재생(MediaController -> PlaybackService) 상태를 관리합니다.
 * 화면은 이 클래스의 StateFlow만 보고, 사용자 동작은 이 클래스의 함수로 전달합니다.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val prefs = app.getSharedPreferences(PrefKeys.NAME, Context.MODE_PRIVATE)
    private val resumePositions = ResumePositions(app)
    private val cache = LibraryCache(app)
    private val backupStore = WaveBackupStore(app)
    private val scanner = LibraryScanner(app)
    private val thumbnailOverrides = loadThumbnailOverrides()
    private val mainExecutor = ContextCompat.getMainExecutor(app)

    private var sourceNamesNeedMigration = false
    private val _library = MutableStateFlow(
        LibraryUiState(
            sources = loadSources(),
            favoriteTrackUris = loadFavoriteTrackUris(),
            recentTrackUris = loadRecentTrackUris(),
            folderTags = loadFolderTags()
        )
    )
    val library: StateFlow<LibraryUiState> = _library.asStateFlow()

    private val _playback = MutableStateFlow(
        PlaybackUiState(
            autoNext = prefs.getBoolean(PrefKeys.AUTO_NEXT, true),
            repeatOne = prefs.getBoolean(PrefKeys.REPEAT_ONE, false),
            repeatAll = !prefs.getBoolean(PrefKeys.REPEAT_ONE, false) && prefs.getBoolean(PrefKeys.REPEAT_ALL, false),
            shuffle = prefs.getBoolean(PrefKeys.SHUFFLE, false)
        )
    )
    val playback: StateFlow<PlaybackUiState> = _playback.asStateFlow()
    private val _playbackPositionMs = MutableStateFlow(0L)
    val playbackPositionMs: StateFlow<Long> = _playbackPositionMs.asStateFlow()

    private var snapshot = LibrarySnapshot.EMPTY
    private var tracksByUri: Map<String, AudioTrack> = emptyMap()
    private var previousEntries = emptyMap<String, com.example.audioplayer.data.CachedTrack>()
    private var scanJob: Job? = null
    private var scanGeneration = 0
    private val cacheWriteLock = Mutex()
    private var subtitleJob: Job? = null
    private var manualSubtitleTrack: Uri? = null
    private var controller: MediaController? = null
    private var connection: ListenableFuture<MediaController>? = null
    private var reconnect: Job? = null
    private var closed = false
    private var scannedIds: Set<String>? = null
    private val _mediaController = MutableStateFlow<MediaController?>(null)
    val mediaController: StateFlow<MediaController?> = _mediaController.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updatePlaybackPosition()
            _playback.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            _playbackPositionMs.value = newPosition.positionMs.coerceAtLeast(0L)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            refreshCurrent()
            mediaItem?.mediaId?.let(::recordRecent)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val c = controller ?: return
            if (playbackState == Player.STATE_READY) {
                _playback.update {
                    it.copy(
                        durationMs = durationOf(c, it.currentTrack),
                        message = it.message?.takeUnless { message -> message == PLAYBACK_ERROR_MESSAGE }
                    )
                }
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                _playback.update { it.copy(showPlayButton = Util.shouldShowPlayButton(player, false)) }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            _playback.update { it.copy(message = PLAYBACK_ERROR_MESSAGE) }
        }
    }

    init {
        connectToService()
        viewModelScope.launch {
            // 캐시된 목록을 먼저 보여주고, 이어서 백그라운드에서 다시 스캔
            val cached = withContext(Dispatchers.IO) { cache.load() }
            if (cached != null && snapshot === LibrarySnapshot.EMPTY && scanGeneration == 0 && !sourceNamesNeedMigration) {
                applySnapshot(cached.retainSources(_library.value.sources))
            }
            if (scanGeneration == 0 && _library.value.sources.isNotEmpty() &&
                (sourceNamesNeedMigration || cached == null || cached.needsArtworkRefresh ||
                    prefs.getBoolean(PrefKeys.RESCAN_ON_START, true))) rescan()
        }
    }

    // ---------------------------------------------------------------- 라이브러리

    private fun loadSources(): List<FolderSource> {
        val stored = prefs.getStringSet(PrefKeys.SELECTED_FOLDERS, emptySet()).orEmpty().mapNotNull { entry ->
            val split = entry.split('\t', limit = 2)
            if (split.size == 2) FolderSource(Uri.parse(split[0]), split[1]) else null
        }
        if (stored.groupingBy { it.name.lowercase() }.eachCount().values.none { it > 1 }) return stored

        sourceNamesNeedMigration = true
        val usedNames = mutableSetOf<String>()
        val normalized = stored.sortedBy { it.uri.toString() }.map { source ->
            var displayName = source.name
            var suffix = 2
            while (!usedNames.add(displayName.lowercase())) displayName = "${source.name} (${suffix++})"
            source.copy(name = displayName)
        }
        prefs.edit().putStringSet(
            PrefKeys.SELECTED_FOLDERS,
            normalized.map { "${it.uri}\t${it.name}" }.toSet()
        ).apply()
        return normalized
    }

    private fun saveSources() {
        prefs.edit().putStringSet(
            PrefKeys.SELECTED_FOLDERS,
            _library.value.sources.map { "${it.uri}\t${it.name}" }.toSet()
        ).apply()
    }

    private fun applySnapshot(snap: LibrarySnapshot, reloadSubtitles: Boolean = false) {
        if (snapshot !== snap) {
            snapshot = snap
            previousEntries = snap.entries.associateBy { it.track.uri.toString() }
        }
        val tracks = snap.entries.map { entry ->
            val track = entry.track
            val override = thumbnailOverrides[track.uri.toString()] ?: return@map track
            track.copy(thumbnailUri = Uri.parse(override), isThumbnailOverride = true)
        }
        tracksByUri = tracks.associateBy { it.uri.toString() }
        _library.update { it.copy(tracks = tracks, folderUris = snap.folderUris) }
        refreshCurrent(reloadSubtitles)
    }

    private fun loadFavoriteTrackUris(): Set<String> = prefs.getStringSet(PrefKeys.FAVORITE_TRACKS, emptySet()).orEmpty().toSet()

    private fun loadFolderTags(): FolderTags = prefs.getString(PrefKeys.FOLDER_TAGS, null)?.let {
        runCatching { FolderTags.decode(it) }.getOrNull()
    } ?: FolderTags()

    fun saveFolderTags(tags: FolderTags) {
        prefs.edit().putString(PrefKeys.FOLDER_TAGS, tags.encode()).apply()
        _library.update { it.copy(folderTags = tags) }
    }

    internal fun restoreWaveSettings(backup: WaveBackup): WaveRestoreResult {
        val result = backupStore.restore(backup)
        backupStore.reconnectFiles(snapshot)
        thumbnailOverrides.clear()
        thumbnailOverrides.putAll(loadThumbnailOverrides())
        _library.update {
            it.copy(
                sources = loadSources(),
                favoriteTrackUris = loadFavoriteTrackUris(),
                recentTrackUris = loadRecentTrackUris(),
                folderTags = loadFolderTags()
            )
        }
        _playback.update {
            it.copy(
                autoNext = prefs.getBoolean(PrefKeys.AUTO_NEXT, true),
                repeatOne = prefs.getBoolean(PrefKeys.REPEAT_ONE, false),
                repeatAll = !prefs.getBoolean(PrefKeys.REPEAT_ONE, false) && prefs.getBoolean(PrefKeys.REPEAT_ALL, false),
                shuffle = prefs.getBoolean(PrefKeys.SHUFFLE, false)
            )
        }
        controller?.let(::applyPlaybackModes)
        applySnapshot(snapshot)
        if (result.sourcesAdded) rescan()
        return result
    }

    private fun loadRecentTrackUris(): List<String> = runCatching {
        val json = JSONArray(prefs.getString(PrefKeys.RECENT_TRACKS, "[]"))
        (0 until json.length()).map { json.getString(it) }.distinct().take(100)
    }.getOrDefault(emptyList())

    private fun saveRecentTrackUris(uris: List<String>) {
        val json = JSONArray()
        uris.forEach { json.put(it) }
        prefs.edit().putString(PrefKeys.RECENT_TRACKS, json.toString()).apply()
    }

    fun toggleFavorite(trackUri: String) {
        val updated = if (trackUri in _library.value.favoriteTrackUris) {
            _library.value.favoriteTrackUris - trackUri
        } else _library.value.favoriteTrackUris + trackUri
        prefs.edit().putStringSet(PrefKeys.FAVORITE_TRACKS, updated).apply()
        _library.update { it.copy(favoriteTrackUris = updated) }
    }

    private fun recordRecent(trackUri: String) {
        val updated = (listOf(trackUri) + _library.value.recentTrackUris.filterNot { it == trackUri }).take(100)
        saveRecentTrackUris(updated)
        _library.update { it.copy(recentTrackUris = updated) }
    }

    private fun loadThumbnailOverrides(): MutableMap<String, String> = mutableMapOf<String, String>().apply {
        val saved = prefs.getString(PrefKeys.THUMBNAIL_OVERRIDES, null) ?: return@apply
        runCatching {
            val json = JSONObject(saved)
            json.keys().forEach { key -> json.optString(key).takeIf(String::isNotBlank)?.let { put(key, it) } }
        }
    }

    private fun saveThumbnailOverrides() {
        val json = JSONObject()
        thumbnailOverrides.forEach { (trackUri, imageUri) -> json.put(trackUri, imageUri) }
        prefs.edit().putString(PrefKeys.THUMBNAIL_OVERRIDES, json.toString()).apply()
    }

    fun setTrackThumbnails(trackUris: List<String>, imageUri: Uri?) {
        trackUris.distinct().forEach { trackUri ->
            if (imageUri == null) thumbnailOverrides.remove(trackUri)
            else thumbnailOverrides[trackUri] = imageUri.toString()
        }
        saveThumbnailOverrides()
        applySnapshot(snapshot)
    }

    fun rescan() {
        scanJob?.cancel()
        val generation = ++scanGeneration
        val sources = _library.value.sources
        scanJob = viewModelScope.launch {
            _library.update { it.copy(isScanning = true, scanError = null) }
            try {
                val result = scanner.scan(sources, snapshot)
                ThumbnailLoader.invalidate()
                scannedIds = result.snapshot.entries.mapTo(hashSetOf()) { it.track.uri.toString() }
                reconcileQueue()
                if (backupStore.reconnectFiles(result.snapshot)) {
                    thumbnailOverrides.clear()
                    thumbnailOverrides.putAll(loadThumbnailOverrides())
                    _library.update { it.copy(favoriteTrackUris = loadFavoriteTrackUris(), recentTrackUris = loadRecentTrackUris()) }
                }
                applySnapshot(result.snapshot, reloadSubtitles = true)
                _playback.value.currentTrack?.takeIf { it.uri.toString() in tracksByUri }
                    ?.let { updateNotificationArtwork(it, refresh = true) }
                if (result.unreadableFolders.isNotEmpty()) {
                    val failures = result.unreadableFolders
                    val first = failures.take(3).joinToString(", ")
                    val more = if (failures.size > 3) " 외 ${failures.size - 3}개" else ""
                    _library.update { it.copy(scanError = "읽지 못한 폴더: $first$more") }
                }
                cacheWriteLock.withLock {
                    withContext(Dispatchers.IO) { cache.save(result.snapshot) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _library.update { it.copy(scanError = "폴더에 접근할 수 없습니다. 검색 위치 권한을 확인한 뒤 다시 스캔하세요.") }
            } finally {
                if (generation == scanGeneration) _library.update { it.copy(isScanning = false) }
            }
        }
    }

    private fun reconcileQueue() {
        val ids = scannedIds ?: return
        val active = controller ?: return
        // A scan can briefly omit an item that the open playback source can still read.
        val currentIndex = active.currentMediaItemIndex
        for (index in active.mediaItemCount - 1 downTo 0) {
            if (index != currentIndex && active.getMediaItemAt(index).mediaId !in ids) active.removeMediaItem(index)
        }
    }

    fun addFolder(uri: Uri) {
        runCatching {
            app.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.onFailure {
            _library.update { it.copy(scanError = "이 폴더의 읽기 권한을 유지할 수 없습니다. 폴더를 다시 선택하세요.") }
            return
        }
        val current = _library.value.sources
        val rootName = runCatching {
            val id = DocumentsContract.getTreeDocumentId(uri)
            val doc = DocumentsContract.buildDocumentUriUsingTree(uri, id)
            app.contentResolver.query(
                doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: "선택한 폴더 ${current.size + 1}"
        if (current.none { it.uri == uri }) {
            var displayName = rootName
            var suffix = 2
            while (current.any { it.name.equals(displayName, ignoreCase = true) }) displayName = "$rootName (${suffix++})"
            _library.update { it.copy(sources = it.sources + FolderSource(uri, displayName)) }
            saveSources()
        }
        rescan()
    }

    fun removeFolder(uri: Uri) {
        val removedName = _library.value.sources.firstOrNull { it.uri == uri }?.name
        if (removedName != null) {
            val removedTracks = snapshot.entries.asSequence()
                .map { it.track }
                .filter { it.folder == removedName || it.folder.startsWith("$removedName/") }
                .mapTo(hashSetOf()) { it.uri.toString() }
            controller?.let { active ->
                val playingUri = active.currentMediaItem?.mediaId?.let(Uri::parse)
                if (playingUri != null && (playingUri.toString() in removedTracks || sameDocumentTree(playingUri, uri))) {
                    active.pause()
                    active.clearMediaItems()
                }
            }
            val tags = _library.value.folderTags
            saveFolderTags(tags.copy(folders = tags.folders.filterKeys { it != removedName && !it.startsWith("$removedName/") }))
            removedTracks.forEach(thumbnailOverrides::remove)
            saveThumbnailOverrides()
        }
        val retainedSources = _library.value.sources.filterNot { it.uri == uri }
        _library.update { it.copy(sources = retainedSources) }
        saveSources()
        if (removedName != null) runCatching {
            app.contentResolver.releasePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        applySnapshot(snapshot.retainSources(retainedSources))
        rescan()
    }

    private fun sameDocumentTree(document: Uri, tree: Uri): Boolean =
        document.authority == tree.authority && DocumentsContract.isTreeUri(document) &&
            DocumentsContract.isTreeUri(tree) &&
            DocumentsContract.getTreeDocumentId(document) == DocumentsContract.getTreeDocumentId(tree)

    // ---------------------------------------------------------------- 재생

    private fun connectToService() {
        if (closed || controller != null || connection != null) return
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).setListener(object : MediaController.Listener {
            override fun onDisconnected(disconnected: MediaController) {
                if (controller !== disconnected) return
                disconnected.removeListener(playerListener)
                disconnected.release()
                controller = null
                _mediaController.value = null
                _playback.update { it.copy(isPlaying = false, showPlayButton = true) }
                scheduleReconnect()
            }
        }).buildAsync()
        connection = future
        future.addListener({
            if (closed || connection !== future) return@addListener
            connection = null
            val connected = try { future.get() } catch (e: Exception) { null }
            if (connected != null) {
                controller = connected
                _mediaController.value = connected
                connected.addListener(playerListener)
                reconcileQueue()
                applyPlaybackModes(connected)
                // 앱을 다시 열었을 때 서비스가 이미 재생 중인 경우를 반영
                _playback.update {
                    it.copy(isPlaying = connected.isPlaying, showPlayButton = Util.shouldShowPlayButton(connected, false))
                }
                refreshCurrent()
            } else {
                _playback.update { it.copy(message = "재생 서비스에 다시 연결 중입니다.") }
                scheduleReconnect()
            }
        }, mainExecutor)
    }

    private fun scheduleReconnect() {
        reconnect?.cancel()
        if (!closed) reconnect = viewModelScope.launch { delay(2_000); connectToService() }
    }

    private fun applyPlaybackModes(c: MediaController) {
        val s = _playback.value
        c.repeatMode = when {
            s.repeatOne -> Player.REPEAT_MODE_ONE
            s.repeatAll -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
        c.shuffleModeEnabled = s.shuffle
    }

    private fun durationOf(c: MediaController, track: AudioTrack?): Long =
        c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: (track?.durationMs ?: 0L)

    /** 서비스의 현재 곡과 화면 상태를 맞춥니다. (곡이 바뀌거나 라이브러리가 갱신될 때 호출) */
    private fun refreshCurrent(reloadSubtitles: Boolean = false) {
        val c = controller ?: return
        updatePlaybackPosition()
        val mediaId = c.currentMediaItem?.mediaId
        val updatedTrack = mediaId?.let(tracksByUri::get)
        val previous = _playback.value.currentTrack
        val track = updatedTrack ?: previous?.takeIf { it.uri.toString() == mediaId }
        if (track?.uri == previous?.uri) {
            if (track != null && previous != track) {
                _playback.update { state ->
                    if (state.currentTrack?.uri == track.uri) state.copy(currentTrack = track) else state
                }
                if (previous?.thumbnailUri != track.thumbnailUri || previous?.isThumbnailOverride != track.isThumbnailOverride) {
                    updateNotificationArtwork(track)
                }
            }
            _playback.update { it.copy(durationMs = durationOf(c, it.currentTrack)) }
            if (reloadSubtitles && updatedTrack != null && manualSubtitleTrack != updatedTrack.uri) {
                loadSubtitleFor(updatedTrack)
            }
            return
        }
        _playback.update {
            it.copy(
                currentTrack = track,
                durationMs = durationOf(c, track),
                subtitles = SubtitleTimeline.EMPTY,
                subtitleSearchComplete = track == null,
                message = null
            )
        }
        subtitleJob?.cancel()
        manualSubtitleTrack = null
        if (track != null) {
            updateNotificationArtwork(track)
            loadSubtitleFor(track)
        }
    }

    private fun updatePlaybackPosition() {
        _playbackPositionMs.value = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L
    }

    /** Called while Now Playing or PiP is visible. The service handles background playback. */
    internal suspend fun pollPlaybackPosition() {
        playback.map { it.isPlaying to it.subtitles }.distinctUntilChanged().collectLatest { (isPlaying, subtitles) ->
            updatePlaybackPosition()
            if (isPlaying) {
                while (true) {
                    val now = _playbackPositionMs.value
                    val boundary = subtitles.nextBoundaryAfter(now)
                    delay(boundary?.let { (it - now).coerceIn(1, 400) } ?: 400)
                    updatePlaybackPosition()
                }
            }
        }
    }

    private fun toMediaItem(track: AudioTrack): MediaItem =
        MediaItem.Builder()
            .setMediaId(track.uri.toString())
            .setUri(track.uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                    .setExtras(Bundle().apply {
                        putBoolean("wave_is_video", track.isVideo)
                        putLong(PlaybackService.KEY_TRACK_DURATION_MS, track.durationMs)
                        putString(PlaybackService.KEY_AUTOMATIC_ARTWORK_URI, automaticArtworkUri(track))
                    })
                    .build()
            )
            .build()

    private fun automaticArtworkUri(track: AudioTrack): String? =
        previousEntries[track.uri.toString()]?.track?.thumbnailUri?.toString()

    private fun updateNotificationArtwork(track: AudioTrack, refresh: Boolean = false) {
        val c = controller ?: return
        val args = Bundle().apply {
            putBoolean("refresh_artwork", refresh)
            putString(PlaybackService.KEY_ARTWORK_TRACK_ID, track.uri.toString())
            putString(PlaybackService.KEY_AUTOMATIC_ARTWORK_URI, automaticArtworkUri(track))
        }
        c.sendCustomCommand(
            SessionCommand(PlaybackService.CMD_UPDATE_NOTIFICATION_ARTWORK, Bundle.EMPTY),
            args
        )
    }

    /** track을 재생하고, queue(보통 현재 화면에 보이는 폴더의 곡 순서)를 재생 대기열로 설정합니다. */
    fun resumePosition(track: AudioTrack): Long? {
        val id = track.uri.toString()
        val current = controller
        if (current != null && current.currentMediaItem?.mediaId == id) {
            if (current.playbackState == Player.STATE_ENDED) return null
            val position = current.currentPosition
            if (position >= ResumePositions.MIN_POSITION_MS) return ResumePositions.usablePosition(position, durationOf(current, track))
        }
        return resumePositions.find(id, track.durationMs)
    }

    fun playTrack(track: AudioTrack, queue: List<AudioTrack>, startPositionMs: Long) {
        val c = controller
        if (c == null) {
            _playback.update { it.copy(message = "재생 서비스에 연결 중입니다. 잠시 후 다시 시도하세요.") }
            return
        }
        if (startPositionMs == 0L) resumePositions.clear(track.uri.toString())
        val list = if (queue.any { it.uri == track.uri }) queue else listOf(track)
        val index = list.indexOfFirst { it.uri == track.uri }.coerceAtLeast(0)
        c.setMediaItems(list.map(::toMediaItem), index, startPositionMs)
        c.prepare()
        c.play()
        refreshCurrent()
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.currentMediaItem == null) return
        Util.handlePlayPauseButtonAction(c, false)
    }

    fun seekTo(ms: Long) {
        val c = controller ?: return
        c.seekTo(ms)
        updatePlaybackPosition()
    }

    fun skipBy(deltaMs: Long) {
        val c = controller ?: return
        if (c.currentMediaItem == null) return
        val duration = durationOf(c, _playback.value.currentTrack)
        var target = (c.currentPosition + deltaMs).coerceAtLeast(0L)
        if (duration > 0) target = target.coerceAtMost(duration)
        seekTo(target)
    }

    fun previous() {
        controller?.seekToPreviousMediaItem()
    }

    fun next() {
        controller?.seekToNextMediaItem()
    }

    fun setAutoNext(enabled: Boolean) {
        prefs.edit().putBoolean(PrefKeys.AUTO_NEXT, enabled).apply() // 서비스가 이 값을 감시
        _playback.update { it.copy(autoNext = enabled) }
    }

    fun setRepeatOne(enabled: Boolean) {
        val other = !enabled && _playback.value.repeatAll
        prefs.edit().putBoolean(PrefKeys.REPEAT_ONE, enabled).putBoolean(PrefKeys.REPEAT_ALL, other).apply()
        _playback.update { it.copy(repeatOne = enabled, repeatAll = other) }
        controller?.let(::applyPlaybackModes)
    }

    fun setRepeatAll(enabled: Boolean) {
        val other = !enabled && _playback.value.repeatOne
        prefs.edit().putBoolean(PrefKeys.REPEAT_ALL, enabled).putBoolean(PrefKeys.REPEAT_ONE, other).apply()
        _playback.update { it.copy(repeatAll = enabled, repeatOne = other) }
        controller?.let(::applyPlaybackModes)
    }

    fun setShuffle(enabled: Boolean) {
        prefs.edit().putBoolean(PrefKeys.SHUFFLE, enabled).apply()
        _playback.update { it.copy(shuffle = enabled) }
        controller?.let(::applyPlaybackModes)
    }

    fun setRescanOnStart(enabled: Boolean) {
        prefs.edit().putBoolean(PrefKeys.RESCAN_ON_START, enabled).apply()
    }

    fun setNotificationProgress(enabled: Boolean) {
        prefs.edit().putBoolean(PrefKeys.NOTIFICATION_PROGRESS, enabled).apply()
    }

    fun showVolume() {
        val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
    }

    /** 이퀄라이저 앱에 넘길 오디오 세션 ID를 서비스에서 가져옵니다. 실패하면 null. */
    fun fetchAudioSessionId(onResult: (Int?) -> Unit) {
        val c = controller ?: return onResult(null)
        val future = c.sendCustomCommand(SessionCommand(PlaybackService.CMD_AUDIO_SESSION_ID, Bundle.EMPTY), Bundle.EMPTY)
        future.addListener({
            val id = try {
                future.get().extras.getInt(PlaybackService.KEY_AUDIO_SESSION_ID, 0)
            } catch (e: Exception) {
                0
            }
            onResult(id.takeIf { it != 0 })
        }, mainExecutor)
    }

    fun showMessage(message: String?) {
        _playback.update { it.copy(message = message) }
    }

    // ---------------------------------------------------------------- 자막

    private suspend fun readText(uri: Uri): String = withContext(Dispatchers.IO) {
        val bytes = app.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                require(out.size() + read <= 4 * 1024 * 1024) { "자막이 4MB를 초과합니다." }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
            ?: error("자막 파일을 읽지 못했습니다.")
        when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                bytes.copyOfRange(2, bytes.size).toString(Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                bytes.copyOfRange(2, bytes.size).toString(Charsets.UTF_16BE)
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                bytes.copyOfRange(3, bytes.size).toString(Charsets.UTF_8)
            else -> {
                val utf8 = bytes.toString(Charsets.UTF_8)
                if ('\uFFFD' !in utf8) utf8 else bytes.toString(Charset.forName("MS949"))
            }
        }
    }

    private suspend fun readSubtitleTimeline(uri: Uri): SubtitleTimeline {
        val text = readText(uri)
        return withContext(Dispatchers.Default) { SubtitleTimeline(parseVtt(text)) }
    }

    private fun loadSubtitleFor(track: AudioTrack) {
        subtitleJob?.cancel()
        val subtitleUri = snapshot.subtitles[track.uri.toString()]?.let(Uri::parse)
        if (subtitleUri == null) {
            _playback.update {
                if (it.currentTrack?.uri != track.uri) it
                else it.copy(
                    subtitles = SubtitleTimeline.EMPTY,
                    subtitleSearchComplete = true,
                    message = "같은 폴더에서 같은 이름의 .vtt 또는 .txt 자막을 찾지 못했습니다."
                )
            }
            return
        }
        subtitleJob = viewModelScope.launch {
            try {
                val parsed = readSubtitleTimeline(subtitleUri)
                _playback.update {
                    if (it.currentTrack?.uri != track.uri) it
                    else it.copy(
                        subtitles = parsed,
                        subtitleSearchComplete = true,
                        message = if (parsed.hasCues) null else "자막 파일을 찾았지만 시간표시를 읽을 수 없습니다."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _playback.update {
                    if (it.currentTrack?.uri != track.uri) it
                    else it.copy(
                        subtitles = SubtitleTimeline.EMPTY,
                        subtitleSearchComplete = true,
                        message = "같은 이름의 VTT/TXT 자막을 불러오지 못했습니다."
                    )
                }
            }
        }
    }

    /** 재생 화면에서 사용자가 직접 고른 자막 파일을 현재 곡에 적용합니다. */
    fun loadSubtitleFrom(uri: Uri, requestedTrackUri: Uri) {
        if (_playback.value.currentTrack?.uri != requestedTrackUri) return
        subtitleJob?.cancel()
        manualSubtitleTrack = requestedTrackUri
        subtitleJob = viewModelScope.launch {
            try {
                val parsed = readSubtitleTimeline(uri)
                if (!parsed.hasCues && manualSubtitleTrack == requestedTrackUri) manualSubtitleTrack = null
                _playback.update { state ->
                    if (state.currentTrack?.uri != requestedTrackUri) state
                    else state.copy(
                        subtitles = parsed,
                        subtitleSearchComplete = true,
                        message = if (parsed.hasCues) null else "표시할 시간표시 자막이 없습니다."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (manualSubtitleTrack == requestedTrackUri) manualSubtitleTrack = null
                _playback.update { state ->
                    if (state.currentTrack?.uri != requestedTrackUri) state
                    else state.copy(subtitleSearchComplete = true, message = "VTT/TXT 자막을 불러오지 못했습니다.")
                }
            }
        }
    }

    override fun onCleared() {
        // 서비스는 계속 재생하므로 컨트롤러 연결만 해제합니다.
        closed = true
        reconnect?.cancel()
        connection?.let(MediaController::releaseFuture)
        connection = null
        controller?.removeListener(playerListener)
        controller?.release()
        controller = null
        _mediaController.value = null
        super.onCleared()
    }
}

