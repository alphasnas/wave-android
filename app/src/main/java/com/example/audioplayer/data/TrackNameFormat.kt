package com.example.audioplayer.data

internal data class TrackNameParts(val prefix: String, val stem: String, val suffix: String) {
    val text: String get() = stem.replace('_', ' ').replace(WHITESPACE, " ").trim()

    fun withTranslation(translation: String): String = prefix + translation + suffix

    fun translationBody(displayed: String): String = displayed.removePrefix(prefix).removeSuffix(suffix)

    private companion object {
        val WHITESPACE = Regex("""\s+""")
    }
}

private val MEDIA_EXTENSIONS = setOf(
    "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "aiff", "amr",
    "3gp", "m4b", "mp4", "m4v", "mkv", "webm", "avi", "mov", "ts", "wmv", "flv", "mpeg", "mpg"
)
private val DISC_PREFIX = Regex(
    """^(?:(?:\[(?:CD|DISC|DISK|TRACK)\s*\d{1,3}\]|\((?:CD|DISC|DISK|TRACK)\s*\d{1,3}\)|(?:CD|DISC|DISK|TRACK)\s*\d{1,3})[\s._\-–]+)""",
    RegexOption.IGNORE_CASE
)
private val TRACK_PREFIX = Regex("""^(?:(?:\d{1,3}[-_]\d{1,3}|\d{1,3})\s*[._\-–]\s*|0\d{1,2}\s+)(?=\D)""")
private val FORMAT_SUFFIX = Regex(
    """(?:[ _]*(?:\[(?:FLAC|MP3|WAV|AAC|LOSSLESS|\d{2,3}\s?KBPS)\]|\((?:FLAC|MP3|WAV|AAC|LOSSLESS|\d{2,3}\s?KBPS)\)))+$""",
    RegexOption.IGNORE_CASE
)

internal fun withoutMediaExtension(value: String): String {
    val dot = value.lastIndexOf('.')
    return if (dot > 0 && value.substring(dot + 1).lowercase() in MEDIA_EXTENSIONS) value.substring(0, dot) else value
}

internal fun splitTrackName(original: String): TrackNameParts {
    val withoutExtension = withoutMediaExtension(original)
    val suffixStart = FORMAT_SUFFIX.find(withoutExtension)?.range?.first ?: withoutExtension.length
    val beforeSuffix = withoutExtension.substring(0, suffixStart)
    val discPrefix = DISC_PREFIX.find(beforeSuffix)?.value.orEmpty()
    val trackPrefix = TRACK_PREFIX.find(beforeSuffix.drop(discPrefix.length))?.value.orEmpty()
    val prefix = discPrefix + trackPrefix
    return TrackNameParts(prefix, beforeSuffix.drop(prefix.length), original.substring(suffixStart))
}
