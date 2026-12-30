// Is a backup still what it was? Drives and cards can change files without saying so. Each file is remembered with a checksum,
// and later read again. The list stays in the app, so nothing is written to the drive.
package files.app.data

import files.app.R
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// round: the check that read it last. 0: not known
class Sum(val size: Long, val changed: Long, val hash: String, val round: Long = 0)

// One file for each backup, a line for each file in it: checksum and round, size, date, path below the folder
class SumBook(private val file: File) {
    fun read(): Map<String, Sum> {
        val found = LinkedHashMap<String, Sum>()
        try {
            file.forEachLine { line ->
                val parts = line.split(' ', limit = 4)
                val size = parts.getOrNull(1)?.toLongOrNull()
                val changed = parts.getOrNull(2)?.toLongOrNull()
                // Up to 0.1.42 there was no round
                val hash = parts[0].substringBefore(':')
                if (parts.size == 4 && hash.length == 64 && size != null && changed != null) found[unpacked(parts[3])] = Sum(size, changed, hash, parts[0].substringAfter(':', "").toLongOrNull() ?: 0)
            }
        } catch (_: IOException) {
            // The first time there is none
        }
        return found
    }

    fun write(all: Map<String, Sum>) {
        file.parentFile?.mkdirs()
        val between = File(file.path + ".new")
        between.bufferedWriter().use { out -> for ((path, sum) in all) out.write("${sum.hash}:${sum.round} ${sum.size} ${sum.changed} ${packed(path)}\n") }
        if (!between.renameTo(file)) throw IOException("Can't write")
    }

    // A name may have a line end in it
    private fun packed(path: String) = path.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")

    private fun unpacked(text: String): String {
        if ('\\' !in text) return text
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val next = text.getOrNull(i + 1)
            if (text[i] == '\\' && next != null) {
                out.append(if (next == 'n') '\n' else if (next == 'r') '\r' else next)
                i += 2
            } else {
                out.append(text[i++])
            }
        }
        return out.toString()
    }
}

// OTHER: not the same any more, although its size and date are. GONE: was there the last time.
enum class Harm { OTHER, UNREAD, GONE }

// copy: the one in the backup, also when it is gone. original: only if it is still the file that was backed up.
class Harmed(val harm: Harm, val folder: String, val copy: Item, val original: Item?)

// good: as they were. new: read for the first time. changed: with another date or size, so somebody changed them.
class Checkup(val time: Long, val good: Int, val new: Int, val changed: Int, val harmed: List<Harmed>)

private const val QUARTER = 15 * 60_000L

// FAT keeps the time of the clock on the wall, so with summer time or in another country all dates are off by whole quarters of an hour
// null: it is not a shift like that
private fun shiftOf(old: Long, new: Long): Long? {
    val apart = new - old
    val whole = (apart.toDouble() / QUARTER).roundToLong()
    return whole.takeIf { abs(it) <= 26 * 4 && abs(apart - it * QUARTER) <= NEAR }
}

// book: from the last time. It is changed on the way, so it can be kept when the user stops in the middle. keep: does that now and then
// round: a number for this check. What was read with the same number is not read again, so a check of many hours can be done in parts.
// Only what was good counts as read. What was damaged is looked at again, or nobody would hear of it. isFirst: there was no whole check yet
suspend fun checkUp(
    from: Place, fromPath: String, to: Place, toPath: String, book: MutableMap<String, Sum>, round: Long = 0, isFirst: Boolean = false, keep: () -> Unit = {},
    onProgress: (done: Int, all: Int, part: Float) -> Unit = { _, _, _ -> },
): Checkup {
    val files = LinkedHashMap<String, Item>()
    val closed = ArrayList<String>()
    val harmed = ArrayList<Harmed>()

    fun folderOf(path: String) = path.substringBeforeLast('/', "")

    // The same file on the other side, if it is still what was remembered
    suspend fun originalOf(path: String, sum: Sum?, copy: Item?): Item? = try {
        val item = from.item(path.split('/').fold(fromPath) { at, name -> from.child(at, name) })
        when {
            item == null || item.isFolder || item.isLink -> null
            sum != null -> item.takeIf { (it.size < 0 || it.size == sum.size) && hashOf(it, "SHA-256") == sum.hash }
            // Never read before: then the size has to do
            else -> item.takeIf { copy != null && it.size >= 0 && it.size == copy.size }
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    fun isThere() = try {
        to.list(toPath)
        true
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }

    suspend fun look(folder: String, below: String) {
        currentCoroutineContext().ensureActive()
        val items = try {
            to.list(folder)
        } catch (e: IOException) {
            if (below.isEmpty()) throw e
            closed += below
            return
        } catch (e: SecurityException) {
            if (below.isEmpty()) throw e
            closed += below
            return
        }
        for (item in items) {
            val path = if (below.isEmpty()) item.name else "$below/${item.name}"
            if (item.isLink) continue
            if (item.isFolder) look(item.path, path) else files[path] = item
        }
    }
    look(toPath, "")
    // Pulled out before any file was found
    if (closed.isNotEmpty() && !isThere()) throw Trouble(R.string.not_connected_note)
    // Only if most of them are off by the same time. One alone was changed by somebody.
    // What this check has read already has the new time, so it says nothing about the others.
    val shifts = files.mapNotNull { (path, item) -> book[path]?.takeIf { round == 0L || it.round != round }?.let { shiftOf(it.changed, item.changed) ?: Long.MAX_VALUE } }
    val shift = shifts.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.key != Long.MAX_VALUE && it.value * 2 > shifts.size }?.key ?: 0
    val allBytes = files.values.sumOf { it.size.coerceAtLeast(0) }.coerceAtLeast(1)
    var bytes = 0L
    var done = 0
    var good = 0
    var new = 0
    var changed = 0
    var kept = System.nanoTime()
    for ((path, item) in files) {
        currentCoroutineContext().ensureActive()
        onProgress(done, files.size, bytes.toFloat() / allBytes)
        // Android can end the app at any time
        if (System.nanoTime() - kept > 60_000_000_000) {
            keep()
            kept = System.nanoTime()
        }
        val old = book[path]
        val isSame = old != null && old.size == item.size && shiftOf(old.changed, item.changed).let { it == 0L || it == shift }
        if (isSame && round != 0L && old.round == round) {
            if (isFirst) new++ else good++
            done++
            bytes += item.size.coerceAtLeast(0)
            continue
        }
        val hash = try {
            hashOf(item, "SHA-256")
        } catch (e: IOException) {
            // Pulled out: that says nothing about the files
            if (!isThere()) throw Trouble(R.string.not_connected_note, e)
            null
        } catch (e: SecurityException) {
            if (!isThere()) throw e
            null
        }
        when {
            hash == null -> harmed += Harmed(Harm.UNREAD, folderOf(path), item, originalOf(path, old.takeIf { isSame }, item))
            old == null -> {
                new++
                book[path] = Sum(item.size, item.changed, hash, round)
            }
            hash == old.hash -> {
                good++
                book[path] = Sum(item.size, item.changed, hash, round)
            }
            // The old checksum stays, or the next check would call it good
            isSame -> harmed += Harmed(Harm.OTHER, folderOf(path), item, originalOf(path, old, item))
            else -> {
                changed++
                book[path] = Sum(item.size, item.changed, hash, round)
            }
        }
        done++
        bytes += item.size.coerceAtLeast(0)
    }
    for ((path, sum) in book.toList()) {
        if (path in files) continue
        val lost = Item(to, path.split('/').fold(toPath) { at, name -> to.child(at, name) }, path.substringAfterLast('/'), false, sum.size, sum.changed)
        if (closed.any { path.startsWith("$it/") }) {
            harmed += Harmed(Harm.UNREAD, folderOf(path), lost, null)
        } else {
            // Told once. The user may have deleted it.
            harmed += Harmed(Harm.GONE, folderOf(path), lost, null)
            book.remove(path)
        }
    }
    return Checkup(System.currentTimeMillis(), good, new, changed, harmed)
}
