package files.app

import android.content.Intent
import android.graphics.Color
import android.net.Uri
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

// folder: open this one. page: one of the shortcuts of the icon
class Start(val folder: String?, val page: String?)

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
    // Broken extras of another app must not end this one
    val folder = runCatching { intent.getStringExtra(EXTRA_FOLDER) }.getOrNull() ?: intent.data?.let { uri -> runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()?.let { pathOf(uri, it) } }
    return folder?.takeIf { ".." !in it.split('/') }
}

private fun startOf(intent: Intent): Start? {
    val page = runCatching { intent.getStringExtra(EXTRA_PAGE) }.getOrNull()?.takeIf { it in setOf(PAGE_SEARCH, PAGE_RECENT, PAGE_LOCKED) }
    return if (page != null) Start(null, page) else folderOf(intent)?.let { Start(it, null) }
}

// null: it is not a folder of the phone or of a card
fun pathOf(uri: Uri, id: String): String? {
    if (uri.authority != "com.android.externalstorage.documents") return null
    val storage = id.substringBefore(':').let { if (it == "primary") Environment.getExternalStorageDirectory().path else "/storage/$it" }
    val path = id.substringAfter(':', "").trim('/')
    return if (path.isEmpty()) storage else "$storage/$path"
}

class MainActivity : BaseActivity() {
    // From the home screen, or from another app that opens a folder
    private var start by mutableStateOf<Start?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        start = startOf(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) start = startOf(intent)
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
            val isIdle = { app.jobs.running.isEmpty() && app.notDone.isEmpty() }
            do {
                snapshotFlow(isIdle).first { it }
                // Long enough to read "3 copied", and for "Try again" to begin
                delay(1_500)
            } while (!isIdle())
            finish()
        }
    }
}
