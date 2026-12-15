package com.example.audioplayer.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** In-memory translation lookups with batched writes to the existing persistent cache. */
internal class TrackTranslationCache private constructor(context: Context) {
    private val prefs = context.getSharedPreferences(PrefKeys.NAME, Context.MODE_PRIVATE)
    private val entries by lazy { load() }
    private val writes = Channel<Unit>(Channel.CONFLATED)

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (ignored in writes) {
                delay(400)
                writes.tryReceive()
                val snapshot = synchronized(this@TrackTranslationCache) { entries.toMap() }
                prefs.edit().putString(PrefKeys.TRANSLATED_TRACK_NAME_CACHE, JSONObject(snapshot).toString()).apply()
            }
        }
    }

    @Synchronized
    operator fun get(key: String): String? = entries[key]

    @Synchronized
    fun store(key: String, value: String): String {
        entries[key]?.let { return it }
        entries[key] = value
        while (entries.size > MAX_ENTRIES) entries.remove(entries.keys.first())
        writes.trySend(Unit)
        return value
    }

    private fun load(): LinkedHashMap<String, String> = runCatching {
        val json = JSONObject(prefs.getString(PrefKeys.TRANSLATED_TRACK_NAME_CACHE, "{}") ?: "{}")
        val result = LinkedHashMap<String, String>()
        json.keys().forEach { key -> result[key] = json.optString(key, key) }
        while (result.size > MAX_ENTRIES) result.remove(result.keys.first())
        result
    }.getOrDefault(LinkedHashMap())

    companion object {
        private const val MAX_ENTRIES = 1500
        @Volatile private var shared: TrackTranslationCache? = null

        fun get(context: Context): TrackTranslationCache = shared ?: synchronized(this) {
            shared ?: TrackTranslationCache(context.applicationContext).also { shared = it }
        }
    }
}
