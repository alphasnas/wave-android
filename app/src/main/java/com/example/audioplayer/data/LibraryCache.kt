package com.example.audioplayer.data

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 스캔 결과를 앱 내부 저장소에 JSON으로 저장/복원합니다. */
class LibraryCache(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "library_cache.json"))

    @Synchronized
    fun load(): LibrarySnapshot? = try {
        val root = JSONObject(file.readFully().toString(Charsets.UTF_8))
        val cacheVersion = root.optInt("v")
        if (cacheVersion !in 1..VERSION) null else {
            val tracksJson = root.getJSONArray("tracks")
            val entries = (0 until tracksJson.length()).map { i ->
                val o = tracksJson.getJSONObject(i)
                val title = o.getString("title")
                CachedTrack(
                    AudioTrack(
                        id = o.getLong("id"),
                        title = title,
                        fileName = o.optString("fileName").takeIf(String::isNotBlank) ?: title,
                        artist = o.getString("artist"),
                        durationMs = o.getLong("duration"),
                        uri = Uri.parse(o.getString("uri")),
                        folder = o.getString("folder"),
                        album = o.getString("album"),
                        genre = o.getString("genre"),
                        isVideo = o.optBoolean("video", (o.optString("fileName").takeIf(String::isNotBlank) ?: title).substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS),
                        videoWidth = o.optInt("videoWidth", 0),
                        videoHeight = o.optInt("videoHeight", 0),
                        videoRotation = o.optInt("videoRotation", 0),
                        thumbnailUri = o.optString("thumbnailUri").takeIf(String::isNotBlank)?.let(Uri::parse),
                        thumbnailPickerStartUri = o.optString("thumbnailPickerStartUri").takeIf(String::isNotBlank)?.let(Uri::parse)
                    ),
                    size = o.getLong("size"),
                    // 이전 캐시는 화면에 먼저 보여주되, 새 동영상 메타데이터를 다시 읽도록 합니다.
                    modified = if (cacheVersion < METADATA_VERSION) 0L else o.getLong("modified")
                )
            }
            val foldersJson = root.getJSONArray("folders")
            val folders = (0 until foldersJson.length()).map { foldersJson.getString(it) }.toSet()
            val subsJson = root.getJSONObject("subtitles")
            val subtitles = subsJson.keys().asSequence().associateWith { subsJson.getString(it) }
            val images = root.optJSONObject("imagePaths")?.let { values ->
                values.keys().asSequence().associateWith { values.getString(it) }
            }.orEmpty()
            val folderUris = root.optJSONObject("folderUris")?.let { values ->
                values.keys().asSequence().associateWith { Uri.parse(values.getString(it)) }
            }.orEmpty()
            LibrarySnapshot(entries, subtitles, folders, images, folderUris, needsArtworkRefresh = cacheVersion < VERSION)
        }
    } catch (e: Exception) {
        null
    }

    @Synchronized
    fun save(snapshot: LibrarySnapshot) {
        try {
            val tracksJson = JSONArray()
            snapshot.entries.forEach { e ->
                val t = e.track
                tracksJson.put(
                    JSONObject()
                        .put("id", t.id).put("title", t.title).put("fileName", t.fileName).put("artist", t.artist)
                        .put("duration", t.durationMs).put("uri", t.uri.toString())
                        .put("folder", t.folder).put("album", t.album).put("genre", t.genre)
                        .put("video", t.isVideo).put("videoWidth", t.videoWidth)
                        .put("videoHeight", t.videoHeight).put("videoRotation", t.videoRotation)
                        .put("thumbnailUri", t.thumbnailUri?.toString())
                        .put("thumbnailPickerStartUri", t.thumbnailPickerStartUri?.toString())
                        .put("size", e.size).put("modified", e.modified)
                )
            }
            val root = JSONObject()
                .put("v", VERSION)
                .put("folders", JSONArray(snapshot.folders.toList()))
                .put("tracks", tracksJson)
                .put("subtitles", JSONObject(snapshot.subtitles))
                .put("imagePaths", JSONObject(snapshot.imagePaths))
                .put("folderUris", JSONObject(snapshot.folderUris.mapValues { it.value.toString() }))
            val bytes = root.toString().toByteArray(Charsets.UTF_8)
            val output = file.startWrite()
            try {
                output.write(bytes)
                file.finishWrite(output)
            } catch (e: Exception) {
                file.failWrite(output)
                throw e
            }
        } catch (e: Exception) {
            // 캐시는 부가 기능이므로 저장 실패는 무시합니다.
        }
    }

    private companion object {
        const val VERSION = 8
        const val METADATA_VERSION = 5
        val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mkv", "webm", "avi", "mov", "3gp", "ts", "wmv", "flv", "mpeg", "mpg")
    }
}
