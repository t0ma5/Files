// Small pictures for the lists: photos, videos, covers of songs, first pages of PDFs, icons of apps
package files.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val SIDE = 128

class Thumbs(private val context: Context) {
    private val kept = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    // Files without a picture are not tried again
    private val none = LruCache<String, Boolean>(2_000)

    // A long list must not start hundreds at once
    private val few = Semaphore(3)

    private fun keyOf(item: Item) = item.path + "/" + item.changed + "/" + item.size

    fun canHave(item: Item) = item.place is PhonePlace && !item.isFolder && (endingOf(item.name) == "pdf" || kindOf(item.name) in setOf(Kind.PICTURE, Kind.VIDEO, Kind.MUSIC) || endingOf(item.name) == "apk")
    fun ready(item: Item): Bitmap? = kept.get(keyOf(item))

    suspend fun load(item: Item): Bitmap? {
        val key = keyOf(item)
        kept.get(key)?.let { return it }
        if (none.get(key) != null) return null
        return few.withPermit {
            withContext(Dispatchers.IO) {
                val picture = try {
                    make(File(item.path), item.name)
                } catch (_: IOException) {
                    null
                } catch (_: RuntimeException) {
                    // Broken files make the decoders of Android fail in many ways
                    null
                } catch (_: OutOfMemoryError) {
                    null
                }
                if (picture != null) kept.put(key, picture) else none.put(key, true)
                picture
            }
        }
    }

    private fun make(file: File, name: String): Bitmap? = when {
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

    private fun firstPage(file: File): Bitmap = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { open ->
        PdfRenderer(open).use { document ->
            document.openPage(0).use { page ->
                val picture = createBitmap(SIDE, (SIDE * page.height / page.width.coerceAtLeast(1)).coerceIn(1, 4 * SIDE))
                picture.eraseColor(Color.WHITE)
                page.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                picture
            }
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
