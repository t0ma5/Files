// Checksums as download pages and "sha256sum" write them: compare a pasted one, check a list of them, make such a list
package files.app.data

import files.app.R
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.text.Normalizer
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

val SUM_KINDS = listOf("SHA-256", "SHA-512", "SHA-1", "MD5")

private val byLength = linkedMapOf(128 to "SHA-512", 64 to "SHA-256", 40 to "SHA-1", 32 to "MD5")

// About 100,000 files. It is held in the memory.
private const val LONGEST_LIST = 10_000_000

// All kinds at once, so the file is read only once
suspend fun sumsOf(item: Item, kinds: Collection<String>, onBytes: (Int) -> Unit = {}): Map<String, String> = item.place.read(item.path).use { input ->
    val digests = kinds.associateWith { MessageDigest.getInstance(it) }
    val buffer = ByteArray(128 * 1024)
    while (true) {
        coroutineContext.ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        for (digest in digests.values) digest.update(buffer, 0, count)
        onBytes(count)
    }
    digests.mapValues { hex(it.value) }
}

// A pasted text

// Not a part of a longer word, and not a name such as "d41d….zip"
private val alone = Regex("""(?<![0-9A-Za-z_./-])[0-9A-Fa-f]{32,128}(?![0-9A-Za-z_/-]|\.[0-9A-Za-z])""")

// They are as long as others, so they would look like a damaged file
private val unknownKind = Regex("""^(blake|sha-?3([-_(:=]|$)|sha-?512[-_/t]|ripemd|whirlpool|keccak|streebog|gost|sm3|xxh|b[23](sum)?[:=]?$)""", RegexOption.IGNORE_CASE)
private val inBrackets = Regex("""\(.*\)""")
private val spaces = Regex("""\s+""")

// before: what is written in front of a checksum. Names of files don't count.
private fun isUnknown(before: String) = before.replace(inBrackets, " ").split(spaces).any { '.' !in it && unknownKind.containsMatchIn(it) }
private val label = Regex("""^\s*(sha-?(1|256|512)|md5)\s*[:=]?\s*""", RegexOption.IGNORE_CASE)
private val between = Regex("""[\s:-]""")

// isSame, and the kind that was compared
class SumMatch(val isSame: Boolean, val kind: String)

// Only the best kind counts: who has the right SHA-256 has the right file. A whole list may be pasted, then one of them has to fit.
private fun compared(found: List<String>, sums: Map<String, String>): SumMatch? {
    val kinds = found.groupBy { byLength[it.length] }
    val kind = byLength.values.find { it in kinds && it in sums } ?: return null
    return SumMatch(kinds.getValue(kind).any { it.equals(sums[kind], ignoreCase = true) }, kind)
}

// "ab12…", "sha256:ab12…", "ab12…  file.apk", "SHA256 (file.apk) = ab12…", also in groups or over two lines. null: there is no whole checksum in it.
fun comparePasted(text: String, sums: Map<String, String>): SumMatch? {
    val found = ArrayList<String>()
    var end = 0
    for (one in alone.findAll(text)) {
        val before = text.substring(end, one.range.first).substringAfterLast('\n')
        if (one.value.length in byLength && !isUnknown(before)) found += one.value
        end = one.range.last + 1
    }
    val joined = text.replace(label, "").replace(between, "").takeIf { it.length in byLength && it.all { letter -> letter in '0'..'9' || letter in 'a'..'f' || letter in 'A'..'F' } }
    val whole = joined?.let { compared(listOf(it), sums) }
    val parts = compared(found, sums)
    return if (parts?.isSame == true) parts else whole ?: parts
}

// A list

private val listName = Regex(
    """(.+\.(sha-?(1|256|512)?(sums?)?|md5(sums?)?)|(.*[-_. ])?(sha-?(1|256|512)?-?sums?-?(1|256|512)?|md5-?sums?|checksums?([-_.]?sha-?(1|256|512)|[-_.]?md5)?))( \(\d+\))?(\.txt|\.asc)?""",
    RegexOption.IGNORE_CASE,
)

// "SHA256SUMS", "file.iso.sha256", "app_1.2_checksums.txt"
fun isSumFile(name: String) = listName.matches(name)

private val copyNumber = Regex(""" \(\d+\)$""")
private val ownEnding = Regex("""\.(sha-?(1|256|512)?(sums?)?|md5(sums?)?)$""", RegexOption.IGNORE_CASE)

// "file.iso" of "file.iso.sha256". null: the name doesn't say it
private fun fileOf(list: String): String? {
    val plain = list.replace(Regex("""\.(txt|asc)$""", RegexOption.IGNORE_CASE), "").replace(copyNumber, "")
    return plain.replace(ownEnding, "").takeIf { it != plain && it.isNotEmpty() }
}

class SumLine(val name: String, val kind: String, val hash: String)

// unread: lines that are something else
class SumList(val lines: List<SumLine>, val unread: Int)

// (?s): a name may have any letter in it
private val plainLine = Regex("""(?s)(\\?)(?:(?:sha-?(?:1|256|512)|md5):)?([0-9a-f]{32,128})(?: [ *]|[ \t]+\*?)(.+)""", RegexOption.IGNORE_CASE)
private val namedLine = Regex("""(?s)(\\?)([a-z0-9/-]+) ?\((.+)\) ?= ?([0-9a-f]+)\s*""", RegexOption.IGNORE_CASE)
private val bareLine = Regex("""(?:(?:sha-?(?:1|256|512)|md5):)?([0-9a-f]{32,128})\s*""", RegexOption.IGNORE_CASE)

private fun kindNamed(text: String) = when (text.uppercase().replace("-", "")) {
    "SHA512", "SHA2512" -> "SHA-512"
    "SHA256", "SHA2256" -> "SHA-256"
    "SHA1" -> "SHA-1"
    "MD5" -> "MD5"
    else -> null
}

private fun packed(name: String) = name.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")

private fun unpacked(name: String) = Regex("""(?s)\\(.)""").replace(name) { one ->
    when (val letter = one.groupValues[1]) {
        "n" -> "\n"
        "r" -> "\r"
        else -> letter
    }
}

// own: the name of the list. If there is only a checksum in it, that says which file is meant.
fun sumListOf(text: String, own: String): SumList {
    val found = ArrayList<SumLine>()
    var unread = 0
    var isSignature = false
    // One after the other: millions of empty lines would fill the memory
    for (raw in text.lineSequence()) {
        val line = raw.trimStart(' ', '\t')
        // A signed list has lines around it
        if (line.startsWith("-----")) {
            isSignature = line.startsWith("-----BEGIN PGP SIGNATURE")
            continue
        }
        if (isSignature || line.isBlank() || line.startsWith("#") || line.startsWith(";") || line.startsWith("Hash: ")) continue
        fun add(name: String?, hash: String, isPacked: Boolean, named: String?) {
            val kind = byLength[hash.length]
            if (name == null || kind == null || named != null && kindNamed(named) != kind) unread++ else found += SumLine(if (isPacked) unpacked(name) else name, kind, hash.lowercase())
        }
        val bare = bareLine.matchEntire(line)
        val plain = plainLine.matchEntire(line)
        val named = namedLine.matchEntire(line)
        when {
            bare != null -> add(fileOf(own), bare.groupValues[1], false, null)
            plain != null -> plain.groupValues.let { add(it[3], it[2], it[1].isNotEmpty(), null) }
            named != null -> named.groupValues.let { add(it[3], it[4], it[1].isNotEmpty(), it[2]) }
            else -> unread++
        }
    }
    return SumList(found, unread)
}

// The worst first. OTHER: not what the list says. GONE: not in this folder, which is normal if only one of many was downloaded.
enum class SumState { OTHER, UNREAD, GOOD, GONE }

// folder: below the one of the list
class SumChecked(val state: SumState, val item: Item, val folder: String)
class SumCheck(val files: List<SumChecked>, val unread: Int)

// Another program may write é in two parts, or change capital letters
private fun loose(name: String) = Normalizer.normalize(name, Normalizer.Form.NFC).lowercase()

private class Names(items: List<Item>) {
    private val exact = items.associateBy { it.name }
    private val alike = items.groupBy { loose(it.name) }
    fun find(name: String) = exact[name] ?: alike[loose(name)]?.singleOrNull()
}

private fun partsOf(name: String) = name.split('/').filter { it.isNotEmpty() && it != "." }

private suspend fun readList(list: Item): String {
    val out = ByteArrayOutputStream()
    list.place.read(list.path).use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            coroutineContext.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
            if (out.size() > LONGEST_LIST) throw Trouble(R.string.list_too_long)
        }
    }
    return textOf(out.toByteArray()).text
}

// Nothing outside the folder of the list is read, whatever is written in it. Links could lead there.
suspend fun checkSums(list: Item, onProgress: (done: Int, all: Int, part: Float) -> Unit = { _, _, _ -> }): SumCheck {
    val place = list.place
    val above = place.parent(list.path).orEmpty()
    val read = sumListOf(readList(list), list.name)
    val folders = HashMap<String, Names>()
    fun namesIn(folder: String) = folders.getOrPut(folder) { Names(place.list(folder)) }

    // Throws if a folder on the way can't be read
    fun find(name: String): Item? {
        val parts = partsOf(name)
        if (name.startsWith("/") || ".." in parts || parts.isEmpty()) return null
        var folder = above
        for (part in parts.dropLast(1)) folder = namesIn(folder).find(part)?.takeIf { it.isFolder && !it.isLink }?.path ?: return null
        return namesIn(folder).find(parts.last())?.takeIf { !it.isFolder && !it.isLink }
    }

    // If this fails, the drive is gone, and that says nothing about the files
    fun stillThere(why: Exception) {
        try {
            place.list(above)
        } catch (_: IOException) {
            throw Trouble(R.string.not_connected_note, why)
        } catch (_: SecurityException) {
            throw Trouble(R.string.not_connected_note, why)
        }
    }
    if (read.lines.isNotEmpty()) namesIn(above)

    val wanted = read.lines.groupBy { it.name }
    val done = LinkedHashMap<String, SumChecked>()
    fun add(state: SumState, item: Item, folder: String) {
        val old = done[item.key]
        if (old == null || state < old.state) done[item.key] = SumChecked(state, item, folder)
    }

    // A file can be in it with two names, such as "a" and "./a". It is read once.
    val todo = LinkedHashMap<String, Triple<Item, String, List<SumLine>>>()
    for ((name, lines) in wanted) {
        coroutineContext.ensureActive()
        // Written on Windows, or with more spaces
        val names = listOf(name, name.trim(), name.trim().replace('\\', '/')).distinct()
        var isClosed = false
        var item: Item? = null
        for (one in names) {
            try {
                item = find(one)
            } catch (e: IOException) {
                stillThere(e)
                isClosed = true
            } catch (e: SecurityException) {
                stillThere(e)
                isClosed = true
            }
            if (item != null) break
        }
        // "dist/app.apk" in "app.apk.sha256": the place is from the computer that made it
        val last = names.last().substringAfterLast('/')
        if (item == null && !isClosed && wanted.size == 1 && last == fileOf(list.name)) item = find(last)
        val parts = partsOf(names.last())
        val folder = parts.dropLast(1).joinToString("/")
        when {
            // It can't have its own checksum in it
            item != null && item.path == list.path -> Unit
            item != null -> todo[item.key] = todo[item.key]?.let { Triple(it.first, it.second, it.third + lines) } ?: Triple(item, folder, lines)
            else -> {
                val lost = Item(place, parts.fold(above) { at, part -> place.child(at, part) }, parts.lastOrNull() ?: name, false, -1, -1)
                add(if (isClosed) SumState.UNREAD else SumState.GONE, lost, folder)
            }
        }
    }

    val allBytes = todo.values.sumOf { it.first.size.coerceAtLeast(0) }.coerceAtLeast(1)
    var bytes = 0L
    todo.values.forEachIndexed { i, (item, folder, lines) ->
        // The best kind counts. A list that was only added to can have an old line, too.
        val kind = byLength.values.first { one -> lines.any { it.kind == one } }
        val state = try {
            val sums = sumsOf(item, listOf(kind)) {
                bytes += it
                onProgress(i + 1, todo.size, (bytes.toFloat() / allBytes).coerceAtMost(1f))
            }
            if (lines.any { it.kind == kind && it.hash == sums[kind] }) SumState.GOOD else SumState.OTHER
        } catch (e: IOException) {
            stillThere(e)
            SumState.UNREAD
        } catch (e: SecurityException) {
            stillThere(e)
            SumState.UNREAD
        }
        add(state, item, folder)
    }
    // Pulled out while the names were read, some of them are missing without an error
    if (done.values.any { it.state == SumState.GONE }) {
        val isThere = try {
            place.item(list.path) != null
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!isThere) throw Trouble(R.string.not_connected_note)
    }
    return SumCheck(done.values.sortedBy { it.state }, read.unread)
}

// As "sha256sum" writes it: a line break in a name is written as two letters, and the line begins with a backslash
fun sumLine(hash: String, name: String) = packed(name).let { (if (it == name) "" else "\\") + hash + "  " + it + "\n" }

private const val LIST = "SHA256SUMS"
private val ownList = Regex(LIST + """( \(\d+\))?""")

// files: how many are in it
class SumsMade(val path: String, val files: Int)

// The folder that the list of these is written into: a folder has its own in it, so it can go along to a drive
fun folderForSums(items: List<Item>): String = items.first().let { if (items.size == 1 && it.isFolder) it.path else it.place.parent(it.path).orEmpty() }

// All or nothing: a list without the files that can't be read would look as if they were not there
suspend fun makeSums(items: List<Item>, onProgress: (done: Int, all: Int, part: Float) -> Unit = { _, _, _ -> }): SumsMade {
    val place = items.first().place
    val folder = folderForSums(items)
    val files = ArrayList<Pair<String, Item>>()
    var length = 0L
    suspend fun add(item: Item, name: String) {
        coroutineContext.ensureActive()
        if (item.isFolder) {
            if (item.isLink) throw Trouble(R.string.no_links_in_list)
            for (one in place.list(item.path)) add(one, "$name/${one.name}")
            return
        }
        files += name to item
        length += 68 + packed(name).toByteArray().size
        if (length > LONGEST_LIST) throw Trouble(R.string.list_too_long)
    }
    // Those made earlier are not a part of what they describe
    if (items.size == 1 && items[0].isFolder) for (one in place.list(folder)) { if (one.isFolder || !ownList.matches(one.name)) add(one, one.name) } else for (item in items) add(item, item.name)
    if (files.isEmpty()) throw Trouble(R.string.no_files_in_it)
    files.sortBy { it.first }
    val allBytes = files.sumOf { it.second.size.coerceAtLeast(0) }.coerceAtLeast(1)
    var bytes = 0L
    val text = StringBuilder()
    files.forEachIndexed { i, (name, item) ->
        val hash = sumsOf(item, listOf("SHA-256")) {
            bytes += it
            onProgress(i + 1, files.size, (bytes.toFloat() / allBytes).coerceAtMost(1f))
        }
        text.append(sumLine(hash.getValue("SHA-256"), name))
    }
    val name = if (items.size == 1 && !items[0].isFolder) items[0].name + ".sha256" else LIST
    return SumsMade(beside(place, folder, name) { _, write -> write(true).use { it.write(text.toString().toByteArray()) } }, files.size)
}
