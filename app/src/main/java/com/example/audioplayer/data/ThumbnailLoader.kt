package com.example.audioplayer.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.sqrt
import kotlin.math.roundToInt

/** Extracts embedded album art (audio) or a representative frame (video), with a small memory cache. */
object ThumbnailLoader {
    // Android notifications display artwork at a small size. Keep this bitmap bounded so
    // it survives the shared cache and can be attached as a large icon reliably.
    const val NOTIFICATION_MAX_DIMENSION = 2_048
    const val LIST_MAX_DIMENSION = 256
    internal const val UI_MAX_DIMENSION = 1024
    private const val MAX_ARTWORK_PIXELS = 4_194_304L
    private val decoderDispatcher = Dispatchers.IO.limitedParallelism(3)
    private val decodeLocks = Array(32) { Mutex() }
    private val cache = object : LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val generation = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val revision = generation.asStateFlow()

    fun invalidate() {
        generation.value++
        cache.evictAll()
    }

    fun cached(uri: String, fallbackUri: String?, maxDimension: Int, preferFallback: Boolean, isVideo: Boolean): Bitmap? {
        val media = cache.get(mediaKey(uri, isVideo, maxDimension))
        if (isVideo && !preferFallback) return media
        return if (fallbackUri != null) cache.get(imageKey(fallbackUri, maxDimension)) else media
    }

    suspend fun load(
        context: Context,
        uri: Uri,
        isVideo: Boolean,
        fallbackUri: Uri? = null,
        maxDimension: Int = UI_MAX_DIMENSION,
        preferFallback: Boolean = false
    ): Bitmap? = if (isVideo && !preferFallback) {
        loadMedia(context, uri, isVideo, maxDimension) ?: fallbackUri?.let { loadImage(context, it, maxDimension) }
    } else {
        fallbackUri?.let { loadImage(context, it, maxDimension) } ?: loadMedia(context, uri, isVideo, maxDimension)
    }

    private suspend fun loadMedia(context: Context, uri: Uri, isVideo: Boolean, maxDimension: Int): Bitmap? =
        loadBitmap(mediaKey(uri.toString(), isVideo, maxDimension), maxDimension) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                if (isVideo && Build.VERSION.SDK_INT >= 27) {
                    val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val limit = maxOf(width, height).takeIf { it > 0 }?.coerceAtMost(maxDimension) ?: maxDimension
                    retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, limit, limit)
                } else if (isVideo) {
                    retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } else {
                    retriever.embeddedPicture?.let { decodeEmbedded(it, maxDimension) }
                }
            } finally {
                runCatching { retriever.release() }
            }
        }

    suspend fun loadImage(context: Context, uri: Uri, maxDimension: Int = UI_MAX_DIMENSION): Bitmap? =
        loadBitmap(imageKey(uri.toString(), maxDimension), maxDimension) { decodeImage(context, uri, maxDimension) }

    private suspend fun loadBitmap(key: String, maxDimension: Int, decode: () -> Bitmap?): Bitmap? {
        cache.get(key)?.let { return it }
        return decodeLocks[Math.floorMod(key.hashCode(), decodeLocks.size)].withLock {
            cache.get(key) ?: withContext(decoderDispatcher) {
                try {
                    decode()?.let { limitBitmap(it, maxDimension) }?.also { cache.put(key, it) }
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    private fun mediaKey(uri: String, isVideo: Boolean, maxDimension: Int): String = "${generation.value}:media:$maxDimension:$isVideo:$uri"

    private fun imageKey(uri: String, maxDimension: Int): String = "${generation.value}:image:$maxDimension:$uri"

    private fun decodeImage(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val target = targetSize(info.size.width, info.size.height, maxDimension)
                if (target.first != info.size.width || target.second != info.size.height) {
                    decoder.setTargetSize(
                        target.first,
                        target.second
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun decodeEmbedded(data: ByteArray, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        }
        return BitmapFactory.decodeByteArray(data, 0, data.size, options)
    }

    private fun sampleSize(width: Int, height: Int, maxDimension: Int): Int {
        var sample = 1
        while (width / sample > maxDimension || height / sample > maxDimension ||
            width.toLong() / sample * (height.toLong() / sample) > MAX_ARTWORK_PIXELS
        ) sample *= 2
        return sample
    }

    private fun limitBitmap(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val target = targetSize(bitmap.width, bitmap.height, maxDimension)
        if (target.first == bitmap.width && target.second == bitmap.height) return bitmap
        return Bitmap.createScaledBitmap(bitmap, target.first, target.second, true).also { bitmap.recycle() }
    }

    private fun targetSize(width: Int, height: Int, maxDimension: Int): Pair<Int, Int> {
        val dimensionScale = maxDimension.toDouble() / maxOf(width, height).coerceAtLeast(1)
        val pixelScale = sqrt(MAX_ARTWORK_PIXELS.toDouble() / (width.toDouble() * height.toDouble()))
        val scale = minOf(1.0, dimensionScale, pixelScale)
        return ((width * scale).roundToInt().coerceAtLeast(1)) to ((height * scale).roundToInt().coerceAtLeast(1))
    }
}
