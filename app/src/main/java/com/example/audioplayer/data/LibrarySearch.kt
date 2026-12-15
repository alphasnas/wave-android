package com.example.audioplayer.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class LibrarySearchResult(val folders: List<String> = emptyList(), val tracks: List<AudioTrack> = emptyList())

internal suspend fun searchLibrary(
    index: FolderLibraryIndex,
    query: String,
    translator: TrackNameTranslator,
    automatic: Boolean
): LibrarySearchResult = withContext(Dispatchers.Default) {
    val terms = query.trim().split(Regex("\\s+")).filter(String::isNotBlank)
    if (terms.isEmpty()) return@withContext LibrarySearchResult()
    fun matches(name: String?): Boolean = name != null && terms.all { name.replace('_', ' ').contains(it, ignoreCase = true) }
    val job = currentCoroutineContext()
    val folders = index.folderPaths.filter { path ->
        job.ensureActive()
        val name = path.substringAfterLast('/')
        matches(path) || matches(translator.cachedDisplayName(name, null, isFolder = true, automatic = automatic, targetId = path))
    }
    val tracks = index.tracks.filter { track ->
        job.ensureActive()
        val trackId = track.uri.toString()
        matches(track.title) || matches(track.fileName) ||
            matches(translator.cachedDisplayName(track.title, track.fileName, isFolder = false, automatic = automatic, targetId = trackId)) ||
            matches(translator.cachedDisplayName(track.fileName, track.title, isFolder = false, automatic = automatic, targetId = trackId))
    }
    LibrarySearchResult(folders, tracks)
}
