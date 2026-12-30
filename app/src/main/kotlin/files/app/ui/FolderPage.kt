// What is in a folder, and the row with the path
package files.app.ui

import files.app.data.Where
import files.app.data.daysSince
import files.app.data.overdue
import androidx.compose.ui.res.pluralStringResource
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import files.app.FilesApp
import files.app.R
import files.app.closed.ClosedPlace
import files.app.closed.SHIZUKU
import files.app.data.ArchivePlace
import files.app.data.Item
import files.app.data.PhonePlace
import files.app.data.SafPlace
import files.app.data.isClosed
import files.app.data.sizeText
import files.app.data.sorted
import java.io.File
import java.io.IOException
import android.os.FileObserver
import android.database.ContentObserver
import android.provider.MediaStore
import java.util.concurrent.atomic.AtomicBoolean
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import files.app.data.BIN
import files.app.data.isPart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

// items: null while it is not known. ways: rows that are only on the first page
class Listing(val items: List<Item>? = null, val error: Exception? = null)

// Android/data is on the phone, but only Shizuku or root can open it
fun realSpot(app: FilesApp, spot: Spot): Spot = if (spot.place is PhonePlace && isClosed(spot.path, app.storages.map { it.path })) Spot(app.closed.place, spot.path) else spot

@Composable
fun rememberListing(app: FilesApp, spot: Spot, onlyFolders: Boolean = false): Listing {
    val settings = app.settings
    var listing by remember(spot, onlyFolders) { mutableStateOf(Listing()) }
    // Goes up when another app changes something in it, such as a download that is done
    var changes by remember(spot) { mutableIntStateOf(0) }
    if (spot.place is PhonePlace) Watched(app, spot.path) { changes++ }
    LaunchedEffect(spot, changes, app.version, settings.sortingOf(spot.key), settings.foldersFirst, settings.hidden, app.closed.isOpen, onlyFolders) {
        val sort = settings.sortingOf(spot.key)
        val foldersFirst = settings.foldersFirst
        val hidden = settings.hidden
        listing = withContext(Dispatchers.IO) {
            try {
                (spot.place as? ArchivePlace)?.renew()
                Listing(sorted(spot.place.list(spot.path).filter { (hidden || !it.name.startsWith(".")) && (!onlyFolders || it.isFolder) }, sort, foldersFirst))
            } catch (e: IOException) {
                Listing(error = e)
            } catch (e: SecurityException) {
                Listing(error = e)
            }
        }
    }
    return listing
}

private const val WATCHED = FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or FileObserver.DELETE_SELF or FileObserver.MOVE_SELF

@Composable
private fun Watched(app: FilesApp, path: String, onChange: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current
    val change by rememberUpdatedState(onChange)
    LaunchedEffect(path, lifecycle) {
        // Coming back looks again anyway
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // However many there are, one is enough
            val events = Channel<Unit>(Channel.CONFLATED)
            val sure = AtomicBoolean()
            @Suppress("DEPRECATION")
            val observer = object : FileObserver(path, WATCHED) {
                override fun onEvent(event: Int, name: String?) {
                    if (name != null && (name == BIN || isPart(name))) return
                    sure.set(true)
                    events.trySend(Unit)
                }
            }
            // What other apps save through Android goes past the folder as this app sees it. Then only Android's list tells,
            // but for the whole phone, so the date of the folder says if it was meant.
            val list = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) {
                    events.trySend(Unit)
                }
            }
            val folder = File(path)
            var date = withContext(Dispatchers.IO) { folder.lastModified() }
            var looked = System.currentTimeMillis()
            try {
                app.contentResolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, list)
                withContext(Dispatchers.IO) { observer.startWatching() }
                for (event in events) {
                    delay(500)
                    val now = withContext(Dispatchers.IO) { folder.lastModified() }
                    // Cards count in steps of two seconds: a second change just after the last look has the same date
                    if (now == date && abs(looked - date) > 3_000 && !sure.get()) continue
                    sure.set(false)
                    date = now
                    // Own work says itself when it is done
                    snapshotFlow { app.jobs.running.isEmpty() }.first { it }
                    looked = System.currentTimeMillis()
                    change()
                    // A folder with thousands of files must not be read without end
                    delay(1_500)
                }
            } finally {
                app.contentResolver.unregisterContentObserver(list)
                observer.stopWatching()
            }
        }
    }
}

// Name of a folder for the title
@Composable
fun titleOf(app: FilesApp, spot: Spot): String {
    val storage = app.storages.find { it.path == spot.path }
    return when {
        spot.place is PhonePlace && storage != null -> storage.name ?: stringResource(R.string.phone)
        spot.path.isEmpty() -> (spot.place as? SafPlace)?.title ?: (spot.place as? ArchivePlace)?.title.orEmpty()
        spot.path == "/" -> stringResource(R.string.system)
        else -> spot.path.substringAfterLast('/')
    }
}

// Each part of the path, from the top
@Composable
private fun partsOf(app: FilesApp, spot: Spot): List<Pair<String, Spot>> {
    val storage = app.storages.filter { spot.path == it.path || spot.path.startsWith(it.path + "/") }.maxByOrNull { it.path.length }
    val isStorage = storage != null && (spot.place is PhonePlace || spot.place is ClosedPlace)
    val top = if (isStorage) storage.path else if (spot.place is ClosedPlace) "/" else ""
    val place = if (isStorage) app.phone else spot.place
    var path = top
    return listOf(titleOf(app, Spot(place, top)) to Spot(place, top)) + spot.path.removePrefix(top).split('/').filter { it.isNotEmpty() }.map { name ->
        path = place.child(path, name)
        name to Spot(place, path)
    }
}

@Composable
fun PathRow(app: FilesApp, spot: Spot, onOpen: (Spot) -> Unit) {
    val scroll = rememberScrollState()
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(spot, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = SidePadding - 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val parts = partsOf(app, spot)
        parts.forEachIndexed { i, (name, to) ->
            if (i > 0) Code("/", color = colors.onSurfaceVariant)
            Box(Modifier.clickable { onOpen(to) }.heightIn(min = 48.dp).padding(horizontal = 6.dp), Alignment.Center) {
                Code(name, color = if (i == parts.lastIndex) colors.onSurface else colors.onSurfaceVariant)
            }
        }
    }
}

private fun nameOf(app: FilesApp, places: List<SafPlace>, where: Where): String {
    val storage = app.storages.find { it.path == where.path }
    return storage?.name ?: where.path.substringAfterLast('/').ifEmpty { places.find { it.id == where.place }?.title.orEmpty() }
}

// The rows above the main folder: cards, folders of other apps, the locked folder, starred folders
@Composable
private fun waysOf(shell: Shell, pane: Pane): List<Shown> {
    val app = shell.app
    var places by remember { mutableStateOf<List<SafPlace>>(emptyList()) }
    var hasLocked by remember { mutableStateOf(false) }
    var stars by remember { mutableStateOf<List<String>>(emptyList()) }
    // Free and whole size of each card
    var sizes by remember { mutableStateOf<Map<String, Pair<Long, Long>>>(emptyMap()) }
    LaunchedEffect(app.version, app.settings.places, app.settings.stars, app.storages) {
        val storages = app.storages
        val starred = app.settings.stars
        withContext(Dispatchers.IO) {
            places = app.places()
            hasLocked = app.locked.exists()
            // Without those that are gone, or on a card that is not in the phone
            stars = starred.sorted().filter { path -> storages.any { path.startsWith(it.path + "/") } && File(path).isDirectory }
            sizes = storages.drop(1).associate { it.path to File(it.path).run { usableSpace to totalSpace } }
        }
    }
    val rows = ArrayList<Shown>()
    // Above everything else, or nobody would see it. Not while one is running.
    val old = if (app.settings.reminds && app.jobs.running.isEmpty()) overdue(app.settings.backups, System.currentTimeMillis()) else emptyList()
    old.singleOrNull()?.let { pair ->
        val name = stringResource(R.string.backup_of, pair.from.path.substringAfterLast('/').ifEmpty { stringResource(R.string.phone) }, nameOf(app, places, pair.to))
        val days = daysSince(pair, System.currentTimeMillis())
        rows += Shown.Way("backup", name, R.drawable.ic_copy, if (maxOf(pair.last, pair.ran) == 0L) stringResource(R.string.never_backed_up) else pluralStringResource(R.plurals.last_backup, days, days)) { shell.openBackupOf(pair) }
    }
    if (old.size > 1) rows += Shown.Way("backup", stringResource(R.string.backups), R.drawable.ic_copy, pluralStringResource(R.plurals.old_backups, old.size, old.size)) { shell.show(Page.Backups) }
    for (card in app.storages.drop(1)) {
        rows += Shown.Way(card.path, card.name.orEmpty(), R.drawable.ic_card, sizes[card.path]?.let { (free, all) -> stringResource(R.string.free_of, sizeText(free), sizeText(all)) }) { pane.open(Spot(app.phone, card.path)) }
    }
    for (place in places) rows += Shown.Way(place.id, place.title, R.drawable.ic_place, stringResource(R.string.other_app)) { pane.open(Spot(place, "")) }
    if (hasLocked) rows += Shown.Way("locked", stringResource(R.string.locked_folder), R.drawable.ic_lock, null) { shell.show(Page.Locked) }
    if (app.settings.system) rows += Shown.Way("system", stringResource(R.string.system), R.drawable.ic_folder, null) { pane.open(Spot(app.closed.place, "/")) }
    for (path in stars) {
        rows += Shown.Way("star:$path", path.substringAfterLast('/'), R.drawable.ic_star_filled, null) { pane.open(Spot(app.phone, path)) }
    }
    return rows
}

@Composable
fun FolderBody(shell: Shell, pane: Pane, spot: Spot, isSelecting: Boolean, onRows: (List<Item>) -> Unit) {
    val app = shell.app
    val real = realSpot(app, spot)
    if (real.place is ClosedPlace && !app.closed.isOpen) {
        LaunchedEffect(real) { onRows(emptyList()) }
        ClosedPage(app)
        return
    }
    val listing = rememberListing(app, real)
    val items = listing.items
    val isHome = pane.trail.size == 1
    val ways = if (isHome) waysOf(shell, pane) else emptyList()
    val rows = remember(items, ways) { ways + items.orEmpty().map { Shown.One(it) } }
    LaunchedEffect(items) {
        onRows(items.orEmpty())
        // What is gone is no longer chosen, also when it comes back
        if (items != null) items.mapTo(HashSet()) { it.key }.let { there -> if (!there.containsAll(pane.chosen)) pane.chosen = pane.chosen.filterTo(HashSet()) { it in there } }
    }
    when {
        listing.error != null -> FailedPage(shell.wordsFor(listing.error), Action(stringResource(R.string.try_again)) { app.lookAgain() })
        items == null -> Waiting()
        rows.isEmpty() -> Empty(stringResource(R.string.folder_empty))
        else -> FileList(app, rows, pane.scrollOf(spot), pane.chosen, { pane.chosen = it }, isSelecting = isSelecting || pane.chosen.isNotEmpty(), canPair = true, mark = markBy(app.settings.sortingOf(real.key))) { shell.open(it, pane) }
    }
}

// Nothing for the first half second, then one quiet word
@Composable
fun Waiting(text: String = stringResource(R.string.loading)) {
    var isLong by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(500)
        isLong = true
    }
    if (isLong) Empty(text)
}

@Composable
private fun ClosedPage(app: FilesApp) {
    val context = LocalContext.current
    val problem = app.closed.problem
    Column(Modifier.page().verticalScroll(rememberScrollState()).padding(SidePadding), Arrangement.spacedBy(20.dp)) {
        Text(stringResource(R.string.closed_note), style = MaterialTheme.typography.bodyMedium)
        if (problem != null) Text(stringResource(problem), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LineButton(stringResource(R.string.use_shizuku), app.closed::openWithShizuku, strong = true)
            LineButton(stringResource(R.string.use_root), app.closed::openWithRoot)
            val shizuku = remember(problem) { context.packageManager.getLaunchIntentForPackage(SHIZUKU) }
            if (problem == R.string.shizuku_stopped && shizuku != null) LineButton(stringResource(R.string.open_shizuku), { context.startActivity(shizuku.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
        }
        Text(stringResource(R.string.closed_help), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}
