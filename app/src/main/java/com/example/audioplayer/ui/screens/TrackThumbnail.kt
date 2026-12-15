package com.example.audioplayer.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.audioplayer.data.AudioTrack
import com.example.audioplayer.data.ThumbnailLoader

@Composable
fun TrackThumbnail(
    track: AudioTrack,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    imageOnly: Boolean = false,
    maxDimension: Int = ThumbnailLoader.UI_MAX_DIMENSION
) {
    val context = LocalContext.current
    val generation = ThumbnailLoader.revision.collectAsState().value
    val bitmapState = produceState<android.graphics.Bitmap?>(null, generation, track.uri, track.isVideo, track.thumbnailUri, track.isThumbnailOverride, imageOnly, maxDimension) {
        value = null
        value = if (imageOnly && track.thumbnailUri != null) ThumbnailLoader.loadImage(context, track.thumbnailUri, maxDimension)
        else ThumbnailLoader.load(context, track.uri, track.isVideo, track.thumbnailUri, maxDimension, track.isThumbnailOverride)
    }
    val imageModifier = if (onClick == null) modifier else modifier.clickable(onClick = onClick)
    Box(
        imageModifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val bitmap = bitmapState.value
        if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = track.title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(if (track.isVideo) Icons.Default.Movie else Icons.Default.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
