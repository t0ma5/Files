// What files are called: allowed names, new names, many names at once
package files.app.data

import androidx.annotation.StringRes
import files.app.R

// Phones and SD cards don't take these
private const val FORBIDDEN = "\"*/:<>?\\|"
private const val LONGEST = 255

@StringRes
fun problemWith(name: String): Int? = when {
    name.isBlank() || name == "." || name == ".." -> R.string.name_empty
    name.any { it in FORBIDDEN || it.code < 32 || it.code == 127 } -> R.string.name_forbidden
    name.toByteArray().size > LONGEST -> R.string.name_long
    name == BIN || isPart(name) -> R.string.name_reserved
    else -> null
}

// "photo.tar.gz" to "photo" and ".tar.gz"
fun splitName(name: String, isFolder: Boolean = false): Pair<String, String> {
    if (isFolder) return name to ""
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || dot == name.length - 1) return name to ""
    val before = name.substring(0, dot)
    val at = if (before.length > 4 && before.endsWith(".tar", ignoreCase = true)) dot - 4 else dot
    return name.substring(0, at) to name.substring(at)
}

fun endingOf(name: String) = splitName(name).second.substringAfterLast('.').lowercase()

private val numbered = Regex("(.*) [(]([0-9]{1,6})[)]")

// "photo.jpg", "photo (2).jpg", "photo (3).jpg"
fun freeName(name: String, isFolder: Boolean, isTaken: (String) -> Boolean): String {
    if (!isTaken(name)) return name
    val (start, ending) = splitName(name, isFolder)
    val match = numbered.matchEntire(start)
    val word = match?.groupValues?.get(1) ?: start
    var number = (match?.groupValues?.get(2)?.toInt() ?: 1) + 1
    while (true) {
        val end = " ($number)$ending"
        val next = shorten(word, LONGEST - end.toByteArray().size) + end
        if (!isTaken(next)) return next
        number++
    }
}

fun Place.freeName(folder: String, name: String, isFolder: Boolean) = freeName(name, isFolder) { item(child(folder, it)) != null }

// So many bytes at most, without cutting a letter in half
private fun shorten(text: String, bytes: Int): String {
    var short = text
    while (short.toByteArray().size > bytes) short = short.dropLast(if (short.length > 1 && short.last().isLowSurrogate()) 2 else 1)
    return short
}

// Many names at once
sealed interface NewNames {
    // "Lapland 1.jpg", "Lapland 2.jpg"; with zeros, so other programs sort them well: "Lapland 01.jpg"
    class Numbered(val word: String, val first: Int) : NewNames
    class Replaced(val find: String, val by: String) : NewNames
}

fun newNames(items: List<Item>, how: NewNames): List<String> = when (how) {
    is NewNames.Numbered -> {
        val width = (how.first + items.size - 1).toString().length
        items.mapIndexed { i, item -> listOf(how.word.trim(), (how.first + i).toString().padStart(width, '0')).filter { it.isNotEmpty() }.joinToString(" ") + splitName(item.name, item.isFolder).second }
    }
    is NewNames.Replaced -> items.map { item ->
        val (start, ending) = splitName(item.name, item.isFolder)
        if (how.find.isEmpty()) item.name else start.replace(how.find, how.by, ignoreCase = true) + ending
    }
}

// others: names in the folder that don't change. Compared without case, as phones do.
@StringRes
fun problemWithAll(names: List<String>, others: Collection<String>): Int? {
    names.firstNotNullOfOrNull(::problemWith)?.let { return it }
    val small = names.map { it.lowercase() }
    val taken = others.mapTo(HashSet()) { it.lowercase() }
    return if (small.toSet().size < small.size || small.any { it in taken }) R.string.names_double else null
}

// Names out of an archive come from strangers. null: it would leave the folder.
fun safePath(path: String): String? {
    val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
    if (parts.isEmpty() || parts.any { it.trim() == ".." }) return null
    return parts.joinToString("/") { part ->
        val clean = part.map { if (it in FORBIDDEN || it.code < 32 || it.code == 127) '_' else it }.joinToString("")
        // The names of the app itself, which it would hide
        val own = if (clean == BIN || isPart(clean)) "_$clean" else clean
        val (start, ending) = splitName(own)
        if (own.toByteArray().size <= LONGEST) own else shorten(start, (LONGEST - ending.toByteArray().size).coerceAtLeast(1)) + shorten(ending, LONGEST - 1)
    }
}
