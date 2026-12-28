package files.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.lifecycleScope
import files.app.ui.AppTheme
import files.app.ui.FilesScreens
import files.app.ui.OutsideScreens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

const val EXTRA_FOLDER = "folder"

abstract class BaseActivity : ComponentActivity() {
    val app get() = application as FilesApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setBars(app.settings.light)
    }

    override fun onStart() {
        super.onStart()
        app.lookAgain()
    }

    @Composable
    protected fun Themed(content: @Composable () -> Unit) {
        LaunchedEffect(app.settings.light) { setBars(app.settings.light) }
        AppTheme(app.settings.light, content)
    }

    private fun setBars(light: Boolean) {
        val style = if (light) SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT) else SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(style, style)
    }
}

// From a shortcut, or the address that Android's own list of files gives to a folder: "primary:Download"
private fun folderOf(intent: Intent): String? {
    intent.getStringExtra(EXTRA_FOLDER)?.let { return it }
    val uri = intent.data?.takeIf { it.authority == "com.android.externalstorage.documents" } ?: return null
    val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
    val storage = id.substringBefore(':').let { if (it == "primary") Environment.getExternalStorageDirectory().path else "/storage/$it" }
    val path = id.substringAfter(':', "").trim('/')
    return if (".." in path.split('/')) null else if (path.isEmpty()) storage else "$storage/$path"
}

class MainActivity : BaseActivity() {
    // From the home screen, or from another app that opens a folder
    private var start by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        start = folderOf(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) start = folderOf(intent)
        setContent { Themed { FilesScreens(app, start) { start = null } } }
    }
}

// Opened by another app: a text, an archive, "Save to Files", or choosing a file
class OutsideActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Themed { OutsideScreens(app, this, intent) } }
    }

    fun finishAfterJobs() {
        lifecycleScope.launch {
            // The job is in the list a moment after it was started
            delay(100)
            snapshotFlow { app.jobs.running.isEmpty() }.first { it }
            // Long enough to read "3 copied"
            delay(1_500)
            finish()
        }
    }
}
