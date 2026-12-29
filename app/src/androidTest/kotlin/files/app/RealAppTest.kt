package files.app

import android.content.Intent
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import files.app.data.Locked
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

// The app on a real Android: its access, its service, its ciphers
class RealAppTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as FilesApp
    private val folder = File(Environment.getExternalStorageDirectory(), "Files test")

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    @Before
    fun before() {
        // What a user turns on in Android's settings
        shell("appops set ${app.packageName} MANAGE_EXTERNAL_STORAGE allow")
        folder.deleteRecursively()
        assertTrue(folder.mkdirs())
    }

    @After
    fun after() {
        folder.deleteRecursively()
    }

    private fun waitFor(what: String, condition: () -> Boolean) = try {
        rule.waitUntil(30_000, condition)
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        throw AssertionError("Not there: $what", e)
    }

    private fun tap(text: String) {
        waitFor(text) { rule.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText(text) and hasClickAction())[0].performClick()
    }

    private fun press(label: String) {
        waitFor(label) { rule.onAllNodes(hasContentDescription(label) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasContentDescription(label) and hasClickAction())[0].performClick()
    }

    @Test
    fun startsAndShowsFiles() {
        File(folder, "letter.txt").writeText("Dear Anna")
        PdfDocument().run {
            val page = startPage(PdfDocument.PageInfo.Builder(200, 300, 1).create())
            page.canvas.drawColor(android.graphics.Color.WHITE)
            finishPage(page)
            File(folder, "paper.pdf").outputStream().use(::writeTo)
            close()
        }
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_FOLDER, folder.path))
        try {
            waitFor("paper.pdf") { rule.onAllNodes(hasText("paper.pdf")).fetchSemanticsNodes().isNotEmpty() }
            tap("letter.txt")
            waitFor("the text") { rule.onAllNodes(hasText("Dear Anna", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            press("Back")
            press("Menu")
            tap("Used space")
            waitFor("the kinds") { rule.onAllNodes(hasText("Duplicates")).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    // Android ends an app whose service doesn't start as it must
    @Test
    fun longWorkKeepsItsService() {
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            var ended = false
            instrumentation.runOnMainSync { app.jobs.start(R.string.copying, { kotlinx.coroutines.delay(5_000) }) { ended = true } }
            waitFor("the service") { "WorkService" in shell("dumpsys activity services ${app.packageName}") }
            waitFor("the end") { ended }
            waitFor("no service") { "WorkService" !in shell("dumpsys activity services ${app.packageName}") }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun pdf(vararg colors: Int) = File(folder, "drawn.pdf").also { file ->
        PdfDocument().run {
            for ((i, color) in colors.withIndex()) {
                val page = startPage(PdfDocument.PageInfo.Builder(200, 300, i + 1).create())
                page.canvas.drawColor(color)
                finishPage(page)
            }
            file.outputStream().use(::writeTo)
            close()
        }
    }

    private fun open(file: File) = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)

    private suspend fun assertFails(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (_: java.io.IOException) {
            return
        }
        org.junit.Assert.fail(what)
    }

    // In the process without rights
    @Test
    fun drawsPages() = runBlocking {
        val drawer = files.app.pages.Drawers.make(app)
        try {
            assertEquals(2, drawer.openPdf(open(pdf(android.graphics.Color.RED, android.graphics.Color.BLUE))))
            assertEquals(listOf(200, 300, 200, 300), drawer.sizes(0, 2).toList())
            assertEquals(android.graphics.Color.BLUE, drawer.page(1, 1000, 1500).getPixel(500, 700))
            // User ids of isolated processes begin with 90000 or 99000, "u0_i7" for ps
            val lines = shell("ps -A -o USER,NAME").lines().filter { ":pages" in it }
            assertTrue(lines.toString(), lines.isNotEmpty() && lines.all { Regex("u[0-9]+_a?i[0-9]+ .*").matches(it) })
            // Android ends it, and the next page is there anyway
            val pid = shell("pgrep -f ${app.packageName}:pages").lines().first { it.isNotBlank() }
            shell("am crash $pid")
            Thread.sleep(2_000)
            assertEquals(android.graphics.Color.RED, runCatching { drawer.page(0, 200, 300) }.getOrElse { drawer.page(0, 200, 300) }.getPixel(100, 100))
            assertFails("no such page") { drawer.page(5, 200, 300) }
            assertFails("too large") { drawer.page(0, 20_000, 20_000) }
            val bad = File(folder, "bad.pdf").apply { writeText("%PDF-1.7 nothing") }
            assertFails("broken") { drawer.openPdf(open(bad)) }
            assertFails("no picture") { drawer.picture(open(bad), 100, 100) }
        } finally {
            drawer.close()
        }
    }

    // Out of the locked folder nothing is written anywhere on the way
    @Test
    fun drawsLockedFiles() = runBlocking {
        val drawer = files.app.pages.Drawers.make(app)
        val locked = app.locked
        val made = !locked.exists()
        try {
            if (made) locked.make("correct horse") else locked.open("correct horse")
            val picture = File(folder, "red.png")
            picture.outputStream().use { android.graphics.Bitmap.createBitmap(3000, 1000, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            locked.add(app.phone.item(picture.path)!!)
            locked.add(app.phone.item(pdf(android.graphics.Color.GREEN).path)!!)
            locked.refresh()
            suspend fun file(name: String) = OpenFiles.openLocked(app, locked.files.first { it.name == name }.id, isOurs = true)
            val drawn = drawer.picture(file("red.png"), 600, 600)
            assertEquals(600 to 200, drawn.width to drawn.height)
            assertEquals(android.graphics.Color.RED, drawn.getPixel(300, 100))
            assertEquals(1, drawer.openPdf(file("drawn.pdf")))
            assertEquals(android.graphics.Color.GREEN, drawer.page(0, 200, 300).getPixel(100, 100))
            // Or it would keep the folder open
            assertEquals(0, locked.reading.get())
            // Locked: what is open can't be read any more either
            val open = file("red.png")
            var isTold = false
            val end = locked.whenClosed { isTold = true }
            instrumentation.runOnMainSync { app.lock() }
            end()
            assertTrue(isTold)
            assertFails("locked") { ParcelFileDescriptor.AutoCloseInputStream(open).use { it.read() } }
            locked.open("correct horse")
        } finally {
            drawer.close()
            locked.files.filter { it.name in setOf("red.png", "drawn.pdf") }.forEach(locked::remove)
            instrumentation.runOnMainSync { app.lock() }
        }
    }

    // Android reads these with programs that can't be reached from the process without rights
    @Test
    fun drawsHeic() = runBlocking {
        val file = File(folder, "photo.heic")
        file.outputStream().use { output -> instrumentation.context.assets.open("photo.heic").use { it.copyTo(output) } }
        val drawer = files.app.pages.Drawers.make(app)
        try {
            val drawn = drawer.picture(open(file), 100, 100)
            assertEquals(100, maxOf(drawn.width, drawn.height))
            assertTrue(android.graphics.Color.red(drawn.getPixel(50, 25)) > 180)
        } finally {
            drawer.close()
        }
    }

    @Test
    fun lockedAndBack() = runBlocking {
        val phone = app.phone
        val locked = Locked(app, phone) { folder.path }
        val text = "secret".repeat(100_000)
        val file = File(folder, "diary.txt").apply { writeText(text) }
        locked.make("correct horse")
        locked.add(phone.item(file.path)!!, "Travel/Day 1")
        locked.close()
        locked.open("correct horse")
        assertEquals("Travel/Day 1", locked.files.single().folder)
        val back = locked.takeOut(locked.files.single(), folder.path)
        assertEquals(text, File(back).readText())
        assertFalse(back == file.path)
    }
}
