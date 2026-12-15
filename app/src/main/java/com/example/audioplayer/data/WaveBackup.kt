package com.example.audioplayer.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

internal data class WaveBackup(
    val settings: Map<String, Any>,
    val sources: List<FolderSource>,
    val favorites: Set<String>,
    val recent: List<String>,
    val artwork: Map<String, String>,
    val names: Map<String, String>,
    val tags: FolderTags,
    val resumePositions: Map<String, Long> = emptyMap(),
    val filePaths: Map<String, String> = emptyMap()
)

internal data class WaveRestoreResult(val sourcesAdded: Boolean, val foldersToReconnect: List<String>)

internal class WaveBackupStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = NameOverrides.preferences(app)

    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) {
        val all = prefs.all
        val settings = DEFAULTS.mapValues { (key, default) -> all[key] ?: default }
        val sources = readSources(prefs.getStringSet(PrefKeys.SELECTED_FOLDERS, emptySet()).orEmpty())
        val favorites = prefs.getStringSet(PrefKeys.FAVORITE_TRACKS, emptySet()).orEmpty()
        val recent = loadRecent(prefs)
        val artwork = loadArtwork(prefs)
        val names = all.filterKeys { it.startsWith(NameOverrides.PREFIX) }.mapNotNull { (key, value) ->
            (value as? String)?.let { key to it }
        }.toMap()
        val positions = ResumePositions(app).backup().filterKeys(::isContentUri)
        val relevantIds = favorites + recent + artwork.keys + artwork.values + positions.keys
        val snapshot = LibraryCache(app).load()
        val paths = snapshot?.let(::pathsOf).orEmpty().filterKeys { it in relevantIds }
        val backup = WaveBackup(settings, sources, favorites, recent, artwork, names, loadTags(prefs), positions, paths)
        val bytes = encode(backup).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES)
        requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
    }

    suspend fun read(uri: Uri): WaveBackup = withContext(Dispatchers.IO) {
        val bytes = requireNotNull(app.contentResolver.openInputStream(uri)).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                require(output.size() + size <= MAX_BYTES)
                output.write(buffer, 0, size)
            }
            output.toByteArray()
        }
        decode(bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"))
    }

    fun restore(backup: WaveBackup): WaveRestoreResult {
        val granted = app.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(hashSetOf()) { it.uri }
        val current = readSources(prefs.getStringSet(PrefKeys.SELECTED_FOLDERS, emptySet()).orEmpty())
        val sources = current.toMutableList()
        val skipped = mutableListOf<String>()
        for (folder in backup.sources) {
            if (sources.any { it.uri == folder.uri }) {
                if (folder.uri !in granted) skipped += folder.name
                continue
            }
            if (folder.uri in granted && sources.none { it.name.equals(folder.name, ignoreCase = true) }) {
                sources += folder
            } else skipped += folder.name
        }

        val editor = prefs.edit()
        backup.settings.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Float -> editor.putFloat(key, value)
            }
        }
        editor.putStringSet(PrefKeys.SELECTED_FOLDERS, sources.mapTo(linkedSetOf()) { "${it.uri}\t${it.name}" })
        editor.putStringSet(PrefKeys.FAVORITE_TRACKS, prefs.getStringSet(PrefKeys.FAVORITE_TRACKS, emptySet()).orEmpty() + backup.favorites)
        editor.putString(PrefKeys.RECENT_TRACKS, JSONArray((backup.recent + loadRecent(prefs)).distinct().take(100)).toString())
        editor.putString(PrefKeys.THUMBNAIL_OVERRIDES, JSONObject(loadArtwork(prefs) + backup.artwork).toString())
        editor.putString(PrefKeys.FOLDER_TAGS, loadTags(prefs).mergedWith(backup.tags).encode())
        backup.names.forEach { (key, value) -> editor.putString(key, value) }
        val portable = legacyPaths(backup) + backup.filePaths
        if (portable.isNotEmpty()) editor.putString(PENDING, encode(backup.copy(filePaths = portable)))
        else editor.remove(PENDING)
        editor.apply()
        ResumePositions(app).restore(backup.resumePositions)
        return WaveRestoreResult(sources.size != current.size, skipped.distinct())
    }

    /** Reconnect only unambiguous matches inside the newly granted library. */
    fun reconnectFiles(snapshot: LibrarySnapshot): Boolean {
        val raw = prefs.getString(PENDING, null) ?: return false
        val pending = runCatching { decode(raw) }.getOrNull() ?: return false
        val paths = pathsOf(snapshot)
        val byPath = paths.entries.groupBy({ it.value }, { it.key })
        fun resolve(id: String): String? = if (id in paths) id else
            pending.filePaths[id]?.let { byPath[it]?.singleOrNull() }
        val favorites = pending.favorites.mapNotNull(::resolve)
        val recent = pending.recent.mapNotNull(::resolve)
        val artwork = pending.artwork.mapNotNull { (track, image) ->
            val newTrack = resolve(track) ?: return@mapNotNull null
            val newImage = resolve(image) ?: return@mapNotNull null
            newTrack to newImage
        }.toMap()
        val positions = pending.resumePositions.mapNotNull { (id, position) ->
            resolve(id)?.let { it to position }
        }.toMap()
        val remaining = pending.copy(
            favorites = pending.favorites.filterTo(linkedSetOf()) { resolve(it) == null },
            recent = pending.recent.filter { resolve(it) == null },
            artwork = pending.artwork.filter { (track, image) -> resolve(track) == null || resolve(image) == null },
            resumePositions = pending.resumePositions.filterKeys { resolve(it) == null }
        )
        if (favorites.isEmpty() && recent.isEmpty() && artwork.isEmpty() && positions.isEmpty()) return false
        val oldFavorites = pending.favorites.filter { it !in paths && resolve(it) != null }.toSet()
        val oldRecent = pending.recent.filter { it !in paths && resolve(it) != null }.toSet()
        val oldArtwork = pending.artwork.keys.filter { it !in paths && it !in remaining.artwork }.toSet()
        val next = prefs.edit()
            .putStringSet(PrefKeys.FAVORITE_TRACKS, (prefs.getStringSet(PrefKeys.FAVORITE_TRACKS, emptySet()).orEmpty() - oldFavorites) + favorites)
            .putString(PrefKeys.RECENT_TRACKS, JSONArray((recent + loadRecent(prefs).filterNot { it in oldRecent }).distinct().take(100)).toString())
            .putString(PrefKeys.THUMBNAIL_OVERRIDES, JSONObject(artwork + (loadArtwork(prefs) - oldArtwork)).toString())
        if (remaining.favorites.isEmpty() && remaining.recent.isEmpty() && remaining.artwork.isEmpty() && remaining.resumePositions.isEmpty()) {
            next.remove(PENDING)
        } else next.putString(PENDING, encode(remaining))
        next.apply()
        val positionsStore = ResumePositions(app)
        positionsStore.restore(positions - positionsStore.backup().keys)
        return true
    }

    private fun legacyPaths(backup: WaveBackup): Map<String, String> {
        val ids = backup.favorites + backup.recent + backup.artwork.keys + backup.artwork.values + backup.resumePositions.keys
        return ids.mapNotNull { id ->
            val uri = Uri.parse(id)
            if (uri.authority != "com.android.externalstorage.documents") return@mapNotNull null
            val source = backup.sources.firstOrNull { uri.belongsToTree(it.uri) } ?: return@mapNotNull null
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return@mapNotNull null
            val rootId = DocumentsContract.getTreeDocumentId(source.uri)
            val prefix = if (rootId.endsWith(':')) rootId else "$rootId/"
            if (!docId.startsWith(prefix)) return@mapNotNull null
            id to "${source.name}/${docId.removePrefix(prefix)}"
        }.toMap()
    }

    companion object {
        private const val PENDING = "wave_restore_pending_paths"
        private fun pathsOf(snapshot: LibrarySnapshot): Map<String, String> = buildMap {
            putAll(snapshot.imagePaths)
            snapshot.entries.forEach { entry ->
                val track = entry.track
                put(track.uri.toString(), "${track.folder}/${track.fileName}")
            }
        }
        private const val MAX_BYTES = 5 * 1024 * 1024
        private val DEFAULTS: Map<String, Any> = mapOf(
            PrefKeys.AUTO_NEXT to true, PrefKeys.REPEAT_ONE to false, PrefKeys.REPEAT_ALL to false,
            PrefKeys.SHUFFLE to false, PrefKeys.RESCAN_ON_START to true,
            PrefKeys.PIP_ENABLED to true, PrefKeys.PIP_SUBTITLES to true,
            PrefKeys.TRANSLATE_TRACK_NAMES to true, PrefKeys.PHONE_AI_TRACK_TRANSLATION to true,
            PrefKeys.NOTIFICATION_PROGRESS to true, PrefKeys.NOTIFICATION_ARTWORK to true,
            PrefKeys.SUBTITLE_X to .5f, PrefKeys.SUBTITLE_Y to .88f, PrefKeys.SUBTITLE_FONT_SIZE to 15f
        )

        internal fun encode(backup: WaveBackup): String = JSONObject().apply {
            put("format", "wave-settings")
            put("version", 2)
            put("settings", JSONObject(backup.settings))
            put("folders", JSONArray(backup.sources.map { "${it.uri}\t${it.name}" }))
            put("favorites", JSONArray(backup.favorites.toList()))
            put("recent", JSONArray(backup.recent))
            put("artwork", JSONObject(backup.artwork))
            put("names", JSONObject(backup.names))
            put("tags", JSONObject(backup.tags.encode()))
            put("resumePositions", JSONObject(backup.resumePositions))
            put("filePaths", JSONObject(backup.filePaths))
        }.toString()

        internal fun decode(raw: String): WaveBackup {
            val json = JSONObject(raw)
            require(json.get("format") == "wave-settings" && json.getInt("version") in 1..2)
            val values = json.getJSONObject("settings")
            val settings = DEFAULTS.mapValues { (key, default) ->
                val value = values.get(key)
                when (default) {
                    is Boolean -> value as Boolean
                    is Float -> {
                        val number = (value as Number).toFloat()
                        val range = if (key == PrefKeys.SUBTITLE_FONT_SIZE) 12f..36f else 0f..1f
                        require(number in range)
                        number
                    }
                    else -> error("Unexpected setting")
                }
            }
            val entries = json.getJSONArray("folders").strictStrings()
            val sources = readSources(entries)
            require(sources.size == entries.size)
            val favorites = json.getJSONArray("favorites").strictStrings().onEach { require(isContentUri(it)) }.toSet()
            val recent = json.getJSONArray("recent").strictStrings().onEach { require(isContentUri(it)) }.distinct().take(100)
            val artwork = readMap(json.getJSONObject("artwork"))
            require(artwork.all { (key, value) -> isContentUri(key) && isContentUri(value) })
            val names = readMap(json.getJSONObject("names"))
            require(names.all { (key, value) ->
                key.startsWith(NameOverrides.PREFIX + "v2:") && key.length < 90 && JSONObject(value).get("text") is String
            })
            val tags = FolderTags.decode(json.getJSONObject("tags").toString())
            val positions = if (json.has("resumePositions")) {
                val positionsJson = json.getJSONObject("resumePositions")
                positionsJson.keys().asSequence().associateWith { id ->
                    require(isContentUri(id))
                    val rawPosition = positionsJson.get(id)
                    require(rawPosition is Int || rawPosition is Long)
                    (rawPosition as Number).toLong().also { require(it >= ResumePositions.MIN_POSITION_MS) }
                }
            } else emptyMap()
            val paths = json.optJSONObject("filePaths")?.let(::readMap).orEmpty()
            require(paths.all { (uri, path) -> isContentUri(uri) && path.isNotBlank() })
            return WaveBackup(settings, sources, favorites, recent, artwork, names, tags, positions, paths)
        }

        private fun isContentUri(value: String): Boolean = Uri.parse(value).let { it.scheme == "content" && !it.authority.isNullOrBlank() }

        private fun readSources(values: Collection<String>): List<FolderSource> = values.mapNotNull { row ->
            val path = row.substringBefore('\t')
            val name = row.substringAfter('\t', "")
            if (name.isBlank() || !isContentUri(path)) return@mapNotNull null
            val uri = Uri.parse(path)
            if (DocumentsContract.isTreeUri(uri)) FolderSource(uri, name) else null
        }

        private fun readMap(json: JSONObject): Map<String, String> = json.keys().asSequence().associateWith { json.get(it) as String }
        private fun JSONArray.strictStrings(): List<String> = (0 until length()).map { get(it) as String }

        private fun loadRecent(prefs: SharedPreferences): List<String> = runCatching {
            JSONArray(prefs.getString(PrefKeys.RECENT_TRACKS, "[]")).strictStrings()
        }.getOrDefault(emptyList())

        private fun loadArtwork(prefs: SharedPreferences): Map<String, String> = runCatching {
            readMap(JSONObject(prefs.getString(PrefKeys.THUMBNAIL_OVERRIDES, "{}") ?: "{}"))
        }.getOrDefault(emptyMap())

        private fun loadTags(prefs: SharedPreferences): FolderTags = runCatching {
            FolderTags.decode(prefs.getString(PrefKeys.FOLDER_TAGS, "") ?: "")
        }.getOrDefault(FolderTags())
    }
}
