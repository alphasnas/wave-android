package com.example.audioplayer.ui.screens

import android.graphics.Color as AndroidColor
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.audioplayer.data.AudioTrack
import com.example.audioplayer.data.SubtitleTimeline
import com.example.audioplayer.data.TrackNameTranslator
import com.example.audioplayer.ui.rememberTranslatedTrackName
import com.example.audioplayer.ui.sameTrackDisplayName
import com.example.audioplayer.ui.translatedTitleInfo
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun PlayerScreen(
    modifier: Modifier = Modifier,
    track: AudioTrack?,
    showPlayButton: Boolean,
    positionMs: State<Long>,
    durationMs: Long,
    autoNextEnabled: Boolean,
    repeatOneEnabled: Boolean,
    repeatAllEnabled: Boolean,
    shuffleEnabled: Boolean,
    subtitles: SubtitleTimeline,
    subtitleSearchComplete: Boolean,
    message: String?,
    isVideo: Boolean,
    videoPlayer: Player?,
    pipMode: Boolean,
    nameTranslator: TrackNameTranslator,
    translateTrackNames: Boolean,
    pipEnabled: Boolean,
    pipSubtitlesEnabled: Boolean,
    subtitleX: Float,
    subtitleY: Float,
    subtitleFontSize: Float,
    onEnterPip: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onAutoNextChange: (Boolean) -> Unit,
    onRepeatOneChange: (Boolean) -> Unit,
    onRepeatAllChange: (Boolean) -> Unit,
    onShuffleChange: (Boolean) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRewind: () -> Unit,
    onFastForward: () -> Unit,
    onVolume: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onPickSubtitle: () -> Unit,
    onPickArtwork: () -> Unit,
    onOpenFolder: (() -> Unit)?,
    onPipBounds: (android.graphics.Rect) -> Unit,
    onBack: () -> Unit,
    showTopBar: Boolean = true
) {
    val subtitle by remember(subtitles, positionMs) {
        derivedStateOf(structuralEqualityPolicy()) { subtitles.textAt(positionMs.value) }
    }
    val subtitleLoaded = subtitles.hasCues
    val showSeparateFileName = track != null && !sameTrackDisplayName(track.title, track.fileName)
    val trackKey = track?.uri?.toString()
    val displayedTitle = rememberTranslatedTrackName(track?.title.orEmpty(), translateTrackNames && !pipMode, nameTranslator, track?.fileName, targetId = trackKey)
    val displayedFileName = rememberTranslatedTrackName(
        track?.fileName.orEmpty(), translateTrackNames && !pipMode && showSeparateFileName, nameTranslator, track?.title, targetId = trackKey
    )
    val translationInfo = track?.let { translatedTitleInfo(displayedTitle, displayedFileName, it.title, it.fileName) }
    var showNameDetails by remember(track?.uri, pipMode) { mutableStateOf(false) }
    var showSubtitleList by remember(track?.uri, subtitles, pipMode) { mutableStateOf(false) }
    var subtitleNoticeVisible by remember(track?.uri) { mutableStateOf(true) }
    LaunchedEffect(track?.uri, subtitleSearchComplete, subtitleLoaded, message) {
        if (track == null) {
            subtitleNoticeVisible = false
        } else if (!subtitleSearchComplete) {
            subtitleNoticeVisible = true
        } else if (subtitleLoaded) {
            subtitleNoticeVisible = false
        } else {
            subtitleNoticeVisible = true
            delay(5_000L)
            subtitleNoticeVisible = false
        }
    }

    if (pipMode) {
        Box(modifier.fillMaxSize().background(Color.Black)) {
            if (isVideo && videoPlayer != null) VideoContent(videoPlayer, Modifier.fillMaxSize(), subtitleLoaded || !pipSubtitlesEnabled)
            if (pipSubtitlesEnabled) subtitle?.let { PositionedSubtitle(it, subtitleX, subtitleY, subtitleFontSize * (13f / 15f), backgroundAlpha = .72f) }
        }
        return
    }

    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = 18.dp)) {
        if (showTopBar) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "뒤로") }
                Text("지금 재생", fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned {
            val origin = it.positionInWindow()
            val rect = android.graphics.Rect(origin.x.roundToInt(), origin.y.roundToInt(),
                origin.x.roundToInt() + it.size.width, origin.y.roundToInt() + it.size.height)
            onPipBounds(rect)
        }) {
            if (isVideo && videoPlayer != null) {
                VideoContent(videoPlayer, Modifier.fillMaxSize(), subtitleLoaded)
                subtitle?.let { PositionedSubtitle(it, subtitleX, subtitleY, subtitleFontSize, video = true) }
            } else {
                val coverSize = minOf(210.dp, maxHeight * .45f)
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (track != null) TrackThumbnail(track, Modifier.size(coverSize).padding(top = 8.dp), onClick = onPickArtwork)
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        when {
                            track == null -> Text(message ?: "음원을 선택하세요")
                            subtitle != null -> PositionedSubtitle(subtitle.orEmpty(), subtitleX, subtitleY, subtitleFontSize,
                                color = MaterialTheme.colorScheme.onSurface)
                            !subtitleLoaded -> androidx.compose.animation.AnimatedVisibility(
                                visible = subtitleNoticeVisible, enter = fadeIn(tween(250)), exit = fadeOut(tween(900))
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(if (subtitleSearchComplete) message ?: "자막을 찾지 못했습니다." else "자막을 불러오는 중…")
                                    TextButton(onClick = onPickSubtitle) { Text("VTT/TXT 자막 선택") }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.align(Alignment.TopStart)) {
                if (subtitles.hasCues) IconButton(onClick = { showSubtitleList = true }) {
                    Icon(Icons.Default.Menu, "자막 목록", tint = if (isVideo) Color.White else MaterialTheme.colorScheme.onSurface)
                }
            }
            if (pipEnabled && track != null) IconButton(onClick = onEnterPip, modifier = Modifier.align(Alignment.TopEnd)) {
                Icon(Icons.Default.PictureInPictureAlt, "화면 속 화면")
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val titleModifier = Modifier.weight(1f)
            Text(
                if (track != null) displayedTitle.text else "선택된 음원 없음",
                if (track == null) titleModifier else titleModifier.clickable(onClickLabel = "제목·파일명 전체 보기") {
                    showNameDetails = true
                },
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (track != null) IconButton(onClick = onPickSubtitle) { Icon(Icons.Default.ClosedCaption, "자막 파일 선택 또는 변경") }
            if (onOpenFolder != null) OpenFolderButton(onOpenFolder)
            if (track != null) NameDetailsButton("제목·파일명 전체 보기") { showNameDetails = true }
        }
        Text(track?.let { "${it.artist}  •  ${it.album}" } ?: "", Modifier.fillMaxWidth().padding(top = 3.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        if (showSeparateFileName || displayedFileName.manual) {
            Text(displayedFileName.text, Modifier.fillMaxWidth().clickable(onClickLabel = "제목·파일명 전체 보기") {
                showNameDetails = true
            }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        translationInfo?.let {
            Text(it, Modifier.fillMaxWidth().padding(top = 3.dp), fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        message?.takeUnless { it.contains("자막") || track == null }?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        }
        PlaybackProgress(trackKey, positionMs, durationMs, onSeek)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onVolume) { Icon(Icons.Default.VolumeUp, "음량") }
            IconButton(onClick = onPrevious, enabled = track != null) { Icon(Icons.Default.SkipPrevious, "이전") }
            IconButton(onClick = onRewind, enabled = track != null) { Icon(Icons.Default.Replay10, "10초 되감기") }
            IconButton(onClick = onTogglePlay, enabled = track != null, modifier = Modifier.size(58.dp)) {
                Icon(
                    if (showPlayButton) Icons.Default.PlayCircleFilled else Icons.Default.PauseCircleFilled,
                    if (showPlayButton) "재생" else "일시정지",
                    Modifier.size(52.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(onClick = onFastForward, enabled = track != null) { Icon(Icons.Default.Forward10, "10초 앞으로") }
            IconButton(onClick = onNext, enabled = track != null) { Icon(Icons.Default.SkipNext, "다음") }
            IconButton(onClick = onOpenEqualizer, enabled = track != null) { Icon(Icons.Default.Equalizer, "이퀄라이저") }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            ModeText("셔플", shuffleEnabled) { onShuffleChange(!shuffleEnabled) }
            ModeText("자동 다음", autoNextEnabled) { onAutoNextChange(!autoNextEnabled) }
            ModeText("한 곡 반복", repeatOneEnabled) { onRepeatOneChange(!repeatOneEnabled) }
            ModeText("전체 반복", repeatAllEnabled) { onRepeatAllChange(!repeatAllEnabled) }
        }
    }
    if (track != null && showNameDetails) {
        NameDetailsDialog(track.title, nameTranslator, translateTrackNames, { showNameDetails = false },
            track.uri.toString(), track.fileName, onOpenFolder = onOpenFolder)
    }
    if (showSubtitleList) SubtitleListSheet(subtitles, positionMs, onSeek) { showSubtitleList = false }
}

@Composable
private fun PlaybackProgress(trackKey: String?, positionMs: State<Long>, durationMs: Long, onSeek: (Long) -> Unit) {
    var dragPosition by remember(trackKey) { mutableStateOf<Float?>(null) }
    val position = positionMs.value
    val end = durationMs.coerceAtLeast(1L).toFloat()
    Slider(
        value = (dragPosition ?: position.toFloat()).coerceIn(0f, end),
        onValueChange = { dragPosition = it },
        onValueChangeFinished = {
            dragPosition?.let { onSeek(it.toLong()) }
            dragPosition = null
        },
        valueRange = 0f..end,
        enabled = trackKey != null
    )
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime(position), fontSize = 11.sp)
        Text(formatTime(durationMs), fontSize = 11.sp)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun VideoContent(player: Player, modifier: Modifier, hideEmbeddedSubtitles: Boolean = false) {
    AndroidView(
        factory = { context ->
            PlayerView(context).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(AndroidColor.BLACK)
                setKeepContentOnPlayerReset(true)
            }
        },
        modifier = modifier,
        update = { view ->
            if (view.player !== player) view.player = player
            view.subtitleView?.visibility = if (hideEmbeddedSubtitles) android.view.View.GONE else android.view.View.VISIBLE
        }
    )
}

@Composable
private fun PositionedSubtitle(
    text: String,
    x: Float,
    y: Float,
    fontSize: Float,
    backgroundAlpha: Float = 0f,
    color: Color = Color.White,
    video: Boolean = false
) {
    Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.BiasAbsoluteAlignment(
        x.coerceIn(0f, 1f) * 2f - 1f, y.coerceIn(0f, 1f) * 2f - 1f
    )) {
        Text(
            text,
            Modifier.background(Color.Black.copy(alpha = backgroundAlpha)).padding(horizontal = 6.dp, vertical = 3.dp),
            style = androidx.compose.ui.text.TextStyle(shadow = if (video) androidx.compose.ui.graphics.Shadow(
                Color.Black, androidx.compose.ui.geometry.Offset(1f, 1f), 4f) else null),
            color = color,
            fontSize = fontSize.sp,
            lineHeight = (fontSize * 1.2f).sp,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ModeText(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(label, Modifier.clickable(onClick = onClick).padding(horizontal = 5.dp, vertical = 8.dp), fontSize = 11.sp, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
}

internal fun formatTime(ms: Long): String {
    val seconds = ms / 1_000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
