// The window that other apps open: a text, an archive, "Save to Files", or choosing a file for them
package files.app.ui

import files.app.data.isPdf
import android.app.Activity
import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import files.app.FilesApp
import files.app.OutsideActivity
import files.app.R
import files.app.data.Item
import files.app.data.PhonePlace
import files.app.data.Place
import files.app.data.Trouble
import files.app.data.isArchive
import files.app.data.mimeOf
import files.app.data.safePath
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Files that another app gave to this one. They can be read, nothing else.
class GivenPlace(private val resolver: ContentResolver, uris: List<Uri>) : Place {
    override val id = "given"
    private val all = LinkedHashMap<String, Pair<Uri, Item>>()

    init {
        for (uri in uris) {
            // Only addresses that belong to another app: with "file:" somebody could make this app copy its own secrets
            if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.orEmpty().substringAfterLast('@').startsWith("files.app")) continue
            var name = uri.lastPathSegment.orEmpty()
            var size = -1L
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                    if (it.moveToFirst()) {
                        it.getString(0)?.let { given -> name = given }
                        if (!it.isNull(1)) size = it.getLong(1)
                    }
                }
            } catch (_: RuntimeException) {
                // Then only the address is known
            }
            // It comes from another app, so it must not lead anywhere
            val clean = safePath(name)?.substringAfterLast('/') ?: "file"
            val free = files.app.data.freeName(clean, false) { it in all }
            // Some apps tell a wrong size. The end of the file is what counts.
            all[free] = uri to Item(this, free, free, false, size, -1)
        }
    }

    fun open(path: String) = all[path]?.let { resolver.openFileDescriptor(it.first, "r") }

    fun items() = all.values.map { it.second.copy(size = -1) }
    fun first() = all.values.firstOrNull()
    override fun canChange(path: String) = false
    override fun list(path: String) = items()
    override fun item(path: String) = all[path]?.second
    override fun read(path: String): InputStream = try {
        all[path]?.let { resolver.openInputStream(it.first) } ?: throw FileNotFoundException(path)
    } catch (e: RuntimeException) {
        throw IOException(e)
    }

    private fun never(): Nothing = throw Trouble(R.string.read_only)
    override fun write(path: String, sync: Boolean): OutputStream = never()
    override fun makeFolder(path: String): Unit = never()
    override fun rename(from: String, to: String): Unit = never()
    override fun remove(path: String): Unit = never()
    override fun setTime(path: String, time: Long): Unit = never()
}

// A piece of text, such as a selected part of a web page. It becomes a file.
class GivenText(title: String?, private val text: ByteArray, whole: String) : Place {
    override val id = "text"
    private val item: Item

    init {
        // Its title, or the beginning of the text
        val words = listOf(title.orEmpty(), whole).firstNotNullOfOrNull { given -> given.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } }.orEmpty()
        val short = if (words.length <= 40) words else words.take(40).substringBeforeLast(' ').ifEmpty { words.take(40) }
        val name = files.app.data.cleanName(short, ".txt") ?: "text.txt"
        item = Item(this, name, name, false, text.size.toLong(), -1)
    }

    override fun canChange(path: String) = false
    override fun list(path: String) = listOf(item)
    override fun item(path: String) = item.takeIf { it.path == path }
    override fun read(path: String): InputStream = text.inputStream()
    private fun never(): Nothing = throw Trouble(R.string.read_only)
    override fun write(path: String, sync: Boolean): OutputStream = never()
    override fun makeFolder(path: String): Unit = never()
    override fun rename(from: String, to: String): Unit = never()
    override fun remove(path: String): Unit = never()
    override fun setTime(path: String, time: Long): Unit = never()
}

private fun givenText(intent: Intent): GivenText? {
    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() } ?: return null
    val title = (intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT) ?: intent.getCharSequenceExtra(Intent.EXTRA_TITLE))?.toString()
    return GivenText(title, text.toByteArray(), text)
}

// The second entry in the share menu, an alias in the manifest
private const val LOCK_AWAY = "files.app.LockAwayActivity"

private sealed interface Wish {
    class Save(val items: List<Item>) : Wish
    class Lock(val items: List<Item>) : Wish
    class View(val place: GivenPlace) : Wish
    class Pick(val many: Boolean, val type: String) : Wish
    data object Nothing : Wish
}

private fun wishOf(app: FilesApp, intent: Intent): Wish {
    fun streams(): List<Uri> = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
        IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
    } else {
        listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
    }
    return when (intent.action) {
        Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
            // With a file, the text is only a word about it
            val items = GivenPlace(app.contentResolver, streams()).items().ifEmpty { givenText(intent)?.list("").orEmpty() }
            if (items.isEmpty()) Wish.Nothing else if (intent.component?.className == LOCK_AWAY) Wish.Lock(items) else Wish.Save(items)
        }
        Intent.ACTION_VIEW -> GivenPlace(app.contentResolver, listOfNotNull(intent.data)).let { if (it.first() == null) Wish.Nothing else Wish.View(it) }
        Intent.ACTION_GET_CONTENT -> Wish.Pick(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false), intent.type ?: "*/*")
        else -> Wish.Nothing
    }
}

@Composable
fun OutsideScreens(app: FilesApp, activity: OutsideActivity, intent: Intent) {
    val shell = rememberShell(app)
    var wish by remember { mutableStateOf<Wish?>(null) }
    LaunchedEffect(Unit) { wish = withContext(Dispatchers.IO) {
            try {
                wishOf(app, intent)
            } catch (_: RuntimeException) {
                // Broken extras of another app
                Wish.Nothing
            }
        } }
    Frame(app, shell) {
        when (val now = wish) {
            null -> Unit
            Wish.Nothing -> FailedPage(stringResource(R.string.nothing_given), Action(stringResource(R.string.close), onClick = activity::finish))
            is Wish.View -> View(shell, now.place, intent.type == "application/pdf", activity)
            is Wish.Save -> if (!app.hasAccess) AskAccess(shell) else ChoosePage(shell, stringResource(R.string.save_to), stringResource(R.string.save_here), null, activity::finish) { to ->
                shell.transfer(now.items, false, to)
                // The permission to read these files ends with this window, so it stays until they are copied
                activity.finishAfterJobs()
            }
            is Wish.Lock -> if (!app.hasAccess) AskAccess(shell) else LockGiven(shell, now.items, activity::finish, activity::finishAfterJobs)
            is Wish.Pick -> if (!app.hasAccess) AskAccess(shell) else Pick(shell, now, activity)
        }
    }
}

@Composable
private fun View(shell: Shell, place: GivenPlace, isPdf: Boolean, activity: Activity) {
    val item = place.first()?.second ?: return
    if (isPdf || isPdf(item.name)) {
        PdfPage(shell, item, activity::finish)
        return
    }
    if (!isArchive(item.name)) {
        TextPage(shell, item.name, { place.read(item.path) }, null, null, activity::finish)
        return
    }
    if (!shell.app.hasAccess) {
        AskAccess(shell)
        return
    }
    var pane by remember { mutableStateOf<Pane?>(null) }
    LaunchedEffect(Unit) { shell.openArchive(item) { pane = Pane(it) } }
    val open = pane
    BackHandler { if (open == null || !open.back()) activity.finish() }
    Column(Modifier.fillMaxSize().statusBarsPadding().besideCutout()) {
        TopRow {
            IconAction(R.drawable.ic_close, stringResource(R.string.close), activity::finish)
            Caps(item.name, Modifier.weight(1f).padding(start = 6.dp).semantics { heading() })
            if (open != null) {
                IconAction(R.drawable.ic_copy, stringResource(R.string.extract), {
                    val archive = open.here.place as files.app.data.ArchivePlace
                    shell.show(Page.Choose(R.string.extract_to, R.string.extract_here, null) { to ->
                        shell.closePage()
                        shell.takeOut(archive, archive.list("").map { it.path }, "", to, inNewFolder = true)
                    })
                })
            }
        }
        JobRows(shell.app)
        if (open != null) {
            if (open.trail.size > 1) PathRow(shell.app, open.here, open::upTo)
            Box(Modifier.weight(1f)) {
                val listing = rememberListing(shell.app, open.here)
                val rows = listing.items.orEmpty().map { Shown.One(it) }
                if (listing.items != null && rows.isEmpty()) Empty(stringResource(R.string.folder_empty))
                FileList(shell.app, rows, open.scrollOf(open.here), null, {}, canPair = true) { shell.open(it, open) }
            }
        }
    }
}

@Composable
private fun Pick(shell: Shell, wish: Wish.Pick, activity: Activity) {
    val app = shell.app
    val pane = remember { Pane(Spot(app.phone, app.main)) }
    BackHandler { if (!pane.back()) activity.finish() }
    val listing = rememberListing(app, pane.here)
    // Files of another kind are left out, folders stay
    val rows = remember(listing) {
        listing.items.orEmpty().filter { it.isFolder || fits(mimeOf(it.name), wish.type) }.map { Shown.One(it) }
    }
    fun give(items: List<Item>) {
        val uris = items.map { FileProvider.getUriForFile(app, app.packageName + ".files", File(it.path)) }
        val result = Intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        result.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        if (uris.size == 1) result.data = uris[0]
        activity.setResult(Activity.RESULT_OK, result)
        activity.finish()
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().besideCutout()) {
        val chosen = rows.items().filter { it.key in pane.chosen && !it.isFolder }
        TopRow {
            IconAction(R.drawable.ic_close, stringResource(R.string.cancel), activity::finish)
            Caps(stringResource(if (wish.many) R.string.choose_files else R.string.choose_file), Modifier.weight(1f).padding(start = 6.dp).semantics { heading() })
            if (chosen.isNotEmpty()) IconAction(R.drawable.ic_check, stringResource(R.string.done), { give(chosen) })
        }
        PathRow(app, pane.here, pane::upTo)
        when {
            listing.error != null -> FailedPage(shell.wordsFor(listing.error), Action(stringResource(R.string.try_again)) { app.lookAgain() })
            listing.items == null -> Waiting()
            rows.isEmpty() -> Empty(stringResource(R.string.folder_empty))
            else -> FileList(app, rows, pane.scrollOf(pane.here), if (wish.many) pane.chosen else null, { pane.chosen = it }, canPair = true) { if (it.isFolder) pane.open(Spot(it.place, it.path)) else if (it.place is PhonePlace) give(listOf(it)) }
        }
    }
}

private fun fits(type: String, wanted: String) = wanted == "*/*" || type == wanted || wanted.endsWith("/*") && type.startsWith(wanted.dropLast(1))
