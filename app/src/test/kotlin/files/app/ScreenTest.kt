package files.app

import android.content.Intent
import android.os.Environment
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Two classes, so they run side by side
abstract class Screens {
    protected lateinit var main: File

    @get:Rule(order = 0)
    val phone = object : ExternalResource() {
        override fun before() {
            TestApp.access = true
            ZipTools.use()
            main = Environment.getExternalStorageDirectory()
            main.mkdirs()
            main.with("Documents/letter.txt", "Dear Anna,\nthe key is under the mat.\n")
            main.with("Documents/list.md", "milk")
            main.with("Download/report.pdf")
            main.with("notes.txt", "one\ntwo\n")
            ZipTools.make(File(main, "photos.zip"), "Lapland/one.txt" to "1", "readme.txt" to "hello")
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()
    protected val hands by lazy { Hands(rule) }
    protected val app get() = rule.activity.application as FilesApp

    protected fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }
}

// Runs the real app without a phone, and saves pictures of it in build/screenshots
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi", application = TestApp::class, shadows = [NoPdf::class])
class ScreenTest : Screens() {
    @Test
    fun foldersAndBack() = with(hands) {
        waitForText("Documents")
        waitForText("2 things")
        picture("folders")
        tap("Documents")
        waitForText("letter.txt")
        picture("folder")
        back()
        waitForText("Download")
        tap("Recent")
        waitForText("report.pdf")
        picture("recent")
    }

    @Test
    fun newFolderAndRename() = with(hands) {
        waitForText("Documents")
        press("New")
        picture("new")
        tap("New folder")
        type("Name", "a/b")
        picture("name")
        waitForText("A name can’t have / in it")
        type("Name", "Trip", 0)
        tap("Create")
        waitForText("Trip")
        assertTrue(File(main, "Trip").isDirectory)
        select("Trip")
        menu("Rename")
        type("Name", "Journey", 0)
        tap("Rename")
        waitForText("Journey")
        tap("Undo")
        waitForText("Trip")
        assertFalse(File(main, "Journey").exists())
    }

    @Test
    fun deleteAndUndo() = with(hands) {
        select("notes.txt")
        waitForLabel("1 selected")
        picture("selected")
        press("Menu")
        picture("selected-menu")
        tap("Details")
        waitForText("Checksums")
        press("Back")
        press("Delete")
        waitFor("deleted") { !File(main, "notes.txt").exists() }
        waitForText("1 moved to the bin")
        picture("deleted")
        tap("Undo")
        waitFor("back") { File(main, "notes.txt").exists() }
        assertEquals("one\ntwo\n", File(main, "notes.txt").readText())
    }

    @Test
    fun copyWithTheSameName() = with(hands) {
        main.with("Download/notes.txt", "old")
        select("notes.txt")
        press("Copy")
        waitForText("Copy to")
        picture("copy-to")
        tap("Download")
        tap("Copy here")
        waitForText("notes.txt is already there")
        picture("clash")
        tap("Replace")
        waitForText("1 copied")
        assertEquals("one\ntwo\n", File(main, "Download/notes.txt").readText())
        tap("Undo")
        waitFor("old one back") { File(main, "Download/notes.txt").let { it.exists() && it.readText() == "old" } }
    }

    @Test
    fun binPage() = with(hands) {
        select("notes.txt")
        press("Delete")
        waitForText("1 moved to the bin")
        menu("Bin")
        waitForText("30 days left")
        picture("bin")
        tap("notes.txt")
        press("Restore")
        waitForText("The bin is empty")
        assertTrue(File(main, "notes.txt").exists())
    }

    @Test
    fun editText() = with(hands) {
        tap("notes.txt")
        waitFor("text") { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextReplacement("one\nthree\n")
        picture("text")
        // Another app writes into it: its text must not be lost
        File(main, "notes.txt").writeText("from another app")
        press("Save")
        waitForText("Not saved. Another app changed this file in the meantime.")
        assertEquals("from another app", File(main, "notes.txt").readText())
        press("Back")
        tap("Don’t save")
        tap("notes.txt")
        waitForText("from another app")
        rule.onNode(hasSetTextAction()).performTextReplacement("one\nthree\n")
        rule.waitForIdle()
        back()
        waitForText("Save the changes?")
        picture("save")
        tap("Save")
        waitFor("saved") { File(main, "notes.txt").readText() == "one\nthree\n" }
        waitUntilGone("Save the changes?")
        assertEquals(emptyList<String>(), main.list()!!.filter { it.startsWith(".files-part") })
    }

    @Test
    fun archiveLikeAFolder() = with(hands) {
        tap("photos.zip")
        waitForText("Lapland")
        picture("archive")
        menu("Extract all")
        tap("Extract here")
        waitForText("Extracted")
        assertEquals("1", File(main, "photos/Lapland/one.txt").readText())
        assertEquals("hello", File(main, "photos/readme.txt").readText())
    }

    @Test
    fun searchAndDetails() = with(hands) {
        waitForText("Documents")
        press("Search")
        type("Search", "lett")
        waitForText("letter.txt")
        picture("search")
        select("letter.txt")
        menu("Details")
        waitForText("Checksums")
        tap("Work out checksums")
        waitForText("SHA-256")
        picture("details")
        back()
        waitForLabel("1 selected")
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi", application = TestApp::class, shadows = [NoPdf::class])
class ToolScreenTest : Screens() {
    @Test
    fun manyNames() = with(hands) {
        tap("Documents")
        select("letter.txt")
        select("list.md")
        waitForLabel("2 selected")
        menu("Rename")
        type("Word", "Paper")
        waitForText("Paper 2.md")
        picture("names")
        press("Rename")
        waitForText("2 renamed")
        assertEquals(setOf("Paper 1.txt", "Paper 2.md"), File(main, "Documents").list()!!.toSet())
        tap("Undo")
        waitForText("letter.txt")
    }

    @Test
    fun lockedFolder() = with(hands) {
        menu("Settings")
        picture("settings")
        tap("Locked folder")
        waitForText("Create locked folder")
        type("Password", "short")
        type("Password again", "short")
        tap("Create locked folder")
        waitForText("At least 8 characters")
        type("Password", "correct horse", 0)
        type("Password again", "correct horse", 1)
        picture("locked-new")
        tap("Create locked folder")
        waitForText("Nothing locked away")
        press("Back")
        press("Back")
        select("notes.txt")
        menu("Lock away")
        tap("Lock away")
        waitForText("1 locked away")
        assertFalse(File(main, "notes.txt").exists())
        tap("Locked folder")
        waitForText("notes.txt")
        picture("locked")
        menu("Lock now")
        waitForText("Password")
        picture("locked-closed")
        type("Password", "wrong one")
        tap("Open")
        waitForText("This password or key doesn’t fit")
    }

    @Test
    fun spaceAndDuplicates() = with(hands) {
        main.with("Download/one.bin", "x".repeat(50_000), age = 100_000)
        main.with("Documents/copy of one.bin", "x".repeat(50_000))
        menu("Used space")
        waitForText("Documents")
        picture("space")
        tap("Large files")
        waitForText("one.bin")
        tap("Kinds")
        tap("Duplicates")
        waitForText("copy of one.bin")
        menu("Select the newer ones")
        picture("duplicates")
        press("Delete 1 file")
        waitForText("No duplicates")
        assertTrue(File(main, "Download/one.bin").exists())
        waitFor("deleted") { !File(main, "Documents/copy of one.bin").exists() }
    }

    @Test
    fun twoFolders() = with(hands) {
        tap("Documents")
        menu("Second folder")
        waitForText("Phone")
        tap("Download")
        waitForText("report.pdf")
        picture("two")
        tap("Documents")
        waitForText("letter.txt")
        select("letter.txt")
        menu("Copy to the other")
        waitFor("copied") { File(main, "Download/letter.txt").exists() }
        menu("Close second folder")
    }

    @Test
    fun encryptWithPassword() = with(hands) {
        select("notes.txt")
        menu("Encrypt")
        type("Password", "correct horse")
        type("Password again", "correct horse")
        picture("encrypt")
        tap("Encrypt")
        waitForText("notes.txt.age")
        assertTrue(File(main, "notes.txt").exists())
    }

    @Test
    fun lightLargeAndClosed() = with(hands) {
        waitForText("Documents")
        rule.runOnUiThread { app.settings.light = true }
        picture("light")
        File(main, "Android/data").mkdirs()
        rule.runOnUiThread { app.lookAgain() }
        tap("Android")
        tap("data")
        waitForText("Use Shizuku")
        picture("closed")
        tap("Use Shizuku")
        waitForText("Shizuku is not installed")
    }

    @Test
    fun startsInAFolder() = with(hands) {
        waitForText("Documents")
        rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, Intent().putExtra(EXTRA_FOLDER, File(main, "Documents").path)) }
        waitForText("letter.txt")
        assertTrue(rule.onAllNodes(hasText("letter.txt")).fetchSemanticsNodes().size == 1)
    }
}
