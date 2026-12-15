package com.example.audioplayer

import android.app.PictureInPictureParams
import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.audioplayer.ui.AudioPlayerApp
import com.example.audioplayer.ui.theme.AudioPlayerTheme

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private var pipEligible = false
    private var pipAutoEnter = false
    private var pipRatio = Rational(16, 9)
    var isPipMode by mutableStateOf(false)
        private set
    var playerOpenRequest by mutableIntStateOf(0)
        private set

    val supportsPip by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
    private var pipBounds: android.graphics.Rect? = null

    fun updatePipBounds(rect: android.graphics.Rect) {
        if (rect.isEmpty || rect == pipBounds || isPipMode) return
        pipBounds = rect
        updatePipEligibility(pipEligible, pipAutoEnter, pipRatio)
    }

    fun consumePlayerRequest() { playerOpenRequest = 0 }

    private fun handlePlayerIntent(intent: Intent?) {
        if (intent?.action == "${packageName}.OPEN_PLAYER") {
            playerOpenRequest += 1
            intent.action = null
        }
    }

    fun updatePipEligibility(eligible: Boolean, autoEnter: Boolean, ratio: Rational) {
        pipEligible = eligible
        pipAutoEnter = autoEnter
        pipRatio = ratio
        if (supportsPip) {
            val params = PictureInPictureParams.Builder().setAspectRatio(pipRatio).apply {
                pipBounds?.let { setSourceRectHint(it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAutoEnterEnabled(autoEnter)
            }.build()
            setPictureInPictureParams(params)
        }
    }

    fun enterPip() {
        if (supportsPip && pipEligible && !isFinishing && !isPipMode) {
            val entered = runCatching {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(pipRatio).setSourceRectHint(pipBounds).build())
            }.getOrDefault(false)
            if (!entered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                android.widget.Toast.makeText(this, "Android 설정에서 Wave의 화면 속 화면 권한을 확인하세요.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O..Build.VERSION_CODES.R && pipAutoEnter) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isPipMode = isInPictureInPictureMode
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handlePlayerIntent(intent)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            AudioPlayerTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { AudioPlayerApp() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePlayerIntent(intent)
    }
}
