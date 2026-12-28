// Android/data, Android/obb and the folders of the system, by Shizuku or root. Nothing starts before the user asks for it.
package files.app.closed

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import files.app.R
import files.app.data.Item
import files.app.data.Place
import files.app.data.Trouble
import files.app.data.isClosed
import files.app.data.quietly
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import rikka.shizuku.Shizuku

const val SHIZUKU = "moe.shizuku.privileged.api"
private const val ASK = 7

class Closed(private val context: Context, private val storages: () -> List<String>) {
    enum class Way { SHIZUKU, ROOT }

    private var service by mutableStateOf<IClosed?>(null)
    var way by mutableStateOf<Way?>(null)
        private set
    val isOpen get() = service != null

    // Why it didn't work, as a text
    var problem by mutableStateOf<Int?>(null)
        private set

    // Folders of the system can only be read until this is turned on. Off again when the app ends.
    var canChangeSystem by mutableStateOf(false)

    val place = ClosedPlace({ service }, storages) { canChangeSystem }

    private inner class Link(private val by: Way) : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) {
                problem = R.string.closed_failed
                return
            }
            service = IClosed.Stub.asInterface(binder)
            way = by
            problem = null
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            way = null
        }
    }

    private val byShizuku = Link(Way.SHIZUKU)
    private val byRoot = Link(Way.ROOT)
    private val what by lazy {
        Shizuku.UserServiceArgs(ComponentName(context.packageName, ClosedFiles::class.java.name)).daemon(false).processNameSuffix("closed").version(1)
    }

    val hasShizuku get() = try {
        context.packageManager.getPackageInfo(SHIZUKU, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        // Sui has no app
        isShizukuRunning
    }
    private val isShizukuRunning get() = try {
        Shizuku.pingBinder()
    } catch (_: RuntimeException) {
        false
    }

    private val answer = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == ASK) if (result == PackageManager.PERMISSION_GRANTED) bindShizuku() else problem = R.string.shizuku_refused
    }

    fun openWithShizuku() {
        problem = null
        when {
            !hasShizuku -> problem = R.string.shizuku_missing
            !isShizukuRunning -> problem = R.string.shizuku_stopped
            Shizuku.isPreV11() -> problem = R.string.closed_failed
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> bindShizuku()
            Shizuku.shouldShowRequestPermissionRationale() -> problem = R.string.shizuku_refused
            else -> {
                Shizuku.removeRequestPermissionResultListener(answer)
                Shizuku.addRequestPermissionResultListener(answer)
                Shizuku.requestPermission(ASK)
            }
        }
    }

    private fun bindShizuku() {
        try {
            Shizuku.bindUserService(what, byShizuku)
        } catch (_: RuntimeException) {
            problem = R.string.closed_failed
        }
    }

    // The app that manages root on the phone asks the user
    fun openWithRoot() {
        problem = null
        Shell.getShell { shell ->
            if (shell.isRoot) {
                RootService.bind(Intent(context, RootFiles::class.java), byRoot)
            } else {
                // Asked anew the next time
                quietly { shell.close() }
                problem = R.string.root_missing
            }
        }
    }

    fun close() {
        when (way) {
            Way.SHIZUKU -> quietly { Shizuku.unbindUserService(what, byShizuku, true) }
            Way.ROOT -> RootService.unbind(byRoot)
            null -> Unit
        }
        service = null
        way = null
        canChangeSystem = false
    }
}

class ClosedPlace(private val service: () -> IClosed?, private val storages: () -> List<String>, private val canChangeSystem: () -> Boolean) : Place {
    override val id = "closed"

    private inline fun <T> ask(block: (IClosed) -> T): T {
        val service = service() ?: throw Trouble(R.string.closed_shut)
        return try {
            block(service)
        } catch (e: RemoteException) {
            throw Trouble(R.string.closed_shut, e)
        } catch (e: IllegalStateException) {
            throw IOException(e.message, e)
        }
    }

    private inline fun <T> change(path: String, block: (IClosed) -> T): T {
        if (!canChange(path)) throw Trouble(R.string.system_read_only)
        return ask(block)
    }

    // The folders themselves belong to Android. ".." would lead somewhere else.
    override fun canChange(path: String) = ".." !in path.split('/') && (canChangeSystem() || isClosed(path, storages()))

    private fun itemOf(folder: String?, line: String, full: String? = null): Item? {
        val parts = line.split('/', limit = 4)
        if (parts.size < 4) return null
        val isFolder = parts[0].startsWith("d")
        return Item(this, full ?: child(folder!!, parts[3]), parts[3].ifEmpty { "/" }, isFolder, if (isFolder) -1 else parts[1].toLongOrNull() ?: -1, parts[2].toLongOrNull() ?: -1, parts[0].endsWith("l"))
    }

    override fun list(path: String): List<Item> {
        val all = ask { ParcelFileDescriptor.AutoCloseInputStream(it.list(path)).use(InputStream::readBytes) }
        return all.decodeToString().split('\u0000').mapNotNull { itemOf(path, it) }
    }

    override fun item(path: String): Item? = ask { it.stat(path) }?.let { itemOf(null, it, path) }
    override fun isSameStorage(one: String, other: String) = storages().any { one.startsWith("$it/") && other.startsWith("$it/") }
    override fun read(path: String): InputStream = ParcelFileDescriptor.AutoCloseInputStream(ask { it.read(path) })
    fun open(path: String): ParcelFileDescriptor = ask { it.read(path) }

    override fun write(path: String, sync: Boolean): OutputStream {
        val file = change(path) { it.write(path) }
        return object : FileOutputStream(file.fileDescriptor) {
            private var isClosed = false

            override fun close() {
                if (isClosed) return
                isClosed = true
                try {
                    if (sync) fd.sync()
                } finally {
                    super.close()
                    file.close()
                }
            }
        }
    }

    override fun makeFolder(path: String) = change(path) { it.makeFolder(path) }

    override fun rename(from: String, to: String) {
        if (isTop(from)) throw Trouble(R.string.android_folder)
        if (!canChange(from)) throw Trouble(R.string.system_read_only)
        if (item(to) != null) throw Trouble(R.string.name_taken)
        try {
            change(to) { it.rename(from, to) }
        } catch (e: IOException) {
            if (e.message.orEmpty().contains("EXDEV")) throw elsewhere(e) else throw e
        }
    }

    private fun elsewhere(cause: IOException) = files.app.data.OtherStorage().apply { initCause(cause) }

    override fun remove(path: String) {
        // Android/data itself
        if (isTop(path)) throw Trouble(R.string.android_folder)
        change(path) { it.remove(path) }
    }

    private fun isTop(path: String) = isClosed(path, storages()) && !isClosed(parent(path).orEmpty(), storages())

    override fun setTime(path: String, time: Long) = change(path) { it.setTime(path, time) }
    override fun free(path: String): Long = ask { it.free(path) }
}
