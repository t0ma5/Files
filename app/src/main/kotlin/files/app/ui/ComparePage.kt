// Two folders next to each other: what is missing, what is different
package files.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import files.app.R
import files.app.data.Compared
import files.app.data.Difference
import files.app.data.Different
import files.app.data.Item
import files.app.data.compare
import files.app.data.exactTime
import files.app.data.sizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun about(item: Item?): String = when {
    item == null -> "–"
    item.isFolder || item.size < 0 -> item.name
    item.changed > 0 -> sizeText(item.size) + ", " + exactTime(item.changed)
    else -> sizeText(item.size)
}

@Composable
fun ComparePage(shell: Shell, first: Spot, second: Spot) {
    val app = shell.app
    var result by remember { mutableStateOf<Compared?>(null) }
    var count by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<Difference?>(null) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(app.version) { result = withContext(Dispatchers.IO) { compare(first.place, first.path, second.place, second.path) { count = it } } }
    val now = result
    val firstName = titleOf(app, first)
    val secondName = titleOf(app, second)
    // Twice the same name says nothing
    val isAlike = firstName == secondName
    val names = mapOf(
        Difference.ONLY_FIRST to if (isAlike) stringResource(R.string.only_first) else stringResource(R.string.only_here, firstName),
        Difference.ONLY_SECOND to if (isAlike) stringResource(R.string.only_second) else stringResource(R.string.only_here, secondName),
        Difference.OTHER to stringResource(R.string.different),
        Difference.UNREAD to stringResource(R.string.unread),
    )
    val groups = now?.found.orEmpty().groupBy { it.kind }
    // The first one that has something
    val tab = picked ?: Difference.entries.firstOrNull { it in groups } ?: Difference.OTHER
    val shown = groups[tab].orEmpty()
    fun itemOf(one: Different): Item? = if (tab == Difference.ONLY_SECOND) one.second else one.first ?: one.second
    val copied = shown.filter { itemOf(it)?.key in chosen }
    // Where the chosen ones are missing
    val target = if (tab == Difference.ONLY_FIRST) second else first
    val canCopy = (tab == Difference.ONLY_FIRST || tab == Difference.ONLY_SECOND) && target.place.canChange(target.path)
    BackHandler(chosen.isNotEmpty()) { chosen = emptySet() }
    val back = { if (chosen.isNotEmpty()) chosen = emptySet() else shell.closePage() }
    ToolScreen(if (chosen.isEmpty()) stringResource(R.string.compare_folders) else pluralStringResource(R.plurals.selected, chosen.size, chosen.size), back, {
        if (copied.isNotEmpty()) {
            IconAction(R.drawable.ic_copy, stringResource(R.string.copy_to_other), {
                shell.copyInto(copied.groupBy { if (it.folder.isEmpty()) target.path else target.place.child(target.path, it.folder) }.mapValues { (_, all) -> all.mapNotNull(::itemOf) }, target.place)
                chosen = emptySet()
            })
        } else if (canCopy && shown.isNotEmpty()) {
            MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) { listOf(Choice(R.string.select_all) { chosen = shown.mapNotNullTo(HashSet()) { itemOf(it)?.key } }) }
        }
    }) {
        JobRows(app)
        when {
            now == null -> Waiting(stringResource(R.string.comparing, count))
            now.found.isEmpty() -> {
                Empty(stringResource(R.string.compare_same))
            }
            else -> {
                Tabs(Difference.entries.filter { it != Difference.UNREAD || it in groups }.map { it to names.getValue(it) + " " + groups[it].orEmpty().size }, tab) {
                    chosen = emptySet()
                    picked = it
                }
                Text(
                    pluralStringResource(R.plurals.same_files, now.same, now.same), Modifier.padding(horizontal = SidePadding, vertical = 8.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
                val rows = shown.mapNotNull { one ->
                    val item = itemOf(one) ?: return@mapNotNull null
                    if (tab == Difference.OTHER) Shown.One(item, stringResource(R.string.two_sizes, about(one.first), about(one.second)), "") else Shown.One(item, one.folder.ifEmpty { null })
                }
                if (rows.isEmpty()) {
                    Empty(stringResource(R.string.none_here))
                } else {
                    FileList(app, rows, remember(tab) { LazyListState() }, if (canCopy) chosen else null, { chosen = it }) { item ->
                        shell.show(Page.Details(listOf(item)))
                    }
                }
            }
        }
    }
}
