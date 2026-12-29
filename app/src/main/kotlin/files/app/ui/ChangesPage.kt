// "Last changes": what was moved, renamed or deleted, and where it is now
package files.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import files.app.R
import files.app.data.Change
import files.app.data.Did
import files.app.data.SafPlace
import files.app.data.Where
import files.app.data.dayOf
import files.app.data.dayText
import files.app.data.exactTime
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun iconOf(did: Did) = when (did) {
    Did.MOVED -> R.drawable.ic_move
    Did.COPIED -> R.drawable.ic_copy
    Did.RENAMED -> R.drawable.ic_rename
    Did.DELETED, Did.GONE -> R.drawable.ic_delete
    Did.RESTORED -> R.drawable.ic_restore
}

private fun nameOf(did: Did) = when (did) {
    Did.MOVED -> R.string.did_move
    Did.COPIED -> R.string.did_copy
    Did.RENAMED -> R.string.renamed
    Did.DELETED -> R.string.did_delete
    Did.GONE -> R.string.did_delete_for_good
    Did.RESTORED -> R.string.did_restore
}

private fun folderOf(where: Where) = Where(where.place, where.path.substringBeforeLast('/', ""))

@Composable
private fun rememberPlaces(shell: Shell): List<SafPlace> {
    val places by produceState(emptyList<SafPlace>()) { value = withContext(Dispatchers.IO) { shell.app.places() } }
    return places
}

private fun wayOf(shell: Shell, places: List<SafPlace>, folder: Where): String = when (folder.place) {
    shell.app.phone.id -> shell.wayText(Spot(shell.app.phone, folder.path))
    shell.app.closed.place.id -> folder.path
    else -> places.find { it.id == folder.place }?.let { shell.wayText(Spot(it, folder.path)) } ?: shell.text(R.string.other_app)
}

@Composable
fun ChangesPage(shell: Shell) {
    val app = shell.app
    val settings = app.settings
    val resources = LocalResources.current
    val all = app.changes.all
    val places = rememberPlaces(shell)
    ToolScreen(stringResource(R.string.last_changes), shell::closePage, {
        MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
            listOfNotNull(
                Choice(R.string.write_down, settings.writesDown) { settings.writesDown = !settings.writesDown },
                if (all.isNotEmpty()) Choice(R.string.clear_list) { app.changes.clear() } else null,
            )
        }
    }) {
        if (all.isEmpty()) {
            Empty(stringResource(if (settings.writesDown) R.string.no_changes else R.string.not_written_down))
            return@ToolScreen
        }
        val rows = ArrayList<Shown>()
        var day: LocalDate? = null
        for (one in all) {
            val own = dayOf(one.time)
            if (own != day) rows += Shown.Head(dayText(resources, own))
            day = own
            val rest = one.things.size + one.more - 1
            val first = one.things.firstOrNull()?.name.orEmpty()
            val name = if (rest > 0) pluralStringResource(R.plurals.name_and_more, rest, first, rest) else first
            val to = one.things.firstOrNull()?.to
            val what = when {
                one.isUndone -> stringResource(R.string.was_undone, stringResource(nameOf(one.did)))
                one.did == Did.RENAMED -> stringResource(R.string.renamed_from, one.things.firstOrNull()?.from?.path.orEmpty().substringAfterLast('/'))
                to != null -> stringResource(if (one.did == Did.MOVED) R.string.moved_into else if (one.did == Did.COPIED) R.string.copied_into else R.string.restored_into, wayOf(shell, places, folderOf(to)))
                else -> stringResource(nameOf(one.did))
            }
            rows += Shown.Way("change:${one.id}", name, iconOf(one.did), what) { shell.show(Page.Changed(one)) }
        }
        FileList(app, rows, rememberLazyListState(), null, {}) { }
    }
}

@Composable
fun ChangedPage(shell: Shell, change: Change) {
    val places = rememberPlaces(shell)
    val to = change.things.firstOrNull()?.to
    ToolScreen(stringResource(nameOf(change.did)), shell::closePage) {
        Column(Modifier.page().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = SidePadding).padding(bottom = 32.dp), Arrangement.spacedBy(12.dp)) {
            val quiet = MaterialTheme.colorScheme.onSurfaceVariant
            Text(exactTime(change.time), color = quiet, style = MaterialTheme.typography.bodyMedium)
            if (change.isUndone) Text(stringResource(R.string.undone_note), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            when {
                change.isUndone -> Unit
                change.did == Did.DELETED -> LineButton(stringResource(R.string.open_bin), {
                    shell.closePage()
                    shell.show(Page.Bin)
                }, strong = true)
                to != null -> LineButton(stringResource(R.string.open_folder), { shell.goTo(folderOf(to)) }, strong = true)
            }
            SelectionContainer {
                Column {
                    for (thing in change.things) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Column(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(2.dp)) {
                            Text(thing.name, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                            val from = thing.from
                            if (change.did == Did.RENAMED && from != null) {
                                Text(stringResource(R.string.renamed_from, from.path.substringAfterLast('/')), color = quiet, style = MaterialTheme.typography.bodySmall)
                                Text(stringResource(R.string.is_in, wayOf(shell, places, folderOf(from))), color = quiet, style = MaterialTheme.typography.bodySmall)
                            } else {
                                if (from != null) Text(stringResource(R.string.from_place, wayOf(shell, places, folderOf(from))), color = quiet, style = MaterialTheme.typography.bodySmall)
                                thing.to?.let { Text(stringResource(R.string.to_place, wayOf(shell, places, folderOf(it))), color = quiet, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            }
            if (change.more > 0) Text(pluralStringResource(R.plurals.and_more, change.more, change.more), color = quiet, style = MaterialTheme.typography.bodySmall)
        }
    }
}
