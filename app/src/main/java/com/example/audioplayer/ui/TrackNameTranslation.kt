package com.example.audioplayer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.audioplayer.data.TrackNameTranslator
import com.example.audioplayer.data.TranslatedTrackName
import com.example.audioplayer.data.withoutMediaExtension
import kotlinx.coroutines.flow.collectLatest

@Composable
fun rememberTranslatedTrackName(
    original: String,
    enabled: Boolean,
    translator: TrackNameTranslator,
    relatedName: String? = null,
    isFolder: Boolean = false,
    targetId: String? = null
): TranslatedTrackName {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var displayed by remember(original, enabled, translator, relatedName, isFolder, targetId) { mutableStateOf(TranslatedTrackName(original)) }
    LaunchedEffect(original, enabled, translator, relatedName, isFolder, lifecycle, targetId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            translator.appliedChanges.collectLatest {
                displayed = translator.translateName(original, relatedName, isFolder, automatic = enabled, targetId = targetId)
            }
        }
    }
    return displayed
}

fun sameTrackDisplayName(title: String, fileName: String): Boolean =
    withoutMediaExtension(title).equals(withoutMediaExtension(fileName), ignoreCase = true)

fun translatedTitleInfo(
    title: TranslatedTrackName,
    fileName: TranslatedTrackName,
    originalTitle: String,
    originalFileName: String
): String? {
    val sources = listOfNotNull(title.attribution, fileName.attribution).distinct()
    if (sources.isEmpty()) return null
    val original = if (title.attribution != null) originalTitle else originalFileName
    return "원문 $original · ${sources.joinToString(" / ")}"
}
