// Reading a PDF. The pages are drawn in another process, see DrawService.
package files.app.ui

import android.os.PersistableBundle
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalContext
import android.graphics.RectF
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import files.app.FilesApp
import files.app.R
import files.app.data.ArchivePlace
import files.app.data.Item
import files.app.data.LockedPlace
import files.app.data.NeedsPassword
import files.app.data.PhonePlace
import files.app.data.SafPlace
import files.app.data.Trouble
import files.app.pages.Drawer
import files.app.pages.Drawers
import files.app.pages.MOST_DOTS
import java.io.IOException
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

// How large the pages are, and which part of them is seen. Up and down is the list.
class PdfView(val list: LazyListState) {
    var width by mutableIntStateOf(0)
    var most = 6f
    var zoom by mutableFloatStateOf(1f)
        private set
    var left by mutableFloatStateOf(0f)
        private set

    // at: this point stays under the fingers
    fun zoomBy(change: Float, at: Offset, move: Offset = Offset.Zero) {
        val new = (zoom * change).coerceIn(1f, most)
        val by = new / zoom
        left = ((left + at.x) * by - at.x - move.x).coerceIn(0f, width * (new - 1))
        list.requestScrollToItem(list.firstVisibleItemIndex, ((list.firstVisibleItemScrollOffset + at.y) * by - at.y - move.y).roundToInt())
        zoom = new
    }

    // x: on the page as it is without zoom
    fun show(x: Float) {
        left = (x * zoom - width / 2).coerceIn(0f, width * (zoom - 1))
    }

    fun moveBy(x: Float) {
        if (zoom > 1) left = (left - x).coerceIn(0f, width * (zoom - 1))
    }
}

// A place where the words are. areas: in the measures of the page
private class Hit(val page: Int, val areas: List<RectF>)

private const val MOST_HITS = 2_000

@Composable
fun PdfPage(shell: Shell, item: Item, onClose: () -> Unit) {
    val app = shell.app
    val scope = rememberCoroutineScope()
    val drawer = remember(item) { Drawers.make(app) }
    DisposableEffect(drawer) { onDispose { drawer.close() } }
    val isKept = item.place is PhonePlace || item.place is SafPlace
    val view = remember(item) { PdfView(LazyListState(if (isKept) app.settings.pageOf(item.key) else 0)) }
    val sizes = remember(item) { mutableStateMapOf<Int, IntSize>() }
    var count by remember(item) { mutableIntStateOf(0) }
    var error by remember(item) { mutableStateOf<Exception?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var asksForPage by remember { mutableStateOf(false) }
    // null: not searching
    var words by remember(item) { mutableStateOf<String?>(null) }
    var hits by remember(item) { mutableStateOf<List<Hit>>(emptyList()) }
    var hitAt by remember(item) { mutableIntStateOf(0) }
    var isLooking by remember(item) { mutableStateOf(false) }
    // The page whose text is shown, and the text
    var shown by remember(item) { mutableStateOf<Pair<Int, String>?>(null) }
    LaunchedEffect(item, tries) {
        try {
            suspend fun measure(from: Int, many: Int) {
                val found = drawer.sizes(from, many)
                for (i in 0 until many) if (found[2 * i] > 0 && found[2 * i + 1] > 0) sizes[from + i] = IntSize(found[2 * i], found[2 * i + 1])
            }
            val all = shell.reading(item) { drawer.openPdf(it) }
            if (all < 1) throw Trouble(R.string.cant_show)
            measure(0, 1)
            count = all
            // Pages of a scan can have any shape. In small steps, as drawing waits for it.
            for (from in 1 until all step 20) measure(from, minOf(20, all - from))
        } catch (e: IOException) {
            // So the next try asks again
            if (e is NeedsPassword) (item.place as? ArchivePlace)?.password = null
            if (count == 0) error = e
        } catch (e: SecurityException) {
            if (count == 0) error = e
        }
    }
    val current by remember(view) {
        derivedStateOf {
            val about = view.list.layoutInfo
            about.visibleItemsInfo.lastOrNull { it.offset <= about.viewportEndOffset / 2 }?.index ?: view.list.firstVisibleItemIndex
        }
    }
    if (count > 0 && isKept) {
        LaunchedEffect(view) {
            snapshotFlow { current }.collectLatest {
                delay(500)
                // Locked away meanwhile: then its name must not stay here
                if (item.place !is PhonePlace || withContext(Dispatchers.IO) { app.phone.item(item.path) } != null) app.settings.keepPage(item.key, it)
            }
        }
    }
    WhenLocked(shell.app, item) {
        drawer.close()
        shown = null
        words = null
        hits = emptyList()
    }
    // From the open page to the end, then from the beginning
    LaunchedEffect(drawer, words, count) {
        hits = emptyList()
        hitAt = 0
        val wanted = words?.trim().orEmpty()
        isLooking = wanted.isNotEmpty() && count > 0
        if (!isLooking) return@LaunchedEffect
        delay(300)
        val first = view.list.firstVisibleItemIndex
        // In a row. A broken page is no reason to stop, but a broken file is.
        var failed = 0
        for (i in 0 until count) {
            val page = (first + i) % count
            try {
                val found = drawer.find(page, wanted)
                if (isGone(app, item)) return@LaunchedEffect
                if (found.isNotEmpty()) hits = hits + found.map { Hit(page, it) }
                failed = 0
            } catch (_: IOException) {
                if (++failed > 5) break
            }
            if (hits.size >= MOST_HITS) break
        }
        isLooking = false
    }
    val hit = hits.getOrNull(hitAt)
    LaunchedEffect(hit) {
        val area = hit?.areas?.firstOrNull()
        if (hit != null && area != null) {
            val size = sizes[hit.page] ?: sizes[0] ?: IntSize(210, 297)
            view.show((area.left + area.right) / 2 / size.width * view.width)
            // A little above it, so it isn't at the edge
            val high = area.top / size.height * heightOf(size, view.width) * view.zoom - view.list.layoutInfo.viewportSize.height / 3
            view.list.scrollToItem(hit.page, high.toInt().coerceAtLeast(0))
        }
    }
    val showText = {
        val page = minOf(current, count - 1)
        scope.launch {
            try {
                val text = drawer.text(page)
                if (!isGone(app, item)) if (text.isEmpty()) app.tell(shell.text(R.string.page_no_text)) else shown = page to text
            } catch (e: IOException) {
                app.tell(shell.wordsFor(e))
            }
        }
        Unit
    }
    BackHandler { if (words != null) words = null else onClose() }
    shown?.let { (page, text) ->
        PageText(stringResource(R.string.page_of, page + 1, count), text, item.place is LockedPlace) { shown = null }
        return
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().besideCutout()) {
        if (words != null) TopRow {
            SearchField(words.orEmpty(), { words = it }, Modifier.weight(1f))
            val quiet = MaterialTheme.colorScheme.onSurfaceVariant
            if (hits.isNotEmpty()) {
                Caps(stringResource(R.string.found_of, hitAt + 1, hits.size), style = MaterialTheme.typography.labelSmall, color = quiet)
                IconAction(R.drawable.ic_down, stringResource(R.string.next), { hitAt = if (hitAt >= hits.lastIndex) 0 else hitAt + 1 })
            } else if (!words.isNullOrBlank()) {
                Caps(stringResource(if (isLooking) R.string.looking else R.string.nothing_found), Modifier.padding(end = 8.dp), MaterialTheme.typography.labelSmall, quiet)
            }
            IconAction(R.drawable.ic_close, stringResource(R.string.close_search), { words = null })
        } else TopRow {
            IconAction(R.drawable.ic_back, stringResource(R.string.back), onClose, Modifier.padding(start = 6.dp))
            Text(item.name, Modifier.weight(1f).padding(start = 6.dp, end = 12.dp).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            if (count > 0) Caps(stringResource(R.string.found_of, minOf(current, count - 1) + 1, count), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (count > 0 && drawer.canFind) IconAction(R.drawable.ic_search, stringResource(R.string.search), { words = "" })
            val choices = listOfNotNull(
                if (count > 1) Choice(R.string.go_to_page) { asksForPage = true } else null,
                if (count > 0 && drawer.canFind) Choice(R.string.page_text, action = showText) else null,
                if (count > 0 && canPrint(item)) Choice(R.string.print) { shell.printPdf(item, count) } else null,
            ) + waysOut(shell, item)
            if (choices.isNotEmpty()) MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) { choices }
        }
        JobRows(app)
        val problem = error
        when {
            problem != null -> FailedPage(shell.wordsFor(problem), Action(stringResource(R.string.try_again)) {
                error = null
                tries++
            })
            count == 0 -> Waiting()
            else -> Pages(shell, item, view, drawer, count, sizes, hits, hit)
        }
    }
    if (asksForPage) {
        var number by remember { mutableStateOf("") }
        val wanted = number.trim().toIntOrNull()?.takeIf { it in 1..count }
        val go = {
            if (wanted != null) {
                asksForPage = false
                scope.launch { view.list.scrollToItem(wanted - 1) }
            }
        }
        Question(stringResource(R.string.go_to_page), null, stringResource(R.string.go), { asksForPage = false }, { go() }) {
            LineField(
                number, { number = it }, stringResource(R.string.page_between, count), problem = if (number.isEmpty() || wanted != null) null else stringResource(R.string.no_such_page),
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go), onDone = { go() },
            )
        }
    }
}

// To select and copy from. The page itself is only a picture.
// isSecret: Android and the keyboard are asked not to show what was copied. That only works with all of it, so parts can't be selected.
@Composable
private fun PageText(title: String, text: String, isSecret: Boolean, onClose: () -> Unit) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    ToolScreen(title, onClose, { LineButton(stringResource(R.string.copy_all), {
        val clip = ClipData.newPlainText(title, text)
        // Older ones don't know it, and don't mind
        if (isSecret) clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        clipboard.setPrimaryClip(clip)
    }, Modifier.padding(end = 12.dp)) }) {
        val words = @Composable { Text(text, Modifier.page().verticalScroll(rememberScrollState()).padding(SidePadding), MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge) }
        if (isSecret) words() else SelectionContainer(content = words)
    }
}

// What another app gave stays with that app. What is locked can be opened with another one, but is not sent away.
fun waysOut(shell: Shell, item: Item): List<Choice> = when (item.place) {
    is GivenPlace -> emptyList()
    is LockedPlace -> listOf(Choice(R.string.open_with) { shell.openWith(item, choose = true) })
    else -> listOf(Choice(R.string.open_with) { shell.openWith(item, choose = true) }, Choice(R.string.share) { shell.share(listOf(item)) })
}

@Composable
private fun Pages(shell: Shell, item: Item, view: PdfView, drawer: Drawer, count: Int, sizes: Map<Int, IntSize>, hits: List<Hit>, current: Hit?) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
    val width = constraints.maxWidth
    view.width = width
    // Compose can't lay out anything higher than about 260,000 dots
    view.most = (250_000f / (sizes.values.maxOfOrNull { heightOf(it, width) } ?: 1)).coerceIn(1f, 6f)
    val usual = sizes[0] ?: IntSize(210, 297)
    val byPage = remember(hits) { hits.groupBy { it.page } }
    LazyColumn(
        Modifier.fillMaxSize().zoomedBy(view::zoomBy) { view.moveBy(it.x) }.pointerInput(view) { detectTapGestures(onDoubleTap = { view.zoomBy(if (view.zoom > 1.05f) 1 / view.zoom else 2.5f, it) }) },
        view.list, verticalArrangement = Arrangement.spacedBy(8.dp * view.zoom),
    ) {
        items(count) { i ->
            val size = sizes[i] ?: usual
            val height = heightOf(size, width)
            OnePage(shell, item, view, drawer, i, count, width, height, size, byPage[i].orEmpty(), current)
        }
    }
}

// Some pages are kilometres long
private fun heightOf(size: IntSize, width: Int) = (width.toLong() * size.height / size.width).coerceIn(1, 20L * width).toInt()

@Composable
private fun OnePage(shell: Shell, item: Item, view: PdfView, drawer: Drawer, page: Int, count: Int, width: Int, height: Int, measures: IntSize, hits: List<Hit>, current: Hit?) {
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var isBroken by remember { mutableStateOf(false) }
    WhenLocked(shell.app, item) { picture = null }
    val zoom = view.zoom
    LaunchedEffect(drawer, page, width, height, zoom) {
        // While two fingers move, the picture that is there is only stretched
        if (picture != null) delay(200)
        val scale = minOf(zoom, sqrt(MOST_DOTS.toFloat() / (width.toFloat() * height)) * 0.99f)
        try {
            picture = drawer.page(page, (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1)).asImageBitmap().takeUnless { isGone(shell.app, item) }
            isBroken = false
        } catch (_: IOException) {
            isBroken = picture == null
        }
    }
    val label = stringResource(R.string.page_of, page + 1, count)
    val shown = picture
    Box(
        Modifier.fillMaxWidth().height(with(LocalDensity.current) { (height * zoom).toDp() }).clipToBounds().background(Color.White)
            .drawBehind {
                if (shown != null) drawImage(shown, dstOffset = IntOffset(-view.left.roundToInt(), 0), dstSize = IntSize((width * zoom).roundToInt(), size.height.roundToInt()))
                // Paper is white in both themes, so these are always dark
                val x = width * zoom / measures.width
                val y = size.height / measures.height
                for (one in hits) for (area in one.areas) {
                    val from = Offset(area.left * x - view.left, area.top * y)
                    val all = Size((area.right - area.left) * x, (area.bottom - area.top) * y)
                    drawRect(Color(0x33000000), from, all)
                    if (one === current) drawRect(Color.Black, from, all, style = Stroke(2.dp.toPx()))
                }
            }
            .semantics { if (shown != null) contentDescription = label },
        Alignment.Center,
    ) {
        if (isBroken) Text(stringResource(R.string.page_broken, page + 1), color = Color(0xFF6B6B6B), style = MaterialTheme.typography.bodyMedium)
    }
}

// Locked while it was worked on: it must not be shown or kept any more
fun isGone(app: FilesApp, item: Item) = item.place is LockedPlace && !app.locked.isOpen

// Locked in the background: the page itself only goes when somebody comes back, but what it shows must go now
@Composable
fun WhenLocked(app: FilesApp, item: Item?, onLocked: () -> Unit) {
    if (item?.place is LockedPlace) {
        DisposableEffect(item) {
            val end = app.locked.whenClosed(onLocked)
            onDispose { end() }
        }
    }
}
