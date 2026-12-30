// Looking through many folders: search, new files, what needs the space, duplicates
package files.app.data

import android.content.ContentResolver
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

enum class Sort { NAME, NEWEST, LARGEST, KIND }

// "Photo 9" before "Photo 10", and é like e
private val byName = Comparator<Item> { a, b ->
    val order = compareNames(simple(a.name), simple(b.name))
    if (order != 0) order else a.name.compareTo(b.name)
}

fun compareNames(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i] in '0'..'9' && b[j] in '0'..'9') {
            val from = i
            val start = j
            while (i < a.length && a[i] in '0'..'9') i++
            while (j < b.length && b[j] in '0'..'9') j++
            val one = a.substring(from, i).trimStart('0')
            val other = b.substring(start, j).trimStart('0')
            val order = if (one.length != other.length) one.length - other.length else one.compareTo(other)
            if (order != 0) return order
        } else {
            if (a[i] != b[j]) return a[i].compareTo(b[j])
            i++
            j++
        }
    }
    return (a.length - i) - (b.length - j)
}

// Where somebody is in a sorted list: "L", "March 2025", "1.2 GB", "PDF". null: nothing is known
fun markOf(item: Item, sort: Sort, folders: String): String? = when (sort) {
    // As it is sorted: é is with e
    Sort.NAME -> simple(item.name).ifEmpty { null }?.let { String(Character.toChars(it.codePointAt(0))).uppercase() }
    Sort.NEWEST -> if (item.changed > 0) monthText(item.changed) else null
    Sort.LARGEST -> if (item.isFolder) folders else if (item.size >= 0) sizeText(item.size) else null
    Sort.KIND -> if (item.isFolder) folders else endingOf(item.name).uppercase().ifEmpty { null }
}

fun sorted(items: List<Item>, sort: Sort, foldersFirst: Boolean): List<Item> {
    val order: Comparator<Item> = when (sort) {
        Sort.NAME -> byName
        Sort.NEWEST -> compareByDescending<Item> { it.changed }.then(byName)
        Sort.LARGEST -> compareByDescending<Item> { it.size }.then(byName)
        Sort.KIND -> compareBy<Item> { endingOf(it.name) }.then(byName)
    }
    return items.sortedWith(if (foldersFirst) compareByDescending<Item> { it.isFolder }.then(order) else order)
}

// Everything below a folder, folders before what is in them. What can't be read is left out. Links are not followed.
suspend fun walk(place: Place, folder: String, hidden: Boolean, visit: suspend (Item) -> Unit) {
    coroutineContext.ensureActive()
    val items = try {
        place.list(folder)
    } catch (_: IOException) {
        return
    } catch (_: SecurityException) {
        return
    }
    for (item in items) {
        if (!hidden && item.name.startsWith(".")) continue
        visit(item)
        if (item.isFolder && !item.isLink) walk(place, item.path, hidden, visit)
    }
}

private const val MOST_FOUND = 5_000

// Larger ones are logs and data. Reading all of them would take minutes.
private const val MOST_TEXT = 2_000_000

// line: where the words are, if they are in the text and not in the name
class Found(val item: Item, val line: String? = null)

// inTexts: the words may also be in the file
class SearchFor(val words: String, val kind: Kind? = null, val largerThan: Long = 0, val since: Long = 0, val inTexts: Boolean = false) {
    val isEmpty get() = words.isBlank() && kind == null && largerThan == 0L && since == 0L
    private val parts = words.trim().split(' ').filter { it.isNotEmpty() }

    private fun fits(item: Item) =
        (kind == null || !item.isFolder && kindOf(item.name) == kind) &&
        (largerThan == 0L || !item.isFolder && item.size > largerThan) &&
        (since == 0L || item.changed >= since)

    fun find(item: Item): Found? = when {
        !fits(item) -> null
        parts.all { places(item.name, it).isNotEmpty() } -> Found(item)
        inTexts && item.place !is ArchivePlace && !item.isFolder && !item.isLink && isText(item.name) && item.size in 1..MOST_TEXT -> lineIn(item)?.let { Found(item, it) }
        else -> null
    }

    private fun lineIn(item: Item): String? {
        val text = try {
            item.place.read(item.path).use(::readText).text
        } catch (_: IOException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        // Not a text at all, whatever its name says
        if (0.toChar() in text) return null
        val first = firstPlaces(text, parts)?.firstOrNull() ?: return null
        val start = text.lastIndexOf('\n', (first.first - 1).coerceAtLeast(0)).let { if (first.first == 0) 0 else it + 1 }
        val end = text.indexOf('\n', first.first).let { if (it < 0) text.length else it }
        // A long line begins a little before the word
        val from = if (first.first - start > 40) first.first - 30 else start
        return (if (from > start) "…" else "") + text.substring(from, minOf(end, from + 120)).trim()
    }
}

// onFound gets everything so far, now and then
suspend fun search(place: Place, folders: List<String>, wanted: SearchFor, hidden: Boolean, onFound: suspend (List<Found>) -> Unit) {
    val found = ArrayList<Found>()
    var told = 0L
    for (folder in folders) {
        walk(place, folder, hidden) { item ->
            val one = if (found.size < MOST_FOUND) wanted.find(item) else null
            if (one != null) {
                found += one
                val now = System.nanoTime()
                if (now - told > 200_000_000) {
                    told = now
                    onFound(found.toList())
                }
            }
        }
    }
    onFound(found.toList())
}

private const val MOST_RECENT = 1_000

// Android's index knows them at once. While it is empty, the folders are looked through.
suspend fun recent(resolver: ContentResolver, phone: PhonePlace, storages: List<String>, since: Long): List<Item> {
    val paths = indexed(resolver, since)
    val found = if (!paths.isNullOrEmpty()) {
        paths.filter { path -> path.split('/').none { it.startsWith(".") } && "/Android/data/" !in path && "/Android/obb/" !in path }
            .mapNotNull { runCatching { phone.item(it) }.getOrNull() }.filter { !it.isFolder }
    } else {
        ArrayList<Item>().apply {
            for (storage in storages) walk(phone, storage, hidden = false) { if (!it.isFolder && it.changed >= since) add(it) }
        }
    }
    return found.sortedByDescending { it.changed }.take(MOST_RECENT)
}

private fun indexed(resolver: ContentResolver, since: Long): List<String>? {
    @Suppress("DEPRECATION")
    val data = FileColumns.DATA
    val how = Bundle().apply {
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${FileColumns.DATE_MODIFIED} >= ? AND ${FileColumns.MIME_TYPE} IS NOT NULL")
        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf((since / 1000).toString()))
        putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${FileColumns.DATE_MODIFIED} DESC")
        putInt(ContentResolver.QUERY_ARG_LIMIT, 2 * MOST_RECENT)
    }
    return try {
        resolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf(data), how, null)?.use { cursor ->
            ArrayList<String>().apply { while (cursor.moveToNext()) cursor.getString(0)?.let { add(it) } }
        }
    } catch (_: RuntimeException) {
        null
    }
}

// Looked at once for "Used space", large files and duplicates
// empty: folders without any file below them, only the uppermost ones
// sizes: of the folders near the top, by path, and of the top folders themselves
class Scan(val files: List<Item>, val folders: List<Pair<Item, Long>>, val kinds: Map<Kind, Long>, val empty: List<Item> = emptyList(), val sizes: Map<String, Long> = emptyMap())

private const val DEEP = 4

private const val MOST_LARGE = 200

// Something is being written into it, or was cut off. The list of the folder doesn't show that.
private fun holdsParts(folder: String) = File(folder).list().orEmpty().any(::isPart)

suspend fun scan(place: Place, top: List<String>, onCount: (Int) -> Unit): Scan {
    val files = ArrayList<Item>()
    val folders = ArrayList<Pair<Item, Long>>()

    val empty = ArrayList<Item>()
    // Those in which something was found, or that could not be read
    val used = HashSet<String>()

    suspend fun add(folder: String, self: Item? = null): Long {
        coroutineContext.ensureActive()
        val items = try {
            place.list(folder)
        } catch (_: IOException) {
            used += folder
            return 0
        } catch (_: SecurityException) {
            used += folder
            return 0
        }
        var size = 0L
        val without = ArrayList<Item>()
        for (item in items) {
            if (item.isLink || !item.isFolder) used += folder
            if (item.isLink) continue
            size += if (item.isFolder) {
                add(item.path, item).also {
                    folders += item to it
                    if (item.path in used || !canGo(item, top) || holdsParts(item.path)) used += folder else without += item
                }
            } else {
                files += item
                if (files.size % 500 == 0) onCount(files.size)
                item.size
            }
        }
        // Otherwise the whole folder is empty, and the one above decides
        if (folder in used || self == null || !canGo(self, top)) empty += without
        return size
    }
    val sizes = HashMap<String, Long>()
    for (folder in top) sizes[folder] = add(folder)
    for ((folder, size) in folders) if (size >= LEAST_GROWN && top.any { folder.path.startsWith("$it/") && folder.path.count { letter -> letter == '/' } - it.count { letter -> letter == '/' } <= DEEP }) sizes[folder.path] = size
    val kinds = files.groupingBy { kindOf(it.name) }.fold(0L) { sum, item -> sum + item.size }
    return Scan(files, folders.sortedByDescending { it.second }.take(MOST_LARGE), kinds, empty, sizes)
}

fun Scan.largest() = files.sortedByDescending { it.size }.take(MOST_LARGE)

private const val SAMPLE = 8 * 1024

// Files that are the same byte for byte, after the one of Gallery. Each group begins with the oldest.
suspend fun findDuplicates(files: List<Item>, onProgress: (Float) -> Unit = {}): List<List<Item>> {
    // Only files of the same size have to be read, and most of those only in part
    val sameSize = files.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }
    val found = ArrayList<List<Item>>()
    sameSize.forEachIndexed { i, group ->
        onProgress(i.toFloat() / sameSize.size)
        for (alike in splitBy(group, ::sampleOf)) found += splitBy(alike) { hashOf(it, "SHA-256") }
    }
    return found.map { group -> group.sortedWith(compareBy({ it.changed }, { it.path.length }, { it.path })) }.sortedByDescending { it[0].size * (it.size - 1) }
}

private suspend fun splitBy(items: List<Item>, key: suspend (Item) -> String): List<List<Item>> {
    val groups = LinkedHashMap<String, ArrayList<Item>>()
    for (item in items) {
        coroutineContext.ensureActive()
        try {
            groups.getOrPut(key(item)) { ArrayList() } += item
        } catch (_: IOException) {
            // Can't be read, so nobody knows
        }
    }
    return groups.values.filter { it.size > 1 }
}

// The beginning is enough to tell most apart
private suspend fun sampleOf(item: Item): String = item.place.read(item.path).use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(SAMPLE)
    var length = 0
    while (length < SAMPLE) {
        val count = input.read(buffer, length, SAMPLE - length)
        if (count < 0) break
        length += count
    }
    digest.update(buffer, 0, length)
    hex(digest)
}

suspend fun hashOf(item: Item, kind: String): String = sumsOf(item, listOf(kind)).getValue(kind)

fun hex(digest: MessageDigest) = digest.digest().joinToString("") { "%02x".format(it) }

// Android/data and Android/obb: closed even with access to all files
fun isClosed(path: String, storages: List<String>) = storages.any { storage ->
    listOf("data", "obb").any { path.startsWith("$storage/Android/$it", ignoreCase = true) && (path.length == "$storage/Android/$it".length || path["$storage/Android/$it".length] == '/') }
}

