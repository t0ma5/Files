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

private const val PHONE = "phone"

// Kept on disk; the pages that read a value are drawn again when it changes
class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var light by Saved(store, "light", false)
    var foldersFirst by Saved(store, "foldersFirst", true)
    var hidden by Saved(store, "hidden", false)
    var pictures by Saved(store, "pictures", true)
    var longNames by Saved(store, "longNames", true)
    var twoColumns by Saved(store, "twoColumns", false)
    var sort by Saved(store, "sort", Sort.NAME.name)

    // Where the app begins. Empty: the top folder of the phone
    var startFolder by Saved(store, "startFolder", "")

    // Favorites: paths of files and folders on the phone and on cards
    var stars by Saved<Set<String>>(store, "stars", emptySet())

    fun dropFavorites(paths: Set<String>) {
        val left = stars - paths
        if (left.size < stars.size) stars = left
    }

    // Where the app was left: always kept, but only used when "reopen" is on
    var reopen by Saved(store, "reopen", false)
    var open by Saved(store, "open", "")

    // Markdown as it is meant to look
    var formatted by Saved(store, "formatted", true)

    // How far each PDF was read
    private var pages by Saved(store, "pages", "")
    fun pageOf(file: String) = LastPages(pages).of(file)
    fun keepPage(file: String, page: Int) {
        pages = LastPages(pages).with(file, page)
    }

    // Where each film was stopped, in milliseconds. 0: from the beginning
    private var times by Saved(store, "times", "")
    fun timeOf(film: String) = LastPages(times).of(film)
    fun keepTime(film: String, time: Int) {
        if (time != timeOf(film)) times = LastPages(times).with(film, time)
    }

    fun forgetPages(file: String) {
        pages = LastPages(pages).without(file)
        times = LastPages(times).without(file)
    }

    // It was locked away: nothing about it stays, also not in the file that "Export settings" makes
    fun forget(path: String) {
        fun isIt(one: String) = one == path || one.startsWith("$path/")
        fun isIt(one: Where) = one.place == PHONE && isIt(one.path)
        stars = stars.filterNotTo(HashSet()) { isIt(it) }
        if (isIt(startFolder)) startFolder = ""
        lastFolders = lastFolders.lines().filterNot { isIt(it) }.joinToString("\n")
        sorts = sorts.filterNotTo(HashSet()) { isIt(it.substringAfter('|').removePrefix("$PHONE:")) }
        forgetPages("$PHONE:$path")
        if (openIn(open)?.folders.orEmpty().any { isIt(it) }) open = ""
        val pairs = backups
        val left = pairs.filterNot { isIt(it.from) || isIt(it.to) }
        if (left.size < pairs.size) backupText = textOf(left)
    }

    // Folders, PDFs and favorites have a new name or place: what is remembered about them goes along
    fun follow(moves: List<Move>) {
        if (moves.isEmpty()) return
        fun pathOf(old: String) = moves.placeOf(Where(PHONE, old)).let { if (it.place == PHONE) it.path else old }
        fun <T> change(before: T, after: T, set: (T) -> Unit) {
            if (before != after) set(after)
        }
        change(stars, stars.mapTo(HashSet()) { pathOf(it) }) { stars = it }
        change(startFolder, pathOf(startFolder)) { startFolder = it }
        change(lastFolders, lastFolders.lines().map { pathOf(it) }.distinct().joinToString("\n")) { lastFolders = it }
        if (pages.isNotEmpty()) change(pages, LastPages(pages).moved(moves)) { pages = it }
        if (times.isNotEmpty()) change(times, LastPages(times).moved(moves)) { times = it }
        openIn(open)?.let { now -> change(open, textOf(OpenFolders(now.folders.map(moves::placeOf), now.active))) { open = it } }
        // What was moved counts, not what was there before under that name
        val (moved, same) = sorts.map { it to it.substringBefore('|') + "|" + moves.keyOf(it.substringAfter('|')) }.partition { (old, new) -> old != new }
        val taken = moved.mapTo(HashSet()) { (_, new) -> new.substringAfter('|') }
        if (moved.isNotEmpty()) sorts = (moved.map { it.second } + same.map { it.second }.filter { it.substringAfter('|') !in taken }).toSet()
        val pairs = backups
        if (pairs.isNotEmpty()) change(backupText, textOf(pairs.map { it.copy(from = moves.placeOf(it.from), to = moves.placeOf(it.to)) }.distinctBy { it.key })) { backupText = it }
    }

    // The last three folders something went to, one in each line
    var lastFolders by Saved(store, "lastFolders", "")

    // Folders of other apps, as tree addresses
    var places by Saved<Set<String>>(store, "places", emptySet())

    // The folders of the system are offered too
    var system by Saved(store, "system", false)

    var askedNotification by Saved(store, "askedNotification", false)

    // A line on the first page when a backup is a month old
    var reminds by Saved(store, "reminds", true)

    // "Last changes"
    var writesDown by Saved(store, "writesDown", true)

    // Copies are read again and compared
    var check by Saved(store, "check", false)

    // Folders with a sorting of their own: "NEWEST|phone:/storage/emulated/0/Download"
    var sorts by Saved<Set<String>>(store, "sorts", emptySet())
    private var backupText by Saved(store, "backups", "")

    val backups get() = backupsIn(backupText)

    fun saveBackup(pair: BackupPair) {
        val all = backups
        backupText = textOf(if (all.any { it.key == pair.key }) all.map { if (it.key == pair.key) pair else it } else all + pair)
    }

    fun forgetBackup(pair: BackupPair) {
        backupText = textOf(backups.filter { it.key != pair.key })
    }

    private fun ownSorting(folder: String) = sorts.find { it.substringAfter('|') == folder }?.let { own -> Sort.entries.find { it.name == own.substringBefore('|') } }
    fun hasOwnSorting(folder: String) = ownSorting(folder) != null
    fun sortingOf(folder: String) = ownSorting(folder) ?: sorting

    // isOwn: only for this folder
    fun sortBy(folder: String, new: Sort, isOwn: Boolean) {
        val others = sorts.filterTo(HashSet()) { it.substringAfter('|') != folder }
        sorts = if (isOwn) others + (new.name + "|" + folder) else others
        if (!isOwn) sort = new.name
    }

    val sorting get() = Sort.entries.find { it.name == sort } ?: Sort.NAME

    fun remember(folder: String) {
        lastFolders = (listOf(folder) + lastFolders.lines().filter { it.isNotEmpty() && it != folder }).take(3).joinToString("\n")
    }

    private val inFile = listOf("light", "foldersFirst", "hidden", "pictures", "longNames", "sort", "startFolder", "stars", "check", "sorts", "reopen", "formatted", "reminds", "writesDown", "twoColumns")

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
        flag("twoColumns") { twoColumns = it }
        flag("check") { check = it }
        flag("reopen") { reopen = it }
        flag("formatted") { formatted = it }
        flag("reminds") { reminds = it }
        flag("writesDown") { writesDown = it }
        (values.opt("sort") as? String)?.let { name -> if (Sort.entries.any { it.name == name }) sort = name }
        (values.opt("startFolder") as? String)?.let { startFolder = it }
        values.optJSONArray("stars")?.let { list -> stars = stars + (0 until list.length()).mapNotNull { list.opt(it) as? String }.filter { it.startsWith("/") && '\u0000' !in it } }
        values.optJSONArray("sorts")?.let { list ->
            for (one in (0 until list.length()).mapNotNull { list.opt(it) as? String }) {
                val own = Sort.entries.find { it.name == one.substringBefore('|') }
                if (own != null && '|' in one) sortBy(one.substringAfter('|'), own, isOwn = true)
            }
        }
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
