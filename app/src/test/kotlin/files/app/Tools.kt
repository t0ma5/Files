package files.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import files.app.data.ArchiveKind
import files.app.data.ArchiveReader
import files.app.data.ArchiveTools
import files.app.data.ArchiveWriter
import files.app.data.Entry
import files.app.data.NeedsPassword
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.robolectric.Shadows.shadowOf

// Android asks the user for this access on a page of its own, which a test doesn't have
class TestApp : FilesApp() {
    override fun mayAll() = access

    companion object {
        var access = true
    }
}

// The real one is native code for phones. These read and write normal ZIP files. A file called "locked…" needs the password "secret".
object ZipTools {
    fun use() {
        ArchiveTools.reader = { file, password -> Reader(file, password) }
        ArchiveTools.writer = { file, _, _ -> Writer(file) }
    }

    private class Reader(file: File, private val password: String?) : ArchiveReader {
        private val isLocked = file.name.startsWith("locked")
        private val zip = ZipInputStream(file.inputStream())

        override fun next(): Entry? = zip.nextEntry?.let { Entry(it.name, it.isDirectory, false, it.size, it.time, isLocked) }

        override fun read(buffer: ByteArray): Int {
            if (isLocked && password != "secret") throw NeedsPassword(password != null)
            return zip.read(buffer)
        }

        override fun close() = zip.close()
    }

    private class Writer(file: File) : ArchiveWriter {
        private val zip = ZipOutputStream(file.outputStream())
        override fun add(entry: Entry) = zip.putNextEntry(ZipEntry(if (entry.isFolder) entry.path + "/" else entry.path).apply { if (entry.changed > 0) time = entry.changed })
        override fun write(buffer: ByteArray, length: Int) = zip.write(buffer, 0, length)
        override fun finish() = zip.finish()
        override fun close() = zip.close()
    }

    fun make(file: File, vararg entries: Pair<String, String>) = ZipOutputStream(file.outputStream()).use { zip ->
        for ((name, text) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.toByteArray())
        }
    }
}

fun File.with(name: String, text: String = name, age: Long = 0): File {
    val file = File(this, name)
    file.parentFile!!.mkdirs()
    file.writeText(text)
    if (age > 0) file.setLastModified(System.currentTimeMillis() - age)
    return file
}

// What the tests do with the screen
class Hands(private val rule: AndroidComposeTestRule<*, out ComponentActivity>) {
    // What the app does in the background comes back to the main thread, which is this one: it must get its turn
    fun waitFor(what: String = "", condition: () -> Boolean) {
        try {
            rule.waitUntil(20_000) {
                shadowOf(Looper.getMainLooper()).idle()
                condition()
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Not there: $what. On the screen: ${texts()}", e)
        }
        rule.waitForIdle()
    }

    private fun texts() = rule.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().joinToString(" | ") { node ->
        node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString("/").orEmpty()
    }

    fun sees(text: String, part: Boolean = false) = rule.onAllNodes(hasText(text, substring = part)).fetchSemanticsNodes().isNotEmpty()
    fun waitForText(text: String, part: Boolean = false) = waitFor(text) { sees(text, part) }
    fun waitUntilGone(text: String) = waitFor("$text gone") { !sees(text) }

    fun press(label: String) {
        waitFor(label) { rule.onAllNodes(hasContentDescription(label) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasContentDescription(label) and hasClickAction()).performClick()
        rule.waitForIdle()
    }

    fun tap(text: String, which: Int = 0) {
        waitFor(text) { rule.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().size > which }
        rule.onAllNodes(hasText(text) and hasClickAction())[which].performClick()
        rule.waitForIdle()
    }

    // The entry for people who can't press long
    fun select(name: String) {
        waitForText(name)
        val actions = rule.onNode(hasText(name) and hasClickAction()).fetchSemanticsNode().config.getOrElseNullable(SemanticsActions.CustomActions) { null }
        val select = actions?.find { it.label == "Select" }
        if (select != null) rule.runOnUiThread { select.action() } else tap(name)
        rule.waitForIdle()
    }

    fun menu(entry: String) {
        press("Menu")
        tap(entry)
    }

    fun type(label: String, text: String) {
        waitFor(label) { rule.onAllNodes(hasContentDescription(label) and hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasContentDescription(label) and hasSetTextAction()).performTextReplacement(text)
        rule.waitForIdle()
    }

    // With menus, which are windows of their own
    fun picture(name: String) {
        rule.waitForIdle()
        val file = File(System.getProperty("screenshots")!!, "$name.png").apply { parentFile!!.mkdirs() }
        rule.runOnUiThread {
            val views = WindowInspector.getGlobalWindowViews().filter { it.width > 0 && it.height > 0 }
            val whole = views.first()
            val image = Bitmap.createBitmap(whole.width, whole.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            for (view in views) {
                val at = IntArray(2)
                view.getLocationOnScreen(at)
                canvas.save()
                canvas.translate(at[0].toFloat(), at[1].toFloat())
                view.draw(canvas)
                canvas.restore()
            }
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
