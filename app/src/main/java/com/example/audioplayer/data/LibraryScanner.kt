package com.example.audioplayer.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private data class TrackMetadata(val title: String, val artist: String, val album: String, val genre: String, val durationMs: Long, val videoWidth: Int, val videoHeight: Int, val videoRotation: Int)

private val audioExtensions = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "aiff", "amr", "3gp", "m4b", "mp4")
private val videoExtensions = setOf("mp4", "m4v", "mkv", "webm", "avi", "mov", "3gp", "ts", "wmv", "flv", "mpeg", "mpg")
private val mediaExtensions = audioExtensions + videoExtensions

private fun subtitleBaseNames(fileName: String): Set<String> {
    val stem = fileName.substringBeforeLast('.', fileName).lowercase()
    val lastExtension = stem.substringAfterLast('.', "").lowercase()
    return if (lastExtension in mediaExtensions && '.' in stem) {
        setOf(stem, stem.substringBeforeLast('.'))
    } else setOf(stem)
}

/** SAF 폴더를 재귀 탐색해 음원과 자막을 찾습니다. */
class LibraryScanner(private val context: Context) {
    internal suspend fun scan(sources: List<FolderSource>, previous: LibrarySnapshot): LibraryScanResult =
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()[Job]
            val previousByUri = previous.entries.associateBy { it.track.uri.toString() }
            val found = mutableListOf<CachedTrack>()
            val subtitleFiles = mutableMapOf<String, Uri>()
            val subtitlePriority = mutableMapOf<String, Int>()
            val foundFolders = mutableSetOf<String>()
            val folderUris = mutableMapOf<String, Uri>()
            val imagePaths = mutableMapOf<String, String>()
            val unreadable = linkedSetOf<String>()
            val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "avif", "heic", "heif", "bmp", "gif", "tif", "tiff", "jfif")
            val audioKeys = mutableMapOf<String, String>()
            val visited = mutableSetOf<String>()
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )

            fun readChildren(tree: Uri, documentId: String): List<FolderChild> {
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
                val cursor = context.contentResolver.query(childrenUri, projection, null, null, null)
                    ?: error("선택한 폴더의 내용을 읽을 수 없습니다.")
                return cursor.use {
                    check(!it.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) { "폴더 목록을 준비 중입니다." }
                    val idCol = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeCol = it.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modifiedCol = it.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    buildList {
                        while (it.moveToNext()) {
                            job?.ensureActive()
                            val id = it.getString(idCol) ?: continue
                            val name = it.getString(nameCol)?.takeIf(String::isNotBlank) ?: continue
                            val size = if (sizeCol >= 0 && !it.isNull(sizeCol)) it.getLong(sizeCol) else 0L
                            val modified = if (modifiedCol >= 0 && !it.isNull(modifiedCol)) it.getLong(modifiedCol) else 0L
                            add(FolderChild(id, name, it.getString(mimeCol).orEmpty(), size, modified))
                        }
                    }
                }
            }

            fun walk(tree: Uri, documentId: String, folderPath: String, pickerStartUri: Uri, rootFolderName: String) {
                job?.ensureActive()
                if (!visited.add("$tree|$documentId")) return
                folderUris[folderPath] = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
                val children = try {
                    readChildren(tree, documentId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    unreadable += folderPath
                    return
                }
                for ((childId, name, mime, size, modified) in children) {
                    job?.ensureActive()
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(tree, childId)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        val childPath = "$folderPath/$name"
                        foundFolders += childPath
                        val childPickerStartUri = if (folderPath == rootFolderName) childUri else pickerStartUri
                        walk(tree, childId, childPath, childPickerStartUri, rootFolderName)
                        continue
                    }
                    val extension = name.substringAfterLast('.', "").lowercase()
                    val baseName = name.substringBeforeLast('.', name).lowercase()
                    if (extension in imageExtensions || mime.startsWith("image/", ignoreCase = true)) {
                        imagePaths[childUri.toString()] = "$folderPath/$name"
                        continue
                    }
                    if (extension == "vtt" || extension == "txt" || mime.equals("text/vtt", ignoreCase = true)) {
                        val priority = if (extension == "vtt" || mime.equals("text/vtt", ignoreCase = true)) 0 else 1
                        subtitleBaseNames(name).forEach { subtitleBase ->
                            val siblingKey = "$tree|$documentId|$subtitleBase"
                            if (priority < (subtitlePriority[siblingKey] ?: Int.MAX_VALUE)) {
                                subtitleFiles[siblingKey] = childUri
                                subtitlePriority[siblingKey] = priority
                            }
                        }
                        continue
                    }
                    if (mime.startsWith("audio/") || mime.startsWith("video/") || extension in mediaExtensions) {
                        val siblingKey = "$tree|$documentId|$baseName"
                        val uriString = childUri.toString()
                        val displayFolder = folderPath.ifBlank { "선택한 폴더" }
                        val isVideo = mime.startsWith("video/") || (!mime.startsWith("audio/") && extension in videoExtensions)
                        val reused = previousByUri[uriString]?.takeIf { cached -> modified > 0L && cached.modified == modified && cached.size == size &&
                            cached.track.fileName == name && cached.track.isVideo == isVideo }
                        val track = reused?.track?.copy(folder = displayFolder, thumbnailUri = null, thumbnailPickerStartUri = pickerStartUri) ?: run {
                            val info = readMetadata(childUri)
                            AudioTrack(
                                id = uriString.hashCode().toLong(),
                                title = info.title.takeIf(String::isNotBlank) ?: name.substringBeforeLast('.', name),
                                artist = info.artist,
                                durationMs = info.durationMs,
                                uri = childUri,
                                folder = displayFolder,
                                album = info.album,
                                genre = info.genre,
                                isVideo = isVideo,
                                videoWidth = info.videoWidth,
                                videoHeight = info.videoHeight,
                                videoRotation = info.videoRotation,
                                thumbnailPickerStartUri = pickerStartUri,
                                fileName = name
                            )
                        }
                        found += CachedTrack(track, size, modified)
                        audioKeys[uriString] = siblingKey
                    }
                }
            }

            sources.forEach { source ->
                foundFolders += source.name
                val rootId = try {
                    DocumentsContract.getTreeDocumentId(source.uri)
                } catch (_: IllegalArgumentException) {
                    unreadable += source.name
                    return@forEach
                }
                val rootDocumentUri = DocumentsContract.buildDocumentUriUsingTree(source.uri, rootId)
                walk(source.uri, rootId, source.name, rootDocumentUri, source.name)
            }
            if (unreadable.isNotEmpty()) {
                val retained = previous.retainSources(sources)
                retained.entries.filterTo(found) { entry ->
                    job?.ensureActive()
                    unreadable.any { entry.track.folder.isWithinFolder(it) }
                }
                retained.imagePaths.forEach { (id, path) ->
                    if (unreadable.any { path.isWithinFolder(it) }) imagePaths.putIfAbsent(id, path)
                }
                retained.folders.filterTo(foundFolders) { folder -> unreadable.any { folder.isWithinFolder(it) } }
                retained.folderUris.forEach { (path, uri) ->
                    if (unreadable.any { path.isWithinFolder(it) }) folderUris.putIfAbsent(path, uri)
                }
            }
            // A provider may expose the same document through several granted trees.
            // Keep the existing URI if possible, so favorites and resume positions stay attached.
            fun documentKey(uri: Uri) = uri.authority to DocumentsContract.getDocumentId(uri)
            val distinct = found.sortedWith(compareBy<CachedTrack> { it.track.uri.toString() !in previousByUri }
                .thenBy { it.track.uri.toString() }).distinctBy {
                documentKey(it.track.uri)
            }.sortedBy { it.track.title.lowercase() }
            val subtitles = distinct.mapNotNull { entry ->
                val key = entry.track.uri.toString()
                val freshKey = audioKeys[key]
                if (freshKey != null) subtitleFiles[freshKey]?.let { key to it.toString() }
                else previous.subtitles[key]?.let { key to it }
            }.toMap()
            val tracks = if (imagePaths.isEmpty()) distinct else {
                val imagesByFolder = mutableMapOf<String, MutableMap<String, Uri>>()
                for ((uri, path) in imagePaths) {
                    job?.ensureActive()
                    val filename = path.substringAfterLast('/')
                    val stem = filename.substringBeforeLast('.', filename)
                    imagesByFolder.getOrPut(path.substringBeforeLast('/'), ::linkedMapOf).putIfAbsent(stem, Uri.parse(uri))
                }
                val mediaByFolder = found.groupBy({ it.track.folder }) {
                    it.track.fileName
                }
                val artwork = FolderArtworkIndex(imagesByFolder, mediaByFolder) { job?.ensureActive() }
                val alternateCovers = if (found.size == distinct.size) emptyMap() else {
                    found.groupBy { documentKey(it.track.uri) }.filterValues { it.size > 1 }
                }
                fun findCover(track: AudioTrack): Uri? {
                    val base = track.fileName.substringBeforeLast('.', track.fileName)
                    return artwork.find(track.folder, base, track.fileName) ?: track.thumbnailUri
                }
                distinct.map { entry ->
                    job?.ensureActive()
                    val track = entry.track
                    val image = findCover(track) ?: alternateCovers[documentKey(track.uri)].orEmpty()
                        .filter { it.track.uri != track.uri }.mapNotNull { findCover(it.track) }.distinct().singleOrNull()
                    entry.copy(track = track.copy(thumbnailUri = image))
                }
            }
            LibraryScanResult(LibrarySnapshot(tracks, subtitles, foundFolders, imagePaths, folderUris), unreadable)
        }

    private data class FolderChild(val id: String, val name: String, val mime: String, val size: Long, val modified: Long)

    private fun readMetadata(uri: Uri): TrackMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            TrackMetadata(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "알 수 없는 아티스트",
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: "알 수 없는 앨범",
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE) ?: "알 수 없는 장르",
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            )
        } catch (e: Exception) {
            TrackMetadata("", "알 수 없는 아티스트", "알 수 없는 앨범", "알 수 없는 장르", 0L, 0, 0, 0)
        } finally {
            runCatching { retriever.release() }
        }
    }
}
