// The list of files that all pages use
package files.app.ui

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

    // note: in the place of the size
    class One(val item: Item, val note: String? = null, val info: String? = null) : Shown {
        override val key get() = item.key
    }

    // Leads somewhere, but can't be chosen: a place, a starred folder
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
    var first = -1
    var before = emptySet<String>()
}

// chosen: null when nothing can be chosen here. words: what was searched for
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
    onOpen: (Item) -> Unit,
) {
    val press = remember { LongPress() }
    val selecting = if (chosen != null) Modifier.dragToSelect(press, rows, state, chosen, onChoose) else Modifier
    // The list keeps its place at the row that was first. At the top that would hide what comes above it a moment later, such as starred folders.
    val first = rows.firstOrNull()?.key
    val before = remember(state) { arrayOf(first) }
    SideEffect {
        if (before[0] != first) {
            before[0] = first
            if (state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) state.requestScrollToItem(0)
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().then(selecting),
        state,
        PaddingValues(bottom = bottom.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
        // The finger chooses files then
        userScrollEnabled = !press.isHeld,
    ) {
        items(rows, { it.key }, { it::class }) { row ->
            when (row) {
                is Shown.Head -> Caps(
                    row.text, Modifier.padding(horizontal = SidePadding).padding(top = 24.dp, bottom = 8.dp).semantics { heading() },
                    MaterialTheme.typography.labelSmall, MaterialTheme.colorScheme.onSurfaceVariant,
                )
                is Shown.Way -> WayRow(row)
                is Shown.One -> {
                    val key = row.item.key
                    val toggle = { if (chosen != null) onChoose(if (key in chosen) chosen - key else chosen + key) }
                    FileRow(app, row, if (isSelecting && chosen != null) key in chosen else null, words, toggle.takeIf { chosen != null }) {
                        // The finger that pressed long goes up now; that is no tap
                        if (!press.isHeld) {
                            if (isSelecting && chosen != null) toggle() else onOpen(row.item)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WayRow(row: Shown.Way) = Line(Modifier.clickable(onClick = row.onOpen), { Icon(painterResource(row.icon), null, Modifier.size(22.dp), MaterialTheme.colorScheme.onSurface) }, AnnotatedString(row.name), row.note, null, 2)

@Composable
private fun Line(react: Modifier, tile: @Composable () -> Unit, name: AnnotatedString, note: String?, info: String?, lines: Int, end: @Composable () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.padding(horizontal = SidePadding), color = colors.outlineVariant)
        Row(react.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = SidePadding, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Box(Modifier.size(40.dp), Alignment.Center) { tile() }
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text(name, color = colors.onSurface, maxLines = lines, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                if (!note.isNullOrEmpty()) Text(note, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
            if (!info.isNullOrEmpty()) Text(info, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            end()
        }
    }
}

@Composable
private fun FileRow(app: FilesApp, row: Shown.One, selected: Boolean?, words: String, onToggle: (() -> Unit)?, onClick: () -> Unit) {
    val item = row.item
    val select = stringResource(R.string.select)
    // Without a long press, for those who can't see where the finger is
    val react = if (selected == null) {
        Modifier.clickable(onClick = onClick).semantics { if (onToggle != null) customActions = listOf(CustomAccessibilityAction(select) { onToggle(); true }) }
    } else {
        Modifier.toggleable(selected, onValueChange = { onClick() })
    }
    val folderNote = if (item.isFolder && row.note == null) contentsOf(app, item) else null
    Line(
        react, { Tile(app, item) }, nameOf(item.name, words),
        row.note ?: if (item.isFolder) folderNote else sizeText(item.size.coerceAtLeast(0)).takeIf { item.size >= 0 },
        row.info ?: shortTime(item.changed), if (app.settings.longNames) 2 else 1,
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
        Image(ready.asImageBitmap(), null, Modifier.size(40.dp), contentScale = ContentScale.Crop)
    } else {
        Box(Modifier.size(40.dp).border(1.dp, colors.outlineVariant).clearAndSetSemantics { }, Alignment.Center) {
            val ending = endingOf(item.name).takeIf { it.length in 1..4 }
            if (ending != null) Text(ending.uppercase(), color = colors.onSurfaceVariant, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = MaterialTheme.typography.bodySmall.letterSpacing))
        }
    }
}

// A long press begins choosing; dragging on chooses everything in between, and scrolls near the edges. As in Gallery.
@Composable
private fun Modifier.dragToSelect(press: LongPress, rows: List<Shown>, state: LazyListState, chosen: Set<String>, onChoose: (Set<String>) -> Unit): Modifier {
    val nowRows by rememberUpdatedState(rows)
    val nowChosen by rememberUpdatedState(chosen)
    val choose by rememberUpdatedState(onChoose)
    val haptic = LocalHapticFeedback.current
    fun rowAt(at: Offset): Int = state.layoutInfo.visibleItemsInfo.find { at.y >= it.offset && at.y < it.offset + it.size }?.index ?: -1

    fun take() {
        val last = rowAt(press.at)
        if (press.first < 0 || last < 0) return
        val range = minOf(press.first, last)..minOf(maxOf(press.first, last), nowRows.lastIndex)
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
            press.first = -1
        }
        detectDragGesturesAfterLongPress(
            onDragStart = {
                val row = rowAt(it)
                if (nowRows.getOrNull(row) is Shown.One) {
                    press.isHeld = true
                    press.at = it
                    press.first = row
                    press.before = nowChosen
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    take()
                }
            },
            onDragEnd = ::end,
            onDragCancel = ::end,
        ) { change, _ ->
            if (press.first >= 0) {
                change.consume()
                press.at = change.position
                press.speed = when {
                    change.position.y < edge -> (change.position.y - edge) / 4
                    change.position.y > size.height - edge -> (change.position.y - size.height + edge) / 4
                    else -> 0f
                }
                take()
            }
        }
    }
}
