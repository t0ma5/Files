// What the pages have in common: which folder is open, what is chosen, and what can be done with it
package files.app.ui

import files.app.play.canPlayFrom
import files.app.data.SumsMade
import files.app.data.isSumFile
import files.app.data.makeSums
import files.app.data.ZipChange
import files.app.data.change
import files.app.data.planToAdd
import files.app.data.placeOf
import files.app.data.endingOf
import files.app.data.SealedPlace
import files.app.data.real
import files.app.data.Grown
import files.app.data.Change
import files.app.data.Checkup
import files.app.data.Did
import files.app.data.Thing
import files.app.data.Where
import files.app.data.checkUp
import files.app.data.hasWords
import java.util.UUID
import files.app.data.sorted
import files.app.data.isPdf
import files.app.data.canDraw
import files.app.data.LockedPlace
import android.system.OsConstants
import android.system.Os
import android.system.ErrnoException
import android.os.ParcelFileDescriptor
import files.app.data.BackupPair
import files.app.data.Different
import files.app.data.Clashing
import files.app.data.Clash
import files.app.data.Answer
import files.app.install
import files.app.comesInParts
import files.app.partsIn
import files.app.AppParts
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import files.app.FilesApp
import files.app.OpenFiles
import files.app.R
import files.app.Running
import files.app.addFolderIcon
import files.app.moveFolderIcons
import files.app.closed.ClosedPlace
import files.app.data.ArchiveKind
import files.app.data.ArchivePlace
import files.app.data.Failed
import files.app.data.Item
import files.app.data.NeedsPassword
import files.app.data.PhonePlace
import files.app.data.isInside
import files.app.data.Place
import files.app.data.SEALED_ENDING
import files.app.data.SafPlace
import files.app.data.Scan
import files.app.data.Step
import files.app.data.Transfer
import files.app.data.Trouble
import files.app.data.compress
import files.app.data.copyWithoutLocation
import files.app.data.Kind
import files.app.data.Move
import files.app.data.kindOf
import files.app.data.mayBeKnown
import files.app.data.moveOf
import files.app.data.freeName
import files.app.data.isArchive
import files.app.data.isText
import files.app.data.mimeOf
import files.app.data.partName
import files.app.data.passwordRecipient
import files.app.data.quietly
import files.app.data.recipientsIn
import files.app.data.removeAll
import files.app.data.seal
import files.app.data.splitName
import files.app.data.undo
import files.app.data.waitingName
import files.app.data.unseal
import java.io.File
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.NoSuchFileException
import kage.Identity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Another app can send without end
private const val MOST_FROM_OTHERS = 1_000_000_000L

data class Spot(val place: Place, val path: String) {
    val key get() = place.id + ":" + path
}

// What the first page shows
enum class FirstPage { FOLDERS, RECENT, FAVORITES }

// One folder page with the way back. One for each tab.
class Pane(way: List<Spot>) {
    constructor(first: Spot) : this(listOf(first))

    var trail by mutableStateOf(way)
        private set
    val here get() = trail.last()
    val isHome get() = trail.size == 1

    // Of the first page
    var part by mutableStateOf(FirstPage.FOLDERS)

    // A list of files from many folders
    val isMixed get() = isHome && part != FirstPage.FOLDERS

    // The folder that should be open, but its card or its app is not there yet. Until the user goes somewhere else.
    var missing by mutableStateOf<Where?>(null)
    var chosen by mutableStateOf<Set<String>>(emptySet())

    // Going back shows each folder at the place where it was
    private val lists = HashMap<Spot, LazyListState>()
    fun scrollOf(spot: Spot) = lists.getOrPut(spot) { LazyListState() }

    // Of "Recent" or the favorites, while they are shown
    var mixed by mutableStateOf<LazyListState?>(null)
    private val list get() = if (isMixed) mixed else scrollOf(here)

    // A tap on the title goes to the top, and the next one back to where the list was
    private var before by mutableStateOf<Triple<LazyListState, Int, Int>?>(null)
    val isAtTop get() = list?.canScrollBackward != true
    val canJump get() = !isAtTop || before?.first.let { it != null && it === list }
    fun jump() {
        val now = list ?: return
        val old = before
        if (!isAtTop) {
            before = Triple(now, now.firstVisibleItemIndex, now.firstVisibleItemScrollOffset)
            now.requestScrollToItem(0)
        } else if (old != null && old.first === now) {
            before = null
            now.requestScrollToItem(old.second, old.third)
        }
    }

    fun open(spot: Spot) {
        chosen = emptySet()
        missing = null
        if (spot != here) trail = trail + spot
    }

    fun back(): Boolean {
        chosen = emptySet()
        if (trail.size < 2) return false
        missing = null
        trail = trail.dropLast(1)
        return true
    }

    fun goTo(spot: Spot) {
        chosen = emptySet()
        missing = null
        trail = listOf(spot)
    }

    // A folder has a new name or place
    fun follow(moves: List<Move>) {
        val now = trail.map { spot -> moves.placeOf(Where(spot.place.id, spot.path)).let { if (it.place == spot.place.id) Spot(spot.place, it.path) else spot } }
        if (now != trail) trail = now
    }

    // One of the folders in the path row
    fun upTo(spot: Spot) {
        chosen = emptySet()
        missing = null
        val at = trail.indexOf(spot)
        trail = if (at >= 0) trail.take(at + 1) else trail + spot
    }
}

// A page that covers the lists
sealed interface Page {
    // words: what to look for in it at once
    class Text(val item: Item, val words: String? = null) : Page
    class Pdf(val item: Item) : Page
    class Pictures(val items: List<Item>, val at: Int) : Page
    class Play(val items: List<Item>, val at: Int) : Page
    class Details(val items: List<Item>) : Page
    class Sums(val list: Item) : Page
    class Choose(val title: Int, val action: Int, val start: Spot?, val onFiles: ((List<Item>) -> Unit)? = null, val onChoose: (Spot) -> Unit) : Page
    class NewNamesOf(val items: List<Item>) : Page
    class Compare(val first: Spot, val second: Spot) : Page
    class Backup(val from: Spot, val to: Spot) : Page
    class BringBack(val backup: Spot, val to: Spot) : Page
    class Harmed(val from: Spot, val to: Spot, val key: String) : Page
    class Words(val item: Item) : Page
    class Changed(val change: Change) : Page
    data object Changes : Page
    data object Backups : Page
    data object CleanUp : Page
    data object Space : Page
    data object Duplicates : Page
    data object Bin : Page
    data object Locked : Page

    // Asks for the password first, then goes on with locking these away
    class Unlock(val items: List<Item>) : Page
    data object Settings : Page
}

// Shows something out of the locked folder, so it goes when that is locked
val Page.isLocked get() = when (this) {
    is Page.Text -> item.place is LockedPlace
    is Page.Pdf -> item.place is LockedPlace
    is Page.Words -> item.place is LockedPlace
    is Page.Pictures -> items.any { it.place is LockedPlace }
    is Page.Play -> items.any { it.place is LockedPlace }
    else -> false
}

// A question in a box
sealed interface Ask {
    class NewFolder(val spot: Spot) : Ask
    class NewFile(val spot: Spot) : Ask
    class Rename(val item: Item) : Ask
    class Delete(val items: List<Item>) : Ask
    class DeleteLocked(val item: Item) : Ask
    class Compress(val items: List<Item>) : Ask
    class Encrypt(val items: List<Item>) : Ask
    class Decrypt(val item: Item, val problem: Int? = null) : Ask
    class ArchivePassword(val item: Item, val isWrong: Boolean, val action: Int = R.string.open, val onPassword: (String) -> Unit) : Ask
    class HideAway(val items: List<Item>) : Ask

    // isEmpty: only an empty folder can become an encrypted backup
    class NewBackup(val from: Spot, val to: Spot, val isEmpty: Boolean) : Ask

    // root: where the key files are
    class BackupPassword(val spot: Spot, val root: String, val onOpen: (Spot) -> Unit) : Ask
    class NewBackupPassword(val place: SealedPlace) : Ask
    class Sorting(val spot: Spot) : Ask
    class WhichTab(val title: Int, val tabs: List<Spot>, val onChoose: (Spot) -> Unit) : Ask
    class InstallParts(val item: Item, val file: File, val parts: AppParts) : Ask
}

// Kept by the app, not by a window
class NotDone(val failed: List<Failed>, val isMove: Boolean, val target: Place, val roots: List<Item>, val earlier: Shell.Earlier, val check: Boolean, val answer: (suspend (Clashing) -> Answer)?, val undo: (() -> Unit)?)

class Shell(val app: FilesApp, val activity: Activity, private val resources: Resources) {
    var pages by mutableStateOf<List<Page>>(emptyList())
        private set
    var ask by mutableStateOf<Ask?>(null)

    // Kept while the pages of "Used space" and "Duplicates" are open
    var scan by mutableStateOf<Scan?>(null)
    var grown by mutableStateOf<Grown?>(null)

    fun show(page: Page) {
        pages = pages + page
    }

    // This one, wherever it is
    fun close(page: Page) {
        pages = pages.filter { it !== page }
    }

    // How many pages want no pictures of the screen. See Unseen.
    var unseen = 0

    fun closePage() {
        pages = pages.dropLast(1)
        if (pages.isEmpty()) scan = null
    }

    // A folder that a page wants to show in the list below the pages
    var wanted by mutableStateOf<Spot?>(null)

    fun goTo(folder: Where) = quickly {
        val spot = spotOf(app, folder) ?: throw Trouble(R.string.folder_gone);
        { wanted = spot }
    }

    // "Phone/Documents/Travel"
    fun wayText(spot: Spot): String {
        val place = spot.place.real
        if (place is ArchivePlace) return place.child(place.title, spot.path).trimEnd('/')
        val top = if (place is SafPlace) place.title else app.storages.find { spot.path == it.path || spot.path.startsWith(it.path + "/") }?.let { it.name ?: text(R.string.phone) }.orEmpty()
        val below = if (place is SafPlace) spot.path else spot.path.removePrefix(app.phone.storageOf(spot.path).orEmpty()).trim('/')
        return if (below.isEmpty()) top else "$top/$below"
    }

    fun leaveLocked() {
        pages = pages.filterNot { it.isLocked }
        if (ask is Ask.DeleteLocked) ask = null
    }

    fun text(id: Int, vararg values: Any) = resources.getString(id, *values)
    fun count(id: Int, number: Int, vararg values: Any): String = if (values.isEmpty()) resources.getQuantityString(id, number, number) else resources.getQuantityString(id, number, *values)

    // What went wrong, in words that help
    fun wordsFor(error: Throwable): String = when (error) {
        is Trouble -> text(error.text)
        is NeedsPassword -> text(if (error.isWrong) R.string.password_wrong else R.string.archive_locked)
        is AccessDeniedException, is SecurityException -> text(R.string.not_allowed)
        is FileAlreadyExistsException -> text(R.string.name_taken)
        is NoSuchFileException, is java.io.FileNotFoundException -> text(R.string.file_gone)
        else -> if (error.message.orEmpty().contains("EFBIG") || error.message.orEmpty().contains("File too large")) text(R.string.too_large) else if (error.message.orEmpty().contains("ENOSPC") || error.message.orEmpty().contains("No space left")) text(R.string.no_space) else text(R.string.went_wrong)
    }

    // Where something is, for a list of things from many folders
    fun placeOf(item: Item): String {
        val folder = item.place.parent(item.path).orEmpty()
        val storage = app.storages.find { it.path == folder }
        return if (storage != null) storage.name ?: text(R.string.phone) else folder.substringAfterLast('/')
    }

    // Quick things: not in the line of the long jobs
    fun quickly(work: suspend () -> (() -> Unit)?) {
        app.scope.launch {
            try {
                withContext(Dispatchers.IO) { work() }?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Other apps and the fingerprint have many ways to fail
                app.tell(wordsFor(e))
            }
            app.changed()
        }
    }

    // For "Last changes". Gives back what "Undo" needs to mark it there.
    fun note(did: Did, things: List<Thing>): List<Long> = if (app.settings.writesDown && things.isNotEmpty()) listOf(app.changes.add(did, things)) else emptyList()

    private fun undoing(steps: List<Step>, notes: List<Long> = emptyList()): (() -> Unit) = {
        quickly {
            val moves = ArrayList<Move>()
            val failed = undo(steps, app.bin) { moves += it }
            if (failed == 0 && notes.isNotEmpty()) app.changes.undone(notes);
            {
                follow(moves)
                if (failed > 0) app.tell(count(R.plurals.undo_failed, failed))
            }
        }
    }

    // Copying and moving

    fun transfer(items: List<Item>, isMove: Boolean, to: Spot) {
        if (to.place is ArchivePlace) {
            addToZip(to.place, items, to.path)
            return
        }
        if (to.place is PhonePlace) app.settings.remember(to.path)
        val archive = items.firstOrNull()?.place as? ArchivePlace
        if (archive != null) {
            takeOut(archive, items.map { it.path }, archive.parent(items[0].path).orEmpty(), to)
            return
        }
        transfer(listOf(to.path to items), isMove, to.place, items, null)
    }

    // What was done before "Try again", so that "Undo" takes back all of it
    class Earlier(val steps: List<Step>, val canUndo: Boolean, val files: Int, val notes: List<Long> = emptyList())

    // groups: a folder, and what goes into it. roots: what the user chose in the beginning
    // answer: instead of asking the user, when it is clear. onGood: nothing went wrong
    private fun transfer(
        groups: List<Pair<String, List<Item>>>, isMove: Boolean, target: Place, roots: List<Item>, earlier: Earlier?,
        check: Boolean = app.settings.check, answer: (suspend (Clashing) -> Answer)? = null, onGood: () -> Unit = {},
    ) {
        var work: Transfer? = null
        var removed = false
        var toldTooLarge = false
        app.jobs.start(if (isMove) R.string.moving else R.string.copying, { running ->
            val transfer = Transfer(app.bin, isMove, answer ?: running::ask, check) {
                // At once, not after an hour. At the end they are in the list of what is not done.
                if (it.tooLarge > 0 && !toldTooLarge) {
                    toldTooLarge = true
                    app.tell(count(R.plurals.too_large_left, it.tooLarge))
                }
                running.tell(it.part, if (it.checked >= 0) text(R.string.checking_of, it.checked, it.toCheck) else text(if (isMove) R.string.moving_of else R.string.copying_of, it.files, it.allFiles))
            }
            work = transfer
            suspend fun copyGroup(transfer: Transfer, folder: String, items: List<Item>) {
                // Things may have changed since the first try. What is gone is gone.
                val now = if (earlier == null) items else items.mapNotNull { it.place.item(it.path) }
                transfer.run(now, target, folder)
                if (isMove && earlier != null) now.forEach { if (removeEmptyAbove(it, roots)) removed = true }
            }
            var broken: IOException? = null
            try {
                try {
                    for ((folder, items) in groups) copyGroup(transfer, folder, items)
                } catch (e: IOException) {
                    // Such as no space. What is copied by then is still looked at.
                    broken = e
                }
                if (check && !isMove) transfer.checkAll()
            } finally {
                withContext(NonCancellable) { transfer.close() }
            }
            broken?.let { throw it }
        }) { error ->
            work?.let { follow(it.moves) }
            tellAbout(work, error, isMove, target, roots, earlier, removed, check, answer)
            // What the drive can't hold is no reason to call a backup unfinished for ever
            if (error == null && work?.failed.orEmpty().all { (it.why as? Trouble)?.text == R.string.too_large }) onGood()
        }
    }

    // The folders that stayed only because something in them failed the first time
    // true: one is gone, so nothing can be put back into it
    private fun removeEmptyAbove(item: Item, roots: List<Item>): Boolean {
        var removed = false
        quietly {
            var folder = item.place.parent(item.path)
            while (folder != null && roots.any { it.isFolder && !it.isLink && item.place.isInside(folder, it.path) } && item.place.list(folder).isEmpty()) {
                item.place.remove(folder)
                removed = true
                folder = item.place.parent(folder)
            }
        }
        return removed
    }

    fun tryAgain(one: NotDone) = transfer(one.failed.groupBy { it.folder }.map { (folder, all) -> folder to all.map { it.item } }, one.isMove, one.target, one.roots, one.earlier, one.check, one.answer)

    // The files of one folder into folders of another, as "Compare" found them
    fun copyInto(groups: Map<String, List<Item>>, target: Place, answer: (suspend (Clashing) -> Answer)? = null) = transfer(groups.toList(), false, target, groups.values.flatten(), null, answer = answer)

    private fun tellAbout(work: Transfer?, error: Exception?, isMove: Boolean, target: Place, roots: List<Item>, earlier: Earlier?, removed: Boolean, check: Boolean, answer: (suspend (Clashing) -> Answer)?) {
        val steps = earlier?.steps.orEmpty() + work?.steps.orEmpty()
        val canUndo = !removed && work?.canUndo != false && earlier?.canUndo != false
        val notes = earlier?.notes.orEmpty() + note(if (isMove) Did.MOVED else Did.COPIED, work?.things.orEmpty())
        val undo = undoing(steps, notes).takeIf { steps.isNotEmpty() && canUndo }
        val failed: List<Failed> = work?.failed.orEmpty()
        val done = (work?.let { it.files - it.skipped } ?: 0) + (earlier?.files ?: 0)
        // A box, as a message would be gone before anybody read the names
        if (failed.isNotEmpty() && error !is CancellationException) app.notDone += NotDone(failed, isMove, target, roots, Earlier(steps, canUndo, done, notes), check, answer, undo)
        val unchecked = work?.unchecked ?: 0
        val more = if (unchecked > 0) ". " + count(R.plurals.not_checked, unchecked) else ""
        when {
            error is CancellationException -> app.tell(count(if (isMove) R.plurals.stopped_moved else R.plurals.stopped_copied, done) + more, undo)
            error != null -> app.tell(wordsFor(error), undo)
            failed.isNotEmpty() -> Unit
            else -> app.tell(count(if (isMove) R.plurals.moved else R.plurals.copied, done), undo)
        }
    }

    // Backups

    // Asks for the password if it is an encrypted one that this phone doesn't know. seal: what is remembered about it, empty for a normal one.
    // null: nothing. Only then the key files decide. A normal backup can hold a copy of an encrypted one, with its key files, and stays normal.
    private fun withKey(spot: Spot, seal: String?, then: (Spot) -> Unit) = quickly {
        val root = if (seal?.isEmpty() == true) null else app.seals.rootOf(spot.place, spot.path)
        val place = when {
            root != null -> app.seals.known(spot.place, root)
            seal.isNullOrEmpty() -> spot.place
            // The folder was emptied. The key files are written again.
            else -> SealedPlace(spot.place, spot.path, app.seals.find(seal) ?: throw Trouble(R.string.backup_key_gone))
        }
        val next: () -> Unit = { if (place != null) then(Spot(place, spot.path)) else ask = Ask.BackupPassword(spot, root!!, then) }
        next
    }

    // Or the backup would back up itself
    private fun isAround(one: Spot, other: Spot): Boolean {
        val place = one.place.real
        return place === other.place.real && (place.isInside(one.path, other.path) || place.isInside(other.path, one.path))
    }

    // isNew: asks how it should be made
    fun openBackup(from: Spot, to: Spot, isNew: Boolean = false) {
        when {
            !canBackUp(from) || !canBackUp(to) -> app.tell(text(R.string.no_backup_there))
            isAround(from, to) -> app.tell(text(R.string.backup_inside))
            else -> quickly {
                val known = app.settings.backups.find { it.from == whereOf(from) && it.to == whereOf(to) }
                val asks = isNew && known == null && app.seals.rootOf(to.place, to.path) == null
                val isEmpty = asks && to.place.list(to.path).isEmpty()
                val next: () -> Unit = { if (asks) ask = Ask.NewBackup(from, to, isEmpty) else withKey(to, known?.seal) { show(Page.Backup(from, it)) } }
                next
            }
        }
    }

    // onGood: what is remembered when nothing went wrong. isRepair: says nothing about how the user wants it the next time
    fun backUp(from: Spot, to: Spot, todo: List<Different>, check: Boolean, isRepair: Boolean = false, onGood: (BackupPair) -> BackupPair = { it }) {
        fun known() = app.settings.backups.find { it.from == whereOf(from) && it.to == whereOf(to) }
        val seal = sealOf(to)
        if (!isRepair) app.settings.saveBackup(known()?.copy(check = check, seal = seal) ?: BackupPair(whereOf(from), whereOf(to), 0, check, seal = seal))
        val seen = todo.mapNotNull { it.second }.associateBy { it.path }
        val groups = todo.mapNotNull { one -> one.first?.let { (if (one.folder.isEmpty()) to.path else to.place.child(to.path, one.folder)) to it } }.groupBy({ it.first }, { it.second })
        // Only what was shown is replaced. If it changed since, it stays, and the page shows it again.
        val answer: suspend (Clashing) -> Answer = { clash ->
            val old = seen[clash.old.path]
            Answer(if (old != null && old.size == clash.old.size && old.changed == clash.old.changed) Clash.REPLACE else Clash.SKIP, false)
        }
        transfer(groups.toList(), false, to.place, groups.values.flatten(), null, check, answer) { known()?.let { app.settings.saveBackup(onGood(it)) } }
    }

    // Reads the whole backup and compares it with what it was the last time. Changes nothing in it.
    fun checkForDamage(from: Spot, to: Spot, known: BackupPair) {
        val began = System.currentTimeMillis()
        val pair = known.copy(book = known.book.ifEmpty { UUID.randomUUID().toString() }, round = known.openRound(began).takeIf { it > 0 } ?: began)
        app.settings.saveBackup(pair)
        var found: Checkup? = null
        app.jobs.start(R.string.checking_backup, { running ->
            val file = app.bookOf(pair)
            val book = file.read().toMutableMap()
            try {
                // The key files can be damaged like any other file
                (to.place as? SealedPlace)?.keepKey(now = true)
                found = checkUp(from.place, from.path, to.place, to.path, book, pair.round, pair.checked == 0L, { file.write(book) }) { done, all, part -> running.tell(part, text(R.string.checking_of, done, all)) }
            } finally {
                withContext(NonCancellable) { file.write(book) }
            }
        }) { error ->
            val result = found
            if (error != null || result == null) {
                app.tell(if (error is CancellationException) text(R.string.check_stopped) else wordsFor(error ?: IOException()))
            } else {
                // The folder may have a new name by now
                app.settings.backups.find { it.book == pair.book }?.let {
                    app.settings.saveBackup(it.copy(checked = result.time, round = 0))
                    app.checkups += it.key to result
                }
                val since = if (result.changed > 0) " " + count(R.plurals.changed_since, result.changed) else ""
                app.tell(
                    when {
                        result.harmed.isNotEmpty() -> count(R.plurals.harmed, result.harmed.size)
                        result.good + result.changed == 0 -> count(R.plurals.remembered, result.new)
                        else -> count(R.plurals.as_they_were, result.good) + since
                    },
                )
            }
        }
    }

    // From the first page. If one of the two is not there, the list says so.
    fun openBackupOf(pair: BackupPair) = quickly {
        val from = spotOf(app, pair.from)
        val to = spotOf(app, pair.to);
        { if (from != null && to != null) withKey(to, pair.seal) { show(Page.Backup(from, it)) } else show(Page.Backups) }
    }

    fun openBringBack(backup: Spot, to: Spot, seal: String? = null) {
        when {
            !canBackUp(backup) || !canBackUp(to) -> app.tell(text(R.string.no_backup_there))
            isAround(backup, to) -> app.tell(text(R.string.backup_inside))
            backup.place is SealedPlace -> show(Page.BringBack(backup, to))
            else -> withKey(backup, seal) { show(Page.BringBack(it, to)) }
        }
    }

    // Nothing is replaced, also not what came there meanwhile or has the same name in small letters
    fun bringBack(missing: List<Different>, to: Spot) = quickly {
        if (to.place is PhonePlace && !File(to.path).isDirectory && !File(to.path).mkdirs()) throw Trouble(R.string.folder_gone);
        { copyInto(missing.groupBy({ if (it.folder.isEmpty()) to.path else to.place.child(to.path, it.folder) }, { it.second }).mapValues { (_, all) -> all.filterNotNull() }, to.place) { Answer(Clash.SKIP, false) } }
    }

    fun chooseAndTransfer(items: List<Item>, isMove: Boolean, onDone: () -> Unit) {
        val from = items.first().let { Spot(it.place, it.place.parent(it.path).orEmpty()) }.takeIf { it.place !is ArchivePlace }
        show(Page.Choose(if (isMove) R.string.move_to else R.string.copy_to, if (isMove) R.string.move_here else R.string.copy_here, from) { to ->
            closePage()
            transfer(items, isMove, to)
            onDone()
        })
    }

    // Deleting

    fun delete(items: List<Item>, onDone: () -> Unit = {}) {
        val archive = items.firstOrNull()?.place as? ArchivePlace
        if (archive != null) {
            onDone()
            changeZip(archive, { count(R.plurals.deleted_from, items.size, items.size, archive.title) }) { ZipChange(remove = items.mapTo(HashSet()) { it.path }) }
            return
        }
        if (items.all { it.place.hasBin(it.path) }) {
            onDone()
            quickly {
                val steps = ArrayList<Step>()
                var error: Exception? = null
                for (item in items) {
                    try {
                        steps += Step.Deleted(app.bin.put(item))
                    } catch (e: IOException) {
                        error = e
                    } catch (e: SecurityException) {
                        error = e
                    }
                }
                val notes = note(Did.DELETED, steps.mapNotNull { step -> (step as? Step.Deleted)?.let { Thing(Where(app.phone.id, it.thing.from), null) } });
                {
                    val why = error
                    if (steps.isNotEmpty()) {
                        val done = count(R.plurals.in_bin, steps.size)
                        app.tell(if (why == null) done else done + ". " + wordsFor(why), undoing(steps, notes))
                    } else if (why != null) {
                        app.tell(wordsFor(why))
                    }
                }
            }
        } else {
            onDone()
            ask = Ask.Delete(items)
        }
    }

    fun deleteForGood(items: List<Item>) {
        var done = 0
        val gone = ArrayList<Thing>()
        app.jobs.start(R.string.deleting, { running ->
            var failed: IOException? = null
            for (item in items) {
                try {
                    val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                    item.place.removeAll(item) { if (job?.isActive == false) throw CancellationException() }
                    done++
                    gone += Thing(Where(item.place.id, item.path), null)
                    running.tell(done.toFloat() / items.size, text(R.string.deleting_of, done, items.size))
                } catch (e: IOException) {
                    failed = e
                }
            }
            failed?.let { throw it }
        }) { error ->
            note(Did.GONE, gone)
            app.tell(withCount(error, count(R.plurals.deleted, done), done))
        }
    }

    // Names

    fun make(spot: Spot, name: String, isFolder: Boolean) {
        val path = spot.place.child(spot.path, name)
        val archive = spot.place as? ArchivePlace
        if (archive == null) makeThere(spot, path, isFolder)
        else changeZip(archive, { count(R.plurals.added_to, 1, 1, archive.title) }) {
            if (archive.item(path) != null) throw Trouble(R.string.name_taken)
            ZipChange(add = mapOf(path to null))
        }
    }

    private fun makeThere(spot: Spot, path: String, isFolder: Boolean) = quickly {
        if (spot.place.item(path) != null) throw Trouble(R.string.name_taken)
        if (isFolder) spot.place.makeFolder(path) else spot.place.write(path).close()
        null
    }

    fun rename(item: Item, name: String) {
        val archive = item.place as? ArchivePlace
        if (archive == null) renameThere(item, name)
        else changeZip(archive, { text(R.string.renamed) }, {
            // Another tab may be in this folder
            onMoved(listOf(Move(Where(archive.id, item.path), Where(archive.id, archive.child(archive.parent(item.path).orEmpty(), name)))))
        }) { ZipChange(rename = item.path to name) }
    }

    private fun renameThere(item: Item, name: String) = quickly {
        val to = item.place.child(item.place.parent(item.path).orEmpty(), name)
        item.place.rename(item.path, to);
        {
            val step = Step.Moved(item.place, item.path, to, mayBeKnown(item))
            if (step.isKnown) follow(listOf(moveOf(step)))
            app.tell(text(R.string.renamed), undoing(listOf(step), note(Did.RENAMED, listOf(Thing(Where(item.place.id, item.path), Where(item.place.id, to))))))
        }
    }

    // The tabs, while they are there
    var onMoved: (List<Move>) -> Unit = {}

    // Stars, sortings, backups, pages of PDFs and icons belong to a folder or a file, not to its old name
    private fun follow(moves: List<Move>) {
        if (moves.isEmpty()) return
        onMoved(moves)
        app.settings.follow(moves)
        app.scope.launch(Dispatchers.IO) { quietly { moveFolderIcons(app, moves) }
            app.space.follow(moves)
        }
    }

    // Through names nobody has, so that two can change places
    fun renameAll(items: List<Item>, names: List<String>) = quickly {
        val steps = ArrayList<Step>()
        val changing = items.zip(names).filter { (item, name) -> item.name != name }
        try {
            val between = changing.map { (item, name) ->
                val folder = item.place.parent(item.path).orEmpty()
                val first = item.place.child(folder, waitingName(item.name))
                item.place.rename(item.path, first)
                steps += Step.Moved(item.place, item.path, first, mayBeKnown(item))
                Triple(item, first, item.place.child(folder, name))
            }
            for ((item, first, to) in between) {
                item.place.rename(first, to)
                steps += Step.Moved(item.place, first, to, mayBeKnown(item))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Also when another app takes back its permission: no file may keep the name in between
            val failed = undo(steps, app.bin)
            withContext(Dispatchers.Main) { if (failed > 0) app.tell(count(R.plurals.undo_failed, failed)) else app.tell(wordsFor(e)) }
            return@quickly null
        };
        {
            follow(steps.filterIsInstance<Step.Moved>().filter { it.isKnown }.map(::moveOf))
            val notes = note(Did.RENAMED, changing.map { (item, name) -> Thing(Where(item.place.id, item.path), Where(item.place.id, item.place.child(item.place.parent(item.path).orEmpty(), name))) })
            app.tell(count(R.plurals.renamed_many, changing.size), undoing(steps, notes))
        }
    }

    fun favorite(items: List<Item>) {
        app.settings.stars += items.map { it.path }
    }

    fun noFavorite(paths: Set<String>) {
        val gone = app.settings.stars intersect paths
        app.settings.stars -= gone
        app.tell(text(R.string.favorite_removed)) {
            app.scope.launch(Dispatchers.IO) {
                // It may have been renamed or locked away meanwhile
                val there = gone.filter { app.phone.storageOf(it) == null || File(it).exists() }
                withContext(Dispatchers.Main) { app.settings.stars += there }
            }
        }
    }

    // Archives

    // Archives that are not simply on the phone are copied first
    private suspend fun onPhone(item: Item): File {
        if (item.place is PhonePlace) return File(item.path)
        val folder = File(app.cacheDir, "archives").apply { mkdirs() }
        val copy = File(folder, item.key.hashCode().toUInt().toString(16) + "-" + item.name.takeLast(80))
        if (copy.length() == item.size && item.size > 0 && copy.lastModified() >= item.changed) return copy
        // Newer ones may still be open
        folder.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L) it.delete() }
        copyOut(item, copy)
        return copy
    }

    // Can be cancelled, and doesn't believe the size that an archive tells
    private suspend fun copyOut(item: Item, to: File, most: Long = Long.MAX_VALUE) {
        var isWhole = false
        try {
            var size = 0L
            val buffer = ByteArray(256 * 1024)
            item.place.read(item.path).use { input ->
                to.outputStream().use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val length = input.read(buffer)
                        if (length < 0) break
                        size += length
                        if (item.place is ArchivePlace && item.size in 0 until size) throw Trouble(R.string.archive_broken)
                        if (size > most) throw Trouble(R.string.cant_show)
                        if (size > 10_000_000 && to.usableSpace < 100_000_000) throw Trouble(R.string.no_space)
                        output.write(buffer, 0, length)
                    }
                }
            }
            isWhole = true
        } finally {
            if (!isWhole) to.delete()
        }
    }

    // What was done until something went wrong
    private fun withCount(error: Throwable?, words: String, done: Int) = if (error == null || error is CancellationException) words else if (done == 0) wordsFor(error) else words + ". " + wordsFor(error)

    fun openArchive(item: Item, password: String? = null, onOpen: (Spot) -> Unit) {
        var place: ArchivePlace? = null
        app.jobs.start(R.string.opening, {
            place = ArchivePlace(onPhone(item), item.name, password).also { it.open() }
        }, isShort = true) { error ->
            val opened = place
            when {
                error is NeedsPassword -> ask = Ask.ArchivePassword(item, error.isWrong) { openArchive(item, it, onOpen) }
                error is CancellationException -> Unit
                error != null -> app.tell(wordsFor(error))
                opened != null -> {
                    onOpen(Spot(opened, ""))
                    if (opened.leftOut > 0) app.tell(count(R.plurals.left_out, opened.leftOut))
                }
            }
        }
    }

    // Into a hidden folder first, then moved: so names that are taken are asked about as everywhere else
    private suspend fun extract(running: Running, archive: ArchivePlace, paths: List<String>, from: String, to: Spot, inNewFolder: Boolean): List<Failed> {
        val base = if (to.place is PhonePlace) to.path else app.main
        val between = app.phone.child(base, partName())
        app.phone.makeFolder(between)
        try {
            archive.extract(paths, from, app.phone, between) { running.tell(0f, text(R.string.extracting_file, it)) }
            val items = app.phone.list(between)
            val transfer = Transfer(app.bin, isMove = true, running::ask) { running.tell(it.part, text(R.string.extracting)) }
            val folder = if (inNewFolder) {
                val name = to.place.freeName(to.path, splitName(archive.title).first, true)
                to.place.child(to.path, name).also(to.place::makeFolder)
            } else {
                to.path
            }
            transfer.run(items, to.place, folder)
            return transfer.failed
        } finally {
            app.phone.item(between)?.let { quietly { app.phone.removeAll(it) } }
        }
    }

    fun takeOut(archive: ArchivePlace, paths: List<String>, from: String, to: Spot, inNewFolder: Boolean = false) {
        var failed = emptyList<Failed>()
        app.jobs.start(R.string.extracting, { running -> failed = extract(running, archive, paths, from, to, inNewFolder) }) { error ->
            when {
                error is NeedsPassword -> ask = Ask.ArchivePassword(Item(app.phone, archive.file.path, archive.title, false, -1, -1), error.isWrong) {
                    archive.password = it
                    takeOut(archive, paths, from, to, inNewFolder)
                }
                error is CancellationException -> app.tell(text(R.string.stopped))
                error != null -> app.tell(wordsFor(error))
                failed.isNotEmpty() -> app.tell(text(R.string.one_left, failed[0].item.name, wordsFor(failed[0].why)))
                else -> app.tell(text(R.string.extracted))
            }
        }
    }

    // Each into a folder of its own. One that fails doesn't stop the others.
    fun extractAll(items: List<Item>, to: Spot) {
        var done = 0
        var leftOut = 0
        val failed = ArrayList<Pair<String, Exception>>()
        if (to.place is PhonePlace) app.settings.remember(to.path)
        app.jobs.start(R.string.extracting, { running ->
            // Archives from one place often have one password
            var password: String? = null
            for (item in items) {
                currentCoroutineContext().ensureActive()
                try {
                    var isNew = false
                    while (true) {
                        try {
                            val archive = ArchivePlace(onPhone(item), item.name, password)
                            archive.open()
                            val left = extract(running, archive, archive.list("").map { it.path }, "", to, inNewFolder = true)
                            if (left.isEmpty()) done++ else failed += item.name to left[0].why
                            leftOut += archive.leftOut
                            break
                        } catch (e: NeedsPassword) {
                            // The password of another archive was only a guess, so it isn't called wrong
                            password = running.askPassword(item.name, e.isWrong && isNew) ?: throw NeedsPassword(false)
                            isNew = true
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    failed += item.name to e
                } catch (e: SecurityException) {
                    failed += item.name to e
                }
            }
        }) { error ->
            // Links and names that lead elsewhere
            val more = if (leftOut > 0) ". " + count(R.plurals.not_extracted, leftOut) else ""
            when {
                error is CancellationException -> app.tell(text(R.string.stopped))
                error != null -> app.tell(wordsFor(error))
                failed.size == 1 && done == 0 -> app.tell(text(R.string.one_left, failed[0].first, wordsFor(failed[0].second)))
                failed.isNotEmpty() -> app.tell(text(R.string.some_failed, done, failed.size, failed[0].first + ": " + wordsFor(failed[0].second)) + more)
                items.size == 1 -> app.tell(text(R.string.extracted) + more)
                else -> app.tell(count(R.plurals.archives_extracted, done) + more)
            }
        }
    }

    // Only simple ZIP files that are on the phone. Copies of those from other apps would be changed for nothing.
    fun canChange(place: Place) = place is ArchivePlace && endingOf(place.file.name) in setOf("zip", "cbz") && app.phone.hasBin(place.file.path)

    // done: what is said when it went well, with the number of things that came in
    private fun changeZip(archive: ArchivePlace, done: (Int) -> String, onDone: () -> Unit = {}, plan: suspend (Running) -> ZipChange) {
        var steps = emptyList<Step>()
        var added = 0
        app.jobs.start(R.string.changing_zip, { running ->
            archive.renew()
            val change = plan(running)
            added = change.added
            if (!change.isNothing) steps = archive.change(change, app.phone, app.bin) { running.tell(it, text(R.string.changing_zip)) }
        }) { error ->
            when {
                // Also when "Cancel" came just too late
                steps.isNotEmpty() -> {
                    onDone()
                    app.tell(done(added), undoing(steps))
                }
                error is NeedsPassword -> {
                    archive.password = null
                    ask = Ask.ArchivePassword(Item(app.phone, archive.file.path, archive.title, false, -1, -1), error.isWrong, R.string.go_on) {
                        archive.password = it
                        changeZip(archive, done, onDone, plan)
                    }
                }
                error is CancellationException -> app.tell(text(R.string.stopped))
                error != null -> app.tell(wordsFor(error))
            }
        }
    }

    fun addToZip(archive: ArchivePlace, items: List<Item>, folder: String) = changeZip(archive, { count(R.plurals.added_to, it, it, archive.title) }) { running ->
        // Before any question about names
        archive.checkPassword()
        archive.planToAdd(items, folder, running::ask)
    }

    fun chooseForZip(archive: ArchivePlace, folder: String) = show(
        Page.Choose(R.string.add_files, R.string.add_files, app.phone.parent(archive.file.path)?.let { Spot(app.phone, it) }, onFiles = { items ->
            closePage()
            addToZip(archive, items, folder)
        }) { },
    )

    fun pack(items: List<Item>, name: String, kind: ArchiveKind, password: String?) {
        val folder = items.first().let { it.place.parent(it.path).orEmpty() }
        // Archives are written on the phone, so from elsewhere they go to its main folder
        val to = if (items.first().place is PhonePlace) folder else app.main
        var made = ""
        app.jobs.start(R.string.compressing, { running ->
            made = compress(items, kind, password, app.phone, to, name + kind.ending) { running.tell(0f, text(R.string.compressing_file, it)) }
        }) { error ->
            app.tell(if (error == null) text(R.string.compressed, made.substringAfterLast('/')) else if (error is CancellationException) text(R.string.stopped) else wordsFor(error))
        }
    }

    fun makeSumFile(items: List<Item>) {
        var made: SumsMade? = null
        // Written into the folder, so its name says where to look
        val inside = items.singleOrNull()?.takeIf { it.isFolder }?.let { it.name + "/" }.orEmpty()
        app.jobs.start(R.string.reading, { running ->
            made = makeSums(items) { done, all, part -> running.tell(part, text(R.string.reading_of, done, all)) }
        }) { error ->
            val new = made
            when {
                // Also when "Cancel" came just too late
                new != null -> app.tell(count(R.plurals.sums_made, new.files, new.files, inside + new.path.substringAfterLast('/')), undoing(listOf(Step.Made(items.first().place, new.path))))
                error is CancellationException -> app.tell(text(R.string.stopped))
                error != null -> app.tell(wordsFor(error))
            }
        }
    }

    // age

    // key: "age1..." of somebody, otherwise a password
    fun encrypt(items: List<Item>, secret: String, isKey: Boolean, deleteOriginal: Boolean) {
        val recipients = if (isKey) recipientsIn(secret) ?: return else passwordRecipient(secret)
        val steps = ArrayList<Step>()
        app.jobs.start(R.string.encrypting, { running ->
            items.forEachIndexed { i, item ->
                running.tell(i.toFloat() / items.size, text(R.string.encrypting_of, i + 1, items.size))
                steps += Step.Made(item.place, seal(item, recipients))
                if (deleteOriginal) steps += Step.Deleted(app.bin.put(item))
            }
        }) { error -> tellSealed(error, steps, count(R.plurals.encrypted, items.size)) }
    }

    private fun tellSealed(error: Exception?, steps: List<Step>, done: String) {
        app.tell(if (error == null) done else if (error is CancellationException) text(R.string.stopped) else wordsFor(error), undoing(steps).takeIf { steps.isNotEmpty() })
    }

    fun decrypt(item: Item, identities: List<Identity>) {
        val steps = ArrayList<Step>()
        app.jobs.start(R.string.decrypting, {
            steps += Step.Made(item.place, unseal(item, identities))
        }) { error ->
            if (error is Trouble && error.text == R.string.wrong_key) ask = Ask.Decrypt(item, R.string.wrong_key) else tellSealed(error, steps, text(R.string.decrypted))
        }
    }

    // The locked folder

    fun askToHide(items: List<Item>) {
        if (app.locked.isOpen) ask = Ask.HideAway(items) else show(Page.Unlock(items))
    }

    fun hideAway(items: List<Item>) {
        // Closed while the question was on the screen
        if (!app.locked.isOpen) return askToHide(items)
        var done = 0
        // Already now: it may have to wait for other work, and the folder can close meanwhile
        app.locked.beginMoving()
        app.jobs.start(R.string.locking, { running ->
            suspend fun add(item: Item, folder: String) {
                if (item.isLink) throw Trouble(R.string.no_links)
                if (item.isFolder) {
                    for (one in item.place.list(item.path)) add(one, if (folder.isEmpty()) item.name else folder + "/" + item.name)
                    // Something may have been added meanwhile
                    if (item.place.list(item.path).isEmpty()) quietly { item.place.remove(item.path) }
                    if (item.place is PhonePlace && !File(item.path).exists()) withContext(Dispatchers.Main) { app.settings.dropFavorites(setOf(item.path)) }
                    return
                }
                running.tell(0f, text(R.string.locking_file, done + 1))
                app.locked.add(item, folder)
                val now = item.place.item(item.path)
                if (now != null && (now.size != item.size || now.changed != item.changed)) throw Trouble(R.string.changed_meanwhile)
                item.place.remove(item.path)
                done++
                // Its name must not stay anywhere else, also if the rest of its folder can't be locked away
                withContext(NonCancellable + Dispatchers.Main) {
                    app.settings.forgetPages(item.key)
                    if (item.place is PhonePlace) app.settings.dropFavorites(setOf(item.path))
                }
            }
            // Before anything is touched
            if (items.any(app.locked::holds)) throw Trouble(R.string.locked_itself)
            try {
                for (item in items) {
                    try {
                        add(item, "")
                    } finally {
                        withContext(NonCancellable) { app.forgetNames(item.path) }
                    }
                }
            } finally {
                app.locked.refresh()
            }
        }) { error ->
            app.locked.endMoving()
            app.tell(withCount(error, count(R.plurals.locked_away, done), done))
        }
    }

    fun deleteLocked(item: Item) = quickly {
        if (!app.locked.isOpen) return@quickly null
        val file = app.locked.files.find { it.id == item.path } ?: throw Trouble(R.string.file_gone)
        try {
            app.locked.remove(file)
        } finally {
            app.locked.refresh()
        }
        { app.tell(count(R.plurals.deleted, 1)) }
    }

    // Files that another app gave. Their originals stay there.
    fun lockGiven(items: List<Item>) {
        var done = 0
        app.locked.beginMoving()
        app.jobs.start(R.string.locking, { running ->
            try {
                for (item in items) {
                    running.tell(done.toFloat() / items.size, text(R.string.locking_file, done + 1))
                    app.locked.add(item)
                    done++
                }
            } finally {
                app.locked.refresh()
            }
        }) { error ->
            app.locked.endMoving()
            app.tell(withCount(error, count(R.plurals.locked_away, done), done))
        }
    }

    // Apps in several parts

    private fun readParts(item: Item) {
        var found: Ask.InstallParts? = null
        app.jobs.start(R.string.opening, {
            val file = onPhone(item)
            found = Ask.InstallParts(item, file, partsIn(file))
        }, isShort = true) { error -> if (error == null) ask = found else if (error !is CancellationException) app.tell(wordsFor(error)) }
    }

    fun installParts(wanted: Ask.InstallParts) {
        if (!app.packageManager.canRequestPackageInstalls()) {
            app.tell(text(R.string.install_allow))
            start(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", app.packageName, null)))
            return
        }
        app.jobs.start(R.string.installing, { running -> install(app, wanted.file, wanted.parts) { running.tell(it, text(R.string.installing)) } }) { error ->
            if (error != null && error !is CancellationException) app.tell(wordsFor(error))
        }
    }

    // Opening and sharing

    // beside: what the list shows, to go on from one picture or film to the next
    fun open(item: Item, pane: Pane?, words: String? = null, beside: List<Item> = emptyList()) {
        when {
            item.isFolder -> pane?.open(Spot(item.place, item.path))
            item.name.endsWith(SEALED_ENDING, ignoreCase = true) && item.place !is ArchivePlace -> ask = Ask.Decrypt(item)
            isArchive(item.name) && item.place !is ArchivePlace && pane != null -> openArchive(item, onOpen = pane::open)
            // With words to look for, somebody wants to read it
            isSumFile(item.name) && item.place !is ArchivePlace && words == null -> show(Page.Sums(item))
            isText(item.name) -> showInside(item, Page.Text(item, words))
            isPdf(item.name) -> showInside(item, Page.Pdf(item))
            canDraw(item.name) && item.place is ArchivePlace -> {
                val folder = item.place.parent(item.path).orEmpty()
                val all = sorted(item.place.list(folder).filter { !it.isFolder && canDraw(it.name) && (app.settings.hidden || !it.name.startsWith(".") || it.path == item.path) }, app.settings.sorting, false)
                showInside(item, Page.Pictures(all, all.indexOfFirst { it.path == item.path }.coerceAtLeast(0)))
            }
            opensHere(item) -> openHere(item, beside)
            comesInParts(item.name) -> readParts(item)
            hasWords(item.name) && item.place is ArchivePlace -> showInside(item, Page.Words(item))
            // An office app shows more than the text. Without one, the text is better than nothing.
            else -> openWith(item, onNone = if (hasWords(item.name)) ({ show(Page.Words(item)) }) else null)
        }
    }

    private fun showInside(item: Item, page: Page) {
        val archive = item.place as? ArchivePlace
        if (archive != null && archive.isSealed(item.path)) {
            app.tell(text(R.string.archive_encrypted))
        } else if (archive != null && archive.hasEncrypted && archive.password == null) {
            ask = Ask.ArchivePassword(item, false) {
                archive.password = it
                show(page)
            }
        } else {
            show(page)
        }
    }

    // beside: what the locked folder shows around it
    fun openLocked(item: Item, beside: List<Item>) = when {
        isText(item.name) -> show(Page.Text(item))
        isPdf(item.name) -> show(Page.Pdf(item))
        hasWords(item.name) -> show(Page.Words(item))
        canDraw(item.name) -> beside.filter { canDraw(it.name) }.let { all -> show(Page.Pictures(all, all.indexOf(item).coerceAtLeast(0))) }
        kindOf(item.name) == Kind.VIDEO || kindOf(item.name) == Kind.MUSIC -> beside.filter { kindOf(it.name) == kindOf(item.name) }.let { all -> show(Page.Play(all, all.indexOf(item).coerceAtLeast(0))) }
        else -> openWith(item)
    }

    // Pictures and films, with a tap. A ".ts" is mostly a program and no film.
    private fun opensHere(item: Item) = canDraw(item.name) || kindOf(item.name) == Kind.VIDEO && endingOf(item.name) != "ts" && canPlayFrom(item.place)

    // What normally opens in another app, but can be seen here too
    fun canOpenHere(item: Item) = !item.isFolder && item.place !is ArchivePlace && !opensHere(item) &&
        (hasWords(item.name) || (kindOf(item.name) == Kind.VIDEO || kindOf(item.name) == Kind.MUSIC) && canPlayFrom(item.place))

    // beside: what is shown around it, to go on to
    fun openHere(item: Item, beside: List<Item>) {
        fun among(alike: (Item) -> Boolean, page: (List<Item>, Int) -> Page) {
            val all = beside.filter { !it.isFolder && alike(it) }.ifEmpty { listOf(item) }
            show(page(all, all.indexOfFirst { it.key == item.key }.coerceAtLeast(0)))
        }
        when {
            hasWords(item.name) -> show(Page.Words(item))
            canDraw(item.name) -> among({ canDraw(it.name) }, Page::Pictures)
            else -> among({ kindOf(it.name) == kindOf(item.name) && canPlayFrom(it.place) }, Page::Play)
        }
    }

    fun openAsText(item: Item) = showInside(item, if (hasWords(item.name)) Page.Words(item) else Page.Text(item))

    // For the process that draws. It can only read from the one file that it gets, and must be able to jump in it.
    // Closed here in any case, also when the page is left at the wrong moment.
    suspend fun <T> reading(item: Item, block: suspend (ParcelFileDescriptor) -> T): T = withContext(Dispatchers.IO) {
        val file = openToDraw(item)
        try {
            block(file)
        } finally {
            quietly { file.close() }
        }
    }

    private suspend fun openToDraw(item: Item): ParcelFileDescriptor {
        return try {
            when (val place = item.place) {
                is PhonePlace -> ParcelFileDescriptor.open(File(item.path), ParcelFileDescriptor.MODE_READ_ONLY)
                is LockedPlace -> OpenFiles.openLocked(app, item.path, isOurs = true)
                is ClosedPlace -> place.open(item.path)
                is SafPlace -> withJumps(app.contentResolver.openFileDescriptor(place.uriOf(item.path), "r")) ?: copied(item)
                is GivenPlace -> withJumps(place.open(item.path)) ?: copied(item)
                else -> copied(item)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            throw e
        } catch (e: RuntimeException) {
            // Other apps have many ways to fail
            throw IOException(e)
        }
    }

    // null: it comes through a pipe
    private fun withJumps(file: ParcelFileDescriptor?): ParcelFileDescriptor? = try {
        file?.also { Os.lseek(it.fileDescriptor, 0, OsConstants.SEEK_SET) }
    } catch (_: ErrnoException) {
        quietly { file?.close() }
        null
    }

    // Has no name any more when this returns, so it is gone as soon as nobody reads it
    private suspend fun copied(item: Item): ParcelFileDescriptor {
        val most = if (item.place is ArchivePlace) Long.MAX_VALUE else MOST_FROM_OTHERS
        val copy = File.createTempFile("page", null, File(app.cacheDir, "drawn").apply { mkdirs() })
        try {
            copyOut(item, copy, most)
            return ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally {
            copy.delete()
        }
    }

    // Files in an archive are copied to the cache for this, one at a time
    private suspend fun addressOf(item: Item): Uri = when (val place = item.place) {
        is PhonePlace -> FileProvider.getUriForFile(app, app.packageName + ".files", File(item.path))
        is SafPlace -> place.uriOf(item.path)
        is ClosedPlace -> OpenFiles.offer(app, OpenFiles.ClosedSource(item.path, item.name, item.size))
        is LockedPlace -> OpenFiles.offer(app, OpenFiles.LockedSource(item.path, item.name, item.size))
        else -> copyFor(item) { copyOut(item, it) }
    }

    // One folder for each, so two files with one name don't meet. The app empties it when it starts.
    private inline fun copyFor(item: Item, write: (File) -> Unit): Uri {
        val folder = File(app.externalCacheDir ?: throw IOException("No cache"), "opened/${System.nanoTime()}")
        if (!folder.mkdirs()) throw IOException("No cache")
        val copy = File(folder, item.name)
        var isWhole = false
        try {
            write(copy)
            isWhole = true
        } finally {
            if (!isWhole) folder.deleteRecursively()
        }
        return FileProvider.getUriForFile(app, app.packageName + ".files", copy)
    }

    private fun addressWithoutLocation(item: Item): Uri = try {
        copyFor(item) { copyWithoutLocation(item, it) }
    } catch (e: Trouble) {
        throw if (e.text == R.string.location_stays) LocationStays(item.name) else e
    }

    private class LocationStays(val name: String) : IOException("Location stays")

    // onNone: no app can open it
    fun openWith(item: Item, choose: Boolean = false, onNone: (() -> Unit)? = null) {
        app.jobs.start(R.string.opening, {
            val uri = addressOf(item)
            withContext(Dispatchers.Main) { view(uri, mimeOf(item.name), choose, item.place is PhonePlace || item.place is SafPlace, onNone) }
        }, isShort = true) { error ->
            val archive = item.place as? ArchivePlace
            when {
                error == null || error is CancellationException -> Unit
                // Many archives show their names to everyone, but not what is in the files
                error is NeedsPassword && archive != null -> ask = Ask.ArchivePassword(item, error.isWrong) {
                    archive.password = it
                    openWith(item, choose)
                }
                else -> app.tell(wordsFor(error))
            }
        }
    }

    fun view(uri: Uri, type: String, choose: Boolean, canWrite: Boolean, onNone: (() -> Unit)? = null) {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (canWrite) intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        start(if (choose) Intent.createChooser(intent, null) else intent, onNone)
    }

    // withoutLocation: only photos. Either all of them can do it, or nothing is shared.
    fun share(items: List<Item>, withoutLocation: Boolean = false) {
        val files = items.filter { !it.isFolder }
        if (files.isEmpty()) {
            app.tell(text(R.string.no_folders_shared))
            return
        }
        app.jobs.start(R.string.opening, {
            val uris = ArrayList(files.map {
                currentCoroutineContext().ensureActive()
                if (withoutLocation) addressWithoutLocation(it) else addressOf(it)
            })
            withContext(Dispatchers.Main) {
                val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                intent.type = mimeOf(files.map { it.name })
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // The permission to read goes with this one
                intent.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
                start(Intent.createChooser(intent, null))
            }
        }, isShort = true) { error -> if (error != null && error !is CancellationException) app.tell(if (error is LocationStays) text(R.string.location_left, error.name) else wordsFor(error)) }
    }

    fun start(intent: Intent, onNone: (() -> Unit)? = null) {
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            if (onNone != null) onNone() else app.tell(if (intent.data?.scheme == "https") text(R.string.no_browser, intent.data.toString()) else text(R.string.no_app))
        } catch (_: SecurityException) {
            app.tell(text(R.string.not_allowed))
        }
    }

    fun askForAccess() {
        val own = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", app.packageName, null))
        try {
            activity.startActivity(own)
        } catch (_: ActivityNotFoundException) {
            // Some phones only have the list of all apps
            start(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    fun addToHome(item: Item) {
        if (!addFolderIcon(app, item)) app.tell(text(R.string.no_home))
    }
}
