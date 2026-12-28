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
import androidx.compose.runtime.snapshotFlow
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
import files.app.data.shortTime
import files.app.data.sizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

// What tells them apart, short enough for one line. The rest is in the details.
@Composable
private fun apart(one: Different, firstName: String?, secondName: String?): String {
    val first = one.first ?: return ""
    val second = one.second ?: return ""
    @Composable
    fun about(item: Item): String = when {
        first.isFolder || second.isFolder -> if (item.isFolder) stringResource(R.string.a_folder) else stringResource(R.string.a_file)
        sizeText(first.size) != sizeText(second.size) -> sizeText(item.size)
        shortTime(first.changed) != shortTime(second.changed) -> shortTime(item.changed)
        else -> exactTime(item.changed)
    }
    return if (firstName == null || secondName == null) stringResource(R.string.two_sizes, about(first), about(second)) else stringResource(R.string.two_sides, about(first), firstName, about(second), secondName)
}

@Composable
fun ComparePage(shell: Shell, first: Spot, second: Spot) {
    val app = shell.app
    var result by remember { mutableStateOf<Compared?>(null) }
    var count by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<Difference?>(null) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isLooking by remember { mutableStateOf(true) }
    LaunchedEffect(first, second) {
        // One after the other. If each change began it anew, a large backup would never be through.
        snapshotFlow { app.version }.collect {
            snapshotFlow { app.jobs.running.isEmpty() }.first { it }
            count = 0
            isLooking = true
            result = withContext(Dispatchers.IO) { compare(first.place, first.path, second.place, second.path) { count = it } }
            isLooking = false
        }
    }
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
        } else {
            val canSelect = canCopy && shown.isNotEmpty()
            val canKeep = canBackUp(first) && canBackUp(second)
            if (canSelect || canKeep) {
                MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
                    listOfNotNull(
                        if (canSelect) Choice(R.string.select_all) { chosen = shown.mapNotNullTo(HashSet()) { itemOf(it)?.key } } else null,
                        if (canKeep) Choice(R.string.back_up_second) { shell.openBackup(first, second) } else null,
                    )
                }
            }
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
                    if (isLooking) stringResource(R.string.comparing, count) else pluralStringResource(R.plurals.same_files, now.same, now.same), Modifier.padding(horizontal = SidePadding, vertical = 8.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
                val rows = shown.mapNotNull { one ->
                    val item = itemOf(one) ?: return@mapNotNull null
                    if (tab == Difference.OTHER) Shown.One(item, apart(one, firstName.takeIf { !isAlike }, secondName.takeIf { !isAlike }), "") else Shown.One(item, one.folder.ifEmpty { null })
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
