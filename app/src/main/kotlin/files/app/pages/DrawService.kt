// Runs in a process of its own, without any rights: no files, no network, no other apps. See isolatedProcess in the manifest.
// If a file is made to attack the program that reads it, this is all it gets.
package files.app.pages

import android.app.Service
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.graphics.createBitmap
import files.app.data.quietly
import java.io.IOException

// About 48 MB for one picture
const val MOST_DOTS = 12_000_000

class DrawService : Service() {
    private var document: PdfRenderer? = null

    private val own = object : IDrawer.Stub() {
        @Synchronized
        override fun openPdf(file: ParcelFileDescriptor): Int = plainly {
            document?.close()
            document = null
            val opened = try {
                PdfRenderer(file)
            } catch (e: Exception) {
                quietly { file.close() }
                throw e
            }
            document = opened
            opened.pageCount
        }

        private fun open() = document ?: throw IllegalStateException("No document")

        @Synchronized
        override fun sizes(from: Int, count: Int): IntArray = plainly {
            val document = open()
            IntArray(count.coerceIn(0, 1_000) * 2).also { sizes ->
                for (i in 0 until sizes.size / 2) quietly {
                    document.openPage(from + i).use {
                        sizes[2 * i] = it.width
                        sizes[2 * i + 1] = it.height
                    }
                }
            }
        }

        @Synchronized
        override fun page(page: Int, width: Int, height: Int): Bitmap = plainly {
            require(width > 0 && height > 0 && width.toLong() * height <= MOST_DOTS) { "Too large" }
            open().openPage(page).use {
                val picture = createBitmap(width, height)
                picture.eraseColor(Color.WHITE)
                it.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                picture
            }
        }

        @Synchronized
        override fun picture(file: ParcelFileDescriptor, width: Int, height: Int): Bitmap = plainly { decode(file, width, height) }

        override fun leave() = Process.killProcess(Process.myPid())
    }

    override fun onBind(intent: Intent) = own

    // Only a few kinds of exceptions get to the other process
    private inline fun <T> plainly(block: () -> T): T = try {
        block()
    } catch (e: SecurityException) {
        throw e
    } catch (e: IOException) {
        throw IllegalStateException(e.toString())
    } catch (e: RuntimeException) {
        throw IllegalStateException(e.toString())
    } catch (e: OutOfMemoryError) {
        throw IllegalStateException(e.toString())
    }
}

// Closes the file. Of a moving picture only the beginning.
fun decode(file: ParcelFileDescriptor, width: Int, height: Int): Bitmap = file.use {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource { AssetFileDescriptor(file.dup(), 0, AssetFileDescriptor.UNKNOWN_LENGTH) }) { decoder, info, _ ->
        val dots = info.size.width.toFloat() * info.size.height
        val scale = minOf(width.toFloat() / info.size.width, height.toFloat() / info.size.height, kotlin.math.sqrt(MOST_DOTS / dots))
        if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        // One that was cut off is shown as far as it goes
        decoder.setOnPartialImageListener { true }
    }
}
