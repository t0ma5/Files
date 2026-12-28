// What is different between two folders, for example a folder and its backup
package files.app.data

import java.io.IOException
import java.io.InputStream
import kotlin.math.abs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class Difference { OTHER, ONLY_FIRST, ONLY_SECOND, UNREAD }

// folder: where it is below the two folders, "" at the top. A folder that is only on one side is one entry, not all of its files.
class Different(val kind: Difference, val folder: String, val first: Item?, val second: Item?)

class Compared(val found: List<Different>, val same: Int)

// Some storages only know every second second
internal const val NEAR = 2_000L

// trustsNewer: with the same size, a later date in the second folder counts as the same.
// Changes nothing. Links are left out, as nobody knows where they lead on the other side.
suspend fun compare(first: Place, firstPath: String, second: Place, secondPath: String, trustsNewer: Boolean = false, onCount: (Int) -> Unit = {}): Compared {
    val found = ArrayList<Different>()
    var same = 0
    var count = 0

    suspend fun look(one: String, other: String, folder: String) {
        currentCoroutineContext().ensureActive()
        // If one side can't be read, all of the other would look as if it were missing
        val left = inside(first, one)
        val right = inside(second, other)
        if (left == null || right == null) {
            found += Different(Difference.UNREAD, folder, if (left == null) itself(first, one) else null, if (right == null) itself(second, other) else null)
            return
        }
        for (name in (left.keys + right.keys).sortedWith { a, b -> compareNames(simple(a), simple(b)) }) {
            currentCoroutineContext().ensureActive()
            val a = left[name]
            val b = right[name]
            when {
                b == null -> found += Different(Difference.ONLY_FIRST, folder, a, null)
                a == null -> found += Different(Difference.ONLY_SECOND, folder, null, b)
                a.isFolder && b.isFolder -> look(a.path, b.path, if (folder.isEmpty()) name else "$folder/$name")
                a.isFolder != b.isFolder -> found += Different(Difference.OTHER, folder, a, b)
                else -> {
                    if (++count % 100 == 0) onCount(count)
                    when (isSame(a, b, trustsNewer)) {
                        true -> same++
                        false -> found += Different(Difference.OTHER, folder, a, b)
                        null -> found += Different(Difference.UNREAD, folder, a, b)
                    }
                }
            }
        }
    }
    look(firstPath, secondPath, "")
    return Compared(found, same)
}

// It can't be asked about: the drive may be gone
private fun itself(place: Place, path: String) = Item(place, path, path.substringAfterLast('/'), true, -1, -1)

private fun inside(place: Place, path: String): Map<String, Item>? = try {
    place.list(path).filter { !it.isLink }.associateBy { it.name }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

// null: one of them can't be read. With the same size and date they count as the same, or a large backup would take hours.
private suspend fun isSame(a: Item, b: Item, trustsNewer: Boolean): Boolean? {
    if (a.size >= 0 && b.size >= 0) {
        if (a.size != b.size) return false
        if (a.changed > 0 && b.changed > 0 && (abs(a.changed - b.changed) <= NEAR || trustsNewer && b.changed > a.changed)) return true
    }
    return try {
        a.place.read(a.path).use { one -> b.place.read(b.path).use { other -> isSame(one, other) } }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

private suspend fun isSame(a: InputStream, b: InputStream): Boolean {
    val one = ByteArray(128 * 1024)
    val other = ByteArray(128 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val length = fill(a, one)
        if (length != fill(b, other)) return false
        for (i in 0 until length) if (one[i] != other[i]) return false
        if (length < one.size) return true
    }
}

// A stream may give less than there is
private fun fill(input: InputStream, to: ByteArray): Int {
    var length = 0
    while (length < to.size) {
        val count = input.read(to, length, to.size - length)
        if (count < 0) break
        length += count
    }
    return length
}
