// Old downloads, files of installed apps, empty folders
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
import files.app.data.Leftovers
import files.app.data.OLD_DAYS
import files.app.data.leftoversIn
import files.app.data.sizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun CleanUpPage(shell: Shell) {
    val app = shell.app
    val scan = shell.scan
    var found by remember { mutableStateOf<Leftovers?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(scan) { if (scan != null) found = withContext(Dispatchers.IO) { leftoversIn(scan, app.storages.map { it.path }, app.packageManager) } }
    val now = found
    val shown = when (tab) {
        0 -> now?.downloads
        1 -> now?.apps
        else -> now?.folders
    }.orEmpty()
    val picked = shown.filter { it.key in chosen }
    BackHandler(chosen.isNotEmpty()) { chosen = emptySet() }
    val back = { if (chosen.isNotEmpty()) chosen = emptySet() else shell.closePage() }
    ToolScreen(if (picked.isEmpty()) stringResource(R.string.clean_up) else pluralStringResource(R.plurals.selected, picked.size, picked.size), back, {
        if (picked.isNotEmpty()) IconAction(R.drawable.ic_delete, stringResource(R.string.delete), { shell.delete(picked) { chosen = emptySet() } })
        if (shown.isNotEmpty()) MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) { listOf(Choice(R.string.select_all) { chosen = shown.mapTo(HashSet()) { it.key } }) }
    }) {
        JobRows(app)
        if (now == null) {
            Waiting(stringResource(R.string.looking))
        } else {
            Tabs(listOf(0 to stringResource(R.string.old_downloads), 1 to stringResource(R.string.installed_apps), 2 to stringResource(R.string.empty_folders)), tab) {
                chosen = emptySet()
                tab = it
            }
            Text(
                when (tab) {
                    0 -> stringResource(R.string.old_downloads_note, OLD_DAYS)
                    1 -> stringResource(R.string.installed_apps_note)
                    else -> stringResource(R.string.empty_folders_note)
                },
                Modifier.padding(horizontal = SidePadding, vertical = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
            )
            if (shown.isEmpty()) {
                Empty(stringResource(R.string.nothing_found))
            } else {
                FileList(app, shown.map { Shown.One(it, shell.placeOf(it), if (it.isFolder) "" else sizeText(it.size)) }, remember(tab) { LazyListState() }, chosen, { chosen = it }) {
                    if (it.isFolder) shell.show(Page.Details(listOf(it))) else shell.open(it, null)
                }
            }
        }
    }
}
