package com.example.audioplayer.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.security.MessageDigest

enum class DirectModelPhase { MISSING, DOWNLOADING, WAITING_FOR_WIFI, VERIFYING, READY, FAILED }

data class DirectModelState(
    val phase: DirectModelPhase = DirectModelPhase.MISSING,
    val downloadedBytes: Long = 0,
    val error: String? = null
) {
    val inProgress: Boolean get() = phase in setOf(
        DirectModelPhase.DOWNLOADING, DirectModelPhase.WAITING_FOR_WIFI, DirectModelPhase.VERIFYING
    )
}

/** Downloads the Hy-MT3 model through Android and runs it locally through LiteRT. */
class DirectTrackTranslation(context: Context) : Closeable {
    private val app = context.applicationContext
    private val downloads = app.getSystemService(DownloadManager::class.java)
    private val prefs = app.getSharedPreferences("wave_hy_mt3_model", Context.MODE_PRIVATE)
    private val folder = app.getExternalFilesDir(MODEL_DIR)
    private val modelFile = folder?.let { File(it, MODEL_FILE) }
    private val pendingFile = folder?.let { File(it, PART_FILE) }
    private val modelLock = Mutex()
    private val inferenceLock = Mutex()
    private val _state = MutableStateFlow(DirectModelState())
    val state = _state.asStateFlow()
    private var engine: Engine? = null
    @Volatile private var initializationFailed = false
    @Volatile private var closed = false

    suspend fun startDownload() = withContext(Dispatchers.IO) {
        modelLock.withLock {
            initializationFailed = false
            refreshLocked()
            if (_state.value.phase == DirectModelPhase.READY || _state.value.inProgress) return@withLock
            val directory = folder
            val manager = downloads
            if (directory == null || manager == null) {
                fail("휴대폰 저장 공간을 열 수 없습니다.")
                return@withLock
            }
            if (directory.usableSpace < REQUIRED_SPACE_BYTES) {
                fail("모델과 실행 캐시를 위해 휴대폰 저장 공간을 4GB 이상 확보해 주세요.")
                return@withLock
            }
            try {
                pendingFile?.delete()
                val request = DownloadManager.Request(Uri.parse(MODEL_URL))
                    .setTitle("Wave 오프라인 번역 모델")
                    .setDescription("Hy-MT3 번역 전용 모델")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                    .setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI)
                    .setAllowedOverMetered(false)
                    .setAllowedOverRoaming(false)
                    .setDestinationInExternalFilesDir(app, MODEL_DIR, PART_FILE)
                val id = manager.enqueue(request)
                if (!prefs.edit().putLong(DOWNLOAD_ID, id).commit()) {
                    manager.remove(id)
                    fail("다운로드를 저장하지 못했습니다.")
                    return@withLock
                }
                _state.value = DirectModelState(DirectModelPhase.DOWNLOADING)
            } catch (_: Exception) {
                fail("다운로드를 시작하지 못했습니다.")
            }
        }
    }

    suspend fun cancelDownload() = withContext(Dispatchers.IO) {
        modelLock.withLock {
            val id = prefs.getLong(DOWNLOAD_ID, -1)
            if (id < 0) return@withLock
            forgetDownload(id)
            pendingFile?.delete()
            _state.value = DirectModelState()
        }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        modelLock.withLock { refreshLocked() }
    }

    private suspend fun refreshLocked() {
        val file = modelFile
        if (file != null && file.length() == MODEL_BYTES && isVerified(file)) {
            if (!initializationFailed) _state.value = DirectModelState(DirectModelPhase.READY)
            return
        }
        val id = prefs.getLong(DOWNLOAD_ID, -1)
        val manager = downloads
        if (id < 0 || manager == null) {
            if (_state.value.phase == DirectModelPhase.READY || _state.value.inProgress) {
                _state.value = DirectModelState()
                inferenceLock.withLock {
                    runCatching { engine?.close() }
                    engine = null
                }
            }
            return
        }
        var status = DownloadManager.STATUS_FAILED
        var bytes = 0L
        var reason = 0
        try {
            manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                if (cursor.moveToFirst()) {
                    status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    bytes = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                }
            }
            when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> verifyAndInstall(id)
                DownloadManager.STATUS_FAILED -> {
                    forgetDownload(id)
                    pendingFile?.delete()
                    fail(if (reason == DownloadManager.ERROR_INSUFFICIENT_SPACE) "저장 공간이 부족합니다."
                        else "모델을 받지 못했습니다. Wi-Fi 연결을 확인하고 다시 시도해 주세요.")
                }
                DownloadManager.STATUS_PAUSED -> {
                    val waiting = reason == DownloadManager.PAUSED_WAITING_FOR_NETWORK ||
                        reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI
                    _state.value = DirectModelState(
                        if (waiting) DirectModelPhase.WAITING_FOR_WIFI else DirectModelPhase.DOWNLOADING, bytes
                    )
                }
                else -> _state.value = DirectModelState(DirectModelPhase.DOWNLOADING, bytes)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            fail("다운로드 상태를 확인하지 못했습니다. 다시 시도해 주세요.")
        }
    }

    private suspend fun isVerified(file: File): Boolean {
        val stamp = file.lastModified()
        if (prefs.getLong(VERIFIED_FILE_STAMP, -1L) == stamp) return true
        val hashMatches = try {
            validHash(file)
        } catch (_: java.io.IOException) {
            false
        }
        return hashMatches && file.lastModified() == stamp &&
            prefs.edit().putLong(VERIFIED_FILE_STAMP, stamp).commit()
    }

    private suspend fun verifyAndInstall(id: Long) {
        val candidate = pendingFile
        val destination = modelFile
        _state.value = DirectModelState(DirectModelPhase.VERIFYING, MODEL_BYTES)
        val verified = candidate != null && candidate.length() == MODEL_BYTES && validHash(candidate)
        if (!verified || destination == null || !candidate.renameTo(destination)) {
            forgetDownload(id)
            candidate?.delete()
            fail("다운로드한 모델을 확인하지 못했습니다. 다시 받아 주세요.")
            return
        }
        val saved = prefs.edit().putLong(VERIFIED_FILE_STAMP, destination.lastModified()).remove(DOWNLOAD_ID).commit()
        runCatching { downloads?.remove(id) }
        _state.value = if (saved) DirectModelState(DirectModelPhase.READY)
            else DirectModelState(DirectModelPhase.FAILED, error = "모델을 저장하지 못했습니다.")
    }

    private fun forgetDownload(id: Long) {
        runCatching { downloads?.remove(id) }
        prefs.edit().remove(DOWNLOAD_ID).apply()
    }

    private suspend fun validHash(file: File): Boolean {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) } == MODEL_SHA256
    }

    suspend fun translate(
        text: String,
        isFolder: Boolean = false,
        retry: Boolean = false,
        relatedName: String? = null,
        previousTranslation: String? = null
    ): String? = withContext(Dispatchers.IO) {
        inferenceLock.withLock {
            if (closed || _state.value.phase != DirectModelPhase.READY) return@withLock null
            val model = modelFile ?: return@withLock null
            val runner = engine ?: try {
                openEngine(model).also { engine = it }
            } catch (_: Exception) {
                initializationFailed = true
                fail("휴대폰에서 모델을 열지 못했습니다. 앱을 다시 열어 시도해 주세요.")
                return@withLock null
            } catch (_: LinkageError) {
                initializationFailed = true
                fail("이 기기에서 Wave의 AI 엔진을 열 수 없습니다.")
                return@withLock null
            }
            try {
                val config = ConversationConfig(
                    samplerConfig = if (retry) SamplerConfig(topK = 8, topP = 0.8, temperature = 0.35)
                        else SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
                    automaticToolCalling = false,
                    maxOutputToken = if (text.length > 144) 512 else 192
                )
                val prompt = if (retry) {
                    val kind = if (isFolder) "folder name" else "music or video title"
                    val context = relatedName?.let { "Use the related name «$it» only as context. " }.orEmpty()
                    val previous = previousTranslation?.let { "Try wording different from «$it» if equally accurate. " }.orEmpty()
                    "Translate the $kind below into natural Korean. Keep the exact meaning and preserve names and numbers. " +
                        "$context${previous}Output only the translated name. Do not add a label, numbering, or quotation marks.\n\n$text"
                } else {
                    val kind = if (isFolder) "folder name" else "text"
                    "Translate the following $kind into Korean. Output only the translation without explanation.\n\n$text"
                }
                val result = runner.createConversation(config).use {
                    it.sendMessage(prompt).toString()
                }
                TrackTitleOutput.decode(result, text)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun openEngine(model: File): Engine {
        val runner = Engine(EngineConfig(
            modelPath = model.path,
            backend = Backend.CPU(),
            maxNumTokens = 2_048,
            cacheDir = app.cacheDir.path
        ))
        try {
            runner.initialize()
            return runner
        } catch (error: Throwable) {
            runCatching { runner.close() }
            throw error
        }
    }

    private fun fail(message: String) { _state.value = DirectModelState(DirectModelPhase.FAILED, error = message) }

    override fun close() {
        closed = true
        releaseEngine()
    }

    fun releaseEngine() {
        CoroutineScope(Dispatchers.IO).launch {
            inferenceLock.withLock {
                runCatching { engine?.close() }
                engine = null
            }
        }
    }

    companion object {
        const val MODEL_BYTES = 1_827_115_008L
        private const val REQUIRED_SPACE_BYTES = 4_000_000_000L
        private const val MODEL_DIR = "wave-models"
        private const val MODEL_FILE = "hy-mt3-1.8b-int8.litertlm"
        private const val PART_FILE = "hy-mt3-1.8b-int8.part"
        private const val DOWNLOAD_ID = "download_id"
        private const val VERIFIED_FILE_STAMP = "verified_file_stamp"
        private const val MODEL_SHA256 = "3f85ee21ad6b1b86991a5510ec4669098cea54763a9c46b6aad4d8936d265963"
        private const val MODEL_URL = "https://huggingface.co/litert-community/Hy-MT3-1.8B/resolve/" +
            "e5979123dc5c341fe7a1247585aa62109ee3b92b/Hy-MT3-1.8B_int8.litertlm"
    }
}
