// The locked folder: making it, opening it, and what is in it
package files.app.ui

import files.app.data.Trouble
import files.app.data.isText
import files.app.data.problemWith
import files.app.data.LockedPlace
import android.app.Activity
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import files.app.R
import files.app.data.Item
import files.app.data.LockedFile
import files.app.data.compareNames
import files.app.data.freeName
import files.app.data.simple
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Android asks for the finger and only then lets its key be used
private fun askForFinger(activity: Activity, cipher: Cipher, title: String, cancel: String, onDone: (Cipher) -> Unit) {
    BiometricPrompt.Builder(activity)
        .setTitle(title)
        .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG)
        .setNegativeButton(cancel, activity.mainExecutor) { _, _ -> }
        .build()
        .authenticate(BiometricPrompt.CryptoObject(cipher), CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                result.cryptoObject?.cipher?.let(onDone)
            }
        })
}

@Composable
fun LockedPage(shell: Shell) {
    val app = shell.app
    val locked = app.locked
    // No pictures of it, also not in the list of recent apps
    DisposableEffect(Unit) {
        shell.activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { shell.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    if (!locked.isOpen) Door(shell, shell::closePage) else NotLearned { Inside(shell) }
}

// "Lock away" while the folder is closed: first the password, then the question, back where the files are
@Composable
fun UnlockPage(shell: Shell, items: List<Item>) {
    DisposableEffect(Unit) {
        shell.activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { shell.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    val isOpen = shell.app.locked.isOpen
    LaunchedEffect(isOpen) {
        if (isOpen) {
            shell.closePage()
            shell.askToHide(items)
        }
    }
    if (!isOpen) Door(shell, shell::closePage)
}

// "Lock away in Files" in the share menu of another app. If the folder is closed, it asks for the password first.
@Composable
fun LockGiven(shell: Shell, files: List<Item>, onClose: () -> Unit, onStarted: () -> Unit) {
    val app = shell.app
    var isStarted by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        shell.activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { shell.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    if (!app.locked.isOpen && !isStarted) {
        Door(shell, onClose)
        return
    }
    ToolScreen(stringResource(R.string.locked_folder), onClose) { JobRows(app) }
    if (!isStarted) {
        Question(pluralStringResource(R.plurals.lock_title, files.size, files.size), stringResource(R.string.lock_given_note), stringResource(R.string.lock_away), onClose, {
            isStarted = true
            shell.lockGiven(files)
            onStarted()
        })
    }
}

@Composable
private fun Door(shell: Shell, onClose: () -> Unit) {
    val app = shell.app
    val locked = app.locked
    val scope = rememberCoroutineScope()
    var exists by remember { mutableStateOf<Boolean?>(null) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var isWorking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(app.version) { exists = withContext(Dispatchers.IO) { locked.exists() } }

    fun run(work: () -> Unit) {
        if (isWorking) return
        isWorking = true
        problem = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { work() }
            } catch (e: IOException) {
                problem = shell.wordsFor(e)
            }
            isWorking = false
        }
    }
    val title = stringResource(R.string.unlock_title)
    val cancel = stringResource(R.string.use_password)
    val byFinger = { locked.cipherToOpen()?.let { cipher -> askForFinger(shell.activity, cipher, title, cancel) { run { locked.openWith(it) } } } }
    LaunchedEffect(exists) { if (exists == true && locked.isFingerprintOn) byFinger() }
    ToolScreen(stringResource(R.string.locked_folder), onClose) {
        Column(Modifier.page().imePadding().verticalScroll(rememberScrollState()).padding(SidePadding), Arrangement.spacedBy(16.dp)) {
            when (exists) {
                null -> Waiting()
                true -> {
                    val open = { if (password.isNotEmpty()) run { locked.open(password) } }
                    SecretField(password, { password = it }, stringResource(R.string.password), problem, open)
                    LineButton(stringResource(if (isWorking) R.string.opening else R.string.open), open, strong = true, enabled = !isWorking)
                    if (locked.isFingerprintOn) LineButton(stringResource(R.string.fingerprint), { byFinger() })
                }
                false -> {
                    Text(stringResource(R.string.locked_what), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.locked_warning), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                    val make = {
                        val wrong = passwordProblem(password, again)
                        if (wrong != null) problem = shell.text(wrong) else run { locked.make(password) }
                    }
                    NewSecret(password, {
                        password = it
                        problem = null
                    }, again, {
                        again = it
                        problem = null
                    }, stringResource(R.string.password), problem, make)
                    LineButton(stringResource(if (isWorking) R.string.making else R.string.make_locked), make, strong = true, enabled = !isWorking)
                }
            }
        }
    }
}

@Composable
private fun Inside(shell: Shell) {
    val app = shell.app
    val locked = app.locked
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var asksToDelete by remember { mutableStateOf(false) }
    var changes by remember { mutableStateOf(false) }
    var asksForName by remember { mutableStateOf(false) }
    val files = locked.files
    // The folder that is open, "Travel/Day 1"
    var at by remember { mutableStateOf("") }
    val base = if (at.isEmpty()) "" else "$at/"
    // Folders are only a part of what is known about each file. For the list they look like normal ones. Their own path is never used.
    val below = remember(files, at) { files.filter { at.isEmpty() || it.folder == at || it.folder.startsWith(base) } }
    val folders = remember(below) { below.filter { it.folder != at }.groupBy { it.folder.removePrefix(base).substringBefore('/') }.toSortedMap { a, b -> compareNames(simple(a), simple(b)).let { if (it == 0) a.compareTo(b) else it } } }
    val items = remember(below) { below.filter { it.folder == at }.associateBy { it.id } }
    val place = remember(locked) { LockedPlace(locked) }
    val rows = folders.map { (name, inside) -> Shown.One(Item(app.phone, "locked folder/$name", name, true, -1, -1), info = shell.count(R.plurals.files, inside.size)) } +
        items.values.map { Shown.One(place.itemOf(it)) }
    val picked = rows.filter { it.item.key in chosen }.flatMap { if (it.item.isFolder) folders[it.item.name].orEmpty() else listOf(items.getValue(it.item.path)) }
    // The last file of a folder went out
    LaunchedEffect(below) { if (below.isEmpty()) at = "" }
    val back = {
        if (chosen.isNotEmpty()) chosen = emptySet() else if (at.isNotEmpty()) at = at.substringBeforeLast('/', "") else shell.closePage()
    }
    BackHandler(chosen.isNotEmpty() || at.isNotEmpty(), back)
    val finger = stringResource(R.string.fingerprint_on)
    val cancel = stringResource(R.string.cancel)
    ToolScreen(if (chosen.isNotEmpty()) pluralStringResource(R.plurals.selected, chosen.size, chosen.size) else if (at.isEmpty()) stringResource(R.string.locked_folder) else at.substringAfterLast('/'), back, {
        if (picked.isNotEmpty()) {
            IconAction(R.drawable.ic_restore, stringResource(R.string.take_out), {
                shell.show(Page.Choose(R.string.take_out_to, R.string.take_out_here, Spot(app.phone, app.main)) { to ->
                    shell.closePage()
                    chosen = emptySet()
                    takeOut(shell, picked, at, to)
                })
            })
            IconAction(R.drawable.ic_delete, stringResource(R.string.delete_for_good), { asksToDelete = true })
        } else {
            IconAction(R.drawable.ic_add, stringResource(R.string.new_text), { asksForName = true })
            MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
                listOfNotNull(
                    if (rows.isNotEmpty()) Choice(R.string.select_all) { chosen = rows.mapTo(HashSet()) { it.item.key } } else null,
                    Choice(R.string.with_fingerprint, locked.isFingerprintOn) {
                        if (locked.isFingerprintOn) {
                            locked.forget()
                        } else {
                            try {
                                askForFinger(shell.activity, locked.cipherToKeep(), finger, cancel) { cipher -> shell.quickly { locked.keepFor(cipher); null } }
                            } catch (_: GeneralSecurityException) {
                                app.tell(shell.text(R.string.no_fingerprint))
                            } catch (_: IllegalStateException) {
                                app.tell(shell.text(R.string.no_fingerprint))
                            }
                        }
                    },
                    Choice(R.string.change_password) { changes = true },
                    Choice(R.string.lock_now, divider = true) { app.lock() },
                )
            }
        }
    }) {
        JobRows(app)
        if (rows.isEmpty()) {
            Empty(stringResource(R.string.locked_empty))
            Text(stringResource(R.string.locked_how), Modifier.fillMaxWidth().padding(horizontal = SidePadding), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        } else {
            FileList(app, rows, remember(at) { LazyListState() }, chosen, { chosen = it }) { item ->
                if (item.isFolder) {
                    at = base + item.name
                    return@FileList
                }
                shell.openLocked(item, items.values.map(place::itemOf))
            }
        }
    }
    if (asksToDelete) {
        Question(pluralStringResource(R.plurals.delete_title, picked.size, picked.size), stringResource(R.string.delete_note), stringResource(R.string.delete), { asksToDelete = false }, {
            asksToDelete = false
            chosen = emptySet()
            shell.quickly {
                try {
                    picked.forEach(locked::remove)
                } finally {
                    locked.refresh()
                }
                { app.tell(shell.count(R.plurals.deleted, picked.size)) }
            }
        }, danger = true)
    }
    if (changes) ChangePassword(shell) { changes = false }
    if (asksForName) {
        NameBox(R.string.new_text, "", R.string.make, { asksForName = false }) { typed ->
            val taken = items.values.mapTo(HashSet()) { it.name }
            val name = freeName(if (isText(typed)) typed else "$typed.txt", false) { it in taken }
            val folder = at
            shell.quickly {
                problemWith(name)?.let { throw Trouble(it) }
                locked.busy.incrementAndGet()
                val id = try {
                    locked.write(null, name, ByteArray(0), folder).also { locked.refresh() }
                } finally {
                    locked.busy.decrementAndGet()
                }
                val made = place.item(id);
                { if (made != null && locked.isOpen) shell.show(Page.Text(made)) }
            }
        }
    }
}

@Composable
private fun ChangePassword(shell: Shell, onClose: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<Int?>(null) }
    val done = {
        problem = passwordProblem(password, again)
        if (problem == null) {
            onClose()
            shell.quickly {
                shell.app.locked.changePassword(password);
                { shell.app.tell(shell.text(R.string.password_changed)) }
            }
        }
    }
    Question(stringResource(R.string.change_password), stringResource(R.string.change_note), stringResource(R.string.change), onClose, done) {
        NewSecret(password, { password = it }, again, { again = it }, stringResource(R.string.new_password), problem?.let { stringResource(it) }, done)
    }
}

// from: the open folder. What was in folders below it comes back in folders.
private fun takeOut(shell: Shell, files: List<LockedFile>, from: String, to: Spot) {
    val app = shell.app
    if (to.place !== app.phone) {
        app.tell(shell.text(R.string.only_phone))
        return
    }
    var done = 0
    app.jobs.start(R.string.taking_out, { running ->
        app.locked.busy.incrementAndGet()
        // A folder that is there already is not mixed with: "Travel (2)". The same one for all files of this job.
        val made = HashMap<String, String>()
        fun folderFor(path: String): String {
            if (path.isEmpty()) return to.path
            return made.getOrPut(path) {
                val above = folderFor(path.substringBeforeLast('/', ""))
                app.phone.child(above, app.phone.freeName(above, path.substringAfterLast('/'), true)).also(app.phone::makeFolder)
            }
        }
        try {
            for (file in files) {
                running.tell(done.toFloat() / files.size, shell.text(R.string.taking_out))
                app.locked.takeOut(file, folderFor(file.folder.removePrefix(from).trim('/')))
                done++
            }
        } finally {
            app.locked.busy.decrementAndGet()
            app.locked.refresh()
        }
    }) { error -> app.tell(if (error == null || error is CancellationException) shell.count(R.plurals.taken_out, done) else shell.wordsFor(error)) }
}
