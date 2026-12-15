package com.example.audioplayer.data

import org.json.JSONArray
import org.json.JSONObject

/** Tag names and assignments keyed by the original library folder path. */
data class FolderTags(
    val names: Set<String> = emptySet(),
    val folders: Map<String, Set<String>> = emptyMap()
) {
    fun withTags(folder: String, tags: Set<String>): FolderTags {
        val valid = tags.intersect(names)
        return copy(folders = if (valid.isEmpty()) folders - folder else folders + (folder to valid))
    }

    fun mergedWith(other: FolderTags): FolderTags {
        val canonical = (names + other.names).groupBy { it.lowercase() }.mapValues { it.value.first() }
        val mergedFolders = (folders.keys + other.folders.keys).associateWith { path ->
            (folders[path].orEmpty() + other.folders[path].orEmpty()).mapNotNull { canonical[it.lowercase()] }.toSet()
        }
        return FolderTags(canonical.values.toSet(), mergedFolders.filterValues { it.isNotEmpty() })
    }

    internal fun encode(): String = JSONObject().put("names", JSONArray(names.toList())).put("folders", JSONObject().apply {
        folders.forEach { (path, tags) -> put(path, JSONArray(tags.toList())) }
    }).toString()

    companion object {
        internal fun validName(name: String): Boolean = name.isNotBlank() && name.length <= 40 && name.none(Char::isISOControl)

        internal fun decode(raw: String): FolderTags {
            val json = JSONObject(raw)
            val names = json.getJSONArray("names").readNames()
            val paths = json.getJSONObject("folders")
            val folders = paths.keys().asSequence().associateWith { path ->
                require(path.isNotBlank())
                paths.getJSONArray(path).readNames().intersect(names)
            }.filterValues { it.isNotEmpty() }
            return FolderTags(names, folders)
        }

        private fun JSONArray.readNames(): Set<String> = (0 until length()).mapTo(linkedSetOf()) { index ->
            (get(index) as String).also { require(validName(it)) }
        }
    }
}

internal enum class TagMatchMode {
    AND, OR;

    fun matches(selected: Set<String>, assigned: Set<String>): Boolean = selected.isEmpty() || when (this) {
        AND -> assigned.containsAll(selected)
        OR -> selected.any(assigned::contains)
    }
}
