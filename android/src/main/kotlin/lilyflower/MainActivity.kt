package lilyflower

import android.Manifest.permission.*
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var revision by mutableIntStateOf(0)
    private var active by mutableStateOf(false)
    private val main = Handler(Looper.getMainLooper())
    private val changed = Runnable { revision++ }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            main.removeCallbacks(changed)
            main.postDelayed(changed, 600L)
        }
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        revision++
    }
    private var approval: CompletableDeferred<Boolean>? = null
    private val legacyWrite = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        approval?.complete(it)
    }
    private val mediaConsent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        approval?.complete(it.resultCode == RESULT_OK)
    }
    private var folderRequest: CompletableDeferred<Uri?>? = null
    private val folderConsent = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        folderRequest?.complete(it)
    }

    /** Android 10 only. The grant is temporary; never persist folder access. */
    internal suspend fun approveFolder(initial: Uri) = withContext(Dispatchers.Main.immediate) {
        check(Build.VERSION.SDK_INT == 29 && folderRequest == null)
        val result = CompletableDeferred<Uri?>()
        folderRequest = result
        try {
            folderConsent.launch(initial)
            result.await()
        } finally {
            folderRequest = null
        }
    }

    /** Only file actions request write access. Browsing never needs it. */
    internal suspend fun approve(request: PendingIntent? = null) = withContext(Dispatchers.Main.immediate) {
        check(approval == null)
        val result = CompletableDeferred<Boolean>()
        approval = result
        try {
            if (request != null) {
                mediaConsent.launch(IntentSenderRequest.Builder(request).build())
            } else {
                check(Build.VERSION.SDK_INT <= 28)
                legacyWrite.launch(WRITE_EXTERNAL_STORAGE)
            }
            result.await()
        } finally {
            approval = null
        }
    }
    private val prefs by lazy { getSharedPreferences("gallery", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val platform = AndroidPlatform(this)
        setContent { Lilyflower(platform, revision, active) }
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver("content://${MediaStore.AUTHORITY}".toUri(), true, observer)
    }

    override fun onResume() {
        super.onResume()
        active = true
        revision++
    }

    override fun onStop() {
        active = false
        main.removeCallbacks(changed)
        contentResolver.unregisterContentObserver(observer)
        super.onStop()
    }

    fun granted(permission: String) = checkSelfPermission(permission) == PERMISSION_GRANTED

    fun accessLevel(): Access {
        if (Build.VERSION.SDK_INT < 33) return if (granted(READ_EXTERNAL_STORAGE)) Access.Full else Access.None
        val photos = granted(READ_MEDIA_IMAGES)
        val videos = granted(READ_MEDIA_VIDEO)
        return when {
            photos && videos -> Access.Full
            photos || videos || (Build.VERSION.SDK_INT >= 34 && granted(READ_MEDIA_VISUAL_USER_SELECTED)) ->
                Access.Limited
            else -> Access.None
        }
    }

    fun askForMedia() {
        val required = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
            else -> arrayOf(READ_EXTERNAL_STORAGE)
        }
        if (prefs.getBoolean("requested", false) && accessLevel() == Access.None &&
            required.none(::shouldShowRequestPermissionRationale)
        ) {
            appSettings()
        } else {
            prefs.edit { putBoolean("requested", true) }
            permissions.launch(required)
        }
    }

    fun appSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
    }
}
