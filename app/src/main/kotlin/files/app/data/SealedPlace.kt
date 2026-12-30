// An encrypted backup: a folder in which every file is an age file. For the rest of the app it looks like a normal folder, so comparing,
// copying, checking for damage and bringing back need to know nothing about it.
//
// Backup/files-backup-key.age       the key of all others, locked with the password
// Backup/files-backup-key-copy.age  the same once more, as without it all of the backup is lost
// Backup/Travel/map.pdf.age         a file. The names of files and folders can be read by anyone.
//
// The phone keeps the key for itself, so a backup of every month needs no password. On another phone, or on a computer, the password opens it.
package files.app.data

import files.app.R
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import kage.Age
import kage.crypto.x25519.X25519Identity
import kotlin.concurrent.thread
import org.json.JSONException
import org.json.JSONObject

const val SEAL_FILE = "files-backup-key.age"
const val SEAL_COPY = "files-backup-key-copy.age"
private val sealFiles = listOf(SEAL_FILE, SEAL_COPY)
private const val MOST_IN_KEY = 20_000

// age cuts a file into pieces and puts a sign behind each
private const val PIECE = 65_536L
private const val SIGN = 16L

// file: what the two key files hold
class Seal(val key: X25519Identity, val file: ByteArray) {
    val id: String = key.recipient().encodeToString()
}

// The place that really holds the files
val Place.real: Place get() = (this as? SealedPlace)?.under ?: this

class SealedPlace(val under: Place, val root: String, seal: Seal) : Place {
    var seal = seal
        private set

    override val id get() = under.id
    override val usesParts get() = under.usesParts

    // Everything in front of the first piece. As long in each file, as all have one key of the same kind.
    private val head = ByteArrayOutputStream().also { Age.encryptStream(listOf(seal.key.recipient()), it).close() }.size() - SIGN

    // Of one that was cut off it is less than it should be, so it doesn't look like the original
    private fun openSize(size: Long): Long {
        if (size < 0) return -1
        val all = size - head
        val pieces = (all + PIECE + SIGN - 1) / (PIECE + SIGN)
        return (all - pieces * SIGN).coerceAtLeast(0)
    }

    private fun fileOf(path: String) = path + SEALED_ENDING
    private fun isKey(file: String) = sealFiles.any { it.equals(file.substringAfterLast('/'), ignoreCase = true) } && under.parent(file)?.let { it == root || under.isSame(it, root) } == true
    private fun isFolder(path: String) = path == root || under.item(path)?.isFolder == true

    private fun opened(item: Item) = Item(this, item.path.dropLast(SEALED_ENDING.length), item.name.dropLast(SEALED_ENDING.length), false, openSize(item.size), item.changed)

    override fun canChange(path: String) = under.canChange(path)

    // What is replaced would be in the bin of the phone or of the drive under a name that the bin can't bring back here
    override fun hasBin(path: String) = false

    // What somebody else put there is not shown: it is not a part of the backup. What an ended copy left behind neither, as it can't be opened.
    override fun list(path: String): List<Item> {
        val all = under.list(path).filter { !it.isLink }
        val folders = all.filter { it.isFolder }
        val names = folders.mapTo(HashSet()) { it.name }
        val files = all.filter { !it.isFolder && it.name.length > SEALED_ENDING.length && it.name.endsWith(SEALED_ENDING) && !isPart(it.name) && !isKey(it.path) }.map(::opened).filter { it.name !in names }
        return folders.map { it.copy(place = this) } + files
    }

    override fun item(path: String): Item? {
        val there = under.item(path)
        if (path == root || there?.isFolder == true) return there?.copy(place = this)
        val file = fileOf(path)
        return if (isKey(file)) null else under.item(file)?.takeIf { !it.isFolder && !it.isLink }?.let(::opened)
    }

    override fun child(folder: String, name: String) = under.child(folder, name)
    override fun parent(path: String) = under.parent(path)
    override fun isSame(one: String, other: String) = under.isSame(one, other)
    override fun isSameStorage(one: String, other: String) = under.isSameStorage(one, other)
    override fun read(path: String): InputStream = Unsealed(under.read(fileOf(path)), seal.key)

    override fun write(path: String, sync: Boolean): OutputStream {
        keepKey()
        val file = fileOf(path)
        if (isKey(file)) throw Trouble(R.string.name_taken)
        val output = under.write(file, sync)
        try {
            return Sealing(plainly { Age.encryptStream(listOf(seal.key.recipient()), output) }, output)
        } catch (e: IOException) {
            // Nobody else knows that it was made
            quietly { output.close() }
            quietly { under.remove(file) }
            throw e
        }
    }

    override fun makeFolder(path: String) {
        keepKey()
        under.makeFolder(path)
    }

    override fun rename(from: String, to: String) {
        if (isFolder(from)) return under.rename(from, to)
        if (isKey(fileOf(from)) || isKey(fileOf(to))) throw Trouble(R.string.name_taken)
        under.rename(fileOf(from), fileOf(to))
    }

    override fun remove(path: String) {
        if (isFolder(path)) return under.remove(path)
        if (isKey(fileOf(path))) throw Trouble(R.string.not_allowed)
        under.remove(fileOf(path))
    }

    override fun setTime(path: String, time: Long) = under.setTime(if (isFolder(path)) path else fileOf(path), time)
    override fun settle(folder: String) = under.settle(folder)
    override fun free(path: String) = under.free(path)

    override fun largest(path: String): Long {
        val most = under.largest(path)
        if (most == Long.MAX_VALUE) return most
        val all = most - head
        return all - (all + PIECE + SIGN - 1) / (PIECE + SIGN) * SIGN
    }

    // The two key files. Nothing may be written with a key that is not there too, or losing the phone would lose the backup.

    @Volatile
    private var lookedAt = 0L

    // now: also if it was looked at a moment ago
    @Synchronized
    fun keepKey(now: Boolean = false) {
        if (!now && lookedAt != 0L && System.nanoTime() - lookedAt < 60_000_000_000) return
        val found = sealFiles.map { under.keyIn(under.child(root, it)) }
        val isMine = found.map { it != null && it.contentEquals(seal.file) }
        // The key of another backup, or another phone gave this one a new password. Writing over it could be the end of that backup.
        // The same if it can't be read right now. Only what surely is no key may go.
        if (isMine.none { it } && found.any { it != null && mayBeKey(it) }) throw Trouble(R.string.backup_other_key)
        // One of them is damaged or gone, or both in a folder that was emptied
        for ((i, name) in sealFiles.withIndex()) if (!isMine[i]) put(name, seal.file)
        lookedAt = System.nanoTime()
    }

    private fun put(name: String, bytes: ByteArray) {
        val path = under.child(root, name)
        fun isWhole(at: String) = under.keyIn(at)?.contentEquals(bytes) == true
        if (under is PhonePlace) {
            val between = under.child(root, partName())
            try {
                under.write(between, sync = true).use { it.write(bytes) }
                if (!isWhole(between)) throw Trouble(R.string.read_back_wrong)
                under.replace(between, path)
            } catch (e: IOException) {
                quietly { under.remove(between) }
                throw e
            }
            under.settle(root)
        } else {
            // Nothing can take the place of an older one there. The other of the two is whole meanwhile.
            if (under.item(path) != null) under.remove(path)
            under.write(path, sync = true).use { it.write(bytes) }
            if (!isWhole(path)) throw Trouble(R.string.read_back_wrong)
        }
    }

    // The files stay as they are. A copy of the folder from before still opens with the old one.
    @Synchronized
    fun changePassword(password: String, seals: Seals) {
        keepKey(now = true)
        val new = Seal(seal.key, sealedKey(seal.key, password))
        put(SEAL_FILE, new.file)
        // From here on the new one counts. If the other file can't be written now, it is repaired the next time.
        seals.keep(new)
        seal = new
        lookedAt = 0
        quietly { put(SEAL_COPY, new.file) }
    }
}

// It is there, but nobody knows what is in it
private val UNREAD = ByteArray(0)
private fun mayBeKey(file: ByteArray) = file === UNREAD || lockOf(ByteArrayInputStream(file)) == Lock.PASSWORD

// null: there is none
private fun Place.keyIn(path: String): ByteArray? {
    val item = item(path) ?: return null
    if (item.isFolder || item.size > MOST_IN_KEY) return UNREAD
    return try {
        read(path).use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(4_096)
            while (bytes.size() <= MOST_IN_KEY) {
                val length = input.read(buffer)
                if (length < 0) break
                bytes.write(buffer, 0, length)
            }
            bytes.toByteArray()
        }
    } catch (_: IOException) {
        UNREAD
    }
}

// Opened once more before anybody relies on it
private fun sealedKey(key: X25519Identity, password: String): ByteArray {
    val file = ByteArrayOutputStream()
    plainly { Age.encryptStream(passwordRecipient(password), ByteArrayInputStream((key.encodeToString() + "\n").toByteArray()), file) }
    val bytes = file.toByteArray()
    if (keyOf(bytes, password).encodeToString() != key.encodeToString()) throw Trouble(R.string.sealed_broken)
    return bytes
}

private fun keyOf(file: ByteArray, password: String): X25519Identity {
    val key = ByteArrayOutputStream()
    plainly { Age.decryptStream(passwordIdentity(password), ByteArrayInputStream(file), key) }
    return identitiesIn(key.toByteArray().decodeToString())?.firstOrNull() as? X25519Identity ?: throw Trouble(R.string.sealed_broken)
}

// The keys that this phone knows. Only this app can read this folder. They are never deleted, also when a backup is forgotten:
// one is a kilobyte, and it may be the last way into a backup whose password nobody knows any more.
class Seals(private val folder: File) {
    fun find(id: String): Seal? = try {
        val all = JSONObject(File(folder, id).readText())
        (identitiesIn(all.getString("key"))?.firstOrNull() as? X25519Identity)?.let { Seal(it, Base64.getDecoder().decode(all.getString("file"))) }
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    fun keep(seal: Seal) {
        folder.mkdirs()
        val between = File(folder, seal.id + ".new")
        between.writeText(JSONObject().put("key", seal.key.encodeToString()).put("file", Base64.getEncoder().encodeToString(seal.file)).toString())
        if (!between.renameTo(File(folder, seal.id))) throw IOException("Can't write")
    }

    // The folder with the key files: this one or one above it. null: it is not in an encrypted backup
    fun rootOf(place: Place, path: String): String? {
        fun isRoot(at: String) = sealFiles.any { name -> place.keyIn(place.child(at, name))?.let(::mayBeKey) == true }
        if (isRoot(path)) return path
        var at = place.parent(path)
        while (at != null) {
            // Folders above may be closed to this app
            quietly { if (isRoot(at)) return at }
            at = place.parent(at)
        }
        return null
    }

    // null: this phone doesn't know the key, so somebody has to type the password
    fun known(place: Place, root: String): SealedPlace? {
        val files = sealFiles.mapNotNull { place.keyIn(place.child(root, it)) }.filter { it.isNotEmpty() }
        return folder.list().orEmpty().filter { !it.endsWith(".new") }.firstNotNullOfOrNull { id -> find(id)?.takeIf { seal -> files.any { it.contentEquals(seal.file) } } }?.let { SealedPlace(place, root, it) }
    }

    fun open(place: Place, root: String, password: String): SealedPlace {
        var why: IOException? = null
        // One of the two may be damaged
        for (file in sealFiles.mapNotNull { place.keyIn(place.child(root, it)) }.filter { it.isNotEmpty() }) {
            try {
                return SealedPlace(place, root, Seal(keyOf(file, password), file).also(::keep))
            } catch (e: IOException) {
                why = why ?: e
            }
        }
        throw why ?: Trouble(R.string.sealed_broken)
    }

    // The phone knows the key before the first file is written
    fun make(place: Place, root: String, password: String): SealedPlace {
        val key = X25519Identity.new()
        val seal = Seal(key, sealedKey(key, password))
        keep(seal)
        return SealedPlace(place, root, seal).also { it.keepKey(now = true) }
    }
}

// The library doesn't close the file if the last part can't be written, for example on a full drive
private class Sealing(private val sealed: OutputStream, private val file: OutputStream) : OutputStream() {
    override fun write(b: Int) = sealed.write(b)
    override fun write(b: ByteArray, off: Int, len: Int) = sealed.write(b, off, len)
    override fun flush() = sealed.flush()
    override fun close() = file.use { sealed.close() }
}

// Opens a file while it is read. The library only knows how to push everything into a stream, so that happens beside, two parts ahead.
// The end only comes when all of the file was right: a part that is missing at the end is an error too.
private class Unsealed(input: InputStream, key: X25519Identity) : InputStream() {
    private class Failure(val why: Throwable)
    private object End

    private val parts = ArrayBlockingQueue<Any>(2)
    private var part = ByteArray(0)
    private var at = 0
    private var last: Any? = null

    @Volatile
    private var isClosed = false

    private val worker = thread(name = "unseal", isDaemon = true) {
        val end = try {
            input.use {
                plainly {
                    Age.decryptStream(listOf(key), it, BufferedOutputStream(object : OutputStream() {
                        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            if (isClosed) throw IOException("Closed")
                            if (len > 0) parts.put(b.copyOfRange(off, off + len))
                        }
                    }, 256 * 1024))
                }
            }
            End
        } catch (e: Throwable) {
            Failure(e)
        }
        try {
            if (!isClosed) parts.put(end)
        } catch (_: InterruptedException) {
            // Nobody reads it any more
        }
    }

    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (isClosed) throw IOException("Closed")
        while (at == part.size) {
            when (val next = last ?: parts.take()) {
                is ByteArray -> {
                    part = next
                    at = 0
                }
                is Failure -> {
                    last = next
                    throw next.why as? IOException ?: IOException(next.why)
                }
                else -> {
                    last = next
                    return -1
                }
            }
        }
        val count = minOf(len, part.size - at)
        part.copyInto(b, off, at, at + count)
        at += count
        return count
    }

    override fun close() {
        isClosed = true
        worker.interrupt()
    }
}
