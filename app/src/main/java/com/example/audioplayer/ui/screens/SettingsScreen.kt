package com.example.audioplayer.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audioplayer.data.DirectModelPhase
import com.example.audioplayer.data.DirectModelState
import com.example.audioplayer.data.DirectTrackTranslation
import com.example.audioplayer.data.PhoneTranslationStatus
import com.example.audioplayer.data.WaveBackup
import com.example.audioplayer.data.WaveRestoreResult
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    translateTrackNames: Boolean,
    onTranslateTrackNamesChange: (Boolean) -> Unit,
    phoneAiEnabled: Boolean,
    phoneStatus: PhoneTranslationStatus,
    directModel: DirectModelState,
    onPhoneAiChange: (Boolean) -> Unit,
    onPreparePhoneAi: () -> Unit,
    onDownloadDirectModel: () -> Unit,
    onCancelDirectModel: () -> Unit,
    onPhoneAiSample: suspend () -> String?,
    pipEnabled: Boolean,
    onPipEnabledChange: (Boolean) -> Unit,
    pipSubtitlesEnabled: Boolean,
    onPipSubtitlesChange: (Boolean) -> Unit,
    rescanOnStartEnabled: Boolean,
    onRescanOnStartChange: (Boolean) -> Unit,
    notificationProgressEnabled: Boolean,
    onNotificationProgressChange: (Boolean) -> Unit,
    notificationArtworkEnabled: Boolean,
    onNotificationArtworkChange: (Boolean) -> Unit,
    subtitleX: Float,
    subtitleY: Float,
    subtitleFontSize: Float,
    onSubtitlePositionChange: (Float, Float) -> Unit,
    onSubtitleFontSizeChange: (Float) -> Unit,
    onRestoreBackup: (WaveBackup) -> WaveRestoreResult
) {
    val uriHandler = LocalUriHandler.current
    Scaffold(modifier = modifier, topBar = {
        TopAppBar(title = { Text("설정") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "라이브러리로 돌아가기") }
        })
    }) { inner ->
        Column(
            Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("음원 표시", style = MaterialTheme.typography.titleMedium)
            SettingToggle(
                "이름 자동 번역",
                "곡 제목, 파일명, 폴더명을 휴대폰에서 무료로 번역합니다.",
                translateTrackNames,
                onTranslateTrackNamesChange
            )
            val phoneAiActive = translateTrackNames && phoneAiEnabled
            SettingToggle(
                "휴대폰 AI 번역",
                "Wave 번역 전용 모델이나 Gemini Nano를 사용합니다.",
                phoneAiActive,
                { enabled ->
                    if (enabled && !translateTrackNames) onTranslateTrackNamesChange(true)
                    onPhoneAiChange(enabled)
                }
            )
            val enablePhoneAi = {
                if (!phoneAiActive) {
                    if (!translateTrackNames) onTranslateTrackNamesChange(true)
                    onPhoneAiChange(true)
                }
            }
            DirectModelControls(
                state = directModel,
                onDownload = {
                    enablePhoneAi()
                    onDownloadDirectModel()
                },
                onCancel = onCancelDirectModel
            )
            if (directModel.phase == DirectModelPhase.READY) {
                if (phoneAiActive) PhoneTranslationSample(onPhoneAiSample)
            } else if (!directModel.inProgress) {
                PhoneTranslationControls(
                    active = phoneAiActive,
                    status = phoneStatus,
                    onPrepare = {
                        enablePhoneAi()
                        onPreparePhoneAi()
                    },
                    onOpenAicore = {
                        runCatching { uriHandler.openUri("https://play.google.com/store/apps/details?id=com.google.android.aicore") }
                    },
                    translateSample = onPhoneAiSample
                )
            }
            val aiModelReady = phoneStatus == PhoneTranslationStatus.READY || directModel.phase == DirectModelPhase.READY
            if (translateTrackNames && (!phoneAiEnabled || !aiModelReady)) {
                Text("기본 번역 모델은 처음에 Wi-Fi로 받습니다.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { runCatching { uriHandler.openUri("https://translate.google.com") } }) {
                    Text("Google 번역 정보")
                }
            }

            HorizontalDivider()
            Text("자막", style = MaterialTheme.typography.titleMedium)
            Text("16:9 화면 전체에서 자막 위치를 조절하세요. 자막 끝이 화면 벽에 가까워지면 맞춰집니다.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SubtitlePositionPreview(subtitleX, subtitleY, subtitleFontSize, onSubtitlePositionChange)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("자막 크기")
                Text("${subtitleFontSize.toInt()} sp", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Slider(
                value = subtitleFontSize,
                onValueChange = onSubtitleFontSizeChange,
                valueRange = 12f..36f,
                steps = 23
            )

            Text("화면 속 화면", style = MaterialTheme.typography.titleMedium)
            SettingToggle("PiP 기능 사용", "끄면 PiP 버튼과 홈 화면 자동 전환을 모두 끕니다.", pipEnabled, onPipEnabledChange)
            SettingToggle("PiP에서 자막 표시", "화면 속 화면에 현재 자막을 표시합니다.", pipSubtitlesEnabled, onPipSubtitlesChange)

            HorizontalDivider()
            Text("라이브러리", style = MaterialTheme.typography.titleMedium)
            SettingToggle("앱을 열 때 폴더 다시 스캔", "끄면 폴더 탭에서 직접 스캔하세요.", rescanOnStartEnabled, onRescanOnStartChange)

            HorizontalDivider()
            Text("재생 알림", style = MaterialTheme.typography.titleMedium)
            SettingToggle("알림에 재생 바 표시", "재생 알림에서 현재 위치를 표시합니다.", notificationProgressEnabled, onNotificationProgressChange)
            SettingToggle("알림에 썸네일 표시", "음원 앨범 이미지 또는 영상 장면을 표시합니다.", notificationArtworkEnabled, onNotificationArtworkChange)

            HorizontalDivider()
            SettingsBackupControls(onRestoreBackup)
            HorizontalDivider()
            Text("Wave 0.1.15", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DirectModelControls(state: DirectModelState, onDownload: () -> Unit, onCancel: () -> Unit) {
    when (state.phase) {
        DirectModelPhase.MISSING, DirectModelPhase.FAILED -> {
            Text(
                state.error ?: "번역 전용 모델을 Wi-Fi로 한 번 받으면 인터넷 없이 사용할 수 있습니다. 여유 공간 4GB가 필요합니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FilledTonalButton(onClick = onDownload) { Text("Wave 번역 모델 다운로드 (1.83GB)") }
        }
        DirectModelPhase.DOWNLOADING, DirectModelPhase.WAITING_FOR_WIFI -> {
            val progress = (state.downloadedBytes.toDouble() / DirectTrackTranslation.MODEL_BYTES).coerceIn(0.0, 1.0)
            val label = if (state.phase == DirectModelPhase.WAITING_FOR_WIFI) "Wi-Fi 연결 대기 중" else "Wave 모델 다운로드 중"
            Text("$label · ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = onCancel) { Text("다운로드 취소") }
        }
        DirectModelPhase.VERIFYING -> Text("다운로드한 Wave 모델 확인 중…", style = MaterialTheme.typography.bodySmall)
        DirectModelPhase.READY -> Text("Wave 오프라인 번역 모델 준비됨 · Hy-MT3", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PhoneTranslationControls(
    active: Boolean,
    status: PhoneTranslationStatus,
    onPrepare: () -> Unit,
    onOpenAicore: () -> Unit,
    translateSample: suspend () -> String?
) {
    val statusLabel = if (!active) "모델을 확인하면 휴대폰 AI 번역이 켜집니다." else when (status) {
        PhoneTranslationStatus.CHECKING -> "AI 모델 확인 중 · 기본 번역 사용 중"
        PhoneTranslationStatus.DOWNLOADABLE -> "AI 모델을 다운로드할 수 있습니다."
        PhoneTranslationStatus.DOWNLOADING -> "AI 모델 다운로드 중 · 기본 번역 사용 중"
        PhoneTranslationStatus.READY -> "AI 모델 준비됨 · 이미 다운로드되어 있습니다."
        PhoneTranslationStatus.UNAVAILABLE -> "기기가 아직 AI 모델을 제공하지 않습니다. Android AICore 업데이트를 확인해 주세요."
        PhoneTranslationStatus.CHECK_FAILED -> "AI 모델 상태를 확인하지 못했습니다. 다시 확인해 주세요."
        PhoneTranslationStatus.DOWNLOAD_FAILED -> "AI 모델을 받지 못했습니다. 네트워크를 확인하고 다시 시도해 주세요."
        PhoneTranslationStatus.AICORE_MISSING -> "Android AICore를 찾지 못했습니다. Play 스토어에서 확인해 주세요."
        PhoneTranslationStatus.AICORE_DISABLED -> "휴대폰의 앱 설정에서 Android AICore를 사용 설정해 주세요."
        PhoneTranslationStatus.AICORE_UPDATE_REQUIRED -> "Android AICore를 업데이트해 주세요."
        PhoneTranslationStatus.SYSTEM_UPDATE_REQUIRED -> "휴대폰 소프트웨어를 업데이트하고 다시 확인해 주세요."
        PhoneTranslationStatus.STORAGE_LOW -> "휴대폰 저장 공간을 확보하고 다시 다운로드해 주세요."
    }
    Text(statusLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val busy = active && (status == PhoneTranslationStatus.CHECKING || status == PhoneTranslationStatus.DOWNLOADING)
    FilledTonalButton(enabled = !busy, onClick = onPrepare) { Text("AI 모델 확인·다운로드") }
    if (active && (status == PhoneTranslationStatus.UNAVAILABLE ||
            status == PhoneTranslationStatus.AICORE_MISSING ||
            status == PhoneTranslationStatus.AICORE_UPDATE_REQUIRED ||
            status == PhoneTranslationStatus.CHECK_FAILED)
    ) {
        TextButton(onClick = onOpenAicore) { Text("Play 스토어에서 Android AICore 확인") }
    }
    if (active && status == PhoneTranslationStatus.READY) PhoneTranslationSample(translateSample)
}

@Composable
private fun PhoneTranslationSample(translateSample: suspend () -> String?) {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    TextButton(enabled = !working, onClick = {
        working = true
        scope.launch {
            try {
                result = translateSample() ?: "지금은 번역할 수 없습니다. 잠시 후 다시 확인하세요."
            } finally {
                working = false
            }
        }
    }) { Text(if (working) "번역 중…" else "예문 번역 확인") }
    result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun SubtitlePositionPreview(x: Float, y: Float, fontSize: Float, onPositionChange: (Float, Float) -> Unit) {
    val latestX = rememberUpdatedState(x)
    val latestY = rememberUpdatedState(y)
    val latestOnPositionChange = rememberUpdatedState(onPositionChange)
    var subtitleWidthPx by remember(fontSize) { mutableFloatStateOf(0f) }
    var subtitleHeightPx by remember(fontSize) { mutableFloatStateOf(0f) }
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val density = LocalDensity.current
        val subtitleHeight = subtitleHeightPx.coerceAtLeast(1f)
        val verticalTravel = (heightPx - subtitleHeight).coerceAtLeast(1f)
        val centerY = subtitleHeight / 2f + y.coerceIn(0f, 1f) * verticalTravel
        val horizontalTravel = (widthPx - subtitleWidthPx).coerceAtLeast(1f)
        val centerX = subtitleWidthPx / 2f + x.coerceIn(0f, 1f) * horizontalTravel
        val snapDistancePx = with(density) { 2.dp.toPx() }
        Canvas(Modifier.fillMaxSize()) {
            val guideColor = Color(0xFF8AD8FF).copy(alpha = .55f)
            if (x == .5f) drawLine(guideColor, Offset(size.width / 2f, 0f), Offset(size.width / 2f, size.height), 1.dp.toPx())
            if (x == 0f) drawLine(guideColor, Offset(0f, 0f), Offset(0f, size.height), 1.dp.toPx())
            if (x == 1f) drawLine(guideColor, Offset(size.width, 0f), Offset(size.width, size.height), 1.dp.toPx())
            if (y == .5f) drawLine(guideColor, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), 1.dp.toPx())
            if (y == 0f) drawLine(guideColor, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
            if (y == 1f) drawLine(guideColor, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        }
        Text(
            "Wave 자막 미리보기",
            modifier = Modifier
                .onGloballyPositioned { subtitleHeightPx = it.size.height.toFloat(); subtitleWidthPx = it.size.width.toFloat() }
                .offset { IntOffset((centerX - widthPx / 2f).roundToInt(), (centerY - heightPx / 2f).roundToInt()) }
                .background(Color.Black.copy(alpha = .72f), RoundedCornerShape(6.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .pointerInput(widthPx, heightPx, subtitleHeight) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val currentCenterX = subtitleWidthPx / 2f + latestX.value * horizontalTravel
                        val nextX = ((currentCenterX + dragAmount.x - subtitleWidthPx / 2f) / horizontalTravel).coerceIn(0f, 1f)
                        val nextY = ((latestY.value * verticalTravel + dragAmount.y) / verticalTravel).coerceIn(0f, 1f)
                        val snapX = (snapDistancePx / horizontalTravel).coerceAtMost(.12f)
                        val snapY = (snapDistancePx / verticalTravel).coerceAtMost(.12f)
                        latestOnPositionChange.value(
                            when {
                                abs(nextX - .5f) <= snapX -> .5f
                                nextX <= snapX -> 0f
                                nextX >= 1f - snapX -> 1f
                                else -> nextX
                            },
                            when {
                                abs(nextY - .5f) <= snapY -> .5f
                                nextY <= snapY -> 0f
                                nextY >= 1f - snapY -> 1f
                                else -> nextY
                            }
                        )
                    }
                },
            color = Color.White,
            fontSize = fontSize.sp,
            textAlign = TextAlign.Center,
            maxLines = 2
        )
    }
}

@Composable
private fun SettingToggle(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
