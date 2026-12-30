// Choosing a folder: for copying, moving, extracting, "Save to Files"
package files.app.ui

import androidx.compose.ui.res.pluralStringResource
import files.app.data.Item
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import files.app.R
import files.app.closed.ClosedPlace
import files.app.data.SafPlace
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// onFiles: what is wanted are files and folders in one place, not a folder to put something in
@Composable
fun ChoosePage(shell: Shell, title: String, action: String, start: Spot?, onClose: () -> Unit, onFiles: ((List<Item>) -> Unit)? = null, onChoose: (Spot) -> Unit) {
    val app = shell.app
    // null: the first page, with all storages and the last folders
    val pane = remember { Pane(Spot(app.phone, app.main)).apply { if (start != null && start.place !is files.app.data.ArchivePlace && start != here) open(start) } }
    var isTop by remember { mutableStateOf(false) }
    val back = { if (pane.chosen.isNotEmpty()) pane.chosen = emptySet() else if (isTop) onClose() else if (!pane.back()) isTop = true }
    BackHandler(onBack = back)
    var places by remember { mutableStateOf<List<SafPlace>>(emptyList()) }
    LaunchedEffect(app.version) { places = withContext(Dispatchers.IO) { app.places() } }
    val spot = realSpot(app, pane.here)
    Column(Modifier.fillMaxSize().statusBarsPadding().besideCutout()) {
        TopRow {
            IconAction(R.drawable.ic_close, stringResource(R.string.cancel), onClose, Modifier.padding(start = 6.dp))
            Caps(title, Modifier.weight(1f).padding(start = 6.dp, end = 12.dp).semantics { heading() }, MaterialTheme.typography.labelLarge)
            if (onFiles == null && !isTop && spot.place.canChange(spot.path)) IconAction(R.drawable.ic_add, stringResource(R.string.new_folder), { shell.ask = Ask.NewFolder(spot) })
        }
        if (!isTop) PathRow(app, pane.here) {
            if (it == pane.here && pane.trail.size == 1) {
                pane.chosen = emptySet()
                isTop = true
            } else {
                pane.upTo(it)
            }
        }
        var chosen by remember { mutableStateOf<List<Item>>(emptyList()) }
        JobRows(app)
        Box(Modifier.weight(1f)) {
            val go = { to: Spot ->
                pane.goTo(to)
                isTop = false
            }
            if (isTop) {
                val rows = app.storages.map { Shown.Way(it.path, it.name ?: stringResource(R.string.phone), R.drawable.ic_card, null) { go(Spot(app.phone, it.path)) } } +
                    places.map { Shown.Way(it.id, it.title, R.drawable.ic_place, stringResource(R.string.other_app)) { go(Spot(it, "")) } }
                FileList(app, rows, rememberLazyListState(), null, {}) { }
            } else if (spot.place is ClosedPlace && !app.closed.isOpen) {
                Empty(stringResource(R.string.closed_shut))
            } else {
                val listing = rememberListing(app, spot, onlyFolders = onFiles == null)
                LaunchedEffect(listing, pane.chosen) { chosen = listing.items.orEmpty().filter { it.key in pane.chosen } }
                // The last ones first, on the page of the main folder
                val last = if (pane.trail.size == 1) app.settings.lastFolders.lines().filter { it.isNotEmpty() && it != app.main && app.phone.storageOf(it) != null } else emptyList()
                val there = remember(last) { last.filter { File(it).isDirectory } }
                val rows = there.map { Shown.Way("last:$it", it.substringAfterLast('/'), R.drawable.ic_restore, it.removePrefix(app.main).substringBeforeLast('/').trim('/')) { pane.open(Spot(app.phone, it)) } } +
                    listing.items.orEmpty().map { Shown.One(it) }
                when {
                    listing.error != null -> FailedPage(shell.wordsFor(listing.error), Action(stringResource(R.string.try_again)) { app.lookAgain() })
                    listing.items == null -> Waiting()
                    rows.isEmpty() -> Empty(stringResource(if (onFiles == null) R.string.no_folders else R.string.folder_empty))
                    else -> FileList(app, rows, pane.scrollOf(pane.here), pane.chosen.takeIf { onFiles != null }, { pane.chosen = it }, canPair = true, mark = markBy(app.settings.sortingOf(spot.key))) {
                        if (it.isFolder) pane.open(Spot(it.place, it.path)) else pane.chosen = setOf(it.key)
                    }
                }
            }
        }
        if (onFiles != null) {
            if (!isTop && chosen.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LineButton(pluralStringResource(R.plurals.add_chosen, chosen.size, chosen.size), { onFiles(chosen) }, Modifier.fillMaxWidth().padding(horizontal = SidePadding, vertical = 12.dp).navigationBarsPadding(), strong = true)
            }
        } else if (!isTop && spot.place.canChange(spot.path) && (spot.place !is ClosedPlace || app.closed.isOpen)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            LineButton(action, { onChoose(spot) }, Modifier.fillMaxWidth().padding(horizontal = SidePadding, vertical = 12.dp).navigationBarsPadding(), strong = true)
        }
    }
}
