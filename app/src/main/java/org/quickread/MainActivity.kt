package org.quickread

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    private fun hasStorageAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // write a crash into the App logs (saved immediately) before the app closes
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, ex ->
            try {
                val p = Prefs(applicationContext)
                val l = (listOf(System.currentTimeMillis() to "ERROR [crash] " + AppLog.describe(ex)) + p.logs()).take(300)
                p.saveLogs(l, now = true)
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(th, ex)
        }
        vm.setAccess(hasStorageAccess())
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            val ctx = LocalContext.current
            val theme by vm.theme.collectAsStateWithLifecycle()
            val opened by vm.opened.collectAsStateWithLifecycle()

            val legacyPerm = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { vm.setAccess(hasStorageAccess()) }

            val picker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) openUri(uri)
            }

            val requestAccess = {
                vm.addLog("Requested file access")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    // Android 11+: the single "All files access" switch.
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (e: Exception) {
                        startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                } else {
                    legacyPerm.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                }
            }

            val pick = {
                vm.addLog("Opened file picker")
                picker.launch(
                    arrayOf(
                        "application/pdf",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                        "text/*",
                        "application/json",
                        "image/*"
                    )
                )
            }

            GlassTheme(theme) {
                Box(Modifier.fillMaxSize()) {
                    AmbientBackground()
                    AnimatedContent(
                        targetState = opened,
                        transitionSpec = {
                            (fadeIn(tween(260)) + scaleIn(tween(260), initialScale = 0.96f)) togetherWith
                                (fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 1.03f))
                        },
                        label = "screen",
                        modifier = Modifier.fillMaxSize()
                    ) { doc ->
                        if (doc == null) {
                            HomeScreen(vm, requestAccess, pick)
                        } else {
                            ViewerScreen(doc, vm)
                        }
                    }
                    NoticeHost(Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.addLog("App opened")
        vm.resumeScan()
    }

    override fun onStop() {
        super.onStop()
        vm.addLog("App closed")
        vm.pauseScan()
    }

    override fun onResume() {
        super.onResume()
        // Coming back from the Settings screen after toggling the switch.
        vm.setAccess(hasStorageAccess())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        i ?: return
        if (i.action == Intent.ACTION_VIEW || i.action == Intent.ACTION_SEND) vm.addLog("Opened from another app")
        val uri: Uri? = when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                i.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri != null) openUri(uri)
    }

    private fun openUri(uri: Uri) {
        val d = docFromUri(this, uri)
        if (d == null) {
            vm.addLog("Unsupported file type tried")
            Notice.show("Unsupported file type")
        } else {
            vm.open(d)
        }
    }
}
