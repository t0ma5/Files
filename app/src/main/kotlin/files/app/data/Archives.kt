// Looking into archives, taking files out and making new ones. How libarchive is opened follows Material Files (GPL-3.0).
//
// An archive comes from strangers: its names may point elsewhere, and it may be far larger than it says.
package files.app.data

import android.system.OsConstants
import files.app.R
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException

// path: as it is in the archive
// isSealed: encrypted in a way that can't be opened here, not even with the password
class Entry(val path: String, val isFolder: Boolean, val isLink: Boolean, val size: Long, val changed: Long, val isEncrypted: Boolean, val isSealed: Boolean = false)

interface ArchiveReader : Closeable {
    // null: that was the last one
    fun next(): Entry?

    // Of the entry that came last. -1 at its end.
    fun read(buffer: ByteArray): Int
}

interface ArchiveWriter : Closeable {
    fun add(entry: Entry)
    fun write(buffer: ByteArray, length: Int)

    // Without it the archive is not whole
    fun finish()
}

enum class ArchiveKind(val ending: String) { ZIP(".zip"), SEVEN(".7z"), TAR(".tar.gz") }

// The password is missing or wrong
class NeedsPassword(val isWrong: Boolean) : IOException("Password")

// Tests have no native code and put others here
object ArchiveTools {
    var reader: (File, String?) -> ArchiveReader = ::LibReader
    var writer: (File, ArchiveKind, String?) -> ArchiveWriter = ::LibWriter
}

private fun IOException.inPlainWords(hasPassword: Boolean): IOException {
    val text = message.orEmpty()
    return when {
        this !is ArchiveException -> this
        text.contains("passphrase", ignoreCase = true) -> NeedsPassword(hasPassword)
        text.contains("encrypt", ignoreCase = true) || text.contains("crypto", ignoreCase = true) -> Trouble(R.string.archive_encrypted, this)
        else -> Trouble(R.string.archive_broken, this)
    }
}

private class LibReader(file: File, private val password: String?) : ArchiveReader {
    private val archive = Archive.readNew()
    private val block = ByteBuffer.allocateDirect(64 * 1024)
    private var isOpen = true

    init {
        try {
            Archive.setCharset(archive, "UTF-8".toByteArray())
            Archive.readSupportFilterAll(archive)
            Archive.readSupportFormatAll(archive)
            if (password != null) Archive.readAddPassphrase(archive, password.toByteArray())
            Archive.readOpenFileName(archive, file.path.toByteArray(), 64 * 1024)
        } catch (e: ArchiveException) {
            close()
            throw e.inPlainWords(password != null)
        }
    }

    override fun next(): Entry? = try {
        val entry = Archive.readNextHeader(archive)
        if (entry == 0L) {
            null
        } else {
            val type = ArchiveEntry.filetype(entry)
            val name = ArchiveEntry.pathnameUtf8(entry) ?: ArchiveEntry.pathname(entry)?.let(::guess).orEmpty()
            val isEncrypted = ArchiveEntry.isEncrypted(entry)
            Entry(
                name,
                type == ArchiveEntry.AE_IFDIR,
                // Links and devices are left out
                type != ArchiveEntry.AE_IFDIR && type != ArchiveEntry.AE_IFREG && type != 0 || ArchiveEntry.hardlinkIsSet(entry),
                if (ArchiveEntry.sizeIsSet(entry)) ArchiveEntry.size(entry) else -1,
                if (ArchiveEntry.mtimeIsSet(entry)) ArchiveEntry.mtime(entry) * 1000 else -1,
                isEncrypted,
                // libarchive only decrypts ZIP. With others it may call the archive broken.
                isEncrypted && Archive.format(archive) and Archive.FORMAT_BASE_MASK != Archive.FORMAT_ZIP,
            )
        }
    } catch (e: ArchiveException) {
        throw e.inPlainWords(password != null)
    }

    override fun read(buffer: ByteArray): Int = try {
        block.clear()
        block.limit(minOf(buffer.size, block.capacity()))
        Archive.readData(archive, block)
        block.flip()
        val length = block.remaining()
        block.get(buffer, 0, length)
        if (length == 0) -1 else length
    } catch (e: ArchiveException) {
        throw e.inPlainWords(password != null)
    }

    override fun close() {
        if (isOpen) {
            isOpen = false
            Archive.readFree(archive)
        }
    }
}

private class LibWriter(file: File, private val kind: ArchiveKind, password: String?) : ArchiveWriter {
    private val archive = Archive.writeNew()
    private var isOpen = true

    init {
        try {
            Archive.setCharset(archive, "UTF-8".toByteArray())
            when (kind) {
                ArchiveKind.ZIP -> Archive.writeSetFormatZip(archive)
                ArchiveKind.SEVEN -> Archive.writeSetFormat7zip(archive)
                ArchiveKind.TAR -> {
                    Archive.writeSetFormatPaxRestricted(archive)
                    Archive.writeAddFilterGzip(archive)
                }
            }
            if (password != null) {
                require(kind == ArchiveKind.ZIP)
                Archive.writeSetPassphrase(archive, password.toByteArray())
                Archive.writeSetFormatOption(archive, null, "encryption".toByteArray(), "aes256".toByteArray())
            }
            Archive.writeOpenFileName(archive, file.path.toByteArray())
        } catch (e: ArchiveException) {
            close()
            throw e
        }
    }

    override fun add(entry: Entry) {
        val native = ArchiveEntry.new2(archive)
        try {
            ArchiveEntry.setPathname(native, (if (entry.isFolder) entry.path + "/" else entry.path).toByteArray())
            ArchiveEntry.setFiletype(native, if (entry.isFolder) ArchiveEntry.AE_IFDIR else ArchiveEntry.AE_IFREG)
            ArchiveEntry.setPerm(native, if (entry.isFolder) OsConstants.S_IRWXU else OsConstants.S_IRUSR or OsConstants.S_IWUSR)
            ArchiveEntry.setSize(native, if (entry.isFolder) 0 else entry.size)
            if (entry.changed > 0) ArchiveEntry.setMtime(native, entry.changed / 1000, 0)
            Archive.writeHeader(archive, native)
        } finally {
            ArchiveEntry.free(native)
        }
    }

    override fun write(buffer: ByteArray, length: Int) {
        val data = ByteBuffer.wrap(buffer, 0, length)
        while (data.hasRemaining()) {
            val before = data.remaining()
            Archive.writeData(archive, data)
            // More than the size that was promised: the file grew
            if (data.remaining() == before) throw Trouble(R.string.changed_meanwhile)
        }
    }

    override fun finish() = Archive.writeClose(archive)

    override fun close() {
        if (isOpen) {
            isOpen = false
            Archive.writeFree(archive)
        }
    }
}

// Old ZIP files don't say how their names are written
fun guess(name: ByteArray): String {
    for (set in listOf("UTF-8", "IBM437")) {
        try {
            return Charset.forName(set).newDecoder().decode(ByteBuffer.wrap(name)).toString()
        } catch (_: CharacterCodingException) {
        } catch (_: IllegalArgumentException) {
            // This phone doesn't know it
        }
    }
    return String(name, Charsets.ISO_8859_1)
}

// An archive as a place that can only be read. Its files are inside a tree of folders, also when the archive doesn't name those.
// A ZIP file can be changed too, but not as other places: see ZipEdit.kt
class ArchivePlace(val file: File, val title: String, var password: String?) : Place {
    override val id = "archive:${file.path}"

    // What was in it when it was read last. length, changed: of the file, to see if it is still the same
    private inner class Contents(val length: Long, val changed: Long) {
        val folders = LinkedHashMap<String, LinkedHashMap<String, Item>>().apply { put("", LinkedHashMap()) }

        // Clean path to the one in the archive
        val names = HashMap<String, String>()
        val sealed = HashSet<String>()
        var leftOut = 0
        var hasEncrypted = false
        var smallest: Item? = null

        fun add(entry: Entry) {
            val path = safePath(entry.path)
            if (entry.isEncrypted) hasEncrypted = true
            if (path == null || entry.isLink) {
                // "./" is the folder itself
                if (entry.path.trim('.', '/').isNotEmpty() || ".." in entry.path) leftOut++
                return
            }
            addFolder(parent(path)!!)
            if (entry.isFolder) {
                addFolder(path, entry.changed)
            } else if (path !in folders) {
                val item = Item(this@ArchivePlace, path, path.substringAfterLast('/'), false, entry.size, entry.changed)
                folders.getValue(parent(path)!!)[path] = item
                names[path] = entry.path
                if (entry.isSealed) sealed += path
                if (entry.isEncrypted && item.size != 0L && smallest.let { it == null || item.size in 0 until it.size }) smallest = item
            }
        }

        private fun addFolder(path: String, changed: Long = -1) {
            if (path in folders) return
            val parent = parent(path)!!
            addFolder(parent)
            folders[path] = LinkedHashMap()
            folders.getValue(parent)[path] = Item(this@ArchivePlace, path, path.substringAfterLast('/'), true, -1, changed)
        }
    }

    @Volatile
    private var now = Contents(-1, -1)

    // Names that would have led out of the folder, and links
    val leftOut get() = now.leftOut
    val hasEncrypted get() = now.hasEncrypted

    // No password helps
    fun isSealed(path: String) = path in now.sealed

    // All files in it, with their sizes
    fun files(): Map<String, Long> = now.folders.values.flatMap { it.values }.filter { !it.isFolder }.associate { it.path to it.size }

    // Reads the whole table once
    suspend fun open() {
        val new = Contents(file.length(), file.lastModified())
        ArchiveTools.reader(file, password).use { reader ->
            while (true) {
                coroutineContext.ensureActive()
                new.add(reader.next() ?: break)
            }
        }
        now = new
    }

    private fun isOld() = file.length() != now.length || file.lastModified() != now.changed

    // It was changed, here or by another app
    suspend fun renew() {
        if (!file.isFile) throw Trouble(R.string.file_gone)
        if (isOld()) open()
    }

    // Reads the smallest file that needs it. What is added with another password could never be opened together with the rest.
    suspend fun checkPassword() {
        if (!hasEncrypted) return
        if (password == null) throw NeedsPassword(false)
        // Only empty ones: then nothing could say that it is the right one
        val item = now.smallest ?: throw Trouble(R.string.zip_cant_change)
        val buffer = ByteArray(64 * 1024)
        try {
            read(item.path).use { while (it.read(buffer) >= 0) coroutineContext.ensureActive() }
        } catch (e: Trouble) {
            // An old kind of ZIP takes one wrong password out of 256, and then what comes out is nonsense
            throw if (e.text == R.string.archive_broken) NeedsPassword(true) else e
        }
    }

    override fun canChange(path: String) = false
    override fun parent(path: String): String? = if (path.isEmpty()) null else path.substringBeforeLast('/', "")
    override fun list(path: String): List<Item> = now.folders[path]?.values?.toList() ?: throw Trouble(R.string.folder_gone)
    override fun item(path: String): Item? = if (path.isEmpty()) Item(this, "", title, true, -1, -1) else now.folders[parent(path)]?.get(path)

    // From the beginning of the archive to this file: for one file only
    override fun read(path: String): InputStream {
        val wanted = now.names[path] ?: throw Trouble(R.string.file_gone)
        val reader = ArchiveTools.reader(file, password)
        try {
            while (true) {
                val entry = reader.next() ?: throw Trouble(R.string.file_gone)
                if (entry.path != wanted || entry.isFolder) continue
                if (entry.isSealed) throw Trouble(R.string.archive_encrypted)
                break
            }
        } catch (e: IOException) {
            reader.close()
            throw e
        }
        return object : InputStream() {
            private val block = ByteArray(64 * 1024)
            private var at = 0
            private var end = 0

            private fun fill(): Boolean {
                if (at < end) return true
                at = 0
                end = reader.read(block)
                return end > 0
            }

            override fun read(): Int = if (fill()) block[at++].toInt() and 0xFF else -1

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!fill()) return -1
                val length = minOf(len, end - at)
                block.copyInto(b, off, at, at + length)
                at += length
                return length
            }

            override fun close() = reader.close()
        }
    }

    private fun never(): Nothing = throw Trouble(R.string.read_only)
    override fun write(path: String, sync: Boolean): OutputStream = never()
    override fun makeFolder(path: String): Unit = never()
    override fun rename(from: String, to: String): Unit = never()
    override fun remove(path: String): Unit = never()
    override fun setTime(path: String, time: Long): Unit = never()

    // So much must stay free, or the phone itself gets into trouble
    private val reserve = 100_000_000L

    // Takes out what is below these paths, into a folder on the phone that is new and empty. onFile: how many are done
    suspend fun extract(wanted: List<String>, from: String, phone: PhonePlace, to: String, onFile: (Int) -> Unit) {
        val base = if (from.isEmpty()) "" else "$from/"
        val chosen = wanted.toHashSet()
        fun isWanted(path: String): Boolean {
            var above = path
            while (above.isNotEmpty()) {
                if (above in chosen) return true
                above = above.substringBeforeLast('/', "")
            }
            return false
        }
        val times = ArrayList<Pair<String, Long>>()

        fun folder(path: String) {
            if (path.isEmpty()) return
            folder(path.substringBeforeLast('/', ""))
            val full = phone.child(to, path)
            if (phone.item(full) == null) phone.makeFolder(full)
        }
        var done = 0
        var free = phone.free(to)
        var sinceLook = 0L
        var total = 0L
        val made = HashSet<String>()
        val buffer = ByteArray(64 * 1024)
        ArchiveTools.reader(file, password).use { reader ->
            while (true) {
                coroutineContext.ensureActive()
                val entry = reader.next() ?: break
                val path = safePath(entry.path) ?: continue
                if (entry.isLink || !isWanted(path) || !path.startsWith(base)) continue
                val inside = path.removePrefix(base)
                var full = phone.child(to, inside)
                if (entry.isFolder) {
                    folder(inside)
                    if (entry.changed > 0) times += full to entry.changed
                    continue
                }
                if (entry.isSealed) throw Trouble(R.string.archive_encrypted)
                folder(inside.substringBeforeLast('/', ""))
                // Twice in the archive: the later one counts, as with other programs
                val old = phone.item(full)
                if (old != null) {
                    // "Readme" and "README" are one name on a phone, but two files in the archive
                    if (full in made && !old.isFolder) phone.remove(full) else phone.parent(full)!!.let { full = phone.child(it, phone.freeName(it, full.substringAfterLast('/'), false)) }
                }
                made += full
                var size = 0L
                phone.write(full).use { output ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val length = reader.read(buffer)
                        if (length < 0) break
                        size += length
                        if (entry.size in 0 until size) throw Trouble(R.string.archive_broken)
                        sinceLook += length
                        total += length
                        if (sinceLook > 50_000_000) {
                            free = phone.free(to)
                            sinceLook = 0
                        }
                        if (total > 10_000_000 && free - sinceLook < reserve) throw Trouble(R.string.no_space)
                        output.write(buffer, 0, length)
                    }
                }
                if (entry.size > size) throw Trouble(R.string.archive_broken)
                if (entry.changed > 0) quietly { phone.setTime(full, entry.changed) }
                onFile(++done)
            }
        }
        // Folders last, the inner ones first
        for ((path, time) in times.asReversed()) quietly { phone.setTime(path, time) }
    }
}

// Gives back how large it was. onRead: how much came just now
suspend fun ArchiveWriter.addFile(item: Item, path: String, onRead: (Int) -> Unit = {}): Long {
    // The size is written first, so it must be right
    val now = item.place.item(item.path) ?: throw Trouble(R.string.file_gone)
    add(Entry(path, false, false, now.size, now.changed, false))
    var size = 0L
    val buffer = ByteArray(64 * 1024)
    item.place.read(item.path).use { input ->
        while (true) {
            coroutineContext.ensureActive()
            val length = input.read(buffer)
            if (length < 0) break
            size += length
            if (size > now.size) throw Trouble(R.string.changed_meanwhile)
            write(buffer, length)
            onRead(length)
        }
    }
    if (size != now.size) throw Trouble(R.string.changed_meanwhile)
    return size
}

// The archive gets a temporary name until it is whole
suspend fun compress(items: List<Item>, kind: ArchiveKind, password: String?, phone: PhonePlace, folder: String, name: String, onFile: (Int) -> Unit): String {
    val between = phone.child(folder, partName())
    var isWhole = false
    var done = 0
    try {
        ArchiveTools.writer(File(between), kind, password).use { writer ->
            suspend fun add(item: Item, path: String) {
                coroutineContext.ensureActive()
                if (item.isLink) throw Trouble(R.string.no_links)
                if (item.isFolder) {
                    writer.add(Entry(path, true, false, 0, item.changed, false))
                    for (one in item.place.list(item.path)) add(one, "$path/${one.name}")
                    return
                }
                writer.addFile(item, path)
                onFile(++done)
            }
            for (item in items) add(item, item.name)
            writer.finish()
        }
        val to = phone.child(folder, phone.freeName(folder, name, false))
        phone.rename(between, to)
        isWhole = true
        return to
    } finally {
        if (!isWhole) quietly { phone.remove(between) }
    }
}
