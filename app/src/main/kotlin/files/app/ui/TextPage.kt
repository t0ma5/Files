// Reading and changing a text
package files.app.ui

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import files.app.data.LockedPlace
import files.app.data.isTable
import files.app.data.isMarkdown
import files.app.data.MOST_TO_EDIT
import androidx.core.net.toUri
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import files.app.R
import files.app.data.ArchivePlace
import files.app.data.Item
import files.app.data.NeedsPassword
import files.app.data.PhonePlace
import files.app.data.TextFile
import files.app.data.bytesOf
import files.app.data.endingOf
import files.app.data.places
import files.app.data.readText
import files.app.data.saveText
import files.app.data.Trouble
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The file as it was when it was read or saved last
private class Known(var item: Item)

private fun saveOnPhone(item: Item, known: Known, bytes: ByteArray) {
    val now = item.place.item(item.path)
    if (now == null || now.size != known.item.size || now.changed != known.item.changed) throw Trouble(R.string.changed_elsewhere)
    saveText(item, bytes)
    item.place.item(item.path)?.let { known.item = it }
}

@Composable
fun TextPage(shell: Shell, item: Item, firstWords: String?, onClose: () -> Unit) {
    val app = shell.app
    val known = remember(item) { Known(item) }
    val save = { bytes: ByteArray ->
        if (item.place is LockedPlace) {
            // The folder must not lock itself in the middle
            app.locked.busy.incrementAndGet()
            try {
                app.locked.write(item.path, item.name, bytes)
                app.locked.refresh()
            } finally {
                app.locked.busy.decrementAndGet()
            }
        } else {
            saveOnPhone(item, known, bytes)
        }
    }
    val read = {
        item.place.item(item.path)?.let { known.item = it }
        item.place.read(item.path)
    }
    TextPage(shell, item.name, read, save.takeIf { item.place is PhonePlace || item.place is LockedPlace }, { shell.openWith(item, choose = true) }, onClose, firstWords, item) {
        // So the next try asks again
        (item.place as? ArchivePlace)?.password = null
    }
}

// save: null when it can only be read. It runs in the background.
@Composable
fun TextPage(shell: Shell, name: String, read: () -> InputStream, save: ((ByteArray) -> Unit)?, onOpenWith: (() -> Unit)?, onClose: () -> Unit, firstWords: String? = null, item: Item? = null, onLocked: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<TextFile?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var text by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf("") }
    var words by remember { mutableStateOf(firstWords) }
    var at by remember { mutableIntStateOf(0) }
    var asksToSave by remember { mutableStateOf(false) }
    var parts by remember { mutableStateOf<Pair<String, List<Part>?>?>(null) }
    WhenLocked(shell.app, item) {
        file = null
        text = ""
        saved = ""
        parts = null
    }
    LaunchedEffect(Unit) {
        try {
            val found = withContext(Dispatchers.IO) { read().use(::readText) }
            if (item != null && isGone(shell.app, item)) return@LaunchedEffect
            text = found.text
            saved = found.text
            file = found
        } catch (e: IOException) {
            if (e is NeedsPassword) onLocked()
            error = e
        } catch (e: SecurityException) {
            error = e
        }
    }
    val open = file
    val canEdit = save != null && open?.canEdit == true
    val settings = shell.app.settings
    val canFormat = (isMarkdown(name) || isTable(name)) && open != null && text.length <= MOST_TO_EDIT
    // While searching the text itself is shown, with the place that was found
    val isFormatted = canFormat && settings.formatted && words == null
    LaunchedEffect(isFormatted, text) {
        if (isFormatted && parts?.first != text) {
            val whole = text
            val found = withContext(Dispatchers.Default) {
                try {
                    if (isTable(name)) tableOf(whole) else partsOf(whole) { shell.start(Intent(Intent.ACTION_VIEW, it.toUri())) }
                } catch (_: RuntimeException) {
                    null
                } catch (_: StackOverflowError) {
                    null
                }
            }
            if (item == null || !isGone(shell.app, item)) parts = whole to found
        }
    }
    val isChanged = canEdit && text != saved
    val doSave = { then: () -> Unit ->
        if (open != null && save != null) {
            val now = text
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { save(bytesOf(now, open)) }
                    saved = now
                    shell.app.changed()
                    shell.app.tell(shell.text(R.string.saved))
                    then()
                } catch (e: IOException) {
                    shell.app.tell(shell.wordsFor(e))
                } catch (e: SecurityException) {
                    shell.app.tell(shell.wordsFor(e))
                }
            }
        }
    }
    if (item?.place is LockedPlace) {
        // A minute later the folder locks itself, and what is not saved would be gone
        var saving by remember { mutableStateOf<Job?>(null) }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
            if (isChanged && open != null && save != null) {
                val now = text
                // From here on, and not only when it is its turn
                val busy = shell.app.locked.busy
                busy.incrementAndGet()
                saving = shell.app.scope.launch {
                    // If it fails, the folder stays open for ten minutes, or until the user is back and sees why
                    for (i in 1..20) try {
                        withContext(Dispatchers.IO) { save(bytesOf(now, open)) }
                        if (!isGone(shell.app, item)) saved = now
                        break
                    } catch (e: IOException) {
                        if (i == 1) shell.app.tell(shell.wordsFor(e))
                        delay(30_000)
                    }
                }.also { it.invokeOnCompletion { busy.decrementAndGet() } }
            }
        }
        LifecycleEventEffect(Lifecycle.Event.ON_START) {
            saving?.cancel()
            saving = null
        }
    }
    val leave = { if (isChanged) asksToSave = true else onClose() }
    BackHandler { if (words != null) words = null else leave() }
    // Looked up again only when the text or the words change
    val found = remember(text, words) { words?.takeIf { it.isNotBlank() }?.let { places(text, it) }.orEmpty() }
    LaunchedEffect(words) { at = 0 }
    val current = found.getOrNull(at.coerceAtMost(found.lastIndex.coerceAtLeast(0)))
    Column(Modifier.fillMaxSize().statusBarsPadding().besideCutout()) {
        if (words != null) {
            TopRow {
                SearchField(words.orEmpty(), { words = it }, Modifier.weight(1f))
                if (found.isNotEmpty()) {
                    Caps(stringResource(R.string.found_of, at.coerceAtMost(found.lastIndex) + 1, found.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    IconAction(R.drawable.ic_down, stringResource(R.string.next), { at = if (at >= found.lastIndex) 0 else at + 1 })
                }
                IconAction(R.drawable.ic_close, stringResource(R.string.close_search), { words = null })
            }
        } else {
            TopRow {
                IconAction(R.drawable.ic_back, stringResource(R.string.back), leave, Modifier.padding(start = 6.dp))
                Text(name, Modifier.weight(1f).padding(start = 6.dp, end = 12.dp).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                if (isChanged) IconAction(R.drawable.ic_check, stringResource(R.string.save), { doSave {} })
                if (open != null) IconAction(R.drawable.ic_search, stringResource(R.string.search), { words = "" })
                val isCode = endingOf(name) !in setOf("txt", "md", "markdown", "")
                val print = Choice(R.string.print) { shell.printText(name, text, isCode) }.takeIf { open != null && canPrint(item) && text.isNotEmpty() && text.length <= MOST_TO_EDIT }
                if (onOpenWith != null || canFormat || print != null) {
                    MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
                        listOfNotNull(
                            if (canFormat) Choice(R.string.formatted, settings.formatted) { settings.formatted = !settings.formatted } else null,
                            print,
                            onOpenWith?.let { Choice(R.string.open_with, action = it) },
                        )
                    }
                }
            }
        }
        when {
            error != null -> FailedPage(shell.wordsFor(error!!), Action(stringResource(R.string.close), onClick = onClose))
            open == null -> Waiting()
            else -> {
                if (save != null && !open.canEdit) Notice(stringResource(if (open.isWhole) R.string.only_read else R.string.only_beginning))
                val isCode = endingOf(name) !in setOf("txt", "md", "markdown", "")
                val style = MaterialTheme.typography.bodyLarge.let { if (isCode) it.copy(fontFamily = FontFamily.Monospace, fontSize = MaterialTheme.typography.bodySmall.fontSize, lineHeight = MaterialTheme.typography.bodySmall.lineHeight) else it }
                val now = parts?.takeIf { it.first == text }
                if (isFormatted && now == null) Waiting() else if (isFormatted && now?.second != null) Formatted(now.second.orEmpty()) else if (canEdit) Edited(name, text, { text = it }, style, current) else OnlyRead(text, style, current)
            }
        }
    }
    if (asksToSave) {
        ActionBox(
            stringResource(R.string.save_title), null, { asksToSave = false },
            listOf(
                Action(stringResource(R.string.discard), danger = true, onClick = onClose),
                Action(stringResource(R.string.save), strong = true) {
                    asksToSave = false
                    doSave(onClose)
                },
            ),
        )
    }
}

@Composable
fun SearchField(words: String, onWords: (String) -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val label = stringResource(R.string.search)
    PlainField(words, onWords, label, modifier.padding(start = SidePadding).focusRequester(focus), label)
}

@Composable
private fun ColumnScope.Edited(name: String, text: String, onChange: (String) -> Unit, style: TextStyle, current: IntRange?) {
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    LaunchedEffect(current) {
        val lines = layout
        if (current != null && lines != null && current.first <= lines.layoutInput.text.length) scroll.animateScrollTo((lines.getLineTop(lines.getLineForOffset(current.first)) - 200).toInt().coerceAtLeast(0))
    }
    val marked = remember(current, colors) {
        VisualTransformation { whole ->
            val spans = if (current != null && current.last < whole.length) listOf(AnnotatedString.Range(SpanStyle(colors.background, background = colors.onSurface), current.first, current.last + 1)) else emptyList()
            TransformedText(AnnotatedString(whole.text, spans), OffsetMapping.Identity)
        }
    }
    BasicTextField(
        text, onChange,
        Modifier.weight(1f).page().imePadding().verticalScroll(scroll).navigationBarsPadding().padding(horizontal = SidePadding, vertical = 12.dp).fillMaxWidth().semantics { contentDescription = name },
        textStyle = style.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.onSurface), visualTransformation = marked, onTextLayout = { layout = it },
    )
}

private const val LONG_LINE = 1_000

// Only the lines on the screen are laid out
@Composable
private fun ColumnScope.OnlyRead(text: String, style: TextStyle, current: IntRange?) {
    val colors = MaterialTheme.colorScheme
    val lines = remember(text) { text.split('\n').flatMap { if (it.length <= LONG_LINE) listOf(it) else it.chunked(LONG_LINE) } }
    val state = rememberLazyListState()
    // Lines were cut and lost their ends, so count them again
    val line = remember(current, lines) { if (current == null) -1 else lineAt(text, current.first) }
    LaunchedEffect(line) { if (line >= 0) state.scrollToItem((line - 3).coerceAtLeast(0)) }
    SelectionContainer(Modifier.weight(1f)) {
        LazyColumn(Modifier.page().padding(horizontal = SidePadding), state) {
            itemsIndexed(lines) { i, one -> Text(one, color = if (i == line || line < 0) colors.onSurface else colors.onSurfaceVariant, style = style) }
        }
    }
}

private fun lineAt(text: String, position: Int): Int {
    var line = 0
    var start = 0
    while (true) {
        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        val length = end - start
        val pieces = if (length <= LONG_LINE) 1 else (length + LONG_LINE - 1) / LONG_LINE
        if (position <= end) return line + if (pieces == 1) 0 else ((position - start) / LONG_LINE).coerceAtMost(pieces - 1)
        line += pieces
        start = end + 1
    }
}
