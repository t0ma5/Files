// Which folders got larger. The sizes are written down whenever "Used space" looks through the phone, at most once a day.
package files.app.data

import java.io.File
import java.io.IOException
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// Smaller ones only make the list long
const val LEAST_GROWN = 1_000_000L
private const val HOUR = 3600_000L
private const val DAY = 24 * HOUR

// By how much, with the path of the folder
class Grown(val since: Long, val folders: List<Pair<String, Long>>)

private class Sizes(val time: Long, val sizes: Map<String, Long>)

class SpaceBook(private val file: File) {
    // null: there is nothing to compare with yet. sizes: also the top folder of each storage
    @Synchronized
    fun look(sizes: Map<String, Long>, now: Long = System.currentTimeMillis()): Grown? {
        val all = read().filter { it.time <= now }
        // About a month ago, or what is there. From an hour ago nobody learns anything.
        val old = all.filter { now - it.time >= 20 * HOUR }.minByOrNull { abs(now - it.time - 30 * DAY) }
        if (all.none { now - it.time < 20 * HOUR }) {
            val kept = all.filter { now - it.time < 70 * DAY }.ifEmpty { all.takeLast(1) }
            quietly { write(kept + Sizes(now, sizes)) }
        }
        return old?.let { Grown(it.time, grown(it.sizes, sizes)) }
    }

    // Locked away: its name must not stay here
    @Synchronized
    fun forget(path: String) = change { all -> all.filterKeys { it != path && !it.startsWith("$path/") } }

    @Synchronized
    fun follow(moves: List<Move>) = change { all -> all.mapKeys { (path, _) -> moves.placeOf(Where("phone", path)).let { if (it.place == "phone") it.path else path } } }

    private fun change(how: (Map<String, Long>) -> Map<String, Long>) {
        val all = read()
        val new = all.map { Sizes(it.time, how(it.sizes)) }
        if (new.zip(all).any { (a, b) -> a.sizes != b.sizes }) try {
            write(new)
        } catch (_: IOException) {
            // An old name must not stay
            file.delete()
        }
    }

    private fun read(): List<Sizes> = try {
        val all = JSONArray(file.readText())
        (0 until all.length()).map { i ->
            val one = all.getJSONObject(i)
            val sizes = one.getJSONObject("sizes")
            Sizes(one.getLong("time"), sizes.keys().asSequence().associateWith { sizes.getLong(it) })
        }.sortedBy { it.time }
    } catch (_: IOException) {
        emptyList()
    } catch (_: JSONException) {
        emptyList()
    }

    private fun write(all: List<Sizes>) {
        val between = File(file.path + ".new")
        between.writeText(JSONArray(all.map { one -> JSONObject().put("time", one.time).put("sizes", JSONObject(one.sizes)) }).toString())
        if (!between.renameTo(file)) throw IOException("Can't write")
    }
}

// The one that grew most first. If nearly all of it is one folder inside, only that one is told.
fun grown(before: Map<String, Long>, now: Map<String, Long>): List<Pair<String, Long>> {
    // A card that was not in the phone then would be all new. tops: folders without one above them
    val tops = now.keys.filter { path -> path.substringBeforeLast('/') !in now }
    val known = tops.filter { it in before }
    val by = now.filterKeys { path -> known.any { path.startsWith("$it/") } }.mapValues { (path, size) -> size - (before[path] ?: 0) }.filterValues { it >= LEAST_GROWN }
    val most = HashMap<String, Long>()
    for ((path, size) in by) most.merge(path.substringBeforeLast('/'), size, ::maxOf)
    return by.filter { (path, size) -> (most[path] ?: 0) < size * 0.9 }.toList().sortedByDescending { it.second }
}
