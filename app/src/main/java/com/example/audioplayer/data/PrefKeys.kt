package com.example.audioplayer.data

/** SharedPreferences 이름과 키. 앱(ViewModel)과 재생 서비스가 같이 사용합니다. */
object PrefKeys {
    const val NAME = "audio_library"
    const val SELECTED_FOLDERS = "selected_folders"
    const val AUTO_NEXT = "auto_next"
    const val REPEAT_ONE = "repeat_one"
    const val REPEAT_ALL = "repeat_all"
    const val SHUFFLE = "shuffle"
    const val RESCAN_ON_START = "rescan_on_start"
    const val PIP_ENABLED = "pip_enabled"
    const val PIP_SUBTITLES = "pip_subtitles_enabled"
    const val TRANSLATE_TRACK_NAMES = "translate_track_names"
    const val PHONE_AI_TRACK_TRANSLATION = "phone_ai_track_translation"
    const val TRANSLATED_TRACK_NAME_CACHE = "translated_track_name_cache"
    const val NOTIFICATION_PROGRESS = "notification_progress_enabled"
    const val NOTIFICATION_ARTWORK = "notification_artwork_enabled"
    const val SUBTITLE_X = "subtitle_x"
    const val SUBTITLE_Y = "subtitle_y"
    const val SUBTITLE_FONT_SIZE = "subtitle_font_size"
    const val THUMBNAIL_OVERRIDES = "thumbnail_overrides"
    const val FAVORITE_TRACKS = "favorite_tracks"
    const val RECENT_TRACKS = "recent_tracks"
    const val FOLDER_TAGS = "folder_tags"
}
