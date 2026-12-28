// Runs in a process of its own, with the rights of the shell (Shizuku) or of root. It only does what a folder page needs.
package files.app.closed

import android.content.Intent
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import com.topjohnwu.superuser.ipc.RootService
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.system.exitProcess

// Shizuku makes it by its name
class ClosedFiles : IClosed.Stub() {
    override fun destroy(): Unit = exitProcess(0)

    // Only some kinds of errors get through to the app
    private inline fun <T> plain(block: () -> T): T = try {
        block()
    } catch (e: ErrnoException) {
        throw IllegalStateException(e.message)
    } catch (e: IOException) {
        throw IllegalStateException(e.message)
    }

    private fun line(path: String, name: String): String? {
        val own = try {
            Os.lstat(path)
        } catch (_: ErrnoException) {
            return null
        }
        val isLink = OsConstants.S_ISLNK(own.st_mode)
        val real: StructStat = if (!isLink) own else try {
            Os.stat(path)
        } catch (_: ErrnoException) {
            own
        }
        val kind = (if (OsConstants.S_ISDIR(real.st_mode)) "d" else if (OsConstants.S_ISREG(real.st_mode)) "f" else "o") + if (isLink) "l" else ""
        return "$kind/${real.st_size}/${real.st_mtime * 1000}/$name"
    }

    // Through a pipe: a large folder doesn't fit into one answer. Names can't hold a zero.
    override fun list(path: String): ParcelFileDescriptor = plain {
        val names = File(path).list() ?: throw IOException("Can't open $path")
        val (read, write) = ParcelFileDescriptor.createReliablePipe()
        thread {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(write).buffered().use { output ->
                    for (name in names) line("$path/$name", name)?.let { output.write(it.toByteArray() + 0) }
                }
            } catch (_: IOException) {
                // The app stopped reading
            }
        }
        read
    }

    override fun stat(path: String): String? = line(path, File(path).name)

    override fun read(path: String): ParcelFileDescriptor = plain { ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY) }

    override fun write(path: String): ParcelFileDescriptor = plain {
        val file = Os.open(path, OsConstants.O_WRONLY or OsConstants.O_CREAT or OsConstants.O_EXCL, 432)
        try {
            giveToFolder(path)
            ParcelFileDescriptor.dup(file)
        } finally {
            Os.close(file)
        }
    }

    override fun makeFolder(path: String) = plain {
        Os.mkdir(path, 504)
        giveToFolder(path)
    }

    // What root makes would belong to root, and the app whose folder it is couldn't read it
    private fun giveToFolder(path: String) {
        if (Process.myUid() != 0) return
        val folder = Os.stat(File(path).parent ?: return)
        try {
            Os.lchown(path, folder.st_uid, folder.st_gid)
        } catch (_: ErrnoException) {
            // The normal storage of the phone decides that by itself
        }
    }

    override fun rename(from: String, to: String) = plain {
        try {
            Os.lstat(to)
            throw IOException("There already: $to")
        } catch (e: ErrnoException) {
            if (e.errno != OsConstants.ENOENT) throw e
        }
        Os.rename(from, to)
    }

    override fun remove(path: String) = plain { Os.remove(path) }

    override fun setTime(path: String, time: Long) = plain { if (!File(path).setLastModified(time)) throw IOException("Can't set the date") }

    override fun free(path: String): Long = File(path).usableSpace
}

class RootFiles : RootService() {
    override fun onBind(intent: Intent): IBinder = ClosedFiles()
}
