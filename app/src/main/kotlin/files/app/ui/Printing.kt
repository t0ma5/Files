// Printing goes through Android's own page. That page gets a copy to print from, so nothing out of the locked folder is printed.
package files.app.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.text.StaticLayout
import android.text.TextPaint
import files.app.R
import files.app.data.Item
import files.app.data.LockedPlace
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

fun canPrint(item: Item?) = item?.place !is LockedPlace

fun Shell.printPdf(item: Item, pages: Int) = print(item.name, PdfToPrint(this, item, pages))
fun Shell.printText(name: String, text: String, isCode: Boolean) = print(name, TextToPrint(this, name, text, isCode))

private fun Shell.print(name: String, what: PrintDocumentAdapter) {
    try {
        activity.getSystemService(PrintManager::class.java).print(name, what, null)
    } catch (_: RuntimeException) {
        // Some phones come without it
        app.tell(text(R.string.cant_print))
    }
}

// As it is: the page of Android reads it in a process without rights, as this app does
private class PdfToPrint(private val shell: Shell, private val item: Item, private val pages: Int) : PrintDocumentAdapter() {
    override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
        if (cancel.isCanceled) return callback.onLayoutCancelled()
        // The same for every paper, so it is copied only once
        callback.onLayoutFinished(PrintDocumentInfo.Builder(item.name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(pages).build(), old == null)
    }

    override fun onWrite(wanted: Array<out PageRange>, to: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
        shell.app.scope.launch(Dispatchers.IO) {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(to).use { output ->
                    item.place.read(item.path).use { input ->
                        val buffer = ByteArray(256 * 1024)
                        while (!cancel.isCanceled) {
                            val length = input.read(buffer)
                            if (length < 0) break
                            output.write(buffer, 0, length)
                        }
                    }
                }
                if (cancel.isCanceled) callback.onWriteCancelled() else callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                if (cancel.isCanceled) callback.onWriteCancelled() else callback.onWriteFailed(shell.wordsFor(e))
            }
        }
    }
}

private class TextToPrint(private val shell: Shell, private val name: String, private val text: String, private val isCode: Boolean) : PrintDocumentAdapter() {
    @Volatile
    private var pages: TextPages? = null

    override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
        shell.app.scope.launch(Dispatchers.Default) {
            try {
                val made = TextPages(shell.activity, text, isCode, new)
                pages = made
                if (cancel.isCanceled) callback.onLayoutCancelled() else callback.onLayoutFinished(PrintDocumentInfo.Builder(name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(made.count).build(), true)
            } catch (e: RuntimeException) {
                callback.onLayoutFailed(shell.wordsFor(e))
            } catch (_: OutOfMemoryError) {
                callback.onLayoutFailed(shell.text(R.string.no_memory))
            }
        }
    }

    override fun onWrite(wanted: Array<out PageRange>, to: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
        shell.app.scope.launch(Dispatchers.IO) {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(to).use { output -> pages!!.write({ page -> wanted.any { page in it.start..it.end } }, { cancel.isCanceled }, output) }
                if (cancel.isCanceled) callback.onWriteCancelled() else callback.onWriteFinished(wanted)
            } catch (e: Exception) {
                if (cancel.isCanceled) callback.onWriteCancelled() else callback.onWriteFailed(shell.wordsFor(e))
            } catch (_: OutOfMemoryError) {
                callback.onWriteFailed(shell.text(R.string.no_memory))
            }
        }
    }
}

// A text on paper of any size. All measures are points, 72 to an inch.
class TextPages(private val context: Context, text: String, isCode: Boolean, private val paper: PrintAttributes) {
    private val lines: StaticLayout
    private val height: Int

    // The first line of each page
    private val starts = ArrayList<Int>()
    val count get() = starts.size

    init {
        val size = paper.mediaSize ?: PrintAttributes.MediaSize.ISO_A4
        height = (size.heightMils * 72 / 1000 - 2 * EDGE).coerceAtLeast(LINE)
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = if (isCode) 8.5f else 10.5f
            typeface = if (isCode) Typeface.MONOSPACE else Typeface.DEFAULT
        }
        lines = StaticLayout.Builder.obtain(text, 0, text.length, paint, (size.widthMils * 72 / 1000 - 2 * EDGE).coerceAtLeast(LINE)).setLineSpacing(0f, 1.2f).setIncludePad(false).build()
        starts += 0
        for (line in 1 until lines.lineCount) if (lines.getLineBottom(line) - lines.getLineTop(starts.last()) > height) starts += line
    }

    fun write(isWanted: (Int) -> Boolean, isCancelled: () -> Boolean, to: OutputStream) {
        val document = PrintedPdfDocument(context, paper)
        try {
            for (i in starts.indices) {
                if (isCancelled()) return
                if (!isWanted(i)) continue
                val page = document.startPage(i)
                val top = lines.getLineTop(starts[i])
                val bottom = if (i < starts.lastIndex) lines.getLineTop(starts[i + 1]) else lines.height
                page.canvas.translate(EDGE.toFloat(), (EDGE - top).toFloat())
                page.canvas.clipRect(0, top, lines.width, bottom)
                lines.draw(page.canvas)
                document.finishPage(page)
            }
            document.writeTo(to)
        } finally {
            document.close()
        }
    }

    private companion object {
        const val EDGE = 45
        const val LINE = 20
    }
}
