package com.example.audioplayer.data

data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

fun parseVtt(input: String): List<SubtitleCue> {
    val text = input.removePrefix("\uFEFF").replace("\r", "").replace(Regex("\\n[ \\t]*\\n+"), "\n\n")
    val vttCues = text.split("\n\n").mapNotNull { block ->
        val lines = block.lines().filter { it.isNotBlank() }
        val timeIndex = lines.indexOfFirst { "-->" in it }
        if (timeIndex < 0 || timeIndex + 1 >= lines.size) return@mapNotNull null
        val times = lines[timeIndex].substringBefore("-->").trim() to
            lines[timeIndex].substringAfter("-->").trim().takeWhile { !it.isWhitespace() }
        val start = parseTimestamp(times.first) ?: return@mapNotNull null
        val end = parseTimestamp(times.second) ?: return@mapNotNull null
        val cueText = android.text.Html.fromHtml(
            lines.drop(timeIndex + 1).joinToString("<br>"),
            android.text.Html.FROM_HTML_MODE_LEGACY
        ).toString().trim()
        SubtitleCue(start, end, cueText)
    }
    if (vttCues.isNotEmpty() || text.startsWith("WEBVTT") || "-->" in text) return vttCues

    // TXT 자막은 [mm:ss.xx] 문장 형식도 시간표시 자막으로 읽습니다.
    val timedLines = text.lines().mapNotNull { line ->
        val match = Regex("^\\s*\\[?((?:\\d{1,2}:)?\\d{1,2}:\\d{2}(?:[.,]\\d{1,3})?)\\]?\\s+(.+)$").find(line)
            ?: return@mapNotNull null
        val time = parseTimestamp(match.groupValues[1]) ?: return@mapNotNull null
        time to match.groupValues[2].trim()
    }
    return timedLines.mapIndexed { index, (start, cueText) ->
        val nextStart = timedLines.getOrNull(index + 1)?.first
        SubtitleCue(start, (nextStart ?: start + 5_000).coerceAtLeast(start), cueText)
    }
}

private fun parseTimestamp(value: String): Long? {
    val parts = value.replace(',', '.').split(':')
    if (parts.size !in 2..3) return null
    val seconds = parts.last().toDoubleOrNull() ?: return null
    val minutes = parts[parts.size - 2].toLongOrNull() ?: return null
    val hours = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0L
    return ((hours * 3600 + minutes * 60) * 1000 + (seconds * 1000).toLong())
}
