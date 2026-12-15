package com.example.audioplayer.data

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.Closeable
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 한국어 곡명/파일명 표시 번역. 실제 파일과 저장된 원문은 수정하지 않습니다. */
class TrackNameTranslator(
    context: Context,
    private val phoneAi: PhoneTrackTranslation? = null,
    private val directAi: DirectTrackTranslation? = null
) : Closeable {
    private val overrides = NameOverrides.preferences(context.applicationContext)
    private val cache = TrackTranslationCache.get(context)
    private val languageIdentifier = lazy<LanguageIdentifier> { LanguageIdentification.getClient() }
    private val translators = ConcurrentHashMap<String, Translator>()
    private val modelLocks = ConcurrentHashMap<String, Mutex>()
    private val downloadedLanguages = ConcurrentHashMap.newKeySet<String>()
    private val requestLocks = Array(32) { Mutex() }
    private val _appliedChanges = MutableStateFlow(0L)
    val appliedChanges = _appliedChanges.asStateFlow()

    suspend fun translateName(
        original: String,
        relatedName: String? = null,
        isFolder: Boolean = false,
        automatic: Boolean = true,
        targetId: String? = null
    ): TranslatedTrackName = withContext(Dispatchers.Default) {
        val unchanged = TranslatedTrackName(original)
        val parts = nameParts(original, isFolder)
        val text = parts.text
        val manualKey = effectiveOverrideKey(original, relatedName, isFolder, targetId)
        readOverride(manualKey, original, parts)?.let {
            if (automatic || it.manual) return@withContext it
        }
        if (!automatic || !TrackTitleOutput.needsTranslation(text)) return@withContext unchanged
        val titleContext = relatedContext(relatedName, text)
        val key = automaticKey(text, titleContext, isFolder)
        val preferred = translateCached(key, text) { generate(text, titleContext, isFolder, retry = false) }
        val fallback = if (preferred == null && (directAi != null || phoneAi != null)) {
            translateCached(offlineKey(text, isFolder), text) {
                translateOffline(text)?.let { TrackTitleOutput.decode(it, text) }
            }
        } else null
        val title = preferred ?: fallback
        readOverride(effectiveOverrideKey(original, relatedName, isFolder, targetId), original, parts)
            ?: title?.let { TranslatedTrackName(parts.withTranslation(it), if (fallback != null) "Google 번역" else attribution) }
            ?: unchanged
    }

    internal fun canRetranslate(original: String, isFolder: Boolean): Boolean =
        TrackTitleOutput.needsTranslation(nameParts(original, isFolder).text)

    internal suspend fun retranslateName(original: String, relatedName: String?, isFolder: Boolean, previous: String, targetId: String?): AlternativeTranslation? {
        val parts = nameParts(original, isFolder)
        val text = parts.text
        if (!TrackTitleOutput.needsTranslation(text)) return null
        val previousTranslation = previous.takeIf { it != original }
            ?.let(parts::translationBody)?.let { TrackTitleOutput.stripModelDecorations(it, text) }
        val generated = generate(text, relatedContext(relatedName, text), isFolder, retry = true, previousTranslation = previousTranslation?.take(240))
        val alternate = if ((directAi != null || phoneAi != null) && (generated == previousTranslation || generated == null)) {
            withTimeoutOrNull(10_000L) {
                translateOffline(text)?.let { TrackTitleOutput.decode(it, text) }
                    ?.takeIf { it != text && it != previousTranslation }
            }
        } else null
        val result = alternate ?: generated ?: return null
        val displayed = if (result == text) TranslatedTrackName(original)
            else TranslatedTrackName(parts.withTranslation(result), if (alternate != null) "Google 번역" else attribution)
        return AlternativeTranslation(displayed, overrideKey(original, relatedName, isFolder, targetId))
    }

    internal fun applyAlternative(alternative: AlternativeTranslation) {
        val result = alternative.result
        val json = JSONObject().put("text", result.text).put("attribution", result.attribution).put("manual", result.manual)
        overrides.edit().putString(alternative.key, json.toString()).apply()
        refreshOverrides()
    }

    internal fun editBody(original: String, displayed: String, isFolder: Boolean): String =
        nameParts(original, isFolder).translationBody(displayed)

    internal fun saveManualName(original: String, relatedName: String?, isFolder: Boolean, input: String, targetId: String?) {
        val text = input.trim()
        if (text.isBlank() || text.length > 512 || text.any(Char::isISOControl)) return
        val result = TranslatedTrackName(nameParts(original, isFolder).withTranslation(text), "직접 수정", manual = true)
        applyAlternative(AlternativeTranslation(result, overrideKey(original, relatedName, isFolder, targetId)))
    }

    internal fun hasOverride(original: String, relatedName: String?, isFolder: Boolean, targetId: String?): Boolean =
        readOverride(effectiveOverrideKey(original, relatedName, isFolder, targetId), original, nameParts(original, isFolder)) != null

    internal fun resetName(original: String, relatedName: String?, isFolder: Boolean, targetId: String?) {
        val key = overrideKey(original, relatedName, isFolder, targetId)
        val editor = overrides.edit()
        if (targetId != null && overrides.contains(overrideKey(original, relatedName, isFolder, null))) {
            editor.putString(key, JSONObject().put("text", original).put("reset", true).toString())
        } else editor.remove(key)
        editor.apply()
        refreshOverrides()
    }

    internal fun refreshOverrides() { _appliedChanges.update { it + 1 } }

    internal fun cachedDisplayName(original: String, relatedName: String?, isFolder: Boolean, automatic: Boolean, targetId: String?): String? {
        val parts = nameParts(original, isFolder)
        readOverride(effectiveOverrideKey(original, relatedName, isFolder, targetId), original, parts)?.let {
            if (automatic || it.manual) return it.text
        }
        val text = parts.text
        if (!automatic || !TrackTitleOutput.needsTranslation(text)) return null
        val key = automaticKey(text, relatedContext(relatedName, text), isFolder)
        val value = usableTranslation(cache[key], text) ?: usableTranslation(cache[offlineKey(text, isFolder)], text)
        return value?.let(parts::withTranslation)
    }

    private suspend fun translateCached(key: String, original: String, generate: suspend () -> String?): String? {
        val saved = cache[key]
        if (saved != null) return usableTranslation(saved, original)
        return requestLocks[Math.floorMod(key.hashCode(), requestLocks.size)].withLock {
            val cached = cache[key]
            if (cached != null) usableTranslation(cached, original)
            else usableTranslation(generate(), original)?.also { cache.store(key, it) }
        }
    }

    private fun usableTranslation(candidate: String?, original: String): String? =
        candidate?.let { TrackTitleOutput.stripModelDecorations(it, original) }
            ?.takeIf { it.isNotBlank() && it != original }

    private fun offlineKey(text: String, isFolder: Boolean): String =
        cacheKey(if (isFolder) "offline-title-v2-folder" else "offline-title-v2", text, null)

    private fun automaticKey(text: String, titleContext: String?, isFolder: Boolean): String {
        val mode = when {
            directAi != null -> "hy-mt3-int8-title-v1"
            phoneAi != null -> "gemini-nano-title-v2"
            else -> return offlineKey(text, isFolder)
        }
        return cacheKey(if (isFolder) "$mode-folder" else mode, text, titleContext.takeIf { phoneAi != null && directAi == null })
    }

    private suspend fun generate(
        text: String,
        context: String?,
        isFolder: Boolean,
        retry: Boolean,
        previousTranslation: String? = null
    ): String? = when {
        directAi != null -> directAi.translate(text, isFolder, retry, context, previousTranslation)
        phoneAi != null -> phoneAi.translate(text, context, retry, previousTranslation)
        else -> translateOffline(text)?.let { TrackTitleOutput.decode(it, text) ?: text }
    }

    private val attribution: String
        get() = when {
            directAi != null -> "Hy-MT3 번역"
            phoneAi != null -> "Gemini 번역"
            else -> "Google 번역"
        }

    private fun nameParts(original: String, isFolder: Boolean): TrackNameParts {
        if (!isFolder) return splitTrackName(original)
        val hiddenPrefix = ".".takeIf { original.startsWith('.') }.orEmpty()
        return TrackNameParts(hiddenPrefix, original.removePrefix(hiddenPrefix), "")
    }

    private fun relatedContext(relatedName: String?, text: String): String? =
        relatedName?.let { splitTrackName(it).text.take(240) }?.takeIf { it.isNotBlank() && !it.equals(text, ignoreCase = true) }

    private fun overrideKey(original: String, relatedName: String?, isFolder: Boolean, targetId: String?): String {
        val mode = if (isFolder) "chosen-folder" else "chosen-track"
        return NameOverrides.PREFIX + cacheKey(if (targetId == null) mode else "$mode:$targetId", original, relatedName)
    }

    private fun effectiveOverrideKey(original: String, relatedName: String?, isFolder: Boolean, targetId: String?): String {
        val scoped = overrideKey(original, relatedName, isFolder, targetId)
        return if (targetId == null || overrides.contains(scoped)) scoped else overrideKey(original, relatedName, isFolder, null)
    }

    private fun readOverride(key: String, original: String, parts: TrackNameParts): TranslatedTrackName? {
        val stored = overrides.getString(key, null) ?: return null
        return runCatching {
            val json = JSONObject(stored)
            if (json.optBoolean("reset")) return@runCatching null
            val saved = json.getString("text")
            val source = json.optString("attribution", "").takeIf { it.isNotBlank() }
            if (json.optBoolean("manual")) return@runCatching TranslatedTrackName(saved, "직접 수정", manual = true)
            if (source == null || saved == original) return@runCatching TranslatedTrackName(saved, source)
            val body = parts.translationBody(saved)
            val cleaned = TrackTitleOutput.stripModelDecorations(body, parts.text)
            when {
                cleaned.isBlank() -> null
                cleaned == body -> TranslatedTrackName(saved, source)
                else -> TranslatedTrackName(parts.withTranslation(cleaned), source)
            }
        }.getOrNull()
    }

    private suspend fun translateOffline(text: String): String? {
        try {
            val sourceLanguage = if (KANA.containsMatchIn(text)) TranslateLanguage.JAPANESE
                else TranslateLanguage.fromLanguageTag(languageIdentifier.value.identifyLanguage(text).awaitResult()) ?: return text
            if (sourceLanguage == TranslateLanguage.KOREAN) return text

            val translator = translatorFor(sourceLanguage)
            val result = translator.translate(text).awaitResult().trim()
            return result.ifBlank { text }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
    }

    private suspend fun translatorFor(sourceLanguage: String): Translator {
        val translator = translators.computeIfAbsent(sourceLanguage) {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(sourceLanguage)
                .setTargetLanguage(TranslateLanguage.KOREAN)
                .build()
            Translation.getClient(options)
        }
        modelLocks.computeIfAbsent(sourceLanguage) { Mutex() }.withLock {
            if (sourceLanguage !in downloadedLanguages) {
                translator.downloadModelIfNeeded(
                    DownloadConditions.Builder().requireWifi().build()
                ).awaitResult()
                downloadedLanguages += sourceLanguage
            }
        }
        return translator
    }

    private fun cacheKey(provider: String, text: String, titleContext: String?): String {
        val request = JSONObject().put("provider", provider)
            .put("text", text).put("context", titleContext.orEmpty())
        val hash = MessageDigest.getInstance("SHA-256").digest(request.toString().toByteArray(Charsets.UTF_8))
        return "v2:" + android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { result -> if (continuation.isActive) continuation.resume(result) }
        addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWithException(error) }
        addOnCanceledListener { if (continuation.isActive) continuation.cancel() }
    }

    override fun close() {
        translators.values.forEach { runCatching { it.close() } }
        translators.clear()
        if (languageIdentifier.isInitialized()) runCatching { languageIdentifier.value.close() }
    }

    private companion object {
        val KANA = Regex("[ぁ-ゖァ-ヺ]")
    }
}

data class TranslatedTrackName(val text: String, val attribution: String? = null, val manual: Boolean = false)

internal data class AlternativeTranslation(val result: TranslatedTrackName, val key: String)
