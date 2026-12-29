// Which folders were open, and how far a PDF was read. Kept as text.
package files.app.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// active: which of the two was in front
class OpenFolders(val folders: List<Where>, val active: Int)

fun openIn(text: String): OpenFolders? = try {
    val all = JSONObject(text)
    val folders = all.getJSONArray("folders").let { list -> (0 until list.length()).map { i -> list.getJSONObject(i).let { Where(it.getString("place"), it.getString("path")) } } }.take(2)
    if (folders.isEmpty()) null else OpenFolders(folders, all.optInt("active").coerceIn(folders.indices))
} catch (_: JSONException) {
    null
}

fun textOf(open: OpenFolders): String =
    JSONObject().put("active", open.active).put("folders", JSONArray(open.folders.map { JSONObject().put("place", it.place).put("path", it.path) })).toString()

// A folder or a file has a new place, with everything in it
class Move(val from: Where, val to: Where) {
    private val inside = from.path + "/"

    fun of(where: Where): Where = when {
        where.place != from.place -> where
        where.path == from.path -> to
        where.path.startsWith(inside) -> Where(to.place, to.path + where.path.substring(from.path.length))
        else -> where
    }
}

// One after the other, as it happened
fun List<Move>.placeOf(where: Where): Where = fold(where) { at, move -> move.of(at) }

// "phone:/storage/emulated/0/Download". The name of a place can have a ":" itself.
fun List<Move>.keyOf(key: String): String = fold(key) { at, move ->
    if (!at.startsWith(move.from.place + ":")) at else move.of(Where(move.from.place, at.substring(move.from.place.length + 1))).let { it.place + ":" + it.path }
}

private const val MOST_PAGES = 100

// The newest first. page: from 0
class LastPages(text: String) {
    private val all: List<Pair<String, Int>> = try {
        val list = JSONArray(text.ifEmpty { "[]" })
        (0 until list.length()).map { i -> list.getJSONObject(i).let { it.getString("file") to it.getInt("page") } }
    } catch (_: JSONException) {
        emptyList()
    }

    fun of(file: String) = all.find { it.first == file }?.second ?: 0
    fun with(file: String, page: Int) = write((if (page > 0) listOf(file to page) else emptyList()) + all.filter { it.first != file })

    // file: also a folder with all that is in it
    fun without(file: String) = write(all.filter { it.first != file && !it.first.startsWith("$file/") })

    // What was moved counts, not what was there before under that name
    fun moved(moves: List<Move>): String {
        val now = all.map { (file, page) -> Triple(moves.keyOf(file), page, moves.keyOf(file) != file) }
        return write(now.filter { one -> one.third || now.none { it.third && it.first == one.first } }.map { it.first to it.second })
    }

    private fun write(pages: List<Pair<String, Int>>) = JSONArray(pages.take(MOST_PAGES).map { JSONObject().put("file", it.first).put("page", it.second) }).toString()
}
