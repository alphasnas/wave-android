package com.example.audioplayer.data

/** Indexed lookup of all visible cues, including overlapping speakers. End times are exclusive. */
class SubtitleTimeline(cues: List<SubtitleCue>) {
    private val sorted = cues.withIndex().filter { it.value.startMs >= 0 && it.value.endMs > it.value.startMs && it.value.text.isNotBlank() }
        .sortedBy { it.value.startMs }
    val entries = sorted.map { it.value }
    val hasCues: Boolean get() = entries.isNotEmpty()
    private val boundaries = LongArray(entries.size * 2).apply {
        entries.forEachIndexed { i, cue -> this[2 * i] = cue.startMs; this[2 * i + 1] = cue.endMs }
        sort()
    }
    private val maxEnd = LongArray(maxOf(1, entries.size * 4))

    init {
        if (hasCues) buildIndex(1, 0, entries.lastIndex)
    }

    private fun buildIndex(node: Int, left: Int, right: Int): Long {
        val mid = (left + right) ushr 1
        val end = if (left == right) entries[left].endMs else
            maxOf(buildIndex(node * 2, left, mid), buildIndex(node * 2 + 1, mid + 1, right))
        maxEnd[node] = end
        return end
    }

    private fun activeIndices(time: Long): List<Int> {
        val active = mutableListOf<Int>()
        fun visit(node: Int, left: Int, right: Int) {
            if (entries[left].startMs > time || maxEnd[node] <= time) return
            if (left == right) active += left else {
                val mid = (left + right) ushr 1
                visit(node * 2, left, mid)
                visit(node * 2 + 1, mid + 1, right)
            }
        }
        if (hasCues) visit(1, 0, entries.lastIndex)
        return active.sortedBy { sorted[it].index }
    }

    fun textAt(positionMs: Long): String? = activeIndices(positionMs).takeIf { it.isNotEmpty() }
        ?.joinToString("\n") { entries[it].text }

    fun nextBoundaryAfter(time: Long): Long? {
        if (time == Long.MAX_VALUE) return null
        val index = boundaries.binarySearch(time + 1)
        return boundaries.getOrNull(if (index >= 0) index else -index - 1)
    }

    fun indexAt(positionMs: Long): Int? = activeIndices(positionMs).firstOrNull()

    fun indexNear(positionMs: Long): Int {
        indexAt(positionMs)?.let { return it }
        val index = entries.binarySearchBy(positionMs, selector = SubtitleCue::startMs)
        return if (index >= 0) index else (-index - 2).coerceAtLeast(0)
    }

    companion object { val EMPTY = SubtitleTimeline(emptyList()) }
}
