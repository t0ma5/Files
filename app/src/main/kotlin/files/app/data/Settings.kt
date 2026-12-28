package files.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// Kept on disk; the pages that read a value are drawn again when it changes
class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var light by Saved(store, "light", false)
    var foldersFirst by Saved(store, "foldersFirst", true)
    var hidden by Saved(store, "hidden", false)
    var pictures by Saved(store, "pictures", true)
    var longNames by Saved(store, "longNames", true)
    var sort by Saved(store, "sort", Sort.NAME.name)

    // Where the app begins. Empty: the top folder of the phone
    var startFolder by Saved(store, "startFolder", "")
    var stars by Saved<Set<String>>(store, "stars", emptySet())

    // The last three folders something went to, one in each line
    var lastFolders by Saved(store, "lastFolders", "")

    // Folders of other apps, as tree addresses
    var places by Saved<Set<String>>(store, "places", emptySet())

    // The folders of the system are offered too
    var system by Saved(store, "system", false)

    var askedNotification by Saved(store, "askedNotification", false)

    val sorting get() = Sort.entries.find { it.name == sort } ?: Sort.NAME

    fun remember(folder: String) {
        lastFolders = (listOf(folder) + lastFolders.lines().filter { it.isNotEmpty() && it != folder }).take(3).joinToString("\n")
    }

    private val inFile = listOf("light", "foldersFirst", "hidden", "pictures", "longNames", "sort", "startFolder", "stars")

    fun export(): String {
        val all = store.all
        val values = JSONObject()
        for (name in inFile) when (val value = all[name]) {
            null -> Unit
            is Set<*> -> values.put(name, JSONArray(value.sortedBy { it.toString() }))
            else -> values.put(name, value)
        }
        return JSONObject().put("app", "files.app").put("version", 1).put("settings", values).toString(2)
    }

    // false: that is not such a file. Values of the wrong kind are left out.
    fun import(text: String): Boolean {
        val values = try {
            JSONObject(text).takeIf { it.optString("app") == "files.app" }?.getJSONObject("settings")
        } catch (_: JSONException) {
            null
        } ?: return false
        fun flag(name: String, set: (Boolean) -> Unit) = (values.opt(name) as? Boolean)?.let(set)
        flag("light") { light = it }
        flag("foldersFirst") { foldersFirst = it }
        flag("hidden") { hidden = it }
        flag("pictures") { pictures = it }
        flag("longNames") { longNames = it }
        (values.opt("sort") as? String)?.let { name -> if (Sort.entries.any { it.name == name }) sort = name }
        (values.opt("startFolder") as? String)?.let { startFolder = it }
        values.optJSONArray("stars")?.let { list -> stars = stars + (0 until list.length()).mapNotNull { list.opt(it) as? String } }
        return true
    }
}

private class Saved<T : Any>(private val store: SharedPreferences, private val name: String, first: T) : ReadWriteProperty<Any?, T> {
    @Suppress("UNCHECKED_CAST")
    private var value by mutableStateOf((store.all[name] as? T)?.takeIf { it::class == first::class || it is Set<*> && first is Set<*> } ?: first)

    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        this.value = value
        store.edit {
            when (value) {
                is Boolean -> putBoolean(name, value)
                is String -> putString(name, value)
                is Set<*> -> putStringSet(name, value.mapTo(HashSet()) { it.toString() })
                else -> error("Unknown kind of setting")
            }
        }
    }
}
