package com.example.audioplayer.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.Closeable

enum class PhoneTranslationStatus {
    CHECKING, DOWNLOADABLE, DOWNLOADING, READY, UNAVAILABLE, CHECK_FAILED,
    DOWNLOAD_FAILED, AICORE_MISSING, AICORE_DISABLED, AICORE_UPDATE_REQUIRED,
    SYSTEM_UPDATE_REQUIRED, STORAGE_LOW
}

class PhoneTrackTranslation(context: Context, private val isForeground: () -> Boolean) : Closeable {
    private val packageManager = context.applicationContext.packageManager
    private val model = lazy { Generation.getClient() }
    private val modelLock = Mutex()
    private val generationLock = Mutex()
    private val _status = MutableStateFlow(PhoneTranslationStatus.CHECKING)
    val status = _status.asStateFlow()
    private var nextInferenceAt = 0L

    suspend fun refresh() {
        if (!modelLock.tryLock()) return
        try {
            _status.value = checkModel()
        } finally {
            modelLock.unlock()
        }
    }

    suspend fun prepareModel() = modelLock.withLock {
        try {
            if (_status.value != PhoneTranslationStatus.READY) _status.value = PhoneTranslationStatus.CHECKING
            val current = checkModel()
            _status.value = current
            if (current != PhoneTranslationStatus.DOWNLOADABLE) return@withLock
            _status.value = PhoneTranslationStatus.DOWNLOADING
            val result = model.value.download().firstOrNull {
                it is DownloadStatus.DownloadFailed || it is DownloadStatus.DownloadCompleted
            }
            _status.value = when (result) {
                is DownloadStatus.DownloadCompleted -> PhoneTranslationStatus.READY
                is DownloadStatus.DownloadFailed -> statusForError(result.e, PhoneTranslationStatus.DOWNLOAD_FAILED)
                else -> PhoneTranslationStatus.DOWNLOAD_FAILED
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: GenAiException) {
            _status.value = statusForError(error, PhoneTranslationStatus.DOWNLOAD_FAILED)
        } catch (_: Exception) {
            _status.value = PhoneTranslationStatus.DOWNLOAD_FAILED
        }
    }

    private suspend fun checkModel(): PhoneTranslationStatus = try {
        when (withTimeoutOrNull(15_000L) { model.value.checkStatus() }) {
            FeatureStatus.AVAILABLE -> PhoneTranslationStatus.READY
            FeatureStatus.DOWNLOADABLE -> PhoneTranslationStatus.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> PhoneTranslationStatus.DOWNLOADING
            FeatureStatus.UNAVAILABLE -> aicoreStatus(PhoneTranslationStatus.UNAVAILABLE)
            else -> aicoreStatus(PhoneTranslationStatus.CHECK_FAILED)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: GenAiException) {
        statusForError(error, PhoneTranslationStatus.CHECK_FAILED)
    } catch (_: Exception) {
        aicoreStatus(PhoneTranslationStatus.CHECK_FAILED)
    }

    private fun statusForError(error: GenAiException, fallback: PhoneTranslationStatus): PhoneTranslationStatus =
        when (error.errorCode) {
            GenAiException.ErrorCode.AICORE_INCOMPATIBLE -> PhoneTranslationStatus.AICORE_UPDATE_REQUIRED
            GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE -> PhoneTranslationStatus.SYSTEM_UPDATE_REQUIRED
            GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE -> PhoneTranslationStatus.STORAGE_LOW
            GenAiException.ErrorCode.NOT_AVAILABLE, GenAiException.ErrorCode.NOT_SUPPORTED ->
                aicoreStatus(PhoneTranslationStatus.UNAVAILABLE)
            else -> aicoreStatus(fallback)
        }

    @Suppress("DEPRECATION")
    private fun aicoreStatus(fallback: PhoneTranslationStatus): PhoneTranslationStatus = try {
        val app = packageManager.getApplicationInfo("com.google.android.aicore", PackageManager.MATCH_DISABLED_COMPONENTS)
        if (app.enabled) fallback else PhoneTranslationStatus.AICORE_DISABLED
    } catch (_: PackageManager.NameNotFoundException) {
        PhoneTranslationStatus.AICORE_MISSING
    } catch (_: Exception) {
        fallback
    }

    suspend fun translate(
        text: String,
        relatedTitle: String?,
        retry: Boolean = false,
        previousTranslation: String? = null
    ): String? = generationLock.withLock {
        if (!isForeground() || _status.value != PhoneTranslationStatus.READY ||
            SystemClock.elapsedRealtime() < nextInferenceAt
        ) return@withLock null

        val names = JSONObject().put("title", text)
        relatedTitle?.let { names.put("alternate_title", it) }
        previousTranslation?.let { names.put("previous_translation", it) }
        val instructions = if (retry) TrackTitleOutput.INSTRUCTIONS +
            " Keep every part of the source title and rephrase previous_translation when the same meaning can be preserved."
        else TrackTitleOutput.INSTRUCTIONS
        val request = generateContentRequest(SystemInstruction(instructions), TextPart(names.toString())) {
            temperature = if (retry) 0.4f else 0.1f
            maxOutputTokens = if (text.length > 144) 384 else 128
        }
        try {
            val result = withTimeoutOrNull(12_000L) {
                model.value.generateContent(request).candidates.firstOrNull()?.text
            }?.trim()
            if (result == null) {
                nextInferenceAt = SystemClock.elapsedRealtime() + 4_000L
                return@withLock null
            }
            TrackTitleOutput.decode(result, text)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: GenAiException) {
            val fallbackDelay = when (error.errorCode) {
                GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> 3_600_000L
                GenAiException.ErrorCode.BUSY -> 4_000L
                else -> 1_000L
            }
            val retryDelay = error.retryDelay.toMillis().takeIf { it > 0 }?.coerceAtMost(86_400_000L)
            nextInferenceAt = SystemClock.elapsedRealtime() + (retryDelay ?: fallbackDelay)
            null
        } catch (_: Exception) {
            nextInferenceAt = SystemClock.elapsedRealtime() + 4_000L
            null
        }
    }

    override fun close() {
        if (model.isInitialized()) runCatching { model.value.close() }
    }

}
