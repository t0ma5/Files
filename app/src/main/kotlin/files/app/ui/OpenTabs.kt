// The open folders, and the row with their names. With one folder there is no row.
package files.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import files.app.R
import files.app.data.Move

// at: which one is in front
class OpenTabs(first: List<Pane>, at: Int) {
    var all by mutableStateOf(first)
        private set

    // The last one is in front, before it the one that was used before it
    private var used by mutableStateOf(first.filterIndexed { i, _ -> i != at } + first[at])
    val front get() = used.last()

    // Beside it when the phone is on its side
    val other get() = used.getOrNull(used.size - 2)
    val active get() = all.indexOf(front)
    val isOne get() = all.size == 1

    fun show(pane: Pane) {
        if (pane !== front) used = used - pane + pane
    }

    fun add(pane: Pane) {
        all = all + pane
        used = used + pane
    }

    // The last one stays
    fun close(pane: Pane) {
        if (isOne) return
        all = all - pane
        used = used - pane
    }

    // Gives back how to open them again
    fun closeOthers(): () -> Unit {
        val before = all
        val left = front
        all = listOf(left)
        used = listOf(left)
        return {
            // What was opened since stays
            all = before + all.filter { it !in before }
            used = before.filter { it !in used } + used
        }
    }

    fun follow(moves: List<Move>) = all.forEach { it.follow(moves) }
}

// beside: the second one that can be seen. canChange: not while files are chosen, when a tap at the wrong place would hurt
@Composable
fun TabRow(names: List<String>, active: Int, beside: Int, canChange: Boolean, onShow: (Int) -> Unit, onClose: () -> Unit, onAdd: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val front = remember { BringIntoViewRequester() }
    LaunchedEffect(active, names, canChange) { front.bringIntoView() }
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = SidePadding - 8.dp), verticalAlignment = Alignment.CenterVertically) {
            names.forEachIndexed { i, name ->
                val isFront = i == active
                Row(if (isFront) Modifier.bringIntoViewRequester(front) else Modifier, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.selectable(isFront, role = Role.Tab) { onShow(i) }.heightIn(min = 48.dp).padding(horizontal = 8.dp), Alignment.Center) {
                        // A line too: the two grays alone are hard to tell apart for some
                        val line = Modifier.drawBehind { if (isFront) drawRect(colors.onSurface, Offset(0f, size.height + 4.dp.toPx()), Size(size.width, 2.dp.toPx())) }
                        Caps(name, line.widthIn(max = 200.dp), color = if (isFront || i == beside) colors.onSurface else colors.onSurfaceVariant, maxLines = 1)
                    }
                    if (isFront && canChange) IconAction(R.drawable.ic_close, stringResource(R.string.close_tab), onClose, size = 16.dp)
                }
            }
        }
        if (canChange) IconAction(R.drawable.ic_add, stringResource(R.string.new_tab), onAdd)
    }
    HorizontalDivider(Modifier.padding(horizontal = SidePadding), color = colors.outlineVariant)
}
