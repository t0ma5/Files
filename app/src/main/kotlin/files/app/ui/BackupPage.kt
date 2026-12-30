// Folders and their backups: the list of them, and one of them with what is new and changed
package files.app.ui

import files.app.data.SealedPlace
import files.app.data.real
import java.io.IOException
import files.app.data.Difference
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
import files.app.FilesApp
import files.app.R
import files.app.data.BackupPair
import files.app.data.BackupPlan
import files.app.data.Different
import files.app.data.PhonePlace
import files.app.data.SafPlace
import files.app.data.Where
import files.app.data.compare
import files.app.data.exactTime
import files.app.data.planOf
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

fun whereOf(spot: Spot) = Where(spot.place.id, spot.path)
fun canBackUp(spot: Spot) = spot.place.real.let { it is PhonePlace || it is SafPlace }
fun sealOf(spot: Spot) = (spot.place as? SealedPlace)?.seal?.id.orEmpty()

// null: the drive or the card is not there
fun spotOf(app: FilesApp, where: Where): Spot? =
    if (where.place == app.phone.id) Spot(app.phone, where.path).takeIf { app.phone.storageOf(where.path) != null && File(where.path).isDirectory } else app.places().find { it.id == where.place }?.let { Spot(it, where.path) }

@Composable
fun BackupsPage(shell: Shell) {
    val app = shell.app
    val pairs = app.settings.backups
    var spots by remember { mutableStateOf<Map<String, Pair<Spot?, Spot?>>?>(null) }
    LaunchedEffect(app.version, pairs) { spots = withContext(Dispatchers.IO) { pairs.associate { it.key to (spotOf(app, it.from) to spotOf(app, it.to)) } } }
    val add = {
        shell.show(Page.Choose(R.string.back_up_what, R.string.back_up_this, Spot(app.phone, app.main)) { from ->
            shell.closePage()
            shell.show(Page.Choose(R.string.back_up_to, R.string.back_up_here, null) { to ->
                shell.closePage()
                shell.openBackup(from, to, isNew = true)
            })
        })
    }
    // Also on a new phone, that knows nothing of the backup yet
    val bringBack = {
        shell.show(Page.Choose(R.string.bring_back_from, R.string.use_backup, null) { backup ->
            shell.closePage()
            shell.show(Page.Choose(R.string.bring_back_to, R.string.bring_back_here, Spot(app.phone, app.main)) { to ->
                shell.closePage()
                shell.openBringBack(backup, to)
            })
        })
    }
    ToolScreen(stringResource(R.string.backups), shell::closePage, {
        if (pairs.isNotEmpty()) MenuAction(R.drawable.ic_add, stringResource(R.string.new_thing)) { listOf(Choice(R.string.new_backup, action = add), Choice(R.string.bring_back, action = bringBack)) }
    }) {
        JobRows(app)
        val found = spots
        when {
            pairs.isEmpty() -> EmptyStart(stringResource(R.string.no_backups), Action(stringResource(R.string.new_backup), strong = true, onClick = add), Action(stringResource(R.string.bring_back), onClick = bringBack))
            found == null -> Waiting()
            else -> {
                val rows = pairs.map { pair ->
                    val (from, to) = found[pair.key] ?: (null to null)
                    val name = stringResource(R.string.backup_of, nameOf(app, from, pair.from), nameOf(app, to, pair.to))
                    // Deleted on the phone, but the backup is there
                    val isLost = from == null && to != null && pair.from.place == app.phone.id && app.phone.storageOf(pair.from.path) != null
                    val note = when {
                        isLost -> stringResource(R.string.folder_lost)
                        from == null || to == null -> stringResource(R.string.not_connected)
                        pair.last > 0 -> stringResource(R.string.backed_up_at, exactTime(pair.last))
                        else -> stringResource(R.string.backup_not_whole)
                    }
                    Shown.Way(pair.key, name, R.drawable.ic_copy, note) {
                        if (isLost && to != null) shell.openBringBack(to, Spot(app.phone, pair.from.path), pair.seal) else if (from == null || to == null) app.tell(shell.text(R.string.not_connected_note)) else shell.openBackupOf(pair)
                    }
                }
                FileList(app, rows, rememberLazyListState(), null, {}) { }
            }
        }
    }
}

@Composable
private fun nameOf(app: FilesApp, spot: Spot?, where: Where) = if (spot != null) titleOf(app, spot) else where.path.substringAfterLast('/').ifEmpty { stringResource(R.string.other_app) }

@Composable
fun BackupPage(shell: Shell, from: Spot, to: Spot) {
    val app = shell.app
    val key = BackupPair(whereOf(from), whereOf(to), 0, true).key
    val known = app.settings.backups.find { it.key == key }
    var check by remember { mutableStateOf(known?.check ?: true) }
    var withNewer by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf<BackupPlan?>(null) }
    var count by remember { mutableIntStateOf(0) }
    var isLooking by remember { mutableStateOf(true) }
    var asks by remember { mutableStateOf<List<Different>?>(null) }
    var isApart by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<Exception?>(null) }
    val seal = sealOf(to)
    LaunchedEffect(from, to, tries) {
        snapshotFlow { app.edits }.collect {
            snapshotFlow { app.jobs.running.isEmpty() }.first { it }
            count = 0
            isLooking = true
            // These places give a copy the date of today, so a newer one of the same size is the same
            val found = try {
                withContext(Dispatchers.IO) {
                    (to.place as? SealedPlace)?.keepKey(now = true)
                    planOf(compare(from.place, from.path, to.place, to.path, trustsNewer = to.place.real is SafPlace) { count = it })
                }
            } catch (e: IOException) {
                problem = e
                return@collect
            } catch (e: SecurityException) {
                problem = e
                return@collect
            }
            // One of the two folders itself can't be read. That says nothing about the backup, so nothing is remembered.
            isApart = found.left.any { it.kind == Difference.UNREAD && it.folder.isEmpty() && (it.first == null || it.second == null) }
            plan = found
            isLooking = false
            if (isApart) return@collect
            val now = System.currentTimeMillis()
            app.settings.backups.find { it.key == key }?.let {
                if (found.isDone) app.settings.saveBackup(it.copy(last = now, ran = now)) else if (found.new.isEmpty() && found.changed.isEmpty()) app.settings.saveBackup(it.copy(ran = now))
            }
        }
    }
    val now = plan
    val todo = now?.let { it.new + it.changed + if (withNewer) it.newer else emptyList() }.orEmpty()
    val hasBin = to.place is PhonePlace
    val start = { all: List<Different> -> shell.backUp(from, to, all, check) { it.copy(ran = System.currentTimeMillis()) } }
    val harmed = app.checkups[key]?.harmed.orEmpty()
    ToolScreen(stringResource(R.string.backup), shell::closePage, {
        if (known != null) {
            MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
                listOfNotNull(
                    Choice(if (known.openRound(System.currentTimeMillis()) > 0) R.string.go_on_checking else R.string.check_for_damage) { if (app.jobs.running.isEmpty()) shell.checkForDamage(from, to, known) },
                    Choice(R.string.bring_back) { shell.openBringBack(to, from, seal) },
                    (to.place as? SealedPlace)?.let { place -> Choice(R.string.new_password) { if (app.jobs.running.isEmpty()) shell.ask = Ask.NewBackupPassword(place) } },
                    Choice(R.string.forget_backup, divider = true) {
                        app.settings.forgetBackup(known)
                        shell.closePage()
                        app.tell(shell.text(R.string.backup_forgotten)) { app.settings.saveBackup(known) }
                    },
                )
            }
        }
    }) {
        JobRows(app)
        Column(Modifier.page().padding(horizontal = SidePadding, vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.from_place, shell.wayText(from)), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.to_place, shell.wayText(to)), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            if (seal.isNotEmpty()) Text(stringResource(R.string.backup_encrypted), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            if (known != null && known.checked > 0) Text(stringResource(R.string.checked_at, exactTime(known.checked)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (harmed.isNotEmpty()) Notice(pluralStringResource(R.plurals.harmed, harmed.size, harmed.size), Action(stringResource(R.string.show)) { shell.show(Page.Harmed(from, to, key)) })
        val wrong = problem
        when {
            wrong != null -> FailedPage(shell.wordsFor(wrong), Action(stringResource(R.string.try_again)) {
                problem = null
                tries++
            })
            now == null -> Waiting(stringResource(R.string.comparing, count))
            isApart -> FailedPage(stringResource(R.string.not_connected_note), Action(stringResource(R.string.try_again)) { tries++ })
            now.isDone && !isLooking -> Empty(stringResource(R.string.all_backed_up))
            else -> {
                Column(Modifier.page().padding(horizontal = SidePadding).padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
                    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                    Text(if (isLooking) stringResource(R.string.comparing, count) else stringResource(R.string.new_and_changed, now.new.size, now.changed.size), color = quiet, style = MaterialTheme.typography.bodySmall)
                    if (now.left.isNotEmpty()) Text(pluralStringResource(R.plurals.backup_left, now.left.size, now.left.size), color = quiet, style = MaterialTheme.typography.bodySmall)
                    if (now.newer.isNotEmpty()) CheckRow(pluralStringResource(R.plurals.also_newer, now.newer.size, now.newer.size), withNewer) { withNewer = it }
                    CheckRow(stringResource(R.string.check_copies), check) {
                        check = it
                        known?.let { pair -> app.settings.saveBackup(pair.copy(check = check)) }
                    }
                    val canStart = todo.isNotEmpty() && !isLooking && app.jobs.running.isEmpty()
                    LineButton(stringResource(R.string.back_up), { if (canStart) { if (!hasBin && todo.any { it.second != null }) asks = todo else start(todo) } }, strong = true, enabled = canStart)
                }
                val rows = (now.new.map { it to R.string.is_new } + now.changed.map { it to R.string.is_changed } + now.newer.map { it to R.string.is_newer } + now.left.map { it to R.string.is_left })
                    .mapNotNull { (one, what) -> (one.first ?: one.second)?.let { Shown.One(it, one.folder.ifEmpty { null }, stringResource(what)) } }
                FileList(app, rows, rememberLazyListState(), null, {}) { shell.show(Page.Details(listOf(it))) }
            }
        }
    }
    asks?.let { all ->
        val replaced = all.count { it.second != null }
        Question(pluralStringResource(R.plurals.replace_title, replaced, replaced), stringResource(R.string.replace_note), stringResource(R.string.replace), { asks = null }, {
            asks = null
            start(all)
        }, danger = true)
    }
}
