// Small pictures for the lists: photos, videos, covers of songs, first pages of PDFs, icons of apps
package files.app.data

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.CancellationException
import files.app.pages.Drawers
import files.app.pages.Drawer
import files.app.FilesApp
import files.app.OpenFiles
import files.app.R
import files.app.play.LockedSource
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import android.media.MediaMetadataRetriever
import android.os.Looper
import android.os.Handler
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ThumbnailUtils
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val SIDE = 128

class Thumbs(private val app: FilesApp) {
    private val context: Context get() = app

    // Those of the locked folder are never written anywhere, and are gone as soon as it is locked
    private val locked = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    // Goes up with each locking: what was begun before it must not be kept
    private val lockings = AtomicInteger()

    private fun keptFor(item: Item) = if (item.place is LockedPlace) locked else kept

    private val kept = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    // Files without a picture are not tried again
    private val none = LruCache<String, Boolean>(2_000)

    // A long list must not start hundreds at once
    private val few = Semaphore(3)

    private fun keyOf(item: Item) = item.place.id + ":" + item.path + "/" + item.changed + "/" + item.size

    fun canHave(item: Item) = if (item.place is LockedPlace) isPdf(item.name) || canDraw(item.name) || kindOf(item.name) == Kind.VIDEO else item.place is PhonePlace && !item.isFolder && (endingOf(item.name) == "pdf" || kindOf(item.name) in setOf(Kind.PICTURE, Kind.VIDEO, Kind.MUSIC) || endingOf(item.name) == "apk")
    fun ready(item: Item): Bitmap? = keptFor(item).get(keyOf(item))

    suspend fun load(item: Item): Bitmap? {
        val key = keyOf(item)
        val place = item.place
        keptFor(item).get(key)?.let { return it }
        if (none.get(key) != null) return null
        // Before waiting: it may be locked meanwhile
        val before = lockings.get()
        return few.withPermit {
            withContext(Dispatchers.IO) {
                val picture = try {
                    if (place is LockedPlace) makeLocked(item) else make(File(item.path), item.name)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    null
                } catch (_: RuntimeException) {
                    // Broken files make the decoders of Android fail in many ways
                    null
                } catch (_: OutOfMemoryError) {
                    null
                }
                if (place is LockedPlace) {
                    // Locked meanwhile: that is no reason not to try it again
                    if (picture != null) locked.put(key, picture) else if (before == lockings.get()) none.put(key, true)
                    if (before == lockings.get()) picture else null.also { locked.evictAll() }
                } else {
                    if (picture != null) kept.put(key, picture) else none.put(key, true)
                    picture
                }
            }
        }
    }

    private suspend fun make(file: File, name: String): Bitmap? = when {
        endingOf(name) == "pdf" -> firstPage(file)
        endingOf(name) == "apk" -> icon(file)
        else -> when (kindOf(name)) {
            Kind.PICTURE -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val scale = SIDE.toFloat() / minOf(info.size.width, info.size.height)
                if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            Kind.VIDEO -> ThumbnailUtils.createVideoThumbnail(file, Size(SIDE, SIDE), null)
            Kind.MUSIC -> ThumbnailUtils.createAudioThumbnail(file, Size(SIDE, SIDE), null)
            else -> null
        }
    }

    // In a process without rights, like the PDF page. It stays for a moment, as a list has many of them.
    private inner class Lasting {
        private val one = Mutex()

        @Volatile
        private var drawer: Drawer? = null
        private val handler = Handler(Looper.getMainLooper())
        private val end = Runnable {
            if (one.tryLock()) {
                stop()
                one.unlock()
            }
        }

        suspend fun <T> use(block: suspend (Drawer) -> T): T = one.withLock {
            handler.removeCallbacks(end)
            val now = drawer ?: Drawers.make(context).also { drawer = it }
            try {
                block(now)
            } finally {
                handler.postDelayed(end, 10_000)
            }
        }

        // Also while it draws
        fun stop() {
            drawer?.close()
            drawer = null
        }
    }

    // What is locked never meets the files of others
    private val pages = Lasting()
    private val lockedPages = Lasting()

    private suspend fun firstPage(file: File): Bitmap = pages.use { firstPage(it, ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) }

    private suspend fun firstPage(drawer: Drawer, file: ParcelFileDescriptor): Bitmap {
        drawer.openPdf(file)
        val (width, height) = drawer.sizes(0, 1)
        if (width < 1 || height < 1) throw Trouble(R.string.cant_show)
        return drawer.page(0, SIDE, (SIDE.toLong() * height / width).coerceIn(1, 4L * SIDE).toInt())
    }

    // Films that are read right now
    private val films = ConcurrentHashMap.newKeySet<LockedSource>()

    private suspend fun makeLocked(item: Item): Bitmap? = when {
        isPdf(item.name) -> lockedPages.use { firstPage(it, OpenFiles.openLocked(app, item.path, isOurs = true)) }
        canDraw(item.name) -> lockedPages.use { it.picture(OpenFiles.openLocked(app, item.path, isOurs = true), 2 * SIDE, 2 * SIDE) }
        // Android reads films in closed-off processes of its own
        kindOf(item.name) == Kind.VIDEO -> LockedSource(app.locked.openToRead(item.path)).use { source ->
            films += source
            try {
                if (!app.locked.isOpen) return null
                MediaMetadataRetriever().use { media ->
                    media.setDataSource(source)
                    media.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, SIDE, SIDE)
                }
            } finally {
                films -= source
            }
        }
        else -> null
    }

    init {
        app.locked.whenClosed {
            lockings.incrementAndGet()
            lockedPages.stop()
            films.forEach { it.close() }
            locked.evictAll()
        }
    }

    private fun icon(file: File): Bitmap? {
        val app = context.packageManager.getPackageArchiveInfo(file.path, 0)?.applicationInfo ?: return null
        // Without them Android looks for the icon in this app
        app.sourceDir = file.path
        app.publicSourceDir = file.path
        return app.loadIcon(context.packageManager).toBitmap(SIDE, SIDE)
    }
}
