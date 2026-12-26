package com.example.audioplayer.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audioplayer.data.AudioTrack
import com.example.audioplayer.data.FolderSource
import com.example.audioplayer.data.FolderLibraryIndex
import com.example.audioplayer.data.FolderTags
import com.example.audioplayer.data.LibrarySearchResult
import com.example.audioplayer.data.TagMatchMode
import com.example.audioplayer.data.ThumbnailLoader
import com.example.audioplayer.data.TrackNameTranslator
import com.example.audioplayer.data.searchLibrary
import com.example.audioplayer.ui.sameTrackDisplayName
import com.example.audioplayer.ui.openFolderLocation
import com.example.audioplayer.ui.rememberTranslatedTrackName
import com.example.audioplayer.ui.translatedTitleInfo
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Composable
private fun FolderNameLabel(path: String, translate: Boolean, translator: TrackNameTranslator, modifier: Modifier = Modifier) {
    val name = path.trimEnd('/').substringAfterLast('/')
    val displayed = rememberTranslatedTrackName(name, translate, translator, isFolder = true, targetId = path)
    Column(modifier.padding(vertical = 4.dp)) {
        Text(displayed.text, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
        if (displayed.attribution != null) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun FoldersScreen(
    modifier: Modifier = Modifier,
    folderIndex: FolderLibraryIndex,
    selectedFolder: String?,
    listState: LazyListState,
    folderSources: List<FolderSource>,
    folderUris: Map<String, Uri>,
    configuredFolders: List<String>,
    onAddFolder: () -> Unit,
    isScanning: Boolean,
    scanError: String?,
    onScan: () -> Unit,
    onRemoveFolder: (android.net.Uri) -> Unit,
    onSelectFolder: (String?) -> Unit,
    onPlayTrack: (AudioTrack, List<AudioTrack>) -> Unit,
    onSetTrackThumbnails: (List<String>, Uri?) -> Unit,
    favoriteTrackUris: Set<String>,
    recentTrackUris: List<String>,
    folderTags: FolderTags,
    onSaveFolderTags: (FolderTags) -> Unit,
    onToggleFavorite: (String) -> Unit,
    nameTranslator: TrackNameTranslator,
    translateTrackNames: Boolean,
    homeRequest: Int = 0,
    showTopBar: Boolean = true
) {
    var sortMode by rememberSaveable { mutableStateOf("이름순") }
    var sortMenu by remember { mutableStateOf(false) }
    var listMode by rememberSaveable { mutableStateOf("폴더") }
    var listModeMenu by remember { mutableStateOf(false) }
    var sourceDialog by remember { mutableStateOf(false) }
    var detailsTrackUri by remember { mutableStateOf<String?>(null) }
    var detailsFolderPath by remember { mutableStateOf<String?>(null) }
    var tagMenu by remember { mutableStateOf(false) }
    var showTagEditor by remember { mutableStateOf(false) }
    var tagFolder by remember { mutableStateOf<String?>(null) }
    var selectedTags by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.listSaver<List<String>, String>(
        save = { it }, restore = { it.toList() }
    )) { mutableStateOf(emptyList()) }
    var tagMatchMode by rememberSaveable { mutableStateOf(TagMatchMode.AND) }
    var showTagCombination by remember { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchResult by remember { mutableStateOf(LibrarySearchResult()) }
    var searchRunning by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedTrackUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var editingTrackUri by remember { mutableStateOf<String?>(null) }
    var previewThumbnailUri by remember { mutableStateOf<Uri?>(null) }
    var pickerTargets by remember { mutableStateOf<List<String>>(emptyList()) }
    var pickerFromBulkSelection by remember { mutableStateOf(false) }
    var showImageBrowser by remember { mutableStateOf(false) }
    var pickerTreeUri by remember { mutableStateOf<Uri?>(null) }
    var pickerStartUri by remember { mutableStateOf<Uri?>(null) }
    var pickerOriginalStart by remember { mutableStateOf<Uri?>(null) }
    var pickerRoot by remember { mutableStateOf<Uri?>(null) }
    var pickerFolderLabel by remember { mutableStateOf("") }
    var imageChoices by remember { mutableStateOf<List<ThumbnailBrowserEntry>>(emptyList()) }
    var imageSearchQuery by remember { mutableStateOf("") }
    var isLoadingImages by remember { mutableStateOf(false) }
    var imageBrowserError by remember { mutableStateOf<String?>(null) }
    val imageChoicesCache = remember { mutableMapOf<String, List<ThumbnailBrowserEntry>>() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val singleRoot = configuredFolders.singleOrNull()
    val currentPath = selectedFolder ?: singleRoot
    fun openFolderAction(path: String): (() -> Unit)? = folderUris[path]?.let { uri ->
        { openFolderLocation(context, uri) }
    }
    val searchActive = searchOpen && searchQuery.isNotBlank()
    val activeTags = remember(selectedTags, folderTags.names, listMode, searchOpen) {
        if (listMode == "폴더" && !searchOpen) selectedTags.intersect(folderTags.names) else emptySet()
    }
    val translationRevision by nameTranslator.appliedChanges.collectAsState()
    LaunchedEffect(searchActive, searchQuery, folderIndex, nameTranslator, translateTrackNames, translationRevision) {
        searchResult = LibrarySearchResult()
        searchRunning = searchActive
        if (searchActive) {
            delay(180)
            searchResult = searchLibrary(folderIndex, searchQuery, nameTranslator, translateTrackNames)
            searchRunning = false
            if (listState.firstVisibleItemIndex > 0) listState.scrollToItem(0)
        }
    }
    val comparator = remember(sortMode) {
        when (sortMode) {
            "가수순" -> compareBy<AudioTrack> { it.artist.lowercase() }.thenBy { it.title.lowercase() }
            "길이순" -> compareBy<AudioTrack> { it.durationMs }.thenBy { it.title.lowercase() }
            else -> compareBy<AudioTrack> { it.title.lowercase() }
        }
    }
    val childFolders = remember(folderIndex, configuredFolders, currentPath, listMode, activeTags, tagMatchMode, folderTags, searchOpen, searchResult) {
        when {
            searchOpen -> searchResult.folders.sortedBy(String::lowercase)
            activeTags.isNotEmpty() -> folderTags.folders.entries.filter { (path, tags) -> tagMatchMode.matches(activeTags, tags) && folderIndex.trackCount(path) > 0 }
                .map { it.key }.sortedBy(String::lowercase)
            listMode != "폴더" -> emptyList()
            currentPath == null -> configuredFolders.distinct().filter { folderIndex.trackCount(it) > 0 }
                .sortedBy(String::lowercase)
            else -> folderIndex.childNames(currentPath).sortedBy(String::lowercase).map { "${currentPath.trimEnd('/')}/$it" }
        }
    }
    val tracksByUri = folderIndex.tracksByUri
    val visibleTracks = when {
        searchOpen -> remember(searchResult, comparator) { searchResult.tracks.sortedWith(comparator) }
        activeTags.isNotEmpty() -> emptyList()
        listMode == "즐겨찾기" -> remember(folderIndex, favoriteTrackUris, comparator) {
            folderIndex.tracks.filter { it.uri.toString() in favoriteTrackUris }.sortedWith(comparator)
        }
        listMode == "최근 재생" -> remember(folderIndex, recentTrackUris) { recentTrackUris.mapNotNull(tracksByUri::get) }
        else -> remember(folderIndex, currentPath, comparator) {
            folderIndex.tracksByFolder[currentPath].orEmpty().sortedWith(comparator)
        }
    }
    val allVisibleSelected = visibleTracks.isNotEmpty() && visibleTracks.all { it.uri.toString() in selectedTrackUris }

    fun openImageBrowser(targets: List<String>, track: AudioTrack, fromBulk: Boolean) {
        val source = folderSources.firstOrNull { track.folder == it.name || track.folder.startsWith("${it.name}/") }
        val treeUri = source?.uri
        val rootDocumentUri = treeUri?.let(::rootDocument)
        pickerTargets = targets
        pickerFromBulkSelection = fromBulk
        pickerTreeUri = treeUri
        pickerRoot = rootDocumentUri
        pickerStartUri = track.thumbnailPickerStartUri ?: rootDocumentUri
        pickerOriginalStart = pickerStartUri
        val relativeFolder = source?.let { track.folder.removePrefix(it.name).trimStart('/') }.orEmpty()
        pickerFolderLabel = relativeFolder.substringBefore('/').ifBlank { source?.name ?: track.folder }
        imageChoices = emptyList()
        imageSearchQuery = ""
        imageBrowserError = null
        showImageBrowser = true
    }

    fun closeImageBrowser() {
        showImageBrowser = false
        if (!pickerFromBulkSelection) {
            editingTrackUri = null
            previewThumbnailUri = null
        }
        pickerTargets = emptyList()
        pickerFromBulkSelection = false
    }

    LaunchedEffect(showImageBrowser, pickerTreeUri, pickerStartUri) {
        if (!showImageBrowser) return@LaunchedEffect
        val tree = pickerTreeUri
        val start = pickerStartUri
        if (tree == null || start == null) {
            imageBrowserError = "음원 폴더 위치를 확인할 수 없습니다. 폴더를 다시 스캔해 주세요."
            return@LaunchedEffect
        }
        isLoadingImages = true
        imageChoices = emptyList()
        imageBrowserError = null
        try {
            val cacheKey = "$tree|$start"
            imageChoices = imageChoicesCache[cacheKey] ?: loadThumbnailChoices(context, tree, start) { imageBrowserError = it }
                .also { if (imageBrowserError == null) imageChoicesCache[cacheKey] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            imageBrowserError = "이 폴더의 이미지 파일을 읽지 못했습니다."
        } finally {
            isLoadingImages = false
        }
    }

    LaunchedEffect(currentPath, listMode, searchOpen, searchQuery, activeTags, tagMatchMode) {
        selectedTrackUris = emptySet()
        selectionMode = false
        editingTrackUri = null
        previewThumbnailUri = null
        showImageBrowser = false
        detailsTrackUri = null
        detailsFolderPath = null
    }
    var handledHome by rememberSaveable { mutableIntStateOf(homeRequest) }
    LaunchedEffect(homeRequest) {
        if (handledHome != homeRequest) {
            handledHome = homeRequest
            listMode = "폴더"
            searchOpen = false
            searchQuery = ""
            selectedTags = emptyList()
            selectionMode = false
            selectedTrackUris = emptySet()
        }
    }
    BackHandler(enabled = searchOpen || activeTags.isNotEmpty() || listMode != "폴더") {
        when {
            searchOpen -> { searchOpen = false; searchQuery = "" }
            activeTags.isNotEmpty() -> selectedTags = arrayListOf()
            else -> listMode = "폴더"
        }
    }

    BackHandler(enabled = selectionMode && !showImageBrowser) {
        selectionMode = false
        selectedTrackUris = emptySet()
    }
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selectionMode) {
                Text(if (allVisibleSelected) "전체 해제" else "전체 선택", Modifier.clickable(enabled = visibleTracks.isNotEmpty()) {
                    selectedTrackUris = if (allVisibleSelected) emptySet() else visibleTracks.map { it.uri.toString() }.toSet()
                }.padding(end = 16.dp), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                Text("썸네일 (${selectedTrackUris.size})", Modifier.clickable(enabled = selectedTrackUris.isNotEmpty()) {
                    visibleTracks.firstOrNull { it.uri.toString() in selectedTrackUris }?.let { track ->
                        openImageBrowser(selectedTrackUris.toList(), track, true)
                    }
                }.padding(end = 16.dp), color = if (selectedTrackUris.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                Text("완료", Modifier.clickable { selectionMode = false; selectedTrackUris = emptySet() }, fontSize = 13.sp)
            } else {
                Text(if (isScanning) "스캔 중…" else "⟳ 스캔", Modifier.clickable(enabled = !isScanning, onClick = { imageChoicesCache.clear(); onScan() }).padding(end = 14.dp), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                Text("＋ 추가", Modifier.clickable(onClick = onAddFolder).padding(end = 14.dp), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                Text("검색 위치", Modifier.clickable { sourceDialog = true }.padding(end = 14.dp), fontSize = 13.sp)
                Box {
                    Text("정렬 ▾", Modifier.clickable { sortMenu = true }.padding(end = 12.dp), fontSize = 13.sp)
                    DropdownMenu(sortMenu, { sortMenu = false }) {
                        listOf("이름순", "가수순", "길이순").forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { sortMode = option; sortMenu = false }) }
                    }
                }
                Box {
                    Text("보기 ▾", Modifier.clickable { listModeMenu = true }.padding(end = 12.dp), fontSize = 13.sp)
                    DropdownMenu(listModeMenu, { listModeMenu = false }) {
                        listOf("폴더", "즐겨찾기", "최근 재생").forEach { option ->
                            DropdownMenuItem(text = { Text(option) }, onClick = {
                                listMode = option
                                listModeMenu = false
                                selectedTrackUris = emptySet()
                                selectionMode = false
                            })
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text("선택", Modifier.clickable { selectionMode = true }.padding(start = 6.dp), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            }
        }
        if (searchOpen) {
            val searchFocus = remember { FocusRequester() }
            LaunchedEffect(searchFocus) { searchFocus.requestFocus() }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { if (it.length <= 160) searchQuery = it },
                label = { Text("곡 제목·파일명·폴더명 검색") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { IconButton(onClick = { searchOpen = false; searchQuery = "" }) { Icon(Icons.Default.Close, "검색 닫기") } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).focusRequester(searchFocus)
            )
        } else if (!selectionMode) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { searchOpen = true }) { Icon(Icons.Default.Search, null, Modifier.size(18.dp)); Text(" 검색") }
                Box {
                    TextButton(onClick = { tagMenu = true }) {
                        val tagLabel = when (activeTags.size) {
                            0 -> "태그"
                            1 -> "태그 · ${activeTags.first()}"
                            else -> "태그 · ${tagMatchMode.name} ${activeTags.size}개"
                        }
                        Text(tagLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(tagMenu, { tagMenu = false }) {
                        DropdownMenuItem(text = { Text("전체 폴더") }, onClick = { selectedTags = arrayListOf(); listMode = "폴더"; tagMenu = false })
                        DropdownMenuItem(text = { Text("태그 조합") }, enabled = folderTags.names.isNotEmpty(), onClick = {
                            showTagCombination = true
                            tagMenu = false
                        })
                        folderTags.names.sortedBy(String::lowercase).forEach { tag ->
                            DropdownMenuItem(text = { Text(tag) }, onClick = { selectedTags = arrayListOf(tag); listMode = "폴더"; tagMenu = false })
                        }
                        DropdownMenuItem(text = { Text("태그 관리") }, onClick = { tagFolder = null; showTagEditor = true; tagMenu = false })
                    }
                }
            }
        }
        HorizontalDivider(thickness = .5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha=.35f))
        if (scanError != null) {
            Text(scanError, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
        if (listMode == "폴더" && currentPath != null && !searchOpen && activeTags.isEmpty()) {
            val root = configuredFolders.firstOrNull { currentPath == it || currentPath.startsWith("${it.trimEnd('/')}/") }
            val canGoUp = currentPath != root
            Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).clickable(enabled = canGoUp) {
                val parent = currentPath.substringBeforeLast('/', "")
                onSelectFolder(parent.ifBlank { null })
            }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (canGoUp) {
                    Icon(Icons.Default.ArrowBack, "상위 폴더", Modifier.padding(end = 10.dp))
                }
                FolderNameLabel(currentPath, translateTrackNames, nameTranslator, Modifier.weight(1f))
                openFolderAction(currentPath)?.let { OpenFolderButton(it) }
                NameDetailsButton("현재 폴더명 및 태그") { detailsFolderPath = currentPath }
            }
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (configuredFolders.isEmpty()) item { Text("폴더 추가를 눌러 음원을 불러오세요.", Modifier.padding(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (childFolders.isEmpty() && visibleTracks.isEmpty()) item {
                val emptyText = when {
                    searchRunning -> "검색 중…"
                    searchActive -> "검색 결과가 없습니다."
                    searchOpen -> "검색할 이름을 입력하세요."
                    activeTags.isNotEmpty() -> "선택한 태그에 해당하는 폴더가 없습니다."
                    listMode == "즐겨찾기" -> "즐겨찾기에 추가한 음원이 없습니다."
                    listMode == "최근 재생" -> "최근 재생한 음원이 없습니다."
                    else -> "이 폴더에 표시할 항목이 없습니다."
                }
                Text(emptyText, Modifier.padding(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            childFolders.forEach { fullPath ->
                val count = folderIndex.trackCount(fullPath)
                item(key = "folder-$fullPath") {
                    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable {
                        searchOpen = false
                        searchQuery = ""
                        selectedTags = arrayListOf()
                        listMode = "폴더"
                        onSelectFolder(fullPath)
                    }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FolderOpen, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            FolderNameLabel(fullPath, translateTrackNames, nameTranslator)
                            val tags = folderTags.folders[fullPath].orEmpty()
                            if (tags.isNotEmpty()) Text(tags.sortedBy(String::lowercase).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                            if (searchOpen || activeTags.isNotEmpty()) Text(fullPath, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${count}곡", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        NameDetailsButton("폴더명 및 태그") { detailsFolderPath = fullPath }
                    }
                    HorizontalDivider(thickness = .5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha=.3f))
                }
            }
            items(visibleTracks, key = { "track-${it.uri}" }) { track ->
                val trackKey = track.uri.toString()
                val showSeparateFileName = !sameTrackDisplayName(track.title, track.fileName)
                val displayedTitle = rememberTranslatedTrackName(track.title, translateTrackNames, nameTranslator, track.fileName, targetId = trackKey)
                val displayedFileName = rememberTranslatedTrackName(
                    track.fileName, translateTrackNames && showSeparateFileName, nameTranslator, track.title, targetId = trackKey
                )
                val translationInfo = translatedTitleInfo(displayedTitle, displayedFileName, track.title, track.fileName)
                Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).combinedClickable(
                    onClick = {
                        if (selectionMode) selectedTrackUris = if (trackKey in selectedTrackUris) selectedTrackUris - trackKey else selectedTrackUris + trackKey
                        else {
                            val queue = if (listMode == "폴더" && !searchOpen) visibleTracks
                                else folderIndex.tracksByFolder[track.folder].orEmpty().sortedWith(comparator)
                            onPlayTrack(track, queue)
                        }
                    },
                    onLongClick = {
                        selectionMode = true
                        selectedTrackUris = selectedTrackUris + trackKey
                    }
                ).padding(start = 20.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    TrackThumbnail(track, Modifier.size(40.dp), onClick = if (selectionMode) null else {
                        { editingTrackUri = trackKey; previewThumbnailUri = null }
                    }, maxDimension = ThumbnailLoader.LIST_MAX_DIMENSION)
                    Column(Modifier.weight(1f).padding(start = 12.dp, top = 5.dp, bottom = 5.dp)) {
                        Text(displayedTitle.text, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                        val secondary = if (showSeparateFileName || displayedFileName.manual) "${displayedFileName.text} • ${track.artist}" else track.artist
                        Text(secondary, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        translationInfo?.let {
                            Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(formatTrackDuration(track.durationMs), Modifier.padding(end = 8.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (selectionMode) Checkbox(checked = trackKey in selectedTrackUris, onCheckedChange = { checked ->
                        selectedTrackUris = if (checked) selectedTrackUris + trackKey else selectedTrackUris - trackKey
                    }) else {
                        IconButton(onClick = { onToggleFavorite(trackKey) }, modifier = Modifier.size(34.dp)) {
                            val favorite = trackKey in favoriteTrackUris
                            Icon(if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (favorite) "즐겨찾기 해제" else "즐겨찾기", Modifier.size(19.dp), tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(
                            onClick = { detailsTrackUri = trackKey },
                            modifier = Modifier.width(52.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) { Text("전체 이름", fontSize = 11.sp, maxLines = 1) }
                    }
                }
            }
        }
    }
    detailsTrackUri?.let(tracksByUri::get)?.let { track ->
        NameDetailsDialog(track.title, nameTranslator, translateTrackNames, { detailsTrackUri = null },
            track.uri.toString(), track.fileName, onOpenFolder = openFolderAction(track.folder))
    }
    detailsFolderPath?.let { path ->
        NameDetailsDialog(path.trimEnd('/').substringAfterLast('/'), nameTranslator, translateTrackNames, { detailsFolderPath = null }, path, onEditTags = {
            detailsFolderPath = null
            tagFolder = path
            showTagEditor = true
        }, onOpenFolder = openFolderAction(path))
    }
    if (showTagEditor) {
        FolderTagsDialog(folderTags, tagFolder, { showTagEditor = false }, {
            onSaveFolderTags(it)
            showTagEditor = false
        })
    }
    if (showTagCombination) {
        TagCombinationDialog(folderTags.names, selectedTags.toSet(), tagMatchMode, { showTagCombination = false }) { tags, mode ->
            selectedTags = ArrayList(tags)
            tagMatchMode = mode
            listMode = "폴더"
            showTagCombination = false
        }
    }
    if (sourceDialog) AlertDialog(
        onDismissRequest = { sourceDialog = false }, title = { Text("검색 위치") },
        text = { Column {
            if (folderSources.isEmpty()) Text("추가한 폴더가 없습니다.")
            folderSources.forEach { source ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FolderNameLabel(source.name, translateTrackNames, nameTranslator, Modifier.weight(1f))
                    IconButton(onClick = { imageChoicesCache.clear(); onRemoveFolder(source.uri) }) { Icon(Icons.Default.Delete, "검색 위치 제거") }
                }
            }
        } },
        confirmButton = { TextButton(onClick = { sourceDialog = false }) { Text("닫기") } }
    )

    val editingTrack = visibleTracks.firstOrNull { it.uri.toString() == editingTrackUri }
    if (editingTrack != null) AlertDialog(
        onDismissRequest = { editingTrackUri = null; previewThumbnailUri = null },
        title = { Text("썸네일 변경") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TrackThumbnail(
                    editingTrack.copy(thumbnailUri = previewThumbnailUri ?: editingTrack.thumbnailUri, isVideo = false),
                    Modifier.size(176.dp)
                )
                Text(editingTrack.title, Modifier.fillMaxWidth().padding(top = 12.dp), maxLines = 2, fontSize = 14.sp)
                Text("이 음원에 표시할 이미지를 선택하세요.", Modifier.fillMaxWidth().padding(top = 4.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                Button(onClick = {
                    openImageBrowser(listOf(editingTrack.uri.toString()), editingTrack, false)
                }) { Text("이미지 선택") }
                TextButton(onClick = {
                    previewThumbnailUri = null
                    onSetTrackThumbnails(listOf(editingTrack.uri.toString()), null)
                }) { Text("자동 썸네일로 되돌리기") }
                TextButton(onClick = { editingTrackUri = null; previewThumbnailUri = null }) { Text("닫기") }
            }
        }
    )

    val pickerPreviewTrack = visibleTracks.firstOrNull { it.uri.toString() in pickerTargets } ?: visibleTracks.firstOrNull()
    val browsingRoot = pickerStartUri == pickerRoot && pickerRoot != pickerOriginalStart
    if (showImageBrowser) ArtworkDialog(pickerPreviewTrack, if (browsingRoot) "등록 폴더 전체" else pickerFolderLabel, pickerTargets.size,
        imageChoices, imageSearchQuery, { imageSearchQuery = it }, isLoadingImages, imageBrowserError,
        onPick = { uri ->
            onSetTrackThumbnails(pickerTargets, uri)
            if (pickerFromBulkSelection) {
                selectionMode = false
                selectedTrackUris = emptySet()
            } else previewThumbnailUri = uri
            showImageBrowser = false
            pickerTargets = emptyList()
            pickerFromBulkSelection = false
        }, onDismiss = ::closeImageBrowser,
        scopeAction = if (pickerRoot != null && pickerRoot != pickerOriginalStart) ({
            pickerStartUri = if (browsingRoot) pickerOriginalStart else pickerRoot
        }) else null, browsingRoot = browsingRoot)
}

@Composable
internal fun PlayingArtworkPicker(track: AudioTrack, apply: (Uri?) -> Unit, dismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var query by remember { mutableStateOf("") }
    var choices by remember { mutableStateOf<List<ThumbnailBrowserEntry>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val root = remember(track.uri) { rootDocument(track.uri) }
    val initial = track.thumbnailPickerStartUri ?: root
    var browsingRoot by remember(track.uri) { mutableStateOf(false) }
    LaunchedEffect(track.uri, initial, browsingRoot) {
        choices = emptyList()
        error = null
        loading = true
        try {
            val start = requireNotNull(if (browsingRoot) root else initial)
            choices = loadThumbnailChoices(context, track.uri, start) { error = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { error = "이미지 목록을 읽지 못했습니다." }
        finally { loading = false }
    }
    val label = if (browsingRoot) "등록 폴더 전체" else track.folder.substringAfterLast('/')
    ArtworkDialog(track, label, 1, choices, query, { query = it }, loading,
        error, { apply(it) }, dismiss, { apply(null) },
        scopeAction = if (root != null && initial != root) ({ browsingRoot = !browsingRoot }) else null,
        browsingRoot = browsingRoot)
}

@Composable
private fun ArtworkDialog(pickerPreviewTrack: AudioTrack?, pickerFolderLabel: String, count: Int,
    imageChoices: List<ThumbnailBrowserEntry>, imageSearchQuery: String, onSearch: (String) -> Unit,
    isLoadingImages: Boolean, imageBrowserError: String?, onPick: (Uri) -> Unit, onDismiss: () -> Unit,
    onReset: (() -> Unit)? = null,
    scopeAction: (() -> Unit)? = null,
    browsingRoot: Boolean = false
) {
    val filteredImageChoices = remember(imageChoices, imageSearchQuery) {
        if (imageSearchQuery.isBlank()) imageChoices
        else imageChoices.filter { "${it.name} ${it.folder}".contains(imageSearchQuery, ignoreCase = true) }
    }
    Dialog(
        onDismissRequest = { onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(.94f).fillMaxHeight(.84f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("썸네일 선택", style = MaterialTheme.typography.titleLarge)
                        Text("$pickerFolderLabel · ${count}개 음원", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { onDismiss() }) { Icon(Icons.Default.Close, contentDescription = "닫기") }
                }
                OutlinedTextField(
                    value = imageSearchQuery,
                    onValueChange = { onSearch(it) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp),
                    singleLine = true,
                    placeholder = { Text("이미지 이름 또는 폴더 검색") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (imageSearchQuery.isNotEmpty()) ({
                        IconButton(onClick = { onSearch("") }) { Icon(Icons.Default.Close, contentDescription = "검색 지우기") }
                    }) else null
                )
                if (scopeAction != null) TextButton(onClick = scopeAction) {
                    Text(if (browsingRoot) "음원 쪽 폴더 이미지" else "등록 폴더의 모든 이미지")
                }
                if (imageBrowserError != null && imageChoices.isNotEmpty()) Text(imageBrowserError, color = MaterialTheme.colorScheme.error)
                when {
                    isLoadingImages -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    imageBrowserError != null && imageChoices.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(imageBrowserError, color = MaterialTheme.colorScheme.error)
                    }
                    imageChoices.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("이 폴더에서 이미지를 찾지 못했어요.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    filteredImageChoices.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("검색 결과가 없어요.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    pickerPreviewTrack == null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("음원 정보를 찾을 수 없습니다.")
                    }
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 96.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filteredImageChoices, key = { it.uri.toString() }) { choice ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f))
                                    .clickable {
                                        onPick(choice.uri)
                                    }
                                    .padding(7.dp)
                            ) {
                                TrackThumbnail(
                                    pickerPreviewTrack.copy(uri = choice.uri, title = choice.name, isVideo = false, thumbnailUri = choice.uri),
                                    Modifier.fillMaxWidth().aspectRatio(1f),
                                    imageOnly = true,
                                    maxDimension = 512
                                )
                                Text(choice.name, Modifier.fillMaxWidth().padding(top = 7.dp), maxLines = 2, fontSize = 12.sp)
                                if (choice.folder.isNotBlank()) Text(choice.folder, Modifier.fillMaxWidth(), maxLines = 1, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (onReset != null) TextButton(onClick = onReset) { Text("자동 썸네일로 되돌리기") }
                Text("이미지를 누르면 선택한 음원에 적용됩니다.", Modifier.fillMaxWidth().padding(top = 8.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private data class ThumbnailBrowserEntry(val name: String, val folder: String, val uri: Uri)

private fun rootDocument(tree: Uri): Uri? = runCatching {
    DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
}.getOrNull()

private suspend fun loadThumbnailChoices(context: Context, treeUri: Uri, startUri: Uri, onPartial: (String) -> Unit): List<ThumbnailBrowserEntry> =
    withContext(Dispatchers.IO) {
        val coroutineContext = currentCoroutineContext()
        val choices = mutableListOf<ThumbnailBrowserEntry>()
        val visited = mutableSetOf<String>()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "avif", "heic", "heif", "bmp", "gif", "tif", "tiff", "jfif")

        val failed = mutableListOf<String>()
        fun walk(documentId: String, path: String) {
            coroutineContext.ensureActive()
            if (!visited.add(documentId)) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
            try {
                requireNotNull(context.contentResolver.query(childrenUri, projection, null, null, null)).use { cursor ->
                    check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
                    val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (cursor.moveToNext()) {
                        coroutineContext.ensureActive()
                        val childId = cursor.getString(idColumn)
                        val name = cursor.getString(nameColumn) ?: continue
                        val mime = cursor.getString(mimeColumn).orEmpty()
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            walk(childId, listOf(path, name).filter(String::isNotBlank).joinToString("/"))
                        } else if (mime.startsWith("image/", ignoreCase = true) || name.substringAfterLast('.', "").lowercase() in imageExtensions) {
                            choices += ThumbnailBrowserEntry(name, path, DocumentsContract.buildDocumentUriUsingTree(treeUri, childId))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed += path.ifEmpty { "선택한 폴더" }
            }
        }

        walk(DocumentsContract.getDocumentId(startUri), "")
        if (failed.isNotEmpty()) withContext(Dispatchers.Main) { onPartial("읽지 못한 폴더: " + failed.take(3).joinToString(", ")) }
        choices.sortedWith(compareBy<ThumbnailBrowserEntry> { it.folder.lowercase() }.thenBy { it.name.lowercase() })
    }

private fun formatTrackDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "--:--"
    val totalSeconds = durationMs / 1_000L
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3_600
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%d:%02d".format(totalSeconds / 60, seconds)
}
