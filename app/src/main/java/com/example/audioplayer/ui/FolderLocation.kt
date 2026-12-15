package com.example.audioplayer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.widget.Toast
import java.io.File

private const val MY_FILES = "com.sec.android.app.myfiles"

internal fun openFolderLocation(context: Context, folderUri: Uri) {
    fun launch(intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    val localPath = externalStoragePath(context, folderUri)
    if (localPath != null) {
        val myFiles = context.packageManager.getLaunchIntentForPackage(MY_FILES)
        if (myFiles != null && launch(myFiles.apply {
                action = "samsung.myfiles.intent.action.LAUNCH_MY_FILES"
                putExtra("samsung.myfiles.intent.extra.START_PATH", localPath)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            })) return
    }

    val open = Intent(Intent.ACTION_VIEW)
        .setDataAndType(folderUri, DocumentsContract.Document.MIME_TYPE_DIR)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (launch(open)) return

    val browse = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, folderUri)
    if (!launch(browse)) {
        Toast.makeText(context, "이 폴더를 열 수 있는 파일 앱을 찾지 못했습니다.", Toast.LENGTH_SHORT).show()
    }
}

@Suppress("DEPRECATION")
private fun externalStoragePath(context: Context, uri: Uri): String? {
    if (uri.authority != "com.android.externalstorage.documents") return null
    val documentId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
    val separator = documentId.indexOf(':')
    if (separator < 0) return null
    val volumeId = documentId.substring(0, separator)
    val relative = documentId.substring(separator + 1)
    if (relative.startsWith('/') || relative.split('/').any { it == ".." || it == "." }) return null

    val root = if (volumeId == "primary") Environment.getExternalStorageDirectory()
    else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.getSystemService(StorageManager::class.java)?.storageVolumes
            ?.firstOrNull { it.uuid?.equals(volumeId, ignoreCase = true) == true }?.directory
    } else null
    return root?.let { File(it, relative).path }
}
