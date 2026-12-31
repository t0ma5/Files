// Runs in a process of its own, without any rights: no files, no network, no other apps. See isolatedProcess in the manifest.
// If a file is made to attack the program that reads it, this is all it gets.
package files.app.pages

import android.graphics.Canvas
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.graphics.RectF
import android.graphics.pdf.PdfRendererPreV
import android.os.Build
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresExtension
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

// One that moves is drawn many times in a second
const val MOST_MOVING_DOTS = 1_000_000

const val MOST_AREAS = 2_000

// What fits between two processes
const val MOST_ON_PAGE = 200_000

// Built into Android 15. Android 12 to 14 may have got it with the updates of Google Play.
fun canFind() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13

// A class of its own, as Android 11 doesn't know what is in it. The file belongs to it.
@RequiresExtension(Build.VERSION_CODES.S, 13)
private class Older(file: ParcelFileDescriptor) : AutoCloseable {
    private val document = PdfRendererPreV(file)
    fun find(page: Int, words: String): List<List<RectF>> = document.openPage(page).use { one -> one.searchText(words).map { it.bounds } }
    fun text(page: Int): String = document.openPage(page).use { one -> one.textContents.joinToString("\n") { it.text } }
    override fun close() = document.close()
}

class DrawService : Service() {
    private var document: PdfRenderer? = null

    // Before Android 15 only a second one can search
    private var older: AutoCloseable? = null
    private var spare: ParcelFileDescriptor? = null

    private var moving: AnimatedImageDrawable? = null
    private var movingPicture: Bitmap? = null
    private var movingNumber = 0

    // When it looks different the next time. 0: never
    private var movesAt = 0L

    private val own = object : IDrawer.Stub() {
        @Synchronized
        override fun openPdf(file: ParcelFileDescriptor): Int = plainly {
            document?.close()
            document = null
            quietly { older?.close() }
            older = null
            quietly { spare?.close() }
            spare = if (canFind() && Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) file.dup() else null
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
        override fun find(page: Int, words: String): FloatArray = plainly {
            val found = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> open().openPage(page).use { one -> one.searchText(words).map { it.bounds } }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13 -> second().find(page, words)
                else -> emptyList()
            }
            found.flatMapIndexed { i, areas -> areas.flatMap { listOf(i.toFloat(), it.left, it.top, it.right, it.bottom) } }.take(5 * MOST_AREAS).toFloatArray()
        }

        @RequiresExtension(Build.VERSION_CODES.S, 13)
        private fun second() = older as? Older ?: Older(spare ?: throw IllegalStateException("No document")).also {
            older = it
            spare = null
        }

        @Synchronized
        override fun text(page: Int): String = plainly {
            val found = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> open().openPage(page).use { one -> one.textContents.joinToString("\n") { it.text } }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13 -> second().text(page)
                else -> ""
            }
            found.take(MOST_ON_PAGE)
        }

        @Synchronized
        override fun picture(file: ParcelFileDescriptor, width: Int, height: Int): Bitmap = plainly { decode(file, width, height) }

        @Synchronized
        override fun openMoving(file: ParcelFileDescriptor, width: Int, height: Int): Int = plainly {
            moving?.stop()
            moving = null
            movingPicture = null
            val opened = decodeMoving(file, width, height) ?: return@plainly 0
            opened.callback = object : Drawable.Callback {
                override fun invalidateDrawable(who: Drawable) = Unit
                override fun scheduleDrawable(who: Drawable, what: Runnable, time: Long) {
                    movesAt = time
                }

                override fun unscheduleDrawable(who: Drawable, what: Runnable) = Unit
            }
            movingPicture = createBitmap(opened.intrinsicWidth, opened.intrinsicHeight)
            opened.setBounds(0, 0, opened.intrinsicWidth, opened.intrinsicHeight)
            opened.start()
            moving = opened
            ++movingNumber
        }

        // It goes on by itself with the time, so each asking gives what is due now
        @Synchronized
        override fun moving(number: Int, wait: IntArray): Bitmap = plainly {
            val opened = moving?.takeIf { number == movingNumber } ?: throw IllegalStateException("Not this one")
            // The same one each time: it is copied on its way to the app, and the app asks for one after the other
            val picture = movingPicture ?: throw IllegalStateException("No picture")
            picture.eraseColor(Color.TRANSPARENT)
            movesAt = 0
            opened.draw(Canvas(picture))
            wait[0] = if (movesAt == 0L) 0 else (movesAt - SystemClock.uptimeMillis()).coerceIn(10, 10_000).toInt()
            picture
        }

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

// Closes the file. null: it stands still
fun decodeMoving(file: ParcelFileDescriptor, width: Int, height: Int): AnimatedImageDrawable? = file.use {
    ImageDecoder.decodeDrawable(ImageDecoder.createSource { AssetFileDescriptor(file.dup(), 0, AssetFileDescriptor.UNKNOWN_LENGTH) }) { decoder, info, _ ->
        val dots = info.size.width.toFloat() * info.size.height
        val scale = minOf(width.toFloat() / info.size.width, height.toFloat() / info.size.height, kotlin.math.sqrt(MOST_MOVING_DOTS / dots))
        // The one that stands still is shown already, so here nobody needs it
        if (!info.isAnimated) decoder.setTargetSize(1, 1)
        else if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        decoder.setOnPartialImageListener { true }
    } as? AnimatedImageDrawable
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
