// Changing a ZIP file: what stays is copied as it is, without unpacking it, so it is fast and needs no password.
//
// The old file is never written to. A new one is made beside it, looked at, and only then takes its place. The old one goes to the bin.
// libarchive packs what is added. It can't change an archive, so the table at the end of the file is read and written here.
package files.app.data

import files.app.R
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.CRC32
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

private const val FILE = 0x04034b50
private const val LINE = 0x02014b50
private const val END = 0x06054b50
private const val END_64 = 0x06064b50
private const val PLACE_64 = 0x07064b50
private const val AFTER = 0x08074b50

private const val FILE_SIZE = 30
private const val LINE_SIZE = 46
private const val END_SIZE = 22
private const val END_64_SIZE = 56
private const val PLACE_64_SIZE = 20

// Says: too large for this field, look in the extra one
private const val MOST = 0xFFFFFFFFL
private const val MOST_SHORT = 0xFFFF

private const val EXTRA_64 = 0x0001
private const val EXTRA_NAME = 0x7075

private const val UTF_8 = 0x800
private const val HAS_AFTER = 0x8
private const val IS_LOCKED = 0x1

// Encrypted names
private const val STRONG = 0x2040
// About 300,000 files. It is held in the memory.
private const val LARGEST_TABLE = 32_000_000L

// The phone itself needs some
private const val RESERVE = 100_000_000L

private fun cant(): Nothing = throw Trouble(R.string.zip_cant_change)

private fun ByteArray.short(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)
private fun ByteArray.int(at: Int) = short(at) or (short(at + 2) shl 16)
private fun ByteArray.uint(at: Int) = int(at).toLong() and MOST
private fun ByteArray.long(at: Int) = uint(at) or (uint(at + 4) shl 32)

private fun ByteArray.put(at: Int, value: Long, bytes: Int) {
    for (i in 0 until bytes) this[at + i] = (value shr (8 * i)).toByte()
}

private fun RandomAccessFile.bytes(at: Long, count: Int): ByteArray {
    if (at < 0 || count < 0 || at + count > length()) cant()
    seek(at)
    return ByteArray(count).also { readFully(it) }
}

// Number, begin with its head, and end
private class ZipPiece(val id: Int, val from: Int, val to: Int)

// Some programs fill up with zeros at the end
private fun piecesOf(extra: ByteArray): List<ZipPiece> {
    val all = ArrayList<ZipPiece>()
    var at = 0
    while (at + 4 <= extra.size) {
        val to = at + 4 + extra.short(at + 2)
        if (to > extra.size) break
        all += ZipPiece(extra.short(at), at, to)
        at = to
    }
    return all
}

private fun without(extra: ByteArray, vararg ids: Int): ByteArray {
    val left = ByteArrayOutputStream()
    var at = 0
    for (piece in piecesOf(extra)) {
        if (piece.id !in ids) left.write(extra, piece.from, piece.to - piece.from)
        at = piece.to
    }
    left.write(extra, at, extra.size - at)
    return left.toByteArray()
}

// One line of the table. at, end: where the file is in the archive, with its head
private class ZipLine(val head: ByteArray, val name: ByteArray, val extra: ByteArray, val note: ByteArray) {
    val flags = head.short(8)
    val crc = head.int(16)
    var packed = head.uint(20)
        private set
    var size = head.uint(24)
        private set
    var at = head.uint(42)
        private set
    var end = 0L

    init {
        val large = piecesOf(extra).find { it.id == EXTRA_64 }
        if (large != null) {
            var from = large.from + 4
            fun next(): Long {
                if (from + 8 > large.to) cant()
                return extra.long(from).also { from += 8 }
            }
            if (size == MOST) size = next()
            if (packed == MOST) packed = next()
            if (at == MOST) at = next()
        }
        val disk = head.short(34)
        if (flags and STRONG != 0 || disk != 0 && disk != MOST_SHORT || packed < 0 || size < 0 || at < 0) cant()
    }

    // As it is written, and as the pages show it. null: they don't
    val text = if (flags and UTF_8 != 0) name.decodeToString() else longName() ?: guess(name)
    val path = safePath(text)

    // An old name, with the right one beside it
    private fun longName(): String? {
        val piece = piecesOf(extra).find { it.id == EXTRA_NAME && it.to - it.from > 9 } ?: return null
        val sum = CRC32().apply { update(name) }.value
        return if (extra.uint(piece.from + 5) == sum) String(extra, piece.from + 9, piece.to - piece.from - 9, Charsets.UTF_8) else null
    }

    // For the new table. newName: null when it stays
    fun written(newAt: Long, newName: ByteArray?): ByteArray {
        val new = head.copyOf()
        val isLarge = head.uint(24) == MOST
        val isPackedLarge = head.uint(20) == MOST
        val isFar = newAt >= MOST
        val sizes = listOfNotNull(size.takeIf { isLarge }, packed.takeIf { isPackedLarge }, newAt.takeIf { isFar })
        val field = ByteArray(if (sizes.isEmpty()) 0 else 4 + 8 * sizes.size)
        if (sizes.isNotEmpty()) {
            field.put(0, EXTRA_64.toLong(), 2)
            field.put(2, 8L * sizes.size, 2)
            sizes.forEachIndexed { i, one -> field.put(4 + 8 * i, one, 8) }
            // The version that can read it
            if (head[6].toInt() and 0xFF < 45) new[6] = 45
        }
        val extras = field + if (newName == null) without(extra, EXTRA_64) else without(extra, EXTRA_64, EXTRA_NAME)
        if (extras.size > MOST_SHORT) cant()
        var words = note
        if (newName != null && flags and UTF_8 == 0) {
            new.put(8, (flags or UTF_8).toLong(), 2)
            // It says now that all of it is Unicode
            words = guess(note).toByteArray().takeIf { it.size <= MOST_SHORT } ?: note
        }
        val called = newName ?: name
        new.put(28, called.size.toLong(), 2)
        new.put(30, extras.size.toLong(), 2)
        new.put(32, words.size.toLong(), 2)
        new.put(34, 0, 2)
        new.put(42, if (isFar) MOST else newAt, 4)
        return new + called + extras + words
    }
}

// start: where the table begins. note: a text about the whole archive
private class ZipTable(val lines: List<ZipLine>, val start: Long, val note: ByteArray)

// Refuses everything that is not a simple and whole ZIP file: in several parts, with a program in front, or with something behind it
private fun tableOf(file: RandomAccessFile): ZipTable {
    val length = file.length()
    val tail = file.bytes((length - END_SIZE - MOST_SHORT).coerceAtLeast(0), minOf(length, (END_SIZE + MOST_SHORT).toLong()).toInt())
    val last = (tail.size - END_SIZE downTo 0).firstOrNull { tail.int(it) == END && it + END_SIZE + tail.short(it + 20) == tail.size } ?: cant()
    val note = tail.copyOfRange(last + END_SIZE, tail.size)
    var end = length - tail.size + last
    var count = tail.short(last + 10).toLong()
    var size = tail.uint(last + 12)
    var start = tail.uint(last + 16)
    val place = if (end >= PLACE_64_SIZE) file.bytes(end - PLACE_64_SIZE, PLACE_64_SIZE) else null
    val isLarge = place != null && place.int(0) == PLACE_64
    if (isLarge) {
        val at = place.long(8)
        if (at < 0 || at > end - PLACE_64_SIZE - END_64_SIZE) cant()
        val large = file.bytes(at, END_64_SIZE)
        if (large.int(0) != END_64 || at + 12 + large.long(4) != end - PLACE_64_SIZE || large.int(16) != 0 || large.int(20) != 0) cant()
        count = large.long(32)
        size = large.long(40)
        start = large.long(48)
        end = at
    } else if (tail.short(last + 4) != 0 || tail.short(last + 6) != 0) {
        cant()
    }
    if (start < 0 || size !in 0..LARGEST_TABLE || start + size != end) cant()
    val table = file.bytes(start, size.toInt())
    val lines = ArrayList<ZipLine>()
    var at = 0
    while (at < table.size) {
        if (at + LINE_SIZE > table.size || table.int(at) != LINE) cant()
        val name = at + LINE_SIZE
        val extra = name + table.short(at + 28)
        val words = extra + table.short(at + 30)
        val next = words + table.short(at + 32)
        if (next > table.size) cant()
        lines += ZipLine(table.copyOfRange(at, name), table.copyOfRange(name, extra), table.copyOfRange(extra, words), table.copyOfRange(words, next))
        at = next
    }
    // Old programs count only to 65,535 and then begin again
    if (lines.size.toLong() != count && (isLarge || (lines.size and MOST_SHORT).toLong() != count)) cant()
    val inOrder = lines.sortedBy { it.at }
    if ((inOrder.firstOrNull()?.at ?: start) != 0L) cant()
    inOrder.forEachIndexed { i, line -> line.end = endOf(file, line, inOrder.getOrNull(i + 1)?.at ?: start) }
    return ZipTable(lines, start, note)
}

private fun endOf(file: RandomAccessFile, line: ZipLine, next: Long): Long {
    if (line.at + FILE_SIZE > next) cant()
    val head = file.bytes(line.at, FILE_SIZE)
    if (head.int(0) != FILE) cant()
    val end = line.at + FILE_SIZE + head.short(26) + head.short(28) + line.packed
    // Two files in one place, or one that goes on in the next
    if (end !in line.at..next) cant()
    if (line.flags and HAS_AFTER == 0) return end
    // The sizes once more, behind the file. There are four ways to write that.
    val after = file.bytes(end, minOf(24, next - end).toInt())
    fun fits(from: Int, isLarge: Boolean): Boolean {
        val to = from + if (isLarge) 20 else 12
        return after.size >= to && after.int(from) == line.crc &&
            (if (isLarge) after.long(from + 4) == line.packed && after.long(from + 12) == line.size else after.uint(from + 4) == line.packed && after.uint(from + 8) == line.size)
    }
    val isMarked = after.size >= 4 && after.int(0) == AFTER
    return when {
        isMarked && fits(4, true) -> end + 24
        isMarked && fits(4, false) -> end + 16
        fits(0, true) -> end + 20
        fits(0, false) -> end + 12
        // Not understood, so it all stays
        else -> next
    }
}

// The same name with another word at one place. The rest stays exactly as it was, also what the pages show in another way.
private fun withPart(text: String, depth: Int, name: String): String {
    var from = 0
    var part = 0
    while (from <= text.length) {
        val to = text.indexOfAny(charArrayOf('/', '\\'), from).let { if (it < 0) text.length else it }
        val word = text.substring(from, to)
        if (word.isNotEmpty() && word != ".") {
            if (part == depth) return text.substring(0, from) + name + text.substring(to)
            part++
        }
        from = to + 1
    }
    cant()
}

private fun String.isIn(folder: String) = this == folder || startsWith("$folder/")

// The path and all folders above it
private fun upFrom(path: String) = generateSequence(path) { it.substringBeforeLast('/', "").ifEmpty { null } }

// remove: with everything in them. rename: a path, and its new name. add: null makes an empty folder
class ZipChange(val remove: Set<String> = emptySet(), val rename: Pair<String, String>? = null, val add: Map<String, Item?> = emptyMap()) {
    // Of what comes in: files, or folders when there are only those
    val added get() = add.count { it.value != null }.takeIf { it > 0 } ?: add.size
    val isNothing get() = remove.isEmpty() && rename == null && add.isEmpty()
}

// What goes where. Asks about names that are there already.
suspend fun ArchivePlace.planToAdd(items: List<Item>, folder: String, ask: suspend (Clashing) -> Answer): ZipChange {
    val remove = LinkedHashSet<String>()
    val add = LinkedHashMap<String, Item?>()
    var forAll: Clash? = null

    suspend fun plan(item: Item, folder: String) {
        coroutineContext.ensureActive()
        if (item.isLink) throw Trouble(R.string.no_links)
        if (item.place is PhonePlace && item.path == file.path) throw Trouble(R.string.zip_into_itself)
        var path = child(folder, item.name)
        val old = item(path)
        fun free() = child(folder, freeName(item.name, item.isFolder) { child(folder, it).let { one -> item(one) != null || one in add } })
        if (item.isFolder) {
            if (old != null && !old.isFolder || add[path] != null) path = free()
            if (item(path) == null) add.getOrPut(path) { null }
            for (one in item.place.list(item.path)) plan(one, path)
            return
        }
        if (old != null && old.isFolder || path in add) {
            path = free()
        } else if (old != null) {
            val clash = forAll ?: ask(Clashing(item, old, true)).let { answer ->
                if (answer.forAll) forAll = answer.clash
                answer.clash
            }
            when (clash) {
                Clash.SKIP -> return
                Clash.REPLACE -> remove += path
                Clash.KEEP_BOTH -> path = free()
            }
        }
        add[path] = item
    }
    for (item in items) plan(item, folder)
    return ZipChange(remove, add = add)
}

// Gives back how to undo it. onPart: how far it is
suspend fun ArchivePlace.change(what: ZipChange, phone: PhonePlace, bin: Bin, onPart: (Float) -> Unit): List<Step> {
    renew()
    // Of the file this begins with. The pages may read a newer one meanwhile, for example after "Undo".
    val length = file.length()
    val time = file.lastModified()
    val before = files()
    val folder = phone.parent(file.path)!!
    val between = phone.child(folder, partName())
    try {
        val expected = HashMap<String, Long>()
        RandomAccessFile(file, "r").use { old ->
            val table = tableOf(old)
            val gone = what.remove
            fun isGone(path: String?) = path != null && upFrom(path).any { it in gone }
            val kept = table.lines.filterNot { isGone(it.path) }
            fun allOf(lines: List<ZipLine>) = lines.flatMapTo(HashSet()) { line -> line.path?.let(::upFrom).orEmpty() }
            // The two ways to read it must mean the same
            if (!allOf(table.lines).containsAll(gone)) cant()
            // Two files whose names look the same here: the pages show only one, and the other would change unseen
            val touched = table.lines.filter { isGone(it.path) || what.rename != null && it.path?.isIn(what.rename.first) == true }
            if (touched.groupBy { it.path }.values.any { same -> same.distinctBy { it.text }.size > 1 }) cant()

            // Names that the pages don't show, such as those of links, are taken too
            val taken = allOf(kept)
            fun isTaken(path: String) = path in taken
            val names = HashMap<ZipLine, ByteArray>()
            val rename = what.rename
            val renamedTo = rename?.let { (path, name) -> child(parent(path).orEmpty(), name) }
            if (rename != null && renamedTo != null) {
                if (isTaken(renamedTo)) throw Trouble(R.string.name_taken)
                val depth = rename.first.count { it == '/' }
                for (line in kept) if (line.path?.isIn(rename.first) == true) names[line] = withPart(line.text, depth, rename.second).toByteArray().also { if (it.size > MOST_SHORT) throw Trouble(R.string.name_long) }
                if (names.isEmpty()) cant()
            }
            for (path in what.add.keys) if (isTaken(path)) throw Trouble(R.string.name_taken)
            for ((path, size) in before) {
                if (isGone(path)) continue
                expected[if (rename != null && renamedTo != null && path.isIn(rename.first)) renamedTo + path.substring(rename.first.length) else path] = size
            }

            // A folder that is only there because of what is in it would go with the last file
            val add = LinkedHashMap(what.add)
            val there = add.keys.flatMapTo(HashSet(taken), ::upFrom)
            for (above in gone.mapTo(LinkedHashSet()) { parent(it).orEmpty() }) if (above.isNotEmpty() && above !in there && !isGone(above)) add[above] = null

            // The file itself says it, not what a page read some time ago
            val isLocked = table.lines.any { it.flags and IS_LOCKED != 0 }
            if (isLocked && password == null && add.values.any { it != null }) throw NeedsPassword(false)

            val stays = kept.sumOf { it.end - it.at }
            val comes = add.values.sumOf { it?.size?.coerceAtLeast(0) ?: 0 }
            if (phone.free(folder) - RESERVE < stays + comes) throw Trouble(R.string.no_space)
            val all = (stays + comes).coerceAtLeast(1).toFloat()
            var done = 0L
            fun moved(bytes: Int) {
                done += bytes
                onPart((done / all).coerceAtMost(1f))
            }

            // First what is new, as libarchive begins at the beginning. Then its table goes, and the old files follow.
            if (add.isNotEmpty()) ArchiveTools.writer(File(between), ArchiveKind.ZIP, password.takeIf { isLocked }).use { writer ->
                for ((path, item) in add) if (item == null) writer.add(Entry(path, true, false, 0, System.currentTimeMillis(), false)) else expected[path] = writer.addFile(item, path, ::moved)
                writer.finish()
            }
            RandomAccessFile(between, "rw").use { new -> join(old, table, kept, names, new, isNew = add.isNotEmpty(), ::moved) }
        }

        // Once more with both ways of reading
        RandomAccessFile(between, "r").use(::tableOf)
        val after = ArchivePlace(File(between), title, password).apply { open() }.files()
        if (after.keys != expected.keys || after.any { (path, size) -> size >= 0 && expected.getValue(path).let { it >= 0 && it != size } }) throw Trouble(R.string.zip_not_changed)
        coroutineContext.ensureActive()
        if (file.length() != length || file.lastModified() != time) throw Trouble(R.string.changed_meanwhile)
        return swap(between, phone, bin)
    } catch (e: EOFException) {
        throw Trouble(R.string.zip_cant_change, e)
    } finally {
        if (File(between).exists()) quietly { phone.remove(between) }
    }
}

private suspend fun join(old: RandomAccessFile, table: ZipTable, kept: List<ZipLine>, names: Map<ZipLine, ByteArray>, new: RandomAccessFile, isNew: Boolean, onMoved: (Int) -> Unit) {
    val added = if (isNew) tableOf(new) else null
    var at = added?.start ?: 0L
    new.setLength(at)
    new.seek(at)
    val buffer = ByteArray(256 * 1024)
    val places = HashMap<ZipLine, Long>()
    for (line in kept.sortedBy { it.at }) {
        places[line] = at
        var from = line.at
        val name = names[line]
        if (name != null) {
            val head = old.bytes(line.at, FILE_SIZE)
            val first = line.at + FILE_SIZE + head.short(26)
            val extra = without(old.bytes(first, head.short(28)), EXTRA_NAME)
            from = first + head.short(28)
            head.put(6, (head.short(6) or UTF_8).toLong(), 2)
            head.put(26, name.size.toLong(), 2)
            head.put(28, extra.size.toLong(), 2)
            new.write(head + name + extra)
            at += FILE_SIZE + name.size + extra.size
        }
        old.seek(from)
        while (from < line.end) {
            coroutineContext.ensureActive()
            val length = old.read(buffer, 0, minOf(buffer.size.toLong(), line.end - from).toInt())
            if (length < 0) throw EOFException()
            new.write(buffer, 0, length)
            from += length
            at += length
            onMoved(length)
        }
    }
    val lines = ByteArrayOutputStream()
    var size = 0L
    fun write(line: ByteArray) {
        lines.write(line)
        size += line.size
        if (lines.size() < buffer.size) return
        new.write(lines.toByteArray())
        lines.reset()
    }
    for (line in kept) write(line.written(places.getValue(line), names[line]))
    for (line in added?.lines.orEmpty()) write(line.written(line.at, null))
    new.write(lines.toByteArray())
    new.write(closing(kept.size + (added?.lines?.size ?: 0), size, at, table.note))
    new.fd.sync()
}

private fun closing(count: Int, size: Long, start: Long, note: ByteArray): ByteArray {
    val end = ByteArray(END_SIZE)
    end.put(0, END.toLong(), 4)
    end.put(8, minOf(count, MOST_SHORT).toLong(), 2)
    end.put(10, minOf(count, MOST_SHORT).toLong(), 2)
    end.put(12, minOf(size, MOST), 4)
    end.put(16, minOf(start, MOST), 4)
    end.put(20, note.size.toLong(), 2)
    if (count < MOST_SHORT && size < MOST && start < MOST) return end + note
    val large = ByteArray(END_64_SIZE + PLACE_64_SIZE)
    large.put(0, END_64.toLong(), 4)
    large.put(4, END_64_SIZE - 12L, 8)
    large.put(12, 45, 2)
    large.put(14, 45, 2)
    large.put(24, count.toLong(), 8)
    large.put(32, count.toLong(), 8)
    large.put(40, size, 8)
    large.put(48, start, 8)
    large.put(END_64_SIZE, PLACE_64.toLong(), 4)
    large.put(END_64_SIZE + 8, start + size, 8)
    large.put(END_64_SIZE + 16, 1, 4)
    return large + end + note
}

// From here on nothing can be cancelled. If the app ends in the middle, both are there: the old one in the bin, the new one with a name that says what it is.
private fun ArchivePlace.swap(between: String, phone: PhonePlace, bin: Bin): List<Step> {
    val folder = phone.parent(file.path)!!
    val waiting = phone.child(folder, waitingName(file.name))
    phone.rename(between, waiting)
    val thing = try {
        bin.put(phone.item(file.path) ?: throw Trouble(R.string.file_gone))
    } catch (e: IOException) {
        quietly { phone.remove(waiting) }
        throw e
    }
    try {
        phone.rename(waiting, file.path)
    } catch (e: IOException) {
        // If this fails too, the new one stays
        bin.restore(thing)
        quietly { phone.remove(waiting) }
        throw e
    }
    phone.settle(folder)
    return listOf(Step.Deleted(thing), Step.Made(phone, file.path))
}
