// Questions that lie over the pages
package files.app.ui

import androidx.compose.foundation.clickable
import files.app.data.SealedPlace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.TextRange
import files.app.data.nameAndEnding
import files.app.data.withEnding
import files.app.data.ArchivePlace
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import files.app.R
import files.app.Running
import files.app.data.ArchiveKind
import files.app.data.Clash
import files.app.data.Item
import files.app.data.Lock
import files.app.data.Sort
import files.app.data.exactTime
import files.app.data.identitiesIn
import files.app.data.lockOf
import files.app.data.passwordIdentity
import files.app.data.problemWith
import files.app.data.recipientsIn
import files.app.data.sizeText
import files.app.data.splitName
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Enough to make guessing slow, not so much that people write it down
const val SHORTEST_PASSWORD = 8

@Composable
fun Boxes(shell: Shell) {
    val close = { shell.ask = null }
    when (val ask = shell.ask) {
        null -> Unit
        is Ask.NewFolder -> NameBox(R.string.new_folder, "", R.string.make, close) { shell.make(ask.spot, it, true) }
        is Ask.NewFile -> NameBox(R.string.new_file, "", R.string.make, close) { shell.make(ask.spot, it, false) }
        is Ask.Rename -> RenameBox(ask.item, close) { if (it != ask.item.name) shell.rename(ask.item, it) }
        is Ask.Delete -> Question(
            pluralStringResource(R.plurals.delete_title, ask.items.size, ask.items.size), stringResource(R.string.delete_note), stringResource(R.string.delete), close,
            {
                close()
                shell.deleteForGood(ask.items)
            },
            danger = true,
        )
        is Ask.DeleteLocked -> Question(
            pluralStringResource(R.plurals.delete_title, 1, 1), stringResource(R.string.delete_note), stringResource(R.string.delete), close,
            {
                close()
                shell.deleteLocked(ask.item)
            },
            danger = true,
        )
        is Ask.Compress -> CompressBox(shell, ask.items, close)
        is Ask.Encrypt -> EncryptBox(shell, ask.items, close)
        is Ask.Decrypt -> DecryptBox(shell, ask, close)
        is Ask.ArchivePassword -> {
            var password by remember(ask) { mutableStateOf("") }
            val done = {
                if (password.isNotEmpty()) {
                    close()
                    ask.onPassword(password)
                }
            }
            Question(ask.item.place.let { if (it is files.app.data.ArchivePlace) it.title else ask.item.name }, stringResource(R.string.archive_locked), stringResource(ask.action), close, done) {
                SecretField(password, { password = it }, stringResource(R.string.password), if (ask.isWrong) stringResource(R.string.password_wrong) else null, done)
            }
        }
        is Ask.HideAway -> Question(
            pluralStringResource(R.plurals.lock_title, ask.items.size, ask.items.size), stringResource(R.string.lock_note), stringResource(R.string.lock_away), close,
            {
                close()
                shell.hideAway(ask.items)
            },
        )
        is Ask.NewBackup -> NewBackupBox(shell, ask, close)
        is Ask.BackupPassword -> BackupPasswordBox(shell, ask, close)
        is Ask.NewBackupPassword -> NewBackupPasswordBox(shell, ask.place, close)
        is Ask.InstallParts -> Question(
            stringResource(R.string.install_title, ask.item.name), stringResource(if (ask.parts.hasData) R.string.install_data else R.string.install_note), stringResource(R.string.install), close,
            {
                close()
                shell.installParts(ask)
            },
        )
        is Ask.Sorting -> SortBox(shell, ask.spot, close)
        is Ask.WhichTab -> WhichTabBox(shell, ask, close)
    }
    // A question of a running job goes last, so it lies on top
    val waiting = shell.app.jobs.running.firstOrNull { it.isWaiting }
    if (waiting?.question != null) ClashBox(waiting)
    waiting?.password?.let { PasswordBox(it) }
    if (waiting == null && shell.ask == null) {
        val app = shell.app
        val notDone = app.notDone.firstOrNull()
        if (notDone != null) NotDoneBox(shell, notDone) { app.notDone -= notDone } else if (app.asksForNotification) NotificationBox(shell)
    }
}

private const val MOST_NAMES = 20

@Composable
private fun WhichTabBox(shell: Shell, ask: Ask.WhichTab, onClose: () -> Unit) = ActionBox(stringResource(ask.title), null, onClose, listOf(Action(stringResource(R.string.cancel), onClick = onClose))) {
    for (spot in ask.tabs) {
        Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button) {
                onClose()
                ask.onChoose(spot)
            }.heightIn(min = 48.dp).padding(vertical = 8.dp),
            Arrangement.spacedBy(2.dp),
        ) {
            Text(titleOf(shell.app, spot), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
            Code(shell.wayText(spot), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NotDoneBox(shell: Shell, ask: NotDone, onClose: () -> Unit) {
    val failed = ask.failed
    ActionBox(
        pluralStringResource(if (ask.isMove) R.plurals.not_moved else R.plurals.not_copied, failed.size, failed.size),
        if (ask.earlier.files > 0) pluralStringResource(R.plurals.done_besides, ask.earlier.files, ask.earlier.files) else null, onClose,
        listOfNotNull(
            ask.undo?.let { undo ->
                Action(stringResource(R.string.undo)) {
                    onClose()
                    undo()
                }
            },
            Action(stringResource(R.string.close), onClick = onClose),
            Action(stringResource(R.string.try_again), strong = true) {
                onClose()
                shell.tryAgain(ask)
            },
        ),
    ) {
        for (one in failed.take(MOST_NAMES)) {
            Column {
                Text(one.item.name, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                Text(shell.wordsFor(one.why), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (failed.size > MOST_NAMES) Text(pluralStringResource(R.plurals.and_more, failed.size - MOST_NAMES, failed.size - MOST_NAMES), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PasswordBox(wanted: Running.Password) {
    var password by remember(wanted) { mutableStateOf("") }
    val done = { if (password.isNotEmpty()) wanted.give(password) }
    ActionBox(
        wanted.name, stringResource(R.string.archive_locked), { wanted.give(null) },
        listOf(Action(stringResource(R.string.skip)) { wanted.give(null) }, Action(stringResource(R.string.open), strong = true, onClick = done)),
    ) {
        SecretField(password, { password = it }, stringResource(R.string.password), if (wanted.isWrong) stringResource(R.string.password_wrong) else null, done)
    }
}

@Composable
private fun NotificationBox(shell: Shell) {
    val app = shell.app
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val close = {
        app.settings.askedNotification = true
        app.asksForNotification = false
    }
    ActionBox(
        stringResource(R.string.notification_title), stringResource(R.string.notification_why), close,
        listOf(
            Action(stringResource(R.string.not_now), onClick = close),
            Action(stringResource(R.string.show), strong = true) {
                // Older ones show it without asking
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                close()
            },
        ),
    )
}

@Composable
fun NameBox(title: Int, first: String, action: Int, onClose: () -> Unit, onName: (String) -> Unit) {
    var name by remember { mutableStateOf(first) }
    var isChecked by remember { mutableStateOf(false) }
    val problem = problemWith(name.trim())
    val done = {
        isChecked = true
        if (problem == null) {
            onClose()
            onName(name.trim())
        }
    }
    Question(stringResource(title), null, stringResource(action), onClose, done) {
        LineField(name, { name = it }, stringResource(R.string.name), problem = if (problem != null && (isChecked || name.isNotBlank())) stringResource(problem) else null, onDone = done)
    }
}

// Mostly only the name changes, so its ending stays away: with another one no app would open the file
@Composable
private fun RenameBox(item: Item, onClose: () -> Unit, onName: (String) -> Unit) {
    val first = remember { nameAndEnding(item.name, item.isFolder) }
    var text by remember { mutableStateOf(first.first) }
    // What is not in the field
    var ending by remember { mutableStateOf(first.second) }
    var isWhole by remember { mutableStateOf(false) }
    var isChecked by remember { mutableStateOf(false) }
    val name = if (text == first.first && ending == first.second) item.name else withEnding(text, ending)
    val problem = problemWith(name)
    val done = {
        isChecked = true
        if (problem == null) {
            onClose()
            onName(name)
        }
    }
    Question(stringResource(R.string.rename), null, stringResource(R.string.rename), onClose, done) {
        // What will most likely change is marked, so typing replaces it
        val marked = if (isWhole) nameAndEnding(text, false).let { (start, end) -> TextRange((start.length + 1).coerceAtMost(text.length), text.length).takeIf { end.isNotEmpty() } ?: TextRange(text.length) } else TextRange(0, text.length)
        LineField(text, { text = it }, stringResource(R.string.name), problem = if (problem != null && (isChecked || text.isNotBlank())) stringResource(problem) else null, onDone = done, marked = marked)
        if (first.second.isNotEmpty()) {
            Tabs(listOf(false to stringResource(R.string.name), true to stringResource(R.string.extension)), isWhole, side = 0.dp) { whole ->
                if (whole != isWhole) {
                    if (whole) {
                        text = name.ifEmpty { ending }
                        ending = ""
                    } else {
                        nameAndEnding(text.trim(), false).let { (start, end) ->
                            text = start
                            ending = end
                        }
                    }
                    isWhole = whole
                }
            }
        }
    }
}

// Password managers may fill it in, and nobody beside the user can read it
@Composable
fun SecretField(value: String, onChange: (String) -> Unit, label: String, problem: String? = null, onDone: () -> Unit = {}) {
    var isShown by remember { mutableStateOf(false) }
    LineField(
        value, onChange, label, problem = problem, keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), onDone = onDone, isSecret = !isShown,
    )
    CheckRow(stringResource(R.string.show_password), isShown) { isShown = it }
}

// Twice, as nobody sees a mistake otherwise
@Composable
fun NewSecret(password: String, onPassword: (String) -> Unit, again: String, onAgain: (String) -> Unit, label: String, problem: String?, onDone: () -> Unit) {
    var isShown by remember { mutableStateOf(false) }
    val keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Next)
    LineField(password, onPassword, label, keyboard = keyboard, isSecret = !isShown)
    LineField(again, onAgain, stringResource(R.string.password_again), problem = problem, keyboard = keyboard.copy(imeAction = ImeAction.Done), onDone = onDone, isSecret = !isShown)
    CheckRow(stringResource(R.string.show_password), isShown) { isShown = it }
}

@Composable
fun CheckRow(text: String, isOn: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(isOn, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Square(isOn)
    Text(text, Modifier.weight(1f), MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun OneOf(text: String, isChosen: Boolean, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(isChosen, role = Role.RadioButton, onClick = onChoose).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(text + if (isChosen) "  •" else "", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun SortBox(shell: Shell, spot: Spot, onClose: () -> Unit) {
    val settings = shell.app.settings
    val isOwn = settings.hasOwnSorting(spot.key)
    val now = settings.sortingOf(spot.key)
    ActionBox(stringResource(R.string.sort_by), null, onClose, listOf(Action(stringResource(R.string.close), strong = true, onClick = onClose))) {
        for ((sort, name) in listOf(Sort.NAME to R.string.name, Sort.NEWEST to R.string.newest_first, Sort.LARGEST to R.string.largest_first, Sort.KIND to R.string.kind)) {
            OneOf(stringResource(name), now == sort) { settings.sortBy(spot.key, sort, isOwn) }
        }
        // Archives come and go
        if (spot.place !is ArchivePlace) CheckRow(stringResource(R.string.only_this_folder), isOwn) { settings.sortBy(spot.key, if (it) now else settings.sorting, it) }
    }
}

@Composable
private fun ClashBox(job: Running) {
    val question = job.question ?: return
    var forAll by remember { mutableStateOf(false) }
    val answer = { clash: Clash -> job.answer(question, clash, forAll) }
    ActionBox(
        stringResource(R.string.clash_title, question.item.name), stringResource(if (question.canUndo) R.string.clash_note else R.string.clash_note_no_bin), job::cancel,
        listOf(
            Action(stringResource(R.string.stop), onClick = job::cancel),
            Action(stringResource(R.string.skip)) { answer(Clash.SKIP) },
            Action(stringResource(R.string.replace), danger = !question.canUndo) { answer(Clash.REPLACE) },
            Action(stringResource(R.string.keep_both), strong = true) { answer(Clash.KEEP_BOTH) },
        ),
    ) {
        Text(stringResource(R.string.clash_new, about(question.item)), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.clash_old, about(question.old)), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall)
        CheckRow(stringResource(R.string.same_for_all), forAll) { forAll = it }
    }
}

@Composable
private fun about(item: Item) = listOfNotNull(if (item.isFolder) stringResource(R.string.place) else null, if (item.size >= 0) sizeText(item.size) else null, if (item.changed > 0) exactTime(item.changed) else null).joinToString(" · ")

@Composable
private fun CompressBox(shell: Shell, items: List<Item>, onClose: () -> Unit) {
    val first = items.first()
    var name by remember { mutableStateOf(if (items.size == 1) splitName(first.name, first.isFolder).first else first.place.parent(first.path)?.substringAfterLast('/')?.takeIf { it.isNotEmpty() && it != "0" } ?: shell.text(R.string.archive)) }
    var kind by remember { mutableStateOf(ArchiveKind.ZIP) }
    var password by remember { mutableStateOf("") }
    val problem = problemWith(name.trim() + kind.ending).takeIf { name.isNotBlank() } ?: if (name.isBlank()) R.string.name_empty else null
    val done = {
        if (problem == null) {
            onClose()
            shell.pack(items, name.trim(), kind, password.takeIf { it.isNotEmpty() && kind == ArchiveKind.ZIP })
        }
    }
    Question(stringResource(R.string.compress), null, stringResource(R.string.compress), onClose, done) {
        LineField(name, { name = it }, stringResource(R.string.name), problem = problem?.let { stringResource(it) }, onDone = done)
        Tabs(ArchiveKind.entries.map { it to it.ending.removePrefix(".") }, kind, 0.dp) { kind = it }
        if (kind == ArchiveKind.ZIP) {
            SecretField(password, { password = it }, stringResource(R.string.password_optional), onDone = done)
            if (password.isNotEmpty()) Text(stringResource(R.string.zip_note), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EncryptBox(shell: Shell, items: List<Item>, onClose: () -> Unit) {
    var isKey by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var delete by remember { mutableStateOf(false) }
    var isChecked by remember { mutableStateOf(false) }
    val problem = if (isKey) R.string.key_wrong.takeIf { recipientsIn(key) == null } else passwordProblem(password, again)
    val done = {
        isChecked = true
        if (problem == null) {
            onClose()
            shell.encrypt(items, if (isKey) key else password, isKey, delete)
        }
    }
    Question(pluralStringResource(R.plurals.encrypt_title, items.size, items.size), stringResource(R.string.encrypt_note), stringResource(R.string.encrypt), onClose, done) {
        Tabs(listOf(false to stringResource(R.string.password), true to stringResource(R.string.key)), isKey, 0.dp) {
            isKey = it
            isChecked = false
        }
        val shown = if (isChecked && problem != null) stringResource(problem) else null
        if (isKey) {
            LineField(key, { key = it }, stringResource(R.string.key_label), placeholder = "age1…", problem = shown, onDone = done)
        } else {
            NewSecret(password, { password = it }, again, { again = it }, stringResource(R.string.password), shown, done)
        }
        if (items.all { it.place.hasBin(it.path) }) CheckRow(stringResource(R.string.delete_original), delete) { delete = it }
    }
}

// A password takes a second on purpose, so nobody can try many of them. The box waits for it.
private class Slow(private val shell: Shell, private val scope: CoroutineScope) {
    var isWorking by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)

    fun <T> run(work: () -> T, onDone: (T) -> Unit) {
        if (isWorking) return
        isWorking = true
        problem = null
        scope.launch {
            try {
                onDone(withContext(Dispatchers.IO) { work() })
            } catch (e: IOException) {
                problem = shell.wordsFor(e)
            } catch (e: SecurityException) {
                problem = shell.wordsFor(e)
            } finally {
                isWorking = false
            }
        }
    }
}

@Composable
private fun slow(shell: Shell): Slow {
    val scope = rememberCoroutineScope()
    return remember { Slow(shell, scope) }
}

@Composable
private fun NewBackupBox(shell: Shell, ask: Ask.NewBackup, onClose: () -> Unit) {
    var isSealed by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val slow = slow(shell)
    val done = {
        val wrong = if (isSealed) R.string.only_empty.takeIf { !ask.isEmpty } ?: passwordProblem(password, again) else null
        when {
            wrong != null -> slow.problem = shell.text(wrong)
            !isSealed -> {
                onClose()
                shell.show(Page.Backup(ask.from, ask.to))
            }
            else -> slow.run({ shell.app.seals.make(ask.to.place, ask.to.path, password) }) {
                onClose()
                shell.show(Page.Backup(ask.from, Spot(it, ask.to.path)))
            }
        }
    }
    Question(stringResource(R.string.new_backup), null, stringResource(if (slow.isWorking) R.string.making else R.string.go_on), onClose, done) {
        Tabs(listOf(false to stringResource(R.string.normal), true to stringResource(R.string.sealed)), isSealed, 0.dp) {
            isSealed = it
            slow.problem = null
        }
        val quiet = MaterialTheme.colorScheme.onSurfaceVariant
        Text(stringResource(if (isSealed) R.string.sealed_backup_note else R.string.normal_backup_note), color = quiet, style = MaterialTheme.typography.bodyMedium)
        if (isSealed) {
            Text(stringResource(R.string.sealed_backup_warning), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            NewSecret(password, { password = it }, again, { again = it }, stringResource(R.string.password), slow.problem, done)
        }
    }
}

@Composable
private fun BackupPasswordBox(shell: Shell, ask: Ask.BackupPassword, onClose: () -> Unit) {
    var password by remember(ask) { mutableStateOf("") }
    val slow = slow(shell)
    val done = {
        if (password.isNotEmpty()) slow.run({ shell.app.seals.open(ask.spot.place, ask.root, password) }) {
            onClose()
            ask.onOpen(Spot(it, ask.spot.path))
        }
    }
    Question(stringResource(R.string.sealed_backup), stringResource(R.string.sealed_backup_open), stringResource(if (slow.isWorking) R.string.opening else R.string.open), onClose, done) {
        SecretField(password, { password = it }, stringResource(R.string.password), slow.problem, done)
    }
}

@Composable
private fun NewBackupPasswordBox(shell: Shell, place: SealedPlace, onClose: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val slow = slow(shell)
    val done = {
        val wrong = passwordProblem(password, again)
        if (wrong != null) slow.problem = shell.text(wrong) else slow.run({ place.changePassword(password, shell.app.seals) }) {
            onClose()
            shell.app.tell(shell.text(R.string.password_changed))
        }
    }
    Question(stringResource(R.string.change_password), stringResource(R.string.change_note), stringResource(if (slow.isWorking) R.string.changing else R.string.change), onClose, done) {
        NewSecret(password, { password = it }, again, { again = it }, stringResource(R.string.new_password), slow.problem, done)
    }
}

fun passwordProblem(password: String, again: String): Int? = when {
    password.length < SHORTEST_PASSWORD -> R.string.password_short
    password != again -> R.string.password_differs
    else -> null
}

@Composable
private fun DecryptBox(shell: Shell, ask: Ask.Decrypt, onClose: () -> Unit) {
    var secret by remember { mutableStateOf("") }
    var isChecked by remember { mutableStateOf(false) }
    val item = ask.item
    // Password or key: the file says it
    val lock by androidx.compose.runtime.produceState<Lock?>(null, item) {
        value = withContext(Dispatchers.IO) {
            try {
                item.place.read(item.path).use(::lockOf)
            } catch (_: IOException) {
                Lock.NONE
            } catch (_: SecurityException) {
                Lock.NONE
            }
        }
    }
    if (lock == Lock.NONE) {
        ActionBox(item.name, stringResource(R.string.not_age), onClose, listOf(Action(stringResource(R.string.close), strong = true, onClick = onClose)))
        return
    }
    val isKey = lock == Lock.KEY
    val done = {
        isChecked = true
        val identities = if (isKey) identitiesIn(secret) else if (secret.isEmpty()) null else passwordIdentity(secret)
        if (identities != null) {
            onClose()
            shell.decrypt(item, identities)
        }
    }
    Question(item.name, stringResource(if (isKey) R.string.decrypt_key_note else R.string.decrypt_note), stringResource(R.string.decrypt), onClose, done) {
        val problem = if (isChecked && isKey) R.string.secret_wrong else ask.problem.takeIf { !isChecked }
        SecretField(secret, { secret = it }, stringResource(if (isKey) R.string.secret_label else R.string.password), problem?.let { stringResource(it) }, done)
    }
}
