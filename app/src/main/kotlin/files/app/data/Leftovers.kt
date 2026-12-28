// What is probably no longer needed. Only a proposal: nothing is chosen for the user, and it goes to the bin.
package files.app.data

import android.content.pm.PackageManager
import android.os.Environment
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

const val OLD_DAYS = 90
private const val DAY = 24 * 3600_000L

// downloads: not changed for 90 days. apps: APK files of apps that are installed in this or a newer version.
class Leftovers(val downloads: List<Item>, val apps: List<Item>, val folders: List<Item>)

suspend fun leftoversIn(scan: Scan, storages: List<String>, manager: PackageManager, now: Long = System.currentTimeMillis()): Leftovers {
    val seen = scan.files.filter { "/." !in it.path }
    val places = storages.map { it + "/" + Environment.DIRECTORY_DOWNLOADS + "/" }
    val downloads = seen.filter { file -> file.changed in 1 until now - OLD_DAYS * DAY && places.any { file.path.startsWith(it) } }.sortedByDescending { it.size }
    val apps = seen.filter { endingOf(it.name) == "apk" }.filter {
        coroutineContext.ensureActive()
        isInstalled(manager, it.path)
    }.sortedByDescending { it.size }
    // One that was made just now may be waiting for its files
    val folders = scan.empty.filter { it.changed in 1 until now - DAY }.sortedWith { a, b -> compareNames(simple(a.path), simple(b.path)) }
    return Leftovers(downloads, apps, folders)
}

private fun isInstalled(manager: PackageManager, path: String): Boolean = try {
    val file = manager.getPackageArchiveInfo(path, 0)
    file != null && manager.getPackageInfo(file.packageName, 0).longVersionCode >= file.longVersionCode
} catch (_: PackageManager.NameNotFoundException) {
    false
} catch (_: RuntimeException) {
    // Broken files have many ways to fail
    false
}

// Folders that Android or its apps make again, so there is no use in deleting them
private val standard = setOf(
    Environment.DIRECTORY_ALARMS, Environment.DIRECTORY_AUDIOBOOKS, Environment.DIRECTORY_DCIM, Environment.DIRECTORY_DOCUMENTS, Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_MOVIES,
    Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_NOTIFICATIONS, Environment.DIRECTORY_PICTURES, Environment.DIRECTORY_PODCASTS, Environment.DIRECTORY_RINGTONES, "Recordings", "Android",
)

// May this folder be offered, if it is empty?
fun canGo(folder: Item, top: List<String>): Boolean {
    val storage = top.find { folder.path.startsWith("$it/") } ?: return false
    val inside = folder.path.removePrefix("$storage/")
    return inside !in standard && !inside.startsWith("Android/") && !inside.startsWith(".") && "/." !in inside
}
