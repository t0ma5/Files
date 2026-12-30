// Copying and moving. No file may be lost:
// - A copy gets a temporary name, is written to the end and checked, and only then gets its real name.
// - What is moved to another storage is deleted only after that.
// - What is replaced goes to the bin.
package files.app.data

import files.app.R
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class Clash { REPLACE, KEEP_BOTH, SKIP }

// The same name is there already. canUndo: what is replaced goes to the bin.
class Clashing(val item: Item, val old: Item, val canUndo: Boolean)
class Answer(val clash: Clash, val forAll: Boolean)
// folder: where it should have gone
class Failed(val item: Item, val why: Exception, val folder: String = "")

// What was done, so it can be taken back
sealed interface Step {
    class Made(val place: Place, val path: String) : Step
    // isKnown: a folder, a PDF or a favorite, so the settings may remember something about it
    class Moved(val place: Place, val from: String, val to: String, val isKnown: Boolean = true) : Step
    class Deleted(val thing: Binned) : Step
}

private const val HASH = "SHA-256"

// The paths of the favorites, given by the app
@Volatile
var favorites: () -> Set<String> = { emptySet() }

fun mayBeKnown(item: Item) = item.isFolder && !item.isLink || isPdf(item.name) || item.place is PhonePlace && item.path in favorites()
fun moveOf(step: Step.Moved) = Move(Where(step.place.id, step.from), Where(step.place.id, step.to))

class Transfer(
    private val bin: Bin,
    private val isMove: Boolean,
    private val ask: suspend (Clashing) -> Answer,
    // Read each copy again and compare it
    private val check: Boolean = false,
    private val report: (Transfer) -> Unit = {},
) {
    var files = 0
        private set
    var allFiles = 0
        private set
    private var bytes = 0L
    private var allBytes = 0L
    val part get() = if (allBytes > 0) (bytes.toFloat() / allBytes).coerceIn(0f, 1f) else 0f
    val failed = ArrayList<Failed>()
    val steps = ArrayList<Step>()

    // Folders, PDFs and favorites that are somewhere else now
    val moves = ArrayList<Move>()

    private fun note(item: Item, target: Place, to: String) {
        if (mayBeKnown(item)) moves += Move(Where(item.place.id, item.path), Where(target.id, to))
    }

    // What the user chose and where it is now, for "Last changes"
    val things = ArrayList<Thing>()

    // Files that the drive can't hold. They are left out at once, not after four gigabytes.
    var tooLarge = 0
        private set
    private var largest = Long.MAX_VALUE

    // Something was moved to another storage: putting it back would be a new job
    var canUndo = true
        private set
    private var forAll: Clash? = null

    // What was replaced, until the new one was read again
    private sealed interface Old {
        class InBin(val thing: Binned) : Old

        // Where there is no bin. to: where it was
        class Aside(val item: Item, val to: String) : Old
    }

    // A copy that is to be read again, and what was read from the original
    private class Written(val item: Item, val copy: Item, val folder: String, val hash: String, val size: Long, val old: Old?)
    private val written = LinkedHashMap<String, Written>()
    var checked = -1
        private set
    var toCheck = 0
        private set

    // Copies that nobody read again, because the job was stopped
    var unchecked = 0
        private set

    // After everything is copied. Right after writing, Android would answer from its memory and not from the drive.
    // What is wrong is removed: with the right size and date it would look like a good copy later. The old one comes back.
    suspend fun checkAll() {
        checked = 0
        toCheck = written.size
        bytes = 0
        allBytes = written.values.sumOf { it.size }
        for (one in written.values.toList()) {
            coroutineContext.ensureActive()
            report(this)
            val why = try {
                val there = one.copy.place.item(one.copy.path)
                when {
                    there == null -> Trouble(R.string.file_gone)
                    // Not the copy any more, so it is not ours to remove
                    there.size != one.copy.size || there.changed != one.copy.changed -> Trouble(R.string.changed_meanwhile)
                    hashOf(one.copy, HASH) != one.hash -> Trouble(R.string.read_back_wrong)
                    else -> null
                }
            } catch (e: IOException) {
                e
            } catch (e: SecurityException) {
                e
            }
            withContext(NonCancellable) {
                if (why == null || why is Trouble && why.text == R.string.changed_meanwhile) forget(one.old) else quietly { takeBack(one) }
            }
            if (why != null) {
                files--
                failed += Failed(one.item, why, one.folder)
            }
            written.remove(one.copy.path)
            checked++
            bytes += one.size
        }
    }

    private fun takeBack(one: Written) {
        val place = one.copy.place
        if (place.item(one.copy.path) != null) place.remove(one.copy.path)
        // From here on "Undo" has nothing to remove or bring back there. It would take the old one.
        steps.removeAll { it is Step.Made && it.place === place && it.path == one.copy.path || it is Step.Deleted && it.thing.from == one.copy.path }
        when (val old = one.old) {
            null -> Unit
            is Old.InBin -> bin.restore(old.thing)
            is Old.Aside -> place.rename(old.item.path, old.to)
        }
    }

    // The new one is there, so the old one goes, as the user was told
    private fun forget(old: Old?) {
        if (old !is Old.Aside) return
        canUndo = false
        quietly { old.item.place.removeAll(old.item) }
    }

    // Always the last thing, also after an error or "Cancel"
    fun close() {
        unchecked = written.size
        written.values.forEach { forget(it.old) }
        written.clear()
    }

    suspend fun run(items: List<Item>, target: Place, folder: String) {
        // It may run several times, for several folders
        val before = allBytes
        largest = target.largest(folder)
        for (item in items) count(item, target, folder)
        val free = target.free(folder)
        if (free in 0 until allBytes - before) throw Trouble(R.string.no_space)
        report(this)
        for (item in items) {
            val steps = this.steps.size
            val files = this.files - skipped
            take(item, target, folder, isInNew = false)
            if (this.steps.size == steps && this.files - skipped <= files) continue
            // Its name may be another one: "letter (2).txt"
            val to = this.steps.drop(steps).firstNotNullOfOrNull { if (it is Step.Made) it.path else if (it is Step.Moved) it.to else null }?.takeIf { target.parent(it) == folder } ?: target.child(folder, item.name)
            things += Thing(Where(item.place.id, item.path), Where(target.id, to))
        }
    }

    // They count as files, as they are done
    var skipped = 0
        private set

    private fun isRename(item: Item, target: Place, folder: String) = isMove && item.place === target && target.isSameStorage(item.path, folder)

    private suspend fun count(item: Item, target: Place, folder: String) {
        coroutineContext.ensureActive()
        if (isRename(item, target, folder) || !item.isFolder || item.isLink) {
            allFiles++
            if (!isRename(item, target, folder)) if (item.size > largest) tooLarge++ else allBytes += item.size.coerceAtLeast(0)
        } else {
            val inside = try {
                item.place.list(item.path)
            } catch (_: IOException) {
                // Told when its turn comes
                emptyList()
            }
            for (one in inside) count(one, target, folder)
        }
    }

    // isInNew: the folder was made by this job, so taking the folder back is enough
    private suspend fun take(item: Item, target: Place, folder: String, isInNew: Boolean) {
        coroutineContext.ensureActive()
        try {
            if (item.isFolder && !item.isLink && item.place === target && target.isInside(folder, item.path)) throw Trouble(R.string.into_itself)
            val wanted = target.child(folder, item.name)
            val old = target.item(wanted)
            when {
                old == null -> put(item, target, folder, item.name, null, isInNew)
                // It is there already
                item.place === target && target.isSame(item.path, wanted) ->
                    if (isMove) throw Trouble(R.string.here_already) else put(item, target, folder, target.freeName(folder, item.name, item.isFolder), null, isInNew)
                old.isFolder && item.isFolder && !old.isLink && !item.isLink -> join(item, target, old)
                else -> when (decide(item, old)) {
                    Clash.SKIP -> {
                        files++
                        skipped++
                    }
                    Clash.KEEP_BOTH -> put(item, target, folder, target.freeName(folder, item.name, item.isFolder), null, isInNew)
                    Clash.REPLACE -> {
                        // The old one is a folder that holds the new one
                        if (item.place === target && target.isInside(item.path, old.path)) throw Trouble(R.string.into_itself)
                        put(item, target, folder, old.name, old, isInNew)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            failed += Failed(item, e, folder)
        } catch (e: SecurityException) {
            failed += Failed(item, e, folder)
        }
        report(this)
    }

    private suspend fun decide(item: Item, old: Item): Clash {
        forAll?.let { return it }
        val answer = ask(Clashing(item, old, old.place.hasBin(old.path)))
        if (answer.forAll) forAll = answer.clash
        return answer.clash
    }

    private suspend fun join(item: Item, target: Place, old: Item) {
        for (one in item.place.list(item.path)) take(one, target, old.path, isInNew = false)
        if (isMove) removeIfEmpty(item, target, old.path)
    }

    // to: where everything in it is now
    private fun removeIfEmpty(folder: Item, target: Place, to: String) {
        // What failed or was skipped is still in it, and hidden things too: a folder that isn't empty can't be removed
        if (folder.place.list(folder.path).isEmpty()) {
            try {
                folder.place.remove(folder.path)
                canUndo = false
                note(folder, target, to)
            } catch (_: IOException) {
            }
        }
    }

    private suspend fun put(item: Item, target: Place, folder: String, name: String, old: Item?, isInNew: Boolean) {
        val to = target.child(folder, name)
        if (isRename(item, target, folder)) {
            try {
                // Between the two steps the job must not end
                withContext(NonCancellable) { inPlaceOf(old) { target.rename(item.path, to) } }
                steps += Step.Moved(target, item.path, to, mayBeKnown(item))
                note(item, target, to)
                files++
                return
            } catch (_: OtherStorage) {
                // Some folders lie elsewhere although they look like a part of the storage
            }
        }
        if (item.isLink) throw Trouble(R.string.no_links)
        if (item.isFolder) {
            // Looked at before the new one is made. If that one is inside, it would be copied into itself without end.
            val inside = item.place.list(item.path)
            withContext(NonCancellable) { inPlaceOf(old) { target.makeFolder(to) } }
            if (!isInNew) steps += Step.Made(target, to)
            for (one in inside) take(one, target, to, isInNew = true)
            // Last, as each new file in it changes the date
            if (item.changed > 0) quietly { target.setTime(to, item.changed) }
            if (isMove) removeIfEmpty(item, target, to)
            return
        }
        putFile(item, target, folder, name, old)
        if (!isInNew) steps += Step.Made(target, to)
        files++
    }

    private suspend fun putFile(item: Item, target: Place, folder: String, name: String, old: Item?) {
        if (item.size > largest) throw Trouble(R.string.too_large)
        val to = target.child(folder, name)
        // Without temporary names the old one stays until the new one is whole, so the new one needs another name
        val first = when {
            target.usesParts -> partName()
            old != null -> target.freeName(folder, name, false)
            else -> name
        }
        val between = target.child(folder, first)
        val before = bytes
        val digest = if (check) MessageDigest.getInstance(HASH) else null
        var hash = ""
        var count = 0L
        var isMade = false
        var isWhole = false
        try {
            // The source first: if it can't be opened, nothing is touched
            count = item.place.read(item.path).use { input ->
                target.write(between, sync = isMove || check).also { isMade = true }.use { output ->
                    copy(input) { buffer, from, length ->
                        digest?.update(buffer, from, length)
                        output.write(buffer, from, length)
                    }
                }
            }
            // A file that grows meanwhile, such as a log, is copied as it was. One that got shorter is not whole.
            if (count < item.size) throw Trouble(R.string.not_whole)
            val written = target.item(between) ?: throw Trouble(R.string.not_whole)
            if (written.size >= 0 && written.size != count) throw Trouble(R.string.not_whole)
            if (item.changed > 0) quietly { target.setTime(between, item.changed) }
            if (digest != null) {
                hash = hex(digest)
                // The original goes in a moment, so this can't wait
                if (isMove && hashOf(written, HASH) != hash) throw Trouble(R.string.read_back_wrong)
            }
            isWhole = true
        } finally {
            if (!isWhole) {
                bytes = before
                // If it was never made, what is there belongs to somebody else
                if (isMade) withContext(NonCancellable) { quietly { target.remove(between) } }
            }
        }
        var replaced: Old? = null
        withContext(NonCancellable) {
            try {
                if (first != name) replaced = inPlaceOf(old, keep = check && !isMove) { target.rename(between, to) }
            } catch (e: IOException) {
                quietly { target.remove(between) }
                throw e
            }
            if (isMove) {
                target.settle(folder)
                removeSource(item)
                note(item, target, to)
            } else if (digest != null) {
                // Two with the same name in one job: the first one was replaced just now, and nobody has read it again.
                // If this one is wrong, what comes back is what was there before both.
                val earlier = written.remove(to)
                if (earlier != null) forget(replaced)
                val before = if (earlier != null) earlier.old else replaced
                val copy = target.item(to) ?: Item(target, to, name, false, count, -1)
                written[to] = Written(item, copy, folder, hash, count, before)
            }
        }
    }

    private suspend fun copy(input: InputStream, write: (ByteArray, Int, Int) -> Unit): Long {
        val buffer = ByteArray(256 * 1024)
        var count = 0L
        while (true) {
            coroutineContext.ensureActive()
            val length = input.read(buffer)
            if (length < 0) return count
            write(buffer, 0, length)
            count += length
            bytes += length
            report(this)
        }
    }

    // The old one goes to the bin, or aside where there is none. If the new one can't take its place, it comes back.
    // keep: the one aside stays until somebody calls forget
    private inline fun inPlaceOf(old: Item?, keep: Boolean = false, change: () -> Unit): Old? {
        if (old == null) {
            change()
            return null
        }
        if (!old.place.hasBin(old.path)) {
            val folder = old.place.parent(old.path).orEmpty()
            val aside = old.place.child(folder, waitingName(old.name))
            old.place.rename(old.path, aside)
            try {
                change()
            } catch (e: Exception) {
                old.place.rename(aside, old.path)
                throw e
            }
            if (keep) return Old.Aside(old.copy(path = aside), old.path)
            canUndo = false
            old.place.removeAll(old.copy(path = aside))
            return null
        }
        val thing = bin.put(old)
        try {
            change()
        } catch (e: Exception) {
            bin.restore(thing)
            throw e
        }
        steps += Step.Deleted(thing)
        return Old.InBin(thing)
    }

    private fun removeSource(item: Item) {
        val now = item.place.item(item.path) ?: return
        canUndo = false
        // Somebody wrote into it while it was copied
        if (now.size != item.size || now.changed != item.changed) throw Trouble(R.string.changed_meanwhile)
        item.place.remove(item.path)
    }
}

// Takes back what was done, the last step first. Returns what couldn't be taken back. onMoved: is at its old place again
fun undo(steps: List<Step>, bin: Bin, onMoved: (Move) -> Unit = {}): Int {
    var failed = 0
    for (step in steps.asReversed()) {
        try {
            when (step) {
                is Step.Made -> step.place.item(step.path)?.let { if (step.place.hasBin(step.path)) bin.put(it) else step.place.removeAll(it) }
                is Step.Moved -> {
                    step.place.rename(step.to, step.from)
                    if (step.isKnown) onMoved(moveOf(Step.Moved(step.place, step.to, step.from)))
                }
                is Step.Deleted -> bin.restore(step.thing)
            }
        } catch (_: IOException) {
            failed++
        } catch (_: SecurityException) {
            failed++
        }
    }
    return failed
}
