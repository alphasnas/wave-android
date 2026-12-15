package com.example.audioplayer.data

import android.net.Uri
import android.provider.DocumentsContract

data class FolderSource(val uri: Uri, val name: String)

/** 곡 정보와, 변경 여부 판단에 쓰는 파일 크기/수정 시각. */
data class CachedTrack(val track: AudioTrack, val size: Long, val modified: Long)

/** 한 번의 스캔 결과. subtitles: 곡 URI 문자열 -> 자막 URI 문자열 */
data class LibrarySnapshot(
    val entries: List<CachedTrack>,
    val subtitles: Map<String, String>,
    val folders: Set<String>,
    val imagePaths: Map<String, String> = emptyMap(),
    val folderUris: Map<String, Uri> = emptyMap(),
    val needsArtworkRefresh: Boolean = false
) {
    val tracks: List<AudioTrack> get() = entries.map { it.track }

    fun retainSources(sources: List<FolderSource>): LibrarySnapshot {
        val roots = sources.associateBy { it.name }
        val kept = entries.filter { entry ->
            val source = roots[entry.track.folder.substringBefore('/')]
            source != null && entry.track.uri.belongsToTree(source.uri)
        }
        val validPaths = kept.flatMapTo(hashSetOf()) { entry ->
            generateSequence(entry.track.folder) { path -> path.substringBeforeLast('/', "").ifEmpty { null } }.toList()
        }
        val keptFolders = folders.intersect(validPaths)
        val images = imagePaths.filter { (uri, path) ->
            roots[path.substringBefore('/')]?.let { Uri.parse(uri).belongsToTree(it.uri) } == true
        }
        val keptFolderUris = folderUris.filter { (path, uri) ->
            path in keptFolders && roots[path.substringBefore('/')]?.let { uri.belongsToTree(it.uri) } == true
        }
        if (kept.size == entries.size && keptFolders.size == folders.size && images.size == imagePaths.size &&
            keptFolderUris.size == folderUris.size) return this
        val keptIds = kept.mapTo(hashSetOf()) { it.track.uri.toString() }
        return copy(entries = kept, subtitles = subtitles.filterKeys { it in keptIds }, folders = keptFolders,
            imagePaths = images, folderUris = keptFolderUris)
    }

    companion object {
        val EMPTY = LibrarySnapshot(emptyList(), emptyMap(), emptySet())
    }
}

internal fun Uri.belongsToTree(tree: Uri): Boolean =
    authority == tree.authority && DocumentsContract.isTreeUri(this) && DocumentsContract.isTreeUri(tree) &&
        DocumentsContract.getTreeDocumentId(this) == DocumentsContract.getTreeDocumentId(tree)

internal fun String.isWithinFolder(parent: String): Boolean = this == parent || startsWith("$parent/")

internal data class LibraryScanResult(val snapshot: LibrarySnapshot, val unreadableFolders: Set<String>)
