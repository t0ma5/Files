// Details, many names at once, used space, duplicates, the bin
package files.app.ui

import androidx.compose.ui.platform.LocalResources
import files.app.data.Did
import files.app.data.Thing
import files.app.data.Where
import files.app.data.dayOf
import files.app.data.dayText
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import files.app.R
import files.app.data.BIN_DAYS
import files.app.data.Binned
import files.app.data.Item
import files.app.data.Kind
import files.app.data.NewNames
import files.app.data.PhonePlace
import files.app.data.exactTime
import files.app.data.findDuplicates
import files.app.data.hashOf
import files.app.data.kindOf
import files.app.data.largest
import files.app.data.lengthText
import files.app.data.newNames
import files.app.data.problemWithAll
import files.app.data.Known
import files.app.data.hasNameInside
import files.app.data.insideOf
import files.app.data.nameInside
import files.app.data.scan
import files.app.data.sizeText
import files.app.data.walk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Fact(name: String, value: String, isCode: Boolean = false) = Column(Modifier.fillMaxWidth().padding(horizontal = SidePadding, vertical = 8.dp), Arrangement.spacedBy(2.dp)) {
    Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    if (isCode) Code(value) else Text(value, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
}

@Composable
fun DetailsPage(shell: Shell, items: List<Item>) {
    val app = shell.app
    val one = items.singleOrNull()
    // Counting goes on while the first numbers are shown
    var files by remember { mutableIntStateOf(0) }
    var size by remember { mutableStateOf(0L) }
    var isCounting by remember { mutableStateOf(true) }
    LaunchedEffect(items) {
        withContext(Dispatchers.IO) {
            var count = 0
            var sum = 0L
            suspend fun add(item: Item) {
                if (item.isFolder) return
                count++
                sum += item.size.coerceAtLeast(0)
                if (count % 200 == 0) {
                    files = count
                    size = sum
                }
            }
            for (item in items) if (item.isFolder && !item.isLink) walk(item.place, item.path, hidden = true) { add(it) } else add(item)
            files = count
            size = sum
        }
        isCounting = false
    }
    val more by produceState(emptyList<Known>(), one) { value = if (one != null && one.place is PhonePlace && !one.isFolder) withContext(Dispatchers.IO) { insideOf(app, one) } else emptyList() }
    ToolScreen(stringResource(R.string.details), shell::closePage) {
        Column(Modifier.page().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            SelectionContainer {
                Column {
                    if (one != null) {
                        Fact(stringResource(R.string.name), one.name)
                        Fact(stringResource(R.string.place), one.place.parent(one.path).orEmpty().ifEmpty { titleOf(app, Spot(one.place, "")) }, isCode = true)
                    }
                    val dots = if (isCounting) " …" else ""
                    val exact = if (size >= 1000) stringResource(R.string.size_exact, sizeText(size), String.format(java.util.Locale.ENGLISH, "%,d", size)) else sizeText(size)
                    Fact(stringResource(R.string.size), exact + dots)
                    if (one == null || one.isFolder) Fact(stringResource(R.string.contents), pluralStringResource(R.plurals.files, files, files) + dots)
                    if (one != null && one.changed > 0) Fact(stringResource(R.string.changed), exactTime(one.changed))
                    for (known in more) Fact(stringResource(known.name), known.value, known.isCode)
                }
            }
            if (one != null && !one.isFolder) Checksums(shell, one)
        }
    }
}

@Composable
private fun Checksums(shell: Shell, item: Item) {
    val kinds = listOf("SHA-256", "SHA-1", "MD5")
    var sums by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var working by remember { mutableStateOf<Job?>(null) }
    var other by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    Group(R.string.checksums)
    if (sums.isEmpty()) {
        Press(stringResource(R.string.work_out), stringResource(if (working == null) R.string.checksums_note else R.string.reading)) {
            if (working == null) {
                working = scope.launch {
                    try {
                        sums = withContext(Dispatchers.IO) { kinds.associateWith { hashOf(item, it) } }
                    } catch (e: IOException) {
                        shell.app.tell(shell.wordsFor(e))
                    } catch (e: SecurityException) {
                        shell.app.tell(shell.wordsFor(e))
                    }
                    working = null
                }
            }
        }
        return
    }
    for (kind in kinds) {
        Box(Modifier.clickable(onClickLabel = stringResource(R.string.copy)) {
            clipboard.setPrimaryClip(ClipData.newPlainText(kind, sums.getValue(kind)))
            shell.app.tell(shell.text(R.string.copied_text))
        }) { Fact(kind, sums.getValue(kind), isCode = true) }
    }
    Column(Modifier.padding(horizontal = SidePadding, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        LineField(other, { other = it }, stringResource(R.string.compare))
        val clean = other.filterNot { it.isWhitespace() }.lowercase()
        if (clean.isNotEmpty()) {
            val same = sums.entries.find { it.value == clean }
            Text(if (same != null) stringResource(R.string.same_sum, same.key) else stringResource(R.string.other_sum), color = if (same != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private enum class Naming { NUMBERS, REPLACE, CONTENT }

@Composable
fun NewNamesPage(shell: Shell, items: List<Item>) {
    var how by remember { mutableStateOf(Naming.NUMBERS) }
    var word by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("1") }
    var find by remember { mutableStateOf("") }
    var by by remember { mutableStateOf("") }
    val folders = items.map { it.place to it.place.parent(it.path).orEmpty() }.distinct()
    // Names that are in the folder already and stay
    val others by produceState<List<String>?>(null, items) {
        value = withContext(Dispatchers.IO) {
            val own = items.mapTo(HashSet()) { it.key }
            folders.flatMap { (place, folder) -> runCatching { place.list(folder) }.getOrDefault(emptyList()) }.filter { it.key !in own }.map { it.name }
        }
    }
    // Read when somebody asks for it. null: not yet
    var known by remember { mutableStateOf<Map<String, String>?>(null) }
    var looked by remember { mutableIntStateOf(0) }
    val canLook = remember(items) { items.any(::hasNameInside) }
    if (how == Naming.CONTENT) LaunchedEffect(items) {
        looked = 0
        if (known == null) known = withContext(Dispatchers.IO) {
            val found = HashMap<String, String>()
            for (item in items) {
                ensureActive()
                if (hasNameInside(item)) nameInside(item)?.let { found[item.key] = it }
                looked++
            }
            found
        }
    }
    val content = known
    val names = when (how) {
        Naming.NUMBERS -> newNames(items, NewNames.Numbered(word, first.toIntOrNull() ?: 1))
        Naming.REPLACE -> newNames(items, NewNames.Replaced(find, by))
        // The names in the folder too, or one could be taken
        Naming.CONTENT -> if (content == null || others == null) items.map { it.name } else remember(content, others) { newNames(items, NewNames.ByContent(content, others.orEmpty())) }
    }
    val problem = problemWithAll(names, others.orEmpty())
    val isSame = names == items.map { it.name }
    ToolScreen(stringResource(R.string.rename), shell::closePage, {
        if (problem == null && !isSame) IconAction(R.drawable.ic_check, stringResource(R.string.rename), {
            shell.closePage()
            shell.renameAll(items, names)
        })
    }) {
        Column(Modifier.page()) {
            Tabs(listOfNotNull(Naming.NUMBERS to stringResource(R.string.with_numbers), Naming.REPLACE to stringResource(R.string.find_replace), if (canLook) Naming.CONTENT to stringResource(R.string.by_content) else null), how) { how = it }
            if (how == Naming.CONTENT) {
                val silent = if (content == null) 0 else items.count { it.key !in content }
                val note = if (content == null) stringResource(R.string.reading_files) + " · " + stringResource(R.string.found_of, looked, items.size) else if (silent > 0) pluralStringResource(R.plurals.names_kept, silent, silent) else stringResource(R.string.by_content_note)
                Text(note, Modifier.padding(horizontal = SidePadding, vertical = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            } else Row(Modifier.padding(horizontal = SidePadding, vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
                if (how == Naming.NUMBERS) {
                    LineField(word, { word = it }, stringResource(R.string.word), Modifier.weight(2f))
                    LineField(first, { new -> first = new.filter { it.isDigit() }.take(6) }, stringResource(R.string.from_number), Modifier.weight(1f), keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done))
                } else {
                    LineField(find, { find = it }, stringResource(R.string.find), Modifier.weight(1f))
                    LineField(by, { by = it }, stringResource(R.string.replace_by), Modifier.weight(1f))
                }
            }
            if (problem != null && !isSame) Text(stringResource(problem), Modifier.padding(horizontal = SidePadding), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.weight(1f)) {
                items(items.zip(names), { it.first.key }) { (item, name) ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = SidePadding)) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(name, Modifier.padding(top = 10.dp), MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                        Text(item.name, Modifier.padding(bottom = 10.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

// Looked through once, for both pages
@Composable
private fun scanned(shell: Shell): Int {
    var count by remember { mutableIntStateOf(0) }
    val app = shell.app
    LaunchedEffect(app.version) {
        val (found, grown) = withContext(Dispatchers.IO) { scan(app.phone, app.storages.map { it.path }) { count = it }.let { all ->
            // Something may have been locked away meanwhile, and its name must not come back
            all to app.space.look(all.sizes.filterKeys { File(it).isDirectory })
        } }
        shell.grown = grown
        shell.scan = found
    }
    return count
}

@Composable
fun SpacePage(shell: Shell) {
    val app = shell.app
    val count = scanned(shell)
    val found = shell.scan
    var tab by remember { mutableIntStateOf(0) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var binned by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(app.version) { binned = withContext(Dispatchers.IO) { app.bin.list().sumOf { app.bin.sizeOf(it) } } }
    ToolScreen(stringResource(R.string.used_space), shell::closePage, { DeleteChosen(shell, found?.files.orEmpty(), chosen) { chosen = emptySet() } }) {
        Tabs(listOf(0 to stringResource(R.string.kinds), 1 to stringResource(R.string.large_files), 2 to stringResource(R.string.large_folders), 3 to stringResource(R.string.grown)), tab) { tab = it }
        JobRows(app)
        when {
            tab == 0 -> Column(Modifier.page().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
                for (storage in app.storages) {
                    val file = File(storage.path)
                    val all = file.totalSpace
                    val used = all - file.usableSpace
                    Column(Modifier.padding(horizontal = SidePadding, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
                        Text(storage.name ?: stringResource(R.string.phone), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                        Part(if (all > 0) used.toFloat() / all else 0f)
                        Text(stringResource(R.string.used_of, sizeText(used), sizeText(all)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
                // Nobody finds it otherwise: the bin is in no folder
                binned?.takeIf { it > 0 }?.let { size -> Press(stringResource(R.string.bin), stringResource(R.string.bin_takes, sizeText(size))) { shell.show(Page.Bin) } }
                Group(R.string.files_by_kind)
                if (found == null) {
                    Text(stringResource(R.string.looked_at, count), Modifier.padding(horizontal = SidePadding, vertical = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                } else {
                    val most = found.kinds.values.maxOrNull() ?: 1
                    for ((kind, size) in found.kinds.entries.sortedByDescending { it.value }) {
                        Column(Modifier.padding(horizontal = SidePadding, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
                            Row {
                                Text(stringResource(kind.text), Modifier.weight(1f), MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                                Text(sizeText(size), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            }
                            Part(size.toFloat() / most.coerceAtLeast(1))
                        }
                    }
                    Text(stringResource(R.string.space_note), Modifier.padding(horizontal = SidePadding, vertical = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    Press(stringResource(R.string.duplicates), stringResource(R.string.duplicates_note)) { shell.show(Page.Duplicates) }
                    Press(stringResource(R.string.clean_up), stringResource(R.string.clean_up_note)) { shell.show(Page.CleanUp) }
                }
            }
            found == null -> Waiting(stringResource(R.string.looking))
            tab == 1 -> {
                val rows = remember(found) { found.largest().map { Shown.One(it, shell.placeOf(it), sizeText(it.size)) } }
                if (rows.isEmpty()) Empty(stringResource(R.string.folder_empty)) else FileList(app, rows, rememberLazyListState(), chosen, { chosen = it }) { shell.open(it, null) }
            }
            tab == 3 -> {
                val grown = shell.grown
                Text(
                    if (grown == null) stringResource(R.string.grown_later) else stringResource(R.string.grown_since, dayText(LocalResources.current, dayOf(grown.since))), Modifier.page().padding(horizontal = SidePadding, vertical = 12.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
                val rows = remember(grown) { grown?.folders.orEmpty().map { (path, more) -> Item(app.phone, path, path.substringAfterLast('/'), true, -1, -1).let { Shown.One(it, shell.placeOf(it), "+" + sizeText(more)) } } }
                if (grown != null && rows.isEmpty()) Empty(stringResource(R.string.none_grown)) else FileList(app, rows, rememberLazyListState(), null, {}) { shell.goTo(Where(app.phone.id, it.path)) }
            }
            else -> {
                val rows = remember(found) { found.folders.map { (folder, size) -> Shown.One(folder, shell.placeOf(folder), sizeText(size)) } }
                if (rows.isEmpty()) Empty(stringResource(R.string.folder_empty)) else FileList(app, rows, rememberLazyListState(), null, {}) { shell.show(Page.Details(listOf(it))) }
            }
        }
    }
}

// A thin line that is filled in part
@Composable
private fun Part(part: Float) = Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.outlineVariant)) {
    Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).height(2.dp).background(MaterialTheme.colorScheme.onSurface))
}

@Composable
private fun DeleteChosen(shell: Shell, files: List<Item>, chosen: Set<String>, onDone: () -> Unit) {
    if (chosen.isNotEmpty()) IconAction(R.drawable.ic_delete, pluralStringResource(R.plurals.delete_chosen, chosen.size, chosen.size), { shell.delete(files.filter { it.key in chosen }, onDone) })
}

@Composable
fun DuplicatesPage(shell: Shell) {
    val app = shell.app
    val found = shell.scan
    var groups by remember { mutableStateOf<List<List<Item>>?>(null) }
    var part by remember { mutableFloatStateOf(0f) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Android keeps the same hidden file in several folders, and needs all of them
    val hidden = app.settings.hidden
    LaunchedEffect(found, hidden) { if (found != null) groups = withContext(Dispatchers.IO) { findDuplicates(if (hidden) found.files else found.files.filter { "/." !in it.path }) { part = it } } }
    val now = groups
    ToolScreen(stringResource(R.string.duplicates), shell::closePage, {
        if (!now.isNullOrEmpty()) {
            MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
                listOfNotNull(
                    // One of each group always stays
                    Choice(R.string.select_newer) { chosen = now.flatMap { it.drop(1) }.mapTo(HashSet()) { it.key } },
                    if (chosen.isNotEmpty()) Choice(R.string.select_none) { chosen = emptySet() } else null,
                )
            }
        }
        DeleteChosen(shell, now.orEmpty().flatten(), chosen) {
            groups = now.orEmpty().map { group -> group.filter { it.key !in chosen } }.filter { it.size > 1 }
            chosen = emptySet()
        }
    }) {
        when {
            now == null -> Waiting(stringResource(R.string.compared, (part * 100).toInt()))
            now.isEmpty() -> Empty(stringResource(R.string.no_duplicates))
            else -> {
                val rows = now.flatMapIndexed { i, group ->
                    listOf(Shown.Head(stringResource(R.string.duplicate_group, group.size), "$i")) + group.map { Shown.One(it, shell.placeOf(it), sizeText(it.size)) }
                }
                // The last one of a group can't be chosen, or all of them would be gone
                FileList(app, rows, rememberLazyListState(), chosen, { new ->
                    val whole = now.filter { group -> group.all { it.key in new } }
                    if (whole.isNotEmpty()) app.tell(shell.text(R.string.one_stays))
                    chosen = new - whole.map { it[0].key }.toSet()
                }) { shell.open(it, null) }
            }
        }
    }
}

@Composable
fun BinPage(shell: Shell) {
    val app = shell.app
    var things by remember { mutableStateOf<List<Binned>?>(null) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var asks by remember { mutableStateOf<List<Binned>?>(null) }
    // Of each box. Large folders take a moment, so the list comes first.
    var sizes by remember { mutableStateOf<Map<String, Long>?>(null) }
    LaunchedEffect(app.version) {
        val found = withContext(Dispatchers.IO) { app.bin.list() }
        things = found
        sizes = withContext(Dispatchers.IO) { found.associate { it.box to app.bin.sizeOf(it) } }
    }
    val now = things.orEmpty()
    val picked = now.filter { it.item.key in chosen }
    BackHandler(chosen.isNotEmpty()) { chosen = emptySet() }
    val restore = { all: List<Binned> ->
        chosen = emptySet()
        shell.quickly {
            var done = 0
            var error: IOException? = null
            val things = ArrayList<Thing>()
            for (one in all) {
                try {
                    things += Thing(null, Where(app.phone.id, app.bin.restore(one)))
                    done++
                } catch (e: IOException) {
                    error = e
                }
            }
            val why = error
            shell.note(Did.RESTORED, things);
            { app.tell(if (why == null) shell.count(R.plurals.restored, done) else shell.wordsFor(why)) }
        }
    }
    ToolScreen(if (chosen.isEmpty()) stringResource(R.string.bin) else pluralStringResource(R.plurals.selected, chosen.size, chosen.size), { if (chosen.isNotEmpty()) chosen = emptySet() else shell.closePage() }, {
        if (picked.isNotEmpty()) {
            IconAction(R.drawable.ic_restore, stringResource(R.string.restore), { restore(picked) })
            IconAction(R.drawable.ic_delete, stringResource(R.string.delete_for_good), { asks = picked })
        } else if (now.isNotEmpty()) {
            MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
                listOf(Choice(R.string.select_all) { chosen = now.mapTo(HashSet()) { it.item.key } }, Choice(R.string.empty_bin) { asks = now })
            }
        }
    }) {
        JobRows(app)
        when {
            things == null -> Waiting()
            now.isEmpty() -> Empty(stringResource(R.string.bin_empty))
            else -> {
                val all = sizes
                Text((if (all != null) stringResource(R.string.bin_size, sizeText(all.values.sum())) + " " else "") + stringResource(R.string.bin_note, BIN_DAYS), Modifier.padding(horizontal = SidePadding).padding(bottom = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                val time = System.currentTimeMillis()
                val rows = now.map { Shown.One(it.item, listOfNotNull(app.phone.parent(it.from).orEmpty().removePrefix(app.main).trim('/').ifEmpty { stringResource(R.string.phone) }, all?.get(it.box)?.let(::sizeText)).joinToString(" · "), pluralStringResource(R.plurals.days_left, it.daysLeft(time), it.daysLeft(time))) }
                // What is in the bin isn't opened, only chosen
                FileList(app, rows, rememberLazyListState(), chosen, { chosen = it }) { chosen = setOf(it.key) }
            }
        }
    }
    asks?.let { all ->
        Question(pluralStringResource(R.plurals.delete_title, all.size, all.size), stringResource(R.string.delete_note), stringResource(R.string.delete), { asks = null }, {
            asks = null
            chosen = emptySet()
            var done = 0
            app.jobs.start(R.string.deleting, { running ->
                for (one in all) {
                    kotlinx.coroutines.currentCoroutineContext().let { if (it[Job]?.isActive == false) throw kotlinx.coroutines.CancellationException() }
                    app.bin.deleteForGood(one)
                    done++
                    running.tell(done.toFloat() / all.size, shell.text(R.string.deleting_of, done, all.size))
                }
            }) { error -> app.tell(if (error is IOException) shell.wordsFor(error) else shell.count(R.plurals.deleted, done)) }
        }, danger = true)
    }
}
