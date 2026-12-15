package com.example.audioplayer.data

import android.net.Uri

data class AudioTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val uri: Uri,
    val folder: String,
    val album: String = "알 수 없는 앨범",
    val genre: String = "알 수 없는 장르",
    val isVideo: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoRotation: Int = 0,
    val thumbnailUri: Uri? = null,
    val thumbnailPickerStartUri: Uri? = null,
    val isThumbnailOverride: Boolean = false,
    /** 오디오 파일의 실제 이름. 앱 화면에서 번역 표시에 사용하며 파일 경로는 변경하지 않습니다. */
    val fileName: String = title
)
