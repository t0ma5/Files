// How large a file can be on a drive. Known before copying, so nobody waits for an hour to hear it.
package files.app.data

import java.io.File
import java.io.IOException

private const val FAT = 4_294_967_295L

// mounts: what the system says about its storages. volume: "1A2B-3C4D", as Android calls a card or a drive
fun largestOn(mounts: String, volume: String): Long {
    val kind = mounts.lineSequence().map { it.split(' ') }.firstOrNull { it.size > 2 && it[1] == "/mnt/media_rw/$volume" }?.get(2)
    return if (kind == "vfat" || kind == "msdos") FAT else Long.MAX_VALUE
}

// If the system doesn't tell, the copy fails when it gets too large, as with every other app
fun largestOn(volume: String): Long = try {
    largestOn(File("/proc/self/mounts").readText(), volume)
} catch (_: IOException) {
    Long.MAX_VALUE
}
