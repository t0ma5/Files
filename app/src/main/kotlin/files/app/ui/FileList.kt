// The list of files that all pages use
package files.app.ui

import files.app.data.Sort
import files.app.data.markOf
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.sp
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import files.app.FilesApp
import files.app.R
import files.app.data.Item
import files.app.data.PhonePlace
import files.app.data.endingOf
import files.app.data.places
import files.app.data.shortTime
import files.app.data.sizeText
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

sealed interface Shown {
    val key: String

    class Head(val text: String, private val id: String = text) : Shown {
        override val key get() = "head:$id"
    }

    // note: below the name, such as where it is. info: at the right, in the place of the date and the size
    class One(val item: Item, val note: String? = null, val info: String? = null) : Shown {
        override val key get() = item.key
    }

    // Leads somewhere, but can't be chosen: a place, the locked folder
    class Way(val id: String, val name: String, val icon: Int, val note: String?, val onOpen: () -> Unit) : Shown {
        override val key get() = "way:$id"
    }
}

fun List<Shown>.items(): List<Item> = mapNotNull { (it as? Shown.One)?.item }

private class LongPress {
    var isHeld by mutableStateOf(false)

    // Where the finger is, and how fast the list scrolls because it is near the edge
    var at = Offset.Zero
    var speed by mutableFloatStateOf(0f)

    // The key of the row it began with, not its number: rows can come above it meanwhile
    var first: String? = null
    var number = -1
    var before = emptySet<String>()

    // How far the finger went. It only drags after a clear movement: no finger is quite still.
    var moved = Offset.Zero
    var isDragging = false

    // It began in two columns. They stay until the finger goes up, or everything would move away under it.
    var isPaired = false

    // What the finger was on last, and where that was on the screen
    var last: Pair<String, Int>? = null
}

// What is beside each other. start: the number of the first one in the list
private class RowLine(val start: Int, val all: List<Shown>) {
    val key get() = all[0].key
}

// Only folders that stand together, and only where there is nothing more to say about them than the name
private fun linesOf(rows: List<Shown>, isPaired: Boolean): List<RowLine> {
    fun fits(i: Int) = isPaired && (rows.getOrNull(i) as? Shown.One)?.let { it.item.isFolder && it.note == null && it.info == null } == true
    val lines = ArrayList<RowLine>()
    var i = 0
    while (i < rows.size) {
        if (!fits(i) || !fits(i + 1)) {
            lines += RowLine(i, listOf(rows[i++]))
            continue
        }
        // The last one of an odd number stays as narrow as the others
        while (fits(i)) {
            val isLast = !fits(i + 1)
            lines += RowLine(i, listOf(rows[i], if (isLast) NOTHING else rows[i + 1]))
            i += if (isLast) 1 else 2
        }
    }
    return lines
}

private val NOTHING = Shown.Head("")

private class Before(var first: String?, var lines: List<RowLine>, var isPaired: Boolean)

// What the line for fast scrolling says about a row
typealias Mark = (rows: List<Shown>, at: Int) -> String?

@Composable
fun markBy(sort: Sort): Mark {
    val folders = stringResource(R.string.folders)
    return { rows, at -> (rows[at] as? Shown.One)?.let { markOf(it.item, sort, folders) } }
}

// The title above it, such as the day
val markByHead: Mark = { rows, at -> (at downTo 0).firstNotNullOfOrNull { rows[it] as? Shown.Head }?.text }

// chosen: null when nothing can be chosen here. words: what was searched for. mark: null when the order says nothing. hasStars: favorites have a small star
@Composable
fun FileList(
    app: FilesApp,
    rows: List<Shown>,
    state: LazyListState,
    chosen: Set<String>?,
    onChoose: (Set<String>) -> Unit,
    words: String = "",
    bottom: Int = 32,
    isSelecting: Boolean = !chosen.isNullOrEmpty(),
    canPair: Boolean = false,
    mark: Mark? = null,
    hasStars: Boolean = true,
    onOpen: (Item) -> Unit,
) {
    val press = remember { LongPress() }
    val stars = if (hasStars) app.settings.stars else emptySet()
    // One column while selecting: there the list can be dragged over
    val isPaired = canPair && app.settings.twoColumns && if (press.isHeld) press.isPaired else !isSelecting
    val lines = remember(rows, isPaired) { linesOf(rows, isPaired) }
    val selecting = if (chosen != null) Modifier.dragToSelect(press, rows, lines, isPaired, state, chosen, onChoose) else Modifier
    // The list keeps its place at the row that was first. At the top that would hide what comes above it a moment later, such as a card.
    val first = rows.firstOrNull()?.key
    val before = remember(state) { Before(first, lines, isPaired) }
    SideEffect {
        if (before.isPaired != isPaired) {
            before.lines.getOrNull(state.firstVisibleItemIndex)?.let { top -> stay(state, lines, top.key, press.last.takeIf { !isPaired }) }
            press.last = null
        } else if (before.first != first) {
            if (state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) state.requestScrollToItem(0)
        }
        before.first = first
        before.lines = lines
        before.isPaired = isPaired
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().then(selecting),
            state,
            PaddingValues(bottom = bottom.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
            // The finger chooses files then
            userScrollEnabled = !press.isHeld,
        ) {
            items(lines, { it.key }, { if (it.all.size > 1) "pair" else it.all[0]::class }) { line ->
                fun toggleOf(key: String) = { if (chosen != null) onChoose(if (key in chosen) chosen - key else chosen + key) }
                if (line.all.size > 1) {
                    FolderPair(app, line.all.filterIsInstance<Shown.One>(), stars, { if (isSelecting && chosen != null) it in chosen else null }, { key -> toggleOf(key).takeIf { chosen != null } }) { item ->
                        if (!press.isHeld) {
                            if (isSelecting && chosen != null) toggleOf(item.key)() else onOpen(item)
                        }
                    }
                } else when (val row = line.all[0]) {
                    is Shown.Head -> Caps(
                        row.text, Modifier.padding(horizontal = SidePadding).padding(top = 24.dp, bottom = 8.dp).semantics { heading() },
                        MaterialTheme.typography.labelSmall, MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    is Shown.Way -> WayRow(row)
                    is Shown.One -> {
                        val key = row.item.key
                        val toggle = toggleOf(key)
                        FileRow(app, row, isFavorite(row.item, stars), if (isSelecting && chosen != null) key in chosen else null, words, toggle.takeIf { chosen != null }) {
                            // The finger that pressed long goes up now; that is no tap
                            if (!press.isHeld) {
                                if (isSelecting && chosen != null) toggle() else onOpen(row.item)
                            }
                        }
                    }
                }
            }
        }
        FastScroll(state, Modifier.align(Alignment.TopEnd), isNarrow = isSelecting) { at -> lines.getOrNull(at)?.let { mark?.invoke(rows, it.start) } }
    }
}

// The list has fewer or more lines now, but what the user looks at stays. last: what was just chosen
private fun stay(state: LazyListState, lines: List<RowLine>, top: String, last: Pair<String, Int>?) {
    fun lineOf(key: String) = lines.indexOfFirst { line -> line.all.any { it.key == key } }
    val first = lineOf(top)
    if (first < 0) return
    val layout = state.layoutInfo
    val height = layout.visibleItemsInfo.firstOrNull()?.size ?: 0
    val chosen = last?.let { lineOf(it.first) } ?: -1
    // Below the edge now: then it stays where the finger was, and the list moves
    if (last != null && chosen >= 0 && (chosen - first + 2) * height > layout.viewportSize.height) state.requestScrollToItem(chosen, -last.second)
    else state.requestScrollToItem(first, state.firstVisibleItemScrollOffset)
}

@Composable
private fun WayRow(row: Shown.Way) = Line(Modifier.clickable(onClick = row.onOpen), { Icon(painterResource(row.icon), null, Modifier.size(22.dp), MaterialTheme.colorScheme.onSurface) }, AnnotatedString(row.name), row.note, null, null, 2)

@Composable
private fun Line(react: Modifier, tile: @Composable () -> Unit, name: AnnotatedString, note: String?, above: String?, below: String?, lines: Int, isFavorite: Boolean = false, end: @Composable () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.padding(horizontal = SidePadding), color = colors.outlineVariant)
        Row(react.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = SidePadding, vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(TILE), Alignment.Center) { tile() }
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f, fill = false), colors.onSurface, maxLines = lines, overflow = TextOverflow.Ellipsis, style = nameStyle())
                    if (isFavorite) SmallStar()
                }
                if (!note.isNullOrEmpty()) Text(note, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
            if (!above.isNullOrEmpty() || !below.isNullOrEmpty()) Column(horizontalAlignment = Alignment.End) {
                for (text in listOf(above, below)) if (!text.isNullOrEmpty()) Text(text, color = colors.onSurfaceVariant, maxLines = 1, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp))
            }
            end()
        }
    }
}

private fun isFavorite(item: Item, stars: Set<String>) = item.place is PhonePlace && item.path in stars

@Composable
private fun SmallStar() = Icon(painterResource(R.drawable.ic_star_filled), stringResource(R.string.favorite), Modifier.size(12.dp), MaterialTheme.colorScheme.onSurface)

// Two lines of it are not higher than the row
@Composable
private fun nameStyle() = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 19.sp)

private val TILE = 32.dp

// Two folders beside each other, only with their names
@Composable
private fun FolderPair(app: FilesApp, folders: List<Shown.One>, stars: Set<String>, isChosen: (String) -> Boolean?, onToggle: (String) -> (() -> Unit)?, onClick: (Item) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val select = stringResource(R.string.select)
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.padding(horizontal = SidePadding), color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            for (i in 0..1) {
                val folder = folders.getOrNull(i)
                if (folder == null) {
                    Spacer(Modifier.weight(1f))
                    continue
                }
                val selected = isChosen(folder.item.key)
                Row(
                    Modifier.weight(1f).fillMaxHeight().then(reactOf(selected, select, onToggle(folder.item.key)) { onClick(folder.item) }).heightIn(min = 48.dp)
                        .padding(start = if (i == 0) SidePadding else 6.dp, end = if (i == 0) 6.dp else SidePadding, top = 4.dp, bottom = 4.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(TILE), Alignment.Center) { Tile(app, folder.item) }
                    Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        Text(folder.item.name, Modifier.weight(1f, fill = false), colors.onSurface, maxLines = if (app.settings.longNames) 2 else 1, overflow = TextOverflow.Ellipsis, style = nameStyle())
                        if (isFavorite(folder.item, stars)) SmallStar()
                    }
                    if (selected != null) Square(selected)
                }
            }
        }
    }
}

// Without a long press, for those who can't see where the finger is
private fun reactOf(selected: Boolean?, select: String, onToggle: (() -> Unit)?, onClick: () -> Unit) = if (selected == null) {
    Modifier.clickable(onClick = onClick).semantics { if (onToggle != null) customActions = listOf(CustomAccessibilityAction(select) { onToggle(); true }) }
} else {
    Modifier.toggleable(selected, onValueChange = { onClick() })
}

@Composable
private fun FileRow(app: FilesApp, row: Shown.One, isFavorite: Boolean, selected: Boolean?, words: String, onToggle: (() -> Unit)?, onClick: () -> Unit) {
    val item = row.item
    val select = stringResource(R.string.select)
    val folderNote = if (item.isFolder && row.note == null) contentsOf(app, item) else null
    Line(
        reactOf(selected, select, onToggle, onClick), { Tile(app, item) }, nameOf(item.name, words), row.note, row.info ?: shortTime(item.changed),
        // With a note and an info there is nothing more to say, or it is the size already
        if (row.note != null && row.info != null) null else if (item.isFolder) folderNote else sizeText(item.size.coerceAtLeast(0)).takeIf { item.size >= 0 },
        if (app.settings.longNames) 2 else 1, isFavorite,
    ) { if (selected != null) Square(selected) }
}

// What was found is bright, the rest of the name steps back
@Composable
private fun nameOf(name: String, words: String): AnnotatedString {
    if (words.isBlank()) return AnnotatedString(name)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val bright = MaterialTheme.colorScheme.onSurface
    return remember(name, words, quiet) {
        val found = words.trim().split(' ').flatMap { places(name, it) }
        if (found.isEmpty()) return@remember AnnotatedString(name)
        buildAnnotatedString {
            append(name)
            addStyle(SpanStyle(quiet), 0, name.length)
            for (range in found) addStyle(SpanStyle(bright, fontWeight = FontWeight.Medium), range.first, range.last + 1)
        }
    }
}

// "12 things": looked up only for the rows on the screen
@Composable
private fun contentsOf(app: FilesApp, item: Item): String? {
    val resources = LocalResources.current
    val hidden = app.settings.hidden
    val count by produceState<Int?>(null, item, hidden, app.version) {
        if (item.place is PhonePlace) value = withContext(Dispatchers.IO) { File(item.path).list()?.count { hidden || !it.startsWith(".") } }
    }
    return count?.let { if (it == 0) resources.getString(R.string.empty) else resources.getQuantityString(R.plurals.things, it, it) }
}

@Composable
fun Tile(app: FilesApp, item: Item) {
    val colors = MaterialTheme.colorScheme
    if (item.isFolder) {
        Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(24.dp), colors.onSurface)
        return
    }
    val wants = app.settings.pictures && app.thumbs.canHave(item)
    var picture by remember(item, wants) { mutableStateOf(if (wants) app.thumbs.ready(item) else null) }
    LaunchedEffect(item, wants) { if (wants && picture == null) picture = app.thumbs.load(item).takeUnless { isGone(app, item) } }
    WhenLocked(app, item) { picture = null }
    val ready: Bitmap? = picture
    if (ready != null) {
        Image(ready.asImageBitmap(), null, Modifier.size(TILE), contentScale = ContentScale.Crop)
    } else {
        Box(Modifier.size(TILE).border(1.dp, colors.outlineVariant).clearAndSetSemantics { }, Alignment.Center) {
            val ending = endingOf(item.name).takeIf { it.length in 1..4 }
            if (ending != null) Text(ending.uppercase(), color = colors.onSurfaceVariant, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall.copy(fontSize = if (ending.length > 3) 9.sp else 11.sp, letterSpacing = MaterialTheme.typography.bodySmall.letterSpacing))
        }
    }
}

// About half a row
private val CLEARLY = 24.dp

// A long press begins choosing; dragging on chooses everything in between, and scrolls near the edges. As in Gallery.
@Composable
private fun Modifier.dragToSelect(press: LongPress, rows: List<Shown>, lines: List<RowLine>, isPaired: Boolean, state: LazyListState, chosen: Set<String>, onChoose: (Set<String>) -> Unit): Modifier {
    val nowRows by rememberUpdatedState(rows)
    val nowLines by rememberUpdatedState(lines)
    val nowPaired by rememberUpdatedState(isPaired)
    val nowChosen by rememberUpdatedState(chosen)
    val choose by rememberUpdatedState(onChoose)
    val haptic = LocalHapticFeedback.current
    fun infoAt(at: Offset) = state.layoutInfo.visibleItemsInfo.find { at.y >= it.offset && at.y < it.offset + it.size }
    fun rowAt(at: Offset): Int {
        val line = infoAt(at)?.let { nowLines.getOrNull(it.index) } ?: return -1
        val isSecond = line.all.size > 1 && line.all[1] is Shown.One && at.x > state.layoutInfo.viewportSize.width / 2
        return if (isSecond) line.start + 1 else line.start
    }

    fun take() {
        if (nowRows.getOrNull(press.number)?.key != press.first) press.number = nowRows.indexOfFirst { it.key == press.first }
        val first = press.number
        val last = if (press.isDragging) rowAt(press.at) else first
        if (first < 0 || last < 0) return
        val range = minOf(first, last)..minOf(maxOf(first, last), nowRows.lastIndex)
        if (press.isPaired) press.last = nowRows.getOrNull(last)?.let { it.key to (infoAt(press.at)?.offset ?: 0) }
        choose(press.before + range.mapNotNull { (nowRows[it] as? Shown.One)?.key })
    }
    LaunchedEffect(press.speed) {
        while (press.speed != 0f) {
            state.scrollBy(press.speed)
            take()
            delay(16)
        }
    }
    return pointerInput(press) {
        val edge = 72.dp.toPx()
        fun end() {
            press.isHeld = false
            press.speed = 0f
            press.first = null
        }
        detectDragGesturesAfterLongPress(
            onDragStart = {
                val number = rowAt(it)
                val row = nowRows.getOrNull(number)
                if (row is Shown.One) {
                    press.isPaired = nowPaired
                    press.last = null
                    press.isHeld = true
                    press.at = it
                    press.first = row.key
                    press.number = number
                    press.before = nowChosen
                    press.moved = Offset.Zero
                    press.isDragging = false
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    take()
                }
            },
            onDragEnd = ::end,
            onDragCancel = ::end,
        ) { change, amount ->
            if (press.first != null) {
                change.consume()
                press.at = change.position
                press.moved += amount
                if (press.moved.getDistance() > CLEARLY.toPx()) press.isDragging = true
                if (!press.isDragging) return@detectDragGesturesAfterLongPress
                // Only towards the edge, or a press on the last row would scroll away from it
                press.speed = when {
                    change.position.y < edge && press.moved.y < 0 -> (change.position.y - edge) / 4
                    change.position.y > size.height - edge && press.moved.y > 0 -> (change.position.y - size.height + edge) / 4
                    else -> 0f
                }
                take()
            }
        }
    }
}
