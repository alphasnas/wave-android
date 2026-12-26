package com.example.audioplayer.ui

import android.content.Context
import android.net.Uri
import android.util.Rational
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.audioplayer.MainActivity
import com.example.audioplayer.data.AudioTrack
import com.example.audioplayer.data.DirectModelPhase
import com.example.audioplayer.data.DirectTrackTranslation
import com.example.audioplayer.data.PhoneTrackTranslation
import com.example.audioplayer.data.PhoneTranslationStatus
import com.example.audioplayer.data.PrefKeys
import com.example.audioplayer.data.TrackNameTranslator
import com.example.audioplayer.ui.screens.LibraryScreen
import com.example.audioplayer.ui.screens.PlayerScreen
import com.example.audioplayer.ui.screens.SettingsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun AudioPlayerApp(viewModel: PlayerViewModel = viewModel()) {
    val context = LocalContext.current
    val library by viewModel.library.collectAsStateWithLifecycle()
    val playbackState = viewModel.playback.collectAsStateWithLifecycle()
    val mediaController by viewModel.mediaController.collectAsStateWithLifecycle()
    val hostActivity = context as? MainActivity
    val pipMode = hostActivity?.isPipMode == true
    val notificationOpenRequest = hostActivity?.playerOpenRequest ?: 0
    val prefs = remember { context.getSharedPreferences(PrefKeys.NAME, Context.MODE_PRIVATE) }
    var phoneAiEnabled by remember { mutableStateOf(prefs.getBoolean(PrefKeys.PHONE_AI_TRACK_TRANSLATION, true)) }
    var translateTrackNames by rememberSaveable { mutableStateOf(prefs.getBoolean(PrefKeys.TRANSLATE_TRACK_NAMES, true)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val phoneAi = remember(context.applicationContext, lifecycle) {
        PhoneTrackTranslation(context) { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
    }
    val phoneStatus by phoneAi.status.collectAsStateWithLifecycle()
    val directAi = remember(context.applicationContext) { DirectTrackTranslation(context.applicationContext) }
    val directModel by directAi.state.collectAsStateWithLifecycle()
    val preferPhoneAi = translateTrackNames && phoneAiEnabled
    val activeDirectAi = directAi.takeIf { preferPhoneAi && directModel.phase == DirectModelPhase.READY }
    val activePhoneAi = phoneAi.takeIf { preferPhoneAi && activeDirectAi == null && phoneStatus == PhoneTranslationStatus.READY }
    val settingsScope = rememberCoroutineScope()
    LaunchedEffect(phoneAi, preferPhoneAi, activeDirectAi, lifecycle) {
        if (preferPhoneAi && activeDirectAi == null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            phoneAi.refresh()
            while (phoneAi.status.value == PhoneTranslationStatus.DOWNLOADING) {
                delay(3_000L)
                phoneAi.refresh()
            }
        }
    }
    DisposableEffect(phoneAi) { onDispose { phoneAi.close() } }
    LaunchedEffect(directAi, lifecycle, directModel.inProgress) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            directAi.refresh()
            while (directAi.state.value.inProgress) {
                delay(1_500L)
                directAi.refresh()
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { directAi.releaseEngine() }
    DisposableEffect(directAi) { onDispose { directAi.close() } }
    val nameTranslator = remember(context.applicationContext, activePhoneAi, activeDirectAi, translateTrackNames) {
        TrackNameTranslator(context.applicationContext, phoneAi = activePhoneAi, directAi = activeDirectAi)
    }
    DisposableEffect(nameTranslator) { onDispose { nameTranslator.close() } }

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var selectedFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var pipEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(PrefKeys.PIP_ENABLED, true)) }
    var pipSubtitlesEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(PrefKeys.PIP_SUBTITLES, true)) }
    var rescanOnStartEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(PrefKeys.RESCAN_ON_START, true)) }
    var notificationProgressEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(PrefKeys.NOTIFICATION_PROGRESS, true)) }
    var notificationArtworkEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(PrefKeys.NOTIFICATION_ARTWORK, true)) }
    var subtitleX by rememberSaveable { mutableFloatStateOf(prefs.getFloat(PrefKeys.SUBTITLE_X, .5f)) }
    var subtitleY by rememberSaveable { mutableFloatStateOf(prefs.getFloat(PrefKeys.SUBTITLE_Y, .88f)) }
    var subtitleFontSize by rememberSaveable { mutableFloatStateOf(prefs.getFloat(PrefKeys.SUBTITLE_FONT_SIZE, 15f)) }

    LaunchedEffect(notificationOpenRequest) {
        if (notificationOpenRequest > 0) showSettings = false
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.addFolder(uri)
    }
    var subtitlePickerTrack by rememberSaveable { mutableStateOf<String?>(null) }
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val target = subtitlePickerTrack
        subtitlePickerTrack = null
        if (uri != null && target != null) viewModel.loadSubtitleFrom(uri, Uri.parse(target))
    }

    val pipPlayback by remember(playbackState) {
        derivedStateOf(structuralEqualityPolicy()) {
            val state = playbackState.value
            PipPlayback(state.currentTrack, state.isPlaying && state.durationMs > 0L, state.subtitles.hasCues)
        }
    }
    LaunchedEffect(hostActivity, pipEnabled, pipSubtitlesEnabled, pipPlayback) {
        val track = pipPlayback.track
        val canPip = pipEnabled && track != null && pipPlayback.ready
        hostActivity?.updatePipEligibility(
            eligible = canPip,
            autoEnter = canPip && (track.isVideo || (pipSubtitlesEnabled && pipPlayback.hasSubtitles)),
            ratio = track?.let { pipAspectRatio(it.videoWidth, it.videoHeight, it.videoRotation) } ?: Rational(16, 9)
        )
    }

    BackHandler(enabled = showSettings && !pipMode) { showSettings = false }

    var artworkTarget by remember { mutableStateOf<com.example.audioplayer.data.AudioTrack?>(null) }
    artworkTarget?.let { track ->
        com.example.audioplayer.ui.screens.PlayingArtworkPicker(track, { image ->
            viewModel.setTrackThumbnails(listOf(track.uri.toString()), image)
            artworkTarget = null
        }, { artworkTarget = null })
    }
    val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    Scaffold { padding ->
        if (showSettings && !pipMode) {
            SettingsScreen(
                modifier = Modifier.padding(padding),
                onBack = { showSettings = false },
                translateTrackNames = translateTrackNames,
                onTranslateTrackNamesChange = { enabled ->
                    translateTrackNames = enabled
                    prefs.edit().putBoolean(PrefKeys.TRANSLATE_TRACK_NAMES, enabled).apply()
                },
                phoneAiEnabled = phoneAiEnabled,
                phoneStatus = phoneStatus,
                directModel = directModel,
                onPhoneAiChange = { enabled ->
                    phoneAiEnabled = enabled
                    prefs.edit().putBoolean(PrefKeys.PHONE_AI_TRACK_TRANSLATION, enabled).apply()
                },
                onPreparePhoneAi = { settingsScope.launch { phoneAi.prepareModel() } },
                onDownloadDirectModel = { settingsScope.launch { directAi.startDownload() } },
                onCancelDirectModel = { settingsScope.launch { directAi.cancelDownload() } },
                onPhoneAiSample = {
                    if (activeDirectAi != null) {
                        listOf("Walking under the moonlight", "雨上がりの街", "夜明け前の約束").map { original ->
                            val translated = activeDirectAi.translate(original) ?: "번역을 표시할 수 없습니다."
                            "$original → $translated"
                        }.joinToString("\n")
                    } else phoneAi.translate("Walking under the moonlight", null)
                },
                pipEnabled = pipEnabled,
                onPipEnabledChange = { enabled ->
                    pipEnabled = enabled
                    prefs.edit().putBoolean(PrefKeys.PIP_ENABLED, enabled).apply()
                },
                pipSubtitlesEnabled = pipSubtitlesEnabled,
                onPipSubtitlesChange = { enabled ->
                    pipSubtitlesEnabled = enabled
                    prefs.edit().putBoolean(PrefKeys.PIP_SUBTITLES, enabled).apply()
                },
                rescanOnStartEnabled = rescanOnStartEnabled,
                onRescanOnStartChange = { enabled ->
                    rescanOnStartEnabled = enabled
                    viewModel.setRescanOnStart(enabled)
                },
                notificationProgressEnabled = notificationProgressEnabled,
                onNotificationProgressChange = { enabled ->
                    notificationProgressEnabled = enabled
                    viewModel.setNotificationProgress(enabled)
                },
                notificationArtworkEnabled = notificationArtworkEnabled,
                onNotificationArtworkChange = { enabled ->
                    notificationArtworkEnabled = enabled
                    prefs.edit().putBoolean(PrefKeys.NOTIFICATION_ARTWORK, enabled).apply()
                },
                subtitleX = subtitleX,
                subtitleY = subtitleY,
                subtitleFontSize = subtitleFontSize,
                onSubtitlePositionChange = { x, y ->
                    subtitleX = x
                    subtitleY = y
                    prefs.edit().putFloat(PrefKeys.SUBTITLE_X, x).putFloat(PrefKeys.SUBTITLE_Y, y).apply()
                },
                onSubtitleFontSizeChange = { size ->
                    subtitleFontSize = size
                    prefs.edit().putFloat(PrefKeys.SUBTITLE_FONT_SIZE, size).apply()
                },
                onRestoreBackup = { backup ->
                    val restored = viewModel.restoreWaveSettings(backup)
                    translateTrackNames = prefs.getBoolean(PrefKeys.TRANSLATE_TRACK_NAMES, true)
                    phoneAiEnabled = prefs.getBoolean(PrefKeys.PHONE_AI_TRACK_TRANSLATION, true)
                    pipEnabled = prefs.getBoolean(PrefKeys.PIP_ENABLED, true)
                    pipSubtitlesEnabled = prefs.getBoolean(PrefKeys.PIP_SUBTITLES, true)
                    rescanOnStartEnabled = prefs.getBoolean(PrefKeys.RESCAN_ON_START, true)
                    notificationProgressEnabled = prefs.getBoolean(PrefKeys.NOTIFICATION_PROGRESS, true)
                    notificationArtworkEnabled = prefs.getBoolean(PrefKeys.NOTIFICATION_ARTWORK, true)
                    subtitleX = prefs.getFloat(PrefKeys.SUBTITLE_X, .5f)
                    subtitleY = prefs.getFloat(PrefKeys.SUBTITLE_Y, .88f)
                    subtitleFontSize = prefs.getFloat(PrefKeys.SUBTITLE_FONT_SIZE, 15f)
                    nameTranslator.refreshOverrides()
                    restored
                }
            )
        } else pages.SaveableStateProvider("library") {
            LibraryScreen(
                modifier = Modifier.padding(padding),
                tracks = library.tracks,
                selectedFolder = selectedFolder,
                folderSources = library.sources,
                folderUris = library.folderUris,
                configuredFolders = library.sources.map { it.name },
                isScanning = library.isScanning,
                scanError = library.scanError,
                onScan = viewModel::rescan,
                onAddFolder = { folderPicker.launch(null) },
                onRemoveFolder = { uri ->
                    val removedName = library.sources.firstOrNull { it.uri == uri }?.name
                    if (removedName != null &&
                        (selectedFolder == removedName || selectedFolder?.startsWith("$removedName/") == true)
                    ) selectedFolder = null
                    viewModel.removeFolder(uri)
                },
                onSelectFolder = { selectedFolder = it },
                resumePosition = viewModel::resumePosition,
                onPlayTrack = viewModel::playTrack,
                onSetTrackThumbnails = viewModel::setTrackThumbnails,
                favoriteTrackUris = library.favoriteTrackUris,
                recentTrackUris = library.recentTrackUris,
                folderTags = library.folderTags,
                onSaveFolderTags = viewModel::saveFolderTags,
                onToggleFavorite = viewModel::toggleFavorite,
                nameTranslator = nameTranslator,
                translateTrackNames = translateTrackNames,
                notificationOpenRequest = notificationOpenRequest,
                onConsumeNotification = { hostActivity?.consumePlayerRequest() },
                onOpenSettings = { showSettings = true },
                pipMode = pipMode,
                nowPlayingContent = {
                    val playback = playbackState.value
                    val positionMs = viewModel.playbackPositionMs.collectAsStateWithLifecycle()
                    LaunchedEffect(viewModel, lifecycle) {
                        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            viewModel.pollPlaybackPosition()
                        }
                    }
                    PlayerScreen(
                        modifier = Modifier.fillMaxSize(),
                        track = playback.currentTrack,
                        showPlayButton = playback.showPlayButton,
                        positionMs = positionMs,
                        durationMs = playback.durationMs,
                        autoNextEnabled = playback.autoNext,
                        repeatOneEnabled = playback.repeatOne,
                        repeatAllEnabled = playback.repeatAll,
                        shuffleEnabled = playback.shuffle,
                        subtitles = playback.subtitles,
                        subtitleSearchComplete = playback.subtitleSearchComplete,
                        message = playback.message,
                        isVideo = playback.currentTrack?.isVideo == true,
                        videoPlayer = mediaController,
                        pipMode = pipMode,
                        nameTranslator = nameTranslator,
                        translateTrackNames = translateTrackNames,
                        pipEnabled = pipEnabled && hostActivity?.supportsPip == true && pipPlayback.ready,
                        pipSubtitlesEnabled = pipSubtitlesEnabled,
                        subtitleX = subtitleX,
                        subtitleY = subtitleY,
                        subtitleFontSize = subtitleFontSize,
                        onEnterPip = { hostActivity?.enterPip() },
                        onTogglePlay = viewModel::togglePlay,
                        onSeek = viewModel::seekTo,
                        onAutoNextChange = viewModel::setAutoNext,
                        onRepeatOneChange = viewModel::setRepeatOne,
                        onRepeatAllChange = viewModel::setRepeatAll,
                        onShuffleChange = viewModel::setShuffle,
                        onPrevious = viewModel::previous,
                        onNext = viewModel::next,
                        onRewind = { viewModel.skipBy(-10_000L) },
                        onFastForward = { viewModel.skipBy(10_000L) },
                        onVolume = viewModel::showVolume,
                        onOpenEqualizer = {
                            viewModel.fetchAudioSessionId { sessionId ->
                                val intent = android.content.Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                                    if (sessionId != null) putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                                    putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                                    putExtra(android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE, android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC)
                                }
                                runCatching { context.startActivity(intent) }
                                    .onFailure { viewModel.showMessage("이퀄라이저 앱을 찾을 수 없습니다.") }
                            }
                        },
                        onPipBounds = { hostActivity?.updatePipBounds(it) },
                        onPickArtwork = { playback.currentTrack?.let { artworkTarget = it } },
                        onOpenFolder = playback.currentTrack?.folder?.let(library.folderUris::get)?.let { uri ->
                            { openFolderLocation(context, uri) }
                        },
                        onPickSubtitle = {
                            playback.currentTrack?.let { track ->
                                subtitlePickerTrack = track.uri.toString()
                                subtitlePicker.launch(arrayOf("text/vtt", "text/plain"))
                            }
                        },
                        onBack = {},
                        showTopBar = false
                    )
                }
            )
        }
    }
}

private data class PipPlayback(val track: AudioTrack?, val ready: Boolean, val hasSubtitles: Boolean)

private fun pipAspectRatio(width: Int, height: Int, rotation: Int): Rational {
    if (width <= 0 || height <= 0) return Rational(16, 9)
    val actualWidth = if (rotation % 180 != 0) height else width
    val actualHeight = if (rotation % 180 != 0) width else height
    val ratio = actualWidth.toDouble() / actualHeight
    return when {
        ratio > 2.39 -> Rational(239, 100)
        ratio < 1.0 / 2.39 -> Rational(100, 239)
        else -> Rational(actualWidth, actualHeight)
    }
}
