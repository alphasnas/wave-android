package com.example.audioplayer.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.audioplayer.data.WaveBackup
import com.example.audioplayer.data.WaveBackupStore
import com.example.audioplayer.data.WaveRestoreResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
internal fun SettingsBackupControls(onRestore: (WaveBackup) -> WaveRestoreResult) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { WaveBackupStore(context) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<WaveBackup?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            status = null
            try {
                store.export(uri)
                status = "Wave 백업을 저장했습니다."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "백업 파일을 저장하지 못했습니다."
            } finally {
                busy = false
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            status = null
            try {
                pending = store.read(uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "읽을 수 있는 Wave 백업 파일을 선택하세요."
            } finally {
                busy = false
            }
        }
    }

    Text("백업·복원", style = MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(enabled = !busy, onClick = { export.launch("Wave-설정-${LocalDate.now()}.json") }) { Text("백업 저장") }
        FilledTonalButton(enabled = !busy, onClick = { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("백업 열기") }
    }
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

    pending?.let { backup ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("이 백업을 복원할까요?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("폴더 ${backup.sources.size}개 · 태그 ${backup.tags.names.size}개 · 즐겨찾기 ${backup.favorites.size}개")
                    Text("저장한 이름 ${backup.names.size}개 · 수동 썸네일 ${backup.artwork.size}개")
                    if (backup.resumePositions.isNotEmpty()) Text("이어 듣기 위치 ${backup.resumePositions.size}개")
                    Text("백업의 설정 값을 적용하고, 기존 태그·즐겨찾기와 합칩니다. 같은 항목의 이름과 썸네일에는 백업의 값을 적용합니다.")
                    Text("새 기기에서는 폴더를 다시 등록하세요. 같은 폴더명과 하위 경로의 파일은 다시 연결됩니다.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    status = try {
                        val result = onRestore(backup)
                        if (result.foldersToReconnect.isEmpty()) "설정을 복원했습니다."
                        else "설정을 복원했습니다. 다시 연결할 폴더 ${result.foldersToReconnect.joinToString(", ")}"
                    } catch (_: Exception) {
                        "설정을 복원하지 못했습니다."
                    }
                    pending = null
                }) { Text("복원") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("취소") } }
        )
    }
}
