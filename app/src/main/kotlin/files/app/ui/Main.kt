// Which page is shown, and the first one with its lists
package files.app.ui

import java.io.IOException
import files.app.data.textOf
import files.app.data.openIn
import files.app.data.Where
import files.app.data.OpenFolders
import files.app.PAGE_LOCKED
import files.app.PAGE_RECENT
import files.app.PAGE_SEARCH
import files.app.Start
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import files.app.FilesApp
import files.app.R
import files.app.closed.ClosedPlace
import files.app.pathOf
import files.app.data.ArchivePlace
import files.app.data.Found
import files.app.data.Item
import files.app.data.Kind
import files.app.data.PhonePlace
import files.app.data.SafPlace
import files.app.data.SearchFor
import files.app.data.dayOf
import files.app.data.dayText
import files.app.data.hidesArchive
import files.app.data.isArchive
import files.app.data.isClosed
import files.app.data.isText
import files.app.data.kindOf
import files.app.data.quietly
import files.app.data.recent
import files.app.data.search
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Something covers it: a screen reader must not read it
fun Modifier.quietIf(isCovered: Boolean) = if (isCovered) clearAndSetSemantics { } else this

// Around everything: messages, questions, and the pages that cover the lists
@Composable
fun Frame(app: FilesApp, shell: Shell, content: @Composable () -> Unit) {
    val messages = rememberMessages()
    // Only the window in front takes them, there can be two
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(messages, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { for (news in app.news) messages.show(news.text, news.undo) } }
    val isOpen = app.locked.isOpen
    LaunchedEffect(isOpen) { if (!isOpen) shell.leaveLocked() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().quietIf(shell.pages.isNotEmpty())) { content() }
            shell.pages.forEachIndexed { i, page ->
                // A page that takes the place of another one of its kind starts anew
                androidx.compose.runtime.key(page) {
                    // Touches where the page has nothing must not reach what is under it
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).pointerInput(Unit) { }.quietIf(i < shell.pages.lastIndex)) { if (!page.isLocked) PageOf(shell, page) else if (isOpen) NotLearned { PageOf(shell, page) } }
                }
            }
            Boxes(shell)
            // Not over the button of the page where a folder is chosen
            MessageBar(messages, Modifier.align(Alignment.BottomCenter).padding(bottom = if (shell.pages.lastOrNull() is Page.Choose) 72.dp else 0.dp))
        }
    }
}

@Composable
private fun PageOf(shell: Shell, page: Page) = when (page) {
    is Page.Text -> TextPage(shell, page.item, page.words, shell::closePage)
    is Page.Pdf -> PdfPage(shell, page.item, shell::closePage)
    is Page.Words -> WordsPage(shell, page.item, shell::closePage)
    is Page.BringBack -> BringBackPage(shell, page.backup, page.to)
    is Page.Harmed -> HarmedPage(shell, page.from, page.to, page.key)
    is Page.Changed -> ChangedPage(shell, page.change)
    Page.Changes -> ChangesPage(shell)
    is Page.Pictures -> PicturesPage(shell, page.items, page.at, shell::closePage)
    is Page.Play -> PlayPage(shell, page.items, page.at, shell::closePage)
    is Page.Details -> DetailsPage(shell, page.items)
    is Page.Choose -> ChoosePage(shell, stringResource(page.title), stringResource(page.action), page.start, shell::closePage, page.onChoose)
    is Page.NewNamesOf -> NewNamesPage(shell, page.items)
    is Page.Compare -> ComparePage(shell, page.first, page.second)
    is Page.Backup -> BackupPage(shell, page.from, page.to)
    Page.Backups -> BackupsPage(shell)
    Page.CleanUp -> CleanUpPage(shell)
    Page.Space -> SpacePage(shell)
    Page.Duplicates -> DuplicatesPage(shell)
    Page.Bin -> BinPage(shell)
    Page.Locked -> LockedPage(shell)
    Page.Settings -> SettingsPage(shell)
}

@Composable
fun rememberShell(app: FilesApp): Shell {
    val activity = LocalActivity.current!!
    val resources = LocalResources.current
    return remember(app) { Shell(app, activity, resources) }
}

@Composable
fun FilesScreens(app: FilesApp, start: Start?, onStarted: () -> Unit) {
    val shell = rememberShell(app)
    Frame(app, shell) { if (app.hasAccess) Browse(shell, start, onStarted) else AskAccess(shell) }
}

@Composable
fun AskAccess(shell: Shell) = Column(Modifier.fillMaxSize().statusBarsPadding().padding(SidePadding), Arrangement.spacedBy(24.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    Text(stringResource(R.string.access_note), Modifier.widthIn(max = 320.dp), MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
    LineButton(stringResource(R.string.give_access), shell::askForAccess, strong = true)
}

private enum class Tab { FOLDERS, RECENT }

@Composable
private fun Browse(shell: Shell, start: Start?, onStarted: () -> Unit) {
    val app = shell.app
    // After Android ended the app the same folders are open again. After the user ended it, only if they want that.
    var kept by rememberSaveable { mutableStateOf(if (app.settings.reopen) app.settings.open else "") }
    val before = remember { openIn(kept) }
    val panes = remember { mutableStateOf((before?.folders ?: listOf(null)).map { paneAt(app, it) }) }
    var active by remember { mutableStateOf(before?.active ?: 0) }
    // Other apps are asked for their folders, and they may be slow
    var isAsking by remember { mutableStateOf(before?.folders.orEmpty().any { it.place != app.phone.id }) }
    LaunchedEffect(Unit) {
        if (isAsking) before?.folders?.zip(panes.value)?.forEach { (where, pane) ->
            if (where.place == app.phone.id) return@forEach
            val first = pane.here
            val spot = withContext(Dispatchers.IO) {
                try {
                    app.places().find { it.id == where.place }?.let { place -> Spot(place, where.path).also { place.list(where.path) } }
                } catch (_: IOException) {
                    null
                } catch (_: RuntimeException) {
                    null
                }
            }
            // Unless somebody went on meanwhile
            if (spot != null && pane.here == first) {
                while (pane.back()) { }
                pane.open(spot)
            }
        }
        isAsking = false
    }
    val pane = panes.value[active.coerceAtMost(panes.value.lastIndex)]
    var tab by rememberSaveable { mutableStateOf(Tab.FOLDERS) }
    var words by rememberSaveable { mutableStateOf<String?>(null) }
    var isSelecting by remember { mutableStateOf(false) }
    // What the open list shows, for "Select all"
    var shown by remember { mutableStateOf<List<Item>>(emptyList()) }
    val here = pane.here
    // Of an archive only the folder it is in
    val open = panes.value.map { one -> (one.trail.lastOrNull { it.place is PhonePlace || it.place is SafPlace } ?: Spot(app.phone, app.main)).let { Where(it.place.id, it.path) } }
    LaunchedEffect(open, active, app.settings.reopen, isAsking) {
        if (isAsking) return@LaunchedEffect
        kept = textOf(OpenFolders(open, active))
        app.settings.open = if (app.settings.reopen) kept else ""
    }
    LaunchedEffect(start) {
        if (start != null) {
            words = null
            tab = Tab.FOLDERS
            // A text may have changes that are not saved
            if (shell.pages.none { it is Page.Text }) while (shell.pages.isNotEmpty()) shell.closePage()
            val folder = start.folder
            if (folder != null) {
                if (File(folder).isDirectory && app.phone.storageOf(folder) != null) pane.open(Spot(app.phone, folder)) else app.tell(shell.text(R.string.folder_gone))
            } else {
                // From the icon: as if the app had just been opened
                panes.value = listOf(pane)
                active = 0
                while (pane.back()) { }
                pane.chosen = emptySet()
                when (start.page) {
                    PAGE_SEARCH -> words = ""
                    PAGE_RECENT -> tab = Tab.RECENT
                    PAGE_LOCKED -> if (shell.pages.none { it is Page.Text }) shell.show(Page.Locked)
                }
            }
            onStarted()
        }
    }
    LaunchedEffect(shell.wanted) {
        shell.wanted?.let { spot ->
            while (shell.pages.isNotEmpty()) shell.closePage()
            words = null
            tab = Tab.FOLDERS
            pane.open(spot)
            shell.wanted = null
        }
    }
    val chosen = shown.filter { it.key in pane.chosen }
    val selecting = isSelecting || pane.chosen.isNotEmpty()
    val clear = {
        pane.chosen = emptySet()
        isSelecting = false
    }
    LaunchedEffect(here, tab, words == null, active) { isSelecting = false }
    val isHome = pane.trail.size == 1
    val hasTwo = panes.value.size > 1
    BackHandler(selecting || words != null || !isHome || tab != Tab.FOLDERS || hasTwo) {
        when {
            selecting -> clear()
            words != null -> words = null
            pane.back() -> Unit
            tab != Tab.FOLDERS -> tab = Tab.FOLDERS
            hasTwo -> {
                panes.value = panes.value.take(1)
                active = 0
            }
        }
    }
    val addPlace = rememberAddPlace(shell)
    Column(Modifier.fillMaxSize().statusBarsPadding().besideCutout()) {
        when {
            selecting -> ChosenRow(shell, chosen, shown, pane, panes.value.getOrNull(1 - active)?.takeIf { hasTwo }, clear, if (words != null || isHome && tab == Tab.RECENT) { item ->
                item.place.parent(item.path)?.let { folder ->
                    clear()
                    words = null
                    tab = Tab.FOLDERS
                    pane.open(Spot(item.place, folder))
                }
            } else null)
            words != null -> SearchRow(words.orEmpty(), { words = it }, stringResource(R.string.search), stringResource(R.string.close_search)) { words = null }
            else -> Top(shell, pane, isHome, tab == Tab.RECENT, { words = "" }, { isSelecting = true }, addPlace, hasTwo, panes.value.getOrNull(1 - active)?.takeIf { hasTwo }) {
                if (hasTwo) {
                    panes.value = listOf(pane)
                    active = 0
                } else {
                    panes.value = panes.value + Pane(Spot(app.phone, app.main))
                    active = 1
                    tab = Tab.FOLDERS
                }
            }
        }
        JobRows(app)
        when {
            words != null -> SearchBody(shell, pane, words.orEmpty()) { shown = it }
            hasTwo -> TwoFolders(shell, panes.value, active, isSelecting, { active = it }) { shown = it }
            else -> {
                if (isHome && !selecting) Tabs(listOf(Tab.FOLDERS to stringResource(R.string.folders), Tab.RECENT to stringResource(R.string.recent)), tab) {
                    pane.chosen = emptySet()
                    tab = it
                }
                if (isHome && tab == Tab.RECENT) RecentBody(shell, pane) { shown = it } else OneFolder(shell, pane, isSelecting) { shown = it }
            }
        }
    }
}

// null, or a folder that is gone: the one the app begins with
private fun paneAt(app: FilesApp, where: Where?): Pane {
    fun isThere(path: String) = path.isNotEmpty() && app.phone.storageOf(path) != null && File(path).isDirectory
    val path = where?.path?.takeIf { where.place == app.phone.id && isThere(it) } ?: app.settings.startFolder.takeIf(::isThere) ?: app.main
    return Pane(Spot(app.phone, app.main)).apply { if (path != app.main) open(Spot(app.phone, path)) }
}

@Composable
private fun ColumnScope.OneFolder(shell: Shell, pane: Pane, isSelecting: Boolean, onRows: (List<Item>) -> Unit) {
    if (pane.trail.size > 1) PathRow(shell.app, pane.here, pane::upTo)
    Box(Modifier.weight(1f)) { FolderBody(shell, pane, pane.here, isSelecting, onRows) }
}

// Upright one of them, on its side both
@Composable
private fun ColumnScope.TwoFolders(shell: Shell, panes: List<Pane>, active: Int, isSelecting: Boolean, onActive: (Int) -> Unit, onRows: (List<Item>) -> Unit) = BoxWithConstraints(Modifier.weight(1f)) {
    if (maxWidth < 600.dp) {
        Column {
            Tabs(panes.indices.map { it to titleOf(shell.app, panes[it].here) }, active, onChoose = onActive)
            val pane = panes[active]
            PathRow(shell.app, pane.here, pane::upTo)
            // The two may show the same folder, and still are two lists
            androidx.compose.runtime.key(active) { FolderBody(shell, pane, pane.here, isSelecting, onRows) }
        }
    } else {
        Row(Modifier.fillMaxSize()) {
            panes.forEachIndexed { i, pane ->
                if (i > 0) VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                // A touch anywhere in it makes it the one that search, plus and menu are for
                Column(Modifier.weight(1f).fillMaxHeight().activeOnTouch { onActive(i) }) {
                    Box(Modifier.clickable { onActive(i) }.heightIn(min = 40.dp).padding(horizontal = SidePadding), Alignment.CenterStart) {
                        Caps(titleOf(shell.app, pane.here), color = if (i == active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    PathRow(shell.app, pane.here) {
                        onActive(i)
                        pane.upTo(it)
                    }
                    var rows by remember { mutableStateOf<List<Item>>(emptyList()) }
                    LaunchedEffect(active, rows) { if (active == i) onRows(rows) }
                    FolderBody(shell, pane, pane.here, isSelecting && i == active) { rows = it }
                }
            }
        }
    }
}

private fun Modifier.activeOnTouch(onTouch: () -> Unit) = pointerInput(onTouch) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Press) onTouch()
        }
    }
}

@Composable
private fun rememberAddPlace(shell: Shell): ManagedActivityResultLauncher<Uri?, Uri?> = rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
    if (uri != null) {
        val app = shell.app
        // A folder that is here anyway stays a normal one, with bin and undo
        val path = pathOf(uri, DocumentsContract.getTreeDocumentId(uri))?.takeIf { app.phone.storageOf(it) != null && File(it).isDirectory }
        if (path != null) {
            if (app.storages.none { it.path == path }) app.settings.stars += path
            app.changed()
            return@rememberLauncherForActivityResult
        }
        try {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            app.settings.places = app.settings.places + uri.toString()
        } catch (_: SecurityException) {
            app.tell(shell.text(R.string.not_allowed))
        }
    }
}

@Composable
private fun Top(
    shell: Shell, pane: Pane, isHome: Boolean, isRecent: Boolean, onSearch: () -> Unit, onSelect: () -> Unit,
    addPlace: ManagedActivityResultLauncher<Uri?, Uri?>, hasTwo: Boolean, other: Pane?, onSecond: () -> Unit,
) {
    val app = shell.app
    val here = pane.here
    val real = realSpot(app, here)
    val icons: @Composable RowScope.() -> Unit = {
        IconAction(R.drawable.ic_search, stringResource(R.string.search), onSearch)
        val canMake = !isRecent && real.place.canChange(real.path) && (real.place !is ClosedPlace || app.closed.isOpen)
        if (canMake) {
            MenuAction(R.drawable.ic_add, stringResource(R.string.new_thing)) {
                listOfNotNull(
                    Choice(R.string.new_folder) { shell.ask = Ask.NewFolder(real) },
                    Choice(R.string.new_file) { shell.ask = Ask.NewFile(real) },
                    if (isHome) Choice(R.string.add_place) {
                        try {
                            addPlace.launch(null)
                        } catch (_: ActivityNotFoundException) {
                            app.tell(shell.text(R.string.no_app))
                        }
                    } else null,
                )
            }
        }
        MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
            listOfNotNull(
                Choice(R.string.select, action = onSelect),
                if (isRecent) null else Choice(R.string.sort_by) { shell.ask = Ask.Sorting(real) },
                if (isRecent) null else Choice(if (hasTwo) R.string.close_second else R.string.second_folder, action = onSecond),
                other?.let { realSpot(app, it.here) }?.takeIf { it != real && canCompare(app, it) && canCompare(app, real) }?.let { second -> Choice(R.string.compare_folders) { shell.show(Page.Compare(real, second)) } },
                (here.place as? ArchivePlace)?.let { archive ->
                    Choice(R.string.extract_all) {
                        shell.show(Page.Choose(R.string.extract_to, R.string.extract_here, Spot(app.phone, app.phone.parent(archive.file.path)?.takeIf { app.phone.storageOf(it) != null && "/Android/data/" !in it } ?: app.main)) { to ->
                            shell.closePage()
                            shell.takeOut(archive, archive.list("").map { it.path }, "", to, inNewFolder = true)
                        })
                    }
                },
                (here.place as? SafPlace)?.takeIf { here.path.isEmpty() }?.let { place ->
                    Choice(R.string.remove_place) {
                        app.settings.places -= place.tree.toString()
                        quietly { app.contentResolver.releasePersistableUriPermission(place.tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                        while (pane.back()) { }
                    }
                },
                if (real.place is ClosedPlace && app.closed.isOpen && !isClosed(real.path, app.storages.map { it.path })) Choice(R.string.allow_changes, app.closed.canChangeSystem) { app.closed.canChangeSystem = !app.closed.canChangeSystem } else null,
                if (isHome) Choice(R.string.backup) { shell.show(Page.Backups) } else null,
                Choice(R.string.used_space) { shell.show(Page.Space) },
                Choice(R.string.bin) { shell.show(Page.Bin) },
                if (isHome) Choice(R.string.last_changes) { shell.show(Page.Changes) } else null,
                Choice(R.string.settings, divider = true) { shell.show(Page.Settings) },
            )
        }
    }
    if (isHome) {
        TitleRow(stringResource(R.string.app_name), icons = icons)
    } else {
        TopRow {
            IconAction(R.drawable.ic_back, stringResource(R.string.back), { pane.back() }, Modifier.padding(start = 6.dp))
            Text(titleOf(app, here), Modifier.weight(1f).padding(start = 6.dp, end = 12.dp).semantics { heading() }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            icons()
        }
    }
}

// Each file in an archive is found by reading it from the beginning, so comparing would take hours
private fun canCompare(app: FilesApp, spot: Spot) = spot.place !is ArchivePlace && (spot.place !is ClosedPlace || app.closed.isOpen)

// In the place of the title while files are chosen
@Composable
private fun ChosenRow(shell: Shell, chosen: List<Item>, shown: List<Item>, pane: Pane, other: Pane?, onClear: () -> Unit, onShow: ((Item) -> Unit)?) {
    val app = shell.app
    val inArchive = chosen.any { it.place is ArchivePlace }
    SelectionRow(chosen.size, pluralStringResource(R.plurals.selected, chosen.size, chosen.size), stringResource(R.string.cancel), onClear) {
        if (chosen.isNotEmpty()) {
            IconAction(R.drawable.ic_copy, stringResource(if (inArchive) R.string.extract else R.string.copy), { shell.chooseAndTransfer(chosen, false, onClear) })
            if (!inArchive) {
                IconAction(R.drawable.ic_move, stringResource(R.string.move), { shell.chooseAndTransfer(chosen, true, onClear) })
                IconAction(R.drawable.ic_share, stringResource(R.string.share), { shell.share(chosen) })
                IconAction(R.drawable.ic_delete, stringResource(R.string.delete), { shell.delete(chosen, onClear) })
            }
        }
        MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
            val one = chosen.singleOrNull()
            val isOnPhone = chosen.isNotEmpty() && chosen.all { it.place is PhonePlace }
            val to = other?.let { realSpot(app, it.here) }?.takeIf { it.place.canChange(it.path) }
            listOfNotNull(
                if (one != null && onShow != null) Choice(R.string.show_in_folder) { onShow(one) } else null,
                Choice(R.string.select_all) { pane.chosen = shown.mapTo(HashSet()) { it.key } },
                if (chosen.size == 2) Choice(R.string.select_between) {
                    val places = chosen.map { shown.indexOf(it) }
                    pane.chosen = shown.subList(places.min(), places.max() + 1).mapTo(HashSet()) { it.key }
                } else null,
                if (to != null && chosen.isNotEmpty()) Choice(R.string.copy_to_other) {
                    shell.transfer(chosen, false, to)
                    onClear()
                } else null,
                if (to != null && chosen.isNotEmpty() && !inArchive) Choice(R.string.move_to_other) {
                    shell.transfer(chosen, true, to)
                    onClear()
                } else null,
                if (chosen.isEmpty() || inArchive) null else Choice(R.string.rename) { if (one != null) shell.ask = Ask.Rename(one) else shell.show(Page.NewNamesOf(chosen)) },
                if (one != null && !one.isFolder && !inArchive) Choice(R.string.open_with) { shell.openWith(one, choose = true) } else null,
                if (one != null && !one.isFolder && !isText(one.name)) Choice(R.string.open_as_text) { shell.openAsText(one) } else null,
                if (chosen.isNotEmpty() && !inArchive && chosen.all { !it.isFolder && kindOf(it.name) == Kind.PICTURE }) Choice(R.string.share_without_location) { shell.share(chosen, withoutLocation = true) } else null,
                if (chosen.isNotEmpty() && !inArchive && chosen.all { !it.isFolder && isArchive(it.name) }) Choice(R.string.extract) {
                    onClear()
                    shell.show(Page.Choose(R.string.extract_to, R.string.extract_here, pane.here) { to ->
                        shell.closePage()
                        shell.extractAll(chosen, to)
                    })
                } else null,
                if (one != null && !one.isFolder && !inArchive && hidesArchive(one.name)) Choice(R.string.look_inside) { shell.openArchive(one, onOpen = pane::open) } else null,
                if (chosen.isEmpty() || inArchive) null else Choice(R.string.compress) { shell.ask = Ask.Compress(chosen) },
                if (chosen.isNotEmpty() && !inArchive && chosen.none { it.isFolder }) Choice(R.string.encrypt) { shell.ask = Ask.Encrypt(chosen) } else null,
                if (isOnPhone) Choice(R.string.lock_away) { if (app.locked.isOpen) shell.ask = Ask.HideAway(chosen) else shell.show(Page.Locked) } else null,
                if (one != null && one.isFolder && isOnPhone) Choice(R.string.star, one.path in app.settings.stars) { shell.star(one) } else null,
                if (one != null && one.isFolder && isOnPhone) Choice(R.string.add_to_home) { shell.addToHome(one) } else null,
                if (chosen.isEmpty()) null else Choice(R.string.details, divider = true) { shell.show(Page.Details(chosen)) },
            )
        }
    }
}

@Composable
fun JobRows(app: FilesApp) {
    for (job in app.jobs.running) JobRow(job.text, (job.part * 1000).toInt(), 1000, stringResource(R.string.cancel), job::cancel)
}

@Composable
private fun ColumnScope.RecentBody(shell: Shell, pane: Pane, onRows: (List<Item>) -> Unit) {
    val app = shell.app
    val resources = LocalResources.current
    var files by remember { mutableStateOf<List<Item>?>(null) }
    LaunchedEffect(app.version) {
        val since = System.currentTimeMillis() - 30L * 24 * 3600_000
        files = withContext(Dispatchers.IO) { recent(app.contentResolver, app.phone, app.storages.map { it.path }, since) }
    }
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    // Only the kinds that are there
    val kinds = remember(files) { files.orEmpty().mapTo(HashSet()) { kindOf(it.name) }.let { there -> Kind.entries.filter { it in there } } }
    val wanted = kind.takeIf { it in kinds }
    val fitting = remember(files, wanted) { files.orEmpty().filter { wanted == null || kindOf(it.name) == wanted } }
    val rows = remember(fitting) {
        val rows = ArrayList<Shown>()
        var day: java.time.LocalDate? = null
        for (file in fitting) {
            val own = dayOf(file.changed)
            if (own != day) rows += Shown.Head(dayText(resources, own))
            day = own
            // Where it is says more than its size
            rows += Shown.One(file, shell.placeOf(file))
        }
        rows
    }
    LaunchedEffect(fitting) { onRows(fitting) }
    val state = remember(wanted) { LazyListState() }
    if (kinds.size > 1 && pane.chosen.isEmpty()) Tabs(listOf<Pair<Kind?, String>>(null to stringResource(R.string.all)) + kinds.map { it to stringResource(it.text) }, wanted) { kind = it }
    Box(Modifier.weight(1f)) {
        when {
            files == null -> Waiting()
            rows.isEmpty() -> Empty(stringResource(R.string.nothing_recent))
            else -> FileList(app, rows, state, pane.chosen, { pane.chosen = it }) { shell.open(it, pane) }
        }
    }
}

@Composable
private fun ColumnScope.SearchBody(shell: Shell, pane: Pane, words: String, onRows: (List<Item>) -> Unit) {
    val app = shell.app
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    var isLarge by rememberSaveable { mutableStateOf(false) }
    var isNew by rememberSaveable { mutableStateOf(false) }
    var inTexts by rememberSaveable { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Found>?>(null) }
    var isLooking by remember { mutableStateOf(false) }
    val spot = realSpot(app, pane.here)
    val wanted = SearchFor(words, kind, if (isLarge) 10_000_000 else 0, if (isNew) System.currentTimeMillis() / 60_000 * 60_000 - 7L * 24 * 3600_000 else 0, inTexts)
    LaunchedEffect(words, kind, isLarge, isNew, inTexts, spot, app.version, app.settings.hidden) {
        if (wanted.isEmpty) {
            found = null
            isLooking = false
            return@LaunchedEffect
        }
        // Not with each letter while somebody types fast
        delay(if (inTexts) 500 else 150)
        isLooking = true
        // On the first page everywhere, in a folder below it
        val top = if (pane.trail.size == 1) app.storages.map { it.path } else listOf(spot.path)
        withContext(Dispatchers.IO) { search(spot.place, top, wanted, app.settings.hidden) { withContext(Dispatchers.Main) { found = it } } }
        isLooking = false
    }
    val rows = remember(found) { found.orEmpty().map { Shown.One(it.item, it.line ?: shell.placeOf(it.item)) } }
    LaunchedEffect(found) { onRows(found.orEmpty().map { it.item }) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Tabs(listOf<Pair<Kind?, String>>(null to stringResource(R.string.all)) + Kind.entries.filter { it != Kind.OTHER }.map { it to stringResource(it.text) }, kind) { kind = it }
        }
        MenuAction(R.drawable.ic_filter, stringResource(R.string.filter)) {
            // Each file in an archive is found by reading it from the beginning
            listOfNotNull(Choice(R.string.only_large, isLarge) { isLarge = !isLarge }, Choice(R.string.only_new, isNew) { isNew = !isNew }, if (spot.place is ArchivePlace) null else Choice(R.string.in_texts, inTexts, divider = true) { inTexts = !inTexts })
        }
    }
    val state = rememberLazyListState()
    Box(Modifier.weight(1f)) {
        when {
            wanted.isEmpty -> Unit
            rows.isEmpty() -> if (isLooking || found == null) Waiting(stringResource(R.string.looking)) else Empty(stringResource(R.string.nothing_found))
            else -> FileList(app, rows, state, pane.chosen, { pane.chosen = it }, words) { item -> shell.open(item, pane, words.trim().substringBefore(' ').takeIf { found.orEmpty().any { it.item.key == item.key && it.line != null } }) }
        }
    }
}
