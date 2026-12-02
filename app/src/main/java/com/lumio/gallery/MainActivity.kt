package com.lumio.gallery

import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.Intent
import com.lumio.gallery.widget.WidgetPhotos
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lumio.gallery.ui.GalleryApp
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.theme.LumioTheme

class MainActivity : FragmentActivity() {
    internal var inPip by mutableStateOf(false)
        private set

    override fun onPictureInPictureModeChanged(inPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(inPictureInPictureMode, newConfig)
        inPip = inPictureInPictureMode
    }

    private var widgetRequest by mutableStateOf<Intent?>(null)

    private var backupRequest by mutableStateOf<Intent?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == com.lumio.gallery.backup.ACTION_OPEN_BACKUP) {
            setIntent(intent)
            backupRequest = intent
        }
        if (WidgetPhotos.requestedPhoto(intent) != null) {
            setIntent(intent)
            widgetRequest = intent
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if(event.keyCode==android.view.KeyEvent.KEYCODE_VOLUME_UP && event.action==android.view.KeyEvent.ACTION_DOWN) com.lumio.gallery.ui.screens.VideoPlaybackKeys.unmute?.invoke()
        return super.dispatchKeyEvent(event)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.decorView.isHapticFeedbackEnabled = false
        com.lumio.gallery.ui.theme.Appearance.load(this)
        if (WidgetPhotos.requestedPhoto(intent) != null) widgetRequest = intent
        if (intent.action == com.lumio.gallery.backup.ACTION_OPEN_BACKUP) backupRequest = intent
        setContent {
            LumioTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Root(widgetRequest, {
                        widgetRequest = null
                        setIntent(Intent(this@MainActivity, MainActivity::class.java))
                    }, backupRequest) {
                        backupRequest = null
                        setIntent(Intent(this@MainActivity, MainActivity::class.java))
                    }
                }
            }
        }
    }
}

private val libraryPermissions = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

@Composable
private fun Root(widgetRequest: Intent?, onWidgetRequestHandled: () -> Unit, backupRequest: Intent?, onBackupRequestHandled: () -> Unit) {
    val ctx = LocalContext.current
    val vm: GalleryViewModel = viewModel()
    fun hasAccess() = libraryPermissions.any {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

    fun accessMask() = libraryPermissions.foldIndexed(0) { index, mask, permission ->
        if (ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED)
            mask or (1 shl index) else mask
    }
    var lastAccess by remember { mutableStateOf(accessMask()) }
    var granted by remember { mutableStateOf(hasAccess()) }
    fun refreshAccess() {
        val access = accessMask()
        granted = access != 0
        val changed = access != lastAccess
        lastAccess = access
        val partial = Build.VERSION.SDK_INT >= 34 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        if (granted || changed) vm.refresh(force = changed || partial)
        if (changed || partial || !granted) com.lumio.gallery.widget.WidgetPhotos.clearAndRefresh(ctx)
        else com.lumio.gallery.widget.WidgetPhotos.refresh(ctx)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshAccess() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshAccess()
    }

    if (granted) {
        GalleryApp(vm, widgetRequest, onWidgetRequestHandled, backupRequest, onBackupRequestHandled)
    } else {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.height(72.dp))
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.label_permission_explanation),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = { launcher.launch(libraryPermissions + Manifest.permission.ACCESS_MEDIA_LOCATION) }) { Text(stringResource(R.string.label_allow_access)) }
        }
    }
}
