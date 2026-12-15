package com.example.audioplayer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.audioplayer.data.AlternativeTranslation
import com.example.audioplayer.data.TrackNameTranslator
import com.example.audioplayer.ui.rememberTranslatedTrackName
import kotlinx.coroutines.launch

@Composable
internal fun NameDetailsButton(label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(Icons.Default.Info, label, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun NameDetailsDialog(
    originalName: String,
    translator: TrackNameTranslator,
    translationEnabled: Boolean,
    onDismiss: () -> Unit,
    targetId: String,
    fileName: String? = null,
    onEditTags: (() -> Unit)? = null,
    onOpenFolder: (() -> Unit)? = null
) {
    val isFolder = fileName == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isFolder) "폴더명 전체 보기" else "제목·파일명 전체 보기") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val label = when {
                    isFolder -> "폴더명"
                    fileName == originalName -> "곡 제목·파일명"
                    else -> "곡 제목"
                }
                NameTranslationDetails(label, originalName, fileName, isFolder, translator, translationEnabled, targetId)
                if (onEditTags != null) TextButton(onClick = onEditTags) { Text("태그 편집") }
                if (fileName != null && fileName != originalName) {
                    HorizontalDivider()
                    NameTranslationDetails("파일명", fileName, originalName, false, translator, translationEnabled, targetId)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
        dismissButton = onOpenFolder?.let { open ->
            { TextButton(onClick = { onDismiss(); open() }) { Text("폴더로 이동") } }
        }
    )
}

@Composable
internal fun OpenFolderButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(Icons.Default.FolderOpen, "폴더로 이동") }
}

@Composable
private fun NameTranslationDetails(
    label: String,
    original: String,
    relatedName: String?,
    isFolder: Boolean,
    translator: TrackNameTranslator,
    translationEnabled: Boolean,
    targetId: String
) {
    val displayed = rememberTranslatedTrackName(original, translationEnabled, translator, relatedName, isFolder, targetId)
    val latestDisplayed by rememberUpdatedState(displayed)
    val scope = rememberCoroutineScope()
    var busy by remember(original, relatedName, translator) { mutableStateOf(false) }
    var candidate by remember(original, relatedName, translator) { mutableStateOf<AlternativeTranslation?>(null) }
    var status by remember(original, relatedName, translator) { mutableStateOf<String?>(null) }
    var edit by remember(original, relatedName, translator) { mutableStateOf<String?>(null) }
    val revision by translator.appliedChanges.collectAsState()
    val hasOverride = remember(original, relatedName, isFolder, translator, revision, targetId) {
        translator.hasOverride(original, relatedName, isFolder, targetId)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        SelectionContainer {
            Text(displayed.text.ifBlank { "이름 없음" }, modifier = Modifier.fillMaxWidth())
        }
        displayed.attribution?.let { source ->
            Text("원문 · $source", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SelectionContainer {
                Text(original, modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val draft = edit
        if (draft != null) {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.length <= 512 && it.none(Char::isISOControl)) edit = it },
                label = { Text("표시 이름") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Row {
                TextButton(enabled = draft.isNotBlank(), onClick = {
                    translator.saveManualName(original, relatedName, isFolder, draft, targetId)
                    edit = null
                    candidate = null
                    status = "표시 이름을 저장했습니다."
                }) { Text("저장") }
                TextButton(onClick = { edit = null }) { Text("취소") }
            }
        } else {
            Row {
                TextButton(enabled = !busy, onClick = {
                    edit = translator.editBody(original, displayed.text, isFolder)
                    status = null
                }) { Text("직접 수정") }
                if (hasOverride) TextButton(enabled = !busy, onClick = {
                    translator.resetName(original, relatedName, isFolder, targetId)
                    candidate = null
                    status = "기본 표시로 되돌렸습니다."
                }) { Text("되돌리기") }
            }
        }
        if (draft == null && translationEnabled && translator.canRetranslate(original, isFolder)) {
            TextButton(enabled = !busy, onClick = {
                busy = true
                status = null
                scope.launch {
                    try {
                        val current = candidate?.result ?: latestDisplayed
                        val alternative = translator.retranslateName(original, relatedName, isFolder, current.text, targetId)
                        status = when {
                            alternative == null -> "재번역 결과를 받지 못했습니다."
                            alternative.result.text == (candidate?.result ?: latestDisplayed).text -> "재번역 결과가 같아요."
                            else -> null
                        }
                        if (status == null) candidate = alternative
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "재번역 중…" else "$label 재번역") }
        }
        candidate?.takeIf { draft == null }?.let { alternative ->
            val source = alternative.result.attribution?.let { " · $it" }.orEmpty()
            Text("재번역 결과$source", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            SelectionContainer {
                Text(alternative.result.text, modifier = Modifier.fillMaxWidth())
            }
            TextButton(enabled = !busy, onClick = {
                translator.applyAlternative(alternative)
                candidate = null
                status = "번역을 적용했습니다."
            }) { Text("이 번역 적용") }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
