// Where files can be: on the phone, in an archive, in a folder of another app, in a closed folder. The pages only know this.
package files.app.data

import androidx.annotation.StringRes
import files.app.R
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import kotlin.random.Random

// size and changed: -1 when the place doesn't tell. A link is never followed when something is changed.
data class Item(val place: Place, val path: String, val name: String, val isFolder: Boolean, val size: Long, val changed: Long, val isLink: Boolean = false) {
    val key get() = place.id + ":" + path
}

// Something the user can be told in plain words
class Trouble(@param:StringRes val text: Int, cause: Throwable? = null) : IOException("Trouble $text", cause)

// The two are on different storages, so moving needs copying
class OtherStorage : IOException("On another storage")

interface Place {
    val id: String

    // Copies get a temporary name first. Not possible where a new name can't be given later.
    val usesParts: Boolean get() = true

    fun canChange(path: String): Boolean
    fun hasBin(path: String): Boolean = false

    // Also throws SecurityException
    fun list(path: String): List<Item>

    // null: there is nothing
    fun item(path: String): Item?
    fun child(folder: String, name: String): String = if (folder.isEmpty() || folder.endsWith("/")) folder + name else "$folder/$name"
    fun parent(path: String): String? = if (path.isEmpty() || path == "/") null else path.substringBeforeLast('/', "").ifEmpty { if (path.startsWith("/")) "/" else "" }
    fun isSame(one: String, other: String) = one == other

    // Moving there is only a change of name
    fun isSameStorage(one: String, other: String) = false
    fun read(path: String): InputStream

    // A new file: fails if there is one already. sync: closing waits until it is really on the storage.
    fun write(path: String, sync: Boolean = false): OutputStream
    fun makeFolder(path: String)

    // Never replaces anything. Throws OtherStorage.
    fun rename(from: String, to: String)

    // One file, one link or an empty folder
    fun remove(path: String)
    fun setTime(path: String, time: Long)

    // The names in this folder are really on the storage, not only on their way
    fun settle(folder: String) = Unit

    // -1: not known
    fun free(path: String): Long = -1

    // The largest file that can be there
    fun largest(path: String): Long = Long.MAX_VALUE
}

// For what is nice to have. If it fails, nothing is lost.
inline fun quietly(block: () -> Unit) {
    try {
        block()
    } catch (_: Exception) {
    }
}

// The hidden folder of the bin, on each storage
const val BIN = ".files-bin"

// Files that are being written. Not shown for two days. What was left behind by then shows up as a hidden file.
// The app never deletes it by itself: it could be the only copy, if a card was pulled out at the wrong moment.
private const val PART = ".files-part-"
private const val PART_AGE = 2 * 24 * 3600_000L

// For a file that is whole and only waits for its new name. Always shown, and says what it was, in case the app ends right then.
fun waitingName(name: String) = "waiting-" + Random.nextInt(Int.MAX_VALUE) + "-" + name.takeLast(60)

fun partName() = PART + System.currentTimeMillis() + "-" + Random.nextInt(Int.MAX_VALUE)
fun isPart(name: String) = name.startsWith(PART)
// Without a time it is not from this app, so it is shown
private fun isOldPart(name: String) = name.removePrefix(PART).substringBefore('-').toLongOrNull()?.let { System.currentTimeMillis() - it > PART_AGE } != false

// Phone and SD cards. storages: their top folders
class PhonePlace(private val storages: () -> List<String>) : Place {
    override val id = "phone"

    fun storageOf(path: String): String? = storages().filter { path == it || path.startsWith("$it/") }.maxByOrNull { it.length }

    override fun canChange(path: String) = true
    override fun hasBin(path: String) = storageOf(path).let { it != null && it != path }

    private fun at(path: String): Path = Paths.get(path)

    private fun itemOf(file: Path): Item? = try {
        val is_ = Files.readAttributes(file, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        val isLink = is_.isSymbolicLink
        val isFolder = if (isLink) Files.isDirectory(file) else is_.isDirectory
        Item(this, file.toString(), file.fileName?.toString() ?: "/", isFolder, if (isFolder) -1 else is_.size(), is_.lastModifiedTime().toMillis(), isLink)
    } catch (_: IOException) {
        // It went away meanwhile
        null
    }

    override fun list(path: String): List<Item> {
        val found = ArrayList<Item>()
        try {
            Files.newDirectoryStream(at(path)).use { files ->
                for (file in files) {
                    val name = file.fileName.toString()
                    when {
                        name == BIN -> Unit
                        isPart(name) && !isOldPart(name) -> Unit
                        else -> itemOf(file)?.let { found += it }
                    }
                }
            }
        } catch (e: DirectoryIteratorException) {
            throw e.cause ?: e
        }
        return found
    }

    override fun item(path: String): Item? = try {
        val file = at(path)
        Files.readAttributes(file, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        itemOf(file)
    } catch (_: NoSuchFileException) {
        null
    }

    override fun isSame(one: String, other: String) = one == other || try {
        Files.isSameFile(at(one), at(other))
    } catch (_: IOException) {
        false
    }

    override fun isSameStorage(one: String, other: String) = storageOf(one).let { it != null && it == storageOf(other) }

    override fun read(path: String): InputStream = Files.newInputStream(at(path))

    override fun write(path: String, sync: Boolean): OutputStream {
        // Fails if there is one
        Files.createFile(at(path))
        try {
            return object : FileOutputStream(path) {
                private var isClosed = false

                override fun close() {
                    if (isClosed) return
                    isClosed = true
                    try {
                        if (sync) fd.sync()
                    } finally {
                        super.close()
                    }
                }
            }
        } catch (e: IOException) {
            // Nobody else knows that it was made
            quietly { Files.deleteIfExists(at(path)) }
            throw e
        }
    }

    override fun makeFolder(path: String) {
        Files.createDirectory(at(path))
    }

    override fun rename(from: String, to: String) {
        if (Files.exists(at(to), NOFOLLOW_LINKS)) {
            // "photo.jpg" to "Photo.jpg": for the storage of a phone that is the same file
            if (from == to || !isSame(from, to)) throw Trouble(R.string.name_taken)
            val between = child(parent(to)!!, waitingName(from.substringAfterLast('/')))
            move(from, between)
            try {
                move(between, to)
            } catch (e: IOException) {
                move(between, from)
                throw e
            }
        } else {
            move(from, to)
        }
    }

    private fun move(from: String, to: String) {
        try {
            Files.move(at(from), at(to), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            throw OtherStorage()
        }
    }

    // In the place of an older one, at once: there is never a moment without the file
    fun replace(from: String, to: String) = move(from, to)

    override fun remove(path: String) = Files.delete(at(path))

    override fun setTime(path: String, time: Long) {
        Files.setLastModifiedTime(at(path), FileTime.fromMillis(time))
    }

    override fun settle(folder: String) = quietly { FileChannel.open(at(folder), StandardOpenOption.READ).use { it.force(true) } }

    override fun free(path: String) = File(path).usableSpace
    override fun largest(path: String) = storageOf(path)?.let { largestOn(it.substringAfterLast('/')) } ?: Long.MAX_VALUE
}

// Is it this folder, or something in it?
fun Place.isInside(path: String, folder: String): Boolean {
    var at: String? = path
    while (at != null) {
        if (isSame(at, folder)) return true
        at = parent(at)
    }
    return false
}
