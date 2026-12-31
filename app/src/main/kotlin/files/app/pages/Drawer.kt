// The side of the app that asks for pages and pictures. Each viewer has a process for itself, which ends with it.
package files.app.pages

import android.graphics.RectF
import android.os.Build
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.system.ErrnoException
import android.system.Os
import files.app.R
import files.app.data.Trouble
import files.app.data.quietly
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// wait: how long it is shown, in milliseconds. 0: from now on
class Moment(val picture: Bitmap, val wait: Int)

// All of them throw IOException. A file that is given away is closed here.
interface Drawer {
    suspend fun openPdf(file: ParcelFileDescriptor): Int
    suspend fun sizes(from: Int, count: Int): IntArray
    suspend fun page(page: Int, width: Int, height: Int): Bitmap
    suspend fun picture(file: ParcelFileDescriptor, width: Int, height: Int): Bitmap

    // A picture that moves. 0: it stands still, otherwise a number to ask with. Only the last one can be asked for.
    suspend fun openMoving(file: ParcelFileDescriptor, width: Int, height: Int): Int
    suspend fun moving(number: Int): Moment

    // Each place where the words are, in the measures of sizes. More than one area when it goes on in the next line.
    val canFind: Boolean
    suspend fun find(page: Int, words: String): List<List<RectF>>

    // Empty for a scan. Only where canFind says so.
    suspend fun text(page: Int): String
    fun close()
}

// Tests have no other processes
object Drawers {
    var make: (Context) -> Drawer = { ClosedOff(it.applicationContext) }
}

private class ClosedOff(private val context: Context) : Drawer {
    private val one = Mutex()
    private val handler = Handler(Looper.getMainLooper())

    // Android may end the process while the app is in the background. Then the document is opened once more.
    private var kept: ParcelFileDescriptor? = null

    @Volatile
    private var service: IDrawer? = null
    private var connection: ServiceConnection? = null

    @Volatile
    private var isClosed = false

    override suspend fun openPdf(file: ParcelFileDescriptor): Int = file.use {
        ask { service ->
            keep(null)
            val pages = service.openPdf(file)
            // Only one that opens: it is opened again without anybody asking
            keep(file)
            pages
        }
    }

    private fun keep(file: ParcelFileDescriptor?) = synchronized(this) {
        quietly { kept?.close() }
        kept = if (isClosed) null else file?.dup()
    }

    override suspend fun sizes(from: Int, count: Int): IntArray = ask { it.sizes(from, count) }.also { if (it.size != 2 * count) throw Trouble(R.string.cant_show) }
    override suspend fun page(page: Int, width: Int, height: Int): Bitmap = ask { it.page(page, width, height) }.also { if (it.width != width || it.height != height) throw Trouble(R.string.cant_show) }

    override val canFind: Boolean get() = files.app.pages.canFind()

    override suspend fun find(page: Int, words: String): List<List<RectF>> {
        val found = ask { it.find(page, words) }
        // It comes from the process that read the file, so nobody knows what it is
        if (found.size % 5 != 0 || found.size > 5 * MOST_AREAS || found.any { !it.isFinite() }) throw Trouble(R.string.cant_show)
        return (found.indices step 5).groupBy({ found[it] }, { RectF(found[it + 1], found[it + 2], found[it + 3], found[it + 4]) }).values.toList()
    }

    override suspend fun text(page: Int): String {
        val found = ask { it.text(page) }
        if (found.length > MOST_ON_PAGE) throw Trouble(R.string.cant_show)
        // Signs that nobody sees have no place in what is copied
        return found.replace("\r\n", "\n").replace('\r', '\n').filter { it == '\n' || it == '\t' || !it.isISOControl() }.trim()
    }

    override suspend fun picture(file: ParcelFileDescriptor, width: Int, height: Int): Bitmap = file.use {
        // Android reads these in closed-off processes of its own, and those can't be reached from ours
        if (withContext(Dispatchers.IO) { isHeic(file) }) {
            withContext(Dispatchers.IO) {
                try {
                    decode(file.dup(), width, height)
                } catch (e: RuntimeException) {
                    throw Trouble(R.string.cant_show, e)
                } catch (e: OutOfMemoryError) {
                    throw Trouble(R.string.cant_show, e)
                }
            }
        } else {
            ask { it.picture(file, width, height) }
        }.also { if (it.width.toLong() * it.height > MOST_DOTS * 2L) throw Trouble(R.string.cant_show) }
    }

    override suspend fun openMoving(file: ParcelFileDescriptor, width: Int, height: Int): Int = file.use { ask { it.openMoving(file, width, height) } }

    override suspend fun moving(number: Int): Moment {
        val wait = IntArray(1)
        val picture = ask { it.moving(number, wait) } ?: throw Trouble(R.string.cant_show)
        if (picture.width.toLong() * picture.height > MOST_MOVING_DOTS * 2L) throw Trouble(R.string.cant_show)
        // Each is a new picture of up to 4 MB, so large ones not more than 30 times in a second
        val least = if (picture.width * picture.height > MOST_MOVING_DOTS / 2) 33 else 20
        return Moment(picture, if (wait[0] <= 0) 0 else wait[0].coerceIn(least, 10_000))
    }

    private suspend fun <T> ask(block: (IDrawer) -> T): T = withContext(Dispatchers.IO) {
        one.withLock {
            // Android may have ended it a moment ago, and nobody has heard of it yet
            if (service?.asBinder()?.isBinderAlive == false) drop()
            val now = service ?: connect()
            try {
                limited(now) { block(now) }
            } catch (e: RemoteException) {
                drop()
                throw Trouble(R.string.cant_show, e)
            } catch (e: SecurityException) {
                throw Trouble(R.string.pdf_locked, e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                throw Trouble(R.string.cant_show, e)
            }
        }
    }

    // A file can make it work without end. Ending the process ends the waiting too.
    private inline fun <T> limited(service: IDrawer, block: () -> T): T {
        val end = Runnable { quietly { service.leave() } }
        handler.postDelayed(end, LONGEST)
        try {
            return block()
        } finally {
            handler.removeCallbacks(end)
        }
    }

    private suspend fun connect(): IDrawer {
        val found = CompletableDeferred<IDrawer?>()
        val new = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                found.complete(IDrawer.Stub.asInterface(binder))
            }

            // Without this Android would start it again and again
            override fun onServiceDisconnected(name: ComponentName) = drop(this)
            override fun onBindingDied(name: ComponentName) = drop(this)
            override fun onNullBinding(name: ComponentName) {
                found.complete(null)
            }
        }
        var isThere = false
        try {
            synchronized(this) {
                if (isClosed) throw CancellationException("Closed")
                connection = new
                if (!context.bindIsolatedService(Intent(context, DrawService::class.java), Context.BIND_AUTO_CREATE, "one" + number.incrementAndGet(), context.mainExecutor, new)) throw Trouble(R.string.cant_show)
            }
            val made = withTimeoutOrNull(20_000) { found.await() } ?: throw Trouble(R.string.cant_show)
            val again = synchronized(this) {
                if (isClosed) throw CancellationException("Closed")
                // It has ended already
                if (connection !== new) throw Trouble(R.string.cant_show)
                service = made
                kept?.dup()
            }
            isThere = true
            again?.use {
                try {
                    limited(made) { made.openPdf(it) }
                } catch (e: RemoteException) {
                    drop()
                    throw Trouble(R.string.cant_show, e)
                } catch (_: RuntimeException) {
                    // Whoever asks for a page hears about it
                }
            }
            return made
        } catch (e: SecurityException) {
            throw Trouble(R.string.cant_show, e)
        } finally {
            if (!isThere) drop(new)
        }
    }

    private fun drop(which: ServiceConnection? = null) = synchronized(this) {
        val now = connection
        if (now != null && (which == null || which === now)) {
            connection = null
            service = null
            quietly { context.unbindService(now) }
        }
    }

    // Also while it is drawing
    override fun close() {
        synchronized(this) {
            isClosed = true
            quietly { service?.leave() }
            drop()
            quietly { kept?.close() }
            kept = null
        }
    }

    private companion object {
        const val LONGEST = 30_000L
        val number = AtomicInteger()
    }
}

private val heic = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1")

private fun isHeic(file: ParcelFileDescriptor): Boolean {
    val start = ByteArray(64)
    try {
        if (Os.pread(file.fileDescriptor, start, 0, start.size, 0) < 12) return false
    } catch (e: ErrnoException) {
        throw IOException(e)
    }
    val words = String(start, Charsets.ISO_8859_1)
    if (!words.startsWith("ftyp", 4)) return false
    // AVIF looks almost the same, but from Android 14 on it is read right where it was asked
    return if ("avif" in words || "avis" in words) Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE else words.substring(8, 12) in heic
}
