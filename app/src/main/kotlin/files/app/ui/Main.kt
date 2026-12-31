// Which page is shown, and the first one with its lists
package files.app.ui

import files.app.data.sorted
import files.app.data.Sort
import androidx.compose.runtime.produceState
import files.app.data.hasWords
import files.app.data.folderForSums
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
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
            // Not over the buttons at the bottom
            MessageBar(messages, Modifier.align(Alignment.BottomCenter).padding(bottom = when (shell.pages.lastOrNull()) {
                is Page.Choose -> 72.dp
                is Page.Pictures -> 60.dp
                is Page.Play -> 112.dp
                else -> 0.dp
            }))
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
    is Page.Pictures -> PicturesPage(shell, page, shell::closePage)
    is Page.Play -> PlayPage(shell, page, shell::closePage)
    is Page.Details -> DetailsPage(shell, page.items)
    is Page.Sums -> SumsPage(shell, page.list)
    is Page.Choose -> ChoosePage(shell, stringResource(page.title), stringResource(page.action), page.start, shell::closePage, page.onFiles, page.onChoose)
    is Page.NewNamesOf -> NewNamesPage(shell, page.items)
    is Page.Compare -> ComparePage(shell, page.first, page.second)
    is Page.Backup -> BackupPage(shell, page.from, page.to)
    Page.Backups -> BackupsPage(shell)
    Page.CleanUp -> CleanUpPage(shell)
    Page.Space -> SpacePage(shell)
    Page.Duplicates -> DuplicatesPage(shell)
    Page.Bin -> BinPage(shell)
    Page.Locked -> LockedPage(shell)
    is Page.Unlock -> UnlockPage(shell, page)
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

@Composable
private fun Browse(shell: Shell, start: Start?, onStarted: () -> Unit) {
    val app = shell.app
    // After Android ended the app the same folders are open again. After the user ended it, only if they want that.
    var kept by rememberSaveable { mutableStateOf(if (app.settings.reopen) app.settings.open else "") }
    val before = remember { openIn(kept) }
    val first = remember { (before?.folders ?: listOf(null)).map { paneAt(app, it) } }
    val tabs = remember { OpenTabs(first, before?.active ?: 0) }
    // Other apps are asked for their folders, and they may be slow
    var isAsking by remember { mutableStateOf(before?.folders.orEmpty().any { it.place != app.phone.id }) }
    LaunchedEffect(Unit) {
        if (isAsking) before?.folders?.zip(first)?.forEach { (where, pane) ->
            if (where.place == app.phone.id) return@forEach
            val begin = pane.here
            var isSilent = false
            val spot = withContext(Dispatchers.IO) {
                try {
                    app.places().find { it.id == where.place }?.let { place -> Spot(place, where.path).also { place.list(where.path) } }
                } catch (_: IOException) {
                    isSilent = true
                    null
                } catch (_: RuntimeException) {
                    isSilent = true
                    null
                }
            }
            // The next time it may answer
            if (isSilent && pane.here == begin) pane.missing = where
            // Unless somebody went on meanwhile
            if (spot != null && pane.here == begin) {
                while (pane.back()) { }
                pane.open(spot)
            }
        }
        isAsking = false
    }
    val pane = tabs.front
    var part by rememberSaveable { mutableStateOf(FirstPage.FOLDERS) }
    remember { tabs.front.apply { this.part = part } }
    LaunchedEffect(pane.part, pane) { part = pane.part }
    DisposableEffect(tabs) {
        shell.onMoved = tabs::follow
        onDispose { shell.onMoved = {} }
    }
    var words by rememberSaveable { mutableStateOf<String?>(null) }
    var isSelecting by remember { mutableStateOf(false) }
    // What the open list shows, for "Select all"
    var shown by remember { mutableStateOf<List<Item>>(emptyList()) }
    val here = pane.here
    // Of an archive only the folder it is in
    val active = tabs.active
    val open = tabs.all.map { one -> one.missing ?: (one.trail.lastOrNull { it.place is PhonePlace || it.place is SafPlace } ?: Spot(app.phone, app.main)).let { Where(it.place.id, it.path) } }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(open, active, app.settings.reopen, isAsking, lifecycle) {
        if (isAsking) return@LaunchedEffect
        kept = textOf(OpenFolders(open, active))
        // There can be two windows. The one that was used last counts.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { app.settings.open = if (app.settings.reopen) kept else "" }
    }
    // The card is there now
    LaunchedEffect(app.storages) {
        for (one in tabs.all) one.missing?.let { where -> if (where.place == app.phone.id && isThere(app, where.path)) one.open(Spot(app.phone, where.path)) }
    }
    LaunchedEffect(start) {
        if (start != null) {
            words = null
            pane.part = FirstPage.FOLDERS
            // A text may have changes that are not saved
            if (shell.pages.none { it is Page.Text }) while (shell.pages.isNotEmpty()) shell.closePage()
            val folder = start.folder
            if (folder != null) {
                if (File(folder).isDirectory && app.phone.storageOf(folder) != null) pane.open(Spot(app.phone, folder)) else app.tell(shell.text(R.string.folder_gone))
            } else {
                // From the icon: as if the app had just been opened, but the other tabs stay
                while (pane.back()) { }
                pane.chosen = emptySet()
                when (start.page) {
                    PAGE_SEARCH -> words = ""
                    PAGE_RECENT -> pane.part = FirstPage.RECENT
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
            pane.part = FirstPage.FOLDERS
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
    LaunchedEffect(here, pane.part, words == null, pane) { isSelecting = false }
    val isHome = pane.isHome
    // Of three and more, "Back" would close one after the other, and nobody wants that who only leaves the app
    val hasTwo = tabs.all.size == 2
    // Android 11, and an app that was opened from the icon of a folder, would end here, and the tabs with it.
    // When another app opened this one, "Back" goes there.
    val staysOpen = tabs.all.size > 2 && shell.activity.isTaskRoot
    BackHandler(selecting || words != null || !isHome || pane.isMixed || hasTwo || staysOpen) {
        when {
            selecting -> clear()
            words != null -> words = null
            pane.back() -> Unit
            pane.isMixed -> pane.part = FirstPage.FOLDERS
            hasTwo -> tabs.close(tabs.all[1])
            else -> shell.activity.moveTaskToBack(true)
        }
    }
    val addPlace = rememberAddPlace(shell)
    Column(Modifier.fillMaxSize().statusBarsPadding().besideCutout()) {
        when {
            selecting -> ChosenRow(shell, chosen, shown, tabs, clear, { words = null }, if (words != null || pane.isMixed) { item ->
                item.place.parent(item.path)?.let { folder ->
                    clear()
                    words = null
                    pane.part = FirstPage.FOLDERS
                    pane.open(Spot(item.place, folder))
                }
            } else null)
            words != null -> SearchRow(words.orEmpty(), { words = it }, stringResource(R.string.search), stringResource(R.string.close_search)) { words = null }
            else -> Top(shell, tabs, { words = "" }, { isSelecting = true }, addPlace)
        }
        JobRows(app)
        when {
            words != null -> SearchBody(shell, pane, words.orEmpty()) { shown = it }
            else -> Folders(shell, tabs, isSelecting, selecting) { shown = it }
        }
    }
}

// Nobody can look into Android/data without Shizuku or root, so such a folder counts as there. Its page says what is needed.
private fun isThere(app: FilesApp, path: String) = path.isNotEmpty() && app.phone.storageOf(path) != null && (isClosed(path, app.storages.map { it.path }) || File(path).isDirectory)

// null, or a folder that is gone: the one the app begins with
private fun paneAt(app: FilesApp, where: Where?): Pane {
    val path = where?.path?.takeIf { where.place == app.phone.id && isThere(app, it) } ?: app.settings.startFolder.takeIf { isThere(app, it) } ?: app.main
    return Pane(Spot(app.phone, app.main)).apply {
        if (path != app.main) open(Spot(app.phone, path))
        // On a card that is not in the phone right now
        if (where != null && where.place == app.phone.id && app.phone.storageOf(where.path) == null) missing = where
    }
}

// Upright the one in front, on its side also the one before it
@Composable
private fun ColumnScope.Folders(shell: Shell, tabs: OpenTabs, isSelecting: Boolean, selecting: Boolean, onRows: (List<Item>) -> Unit) = BoxWithConstraints(Modifier.weight(1f)) {
    val front = tabs.front
    val other = if (maxWidth >= 600.dp) tabs.other else null
    Column {
        if (!tabs.isOne) TabRow(
            tabs.all.map { titleOf(shell.app, it.here) }, tabs.active, tabs.all.indexOf(other), !selecting,
            { tabs.show(tabs.all[it]) }, { tabs.close(front) }, { tabs.add(Pane(Spot(shell.app.phone, shell.app.main))) },
        )
        if (other == null) {
            // Two tabs may show the same folder, and still are two lists
            key(front) { OneFolder(shell, front, isSelecting, selecting, onRows) }
            return@Column
        }
        Row(Modifier.fillMaxSize()) {
            tabs.all.filter { it === front || it === other }.forEachIndexed { i, pane ->
                if (i > 0) VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                key(pane) {
                    val isFront = pane === front
                    // A touch anywhere in it makes it the one that search, plus and menu are for
                    Box(Modifier.weight(1f).fillMaxHeight().activeOnTouch { tabs.show(pane) }) {
                        var rows by remember { mutableStateOf<List<Item>>(emptyList()) }
                        LaunchedEffect(isFront, rows) { if (isFront) onRows(rows) }
                        OneFolder(shell, pane, isSelecting && isFront, selecting && isFront) { rows = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun OneFolder(shell: Shell, pane: Pane, isSelecting: Boolean, selecting: Boolean, onRows: (List<Item>) -> Unit) = Column(Modifier.fillMaxSize()) {
    if (!pane.isHome) {
        PathRow(shell.app, pane.here, pane::upTo)
    } else {
        Tabs(
            listOfNotNull(
                FirstPage.FOLDERS to stringResource(R.string.folders), FirstPage.RECENT to stringResource(R.string.recent),
                if (hasFavorites(shell.app) || pane.part == FirstPage.FAVORITES) FirstPage.FAVORITES to stringResource(R.string.favorites) else null,
            ),
            pane.part, icons = mapOf(FirstPage.FAVORITES to R.drawable.ic_star_filled), isOn = !selecting,
        ) {
            pane.chosen = emptySet()
            pane.part = it
        }
    }
    if (pane.isMixed) {
        if (pane.part == FirstPage.RECENT) RecentBody(shell, pane, onRows) else FavoritesBody(shell, pane, onRows)
    } else Box(Modifier.weight(1f)) { FolderBody(shell, pane, pane.here, isSelecting, onRows) }
}

// What was deleted may come back out of the bin, so it is still known, but there is nothing to show
@Composable
private fun hasFavorites(app: FilesApp): Boolean {
    val stars = app.settings.stars
    val has by produceState(stars.isNotEmpty(), stars, app.version, app.storages) {
        value = withContext(Dispatchers.IO) { stars.any { app.phone.storageOf(it) == null || File(it).exists() } }
    }
    return has && stars.isNotEmpty()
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
            if (app.storages.none { it.path == path }) {
                app.settings.stars += path
                app.tell(shell.text(R.string.in_favorites))
            }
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
private fun Top(shell: Shell, tabs: OpenTabs, onSearch: () -> Unit, onSelect: () -> Unit, addPlace: ManagedActivityResultLauncher<Uri?, Uri?>) {
    val app = shell.app
    val pane = tabs.front
    val isHome = pane.isHome
    val isMixed = pane.isMixed
    val here = pane.here
    val real = realSpot(app, here)
    val icons: @Composable RowScope.() -> Unit = {
        IconAction(R.drawable.ic_search, stringResource(R.string.search), onSearch)
        val canMake = !isMixed && real.place.canChange(real.path) && (real.place !is ClosedPlace || app.closed.isOpen)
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
        val zip = (here.place as? ArchivePlace)?.takeIf(shell::canChange)
        if (zip != null) {
            MenuAction(R.drawable.ic_add, stringResource(R.string.new_thing)) {
                listOf(
                    Choice(R.string.add_files) { shell.chooseForZip(zip, here.path) },
                    Choice(R.string.new_folder) { shell.ask = Ask.NewFolder(here) },
                )
            }
        }
        MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
            val toCompare = if (canCompare(app, real)) othersOf(app, tabs).filter { canCompare(app, it) } else emptyList()
            listOfNotNull(
                Choice(R.string.select, action = onSelect),
                if (isMixed) null else Choice(R.string.sort_by) { shell.ask = Ask.Sorting(real) },
                if (toCompare.isEmpty() || isMixed) null else Choice(R.string.compare_folders) { shell.withTab(R.string.compare_with_tab, toCompare, tabs) { shell.show(Page.Compare(real, it)) } },
                Choice(R.string.new_tab, divider = true) { tabs.add(Pane(Spot(app.phone, app.main))) },
                if (tabs.isOne) null else Choice(R.string.close_tab) { tabs.close(pane) },
                if (tabs.all.size < 3) null else Choice(R.string.close_others) {
                    val closed = tabs.all.size - 1
                    app.tell(shell.count(R.plurals.tabs_closed, closed), tabs.closeOthers())
                },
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
                if (isHome) Choice(R.string.backup, divider = true) { shell.show(Page.Backups) } else null,
                Choice(R.string.used_space, divider = !isHome) { shell.show(Page.Space) },
                Choice(R.string.bin) { shell.show(Page.Bin) },
                if (isHome) Choice(R.string.last_changes) { shell.show(Page.Changes) } else null,
                Choice(R.string.settings, divider = true) { shell.show(Page.Settings) },
            )
        }
    }
    // Only where there is something to jump to
    val jump = if (pane.canJump) Modifier.clickable(onClickLabel = stringResource(if (pane.isAtTop) R.string.back_down else R.string.to_top), onClick = pane::jump) else Modifier
    if (isHome) {
        TitleRow(stringResource(R.string.app_name), onTitle = jump, icons = icons)
    } else {
        TopRow {
            IconAction(R.drawable.ic_back, stringResource(R.string.back), { pane.back() }, Modifier.padding(start = 6.dp))
            Box(Modifier.weight(1f).then(jump).heightIn(min = 48.dp), Alignment.CenterStart) {
                Text(titleOf(app, here), Modifier.padding(start = 6.dp, end = 12.dp).semantics { heading() }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            }
            icons()
        }
    }
}

// Each file in an archive is found by reading it from the beginning, so comparing would take hours
private fun canCompare(app: FilesApp, spot: Spot) = spot.place !is ArchivePlace && (spot.place !is ClosedPlace || app.closed.isOpen)

// The folders in the other tabs, each once. Who sees "Recent" or the favorites doesn't think of a folder.
private fun othersOf(app: FilesApp, tabs: OpenTabs): List<Spot> = tabs.all.filter { it !== tabs.front && !it.isMixed }.map { realSpot(app, it.here) }.distinct() - realSpot(app, tabs.front.here)

// With two tabs it is clear which one is meant
private fun Shell.withTab(title: Int, others: List<Spot>, tabs: OpenTabs, then: (Spot) -> Unit) {
    if (tabs.all.size == 2) then(others.first()) else ask = Ask.WhichTab(title, others, then)
}

// In the place of the title while files are chosen
@Composable
private fun ChosenRow(shell: Shell, chosen: List<Item>, shown: List<Item>, tabs: OpenTabs, onClear: () -> Unit, onTab: () -> Unit, onShow: ((Item) -> Unit)?) {
    val app = shell.app
    val pane = tabs.front
    val zip = chosen.firstOrNull()?.place?.takeIf(shell::canChange)
    val inArchive = chosen.any { it.place is ArchivePlace }
    SelectionRow(chosen.size, pluralStringResource(R.plurals.selected, chosen.size, chosen.size), stringResource(R.string.cancel), onClear) {
        if (chosen.isNotEmpty()) {
            IconAction(R.drawable.ic_copy, stringResource(if (inArchive) R.string.extract else R.string.copy), { shell.chooseAndTransfer(chosen, false, onClear) })
            if (!inArchive) {
                IconAction(R.drawable.ic_move, stringResource(R.string.move), { shell.chooseAndTransfer(chosen, true, onClear) })
                IconAction(R.drawable.ic_share, stringResource(R.string.share), { shell.share(chosen) })
            }
            if (!inArchive || zip != null) IconAction(R.drawable.ic_delete, stringResource(R.string.delete), { shell.delete(chosen, onClear) })
        }
        MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
            val one = chosen.singleOrNull()
            val isOnPhone = chosen.isNotEmpty() && chosen.all { it.place is PhonePlace }
            val others = if (chosen.isEmpty()) emptyList() else othersOf(app, tabs)
            val toMove = if (inArchive) emptyList() else others.filter { it.place.canChange(it.path) }
            val toCopy = others.filter { it.place.canChange(it.path) || !inArchive && shell.canChange(it.place) }
            val isPair = tabs.all.size == 2
            listOfNotNull(
                if (one != null && onShow != null) Choice(R.string.show_in_folder) { onShow(one) } else null,
                Choice(R.string.select_all) { pane.chosen = shown.mapTo(HashSet()) { it.key } },
                if (chosen.size == 2) Choice(R.string.select_between) {
                    val places = chosen.map { shown.indexOf(it) }
                    pane.chosen = shown.subList(places.min(), places.max() + 1).mapTo(HashSet()) { it.key }
                } else null,
                if (one != null && one.isFolder) Choice(R.string.open_in_tab) {
                    onClear()
                    // What was searched for is not what the new tab is for
                    onTab()
                    tabs.add(Pane(pane.trail + Spot(one.place, one.path)))
                } else null,
                if (toCopy.isNotEmpty()) Choice(if (isPair) R.string.copy_to_other else R.string.copy_to_tab) {
                    shell.withTab(R.string.copy_to_which, toCopy, tabs) {
                        shell.transfer(chosen, false, it)
                        onClear()
                    }
                } else null,
                if (toMove.isNotEmpty()) Choice(if (isPair) R.string.move_to_other else R.string.move_to_tab) {
                    shell.withTab(R.string.move_to_which, toMove, tabs) {
                        shell.transfer(chosen, true, it)
                        onClear()
                    }
                } else null,
                if (chosen.isEmpty() || inArchive && (zip == null || one == null)) null else Choice(R.string.rename) { if (one != null) shell.ask = Ask.Rename(one) else shell.show(Page.NewNamesOf(chosen)) },
                if (one != null && !one.isFolder && !inArchive) Choice(R.string.open_with) { shell.openWith(one, choose = true) } else null,
                if (one != null && shell.canOpenHere(one)) Choice(R.string.open_in_files) { shell.openHere(one, shown) } else null,
                if (one != null && !one.isFolder && !isText(one.name) && !(shell.canOpenHere(one) && hasWords(one.name))) Choice(R.string.open_as_text) { shell.openAsText(one) } else null,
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
                // One list for one folder
                if (chosen.isNotEmpty() && !inArchive && chosen.map { it.place to it.place.parent(it.path) }.distinct().size == 1 && chosen[0].place.canChange(folderForSums(chosen))) Choice(R.string.make_sums) {
                    onClear()
                    shell.makeSumFile(chosen)
                } else null,
                if (isOnPhone) Choice(R.string.lock_away) { shell.askToHide(chosen) } else null,
                if (isOnPhone) chosen.all { it.path in app.settings.stars }.let { are ->
                    Choice(R.string.favorite, are) {
                        if (are) shell.noFavorite(chosen.mapTo(HashSet()) { it.path }) else shell.favorite(chosen)
                        onClear()
                    }
                } else null,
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
    DisposableEffect(state) {
        pane.mixed = state
        onDispose { if (pane.mixed === state) pane.mixed = null }
    }
    if (kinds.size > 1) Tabs(listOf<Pair<Kind?, String>>(null to stringResource(R.string.all)) + kinds.map { it to stringResource(it.text) }, wanted, isOn = pane.chosen.isEmpty()) { kind = it }
    Box(Modifier.weight(1f)) {
        when {
            files == null -> Waiting()
            rows.isEmpty() -> Empty(stringResource(R.string.nothing_recent))
            else -> FileList(app, rows, state, pane.chosen, { pane.chosen = it }, mark = markByHead) { shell.open(it, pane, beside = fitting) }
        }
    }
}

// Folders first, then files. away: on a card that is not in the phone
private class Favorites(val items: List<Item>, val away: List<String>)

@Composable
private fun ColumnScope.FavoritesBody(shell: Shell, pane: Pane, onRows: (List<Item>) -> Unit) {
    val app = shell.app
    var found by remember { mutableStateOf<Favorites?>(null) }
    val stars = app.settings.stars
    LaunchedEffect(app.version, stars, app.storages) {
        found = withContext(Dispatchers.IO) {
            val (there, away) = stars.partition { app.phone.storageOf(it) != null }
            // A list from a settings file can have anything in it, and a card can be pulled out right now
            Favorites(sorted(there.mapNotNull { runCatching { app.phone.item(it) }.getOrNull() }, Sort.NAME, foldersFirst = true), away.sorted())
        }
    }
    // The one on a missing card that was pressed
    var asked by remember { mutableStateOf<String?>(null) }
    val notThere = stringResource(R.string.not_connected)
    val rows = remember(found, notThere) {
        found?.items.orEmpty().map { Shown.One(it, shell.placeOf(it)) } + found?.away.orEmpty().map { Shown.Way("away:$it", it.substringAfterLast('/'), R.drawable.ic_card, notThere) { asked = it } }
    }
    LaunchedEffect(found) {
        val items = found?.items ?: return@LaunchedEffect
        onRows(items)
        items.mapTo(HashSet()) { it.key }.let { there -> if (!there.containsAll(pane.chosen)) pane.chosen = pane.chosen.filterTo(HashSet()) { it in there } }
    }
    val state = rememberLazyListState()
    DisposableEffect(state) {
        pane.mixed = state
        onDispose { if (pane.mixed === state) pane.mixed = null }
    }
    Box(Modifier.weight(1f)) {
        when {
            found == null -> Waiting()
            rows.isEmpty() -> Empty(stringResource(R.string.no_favorites))
            // All of them have a star here
            else -> FileList(app, rows, state, pane.chosen, { pane.chosen = it }, mark = markBy(Sort.NAME), hasStars = false) { shell.open(it, pane, beside = found?.items.orEmpty()) }
        }
    }
    asked?.let { path ->
        Question(path.substringAfterLast('/'), stringResource(R.string.favorite_away), stringResource(R.string.remove), { asked = null }, {
            asked = null
            shell.noFavorite(setOf(path))
        })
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
            else -> FileList(app, rows, state, pane.chosen, { pane.chosen = it }, words) { item -> shell.open(item, pane, words.trim().substringBefore(' ').takeIf { found.orEmpty().any { it.item.key == item.key && it.line != null } }, found.orEmpty().map { it.item }) }
        }
    }
}
