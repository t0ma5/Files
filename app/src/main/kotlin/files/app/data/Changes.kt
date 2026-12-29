// What was moved, renamed or deleted lately, and where it went. Only in the app's own storage, and only names, never what is in the files.
package files.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// DELETED: it is in the bin. GONE: for good
enum class Did { MOVED, COPIED, RENAMED, DELETED, GONE, RESTORED }

// Where it was and where it is now, with its name. null: nowhere
data class Thing(val from: Where?, val to: Where?) {
    val name get() = (to ?: from)?.path.orEmpty().substringAfterLast('/')
}

// more: how many were not written down
data class Change(val id: Long, val time: Long, val did: Did, val things: List<Thing>, val more: Int = 0, val isUndone: Boolean = false)

private const val MOST_CHANGES = 300
private const val MOST_THINGS = 50

class Changes(private val file: File, private val scope: CoroutineScope) {
    var all by mutableStateOf<List<Change>>(emptyList())
        private set

    // One after the other
    private val line = Dispatchers.IO.limitedParallelism(1)
    private val number = AtomicLong(System.currentTimeMillis())

    init {
        scope.launch(line) { all = read() }
    }

    // isPrivate: if it can't be written, the old file must not stay either
    private fun change(isPrivate: Boolean = false, how: (List<Change>) -> List<Change>) = scope.launch(line) {
        val new = how(all)
        if (new != all) {
            all = new
            try {
                write(new)
            } catch (_: IOException) {
                if (isPrivate) file.delete()
            }
        }
    }

    // Gives back its number
    fun add(did: Did, things: List<Thing>): Long {
        val id = number.incrementAndGet()
        if (things.isNotEmpty()) change { listOf(Change(id, System.currentTimeMillis(), did, things.take(MOST_THINGS), (things.size - MOST_THINGS).coerceAtLeast(0))) + it.take(MOST_CHANGES - 1) }
        return id
    }

    fun undone(ids: List<Long>) = change { all -> all.map { if (it.id in ids) it.copy(isUndone = true) else it } }
    fun clear() = change(isPrivate = true) { emptyList() }

    // Locked away: its name must not stay here, also not under the places and names it had before
    suspend fun forget(where: Where) = change(isPrivate = true) { all -> all.without(where) }.join()

    private fun read(): List<Change> = try {
        val all = JSONArray(file.readText())
        (0 until all.length()).mapNotNull { i -> changeIn(all.getJSONObject(i)) }
    } catch (_: IOException) {
        emptyList()
    } catch (_: JSONException) {
        emptyList()
    }

    private fun write(all: List<Change>) {
        val between = File(file.path + ".new")
        between.writeText(jsonOf(all))
        if (!between.renameTo(file)) throw IOException("Can't write")
    }
}

private fun changeIn(one: JSONObject): Change? {
    val did = Did.entries.find { it.name == one.optString("did") } ?: return null
    fun where(thing: JSONObject, name: String) = thing.optJSONObject(name)?.let { Where(it.getString("place"), it.getString("path")) }
    val things = one.getJSONArray("things").let { list -> (0 until list.length()).map { i -> list.getJSONObject(i).let { Thing(where(it, "from"), where(it, "to")) } } }
    return Change(one.getLong("id"), one.getLong("time"), did, things, one.optInt("more"), one.optBoolean("undone"))
}

private fun jsonOf(all: List<Change>): String {
    fun where(one: Where?) = one?.let { JSONObject().put("place", it.place).put("path", it.path) }
    return JSONArray(all.map { one ->
        JSONObject().put("id", one.id).put("time", one.time).put("did", one.did.name).put("more", one.more).put("undone", one.isUndone)
            .put("things", JSONArray(one.things.map { JSONObject().put("from", where(it.from)).put("to", where(it.to)) }))
    }).toString()
}

private fun Where.isIn(folder: Where) = place == folder.place && (path == folder.path || path.startsWith(folder.path + "/"))

// From the newest to the oldest, as each one says what it was called before
fun List<Change>.without(where: Where): List<Change> {
    val names = LinkedHashSet<Where>().apply { add(where) }
    return mapNotNull { change ->
        val left = change.things.filter { thing ->
            val before = HashSet<Where>()
            var isIt = false
            for (name in names) {
                if (thing.to != null && thing.to.isIn(name)) {
                    isIt = true
                    thing.from?.let { before += it }
                } else if (thing.to != null && thing.from != null && name.isIn(thing.to)) {
                    // It was in a folder that had another name
                    before += Where(thing.from.place, thing.from.path + name.path.substring(thing.to.path.length))
                }
                if (thing.from != null && thing.from.isIn(name)) isIt = true
            }
            names += before
            !isIt
        }
        if (left.isEmpty() && change.more == 0) null else change.copy(things = left)
    }
}
