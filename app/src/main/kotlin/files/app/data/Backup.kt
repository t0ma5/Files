// A folder and its backup in another one. Only in one direction, and nothing in the backup is ever deleted.
package files.app.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// place: the id of a Place, so it is found again after a restart
data class Where(val place: String, val path: String)

// last: when everything was in the backup for the last time. 0: never
class BackupPair(val from: Where, val to: Where, val last: Long, val check: Boolean) {
    val key get() = listOf(from.place, from.path, to.place, to.path).joinToString("\n")
}

fun backupsIn(text: String): List<BackupPair> = try {
    val all = if (text.isEmpty()) JSONArray() else JSONArray(text)
    (0 until all.length()).map { i ->
        val one = all.getJSONObject(i)
        fun where(name: String) = one.getJSONObject(name).let { Where(it.getString("place"), it.getString("path")) }
        BackupPair(where("from"), where("to"), one.optLong("last"), one.optBoolean("check", true))
    }
} catch (_: JSONException) {
    emptyList()
}

fun textOf(pairs: List<BackupPair>): String {
    fun where(one: Where) = JSONObject().put("place", one.place).put("path", one.path)
    return JSONArray(pairs.map { JSONObject().put("from", where(it.from)).put("to", where(it.to)).put("last", it.last).put("check", it.check) }).toString()
}

// newer: changed in the backup later than in the original, so nobody knows which one is right
// left: a file on one side and a folder on the other, or not readable. Nothing is done with these.
class BackupPlan(val new: List<Different>, val changed: List<Different>, val newer: List<Different>, val left: List<Different>) {
    val isDone get() = new.isEmpty() && changed.isEmpty() && newer.isEmpty() && left.isEmpty()
}

fun planOf(compared: Compared): BackupPlan {
    val new = ArrayList<Different>()
    val changed = ArrayList<Different>()
    val newer = ArrayList<Different>()
    val left = ArrayList<Different>()
    for (one in compared.found) {
        val from = one.first
        val to = one.second
        when (one.kind) {
            Difference.ONLY_FIRST -> new += one
            // It stays there
            Difference.ONLY_SECOND -> Unit
            Difference.UNREAD -> left += one
            Difference.OTHER -> when {
                from == null || to == null || from.isFolder || to.isFolder -> left += one
                // Without dates nobody can tell either
                from.changed <= 0 || to.changed <= 0 || to.changed > from.changed + NEAR -> newer += one
                else -> changed += one
            }
        }
    }
    return BackupPlan(new, changed, newer, left)
}
