// A thin line at the right edge of long lists. Dragged, it goes through all of the list, and says what is there. As in Gallery.
package files.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import files.app.R
import kotlin.math.roundToInt

// Shorter lists are at their end after a swipe
private const val SCREENS = 2
private val HANDLE = 56.dp

// How many rows are on the screen, with parts of them: 12.4
private fun LazyListState.seen(): Float {
    val about = layoutInfo
    var sum = 0f
    for (row in about.visibleItemsInfo) {
        val high = minOf(row.offset + row.size, about.viewportEndOffset) - maxOf(row.offset, about.viewportStartOffset)
        if (row.size > 0 && high > 0) sum += high.toFloat() / row.size
    }
    return sum
}

// 0 at the beginning, 1 at the end
private fun LazyListState.place(): Float {
    if (!canScrollBackward) return 0f
    if (!canScrollForward) return 1f
    val first = layoutInfo.visibleItemsInfo.firstOrNull() ?: return 0f
    val rest = layoutInfo.totalItemsCount - seen()
    val above = first.index + if (first.size > 0) (-first.offset).coerceAtLeast(0).toFloat() / first.size else 0f
    return if (rest > 0) (above / rest).coerceIn(0f, 1f) else 0f
}

private fun LazyListState.goTo(place: Float, seen: Float) {
    val count = layoutInfo.totalItemsCount
    if (count == 0) return
    if (place >= 1f) {
        requestScrollToItem(count - 1)
        return
    }
    val above = (place * (count - seen)).coerceAtLeast(0f)
    val high = layoutInfo.visibleItemsInfo.let { rows -> if (rows.isEmpty()) 0 else rows.sumOf { it.size } / rows.size }
    requestScrollToItem(above.toInt(), ((above - above.toInt()) * high).roundToInt())
}

// Counted in screens, not in rows: with large letters fewer fit. Not while scrolling, or it would come and go when the rows are not all as high.
@Composable
private fun isLong(state: LazyListState): Boolean {
    val density = LocalDensity.current
    val isLong by produceState(false, state, density.density, density.fontScale) {
        snapshotFlow { state.layoutInfo.let { Triple(it.totalItemsCount, it.viewportSize.height, it.visibleItemsInfo.isEmpty()) } }.collect { (count, high, isEmpty) ->
            val rows = state.layoutInfo.visibleItemsInfo
            value = !isEmpty && rows.isNotEmpty() && rows.sumOf { it.size }.toFloat() / rows.size * count > SCREENS * high
        }
    }
    return isLong
}

// Beside the list, in a Box of the same size. isNarrow: while files are chosen, so the squares beside it can be pressed. mark: what is said about the row with this number
@Composable
fun FastScroll(state: LazyListState, modifier: Modifier = Modifier, isNarrow: Boolean = false, mark: (Int) -> String?) {
    if (!isLong(state)) return
    var isDragged by remember(state) { mutableStateOf(false) }
    var dragged by remember(state) { mutableFloatStateOf(0f) }
    val says by rememberUpdatedState(mark)
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.scroll_fast)
    BoxWithConstraints(modifier.fillMaxHeight().padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
        val room = with(LocalDensity.current) { (maxHeight - HANDLE).toPx() }.coerceAtLeast(1f)
        val nowRoom by rememberUpdatedState(room)
        fun at() = if (isDragged) dragged else state.place()

        // What is beside the finger, not what is at the top
        fun wordsAt(place: Float): String? {
            val count = state.layoutInfo.totalItemsCount
            return if (count > 0) says((place * count).toInt().coerceIn(0, count - 1)) else null
        }
        val words = if (isDragged) wordsAt(dragged) else null
        if (!words.isNullOrEmpty()) {
            Box(Modifier.align(Alignment.TopEnd).offset { IntOffset(-34.dp.roundToPx(), (at() * room).roundToInt()) }.height(HANDLE).clearAndSetSemantics { }, Alignment.Center) {
                Text(
                    words, Modifier.widthIn(max = 240.dp).background(colors.background).border(1.dp, colors.outline).padding(horizontal = 14.dp, vertical = 9.dp), colors.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, (at() * room).roundToInt()) }
                .size(if (isNarrow) SidePadding else 28.dp, HANDLE)
                // A finger that is not quite straight must not go back
                .systemGestureExclusion()
                .semantics {
                    contentDescription = label
                    val place = at()
                    wordsAt(place)?.let { stateDescription = it }
                    progressBarRangeInfo = ProgressBarRangeInfo(place, 0f..1f)
                    setProgress {
                        state.goTo(it.coerceIn(0f, 1f), state.seen())
                        true
                    }
                }
                .pointerInput(state) {
                    var seen = 0f
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragged = state.place()
                            seen = state.seen()
                            isDragged = true
                        },
                        onDragEnd = { isDragged = false },
                        onDragCancel = { isDragged = false },
                    ) { change, amount ->
                        change.consume()
                        dragged = (dragged + amount / nowRoom).coerceIn(0f, 1f)
                        state.goTo(dragged, seen)
                    }
                },
            Alignment.CenterEnd,
        ) {
            Box(Modifier.padding(end = 3.dp).width(3.dp).fillMaxHeight().background(if (isDragged) colors.onSurface else colors.onSurfaceVariant))
        }
    }
}
