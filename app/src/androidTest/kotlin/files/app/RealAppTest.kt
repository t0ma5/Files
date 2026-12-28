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
