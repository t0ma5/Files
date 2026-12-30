// The other way round: what is only in the backup comes back. And what a check of the backup has found.
package files.app.ui

import files.app.data.real
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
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
import files.app.data.Harm
import files.app.data.PhonePlace
import files.app.data.SafPlace
import files.app.data.Trouble
import files.app.data.compare
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private fun isGone(spot: Spot) = spot.place is PhonePlace && !File(spot.path).exists()

@Composable
fun BringBackPage(shell: Shell, backup: Spot, to: Spot) {
    val app = shell.app
    var found by remember { mutableStateOf<Compared?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var count by remember { mutableIntStateOf(0) }
    var isLooking by remember { mutableStateOf(true) }
    var tries by remember { mutableIntStateOf(0) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(backup, to, tries) {
        snapshotFlow { app.edits }.collect {
            snapshotFlow { app.jobs.running.isEmpty() }.first { it }
            count = 0
            isLooking = true
            try {
                found = withContext(Dispatchers.IO) {
                    if (isGone(to)) {
                        Compared(backup.place.list(backup.path).filter { !it.isLink }.map { Different(Difference.ONLY_SECOND, "", null, it) }, 0)
                    } else {
                        compare(to.place, to.path, backup.place, backup.path, trustsNewer = backup.place.real is SafPlace) { count = it }.also { all ->
                            // One of the two folders itself
                            if (all.found.singleOrNull()?.let { it.kind == Difference.UNREAD && it.folder.isEmpty() && (it.first == null || it.second == null) } == true) throw Trouble(R.string.not_connected_note)
                        }
                    }
                }
            } catch (e: IOException) {
                error = e
            } catch (e: SecurityException) {
                error = e
            }
            isLooking = false
        }
    }
    val now = found
    val missing = now?.found.orEmpty().filter { it.kind == Difference.ONLY_SECOND }
    val others = now?.found.orEmpty().count { it.kind == Difference.OTHER }
    val picked = if (chosen.isEmpty()) missing else missing.filter { it.second?.key in chosen }
    val back = { if (chosen.isNotEmpty()) chosen = emptySet() else shell.closePage() }
    BackHandler(chosen.isNotEmpty()) { chosen = emptySet() }
    ToolScreen(if (chosen.isEmpty()) stringResource(R.string.bring_back) else pluralStringResource(R.plurals.selected, chosen.size, chosen.size), back) {
        JobRows(app)
        Column(Modifier.page().padding(horizontal = SidePadding, vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.from_place, shell.wayText(backup)), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.to_place, shell.wayText(to)), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
        }
        val problem = error
        when {
            problem != null -> FailedPage(shell.wordsFor(problem), Action(stringResource(R.string.try_again)) {
                error = null
                tries++
            })
            now == null -> Waiting(stringResource(R.string.comparing, count))
            missing.isEmpty() && !isLooking -> Empty(stringResource(R.string.nothing_missing))
            else -> {
                Column(Modifier.page().padding(horizontal = SidePadding).padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
                    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                    Text(if (isLooking) stringResource(R.string.comparing, count) else stringResource(R.string.bring_back_note), color = quiet, style = MaterialTheme.typography.bodySmall)
                    if (others > 0) Text(pluralStringResource(R.plurals.others_stay, others, others), color = quiet, style = MaterialTheme.typography.bodySmall)
                    val canStart = picked.isNotEmpty() && !isLooking && app.jobs.running.isEmpty()
                    LineButton(stringResource(if (chosen.isEmpty()) R.string.bring_back_all else R.string.bring_back_chosen), {
                        if (canStart) {
                            chosen = emptySet()
                            shell.bringBack(picked, to)
                        }
                    }, strong = true, enabled = canStart)
                }
                val rows = missing.mapNotNull { one -> one.second?.let { Shown.One(it, one.folder.ifEmpty { null }) } }
                FileList(app, rows, rememberLazyListState(), chosen, { chosen = it }) { shell.show(Page.Details(listOf(it))) }
            }
        }
    }
}

// What was not the same any more, or gone
@Composable
fun HarmedPage(shell: Shell, from: Spot, to: Spot, key: String) {
    val app = shell.app
    val harmed = app.checkups[key]?.harmed.orEmpty()
    // The original is still the file that was backed up
    val again = harmed.filter { it.harm != Harm.GONE && it.original != null }.map { Different(Difference.OTHER, it.folder, it.original, it.copy) }
    var asks by remember { mutableStateOf(false) }
    val start = {
        shell.closePage()
        shell.backUp(from, to, again, check = true, isRepair = true) {
            app.checkups -= key
            it
        }
    }
    ToolScreen(stringResource(R.string.check_result), shell::closePage) {
        JobRows(app)
        Column(Modifier.page().padding(horizontal = SidePadding).padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
            val quiet = MaterialTheme.colorScheme.onSurfaceVariant
            if (harmed.any { it.harm == Harm.OTHER }) Text(stringResource(R.string.harmed_note), color = quiet, style = MaterialTheme.typography.bodySmall)
            if (harmed.any { it.harm == Harm.UNREAD }) Text(stringResource(R.string.harmed_unread_note), color = quiet, style = MaterialTheme.typography.bodySmall)
            if (harmed.any { it.harm == Harm.GONE }) Text(stringResource(R.string.harmed_gone_note), color = quiet, style = MaterialTheme.typography.bodySmall)
            if (again.isNotEmpty()) {
                Text(pluralStringResource(R.plurals.copy_again_note, again.size, again.size), color = quiet, style = MaterialTheme.typography.bodySmall)
                LineButton(stringResource(R.string.copy_again), { if (app.jobs.running.isEmpty()) if (to.place is PhonePlace) start() else asks = true }, strong = true, enabled = app.jobs.running.isEmpty())
            }
        }
        val rows = harmed.map { one -> Shown.One(one.copy, one.folder.ifEmpty { null }, stringResource(when (one.harm) { Harm.OTHER -> R.string.damaged; Harm.UNREAD -> R.string.unread; Harm.GONE -> R.string.missing })) }
        FileList(app, rows, rememberLazyListState(), null, {}) { shell.show(Page.Details(listOf(it))) }
    }
    if (asks) {
        Question(pluralStringResource(R.plurals.replace_title, again.size, again.size), stringResource(R.string.replace_note), stringResource(R.string.replace), { asks = false }, {
            asks = false
            start()
        }, danger = true)
    }
}
