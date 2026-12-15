package com.example.audioplayer.data

/** Lookup tables shared by the folder list and its folder-scoped playback queues. */
class FolderLibraryIndex(val tracks: List<AudioTrack>) {
    val tracksByUri = tracks.associateBy { it.uri.toString() }
    val tracksByFolder = tracks.groupBy { it.folder }
    private val trackCounts = mutableMapOf<String, Int>()
    private val children = mutableMapOf<String, MutableSet<String>>()
    internal val folderPaths: Set<String> get() = trackCounts.keys

    init {
        tracksByFolder.forEach { (folder, entries) ->
            var path = folder
            while (path.isNotEmpty()) {
                val previousCount = trackCounts[path] ?: 0
                trackCounts[path] = previousCount + entries.size
                val separator = path.lastIndexOf('/')
                if (separator < 0) break
                val parent = path.substring(0, separator)
                val name = path.substring(separator + 1)
                if (previousCount == 0 && name.isNotBlank()) {
                    children.getOrPut(parent) { linkedSetOf() }.add(name)
                }
                path = parent
            }
        }
    }

    fun childNames(path: String): Set<String> = children[path.trimEnd('/')].orEmpty()

    fun trackCount(path: String): Int = trackCounts[path.trimEnd('/')] ?: 0
}
