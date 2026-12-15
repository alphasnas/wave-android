package com.example.audioplayer.data

import java.text.Normalizer

private val coverNames = listOf(
    "cover", "frontcover", "albumcover", "folder", "front", "albumart", "thumbnail", "thumb",
    "poster", "jacket", "표지", "대표이미지", "커버", "表紙", "封面", "ジャケット", "パッケージ"
).withIndex().associate { (rank, name) -> name to rank }
private val mediaFolderNames = setOf(
    "audio", "audiobook", "music", "track", "tracks", "video", "mp3", "m4a", "flac",
    "음원", "오디오", "트랙", "영상"
)
private val leadingNumber = Regex("^\\s*(?:\\d+[. _-]+|\\[\\d+])")
private val discFolder = Regex("^(?:(?:cd|disc|disk|part|디스크|파트)\\s*)?\\d+$")
private fun nameKey(name: String): String = Normalizer.normalize(name.lowercase().trim(), Normalizer.Form.NFC)
private fun compact(name: String): String = nameKey(name).filter(Char::isLetterOrDigit)
private fun folderKey(name: String): String = compact(name.replace(leadingNumber, ""))
private fun isMediaFolder(key: String): Boolean = key in mediaFolderNames || discFolder.matches(key)
private fun ancestors(path: String): Sequence<String> =
    generateSequence(path) { it.substringBeforeLast('/', "").ifEmpty { null } }

internal class FolderArtworkIndex<T : Any>(
    filesByFolder: Map<String, Map<String, T>>,
    private val mediaFilesByFolder: Map<String, List<String>>,
    private val checkActive: () -> Unit = {}
) {
    private class Images<T : Any>(val path: String, files: Map<String, T>) {
        private val ordered = files.entries.sortedWith(compareBy({ nameKey(it.key) }, { it.key }))
        private val exact = ordered.associateBy({ nameKey(it.key) }, { it.value })
        private val folded = ordered.groupBy({ compact(it.key) }, { it.value })
        private val cover = ordered.minByOrNull { coverNames[compact(it.key)] ?: Int.MAX_VALUE }
        val coverRank = cover?.let { coverNames[compact(it.key)] } ?: Int.MAX_VALUE
        val depth = path.count { it == '/' }

        fun matching(name: String): T? {
            if (name.isBlank()) return null
            return exact[nameKey(name)] ?: folded[compact(name)]?.distinct()?.singleOrNull()
        }

        fun fallback(workName: String): T = matching(workName)
            ?: cover?.value?.takeIf { coverRank != Int.MAX_VALUE }
            ?: ordered.first().value
    }

    private data class RankedFolder<T : Any>(
        val images: Images<T>,
        val relation: Int,
        val matchingTracks: Int,
        val workNamedImage: Boolean
    )

    private data class Selection<T : Any>(val images: Images<T>?, val fallback: T?)

    private val direct = filesByFolder.filterValues { it.isNotEmpty() }.mapValues { (path, files) ->
        checkActive()
        Images(path, files)
    }
    private val imagesUnder = mutableMapOf<String, MutableList<Images<T>>>()
    private val mediaBranches = mediaFilesByFolder.keys.flatMapTo(hashSetOf()) { ancestors(it).asIterable() }
    private val selections = mutableMapOf<String, Selection<T>>()

    init {
        for (images in direct.values) {
            checkActive()
            for (scope in ancestors(images.path)) imagesUnder.getOrPut(scope, ::mutableListOf).add(images)
        }
    }

    fun find(folder: String, fileBase: String, fileName: String = fileBase): T? {
        val selection = selections.getOrPut(folder) { selectFolder(folder) }
        return selection.images?.matching(fileName) ?: selection.images?.matching(fileBase) ?: selection.fallback
    }

    private fun selectFolder(folder: String): Selection<T> {
        val workName = ancestors(folder).map { it.substringAfterLast('/') }
            .firstOrNull { !isMediaFolder(folderKey(it)) }.orEmpty()
        direct[folder]?.let { return Selection(it, it.fallback(workName)) }

        // The image index already includes every descendant, so selecting a scope never scans storage again.
        val scope = ancestors(folder).drop(1).firstOrNull { it in imagesUnder }
            ?: folder.takeIf { '/' !in it && it in imagesUnder }
            ?: return Selection(null, null)
        val candidates = imagesUnder.getValue(scope)
        val images = candidates.singleOrNull() ?: chooseDirectory(folder, scope, workName, candidates)
        return Selection(images, images.fallback(workName))
    }

    private fun chooseDirectory(folder: String, scope: String, workName: String, candidates: List<Images<T>>): Images<T> {
        val currentPath = if (folder == scope) "" else folder.removePrefix("$scope/")
        val currentBranch = currentPath.substringBefore('/')
        val currentLabels = currentPath.split('/').map(::folderKey).filterNot(::isMediaFolder).toSet() - ""
        val fileNames = mediaFilesByFolder[folder].orEmpty().distinct()
            .map { name -> name to name.substringBeforeLast('.', name) }
        val order = compareBy<RankedFolder<T>> { it.relation }
            .thenByDescending { it.matchingTracks }
            .thenByDescending { it.workNamedImage }
            .thenBy { it.images.coverRank }
            .thenBy { it.images.depth }
            .thenBy { nameKey(it.images.path) }
            .thenBy { it.images.path }

        return candidates.asSequence().map { images ->
            checkActive()
            val path = if (images.path == scope) "" else images.path.removePrefix("$scope/")
            val branch = path.substringBefore('/')
            val relation = when {
                branch.isNotEmpty() && branch == currentBranch -> 0
                branch.isNotEmpty() && "$scope/$branch" in mediaBranches -> 2
                path.split('/').any { folderKey(it) in currentLabels } -> 0
                else -> 1
            }
            val matchingTracks = fileNames.count { (name, base) ->
                images.matching(name) != null || (base != name && images.matching(base) != null)
            }
            RankedFolder(images, relation, matchingTracks, images.matching(workName) != null)
        }.minWith(order).images
    }
}
