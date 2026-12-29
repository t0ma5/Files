package files.app

import androidx.compose.ui.test.center
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasContentDescription
import android.content.Intent
import android.os.Environment
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.longClick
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
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi", application = TestApp::class)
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
        tap("Archives")
        waitUntilGone("report.pdf")
        waitForText("photos.zip")
        tap("All")
        waitForText("report.pdf")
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
    fun severalArchives() = with(hands) {
        ZipTools.make(File(main, "locked a.zip"), "a.txt" to "a")
        ZipTools.make(File(main, "locked b.zip"), "b.txt" to "b", "../evil.txt" to "x")
        rule.runOnUiThread { app.lookAgain() }
        select("photos.zip")
        select("locked a.zip")
        select("locked b.zip")
        waitForLabel("3 selected")
        menu("Extract")
        tap("Extract here")
        waitForText("locked a.zip", part = true)
        type("Password", "wrong")
        tap("Open")
        waitForText("Wrong password")
        type("Password", "secret", 0)
        picture("extract-password")
        tap("Open")
        waitForText("3 archives extracted. 1 link or unsafe name was left out")
        assertEquals("a", File(main, "locked a/a.txt").readText())
        assertEquals("b", File(main, "locked b/b.txt").readText())
        assertEquals("1", File(main, "photos/Lapland/one.txt").readText())
    }

    @Test
    fun tryAgain() = with(hands) {
        val bad = main.with("Documents/bad.txt", "bad")
        assertTrue(bad.setReadable(false))
        select("Documents")
        press("Copy")
        tap("Download")
        tap("Copy here")
        waitForText("1 could not be copied")
        waitForText("bad.txt")
        waitForText("2 others are done.")
        picture("not-done")
        assertTrue(bad.setReadable(true))
        tap("Try again")
        waitForText("3 copied")
        assertEquals("bad", File(main, "Download/Documents/bad.txt").readText())
        tap("Undo")
        waitFor("all of it undone") { !File(main, "Download/Documents").exists() }
    }

    // Joined with a folder of the same name, so each file moves on its own
    @Test
    fun tryAgainToMove() = with(hands) {
        val bad = main.with("Documents/deep/bad.txt", "bad")
        main.with("Download/Documents/deep/other.txt")
        assertTrue(bad.parentFile!!.setWritable(false))
        select("Documents")
        press("Move")
        tap("Download")
        tap("Move here")
        waitForText("1 could not be moved")
        assertTrue(bad.exists())
        // It waits for whoever comes back, also in a new window
        rule.activityRule.scenario.recreate()
        waitForText("bad.txt")
        assertTrue(bad.parentFile!!.setWritable(true))
        tap("Try again")
        waitForText("3 moved")
        assertEquals("bad", File(main, "Download/Documents/deep/bad.txt").readText())
        assertFalse(File(main, "Documents").exists())
        // The folders are gone, so it can't be undone
        assertFalse(sees("Undo"))
    }

    @Test
    fun searchInTexts() = with(hands) {
        waitForText("Documents")
        press("Search")
        type("Search", "mat")
        waitForText("Nothing found")
        press("Filter")
        tap("Also inside texts")
        waitForText("the key is under the mat.")
        picture("search-texts")
        tap("letter.txt")
        waitForText("Dear Anna", part = true)
        waitForText("1 of 1")
        picture("search-text-open")
    }

    @Test
    fun whatComesLaterIsNotHiddenAbove() = with(hands) {
        for (i in 10..30) File(main, "Album $i").mkdirs()
        main.with("Documents/deep/one.txt")
        rule.runOnUiThread { app.lookAgain() }
        waitForText("Album 15")
        rule.runOnUiThread { app.settings.stars = setOf(File(main, "Documents/deep").path) }
        waitForText("deep")
        rule.onNode(hasText("deep")).assertIsDisplayed()
        Unit
    }

    @Test
    fun notificationQuestion() = with(hands) {
        waitForText("Documents")
        rule.runOnUiThread { app.askAboutNotification() }
        waitForText("Show how far long work is?")
        picture("notification")
        tap("Not now")
        waitUntilGone("Show how far long work is?")
        rule.runOnUiThread { app.askAboutNotification() }
        rule.waitForIdle()
        assertFalse(sees("Show how far long work is?"))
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
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi", application = TestApp::class)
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
        select("Documents")
        menu("Lock away")
        tap("Lock away")
        waitForText("3 locked away")
        assertFalse(File(main, "notes.txt").exists())
        tap("Locked folder")
        waitForText("notes.txt")
        waitForText("2 files")
        picture("locked")
        tap("Documents")
        waitForText("letter.txt")
        back()
        waitForText("notes.txt")
        // Nothing of it goes to another app, and it closes together with the folder
        tap("notes.txt")
        waitForText("one", part = true)
        rule.runOnUiThread { app.lock() }
        waitForText("Password")
        assertFalse(sees("one", part = true))
        type("Password", "correct horse")
        tap("Open")
        waitForText("notes.txt")
        select("Documents")
        press("Take out")
        tap("Take out here")
        waitForText("2 taken out")
        assertEquals("milk", File(main, "Documents/list.md").readText())
        waitUntilGone("Documents")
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
        main.with("Pictures/.thumbnails/.database_uuid", "same")
        main.with("Movies/.thumbnails/.database_uuid", "same")
        menu("Used space")
        waitForText("Documents")
        picture("space")
        tap("Large files")
        waitForText("one.bin")
        tap("Kinds")
        tap("Duplicates")
        waitForText("copy of one.bin")
        assertFalse(sees(".database_uuid"))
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
    fun compareFolders() = with(hands) {
        main.with("Download/letter.txt", "Dear Bert")
        main.with("Documents/trip/one.txt")
        tap("Documents")
        menu("Second folder")
        tap("Download")
        waitForText("report.pdf")
        press("Menu")
        tap("Compare folders")
        waitForText("letter.txt")
        picture("compare-different")
        tap("Only in Download 1")
        waitForText("report.pdf")
        rule.onNode(hasText("Only in Documents 2")).performScrollTo()
        tap("Only in Documents 2")
        waitForText("list.md")
        picture("compare")
        select("trip")
        press("Copy to the other")
        waitFor("copied") { File(main, "Download/trip/one.txt").exists() }
        waitForText("Only in Documents 1")
    }

    @Test
    fun backup() = with(hands) {
        File(main, "Keep").mkdirs()
        main.with("Keep/letter.txt", "Dear", age = 10 * 86_400_000L)
        main.with("Keep/only here.txt")
        rule.runOnUiThread { app.lookAgain() }
        menu("Backup")
        waitForText("No backups yet")
        tap("New backup")
        waitForText("Back up which folder")
        tap("Documents")
        tap("Back up this folder")
        waitForText("Back up to")
        tap("Phone")
        tap("Keep")
        tap("Back up here")
        waitForText("1 new, 1 changed. Nothing is deleted there.")
        picture("backup")
        tap("Back up")
        waitForText("Everything is backed up")
        assertEquals("milk", File(main, "Keep/list.md").readText())
        assertTrue(File(main, "Keep/letter.txt").readText().startsWith("Dear Anna"))
        assertTrue(File(main, "Keep/only here.txt").exists())
        back()
        waitForText("Up to date on", part = true)
        picture("backups")
        tap("Documents to Keep")
        waitForText("Everything is backed up")
        menu("Forget this backup")
        waitForText("No backups yet")
    }

    @Test
    fun sortingOfOneFolder() = with(hands) {
        main.with("Documents/a.txt", "a", age = 5 * 86_400_000L)
        tap("Documents")
        waitForText("a.txt")
        menu("Sort by")
        waitForText("Only this folder")
        tap("Only this folder")
        tap("Newest first")
        picture("sort")
        tap("Close")
        assertEquals(files.app.data.Sort.NAME, app.settings.sorting)
        assertEquals(files.app.data.Sort.NEWEST, app.settings.sortingOf("phone:" + File(main, "Documents").path))
    }

    @Test
    fun cleanUp() = with(hands) {
        main.with("Download/old.pdf", age = 100 * 86_400_000L)
        File(main, "Trip/deep").mkdirs()
        for (name in listOf("Trip/deep", "Trip")) File(main, name).setLastModified(System.currentTimeMillis() - 5 * 86_400_000L)
        menu("Used space")
        waitForText("Clean up")
        rule.onNode(hasText("Clean up")).performScrollTo()
        tap("Clean up")
        waitForText("old.pdf")
        picture("clean-up")
        tap("Empty folders")
        waitForText("Trip")
        select("Trip")
        press("Delete")
        waitFor("gone") { !File(main, "Trip").exists() }
        waitForText("Nothing found")
        tap("Undo")
        waitForText("Trip")
    }

    @Test
    fun shortcutsOfTheIcon() = with(hands) {
        fun open(page: String) = rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, Intent().putExtra(EXTRA_PAGE, page)) }
        tap("Documents")
        waitForText("letter.txt")
        open(PAGE_RECENT)
        waitForText("report.pdf")
        open(PAGE_SEARCH)
        waitForLabel("Search")
        type("Search", "list")
        waitForText("list.md")
        open(PAGE_LOCKED)
        waitForText("Create locked folder")
        val names = app.getSystemService(android.content.pm.ShortcutManager::class.java).dynamicShortcuts.map { it.shortLabel.toString() }
        assertEquals(setOf("Search", "Recent", "Locked folder"), names.toSet())
    }

    @Test
    fun pdf() = with(hands) {
        main.with("Documents/Contract.pdf", "%PDF 12\nContract")
        main.with("Documents/broken.pdf", "nothing")
        tap("Documents")
        tap("Contract.pdf")
        waitForLabel("Page 1 of 12")
        waitForText("1 of 12")
        picture("pdf")
        menu("Go to page")
        type("Page, 1 to 12", "13")
        waitForText("There is no such page")
        type("Page, 1 to 12", "7", 0)
        tap("Go")
        waitForLabel("Page 7 of 12")
        rule.onNode(hasContentDescription("Page 7 of 12")).performTouchInput { doubleClick(center) }
        rule.waitForIdle()
        picture("pdf-large")
        rule.onNode(hasContentDescription("Page 7 of 12")).performTouchInput { doubleClick(center) }
        waitForLabel("Page 7 of 12")
        val file = "phone:" + File(main, "Documents/Contract.pdf").path
        waitFor("kept") { app.settings.pageOf(file) == 6 }
        back()
        tap("Contract.pdf")
        waitForLabel("Page 7 of 12")
        back()
        tap("broken.pdf")
        waitForText("This file can’t be shown. It may be broken.")
    }

    @Test
    fun picturesInAnArchive() = with(hands) {
        for ((name, color) in listOf("a.png" to 0xFF336699, "b.png" to 0xFF996633)) paint(File(main, "made/$name"), 400, 300, color.toInt())
        java.util.zip.ZipOutputStream(File(main, "trip.zip").outputStream()).use { zip ->
            for (name in listOf("a.png", "b.png", "c.txt")) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                if (name != "c.txt") zip.write(File(main, "made/$name").readBytes())
            }
        }
        rule.runOnUiThread { app.lookAgain() }
        tap("trip.zip")
        tap("a.png")
        waitForLabel("a.png")
        waitForText("1 of 2")
        picture("picture")
        rule.onNode(hasContentDescription("a.png")).performTouchInput { swipeLeft() }
        waitForText("2 of 2")
        waitForLabel("b.png")
        rule.onNode(hasContentDescription("b.png")).performTouchInput { click(center) }
        waitUntilGone("2 of 2")
        back()
        waitForText("c.txt")
        assertTrue(File(app.cacheDir, "drawn").list().isNullOrEmpty())
    }

    @Test
    fun markdown() = with(hands) {
        main.with("Documents/plan.md", "# Our plan\n\nBuy **milk** &amp; bread\n\n- [x] done\n- open\n\n| a | b |\n|---|---|\n| 1 | 2 |\n")
        tap("Documents")
        tap("plan.md")
        waitForText("Our plan")
        waitForText("Buy milk & bread")
        picture("markdown")
        menu("Formatted  •")
        waitForText("# Our plan", part = true)
        rule.onNode(hasSetTextAction()).performTextReplacement("# New plan")
        menu("Formatted")
        waitForText("New plan")
        press("Save")
        waitFor("saved") { File(main, "Documents/plan.md").readText() == "# New plan" }
    }

    @Test
    fun foldersStayOpen() = with(hands) {
        tap("Documents")
        waitForText("letter.txt")
        menu("Second folder")
        tap("Download")
        waitForText("report.pdf")
        val two = listOf("Documents", "Download").map { File(main, it).path }
        assertEquals("", app.settings.open)
        rule.runOnUiThread { app.settings.reopen = true }
        waitFor("kept") { files.app.data.openIn(app.settings.open)?.let { open -> open.active == 1 && open.folders.map { it.path } == two } == true }
        // As after Android ended the app
        rule.activityRule.scenario.recreate()
        waitForText("report.pdf")
        tap("Documents")
        waitForText("letter.txt")
        File(main, "Download").deleteRecursively()
        rule.activityRule.scenario.recreate()
        waitForText("letter.txt")
        assertFalse(sees("Download"))
    }

    @Test
    fun binInUsedSpace() = with(hands) {
        select("notes.txt")
        press("Delete")
        waitForText("1 moved to the bin")
        menu("Used space")
        waitForText("8 B, until it is deleted for good")
        picture("space-bin")
        tap("Bin")
        waitForText("8 B in the bin.", part = true)
        picture("bin-size")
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

    @Test
    fun renamedFolderKeepsEverything() = with(hands) {
        val old = File(main, "Documents").path
        val new = File(main, "Papers").path
        rule.runOnUiThread {
            app.settings.stars = setOf(old)
            app.settings.keepPage("phone:$old/a.pdf", 4)
        }
        waitForText("Download")
        rule.onAllNodes(hasText("Documents") and hasClickAction())[1].performTouchInput { longClick() }
        menu("Rename")
        type("Name", "Papers")
        tap("Rename")
        waitForText("Renamed")
        waitFor("the star") { app.settings.stars == setOf(new) }
        assertEquals(4, app.settings.pageOf("phone:$new/a.pdf"))
        tap("Undo")
        waitFor("the old star") { app.settings.stars == setOf(old) }
        assertEquals(4, app.settings.pageOf("phone:$old/a.pdf"))
    }

    @Test
    fun namesByContent() = with(hands) {
        photo(File(main, "Trip/IMG_1.jpg"), "2026:07:14 15:30:12")
        photo(File(main, "Trip/IMG_2.jpg"), "2026:07:14 15:30:12")
        main.with("Trip/other.jpg", "nothing")
        rule.runOnUiThread { app.lookAgain() }
        tap("Trip")
        select("IMG_1.jpg")
        select("IMG_2.jpg")
        select("other.jpg")
        menu("Rename")
        tap("By content")
        waitForText("2026-07-14 15.30.12 (2).jpg")
        waitForText("1 file says nothing about itself and keeps its name.")
        picture("names-by-content")
        press("Rename")
        waitForText("2 renamed")
        assertEquals(setOf("2026-07-14 15.30.12.jpg", "2026-07-14 15.30.12 (2).jpg", "other.jpg"), File(main, "Trip").list()!!.toSet())
        press("Cancel".takeIf { sees("1 selected") } ?: "Back")
    }

    @Test
    fun detailsOfAPhoto() = with(hands) {
        photo(File(main, "Trip/IMG_1.jpg"), "2026:07:14 15:30:12")
        rule.runOnUiThread { app.lookAgain() }
        tap("Trip")
        select("IMG_1.jpg")
        menu("Details")
        waitForText("14 Jul 2026 · 15:30")
        waitForText("Camera 7")
        waitForText("60.16990, 24.93840")
        picture("details-photo")
    }

    @Test
    fun openAsText() = with(hands) {
        main.with("Documents/data.xyz", "plain words")
        tap("Documents")
        select("data.xyz")
        menu("Open as text")
        waitForText("plain words", part = true)
    }

    @Test
    fun filmsAndMusicOfTheLockedFolder() = with(hands) {
        val password = "correct horse"
        app.locked.make(password)
        runBlocking { for (name in listOf("film.mp4", "a.mp3", "b.mp3", "broken.mp4")) app.locked.add(app.phone.item(main.with("Secret/$name").path)!!) }
        paint(File(main, "Secret/red.png"), 60, 40, 0xFFCC2222.toInt())
        runBlocking { app.locked.add(app.phone.item(File(main, "Secret/red.png").path)!!) }
        app.locked.refresh()
        TestPlayer.closed.clear()
        rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, Intent().putExtra(EXTRA_PAGE, PAGE_LOCKED)) }
        waitForText("film.mp4")
        val place = files.app.data.LockedPlace(app.locked)
        val red = place.list("").first { it.name == "red.png" }
        waitFor("a small picture") { app.thumbs.ready(red) != null }
        picture("locked-files")
        tap("a.mp3")
        waitForLabel("Pause")
        waitForText("1 of 2")
        waitForText("3:20")
        picture("music")
        press("Next")
        waitForText("2 of 2")
        assertEquals(listOf("a.mp3"), TestPlayer.closed)
        press("Pause")
        waitForLabel("Play")
        press("Back")
        tap("film.mp4")
        press("Pause")
        waitForText("1 of 2")
        picture("film")
        back()
        tap("broken.mp4")
        waitForText("Android can’t play this file")
        back()
        tap("film.mp4")
        press("Pause")
        rule.runOnUiThread { app.lock() }
        waitForText("Password")
        assertEquals("film.mp4", TestPlayer.closed.last())
        assertEquals(null, app.thumbs.ready(red))
    }
}
