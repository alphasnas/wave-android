package com.example.audioplayer.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audioplayer.data.AudioTrack
import com.example.audioplayer.data.FolderSource
import com.example.audioplayer.data.FolderTags
import com.example.audioplayer.data.FolderLibraryIndex
import com.example.audioplayer.data.TrackNameTranslator
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(
    modifier: Modifier = Modifier,
    tracks: List<AudioTrack>,
    selectedFolder: String?,
    folderSources: List<FolderSource>,
    folderUris: Map<String, android.net.Uri>,
    configuredFolders: List<String>,
    onAddFolder: () -> Unit,
    onRemoveFolder: (android.net.Uri) -> Unit,
    isScanning: Boolean,
    scanError: String?,
    onScan: () -> Unit,
    onSelectFolder: (String?) -> Unit,
    resumePosition: (AudioTrack) -> Long?,
    onPlayTrack: (AudioTrack, List<AudioTrack>, Long) -> Unit,
    onSetTrackThumbnails: (List<String>, android.net.Uri?) -> Unit,
    favoriteTrackUris: Set<String>,
    recentTrackUris: List<String>,
    folderTags: FolderTags,
    onSaveFolderTags: (FolderTags) -> Unit,
    onToggleFavorite: (String) -> Unit,
    nameTranslator: TrackNameTranslator,
    translateTrackNames: Boolean,
    notificationOpenRequest: Int = 0,
    onConsumeNotification: () -> Unit = {},
    onOpenSettings: () -> Unit,
    nowPlayingContent: @Composable () -> Unit,
    pipMode: Boolean = false
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var resumeRequest by remember { mutableStateOf<ResumeRequest?>(null) }
    LaunchedEffect(notificationOpenRequest) {
        if (notificationOpenRequest > 0) {
            resumeRequest = null
            selectedTab = 1
            onConsumeNotification()
        }
    }
    val folderState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var homeRequest by rememberSaveable { mutableIntStateOf(0) }
    val folderListState = rememberLazyListState()
    val folderIndex = remember(tracks) { FolderLibraryIndex(tracks) }
    val coroutineScope = rememberCoroutineScope()
    val singleRoot = configuredFolders.singleOrNull()
    val nestedFolderOpen = selectedFolder != null && selectedFolder != singleRoot
    fun startPlayback(track: AudioTrack, queue: List<AudioTrack>, positionMs: Long) {
        resumeRequest = null
        selectedTab = 1
        onPlayTrack(track, queue, positionMs)
    }
    BackHandler(enabled = selectedTab == 1 || nestedFolderOpen) {
        if (selectedTab == 1) selectedTab = 0
        else {
            val root = configuredFolders.firstOrNull { selectedFolder == it || selectedFolder?.startsWith("${it.trimEnd('/')}/") == true }
            val parent = selectedFolder?.substringBeforeLast('/', "")
            onSelectFolder(if (selectedFolder != root && !parent.isNullOrBlank()) parent else null)
        }
    }
    Column(modifier.fillMaxSize()) {
        if (selectedTab == 0 && !pipMode) folderState.SaveableStateProvider("folders") {
            FoldersScreen(
                modifier = Modifier.weight(1f), folderIndex = folderIndex, selectedFolder = selectedFolder,
                listState = folderListState,
                folderSources = folderSources, folderUris = folderUris, configuredFolders = configuredFolders,
                isScanning = isScanning, scanError = scanError, onScan = onScan,
                onAddFolder = onAddFolder, onRemoveFolder = onRemoveFolder,
                onSelectFolder = onSelectFolder,
                onPlayTrack = { track, queue ->
                    val position = resumePosition(track)
                    if (position == null) startPlayback(track, queue, 0L)
                    else resumeRequest = ResumeRequest(track, queue, position)
                },
                onSetTrackThumbnails = onSetTrackThumbnails,
                favoriteTrackUris = favoriteTrackUris,
                recentTrackUris = recentTrackUris,
                folderTags = folderTags,
                onSaveFolderTags = onSaveFolderTags,
                onToggleFavorite = onToggleFavorite,
                nameTranslator = nameTranslator,
                translateTrackNames = translateTrackNames,
                homeRequest = homeRequest,
                showTopBar = false
            )
        } else Box(Modifier.weight(1f).fillMaxWidth()) { nowPlayingContent() }
        if (!pipMode) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = .35f)))
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                BottomTab("폴더", Icons.Default.FolderOpen, selectedTab == 0, Modifier.weight(1f)) {
                    if (selectedTab == 0) {
                        homeRequest++
                        onSelectFolder(null)
                        coroutineScope.launch { folderListState.animateScrollToItem(0) }
                    }
                    selectedTab = 0
                }
                BottomTab("지금 재생", Icons.Default.MusicNote, selectedTab == 1, Modifier.weight(1f)) { selectedTab = 1 }
                IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, "설정") }
            }
        }
    }
    if (!pipMode) resumeRequest?.let { request ->
        AlertDialog(
            onDismissRequest = { resumeRequest = null },
            title = { Text("어디서 재생할까요?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(request.track.title)
                    Text("마지막 위치 ${formatTime(request.positionMs)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = { startPlayback(request.track, request.queue, request.positionMs) }) { Text("이어 듣기") }
            },
            dismissButton = {
                TextButton(onClick = { startPlayback(request.track, request.queue, 0L) }) { Text("처음부터") }
            }
        )
    }
}

private data class ResumeRequest(val track: AudioTrack, val queue: List<AudioTrack>, val positionMs: Long)

@Composable
private fun BottomTab(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.fillMaxHeight().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(21.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, fontSize = 11.sp, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
