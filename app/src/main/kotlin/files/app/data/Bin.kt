// What was deleted, for 30 days. It is a hidden folder on the same storage, so deleting is only a change of name, also for whole folders.
//
// .files-bin/<time>-<number>/info.json   where it was
// .files-bin/<time>-<number>/files/...   the thing itself, with its name
package files.app.data

import files.app.R
import java.io.IOException
import kotlin.random.Random
import org.json.JSONException
import org.json.JSONObject
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

private const val DAY = 24 * 3600_000L
const val BIN_DAYS = 30

class Binned(val box: String, val item: Item, val from: String, val time: Long) {
    fun daysLeft(now: Long) = (BIN_DAYS - (now - time) / DAY).toInt().coerceIn(0, BIN_DAYS)
}

class Bin(private val phone: PhonePlace, private val storages: () -> List<String>, private val now: () -> Long = System::currentTimeMillis) {
    private fun folderOf(storage: String) = phone.child(storage, BIN)

    fun put(item: Item): Binned {
        val storage = phone.storageOf(item.path)
        if (item.place !== phone || storage == null || storage == item.path) throw Trouble(R.string.no_bin)
        // Android makes it again, but apps would lose what they keep there
        if (storages().any { phone.isSame(item.path, phone.child(it, "Android")) }) throw Trouble(R.string.android_folder)
        val folder = folderOf(storage)
        if (phone.item(folder) == null) phone.makeFolder(folder)
        val quiet = phone.child(folder, ".nomedia")
        // Without it galleries would show deleted photos
        if (phone.item(quiet) == null) phone.write(quiet).close()
        val time = now()
        val box = phone.child(folder, "$time-${Random.nextInt(Int.MAX_VALUE)}")
        val files = phone.child(box, "files")
        val to = phone.child(files, item.name)
        phone.makeFolder(box)
        try {
            val info = JSONObject().put("from", item.path).put("time", time).toString()
            phone.write(phone.child(box, "info.json")).use { it.write(info.toByteArray()) }
            phone.makeFolder(files)
            phone.rename(item.path, to)
        } catch (e: IOException) {
            // Only what this app has just made: "files" goes only when it is empty
            for (path in listOf(files, phone.child(box, "info.json"), box)) quietly { phone.remove(path) }
            throw e
        }
        return Binned(box, item.copy(path = to), item.path, time)
    }

    // The newest first
    fun list(): List<Binned> = storages().flatMap { storage ->
        val folder = folderOf(storage)
        try {
            if (phone.item(folder) == null) return@flatMap emptyList()
            phone.list(folder).filter { it.isFolder }.mapNotNull { read(storage, it) }
        } catch (_: IOException) {
            emptyList()
        }
    }.sortedByDescending { it.time }

    private fun read(storage: String, box: Item): Binned? {
        val thing = try {
            phone.list(phone.child(box.path, "files")).firstOrNull() ?: return null
        } catch (_: IOException) {
            return null
        }
        val info = try {
            JSONObject(phone.read(phone.child(box.path, "info.json")).use { it.readBytes().decodeToString() })
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
        // Without a note it goes to the top folder, which is better than being gone
        val from = info?.optString("from")?.takeIf { phone.storageOf(it) == storage && ".." !in it.split('/') } ?: phone.child(storage, thing.name)
        val time = info?.optLong("time")?.takeIf { it > 0 } ?: box.name.substringBefore('-').toLongOrNull() ?: now()
        return Binned(box.path, thing, from, time)
    }

    // With everything in it
    suspend fun sizeOf(thing: Binned): Long {
        suspend fun sum(item: Item): Long {
            coroutineContext.ensureActive()
            if (item.isLink) return 0
            if (!item.isFolder) return item.size.coerceAtLeast(0)
            val inside = try {
                phone.list(item.path)
            } catch (_: IOException) {
                emptyList()
            }
            var size = 0L
            for (one in inside) size += sum(one)
            return size
        }
        return sum(thing.item)
    }

    // Where it is now. Another name if the old one is taken.
    fun restore(thing: Binned): String {
        val folder = phone.parent(thing.from)!!
        makeFolders(folder)
        val name = phone.freeName(folder, thing.from.substringAfterLast('/'), thing.item.isFolder)
        val to = phone.child(folder, name)
        phone.rename(thing.item.path, to)
        clean(thing)
        return to
    }

    private fun makeFolders(path: String) {
        val there = phone.item(path)
        if (there == null) {
            makeFolders(phone.parent(path) ?: throw Trouble(R.string.folder_gone))
            phone.makeFolder(path)
        } else if (!there.isFolder) {
            throw Trouble(R.string.folder_gone)
        }
    }

    private fun clean(thing: Binned) {
        for (path in listOf(phone.child(thing.box, "files"), phone.child(thing.box, "info.json"), thing.box)) quietly { phone.remove(path) }
    }

    fun deleteForGood(thing: Binned) {
        phone.removeAll(thing.item)
        clean(thing)
    }

    // A date in the future means that the clock of the phone was wrong once: such things stay
    fun removeOld(): List<Binned> {
        val gone = ArrayList<Binned>()
        for (thing in list()) if (now() - thing.time > BIN_DAYS * DAY) quietly {
            deleteForGood(thing)
            gone += thing
        }
        return gone
    }
}

// With everything in it, for good. Links go, not what they point to.
fun Place.removeAll(item: Item, check: () -> Unit = {}) {
    check()
    if (item.isFolder && !item.isLink) {
        for (one in list(item.path)) removeAll(one, check)
    }
    remove(item.path)
}
